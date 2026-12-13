package com.streamvault.data.remote.stalker

import java.security.MessageDigest
import java.util.Locale

/**
 * Device identity values derived from a MAC address.
 *
 * These follow the de-facto conventions of third-party MAG clients (STB Emu, IPTVnator and
 * similar apps), which many portals accept in place of a genuine set-top box identity. They
 * are NOT values produced by real MAG firmware: genuine boxes read the serial number and
 * device IDs from their hardware and compute `hw_version_2` with a firmware-internal
 * function. Because portals that enforce device-ID validation pin the first non-empty
 * identity to the MAC, these values are deterministic so the same identity is sent every time.
 */
internal data class StalkerDerivedIdentity(
    val serialNumber: String,
    val deviceId: String,
    val deviceId2: String,
    val hardwareHash: String
)

/** Returns the MAC in uppercase colon form (`00:1A:79:12:34:56`), or null if it is not 12 hex digits. */
internal fun normalizeStalkerMac(raw: String): String? {
    val digits = raw.filter { it != ':' && it != '-' && it != '.' && !it.isWhitespace() }
    if (digits.length != 12 || digits.any { Character.digit(it, 16) < 0 }) return null
    return digits.uppercase(Locale.ROOT).chunked(2).joinToString(":")
}

/** Derives the identity for [mac], or null when [mac] is not a valid 12-digit hexadecimal MAC. */
internal fun deriveStalkerIdentity(mac: String): StalkerDerivedIdentity? {
    val normalized = normalizeStalkerMac(mac) ?: return null
    return StalkerDerivedIdentity(
        serialNumber = digestHex("MD5", normalized).substring(0, 13).uppercase(Locale.ROOT),
        deviceId = digestHex("SHA-256", normalized).uppercase(Locale.ROOT),
        deviceId2 = digestHex("SHA-256", normalized + "stalker").uppercase(Locale.ROOT),
        hardwareHash = digestHex("SHA-1", normalized)
    )
}

private fun digestHex(algorithm: String, value: String): String =
    MessageDigest.getInstance(algorithm)
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
