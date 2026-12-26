package com.ultimate.messaging.specialsms

enum class SpecialSmsType(
    val label: String,
    val defaultPid: Int,
    val defaultDcs: Int,
    val defaultPort: Int?,
    val description: String
) {
    FLASH_CLASS_0("Flash (Class 0)", 0x00, 0x10, null, "Immediate popup on screen, not saved to inbox."),
    CLASS_1_ME("Class 1 (ME)", 0x00, 0x11, null, "Stored in Mobile Equipment memory."),
    CLASS_2_SIM("Class 2 (SIM)", 0x00, 0x12, null, "Stored on SIM/USIM card."),
    CLASS_3_TE("Class 3 (TE)", 0x00, 0x13, null, "Forwarded to Terminal Equipment."),
    SILENT_TYPE_0("Silent (Type 0)", 0x40, 0x00, null, "Network ping: no UI, no notification, ACK only."),
    REPLACE_TYPE_1("Replace Type 1", 0x41, 0x00, null, "Replaces previous SMS with PID 0x41."),
    REPLACE_TYPE_2("Replace Type 2", 0x42, 0x00, null, "Replaces previous SMS with PID 0x42."),
    REPLACE_TYPE_3("Replace Type 3", 0x43, 0x00, null, "Replaces previous SMS with PID 0x43."),
    MWI_SET("MWI Set (Voicemail)", 0x00, 0xC0, null, "Sets Message Waiting Indicator (discard body)."),
    MWI_CLEAR("MWI Clear", 0x00, 0xC8, null, "Clears Message Waiting Indicator."),
    BINARY_DATA("Binary Data (Port)", 0x00, 0x04, 2948, "8-bit binary payload sent to a specific UDP/SMS port."),
    WAP_PUSH("WAP Push (Port 2948)", 0x00, 0x04, 2948, "Binary WAP Push / Service Indication port."),
    CUSTOM_RAW("Custom / Raw DCS+PID", 0x00, 0x00, null, "Full manual control over PID, DCS, UDH, and encoding.")
}

enum class SmsEncoding(val label: String, val dcsMask: Int) {
    GSM_7BIT("GSM-7 (7-bit)", 0x00),
    BINARY_8BIT("8-bit Binary", 0x04),
    UCS2_16BIT("UCS-2 (16-bit)", 0x08)
}

enum class ValidityPeriodPreset(val label: String, val vpByte: Int) {
    NONE("Network Default", -1),
    MIN_5("5 Minutes", 0x00),
    HOUR_1("1 Hour", 0x0B),
    HOURS_12("12 Hours", 0x8F),
    DAY_1("1 Day", 0xA7),
    WEEK_1("1 Week", 0xAD),
    MAX("Maximum (63 Weeks)", 0xFF)
}

data class SpecialSmsRequest(
    val type: SpecialSmsType = SpecialSmsType.FLASH_CLASS_0,
    val destination: String = "",
    val smscAddress: String = "",
    val subscriptionId: Int = -1,
    val body: String = "",
    val rawHexPayload: String = "",
    val destPort: Int? = null,
    val srcPort: Int? = null,
    val pid: Int = 0x00,
    val dcs: Int = 0x10,
    val encoding: SmsEncoding = SmsEncoding.GSM_7BIT,
    val validityPeriod: ValidityPeriodPreset = ValidityPeriodPreset.NONE,
    val requestStatusReport: Boolean = true,
    val rejectDuplicates: Boolean = false,
    val replyPath: Boolean = false,
    val udhHex: String = "",
    val useBinaryDataApi: Boolean = false,
    val isMultipart: Boolean = false,
    val dispatchResult: String = ""
)

data class SpecialSmsLogEntry(
    val id: Long,
    val timestampMs: Long,
    val typeLabel: String,
    val destination: String,
    val summary: String,
    val pduPreviewHex: String
)