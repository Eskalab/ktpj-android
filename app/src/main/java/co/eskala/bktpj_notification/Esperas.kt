package co.eskala.bktpj_notification

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Una espera corriendo ("Hervir las papas", termina a las 7:40). */
data class Espera(val id: Long, val text: String, val task: String, val endsAt: Long, val taskId: String = "") {
    fun remaining(now: Long = System.currentTimeMillis()) = (endsAt - now).coerceAtLeast(0L)

    companion object {
        /** Una por línea: id|endsAt|texto|tarea|taskId (los | del texto se cambian por /). */
        fun encode(list: List<Espera>): String =
            list.joinToString("\n") { e -> listOf(e.id, e.endsAt, e.text.replace('|', '/'), e.task.replace('|', '/'), e.taskId).joinToString("|") }

        fun decode(s: String?): List<Espera> = s.orEmpty().lines().mapNotNull { l ->
            val p = l.split('|')
            if (p.size !in 4..5) null
            else Espera(p[0].toLongOrNull() ?: return@mapNotNull null, p[2], p[3], p[1].toLongOrNull() ?: return@mapNotNull null, p.getOrElse(4) { "" })
        }
    }
}

/**
 * Pasos de espera (hervir, hornear, que carguen): corren en segundo plano mientras haces lo siguiente.
 * El cerebro disperso olvida lo que no ve (ceguera al tiempo), así que el reloj queda en la notificación
 * y al terminar suena como alarma, repetida, hasta que tocas "Listo".
 */
object Esperas {
    private const val PREFS = "spur_esperas"
    private const val CH_RUN = "spur_espera_run"
    private const val CH_END = "spur_espera_fin"
    private const val NOTIF_BASE = 9700
    const val ACTION_END = "co.eskala.bktpj_notification.ESPERA_END"
    const val ACTION_DONE = "co.eskala.bktpj_notification.ESPERA_DONE"
    const val EXTRA_ID = "espera_id"

    private val _list = MutableStateFlow<List<Espera>>(emptyList())
    val list: StateFlow<List<Espera>> = _list.asStateFlow()

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context): List<Espera> = Espera.decode(sp(ctx).getString("list", null)).also { _list.value = it }

    private fun save(ctx: Context, l: List<Espera>) {
        _list.value = l
        sp(ctx).edit().putString("list", Espera.encode(l)).apply()
    }

    private fun notifId(e: Espera) = NOTIF_BASE + (e.id % 200).toInt()

    fun start(ctx: Context, stepText: String, taskTitle: String, minutes: Int, taskId: String = "") {
        val now = System.currentTimeMillis()
        val e = Espera(now, Pasos.label(stepText).ifBlank { taskTitle }, taskTitle, now + minutes * 60_000L, taskId)
        save(ctx, load(ctx) + e)
        arm(ctx, e)
        postRunning(ctx, e)
    }

    /** "Listo": apaga la alarma (o cancela una espera que aún corre). */
    fun done(ctx: Context, id: Long) {
        val l = load(ctx)
        l.firstOrNull { it.id == id }?.let { e ->
            ctx.getSystemService(AlarmManager::class.java).cancel(pi(ctx, ACTION_END, e))
            NotificationManagerCompat.from(ctx).cancel(notifId(e))
        }
        save(ctx, l.filterNot { it.id == id })
    }

    /** Espera de esta tarea que sigue corriendo (o null). */
    fun runningFor(taskId: String, list: List<Espera> = _list.value, now: Long = System.currentTimeMillis()): Espera? =
        list.firstOrNull { it.taskId == taskId && it.endsAt > now }

    /** Volviste a la tarea: las esperas suyas que ya sonaron se apagan solas. */
    fun clearFinished(ctx: Context, taskId: String) {
        val now = System.currentTimeMillis()
        load(ctx).filter { it.taskId == taskId && it.endsAt <= now }.forEach { done(ctx, it.id) }
    }

    /** Se acabó el tiempo: alarma insistente (suena hasta que la toques). */
    fun fire(ctx: Context, id: Long) {
        val e = load(ctx).firstOrNull { it.id == id } ?: return
        ensureChannels(ctx)
        val n = NotificationCompat.Builder(ctx, CH_END)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFB3261E.toInt())
            .setContentTitle("⏳ Ya: ${e.text}")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setContentText(if (e.taskId.isNotEmpty()) "Pasó el tiempo · vuelve a «${e.task}»" else "Pasó el tiempo · ${e.task}")
            .addAction(0, "✓ Listo", pi(ctx, ACTION_DONE, e))
            .setDeleteIntent(pi(ctx, ACTION_DONE, e))
            .apply { if (e.taskId.isNotEmpty()) addAction(0, "▶ Volver a la tarea", back(ctx, e)) }
            .setContentIntent(if (e.taskId.isNotEmpty()) back(ctx, e) else PendingIntent.getActivity(
                ctx, 9701, Intent(ctx, TableroActivity::class.java).putExtra(Pomodoro.EXTRA_OPEN, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ))
            .build().apply { flags = flags or android.app.Notification.FLAG_INSISTENT }
        post(ctx, notifId(e), n)
    }

    /** Tras reiniciar: rearma las que siguen corriendo y hace sonar las que ya pasaron. */
    fun rearm(ctx: Context) {
        val now = System.currentTimeMillis()
        load(ctx).forEach { if (it.endsAt > now) { arm(ctx, it); postRunning(ctx, it) } else fire(ctx, it.id) }
    }

    private fun arm(ctx: Context, e: Espera) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val p = pi(ctx, ACTION_END, e)
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, e.endsAt, p)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, e.endsAt, p)
    }

    private fun postRunning(ctx: Context, e: Espera) {
        ensureChannels(ctx)
        post(ctx, notifId(e), NotificationCompat.Builder(ctx, CH_RUN)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("⏳ ${e.text}")
            .setContentText("Mientras tanto, sigue con lo siguiente. Te aviso.")
            .setWhen(e.endsAt).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "Ya está", pi(ctx, ACTION_DONE, e))
            .build())
    }

    /** Abre la app con el pomodoro de la tarea de la espera (apaga la alarma al llegar). */
    private fun back(ctx: Context, e: Espera): PendingIntent = PendingIntent.getActivity(
        ctx, ("volver" + e.id).hashCode(),
        Intent(ctx, TableroActivity::class.java).putExtra(Momentos.EXTRA_TAP, true).putExtra(Momentos.EXTRA_START, e.taskId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_RUN, "Esperas en curso", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_END, "Esperas terminadas (alarma)", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
            )
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 600)
        })
    }

    private fun pi(ctx: Context, action: String, e: Espera): PendingIntent = PendingIntent.getBroadcast(
        ctx, (action + e.id).hashCode(),
        Intent(ctx, EsperaReceiver::class.java).setAction(action).putExtra(EXTRA_ID, e.id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun post(ctx: Context, id: Int, n: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        NotificationManagerCompat.from(ctx).notify(id, n)
    }
}

class EsperaReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        val id = intent.getLongExtra(Esperas.EXTRA_ID, -1L)
        when (intent.action) {
            Esperas.ACTION_END -> Esperas.fire(ctx, id)
            Esperas.ACTION_DONE -> Esperas.done(ctx, id)
        }
    }
}
