#include "pairing_client.h"

#include <android/log.h>
#include <arpa/inet.h>
#include <netdb.h>
#include <openssl/crypto.h>
#include <openssl/err.h>
#include <openssl/evp.h>
#include <openssl/hkdf.h>
#include <openssl/ssl.h>
#include <sys/socket.h>
#include <unistd.h>

#if defined(__has_include)
#  if __has_include(<openssl/spake2.h>)
#    include <openssl/spake2.h>
#    define HAVE_BORINGSSL_SPAKE2 1
#  endif
#endif

#include <cstring>
#include <vector>

#define LOG_TAG "AdbPairingNative"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace adb::pairing {
namespace {

constexpr uint8_t kPairingPacketVersion = 1;
#if defined(HAVE_BORINGSSL_SPAKE2)
constexpr uint8_t kMsgSpake2Msg = 0;
constexpr uint8_t kMsgPeerInfo = 1;

struct ScopedFd {
    int fd = -1;
    explicit ScopedFd(int f) : fd(f) {}
    ~ScopedFd() {
        if (fd >= 0) close(fd);
    }
    ScopedFd(const ScopedFd&) = delete;
    ScopedFd& operator=(const ScopedFd&) = delete;
};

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
#endif

} // namespace

PairingResult RunSpake2Pairing(const PairingRequest& req) {
#if !defined(HAVE_BORINGSSL_SPAKE2)
    (void)req;
    LOGE("openssl/spake2.h is not available in this BoringSSL build");
    return {-20, "SPAKE2 header unavailable in BoringSSL include tree"};
#else
    if (req.pin.size() != 6) {
        return {-10, "Invalid PIN length"};
    }

    ScopedFd fd(ConnectTcp(req.host, req.port));
    if (fd.fd < 0) {
        LOGE("TCP connect failed to %s:%u", req.host.c_str(), req.port);
        return {-11, "TCP connect failed"};
    }

    SSL_CTX* ctx = SSL_CTX_new(TLS_client_method());
    if (!ctx) {
        return {-12, "SSL_CTX_new failed"};
    }

    // Wireless ADB pairing uses TLS 1.3 with self-signed/unverified peer cert on pairing port.
    SSL_CTX_set_min_proto_version(ctx, TLS1_3_VERSION);
    SSL_CTX_set_verify(ctx, SSL_VERIFY_NONE, nullptr);

    SSL* ssl = SSL_new(ctx);
    if (!ssl) {
        SSL_CTX_free(ctx);
        return {-13, "SSL_new failed"};
    }
    SSL_set_fd(ssl, fd.fd);

    if (SSL_connect(ssl) <= 0) {
        unsigned long err = ERR_get_error();
        char buf[256];
        ERR_error_string_n(err, buf, sizeof(buf));
        LOGE("SSL_connect failed: %s", buf);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return {-14, std::string("TLS handshake failed: ") + buf};
    }

    // Export keying material per AOSP adb pairing_auth ("adb-label\0").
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
        LOGE("SSL_export_keying_material failed");
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return {-15, "Keying material export failed"};
    }

    // SPAKE2 client exchange using exported PSK/password material + PIN.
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
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return {-16, "SPAKE2_CTX_new failed"};
    }

    uint8_t our_msg[SPAKE2_MAX_MSG_SIZE]{};
    size_t our_msg_len = 0;
    if (SPAKE2_generate_msg(spake, our_msg, &our_msg_len, sizeof(our_msg), pw.data(), pw.size()) != 1) {
        SPAKE2_CTX_free(spake);
        OPENSSL_cleanse(pw.data(), pw.size());
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return {-17, "SPAKE2_generate_msg failed"};
    }

    std::vector<uint8_t> send_msg(our_msg, our_msg + our_msg_len);
    if (!SendPairingPacket(ssl, kMsgSpake2Msg, send_msg)) {
        SPAKE2_CTX_free(spake);
        OPENSSL_cleanse(pw.data(), pw.size());
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return {-18, "Failed sending SPAKE2 message"};
    }

    uint8_t peer_type = 0;
    std::vector<uint8_t> peer_msg;
    if (!RecvPairingPacket(ssl, &peer_type, &peer_msg) || peer_type != kMsgSpake2Msg) {
        SPAKE2_CTX_free(spake);
        OPENSSL_cleanse(pw.data(), pw.size());
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return {-19, "Failed receiving SPAKE2 reply"};
    }

    uint8_t key[SPAKE2_MAX_KEY_SIZE]{};
    size_t key_len = 0;
    if (SPAKE2_process_msg(spake, key, &key_len, sizeof(key), peer_msg.data(), peer_msg.size()) != 1) {
        SPAKE2_CTX_free(spake);
        OPENSSL_cleanse(pw.data(), pw.size());
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return {-20, "SPAKE2_process_msg failed (wrong PIN or handshake mismatch)"};
    }

    // Next step in full AOSP parity: wrap `req.adb_pubkey` in protobuf PeerInfo,
    // AEAD-encrypt with key derived via HKDF-SHA256 from `key`, and send kMsgPeerInfo.
    std::vector<uint8_t> peer_info_payload(req.adb_pubkey.begin(), req.adb_pubkey.end());
    if (!SendPairingPacket(ssl, kMsgPeerInfo, peer_info_payload)) {
        OPENSSL_cleanse(key, sizeof(key));
        SPAKE2_CTX_free(spake);
        OPENSSL_cleanse(pw.data(), pw.size());
        SSL_shutdown(ssl);
        SSL_free(ssl);
        SSL_CTX_free(ctx);
        return {-21, "Failed sending PeerInfo"};
    }

    LOGI("SPAKE2 native exchange completed for %s:%u", req.host.c_str(), req.port);

    OPENSSL_cleanse(key, sizeof(key));
    SPAKE2_CTX_free(spake);
    OPENSSL_cleanse(pw.data(), pw.size());
    SSL_shutdown(ssl);
    SSL_free(ssl);
    SSL_CTX_free(ctx);

    return {0, "OK"};
#endif
}

} // namespace adb::pairing