#include <jni.h>
#include <string>
#include <vector>

#include "pairing_client.h"

extern "C" JNIEXPORT jint JNICALL
Java_com_ultimate_messaging_privileged_AdbNativePairing_nativePair(
        JNIEnv* env,
        jobject /* thiz */,
        jstring j_host,
        jint j_port,
        jstring j_pairing_code,
        jbyteArray j_adb_pub_key) {
    if (!j_host || !j_pairing_code || !j_adb_pub_key || j_port <= 0 || j_port > 65535) {
        return -1;
    }

    const char* host_chars = env->GetStringUTFChars(j_host, nullptr);
    const char* pin_chars = env->GetStringUTFChars(j_pairing_code, nullptr);
    if (!host_chars || !pin_chars) {
        if (host_chars) env->ReleaseStringUTFChars(j_host, host_chars);
        if (pin_chars) env->ReleaseStringUTFChars(j_pairing_code, pin_chars);
        return -2;
    }

    adb::pairing::PairingRequest req;
    req.host = host_chars;
    req.port = static_cast<uint16_t>(j_port);
    req.pin = pin_chars;

    env->ReleaseStringUTFChars(j_host, host_chars);
    env->ReleaseStringUTFChars(j_pairing_code, pin_chars);

    const jsize key_len = env->GetArrayLength(j_adb_pub_key);
    if (key_len > 0) {
        req.adb_pubkey.resize(static_cast<size_t>(key_len));
        env->GetByteArrayRegion(j_adb_pub_key, 0, key_len,
                                reinterpret_cast<jbyte*>(req.adb_pubkey.data()));
    }

    adb::pairing::PairingResult result = adb::pairing::RunSpake2Pairing(req);
    return static_cast<jint>(result.code);
}