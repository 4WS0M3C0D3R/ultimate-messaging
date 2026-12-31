package com.ultimate.messaging.privileged

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AdbDiagLog {
    private const val TAG = "WlAdbDiag"
    private const val MAX_LINES = 120
    private const val LOG_FILE_NAME = "adb_diag_console.log"
    private val formatter = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private var logFile: File? = null

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        val file = File(context.applicationContext.filesDir, LOG_FILE_NAME)
        val isNewFile = logFile?.absolutePath != file.absolutePath
        logFile = file

        if (file.exists()) {
            val restored = runCatching { file.readLines().takeLast(MAX_LINES) }
                .getOrDefault(emptyList())
            if (restored.isNotEmpty()) {
                _lines.value = if (isNewFile) {
                    (restored + _lines.value).takeLast(MAX_LINES)
                } else {
                    restored
                }
            }
        }
    }

    fun setEnabled(value: Boolean) {
        _enabled.value = value
    }

    @Synchronized
    fun clear() {
        _lines.value = emptyList()
        logFile?.let { file ->
            runCatching {
                if (file.exists()) {
                    FileOutputStream(file, false).use { /* truncate */ }
                    file.delete()
                }
            }
        }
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

        logFile?.let { file ->
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(next.joinToString(separator = "\n", postfix = "\n"))
            }
        }
    }
}