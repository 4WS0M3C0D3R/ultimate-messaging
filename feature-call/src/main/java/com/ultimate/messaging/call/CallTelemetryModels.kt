package com.ultimate.messaging.call

enum class CallDirection { INCOMING, OUTGOING, MISSED, REJECTED, BLOCKED, VOICEMAIL, UNKNOWN }
enum class CallPresentation { ALLOWED, RESTRICTED, PAYPHONE, UNKNOWN }
enum class CallLabFilter { ALL, INCOMING, OUTGOING, FAILED, WITH_RF, PRIVILEGED }
enum class CallExportFormat { TSV, JSON }

data class CellTowerSnapshot(
    val stage: String, // "DIALING", "RINGING", "ACTIVE", "DISCONNECTED", "MANUAL"
    val timestampMs: Long,
    val rat: String, // "LTE", "NR", "GSM", "WCDMA", "UNKNOWN"
    val isRegistered: Boolean,
    val mcc: String = "",
    val mnc: String = "",
    val tacOrLac: String = "",
    val cellId: String = "", // CI/ECI/NCI/CID
    val pciOrPsc: String = "",
    val arfcn: String = "",
    val rsrpOrDbm: Int? = null,
    val rsrq: Int? = null,
    val sinrOrCqi: Int? = null,
    val sinrDb: Int? = null,
    val levelBars: Int? = null,
    val timingAdvance: Int? = null
) {
    val towerKey: String
        get() = listOf(
            rat,
            "${mcc.ifBlank { "?" }}-${mnc.ifBlank { "?" }}",
            tacOrLac.ifBlank { "?" },
            cellId.ifBlank { "?" },
            pciOrPsc.ifBlank { "?" }
        ).joinToString(":")
}

data class DecodedCause(
    val rawCode: String,
    val standard: String, // "ANDROID", "Q.850", "SIP", "UNKNOWN"
    val label: String,
    val description: String
)

data class CallTiming(
    val initiatedMs: Long? = null,
    val alertingMs: Long? = null,
    val activeMs: Long? = null,
    val disconnectedMs: Long? = null
) {
    val postDialDelayMs: Long?
        get() = if (initiatedMs != null && alertingMs != null && alertingMs >= initiatedMs) {
            alertingMs - initiatedMs
        } else null

    val ringToAnswerMs: Long?
        get() = if (alertingMs != null && activeMs != null && activeMs >= alertingMs) {
            activeMs - alertingMs
        } else null

    val talkDurationMs: Long?
        get() = if (activeMs != null && disconnectedMs != null && disconnectedMs >= activeMs) {
            disconnectedMs - activeMs
        } else null
}

data class NetworkContextSnapshot(
    val activeTransport: String = "UNKNOWN", // CELLULAR, WIFI, VPN, ETHERNET, NONE
    val interfaceName: String = "",
    val dnsServers: List<String> = emptyList(),
    val isMetered: Boolean = false,
    val isRoaming: Boolean = false,
    val operatorMccMnc: String = "",
    val dataNetworkType: String = "",
    val voiceNetworkType: String = ""
)

data class CallTelemetryRecord(
    val id: Long,
    val source: String, // "LIVE", "CALL_LOG", "MANUAL_TRACE"
    val direction: CallDirection,
    val handle: String,
    val normalizedNumber: String,
    val presentation: CallPresentation = CallPresentation.UNKNOWN,
    val subscriptionId: Int = -1,
    val simSlotIndex: Int = -1,
    val carrierName: String = "",
    val networkOperatorMccMnc: String = "",
    val bearerType: String = "",
    val isRoaming: Boolean = false,
    val geocodedLocation: String = "",
    val features: List<String> = emptyList(), // e.g., "HD", "VOLTE", "WIFI", "VIDEO"
    val timing: CallTiming = CallTiming(),
    val disconnectCause: DecodedCause? = null,
    val rfSnapshots: List<CellTowerSnapshot> = emptyList(),
    val radioTraceLines: List<String> = emptyList(),
    val rawTrace: String = ""
)