package ua.blackout.cherkasy.config

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import ua.blackout.cherkasy.widget.LockScreenStatus
import ua.blackout.cherkasy.work.Updates

/** Lock-screen status, launcher icon, and the system permissions that keep background updates on time. */
@Composable
internal fun SystemSettings() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var lockScreen by remember { mutableStateOf(false) }
    var iconHidden by remember { mutableStateOf(false) }
    var hasWidgets by remember { mutableStateOf(false) }
    var unrestricted by remember { mutableStateOf(true) }

    fun reload() {
        lockScreen = LockScreenStatus.isEnabled(context) && LockScreenStatus.isAllowed(context)
        iconHidden = LauncherIcon.isHidden(context)
        hasWidgets = Updates.hasWidgets(context)
        unrestricted = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }

    fun setLockScreen(on: Boolean) {
        LockScreenStatus.setEnabled(context, on)
        if (on) Updates.start(context) else Updates.stopIfUnused(context)
        reload()
        // Blocked in system settings (or refused for good): only the user can allow it there.
        if (on && !lockScreen) openNotificationSettings(context)
    }

    // All of this can change outside the app: widgets, notifications, battery mode.
    LifecycleResumeEffect(Unit) {
        LauncherIcon.restoreIfUnreachable(context)
        LockScreenStatus.update(context)
        reload()
        onPauseOrDispose {}
    }

    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // No prompt is shown after a second refusal; then the system settings are the only way.
        val refusedForGood = !granted && Build.VERSION.SDK_INT >= 33 &&
            activity?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == false
        if (granted || refusedForGood) setLockScreen(true)
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Налаштування", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        SettingSwitch(
            title = "Показувати на екрані блокування",
            detail = "Тихе постійне сповіщення зі статусом вашої черги. Якщо його не видно, дозвольте сповіщення на екрані блокування в налаштуваннях телефону.",
            checked = lockScreen,
            onChange = { on ->
                if (on && Build.VERSION.SDK_INT >= 33 && !LockScreenStatus.isAllowed(context)) {
                    askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else setLockScreen(on)
            },
        )
        SettingSwitch(
            title = "Приховати іконку додатка",
            detail = if (hasWidgets) "Додаток закриється й надалі відкриватиметься дотиком до віджета. Якщо прибрати всі віджети, іконка повернеться. " +
                "На деяких телефонах у меню додатків лишається системний ярлик «Про додаток»."
            else "Спершу додайте віджет на екран — через нього відкриватиметься додаток.",
            checked = iconHidden,
            enabled = hasWidgets || iconHidden,
            onChange = { LauncherIcon.setHidden(context, it); reload() },
        )
        if (!unrestricted) SettingAction(
            title = "Оновлення у фоні",
            detail = "Система може затримувати оновлення, щоб економити заряд. Дозвольте додатку працювати без обмежень.",
            button = "Дозволити",
            onClick = { requestUnrestricted(context) },
        )
        // Xiaomi's own switch, off by default; there's no API to read its state.
        if (isXiaomi) SettingAction(
            title = "Автозапуск",
            detail = "На Xiaomi, Redmi та POCO увімкніть автозапуск, інакше віджет може не оновлюватися після перезавантаження.",
            button = "Відкрити",
            onClick = { openAutostart(context) },
        )
    }
}

@Composable
private fun SettingSwitch(title: String, detail: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(24.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingText(title, detail, Modifier.weight(1f).padding(end = 12.dp))
            Switch(checked = checked, onCheckedChange = null, enabled = enabled)
        }
    }
}

@Composable
private fun SettingAction(title: String, detail: String, button: String, onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(24.dp)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingText(title, detail, Modifier.weight(1f).padding(end = 12.dp))
            FilledTonalButton(onClick = onClick) { Text(button) }
        }
    }
}

@Composable
private fun SettingText(title: String, detail: String, modifier: Modifier) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val isXiaomi = Build.MANUFACTURER.equals("xiaomi", ignoreCase = true)

private fun appUri(context: Context) = Uri.fromParts("package", context.packageName, null)

/** Opens the first of [intents] this phone has. */
private fun openFirst(context: Context, vararg intents: Intent) {
    for (intent in intents) {
        try {
            return context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) { // vendor screens may not be exported
        }
    }
}

private fun openNotificationSettings(context: Context) = openFirst(
    context,
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri(context)),
)

@SuppressLint("BatteryLife") // not on Google Play; the widget is useless when its data is hours old
private fun requestUnrestricted(context: Context) = openFirst(
    context,
    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, appUri(context)),
    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
)

private fun openAutostart(context: Context) = openFirst(
    context,
    Intent().setComponent(
        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
    ),
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri(context)),
)
