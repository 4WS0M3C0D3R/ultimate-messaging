package com.ultimate.messaging.privileged

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AdbDiagLog {
    private const val TAG = "WlAdbDiag"
    private const val MAX_LINES = 120
    private val formatter = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(value: Boolean) {
        _enabled.value = value
    }

    fun clear() {
        _lines.value = emptyList()
    }

    @Synchronized
    fun log(stage: String, message: String, throwable: Throwable? = null) {
        val ts = formatter.format(Date())
        val detail = throwable?.let { "${it.javaClass.simpleName}: ${it.message}" }
        val entry = if (detail != null) "[$ts] [$stage] $message — $detail" else "[$ts] [$stage] $message"

        if (throwable != null) {
            Log.e(TAG, entry, throwable)
        } else {
            Log.i(TAG, entry)
        }

        if (!_enabled.value) return

        val next = (_lines.value + entry).takeLast(MAX_LINES)
        _lines.value = next
    }
}