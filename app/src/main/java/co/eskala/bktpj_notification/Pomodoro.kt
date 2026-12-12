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
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PomoMode(val label: String) {
    FOCUS("Enfoque"),
    SHORT("Descanso"),
    LONG("Descanso largo");

    /** Minutos según Ajustes. */
    val minutes: Int get() = Pomodoro.config.value.minutes(this)
    val fullMs: Long get() = minutes * 60_000L
}

/** Duraciones del pomodoro (Ajustes). [longEvery] = cada cuántos enfoques toca descanso largo. */
data class PomoConfig(val focus: Int = 25, val short: Int = 5, val long: Int = 15, val longEvery: Int = 4) {
    fun minutes(m: PomoMode) = when (m) { PomoMode.FOCUS -> focus; PomoMode.SHORT -> short; PomoMode.LONG -> long }
}

/**
 * Pomodoro de una tarea. Mientras corre se guarda la hora de fin ([endsAt]); en pausa, lo que queda
 * ([remainingMs]). [round] = pomodoros de enfoque terminados (cada 4 toca descanso largo).
 */
data class PomoState(
    val taskId: String,
    val taskTitle: String,
    val taskKey: String?,
    val mode: PomoMode,
    val endsAt: Long?,
    val remainingMs: Long,
    val round: Int,
    val estimate: Int? = null,   // pomodoros estimados de la tarea
    val habit: Boolean = false,  // es de un hábito: al terminar se marca el día, no se completa
    val stepSince: Long = 0L,    // desde cuándo va el paso actual (su tiempo corre dentro del pomodoro)
    val stepEndsAt: Long = 0L,   // cuándo se acaba el tiempo del paso (suena un aviso corto); 0 = sin aviso
    val stepText: String = "",
) {
    /** Sin tarea: se terminó la anterior y el enfoque sigue corriendo hasta elegir otra. */
    val idle: Boolean get() = taskId.isEmpty()
    val running: Boolean get() = endsAt != null
    fun remaining(now: Long = System.currentTimeMillis()): Long =
        endsAt?.let { (it - now).coerceAtLeast(0) } ?: remainingMs
}

/**
 * Temporizador pomodoro ligado a "▶ Empezar". Sobrevive a cerrar la app: el estado vive en
 * SharedPreferences, una alarma exacta avisa al terminar y una notificación fija muestra la cuenta atrás.
 */
object Pomodoro {
    const val EXTRA_OPEN = "open_pomodoro"
    const val ACTION_END = "co.eskala.bktpj_notification.POMO_END"
    const val ACTION_PAUSE = "co.eskala.bktpj_notification.POMO_PAUSE"
    const val ACTION_RESUME = "co.eskala.bktpj_notification.POMO_RESUME"

    private const val PREFS = "spur_pomodoro"
    private const val CH_RUN = "spur_pomodoro_run"
    private const val CH_END = "spur_pomodoro_end"
    private const val NOTIF_RUN = 9401
    private const val NOTIF_END = 9402
    private const val NOTIF_STEP = 9403
    private const val CH_STEP = "spur_paso"
    const val ACTION_STEP_END = "co.eskala.bktpj_notification.POMO_STEP_END"
    private const val COLOR = 0xFFCF3F0A.toInt()

    private const val COUNTS = "spur_pomodoro_counts"

    private val _config = MutableStateFlow(PomoConfig())
    val config: StateFlow<PomoConfig> = _config.asStateFlow()

    /** Pomodoros de enfoque terminados por tarea (solo en el celular). */
    private val _counts = MutableStateFlow<Map<String, Int>>(emptyMap())
    val counts: StateFlow<Map<String, Int>> = _counts.asStateFlow()

    private val _state = MutableStateFlow<PomoState?>(null)
    val state: StateFlow<PomoState?> = _state.asStateFlow()
    @Volatile private var loaded = false

    /** Pedido de abrir la pantalla (notificación tocada). */
    val openRequest = MutableStateFlow(false)

    fun load(ctx: Context): PomoState? {
        if (!loaded) {
            val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            _config.value = PomoConfig(
                focus = p.getInt("cfg_focus", 25), short = p.getInt("cfg_short", 5),
                long = p.getInt("cfg_long", 15), longEvery = p.getInt("cfg_every", 4),
            )
            _counts.value = ctx.getSharedPreferences(COUNTS, Context.MODE_PRIVATE).all
                .mapNotNull { (k, v) -> (v as? Int)?.let { k to it } }.toMap()
            _state.value = p.getString("taskId", null)?.let { id ->
                PomoState(
                    taskId = id,
                    taskTitle = p.getString("title", "").orEmpty(),
                    taskKey = p.getString("key", null),
                    mode = runCatching { PomoMode.valueOf(p.getString("mode", "FOCUS")!!) }.getOrDefault(PomoMode.FOCUS),
                    endsAt = p.getLong("endsAt", 0L).takeIf { it > 0 },
                    remainingMs = p.getLong("remaining", PomoMode.FOCUS.fullMs),
                    round = p.getInt("round", 0),
                    estimate = p.getInt("estimate", 0).takeIf { it > 0 },
                    habit = p.getBoolean("habit", false),
                    stepSince = p.getLong("stepSince", 0L),
                    stepEndsAt = p.getLong("stepEndsAt", 0L),
                    stepText = p.getString("stepText", "").orEmpty(),
                )
            }
            loaded = true
        }
        return _state.value
    }

    /** "▶ Empezar": abre el pomodoro de la tarea y arranca el enfoque. Si ya era de esa tarea, sigue donde iba. */
    fun begin(ctx: Context, task: SpurTask) {
        begin(ctx, task.id, task.title, task.key, task.pomos, habit = false)
        // El paso que sigue arranca su propio tiempo (si no venía corriendo ya para esta tarea).
        val s = _state.value ?: return
        if (s.taskId == task.id && s.stepEndsAt == 0L) startStep(ctx, task.id, Pasos.next(task.description))
    }

    /** Arranca el tiempo del paso [paso] (o lo quita si no hay paso). Al acabarse suena un aviso corto. */
    fun startStep(ctx: Context, taskId: String, paso: Paso?) {
        val s = load(ctx) ?: return
        if (s.taskId != taskId) return
        val now = System.currentTimeMillis()
        // Las esperas tienen su propio temporizador (Esperas): aquí no suena el aviso corto.
        val min = paso?.takeIf { !Pasos.isWait(it.text) }?.let { Pasos.minutes(it.text) }
        set(ctx, s.copy(stepSince = now, stepEndsAt = min?.let { now + it * 60_000L } ?: 0L, stepText = paso?.text.orEmpty()))
    }

    /** Se cambió el texto o el tiempo del paso actual: su tiempo sigue contando desde que empezó. */
    fun renameStep(ctx: Context, taskId: String, paso: Paso) {
        val s = load(ctx) ?: return
        if (s.taskId != taskId) return
        val since = if (s.stepSince > 0) s.stepSince else System.currentTimeMillis()
        val end = Pasos.minutes(paso.text)?.let { since + it * 60_000L }?.takeIf { it > System.currentTimeMillis() } ?: 0L
        set(ctx, s.copy(stepSince = since, stepEndsAt = end, stepText = paso.text))
    }

    /** Suena la alarma del paso: un pitido corto y una vibración breve, nada más. */
    fun stepAlarm(ctx: Context) {
        val s = load(ctx) ?: return
        if (s.stepEndsAt <= 0L || s.stepEndsAt > System.currentTimeMillis() + 1_000) return
        set(ctx, s.copy(stepEndsAt = 0L))
        runCatching {
            val tone = android.media.ToneGenerator(android.media.AudioManager.STREAM_ALARM, 70)
            tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 700)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ tone.release() }, 1_200)
        }
        runCatching {
            ctx.getSystemService(android.os.Vibrator::class.java)
                ?.vibrate(android.os.VibrationEffect.createWaveform(longArrayOf(0, 200, 150, 200), -1))
        }
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_STEP, "Tiempo del paso", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null) })
        post(ctx, NOTIF_STEP, NotificationCompat.Builder(ctx, CH_STEP)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(COLOR)
            .setContentTitle("⏱ Se acabó el tiempo del paso")
            .setContentText("${s.stepText.ifEmpty { s.taskTitle }}: ¿lo terminaste o creas otro?")
            .setContentIntent(openScreen(ctx))
            .setSilent(true)
            .setAutoCancel(true)
            .build())
    }

    /** Pomodoro de un hábito (ej. "Leer · 10 páginas"). */
    fun begin(ctx: Context, h: Habit) = begin(ctx, h.id, h.title + (h.goalLabel?.let { " · $it" } ?: ""), h.key, null, habit = true)

    /**
     * El reloj es UNO para todas las tareas: 25 min de enfoque y 5 de descanso aunque cambies de tarea.
     * Si ya hay un pomodoro (corriendo o en pausa), cambiar de tarea no lo reinicia: solo cambia de qué es.
     */
    private fun begin(ctx: Context, id: String, title: String, key: String?, estimate: Int?, habit: Boolean) {
        load(ctx)
        val cur = _state.value
        if (cur != null && cur.taskId == id) {
            if (cur.estimate != estimate) set(ctx, cur.copy(estimate = estimate))
            if (!cur.running) start(ctx)
            return
        }
        val now = System.currentTimeMillis()
        if (cur != null) {
            // Lo trabajado hasta ahora queda en la tarea anterior; desde ya cuenta para esta.
            if (cur.mode == PomoMode.FOCUS && cur.running && !cur.idle) PomoLog.close(ctx, PomoEnd.STOPPED, now)
            val next = cur.copy(taskId = id, taskTitle = title, taskKey = key, estimate = estimate, habit = habit, stepSince = now, stepEndsAt = 0L, stepText = "")
            set(ctx, next)
            if (next.mode == PomoMode.FOCUS && next.running) PomoLog.run(ctx, next, now)
            if (!next.running) start(ctx)
            return
        }
        set(ctx, PomoState(id, title, key, PomoMode.FOCUS, null, PomoMode.FOCUS.fullMs, 0, estimate, habit, stepSince = now))
        start(ctx)
    }

    /**
     * La tarea quedó hecha (o volvió a pendiente): el reloj NO se reinicia. Si estaba corriendo, sigue
     * hasta el descanso, esperando la siguiente tarea; si estaba quieto, se cierra.
     */
    fun taskFinished(ctx: Context, taskId: String) {
        val s = load(ctx) ?: return
        if (s.taskId != taskId) return
        if (!s.running) { stop(ctx, taskId); return }
        if (s.mode == PomoMode.FOCUS) PomoLog.close(ctx, PomoEnd.STOPPED)
        set(ctx, s.copy(taskId = "", taskTitle = "Elige la siguiente tarea", taskKey = null, estimate = null, habit = false, stepSince = 0L, stepEndsAt = 0L, stepText = ""))
    }

    /** Se marcó un paso: el tiempo del siguiente ([next]) empieza ahora. */
    fun stepDone(ctx: Context, taskId: String, next: Paso?) = startStep(ctx, taskId, next)

    fun start(ctx: Context) {
        val s = load(ctx) ?: return
        if (s.running) return
        val ms = if (s.remainingMs <= 0) s.mode.fullMs else s.remainingMs
        val next = s.copy(endsAt = System.currentTimeMillis() + ms, remainingMs = ms)
        if (!next.idle) PomoLog.run(ctx, next)
        set(ctx, next)
    }

    fun pause(ctx: Context) {
        val s = load(ctx) ?: return
        if (!s.running) return
        if (s.mode == PomoMode.FOCUS) PomoLog.pause(ctx)
        set(ctx, s.copy(endsAt = null, remainingMs = s.remaining()))
    }

    /** Cambiar de modo a mano (pestañas): queda detenido con el tiempo completo. */
    fun select(ctx: Context, mode: PomoMode) {
        val s = load(ctx) ?: return
        if (s.mode == PomoMode.FOCUS) PomoLog.close(ctx, PomoEnd.STOPPED)
        set(ctx, s.copy(mode = mode, endsAt = null, remainingMs = mode.fullMs))
    }

    /** Vuelve a empezar el modo actual, detenido. */
    fun reset(ctx: Context) {
        val s = load(ctx) ?: return
        if (s.mode == PomoMode.FOCUS) PomoLog.close(ctx, PomoEnd.STOPPED)
        set(ctx, s.copy(endsAt = null, remainingMs = s.mode.fullMs))
    }

    /** Saltar al siguiente: un enfoque saltado cuenta como hecho (igual que al terminar). */
    fun skip(ctx: Context) {
        val s = load(ctx) ?: return
        if (s.mode == PomoMode.FOCUS && !s.idle) { countDone(ctx, s.taskId); PomoLog.close(ctx, PomoEnd.SKIPPED) }
        set(ctx, advance(s))
    }

    fun doneFor(taskId: String): Int = _counts.value[taskId] ?: 0

    private fun countDone(ctx: Context, taskId: String) {
        val n = doneFor(taskId) + 1
        _counts.value = _counts.value + (taskId to n)
        ctx.getSharedPreferences(COUNTS, Context.MODE_PRIVATE).edit().putInt(taskId, n).apply()
    }

    /** Ajustes: nuevas duraciones. Si el pomodoro está detenido con el tiempo completo, toma la nueva. */
    fun setConfig(ctx: Context, cfg: PomoConfig) {
        load(ctx)
        val s = _state.value
        val wasFull = s != null && !s.running && s.remainingMs == s.mode.fullMs
        _config.value = cfg
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("cfg_focus", cfg.focus).putInt("cfg_short", cfg.short)
            .putInt("cfg_long", cfg.long).putInt("cfg_every", cfg.longEvery).apply()
        if (s != null && wasFull) set(ctx, s.copy(remainingMs = s.mode.fullMs))
    }

    /** Llamado por la alarma o por la pantalla cuando el tiempo llega a cero. No hace nada si no tocaba. */
    fun finishIfDue(ctx: Context) {
        val s = load(ctx) ?: return
        val end = s.endsAt ?: return
        if (end > System.currentTimeMillis() + 500) return
        if (s.mode == PomoMode.FOCUS && !s.idle) { countDone(ctx, s.taskId); PomoLog.close(ctx, PomoEnd.COMPLETED, now = end) }
        val next = advance(s)
        set(ctx, next)
        notifyEnd(ctx, s, next)
    }

    /** Cerrar el pomodoro (tarea hecha, "● En curso" apagado o "Terminar"). */
    fun stop(ctx: Context, taskId: String? = null) {
        val s = load(ctx) ?: return
        if (taskId != null && s.taskId != taskId) return
        if (s.mode == PomoMode.FOCUS) PomoLog.close(ctx, PomoEnd.STOPPED)
        set(ctx, null)
        NotificationManagerCompat.from(ctx).cancel(NOTIF_END)
    }

    /** Tras reiniciar: rearma la alarma o cierra el ciclo si ya pasó. */
    fun rearm(ctx: Context) {
        val s = load(ctx) ?: return
        if (s.running && s.remaining() == 0L) finishIfDue(ctx) else sync(ctx, s)
    }

    private fun advance(s: PomoState): PomoState {
        val (mode, round) = if (s.mode == PomoMode.FOCUS) {
            val r = s.round + 1
            (if (r % _config.value.longEvery == 0) PomoMode.LONG else PomoMode.SHORT) to r
        } else PomoMode.FOCUS to s.round
        return s.copy(mode = mode, round = round, endsAt = null, remainingMs = mode.fullMs)
    }

    private fun set(ctx: Context, s: PomoState?) {
        _state.value = s
        val e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        listOf("taskId", "title", "key", "mode", "endsAt", "remaining", "round", "estimate", "habit", "stepSince", "stepEndsAt", "stepText").forEach { e.remove(it) }
        if (s != null) {
            e.putString("taskId", s.taskId).putString("title", s.taskTitle).putString("key", s.taskKey)
                .putString("mode", s.mode.name).putLong("endsAt", s.endsAt ?: 0L)
                .putLong("remaining", s.remainingMs).putInt("round", s.round).putInt("estimate", s.estimate ?: 0).putBoolean("habit", s.habit).putLong("stepSince", s.stepSince)
                .putLong("stepEndsAt", s.stepEndsAt).putString("stepText", s.stepText)
        }
        e.apply()
        sync(ctx, s)
    }

    // ── Alarma + notificación fija ──

    private fun sync(ctx: Context, s: PomoState?) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = broadcast(ctx, ACTION_END)
        am.cancel(pi)
        // Aviso corto del paso, aparte del fin del pomodoro.
        val stepPi = broadcast(ctx, ACTION_STEP_END)
        am.cancel(stepPi)
        if (s != null && s.stepEndsAt > System.currentTimeMillis()) {
            val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.stepEndsAt, stepPi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.stepEndsAt, stepPi)
        }
        val nm = NotificationManagerCompat.from(ctx)
        if (s == null) { nm.cancel(NOTIF_RUN); return }
        val end = s.endsAt
        if (end != null) {
            val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, pi)
        }
        postRun(ctx, s)
    }

    private fun postRun(ctx: Context, s: PomoState) {
        ensureChannels(ctx)
        val title = (s.taskKey?.let { "$it · " } ?: "") + s.taskTitle
        val b = NotificationCompat.Builder(ctx, CH_RUN)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(COLOR)
            .setContentTitle(title)
            .setContentIntent(openScreen(ctx))
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
        val end = s.endsAt
        if (end != null) {
            b.setContentText("${s.mode.label} · termina a las ${clock(end)}")
                .setWhen(end).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
                .setOngoing(true)
                .addAction(0, "Pausar", broadcast(ctx, ACTION_PAUSE))
        } else {
            b.setContentText("${s.mode.label} · en pausa, quedan ${format(s.remainingMs)}")
                .setShowWhen(false)
                .setOngoing(false)
                .addAction(0, "Seguir", broadcast(ctx, ACTION_RESUME))
        }
        post(ctx, NOTIF_RUN, b.build())
    }

    private fun notifyEnd(ctx: Context, done: PomoState, next: PomoState) {
        ensureChannels(ctx)
        val title = if (done.mode == PomoMode.FOCUS) "🍅 Pomodoro ${doneFor(done.taskId)}${done.estimate?.let { " de $it" } ?: ""} listo" else "Descanso terminado"
        val text = if (done.mode == PomoMode.FOCUS) "Toma ${next.mode.minutes} minutos de ${next.mode.label.lowercase()}. Te lo ganaste."
        else "A enfocarse: ${done.taskTitle}"
        val notif = NotificationCompat.Builder(ctx, CH_END)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(COLOR)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(openScreen(ctx))
            .addAction(0, "Empezar ${next.mode.label.lowercase()}", broadcast(ctx, ACTION_RESUME))
            .setAutoCancel(true)
            .build()
        post(ctx, NOTIF_END, notif)
    }

    fun format(ms: Long): String {
        val total = ((ms + 999) / 1000).toInt()
        return "%02d:%02d".format(total / 60, total % 60)
    }

    private fun clock(at: Long) = java.text.SimpleDateFormat("h:mm a", java.util.Locale("es", "CO")).format(java.util.Date(at))

    private fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_RUN, "Pomodoro en curso", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(
            NotificationChannel(CH_END, "Pomodoro terminado", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) }
        )
    }

    private fun broadcast(ctx: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, action.hashCode(),
        Intent(ctx, PomodoroReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openScreen(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 9400,
        Intent(ctx, TableroActivity::class.java)
            .putExtra(EXTRA_OPEN, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun post(ctx: Context, id: Int, notif: android.app.Notification) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        NotificationManagerCompat.from(ctx).notify(id, notif)
    }
}

/** Fin del tiempo (alarma) y acciones Pausar / Seguir de la notificación. */
class PomodoroReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        when (intent.action) {
            Pomodoro.ACTION_END -> Pomodoro.finishIfDue(ctx)
            Pomodoro.ACTION_STEP_END -> Pomodoro.stepAlarm(ctx)
            Pomodoro.ACTION_PAUSE -> Pomodoro.pause(ctx)
            Pomodoro.ACTION_RESUME -> {
                NotificationManagerCompat.from(ctx).cancel(9402)
                Pomodoro.start(ctx)
            }
        }
    }
}
