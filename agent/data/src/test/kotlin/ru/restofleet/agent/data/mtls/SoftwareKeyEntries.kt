package ru.restofleet.agent.data.mtls

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec

/** Программное хранилище слотов для тестов: Robolectric не эмулирует AndroidKeyStore (ДМ11.0). */
class SoftwareKeyEntries : KeyEntries {
    val pairs = mutableMapOf<String, KeyPair>()

    override fun generate(alias: String): PublicKey {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
            .generateKeyPair()
        pairs[alias] = pair
        return pair.public
    }

    override fun privateKey(alias: String): PrivateKey? = pairs[alias]?.private

    override fun publicKey(alias: String): PublicKey? = pairs[alias]?.public
}
