package co.eskala.bktpj_notification

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.TimeUnit

object NeonRepository {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private suspend fun sql(ctx: Context, query: String, params: List<Any?>): Result<JSONObject> =
        sql(Prefs.getNeonConfig(ctx), query, params)

    private suspend fun sql(cfg: NeonConfig, query: String, params: List<Any?>): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            try {
                val host = cfg.host
                val connStr = cfg.connectionString

                val body = JSONObject().apply {
                    put("query", query)
                    put("params", JSONArray().also { arr -> params.forEach { arr.put(it) } })
                }.toString().toRequestBody(JSON_MEDIA)

                val req = Request.Builder()
                    .url("https://$host/sql")
                    .addHeader("Neon-Connection-String", connStr)
                    .post(body)
                    .build()

                val resp     = http.newCall(req).execute()
                val respBody = resp.body?.string() ?: "{}"

                if (resp.isSuccessful) Result.success(JSONObject(respBody))
                else Result.failure(Exception(neonError(resp.code, respBody)))
            } catch (e: SocketTimeoutException) {
                Result.failure(Exception("Timeout al conectar con Neon", e))
            } catch (e: Throwable) {
                // La causa se conserva: OfflineSync distingue "sin red" (IOException) de un error de la base.
                Result.failure(Exception(e.message ?: e.toString(), e))
            }
        }

    // Neon responde {"message": "..."} en los errores; mostramos eso en vez del JSON crudo.
    private fun neonError(code: Int, body: String): String {
        val msg = runCatching { JSONObject(body).optString("message") }.getOrNull()
        return if (msg.isNullOrBlank()) "HTTP $code: $body" else msg
    }

    suspend fun testConnection(ctx: Context): Result<Unit> =
        sql(ctx, "SELECT 1", emptyList()).map { }

    data class ConnectionCheck(val columnCount: Int, val millis: Long)

    /** Prueba una configuración sin guardarla (onboarding 02): cuenta columnas y mide la latencia. */
    suspend fun checkConnection(cfg: NeonConfig): Result<ConnectionCheck> {
        val start = System.nanoTime()
        return sql(cfg, "SELECT COUNT(*)::int AS n FROM columns", emptyList()).mapCatching { obj ->
            val millis = (System.nanoTime() - start) / 1_000_000
            val n = obj.getJSONArray("rows").getJSONObject(0).get("n").toString().toInt()
            ConnectionCheck(n, millis)
        }
    }

    suspend fun fetchColumns(ctx: Context): Result<List<Pair<String, String>>> =
        sql(
            ctx,
            """SELECT c.id, b.title || ' / ' || c.title AS label
               FROM columns c JOIN boards b ON b.id = c.board_id
               ORDER BY b.title, c."order" """,
            emptyList()
        ).mapCatching { obj ->
            val rows = obj.getJSONArray("rows")
            (0 until rows.length()).map { i ->
                val row = rows.getJSONObject(i)
                row.getString("id") to row.getString("label")
            }
        }

    data class NeonColumn(val id: String, val title: String, val board: String, val cardCount: Int)

    /** Columnas de tableros no archivados con su conteo de tarjetas (selector de columnas, 03). */
    suspend fun fetchColumnsWithCounts(ctx: Context): Result<List<NeonColumn>> =
        sql(
            ctx,
            """SELECT c.id, c.title, b.title AS board,
                      COUNT(k.id) FILTER (WHERE NOT k.archived)::int AS n
               FROM columns c
               JOIN boards b ON b.id = c.board_id
               LEFT JOIN cards k ON k.column_id = c.id
               WHERE NOT b.archived
               GROUP BY c.id, c.title, c."order", b.title
               ORDER BY b.title, c."order" """,
            emptyList()
        ).mapCatching { obj ->
            val rows = obj.getJSONArray("rows")
            (0 until rows.length()).map { i ->
                val row = rows.getJSONObject(i)
                NeonColumn(
                    id = row.getString("id"),
                    title = row.getString("title"),
                    board = row.getString("board"),
                    cardCount = row.get("n").toString().toInt(),
                )
            }
        }

    /**
     * Crea la tarjeta en [columnId] y, si [withTransaction], la fila en `transactions`.
     * Falla si no se pudo crear la tarjeta (el registro en `transactions` es secundario).
     */
    suspend fun insertCard(
        ctx: Context,
        tx: NuTransaction,
        columnId: String,
        source: CaptureSource = CaptureSource.NU,
        withTransaction: Boolean = true,
        location: TxLocation? = null,
        occurredAt: Long? = null,   // KTP-8: hora real de la captura (ms); sin red puede subir mucho después
    ): Result<String> {
        val cardId = UUID.randomUUID().toString()
        val txId   = UUID.randomUUID().toString()
        // Con id estable (SMS) un reintento o un SMS repetido no duplica: ON CONFLICT DO NOTHING.
        // La tarjeta de Hoy (withTransaction = false) lleva sufijo para no chocar con la de Inbox.
        val srcId  = tx.messageId?.let { if (withTransaction) it else "${it}_hoy" }
            ?: "nu_${System.currentTimeMillis()}_${cardId.take(8)}"

        val cardQuery = """
            WITH next_ord AS (
                SELECT COALESCE(MAX("order"), -1) + 1 AS n
                FROM cards WHERE column_id = $1
            )
            INSERT INTO cards (
                id, title, description, "order", priority, labels,
                column_id, source_message_id, source_from, source_type,
                recurrence, recurrence_days, done, starred, archived, created_at
            )
            SELECT $2, $3, $4, n, 'MEDIUM', '{}',
                   $1, $5, $6, $7,
                   'NONE', '{}', false, false, false, NOW()
            FROM next_ord
            ON CONFLICT (source_message_id) DO NOTHING
        """.trimIndent()

        val txQuery = """
            INSERT INTO transactions (
                id, message_id, account, bank, amount, currency,
                merchant, last4, occurred_at, received_at, status, raw_snippet, created_at,
                location_lat, location_lng, location_address, transfer, counter_account
            ) VALUES (
                $1, $2, $6, $7, $3, 'COP',
                $4, $8, COALESCE(to_timestamp($12::bigint / 1000.0) AT TIME ZONE 'UTC', NOW()), NOW(), 'UNREVIEWED', $5, NOW(),
                $9::double precision, $10::double precision, $11::text, $13::boolean, $14::text
            )
            ON CONFLICT (message_id) DO NOTHING
        """.trimIndent()

        val amount = tx.amount
            ?.replace(".", "")
            ?.replace(",", ".")
            ?.toDoubleOrNull() ?: 0.0

        val (sourceFrom, sourceType) = when (source) {
            CaptureSource.NU -> "nu_colombia" to "push_notification"
            CaptureSource.MANUAL -> "manual" to "manual"
            CaptureSource.DAVIVIENDA -> "davivienda_sms" to "sms"
        }
        val (account, bank) = when (source) {
            CaptureSource.NU -> "Nu Colombia" to "Nu"
            CaptureSource.MANUAL -> "Manual" to "Manual"
            CaptureSource.DAVIVIENDA -> (tx.account ?: "Davivienda") to "Davivienda"
        }

        val card = sql(ctx, cardQuery, listOf(columnId, cardId, tx.title, tx.rawText, srcId, sourceFrom, sourceType))
        if (card.isFailure) return Result.failure(card.exceptionOrNull()!!)
        if (withTransaction && tx.recordTransaction) {
            sql(ctx, txQuery, listOf(txId, srcId, amount, tx.merchant ?: account, tx.rawText, account, bank, tx.last4) + TxLocation.sqlParams(location) + listOf(occurredAt?.toString(), tx.transfer.toString(), tx.counterAccount))
        }

        return Result.success(cardId)
    }

    /**
     * Nota propia de un movimiento (null la quita). Busca la fila por message_id; las capturas viejas sin id
     * (antes de KTP-8) por el mismo texto y la hora más cercana (±1 día). Devuelve cuántas filas cambió (0 o 1).
     */
    suspend fun setTxNote(ctx: Context, messageId: String?, rawText: String, at: Long, note: String?, remote: Boolean = false, transfer: Boolean = false): Result<Int> =
        sql(
            ctx,
            // A distancia: sin lugar (se borra la ubicación). Ojo: desmarcarlo no devuelve la ubicación.
            """UPDATE transactions SET note = $1, remote = $5::boolean, transfer = $6::boolean,
                 location_lat = CASE WHEN $5::boolean THEN NULL ELSE location_lat END,
                 location_lng = CASE WHEN $5::boolean THEN NULL ELSE location_lng END,
                 location_address = CASE WHEN $5::boolean THEN NULL ELSE location_address END
               WHERE id = (
                 SELECT id FROM transactions
                 WHERE message_id = $2::text
                    OR ($2::text IS NULL AND raw_snippet = $3
                        AND abs(extract(epoch FROM occurred_at) * 1000 - $4::bigint) < 86400000)
                 ORDER BY abs(extract(epoch FROM occurred_at) * 1000 - $4::bigint)
                 LIMIT 1
               ) RETURNING id""",
            listOf(note, messageId, rawText, at.toString(), remote.toString(), transfer.toString()),
        ).mapCatching { it.getJSONArray("rows").length() }

    /** Todas las notas puestas (en el celular o en la web), para mostrarlas también aquí. */
    suspend fun fetchTxNotes(ctx: Context): Result<List<RemoteNote>> =
        sql(
            ctx,
            """SELECT message_id, raw_snippet, (extract(epoch FROM occurred_at) * 1000)::bigint AS at_ms, note, remote, transfer
               FROM transactions WHERE note IS NOT NULL OR remote OR transfer LIMIT 5000""",
            emptyList(),
        ).mapCatching { obj ->
            val rows = obj.getJSONArray("rows")
            (0 until rows.length()).map { i ->
                val r = rows.getJSONObject(i)
                RemoteNote(r.str("message_id"), r.str("raw_snippet") ?: "", r.get("at_ms").toString().toLong(), r.str("note"), r.optBoolean("remote", false), r.optBoolean("transfer", false))
            }
        }

    /** Bolsillos con su saldo, calculado en la base (vista `spur_account_balances`, la misma de la web). */
    suspend fun fetchBolsillos(ctx: Context): Result<List<Bolsillo>> =
        sql(
            ctx,
            """SELECT id, name, kind, round(balance)::float8 AS balance, movements,
                      (extract(epoch FROM opening_at) * 1000)::bigint AS opening_ms
               FROM spur_account_balances ORDER BY position""",
            emptyList(),
        ).mapCatching { obj ->
            val rows = obj.getJSONArray("rows")
            (0 until rows.length()).map { i ->
                val r = rows.getJSONObject(i)
                Bolsillo(
                    id = r.getString("id"), name = r.getString("name"), credit = r.optString("kind") == "credito",
                    balance = if (r.isNull("balance")) null else r.get("balance").toString().toDouble(),
                    movements = r.optInt("movements", 0),
                    openingAt = if (r.isNull("opening_ms")) null else r.get("opening_ms").toString().toLong(),
                )
            }
        }

    /** Saldo de hoy (deuda en tarjetas); null lo quita. Desde ahora cada movimiento lo mueve. */
    suspend fun setBolsilloBalance(ctx: Context, id: String, amount: Double?): Result<Unit> =
        sql(
            ctx,
            """UPDATE spur_accounts SET opening_balance = $2::numeric,
                 opening_at = CASE WHEN $2::numeric IS NULL THEN NULL ELSE NOW() AT TIME ZONE 'UTC' END
               WHERE id = $1""",
            listOf(id, amount?.let { String.format(java.util.Locale.US, "%.2f", it) }),
        ).map { }

    /** Ajuste compartido con la web (`spur_settings`), p. ej. "own_names". null si no está puesto. */
    suspend fun getSetting(ctx: Context, key: String): Result<String?> =
        sql(ctx, "SELECT value FROM spur_settings WHERE key = $1", listOf(key)).mapCatching { obj ->
            val rows = obj.getJSONArray("rows")
            if (rows.length() == 0) null else rows.getJSONObject(0).str("value")
        }

    suspend fun setSetting(ctx: Context, key: String, value: String): Result<Unit> =
        sql(
            ctx,
            """INSERT INTO spur_settings (key, value, updated_at) VALUES ($1, $2, NOW())
               ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = NOW()""",
            listOf(key, value),
        ).map { }

    data class ColumnCount(val title: String, val count: Int)

    /** Título y tarjetas pendientes (no archivadas ni hechas) de las columnas de Inbox y Hoy (04 Inicio). */
    suspend fun fetchColumnCounts(ctx: Context, inboxId: String, hoyId: String): Result<Map<String, ColumnCount>> =
        sql(
            ctx,
            """SELECT c.id, c.title,
                      COUNT(k.id) FILTER (WHERE NOT k.archived AND NOT k.done)::int AS n
               FROM columns c
               LEFT JOIN cards k ON k.column_id = c.id
               WHERE c.id IN ($1, $2)
               GROUP BY c.id, c.title""",
            listOf(inboxId, hoyId.ifEmpty { inboxId })
        ).mapCatching { obj ->
            val rows = obj.getJSONArray("rows")
            (0 until rows.length()).associate { i ->
                val row = rows.getJSONObject(i)
                row.getString("id") to ColumnCount(row.getString("title"), row.get("n").toString().toInt())
            }
        }

    /** Columnas comunes de una tarea (alias c = cards, p = projects). */
    private const val TASK_COLS = """c.id, c.title, c.description, to_char(c.due_date, 'YYYY-MM-DD') AS due,
                      c.priority IN ('HIGH', 'CRITICAL') AS high,
                      (SELECT substring(l FROM 5) FROM unnest(c.labels) l WHERE l LIKE 'app:%' LIMIT 1) AS app,
                      c.project_id, p.title AS project, p.color AS project_color, p.prefix AS project_prefix,
                      c.key, c.started_at IS NOT NULL AS started, c.done,
                      p.paused_at IS NOT NULL AS project_paused,
                      (SELECT substring(l FROM 7)::int FROM unnest(c.labels) l WHERE l ~ '^pomos:[0-9]{1,2}$' LIMIT 1) AS pomos,
                      'evento' = ANY(c.labels) AS is_event,
                      (EXTRACT(EPOCH FROM c.start_date) * 1000)::bigint AS at_ms,
                      (SELECT substring(l FROM 8) FROM unnest(c.labels) l WHERE l LIKE 'evento:%' LIMIT 1) AS event_id"""

    private fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k).takeIf { it.isNotBlank() }

    private fun taskFromRow(row: JSONObject) = SpurTask(
        id = row.getString("id"),
        title = row.getString("title"),
        description = row.str("description"),
        due = row.str("due"),
        priority = row.optBoolean("high", false),
        app = row.str("app"),
        project = row.str("project_id")?.let {
            TaskProject(it, row.str("project").orEmpty(), row.str("project_color"), row.str("project_prefix"),
                paused = row.optBoolean("project_paused", false))
        },
        key = row.str("key"),
        started = row.optBoolean("started", false),
        pomos = if (row.isNull("pomos")) null else row.optInt("pomos", 0).takeIf { it > 0 },
        event = row.optBoolean("is_event", false),
        at = if (row.isNull("at_ms")) null else row.optLong("at_ms"),
        eventId = row.str("event_id"),
    )

    private fun JSONObject.taskRows(): List<SpurTask> {
        val rows = getJSONArray("rows")
        return (0 until rows.length()).map { taskFromRow(rows.getJSONObject(it)) }
    }

    /** Tareas de Spur (app y /spur) pendientes. */
    suspend fun fetchClaudeTasks(ctx: Context): Result<List<SpurTask>> =
        sql(
            ctx,
            """SELECT $TASK_COLS
               FROM cards c LEFT JOIN projects p ON p.id = c.project_id
               WHERE c.source_type IN ('claude', 'spur') AND NOT c.done AND NOT c.archived
                 AND c.recurrence = 'NONE'   -- los hábitos van aparte (Habits)
               ORDER BY c.priority IN ('HIGH', 'CRITICAL') DESC, c.created_at DESC
               LIMIT 80""",
            emptyList()
        ).mapCatching { it.taskRows() }

    /** Prioritaria = HIGH (la web la muestra así); quitarla la deja en MEDIUM, el valor por defecto. */
    suspend fun setTaskPriority(ctx: Context, id: String, high: Boolean): Result<Unit> =
        sql(
            ctx,
            """UPDATE cards SET priority = $2::"Priority" WHERE id = $1 AND source_type IN ('claude', 'spur')""",
            listOf(id, if (high) "HIGH" else "MEDIUM"),
        ).map { }

    /**
     * Tarea creada en el celular: va al tablero "Spur → Por hacer" (spur_col_todo, el mismo del skill /spur)
     * con source_type 'spur'. Devuelve el id de la tarjeta.
     */
    suspend fun insertTask(
        ctx: Context,
        title: String,
        description: String?,
        due: String?,
        high: Boolean,
        app: String? = null,
        projectId: String? = null,
        pomos: Int? = null,
        id: String = UUID.randomUUID().toString(),   // KTP-8: la cola sin conexión manda su propio id (reintento sin duplicar)
    ): Result<String> {
        return sql(
            ctx,
            """WITH next_ord AS (SELECT COALESCE(MAX("order"), -1) + 1 AS n FROM cards WHERE column_id = 'spur_col_todo')
               INSERT INTO cards (id, title, description, "order", priority, labels, column_id,
                                  source_message_id, source_from, source_type, due_date,
                                  recurrence, recurrence_days, done, starred, archived, created_at, project_id)
               SELECT $1, $2, $3, n, $4::"Priority",
                      array_remove(ARRAY['app:' || $7::text, 'pomos:' || $9::text], NULL), 'spur_col_todo', $5, 'spur_app', 'spur', $6::timestamp,
                      'NONE', '{}', false, false, false, NOW(), $8
               FROM next_ord
               -- KTP-8: reenvío de la cola (mismo id). Gana la última versión de la creación; done y el resto no se tocan.
               ON CONFLICT (id) DO UPDATE SET title = EXCLUDED.title, description = EXCLUDED.description,
                      due_date = EXCLUDED.due_date, priority = EXCLUDED.priority, project_id = EXCLUDED.project_id,
                      labels = ARRAY(SELECT l FROM unnest(cards.labels) l WHERE l NOT LIKE 'app:%' AND l NOT LIKE 'pomos:%')
                               || EXCLUDED.labels""",
            listOf(id, title, description, if (high) "HIGH" else "MEDIUM", "spur_$id", due, app, projectId, pomos?.toString()),
        ).mapCatching { assignKey(ctx, id, projectId, onlyIfMissing = true).getOrThrow(); id }
    }

    /**
     * Da a la tarjeta su ID tipo Jira: siguiente número de la épica (LAV-4) o, sin épica o si la épica
     * no tiene prefijo, del tablero Spur (SP-12). Los números no se reutilizan (contadores en la base).
     */
    suspend fun assignKey(ctx: Context, cardId: String, projectId: String?, onlyIfMissing: Boolean = false): Result<String?> =
        sql(
            ctx,
            // onlyIfMissing (KTP-8): si la tarjeta ya tiene ID (reintento de una creación) no se gasta otro número
            // y la épica no cambió (su ID ya lleva el prefijo de la épica, o la épica no tiene prefijo).
            """WITH skip AS (
                 SELECT 1 FROM cards c LEFT JOIN projects p ON p.id = $2
                 WHERE c.id = $1 AND c.key IS NOT NULL AND $3::boolean
                   AND (p.prefix IS NULL OR c.key LIKE p.prefix || '-%')
               ), pr AS (
                 UPDATE projects SET key_seq = key_seq + 1
                 WHERE id = $2 AND prefix IS NOT NULL AND NOT EXISTS (SELECT 1 FROM skip)
                 RETURNING prefix || '-' || key_seq AS k
               ), bd AS (
                 UPDATE boards SET card_count = card_count + 1
                 WHERE id = 'spur_board' AND NOT EXISTS (SELECT 1 FROM pr) AND NOT EXISTS (SELECT 1 FROM skip)
                 RETURNING COALESCE(NULLIF(prefix, ''), 'SP') || '-' || card_count AS k
               )
               UPDATE cards SET key = COALESCE((SELECT k FROM pr), (SELECT k FROM bd), key)
               WHERE id = $1
               RETURNING key""",
            listOf(cardId, projectId, onlyIfMissing),
        ).map { obj -> obj.getJSONArray("rows").optJSONObject(0)?.str("key") }

    /** En curso (true) o de vuelta a pendiente (false). */
    suspend fun setTaskStarted(ctx: Context, id: String, started: Boolean): Result<Unit> =
        sql(
            ctx,
            "UPDATE cards SET started_at = CASE WHEN $2::boolean THEN COALESCE(started_at, NOW()) END WHERE id = $1 AND source_type IN ('claude', 'spur')",
            listOf(id, started),
        ).map { }

    /** Todas las tarjetas de una épica (Spur y web), sin archivadas. */
    suspend fun fetchEpicCards(ctx: Context, projectId: String): Result<List<EpicCard>> =
        sql(
            ctx,
            """SELECT $TASK_COLS, c.source_type IN ('claude', 'spur') AS from_spur,
                      b.title AS board, co.title AS col
               FROM cards c
               LEFT JOIN projects p ON p.id = c.project_id
               LEFT JOIN columns co ON co.id = c.column_id
               LEFT JOIN boards b ON b.id = co.board_id
               WHERE c.project_id = $1 AND NOT c.archived
                 AND NOT (c.source_type = 'spur' AND c.recurrence <> 'NONE')
               ORDER BY c.done, c.started_at IS NULL, c.due_date NULLS LAST, c.done_at DESC NULLS LAST, c.created_at""",
            listOf(projectId),
        ).mapCatching { obj ->
            val rows = obj.getJSONArray("rows")
            (0 until rows.length()).map { i ->
                val row = rows.getJSONObject(i)
                val spur = row.optBoolean("from_spur", false)
                EpicCard(
                    task = taskFromRow(row),
                    done = row.optBoolean("done", false),
                    fromSpur = spur,
                    where = if (spur) null else listOfNotNull(row.str("board"), row.str("col")).joinToString(" · ").ifEmpty { null },
                )
            }
        }

    /**
     * Tareas completadas desde [sinceUtc] (inicio del día local, en UTC). Usa `done_at`, que llena un
     * trigger de la base; si la columna aún no existe (migración sin aplicar) la consulta falla y la
     * sección "Terminadas hoy" simplemente no se muestra.
     */
    suspend fun fetchTasksDoneSince(ctx: Context, sinceUtc: String): Result<List<SpurTask>> =
        sql(
            ctx,
            """SELECT $TASK_COLS
               FROM cards c LEFT JOIN projects p ON p.id = c.project_id
               WHERE c.source_type IN ('claude', 'spur') AND c.done AND NOT c.archived
                 AND c.done_at >= $1::timestamp
               ORDER BY c.done_at DESC
               LIMIT 50""",
            listOf(sinceUtc),
        ).mapCatching { it.taskRows() }

    /** Buscador: tareas ya terminadas cuyo título, detalle o clave contienen todas las [words] (sin tildes). */
    suspend fun searchDoneTasks(ctx: Context, words: List<String>): Result<List<SpurTask>> {
        if (words.isEmpty()) return Result.success(emptyList())
        val hay = "translate(lower(c.title || ' ' || coalesce(c.description, '') || ' ' || coalesce(c.key, '')), 'áéíóúüñ', 'aeiouun')"
        val conds = words.indices.joinToString(" AND ") { "$hay LIKE '%' || \$${it + 1} || '%'" }
        return sql(
            ctx,
            """SELECT $TASK_COLS
               FROM cards c LEFT JOIN projects p ON p.id = c.project_id
               WHERE c.source_type IN ('claude', 'spur') AND c.done AND NOT c.archived AND $conds
               ORDER BY c.done_at DESC NULLS LAST, c.created_at DESC
               LIMIT 20""",
            words,
        ).mapCatching { it.taskRows() }
    }

    /** Tarea terminada con la hora exacta (ms), para el calendario. */
    data class DoneAt(val task: SpurTask, val at: Long)

    /** KTP-5: tareas de Spur terminadas entre [fromMs] y [toMs] (done_at está en UTC). */
    suspend fun fetchDoneBetween(ctx: Context, fromMs: Long, toMs: Long): Result<List<DoneAt>> =
        sql(
            ctx,
            """SELECT $TASK_COLS, (EXTRACT(EPOCH FROM c.done_at) * 1000)::bigint AS done_ms
               FROM cards c LEFT JOIN projects p ON p.id = c.project_id
               WHERE c.source_type IN ('claude', 'spur') AND c.done AND NOT c.archived
                 AND c.done_at >= to_timestamp($1::bigint / 1000.0) AT TIME ZONE 'UTC'
                 AND c.done_at <  to_timestamp($2::bigint / 1000.0) AT TIME ZONE 'UTC'
               ORDER BY c.done_at
               LIMIT 500""",
            listOf(fromMs.toString(), toMs.toString()),
        ).mapCatching { obj ->
            val rows = obj.getJSONArray("rows")
            (0 until rows.length()).map { i ->
                val row = rows.getJSONObject(i)
                DoneAt(taskFromRow(row), row.get("done_ms").toString().toLong())
            }
        }

    /** Fecha para hacerla (YYYY-MM-DD) o null para quitarla. */
    suspend fun setTaskDue(ctx: Context, id: String, due: String?): Result<Unit> =
        sql(
            ctx,
            "UPDATE cards SET due_date = $2::timestamp WHERE id = $1 AND source_type IN ('claude', 'spur')",
            listOf(id, due),
        ).map { }

    /** Edición completa desde el celular: título, detalle, fecha y ★. */
    suspend fun updateTask(ctx: Context, id: String, title: String, description: String?, due: String?, high: Boolean, app: String?, projectId: String?, pomos: Int? = null): Result<Unit> =
        sql(
            ctx,
            // La app vive en las etiquetas como "app:<paquete>"; se conservan las demás etiquetas.
            """UPDATE cards SET title = $2, description = $3, due_date = $4::timestamp, priority = $5::"Priority",
                      labels = ARRAY(SELECT l FROM unnest(labels) l WHERE l NOT LIKE 'app:%' AND l NOT LIKE 'pomos:%')
                               || array_remove(ARRAY['app:' || $6::text, 'pomos:' || $8::text], NULL),
                      project_id = $7
               WHERE id = $1 AND source_type IN ('claude', 'spur')""",
            listOf(id, title, description, due, if (high) "HIGH" else "MEDIUM", app, projectId, pomos?.toString()),
        ).map { }

    /** Épicas activas (Projects de KTPJ) con prefijo y avance (tarjetas hechas / total). */
    suspend fun fetchProjects(ctx: Context): Result<List<TaskProject>> =
        sql(
            ctx,
            """SELECT p.id, p.title, p.color, p.prefix, p.paused_at IS NOT NULL AS paused,
                      (SELECT substring(l FROM 3) FROM unnest(string_to_array(p.description, E'\n')) l WHERE l LIKE '🏆 %' LIMIT 1) AS goal,
                      COUNT(c.id) FILTER (WHERE NOT c.archived) AS total,
                      COUNT(c.id) FILTER (WHERE NOT c.archived AND c.done) AS done
               FROM projects p LEFT JOIN cards c ON c.project_id = p.id
               WHERE p.status = 'ACTIVE'
               GROUP BY p.id ORDER BY p.title""",
            emptyList(),
        ).mapCatching { obj ->
            val rows = obj.getJSONArray("rows")
            (0 until rows.length()).map { i ->
                val row = rows.getJSONObject(i)
                TaskProject(
                    row.getString("id"), row.getString("title"), row.str("color"), row.str("prefix"),
                    total = row.opt("total").toString().toIntOrNull() ?: 0,
                    done = row.opt("done").toString().toIntOrNull() ?: 0,
                    paused = row.optBoolean("paused", false),
                    goal = row.str("goal"),
                )
            }
        }

    // ─────────────── Eventos y logros (docs/MODELO.md). Sin migración: se usan columnas que ya existen. ───────────────

    /**
     * Evento = tarjeta de Spur con la etiqueta "evento" y su hora en start_date (due_date = el día local, para que
     * las consultas por fecha sigan sirviendo). [happened] = ya pasó: nace hecho y su done_at es la hora del evento
     * (así cuenta ese día en el calendario y en el progreso). Si va a pasar, queda pendiente hasta confirmar "¿Pasó?".
     */
    suspend fun insertEvent(
        ctx: Context, title: String, description: String?, atMs: Long, day: String, projectId: String?, happened: Boolean,
    ): Result<String> = insertTask(ctx, title, description, day, high = false, projectId = projectId).mapCatching { id ->
        sql(
            ctx,
            """UPDATE cards SET labels = array_append(array_remove(labels, 'evento'), 'evento'),
                      start_date = to_timestamp($2::bigint / 1000.0) AT TIME ZONE 'UTC',
                      done = $3::boolean,
                      done_at = CASE WHEN $3::boolean THEN to_timestamp($2::bigint / 1000.0) AT TIME ZONE 'UTC' ELSE NULL END
               WHERE id = $1""",
            listOf(id, atMs.toString(), happened.toString()),
        ).getOrThrow()
        id
    }

    /** "✓ Pasó": el evento queda hecho a su hora (no a la hora en que confirmas). */
    suspend fun confirmEvent(ctx: Context, id: String): Result<Unit> =
        sql(
            ctx,
            """UPDATE cards SET done = true, done_at = COALESCE(start_date, NOW())
               WHERE id = $1 AND 'evento' = ANY(labels)""",
            listOf(id),
        ).map { }

    /** Cambiar cuándo pasa (no pasó, se movió): hora y día local. */
    suspend fun setEventTime(ctx: Context, id: String, atMs: Long, day: String): Result<Unit> =
        sql(
            ctx,
            """UPDATE cards SET start_date = to_timestamp($2::bigint / 1000.0) AT TIME ZONE 'UTC', due_date = $3::timestamp
               WHERE id = $1 AND 'evento' = ANY(labels)""",
            listOf(id, atMs.toString(), day),
        ).map { }

    /** Tarea de antes o de después de un evento (etiqueta "evento:<id>"). */
    suspend fun linkToEvent(ctx: Context, taskId: String, eventId: String): Result<Unit> =
        sql(
            ctx,
            """UPDATE cards SET labels = array_append(ARRAY(SELECT l FROM unnest(labels) l WHERE l NOT LIKE 'evento:%'), 'evento:' || $2)
               WHERE id = $1""",
            listOf(taskId, eventId),
        ).map { }

    /**
     * 🏆 Logro de la épica: una línea "🏆 …" al comienzo de projects.description. Las notas que ya tenía la
     * descripción se conservan tal cual (solo se reemplaza o quita esa línea).
     */
    suspend fun setProjectGoal(ctx: Context, projectId: String, goal: String?): Result<Unit> =
        sql(
            ctx,
            """UPDATE projects SET description = NULLIF(btrim(concat_ws(E'\n',
                      CASE WHEN $2::text IS NULL THEN NULL ELSE '🏆 ' || $2::text END,
                      NULLIF(array_to_string(ARRAY(
                        SELECT l FROM unnest(string_to_array(coalesce(description, ''), E'\n')) WITH ORDINALITY u(l, i)
                        WHERE l NOT LIKE '🏆 %' ORDER BY i), E'\n'), '')), E'\n '), '')
               WHERE id = $1""",
            listOf(projectId, goal?.trim()?.replace('\n', ' ')?.ifBlank { null }),
        ).map { }

    suspend fun setProjectPaused(ctx: Context, id: String, paused: Boolean): Result<Unit> =
        sql(
            ctx,
            "UPDATE projects SET paused_at = CASE WHEN $2::boolean THEN COALESCE(paused_at, NOW()) END WHERE id = $1",
            listOf(id, paused),
        ).map { }

    /** Corre [days] días las fechas de las tareas pendientes de Spur de la épica. */
    suspend fun shiftEpicDates(ctx: Context, id: String, days: Int): Result<Unit> =
        sql(
            ctx,
            """UPDATE cards SET due_date = due_date + make_interval(days => $2::int)
               WHERE project_id = $1 AND NOT done AND NOT archived AND due_date IS NOT NULL
                 AND source_type IN ('claude', 'spur')""",
            listOf(id, days),
        ).map { }

    /** Prefijos ya usados (épicas y tableros): un ID no puede chocar con otro tablero de KTPJ. */
    suspend fun fetchUsedPrefixes(ctx: Context): Result<Set<String>> =
        sql(ctx, "SELECT prefix FROM projects WHERE prefix IS NOT NULL UNION SELECT prefix FROM boards WHERE prefix <> ''", emptyList())
            .mapCatching { obj ->
                val rows = obj.getJSONArray("rows")
                (0 until rows.length()).mapNotNull { rows.getJSONObject(it).str("prefix")?.uppercase() }.toSet() + "SP"
            }

    /**
     * Épica nueva desde el celular (solo nombre): es un Project de KTPJ con el mismo dueño del tablero
     * Spur. El color rota en una paleta para que cada épica se distinga en la lista.
     */
    suspend fun insertProject(ctx: Context, title: String, prefix: String): Result<TaskProject> {
        val id = "spur_" + UUID.randomUUID().toString().replace("-", "").take(20)
        val palette = listOf("#2E7D32", "#1565C0", "#C62828", "#EF6C00", "#6A1B9A", "#00838F", "#AD1457", "#5D4037")
        return sql(
            ctx,
            """INSERT INTO projects (id, title, owner_id, color, prefix)
               SELECT $1, $2, owner_id,
                      ($3::text[])[1 + (SELECT COUNT(*) FROM projects)::int % array_length($3::text[], 1)], $4
               FROM boards WHERE id = 'spur_board'
                 AND NOT EXISTS (SELECT 1 FROM boards WHERE prefix = $4)
               RETURNING id, title, color, prefix""",
            listOf(id, title, palette.joinToString(",", "{", "}"), prefix),   // literal de arreglo Postgres
        ).mapCatching { obj ->
            val rows = obj.getJSONArray("rows")
            check(rows.length() == 1) { "el prefijo $prefix ya lo usa un tablero" }
            val row = rows.getJSONObject(0)
            TaskProject(row.getString("id"), row.getString("title"), row.str("color"), row.str("prefix"))
        }
    }

    /**
     * [at] (ms) = cuándo se marcó en el celular (KTP-8: puede subir horas después). El trigger de done_at
     * respeta un valor explícito (COALESCE(NEW.done_at, NOW())); si ya estaba hecha no se toca.
     */
    suspend fun markTaskDone(ctx: Context, id: String, at: Long? = null): Result<Unit> =
        sql(
            ctx,
            """UPDATE cards SET done = true,
                      done_at = CASE WHEN done THEN done_at
                                     ELSE COALESCE(to_timestamp($2::bigint / 1000.0) AT TIME ZONE 'UTC', done_at) END
               WHERE id = $1 AND source_type IN ('claude', 'spur')""",
            listOf(id, at?.toString()),
        ).map { }

    // ── Hábitos ── tarjeta de Spur con recurrence DAILY (días en recurrence_days, 0 = domingo) que nunca
    // se marca hecha; cada día cumplido es una fila en habit_checks. Meta y aviso en etiquetas.

    private fun habitLabels(goal: Int?, unit: String?, remindAt: Int?, app: String?): String =
        listOfNotNull(
            goal?.let { "habit_goal:$it" },
            unit?.takeIf { it.isNotBlank() }?.let { "habit_unit:${it.trim()}" },
            remindAt?.let { "habit_at:$it" },
            app?.let { "app:$it" },
        ).joinToString(",", "{", "}") { "\"" + it.replace("\\", "").replace("\"", "") + "\"" }

    private fun intArray(days: Set<Int>) = days.sorted().joinToString(",", "{", "}")

    suspend fun fetchHabits(ctx: Context, sinceDay: String): Result<List<Habit>> =
        sql(
            ctx,
            """SELECT c.id, c.title, c.key, array_to_string(c.recurrence_days, ',') AS days, array_to_json(c.labels)::text AS labels,
                      c.project_id, p.title AS project, p.color AS project_color, p.prefix AS project_prefix,
                      p.paused_at IS NOT NULL AS project_paused,
                      (SELECT string_agg(to_char(h.day, 'YYYY-MM-DD') || '=' || COALESCE(h.amount::text, ''), ';')
                         FROM habit_checks h WHERE h.card_id = c.id AND h.day >= $1::date) AS checks
               FROM cards c LEFT JOIN projects p ON p.id = c.project_id
               WHERE c.source_type = 'spur' AND c.recurrence <> 'NONE' AND NOT c.done AND NOT c.archived
               ORDER BY c.created_at""",
            listOf(sinceDay),
        ).mapCatching { obj ->
            val rows = obj.getJSONArray("rows")
            (0 until rows.length()).map { i ->
                val row = rows.getJSONObject(i)
                val labels = row.str("labels")?.let { j -> JSONArray(j).let { a -> (0 until a.length()).map { a.getString(it) } } }.orEmpty()
                fun label(prefix: String) = labels.firstOrNull { it.startsWith(prefix) }?.removePrefix(prefix)
                Habit(
                    id = row.getString("id"),
                    title = row.getString("title"),
                    key = row.str("key"),
                    days = row.str("days").orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }.toSet(),
                    goal = label("habit_goal:")?.toIntOrNull(),
                    unit = label("habit_unit:"),
                    remindAt = label("habit_at:")?.toIntOrNull(),
                    app = label("app:"),
                    pauses = labels.mapNotNull { HabitPause.parse(it) },
                    project = row.str("project_id")?.let {
                        TaskProject(it, row.str("project").orEmpty(), row.str("project_color"), row.str("project_prefix"),
                            paused = row.optBoolean("project_paused", false))
                    },
                    checks = row.str("checks").orEmpty().split(';').filter { it.contains('=') }.associate {
                        val (d, a) = it.split('=', limit = 2)
                        d to a.toIntOrNull()
                    },
                )
            }
        }

    suspend fun insertHabit(ctx: Context, h: HabitDraft): Result<String> {
        val id = UUID.randomUUID().toString()
        return sql(
            ctx,
            """WITH next_ord AS (SELECT COALESCE(MAX("order"), -1) + 1 AS n FROM cards WHERE column_id = 'spur_col_todo')
               INSERT INTO cards (id, title, description, "order", priority, labels, column_id,
                                  source_message_id, source_from, source_type, due_date,
                                  recurrence, recurrence_days, done, starred, archived, created_at, project_id)
               SELECT $1, $2, NULL, n, 'MEDIUM', $3::text[], 'spur_col_todo', 'spur_' || $1, 'spur_app', 'spur', NULL,
                      'DAILY', $4::int[], false, false, false, NOW(), $5
               FROM next_ord""",
            listOf(id, h.title, habitLabels(h.goal, h.unit, h.remindAt, h.app), intArray(h.days), h.projectId),
        ).mapCatching { assignKey(ctx, id, h.projectId).getOrThrow(); id }
    }

    suspend fun updateHabit(ctx: Context, id: String, h: HabitDraft): Result<Unit> =
        sql(
            ctx,
            """UPDATE cards SET title = $2,
                      labels = ARRAY(SELECT l FROM unnest(labels) l
                                     WHERE (l NOT LIKE 'habit\_%' OR l LIKE 'habit\_pause:%') AND l NOT LIKE 'app:%') || $3::text[],
                      recurrence_days = $4::int[], project_id = $5
               WHERE id = $1 AND source_type = 'spur'""",
            listOf(id, h.title, habitLabels(h.goal, h.unit, h.remindAt, h.app), intArray(h.days), h.projectId),
        ).map { }

    /** Reemplaza las etiquetas `habit_pause:…` del hábito (historial de pausas) por [labels]. */
    suspend fun setHabitPauses(ctx: Context, id: String, labels: List<String>): Result<Unit> =
        sql(
            ctx,
            """UPDATE cards SET labels = ARRAY(SELECT l FROM unnest(labels) l WHERE l NOT LIKE 'habit\_pause:%') || $2::text[]
               WHERE id = $1 AND source_type = 'spur'""",
            listOf(id, labels.joinToString(",", "{", "}") { "\"" + it.replace("\\", "").replace("\"", "") + "\"" }),
        ).map { }

    /** Marca el día (o cambia la cantidad si ya estaba). */
    suspend fun checkHabit(ctx: Context, cardId: String, day: String, amount: Int?): Result<Unit> =
        sql(
            ctx,
            """INSERT INTO habit_checks (id, card_id, day, amount) VALUES ($1, $2, $3::date, $4::int)
               ON CONFLICT (card_id, day) DO UPDATE SET amount = EXCLUDED.amount""",
            listOf(UUID.randomUUID().toString(), cardId, day, amount),
        ).map { }

    suspend fun uncheckHabit(ctx: Context, cardId: String, day: String): Result<Unit> =
        sql(ctx, "DELETE FROM habit_checks WHERE card_id = $1 AND day = $2::date", listOf(cardId, day)).map { }

    /** Dejar el hábito: se archiva (sus checks quedan en la base). */
    suspend fun archiveHabit(ctx: Context, id: String): Result<Unit> =
        sql(ctx, "UPDATE cards SET archived = true WHERE id = $1 AND source_type = 'spur'", listOf(id)).map { }

    // ── Rama motivacion: progreso acumulado y pagos recientes ──

    /** Por día local ([tz], ej. America/Bogota): tareas de Spur hechas y hábitos marcados. Todo el historial. */
    suspend fun fetchProgressDays(ctx: Context, tz: String): Result<ProgressStats> =
        sql(
            ctx,
            """SELECT d, sum(t)::int AS t, sum(h)::int AS h FROM (
                 SELECT to_char((COALESCE(c.done_at, c.created_at) AT TIME ZONE 'UTC') AT TIME ZONE $1, 'YYYY-MM-DD') AS d, 1 AS t, 0 AS h
                   FROM cards c WHERE c.source_type IN ('claude', 'spur') AND c.done
                 UNION ALL
                 SELECT to_char(hc.day, 'YYYY-MM-DD'), 0, 1 FROM habit_checks hc
               ) x GROUP BY d""",
            listOf(tz),
        ).mapCatching { obj ->
            val rows = obj.getJSONArray("rows")
            ProgressStats((0 until rows.length()).associate { i ->
                val r = rows.getJSONObject(i)
                r.getString("d") to DayCount(r.get("t").toString().toInt(), r.get("h").toString().toInt())
            })
        }

    /** Un pago reciente (cargo) para ver si cumple una tarea. */
    data class RecentPayment(val id: String, val merchant: String, val note: String?, val amount: Double, val day: String) {
        val label: String get() = note?.takeIf { it.isNotBlank() } ?: merchant
        /** Lo que se compara con la tarea: comercio original y tu nota. */
        val matchText: String get() = listOfNotNull(merchant, note).joinToString(" ")
    }

    /** Cargos de los últimos [days] días con comercio (cualquier banco), del más nuevo al más viejo. */
    suspend fun fetchRecentPayments(ctx: Context, days: Int, tz: String): Result<List<RecentPayment>> =
        sql(
            ctx,
            """SELECT id, merchant, note, amount::float8 AS amount,
                      to_char((occurred_at AT TIME ZONE 'UTC') AT TIME ZONE $2, 'YYYY-MM-DD') AS day
               FROM transactions
               WHERE occurred_at > now() - make_interval(days => $1::int)
                 AND merchant IS NOT NULL AND amount > 0 AND spur_kind(raw_snippet, merchant, transfer) = 'cargo'
               ORDER BY occurred_at DESC LIMIT 300""",
            listOf(days.toString(), tz),
        ).mapCatching { obj ->
            val rows = obj.getJSONArray("rows")
            (0 until rows.length()).map { i ->
                val r = rows.getJSONObject(i)
                RecentPayment(r.getString("id"), r.getString("merchant"), r.optString("note").takeIf { !r.isNull("note") && it.isNotBlank() }, r.get("amount").toString().toDouble(), r.getString("day"))
            }
        }
}
