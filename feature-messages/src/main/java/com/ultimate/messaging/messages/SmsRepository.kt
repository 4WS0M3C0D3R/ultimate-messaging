package com.ultimate.messaging.messages

import android.content.Context
import android.net.Uri
import android.provider.Telephony
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SmsRecord(
    val id: Long,
    val address: String,
    val body: String,
    val dateMs: Long,
    val subscriptionId: Int,
    val type: Int
)

object SmsRepository {
    private val _trash = MutableStateFlow<List<SmsRecord>>(emptyList())
    val trash: StateFlow<List<SmsRecord>> = _trash.asStateFlow()

    fun moveToTrash(record: SmsRecord) {
        _trash.value = listOf(record) + _trash.value
    }

    fun loadFolder(context: Context, folderIndex: Int, subscriptionId: Int): List<SmsRecord> {
        if (folderIndex == 3) {
            return _trash.value.filter { subscriptionId < 0 || it.subscriptionId < 0 || it.subscriptionId == subscriptionId }
        }
        val uri: Uri = when (folderIndex) {
            0 -> Telephony.Sms.Inbox.CONTENT_URI
            1 -> Telephony.Sms.Outbox.CONTENT_URI
            2 -> Telephony.Sms.Sent.CONTENT_URI
            else -> Telephony.Sms.CONTENT_URI
        }
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.SUBSCRIPTION_ID,
            Telephony.Sms.TYPE
        )
        val out = mutableListOf<SmsRecord>()
        runCatching {
            context.contentResolver.query(
                uri,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(Telephony.Sms._ID)
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val subIdx = cursor.getColumnIndex(Telephony.Sms.SUBSCRIPTION_ID)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
                while (cursor.moveToNext()) {
                    val rowSub = if (subIdx >= 0) cursor.getInt(subIdx) else -1
                    if (subscriptionId < 0 || rowSub < 0 || rowSub == subscriptionId) {
                        out.add(
                            SmsRecord(
                                id = if (idIdx >= 0) cursor.getLong(idIdx) else 0L,
                                address = if (addrIdx >= 0) cursor.getString(addrIdx) ?: "" else "",
                                body = if (bodyIdx >= 0) cursor.getString(bodyIdx) ?: "" else "",
                                dateMs = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L,
                                subscriptionId = rowSub,
                                type = if (typeIdx >= 0) cursor.getInt(typeIdx) else 0
                            )
                        )
                    }
                }
            }
        }
        return out
    }
}
