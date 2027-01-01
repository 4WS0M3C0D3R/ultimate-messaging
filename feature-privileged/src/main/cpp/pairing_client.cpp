#include "pairing_client.h"

#include <android/log.h>
#include <arpa/inet.h>
#include <netdb.h>
#include <openssl/aead.h>
#include <openssl/crypto.h>
#include <openssl/err.h>
#include <openssl/evp.h>
#include <openssl/hkdf.h>
#include <openssl/ssl.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>

#if defined(__has_include)
#  if __has_include(<openssl/spake2.h>)
#    include <openssl/spake2.h>
#    define HAVE_BORINGSSL_SPAKE2 1
#  endif
#endif

#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

#define LOG_TAG "AdbPairingNative"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace adb::pairing {
namespace {

constexpr uint8_t kPairingPacketVersion = 1;
constexpr uint8_t kAlpnPairingProto[] = "\x0f""adb-tls-pairing";
constexpr size_t kAeadNonceLen = 12;
constexpr size_t kAeadTagLen = 16;

#if defined(HAVE_BORINGSSL_SPAKE2)
constexpr uint8_t kMsgSpake2Msg = 0;
constexpr uint8_t kMsgPeerInfo = 1;

// AOSP PeerInfo.Type values
constexpr uint64_t kPeerInfoTypeRsaPubKey = 0;

struct ScopedFd {
    int fd = -1;
    explicit ScopedFd(int f) : fd(f) {}
    ~ScopedFd() {
        if (fd >= 0) close(fd);
    }
    ScopedFd(const ScopedFd&) = delete;
    ScopedFd& operator=(const ScopedFd&) = delete;
};

struct SslCtxGuard {
    SSL_CTX* ctx = nullptr;
    explicit SslCtxGuard(SSL_CTX* c) : ctx(c) {}
    ~SslCtxGuard() {
        if (ctx) SSL_CTX_free(ctx);
    }
    SslCtxGuard(const SslCtxGuard&) = delete;
    SslCtxGuard& operator=(const SslCtxGuard&) = delete;
};

struct SslGuard {
    SSL* ssl = nullptr;
    explicit SslGuard(SSL* s) : ssl(s) {}
    ~SslGuard() {
        if (ssl) {
            SSL_shutdown(ssl);
            SSL_free(ssl);
        }
    }
    SslGuard(const SslGuard&) = delete;
    SslGuard& operator=(const SslGuard&) = delete;
};

struct SpakeGuard {
    SPAKE2_CTX* ctx = nullptr;
    explicit SpakeGuard(SPAKE2_CTX* c) : ctx(c) {}
    ~SpakeGuard() {
        if (ctx) SPAKE2_CTX_free(ctx);
    }
    SpakeGuard(const SpakeGuard&) = delete;
    SpakeGuard& operator=(const SpakeGuard&) = delete;
};

struct PairingCipherState {
    uint8_t key[16]{};
    uint64_t tx_seq = 0;
    uint64_t rx_seq = 0;

    ~PairingCipherState() {
        OPENSSL_cleanse(key, sizeof(key));
    }
};

void ApplySocketTimeout(int fd, int timeout_ms) {
    if (fd < 0 || timeout_ms <= 0) return;
    struct timeval tv{};
    tv.tv_sec = timeout_ms / 1000;
    tv.tv_usec = (timeout_ms % 1000) * 1000;
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
}

int ConnectTcp(const std::string& host, uint16_t port) {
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
        if (connect(sock, p->ai_addr, p->ai_addrlen) == 0) {
            break;
        }
        close(sock);
        sock = -1;
    }
    freeaddrinfo(res);
    return sock;
}

bool WriteAll(SSL* ssl, const uint8_t* data, size_t len) {
    size_t sent = 0;
    while (sent < len) {
        int n = SSL_write(ssl, data + sent, static_cast<int>(len - sent));
        if (n <= 0) return false;
        sent += static_cast<size_t>(n);
    }
    return true;
}

bool ReadExact(SSL* ssl, uint8_t* data, size_t len) {
    size_t got = 0;
    while (got < len) {
        int n = SSL_read(ssl, data + got, static_cast<int>(len - got));
        if (n <= 0) return false;
        got += static_cast<size_t>(n);
    }
    return true;
}

bool SendPairingPacket(SSL* ssl, uint8_t type, const std::vector<uint8_t>& payload) {
    // Wire framing: [version:1][type:1][payload_len:4 BE] + payload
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
    if (hdr[0] != kPairingPacketVersion) return false;
    *out_type = hdr[1];
    uint32_t be_len = 0;
    std::memcpy(&be_len, hdr + 2, sizeof(be_len));
    uint32_t payload_len = ntohl(be_len);
    if (payload_len > (1024 * 1024)) return false;
    out_payload->resize(payload_len);
    if (payload_len > 0 && !ReadExact(ssl, out_payload->data(), payload_len)) return false;
    return true;
}

void AppendVarint(std::vector<uint8_t>* out, uint64_t v) {
    while (v >= 0x80) {
        out->push_back(static_cast<uint8_t>((v & 0x7F) | 0x80));
        v >>= 7;
    }
    out->push_back(static_cast<uint8_t>(v));
}

bool ReadVarint(const uint8_t* data, size_t len, size_t* pos, uint64_t* out) {
    uint64_t result = 0;
    int shift = 0;
    while (*pos < len && shift <= 63) {
        uint8_t b = data[(*pos)++];
        result |= static_cast<uint64_t>(b & 0x7F) << shift;
        if ((b & 0x80) == 0) {
            *out = result;
            return true;
        }
        shift += 7;
    }
    return false;
}

// AOSP PeerInfo protobuf encoding:
//   field 1 (varint): type (0 = ADB_RSA_PUB_KEY)
//   field 2 (bytes):  data (AOSP android_pubkey_encode payload)
std::vector<uint8_t> EncodePeerInfoProto(const std::vector<uint8_t>& adb_pubkey) {
    std::vector<uint8_t> out;
    out.reserve(4 + adb_pubkey.size());
    out.push_back(0x08); // field 1, wire type 0 (varint)
    AppendVarint(&out, kPeerInfoTypeRsaPubKey);
    out.push_back(0x12); // field 2, wire type 2 (length-delimited)
    AppendVarint(&out, adb_pubkey.size());
    out.insert(out.end(), adb_pubkey.begin(), adb_pubkey.end());
    return out;
}

bool ValidatePeerInfoProto(const std::vector<uint8_t>& plain) {
    size_t pos = 0;
    bool saw_data_field = false;
    while (pos < plain.size()) {
        uint64_t tag = 0;
        if (!ReadVarint(plain.data(), plain.size(), &pos, &tag)) return false;
        const uint32_t field_num = static_cast<uint32_t>(tag >> 3);
        const uint32_t wire_type = static_cast<uint32_t>(tag & 0x7);
        if (wire_type == 0) {
            uint64_t val = 0;
            if (!ReadVarint(plain.data(), plain.size(), &pos, &val)) return false;
        } else if (wire_type == 2) {
            uint64_t length = 0;
            if (!ReadVarint(plain.data(), plain.size(), &pos, &length)) return false;
            if (length > plain.size() - pos) return false;
            if (field_num == 2 && length > 0) saw_data_field = true;
            pos += static_cast<size_t>(length);
        } else {
            return false;
        }
    }
    return saw_data_field;
}

void BuildCounterNonce(uint64_t seq, uint8_t out_nonce[kAeadNonceLen]) {
    std::memset(out_nonce, 0, kAeadNonceLen);
    for (size_t i = 0; i < sizeof(seq) && i < kAeadNonceLen; ++i) {
        out_nonce[i] = static_cast<uint8_t>((seq >> (i * 8)) & 0xFF);
    }
}

bool InitPairingCipher(const uint8_t* spake_key, size_t spake_key_len, PairingCipherState* out) {
    static constexpr uint8_t kHkdfInfo[] = "adb pairing_auth aes-128-gcm key";
    return HKDF(
               out->key,
               sizeof(out->key),
               EVP_sha256(),
               spake_key,
               spake_key_len,
               nullptr,
               0,
               kHkdfInfo,
               sizeof(kHkdfInfo) - 1) == 1;
}

bool SealPairingPayload(
    PairingCipherState* cipher,
    const std::vector<uint8_t>& plain,
    std::vector<uint8_t>* out_wire) {
    const EVP_AEAD* aead = EVP_aead_aes_128_gcm();
    EVP_AEAD_CTX ctx;
    if (!EVP_AEAD_CTX_init(
            &ctx,
            aead,
            cipher->key,
            sizeof(cipher->key),
            EVP_AEAD_DEFAULT_TAG_LENGTH,
            nullptr)) {
        return false;
    }

    uint8_t nonce[kAeadNonceLen];
    BuildCounterNonce(cipher->tx_seq, nonce);
    out_wire->resize(plain.size() + kAeadTagLen);
    size_t out_len = 0;
    const int ok = EVP_AEAD_CTX_seal(
        &ctx,
        out_wire->data(),
        &out_len,
        out_wire->size(),
        nonce,
        sizeof(nonce),
        plain.data(),
        plain.size(),
        nullptr,
        0);
    EVP_AEAD_CTX_cleanup(&ctx);
    if (!ok) return false;
    cipher->tx_seq++;
    out_wire->resize(out_len);
    return true;
}

bool OpenPairingPayload(
    PairingCipherState* cipher,
    const std::vector<uint8_t>& wire,
    std::vector<uint8_t>* out_plain) {
    if (wire.size() < kAeadTagLen) return false;
    const EVP_AEAD* aead = EVP_aead_aes_128_gcm();
    EVP_AEAD_CTX ctx;
    if (!EVP_AEAD_CTX_init(
            &ctx,
            aead,
            cipher->key,
            sizeof(cipher->key),
            EVP_AEAD_DEFAULT_TAG_LENGTH,
            nullptr)) {
        return false;
    }

    uint8_t nonce[kAeadNonceLen];
    BuildCounterNonce(cipher->rx_seq, nonce);
    out_plain->resize(wire.size());
    size_t out_len = 0;
    const int ok = EVP_AEAD_CTX_open(
        &ctx,
        out_plain->data(),
        &out_len,
        out_plain->size(),
        nonce,
        sizeof(nonce),
        wire.data(),
        wire.size(),
        nullptr,
        0);
    EVP_AEAD_CTX_cleanup(&ctx);
    if (!ok) return false;
    cipher->rx_seq++;
    out_plain->resize(out_len);
    return true;
}
#endif

PairingResult Fail(PairingErrorCode code, const char* stage, const std::string& detail) {
    return PairingResult{static_cast<int32_t>(code), stage, detail};
}

} // namespace

PairingResult RunSpake2Pairing(const PairingRequest& req) {
#if !defined(HAVE_BORINGSSL_SPAKE2)
    (void)req;
    LOGE("openssl/spake2.h is not available in this BoringSSL build");
    return Fail(
        PairingErrorCode::kSpake2HeaderMissing,
        "spake2_header",
        "SPAKE2 header unavailable in BoringSSL include tree"
    );
#else
    if (req.pin.size() != 6) {
        return Fail(PairingErrorCode::kInvalidPin, "validate_pin", "Invalid PIN length");
    }

    ScopedFd fd(ConnectTcp(req.host, req.port));
    if (fd.fd < 0) {
        LOGE("TCP connect failed to %s:%u", req.host.c_str(), req.port);
        return Fail(PairingErrorCode::kTcpConnectFailed, "tcp_connect", "TCP connect failed");
    }
    ApplySocketTimeout(fd.fd, req.timeout_ms);

    SslCtxGuard ctx_guard(SSL_CTX_new(TLS_client_method()));
    if (!ctx_guard.ctx) {
        return Fail(PairingErrorCode::kSslCtxFailed, "ssl_ctx", "SSL_CTX_new failed");
    }

    // Wireless ADB pairing uses TLS 1.3 with ALPN "adb-tls-pairing" and TOFU/unverified peer cert.
    SSL_CTX_set_min_proto_version(ctx_guard.ctx, TLS1_3_VERSION);
    SSL_CTX_set_verify(ctx_guard.ctx, SSL_VERIFY_NONE, nullptr);
    SSL_CTX_set_alpn_protos(ctx_guard.ctx, kAlpnPairingProto, sizeof(kAlpnPairingProto) - 1);

    SslGuard ssl_guard(SSL_new(ctx_guard.ctx));
    if (!ssl_guard.ssl) {
        return Fail(PairingErrorCode::kSslNewFailed, "ssl_new", "SSL_new failed");
    }
    SSL_set_fd(ssl_guard.ssl, fd.fd);

    if (SSL_connect(ssl_guard.ssl) <= 0) {
        unsigned long err = ERR_get_error();
        char buf[256];
        ERR_error_string_n(err, buf, sizeof(buf));
        LOGE("SSL_connect failed: %s", buf);
        return Fail(
            PairingErrorCode::kTlsHandshakeFailed,
            "tls_handshake",
            std::string("TLS handshake failed: ") + buf
        );
    }

    // Export keying material per AOSP adb pairing_auth ("adb-label").
    static constexpr char kLabel[] = "adb-label";
    uint8_t ekms[64]{};
    if (SSL_export_keying_material(
            ssl_guard.ssl,
            ekms,
            sizeof(ekms),
            kLabel,
            sizeof(kLabel) - 1,
            nullptr,
            0,
            0) != 1) {
        LOGE("SSL_export_keying_material failed");
        return Fail(PairingErrorCode::kKeyExportFailed, "ekm_export", "Keying material export failed");
    }

    static const uint8_t kClientName[] = "adb client";
    static const uint8_t kServerName[] = "adb server";

    std::vector<uint8_t> pw(sizeof(ekms) + req.pin.size());
    std::memcpy(pw.data(), ekms, sizeof(ekms));
    std::memcpy(pw.data() + sizeof(ekms), req.pin.data(), req.pin.size());
    OPENSSL_cleanse(ekms, sizeof(ekms));

    SpakeGuard spake_guard(SPAKE2_CTX_new(
        spake2_role_alice,
        kClientName, sizeof(kClientName) - 1,
        kServerName, sizeof(kServerName) - 1));
    if (!spake_guard.ctx) {
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kSpake2CtxFailed, "spake2_ctx", "SPAKE2_CTX_new failed");
    }

    uint8_t our_msg[SPAKE2_MAX_MSG_SIZE]{};
    size_t our_msg_len = 0;
    if (SPAKE2_generate_msg(
            spake_guard.ctx,
            our_msg,
            &our_msg_len,
            sizeof(our_msg),
            pw.data(),
            pw.size()) != 1) {
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kSpake2GenFailed, "spake2_gen", "SPAKE2_generate_msg failed");
    }

    std::vector<uint8_t> send_msg(our_msg, our_msg + our_msg_len);
    OPENSSL_cleanse(our_msg, sizeof(our_msg));
    if (!SendPairingPacket(ssl_guard.ssl, kMsgSpake2Msg, send_msg)) {
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kSendSpake2Failed, "spake2_send", "Failed sending SPAKE2 message");
    }

    uint8_t peer_type = 0;
    std::vector<uint8_t> peer_msg;
    if (!RecvPairingPacket(ssl_guard.ssl, &peer_type, &peer_msg) || peer_type != kMsgSpake2Msg) {
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kRecvSpake2Failed, "spake2_recv", "Failed receiving SPAKE2 reply");
    }

    uint8_t key[SPAKE2_MAX_KEY_SIZE]{};
    size_t key_len = 0;
    if (SPAKE2_process_msg(
            spake_guard.ctx,
            key,
            &key_len,
            sizeof(key),
            peer_msg.data(),
            peer_msg.size()) != 1) {
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(
            PairingErrorCode::kSpake2ProcessFailed,
            "spake2_process",
            "SPAKE2_process_msg failed (wrong PIN or handshake mismatch)"
        );
    }

    PairingCipherState cipher;
    if (!InitPairingCipher(key, key_len, &cipher)) {
        OPENSSL_cleanse(key, sizeof(key));
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kAeadFailed, "hkdf_derive", "HKDF-SHA256 AEAD key derivation failed");
    }

    const std::vector<uint8_t> plain_peer_info = EncodePeerInfoProto(req.adb_pubkey);
    std::vector<uint8_t> encrypted_peer_info;
    if (!SealPairingPayload(&cipher, plain_peer_info, &encrypted_peer_info)) {
        OPENSSL_cleanse(key, sizeof(key));
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kAeadFailed, "peer_info_encrypt", "AEAD encryption of PeerInfo failed");
    }

    if (!SendPairingPacket(ssl_guard.ssl, kMsgPeerInfo, encrypted_peer_info)) {
        OPENSSL_cleanse(key, sizeof(key));
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kSendPeerInfoFailed, "peer_info_send", "Failed sending PeerInfo");
    }

    uint8_t reply_type = 0;
    std::vector<uint8_t> reply_wire;
    if (!RecvPairingPacket(ssl_guard.ssl, &reply_type, &reply_wire) || reply_type != kMsgPeerInfo) {
        OPENSSL_cleanse(key, sizeof(key));
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kRecvPeerInfoFailed, "peer_info_recv", "Failed receiving PeerInfo reply");
    }

    std::vector<uint8_t> reply_plain;
    if (!OpenPairingPayload(&cipher, reply_wire, &reply_plain) || !ValidatePeerInfoProto(reply_plain)) {
        OPENSSL_cleanse(key, sizeof(key));
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(
            PairingErrorCode::kAeadFailed,
            "peer_info_decrypt",
            "PeerInfo AEAD decrypt or protobuf validation failed"
        );
    }

    LOGI("SPAKE2 + AEAD PeerInfo exchange completed for %s:%u", req.host.c_str(), req.port);

    OPENSSL_cleanse(key, sizeof(key));
    OPENSSL_cleanse(pw.data(), pw.size());
    return PairingResult{static_cast<int32_t>(PairingErrorCode::kOk), "ok", "OK"};
#endif
}

} // namespace adb::pairing