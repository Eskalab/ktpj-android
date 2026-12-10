package co.eskala.bktpj_notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import kotlin.random.Random

/** Rama motivacion: "Ahora", progreso que nunca vuelve a cero, celebración, momentos del día y pago → tarea. */
class MotivacionTest {
    private val today = "2026-12-09"
    private fun t(id: String, due: String? = null, star: Boolean = false, started: Boolean = false, paused: Boolean = false) =
        SpurTask(id, "Tarea $id", null, due, priority = star, started = started,
            project = if (paused) TaskProject("p", "Pausada", null, paused = true) else null)

    // ── Ahora ──

    @Test fun ahoraOrdenaEnCursoEstrellaHoyAntesSinFechaProximas() {
        val list = listOf(
            t("prox", "2026-12-12"), t("sin"), t("vieja", "2026-11-11"), t("ayer", "2026-12-08"),
            t("hoy", today), t("star", "2026-12-01", star = true), t("curso", started = true),
            t("starFutura", "2026-12-20", star = true),
        )
        assertEquals(
            listOf("curso", "star", "hoy", "ayer", "vieja", "sin", "prox", "starFutura"),
            NextStep.rank(list, today).map { it.id },
        )
    }

    @Test fun ahoraSinEpicasEnPausaYOtraRota() {
        val list = listOf(t("a", today), t("b", today), t("pausa", today, paused = true))
        assertEquals(listOf("a", "b"), NextStep.rank(list, today).map { it.id })
        assertEquals("b", NextStep.pick(list, today, listOf("a"))?.id)
        assertEquals("a", NextStep.pick(list, today, listOf("a", "b"))?.id)   // ya saltó todas: vuelve a empezar
        assertNull(NextStep.pick(emptyList(), today))
    }

    // ── Progreso ──

    private fun stats(vararg d: Pair<String, DayCount>) = ProgressStats(d.toMap())

    @Test fun progresoSumaYNuncaVuelveACero() {
        val s = stats("2026-11-20" to DayCount(5, 1), "2026-12-01" to DayCount(2, 0), "2026-12-05" to DayCount(0, 2))
        assertEquals(7, s.totalTasks)
        assertEquals(3, s.totalHabits)
        assertEquals(3, s.activeDays)
        val after = s.plusTask(today)
        assertEquals(8, after.totalTasks)
        assertEquals(4, after.activeDays)
        assertEquals(s.plusHabit(today).days[today], DayCount(0, 1))
    }

    @Test fun diasDesdeLaUltimaTarea() {
        val s = stats("2026-12-01" to DayCount(2, 0), "2026-12-08" to DayCount(0, 3), today to DayCount(1, 0))
        assertEquals(8, s.daysSinceLastTask(today))   // los hábitos no cuentan como tarea; hoy tampoco
        assertNull(stats().daysSinceLastTask(today))
    }

    @Test fun semanaDesdeElLunes() {
        // Miércoles 9 dic 2026: lunes 7, martes 8, miércoles 9.
        val wed = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 9, 12, 0) }
        val s = stats("2026-12-06" to DayCount(1, 0), "2026-12-07" to DayCount(1, 0), "2026-12-09" to DayCount(0, 1))
        assertEquals(2, s.weekDays(wed))   // el domingo 6 es de la semana pasada
    }

    @Test fun hitos() {
        assertEquals(100, ProgressStats.nextMilestone(99))
        assertEquals(10, ProgressStats.nextMilestone(3))
        assertEquals(25, ProgressStats.nextMilestone(10))
        assertEquals(150, ProgressStats.nextMilestone(100))
    }

    @Test fun guardarYLeer() {
        val s = stats("2026-12-01" to DayCount(2, 1), today to DayCount(0, 3))
        assertEquals(s, ProgressStats.decode(s.encode()))
        assertNull(ProgressStats.decode(""))
    }

    // ── Celebración ──

    @Test fun celebraHitosRegresosYPrimeraDelDia() {
        assertTrue(Celebrate.message(100, 4, 0).contains("#100"))
        val back = Celebrate.message(57, 1, 5, Random(1))
        assertTrue(back, back.contains("De vuelta") || back.contains("Retomaste") || back.contains("Volviste"))
        assertTrue(Celebrate.message(57, 1, 1).startsWith("Primera del día"))
        assertTrue(Celebrate.message(57, 3, 0).contains("3 hoy"))
    }

    @Test fun celebracionVariable() {
        val seen = (1..60).map { Celebrate.message(57, 2, 0, Random(it)) }.toSet()
        assertTrue("debe variar, salió: $seen", seen.size >= 3)
    }

    // ── Momentos del día ──

    @Test fun horaDelMomentoCambiaCadaDiaDentroDeLaVentana() {
        val days = (1..20).map { "2026-12-%02d".format(it) }
        MomentPlan.Slot.values().forEach { s ->
            val mins = days.map { MomentPlan.targetMinute(it, s) }
            assertTrue(mins.all { it >= s.from && it < s.to - 29 })
            assertTrue("$s siempre a la misma hora", mins.toSet().size > 3)
        }
    }

    @Test fun momentoSoloEnSuVentanaYCallaTrasDosIgnorados() {
        val target = MomentPlan.targetMinute(today, MomentPlan.Slot.TARDE)
        assertNull(MomentPlan.current(target - 1, today)?.takeIf { it == MomentPlan.Slot.TARDE })
        assertEquals(MomentPlan.Slot.TARDE, MomentPlan.current(target, today))
        assertNull(MomentPlan.current(23 * 60, today))
        val slot = MomentPlan.Slot.TARDE
        assertTrue(MomentPlan.shouldSend(slot, emptySet(), 1, busy = false))
        assertFalse(MomentPlan.shouldSend(slot, emptySet(), 2, busy = false))        // ignoró 2: hoy no insiste
        assertFalse(MomentPlan.shouldSend(slot, setOf("TARDE"), 0, busy = false))    // ya salió
        assertFalse(MomentPlan.shouldSend(slot, emptySet(), 0, busy = true))         // pomodoro corriendo
    }

    @Test fun textosRotanYRetomaEnLaManana() {
        val task = t("x")
        val a = MomentPlan.text(MomentPlan.Slot.TARDE, task, 1, 99, false)
        val b = MomentPlan.text(MomentPlan.Slot.TARDE, task, 2, 99, false)
        assertNotEquals(a, b)
        assertEquals("Retoma con una", MomentPlan.text(MomentPlan.Slot.MANANA, task, 1, 99, comeback = true).title)
    }

    // ── Pago → tarea (con los pendientes reales del tablero) ──

    @Test fun pagoCumpleTarea() {
        assertTrue(PagoMatch.matches("Revisar factura claro", "Claro hogar"))
        assertTrue(PagoMatch.matches("Pagar crédito BBVA diciembre", "Portal Zona Pagos BBVA"))
        assertTrue(PagoMatch.matches("Pagar el pasaporte por PSE (~\$195.600, confirmar tarifa)", "Pasaportes Gobernación"))
        assertFalse(PagoMatch.matches("Revisar factura claro", "Almacenes Exito"))
        assertFalse(PagoMatch.matches("Llamar a Claro por la señal", "Claro hogar"))   // no es de pagar
        assertFalse(PagoMatch.matches("Pagar crédito BBVA diciembre", "Banco Davivienda"))   // "credito"/"banco" no bastan
        assertFalse(PagoMatch.matches("Crear carpeta en radar y agregar pago con foto factura en drive.", "Google Drive"))
        assertFalse(PagoMatch.matches("Pagar otro 50% estadia", null))
    }
}
