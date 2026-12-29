package com.ultimate.messaging.specialsms

enum class SpecialTransportCategory(val label: String) {
    SMS_CLASS_PID("SMS Class / PID"),
    SMS_INDICATORS("MWI / UDH / Ports"),
    WAP_PUSH("WAP Push / WSP"),
    MMS_PROBES("MMS / MMSC Probes"),
    CELL_BROADCAST("Cell Broadcast (RX / Lab Only)"),
    LAB_SYNTHETIC("Lab / Synthetic")
}

enum class SpecialSmsType(
    val label: String,
    val category: SpecialTransportCategory,
    val defaultPid: Int,
    val defaultDcs: Int,
    val defaultPort: Int?,
    val isSyntheticProbe: Boolean = false,
    val supportsRadioSend: Boolean = true,
    val defaultCbChannel: Int? = null,
    val description: String
) {
    // SMS Classes & PIDs (3GPP TS 23.040)
    FLASH_CLASS_0("Flash (Class 0)", SpecialTransportCategory.SMS_CLASS_PID, 0x00, 0x10, null, description = "Immediate popup on screen, not saved to inbox."),
    CLASS_1_ME("Class 1 (ME)", SpecialTransportCategory.SMS_CLASS_PID, 0x00, 0x11, null, description = "Stored in Mobile Equipment memory."),
    CLASS_2_SIM("Class 2 (SIM)", SpecialTransportCategory.SMS_CLASS_PID, 0x00, 0x12, null, description = "Stored on SIM/USIM card."),
    CLASS_3_TE("Class 3 (TE)", SpecialTransportCategory.SMS_CLASS_PID, 0x00, 0x13, null, description = "Forwarded to Terminal Equipment."),
    SILENT_TYPE_0("Silent (Type 0)", SpecialTransportCategory.SMS_CLASS_PID, 0x40, 0x00, null, description = "Network ping: no UI, no notification, ACK only."),
    REPLACE_TYPE_1("Replace Type 1", SpecialTransportCategory.SMS_CLASS_PID, 0x41, 0x00, null, description = "Replaces previous SMS with PID 0x41."),
    REPLACE_TYPE_2("Replace Type 2", SpecialTransportCategory.SMS_CLASS_PID, 0x42, 0x00, null, description = "Replaces previous SMS with PID 0x42."),
    REPLACE_TYPE_3("Replace Type 3", SpecialTransportCategory.SMS_CLASS_PID, 0x43, 0x00, null, description = "Replaces previous SMS with PID 0x43."),
    REPLACE_TYPE_4("Replace Type 4", SpecialTransportCategory.SMS_CLASS_PID, 0x44, 0x00, null, description = "Replaces previous SMS with PID 0x44."),
    REPLACE_TYPE_5("Replace Type 5", SpecialTransportCategory.SMS_CLASS_PID, 0x45, 0x00, null, description = "Replaces previous SMS with PID 0x45."),
    REPLACE_TYPE_6("Replace Type 6", SpecialTransportCategory.SMS_CLASS_PID, 0x46, 0x00, null, description = "Replaces previous SMS with PID 0x46."),
    REPLACE_TYPE_7("Replace Type 7", SpecialTransportCategory.SMS_CLASS_PID, 0x47, 0x00, null, description = "Replaces previous SMS with PID 0x47."),
    RETURN_CALL("Return Call (PID 0x5F)", SpecialTransportCategory.SMS_CLASS_PID, 0x5F, 0x00, null, description = "Return call message indicator."),
    ME_DATA_DOWNLOAD("ME Data Download", SpecialTransportCategory.SMS_CLASS_PID, 0x7D, 0xF6, null, description = "ME data download target."),
    SIM_DATA_DOWNLOAD("SIM Data Download", SpecialTransportCategory.SMS_CLASS_PID, 0x7F, 0xF6, null, description = "USIM data download envelope."),

    // Indicators, UDH & Ports
    MWI_SET("MWI Set (Voicemail)", SpecialTransportCategory.SMS_INDICATORS, 0x00, 0xC0, null, description = "Sets Message Waiting Indicator (discard body)."),
    MWI_CLEAR("MWI Clear", SpecialTransportCategory.SMS_INDICATORS, 0x00, 0xC8, null, description = "Clears Message Waiting Indicator."),
    MWI_STORE_SET("MWI Set (Store)", SpecialTransportCategory.SMS_INDICATORS, 0x00, 0xD0, null, description = "Sets Voicemail MWI and requests message storage."),
    MWI_FAX_SET("MWI Fax Set", SpecialTransportCategory.SMS_INDICATORS, 0x00, 0xC1, null, description = "Sets Fax waiting indicator."),
    MWI_EMAIL_SET("MWI Email Set", SpecialTransportCategory.SMS_INDICATORS, 0x00, 0xC2, null, description = "Sets Email waiting indicator."),
    MWI_OTHER_SET("MWI Other Set", SpecialTransportCategory.SMS_INDICATORS, 0x00, 0xC3, null, description = "Sets Other/multimedia MWI indicator."),
    CONCAT_8BIT("Concatenated (8-bit UDH)", SpecialTransportCategory.SMS_INDICATORS, 0x00, 0x00, null, description = "Multipart 8-bit ref UDH (IEI 0x00)."),
    CONCAT_16BIT("Concatenated (16-bit UDH)", SpecialTransportCategory.SMS_INDICATORS, 0x00, 0x00, null, description = "Multipart 16-bit ref UDH (IEI 0x08)."),
    PORT_8BIT_DATA("Binary Data (8-bit Port)", SpecialTransportCategory.SMS_INDICATORS, 0x00, 0x04, 2948, description = "8-bit binary payload with 8-bit port UDH (IEI 0x04)."),
    PORT_16BIT_DATA("Binary Data (16-bit Port)", SpecialTransportCategory.SMS_INDICATORS, 0x00, 0x04, 2948, description = "8-bit binary payload sent to a destination port."),
    VCARD_PUSH("vCard / vCal (Port 9204)", SpecialTransportCategory.SMS_INDICATORS, 0x00, 0x04, 9204, description = "WSP connectionless push port for PIM objects."),
    OTA_PROVISIONING("OTA Provisioning (2948)", SpecialTransportCategory.SMS_INDICATORS, 0x00, 0x04, 2948, description = "OMA Client Provisioning / WAP Push port."),

    // WAP Push & WSP
    WAP_PUSH("WAP Push (Port 2948)", SpecialTransportCategory.WAP_PUSH, 0x00, 0x04, 2948, description = "Connectionless WAP Push over SMS (port 2948)."),
    WAP_PUSH_SI("WAP Push Service Ind", SpecialTransportCategory.WAP_PUSH, 0x00, 0x04, 2948, description = "WSP Push wrapper + Service Indication (SI) XML/WBXML probe."),
    WAP_PUSH_SL("WAP Push Service Load", SpecialTransportCategory.WAP_PUSH, 0x00, 0x04, 2948, description = "WSP Push wrapper + Service Loading (SL) probe."),
    WAP_PUSH_CO("WAP Push Cache Op", SpecialTransportCategory.WAP_PUSH, 0x00, 0x04, 2948, description = "WSP Push cache operation probe."),
    WSP_CONN_ORIENTED("WSP Push (Port 9200)", SpecialTransportCategory.WAP_PUSH, 0x00, 0x04, 9200, description = "WAP WSP port 9200 binary probe."),
    WSP_SECURE("WSP Secure (Port 9203)", SpecialTransportCategory.WAP_PUSH, 0x00, 0x04, 9203, description = "WAP WTLS/secure push port 9203 binary probe."),

    // MMS & MMSC Probes
    MMS_NOTIFICATION_IND("MMS M-Notification.ind", SpecialTransportCategory.MMS_PROBES, 0x00, 0x04, 2948, description = "MMS notification header (0x8C 0x82) framing probe."),
    MMS_NOTIFY_RESP_IND("MMS M-NotifyResp.ind", SpecialTransportCategory.MMS_PROBES, 0x00, 0x04, 2948, description = "MMS notification response header (0x8C 0x83) framing probe."),
    MMS_SEND_CONF("MMS M-Send.conf", SpecialTransportCategory.MMS_PROBES, 0x00, 0x04, 2948, description = "MMS send confirmation header (0x8C 0x81) framing probe."),
    MMS_RETRIEVE_CONF("MMS M-Retrieve.conf", SpecialTransportCategory.MMS_PROBES, 0x00, 0x04, 2948, description = "MMS retrieve confirmation header (0x8C 0x84) framing probe."),
    MMS_ACKNOWLEDGE_IND("MMS M-Acknowledge.ind", SpecialTransportCategory.MMS_PROBES, 0x00, 0x04, 2948, description = "MMS acknowledge indication header (0x8C 0x85) framing probe."),
    MMS_DELIVERY_IND("MMS M-Delivery.ind", SpecialTransportCategory.MMS_PROBES, 0x00, 0x04, 2948, description = "MMS delivery indication (0x8C 0x86) framing probe."),
    MMS_READ_ORIG_IND("MMS M-Read-Orig.ind", SpecialTransportCategory.MMS_PROBES, 0x00, 0x04, 2948, description = "MMS read report indication (0x8C 0x88) framing probe."),
    MMS_SEND_REQ_HDR("MMS M-Send.req Header", SpecialTransportCategory.MMS_PROBES, 0x00, 0x04, 2948, description = "MMS send request header (0x8C 0x80) framing probe."),
    HUSHSMS_MMS_PING(
        "HushSMS MMS Ping Probe",
        SpecialTransportCategory.MMS_PROBES,
        0x00,
        0x04,
        2948,
        isSyntheticProbe = true,
        description = "Parameterized MMS-like ping fixture (non-standard 0x96 / 0xBE tags)."
    ),

    // Cell Broadcast / Weather & Alert Fixtures (Receive / Lab Only)
    CBS_WEATHER_ALERT(
        "CBS Weather / Info (Ch 50)",
        SpecialTransportCategory.CELL_BROADCAST,
        0x00,
        0x00,
        null,
        isSyntheticProbe = true,
        supportsRadioSend = true,
        defaultCbChannel = 50,
        description = "Cell Broadcast weather/info channel fixture; cannot be sent via SmsManager."
    ),
    CBS_AREA_INFO(
        "CBS Area / Location Info",
        SpecialTransportCategory.CELL_BROADCAST,
        0x00,
        0x00,
        null,
        isSyntheticProbe = true,
        supportsRadioSend = true,
        defaultCbChannel = 919,
        description = "Cell Broadcast area/cell ID fixture; receive-only on Android."
    ),
    CBS_ETWS_WARNING(
        "CBS ETWS Earthquake/Tsunami",
        SpecialTransportCategory.CELL_BROADCAST,
        0x00,
        0x00,
        null,
        isSyntheticProbe = true,
        supportsRadioSend = true,
        defaultCbChannel = 4352,
        description = "ETWS warning fixture (channels 0x1100+); cannot be transmitted from handset."
    ),
    CBS_CMAS_WEA_ALERT(
        "CBS CMAS / WEA Public Alert",
        SpecialTransportCategory.CELL_BROADCAST,
        0x00,
        0x00,
        null,
        isSyntheticProbe = true,
        supportsRadioSend = true,
        defaultCbChannel = 4370,
        description = "CMAS/WEA presidential/extreme/AMBER alert fixture; receive-only on Android."
    ),

    // Lab / Synthetic & Custom
    CUSTOM_RAW("Custom / Raw DCS+PID", SpecialTransportCategory.LAB_SYNTHETIC, 0x00, 0x00, null, description = "Full manual control over PID, DCS, UDH, ports, and encoding."),
    LAB_LOOPBACK_MMS("Lab Inject MMS (No Radio)", SpecialTransportCategory.LAB_SYNTHETIC, 0x00, 0x04, null, description = "Injects MMS/WSP hex directly into IncomingCaptureStore for decoder testing.")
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

enum class MmsMessageKind(val code: Int, val label: String, val isStandard: Boolean) {
    SEND_REQ(0x80, "M-Send.req (0x80)", true),
    SEND_CONF(0x81, "M-Send.conf (0x81)", true),
    NOTIFICATION_IND(0x82, "M-Notification.ind (0x82)", true),
    NOTIFY_RESP_IND(0x83, "M-NotifyResp.ind (0x83)", true),
    RETRIEVE_CONF(0x84, "M-Retrieve.conf (0x84)", true),
    ACKNOWLEDGE_IND(0x85, "M-Acknowledge.ind (0x85)", true),
    DELIVERY_IND(0x86, "M-Delivery.ind (0x86)", true),
    READ_ORIG_IND(0x88, "M-Read-Orig.ind (0x88)", true),
    PING_SYNTHETIC(0x96, "HushSMS Ping (0x96, non-standard)", false)
}

sealed interface MmsHeaderField {
    val tag: Int

    data class Octet(override val tag: Int, val value: Int) : MmsHeaderField
    data class NulString(override val tag: Int, val value: String) : MmsHeaderField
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
    // WAP / MMS builder fields
    val wrapInWspPush: Boolean = true,
    val wspTransactionId: Int = 0x01,
    val wspContentTypeCode: Int = 0xB4,
    val mmsKind: MmsMessageKind = MmsMessageKind.NOTIFICATION_IND,
    val mmsTransactionId: String = "1234",
    val mmsVersionByte: Int = 0x93,
    val mmsCancelId: String = "",
    val includeCustomCancelTag: Boolean = false,
    val mmsContentLocation: String = "",
    val mmsFrom: String = "",
    // Cell Broadcast lab metadata
    val cbChannelId: Int? = null,
    val cbSerialNumber: Int = 0x1000,
    val cbGeoScope: Int = 0,
    val dispatchResult: String = ""
) {
    fun asHushSmsPingPreset(): SpecialSmsRequest = copy(
        type = SpecialSmsType.HUSHSMS_MMS_PING,
        mmsKind = MmsMessageKind.PING_SYNTHETIC,
        mmsTransactionId = mmsTransactionId.ifBlank { "1234" },
        mmsVersionByte = 0x93,
        mmsCancelId = mmsCancelId.ifBlank { "1234" },
        includeCustomCancelTag = true,
        mmsContentLocation = "",
        useBinaryDataApi = true
    )
}

data class SpecialSmsLogEntry(
    val id: Long,
    val timestampMs: Long,
    val typeLabel: String,
    val destination: String,
    val summary: String,
    val pduPreviewHex: String,
    val payloadHex: String = "",
    val warnings: List<String> = emptyList(),
    val callbackStatus: String = "PENDING",
    val deliveryPduHex: String? = null
)