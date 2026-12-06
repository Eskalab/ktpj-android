package co.eskala.bktpj_notification.ui.components

import androidx.compose.material3.ExperimentalMaterial3Api
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Nueva tarea: el calendario no deja elegir días antes de hoy. */
@OptIn(ExperimentalMaterial3Api::class)
class NotBeforeTest {
    private val utc = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    private fun ms(d: String) = utc.parse(d)!!.time
    private val sel = notBefore("2026-12-06")

    @Test fun ayerNoSePuede() = assertFalse(sel.isSelectableDate(ms("2026-12-05")))
    @Test fun hoySiSePuede() = assertTrue(sel.isSelectableDate(ms("2026-12-06")))
    @Test fun despuesSiSePuede() = assertTrue(sel.isSelectableDate(ms("2027-01-15")))
    @Test fun anioAnteriorNoSeOfrece() {
        assertFalse(sel.isSelectableYear(2025))
        assertTrue(sel.isSelectableYear(2026))
    }
}
