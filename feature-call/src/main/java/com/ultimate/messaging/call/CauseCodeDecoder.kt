package com.ultimate.messaging.call

import android.telecom.DisconnectCause

object CauseCodeDecoder {

    private val q850Map = mapOf(
        1 to ("Unallocated Number" to "Dialed number is not assigned or unreachable."),
        16 to ("Normal Call Clearing" to "Call ended normally by one of the parties."),
        17 to ("User Busy" to "Called party is currently on another call or rejected as busy."),
        18 to ("No User Responding" to "No response from the called party within timeout."),
        19 to ("No Answer" to "Called party alerted but did not answer."),
        21 to ("Call Rejected" to "Called party or network explicitly rejected the call."),
        22 to ("Number Changed" to "Destination number is no longer in service at this address."),
        27 to ("Destination Out of Order" to "Remote signaling endpoint is unreachable."),
        28 to ("Invalid Number Format" to "Incomplete or malformed destination address."),
        31 to ("Normal, Unspecified" to "Normal release with no more specific cause."),
        34 to ("No Circuit Available" to "Network congestion; no free traffic channel."),
        38 to ("Network Out of Order" to "Carrier network fault prevented call setup."),
        41 to ("Temporary Failure" to "Transient core/IMS error; retry may succeed."),
        42 to ("Switching Equipment Congestion" to "High load at carrier switching node."),
        47 to ("Resource Unavailable" to "Required radio or media resource unavailable."),
        50 to ("Requested Facility Not Subscribed" to "Service not provisioned on SIM/account."),
        58 to ("Bearer Capability Not Available" to "Requested voice/video codec or mode unsupported."),
        63 to ("Servce/Option Not Available" to "Feature unavailable in current network."),
        88 to ("Incompatible Destination" to "Endpoint attributes do not match call setup."),
        102 to ("Recovery on Timer Expiry" to "Signaling timer expired during call setup.")
    )

    private val sipMap = mapOf(
        403 to ("Forbidden" to "IMS/SIP server refused the request (auth or barring)."),
        404 to ("Not Found" to "User/URI not found by registrar or routing proxy."),
        408 to ("Request Timeout" to "No final response received before SIP timeout."),
        480 to ("Temporarily Unavailable" to "Callee unreachable, out of coverage, or DND."),
        484 to ("Address Incomplete" to "Dialed SIP URI/number is incomplete."),
        486 to ("Busy Here" to "Callee endpoint is busy."),
        487 to ("Request Terminated" to "Outgoing call canceled before answer."),
        488 to ("Not Acceptable Here" to "SDP/codec negotiation failed."),
        500 to ("Server Internal Error" to "IMS core experienced an internal error."),
        503 to ("Service Unavailable" to "IMS node overloaded or undergoing maintenance."),
        504 to ("Server Time-out" to "Upstream gateway did not respond in time."),
        600 to ("Busy Everywhere" to "Callee is busy across all registered devices."),
        603 to ("Decline" to "Callee explicitly declined the call.")
    )

    fun fromAndroidDisconnectCause(cause: DisconnectCause?): DecodedCause? {
        if (cause == null) return null
        val label = when (cause.code) {
            DisconnectCause.LOCAL -> "LOCAL"
            DisconnectCause.REMOTE -> "REMOTE"
            DisconnectCause.REJECTED -> "REJECTED"
            DisconnectCause.MISSED -> "MISSED"
            DisconnectCause.BUSY -> "BUSY"
            DisconnectCause.ERROR -> "ERROR"
            DisconnectCause.RESTRICTED -> "RESTRICTED"
            DisconnectCause.CANCELED -> "CANCELED"
            DisconnectCause.OTHER -> "OTHER"
            else -> "CODE_${cause.code}"
        }
        val desc = listOfNotNull(
            cause.label?.toString()?.takeIf { it.isNotBlank() },
            cause.description?.toString()?.takeIf { it.isNotBlank() },
            cause.reason?.takeIf { it.isNotBlank() }
        ).joinToString(" • ").ifBlank { "Android DisconnectCause ${cause.code}" }

        return DecodedCause(
            rawCode = cause.code.toString(),
            standard = "ANDROID",
            label = label,
            description = desc
        )
    }

    fun decodeManualTrace(input: String): DecodedCause? {
        val clean = input.trim()
        if (clean.isEmpty()) return null

        val sipMatch = Regex("\\b(403|404|408|480|484|486|487|488|500|503|504|600|603)\\b").find(clean)
        if (sipMatch != null && (clean.contains("SIP", ignoreCase = true) || clean.toIntOrNull() in sipMap.keys)) {
            val code = sipMatch.value.toInt()
            val (label, desc) = sipMap[code]!!
            return DecodedCause("SIP $code", "SIP", label, desc)
        }

        val qMatch = Regex("\\b(\\d{1,3})\\b").find(clean)
        if (qMatch != null) {
            val code = qMatch.value.toIntOrNull()
            if (code != null && q850Map.containsKey(code)) {
                val (label, desc) = q850Map[code]!!
                return DecodedCause("Q.850 #$code", "Q.850", label, desc)
            }
        }

        return DecodedCause(
            rawCode = clean.take(24),
            standard = "UNKNOWN",
            label = "Unrecognized Cause",
            description = "Stored as raw trace for inspection."
        )
    }
}