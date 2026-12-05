package ru.restofleet.agent

import android.content.Context
import ru.restofleet.agent.data.mqtt.CaSource

/**
 * Release и staging: публичный CA флота из `R.raw.fleet_ca` (реш. 617; его создаёт `generate<Variant>FleetTrust` из
 * `-Prf.fleetCaPath`, у staging — CA стенда). Пустой ресурс — CA в сборку не дали: `null`, MQTT-сессия не стартует
 * (`ca_missing`, fail closed); системному хранилищу брокер не доверен.
 */
class StandCaSource(private val context: Context) : CaSource {
    override fun pem(): ByteArray? =
        context.resources.openRawResource(R.raw.fleet_ca).use { it.readBytes() }.takeIf { it.isNotEmpty() }
}
