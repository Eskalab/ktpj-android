package co.eskala.bktpj_notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pasos (subtareas) dentro del detalle de la tarea. */
class PasosTest {
    private val desc = """
        Preguntar por la escritura
        - [x] Abrir el correo del notario · 2 min
        - [ ] Buscar el número de la escritura · 5 min
        - [ ] Llamar a la notaría · 10 min
    """.trimIndent()

    @Test fun separaDetalleYPasos() {
        val (detail, pasos) = Pasos.split(desc)
        assertEquals("Preguntar por la escritura", detail)
        assertEquals(3, pasos.size)
        assertTrue(pasos[0].done)
        assertEquals("Buscar el número de la escritura · 5 min", Pasos.next(desc)?.text)
        assertEquals("1/3", Pasos.progress(desc))
        assertNull(Pasos.progress("Solo detalle"))
    }

    @Test fun juntarYVolverASeparaEsIgual() {
        val (d, p) = Pasos.split(desc)
        assertEquals(desc, Pasos.join(d, p))
        assertNull(Pasos.join("", emptyList()))
        assertEquals("- [ ] Uno", Pasos.join("", listOf(Paso("Uno"))))
    }

    @Test fun marcarElSiguiente() {
        val after = Pasos.checkNext(desc)
        assertEquals("2/3", Pasos.progress(after))
        assertEquals("Llamar a la notaría · 10 min", Pasos.next(after)?.text)
        val all = Pasos.checkNext(after)
        assertNull(Pasos.next(all))
        assertEquals(all, Pasos.checkNext(all))   // ya no hay más
        assertEquals("1/3", Pasos.progress(Pasos.toggle(after, 1)))
    }

    @Test fun leeLaRespuestaDeClaude() {
        val reply = """
            Claro, aquí tienes:
            1. Abrir Brevo · 2 min
            2. Elegir la plantilla de recintos · 5 min
            3) Programar el correo del lunes · 10 min
            - Revisar la lista de envío · 5 min
            ¡Éxitos!
        """.trimIndent()
        val p = Pasos.parseReply(reply)
        assertEquals(4, p.size)
        assertEquals("Abrir Brevo · 2 min", p[0].text)
        assertEquals("Programar el correo del lunes · 10 min", p[2].text)
        assertTrue(Pasos.parseReply((1..12).joinToString("\n") { "$it. Paso $it" }).size == Pasos.MAX)
        assertTrue(Pasos.parseReply("hola, ¿cómo estás?").isEmpty())
    }

    @Test fun minutosDelPaso() {
        assertEquals(2, Pasos.minutes("Abrir Brevo · 2 min"))
        assertEquals(15, Pasos.minutes("Escribir 3 párrafos · 15 min"))
        assertNull(Pasos.minutes("Llamar a mamá"))
    }

    @Test fun reglasFijasConLaTarea() {
        val p = Pasos.prompt("Programar correos", "Campaña recintos")
        assertTrue(p.contains("Pasos v2"))
        assertTrue(p.endsWith("Tarea: Programar correos\nDetalle: Campaña recintos"))
        assertEquals(p, Pasos.prompt("Programar correos", "Campaña recintos"))   // mismo texto siempre
    }

    @Test fun cambiarYAgregarOtra() {
        val i = Pasos.nextIndex(desc)
        assertEquals(1, i)
        val renamed = Pasos.rename(desc, i, "Buscar la escritura en el cajón · 2 min")
        assertEquals("Buscar la escritura en el cajón · 2 min", Pasos.next(renamed)?.text)
        assertEquals(desc, Pasos.rename(desc, i, "  "))   // vacío no cambia nada
        // "No alcancé": la actual queda hecha y la nueva va justo después.
        val more = Pasos.toggle(Pasos.insertAfter(desc, i, Paso("Seguir buscando · 5 min")), i)
        assertEquals("Seguir buscando · 5 min", Pasos.next(more)?.text)
        assertEquals("2/4", Pasos.progress(more))
        assertEquals("Llamar a la notaría · 10 min", Pasos.of(more)[3].text)
    }

    @Test fun corregirConClaude() {
        val pending = Pasos.of(desc).filter { !it.done }
        val p = Pasos.editPrompt("Escritura", null, pending, "cambia el paso 2 por ir a la notaría")
        assertTrue(p.contains("Devuelve la lista COMPLETA"))
        assertTrue(p.contains("Pasos actuales:\n1. Buscar el número de la escritura · 5 min\n2. Llamar a la notaría · 10 min"))
        assertTrue(p.endsWith("Lo que quiero: cambia el paso 2 por ir a la notaría"))
        assertEquals(p, Pasos.editPrompt("Escritura", null, pending, "cambia el paso 2 por ir a la notaría"))
        // Al pegar: el paso hecho se queda, los pendientes se reemplazan.
        val merged = Pasos.mergeReply(Pasos.of(desc), Pasos.parseReply("1. Buscar el número · 5 min\n2. Ir a la notaría · 15 min"))
        assertEquals(listOf(true, false, false), merged.map { it.done })
        assertEquals("Ir a la notaría · 15 min", merged[2].text)
        assertTrue(Pasos.prompt("X", null, "que el primero sea abrir el correo").endsWith("Lo que quiero: que el primero sea abrir el correo"))
    }
}
