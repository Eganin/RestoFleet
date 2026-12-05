package ru.restofleet.server.domain.fake

import ru.restofleet.server.domain.common.BackgroundJobs

/** Фоновая работа в тестах выполняется сразу, по порядку (RV-16); [launched] — имена запусков. */
class FakeBackgroundJobs : BackgroundJobs {
    val launched = mutableListOf<String>()

    override suspend fun launch(name: String, block: suspend () -> Unit) {
        launched += name
        block()
    }
}
