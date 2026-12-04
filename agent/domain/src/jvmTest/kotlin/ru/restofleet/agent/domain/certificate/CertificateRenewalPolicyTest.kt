package ru.restofleet.agent.domain.certificate

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import ru.restofleet.agent.domain.certificate.RenewalDecision.NOT_DUE
import ru.restofleet.agent.domain.certificate.RenewalDecision.RENEW

/** Табличный тест «срок → действие» (ДМ11.2): продление при остатке меньше трети срока. */
class CertificateRenewalPolicyTest {
    private data class Row(val notBefore: Long, val notAfter: Long, val now: Long, val expected: RenewalDecision)

    private val day = 86_400_000L
    private val issued = 0L
    private val expires = 90 * day

    private val rows = listOf(
        Row(issued, expires, issued, NOT_DUE),
        Row(issued, expires, 30 * day, NOT_DUE),
        Row(issued, expires, 60 * day - 1, NOT_DUE),
        Row(issued, expires, 60 * day, RENEW),
        Row(issued, expires, 89 * day, RENEW),
        Row(issued, expires, expires, RENEW),
        Row(issued, expires, 120 * day, RENEW),
        // часы устройства отстают от сервера: ещё не начался — не продлевать
        Row(issued, expires, -day, NOT_DUE),
        // битый срок — продлевать
        Row(expires, issued, 0, RENEW),
        Row(issued, issued, 0, RENEW),
    )

    @Test
    fun decisionsFollowTheTable() {
        rows.forEach { row ->
            assertWithMessage("$row").that(CertificateRenewalPolicy.decide(row.notBefore, row.notAfter, row.now))
                .isEqualTo(row.expected)
        }
    }

    @Test
    fun certificateIsUsableUntilItExpires() {
        assertWithMessage("before").that(CertificateRenewalPolicy.isUsable(expires, expires - 1)).isTrue()
        assertWithMessage("at").that(CertificateRenewalPolicy.isUsable(expires, expires)).isFalse()
    }
}
