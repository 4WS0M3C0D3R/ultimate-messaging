package com.ultimate.messaging.privileged

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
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

    private var persistentProcess: Process? = null
    private var persistentWriter: BufferedWriter? = null
    private var persistentReader: BufferedReader? = null
  
    @Synchronized
    private fun ensurePersistentShell(workDir: File?) {
        if (persistentProcess?.isAlive == true && persistentWriter != null && persistentReader != null) {
            return
        }
        resetLocalShell()
        val process = ProcessBuilder("/system/bin/sh")
            .apply {
                if (workDir != null && workDir.isDirectory) directory(workDir)
                redirectErrorStream(true)
            }
            .start()
        persistentProcess = process
        persistentWriter = BufferedWriter(OutputStreamWriter(process.outputStream))
        persistentReader = BufferedReader(InputStreamReader(process.inputStream))
    }
  
    @Synchronized
    fun resetLocalShell() {
        runCatching { persistentWriter?.close() }
        runCatching { persistentReader?.close() }
        runCatching { persistentProcess?.destroyForcibly() }
        persistentWriter = null
        persistentReader = null
        persistentProcess = null
    }
  
    @Synchronized
    fun execLocalShell(command: String, workDir: File? = null): Result<String> = runCatching {
        if (command.trim() == "reset-shell") {
            resetLocalShell()
            return@runCatching "Local shell restarted."
        }
        ensurePersistentShell(workDir)
        val writer = persistentWriter ?: error("shell stdin unavailable")
        val reader = persistentReader ?: error("shell stdout unavailable")
        val marker = "__UM_END_${System.nanoTime()}__"
  
        writer.write(command)
        writer.newLine()
        writer.write("echo $marker")
        writer.newLine()
        writer.flush()
  
        val sb = StringBuilder()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.trim() == marker) break
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(line)
        }
        sb.toString().trim()
    }.onFailure {
        resetLocalShell()
    }
  }