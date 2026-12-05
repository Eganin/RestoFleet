package ru.restofleet.agent.data.mtls

import ru.restofleet.agent.domain.model.IssuedCertificate
import java.io.ByteArrayInputStream
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** PEM-цепочка клиентского сертификата: разбор и срок первого (листового) сертификата. */
object CertificateChain {
    /** Сертификаты цепочки по порядку; пусто или не PEM-сертификаты — `null`. */
    @Suppress("SwallowedException") // битая цепочка — это `null`
    fun parse(pem: String): List<X509Certificate>? = try {
        CertificateFactory.getInstance("X.509")
            .generateCertificates(ByteArrayInputStream(pem.encodeToByteArray()))
            .filterIsInstance<X509Certificate>()
            .takeIf { it.isNotEmpty() }
    } catch (e: CertificateException) {
        null
    }

    /** Выпущенный сертификат со сроком листового; цепочка не разбирается — `null`. */
    fun issued(pem: String): IssuedCertificate? = parse(pem)?.first()?.let {
        IssuedCertificate(pem, it.notBefore.time, it.notAfter.time)
    }
}
