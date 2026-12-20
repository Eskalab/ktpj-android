package co.eskala.bktpj_notification.ui.components

import android.content.Context
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import co.eskala.bktpj_notification.Tutorial
import co.eskala.bktpj_notification.ui.theme.KtpjShapes
import co.eskala.bktpj_notification.ui.theme.KtpjTheme

private const val PREFS = "spur_tutorial"

/** Tutorial al crear una tarea, un evento o una épica: explicación + un ejemplo que cambia. Se apaga por tipo. */
@Composable
fun ModeloTip(kind: Tutorial.Kind, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val sp = remember { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var hidden by remember { mutableStateOf(sp.getBoolean("hide_${kind.name}", false)) }
    if (hidden) return
    val c = KtpjTheme.colors
    val t = KtpjTheme.type
    var ex by remember { mutableStateOf(Tutorial.pick()) }
    Column(
        modifier.fillMaxWidth().border(1.dp, c.muted, KtpjShapes.row).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(Tutorial.title(kind), style = t.captionStrong, color = c.fg)
        Text(Tutorial.explain(kind), style = t.caption, color = c.muted)
        Text("EJEMPLO", style = t.captionStrong, color = c.muted, modifier = Modifier.padding(top = 4.dp))
        Tutorial.lines(kind, ex).forEach { Text(it, style = t.caption, color = c.fg) }
        Text(Tutorial.RESUMEN, style = t.caption, color = c.muted, modifier = Modifier.padding(top = 4.dp))
        Row {
            Text("Otro ejemplo", style = t.captionStrong, color = c.accentText,
                modifier = Modifier.clip(KtpjShapes.pill).clickable(role = Role.Button) { ex = Tutorial.pick(avoid = ex) }.padding(vertical = 6.dp))
            Spacer(Modifier.weight(1f))
            Text("No volver a mostrar", style = t.captionStrong, color = c.muted,
                modifier = Modifier.clip(KtpjShapes.pill).clickable(role = Role.Button) {
                    sp.edit().putBoolean("hide_${kind.name}", true).apply(); hidden = true
                }.padding(vertical = 6.dp))
        }
    }
}
