package co.eskala.bktpj_notification

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.TimeZone

/**
 * Progreso acumulado (tareas hechas y hábitos marcados por día). Se lee de la base al sincronizar y se
 * guarda en el teléfono; al marcar algo se suma al instante (premio inmediato) sin esperar a la red.
 * Nunca vuelve a cero: no hay rachas que se rompan.
 */
object Progress {
    private const val PREFS = "spur_progress"
    private const val KEY = "days"

    private val _stats = MutableStateFlow<ProgressStats?>(null)
    val stats: StateFlow<ProgressStats?> = _stats.asStateFlow()

    fun restore(ctx: Context): ProgressStats? {
        if (_stats.value == null) {
            _stats.value = ProgressStats.decode(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))
        }
        return _stats.value
    }

    private fun save(ctx: Context, s: ProgressStats) {
        _stats.value = s
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, s.encode()).apply()
    }

    suspend fun refresh(ctx: Context) {
        NeonRepository.fetchProgressDays(ctx, TimeZone.getDefault().id).getOrNull()?.let { fresh ->
            // Lo de hoy marcado sin red todavía no está en la base: no bajar el número que ya se vio.
            val today = HabitDates.today()
            val mine = restore(ctx)?.days?.get(today)
            val merged = if (mine != null && mine.total > (fresh.days[today]?.total ?: 0)) {
                ProgressStats(fresh.days + (today to mine))
            } else fresh
            save(ctx, merged)
        }
    }

    /** Suma la tarea y devuelve el mensaje de celebración. */
    fun onTaskDone(ctx: Context): String {
        val today = HabitDates.today()
        val before = restore(ctx) ?: ProgressStats(emptyMap())
        val since = before.daysSinceLastTask(today)
        val after = before.plusTask(today)
        save(ctx, after)
        return Celebrate.message(after.totalTasks, after.days[today]?.tasks ?: 1, since)
    }

    fun onHabitDone(ctx: Context) {
        val before = restore(ctx) ?: ProgressStats(emptyMap())
        save(ctx, before.plusHabit(HabitDates.today()))
    }
}
