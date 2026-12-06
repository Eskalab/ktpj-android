package co.eskala.bktpj_notification

import android.content.Context
import kotlin.math.abs

/** Nota de un movimiento tal como está en la base (`transactions.note`). */
data class RemoteNote(val messageId: String?, val rawText: String, val at: Long, val note: String)

/**
 * Notas propias de los gastos ("Regalo mamá"): se ven en vez del nombre, en el celular y en la web.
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

    private suspend fun push(ctx: Context, id: String): Boolean {
        val cap = CaptureLog.get(ctx, id) ?: return true
        if (!hasRow(cap)) return false
        val n = NeonRepository.setTxNote(ctx, cap.tx.messageId, cap.tx.rawText, cap.at, cap.note).getOrNull() ?: return false
        if (n == 0) return false
        CaptureLog.get(ctx, id)?.let { cur -> if (cur.note == cap.note) CaptureLog.put(ctx, cur.copy(notePending = false)) }
        return true
    }

    /** Sube las notas pendientes y trae las puestas desde la web. Sin red no hace nada. */
    suspend fun sync(ctx: Context) {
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
            if (r?.note == c.note) null else c.copy(note = r?.note)
        }
    }
}
