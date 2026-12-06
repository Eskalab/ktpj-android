package co.eskala.bktpj_notification.ui.history

import co.eskala.bktpj_notification.Capture
import co.eskala.bktpj_notification.CaptureSource
import co.eskala.bktpj_notification.CaptureStatus
import co.eskala.bktpj_notification.NuTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Textos del detalle de un gasto (al tocarlo en la lista). */
class CaptureDetailTest {
    private fun cap(source: CaptureSource, type: String = "cargo", account: String? = null, status: CaptureStatus = CaptureStatus.OK, error: String? = null) =
        Capture("c1", 0L, source, NuTransaction("t", "12.000", "Café", type, "raw", account = account), status, error)

    @Test fun cuentaDeDaviviendaUsaLaDelMovimiento() =
        assertEquals("TC Crédito 8066", cap(CaptureSource.DAVIVIENDA, account = "TC Crédito 8066").accountText())

    @Test fun cuentaDeNuSinCuentaEsNuColombia() = assertEquals("Nu Colombia", cap(CaptureSource.NU).accountText())

    @Test fun tiposEnPalabras() {
        assertEquals("Gasto", cap(CaptureSource.NU).kindText())
        assertEquals("Ingreso / abono", cap(CaptureSource.NU, type = "abono").kindText())
        assertTrue(cap(CaptureSource.NU, type = "desconocido").kindText().startsWith("Aviso"))
    }

    @Test fun origen() {
        assertEquals("SMS de Davivienda", cap(CaptureSource.DAVIVIENDA).sourceText())
        assertEquals("Notificación de Nu", cap(CaptureSource.NU).sourceText())
    }

    @Test fun estadoConError() =
        assertEquals("Error al guardar: timeout", cap(CaptureSource.NU, status = CaptureStatus.ERROR, error = "timeout").statusText())

    @Test fun mapaEsOpenStreetMapSinGoogle() {
        val u = osmUrl(4.65, -74.08)
        assertTrue(u.startsWith("https://www.openstreetmap.org/?mlat=4.650000&mlon=-74.080000"))
        assertTrue("google" !in u)
    }
}
