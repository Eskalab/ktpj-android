package co.eskala.bktpj_notification

/**
 * Comercio o persona de un movimiento de Nu, sacado del texto de la notificación con reglas fijas
 * (sin IA). Las mismas reglas viven en la web: ktpj/src/lib/spur/merchant.ts. Si cambias una, cambia la otra.
 *
 * Devuelve null si el texto no nombra a nadie (avisos, chat de soporte, novedades).
 */
object NuMerchant {

    /** "ROB******* AND*****" → "ROB… AND…" (Nu tapa los nombres con asteriscos). */
    private fun masked(s: String) = s.replace(Regex("""\*+"""), "…").replace(Regex("""\s+"""), " ").trim()

    private fun r(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private val RULES: List<Pair<Regex, (MatchResult) -> String>> = listOf(
        // Compras aprobadas
        r("""Tu compra en (.+?) por \$""") to { m -> m.groupValues[1] },
        r("""Compra en (.+?) con tu tarjeta""") to { m -> m.groupValues[1] },
        // Pagos (PSE, facturas) y avisos de cobro
        r("""Pagaste en (.+?) con tu cuenta""") to { m -> m.groupValues[1] },
        r("""Tienes un pago por \$[\d.,]+ de (.+?) Completa tu pago""") to { m -> m.groupValues[1] },
        r("""por pagar tu recibo de (.+?)\.?$""") to { m -> m.groupValues[1] },
        // Intentos que no pasaron
        r("""Compra rechazada en (.+?) Comprueba""") to { m -> m.groupValues[1] },
        r("""Faltan fondos para pagar en (.+?) Saca dinero""") to { m -> m.groupValues[1] },
        r("""intentando hacer esta compra\? (.+?) por \$""") to { m -> m.groupValues[1] },
        // Reembolsos y devoluciones
        r("""hecho por el establecimiento (.+?)\.?$""") to { m -> m.groupValues[1] },
        r("""Te hicimos una devoluci[oó]n""") to { _ -> "Devolución de Nu" },
        // Plata que entra
        r("""Te lleg[oó] dinero de (.+?) con tu llave""") to { m -> m.groupValues[1] },
        r("""^Nu (.+?) te envi[oó] [\d.,]+""") to { m -> m.groupValues[1] },
        // Plata que sale
        r("""Le enviaste a (.+?) en su cuenta de (.+?)\.?\s*$""") to { m -> "${masked(m.groupValues[1])} · ${m.groupValues[2]}" },
        r("""Se los enviaste a (.+?)\.(?: por (.+?)\.)? Si no reconoces""") to { m ->
            val why = m.groupValues[2].trim()
            if (why.isNotEmpty()) "${m.groupValues[1]} ($why)" else m.groupValues[1]
        },
    )

    fun extract(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val t = raw.replace(Regex("""\s+"""), " ").trim()
        for ((re, pick) in RULES) {
            val m = re.find(t) ?: continue
            val v = pick(m).replace(Regex("""[\s.,]+$"""), "").trim()
            if (v.isNotEmpty()) return v
        }
        return null
    }
}
