package com.ultimate.messaging.messages

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import org.json.JSONArray
import org.json.JSONObject

data class SmsRecord(
    val id: Long,
    val address: String,
    val body: String,
    val dateMs: Long,
    val subscriptionId: Int,
    val type: Int,
    val status: Int = -1
)

object SmsRepository {
    private const val PREFS_NAME = "ultimate_trash_store"
    private const val KEY_TRASH = "items_json"
    private const val KEY_HIDDEN = "hidden_keys_json"

    private fun recordKey(r: SmsRecord): String =
        "${r.type}|${r.id}|${r.dateMs}|${r.address.trim()}|${r.body.hashCode()}"

    private fun loadTrashItems(context: Context): MutableList<SmsRecord> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_TRASH, null) ?: return mutableListOf()
        return runCatching {
            val arr = JSONArray(raw)
            MutableList(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                SmsRecord(
                    id = o.optLong("id", 0L),
                    address = o.optString("address", ""),
                    body = o.optString("body", ""),
                    dateMs = o.optLong("dateMs", 0L),
                    subscriptionId = o.optInt("subId", -1),
                    type = o.optInt("type", 0),
                    status = o.optInt("status", -1)
                )
            }
        }.getOrElse { mutableListOf() }
    }

    private fun saveTrashItems(context: Context, items: List<SmsRecord>) {
        val arr = JSONArray()
        items.forEach { r ->
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("address", r.address)
                    put("body", r.body)
                    put("dateMs", r.dateMs)
                    put("subId", r.subscriptionId)
                    put("type", r.type)
                    put("status", r.status)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TRASH, arr.toString())
            .apply()
    }

    private fun loadHiddenKeys(context: Context): MutableSet<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_HIDDEN, null) ?: return mutableSetOf()
        return runCatching {
            val arr = JSONArray(raw)
            MutableSet<String>(arr.length()).apply {
                for (i in 0 until arr.length()) add(arr.optString(i, ""))
            }
        }.getOrElse { mutableSetOf() }
    }

    private fun saveHiddenKeys(context: Context, keys: Set<String>) {
        val arr = JSONArray()
        keys.forEach { arr.put(it) }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HIDDEN, arr.toString())
            .apply()
    }

    fun moveToTrash(context: Context, record: SmsRecord, folderIndex: Int): Boolean {
        val normalizedType = when (folderIndex) {
            0 -> Telephony.Sms.MESSAGE_TYPE_INBOX
            1 -> Telephony.Sms.MESSAGE_TYPE_OUTBOX
            2 -> Telephony.Sms.MESSAGE_TYPE_SENT
            else -> if (record.type != 0) record.type else Telephony.Sms.MESSAGE_TYPE_INBOX
        }
        val trashedRecord = record.copy(type = normalizedType)

        val current = loadTrashItems(context)
        current.removeAll { recordKey(it) == recordKey(trashedRecord) }
        current.add(0, trashedRecord)
        saveTrashItems(context, current)

        // Always mark hidden locally so Inbox/Outbox/Sent immediately reflect deletion even if
        // Telephony provider rejects delete (e.g., not default SMS app or OEM restrictions).
        val hidden = loadHiddenKeys(context)
        hidden.add(recordKey(trashedRecord))
        saveHiddenKeys(context, hidden)

        if (folderIndex != 3 && record.id > 0L) {
            val baseUri = when (folderIndex) {
                0 -> Telephony.Sms.Inbox.CONTENT_URI
                1 -> Telephony.Sms.Outbox.CONTENT_URI
                2 -> Telephony.Sms.Sent.CONTENT_URI
                else -> Telephony.Sms.CONTENT_URI
            }
            val deleted = runCatching {
                context.contentResolver.delete(ContentUris.withAppendedId(baseUri, record.id), null, null)
            }.getOrDefault(0)
            if (deleted <= 0) {
                runCatching {
                    context.contentResolver.delete(
                        Telephony.Sms.CONTENT_URI,
                        "${Telephony.Sms._ID}=?",
                        arrayOf(record.id.toString())
                    )
                }
            }
        }
        return true
    }

    fun restoreFromTrash(context: Context, record: SmsRecord): Boolean {
        val current = loadTrashItems(context)
        val key = recordKey(record)
        val removed = current.removeAll { recordKey(it) == key || (it.id == record.id && it.dateMs == record.dateMs) }
        if (!removed) return false
        saveTrashItems(context, current)

        val hidden = loadHiddenKeys(context)
        hidden.remove(key)
        saveHiddenKeys(context, hidden)

        val targetUri = when (record.type) {
            Telephony.Sms.MESSAGE_TYPE_SENT -> Telephony.Sms.Sent.CONTENT_URI
            Telephony.Sms.MESSAGE_TYPE_OUTBOX -> Telephony.Sms.Outbox.CONTENT_URI
            else -> Telephony.Sms.Inbox.CONTENT_URI
        }
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, record.address)
            put(Telephony.Sms.BODY, record.body)
            put(Telephony.Sms.DATE, record.dateMs)
            put(Telephony.Sms.TYPE, if (record.type == 0) Telephony.Sms.MESSAGE_TYPE_INBOX else record.type)
            if (record.subscriptionId >= 0) put(Telephony.Sms.SUBSCRIPTION_ID, record.subscriptionId)
        }
        return runCatching { context.contentResolver.insert(targetUri, values) != null }.getOrDefault(false)
    }

    fun editMessage(context: Context, record: SmsRecord, folderIndex: Int, newBody: String): Boolean {
        if (folderIndex == 3) {
            val current = loadTrashItems(context)
            val idx = current.indexOfFirst { recordKey(it) == recordKey(record) || (it.id == record.id && it.dateMs == record.dateMs) }
            if (idx < 0) return false
            current[idx] = current[idx].copy(body = newBody)
            saveTrashItems(context, current)
            return true
        }
        if (record.id <= 0L) return false
        val baseUri = when (folderIndex) {
            0 -> Telephony.Sms.Inbox.CONTENT_URI
            1 -> Telephony.Sms.Outbox.CONTENT_URI
            2 -> Telephony.Sms.Sent.CONTENT_URI
            else -> Telephony.Sms.CONTENT_URI
        }
        val values = ContentValues().apply { put(Telephony.Sms.BODY, newBody) }
        val updated = runCatching {
            context.contentResolver.update(ContentUris.withAppendedId(baseUri, record.id), values, null, null)
        }.getOrDefault(0)
        return updated > 0
    }

    fun deletePermanently(context: Context, record: SmsRecord) {
        val targetKey = recordKey(record)
        val current = loadTrashItems(context)
        val idx = current.indexOfFirst { recordKey(it) == targetKey }
        if (idx >= 0) {
            current.removeAt(idx)
        } else {
            current.removeAll { it.id == record.id && it.dateMs == record.dateMs && it.subscriptionId == record.subscriptionId }
        }
        saveTrashItems(context, current)

        val hidden = loadHiddenKeys(context)
        hidden.remove(targetKey)
        saveHiddenKeys(context, hidden)
    }

    fun loadFolder(context: Context, folderIndex: Int, subscriptionId: Int): List<SmsRecord> {
        if (folderIndex == 3) {
            val items = loadTrashItems(context)
            if (subscriptionId < 0) return items
            // Strict SIM match so -1/unset records don't leak across SIM 1 and SIM 2 trash.
            return items.filter { it.subscriptionId == subscriptionId }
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
            Telephony.Sms.TYPE,
            Telephony.Sms.STATUS
        )
        val hidden = loadHiddenKeys(context)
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
                val statIdx = cursor.getColumnIndex(Telephony.Sms.STATUS)
                while (cursor.moveToNext()) {
                    val rowSub = if (subIdx >= 0) cursor.getInt(subIdx) else -1
                    if (subscriptionId < 0 || rowSub < 0 || rowSub == subscriptionId) {
                        val rec = SmsRecord(
                            id = if (idIdx >= 0) cursor.getLong(idIdx) else 0L,
                            address = if (addrIdx >= 0) cursor.getString(addrIdx) ?: "" else "",
                            body = if (bodyIdx >= 0) cursor.getString(bodyIdx) ?: "" else "",
                            dateMs = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L,
                            subscriptionId = rowSub,
                            type = if (typeIdx >= 0) cursor.getInt(typeIdx) else 0,
                            status = if (statIdx >= 0) cursor.getInt(statIdx) else -1
                        )
                        if (!hidden.contains(recordKey(rec))) {
                            out.add(rec)
                        }
                    }
                }
            }
        }
        return out
    }
}
