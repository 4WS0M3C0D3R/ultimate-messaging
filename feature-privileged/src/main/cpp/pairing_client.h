#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace adb::pairing {

enum class PairingErrorCode : int32_t {
    kOk = 0,
    kInvalidArgs = -1,
    kInvalidPin = -10,
    kTcpConnectFailed = -11,
    kSslCtxFailed = -12,
    kSslNewFailed = -13,
    kTlsHandshakeFailed = -14,
    kKeyExportFailed = -15,
    kSpake2CtxFailed = -16,
    kSpake2GenFailed = -17,
    kSendSpake2Failed = -18,
    kRecvSpake2Failed = -19,
    kSpake2ProcessFailed = -20,
    kSendPeerInfoFailed = -21,
    kRecvPeerInfoFailed = -22,
    kAeadFailed = -23,
    kSpake2HeaderMissing = -100,
};

struct PairingRequest {
    std::string host;
    uint16_t port = 0;
    std::string pin;                 // 6-digit pairing code
    std::vector<uint8_t> adb_pubkey; // AOSP android_pubkey_encode payload
    std::string client_cert_pem;     // PEM-encoded X.509 client cert for TLS pairing
    std::string client_key_pem;      // PEM-encoded unencrypted private key matching cert
    int timeout_ms = 5000;           // Socket connect/read/write timeout
};

struct PairingResult {
    int32_t code = static_cast<int32_t>(PairingErrorCode::kInvalidArgs);
    std::string stage;
    std::string detail;
};

PairingResult RunSpake2Pairing(const PairingRequest& req);

inline int32_t ToErrorCode(PairingErrorCode code) {
    return static_cast<int32_t>(code);
}

} // namespace adb::pairing