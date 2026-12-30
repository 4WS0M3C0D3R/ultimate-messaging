package com.ultimate.messaging.call

import android.annotation.SuppressLint
import android.content.Context
import android.provider.CallLog

object CallLogImporter {

    @SuppressLint("MissingPermission")
    fun importRecent(context: Context, limit: Int = 50): List<CallTelemetryRecord> {
        val result = mutableListOf<CallTelemetryRecord>()
        val projection = arrayOf(
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION,
            CallLog.Calls.NUMBER_PRESENTATION,
            CallLog.Calls.FEATURES,
            CallLog.Calls.PHONE_ACCOUNT_ID,
            CallLog.Calls.VIA_NUMBER
        )
        return try {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                null,
                null,
                "${CallLog.Calls.DATE} DESC"
            )?.use { c ->
                val idxNum = c.getColumnIndex(CallLog.Calls.NUMBER)
                val idxType = c.getColumnIndex(CallLog.Calls.TYPE)
                val idxDate = c.getColumnIndex(CallLog.Calls.DATE)
                val idxDur = c.getColumnIndex(CallLog.Calls.DURATION)
                val idxPres = c.getColumnIndex(CallLog.Calls.NUMBER_PRESENTATION)
                val idxFeat = c.getColumnIndex(CallLog.Calls.FEATURES)

                while (c.moveToNext() && result.size < limit) {
                    val number = if (idxNum >= 0) c.getString(idxNum).orEmpty() else ""
                    val typeInt = if (idxType >= 0) c.getInt(idxType) else -1
                    val dateMs = if (idxDate >= 0) c.getLong(idxDate) else 0L
                    val durationSec = if (idxDur >= 0) c.getLong(idxDur) else 0L
                    val presInt = if (idxPres >= 0) c.getInt(idxPres) else -1
                    val featMask = if (idxFeat >= 0) c.getInt(idxFeat) else 0

                    val direction = when (typeInt) {
                        CallLog.Calls.INCOMING_TYPE -> CallDirection.INCOMING
                        CallLog.Calls.OUTGOING_TYPE -> CallDirection.OUTGOING
                        CallLog.Calls.MISSED_TYPE -> CallDirection.MISSED
                        CallLog.Calls.REJECTED_TYPE -> CallDirection.REJECTED
                        CallLog.Calls.BLOCKED_TYPE -> CallDirection.BLOCKED
                        CallLog.Calls.VOICEMAIL_TYPE -> CallDirection.VOICEMAIL
                        else -> CallDirection.UNKNOWN
                    }
                    val presentation = when (presInt) {
                        CallLog.Calls.PRESENTATION_ALLOWED -> CallPresentation.ALLOWED
                        CallLog.Calls.PRESENTATION_RESTRICTED -> CallPresentation.RESTRICTED
                        CallLog.Calls.PRESENTATION_PAYPHONE -> CallPresentation.PAYPHONE
                        else -> CallPresentation.UNKNOWN
                    }
                    val features = buildList {
                        if ((featMask and CallLog.Calls.FEATURES_HD_CALL) != 0) add("HD")
                        if ((featMask and CallLog.Calls.FEATURES_WIFI) != 0) add("WIFI")
                        if ((featMask and CallLog.Calls.FEATURES_VIDEO) != 0) add("VIDEO")
                        //if ((featMask and CallLog.Calls.FEATURES_VOLTE) != 0) add("VOLTE")
                    }

                    val idxName = c.getColumnIndex(CallLog.Calls.CACHED_NAME)
                    val idxAcct = c.getColumnIndex(CallLog.Calls.PHONE_ACCOUNT_ID)
                    val idxVia = c.getColumnIndex(CallLog.Calls.VIA_NUMBER)
                    val cachedName = if (idxName >= 0) c.getString(idxName).orEmpty() else ""
                    val accountId = if (idxAcct >= 0) c.getString(idxAcct).orEmpty() else ""
                    val viaNumber = if (idxVia >= 0) c.getString(idxVia).orEmpty() else ""
                    val metaLabel = listOfNotNull(
                        cachedName.takeIf { it.isNotBlank() },
                        viaNumber.takeIf { it.isNotBlank() }?.let { "via $it" },
                        accountId.takeIf { it.isNotBlank() }?.let { "acct:$it" }
                    ).joinToString(" • ")

                    result.add(
                        CallTelemetryRecord(
                            id = 0L,
                            source = "CALL_LOG",
                            direction = direction,
                            handle = number.ifBlank { "RESTRICTED" },
                            normalizedNumber = number.replace(Regex("[^+0-9]"), ""),
                            presentation = presentation,
                            carrierName = metaLabel,
                            features = features,
                            timing = CallTiming(
                                initiatedMs = dateMs,
                                activeMs = if (durationSec > 0) dateMs else null,
                                disconnectedMs = if (durationSec > 0) dateMs + (durationSec * 1000L) else dateMs
                            )
                        )
                    )
                }
            }
            result
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }
}