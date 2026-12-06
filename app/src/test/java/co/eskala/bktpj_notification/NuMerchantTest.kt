package co.eskala.bktpj_notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Textos reales de Nu (nombres de personas cambiados) → comercio o persona. Iguales a merchant.ts de la web. */
class NuMerchantTest {
    private fun x(s: String?) = NuMerchant.extract(s)

    @Test fun compras() {
        assertEquals("CARULLA FRESH CENTRO C", x("Compra aprobada por \$177.632,00 Tu compra en CARULLA FRESH CENTRO C por \$177.632,00 con tu tarjeta débito terminada en 5672. Nu Plus:+ 22 puntos."))
        assertEquals("DLO*DiDi CO Payin (Reg", x("Compra aprobada por \$300,00 Compra en DLO*DiDi CO Payin (Reg con tu tarjeta débito terminada en 6990."))
    }

    @Test fun pagos() {
        assertEquals("SECRETARIA DE HACIENDA DISTRITAL - SECRETARIA DE MOVILIDAD", x("Nu Pago aprobado por \$70.300,00\nPagaste en SECRETARIA DE HACIENDA DISTRITAL - SECRETARIA DE MOVILIDAD con tu cuenta de ahorros. Si tienes dudas contáctanos via chat."))
        assertEquals("Almacenes Exito Inversiones S.A.S", x("Tienes un pago por \$59.700,00 de Almacenes Exito Inversiones S.A.S Completa tu pago de forma fácil y segura en tu app Nu."))
        assertEquals("Enel Codensa Luz", x("¡Pagaste y ganaste puntos! 💜 Sumaste 74 puntos más en Nu Plus por pagar tu recibo de Enel Codensa Luz."))
    }

    @Test fun intentos() {
        assertEquals("EXPERIAN COLOMBIA", x("Compra rechazada en EXPERIAN COLOMBIA Comprueba el estado de tu tarjeta débito. Por un problema se rechazó una compra de \$23.900,00 el 30/06/2026 12:23."))
        assertEquals("ANTHROPIC* CLAUDE SUB", x("Faltan fondos para pagar en ANTHROPIC* CLAUDE SUB Saca dinero de tus Cajitas o deposita en tu cuenta y vuelve a intentar el pago por  \$64.428,20."))
        assertEquals("Metrocuadrado Ocasionales", x("Verificación de compra en línea ¿Estás intentando hacer esta compra? Metrocuadrado Ocasionales por \$54.400,00. Confirma para continuar."))
    }

    @Test fun devoluciones() {
        assertEquals("DIDI RIDES*DL", x("Hubo un reembolso de \$9.875,00 en tu cuenta Hubo un reembolso de \$9.875,00 hecho por el establecimiento DIDI RIDES*DL."))
        assertEquals("Devolución de Nu", x("Te hicimos una devolución por \$300,00 Reversamos esta compra y tu dinero está nuevamente en tu cuenta."))
    }

    @Test fun entradas() {
        assertEquals("PEDRO PEREZ GOMEZ", x("Recibiste 632.370,00 en tu cuenta Te llegó dinero de PEDRO PEREZ GOMEZ con tu llave."))
        assertEquals("Banco GNB Sudameris", x("Nu Banco GNB Sudameris te envió 674.333,49."))
    }

    @Test fun salidas() {
        assertEquals("FER… SAB… · Bancolombia", x("Enviaste \$56.000,00 Le enviaste a FER************ SAB***** en su cuenta de Bancolombia."))
        assertEquals("Nequi S.A. CF", x("Le enviaste a ANA*** en su cuenta de Nequi S.A. CF.")!!.substringAfter(" · "))
        assertEquals("Bancolombia (pago domestica junio)", x("Nu Acabas de enviar \$675.000,00 💰 \nSe los enviaste a Bancolombia. por pago domestica junio. Si no reconoces este envío, no dudes en contactarte."))
        assertEquals("Bancolombia", x("Se los enviaste a Bancolombia. Si no reconoces este envío, contáctanos."))
    }

    @Test fun sinNombre() {
        assertNull(x("Diana J. ¡Hola! ¿En qué te puedo ayudar?"))
        assertNull(x(""))
        assertNull(x(null))
    }

    @Test fun parserUsaLasReglas() {
        val tx = NuParser.parse("Compra aprobada por \$177.632,00", "Tu compra en CARULLA FRESH CENTRO C por \$177.632,00 con tu tarjeta débito terminada en 5672.")
        assertEquals("CARULLA FRESH CENTRO C", tx.merchant)
        val inc = NuParser.parse("Recibiste 632.370,00 en tu cuenta", "Te llegó dinero de PEDRO PEREZ GOMEZ con tu llave.")
        assertEquals("abono", inc.type)
        assertEquals("PEDRO PEREZ GOMEZ", inc.merchant)
    }
}
