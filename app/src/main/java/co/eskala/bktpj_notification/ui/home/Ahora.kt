package co.eskala.bktpj_notification.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import co.eskala.bktpj_notification.HabitDates
import co.eskala.bktpj_notification.Money
import co.eskala.bktpj_notification.PagoTarea
import co.eskala.bktpj_notification.ProgressStats
import co.eskala.bktpj_notification.SpurTask
import co.eskala.bktpj_notification.ui.components.OutlinePill
import co.eskala.bktpj_notification.ui.components.PrimaryButton
import co.eskala.bktpj_notification.ui.components.dueLabel
import co.eskala.bktpj_notification.ui.components.isOverdue
import co.eskala.bktpj_notification.ui.theme.KtpjDimens
import co.eskala.bktpj_notification.ui.theme.KtpjShapes
import co.eskala.bktpj_notification.ui.theme.KtpjTheme
import java.util.Calendar

/**
 * "Ahora": una sola cosa. Ver 55 tareas paraliza; ver una, no. Empezar abre el pomodoro,
 * "Otra" propone la siguiente sin juzgar. La lista completa sigue en la pestaña Tareas.
 */
@Composable
fun NowCard(
    task: SpurTask?,
    position: Int,
    total: Int,
    onStart: () -> Unit,
    onDone: () -> Unit,
    onOther: () -> Unit,
    busy: Boolean,
    onStep: () -> Unit = {},
) {
    val c = KtpjTheme.colors
    val t = KtpjTheme.type
    Column(
        Modifier.fillMaxWidth().background(c.accentSoft, KtpjShapes.card).padding(KtpjDimens.cardPadding),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("AHORA", style = t.overline, color = c.accentText, modifier = Modifier.weight(1f))
            if (task != null && total > 1) Text("$position de $total", style = t.caption, color = c.accentText)
        }
        if (task == null) {
            Text("Nada pendiente. Disfruta el espacio 🌿", style = t.zoneTitle, color = c.fg)
            return@Column
        }
        // Con pasos: lo grande es el siguiente paso; la tarea queda como contexto.
        val step = co.eskala.bktpj_notification.Pasos.next(task.description)
        if (step != null) {
            Text(co.eskala.bktpj_notification.Pasos.shown(step.text), style = t.zoneTitle, color = c.fg)
            Text("${task.title} · paso ${co.eskala.bktpj_notification.Pasos.progress(task.description)}", style = t.secondary, color = c.muted)
        } else {
            Text(task.title, style = t.zoneTitle, color = c.fg)
        }
        val meta = listOfNotNull(
            task.key,
            if (task.priority) "★" else null,
            task.due?.let { d -> if (isOverdue(d)) "de antes" else dueLabel(d) },
            if (task.started) "en curso" else null,
        ).joinToString(" · ")
        if (meta.isNotEmpty()) Text(meta, style = t.caption, color = c.muted)
        PrimaryButton(if (task.started) "▶ Seguir" else "▶ Empezar", onClick = onStart, enabled = !busy)
        Row(horizontalArrangement = Arrangement.spacedBy(KtpjDimens.cardGap)) {
            if (step != null) OutlinePill("✓ Paso hecho", onClick = onStep, enabled = !busy, modifier = Modifier.weight(1f))
            else OutlinePill("✓ Hecha", onClick = onDone, enabled = !busy, modifier = Modifier.weight(1f))
            OutlinePill("Otra", onClick = onOther, enabled = !busy && total > 1, modifier = Modifier.weight(1f))
        }
    }
}

/** Progreso acumulado: solo sube. Cuadrícula de 12 semanas (cada cuadro un día) que se va llenando. */
@Composable
fun ProgressCard(stats: ProgressStats) {
    val c = KtpjTheme.colors
    val t = KtpjTheme.type
    val total = stats.totalTasks
    val next = stats.nextMilestone()
    Column(
        Modifier.fillMaxWidth().background(c.card, KtpjShapes.card).padding(KtpjDimens.cardPadding),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("TU PROGRESO", style = t.overline, color = c.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Figure("$total", "tareas hechas")
            Figure("${stats.totalHabits}", "hábitos")
            Figure("${stats.activeDays}", "días con algo")
        }
        Text(
            "Esta semana: ${stats.weekDays()} de 7 días · ${next - total} para la #$next",
            style = t.caption, color = c.muted,
        )
        Grid(stats)
    }
}

@Composable
private fun Figure(value: String, label: String) {
    Column {
        Text(value, style = KtpjTheme.type.tileCount, color = KtpjTheme.colors.fg)
        Text(label, style = KtpjTheme.type.caption, color = KtpjTheme.colors.muted)
    }
}

/** 12 columnas (semanas, de lunes a domingo) × 7 filas. Más intenso = más cosas hechas ese día. */
@Composable
private fun Grid(stats: ProgressStats) {
    val c = KtpjTheme.colors
    val today = HabitDates.today()
    val cal = Calendar.getInstance()
    val back = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7
    val start = HabitDates.plusDays(today, -(back + 7 * 11))
    val label = "Cuadrícula de las últimas 12 semanas: ${stats.activeDays} días con algo hecho"
    Row(Modifier.semantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (w in 0 until 12) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for (d in 0 until 7) {
                    val day = HabitDates.plusDays(start, w * 7 + d)
                    val n = stats.days[day]?.total ?: 0
                    val future = day > today
                    val color = when {
                        future -> c.bg.copy(alpha = 0f)
                        n == 0 -> c.border.copy(alpha = 0.5f)
                        n == 1 -> c.green.copy(alpha = 0.45f)
                        n <= 3 -> c.green.copy(alpha = 0.75f)
                        else -> c.green
                    }
                    Box(
                        Modifier.size(14.dp).background(color, RoundedCornerShape(3.dp))
                            .then(if (day == today) Modifier.border(1.5.dp, c.fg, RoundedCornerShape(3.dp)) else Modifier)
                    )
                }
            }
        }
    }
}

/** "Pagaste Claro hogar · $129.633 · 7 dic — ¿cumple «Revisar factura claro»?" */
@Composable
fun PagoSuggestionCard(s: PagoTarea.Suggestion, onYes: () -> Unit, onNo: () -> Unit) {
    val c = KtpjTheme.colors
    val t = KtpjTheme.type
    Column(
        Modifier.fillMaxWidth().border(1.5.dp, c.border, KtpjShapes.card).padding(KtpjDimens.cardPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("PAGO QUE PARECE CUMPLIR UNA TAREA", style = t.overline, color = c.muted)
        Text("Pagaste ${s.payment.label} · ${Money.format(s.payment.amount)} · ${HabitDates.short(s.payment.day)}", style = t.secondary, color = c.fg)
        Text("¿Cumple «${s.task.title}»?", style = t.rowTitle, color = c.fg)
        Row(horizontalArrangement = Arrangement.spacedBy(KtpjDimens.cardGap)) {
            OutlinePill("✓ Sí, hecha", onClick = onYes, modifier = Modifier.weight(1f))
            OutlinePill("No", onClick = onNo, modifier = Modifier.weight(1f))
        }
    }
}
