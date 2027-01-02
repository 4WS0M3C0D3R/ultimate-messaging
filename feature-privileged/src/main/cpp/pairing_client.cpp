#include "pairing_client.h"

#include <android/log.h>
#include <arpa/inet.h>
#include <errno.h>
#include <netdb.h>
#include <openssl/aead.h>
#include <openssl/bio.h>
#include <openssl/bn.h>
#include <openssl/crypto.h>
#include <openssl/curve25519.h>
#include <openssl/ec.h>
#include <openssl/err.h>
#include <openssl/evp.h>
#include <openssl/hkdf.h>
#include <openssl/hmac.h>
#include <openssl/obj_mac.h>
#include <openssl/pem.h>
#include <openssl/sha.h>
#include <openssl/ssl.h>
#include <openssl/x509.h>
#if defined(__has_include)
#if __has_include(<openssl/spake2.h>)
#include <openssl/spake2.h>
#endif
#endif
#if defined(HAVE_AOSP_PAIRING_AUTH) && (HAVE_AOSP_PAIRING_AUTH == 1)
#include "adb/pairing/pairing_auth.h"
#endif
#include <sys/socket.h>
#include <sys/time.h>
#include <unistd.h>
#include <algorithm>
#include <array>
#include <cstdint>
#include <cstdio>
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
constexpr uint32_t kMaxPairingPayloadBytes = 65536;

constexpr uint8_t kMsgSpake2Msg = 0;
constexpr uint8_t kMsgPeerInfo = 1;
constexpr uint64_t kPeerInfoTypeRsaPubKey = 0;

uint32_t ToBe32(uint32_t v) {
    uint8_t b[4]{
        static_cast<uint8_t>((v >> 24) & 0xFF),
        static_cast<uint8_t>((v >> 16) & 0xFF),
        static_cast<uint8_t>((v >> 8) & 0xFF),
        static_cast<uint8_t>(v & 0xFF),
    };
    uint32_t out = 0;
    std::memcpy(&out, b, sizeof(out));
    return out;
}

uint32_t FromBe32(const uint8_t* b) {
    return (static_cast<uint32_t>(b[0]) << 24) |
           (static_cast<uint32_t>(b[1]) << 16) |
           (static_cast<uint32_t>(b[2]) << 8) |
           static_cast<uint32_t>(b[3]);
}

std::string HexPreview(const uint8_t* data, size_t len, size_t max_bytes = 32) {
    const size_t n = std::min(len, max_bytes);
    std::string out;
    out.reserve(n * 2 + 4);
    static constexpr char kHex[] = "0123456789abcdef";
    for (size_t i = 0; i < n; ++i) {
        out.push_back(kHex[(data[i] >> 4) & 0xF]);
        out.push_back(kHex[data[i] & 0xF]);
    }
    if (len > max_bytes) out += "...";
    return out;
}

const char* SslErrName(int ssl_err) {
    switch (ssl_err) {
        case SSL_ERROR_NONE: return "SSL_ERROR_NONE";
        case SSL_ERROR_SSL: return "SSL_ERROR_SSL";
        case SSL_ERROR_WANT_READ: return "SSL_ERROR_WANT_READ";
        case SSL_ERROR_WANT_WRITE: return "SSL_ERROR_WANT_WRITE";
        case SSL_ERROR_SYSCALL: return "SSL_ERROR_SYSCALL";
        case SSL_ERROR_ZERO_RETURN: return "SSL_ERROR_ZERO_RETURN";
        default: return "SSL_ERROR_OTHER";
    }
}

void DrainCryptoErrors(const char* context) {
    int count = 0;
    while (unsigned long err = ERR_get_error()) {
        char err_buf[256]{};
        ERR_error_string_n(err, err_buf, sizeof(err_buf));
        LOGE("%s ERR[%d]: 0x%lx %s", context, count++, err, err_buf);
    }
    if (count == 0) {
        LOGE("%s ERR: (error queue empty)", context);
    }
}

std::string FormatSslFailure(const char* op, SSL* ssl, int ret) {
    const int ssl_err = SSL_get_error(ssl, ret);
    const int saved_errno = errno;
    const unsigned long crypto_err = ERR_peek_last_error();
    char err_buf[256]{};
    if (crypto_err != 0) {
        ERR_error_string_n(crypto_err, err_buf, sizeof(err_buf));
    }
    char summary[512]{};
    std::snprintf(
        summary, sizeof(summary),
        "%s failed: ret=%d ssl_err=%d(%s) errno=%d(%s) crypto=0x%lx(%s)",
        op, ret, ssl_err, SslErrName(ssl_err),
        saved_errno, std::strerror(saved_errno),
        crypto_err, err_buf);
    LOGE("%s", summary);
    ERR_clear_error();
    return std::string(summary);
}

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
        if (ssl) SSL_free(ssl);
    }
    SslGuard(const SslGuard&) = delete;
    SslGuard& operator=(const SslGuard&) = delete;
};

#if !defined(HAVE_AOSP_PAIRING_AUTH) || (HAVE_AOSP_PAIRING_AUTH == 0)
struct PairingCipherState {
    uint8_t key[16]{};
    uint64_t tx_seq = 0;
    uint64_t rx_seq = 0;

    ~PairingCipherState() { OPENSSL_cleanse(key, sizeof(key)); }
};
#endif

void ApplySocketTimeout(int fd, int timeout_ms) {
    if (fd < 0 || timeout_ms <= 0) return;
    struct timeval tv{};
    tv.tv_sec = timeout_ms / 1000;
    tv.tv_usec = (timeout_ms % 1000) * 1000;
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
    LOGI("Socket timeout set to %d ms (fd=%d)", timeout_ms, fd);
}

int ConnectTcp(const std::string& host, uint16_t port, std::string* out_err) {
    struct addrinfo hints{};
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_STREAM;

    std::string port_str = std::to_string(port);
    struct addrinfo* res = nullptr;
    int gai = getaddrinfo(host.c_str(), port_str.c_str(), &hints, &res);
    if (gai != 0 || !res) {
        if (out_err) *out_err = std::string("getaddrinfo failed: ") + gai_strerror(gai);
        LOGE("getaddrinfo(%s:%u) failed: %s", host.c_str(), port, gai_strerror(gai));
        return -1;
    }

    int sock = -1;
    int last_errno = 0;
    for (struct addrinfo* p = res; p != nullptr; p = p->ai_next) {
        sock = socket(p->ai_family, p->ai_socktype, p->ai_protocol);
        if (sock < 0) {
            last_errno = errno;
            continue;
        }
        if (connect(sock, p->ai_addr, p->ai_addrlen) == 0) {
            LOGI("TCP connected to %s:%u (fd=%d family=%d)", host.c_str(), port, sock, p->ai_family);
            break;
        }
        last_errno = errno;
        close(sock);
        sock = -1;
    }
    freeaddrinfo(res);
    if (sock < 0 && out_err) {
        *out_err = std::string("connect failed: errno=") + std::to_string(last_errno) +
                   " (" + std::strerror(last_errno) + ")";
    }
    return sock;
}

bool WriteAll(SSL* ssl, const uint8_t* data, size_t len, std::string* out_err) {
    size_t sent = 0;
    while (sent < len) {
        errno = 0;
        int n = SSL_write(ssl, data + sent, static_cast<int>(len - sent));
        if (n <= 0) {
            std::string e = FormatSslFailure("SSL_write", ssl, n);
            if (out_err) *out_err = e;
            return false;
        }
        sent += static_cast<size_t>(n);
    }
    return true;
}

bool ReadExact(SSL* ssl, uint8_t* data, size_t len, std::string* out_err) {
    size_t got = 0;
    while (got < len) {
        errno = 0;
        int n = SSL_read(ssl, data + got, static_cast<int>(len - got));
        if (n <= 0) {
            std::string e = FormatSslFailure("SSL_read", ssl, n);
            if (out_err) *out_err = e;
            return false;
        }
        got += static_cast<size_t>(n);
    }
    return true;
}

bool SendPairingPacket(
    SSL* ssl,
    uint8_t type,
    const std::vector<uint8_t>& payload,
    std::string* out_err) {
    if (payload.size() > kMaxPairingPayloadBytes) {
        if (out_err) *out_err = "payload too large: " + std::to_string(payload.size());
        LOGE("SendPairingPacket payload too large: %zu", payload.size());
        return false;
    }
    const uint32_t payload_len = static_cast<uint32_t>(payload.size());
    uint8_t hdr[6];
    hdr[0] = kPairingPacketVersion;
    hdr[1] = type;
    const uint32_t be_len = ToBe32(payload_len);
    std::memcpy(hdr + 2, &be_len, sizeof(be_len));

    LOGI("TX packet: ver=%u type=%u len=%u hdr=%s payload=%s",
         hdr[0], hdr[1], payload_len,
         HexPreview(hdr, sizeof(hdr), 6).c_str(),
         HexPreview(payload.data(), payload.size(), 32).c_str());

    if (!WriteAll(ssl, hdr, sizeof(hdr), out_err)) return false;
    if (!payload.empty() && !WriteAll(ssl, payload.data(), payload.size(), out_err)) return false;
    return true;
}

bool RecvPairingPacket(
    SSL* ssl,
    uint8_t* out_type,
    std::vector<uint8_t>* out_payload,
    std::string* out_err) {
    uint8_t hdr[6];
    if (!ReadExact(ssl, hdr, sizeof(hdr), out_err)) return false;

    const uint32_t payload_len = FromBe32(hdr + 2);
    LOGI("RX header: ver=%u type=%u len_be=%u raw=%s",
         hdr[0], hdr[1], payload_len, HexPreview(hdr, sizeof(hdr), 6).c_str());

    if (hdr[0] != kPairingPacketVersion) {
        if (out_err) *out_err = "bad pairing packet version: " + std::to_string(hdr[0]);
        LOGE("Unexpected pairing packet version: %u", hdr[0]);
        return false;
    }
    *out_type = hdr[1];
    if (payload_len > kMaxPairingPayloadBytes) {
        if (out_err) *out_err = "RX payload too large: " + std::to_string(payload_len);
        LOGE("Pairing packet payload too large: %u", payload_len);
        return false;
    }
    out_payload->resize(payload_len);
    if (payload_len > 0 && !ReadExact(ssl, out_payload->data(), payload_len, out_err)) return false;

    LOGI("RX payload: type=%u len=%u preview=%s tail=%s",
         *out_type, payload_len,
         HexPreview(out_payload->data(), out_payload->size(), 32).c_str(),
         payload_len >= 16
             ? HexPreview(out_payload->data() + payload_len - 16, 16, 16).c_str()
             : "");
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

std::vector<uint8_t> EncodePeerInfoProto(const std::vector<uint8_t>& adb_pubkey) {
    std::vector<uint8_t> out;
    out.reserve(4 + adb_pubkey.size());
    out.push_back(0x08);
    AppendVarint(&out, kPeerInfoTypeRsaPubKey);
    out.push_back(0x12);
    AppendVarint(&out, adb_pubkey.size());
    out.insert(out.end(), adb_pubkey.begin(), adb_pubkey.end());
    return out;
}

bool ValidatePeerInfoProto(const std::vector<uint8_t>& plain) {
    size_t pos = 0;
    bool saw_data_field = false;
    while (pos < plain.size()) {
        uint64_t tag = 0;
        if (!ReadVarint(plain.data(), plain.size(), &pos, &tag)) {
            LOGE("PeerInfo protobuf: failed reading tag at pos=%zu", pos);
            return false;
        }
        const uint32_t field_num = static_cast<uint32_t>(tag >> 3);
        const uint32_t wire_type = static_cast<uint32_t>(tag & 0x7);
        if (wire_type == 0) {
            uint64_t val = 0;
            if (!ReadVarint(plain.data(), plain.size(), &pos, &val)) {
                LOGE("PeerInfo protobuf: failed reading varint field=%u", field_num);
                return false;
            }
            LOGI("PeerInfo protobuf: field=%u varint=%llu", field_num, static_cast<unsigned long long>(val));
        } else if (wire_type == 2) {
            uint64_t length = 0;
            if (!ReadVarint(plain.data(), plain.size(), &pos, &length) || length > plain.size() - pos) {
                LOGE("PeerInfo protobuf: bad len field=%u len=%llu remaining=%zu",
                     field_num, static_cast<unsigned long long>(length), plain.size() - pos);
                return false;
            }
            LOGI("PeerInfo protobuf: field=%u bytes_len=%llu", field_num, static_cast<unsigned long long>(length));
            if (field_num == 2 && length > 0) saw_data_field = true;
            pos += static_cast<size_t>(length);
        } else {
            LOGE("PeerInfo protobuf: unexpected wire_type=%u field=%u", wire_type, field_num);
            return false;
        }
    }
    return saw_data_field;
}

#if !defined(HAVE_AOSP_PAIRING_AUTH) || (HAVE_AOSP_PAIRING_AUTH == 0)
void BuildCounterNonce(uint64_t seq, uint8_t out_nonce[kAeadNonceLen]) {
    std::memset(out_nonce, 0, kAeadNonceLen);
    for (size_t i = 0; i < sizeof(seq) && i < kAeadNonceLen; ++i) {
        out_nonce[i] = static_cast<uint8_t>((seq >> (i * 8)) & 0xFF);
    }
}

bool InitPairingCipher(const uint8_t* spake_key, size_t spake_key_len, PairingCipherState* out) {
    static constexpr uint8_t kHkdfInfo[] = "adb pairing_auth aes-128-gcm key";
    int ok = HKDF(
        out->key, sizeof(out->key), EVP_sha256(),
        spake_key, spake_key_len, nullptr, 0,
        kHkdfInfo, sizeof(kHkdfInfo) - 1);
    LOGI("InitPairingCipher HKDF ok=%d (spake_key_len=%zu key=%s)",
         ok, spake_key_len, HexPreview(out->key, sizeof(out->key), 8).c_str());
    return ok == 1;
}

bool SealPairingPayload(
    PairingCipherState* cipher,
    const std::vector<uint8_t>& plain,
    std::vector<uint8_t>* out_wire) {
    const EVP_AEAD* aead = EVP_aead_aes_128_gcm();
    EVP_AEAD_CTX ctx;
    if (!EVP_AEAD_CTX_init(&ctx, aead, cipher->key, sizeof(cipher->key), EVP_AEAD_DEFAULT_TAG_LENGTH, nullptr)) {
        DrainCryptoErrors("EVP_AEAD_CTX_init(seal)");
        return false;
    }
    uint8_t nonce[kAeadNonceLen];
    BuildCounterNonce(cipher->tx_seq, nonce);
    out_wire->resize(plain.size() + kAeadTagLen);
    size_t out_len = 0;
    const int ok = EVP_AEAD_CTX_seal(
        &ctx, out_wire->data(), &out_len, out_wire->size(),
        nonce, sizeof(nonce), plain.data(), plain.size(), nullptr, 0);
    EVP_AEAD_CTX_cleanup(&ctx);
    if (!ok) {
        LOGE("EVP_AEAD_CTX_seal failed (tx_seq=%llu plain_len=%zu)",
             static_cast<unsigned long long>(cipher->tx_seq), plain.size());
        DrainCryptoErrors("EVP_AEAD_CTX_seal");
        return false;
    }
    cipher->tx_seq++;
    out_wire->resize(out_len);
    return true;
}

bool OpenPairingPayload(
    PairingCipherState* cipher,
    const std::vector<uint8_t>& wire,
    std::vector<uint8_t>* out_plain) {
    if (wire.size() < kAeadTagLen) {
        LOGE("OpenPairingPayload: wire too short (%zu)", wire.size());
        return false;
    }
    const EVP_AEAD* aead = EVP_aead_aes_128_gcm();
    EVP_AEAD_CTX ctx;
    if (!EVP_AEAD_CTX_init(&ctx, aead, cipher->key, sizeof(cipher->key), EVP_AEAD_DEFAULT_TAG_LENGTH, nullptr)) {
        DrainCryptoErrors("EVP_AEAD_CTX_init(open)");
        return false;
    }
    uint8_t nonce[kAeadNonceLen];
    BuildCounterNonce(cipher->rx_seq, nonce);
    out_plain->resize(wire.size());
    size_t out_len = 0;
    const int ok = EVP_AEAD_CTX_open(
        &ctx, out_plain->data(), &out_len, out_plain->size(),
        nonce, sizeof(nonce), wire.data(), wire.size(), nullptr, 0);
    EVP_AEAD_CTX_cleanup(&ctx);
    if (!ok) {
        LOGE("EVP_AEAD_CTX_open failed (tx_seq=%llu rx_seq=%llu wire_len=%zu ct_len=%zu head=%s tail=%s)",
             static_cast<unsigned long long>(cipher->tx_seq),
             static_cast<unsigned long long>(cipher->rx_seq),
             wire.size(),
             wire.size() - kAeadTagLen,
             HexPreview(wire.data(), wire.size(), 16).c_str(),
             HexPreview(wire.data() + wire.size() - kAeadTagLen, kAeadTagLen, 16).c_str());
        DrainCryptoErrors("EVP_AEAD_CTX_open");
        return false;
    }
    cipher->rx_seq++;
    out_plain->resize(out_len);
    return true;
}
#endif

PairingResult Fail(PairingErrorCode code, const char* stage, const std::string& detail) {
    LOGE("Pairing FAIL: code=%d stage=%s detail=%s",
         static_cast<int>(code), stage, detail.c_str());
    return PairingResult{static_cast<int32_t>(code), stage, detail};
}

} // namespace

PairingResult RunSpake2Pairing(const PairingRequest& req) {
#if defined(HAVE_BORINGSSL_SPAKE2) && (HAVE_BORINGSSL_SPAKE2 == 0)
    LOGE("Pairing FAIL: HAVE_BORINGSSL_SPAKE2=0 forced by build system");
    return Fail(PairingErrorCode::kSpake2HeaderMissing, "spake2_ctx",
                "HAVE_BORINGSSL_SPAKE2=0; remove -DHAVE_BORINGSSL_SPAKE2=0 to use BoringSSL SPAKE2 from curve25519.h");
#endif

    LOGI("START pairing %s:%u pinLen=%zu pubkeyLen=%zu timeoutMs=%d (aosp_pairing_auth=%d)",
         req.host.c_str(), req.port, req.pin.size(), req.adb_pubkey.size(), req.timeout_ms,
#if defined(HAVE_AOSP_PAIRING_AUTH) && (HAVE_AOSP_PAIRING_AUTH == 1)
         1
#else
         0
#endif
    );

    if (req.pin.size() != 6) {
        return Fail(PairingErrorCode::kInvalidPin, "validate_pin", "Invalid PIN length");
    }
    if (req.host.empty() || req.port == 0 || req.adb_pubkey.empty()) {
        return Fail(PairingErrorCode::kInvalidArgs, "validate_args", "Missing host, port, or pubkey");
    }

    std::string io_err;
    ScopedFd fd(ConnectTcp(req.host, req.port, &io_err));
    if (fd.fd < 0) {
        return Fail(PairingErrorCode::kTcpConnectFailed, "tcp_connect", io_err.empty() ? "TCP connect failed" : io_err);
    }
    ApplySocketTimeout(fd.fd, req.timeout_ms);

    SslCtxGuard ctx_guard(SSL_CTX_new(TLS_client_method()));
    if (!ctx_guard.ctx) {
        return Fail(PairingErrorCode::kSslCtxFailed, "ssl_ctx", "SSL_CTX_new failed");
    }
    if (SSL_CTX_set_min_proto_version(ctx_guard.ctx, TLS1_3_VERSION) != 1) {
        return Fail(PairingErrorCode::kSslCtxFailed, "ssl_tls13", "SSL_CTX_set_min_proto_version failed");
    }
    SSL_CTX_set_verify(ctx_guard.ctx, SSL_VERIFY_NONE, nullptr);
    if (SSL_CTX_set_alpn_protos(ctx_guard.ctx, kAlpnPairingProto, sizeof(kAlpnPairingProto) - 1) != 0) {
        return Fail(PairingErrorCode::kSslCtxFailed, "ssl_alpn", "SSL_CTX_set_alpn_protos failed");
    }

    if (req.client_cert_pem.empty() || req.client_key_pem.empty()) {
        return Fail(PairingErrorCode::kSslCtxFailed, "ssl_client_cert", "Missing client cert or private key");
    }

    BIO* cert_bio = BIO_new_mem_buf(req.client_cert_pem.data(), static_cast<int>(req.client_cert_pem.size()));
    X509* client_cert = cert_bio ? PEM_read_bio_X509(cert_bio, nullptr, nullptr, nullptr) : nullptr;
    if (!client_cert || SSL_CTX_use_certificate(ctx_guard.ctx, client_cert) != 1) {
        unsigned long err = ERR_get_error();
        char err_buf[256]{};
        if (err != 0) ERR_error_string_n(err, err_buf, sizeof(err_buf));
        ERR_clear_error();
        if (client_cert) X509_free(client_cert);
        if (cert_bio) BIO_free(cert_bio);
        std::string msg = "SSL_CTX_use_certificate failed";
        if (err != 0) {
            msg += ": ";
            msg += err_buf;
        }
        return Fail(PairingErrorCode::kSslCtxFailed, "ssl_use_cert", msg);
    }
    X509_free(client_cert);
    BIO_free(cert_bio);

    BIO* key_bio = BIO_new_mem_buf(req.client_key_pem.data(), static_cast<int>(req.client_key_pem.size()));
    EVP_PKEY* client_key = key_bio ? PEM_read_bio_PrivateKey(key_bio, nullptr, nullptr, nullptr) : nullptr;
    if (!client_key || SSL_CTX_use_PrivateKey(ctx_guard.ctx, client_key) != 1) {
        if (client_key) EVP_PKEY_free(client_key);
        if (key_bio) BIO_free(key_bio);
        return Fail(PairingErrorCode::kSslCtxFailed, "ssl_use_key", "SSL_CTX_use_PrivateKey failed");
    }
    if (SSL_CTX_check_private_key(ctx_guard.ctx) != 1) {
        EVP_PKEY_free(client_key);
        BIO_free(key_bio);
        return Fail(PairingErrorCode::kSslCtxFailed, "ssl_check_key", "Client cert/key mismatch");
    }
    EVP_PKEY_free(client_key);
    BIO_free(key_bio);

    SslGuard ssl_guard(SSL_new(ctx_guard.ctx));
    if (!ssl_guard.ssl) {
        return Fail(PairingErrorCode::kSslNewFailed, "ssl_new", "SSL_new failed");
    }
    SSL_set_fd(ssl_guard.ssl, fd.fd);
    ERR_clear_error();

    int connect_ret = SSL_connect(ssl_guard.ssl);
    if (connect_ret <= 0) {
        return Fail(PairingErrorCode::kTlsHandshakeFailed, "tls_handshake",
                    FormatSslFailure("SSL_connect", ssl_guard.ssl, connect_ret));
    }

    const unsigned char* alpn_ptr = nullptr;
    unsigned int alpn_len = 0;
    SSL_get0_alpn_selected(ssl_guard.ssl, &alpn_ptr, &alpn_len);
    LOGI("TLS OK: proto=%s cipher=%s alpn=%.*s",
         SSL_get_version(ssl_guard.ssl),
         SSL_get_cipher_name(ssl_guard.ssl),
         (alpn_ptr && alpn_len > 0) ? static_cast<int>(alpn_len) : 4,
         (alpn_ptr && alpn_len > 0) ? reinterpret_cast<const char*>(alpn_ptr) : "none");

    static constexpr char kLabel[] = "adb-label";
    uint8_t ekms[64]{};
    if (SSL_export_keying_material(
            ssl_guard.ssl, ekms, sizeof(ekms),
            kLabel, sizeof(kLabel), nullptr, 0, 0) != 1) {
        return Fail(PairingErrorCode::kKeyExportFailed, "ekm_export",
                    FormatSslFailure("SSL_export_keying_material", ssl_guard.ssl, 0));
    }
    LOGI("EKM exported (%zu bytes): %s", sizeof(ekms), HexPreview(ekms, sizeof(ekms), 8).c_str());

    std::vector<uint8_t> pw(sizeof(ekms) + req.pin.size());
    std::memcpy(pw.data(), ekms, sizeof(ekms));
    std::memcpy(pw.data() + sizeof(ekms), req.pin.data(), req.pin.size());
    OPENSSL_cleanse(ekms, sizeof(ekms));
    LOGI("SPAKE2 pw layout=ekm||pin total_len=%zu", pw.size());

#if defined(HAVE_AOSP_PAIRING_AUTH) && (HAVE_AOSP_PAIRING_AUTH == 1)
    PairingAuthCtx* auth_ctx = pairing_auth_client_new(pw.data(), pw.size());
    OPENSSL_cleanse(pw.data(), pw.size());
    if (!auth_ctx) {
        return Fail(PairingErrorCode::kSpake2CtxFailed, "spake2_ctx", "pairing_auth_client_new failed");
    }

    const size_t msg_len = pairing_auth_msg_size(auth_ctx);
    std::vector<uint8_t> our_msg(msg_len);
    pairing_auth_get_spake2_msg(auth_ctx, our_msg.data());

    io_err.clear();
    if (!SendPairingPacket(ssl_guard.ssl, kMsgSpake2Msg, our_msg, &io_err)) {
        pairing_auth_destroy(auth_ctx);
        return Fail(PairingErrorCode::kSendSpake2Failed, "spake2_send",
                    io_err.empty() ? "Failed sending PAKE message" : io_err);
    }

    uint8_t peer_type = 0;
    std::vector<uint8_t> peer_msg;
    io_err.clear();
    if (!RecvPairingPacket(ssl_guard.ssl, &peer_type, &peer_msg, &io_err)) {
        pairing_auth_destroy(auth_ctx);
        return Fail(PairingErrorCode::kRecvSpake2Failed, "spake2_recv",
                    io_err.empty() ? "Failed receiving PAKE reply" : io_err);
    }
    if (peer_type != kMsgSpake2Msg) {
        pairing_auth_destroy(auth_ctx);
        return Fail(PairingErrorCode::kRecvSpake2Failed, "spake2_recv",
                    "Unexpected peer packet type: " + std::to_string(peer_type));
    }

    if (!pairing_auth_init_cipher(auth_ctx, peer_msg.data(), peer_msg.size())) {
        pairing_auth_destroy(auth_ctx);
        return Fail(PairingErrorCode::kSpake2ProcessFailed, "spake2_process", "pairing_auth_init_cipher failed");
    }

    const std::vector<uint8_t> plain_peer_info = EncodePeerInfoProto(req.adb_pubkey);
    std::vector<uint8_t> encrypted_peer_info(pairing_auth_safe_encrypted_size(auth_ctx, plain_peer_info.size()));
    size_t enc_len = 0;
    if (!pairing_auth_encrypt(auth_ctx, plain_peer_info.data(), plain_peer_info.size(),
                              encrypted_peer_info.data(), &enc_len)) {
        pairing_auth_destroy(auth_ctx);
        DrainCryptoErrors("pairing_auth_encrypt");
        return Fail(PairingErrorCode::kAeadFailed, "peer_info_encrypt", "AEAD encryption of PeerInfo failed");
    }
    encrypted_peer_info.resize(enc_len);

    io_err.clear();
    if (!SendPairingPacket(ssl_guard.ssl, kMsgPeerInfo, encrypted_peer_info, &io_err)) {
        pairing_auth_destroy(auth_ctx);
        return Fail(PairingErrorCode::kSendPeerInfoFailed, "peer_info_send",
                    io_err.empty() ? "Failed sending PeerInfo" : io_err);
    }

    uint8_t reply_type = 0;
    std::vector<uint8_t> reply_wire;
    io_err.clear();
    if (!RecvPairingPacket(ssl_guard.ssl, &reply_type, &reply_wire, &io_err)) {
        pairing_auth_destroy(auth_ctx);
        return Fail(PairingErrorCode::kRecvPeerInfoFailed, "peer_info_recv",
                    io_err.empty() ? "Failed receiving PeerInfo reply" : io_err);
    }
    if (reply_type != kMsgPeerInfo) {
        pairing_auth_destroy(auth_ctx);
        return Fail(PairingErrorCode::kRecvPeerInfoFailed, "peer_info_recv",
                    "Unexpected PeerInfo reply type: " + std::to_string(reply_type));
    }

    std::vector<uint8_t> reply_plain(pairing_auth_safe_decrypted_size(auth_ctx, reply_wire.data(), reply_wire.size()));
    size_t dec_len = 0;
    if (!pairing_auth_decrypt(auth_ctx, reply_wire.data(), reply_wire.size(),
                              reply_plain.data(), &dec_len)) {
        pairing_auth_destroy(auth_ctx);
        DrainCryptoErrors("pairing_auth_decrypt");
        return Fail(PairingErrorCode::kAeadFailed, "peer_info_decrypt",
                    "PeerInfo AEAD decrypt failed");
    }
    reply_plain.resize(dec_len);
    pairing_auth_destroy(auth_ctx);

    if (!ValidatePeerInfoProto(reply_plain)) {
        OPENSSL_cleanse(reply_plain.data(), reply_plain.size());
        return Fail(PairingErrorCode::kAeadFailed, "peer_info_decrypt",
                    "PeerInfo protobuf validation failed");
    }

    LOGI("AOSP pairing_auth PAKE + AEAD PeerInfo exchange completed for %s:%u", req.host.c_str(), req.port);
    OPENSSL_cleanse(reply_plain.data(), reply_plain.size());
    return PairingResult{static_cast<int32_t>(PairingErrorCode::kOk), "ok", "OK"};
#else
    static constexpr uint8_t kClientName[] = "adb pair client";
    static constexpr uint8_t kServerName[] = "adb pair server";
    SPAKE2_CTX* ctx = SPAKE2_CTX_new(
        spake2_role_alice,
        kClientName, sizeof(kClientName) - 1,
        kServerName, sizeof(kServerName) - 1);
    if (!ctx) {
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kSpake2CtxFailed, "spake2_ctx", "SPAKE2_CTX_new failed");
    }

    uint8_t our_msg_buf[SPAKE2_MAX_MSG_SIZE]{};
    size_t our_msg_len = 0;
    if (!SPAKE2_generate_msg(ctx, our_msg_buf, &our_msg_len, sizeof(our_msg_buf), pw.data(), pw.size())) {
        SPAKE2_CTX_free(ctx);
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kSpake2GenFailed, "spake2_gen", "SPAKE2_generate_msg failed");
    }
    std::vector<uint8_t> our_msg(our_msg_buf, our_msg_buf + our_msg_len);
    OPENSSL_cleanse(our_msg_buf, sizeof(our_msg_buf));

    io_err.clear();
    if (!SendPairingPacket(ssl_guard.ssl, kMsgSpake2Msg, our_msg, &io_err)) {
        SPAKE2_CTX_free(ctx);
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kSendSpake2Failed, "spake2_send",
                    io_err.empty() ? "Failed sending PAKE message" : io_err);
    }

    uint8_t peer_type = 0;
    std::vector<uint8_t> peer_msg;
    io_err.clear();
    if (!RecvPairingPacket(ssl_guard.ssl, &peer_type, &peer_msg, &io_err)) {
        SPAKE2_CTX_free(ctx);
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kRecvSpake2Failed, "spake2_recv",
                    io_err.empty() ? "Failed receiving PAKE reply" : io_err);
    }
    if (peer_type != kMsgSpake2Msg) {
        SPAKE2_CTX_free(ctx);
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kRecvSpake2Failed, "spake2_recv",
                    "Unexpected peer packet type: " + std::to_string(peer_type));
    }

    std::array<uint8_t, SPAKE2_MAX_KEY_SIZE> key{};
    size_t key_len = 0;
    if (!SPAKE2_process_msg(ctx, key.data(), &key_len, key.size(), peer_msg.data(), peer_msg.size()) ||
        key_len == 0) {
        SPAKE2_CTX_free(ctx);
        OPENSSL_cleanse(key.data(), key.size());
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kSpake2ProcessFailed, "spake2_process", "SPAKE2_process_msg failed");
    }
    SPAKE2_CTX_free(ctx);
    LOGI("SPAKE2_process_msg OK: key_len=%zu", key_len);

    PairingCipherState cipher;
    if (!InitPairingCipher(key.data(), key_len, &cipher)) {
        OPENSSL_cleanse(key.data(), key.size());
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kAeadFailed, "hkdf_derive", "HKDF-SHA256 AEAD key derivation failed");
    }
    OPENSSL_cleanse(key.data(), key.size());

    const std::vector<uint8_t> plain_peer_info = EncodePeerInfoProto(req.adb_pubkey);
    std::vector<uint8_t> encrypted_peer_info;
    if (!SealPairingPayload(&cipher, plain_peer_info, &encrypted_peer_info)) {
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kAeadFailed, "peer_info_encrypt", "AEAD encryption of PeerInfo failed");
    }

    io_err.clear();
    if (!SendPairingPacket(ssl_guard.ssl, kMsgPeerInfo, encrypted_peer_info, &io_err)) {
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kSendPeerInfoFailed, "peer_info_send",
                    io_err.empty() ? "Failed sending PeerInfo" : io_err);
    }

    uint8_t reply_type = 0;
    std::vector<uint8_t> reply_wire;
    io_err.clear();
    if (!RecvPairingPacket(ssl_guard.ssl, &reply_type, &reply_wire, &io_err)) {
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kRecvPeerInfoFailed, "peer_info_recv",
                    io_err.empty() ? "Failed receiving PeerInfo reply" : io_err);
    }
    if (reply_type != kMsgPeerInfo) {
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kRecvPeerInfoFailed, "peer_info_recv",
                    "Unexpected PeerInfo reply type: " + std::to_string(reply_type));
    }

    std::vector<uint8_t> reply_plain;
    if (!OpenPairingPayload(&cipher, reply_wire, &reply_plain) || !ValidatePeerInfoProto(reply_plain)) {
        OPENSSL_cleanse(reply_plain.data(), reply_plain.size());
        OPENSSL_cleanse(pw.data(), pw.size());
        return Fail(PairingErrorCode::kAeadFailed, "peer_info_decrypt",
                    "PeerInfo AEAD decrypt or protobuf validation failed");
    }

    LOGI("PAKE + AEAD PeerInfo exchange completed for %s:%u", req.host.c_str(), req.port);
    OPENSSL_cleanse(reply_plain.data(), reply_plain.size());
    OPENSSL_cleanse(pw.data(), pw.size());
    return PairingResult{static_cast<int32_t>(PairingErrorCode::kOk), "ok", "OK"};
#endif
}

} // namespace adb::pairing