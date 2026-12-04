package ru.restofleet.server.domain.audit.usecase

import ru.restofleet.server.domain.audit.AuditFilter
import ru.restofleet.server.domain.audit.AuditRecord
import ru.restofleet.server.domain.audit.AuditRepository
import ru.restofleet.server.domain.common.PageRequest
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction

/** `GET /audit` (FR-BE-53): admin и support (право `audit.read`), новые сначала. */
class ListAudit(
    private val audit: AuditRepository,
    private val tx: TransactionRunner,
) {
    suspend operator fun invoke(filter: AuditFilter, page: PageRequest = PageRequest.of()): List<AuditRecord> =
        tx.inTransaction { audit.list(filter, page) }
}
