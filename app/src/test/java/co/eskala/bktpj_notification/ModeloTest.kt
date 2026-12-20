package co.eskala.bktpj_notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import kotlin.random.Random

/** Modelo (docs/MODELO.md): Épica (🏆 logro) → Tarea (lo que haces) y Evento (lo que pasa y cuándo). */
class ModeloTest {
    private val bog = ZoneId.of("America/Bogota")
    private val now = EventPlan.at("2026-12-20", 15, 0, bog)            // domingo 20 dic, 3:00 p. m.
    private val pas = TaskProject("p1", "Revalidar pasaporte", null, "PAS", goal = "Tengo pasaporte vigente")
    private val cita = SpurTask("e1", "Cita pasaporte", null, "2027-01-15", event = true, at = EventPlan.at("2027-01-15", 10, 0, bog), project = pas)

    @Test fun cuentaAtras() {
        assertEquals("en 25 min", EventPlan.countdown(now + 25 * 60_000, now, bog))
        assertEquals("en 3 h", EventPlan.countdown(now + 3 * 3_600_000, now, bog))
        assertTrue(EventPlan.countdown(EventPlan.at("2026-12-21", 10, 0, bog), now, bog).startsWith("mañana"))
        assertEquals("en 26 días", EventPlan.countdown(cita.at!!, now, bog))
        assertEquals("ya pasó la hora", EventPlan.countdown(now - 1, now, bog))
    }

    @Test fun proximosYPasoSinConfirmar() {
        val compras = SpurTask("e2", "Compras de Navidad", null, "2026-12-20", event = true, at = now - 60_000)
        assertEquals(listOf("e1"), EventPlan.upcoming(listOf(compras, cita), now).map { it.id })
        assertTrue(EventPlan.needsConfirm(compras, now))
        assertFalse(EventPlan.needsConfirm(cita, now))
        assertFalse(EventPlan.needsConfirm(SpurTask("t", "Tarea", null, null), now))   // una tarea no es evento
    }

    @Test fun tareasDeAntesYDeDespues() {
        val pagar = SpurTask("t1", "Pagar por PSE", null, "2027-01-10", eventId = "e1")
        val imprimir = SpurTask("t2", "Imprimir el recibo", null, "2027-01-15", eventId = "e1")
        val sinFecha = SpurTask("t3", "Buscar la cédula", null, null, eventId = "e1")
        val recoger = SpurTask("t4", "Recoger el pasaporte", null, "2027-01-16", eventId = "e1")
        val otra = SpurTask("t5", "Otra cosa", null, "2027-01-10")
        val (antes, despues) = EventPlan.split(listOf(pagar, imprimir, sinFecha, recoger, otra), cita, bog)
        assertEquals(listOf("t1", "t2", "t3"), antes.map { it.id })
        assertEquals(listOf("t4"), despues.map { it.id })
    }

    @Test fun logroSoloAlTerminarLoUltimoDeLaEpica() {
        val ultima = SpurTask("t1", "Recoger el pasaporte", null, null, project = pas)
        val otraDePas = SpurTask("t2", "Escanear", null, null, project = pas)
        assertNull(Logro.message(ultima, listOf(ultima, otraDePas), listOf(pas)))
        assertNull(Logro.message(ultima, listOf(ultima, cita), listOf(pas)))          // falta el evento
        assertEquals("🏆 ¡Lo lograste! Tengo pasaporte vigente", Logro.message(ultima, listOf(ultima), listOf(pas)))
        assertEquals("🏆 ¡Lo lograste! Casa: épica terminada",
            Logro.message(SpurTask("x", "Y", null, null, project = TaskProject("c", "Casa", null)), emptyList(), emptyList()))
        assertNull(Logro.message(SpurTask("s", "Sin épica", null, null), emptyList(), listOf(pas)))
    }

    @Test fun eventoSeGuardaEnElCelular() {
        val back = CacheCodec.parseTask(CacheCodec.task(cita))
        assertTrue(back.event)
        assertEquals(cita.at, back.at)
        assertEquals("Tengo pasaporte vigente", back.project?.goal)
        val tarea = CacheCodec.parseTask(CacheCodec.task(SpurTask("t", "Imprimir", null, null, eventId = "e1")))
        assertFalse(tarea.event)
        assertEquals("e1", tarea.eventId)
    }

    @Test fun tutorialConVariosEjemplos() {
        assertTrue(Tutorial.EXAMPLES.size >= 5)
        val seen = (1..40).map { Tutorial.pick(Random(it)) }.toSet()
        assertTrue("debe variar", seen.size >= 4)
        val e = Tutorial.EXAMPLES[0]
        assertNotEquals(e, Tutorial.pick(Random(3), avoid = e))
        Tutorial.Kind.values().forEach { k ->
            assertTrue(Tutorial.lines(k, e).isNotEmpty())
            assertTrue(Tutorial.explain(k).isNotBlank())
        }
        assertTrue(Tutorial.lines(Tutorial.Kind.EVENTO, e).any { it.contains("antes") })
    }
}
