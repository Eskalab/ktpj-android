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

    private val WAIT = Regex("""·\s*espera\s*$""", RegexOption.IGNORE_CASE)
    private val WHILE = Regex("""·\s*mientras\s*$""", RegexOption.IGNORE_CASE)
    private val TAIL = Regex("""(\s*·\s*\d{1,3}\s*min\b)?(\s*·\s*(espera|mientras))?\s*$""", RegexOption.IGNORE_CASE)

    /** Paso de espera ("Hervir las papas · 20 min · espera"): corre solo, no hay que estar encima. */
    fun isWait(text: String): Boolean = WAIT.containsMatchIn(text)

    /** Paso que se hace mientras corre una espera ("Picar la cebolla · 5 min · mientras"). */
    fun isWhile(text: String): Boolean = WHILE.containsMatchIn(text)

    /** El texto sin la cola de tiempo/espera: "Hervir las papas". */
    fun label(text: String): String = text.replace(TAIL, "").trim()

    /** Para mostrar: "⏳ Hervir las papas · 20 min" en las esperas; el texto tal cual en los demás. */
    fun shown(text: String): String {
        val min = minutes(text)?.let { " · $it min" } ?: ""
        return when {
            isWait(text) -> "⏳ ${label(text)}$min"
            isWhile(text) -> "${label(text)}$min (mientras)"
            else -> text
        }
    }

    /**
     * ¿El siguiente paso tiene que esperar? Sí, si hay una espera de esta tarea corriendo y el paso no es de
     * "mientras tanto" (ej. "Escurrir las papas" mientras todavía hierven).
     */
    fun blocked(description: String?, waitRunning: Boolean): Boolean {
        val p = next(description) ?: return false
        return waitRunning && !isWait(p.text) && !isWhile(p.text)
    }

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
    fun prompt(title: String, detail: String?, request: String? = null): String = buildString {
        appendLine("Divide esta tarea en pasos muy sencillos. Reglas fijas (Pasos v2):")
        rules()
    }.let { it + task(title, detail) + wish(request) }.trimEnd()

    /**
     * Corregir pasos que ya existen: las mismas reglas, los pasos pendientes actuales y lo que [request]
     * pide cambiar. Claude devuelve la lista COMPLETA de pendientes ya corregida, mismo formato
     * (así "Pegar pasos" la lee igual). Los pasos ya hechos no se mandan y se conservan.
     */
    fun editPrompt(title: String, detail: String?, pending: List<Paso>, request: String): String = buildString {
        appendLine("Corrige los pasos de esta tarea según lo que pido. Reglas fijas (Pasos v2):")
        rules()
        appendLine("12. Devuelve la lista COMPLETA ya corregida, no solo lo que cambió.")
        appendLine("13. Los pasos que no pedí cambiar van exactamente igual, con el mismo texto.")
    }.let { base ->
        base + task(title, detail) + "\nPasos actuales:\n" +
            pending.mapIndexed { i, p -> "${i + 1}. ${p.text}" }.joinToString("\n") + "\n" + wish(request)
    }.trimEnd()

    private fun StringBuilder.rules() {
        appendLine("1. Responde SOLO con la lista. Sin saludo, sin explicación, sin preguntas.")
        appendLine("2. Entre 3 y 7 pasos, en el orden en que se hacen.")
        appendLine("3. Cada línea con este formato exacto: N. <verbo en infinitivo> <qué> · <minutos> min")
        appendLine("4. El paso 1 dura 2 min y es físico y obvio: abrir, buscar, sacar, escribir una palabra.")
        appendLine("5. Un paso = una sola acción. Ninguno pasa de 15 min; si es más largo, divídelo.")
        appendLine("6. Minutos solo de esta lista: 2, 5, 10, 15 (salvo las esperas, regla 11).")
        appendLine("7. Máximo 60 caracteres por paso sin contar el final \" · N min\". Español, sin emojis.")
        appendLine("8. Si falta información, no preguntes: pon un paso \"Averiguar <lo que falta>\".")
        appendLine("9. Usa las palabras de la tarea; no inventes nombres, montos ni lugares.")
        appendLine("10. Si te doy la misma tarea otra vez, responde exactamente la misma lista.")
        appendLine("11. Espera = tiempo en que algo corre solo y no hay que estar encima (hervir, hornear, secar, descargar,")
        appendLine("    que respondan). Ese paso termina en \" · <minutos reales> min · espera\". Justo después van los pasos")
        appendLine("    que se hacen mientras tanto, terminados en \" · <minutos> min · mientras\" (pueden ser ninguno), y luego")
        appendLine("    el que cierra la espera (ej. escurrir). Nunca termines en espera.")
    }

    private fun task(title: String, detail: String?) =
        "\nTarea: ${title.trim()}\n" + (if (!detail.isNullOrBlank()) "Detalle: ${detail.trim()}\n" else "")

    private fun wish(request: String?) =
        if (request.isNullOrBlank()) "" else "\nLo que quiero: ${request.trim()}\n"

    /** Pega la respuesta: los pasos ya hechos se quedan; los pendientes se reemplazan por los de Claude. */
    fun mergeReply(current: List<Paso>, reply: List<Paso>): List<Paso> =
        (current.filter { it.done } + reply.map { it.copy(done = false) }).take(MAX + current.count { it.done })
}
