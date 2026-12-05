package com.lagradost.cloudstream3.utils

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import androidx.preference.PreferenceManager
import androidx.core.content.edit
import com.lagradost.cloudstream3.BuildConfig
import com.lagradost.cloudstream3.CommonActivity.showToast
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.ui.settings.ApkUpdater
import com.lagradost.cloudstream3.ui.settings.GithubReleases
import com.lagradost.cloudstream3.utils.AppContextUtils.setDefaultFocus
import com.lagradost.cloudstream3.utils.Coroutines.ioSafe
import com.lagradost.cloudstream4.AppSettings
import com.lagradost.cloudstream4.viewmodels.DigestPair
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Compatibility entry point for the original preference screen. */
object InAppUpdater {
    suspend fun Activity.runAutoUpdate(checkAutoUpdate: Boolean = true): Boolean {
        if (!GithubReleases.isDistributionBuild) return false
        val preferences = PreferenceManager.getDefaultSharedPreferences(this)
        if (checkAutoUpdate && !preferences.getBoolean(getString(R.string.auto_update_key), true)) {
            return false
        }

        return try {
            val update = GithubReleases.getRelease(
                GithubReleases.APK_USERNAME,
                GithubReleases.APK_REPOSITORY,
                false,
                GithubReleases.APK_PRERELEASE,
                GithubReleases.APK_CONTENT_TYPE,
            )
            if ((update.versionCode ?: return false) <= BuildConfig.VERSION_CODE) return false
            if (checkAutoUpdate && update.nodeId == preferences.getString(getString(R.string.skip_update_key), "")) {
                return false
            }
            val digest = DigestPair.parse(update.digest) ?: return false
            withContext(Dispatchers.Main) {
                if (isFinishing || isDestroyed) return@withContext false
                val builder = AlertDialog.Builder(this@runAutoUpdate, R.style.AlertDialogCustom)
                    .setTitle(getString(R.string.new_update_format).format(BuildConfig.VERSION_NAME, update.displayName))
                    .setMessage(update.changeLog)
                    .setPositiveButton(R.string.update) { _, _ ->
                        ioSafe {
                            try {
                                ApkUpdater.update(AppSettings(this@runAutoUpdate), update.downloadUrl, digest) { _, _ -> }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                logError(e)
                                runOnUiThread { showToast(R.string.download_failed) }
                            }
                        }
                    }
                    .setNegativeButton(R.string.cancel) { _, _ -> }
                if (checkAutoUpdate) {
                    builder.setNeutralButton(R.string.skip_update) { _, _ ->
                        preferences.edit { putString(getString(R.string.skip_update_key), update.nodeId) }
                    }
                }
                builder.show().setDefaultFocus()
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logError(e)
            if (checkAutoUpdate) false else withContext(Dispatchers.Main) {
                if (!isFinishing && !isDestroyed) {
                    AlertDialog.Builder(this@runAutoUpdate)
                        .setTitle(R.string.next_update_check_failed)
                        .setMessage(R.string.next_update_check_failed_message)
                        .setPositiveButton(android.R.string.ok, null).show().setDefaultFocus()
                }
                // A failed request is not a successful check with no update.
                true
            }
        }
    }
}
