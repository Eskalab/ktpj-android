package co.eskala.bktpj_notification

import kotlin.random.Random

/**
 * Tutorial al crear (docs/MODELO.md), igual en la web (src/lib/spur/tutorial.ts): la explicación "como a un niño"
 * y un ejemplo distinto cada vez (varios, para que no salga siempre el mismo). Se puede apagar con
 * "No volver a mostrar" (cada tipo por separado).
 */
object Tutorial {
    enum class Kind { TAREA, EVENTO, EPICA }

    /** El cuaderno: una frase para todo el modelo. */
    const val RESUMEN = "Tarea = lo que haces · Evento = lo que pasa y cuándo · Épica = la carpeta del tema (🏆 su logro)."

    fun title(k: Kind) = when (k) {
        Kind.TAREA -> "✅ Tarea: lo que HACES tú"
        Kind.EVENTO -> "📅 Evento: lo que PASA en un día y una hora"
        Kind.EPICA -> "📦 Épica: la carpeta del tema, con su 🏆 logro"
    }

    fun explain(k: Kind) = when (k) {
        Kind.TAREA -> "Si tú no la haces, no pasa. Puedes dividirla en pasos cortitos. Cuando la terminas, queda en el calendario a la hora en que la hiciste."
        Kind.EVENTO -> "Si no haces nada, igual pasa. Si va a pasar, te aviso 1 h antes y a su hora te pregunto «¿Pasó?». Si ya pasó (algo que hiciste sin planear), lo anotas y suma a tu progreso. Puede tener tareas de antes y de después."
        Kind.EPICA -> "Guarda las tareas y eventos de un mismo tema. El logro es el para qué: el resultado que consigues, no el trabajo. Cuando terminas todo, se celebra."
    }

    /** Un ejemplo completo: la carpeta, su logro, una tarea, un evento que viene (con antes/después) y uno que ya pasó. */
    data class Example(
        val epica: String, val logro: String, val tarea: String,
        val evento: String, val antes: String, val despues: String, val pasado: String,
    )

    val EXAMPLES = listOf(
        Example("Revalidar pasaporte", "Tengo pasaporte vigente", "Pagar por PSE",
            "Cita pasaporte · 15 ene 10:00", "Imprimir el recibo", "Recoger el pasaporte", "Fui a averiguar a la Gobernación"),
        Example("Navidad en familia", "Todos tienen su regalo", "Comprar papel de regalo",
            "Cena de Navidad · 24 dic 8:00 p. m.", "Hacer la lista de invitados", "Mandar fotos al grupo", "Compras de Navidad · hoy 4:30 p. m."),
        Example("Mant. carro", "El carro está al día y seguro", "Pedir cita en el taller",
            "Revisión técnico-mecánica · 10 feb 9:00", "Revisar las llantas", "Guardar el certificado", "Cambié el aceite"),
        Example("Viaje 2026", "Un viaje sin estrés", "Reservar el hotel",
            "Vuelo · 3 mar 6:00 a. m.", "Hacer la maleta", "Pasar los gastos del viaje", "Compré los tiquetes"),
        Example("Constitución de la empresa", "La empresa existe legalmente", "Redactar los estatutos",
            "Firma en la notaría · 20 ene 11:00", "Llevar las cédulas", "Registrar en la Cámara de Comercio", "Hablé con el contador"),
        Example("Casa al día", "La casa funciona sin sustos", "Llamar al técnico de la lavadora",
            "Visita del técnico · sáb 9:00", "Despejar la zona de la lavadora", "Pagar la visita", "Fui al mercado"),
    )

    fun pick(rnd: Random = Random.Default, avoid: Example? = null): Example =
        EXAMPLES.filter { it != avoid }.let { it[rnd.nextInt(it.size)] }

    /** Líneas del ejemplo para el tipo [k] (lo que importa primero). */
    fun lines(k: Kind, e: Example): List<String> = when (k) {
        Kind.TAREA -> listOf("✅ ${e.tarea}", "📦 dentro de la épica «${e.epica}»", "📅 pero «${e.pasado}» no es tarea: ya pasó → es evento")
        Kind.EVENTO -> listOf("📅 ${e.evento}", "   antes: ✅ ${e.antes}", "   después: ✅ ${e.despues}", "📝 ya pasó: ${e.pasado}")
        Kind.EPICA -> listOf("📦 ${e.epica}", "🏆 ${e.logro}", "   ✅ ${e.tarea}", "   📅 ${e.evento}")
    }
}
