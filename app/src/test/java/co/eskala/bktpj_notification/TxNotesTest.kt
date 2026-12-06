package co.eskala.bktpj_notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Notas propias de los gastos: lo que se muestra y cómo se juntan con las de la base. */
class TxNotesTest {
    private fun cap(
        id: String, messageId: String?, raw: String = "Tu compra en CARULLA por \$10.000,00 con tu tarjeta", at: Long = 1_000_000L,
        note: String? = null, pending: Boolean = false, status: CaptureStatus = CaptureStatus.OK,
    ) = Capture(
        id = id, at = at, source = CaptureSource.NU,
        tx = NuTransaction("Nu: \$10.000 en CARULLA", "10.000", "CARULLA", "cargo", raw, messageId = messageId),
        status = status, note = note, notePending = pending,
    )

    @Test fun laNotaSeMuestraYElOriginalSeConserva() {
        val c = cap("a", "nu_a", note = "Regalo mamá")
        assertEquals("Regalo mamá", c.label)
        assertEquals("CARULLA", c.originalLabel)
        assertEquals("CARULLA", cap("b", "nu_b").label)
    }

    @Test fun fijoVaPorElComercioNoPorLaNota() {
        assertEquals(FixedStore.keyOf(cap("a", "nu_a")), FixedStore.keyOf(cap("b", "nu_b", note = "Regalo")))
    }

    @Test fun limpiar() {
        assertEquals("Regalo mamá", TxNotes.clean("  Regalo   mamá \n"))
        assertNull(TxNotes.clean("   "))
        assertNull(TxNotes.clean(null))
        assertEquals(TxNotes.MAX, TxNotes.clean("x".repeat(200))!!.length)
    }

    @Test fun traeNotaDeLaWebPorId() {
        val out = TxNotes.merge(listOf(cap("a", "nu_a")), listOf(RemoteNote("nu_a", "otro", 0, "Regalo")))
        assertEquals("Regalo", out.single().note)
    }

    @Test fun capturaViejaSinIdSeBuscaPorTextoYHora() {
        val raw = "Tu compra en IBIS CHIA por \$1,00 con tu tarjeta"
        val c = cap("a", null, raw = raw, at = 10 * 86_400_000L)
        val remote = listOf(
            RemoteNote("nu_x", raw, 10 * 86_400_000L + 60_000, "Hotel viaje"),
            RemoteNote("nu_y", raw, 30 * 86_400_000L, "Otra vez"),          // mismo texto, otro día
        )
        assertEquals("Hotel viaje", TxNotes.merge(listOf(c), remote).single().note)
    }

    @Test fun quitadaEnLaWebSeQuitaAca() {
        val out = TxNotes.merge(listOf(cap("a", "nu_a", note = "Vieja")), emptyList())
        assertNull(out.single().note)
    }

    @Test fun pendientesYSinFilaNoSeTocan() {
        val caps = listOf(
            cap("a", "nu_a", note = "Sin subir", pending = true),
            cap("b", "nu_b", note = "Local", status = CaptureStatus.ERROR),
        )
        assertTrue(TxNotes.merge(caps, emptyList()).isEmpty())
    }

    @Test fun sinCambiosNoDevuelveNada() {
        assertTrue(TxNotes.merge(listOf(cap("a", "nu_a", note = "X")), listOf(RemoteNote("nu_a", "", 0, "X"))).isEmpty())
    }

    @Test fun aDistanciaDesdeLaWebQuitaLaUbicacionLocal() {
        val c = cap("a", "nu_a").copy(location = TxLocation(4.9, -74.0, 10f, null, 0L))
        val out = TxNotes.merge(listOf(c), listOf(RemoteNote("nu_a", "", 0, null, remote = true))).single()
        assertTrue(out.remote)
        assertNull(out.location)
        assertNull(out.note)
    }

    @Test fun desmarcadaEnLaWeb() {
        val c = cap("a", "nu_a").copy(remote = true)
        assertTrue(!TxNotes.merge(listOf(c), emptyList()).single().remote)
    }
}
