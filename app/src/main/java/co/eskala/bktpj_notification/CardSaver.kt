package co.eskala.bktpj_notification

import android.content.Context
import java.util.UUID

/**
 * Guarda un movimiento en Neon (Inbox y, si está configurada y es otra columna, Hoy),
 * lo registra en [CaptureLog] y avisa con [SpurNotifications].
 * Lo usan el servicio de notificaciones de Nu, el gasto manual y los reintentos.
 */
object CardSaver {

    suspend fun save(
        ctx: Context,
        tx: NuTransaction,
        source: CaptureSource,
        captureId: String = UUID.randomUUID().toString(),
        at: Long = System.currentTimeMillis(),
        notify: Boolean = true,
        // Reintento: la ubicación ORIGINAL de la captura (o null). Captura nueva: se busca ahora.
        location: TxLocation? = null,
        locate: Boolean = true,
    ): Capture {
        val loc = location ?: if (locate && tx.recordTransaction) TxLocator.capture(ctx) else null

        val inboxId = Prefs.getColumnInbox(ctx)
        val hoyId = Prefs.getColumnHoy(ctx)
        // Hoy es opcional: si está vacío o es la misma columna que Inbox, solo se crea una tarjeta.
        val alsoHoy = hoyId.isNotEmpty() && hoyId != inboxId
        val destinations = if (alsoHoy) "Inbox + Hoy" else "Inbox"

        // KTP-8: id estable por captura para que un reintento (automático al volver la red) no duplique la
        // tarjeta ni la transacción (ON CONFLICT en source_message_id / message_id).
        val tx = if (tx.messageId == null) tx.copy(messageId = "nu_$captureId") else tx
        var offline = false
        val error: String? = if (inboxId.isEmpty()) {
            "Configura las columnas de destino"
        } else {
            val r1 = NeonRepository.insertCard(ctx, tx, inboxId, source, location = loc, occurredAt = at)
            val r2 = if (alsoHoy && r1.isSuccess) {
                NeonRepository.insertCard(ctx, tx, hoyId, source, withTransaction = false)
            } else r1
            offline = OfflineSync.isNetworkError(r1.exceptionOrNull() ?: r2.exceptionOrNull())
            if (offline) OfflineSync.OFFLINE_MESSAGE
            else r1.exceptionOrNull()?.message ?: r2.exceptionOrNull()?.let { "Hoy: ${it.message}" }
                ?: if (r1.isFailure || r2.isFailure) "Error desconocido" else null
        }

        val capture = Capture(
            id = captureId,
            at = at,
            source = source,
            tx = tx,
            status = if (error == null) CaptureStatus.OK else CaptureStatus.ERROR,
            error = error,
            destinations = destinations,
            location = loc,
            // Reintento: conservar la nota que ya tenía.
            note = CaptureLog.get(ctx, captureId)?.note,
            remote = CaptureLog.get(ctx, captureId)?.remote ?: false,
            transfer = tx.transfer || (CaptureLog.get(ctx, captureId)?.transfer ?: false),
            notePending = CaptureLog.get(ctx, captureId)?.let { it.notePending || it.note != null || it.remote || it.transfer } ?: false,
        )
        CaptureLog.put(ctx, capture)
        // Traslado entre tus cuentas (tu nombre en Ajustes): no cuenta como gasto ni ingreso.
        Transfers.apply(ctx, capture)
        // ¿Este pago cumple una tarea pendiente? Se pregunta, nunca se cierra sola.
        PagoTarea.onCapture(ctx, capture)

        // Sin red: queda en la cola de capturas y se sube sola; el error solo se avisa si ya no se reintentará.
        val outcome = when {
            error == null -> CaptureRetryPolicy.Outcome.OK
            offline -> CaptureRetryPolicy.Outcome.NETWORK
            else -> CaptureRetryPolicy.Outcome.SERVER
        }
        val notifyError = PendingCaptures.onResult(ctx, captureId, outcome)
        if (offline) OfflineSync.scheduleWork(ctx)

        if (notify) {
            if (error == null) SpurNotifications.showSaved(ctx, capture)
            else if (notifyError) SpurNotifications.showError(ctx, capture)
        }
        return capture
    }

    /** Reenvía el payload guardado de una captura (Inicio, Historial o notificación). */
    suspend fun retry(ctx: Context, captureId: String): Capture? {
        val c = CaptureLog.get(ctx, captureId) ?: return null
        SpurNotifications.cancelError(ctx, captureId)
        return save(ctx, c.tx, c.source, captureId = c.id, at = c.at, location = c.location, locate = false)
    }
}
