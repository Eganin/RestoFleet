package ru.restofleet.agent.domain.certificate

/** Что делать с сертификатом сейчас. */
enum class RenewalDecision { NOT_DUE, RENEW }

/**
 * Продление при остатке меньше трети срока (реш. 616): `now >= notAfter − (notAfter − notBefore) / 3`. Истёкший —
 * тоже продлевать (REST по паролю работает и без сертификата). Неверный срок (`notAfter <= notBefore`) — продлевать.
 */
object CertificateRenewalPolicy {
    private const val REMAINING_SHARE = 3

    fun decide(notBefore: Long, notAfter: Long, now: Long): RenewalDecision {
        val lifetime = notAfter - notBefore
        val renewFrom = notAfter - lifetime / REMAINING_SHARE
        return if (lifetime > 0 && now < renewFrom) RenewalDecision.NOT_DUE else RenewalDecision.RENEW
    }

    /**
     * mTLS-листенер годен, пока сертификат не истёк: истёкший — подключение по паролю (реш. 705). `notBefore` не
     * проверяется — часы устройства могут отставать на секунды от сервера, выпустившего сертификат.
     */
    fun isUsable(notAfter: Long, now: Long): Boolean = now < notAfter
}
