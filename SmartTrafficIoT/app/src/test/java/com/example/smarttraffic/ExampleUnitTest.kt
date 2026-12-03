package com.example.smarttraffic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pruebas unitarias de validación de red e integridad CRC-16.
 */
class ExampleUnitTest {

    @Test
    fun crc16_standardVector_isExact() {
        assertEquals("29B1", IntegrityUtils.crc16Hex("123456789"))
    }

    @Test
    fun verifyPayloadIntegrity_validArduinoJson_returnsTrue() {
        val validJson =
            "{\"mode\":0,\"light\":\"GREEN\",\"dist_cm\":18,\"co2_g\":0.5,\"remaining_s\":0,\"mcu_buf\":0,\"chk\":\"B9AC\"}"
        assertTrue(IntegrityUtils.verifyPayloadIntegrity(validJson))
    }

    @Test
    fun verifyPayloadIntegrity_tamperedJson_returnsFalse() {
        val tamperedJson =
            "{\"mode\":0,\"light\":\"GREEN\",\"dist_cm\":99,\"co2_g\":0.5,\"remaining_s\":0,\"mcu_buf\":0,\"chk\":\"B9AC\"}"
        assertFalse(IntegrityUtils.verifyPayloadIntegrity(tamperedJson))
    }

    @Test
    fun verifyPayloadIntegrity_missingOrMalformedChecksum_returnsFalse() {
        assertFalse(IntegrityUtils.verifyPayloadIntegrity(""))
        assertFalse(IntegrityUtils.verifyPayloadIntegrity("{\"mode\":0,\"light\":\"GREEN\"}"))
        assertFalse(IntegrityUtils.verifyPayloadIntegrity("{\"mode\":0,\"chk\":\"\"}"))
        assertFalse(IntegrityUtils.verifyPayloadIntegrity("{\"mode\":0,\"chk\":\"ZZZZ\"}"))
    }

    @Test
    fun isValidHost_validIpv4AndPort_returnsTrue() {
        assertTrue(IntegrityUtils.isValidHost("172.20.10.5"))
        assertTrue(IntegrityUtils.isValidHost("192.168.1.50:80"))
        assertTrue(IntegrityUtils.isValidHost("10.86.1.240:8080"))
        assertTrue(IntegrityUtils.isValidHost("0.0.0.0:1"))
        assertTrue(IntegrityUtils.isValidHost("255.255.255.255:65535"))
    }

    @Test
    fun isValidHost_invalidOctetsOrFormat_returnsFalse() {
        assertFalse(IntegrityUtils.isValidHost(""))
        assertFalse(IntegrityUtils.isValidHost("999.999.999.999"))
        assertFalse(IntegrityUtils.isValidHost("256.0.0.1"))
        assertFalse(IntegrityUtils.isValidHost("192.168.1"))
        assertFalse(IntegrityUtils.isValidHost("..."))
        assertFalse(IntegrityUtils.isValidHost("172.20.10.5:0"))
        assertFalse(IntegrityUtils.isValidHost("172.20.10.5:65536"))
        assertFalse(IntegrityUtils.isValidHost("172.20.10.5:70000"))
        assertFalse(IntegrityUtils.isValidHost("http://172.20.10.5"))
    }
}