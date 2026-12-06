package co.eskala.bktpj_notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Traslados entre cuentas propias (nombre de ejemplo, no el real). Mismas reglas que transfers.ts de la web. */
class TransfersTest {
    private val own = listOf("PEDRO PABLO PEREZ GOMEZ")

    @Test fun nombreCompletoYVariantes() {
        assertTrue(Transfers.isOwnName("PEDRO PABLO PEREZ GOMEZ", own))
        assertTrue(Transfers.isOwnName("PEDRO PABLO PABLO PEREZ GOMEZ", own))   // Nu a veces repite
        assertTrue(Transfers.isOwnName("Pedro Pérez", own))
        assertFalse(Transfers.isOwnName("PABLO PEREZ", own))                     // otra persona con tus apellidos
        assertFalse(Transfers.isOwnName("PEDRO", own))                           // un solo nombre no basta
        assertFalse(Transfers.isOwnName("JUAN CARLOS GOMEZ", own))
    }

    @Test fun nombreTapado() {
        assertTrue(Transfers.isOwnName("PED***** PAB**** PER****** GOM**", own))
        assertTrue(Transfers.isOwnName("PED… PER…", own))
        assertFalse(Transfers.isOwnName("PAB***** PER****", own))
        assertFalse(Transfers.isOwnName("FER************ SAB*****", own))
    }

    @Test fun textosDeNu() {
        assertTrue(Transfers.isNuOwnTransfer("Recibiste 300.000,00 en tu cuenta Te llegó dinero de PEDRO PABLO PEREZ GOMEZ con tu llave.", own))
        assertTrue(Transfers.isNuOwnTransfer("Enviaste \$500,00 Le enviaste a PED***** PAB**** PER****** GOM** en su cuenta de BBVA.", own))
        assertFalse(Transfers.isNuOwnTransfer("Te llegó dinero de JUAN CARLOS GOMEZ con tu llave.", own))
        assertFalse(Transfers.isNuOwnTransfer("Tu compra en PEDRO PEREZ por \$1,00", own))   // compra, no envío
        assertFalse(Transfers.isNuOwnTransfer("Te llegó dinero de PEDRO PABLO PEREZ GOMEZ con tu llave.", emptyList()))
    }

    private fun cap(id: String, src: CaptureSource, raw: String, amount: String, at: Long) = Capture(
        id = id, at = at, source = src, status = CaptureStatus.OK,
        tx = NuTransaction("t", amount, null, if (src == CaptureSource.NU) "abono" else "cargo", raw),
    )

    @Test fun parejaDaviviendaNu() {
        val davi = cap("d", CaptureSource.DAVIVIENDA, "DAVIVIENDA Descuento Transferencia a una llave \$300,000, Cta de Ahorros *8204", "300.000", 1_000_000)
        val nu = cap("n", CaptureSource.NU, "Te llegó dinero de PEDRO PABLO PEREZ GOMEZ con tu llave.", "300.000", 1_000_000 + 4 * 60_000)
        val otro = cap("o", CaptureSource.DAVIVIENDA, "DAVIVIENDA Descuento Transferencia a llave \$300,000", "300.000", 1_000_000 + 60 * 60_000)
        assertEquals(setOf("n", "d"), Transfers.detect(nu, listOf(davi, otro), own))
        assertEquals(setOf("d", "n"), Transfers.detect(davi, listOf(nu), own))
        // Sin la entrada a tu nombre en Nu, la transferencia de Davivienda puede ser a otra persona: no se marca.
        assertTrue(Transfers.detect(otro, listOf(), own).isEmpty())
    }

    @Test fun compraConLlaveNoEsTraslado() {
        val c = cap("d", CaptureSource.DAVIVIENDA, "DAVIVIENDA Descuento Compra con llave \$235,000", "235.000", 0)
        val nu = cap("n", CaptureSource.NU, "Te llegó dinero de PEDRO PABLO PEREZ GOMEZ con tu llave.", "235.000", 0)
        assertTrue(Transfers.detect(c, listOf(nu), own).isEmpty())
    }

    @Test fun trasladoNoCuentaEnElBalance() {
        val nu = cap("n", CaptureSource.NU, "x", "300.000", 0)
        assertTrue(Balance.counted(nu))
        assertFalse(Balance.counted(nu.copy(transfer = true)))
        assertEquals("↔ 300.000", nu.copy(transfer = true).signedAmount)
    }
}
