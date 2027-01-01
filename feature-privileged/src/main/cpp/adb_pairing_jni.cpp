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

void WriteStageAndDetail(
        JNIEnv* env,
        jobjectArray outStageAndDetail,
        const std::string& stage,
        const std::string& detail) {
    if (env == nullptr || outStageAndDetail == nullptr) return;
    const jsize len = env->GetArrayLength(outStageAndDetail);
    if (len > 0) {
        jstring jStage = env->NewStringUTF(stage.c_str());
        if (jStage != nullptr) {
            env->SetObjectArrayElement(outStageAndDetail, 0, jStage);
            env->DeleteLocalRef(jStage);
        }
    }
    if (len > 1) {
        jstring jDetail = env->NewStringUTF(detail.c_str());
        if (jDetail != nullptr) {
            env->SetObjectArrayElement(outStageAndDetail, 1, jDetail);
            env->DeleteLocalRef(jDetail);
        }
    }
}

std::string JStringToStdString(JNIEnv* env, jstring s) {
    if (env == nullptr || s == nullptr) return {};
    const char* chars = env->GetStringUTFChars(s, nullptr);
    if (chars == nullptr) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(s, chars);
    return out;
}

adb::pairing::PairingResult RunPairingJni(
        JNIEnv* env,
        jstring host,
        jint port,
        jstring pin,
        jbyteArray adbPubkey,
        jstring clientCertPem = nullptr,
        jstring clientKeyPem = nullptr) {
    if (env == nullptr) {
        return adb::pairing::PairingResult{
            static_cast<int32_t>(adb::pairing::PairingErrorCode::kInvalidArgs),
            "jni_env",
            "Null JNIEnv"
        };
    }
    if (host == nullptr || pin == nullptr || adbPubkey == nullptr || port <= 0 || port > 65535) {
        return adb::pairing::PairingResult{
            static_cast<int32_t>(adb::pairing::PairingErrorCode::kInvalidArgs),
            "jni_validate",
            "Invalid host, port, pin, or adbPubkey"
        };
    }

    const char* hostChars = env->GetStringUTFChars(host, nullptr);
    const char* pinChars = env->GetStringUTFChars(pin, nullptr);

    adb::pairing::PairingRequest req;
    req.host = hostChars ? hostChars : "";
    req.port = static_cast<uint16_t>(port);
    req.pin = pinChars ? pinChars : "";
    req.client_cert_pem = JStringToStdString(env, clientCertPem);
    req.client_key_pem = JStringToStdString(env, clientKeyPem);

    const jsize pubkeyLen = env->GetArrayLength(adbPubkey);
    if (pubkeyLen > 0) {
        req.adb_pubkey.resize(static_cast<size_t>(pubkeyLen));
        env->GetByteArrayRegion(
            adbPubkey,
            0,
            pubkeyLen,
            reinterpret_cast<jbyte*>(req.adb_pubkey.data())
        );
        if (env->ExceptionCheck()) {
            if (hostChars) env->ReleaseStringUTFChars(host, hostChars);
            if (pinChars) env->ReleaseStringUTFChars(pin, pinChars);
            env->ExceptionClear();
            return adb::pairing::PairingResult{
                static_cast<int32_t>(adb::pairing::PairingErrorCode::kInvalidArgs),
                "jni_pubkey",
                "JNI exception while copying adbPubkey"
            };
        }
    }

    if (hostChars) env->ReleaseStringUTFChars(host, hostChars);
    if (pinChars) env->ReleaseStringUTFChars(pin, pinChars);

    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return adb::pairing::PairingResult{
            static_cast<int32_t>(adb::pairing::PairingErrorCode::kInvalidArgs),
            "jni_copy",
            "JNI exception while reading arguments"
        };
    }

    if (req.host.empty() || req.adb_pubkey.empty()) {
        return adb::pairing::PairingResult{
            static_cast<int32_t>(adb::pairing::PairingErrorCode::kInvalidArgs),
            "jni_req",
            "Empty host or adbPubkey"
        };
    }

    return adb::pairing::RunSpake2Pairing(req);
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
    const adb::pairing::PairingResult result = RunPairingJni(env, host, port, pin, adbPubkey);
    if (result.code != 0) {
        LogPairingFailure(result);
    }
    return static_cast<jint>(result.code);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_ultimate_messaging_privileged_AdbNativePairing_nativePairDetailed(
        JNIEnv* env,
        jobject /* thiz */,
        jstring host,
        jint port,
        jstring pin,
        jbyteArray adbPubkey,
        jobjectArray outStageAndDetail) {
    const adb::pairing::PairingResult result = RunPairingJni(env, host, port, pin, adbPubkey);
    WriteStageAndDetail(env, outStageAndDetail, result.stage, result.detail);
    if (result.code != 0) {
        LogPairingFailure(result);
    }
    return static_cast<jint>(result.code);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_ultimate_messaging_privileged_AdbNativePairing_nativePairWithCertDetailed(
        JNIEnv* env,
        jobject /* thiz */,
        jstring host,
        jint port,
        jstring pin,
        jbyteArray adbPubkey,
        jstring clientCertPem,
        jstring clientKeyPem,
        jobjectArray outStageAndDetail) {
    const adb::pairing::PairingResult result = RunPairingJni(
        env, host, port, pin, adbPubkey, clientCertPem, clientKeyPem
    );
    WriteStageAndDetail(env, outStageAndDetail, result.stage, result.detail);
    if (result.code != 0) {
        LogPairingFailure(result);
    }
    return static_cast<jint>(result.code);
}