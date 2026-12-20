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
import java.util.TimeZone

/**
 * Un pago que llega puede cumplir una tarea ("Pagar crédito BBVA" ← «Pagaste en Portal Zona Pagos BBVA»).
 * Nunca se cierra sola: se pregunta, con un toque. Lo que respondes "No" no se vuelve a preguntar.
 */
object PagoTarea {
    private const val PREFS = "spur_pago_tarea"
    private const val CHANNEL_ID = "spur_pago_tarea"
    private const val NOTIF_BASE = 9600

    data class Suggestion(val task: SpurTask, val payment: NeonRepository.RecentPayment)

    /** Sugerencias para Inicio (pagos de las últimas 3 semanas). */
    val suggestions = MutableStateFlow<List<Suggestion>>(emptyList())

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun key(taskId: String, payId: String) = "$taskId|$payId"
    private fun dismissed(ctx: Context): Set<String> = sp(ctx).getStringSet("no", emptySet()).orEmpty()

    fun dismiss(ctx: Context, taskId: String, payId: String) {
        sp(ctx).edit().putStringSet("no", dismissed(ctx) + key(taskId, payId)).apply()
        suggestions.value = suggestions.value.filterNot { it.task.id == taskId && it.payment.id == payId }
    }

    fun forget(taskId: String) {
        suggestions.value = suggestions.value.filterNot { it.task.id == taskId }
    }

    /** Busca, para cada pago reciente, una tarea pendiente que pueda cumplir (una sugerencia por tarea). */
    suspend fun refresh(ctx: Context, tasks: List<SpurTask>) {
        val pays = tasks.filter { PagoMatch.isPayTask(it.title) }
        if (pays.isEmpty()) { suggestions.value = emptyList(); return }
        val recent = NeonRepository.fetchRecentPayments(ctx, 21, TimeZone.getDefault().id).getOrNull() ?: return
        val no = dismissed(ctx)
        suggestions.value = pays.mapNotNull { t ->
            recent.firstOrNull { p -> key(t.id, p.id) !in no && PagoMatch.matches(t.title, p.matchText) }?.let { Suggestion(t, it) }
        }
    }

    /** Pago recién capturado en el celular: si cumple una tarea, preguntar en una notificación. */
    fun onCapture(ctx: Context, c: Capture) {
        if (BuildConfig.IS_QA || c.status != CaptureStatus.OK || c.transfer || c.tx.type != "cargo") return
        val tasks = SpurTasks.tasks.value.ifEmpty { OfflineCache.get(ctx).tasks.orEmpty().filterNot { it.event } }
        val text = listOfNotNull(c.tx.merchant, c.note).joinToString(" ")
        val task = tasks.filter { it.active }.firstOrNull { key(it.id, c.id) !in dismissed(ctx) && PagoMatch.matches(it.title, text) } ?: return
        val id = NOTIF_BASE + (task.id.hashCode() and 0xFF)
        ctx.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL_ID, "Pagos que cumplen tareas", NotificationManager.IMPORTANCE_HIGH))
        val body = "${c.label}${c.signedAmount?.let { " · $it" } ?: ""}"
        val notif = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFF137A3A.toInt())
            .setContentTitle("¿Esto cumple «${task.title}»?")
            .setContentText(body)
            .addAction(0, "✓ Sí, hecha", PendingIntent.getBroadcast(
                ctx, "pago_si:${task.id}".hashCode(),
                Intent(ctx, ActionReceiver::class.java).setAction(ActionReceiver.ACTION_TASK_DONE)
                    .putExtra(ActionReceiver.EXTRA_TASK_ID, task.id).putExtra(ActionReceiver.EXTRA_NOTIF_ID, id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ))
            .addAction(0, "No", PendingIntent.getBroadcast(
                ctx, "pago_no:${task.id}".hashCode(),
                Intent(ctx, ActionReceiver::class.java).setAction(ActionReceiver.ACTION_PAGO_NO)
                    .putExtra(ActionReceiver.EXTRA_TASK_ID, task.id).putExtra(ActionReceiver.EXTRA_CAPTURE_ID, c.id)
                    .putExtra(ActionReceiver.EXTRA_NOTIF_ID, id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ))
            .setAutoCancel(true)
            .build()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        NotificationManagerCompat.from(ctx).notify(id, notif)
    }
}
