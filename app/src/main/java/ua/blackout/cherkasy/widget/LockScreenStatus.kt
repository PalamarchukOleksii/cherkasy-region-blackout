package ua.blackout.cherkasy.widget

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import ua.blackout.cherkasy.R
import ua.blackout.cherkasy.config.MainActivity
import ua.blackout.cherkasy.data.Area
import ua.blackout.cherkasy.data.KYIV
import ua.blackout.cherkasy.data.ScheduleRepository
import ua.blackout.cherkasy.data.Snapshot
import ua.blackout.cherkasy.data.forArea
import ua.blackout.cherkasy.data.usesFallback
import ua.blackout.cherkasy.domain.PowerStatus
import ua.blackout.cherkasy.domain.Timeline
import ua.blackout.cherkasy.work.TickReceiver
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * A silent, pinned notification with the current status. Most phones have no lock-screen widgets,
 * so this is what puts the schedule on the lock screen. Follows the default queue.
 */
object LockScreenStatus {
    private const val CHANNEL = "status"
    private const val ID = 1

    private fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean("lock_screen", false)

    /** The user may have blocked the app's notifications, or just this channel, in system settings. */
    fun isAllowed(context: Context): Boolean {
        val manager = NotificationManagerCompat.from(context)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("lock_screen", enabled).apply()
        update(context)
    }

    @SuppressLint("MissingPermission") // isAllowed covers POST_NOTIFICATIONS
    fun update(context: Context) {
        val manager = NotificationManagerCompat.from(context)
        if (!isEnabled(context)) return manager.cancel(ID)
        createChannel(context)
        if (!isAllowed(context)) return

        val full = ScheduleRepository.snapshot(context).value
        val chosen = QueuePrefs.defaultArea(context)
        val area = if (full?.usesFallback(chosen) == true) Area.REGION else chosen
        val queue = QueuePrefs.default(context)
        val snapshot = full?.forArea(chosen)
        val now = ZonedDateTime.now(KYIV)
        val status = Timeline.status(snapshot, queue, now)
        val text = textFor(status)

        val title = text.time?.let { "${text.title} · ${text.label.lowercase()} $it" + if (text.tomorrow) " завтра" else "" } ?: text.title
        val label = queueLabel(queue, area, short = false)
        val today = now.toLocalDate()
        val todayLine = dayLine("Сьогодні", snapshot, today, queue)
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val refresh = PendingIntent.getBroadcast(
            context, 1, Intent(context, TickReceiver::class.java).setAction(TickReceiver.ACTION_REFRESH),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val fetchedAt = snapshot?.fetchedAt ?: 0
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(if (status is PowerStatus.Off) R.drawable.ic_power_off else R.drawable.ic_bolt)
            .setContentTitle(title)
            // One line when collapsed: only what's still ahead today.
            .setContentText("$label · ${dayLine("Сьогодні", snapshot, today, queue, from = Timeline.minuteOfDay(now))}")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("$label\n$todayLine\n${dayLine("Завтра", snapshot, today.plusDays(1), queue)}"),
            )
            // The timestamp is when the data was fetched, like "Оновлено о" on the widget.
            .setShowWhen(fetchedAt > 0)
            .setWhen(fetchedAt)
            .setSubText(if (snapshot?.lastError != null) "не вдалося оновити" else null)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(R.drawable.ic_refresh, "Оновити", refresh)
            .build()
        manager.notify(ID, notification)
    }

    private fun dayLine(label: String, snapshot: Snapshot?, date: LocalDate, queue: String, from: Int = 0): String {
        val day = Timeline.day(snapshot, date)
        val ranges = day?.queues?.get(queue).orEmpty()
        val ahead = ranges.filter { it.end > from }
        val text = when {
            day == null -> "ще не опубліковано"
            day.queues.isEmpty() -> "не вдалося розібрати"
            ranges.isEmpty() -> "без відключень"
            ahead.isEmpty() -> "більше без відключень"
            else -> ahead.joinToString(", ") { "${Timeline.hhmm(it.start)}–${Timeline.hhmm(it.end)}" }
        }
        return "$label: $text"
    }

    private fun createChannel(context: Context) {
        // Default importance without sound: "silent" (low) notifications can be hidden from the lock screen.
        val channel = NotificationChannel(CHANNEL, "Статус на екрані блокування", NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}
