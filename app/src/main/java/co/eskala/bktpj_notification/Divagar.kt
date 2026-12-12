package co.eskala.bktpj_notification

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Reglas del rato para divagar: lapsos de 5 min, máximo 3, y cada uno más se pide con un toque. */
object DivagarPlan {
    const val LAP_MIN = 5
    const val MAX_LAPS = 3
    /** Si ignoras la pantalla de "Ya", vuelve a salir cada minuto (hasta 10 veces). */
    const val NAG_MS = 60_000L
    const val MAX_NAGS = 10

    fun canExtend(lap: Int) = lap < MAX_LAPS
    fun extendLabel(lap: Int) = "Otro lapso (${lap + 1}/$MAX_LAPS)"

    fun endTitle(lap: Int) = when {
        lap >= MAX_LAPS -> "Ya. Fueron ${lap * LAP_MIN} min, ese era el último."
        lap == 1 -> "Ya. Pasaron tus $LAP_MIN min."
        else -> "Ya. Llevas ${lap * LAP_MIN} min."
    }

    /** Apps para elegir (solo se muestran las instaladas). */
    val APPS = listOf(
        "YouTube" to "com.google.android.youtube",
        "Instagram" to "com.instagram.android",
        "TikTok" to "com.zhiliaoapp.musically",
        "TikTok" to "com.ss.android.ugc.trill",
        "Facebook" to "com.facebook.katana",
        "X" to "com.twitter.android",
        "Reddit" to "com.reddit.frontpage",
        "WhatsApp" to "com.whatsapp",
        "Netflix" to "com.netflix.mediaclient",
        "Spotify" to "com.spotify.music",
    )
}

/** lap = lapso en curso (1..3); expired = ya sonó y falta decidir; nags = veces que volvió a salir. */
data class DivagarState(val lap: Int, val endsAt: Long, val app: String?, val expired: Boolean = false, val nags: Int = 0) {
    fun remaining(now: Long = System.currentTimeMillis()) = (endsAt - now).coerceAtLeast(0L)
}

/**
 * Rato para divagar (redes, videos) con límite: no está escondido ni prohibido (la distracción con permiso y
 * con fin funciona mejor que la prohibida), pero al acabarse sale encima de la app que tengas abierta.
 * Para salir encima de otras apps Android pide "Mostrar sobre otras apps"; sin ese permiso, avisa con notificación.
 */
object Divagar {
    private const val PREFS = "spur_divagar"
    private const val CH_RUN = "spur_divagar_run"
    private const val CH_END = "spur_divagar_fin"
    private const val NOTIF = 9801
    const val ACTION_END = "co.eskala.bktpj_notification.DIVAGAR_END"
    const val ACTION_MORE = "co.eskala.bktpj_notification.DIVAGAR_MORE"
    const val ACTION_STOP = "co.eskala.bktpj_notification.DIVAGAR_STOP"

    private val _state = MutableStateFlow<DivagarState?>(null)
    val state: StateFlow<DivagarState?> = _state.asStateFlow()

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context): DivagarState? {
        val p = sp(ctx)
        val s = if (!p.contains("lap")) null else DivagarState(
            p.getInt("lap", 1), p.getLong("endsAt", 0L), p.getString("app", null), p.getBoolean("expired", false), p.getInt("nags", 0),
        )
        _state.value = s
        return s
    }

    private fun save(ctx: Context, s: DivagarState?) {
        _state.value = s
        sp(ctx).edit().clear().apply {
            if (s != null) putInt("lap", s.lap).putLong("endsAt", s.endsAt).putString("app", s.app)
                .putBoolean("expired", s.expired).putInt("nags", s.nags)
        }.apply()
    }

    fun canOverlay(ctx: Context) = Settings.canDrawOverlays(ctx)

    fun overlaySettings(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Apps de [DivagarPlan.APPS] instaladas (nombre, paquete). */
    fun installed(ctx: Context): List<Pair<String, String>> =
        DivagarPlan.APPS.filter { ctx.packageManager.getLaunchIntentForPackage(it.second) != null }.distinctBy { it.first }

    fun start(ctx: Context, app: String?) {
        val s = DivagarState(1, System.currentTimeMillis() + DivagarPlan.LAP_MIN * 60_000L, app)
        save(ctx, s)
        arm(ctx, s.endsAt)
        postRunning(ctx, s)
        open(ctx, app)
    }

    /** "Otro lapso": solo si quedan; vuelve a la app que estaba. */
    fun extend(ctx: Context) {
        val s = load(ctx) ?: return
        if (!DivagarPlan.canExtend(s.lap)) return
        val next = DivagarState(s.lap + 1, System.currentTimeMillis() + DivagarPlan.LAP_MIN * 60_000L, s.app)
        save(ctx, next)
        arm(ctx, next.endsAt)
        postRunning(ctx, next)
        open(ctx, next.app)
    }

    /** Volver (o cortar antes): se acaba el rato. */
    fun stop(ctx: Context) {
        ctx.getSystemService(AlarmManager::class.java).cancel(pi(ctx, ACTION_END))
        NotificationManagerCompat.from(ctx).cancel(NOTIF)
        save(ctx, null)
    }

    /** Se acabó el lapso (o vuelve a insistir porque no decidiste). */
    fun fire(ctx: Context) {
        val s = load(ctx) ?: return
        if (s.endsAt > System.currentTimeMillis() + 1_000) return
        val now = s.copy(expired = true, nags = if (s.expired) s.nags + 1 else 0)
        save(ctx, now)
        if (now.nags < DivagarPlan.MAX_NAGS) arm(ctx, System.currentTimeMillis() + DivagarPlan.NAG_MS)
        postEnd(ctx, now)
        // Con "Mostrar sobre otras apps" Android deja abrir la pantalla de "Ya" encima de lo que estés viendo.
        runCatching {
            ctx.startActivity(Intent(ctx, DivagarActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
    }

    fun rearm(ctx: Context) {
        val s = load(ctx) ?: return
        if (s.expired || s.endsAt <= System.currentTimeMillis()) fire(ctx) else { arm(ctx, s.endsAt); postRunning(ctx, s) }
    }

    private fun open(ctx: Context, app: String?) {
        app ?: return
        ctx.packageManager.getLaunchIntentForPackage(app)?.let { runCatching { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    private fun arm(ctx: Context, at: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val p = pi(ctx, ACTION_END)
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
    }

    private fun postRunning(ctx: Context, s: DivagarState) {
        ensureChannels(ctx)
        post(ctx, NotificationCompat.Builder(ctx, CH_RUN)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("😮‍💨 Divagando · lapso ${s.lap}/${DivagarPlan.MAX_LAPS}")
            .setContentText("Disfrútalo. Te aviso cuando se acabe.")
            .setWhen(s.endsAt).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            .setOngoing(true).setSilent(true)
            .addAction(0, "Volver ya", screen(ctx))
            .build())
    }

    private fun postEnd(ctx: Context, s: DivagarState) {
        ensureChannels(ctx)
        val b = NotificationCompat.Builder(ctx, CH_END)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFF137A3A.toInt())
            .setContentTitle(DivagarPlan.endTitle(s.lap))
            .setContentText("Toca para volver. Lo siguiente es cortito.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(screen(ctx))
            .setOngoing(true)
            .setOnlyAlertOnce(s.nags > 0 && s.nags % 3 != 0)   // insiste con sonido cada 3 minutos
            .addAction(0, "▶ Volver", screen(ctx))
        if (DivagarPlan.canExtend(s.lap)) b.addAction(0, DivagarPlan.extendLabel(s.lap), pi(ctx, ACTION_MORE))
        post(ctx, b.build())
    }

    private fun screen(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 9802, Intent(ctx, DivagarActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_RUN, "Divagar en curso", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_END, "Divagar: se acabó el tiempo", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
    }

    private fun pi(ctx: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, action.hashCode(), Intent(ctx, DivagarReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun post(ctx: Context, n: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        NotificationManagerCompat.from(ctx).notify(NOTIF, n)
    }
}

class DivagarReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        when (intent.action) {
            Divagar.ACTION_END -> Divagar.fire(ctx)
            Divagar.ACTION_MORE -> Divagar.extend(ctx)
            Divagar.ACTION_STOP -> Divagar.stop(ctx)
        }
    }
}
