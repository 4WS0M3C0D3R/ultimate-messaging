#include <jni.h>
#include <cstdint>
#include <string>
#include <vector>

#include "pairing_client.h"

extern "C" JNIEXPORT jint JNICALL
Java_com_ultimate_messaging_privileged_AdbNativePairing_nativePair(
        JNIEnv* env,
        jobject /* thiz */,
        jstring host,
        jint port,
        jstring pin,
        jbyteArray adbPubkey) {
    if (host == nullptr || pin == nullptr || adbPubkey == nullptr) {
        return -1;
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
                reinterpret_cast<jbyte*>(req.adb_pubkey.data()));
    }

    if (hostChars) env->ReleaseStringUTFChars(host, hostChars);
    if (pinChars) env->ReleaseStringUTFChars(pin, pinChars);

    const adb::pairing::PairingResult result = adb::pairing::RunSpake2Pairing(req);
    return static_cast<jint>(result.code);
}