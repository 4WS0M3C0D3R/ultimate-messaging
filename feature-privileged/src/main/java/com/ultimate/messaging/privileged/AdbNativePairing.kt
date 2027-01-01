package com.ultimate.messaging.privileged

data class NativePairOutcome(
    val code: Int,
    val stage: String,
    val detail: String
)

object AdbNativePairing {
    init {
        System.loadLibrary("adb_pairing")
    }

    external fun nativePair(
        host: String,
        port: Int,
        pin: String,
        adbPubkey: ByteArray
    ): Int

    external fun nativePairDetailed(
        host: String,
        port: Int,
        pin: String,
        adbPubkey: ByteArray,
        outStageAndDetail: Array<String?>
    ): Int

    fun pairWithDetails(
        host: String,
        port: Int,
        pin: String,
        adbPubkey: ByteArray
    ): NativePairOutcome {
        val outMeta = arrayOfNulls<String>(2)
        val code = try {
            nativePairDetailed(
                host = host,
                port = port,
                pin = pin,
                adbPubkey = adbPubkey,
                outStageAndDetail = outMeta
            )
        } catch (_: UnsatisfiedLinkError) {
            outMeta[0] = "jni_fallback"
            outMeta[1] = "nativePairDetailed missing; using nativePair"
            nativePair(
                host = host,
                port = port,
                pin = pin,
                adbPubkey = adbPubkey
            )
        }
        return NativePairOutcome(
            code = code,
            stage = outMeta[0].orEmpty().ifBlank { "unknown" },
            detail = outMeta[1].orEmpty().ifBlank { "none" }
        )
    }
    external fun nativePairWithCertDetailed(
        host: String,
        port: Int,
        pin: String,
        adbPubkey: ByteArray,
        clientCertPem: String,
        clientKeyPem: String,
        outStageAndDetail: Array<String?>
    ): Int

    fun pairWithCertDetailed(
        host: String,
        port: Int,
        pin: String,
        adbPubkey: ByteArray,
        clientCertPem: String,
        clientKeyPem: String
    ): NativePairOutcome {
        val outMeta = arrayOfNulls<String>(2)
        val code = try {
            nativePairWithCertDetailed(
                host = host,
                port = port,
                pin = pin,
                adbPubkey = adbPubkey,
                clientCertPem = clientCertPem,
                clientKeyPem = clientKeyPem,
                outStageAndDetail = outMeta
            )
        } catch (_: UnsatisfiedLinkError) {
            return pairWithDetails(host, port, pin, adbPubkey)
        }
        return NativePairOutcome(
            code = code,
            stage = outMeta[0].orEmpty().ifBlank { "unknown" },
            detail = outMeta[1].orEmpty().ifBlank { "none" }
        )
    }
}