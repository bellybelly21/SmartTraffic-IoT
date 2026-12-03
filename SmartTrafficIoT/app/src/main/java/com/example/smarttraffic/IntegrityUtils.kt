package com.example.smarttraffic

import java.util.Locale

/**
 * Utilidades de integridad y validación de red (Criterios 3.1.1.17 y 3.1.4.26).
 */
object IntegrityUtils {

    private const val CHK_MARKER = ",\"chk\":\""

    /**
     * Calcula CRC-16/CCITT-FALSE (polinomio 0x1021, inicial 0xFFFF),
     * idéntico al algoritmo implementado en arduino_txt.ino.
     */
    fun crc16Hex(data: String): String {
        var crc = 0xFFFF
        val bytes = data.toByteArray(Charsets.UTF_8)
        for (b in bytes) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
        }
        return String.format(Locale.US, "%04X", crc)
    }

    /**
     * Verifica la integridad del JSON recibido desde Arduino comparando el CRC-16 calculado
     * sobre el cuerpo canónico con el campo "chk" adjunto.
     */
    fun verifyPayloadIntegrity(rawBody: String): Boolean {
        val trimmed = rawBody.trim()
        val markerIdx = trimmed.lastIndexOf(CHK_MARKER)
        if (markerIdx <= 0) return false

        val crcStart = markerIdx + CHK_MARKER.length
        val crcEnd = trimmed.indexOf('"', crcStart)
        if (crcEnd <= crcStart) return false

        val receivedChk = trimmed.substring(crcStart, crcEnd)
        val corePayload = trimmed.substring(0, markerIdx)
        return crc16Hex(corePayload).equals(receivedChk, ignoreCase = true)
    }

    /**
     * Valida estrictamente direcciones IPv4 (octetos 0..255) y puerto opcional (1..65535).
     */
    fun isValidHost(host: String): Boolean {
        val trimmed = host.trim()
        if (trimmed.isEmpty()) return false

        val parts = trimmed.split(":")
        if (parts.size > 2) return false

        val ip = parts[0]
        val octets = ip.split(".")
        if (octets.size != 4) return false
        for (octet in octets) {
            if (octet.isEmpty() || octet.length > 3 || !octet.all { it.isDigit() }) return false
            val num = octet.toIntOrNull() ?: return false
            if (num !in 0..255) return false
        }

        if (parts.size == 2) {
            val port = parts[1].toIntOrNull() ?: return false
            if (port !in 1..65535) return false
        }
        return true
    }
}
