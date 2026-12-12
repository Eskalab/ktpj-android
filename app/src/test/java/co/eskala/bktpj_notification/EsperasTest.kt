package co.eskala.bktpj_notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pasos de espera ("Hervir las papas · 20 min · espera"). */
class EsperasTest {
    private val reply = """
        1. Sacar la olla y las papas · 2 min
        2. Pelar y poner las papas en agua · 10 min
        3. Hervir las papas · 20 min · espera
        4. Picar la cebolla mientras hierven · 5 min
        5. Escurrir las papas · 2 min
    """.trimIndent()

    @Test fun claudeMarcaLaEsperaYSeLee() {
        val pasos = Pasos.parseReply(reply)
        assertEquals(5, pasos.size)
        assertEquals(listOf(false, false, true, false, false), pasos.map { Pasos.isWait(it.text) })
        assertEquals(20, Pasos.minutes(pasos[2].text))
        assertEquals("Hervir las papas", Pasos.label(pasos[2].text))
        assertEquals("⏳ Hervir las papas · 20 min", Pasos.shown(pasos[2].text))
        assertEquals("Picar la cebolla mientras hierven · 5 min", Pasos.shown(pasos[3].text))
    }

    @Test fun seGuardaYVuelveIgual() {
        val desc = Pasos.join("", Pasos.parseReply(reply))
        assertTrue(Pasos.isWait(Pasos.of(desc)[2].text))
        assertFalse(Pasos.isWait("Esperar respuesta del notario · 5 min"))   // solo la marca cuenta
    }

    @Test fun promptExplicaLaEspera() {
        val p = Pasos.prompt("Cocinar las papas", null)
        assertTrue(p.contains("Pasos v2"))
        assertTrue(p.contains("· espera"))
        assertTrue(Pasos.editPrompt("Cocinar", null, emptyList(), "x").contains("13. "))
    }

    @Test fun listaDeEsperasGuardada() {
        val l = listOf(Espera(1L, "Hervir | papas", "Cocinar", 99L), Espera(2L, "Hornear", "Pan", 120L))
        val back = Espera.decode(Espera.encode(l))
        assertEquals(listOf("Hervir / papas", "Hornear"), back.map { it.text })
        assertEquals(99L, back[0].endsAt)
        assertEquals(emptyList<Espera>(), Espera.decode(null))
    }
}
