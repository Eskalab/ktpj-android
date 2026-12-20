package co.eskala.bktpj_notification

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
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Calendar

/**
 * Los 3 momentos del día (reemplazan el recordatorio de cada hora, que el cerebro aprendió a ignorar).
 * Cada momento propone UNA tarea con un texto distinto; la hora cambia cada día dentro de la ventana.
 * Si se ignoran 2 seguidos, ese día no insiste. Mientras hay un pomodoro corriendo, no interrumpe.
 * Lo revisa el worker de 15 min ([SpurTasks.SyncWorker]).
 */
object Momentos {
    private const val PREFS = "spur_momentos"
    private const val CHANNEL_ID = "spur_momentos"
    private const val NOTIF_ID = 9411   // 9401 es la notificación fija del pomodoro

    const val EXTRA_START = "momento_start"     // abrir la app y empezar esta tarea
    const val EXTRA_TAP = "momento_tap"         // se tocó el aviso: cuenta como atendido
    const val EXTRA_SKIP = "momento_skip"       // "Otra": esta no

    /** Tarea que pidió "Empezar" desde un aviso; MainScreen la abre. */
    val startRequest = MutableStateFlow<String?>(null)

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Al empezar el día se limpia lo del día anterior. */
    private fun day(ctx: Context): String {
        val today = HabitDates.today()
        val p = sp(ctx)
        if (p.getString("day", null) != today) {
            p.edit().putString("day", today).putStringSet("sent", emptySet()).putInt("ignored", 0)
                .putBoolean("pending", false).apply()
        }
        return today
    }

    /** El aviso anterior se atendió (tocar, Hecha, Otra, Empezar, o marcar una tarea en la app). */
    fun acted(ctx: Context) {
        day(ctx)
        sp(ctx).edit().putBoolean("pending", false).putInt("ignored", 0).apply()
    }

    fun tick(ctx: Context, tasks: List<SpurTask>) {
        if (BuildConfig.IS_QA) return
        val today = day(ctx)
        val p = sp(ctx)
        val now = Calendar.getInstance()
        val nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val slot = MomentPlan.current(nowMin, today)
        val sent = p.getStringSet("sent", emptySet()).orEmpty()
        // El aviso anterior quedó sin atender: cuenta como ignorado.
        var ignored = p.getInt("ignored", 0)
        if (slot != null && slot.name !in sent && p.getBoolean("pending", false)) ignored++
        val busy = Pomodoro.load(ctx) != null
        if (!MomentPlan.shouldSend(slot, sent, ignored, busy)) {
            if (slot != null && slot.name !in sent) p.edit().putInt("ignored", ignored).putStringSet("sent", sent + slot.name).apply()
            return
        }
        val lastTask = p.getString("last_task", null)
        val task = NextStep.pick(tasks, today, listOfNotNull(lastTask)) ?: return
        post(ctx, slot!!, task)
        p.edit().putStringSet("sent", sent + slot.name).putInt("ignored", ignored).putBoolean("pending", true).apply()
    }

    /** "Otra" desde el aviso: propone la siguiente, ya. */
    fun another(ctx: Context, skipId: String?) {
        acted(ctx)
        val today = HabitDates.today()
        val tasks = SpurTasks.tasks.value.ifEmpty { OfflineCache.get(ctx).tasks.orEmpty().filterNot { it.event } }
        val skipped = (sp(ctx).getStringSet("skipped_$today", emptySet()).orEmpty() + listOfNotNull(skipId))
        sp(ctx).edit().putStringSet("skipped_$today", skipped).apply()
        val task = NextStep.pick(tasks, today, skipped) ?: return
        val now = Calendar.getInstance()
        val slot = MomentPlan.Slot.values().lastOrNull { now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE) >= it.from }
            ?: MomentPlan.Slot.MANANA
        post(ctx, slot, task)
    }

    private fun post(ctx: Context, slot: MomentPlan.Slot, task: SpurTask) {
        val p = sp(ctx)
        val variant = p.getInt("variant", 0) + 1
        val stats = Progress.restore(ctx)
        val comeback = (stats?.daysSinceLastTask(HabitDates.today()) ?: 0) >= 2
        // Con pasos, el aviso propone el siguiente paso (más fácil de empezar que la tarea entera).
        val step = Pasos.next(task.description)
        val shown = if (step != null) task.copy(title = "${Pasos.shown(step.text)} (${task.title})") else task
        val text = MomentPlan.text(slot, shown, variant, stats?.totalTasks ?: 0, comeback)
        p.edit().putInt("variant", variant).putString("last_task", task.id).apply()

        ctx.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL_ID, "Momentos del día", NotificationManager.IMPORTANCE_HIGH))
        val notif = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFCF3F0A.toInt())
            .setContentTitle(text.title)
            .setContentText(text.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.body))
            .setContentIntent(open(ctx, null))
            .addAction(0, "▶ Empezar", open(ctx, task.id))
            .addAction(
                0,
                if (step != null) "✓ Paso hecho" else "✓ Hecha",
                receiver(ctx, if (step != null) ActionReceiver.ACTION_PASO_DONE else ActionReceiver.ACTION_TASK_DONE, task.id),
            )
            .addAction(0, "Otra", receiver(ctx, ActionReceiver.ACTION_MOMENT_OTHER, task.id))
            .setAutoCancel(true)
            .build()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        NotificationManagerCompat.from(ctx).notify(NOTIF_ID, notif)
    }

    fun cancel(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(NOTIF_ID)

    private fun open(ctx: Context, startTaskId: String?): PendingIntent = PendingIntent.getActivity(
        ctx, if (startTaskId == null) 9402 else 9403,
        Intent(ctx, TableroActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_TAP, true)
            .apply { if (startTaskId != null) putExtra(EXTRA_START, startTaskId) },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun receiver(ctx: Context, action: String, taskId: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, "$action:momento".hashCode(),
        Intent(ctx, ActionReceiver::class.java)
            .setAction(action)
            .putExtra(ActionReceiver.EXTRA_TASK_ID, taskId)
            .putExtra(ActionReceiver.EXTRA_NOTIF_ID, NOTIF_ID),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
