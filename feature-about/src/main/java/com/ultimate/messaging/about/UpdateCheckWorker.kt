package com.ultimate.messaging.about

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class UpdateCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!AutoUpdatePrefs.isEnabled(applicationContext)) {
            return Result.success()
        }
        val repoSlug = inputData.getString(KEY_REPO_SLUG).orEmpty()
        if (repoSlug.isBlank()) return Result.failure()

        val policy = AutoUpdatePrefs.getNetworkPolicy(applicationContext)
        if (!UpdateNotifier.isNetworkAllowed(applicationContext, policy)) {
            return Result.retry()
        }

        return runCatching {
            val fetched = withContext(Dispatchers.IO) {
                GitHubReleaseUpdater.fetchAllReleases(repoSlug)
            }
            AutoUpdatePrefs.recordCheck(
                context = applicationContext,
                timestampMs = System.currentTimeMillis(),
                latestTag = fetched.firstOrNull()?.tagName,
                count = fetched.size
            )
            val installedVersionName = runCatching {
                @Suppress("DEPRECATION")
                applicationContext.packageManager
                    .getPackageInfo(applicationContext.packageName, 0)
                    .versionName
            }.getOrNull().orEmpty()
            val currentTag = "v${installedVersionName.removePrefix("v").trim()}"
            val newer = if (installedVersionName.isNotBlank()) {
                fetched.firstOrNull {
                    GitHubReleaseUpdater.compareSemverDesc(it.tagName, currentTag) < 0
                }
            } else {
                null
            }
            if (newer != null) {
                UpdateNotifier.notifyNewUpdate(
                    context = applicationContext,
                    release = newer,
                    showPopup = true,
                    autoDownloadIfAllowed = true
                )
            }
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "ultimate_auto_update_15m"
        const val KEY_REPO_SLUG = "repo_slug"

        fun syncSchedule(context: Context, repoSlug: String, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }

            val networkType = when (AutoUpdatePrefs.getNetworkPolicy(context)) {
                UpdateNetworkPolicy.WIFI -> NetworkType.UNMETERED
                UpdateNetworkPolicy.DATA, UpdateNetworkPolicy.ANY -> NetworkType.CONNECTED
            }

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(networkType)
                .build()

            val requestedMinutes = AutoUpdatePrefs.getCheckIntervalMinutes(context)
            val effectiveMinutes = requestedMinutes.coerceAtLeast(15).toLong()

            val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(effectiveMinutes, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setInputData(workDataOf(KEY_REPO_SLUG to repoSlug))
                .build()
            wm.enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}