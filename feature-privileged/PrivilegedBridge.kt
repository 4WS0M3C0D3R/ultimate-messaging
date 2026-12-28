package com.ultimate.messaging.privileged

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class PrivilegeMode {
    NONE,
    SHIZUKU,
    ROOT_SU
}

data class PrivilegeSnapshot(
    val shizukuInstalled: Boolean,
    val shizukuBinderActive: Boolean,
    val shizukuPermissionGranted: Boolean,
    val rootAvailable: Boolean,
    val activeMode: PrivilegeMode,
    val detail: String
)

object PrivilegedBridge {
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val SHIZUKU_PERMISSION = "moe.shizuku.permission.API_V23"

    fun isShizukuInstalled(context: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                SHIZUKU_PACKAGE,
                PackageManager.PackageInfoFlags.of(0)
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        }
        true
    }.getOrDefault(false)

    suspend fun probe(context: Context, checkRoot: Boolean = true): PrivilegeSnapshot =
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            val installed = isShizukuInstalled(appCtx)
            val binderActive = probeShizukuBinder()
            val shizukuPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                appCtx.checkSelfPermission(SHIZUKU_PERMISSION) == PackageManager.PERMISSION_GRANTED
            } else {
                installed
            }

            val rootOk = if (checkRoot) probeRootSu() else false
            val mode = when {
                rootOk -> PrivilegeMode.ROOT_SU
                binderActive && shizukuPerm -> PrivilegeMode.SHIZUKU
                else -> PrivilegeMode.NONE
            }

            val detail = buildString {
                append("Shizuku: ")
                append(
                    when {
                        !installed -> "not installed"
                        binderActive && shizukuPerm -> "binder ready + granted"
                        binderActive -> "binder ready (permission pending)"
                        else -> "installed (service inactive)"
                    }
                )
                if (checkRoot) {
                    append(" • Root(su): ")
                    append(if (rootOk) "available" else "not granted")
                }
            }

            PrivilegeSnapshot(
                shizukuInstalled = installed,
                shizukuBinderActive = binderActive,
                shizukuPermissionGranted = shizukuPerm,
                rootAvailable = rootOk,
                activeMode = mode,
                detail = detail
            )
        }

    suspend fun runRootShell(command: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val code = process.waitFor()
            if (code != 0) {
                error("su exited with $code: $output")
            }
            output
        }
    }

    private fun probeShizukuBinder(): Boolean {
        // Reflective Shizuku probe so compilation never fails if Shizuku SDK isn't on classpath.
        return runCatching {
            val clazz = Class.forName("rikka.shizuku.Shizuku")
            val ping = clazz.getMethod("pingBinder").invoke(null) as? Boolean
            ping == true
        }.getOrDefault(false)
    }

    private fun probeRootSu(): Boolean = runCatching {
        val process = ProcessBuilder("su", "-c", "id")
            .redirectErrorStream(false)
            .start()
        process.inputStream.bufferedReader().use { it.readText() }
        process.errorStream.bufferedReader().use { it.readText() }
        process.waitFor() == 0
    }.getOrDefault(false)
}