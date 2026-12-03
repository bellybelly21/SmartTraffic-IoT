package com.example.smarttraffic

object Config {
    const val DEFAULT_ARDUINO_IP = "172.20.10.5"
    // Inyectado en tiempo de compilación desde local.properties (no hardcodeado en código fuente)
    val API_TOKEN: String = BuildConfig.API_TOKEN
    const val POLLING_INTERVAL_MS = 4000L // Optimización de batería (Criterio 3.1.3.25)
    const val OVERRIDE_FAILSAFE_SEC = 30
}
