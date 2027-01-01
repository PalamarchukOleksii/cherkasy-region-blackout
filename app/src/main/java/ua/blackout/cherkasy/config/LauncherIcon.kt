package ua.blackout.cherkasy.config

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import ua.blackout.cherkasy.work.Updates

/**
 * Shows or hides the app's launcher icon by switching the launcher alias in the manifest.
 * [MainActivity] itself stays enabled, so widgets can always open it.
 */
object LauncherIcon {
    private fun alias(context: Context) = ComponentName(context, "ua.blackout.cherkasy.config.ConfigActivity")

    fun isHidden(context: Context): Boolean =
        context.packageManager.getComponentEnabledSetting(alias(context)) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED

    fun setHidden(context: Context, hidden: Boolean) = context.packageManager.setComponentEnabledSetting(
        alias(context),
        if (hidden) PackageManager.COMPONENT_ENABLED_STATE_DISABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
        PackageManager.DONT_KILL_APP,
    )

    /** With no widget left to tap, a hidden icon would leave no obvious way into the app: bring it back. */
    fun restoreIfUnreachable(context: Context) {
        if (isHidden(context) && !Updates.hasWidgets(context)) setHidden(context, false)
    }
}
