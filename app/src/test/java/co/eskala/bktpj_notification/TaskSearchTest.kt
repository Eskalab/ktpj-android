package co.eskala.bktpj_notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskSearchTest {
    private val bbva = SpurTask("1", "Pagar crédito BBVA diciembre", "- [ ] Abrir la app del banco · 2 min", "2026-12-15", key = "SP-40")
    private val notario = SpurTask("2", "Llamar al notario", "Preguntar por la escritura", null, key = "SP-12")
    private val radar = SpurTask("3", "Subir factura", null, "2026-12-10", project = TaskProject("p", "Radar", null))

    @Test fun sinTildesNiMayusculasYEnCualquierOrden() {
        assertTrue(TaskSearch.matches(bbva, "credito"))
        assertTrue(TaskSearch.matches(bbva, "BBVA pagar"))
        assertFalse(TaskSearch.matches(bbva, "bbva notario"))
        assertFalse(TaskSearch.matches(bbva, "   "))
    }

    @Test fun buscaEnDetallePasosClaveYEpica() {
        assertTrue(TaskSearch.matches(bbva, "app banco"))
        assertTrue(TaskSearch.matches(notario, "escritura"))
        assertTrue(TaskSearch.matches(notario, "sp-12"))
        assertTrue(TaskSearch.matches(radar, "radar"))
    }

    @Test fun tituloPrimero() {
        val enDetalle = SpurTask("4", "Revisar correo", "lo del notario", "2026-12-01")
        assertEquals(listOf("2", "4"), TaskSearch.filter(listOf(enDetalle, notario, bbva), "notario").map { it.id })
    }
}
