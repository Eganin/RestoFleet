package ru.restofleet.server.domain.profile

import ru.restofleet.server.domain.common.BackgroundJobs

/**
 * Запрос пересчёта `desired` области после изменения, которое входит в итоговый `desired` помимо профилей (часы и пояс
 * ресторана; RV-14, реш. 772). В процессе `serve` — [BackgroundAreaRecompute]; в одноразовых командах (`seed`, `user`)
 * брокера нет — пересчёт не запускается (seed — только стенд; на VPS рестораны правятся через API).
 */
fun interface AreaRecompute {
    suspend fun request(key: ProfileKey)
}

/** Пересчёт области в фоне ([BackgroundJobs]) тем же [DesiredRecompute], что и правка профиля. */
class BackgroundAreaRecompute(
    private val recompute: DesiredRecompute,
    private val jobs: BackgroundJobs,
) : AreaRecompute {
    override suspend fun request(key: ProfileKey) {
        jobs.launch("${key.scope.code} ${key.ref} recompute") { recompute.apply(key) }
    }
}
