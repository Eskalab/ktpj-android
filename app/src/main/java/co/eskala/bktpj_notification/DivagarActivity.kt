package co.eskala.bktpj_notification

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import co.eskala.bktpj_notification.ui.theme.KtpjShapes
import co.eskala.bktpj_notification.ui.theme.KtpjTheme
import co.eskala.bktpj_notification.ui.theme.ThemeMode

/**
 * La pantalla de "Ya": sale encima de YouTube/Instagram al acabarse el lapso. Atrás no la cierra;
 * se sale con "▶ Volver" (a tu siguiente paso) o, si quedan, con "Otro lapso".
 */
class DivagarActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = Divagar.load(this)
        if (s == null) { finish(); return }
        val tasks = SpurTasks.tasks.value.ifEmpty { OfflineCache.get(this).tasks.orEmpty().filterNot { it.event } }
        val next = NextStep.pick(tasks, HabitDates.today())
        val step = next?.let { Pasos.next(it.description) }
        val nextText = step?.let { Pasos.shown(it.text) } ?: next?.title

        setContent {
            KtpjTheme(ThemeMode.DARK) {
                BackHandler { }   // atrás no la cierra: hay que decidir
                val t = KtpjTheme.type
                val green = Color(0xFF137A3A)
                Column(
                    Modifier.fillMaxSize().background(green).safeDrawingPadding().padding(28.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("😮‍💨", style = t.screenTitle)
                    Spacer(Modifier.height(12.dp))
                    Text(DivagarPlan.endTitle(s.lap), style = t.screenTitle, color = Color.White, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(24.dp))
                    if (nextText != null) {
                        Text("LO SIGUIENTE", style = t.captionStrong, color = Color.White.copy(alpha = 0.75f))
                        Text(nextText, style = t.zoneTitle, color = Color.White, textAlign = TextAlign.Center)
                        if (step != null) Text(next.title, style = t.secondary, color = Color.White.copy(alpha = 0.75f), textAlign = TextAlign.Center)
                        Spacer(Modifier.height(28.dp))
                    }
                    Box(
                        Modifier.fillMaxWidth().clip(KtpjShapes.pill).background(Color.White)
                            .clickable(role = Role.Button) { back(next?.id) }.padding(vertical = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("▶ Volver", style = t.button, color = green) }
                    if (DivagarPlan.canExtend(s.lap)) {
                        Spacer(Modifier.height(12.dp))
                        Box(
                            Modifier.fillMaxWidth().clip(KtpjShapes.pill).border(1.5.dp, Color.White, KtpjShapes.pill)
                                .clickable(role = Role.Button) { Divagar.extend(this@DivagarActivity); finish() }.padding(vertical = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(DivagarPlan.extendLabel(s.lap), style = t.captionStrong, color = Color.White) }
                    }
                }
            }
        }
    }

    /** Termina el rato y abre Spur en el siguiente paso (arranca su pomodoro). */
    private fun back(taskId: String?) {
        Divagar.stop(this)
        startActivity(Intent(this, TableroActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply { if (taskId != null) putExtra(Momentos.EXTRA_TAP, true).putExtra(Momentos.EXTRA_START, taskId) })
        finish()
    }
}
