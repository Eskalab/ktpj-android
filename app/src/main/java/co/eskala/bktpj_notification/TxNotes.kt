package co.eskala.bktpj_notification

import android.content.Context
import kotlin.math.abs

/** Nota de un movimiento tal como está en la base (`transactions.note`). */
data class RemoteNote(val messageId: String?, val rawText: String, val at: Long, val note: String?, val remote: Boolean = false, val transfer: Boolean = false)

/**
 * Notas propias de los gastos ("Regalo mamá") y las marcas "pago a distancia" y "traslado", compartidas entre el celular y la web.
 * Se guardan primero en el celular (al instante, también sin red) y luego se suben a `transactions.note`.
 */
object TxNotes {
    const val MAX = 80
    private const val DAY_MS = 86_400_000L

    fun clean(s: String?): String? = s?.replace(Regex("""\s+"""), " ")?.trim()?.take(MAX)?.ifEmpty { null }

    /** Solo los movimientos guardados con fila en `transactions` tienen nota en la base; el resto queda en el celular. */
    fun hasRow(c: Capture) = c.status == CaptureStatus.OK && c.tx.recordTransaction

    /** Pone o quita (null/vacía) la nota. true = ya está en la base; false = quedó en el celular y se sube después. */
    suspend fun set(ctx: Context, captureId: String, note: String?): Boolean {
        val cap = CaptureLog.get(ctx, captureId) ?: return false
        CaptureLog.put(ctx, cap.copy(note = clean(note), notePending = true))
        return push(ctx, captureId)
    }

    /** Marca o desmarca "traslado entre tus cuentas". */
    suspend fun setTransfer(ctx: Context, captureId: String, transfer: Boolean): Boolean {
        val cap = CaptureLog.get(ctx, captureId) ?: return false
        CaptureLog.put(ctx, cap.copy(transfer = transfer, notePending = true))
        return push(ctx, captureId)
    }

    /** Marca o desmarca "pago a distancia". Marcarlo quita la ubicación: no fue en ningún sitio. */
    suspend fun setRemote(ctx: Context, captureId: String, remote: Boolean): Boolean {
        val cap = CaptureLog.get(ctx, captureId) ?: return false
        CaptureLog.put(ctx, cap.copy(remote = remote, location = if (remote) null else cap.location, notePending = true))
        return push(ctx, captureId)
    }

    private suspend fun push(ctx: Context, id: String): Boolean {
        val cap = CaptureLog.get(ctx, id) ?: return true
        if (!hasRow(cap)) return false
        val n = NeonRepository.setTxNote(ctx, cap.tx.messageId, cap.tx.rawText, cap.at, cap.note, cap.remote, cap.transfer).getOrNull() ?: return false
        if (n == 0) return false
        CaptureLog.get(ctx, id)?.let { cur -> if (cur.note == cap.note && cur.remote == cap.remote && cur.transfer == cap.transfer) CaptureLog.put(ctx, cur.copy(notePending = false)) }
        return true
    }

    /** Sube lo pendiente y trae notas y "a distancia" puestos desde la web. Sin red no hace nada. */
    suspend fun sync(ctx: Context) {
        // Tu nombre (traslados) pudo cambiar en la web: traerlo y revisar el historial con él.
        val before = Prefs.getOwnNames(ctx)
        if (Transfers.refreshOwnNames(ctx) != before) Transfers.applyAll(ctx)
        CaptureLog.load(ctx).filter { it.notePending }.forEach { push(ctx, it.id) }
        val remote = NeonRepository.fetchTxNotes(ctx).getOrNull() ?: return
        merge(CaptureLog.load(ctx), remote).forEach { CaptureLog.put(ctx, it) }
    }

    /** Capturas cuya nota cambió según la base (puesta, editada o quitada en la web). Las pendientes no se tocan. */
    internal fun merge(caps: List<Capture>, remote: List<RemoteNote>): List<Capture> {
        val byId = remote.filter { it.messageId != null }.associateBy { it.messageId }
        return caps.mapNotNull { c ->
            if (c.notePending || !hasRow(c)) return@mapNotNull null
            val r = c.tx.messageId?.let { byId[it] }
                ?: if (c.tx.messageId == null) {
                    remote.filter { it.rawText == c.tx.rawText && abs(it.at - c.at) < DAY_MS }.minByOrNull { abs(it.at - c.at) }
                } else null
            val note = r?.note
            val remote = r?.remote ?: false
            val transfer = r?.transfer ?: false
            if (note == c.note && remote == c.remote && transfer == c.transfer) null
            else c.copy(note = note, remote = remote, transfer = transfer, location = if (remote) null else c.location)
        }
    }
}
