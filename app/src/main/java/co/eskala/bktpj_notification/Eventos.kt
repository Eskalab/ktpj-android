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
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * EVENTO = algo que PASA en un momento (docs/MODELO.md). Como un niño: el cuaderno tiene dos hojas,
 * "cosas que tengo que hacer" (Tareas) y "cosas que pasan en un día y una hora" (Eventos).
 *   · Si yo no hago nada, ¿igual pasa? Sí → Evento (cita, viaje, compras que ya hice). No → Tarea.
 *   · Futuro: cuenta atrás y aviso 1 h antes; a su hora pregunta "¿Pasó?".  Pasado: queda anotado y suma.
 *   · Un evento tiene 0..n tareas de antes (preparar) y de después (seguimiento). Una tarea, 0 o 1 evento.
 *   · Toda tarea hecha también queda en el tiempo (calendario), pero sigue siendo tarea.
 */
object EventPlan {
    private val ES = Locale("es", "CO")
    private val DAY = DateTimeFormatter.ofPattern("d MMM", ES)
    private val HOUR = DateTimeFormatter.ofPattern("h:mm a", ES)

    /** Ya llegó su hora y nadie dijo si pasó. */
    fun needsConfirm(e: SpurTask, now: Long): Boolean = e.event && (e.at ?: Long.MAX_VALUE) <= now

    /** Próximos (aún no llega la hora), del más cercano al más lejano. */
    fun upcoming(events: List<SpurTask>, now: Long): List<SpurTask> =
        events.filter { it.event && (it.at ?: 0L) > now }.sortedBy { it.at }

    /** "15 dic · 10:00 a. m." */
    fun whenLabel(at: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val d = Instant.ofEpochMilli(at).atZone(zone)
        return "${DAY.format(d).replace(".", "")} · ${HOUR.format(d)}"
    }

    /** Cuenta atrás corta: "en 25 min", "en 3 h", "hoy 7:00 p. m.", "mañana 10:00 a. m.", "en 5 días". */
    fun countdown(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        if (at < now) return "ya pasó la hora"
        val mins = (at - now) / 60_000
        if (mins < 60) return "en ${mins.coerceAtLeast(1)} min"
        val d = Instant.ofEpochMilli(at).atZone(zone)
        val days = java.time.temporal.ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), d.toLocalDate())
        return when {
            mins < 6 * 60 -> "en ${mins / 60} h"
            days == 0L -> "hoy ${HOUR.format(d)}"
            days == 1L -> "mañana ${HOUR.format(d)}"
            else -> "en $days días"
        }
    }

    /** Tareas del evento: (antes, después). Antes = vencen hasta el día del evento o sin fecha. */
    fun split(tasks: List<SpurTask>, event: SpurTask, zone: ZoneId = ZoneId.systemDefault()): Pair<List<SpurTask>, List<SpurTask>> {
        val mine = tasks.filter { it.eventId == event.id }
        val day = event.at?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } ?: event.due?.let(LocalDate::parse)
        val (after, before) = mine.partition { t -> day != null && t.due != null && LocalDate.parse(t.due) > day }
        return before to after
    }

    /** Hora en ms del día [day] (YYYY-MM-DD) a las [hour]:[minute] locales. */
    fun at(day: String, hour: Int, minute: Int, zone: ZoneId = ZoneId.systemDefault()): Long =
        LocalDate.parse(day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
}

/** Avisos de los eventos que vienen: 1 h antes y a su hora ("¿Pasó?"). Se rearman en cada sincronización. */
object Eventos {
    private const val CH = "spur_eventos"
    const val ACTION_SOON = "co.eskala.bktpj_notification.EVENTO_SOON"
    const val ACTION_AT = "co.eskala.bktpj_notification.EVENTO_AT"
    const val ACTION_CONFIRM = "co.eskala.bktpj_notification.EVENTO_CONFIRM"
    const val EXTRA_ID = "evento_id"
    private const val SOON_MS = 60 * 60_000L

    private fun notifId(id: String) = 9900 + (id.hashCode() and 0x3F)

    fun arm(ctx: Context, events: List<SpurTask>) {
        val now = System.currentTimeMillis()
        val am = ctx.getSystemService(AlarmManager::class.java)
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        events.filter { (it.at ?: 0L) > now && it.at!! - now < 3L * 24 * 60 * 60_000 }.forEach { e ->
            fun set(at: Long, action: String) {
                if (at <= now) return
                val p = pi(ctx, action, e.id)
                if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
            }
            set(e.at!! - SOON_MS, ACTION_SOON)
            set(e.at, ACTION_AT)
        }
    }

    fun cancel(ctx: Context, id: String) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        am.cancel(pi(ctx, ACTION_SOON, id))
        am.cancel(pi(ctx, ACTION_AT, id))
        NotificationManagerCompat.from(ctx).cancel(notifId(id))
    }

    private fun find(ctx: Context, id: String): SpurTask? =
        SpurTasks.events.value.firstOrNull { it.id == id } ?: OfflineCache.get(ctx).tasks.orEmpty().firstOrNull { it.id == id && it.event }

    fun notify(ctx: Context, id: String, atTime: Boolean) {
        val e = find(ctx, id) ?: return
        ctx.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CH, "Eventos", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
        val open = PendingIntent.getActivity(
            ctx, ("evento_open" + id).hashCode(),
            Intent(ctx, TableroActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFF1F4E8C.toInt())
            .setContentIntent(open)
            .setAutoCancel(true)
        if (atTime) {
            b.setContentTitle("📅 ¿Pasó? ${e.title}")
                .setContentText("Si pasó, queda anotado y suma. Si no, cámbiale la hora en Spur.")
                .addAction(0, "✓ Pasó", pi(ctx, ACTION_CONFIRM, id))
                .addAction(0, "Cambiar hora", open)
        } else {
            b.setContentTitle("📅 En 1 h: ${e.title}")
                .setContentText(e.at?.let { EventPlan.whenLabel(it) } ?: "")
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        NotificationManagerCompat.from(ctx).notify(notifId(id), b.build())
    }

    private fun pi(ctx: Context, action: String, id: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, (action + id).hashCode(), Intent(ctx, EventoReceiver::class.java).setAction(action).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

class EventoReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        val id = intent.getStringExtra(Eventos.EXTRA_ID) ?: return
        when (intent.action) {
            Eventos.ACTION_SOON -> Eventos.notify(ctx, id, atTime = false)
            Eventos.ACTION_AT -> Eventos.notify(ctx, id, atTime = true)
            Eventos.ACTION_CONFIRM -> {
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try { SpurTasks.confirmEvent(ctx, id) } finally { pending.finish() }
                }
            }
        }
    }
}
