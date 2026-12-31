#include "pairing_client.h"

#include <android/log.h>
#include <arpa/inet.h>
#include <netdb.h>
#include <openssl/aead.h>
#include <openssl/crypto.h>
#include <openssl/err.h>
#include <openssl/evp.h>
#include <openssl/hkdf.h>
#include <openssl/mem.h>
#include <openssl/rand.h>
#include <openssl/ssl.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>
#include <openssl/bn.h>
#include <openssl/rsa.h>
#include <openssl/x509.h>

#if defined(__has_include)
#  if __has_include(<openssl/curve25519.h>)
#    include <openssl/curve25519.h>
#    define HAVE_BORINGSSL_SPAKE2 1
#  endif
#endif

#include <algorithm>
#include <cstring>
#include <string>
#include <vector>

#define LOG_TAG "AdbPairingNative"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace adb::pairing {
namespace {

constexpr uint8_t kPairingPacketVersion = 1;
constexpr uint8_t kMsgSpake2Msg = 0;
constexpr uint8_t kMsgPeerInfo = 1;
constexpr size_t kMaxPairingPayload = 1024 * 1024;

thread_local std::string g_last_io_error;

struct ScopedFd {
    int fd = -1;
    explicit ScopedFd(int f) : fd(f) {}
    ~ScopedFd() {
        if (fd >= 0) close(fd);
    }
    ScopedFd(const ScopedFd&) = delete;
    ScopedFd& operator=(const ScopedFd&) = delete;
};

void ApplySocketTimeouts(int sock, int timeout_ms) {
    if (sock < 0 || timeout_ms <= 0) return;
    struct timeval tv{};
    tv.tv_sec = timeout_ms / 1000;
    tv.tv_usec = (timeout_ms % 1000) * 1000;
    setsockopt(sock, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(sock, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
}

int ConnectTcp(const std::string& host, uint16_t port, int timeout_ms) {
    struct addrinfo hints{};
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_STREAM;

    std::string port_str = std::to_string(port);
    struct addrinfo* res = nullptr;
    int gai = getaddrinfo(host.c_str(), port_str.c_str(), &hints, &res);
    if (gai != 0 || !res) {
        return -1;
    }

    int sock = -1;
    for (struct addrinfo* p = res; p != nullptr; p = p->ai_next) {
        sock = socket(p->ai_family, p->ai_socktype, p->ai_protocol);
        if (sock < 0) continue;
        ApplySocketTimeouts(sock, timeout_ms);
        if (connect(sock, p->ai_addr, p->ai_addrlen) == 0) {
            break;
        }
        close(sock);
        sock = -1;
    }
    freeaddrinfo(res);
    return sock;
}

std::string LastSslError() {
    unsigned long err = ERR_get_error();
    if (err == 0) return "unknown SSL error";
    char buf[256];
    ERR_error_string_n(err, buf, sizeof(buf));
    ERR_clear_error();
    return std::string(buf);
}

bool WriteAll(SSL* ssl, const uint8_t* data, size_t len) {
    size_t sent = 0;
    while (sent < len) {
        int n = SSL_write(ssl, data + sent, static_cast<int>(len - sent));
        if (n <= 0) {
            const int ssl_err = SSL_get_error(ssl, n);
            const std::string detail = LastSslError();
            g_last_io_error = "write " + std::to_string(sent) + "/" + std::to_string(len) +
                              " ret=" + std::to_string(n) +
                              " ssl_err=" + std::to_string(ssl_err) +
                              " detail=" + detail;
            LOGE("SSL_write failed: %s", g_last_io_error.c_str());
            return false;
        }
        sent += static_cast<size_t>(n);
    }
    return true;
}

bool ReadExact(SSL* ssl, uint8_t* data, size_t len) {
    size_t got = 0;
    while (got < len) {
        int n = SSL_read(ssl, data + got, static_cast<int>(len - got));
        if (n <= 0) {
            const int ssl_err = SSL_get_error(ssl, n);
            const unsigned long peek_err = ERR_peek_error();
            const std::string detail = LastSslError();
            g_last_io_error = "read " + std::to_string(got) + "/" + std::to_string(len) +
                              " ret=" + std::to_string(n) +
                              " ssl_err=" + std::to_string(ssl_err) +
                              " peek=0x" + std::to_string(peek_err) +
                              " detail=" + detail;
            LOGE("SSL_read failed: %s", g_last_io_error.c_str());
            return false;
        }
        got += static_cast<size_t>(n);
    }
    return true;
}

bool SendPairingPacket(SSL* ssl, uint8_t type, const std::vector<uint8_t>& payload) {
    if (payload.size() > kMaxPairingPayload) {
        g_last_io_error = "send payload too large: " + std::to_string(payload.size());
        return false;
    }
    const uint32_t payload_len = static_cast<uint32_t>(payload.size());
    uint8_t hdr[6];
    hdr[0] = kPairingPacketVersion;
    hdr[1] = type;
    uint32_t be_len = htonl(payload_len);
    std::memcpy(hdr + 2, &be_len, sizeof(be_len));
    if (!WriteAll(ssl, hdr, sizeof(hdr))) return false;
    if (!payload.empty() && !WriteAll(ssl, payload.data(), payload.size())) return false;
    return true;
}

bool RecvPairingPacket(SSL* ssl, uint8_t* out_type, std::vector<uint8_t>* out_payload) {
    uint8_t hdr[6];
    if (!ReadExact(ssl, hdr, sizeof(hdr))) return false;
    uint32_t be_len = 0;
    std::memcpy(&be_len, hdr + 2, sizeof(be_len));
    uint32_t payload_len = ntohl(be_len);
    if (hdr[0] != kPairingPacketVersion) {
        g_last_io_error = "hdr ver=" + std::to_string(hdr[0]) +
                          " type=" + std::to_string(hdr[1]) +
                          " len=" + std::to_string(payload_len);
        LOGE("Pairing header version mismatch: %s", g_last_io_error.c_str());
        return false;
    }
    *out_type = hdr[1];
    if (payload_len > kMaxPairingPayload) {
        g_last_io_error = "payload too large type=" + std::to_string(hdr[1]) +
                          " len=" + std::to_string(payload_len);
        LOGE("Pairing payload too large: %s", g_last_io_error.c_str());
        return false;
    }
    out_payload->resize(payload_len);
    if (payload_len > 0 && !ReadExact(ssl, out_payload->data(), payload_len)) return false;
    return true;
}

// Encodes a minimal protobuf PeerInfo message:
//   field 1 (type=0, varint): uint32 type = 0 (ADB_PUBKEY)
//   field 2 (length-delimited): bytes password/pubkey payload
std::vector<uint8_t> EncodePeerInfoProto(const std::vector<uint8_t>& pubkey) {
    std::vector<uint8_t> out;
    out.reserve(4 + pubkey.size());

    // tag (field 1, varint 0) + value 0
    out.push_back(0x08);
    out.push_back(0x00);

    // tag (field 2, bytes) + varint length
    out.push_back(0x12);
    size_t len = pubkey.size();
    do {
        uint8_t b = static_cast<uint8_t>(len & 0x7F);
        len >>= 7;
        if (len > 0) b |= 0x80;
        out.push_back(b);
    } while (len > 0);

    out.insert(out.end(), pubkey.begin(), pubkey.end());
    return out;
}

bool EncryptPeerInfoAead(
    const uint8_t* spake_key,
    size_t spake_key_len,
    const std::vector<uint8_t>& plaintext,
    std::vector<uint8_t>* out_packet
) {
    static constexpr uint8_t kInfo[] = "adb pairing ikm";
    uint8_t key_bytes[16]{};
    if (HKDF(
            key_bytes,
            sizeof(key_bytes),
            EVP_sha256(),
            spake_key,
            spake_key_len,
            nullptr,
            0,
            kInfo,
            sizeof(kInfo) - 1) != 1) {
        return false;
    }

    const EVP_AEAD* aead = EVP_aead_aes_128_gcm();
    EVP_AEAD_CTX ctx;
    if (EVP_AEAD_CTX_init(&ctx, aead, key_bytes, sizeof(key_bytes), EVP_AEAD_DEFAULT_TAG_LENGTH, nullptr) != 1) {
        OPENSSL_cleanse(key_bytes, sizeof(key_bytes));
        return false;
    }

    const size_t nonce_len = EVP_AEAD_nonce_length(aead);
    std::vector<uint8_t> nonce(nonce_len);
    if (RAND_bytes(nonce.data(), nonce_len) != 1) {
        EVP_AEAD_CTX_cleanup(&ctx);
        OPENSSL_cleanse(key_bytes, sizeof(key_bytes));
        return false;
    }

    std::vector<uint8_t> ciphertext(plaintext.size() + EVP_AEAD_MAX_OVERHEAD);
    size_t out_len = 0;
    int ok = EVP_AEAD_CTX_seal(
        &ctx,
        ciphertext.data(),
        &out_len,
        ciphertext.size(),
        nonce.data(),
        nonce.size(),
        plaintext.data(),
        plaintext.size(),
        nullptr,
        0
    );

    EVP_AEAD_CTX_cleanup(&ctx);
    OPENSSL_cleanse(key_bytes, sizeof(key_bytes));

    if (ok != 1) return false;
    ciphertext.resize(out_len);

    out_packet->clear();
    out_packet->reserve(nonce.size() + ciphertext.size());
    out_packet->insert(out_packet->end(), nonce.begin(), nonce.end());
    out_packet->insert(out_packet->end(), ciphertext.begin(), ciphertext.end());
    return true;
}

bool ConfigureEphemeralClientCert(SSL_CTX* ctx) {
    if (!ctx) return false;

    EVP_PKEY* pkey = EVP_PKEY_new();
    RSA* rsa = RSA_new();
    BIGNUM* bn = BN_new();
    X509* x509 = X509_new();
    if (!pkey || !rsa || !bn || !x509) {
        if (x509) X509_free(x509);
        if (bn) BN_free(bn);
        if (rsa) RSA_free(rsa);
        if (pkey) EVP_PKEY_free(pkey);
        return false;
    }

    bool ok = false;
    if (BN_set_word(bn, RSA_F4) == 1 &&
        RSA_generate_key_ex(rsa, 2048, bn, nullptr) == 1 &&
        EVP_PKEY_assign_RSA(pkey, rsa) == 1) {
        rsa = nullptr; // Ownership transferred to pkey.

        ASN1_INTEGER_set(X509_get_serialNumber(x509), 1);
        X509_gmtime_adj(X509_get_notBefore(x509), 0);
        X509_gmtime_adj(X509_get_notAfter(x509), 60L * 60 * 24 * 365);
        X509_set_pubkey(x509, pkey);

        X509_NAME* name = X509_get_subject_name(x509);
        X509_NAME_add_entry_by_txt(
            name, "CN", MBSTRING_ASC,
            reinterpret_cast<const unsigned char*>("ultimate-messaging-adb"), -1, -1, 0);
        X509_set_issuer_name(x509, name);

        if (X509_sign(x509, pkey, EVP_sha256()) != 0 &&
            SSL_CTX_use_certificate(ctx, x509) == 1 &&
            SSL_CTX_use_PrivateKey(ctx, pkey) == 1 &&
            SSL_CTX_check_private_key(ctx) == 1) {
            ok = true;
        }
    }

    if (rsa) RSA_free(rsa);
    X509_free(x509);
    EVP_PKEY_free(pkey);
    BN_free(bn);
    return ok;
}

PairingResult MakeResult(PairingErrorCode code, const char* stage, const std::string& detail) {
    return PairingResult{static_cast<int32_t>(code), stage, detail};
}

} // namespace

PairingResult RunSpake2Pairing(const PairingRequest& req) {
    g_last_io_error.clear();

#if !defined(HAVE_BORINGSSL_SPAKE2)
    (void)req;
    return MakeResult(
        PairingErrorCode::kSpake2HeaderMissing,
        "boringssl_spake2_header",
        "openssl/curve25519.h unavailable; verify BORINGSSL_ROOT points to BoringSSL"
    );
#else
    if (req.pin.size() != 6) {
        return MakeResult(PairingErrorCode::kInvalidPin, "validate_pin", "PIN must be 6 digits");
    }

    ScopedFd fd(ConnectTcp(req.host, req.port, req.timeout_ms));
    if (fd.fd < 0) {
        return MakeResult(
            PairingErrorCode::kTcpConnectFailed,
            "tcp_connect",
            "Failed connecting to " + req.host + ":" + std::to_string(req.port)
        );
    }

    SSL_CTX* ctx = SSL_CTX_new(TLS_client_method());
    if (!ctx) {
        return MakeResult(PairingErrorCode::kSslCtxFailed, "ssl_ctx_new", LastSslError());
    }

    SSL_CTX_set_min_proto_version(ctx, TLS1_3_VERSION);
    SSL_CTX_set_verify(ctx, SSL_VERIFY_NONE, nullptr);
    
    if (!ConfigureEphemeralClientCert(ctx)) {
        std::string err = LastSslError();
        SSL_CTX_free(ctx);
        return MakeResult(PairingErrorCode::kSslCtxFailed, "client_cert", err);
    }
    
    // Wire-format ALPN list: 1-byte length (15) + "adb-tls-pairing"
    static const uint8_t kPairingAlpn[] = {
        15, 'a', 'd', 'b', '-', 't', 'l', 's', '-', 'p', 'a', 'i', 'r', 'i', 'n', 'g'
    };
    if (SSL_CTX_set_alpn_protos(ctx, kPairingAlpn, sizeof(kPairingAlpn)) != 0) {
        LOGE("SSL_CTX_set_alpn_protos failed for adb-tls-pairing");
    }

    SSL* ssl = SSL_new(ctx);
    if (!ssl) {
        SSL_CTX_free(ctx);
        return MakeResult(PairingErrorCode::kSslNewFailed, "ssl_new", LastSslError());
    }
    SSL_set_fd(ssl, fd.fd);

    if (SSL_connect(ssl) <= 0) {
        const int ssl_err = SSL_get_error(ssl, -1);
        std::string err = "ssl_err=" + std::to_string(ssl_err) + " " + LastSslError();
        LOGE("SSL_connect failed: %s", err.c_str());
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return MakeResult(PairingErrorCode::kTlsHandshakeFailed, "ssl_connect", err);
    }

    const uint8_t* alpn_data = nullptr;
    unsigned int alpn_len = 0;
    SSL_get0_alpn_selected(ssl, &alpn_data, &alpn_len);
    const std::string alpn_str = (alpn_data && alpn_len > 0)
        ? std::string(reinterpret_cast<const char*>(alpn_data), alpn_len)
        : std::string("none");
    LOGI("TLS connected to %s:%u proto=%s alpn=%s",
         req.host.c_str(),
         req.port,
         SSL_get_version(ssl),
         alpn_str.c_str());

    static constexpr char kLabel[] = "adb-label";
    uint8_t ekms[64]{};
    if (SSL_export_keying_material(
            ssl,
            ekms,
            sizeof(ekms),
            kLabel,
            sizeof(kLabel) - 1,
            nullptr,
            0,
            0) != 1) {
        std::string err = LastSslError();
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return MakeResult(PairingErrorCode::kKeyExportFailed, "export_ekm", err);
    }

    static const uint8_t kClientName[] = "adb client";
    static const uint8_t kServerName[] = "adb server";

    std::vector<uint8_t> pw(sizeof(ekms) + req.pin.size());
    std::memcpy(pw.data(), ekms, sizeof(ekms));
    std::memcpy(pw.data() + sizeof(ekms), req.pin.data(), req.pin.size());

    SPAKE2_CTX* spake = SPAKE2_CTX_new(
        spake2_role_alice,
        kClientName, sizeof(kClientName) - 1,
        kServerName, sizeof(kServerName) - 1);
    if (!spake) {
        OPENSSL_cleanse(pw.data(), pw.size());
        OPENSSL_cleanse(ekms, sizeof(ekms));
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return MakeResult(PairingErrorCode::kSpake2CtxFailed, "spake2_ctx_new", "alloc failed");
    }

    uint8_t our_msg[SPAKE2_MAX_MSG_SIZE]{};
    size_t our_msg_len = 0;
    if (SPAKE2_generate_msg(spake, our_msg, &our_msg_len, sizeof(our_msg), pw.data(), pw.size()) != 1) {
        SPAKE2_CTX_free(spake);
        OPENSSL_cleanse(pw.data(), pw.size());
        OPENSSL_cleanse(ekms, sizeof(ekms));
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return MakeResult(PairingErrorCode::kSpake2GenFailed, "spake2_generate_msg", "generate failed");
    }

    std::vector<uint8_t> send_msg(our_msg, our_msg + our_msg_len);
    if (!SendPairingPacket(ssl, kMsgSpake2Msg, send_msg)) {
        const std::string detail = g_last_io_error.empty() ? "socket write failed" : g_last_io_error;
        SPAKE2_CTX_free(spake);
        OPENSSL_cleanse(pw.data(), pw.size());
        OPENSSL_cleanse(ekms, sizeof(ekms));
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return MakeResult(PairingErrorCode::kSendSpake2Failed, "send_spake2", detail);
    }

    uint8_t peer_type = 0;
    std::vector<uint8_t> peer_msg;
    if (!RecvPairingPacket(ssl, &peer_type, &peer_msg) || peer_type != kMsgSpake2Msg) {
        const std::string detail =
            "alpn=" + alpn_str +
            " type=" + std::to_string(peer_type) +
            " len=" + std::to_string(peer_msg.size()) +
            (g_last_io_error.empty() ? "" : (" " + g_last_io_error));
        LOGE("recv_spake2 failed: %s", detail.c_str());
        SPAKE2_CTX_free(spake);
        OPENSSL_cleanse(pw.data(), pw.size());
        OPENSSL_cleanse(ekms, sizeof(ekms));
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return MakeResult(PairingErrorCode::kRecvSpake2Failed, "recv_spake2", detail);
    }

    uint8_t key[SPAKE2_MAX_KEY_SIZE]{};
    size_t key_len = 0;
    if (SPAKE2_process_msg(spake, key, &key_len, sizeof(key), peer_msg.data(), peer_msg.size()) != 1) {
        SPAKE2_CTX_free(spake);
        OPENSSL_cleanse(pw.data(), pw.size());
        OPENSSL_cleanse(ekms, sizeof(ekms));
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return MakeResult(PairingErrorCode::kSpake2ProcessFailed, "spake2_process_msg", "PIN/handshake mismatch");
    }

    const std::vector<uint8_t> peer_info_plain = EncodePeerInfoProto(req.adb_pubkey);
    std::vector<uint8_t> peer_info_encrypted;
    if (!EncryptPeerInfoAead(key, key_len, peer_info_plain, &peer_info_encrypted)) {
        OPENSSL_cleanse(key, sizeof(key));
        SPAKE2_CTX_free(spake);
        OPENSSL_cleanse(pw.data(), pw.size());
        OPENSSL_cleanse(ekms, sizeof(ekms));
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return MakeResult(PairingErrorCode::kAeadFailed, "encrypt_peer_info", "AEAD seal failed");
    }

    if (!SendPairingPacket(ssl, kMsgPeerInfo, peer_info_encrypted)) {
        const std::string detail = g_last_io_error.empty() ? "write failed" : g_last_io_error;
        OPENSSL_cleanse(key, sizeof(key));
        SPAKE2_CTX_free(spake);
        OPENSSL_cleanse(pw.data(), pw.size());
        OPENSSL_cleanse(ekms, sizeof(ekms));
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return MakeResult(PairingErrorCode::kSendPeerInfoFailed, "send_peer_info", detail);
    }

    uint8_t ack_type = 0;
    std::vector<uint8_t> ack_payload;
    if (!RecvPairingPacket(ssl, &ack_type, &ack_payload) || ack_type != kMsgPeerInfo) {
        const std::string detail =
            "type=" + std::to_string(ack_type) +
            (g_last_io_error.empty() ? " missing peer ack" : (" " + g_last_io_error));
        OPENSSL_cleanse(key, sizeof(key));
        SPAKE2_CTX_free(spake);
        OPENSSL_cleanse(pw.data(), pw.size());
        OPENSSL_cleanse(ekms, sizeof(ekms));
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return MakeResult(PairingErrorCode::kRecvPeerInfoFailed, "recv_peer_info", detail);
    }

    LOGI("SPAKE2 + PeerInfo exchange completed for %s:%u", req.host.c_str(), req.port);

    OPENSSL_cleanse(key, sizeof(key));
    SPAKE2_CTX_free(spake);
    OPENSSL_cleanse(pw.data(), pw.size());
    OPENSSL_cleanse(ekms, sizeof(ekms));
    SSL_shutdown(ssl);
    SSL_free(ssl);
    SSL_CTX_free(ctx);

    return MakeResult(PairingErrorCode::kOk, "done", "OK");
#endif
}

} // namespace adb::pairing