package com.lagradost.cloudstream3.ui.catalog

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.tracking.CatalogEntry
import com.lagradost.cloudstream3.tracking.TrackingRegistry
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Local, best-effort release notifications. No network or exact alarm permission required. */
object ReleaseReminder {
    private const val CHANNEL = "next_catalog_releases"
    private fun key(profile: String, entry: CatalogEntry): String {
        val input = "${TrackingRegistry.identity(profile)}|${CatalogIdentity.key(entry.media)}|${entry.releaseAtMs}"
        return "release-" + MessageDigest.getInstance("SHA-256").digest(input.toByteArray()).joinToString("") { "%02x".format(it) }
    }
    private fun path(profile: String, key: String) = "$profile/next_catalog_reminders/$key"
    fun isSet(profile: String, entry: CatalogEntry) = getKey<Boolean>(path(profile, key(profile, entry))) == true
    fun toggle(context: Context, profile: String, entry: CatalogEntry): Boolean? {
        val date = entry.releaseAtMs ?: return null
        val key = key(profile, entry)
        val work = WorkManager.getInstance(context)
        if (date <= System.currentTimeMillis()) return null
        if (isSet(profile, entry)) {
            setKey(path(profile, key), false)
            work.cancelUniqueWork(key)
            if (CatalogStore.isPending(profile, entry.media)) CatalogStore.remove(profile, entry.media)
            return false
        }
        if (date <= System.currentTimeMillis() || !NotificationManagerCompat.from(context).areNotificationsEnabled()) return null
        val request = OneTimeWorkRequestBuilder<ReleaseReminderWorker>()
            .setInitialDelay(date - System.currentTimeMillis(), TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("profile" to profile, "identity" to TrackingRegistry.identity(profile), "key" to key, "title" to entry.media.title.take(300)))
            .build()
        setKey(path(profile, key), true)
        CatalogStore.reserve(profile, entry.media)
        work.enqueueUniqueWork(key, ExistingWorkPolicy.REPLACE, request)
        return true
    }
    internal fun notify(context: Context, profile: String, identity: String, key: String, title: String): Boolean {
        // Profile deletion or cancellation invalidates scheduled notifications.
        if (getKey<String>("$profile/next_tracking_identity") != identity || getKey<Boolean>(path(profile, key)) != true) return true
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.next_catalog_upcoming), NotificationManager.IMPORTANCE_DEFAULT))
        }
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(context.getString(R.string.next_catalog_release_notice))
            .setContentText(title)
            .setAutoCancel(true)
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { intent ->
            builder.setContentIntent(PendingIntent.getActivity(context, key.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
        // The date is a catalog release date, not confirmation of streaming availability.
        try { NotificationManagerCompat.from(context).notify(key.hashCode(), builder.build()) } catch (_: SecurityException) { return false }
        setKey(path(profile, key), false)
        return true
    }
}

class ReleaseReminderWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val profile = inputData.getString("profile") ?: return Result.failure()
        val identity = inputData.getString("identity") ?: return Result.failure()
        val key = inputData.getString("key") ?: return Result.failure()
        val title = inputData.getString("title") ?: return Result.failure()
        return if (ReleaseReminder.notify(applicationContext, profile, identity, key, title)) Result.success() else Result.failure()
    }
}
