package ru.restofleet.agent.domain.model

enum class NetworkType { WIFI, CELLULAR, ETHERNET, NONE, OTHER }

/** [ssid] — имя сети Wi-Fi (AG-24): только при выданной геолокации, иначе `null`. */
data class NetworkState(val type: NetworkType, val rssiDbm: Int?, val validated: Boolean, val ssid: String? = null)
