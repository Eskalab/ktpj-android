# Modelo de Spur: Épica · Tarea · Evento

> **Tarea** = lo que haces. **Evento** = lo que pasa y cuándo. **Épica** = la carpeta del tema (🏆 su logro).

## Como a un niño

Tienes un cuaderno con dos hojas:

- **📋 Hoja 1, «Cosas que tengo que hacer» (Tareas):** pagar el crédito, imprimir el recibo. Si **tú** no las haces, no pasan.
- **📅 Hoja 2, «Cosas que pasan en un día y una hora» (Eventos):** la cita del pasaporte el 15 ene a las 10:00 (todavía
  no llega), las compras de Navidad de hoy a las 4:30 p. m. (ya pasó).

Cómo se juntan:

1. **Cuando haces una tarea, queda en el tiempo.** Al tacharla, el calendario la muestra a la hora en que la hiciste.
2. **A veces haces algo que no estaba en la hoja 1.** Lo anotas directo como evento («📝 ¿Qué hiciste?»). También cuenta.
3. **Un evento que viene puede necesitar tareas antes** (preparar) y **después** (seguimiento).

La **Épica** es la carpeta donde guardas las dos hojas de un tema, con la etiqueta 🏆 del **logro**: lo que consigues
(«Tengo pasaporte vigente»), no el trabajo. Cuando todo lo de la carpeta está hecho, se celebra.

**¿Tarea o evento?** Pregúntate: *si no hago nada, ¿igual pasa?* Sí → evento. No → tarea.

## Diagrama

```
📦 ÉPICA  (🏆 logro: lo que consigues)
   │ agrupa (opcional)
   ├── ✅ TAREA   lo que HACES · fecha, ★ ─────► ▸ PASOS (2–15 min · espera · mientras)
   │       ▲
   │       │ 0..n tareas de antes / después
   └── 📅 EVENTO  lo que PASA · fecha y hora
           futuro → cuenta atrás, aviso 1 h antes, a su hora «¿Pasó?»
           pasado → anotado, suma al progreso

↻ HÁBITO  se repite (aparte)

Lo que ves:
  ⏱ Ahora / Pomodoro → la siguiente Tarea y su Paso (los eventos no salen aquí)
  🗓 Calendario      → Eventos (los que vienen y los que pasaron) + Tareas hechas
  📈 Tu progreso     → Tareas hechas + Eventos pasados + Hábitos
```

Reglas:

- Un evento tiene **0..n** tareas; una tarea pertenece a **0 o 1** evento.
- Una tarea **no** es un evento, aunque las dos vivan en el tiempo (una tarea con hora fija sigue siendo tarea).
- Toda tarea hecha queda en el calendario, pero sigue siendo tarea. No todo evento nace de una tarea (lo no planeado, lo
  que no depende de ti, lo que solo quieres recordar).

## Cómo se guarda (sin migración)

Todo vive en tablas que ya existen; la web, la app y `/spur` lo leen igual.

| Concepto | Dónde |
|---|---|
| Tarea | `cards` de Spur (`source_type` `spur`/`claude`), como siempre |
| Evento | `cards` con la etiqueta `evento`; hora en `start_date` (UTC); `due_date` = su día local |
| Evento pasado | `done = true` y `done_at` = la hora del evento (cuenta ese día en el calendario y el progreso) |
| Tarea de un evento | etiqueta `evento:<id del evento>`; antes = vence hasta el día del evento; después = días siguientes |
| 🏆 Logro | línea `🏆 …` al comienzo de `projects.description`; las demás líneas son notas y se conservan |

## Dónde está en el código

- App (este repo): `SpurTasks.kt` (campos `event`, `at`, `eventId`, `goal`; `SpurTasks.events`), `NeonRepository.kt`
  (`insertEvent`, `confirmEvent`, `setEventTime`, `linkToEvent`, `setProjectGoal`), `Eventos.kt` (`EventPlan` y avisos),
  `Motivacion.kt` (`Logro`), `Tutorial.kt` + `ui/components/ModeloTip.kt` (tutorial al crear), `ui/home/EventosUi.kt`.
- Web (repo ktpj): `src/lib/spur/eventos.ts`, `src/lib/spur/tutorial.ts`, `src/components/spur/eventos.tsx`,
  `src/components/spur/tutorial.tsx`, rutas `src/app/api/spur/events`. Mismo documento en `ktpj/docs/MODELO.md`.

## Tutorial

Al crear una tarea, un evento o una épica sale una tarjeta con la explicación y un ejemplo (hay 6 y cambian; «Otro
ejemplo» muestra otro). «No volver a mostrar» la apaga por tipo (en el teléfono y en cada navegador por separado).
