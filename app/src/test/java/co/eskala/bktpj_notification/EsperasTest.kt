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
        4. Picar la cebolla · 5 min · mientras
        5. Escurrir las papas · 2 min
    """.trimIndent()

    @Test fun claudeMarcaLaEsperaYSeLee() {
        val pasos = Pasos.parseReply(reply)
        assertEquals(5, pasos.size)
        assertEquals(listOf(false, false, true, false, false), pasos.map { Pasos.isWait(it.text) })
        assertEquals(20, Pasos.minutes(pasos[2].text))
        assertEquals("Hervir las papas", Pasos.label(pasos[2].text))
        assertEquals("⏳ Hervir las papas · 20 min", Pasos.shown(pasos[2].text))
        assertEquals("Picar la cebolla · 5 min (mientras)", Pasos.shown(pasos[3].text))
        assertTrue(Pasos.isWhile(pasos[3].text))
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

    @Test fun loQueCierraLaEsperaQuedaBloqueadoHastaQueSuene() {
        var desc = Pasos.join("", Pasos.parseReply(reply))
        repeat(3) { desc = Pasos.checkNext(desc) }                 // hasta arrancar la espera
        assertFalse(Pasos.blocked(desc, waitRunning = true))        // "Picar la cebolla · mientras": se puede
        desc = Pasos.checkNext(desc)
        assertTrue(Pasos.blocked(desc, waitRunning = true))         // "Escurrir": todavía hierven
        assertFalse(Pasos.blocked(desc, waitRunning = false))       // ya sonó
    }

    @Test fun otraTareaQueQuepaEnLaEspera() {
        val larga = SpurTask("l", "Declaración", "- [ ] Reunir papeles · 15 min", null)
        val corta = SpurTask("c", "Llamar al notario", "- [ ] Buscar el número · 2 min", null)
        val sinPasos = SpurTask("s", "Botar la basura", null, null)
        val papas = SpurTask("p", "Cocinar papas", null, null)
        val ranked = listOf(papas, larga, sinPasos, corta)
        assertEquals("c", NextStep.filler(ranked, "p", 10)?.id)                    // cabe en 10 min
        assertEquals("l", NextStep.filler(ranked, "p", 20)?.id)                    // con 20 cabe la primera
        assertEquals("s", NextStep.filler(listOf(papas, sinPasos, larga), "p", 5)?.id)   // ninguna cabe: una sin pasos
        assertEquals("c", NextStep.filler(ranked, "p", 20, skipped = listOf("l"))?.id)    // "Otra"
    }

    @Test fun esperaRecuerdaSuTarea() {
        val e = Espera(1L, "Hervir", "Cocinar", 99L, "task-1")
        assertEquals("task-1", Espera.decode(Espera.encode(listOf(e)))[0].taskId)
        assertEquals("", Espera.decode("1|99|Hervir|Cocinar")[0].taskId)           // guardadas antes
        assertEquals(e, Esperas.runningFor("task-1", listOf(e), now = 50L))
        assertEquals(null, Esperas.runningFor("task-1", listOf(e), now = 100L))
    }
}
