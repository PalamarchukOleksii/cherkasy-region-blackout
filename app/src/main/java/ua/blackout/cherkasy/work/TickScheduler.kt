package ua.blackout.cherkasy.work

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import ua.blackout.cherkasy.config.LauncherIcon
import ua.blackout.cherkasy.data.KYIV
import ua.blackout.cherkasy.data.ScheduleRepository
import ua.blackout.cherkasy.domain.Timeline
import ua.blackout.cherkasy.widget.WidgetClock
import java.time.ZonedDateTime

/**
 * Re-renders widgets at the next on/off boundary or half-hour mark. The alarm is exact, because
 * Android stretches inexact ones to 10 minutes and the status would flip late. It doesn't wake the
 * phone: if the screen is off nobody is looking, and it fires as soon as the device wakes.
 */
object TickScheduler {
    private fun pendingIntent(context: Context) = PendingIntent.getBroadcast(
        context, 0, Intent(context, TickReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun schedule(context: Context) {
        val snapshot = ScheduleRepository.snapshot(context).value
        val at = Timeline.nextTick(snapshot, ZonedDateTime.now(KYIV)).toInstant().toEpochMilli()
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
            alarms.setExact(AlarmManager.RTC, at, pendingIntent(context))
        } else {
            alarms.setWindow(AlarmManager.RTC, at, 60_000, pendingIntent(context))
        }
    }

    fun cancel(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(pendingIntent(context))
    }
}

class TickReceiver : BroadcastReceiver() {
    companion object {
        /** The notification's "Оновити" button. */
        const val ACTION_REFRESH = "ua.blackout.cherkasy.REFRESH"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                WidgetClock.tick.value = System.currentTimeMillis()
                TickScheduler.schedule(context) // first, so a failed redraw can't break the chain
                when (intent.action) {
                    // After an app update, refetch so widgets don't keep data the old version parsed.
                    Intent.ACTION_MY_PACKAGE_REPLACED, ACTION_REFRESH -> RefreshWorker.refreshNow(context)
                    // Catches up as soon as the phone wakes, even if the periodic job was held back.
                    else -> RefreshWorker.refreshIfStale(context)
                }
                LauncherIcon.restoreIfUnreachable(context)
                Updates.render(context)
            } finally {
                pending.finish()
            }
        }
    }
}
