package com.ultimate.messaging.messages

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import androidx.core.content.ContextCompat
import com.ultimate.messaging.pdu.DeliveryReportStore
import com.ultimate.messaging.pdu.IncomingCaptureStore
import java.util.concurrent.atomic.AtomicBoolean

class TelephonyProviderObserver(
    private val context: Context,
    handler: Handler = Handler(Looper.getMainLooper())
) : ContentObserver(handler) {

    private val appContext = context.applicationContext
    private val registered = AtomicBoolean(false)
    private val syncRunnable = Runnable { syncOnce() }
    private val observerHandler = handler

    @Volatile
    private var lastSeenSmsId: Long = -1L

    fun start() {
        if (!hasReadSmsPermission()) return
        if (!registered.compareAndSet(false, true)) return

        seedInitialWatermark()
        runCatching {
            appContext.contentResolver.registerContentObserver(
                Telephony.Sms.CONTENT_URI,
                true,
                this
            )
            appContext.contentResolver.registerContentObserver(
                Telephony.MmsSms.CONTENT_URI,
                true,
                this
            )
        }
    }

    fun stop() {
        if (!registered.compareAndSet(true, false)) return
        observerHandler.removeCallbacks(syncRunnable)
        runCatching {
            appContext.contentResolver.unregisterContentObserver(this)
        }
    }

    override fun onChange(selfChange: Boolean, uri: Uri?) {
        super.onChange(selfChange, uri)
        if (!hasReadSmsPermission()) return
        observerHandler.removeCallbacks(syncRunnable)
        observerHandler.postDelayed(syncRunnable, 350L)
    }

    fun syncOnce() {
        if (!hasReadSmsPermission()) return
        syncSmsInboxAndStatus()
        syncMmsInbox()
    }

    private fun hasReadSmsPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED

    private fun seedInitialWatermark() {
        runCatching {
            appContext.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms._ID),
                null,
                null,
                "${Telephony.Sms._ID} DESC LIMIT 1"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    lastSeenSmsId = cursor.getLong(0)
                }
            }
        }
    }

    private fun syncSmsInboxAndStatus() {
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.TYPE,
            Telephony.Sms.STATUS,
            Telephony.Sms.DATE,
            Telephony.Sms.SUBSCRIPTION_ID
        )
        runCatching {
            appContext.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                if (lastSeenSmsId > 0L) "${Telephony.Sms._ID} > ?" else null,
                if (lastSeenSmsId > 0L) arrayOf(lastSeenSmsId.toString()) else null,
                "${Telephony.Sms._ID} ASC LIMIT 100"
            )?.use { cursor ->
                val idxId = cursor.getColumnIndexOrThrow(Telephony.Sms._ID)
                val idxAddr = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val idxBody = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val idxType = cursor.getColumnIndexOrThrow(Telephony.Sms.TYPE)
                val idxStatus = cursor.getColumnIndexOrThrow(Telephony.Sms.STATUS)
                val idxSub = cursor.getColumnIndexOrThrow(Telephony.Sms.SUBSCRIPTION_ID)

                val existingSms = IncomingCaptureStore.smsDelivers.value
                while (cursor.moveToNext()) {
                    val rowId = cursor.getLong(idxId)
                    if (rowId > lastSeenSmsId) lastSeenSmsId = rowId

                    val address = cursor.getString(idxAddr).orEmpty()
                    val body = cursor.getString(idxBody).orEmpty()
                    val type = cursor.getInt(idxType)
                    val status = cursor.getInt(idxStatus)
                    val subId = cursor.getInt(idxSub)

                    if (type == Telephony.Sms.MESSAGE_TYPE_INBOX) {
                        val alreadyCaptured = existingSms.any {
                            it.body == body && sameAddress(it.originator, address)
                        }
                        if (!alreadyCaptured && body.isNotBlank()) {
                            IncomingCaptureStore.recordSmsDeliver(
                                originator = address.ifBlank { "PROVIDER" },
                                body = body,
                                subscriptionId = subId,
                                rawPduHex = "PROVIDER_ROW_$rowId"
                            )
                        }
                    } else if (
                        type == Telephony.Sms.MESSAGE_TYPE_SENT &&
                        status != Telephony.Sms.STATUS_NONE
                    ) {
                        DeliveryReportStore.recordProviderStatus(
                            destination = address,
                            messageBody = body,
                            providerStatus = status
                        )
                    }
                }
            }
        }
    }

    private fun syncMmsInbox() {
        val uri = Telephony.Mms.Inbox.CONTENT_URI
        val projection = arrayOf(
            Telephony.Mms._ID,
            Telephony.Mms.MESSAGE_BOX,
            Telephony.Mms.MESSAGE_SIZE,
            Telephony.Mms.SUBSCRIPTION_ID
        )
        runCatching {
            appContext.contentResolver.query(
                uri,
                projection,
                null,
                null,
                "${Telephony.Mms._ID} DESC LIMIT 20"
            )?.use { cursor ->
                val idxId = cursor.getColumnIndexOrThrow(Telephony.Mms._ID)
                val idxSize = cursor.getColumnIndexOrThrow(Telephony.Mms.MESSAGE_SIZE)
                val idxSub = cursor.getColumnIndexOrThrow(Telephony.Mms.SUBSCRIPTION_ID)
                val knownIds = IncomingCaptureStore.mmsEvents.value.map { it.transactionId }.toSet()

                while (cursor.moveToNext()) {
                    val mmsId = cursor.getLong(idxId)
                    val txKey = "mms_row_$mmsId"
                    if (txKey in knownIds) continue
                    val size = cursor.getInt(idxSize)
                    val subId = cursor.getInt(idxSub)
                    IncomingCaptureStore.recordMmsEvent(
                        messageType = "provider-mms-inbox",
                        transactionId = txKey,
                        from = "PROVIDER",
                        contentLocation = uri.toString(),
                        sizeBytes = size.coerceAtLeast(0),
                        subscriptionId = subId,
                        rawHex = ""
                    )
                }
            }
        }
    }

    private fun sameAddress(a: String, b: String): Boolean {
        val da = a.filter { it.isDigit() }.takeLast(10)
        val db = b.filter { it.isDigit() }.takeLast(10)
        return da.isNotEmpty() && da == db
    }
}
