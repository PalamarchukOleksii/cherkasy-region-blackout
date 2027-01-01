package ua.blackout.cherkasy.work

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.glance.appwidget.updateAll
import ua.blackout.cherkasy.widget.BlackoutWidget
import ua.blackout.cherkasy.widget.BlackoutWidgetReceiver
import ua.blackout.cherkasy.widget.LockScreenStatus

/** Everything that shows the schedule outside the app: the widgets and the lock-screen notification. */
object Updates {
    fun hasWidgets(context: Context): Boolean = AppWidgetManager.getInstance(context)
        .getAppWidgetIds(ComponentName(context, BlackoutWidgetReceiver::class.java)).isNotEmpty()

    private fun inUse(context: Context) = hasWidgets(context) || LockScreenStatus.isEnabled(context)

    /** Redraws with the cached data; doesn't fetch. */
    suspend fun render(context: Context) {
        LockScreenStatus.update(context)
        BlackoutWidget().updateAll(context)
    }

    fun start(context: Context) {
        if (!inUse(context)) return
        RefreshWorker.schedulePeriodic(context)
        TickScheduler.schedule(context)
        RefreshWorker.refreshIfStale(context)
    }

    fun stopIfUnused(context: Context) {
        if (inUse(context)) return
        RefreshWorker.cancel(context)
        TickScheduler.cancel(context)
    }
}
