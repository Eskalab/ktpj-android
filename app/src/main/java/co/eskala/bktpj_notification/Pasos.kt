package co.eskala.bktpj_notification

/**
 * Pasos (subtareas) de una tarea. Se guardan dentro del detalle de la tarjeta como lista de casillas,
 * así la web y Claude Code (/spur) los ven sin cambiar la base:
 *
 *   Preguntar por la escritura          ← detalle normal
 *   - [x] Abrir el correo del notario · 2 min
 *   - [ ] Buscar el número de la escritura · 5 min
 *
 * Partir una tarea en pasos muy sencillos baja la resistencia a empezar. "Ahora" muestra solo el siguiente.
 */
data class Paso(val text: String, val done: Boolean = false)

object Pasos {
    private val CHECK = Regex("""^\s*[-*•]\s*\[( |x|X)]\s*(.+)$""")
    /** Lo que responde Claude con las reglas: "1. Abrir Brevo · 2 min" (también acepta "1)", "-", "•"). */
    private val LINE = Regex("""^\s*(?:\d{1,2}[.)]|[-*•])\s+(.+)$""")

    const val MAX = 7

    /** Separa el detalle normal de los pasos. */
    fun split(description: String?): Pair<String, List<Paso>> {
        if (description.isNullOrBlank()) return "" to emptyList()
        val detail = mutableListOf<String>()
        val pasos = mutableListOf<Paso>()
        description.lines().forEach { l ->
            val m = CHECK.find(l)
            if (m != null) pasos += Paso(m.groupValues[2].trim(), m.groupValues[1].isNotBlank())
            else detail += l
        }
        return detail.joinToString("\n").trim() to pasos
    }

    fun of(description: String?): List<Paso> = split(description).second

    /** Junta detalle y pasos en el texto que se guarda. */
    fun join(detail: String, pasos: List<Paso>): String? {
        val lines = pasos.filter { it.text.isNotBlank() }.map { "- [${if (it.done) "x" else " "}] ${it.text.trim()}" }
        return (listOf(detail.trim()).filter { it.isNotEmpty() } + lines).joinToString("\n").ifBlank { null }
    }

    /** Siguiente paso sin hacer (o null si no hay pasos o ya están todos). */
    fun next(description: String?): Paso? = of(description).firstOrNull { !it.done }

    private val MIN = Regex("""(\d{1,3})\s*min\b""")

    /** Minutos que dice el paso ("Abrir Brevo · 2 min" → 2), o null. */
    fun minutes(text: String): Int? = MIN.findAll(text).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()

    /** "2/5" o null si no hay pasos. */
    fun progress(description: String?): String? = of(description).takeIf { it.isNotEmpty() }?.let { p -> "${p.count { it.done }}/${p.size}" }

    /** Marca (o desmarca) el paso [index] y devuelve el detalle nuevo. */
    fun toggle(description: String?, index: Int): String? {
        val (detail, pasos) = split(description)
        if (index !in pasos.indices) return description
        return join(detail, pasos.mapIndexed { i, p -> if (i == index) p.copy(done = !p.done) else p })
    }

    /** Cambia el texto del paso [index]. */
    fun rename(description: String?, index: Int, text: String): String? {
        val (detail, pasos) = split(description)
        if (index !in pasos.indices || text.isBlank()) return description
        return join(detail, pasos.mapIndexed { i, p -> if (i == index) p.copy(text = text.trim().take(80)) else p })
    }

    /** Agrega [paso] justo después del [index] (ej. "no me alcanzó": un paso más para seguir). */
    fun insertAfter(description: String?, index: Int, paso: Paso): String? {
        val (detail, pasos) = split(description)
        val at = (index + 1).coerceIn(0, pasos.size)
        return join(detail, pasos.take(at) + paso + pasos.drop(at))
    }

    /** Posición del siguiente paso pendiente, o -1. */
    fun nextIndex(description: String?): Int = of(description).indexOfFirst { !it.done }

    /** Marca el siguiente paso pendiente como hecho. */
    fun checkNext(description: String?): String? {
        val i = of(description).indexOfFirst { !it.done }
        return if (i < 0) description else toggle(description, i)
    }

    /**
     * Lee la respuesta de Claude (o cualquier lista pegada): una línea por paso, numerada o con viñeta.
     * Ignora saludos o líneas sueltas; máximo [MAX] pasos.
     */
    fun parseReply(text: String): List<Paso> =
        text.lines().mapNotNull { l ->
            CHECK.find(l)?.let { Paso(clean(it.groupValues[2]), it.groupValues[1].isNotBlank()) }
                ?: LINE.find(l)?.let { Paso(clean(it.groupValues[1])) }
        }.filter { it.text.isNotEmpty() }.take(MAX)

    private fun clean(s: String) = s.trim().trim('*', '_').trim().take(80)

    /**
     * Las reglas fijas para Claude ("Pasos v1"). Las mismas viven en el skill /spur de Claude Code:
     * si cambias una, cambia la otra. Con reglas cerradas y formato exacto, la respuesta sale siempre igual
     * de forma (y casi siempre igual de contenido); una vez guardados en Spur, los pasos ya no cambian.
     */
    fun prompt(title: String, detail: String?): String = buildString {
        appendLine("Divide esta tarea en pasos muy sencillos. Reglas fijas (Pasos v1):")
        appendLine("1. Responde SOLO con la lista. Sin saludo, sin explicación, sin preguntas.")
        appendLine("2. Entre 3 y 7 pasos, en el orden en que se hacen.")
        appendLine("3. Cada línea con este formato exacto: N. <verbo en infinitivo> <qué> · <minutos> min")
        appendLine("4. El paso 1 dura 2 min y es físico y obvio: abrir, buscar, sacar, escribir una palabra.")
        appendLine("5. Un paso = una sola acción. Ninguno pasa de 15 min; si es más largo, divídelo.")
        appendLine("6. Minutos solo de esta lista: 2, 5, 10, 15.")
        appendLine("7. Máximo 60 caracteres por paso. Español, sin emojis.")
        appendLine("8. Si falta información, no preguntes: pon un paso \"Averiguar <lo que falta>\".")
        appendLine("9. Usa las palabras de la tarea; no inventes nombres, montos ni lugares.")
        appendLine("10. Si te doy la misma tarea otra vez, responde exactamente la misma lista.")
        appendLine()
        appendLine("Tarea: ${title.trim()}")
        if (!detail.isNullOrBlank()) appendLine("Detalle: ${detail.trim()}")
    }.trimEnd()
}
