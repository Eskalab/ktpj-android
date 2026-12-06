package co.eskala.bktpj_notification

import android.content.Context
import java.text.Normalizer
import kotlin.math.abs

/**
 * Traslados entre tus propias cuentas: no son gasto ni ingreso (la plata solo cambia de bolsillo).
 * Las mismas reglas viven en la web: ktpj/src/lib/spur/transfers.ts. Si cambias una, cambia la otra.
 *
 * - Nu: "Te llegó dinero de <tu nombre> con tu llave" y "Le enviaste a <tu nombre> en su cuenta de …"
 *   (el nombre puede venir tapado: "HEC***** DAV**** SAN****** PAZ**").
 * - Davivienda: "Transferencia a (una) llave" que llega a Nu a tu nombre por el mismo valor en ±10 min.
 *
 * Tu nombre está en la base (`spur_settings`, clave own_names), compartido con la web: se edita en Ajustes
 * de cualquiera de las dos. El celular guarda una copia (Prefs) para funcionar sin red. No va en el código.
 */
object Transfers {
    const val PAIR_WINDOW_MS = 10 * 60 * 1000L

    private fun norm(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
        .uppercase().replace(Regex("[^A-Z*…\\s]"), " ").replace(Regex("\\s+"), " ").trim()

    private fun stripMask(w: String) = w.replace(Regex("[*…]+$"), "")

    /** ¿Este nombre (completo o tapado con * / …) es uno de los tuyos? */
    fun isOwnName(person: String, ownNames: List<String>): Boolean {
        val words = norm(person).split(" ").filter { it.isNotEmpty() }
        if (words.size < 2) return false
        return ownNames.any { own ->
            val mine = norm(own).split(" ").filter { it.isNotEmpty() }
            if (mine.size < 2) return@any false
            val masked = words.any { it.contains('*') || it.contains('…') }
            if (!masked) return@any words.all { it in mine } && mine[0] in words
            // Tapado: cada parte es el comienzo de una palabra tuya, en orden, y la primera es tu primer nombre.
            var i = 0
            for (w in words) {
                val pre = stripMask(w)
                if (pre.isEmpty()) return@any false
                while (i < mine.size && !mine[i].startsWith(pre)) i++
                if (i == mine.size) return@any false
                i++
            }
            mine[0].startsWith(stripMask(words[0]))
        }
    }

    /** Persona de un envío o recibo de Nu. */
    fun nuPerson(raw: String?): String? {
        val t = (raw ?: "").replace(Regex("\\s+"), " ")
        return Regex("Te lleg[oó] dinero de (.+?) con tu llave", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)
            ?: Regex("Le enviaste a (.+?) en su cuenta de", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)
    }

    fun isNuOwnTransfer(raw: String?, own: List<String>) = nuPerson(raw)?.let { isOwnName(it, own) } ?: false
    fun isNuIncoming(raw: String?) = Regex("Te lleg[oó] dinero de", RegexOption.IGNORE_CASE).containsMatchIn(raw ?: "")
    fun isDaviviendaToKey(raw: String?) = (raw ?: "").let {
        Regex("transferencia a (una )?llave", RegexOption.IGNORE_CASE).containsMatchIn(it) &&
            !Regex("compra con llave", RegexOption.IGNORE_CASE).containsMatchIn(it)
    }

    const val OWN_NAMES_KEY = "own_names"

    /** Trae tu nombre de la base (lo pudiste cambiar en la web). Sin red se queda con la copia del celular. */
    suspend fun refreshOwnNames(ctx: Context): String {
        NeonRepository.getSetting(ctx, OWN_NAMES_KEY).getOrNull()?.let { Prefs.setOwnNames(ctx, it) }
        return Prefs.getOwnNames(ctx)
    }

    /** Guarda tu nombre en la base (y la copia local) y revisa todo el historial del celular. */
    suspend fun saveOwnNames(ctx: Context, value: String): Boolean {
        val v = value.split("|").map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }.joinToString(" | ")
        Prefs.setOwnNames(ctx, v)
        val ok = NeonRepository.setSetting(ctx, OWN_NAMES_KEY, v).isSuccess
        applyAll(ctx)
        return ok
    }

    fun ownNames(ctx: Context): List<String> = Prefs.getOwnNames(ctx).split("|").map { it.trim() }.filter { it.isNotEmpty() }

    private fun sameMove(a: Capture, b: Capture) =
        Money.parse(a.tx.amount) != null && Money.parse(a.tx.amount) == Money.parse(b.tx.amount) && abs(a.at - b.at) <= PAIR_WINDOW_MS

    private fun ownIncomingNu(c: Capture, own: List<String>) =
        c.source == CaptureSource.NU && isNuIncoming(c.tx.rawText) && isNuOwnTransfer(c.tx.rawText, own)

    /** Ids de capturas que son traslado propio por [cap] (ella misma y su pareja Davivienda ↔ Nu, si está). */
    internal fun detect(cap: Capture, others: List<Capture>, own: List<String>): Set<String> {
        if (own.isEmpty()) return emptySet()
        return when (cap.source) {
            CaptureSource.NU -> if (!isNuOwnTransfer(cap.tx.rawText, own)) emptySet() else {
                val pairs = if (isNuIncoming(cap.tx.rawText)) {
                    others.filter { it.source == CaptureSource.DAVIVIENDA && isDaviviendaToKey(it.tx.rawText) && sameMove(it, cap) }
                } else emptyList()
                setOf(cap.id) + pairs.map { it.id }
            }
            CaptureSource.DAVIVIENDA -> if (!isDaviviendaToKey(cap.tx.rawText)) emptySet() else {
                val nu = others.firstOrNull { ownIncomingNu(it, own) && sameMove(it, cap) }
                if (nu == null) emptySet() else setOf(cap.id, nu.id)
            }
            CaptureSource.MANUAL -> emptySet()
        }
    }

    /** Marca como traslado lo que corresponda a esta captura (y su pareja). Se sube como las notas. */
    suspend fun apply(ctx: Context, cap: Capture) {
        val ids = detect(cap, CaptureLog.load(ctx).filter { it.id != cap.id }, ownNames(ctx))
        ids.forEach { id -> if (CaptureLog.get(ctx, id)?.transfer == false) TxNotes.setTransfer(ctx, id, true) }
    }

    /** Al guardar tu nombre en Ajustes: revisar todo el historial del celular. */
    suspend fun applyAll(ctx: Context) = CaptureLog.load(ctx).forEach { apply(ctx, it) }
}
