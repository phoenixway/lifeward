package app.john.clinical.ui

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import app.john.clinical.MainActivity
import app.john.clinical.model.Workspace
import app.john.clinical.model.agenda
import app.john.clinical.model.reminderBatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val CHANNEL = "review-times"
private const val ALERT = 601
private fun Context.settings() = getSharedPreferences(CHANNEL, Context.MODE_PRIVATE)
private fun Context.allowed(): Boolean {
    val manager = getSystemService(NotificationManager::class.java) ?: return false
    return manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE &&
        (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
}

// Only anonymous timestamps cross the boundary to Android's alarm receiver.
internal object ReviewAlarms {
    @Synchronized
    fun update(context: Context, data: Workspace? = null, enabled: Boolean? = null): Boolean {
        val prefs = context.settings()
        val active = enabled ?: prefs.getBoolean("on", false)
        if (!active && enabled == null) return true
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return false
        val signal = PendingIntent.getBroadcast(context, ALERT, Intent(context, ReviewReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (!active) {
            prefs.edit().clear().apply()
            alarms.cancel(signal)
            manager.cancel(ALERT)
            return true
        }
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Час перегляду", NotificationManager.IMPORTANCE_DEFAULT))
        if (!context.allowed()) return false
        val now = System.currentTimeMillis()
        val previous = prefs.getStringSet("times", emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()
        val times = data?.agenda(now)?.mapNotNull { it.at }?.toSet() ?: previous
        val batch = reminderBatch(times, previous, now)
        val future = batch.future
        val next = future.minOrNull()
        if (next == null) alarms.cancel(signal)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, signal)
        prefs.edit().putBoolean("on", true).putStringSet("times", future.mapTo(hashSetOf()) { it.toString() }).apply()
        if (batch.notify) {
            val open = PendingIntent.getActivity(context, ALERT,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            manager.notify(ALERT, Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("Час переглянути план")
                .setContentText("Відкрийте «Кейси» → «План».")
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(open).setAutoCancel(true).build())
        } else if (times.none { it <= now }) manager.cancel(ALERT)
        return true
    }
}

class ReviewReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching { ReviewAlarms.update(context) }
    }
}

@Composable
internal fun ReminderSync(data: Workspace?) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(data) {
        if (data != null) withContext(Dispatchers.Default) {
            runCatching { ReviewAlarms.update(context, data) }
        }
    }
}

@Composable
internal fun ReminderSettings(data: Workspace, close: () -> Unit) {
    val context = LocalContext.current
    val active = context.settings().getBoolean("on", false)
    var failed by remember { mutableStateOf(false) }
    fun set(on: Boolean) {
        if (runCatching { ReviewAlarms.update(context, data, on) }.getOrDefault(false)) close()
        else failed = true
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) set(true) else failed = true
    }
    AlertDialog(onDismissRequest = close, title = { Text("Локальні сповіщення") }, text = {
        Text(if (failed || active && !context.allowed()) "Перевірте дозвіл і канал у налаштуваннях Android. Строки залишаються в плані."
            else "Для майбутніх строків усіх активних кейсів. Без імен і змісту. Система може затримати сигнал. Перевіряйте план у застосунку.")
    }, confirmButton = {
        TextButton(onClick = {
            if (!active && Build.VERSION.SDK_INT >= 33 && !context.allowed())
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else set(!active)
        }) { Text(if (active) "Вимкнути" else "Увімкнути") }
    }, dismissButton = { TextButton(onClick = close) { Text("Назад") } })
}
