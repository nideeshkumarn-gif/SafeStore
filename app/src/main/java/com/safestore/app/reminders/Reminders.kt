package com.safestore.app.reminders

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.safestore.app.MainActivity
import com.safestore.app.R
import com.safestore.app.data.VaultData
import com.safestore.app.data.daysUntil
import com.safestore.app.data.expiryText
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * Daily expiry reminders.
 *
 * The vault is encrypted and locked in the background, so the worker cannot read
 * document titles. Whenever the vault changes, a small index (document id, folder
 * name, date) is saved privately, and notifications show only the folder name and date.
 * Document titles never appear on the lock screen.
 */
object Reminders {
    private const val CHANNEL = "expiry_reminders"
    private const val WORK = "expiry_check"
    private const val NOTIFICATION_ID = 1001

    /** Reminders go out 30, 7 and 1 day(s) before, on the day, and the day after. */
    private val THRESHOLDS = setOf(30L, 7L, 1L, 0L, -1L)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("reminders", Context.MODE_PRIVATE)
    private fun indexFile(ctx: Context) = File(ctx.filesDir, "reminders.json")

    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean("enabled", true)

    fun hasPermission(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    /** True once: the first time there is something to remind about and permission is missing. */
    fun shouldAskPermission(ctx: Context): Boolean =
        isEnabled(ctx) && !hasPermission(ctx) && !prefs(ctx).getBoolean("asked", false)

    fun markAsked(ctx: Context) = prefs(ctx).edit().putBoolean("asked", true).apply()

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("enabled", on).apply()
        if (on) schedule(ctx) else WorkManager.getInstance(ctx).cancelUniqueWork(WORK)
    }

    /** Runs once a day at about 9 AM. KEEP leaves an existing schedule untouched. */
    fun schedule(ctx: Context) {
        if (!isEnabled(ctx)) return
        val now = LocalDateTime.now()
        var next = now.toLocalDate().atTime(9, 0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        val delay = Duration.between(now, next).toMinutes()
        val request = PeriodicWorkRequestBuilder<ExpiryWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(delay, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Called by the vault on every change while it is unlocked. */
    fun writeIndex(ctx: Context, data: VaultData) {
        val names = data.folders.associate { it.id to it.name }
        val arr = JSONArray()
        data.docs.forEach { d ->
            val exp = d.expiry ?: return@forEach
            arr.put(
                JSONObject().put("id", d.id).put("folderId", d.folderId)
                    .put("folder", names[d.folderId] ?: "Documents").put("expiry", exp)
            )
        }
        runCatching { indexFile(ctx).writeText(arr.toString()) }
    }

    fun check(ctx: Context) {
        if (!isEnabled(ctx)) return
        val file = indexFile(ctx)
        if (!file.exists()) return
        val arr = runCatching { JSONArray(file.readText()) }.getOrNull() ?: return

        val sent = prefs(ctx).getStringSet("sent", emptySet()).orEmpty().toMutableSet()
        val liveIds = mutableSetOf<String>()
        val lines = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.getString("id")
            val expiry = o.getLong("expiry")
            val folderId = o.getString("folderId")
            liveIds += id
            val days = daysUntil(expiry)
            if (days !in THRESHOLDS) continue
            val key = "$id:$expiry:$days"
            if (key in sent) continue
            sent += key
            lines += "${o.getString("folder")} · ${expiryText(folderId, expiry)}"
        }
        // Forget entries for documents that no longer exist.
        sent.retainAll { it.substringBefore(':') in liveIds }
        prefs(ctx).edit().putStringSet("sent", sent).apply()

        if (lines.isNotEmpty()) notify(ctx, lines)
    }

    private fun notify(ctx: Context, lines: List<String>) {
        if (!hasPermission(ctx)) return
        val manager = ctx.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Expiry reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Reminders for IDs, policies, bills and warranties that are due or expiring"
            }
        )
        val open = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = if (lines.size == 1) "A document needs attention" else "${lines.size} documents need attention"
        val style = NotificationCompat.InboxStyle().also { s -> lines.take(6).forEach { s.addLine(it) } }
        val notification = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(lines.first())
            .setStyle(style)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // Permission revoked meanwhile — nothing to do.
        }
    }
}

class ExpiryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Reminders.check(applicationContext)
        return Result.success()
    }
}
