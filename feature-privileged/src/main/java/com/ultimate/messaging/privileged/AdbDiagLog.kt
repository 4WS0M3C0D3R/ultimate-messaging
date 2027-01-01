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
        _entries.value = emptyList()
        seqCounter = 0L
        logFile?.let { file ->
            runCatching { file.writeText("") }
        }
    }

    enum class ConsoleKind {
        LOG_INFO, LOG_WARN, LOG_ERR,
        PAIR, TLS, MDNS, NATIVE,
        CMD_IN, CMD_OUT, CMD_ERR
    }

    data class ConsoleEntry(
        val seq: Long,
        val timestampMs: Long,
        val kind: ConsoleKind,
        val tag: String,
        val prompt: String? = null,
        val text: String,
        val isAnsi: Boolean = false
    )

    private var seqCounter = 0L
    private val _entries = MutableStateFlow<List<ConsoleEntry>>(emptyList())
    val entries: StateFlow<List<ConsoleEntry>> = _entries.asStateFlow()

    @Synchronized
    fun appendEntry(
        kind: ConsoleKind,
        tag: String,
        text: String,
        prompt: String? = null,
        isAnsi: Boolean = false,
        throwable: Throwable? = null
    ) {
        val now = System.currentTimeMillis()
        val ts = formatter.format(Date(now))
        val detail = throwable?.let { "${it.javaClass.simpleName}: ${it.message}" }
        val formattedText = if (detail != null) "$text — $detail" else text
        val rendered = buildString {
            append("[$ts] [$tag] ")
            if (prompt != null) append("$prompt ")
            append(formattedText)
        }

        if (throwable != null || kind == ConsoleKind.LOG_ERR || kind == ConsoleKind.CMD_ERR) {
            Log.e(TAG, rendered, throwable)
        } else {
            Log.i(TAG, rendered)
        }

        if (!_enabled.value) return

        val entry = ConsoleEntry(
            seq = ++seqCounter,
            timestampMs = now,
            kind = kind,
            tag = tag,
            prompt = prompt,
            text = formattedText,
            isAnsi = isAnsi
        )
        _entries.value = (_entries.value + entry).takeLast(MAX_LINES * 2)

        val next = (_lines.value + rendered).takeLast(MAX_LINES)
        _lines.value = next

        logFile?.let { file ->
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(next.joinToString(separator = "\n", postfix = "\n"))
            }
        }
    }

    fun log(stage: String, message: String, throwable: Throwable? = null) {
        val kind = when {
            throwable != null -> ConsoleKind.LOG_ERR
            stage.startsWith("PAIR") -> ConsoleKind.PAIR
            stage.startsWith("TLS") || stage.startsWith("EXEC_TLS") -> ConsoleKind.TLS
            stage.startsWith("MDNS") -> ConsoleKind.MDNS
            stage.startsWith("NATIVE") -> ConsoleKind.NATIVE
            else -> ConsoleKind.LOG_INFO
        }
        appendEntry(kind = kind, tag = stage, text = message, throwable = throwable)
    }

    fun appendCommand(prompt: String, command: String, output: String, isError: Boolean = false) {
        appendEntry(kind = ConsoleKind.CMD_IN, tag = "TERM", prompt = prompt, text = command)
        appendEntry(
            kind = if (isError) ConsoleKind.CMD_ERR else ConsoleKind.CMD_OUT,
            tag = "TERM",
            text = output.ifBlank { "(empty output)" },
            isAnsi = output.contains('\u001B')
        )
    }

    fun captureNativeLogcatTail(maxLines: Int = 30) {
        runCatching {
            val proc = ProcessBuilder("logcat", "-d", "-v", "brief", "-s", "AdbPairingNative:V")
                .redirectErrorStream(true)
                .start()
            val lines = proc.inputStream.bufferedReader().use { it.readLines() }.takeLast(maxLines)
            proc.waitFor()
            lines.forEach { appendEntry(kind = ConsoleKind.NATIVE, tag = "NATIVE_LOGCAT", text = it) }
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