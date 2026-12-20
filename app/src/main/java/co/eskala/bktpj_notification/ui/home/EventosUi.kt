package co.eskala.bktpj_notification.ui.home

import android.widget.Toast
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import co.eskala.bktpj_notification.EventPlan
import co.eskala.bktpj_notification.HabitDates
import co.eskala.bktpj_notification.Progress
import co.eskala.bktpj_notification.SpurTask
import co.eskala.bktpj_notification.SpurTasks
import co.eskala.bktpj_notification.TaskProject
import co.eskala.bktpj_notification.ui.components.OutlinePill
import co.eskala.bktpj_notification.ui.components.TaskDatePicker
import co.eskala.bktpj_notification.ui.theme.KtpjShapes
import co.eskala.bktpj_notification.ui.theme.KtpjTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

/*
 * Inicio → Eventos (docs/MODELO.md): "📝 ¿Qué hiciste?" anota algo que YA PASÓ con la hora de ahora;
 * "¿Pasó?" para los que ya llegaron; y los próximos con su cuenta atrás. "+ Evento" abre el detalle.
 */
@Composable
fun EventosCard(onOpen: (SpurTask?) -> Unit) {
    val ctx = LocalContext.current
    val c = KtpjTheme.colors
    val t = KtpjTheme.type
    val scope = rememberCoroutineScope()
    val events by SpurTasks.events.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(30_000) } }
    var log by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    fun anotar() {
        val title = log.trim()
        if (title.isEmpty() || saving) return
        saving = true
        // Primero el premio (inmediato) y luego la base: así el progreso no cuenta dos veces.
        val msg = Progress.onTaskDone(ctx)
        scope.launch {
            val r = SpurTasks.createEvent(ctx, title, null, System.currentTimeMillis(), null, happened = true)
            saving = false
            if (r.isSuccess) { log = ""; Toast.makeText(ctx, "📝 Anotado. $msg", Toast.LENGTH_SHORT).show() }
            else Toast.makeText(ctx, "No se pudo anotar (¿sin red?): ${r.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicTextField(
                value = log,
                onValueChange = { log = it.take(120) },
                singleLine = true,
                textStyle = t.body.copy(color = c.fg),
                cursorBrush = SolidColor(c.fg),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { anotar() }),
                modifier = Modifier.weight(1f).semantics { contentDescription = "Qué hiciste" },
                decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth().border(1.dp, c.muted, KtpjShapes.row).padding(horizontal = 14.dp, vertical = 12.dp)) {
                        if (log.isEmpty()) Text("📝 ¿Qué hiciste? Ej. Compras de Navidad", style = t.body, color = c.muted, maxLines = 1)
                        inner()
                    }
                },
            )
            if (log.isNotBlank()) OutlinePill(if (saving) "…" else "Anotar", onClick = ::anotar, enabled = !saving)
        }

        events.filter { EventPlan.needsConfirm(it, now) }.forEach { e ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("📅 ¿Pasó «${e.title}»?", style = t.secondary, color = c.fg, modifier = Modifier.weight(1f).clickable { onOpen(e) })
                Text("✓ Sí", style = t.captionStrong, color = c.accentText,
                    modifier = Modifier.clip(KtpjShapes.pill).clickable(role = Role.Button) { scope.launch { SpurTasks.confirmEvent(ctx, e.id) } }.padding(8.dp))
                Text("Cambiar", style = t.captionStrong, color = c.muted,
                    modifier = Modifier.clip(KtpjShapes.pill).clickable(role = Role.Button) { onOpen(e) }.padding(8.dp))
            }
        }

        val tasks by SpurTasks.tasks.collectAsState()
        EventPlan.upcoming(events, now).take(3).forEach { e ->
            val before = EventPlan.split(tasks, e).first.size
            Column(Modifier.fillMaxWidth().clip(KtpjShapes.row).clickable(role = Role.Button) { onOpen(e) }.padding(vertical = 4.dp)) {
                Text("📅 ${e.title} · ${EventPlan.countdown(e.at!!, now)}", style = t.rowTitle, color = c.fg)
                Text(EventPlan.whenLabel(e.at) + if (before > 0) " · $before por hacer antes" else "", style = t.caption, color = c.muted)
            }
        }
        OutlinePill("+ Evento", onClick = { onOpen(null) }, modifier = Modifier.fillMaxWidth())
    }
}

/** Crear un evento (ya pasó / va a pasar) o ver uno: cambiar hora, "✓ Pasó" y sus tareas de antes y después. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventDialog(event: SpurTask?, projects: List<TaskProject>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val t = KtpjTheme.type
    val c = KtpjTheme.colors
    val scope = rememberCoroutineScope()
    val now = remember { System.currentTimeMillis() }
    val start = remember { Calendar.getInstance().apply { timeInMillis = event?.at ?: (now + 60 * 60_000L) } }
    var title by remember { mutableStateOf(event?.title.orEmpty()) }
    var note by remember { mutableStateOf(event?.description.orEmpty()) }
    var happened by remember { mutableStateOf(false) }
    var day by remember { mutableStateOf(HabitDates.iso(start)) }
    var hour by remember { mutableStateOf(start.get(Calendar.HOUR_OF_DAY)) }
    var minute by remember { mutableStateOf(start.get(Calendar.MINUTE) / 5 * 5) }
    var project by remember { mutableStateOf(event?.project?.id) }
    var pickDay by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var pickProject by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var newTask by remember { mutableStateOf("") }
    val tasks by SpurTasks.tasks.collectAsState()
    val at = EventPlan.at(day, hour, minute)
    val hhmm = "%d:%02d %s".format(if (hour % 12 == 0) 12 else hour % 12, minute, if (hour < 12) "a. m." else "p. m.")

    fun run(block: suspend () -> Result<*>, ok: String, close: Boolean = true) {
        if (busy) return
        busy = true
        scope.launch {
            val r = block()
            busy = false
            Toast.makeText(ctx, if (r.isSuccess) ok else "No se pudo (¿sin red?): ${r.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
            if (r.isSuccess && close) onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (event == null) "📅 Evento" else "📅 ${event.title}") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (event == null) {
                    co.eskala.bktpj_notification.ui.components.ModeloTip(co.eskala.bktpj_notification.Tutorial.Kind.EVENTO)
                    OutlinedTextField(title, { title = it.take(120) }, singleLine = true, placeholder = { Text("Ej. Cita pasaporte") })
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = !happened, onClick = { happened = false }, label = { Text("Va a pasar") })
                        FilterChip(selected = happened, onClick = {
                            happened = true
                            val n = Calendar.getInstance()
                            day = HabitDates.iso(n); hour = n.get(Calendar.HOUR_OF_DAY); minute = n.get(Calendar.MINUTE)
                        }, label = { Text("Ya pasó") })
                    }
                } else {
                    Text(EventPlan.whenLabel(event.at ?: at) + " · " + EventPlan.countdown(event.at ?: at, System.currentTimeMillis()),
                        style = t.secondary, color = c.fg)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinePill("📆 $day", onClick = { pickDay = true })
                    OutlinePill("🕐 $hhmm", onClick = { pickTime = true })
                }
                if (event == null) {
                    OutlinedTextField(note, { note = it.take(300) }, placeholder = { Text("Dónde / notas (opcional)") })
                    Box {
                        OutlinePill("📦 " + (projects.firstOrNull { it.id == project }?.title ?: "Sin épica"), onClick = { pickProject = true })
                        DropdownMenu(expanded = pickProject, onDismissRequest = { pickProject = false }) {
                            DropdownMenuItem(text = { Text("Sin épica") }, onClick = { project = null; pickProject = false })
                            projects.forEach { p -> DropdownMenuItem(text = { Text(p.title) }, onClick = { project = p.id; pickProject = false }) }
                        }
                    }
                } else {
                    if (!event.description.isNullOrBlank()) Text(event.description, style = t.secondary, color = c.muted)
                    if (at != event.at) TextButton(onClick = { run({ SpurTasks.moveEvent(ctx, event.id, at) }, "📅 Hora cambiada") }) { Text("Guardar la nueva hora") }
                    val (before, after) = EventPlan.split(tasks, event)
                    Text("ANTES (preparar)", style = t.captionStrong, color = c.muted)
                    if (before.isEmpty()) Text("—", style = t.caption, color = c.muted)
                    before.forEach { Text("✅ ${it.title}" + (it.due?.let { d -> " · $d" } ?: ""), style = t.secondary, color = c.fg) }
                    Text("DESPUÉS (seguimiento)", style = t.captionStrong, color = c.muted)
                    if (after.isEmpty()) Text("—", style = t.caption, color = c.muted)
                    after.forEach { Text("✅ ${it.title}" + (it.due?.let { d -> " · $d" } ?: ""), style = t.secondary, color = c.fg) }
                    OutlinedTextField(newTask, { newTask = it.take(120) }, singleLine = true, placeholder = { Text("Nueva tarea para este evento") })
                    if (newTask.isNotBlank()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinePill("＋ Antes", onClick = { val x = newTask; newTask = ""; run({ SpurTasks.addEventTask(ctx, event, x.trim(), after = false) }, "＋ Tarea de antes", close = false) })
                        OutlinePill("＋ Después", onClick = { val x = newTask; newTask = ""; run({ SpurTasks.addEventTask(ctx, event, x.trim(), after = true) }, "＋ Tarea de después", close = false) })
                    }
                }
            }
        },
        confirmButton = {
            when {
                event == null -> TextButton(enabled = title.isNotBlank() && !busy, onClick = {
                    if (happened) Progress.onTaskDone(ctx)
                    run({ SpurTasks.createEvent(ctx, title.trim(), note.trim().ifBlank { null }, at, project, happened) },
                        if (happened) "📝 Anotado: suma a tu progreso" else "📅 Evento guardado: te aviso 1 h antes")
                }) { Text("Guardar") }
                EventPlan.needsConfirm(event, System.currentTimeMillis()) ->
                    TextButton(enabled = !busy, onClick = { run({ SpurTasks.confirmEvent(ctx, event.id) }, "✓ Pasó: queda anotado") }) { Text("✓ Pasó") }
                else -> TextButton(onClick = onDismiss) { Text("Listo") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (event == null) "Cancelar" else "Cerrar") } },
    )

    if (pickDay) TaskDatePicker(initial = day, onPick = { d -> pickDay = false; if (d != null) day = d }, onDismiss = { pickDay = false })
    if (pickTime) {
        val st = rememberTimePickerState(initialHour = hour, initialMinute = minute, is24Hour = false)
        AlertDialog(
            onDismissRequest = { pickTime = false },
            text = { TimePicker(state = st) },
            confirmButton = { TextButton(onClick = { hour = st.hour; minute = st.minute; pickTime = false }) { Text("Listo") } },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text("Cancelar") } },
        )
    }
}
