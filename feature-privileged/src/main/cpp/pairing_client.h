#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace adb::pairing {

struct PairingRequest {
    std::string host;
    uint16_t port = 0;
    std::string pin;               // 6-digit pairing code
    std::vector<uint8_t> adb_pubkey; // AOSP android_pubkey_encode payload
};

struct PairingResult {
    int code = -1; // 0 = success, negative = failure stage
    std::string detail;
};

PairingResult RunSpake2Pairing(const PairingRequest& req);

} // namespace adb::pairing