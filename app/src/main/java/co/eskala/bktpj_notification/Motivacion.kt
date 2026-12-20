package co.eskala.bktpj_notification

import java.text.Normalizer
import java.util.Calendar
import kotlin.random.Random

/*
 * Rama "motivacion": reglas puras (sin Android) para que el cerebro disperso no tenga que cargar con todo.
 * Idea base (Barkley): sacar de la cabeza la información, el orden, el tiempo y la motivación, y ponerlos
 * en el momento de actuar. Aquí viven: el paso siguiente ("Ahora"), el progreso acumulado (nunca vuelve a
 * cero), la celebración variable, los 3 momentos del día y el emparejamiento pago → tarea.
 */

// ─────────────────────────────────── Ahora: una sola cosa ───────────────────────────────────

object NextStep {
    /**
     * Todas las tareas activas en el orden en que "Ahora" las propone: en curso, ★ de hoy o atrasadas,
     * de hoy, atrasadas (las más recientes primero: las viejas pesan más), sin fecha y, al final, las próximas.
     */
    fun rank(tasks: List<SpurTask>, today: String): List<SpurTask> {
        val active = tasks.filter { it.active }
        val started = active.filter { it.started }
        val rest = active - started.toSet()
        val star = rest.filter { it.priority && it.due != null && it.due <= today }
        val rest2 = rest - star.toSet()
        val todayList = rest2.filter { it.due == today }
        val overdue = rest2.filter { it.due != null && it.due < today }.sortedByDescending { it.due }
        val noDate = rest2.filter { it.due == null }
        val upcoming = rest2.filter { it.due != null && it.due > today }.sortedBy { it.due }
        return started + star + todayList + overdue + noDate + upcoming
    }

    /**
     * Mientras corre una espera: otra tarea que quepa en los [minutesLeft] que faltan. Primero las que tienen
     * pasos y el siguiente cabe; si ninguna, las que no tienen pasos. Nunca la misma tarea ni una que empiece esperando.
     */
    fun filler(ranked: List<SpurTask>, excludeId: String, minutesLeft: Int, skipped: Collection<String> = emptyList()): SpurTask? {
        val others = ranked.filter { it.id != excludeId }
        val fits = others.filter { t ->
            val p = Pasos.next(t.description) ?: return@filter false
            !Pasos.isWait(p.text) && (Pasos.minutes(p.text) ?: 99) <= minutesLeft
        }
        val pool = fits.ifEmpty { others.filter { Pasos.next(it.description) == null } }
        return pool.firstOrNull { it.id !in skipped } ?: pool.firstOrNull()
    }

    /** El primero que no se haya saltado con "Otra"; si ya se saltaron todos, vuelve a empezar. */
    fun pick(tasks: List<SpurTask>, today: String, skipped: Collection<String> = emptyList()): SpurTask? {
        val ranked = rank(tasks, today)
        return ranked.firstOrNull { it.id !in skipped } ?: ranked.firstOrNull()
    }
}

// ─────────────────────────────── Progreso: solo sube, nunca a cero ───────────────────────────────

data class DayCount(val tasks: Int = 0, val habits: Int = 0) {
    val total: Int get() = tasks + habits
}

data class ProgressStats(val days: Map<String, DayCount>) {
    val totalTasks: Int get() = days.values.sumOf { it.tasks }
    val totalHabits: Int get() = days.values.sumOf { it.habits }
    /** Días en que hiciste al menos una cosa (tarea o hábito). */
    val activeDays: Int get() = days.count { it.value.total > 0 }

    /** Días con algo hecho desde el lunes de esta semana (incluye hoy). */
    fun weekDays(now: Calendar = Calendar.getInstance()): Int {
        val cal = now.clone() as Calendar
        val back = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7   // lunes = 0
        var n = 0
        for (i in 0..back) {
            val d = HabitDates.iso(cal)
            if ((days[d]?.total ?: 0) > 0) n++
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        return n
    }

    /** Días desde la última tarea hecha antes de hoy (null si nunca). 1 = ayer. */
    fun daysSinceLastTask(today: String): Int? {
        val last = days.filter { it.key < today && it.value.tasks > 0 }.keys.maxOrNull() ?: return null
        var n = 0
        var d = last
        while (d < today && n < 3650) { d = HabitDates.plusDays(d, 1); n++ }
        return n
    }

    /** Siguiente número redondo de tareas: 10, 25, 50 y luego cada 50. */
    fun nextMilestone(): Int = nextMilestone(totalTasks)

    fun plusTask(day: String): ProgressStats {
        val c = days[day] ?: DayCount()
        return copy(days = days + (day to c.copy(tasks = c.tasks + 1)))
    }

    fun plusHabit(day: String): ProgressStats {
        val c = days[day] ?: DayCount()
        return copy(days = days + (day to c.copy(habits = c.habits + 1)))
    }

    /** "2026-12-09=3,1;2026-12-08=0,2" (para guardarlo en el teléfono). */
    fun encode(): String = days.entries.joinToString(";") { "${it.key}=${it.value.tasks},${it.value.habits}" }

    companion object {
        fun isMilestone(n: Int): Boolean = n == 10 || n == 25 || (n > 0 && n % 50 == 0)
        fun nextMilestone(total: Int): Int = generateSequence(total + 1) { it + 1 }.first { isMilestone(it) }

        fun decode(s: String?): ProgressStats? {
            if (s.isNullOrBlank()) return null
            val map = s.split(';').mapNotNull { part ->
                val (d, v) = part.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
                val (t, h) = v.split(',').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
                d to DayCount(t, h)
            }.toMap()
            return ProgressStats(map)
        }
    }
}

// ─────────────────────────── Celebración: inmediata y no siempre igual ───────────────────────────

object Celebrate {
    private val LINES = listOf(
        "Una menos en la cabeza.",
        "Tu yo de mañana te debe una.",
        "Listo. Lo difícil era empezar.",
        "Hecho le gana a perfecto.",
        "+1. Así se construye.",
        "Tachada. Se siente bien, ¿no?",
        "Eso. ¿Otra o un respiro? Tú eliges.",
        "Ni tan grave era, ¿cierto?",
    )
    private val COMEBACK = listOf(
        "De vuelta 💪 Lo que cuenta es retomar.",
        "Retomaste. Eso es lo difícil, lo demás fluye.",
        "Volviste. Nada se perdió: todo lo de antes sigue sumado.",
    )

    /**
     * Mensaje al marcar una tarea hecha. [total] y [today] ya incluyen esta tarea; [daysSince] = días desde
     * la anterior (antes de hoy). Hitos y regresos siempre se celebran; lo demás, a veces con sorpresa.
     */
    fun message(total: Int, today: Int, daysSince: Int?, rnd: Random = Random.Default): String = when {
        ProgressStats.isMilestone(total) -> "🎉 ¡Tarea #$total! Todo eso lo hiciste tú."
        today == 1 && daysSince != null && daysSince >= 2 -> COMEBACK[rnd.nextInt(COMEBACK.size)]
        today == 1 -> "Primera del día ✓ Ya arrancaste."
        today == 3 || today == 5 -> "🔥 $today hoy. Vas encendido."
        rnd.nextInt(3) == 0 -> LINES[rnd.nextInt(LINES.size)]
        else -> "✓ Hecha · $today hoy · faltan ${ProgressStats.nextMilestone(total) - total} para la #${ProgressStats.nextMilestone(total)}"
    }
}

// ───────────────────── Momentos: 3 avisos al día que no se vuelven ruido ─────────────────────

object MomentPlan {
    /** Ventanas en minutos del día. La hora exacta cambia cada día dentro de la ventana (no predecible). */
    enum class Slot(val from: Int, val to: Int) {
        MANANA(8 * 60 + 30, 10 * 60 + 30),
        TARDE(13 * 60 + 30, 15 * 60 + 30),
        NOCHE(18 * 60 + 30, 20 * 60 + 15),
    }

    /** Tras 2 avisos ignorados seguidos, ese día no insiste más. */
    const val MAX_IGNORED = 2

    fun targetMinute(day: String, s: Slot): Int = s.from + Math.floorMod((day + s.name).hashCode(), s.to - s.from - 30)

    /** La ventana que toca ahora (ya pasó su hora del día y no ha cerrado), o null. */
    fun current(nowMin: Int, day: String): Slot? = Slot.values().firstOrNull { nowMin >= targetMinute(day, it) && nowMin < it.to }

    fun shouldSend(slot: Slot?, sentToday: Set<String>, ignoredToday: Int, busy: Boolean): Boolean =
        slot != null && slot.name !in sentToday && ignoredToday < MAX_IGNORED && !busy

    data class Text(val title: String, val body: String)

    /** Varias formas de decir lo mismo; [variant] rota para que no se repita la misma dos veces seguidas. */
    fun text(slot: Slot, task: SpurTask, variant: Int, total: Int, comeback: Boolean): Text {
        val t = task.title
        if (comeback && slot == Slot.MANANA) return Text("Retoma con una", "$t. Pequeña, solo para volver a arrancar.")
        val options = when (slot) {
            Slot.MANANA -> listOf(
                Text("▶ $t", "Solo los primeros 2 minutos. Si fluye, sigues; si no, la sueltas."),
                Text("Lo primero de hoy", "$t. Una y ya arrancaste el día."),
                Text("Llevas $total", "¿La #${total + 1}? $t"),
            )
            Slot.TARDE -> listOf(
                Text("¿Una rápida?", "$t. Una y quedas libre un rato."),
                Text("▶ $t", "Abre lo necesario y mira. Mirar ya es empezar."),
                Text("Mitad del día", "Si sale $t, la tarde se siente distinta."),
            )
            Slot.NOCHE -> listOf(
                Text("Antes de soltar el día", "$t, o pásala a mañana sin culpa."),
                Text("¿Cierras con una?", "$t. Si no, mañana sigue ahí, tranquila."),
                Text("Último llamado (suave)", "$t. Hoy ya contó todo lo que hiciste."),
            )
        }
        return options[Math.floorMod(variant, options.size)]
    }
}

// ─────────────────────────────── Pago → tarea ───────────────────────────────

object PagoMatch {
    /** La tarea habla de pagar algo. */
    private val PAY = Regex("\\b(pag|factur|abon|cuota|recibo|mensualidad|arriendo|administracion|impuesto|predial|soat|seguro)")
    private val STOP = setOf(
        "pagar", "pago", "pagos", "factura", "facturas", "revisar", "otro", "otra", "credito", "cuenta", "confirmar",
        "tarifa", "para", "con", "del", "las", "los", "una", "uno", "crear", "agregar", "foto", "carpeta", "drive",
        "enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre",
        "abonar", "cuota", "recibo", "mensualidad", "tarjeta", "banco", "valor", "total", "mes", "este", "esta",
    )

    fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()

    /** Palabras de la tarea que pueden nombrar al comercio ("claro", "bbva", "pasaporte"). */
    fun keywords(title: String): Set<String> =
        norm(title).split(' ').filter { it.length >= 4 && it !in STOP && it.any(Char::isLetter) }.toSet()

    fun isPayTask(title: String): Boolean = PAY.containsMatchIn(norm(title))

    /** ¿Este pago (comercio) puede cumplir esta tarea? */
    fun matches(taskTitle: String, merchant: String?): Boolean {
        if (merchant.isNullOrBlank() || !isPayTask(taskTitle)) return false
        val words = norm(merchant).split(' ').filter { it.length >= 4 }
        return keywords(taskTitle).any { k -> words.any { w -> w.startsWith(k) || k.startsWith(w) } }
    }

    /** Primera tarea pendiente que este pago podría cumplir. */
    fun find(tasks: List<SpurTask>, merchant: String?): SpurTask? = tasks.firstOrNull { matches(it.title, merchant) }
}

// ─────────────────────────── 🏆 Logro: la épica terminada se celebra con su para qué ───────────────────────────

object Logro {
    /**
     * Al cerrar [done]: si era lo último pendiente (tareas y eventos) de su épica, el mensaje del logro
     * ("🏆 ¡Lo lograste! Tengo pasaporte vigente"); si no, null. [pending] = lo que sigue abierto.
     */
    fun message(done: SpurTask, pending: List<SpurTask>, projects: List<TaskProject>): String? {
        val p = done.project ?: return null
        if (pending.any { it.id != done.id && it.project?.id == p.id }) return null
        val goal = projects.firstOrNull { it.id == p.id }?.goal
        return "🏆 ¡Lo lograste! " + (goal ?: "${p.title}: épica terminada")
    }
}
