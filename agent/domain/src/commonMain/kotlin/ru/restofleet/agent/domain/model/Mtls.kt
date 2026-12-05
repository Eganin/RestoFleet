package ru.restofleet.agent.domain.model

/**
 * Клиентский сертификат устройства (FR-AG-13, реш. 616): [chainPem] — PEM-цепочка «сертификат устройства +
 * device-ca» от сервера, [notBefore]/[notAfter] — срок, epoch ms. Сертификат не секрет, но длинный: `toString`
 * его не выводит.
 */
data class IssuedCertificate(val chainPem: String, val notBefore: Long, val notAfter: Long) {
    override fun toString(): String = "IssuedCertificate(chain=<pem>, notBefore=$notBefore, notAfter=$notAfter)"
}

/**
 * mTLS-подключение к брокеру (реш. 630): листенер [host]:[port], сертификат [certificate], ключ — в слоте
 * [keyAlias] хранилища ключей (неэкспортируемый). Вход — сертификат **и** пароль DynSec.
 */
data class MtlsCredentials(
    val host: String,
    val port: Int,
    val certificate: IssuedCertificate,
    val keyAlias: String,
)

/** Новый ключ в слоте [alias] и CSR PKCS#10 к нему ([csrPem]); `toString` CSR не выводит. */
data class ClientKeyRequest(val alias: String, val csrPem: String) {
    override fun toString(): String = "ClientKeyRequest(alias=$alias, csr=<pem>)"
}

/** Ответ продления (реш. 776): сертификат и адрес mTLS-листенера (`null` — сервер его не сообщил). */
data class CertificateGrant(val certificate: IssuedCertificate, val mtls: BrokerEndpoint?)

/** Адрес листенера брокера из ответа провижининга. */
data class BrokerEndpoint(val host: String, val port: Int)
