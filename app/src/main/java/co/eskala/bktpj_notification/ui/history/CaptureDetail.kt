package co.eskala.bktpj_notification.ui.history

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import co.eskala.bktpj_notification.Balance
import co.eskala.bktpj_notification.Capture
import co.eskala.bktpj_notification.CaptureSource
import co.eskala.bktpj_notification.CaptureStatus
import co.eskala.bktpj_notification.ui.components.OutlinePill
import co.eskala.bktpj_notification.ui.components.RetryPill
import co.eskala.bktpj_notification.ui.components.amountColor
import co.eskala.bktpj_notification.ui.theme.KtpjDimens
import co.eskala.bktpj_notification.ui.theme.KtpjShapes
import co.eskala.bktpj_notification.ui.theme.KtpjTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Qué es el movimiento, en palabras. */
internal fun Capture.kindText(): String = when (tx.type) {
    "abono" -> "Ingreso / abono"
    "desconocido" -> "Aviso (no es un movimiento)"
    else -> "Gasto"
}

/** De dónde vino. */
internal fun Capture.sourceText(): String = when (source) {
    CaptureSource.NU -> "Notificación de Nu"
    CaptureSource.DAVIVIENDA -> "SMS de Davivienda"
    CaptureSource.MANUAL -> "Registrado a mano"
}

/** Cuenta: la del movimiento (Davivienda distingue TC / ahorros) o la del banco. */
internal fun Capture.accountText(): String =
    tx.account ?: when (source) {
        CaptureSource.NU -> "Nu Colombia"
        CaptureSource.DAVIVIENDA -> "Davivienda"
        CaptureSource.MANUAL -> "Manual"
    }

/** Estado del guardado en Spur. */
internal fun Capture.statusText(): String = when {
    status == CaptureStatus.OK -> "✓ Guardado en $destinations"
    pendingUpload -> "Pendiente de subir (sin internet): se sube sola"
    else -> "Error al guardar: ${error ?: "desconocido"}"
}

private val FULL_DATE = SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy, HH:mm:ss", Locale("es", "CO"))

/** Mapa abierto (OpenStreetMap) en el navegador: sin Google. */
internal fun osmUrl(lat: Double, lng: Double): String =
    String.format(Locale.US, "https://www.openstreetmap.org/?mlat=%.6f&mlon=%.6f#map=17/%.6f/%.6f", lat, lng, lat, lng)

/**
 * Detalle completo de un gasto: se abre al tocarlo en la lista. Muestra todo lo que se sabe del
 * movimiento, incluido el texto original de la notificación o el SMS (seleccionable y copiable).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureDetailSheet(
    cap: Capture,
    onDismiss: () -> Unit,
    isFixed: Boolean = false,
    onToggleFixed: (() -> Unit)? = null,
    retrying: Boolean = false,
    onRetry: (() -> Unit)? = null,
) {
    val c = KtpjTheme.colors
    val t = KtpjTheme.type
    val ctx = LocalContext.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.bg,
        contentColor = c.fg,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = KtpjDimens.screenPadding)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(cap.kindText().uppercase(), style = t.overline, color = c.muted)
                Text(cap.label, style = t.zoneTitle, color = c.fg, modifier = Modifier.semantics { heading() })
                cap.signedAmount?.let { Text(it, style = t.hero, color = amountColor(cap)) }
            }

            Column(
                Modifier.fillMaxWidth().background(c.card, KtpjShapes.card).padding(KtpjDimens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                DetailRow("Fecha", FULL_DATE.format(Date(cap.at)).replaceFirstChar { it.uppercase() })
                DetailRow("Cuenta", cap.accountText())
                cap.tx.last4?.takeIf { !cap.accountText().contains(it) }?.let { DetailRow("Terminada en", "*$it") }
                DetailRow("Origen", cap.sourceText())
                DetailRow("Estado", cap.statusText())
                if (cap.status == CaptureStatus.OK && Balance.counted(cap)) {
                    DetailRow("Tipo de gasto", if (isFixed) "Fijo (se recuerda por comercio)" else "Variable")
                }
            }

            cap.location?.let { loc ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("UBICACIÓN", style = t.overline, color = c.muted)
                    loc.address?.let { Text(it, style = t.body, color = c.fg) }
                    Text(
                        String.format(Locale.US, "%.5f, %.5f", loc.lat, loc.lng) +
                            (loc.accuracyM?.let { " · ±${it.toInt()} m" } ?: ""),
                        style = t.monoSmall,
                        color = c.muted,
                    )
                    OutlinePill("Ver en el mapa (OpenStreetMap)", onClick = { open(ctx, osmUrl(loc.lat, loc.lng)) })
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    if (cap.source == CaptureSource.DAVIVIENDA) "SMS ORIGINAL" else if (cap.source == CaptureSource.NU) "NOTIFICACIÓN ORIGINAL" else "TEXTO",
                    style = t.overline,
                    color = c.muted,
                )
                SelectionContainer {
                    Text(
                        cap.tx.rawText.ifBlank { cap.tx.title },
                        style = t.mono,
                        color = c.fg,
                        modifier = Modifier.fillMaxWidth().background(c.card, KtpjShapes.card).padding(KtpjDimens.cardPadding),
                    )
                }
                OutlinePill("Copiar texto", onClick = { copy(ctx, cap.tx.rawText.ifBlank { cap.tx.title }) })
            }

            Row(horizontalArrangement = Arrangement.spacedBy(KtpjDimens.cardGap)) {
                if (onToggleFixed != null && cap.status == CaptureStatus.OK && Balance.counted(cap)) {
                    OutlinePill(if (isFixed) "Quitar de fijos" else "Marcar como fijo", onClick = onToggleFixed, modifier = Modifier.weight(1f))
                }
                if (cap.status == CaptureStatus.ERROR && onRetry != null) RetryPill(onRetry, retrying, onAccentBackground = false)
            }

            (cap.tx.messageId ?: cap.id).let { Text("Id: $it", style = t.monoSmall, color = c.muted) }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    val c = KtpjTheme.colors
    val t = KtpjTheme.type
    Row {
        Text(label, style = t.caption, color = c.muted, modifier = Modifier.width(104.dp))
        Text(value, style = t.secondary, color = c.fg, modifier = Modifier.weight(1f))
    }
}

private fun open(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        .onFailure { Toast.makeText(ctx, "No hay navegador para abrir el mapa", Toast.LENGTH_SHORT).show() }
}

private fun copy(ctx: Context, text: String) {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("Movimiento", text))
    Toast.makeText(ctx, "Texto copiado", Toast.LENGTH_SHORT).show()
}
