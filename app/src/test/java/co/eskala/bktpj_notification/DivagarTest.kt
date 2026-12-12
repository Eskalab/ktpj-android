package co.eskala.bktpj_notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DivagarTest {
    @Test fun cincoMinutosHastaTresLapsos() {
        assertEquals(5, DivagarPlan.LAP_MIN)
        assertTrue(DivagarPlan.canExtend(1))
        assertTrue(DivagarPlan.canExtend(2))
        assertFalse(DivagarPlan.canExtend(3))      // el tercero es el último
        assertEquals("Otro lapso (2/3)", DivagarPlan.extendLabel(1))
    }

    @Test fun textosDeFin() {
        assertEquals("Ya. Pasaron tus 5 min.", DivagarPlan.endTitle(1))
        assertEquals("Ya. Llevas 10 min.", DivagarPlan.endTitle(2))
        assertTrue(DivagarPlan.endTitle(3).contains("último"))
    }

    @Test fun queda() {
        val s = DivagarState(1, endsAt = 1_000L, app = null)
        assertEquals(400L, s.remaining(600L))
        assertEquals(0L, s.remaining(2_000L))
    }
}
