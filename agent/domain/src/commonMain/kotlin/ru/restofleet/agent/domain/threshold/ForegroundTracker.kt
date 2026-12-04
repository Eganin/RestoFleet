package ru.restofleet.agent.domain.threshold

import ru.restofleet.agent.domain.model.AgentEvent
import ru.restofleet.agent.domain.model.ForegroundApp

/**
 * Приложение на переднем плане (FR-AG-41, реш. 220):
 * - `fg_changed{from, to}` — на каждую смену; первое наблюдение после запуска — точка отсчёта, без события;
 * - `fg_absent` — отслеживаемое приложение не на экране дольше `fgAbsentMin` минут, один раз на эпизод. Эпизод
 *   начинается не позже момента, когда на экран вышло текущее приложение ([ForegroundApp.sinceMillis], но не позже
 *   времени тика), и кончается, когда отслеживаемое приложение вернулось. Убранное из списка приложение забывается.
 *   Лимит меньше 1 мин отключает `fg_absent`.
 * Передний план неизвестен (нет usage access, сбой) — состояние не меняется, событий нет. Не потокобезопасен.
 *
 * Рабочие часы (AG-52, ДМ10.3): `trackAbsence = false` (ресторан закрыт) — эпизоды отсутствия забываются и не
 * созревают, `fg_changed` идёт как обычно. После открытия эпизод начинается не раньше момента открытия.
 */
class ForegroundTracker {
    private var current: String? = null
    private val absentSince = mutableMapOf<String, Long>()
    private val reported = mutableSetOf<String>()
    private var paused = false
    private var resumedAt: Long? = null

    /** Снимок состояния (R-14): [restore] возвращает его, если событие не удалось поставить в outbox. */
    fun checkpoint(): Checkpoint = Checkpoint(current, absentSince.toMap(), reported.toSet(), paused, resumedAt)

    fun restore(checkpoint: Checkpoint) {
        current = checkpoint.current
        absentSince.clear()
        absentSince += checkpoint.absentSince
        reported.clear()
        reported += checkpoint.reported
        paused = checkpoint.paused
        resumedAt = checkpoint.resumedAt
    }

    class Checkpoint internal constructor(
        internal val current: String?,
        internal val absentSince: Map<String, Long>,
        internal val reported: Set<String>,
        internal val paused: Boolean,
        internal val resumedAt: Long?,
    )

    fun evaluate(
        ts: Long,
        foreground: ForegroundApp?,
        watched: List<String>,
        limitMin: Int,
        trackAbsence: Boolean = true,
    ): List<AgentEvent> {
        if (foreground == null) return emptyList()
        val events = mutableListOf<AgentEvent>()
        val previous = current
        if (previous != null && previous != foreground.pkg) {
            events += AgentEvent.ForegroundChanged(ts, previous, foreground.pkg)
        }
        current = foreground.pkg
        if (trackAbsence) events += absences(ts, foreground, watched, limitMin) else pause()
        return events
    }

    private fun absences(ts: Long, foreground: ForegroundApp, watched: List<String>, limitMin: Int): List<AgentEvent> {
        if (paused) {
            paused = false
            resumedAt = ts
        }
        val events = mutableListOf<AgentEvent>()
        absentSince.keys.retainAll(watched.toSet())
        reported.retainAll(watched.toSet())
        for (pkg in watched.distinct()) {
            if (pkg == foreground.pkg) {
                absentSince -= pkg
                reported -= pkg
                continue
            }
            val since = absentSince.getOrPut(pkg) { episodeStart(ts, foreground) }
            if (limitMin >= 1 && pkg !in reported && ts - since >= limitMin * MS_IN_MINUTE) {
                reported += pkg
                events += AgentEvent.ForegroundAbsent(ts, pkg, since, limitMin, foreground.pkg)
            }
        }
        return events
    }

    /** Не позже тика и выхода текущего приложения на экран, но не раньше открытия ресторана. */
    private fun episodeStart(ts: Long, foreground: ForegroundApp): Long =
        maxOf(minOf(ts, foreground.sinceMillis), resumedAt ?: Long.MIN_VALUE)

    private fun pause() {
        paused = true
        absentSince.clear()
        reported.clear()
    }

    private companion object {
        const val MS_IN_MINUTE = 60_000L
    }
}
