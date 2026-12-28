package com.ultimate.messaging.messages

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import org.json.JSONArray
import org.json.JSONObject

enum class TrashSortOrder(val label: String) {
    LIFO("LIFO"),
    FIFO("FIFO"),
    SENDER("Sender"),
    DATE("Msg Date"),
    SIZE("Size")
}

data class SmsRecord(
    val id: Long,
    val address: String,
    val body: String,
    val dateMs: Long,
    val subscriptionId: Int,
    val type: Int,
    val status: Int = -1,
    val isMms: Boolean = false,
    val partCount: Int = 0
)

private data class TrashEntry(
    val record: SmsRecord,
    val trashSeq: Long,
    val trashedAtMs: Long
)

object SmsRepository {
    private const val PREFS_NAME = "ultimate_trash_store"
    private const val KEY_TRASH = "items_json"
    private const val KEY_HIDDEN = "hidden_keys_json"
    private const val KEY_TRASH_SEQ = "trash_seq_counter"
    private const val KEY_TRASH_SORT = "trash_sort_order"

    private const val MMS_ADDR_TYPE_FROM = 137
    private const val MMS_ADDR_TYPE_TO = 151

    private fun recordKey(r: SmsRecord): String =
        "${if (r.isMms) "MMS" else "SMS"}|${r.type}|${r.id}|${r.dateMs}|${r.address.trim()}|${r.body.hashCode()}"

    fun getTrashSortOrder(context: Context): TrashSortOrder {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_TRASH_SORT, TrashSortOrder.LIFO.name)
        return runCatching { TrashSortOrder.valueOf(raw ?: TrashSortOrder.LIFO.name) }
            .getOrDefault(TrashSortOrder.LIFO)
    }

    fun setTrashSortOrder(context: Context, order: TrashSortOrder) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TRASH_SORT, order.name)
            .apply()
    }

    private fun nextTrashSeq(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val next = prefs.getLong(KEY_TRASH_SEQ, 0L) + 1L
        prefs.edit().putLong(KEY_TRASH_SEQ, next).apply()
        return next
    }

    private fun loadTrashEntries(context: Context): MutableList<TrashEntry> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_TRASH, null) ?: return mutableListOf()
        return runCatching {
            val arr = JSONArray(raw)
            val total = arr.length()
            MutableList(total) { i ->
                val o = arr.getJSONObject(i)
                val rec = SmsRecord(
                    id = o.optLong("id", 0L),
                    address = o.optString("address", ""),
                    body = o.optString("body", ""),
                    dateMs = o.optLong("dateMs", 0L),
                    subscriptionId = o.optInt("subId", -1),
                    type = o.optInt("type", 0),
                    status = o.optInt("status", -1),
                    isMms = o.optBoolean("isMms", false),
                    partCount = o.optInt("partCount", 0)
                )
                val fallbackSeq = (total - i).toLong()
                val seq = if (o.has("trashSeq")) o.optLong("trashSeq", fallbackSeq) else fallbackSeq
                val trashedAt = if (o.has("trashedAtMs")) o.optLong("trashedAtMs", rec.dateMs) else rec.dateMs
                TrashEntry(record = rec, trashSeq = seq, trashedAtMs = trashedAt)
            }
        }.getOrElse { mutableListOf() }
    }

    private fun saveTrashEntries(context: Context, entries: List<TrashEntry>) {
        val arr = JSONArray()
        entries.forEach { entry ->
            val r = entry.record
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("address", r.address)
                    put("body", r.body)
                    put("dateMs", r.dateMs)
                    put("subId", r.subscriptionId)
                    put("type", r.type)
                    put("status", r.status)
                    put("isMms", r.isMms)
                    put("partCount", r.partCount)
                    put("trashSeq", entry.trashSeq)
                    put("trashedAtMs", entry.trashedAtMs)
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
            val set = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "")
                if (item.isNotEmpty()) set.add(item)
            }
            set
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

    private fun sortTrashEntries(entries: List<TrashEntry>, order: TrashSortOrder): List<TrashEntry> =
        when (order) {
            TrashSortOrder.LIFO -> entries.sortedWith(
                compareByDescending<TrashEntry> { it.trashSeq }
                    .thenByDescending { it.trashedAtMs }
            )
            TrashSortOrder.FIFO -> entries.sortedWith(
                compareBy<TrashEntry> { it.trashSeq }
                    .thenBy { it.trashedAtMs }
            )
            TrashSortOrder.SENDER -> entries.sortedWith(
                compareBy<TrashEntry> { it.record.address.trim().lowercase() }
                    .thenByDescending { it.trashSeq }
            )
            TrashSortOrder.DATE -> entries.sortedWith(
                compareByDescending<TrashEntry> { it.record.dateMs }
                    .thenByDescending { it.trashSeq }
            )
            TrashSortOrder.SIZE -> entries.sortedWith(
                compareByDescending<TrashEntry> { it.record.body.length }
                    .thenByDescending { it.trashSeq }
            )
        }

    fun writeMmsMessage(
        context: Context,
        address: String,
        body: String,
        subject: String = "",
        subscriptionId: Int = -1,
        messageBox: Int = Telephony.Mms.MESSAGE_BOX_DRAFT,
        dateMs: Long = System.currentTimeMillis(),
        isIncoming: Boolean = false
    ): Uri? {
        val boxUri = when (messageBox) {
            Telephony.Mms.MESSAGE_BOX_INBOX -> Telephony.Mms.Inbox.CONTENT_URI
            Telephony.Mms.MESSAGE_BOX_SENT -> Telephony.Mms.Sent.CONTENT_URI
            Telephony.Mms.MESSAGE_BOX_OUTBOX -> Telephony.Mms.Outbox.CONTENT_URI
            else -> Telephony.Mms.Draft.CONTENT_URI
        }

        val headerValues = ContentValues().apply {
            put(Telephony.Mms.MESSAGE_BOX, messageBox)
            put(Telephony.Mms.DATE, (dateMs / 1000L).coerceAtLeast(0L))
            put(Telephony.Mms.DATE_SENT, (dateMs / 1000L).coerceAtLeast(0L))
            put(Telephony.Mms.READ, if (isIncoming) 0 else 1)
            put(Telephony.Mms.SEEN, if (isIncoming) 0 else 1)
            put(Telephony.Mms.MESSAGE_TYPE, if (isIncoming) 132 else 128) // m-retrieve-conf / m-send-req
            put(Telephony.Mms.MMS_VERSION, 0x12)
            put(Telephony.Mms.CONTENT_TYPE, "application/vnd.wap.multipart.related")
            if (subject.isNotBlank()) put(Telephony.Mms.SUBJECT, subject)
            if (subscriptionId >= 0) put(Telephony.Mms.SUBSCRIPTION_ID, subscriptionId)
        }

        val insertedUri = runCatching {
            context.contentResolver.insert(boxUri, headerValues)
        }.getOrNull() ?: return null

        val mmsId = ContentUris.parseId(insertedUri)
        if (mmsId <= 0L) return insertedUri

        if (address.isNotBlank()) {
            val addrUri = Uri.parse("content://mms/$mmsId/addr")
            val addrValues = ContentValues().apply {
                put("address", address.trim())
                put("type", if (isIncoming) MMS_ADDR_TYPE_FROM else MMS_ADDR_TYPE_TO)
                put("charset", 106) // UTF-8
            }
            runCatching { context.contentResolver.insert(addrUri, addrValues) }
        }

        if (body.isNotBlank()) {
            val partUri = Uri.parse("content://mms/$mmsId/part")
            val partValues = ContentValues().apply {
                put("seq", 0)
                put("ct", "text/plain")
                put("name", "text_0.txt")
                put("chset", 106) // UTF-8
                put("text", body)
            }
            runCatching { context.contentResolver.insert(partUri, partValues) }
        }

        return insertedUri
    }

    fun moveToTrash(context: Context, record: SmsRecord, folderIndex: Int): Boolean {
        val normalizedType = when (folderIndex) {
            0 -> Telephony.Sms.MESSAGE_TYPE_INBOX
            1 -> Telephony.Sms.MESSAGE_TYPE_OUTBOX
            2 -> Telephony.Sms.MESSAGE_TYPE_SENT
            else -> if (record.type != 0) record.type else Telephony.Sms.MESSAGE_TYPE_INBOX
        }
        val trashedRecord = record.copy(type = normalizedType)
        val newEntry = TrashEntry(
            record = trashedRecord,
            trashSeq = nextTrashSeq(context),
            trashedAtMs = System.currentTimeMillis()
        )

        val current = loadTrashEntries(context)
        current.removeAll { recordKey(it.record) == recordKey(trashedRecord) }
        current.add(0, newEntry)
        saveTrashEntries(context, current)

        val hidden = loadHiddenKeys(context)
        hidden.add(recordKey(trashedRecord))
        saveHiddenKeys(context, hidden)

        if (folderIndex != 3 && record.id > 0L) {
            if (record.isMms) {
                runCatching {
                    context.contentResolver.delete(
                        ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, record.id),
                        null,
                        null
                    )
                }
            } else {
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
        }
        return true
    }

    fun restoreFromTrash(context: Context, record: SmsRecord): Boolean {
        val current = loadTrashEntries(context)
        val key = recordKey(record)
        val removed = current.removeAll {
            recordKey(it.record) == key ||
                (it.record.id == record.id && it.record.dateMs == record.dateMs && it.record.isMms == record.isMms)
        }
        if (!removed) return false
        saveTrashEntries(context, current)

        val hidden = loadHiddenKeys(context)
        hidden.remove(key)
        saveHiddenKeys(context, hidden)

        if (record.isMms) {
            val box = when (record.type) {
                Telephony.Mms.MESSAGE_BOX_SENT -> Telephony.Mms.MESSAGE_BOX_SENT
                Telephony.Mms.MESSAGE_BOX_OUTBOX -> Telephony.Mms.MESSAGE_BOX_OUTBOX
                Telephony.Mms.MESSAGE_BOX_DRAFT -> Telephony.Mms.MESSAGE_BOX_DRAFT
                else -> Telephony.Mms.MESSAGE_BOX_INBOX
            }
            return writeMmsMessage(
                context = context,
                address = record.address,
                body = if (record.body == "[MMS message]") "" else record.body,
                subscriptionId = record.subscriptionId,
                messageBox = box,
                dateMs = record.dateMs,
                isIncoming = box == Telephony.Mms.MESSAGE_BOX_INBOX
            ) != null
        }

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
            val current = loadTrashEntries(context)
            val idx = current.indexOfFirst {
                recordKey(it.record) == recordKey(record) ||
                    (it.record.id == record.id && it.record.dateMs == record.dateMs && it.record.isMms == record.isMms)
            }
            if (idx < 0) return false
            current[idx] = current[idx].copy(record = current[idx].record.copy(body = newBody))
            saveTrashEntries(context, current)
            return true
        }
        if (record.isMms || record.id <= 0L) return false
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
        val current = loadTrashEntries(context)
        val idx = current.indexOfFirst { recordKey(it.record) == targetKey }
        if (idx >= 0) {
            current.removeAt(idx)
        } else {
            current.removeAll {
                it.record.id == record.id &&
                    it.record.dateMs == record.dateMs &&
                    it.record.subscriptionId == record.subscriptionId &&
                    it.record.isMms == record.isMms
            }
        }
        saveTrashEntries(context, current)

        val hidden = loadHiddenKeys(context)
        hidden.remove(targetKey)
        saveHiddenKeys(context, hidden)
    }

    fun loadFolder(
        context: Context,
        folderIndex: Int,
        subscriptionId: Int,
        trashSortOrder: TrashSortOrder = TrashSortOrder.LIFO
    ): List<SmsRecord> {
        if (folderIndex == 3) {
            val entries = loadTrashEntries(context)
            val filtered = if (subscriptionId < 0) entries else entries.filter { it.record.subscriptionId == subscriptionId }
            return sortTrashEntries(filtered, trashSortOrder).map { it.record }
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
        if (folderIndex == 0) {
            out.addAll(loadMmsBox(context, Telephony.Mms.Inbox.CONTENT_URI, subscriptionId, hidden))
            out.sortByDescending { it.dateMs }
        } else if (folderIndex == 2) {
            out.addAll(loadMmsBox(context, Telephony.Mms.Sent.CONTENT_URI, subscriptionId, hidden))
            out.sortByDescending { it.dateMs }
        }
        return out
    }

    private fun loadMmsBox(
        context: Context,
        uri: Uri,
        subscriptionId: Int,
        hidden: Set<String>
    ): List<SmsRecord> {
        val projection = arrayOf(
            Telephony.Mms._ID,
            Telephony.Mms.DATE,
            Telephony.Mms.SUBSCRIPTION_ID,
            Telephony.Mms.MESSAGE_BOX,
            Telephony.Mms.SUBJECT
        )
        val out = mutableListOf<SmsRecord>()
        runCatching {
            context.contentResolver.query(uri, projection, null, null, "${Telephony.Mms.DATE} DESC")?.use { c ->
                val idIdx = c.getColumnIndex(Telephony.Mms._ID)
                val dateIdx = c.getColumnIndex(Telephony.Mms.DATE)
                val subIdx = c.getColumnIndex(Telephony.Mms.SUBSCRIPTION_ID)
                val boxIdx = c.getColumnIndex(Telephony.Mms.MESSAGE_BOX)
                val subjIdx = c.getColumnIndex(Telephony.Mms.SUBJECT)

                while (c.moveToNext()) {
                    val id = if (idIdx >= 0) c.getLong(idIdx) else 0L
                    val rowSub = if (subIdx >= 0) c.getInt(subIdx) else -1
                    if (subscriptionId >= 0 && rowSub >= 0 && rowSub != subscriptionId) continue

                    val rawDate = if (dateIdx >= 0) c.getLong(dateIdx) else 0L
                    val dateMs = if (rawDate in 1..9_999_999_999L) rawDate * 1000L else rawDate
                    val subject = if (subjIdx >= 0) c.getString(subjIdx).orEmpty() else ""
                    val address = queryMmsSender(context, id).ifBlank { "MMS" }
                    val (body, partCount) = queryMmsBodyAndParts(context, id, subject)

                    val rec = SmsRecord(
                        id = id,
                        address = address,
                        body = body.ifBlank { "[MMS message]" },
                        dateMs = dateMs,
                        subscriptionId = rowSub,
                        type = if (boxIdx >= 0) c.getInt(boxIdx) else Telephony.Sms.MESSAGE_TYPE_INBOX,
                        isMms = true,
                        partCount = partCount
                    )
                    if (!hidden.contains(recordKey(rec))) out.add(rec)
                }
            }
        }
        return out
    }

    private fun queryMmsSender(context: Context, mmsId: Long): String {
        if (mmsId <= 0L) return ""
        val addrUri = Uri.parse("content://mms/$mmsId/addr")
        return runCatching {
            context.contentResolver.query(addrUri, arrayOf("address", "type"), null, null, null)?.use { c ->
                val addrIdx = c.getColumnIndex("address")
                val typeIdx = c.getColumnIndex("type")
                var fallback = ""
                while (c.moveToNext()) {
                    val addr = if (addrIdx >= 0) c.getString(addrIdx).orEmpty() else ""
                    val type = if (typeIdx >= 0) c.getInt(typeIdx) else -1
                    if (addr.isNotBlank() && addr != "insert-address-token") {
                        if (type == MMS_ADDR_TYPE_FROM || type == MMS_ADDR_TYPE_TO) return addr
                        if (fallback.isEmpty()) fallback = addr
                    }
                }
                fallback
            }
        }.getOrNull().orEmpty()
    }

    private fun queryMmsBodyAndParts(context: Context, mmsId: Long, subject: String): Pair<String, Int> {
        if (mmsId <= 0L) return subject to 0
        val partUri = Uri.parse("content://mms/$mmsId/part")
        var text = ""
        var parts = 0
        runCatching {
            context.contentResolver.query(partUri, arrayOf("_id", "ct", "text", "_data"), null, null, null)?.use { c ->
                val ctIdx = c.getColumnIndex("ct")
                val textIdx = c.getColumnIndex("text")
                while (c.moveToNext()) {
                    parts++
                    val ct = if (ctIdx >= 0) c.getString(ctIdx).orEmpty() else ""
                    if (ct == "text/plain" && text.isEmpty()) {
                        text = if (textIdx >= 0) c.getString(textIdx).orEmpty() else ""
                    }
                }
            }
        }
        val combined = listOfNotNull(
            subject.takeIf { it.isNotBlank() }?.let { "Subject: $it" },
            text.takeIf { it.isNotBlank() }
        ).joinToString(" • ")
        return combined to parts
    }
}