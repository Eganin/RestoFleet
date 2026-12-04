package ru.restofleet.agent.data.mtls

import java.net.Socket
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.KeyManagerFactorySpi
import javax.net.ssl.ManagerFactoryParameters
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager

/**
 * Клиентский ключ для TLS (спайк ДМ11.0): единственный ключ [alias] (из AndroidKeyStore — неэкспортируемый, подпись
 * в хранилище) и цепочка из учётки агента. HiveMQ принимает `KeyManagerFactory`, поэтому менеджер завёрнут в фабрику
 * с готовым результатом (`init` ничего не делает). Серверная сторона не поддерживается.
 */
internal class FixedClientKeyManager(
    private val alias: String,
    private val key: PrivateKey,
    private val chain: Array<X509Certificate>,
) : X509ExtendedKeyManager() {
    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(alias)

    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) =
        alias

    override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, e: SSLEngine?) =
        alias

    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null

    override fun getCertificateChain(alias: String?): Array<X509Certificate>? = chain.takeIf { alias == this.alias }

    override fun getPrivateKey(alias: String?): PrivateKey? = key.takeIf { alias == this.alias }
}

internal object ClientKeyManagers {
    fun factory(alias: String, key: PrivateKey, chain: List<X509Certificate>): KeyManagerFactory =
        FixedKeyManagerFactory(FixedClientKeyManager(alias, key, chain.toTypedArray()))

    private class FixedKeyManagerFactory(manager: KeyManager) :
        KeyManagerFactory(FixedSpi(manager), null, ALGORITHM)

    private class FixedSpi(private val manager: KeyManager) : KeyManagerFactorySpi() {
        override fun engineInit(ks: KeyStore?, password: CharArray?) = Unit

        override fun engineInit(spec: ManagerFactoryParameters?) = Unit

        override fun engineGetKeyManagers(): Array<KeyManager> = arrayOf(manager)
    }

    private const val ALGORITHM = "RestoFleetClientKey"
}
