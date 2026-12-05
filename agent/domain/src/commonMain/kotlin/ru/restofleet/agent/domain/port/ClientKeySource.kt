package ru.restofleet.agent.domain.port

import ru.restofleet.agent.domain.model.ClientKeyRequest

/**
 * Клиентский ключ mTLS (FR-AG-13): EC P-256 в защищённом хранилище, неэкспортируемый. [newKey] создаёт ключ в слоте,
 * отличном от действующего [activeAlias] (действующий ключ продолжает работать, пока новый сертификат не сохранён), и
 * возвращает CSR с `CN` = [commonName] (сервер всё равно ставит `CN` = deviceId, реш. 616). Бросает при сбое хранилища.
 */
fun interface ClientKeySource {
    suspend fun newKey(commonName: String, activeAlias: String?): ClientKeyRequest
}
