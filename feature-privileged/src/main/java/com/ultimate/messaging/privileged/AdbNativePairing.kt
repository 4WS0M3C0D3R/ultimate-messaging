package com.ultimate.messaging.privileged

object AdbNativePairing {
    init {
        System.loadLibrary("adb_pairing")
    }

    /**
     * Performs AOSP Wireless ADB SPAKE2 + TLS-PSK pairing over native BoringSSL.
     *
     * @param host Target IP (e.g. "10.25.228.107" or "127.0.0.1")
     * @param port Pairing port from _adb-tls-pairing._tcp
     * @param pairingCode 6-digit PIN string
     * @param adbPubKey AOSP android_pubkey_encode formatted bytes (base64 + " user@host\0")
     * @return 0 on success, negative error code on failure (check logcat tag AdbPairingNative)
     */
    external fun nativePair(
        host: String,
        port: Int,
        pairingCode: String,
        adbPubKey: ByteArray
    ): Int
}