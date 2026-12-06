package co.eskala.bktpj_notification.ui.bolsillos

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import co.eskala.bktpj_notification.Bolsillo
import co.eskala.bktpj_notification.Money
import co.eskala.bktpj_notification.NeonRepository
import co.eskala.bktpj_notification.ui.components.OutlinePill
import co.eskala.bktpj_notification.ui.components.PrimaryButton
import co.eskala.bktpj_notification.ui.components.SecondaryButton
import co.eskala.bktpj_notification.ui.theme.KtpjDimens
import co.eskala.bktpj_notification.ui.theme.KtpjShapes
import co.eskala.bktpj_notification.ui.theme.KtpjTheme
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SINCE = SimpleDateFormat("d MMM, HH:mm", Locale("es", "CO"))

/**
 * Bolsillos: el saldo de cada cuenta (o la deuda de cada tarjeta). Se pone el saldo de hoy y desde ahí
 * lo mueve cada gasto, ingreso y traslado. El cálculo está en la base: da lo mismo que en la web.
 */
@Composable
fun BolsillosScreen(onBack: () -> Unit) {
    val c = KtpjTheme.colors
    val t = KtpjTheme.type
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<Bolsillo>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(tick) {
        NeonRepository.fetchBolsillos(ctx).onSuccess { list = it; error = null }.onFailure { error = it.message }
    }
    val set = list.orEmpty().filter { it.balance != null }
    val tienes = set.filter { !it.credit }.sumOf { it.balance ?: 0.0 }
    val debes = set.filter { it.credit }.sumOf { it.balance ?: 0.0 }

    Column(Modifier.fillMaxSize().background(c.bg).safeDrawingPadding()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = KtpjDimens.screenPadding, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(KtpjDimens.blockGapSmall),
        ) {
            Text(
                "‹ Volver",
                style = t.captionStrong,
                color = c.muted,
                modifier = Modifier.clip(KtpjShapes.pill).clickable(role = Role.Button, onClick = onBack).padding(vertical = 8.dp),
            )
            Text("Bolsillos", style = t.screenTitle, color = c.fg, modifier = Modifier.semantics { heading() })
            Text(
                "Pon el saldo que ves hoy en cada cuenta (en las tarjetas, lo que debes). Desde ahí Spur lo mueve con cada gasto, ingreso y traslado.",
                style = t.secondary,
                color = c.muted,
            )
            error?.let { Text("No se pudieron leer: $it", style = t.body, color = c.accent) }
            if (list == null && error == null) Text("Cargando…", style = t.body, color = c.muted)
            if (set.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().clip(KtpjShapes.card).background(c.card).padding(KtpjDimens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Figure("Tienes", Money.format(tienes))
                    Figure("Debes", Money.format(debes))
                    Figure("Neto", (if (tienes - debes < 0) "−" else "") + Money.format(tienes - debes), strong = true)
                }
            }
            list.orEmpty().forEach { b ->
                BolsilloRow(b) { amount ->
                    scope.launch {
                        NeonRepository.setBolsilloBalance(ctx, b.id, amount)
                            .onSuccess { tick++ }
                            .onFailure { error = it.message }
                    }
                }
            }
            Text(
                "Bancolombia, BBVA y Nequi todavía no mandan sus movimientos a Spur: por ahora solo los mueven los traslados desde tus otras cuentas.",
                style = t.caption,
                color = c.muted,
            )
        }
    }
}

@Composable
private fun Figure(label: String, value: String, strong: Boolean = false) {
    val c = KtpjTheme.colors
    val t = KtpjTheme.type
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = t.secondary, color = c.muted, modifier = Modifier.weight(1f))
        Text(value, style = if (strong) t.amountList else t.secondary, color = c.fg)
    }
}

@Composable
private fun BolsilloRow(b: Bolsillo, onSave: (Double?) -> Unit) {
    val c = KtpjTheme.colors
    val t = KtpjTheme.type
    var editing by rememberSaveable(b.id) { mutableStateOf(false) }
    var text by rememberSaveable(b.id) { mutableStateOf("") }
    Column(
        Modifier.fillMaxWidth().clip(KtpjShapes.card).background(c.card).padding(KtpjDimens.cardPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(b.name, style = t.rowTitle, color = c.fg)
                Text(
                    (if (b.credit) "Tarjeta de crédito · deuda" else "Cuenta") +
                        (b.openingAt?.let { " · desde ${SINCE.format(Date(it))} · ${b.movements} mov." } ?: ""),
                    style = t.caption,
                    color = c.muted,
                )
            }
            Text(
                when {
                    b.balance == null -> "Sin saldo"
                    b.credit -> "Debes " + Money.format(b.balance)
                    b.balance < 0 -> "−" + Money.format(b.balance)
                    else -> Money.format(b.balance)
                },
                style = if (b.balance == null) t.caption else t.amountList,
                color = if (b.balance == null) c.muted else c.fg,
            )
        }
        if (!editing) {
            OutlinePill(
                if (b.balance == null) "Poner saldo de hoy" else "Corregir",
                onClick = { text = b.balance?.let { Math.round(it).toString() } ?: ""; editing = true },
            )
        } else {
            BasicTextField(
                value = text,
                onValueChange = { v -> text = v.filter { it.isDigit() }.take(13) },
                singleLine = true,
                textStyle = t.body.copy(color = c.fg),
                cursorBrush = SolidColor(c.fg),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Saldo de ${b.name}" },
                decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth().border(KtpjDimens.borderField, c.fg, KtpjShapes.row).padding(KtpjDimens.cardPadding)) {
                        if (text.isEmpty()) Text("\$0", style = t.body, color = c.muted)
                        inner()
                    }
                },
            )
            Text(
                (if (b.credit) "Lo que debes hoy" else "El saldo que ves hoy") + ". Vacío = quitarlo. Desde ahora cuentan los movimientos nuevos.",
                style = t.caption,
                color = c.muted,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(KtpjDimens.cardGap)) {
                SecondaryButton("Cancelar", onClick = { editing = false }, modifier = Modifier.weight(1f))
                PrimaryButton("Guardar", onClick = { onSave(text.toDoubleOrNull()); editing = false }, modifier = Modifier.weight(1f))
            }
        }
    }
}
