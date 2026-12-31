#include <jni.h>
#include <android/log.h>
#include <cstdint>
#include <string>
#include <vector>

#include "pairing_client.h"

namespace {
constexpr const char* kJniLogTag = "AdbPairingNative";

void LogPairingFailure(const adb::pairing::PairingResult& result) {
    __android_log_print(
        ANDROID_LOG_ERROR,
        kJniLogTag,
        "nativePair failed: code=%d stage=%s detail=%s",
        static_cast<int>(result.code),
        result.stage.empty() ? "unknown" : result.stage.c_str(),
        result.detail.empty() ? "none" : result.detail.c_str()
    );
}
} // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_ultimate_messaging_privileged_AdbNativePairing_nativePair(
        JNIEnv* env,
        jobject /* thiz */,
        jstring host,
        jint port,
        jstring pin,
        jbyteArray adbPubkey) {
    if (env == nullptr) {
        return static_cast<jint>(adb::pairing::PairingErrorCode::kInvalidArgs);
    }
    if (host == nullptr || pin == nullptr || adbPubkey == nullptr || port <= 0 || port > 65535) {
        adb::pairing::PairingResult bad{};
        bad.code = static_cast<int32_t>(adb::pairing::PairingErrorCode::kInvalidArgs);
        bad.stage = "jni_validate";
        bad.detail = "Invalid host, port, pin, or adbPubkey";
        LogPairingFailure(bad);
        return static_cast<jint>(bad.code);
    }

    const char* hostChars = env->GetStringUTFChars(host, nullptr);
    const char* pinChars = env->GetStringUTFChars(pin, nullptr);

    adb::pairing::PairingRequest req;
    req.host = hostChars ? hostChars : "";
    req.port = static_cast<uint16_t>(port);
    req.pin = pinChars ? pinChars : "";

    const jsize pubkeyLen = env->GetArrayLength(adbPubkey);
    if (pubkeyLen > 0) {
        req.adb_pubkey.resize(static_cast<size_t>(pubkeyLen));
        env->GetByteArrayRegion(
            adbPubkey,
            0,
            pubkeyLen,
            reinterpret_cast<jbyte*>(req.adb_pubkey.data())
        );
    }

    if (hostChars) env->ReleaseStringUTFChars(host, hostChars);
    if (pinChars) env->ReleaseStringUTFChars(pin, pinChars);

    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        adb::pairing::PairingResult jniErr{};
        jniErr.code = static_cast<int32_t>(adb::pairing::PairingErrorCode::kInvalidArgs);
        jniErr.stage = "jni_copy";
        jniErr.detail = "JNI exception while reading arguments";
        LogPairingFailure(jniErr);
        return static_cast<jint>(jniErr.code);
    }

    if (req.host.empty() || req.adb_pubkey.empty()) {
        adb::pairing::PairingResult bad{};
        bad.code = static_cast<int32_t>(adb::pairing::PairingErrorCode::kInvalidArgs);
        bad.stage = "jni_req";
        bad.detail = "Empty host or adbPubkey";
        LogPairingFailure(bad);
        return static_cast<jint>(bad.code);
    }

    const adb::pairing::PairingResult result = adb::pairing::RunSpake2Pairing(req);
    if (result.code != 0) {
        LogPairingFailure(result);
    }
    return static_cast<jint>(result.code);
}