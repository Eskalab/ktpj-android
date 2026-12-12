package co.eskala.bktpj_notification.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import co.eskala.bktpj_notification.Divagar
import co.eskala.bktpj_notification.DivagarPlan
import co.eskala.bktpj_notification.Pomodoro
import co.eskala.bktpj_notification.ui.components.OutlinePill
import co.eskala.bktpj_notification.ui.theme.KtpjShapes
import co.eskala.bktpj_notification.ui.theme.KtpjTheme
import kotlinx.coroutines.delay

/** Inicio: "😮‍💨 Divagar 5 min" a la vista, o el rato en curso con lo que queda. */
@Composable
fun DivagarCard(onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val c = KtpjTheme.colors
    val t = KtpjTheme.type
    val s by Divagar.state.collectAsState()
    LaunchedEffect(Unit) { Divagar.load(ctx) }
    val cur = s
    if (cur == null) {
        OutlinePill("😮‍💨 Divagar ${DivagarPlan.LAP_MIN} min (sin culpa)", onClick = onOpen, modifier = Modifier.fillMaxWidth())
        return
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(cur) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
    Row(
        Modifier.fillMaxWidth().clip(KtpjShapes.row).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "😮‍💨 Divagando · lapso ${cur.lap}/${DivagarPlan.MAX_LAPS} · " +
                if (cur.expired) "se acabó" else "quedan ${Pomodoro.format(cur.remaining(now))}",
            style = t.secondary, color = c.fg, modifier = Modifier.weight(1f),
        )
        Text("Volver ya", style = t.captionStrong, color = c.accentText,
            modifier = Modifier.clip(KtpjShapes.pill).clickable(role = Role.Button) { Divagar.stop(ctx) }.padding(8.dp))
    }
}

/** Elegir en qué divagar. La primera vez explica el permiso para salir encima de las otras apps. */
@Composable
fun DivagarDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val t = KtpjTheme.type
    val c = KtpjTheme.colors
    val apps = remember { Divagar.installed(ctx) }
    var overlay by remember { mutableStateOf(Divagar.canOverlay(ctx)) }
    fun go(pkg: String?) { Divagar.start(ctx, pkg); onDismiss() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("😮‍💨 ${DivagarPlan.LAP_MIN} min para divagar") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Sin culpa: es un descanso. Al terminar te aviso; puedes pedir otro lapso hasta ${DivagarPlan.MAX_LAPS} " +
                        "(${DivagarPlan.LAP_MIN * DivagarPlan.MAX_LAPS} min) y luego vuelves.",
                    style = t.secondary, color = c.muted,
                )
                if (!overlay) {
                    Text(
                        "Para que el aviso salga encima de YouTube o Instagram, activa «Mostrar sobre otras apps» para Spur. " +
                            "Sin eso solo llega una notificación.",
                        style = t.secondary, color = c.fg,
                    )
                    TextButton(onClick = { ctx.startActivity(Divagar.overlaySettings(ctx)); overlay = true }) { Text("Dar permiso") }
                }
                apps.forEach { (name, pkg) ->
                    Text("▶ $name", style = t.rowTitle, color = c.fg,
                        modifier = Modifier.fillMaxWidth().clip(KtpjShapes.row).clickable(role = Role.Button) { go(pkg) }.padding(vertical = 10.dp))
                }
                Text("▶ Solo divagar (sin abrir nada)", style = t.rowTitle, color = c.fg,
                    modifier = Modifier.fillMaxWidth().clip(KtpjShapes.row).clickable(role = Role.Button) { go(null) }.padding(vertical = 10.dp))
            }
        },
        confirmButton = { },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Mejor no") } },
    )
}
