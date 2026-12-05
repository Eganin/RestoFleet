package ru.restofleet.agent.domain.certificate

/** Итог попытки продления. */
sealed interface RenewalOutcome {
    /** mTLS не настроен (учётки нет, сертификата нет — провижининг без CSR). */
    data object NotEnrolled : RenewalOutcome

    data object NotDue : RenewalOutcome

    /** Срок подошёл, но прошлая попытка была недавно (не чаще `RenewCertificate.minAttemptIntervalMs`). */
    data object Throttled : RenewalOutcome

    data class Renewed(val notAfter: Long) : RenewalOutcome

    /** [code] — код отказа (`ProvisionError.code`, `no_api_url`, `exception:<Класс>`). */
    data class Failed(val code: String) : RenewalOutcome
}
