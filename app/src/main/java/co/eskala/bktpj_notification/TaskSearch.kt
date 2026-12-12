package co.eskala.bktpj_notification

/**
 * Buscador de la pestaña Tareas: todas las palabras deben aparecer (en cualquier orden) en el título,
 * el detalle (incluye los pasos), la clave (SP-12) o la épica. Sin tildes ni mayúsculas: "credito" = "Crédito".
 */
object TaskSearch {
    fun words(query: String): List<String> = PagoMatch.norm(query).split(' ').filter { it.isNotEmpty() }

    fun matches(task: SpurTask, query: String): Boolean {
        val w = words(query)
        if (w.isEmpty()) return false
        val hay = PagoMatch.norm(listOfNotNull(task.title, task.description, task.key, task.project?.title).joinToString(" "))
        return w.all { hay.contains(it) }
    }

    /** Las que coinciden en el título primero; luego por fecha (sin fecha al final). */
    fun filter(tasks: List<SpurTask>, query: String): List<SpurTask> {
        val w = words(query)
        return tasks.filter { matches(it, query) }
            .sortedWith(compareBy({ t -> !w.all { PagoMatch.norm(t.title).contains(it) } }, { it.due ?: "9999" }))
    }
}
