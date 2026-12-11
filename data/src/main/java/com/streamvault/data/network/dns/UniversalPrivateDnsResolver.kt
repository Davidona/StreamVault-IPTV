package com.streamvault.data.network.dns

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.streamvault.domain.network.PrivateDnsController
import com.streamvault.domain.network.PrivateDnsEffectiveState
import com.streamvault.domain.network.PrivateDnsMode
import com.streamvault.domain.network.PrivateDnsSettings
import com.streamvault.domain.network.SystemPrivateDnsSnapshot
import com.streamvault.domain.util.BoundedExpiringCache
import dagger.hilt.android.qualifiers.ApplicationContext
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.Dns

/**
 * Central OkHttp Dns implementation routing HTTP, Media3, Coil, and auxiliary OkHttp traffic
 * through Android's detected Private DNS (DoT) or user-configured DoT/DoH resolver.
 */
@Singleton
class UniversalPrivateDnsResolver private constructor(
    private val appContext: Context?,
    private val systemDetector: PrivateDnsSystemDetector?,
    private val detectorOverride: (() -> SystemPrivateDnsSnapshot)?,
    private val dotClient: DoTClient,
    private val dohClient: DoHClient,
    private val systemDns: Dns,
    private val nowMs: () -> Long
) : Dns, PrivateDnsController {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        systemDetector: PrivateDnsSystemDetector
    ) : this(
        appContext = context,
        systemDetector = systemDetector,
        detectorOverride = null,
        dotClient = DoTClient(),
        dohClient = DoHClient(),
        systemDns = Dns.SYSTEM,
        nowMs = System::currentTimeMillis
    )

    internal constructor(
        detectSystem: () -> SystemPrivateDnsSnapshot,
        dotClient: DoTClient = DoTClient(),
        dohClient: DoHClient = DoHClient(),
        systemDns: Dns = Dns.SYSTEM,
        nowMs: () -> Long = System::currentTimeMillis
    ) : this(
        appContext = null,
        systemDetector = null,
        detectorOverride = detectSystem,
        dotClient = dotClient,
        dohClient = dohClient,
        systemDns = systemDns,
        nowMs = nowMs
    )

    private data class CachedResolution(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long
    ) {
        fun isExpired(nowMs: Long): Boolean = nowMs >= expiresAtMs
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = BoundedExpiringCache<String, CachedResolution>(
        maxEntries = MAX_CACHE_ENTRIES,
        ttlMillis = MAX_CACHE_TTL_MS,
        clock = nowMs
    )

    private val dataStore: DataStore<Preferences>? by lazy {
        val ctx = appContext ?: return@lazy null
        PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            produceFile = { ctx.preferencesDataStoreFile(DATASTORE_NAME) }
        )
    }

    private val _systemSnapshot = MutableStateFlow(readSystemSnapshot())
    override val systemSnapshot: StateFlow<SystemPrivateDnsSnapshot> = _systemSnapshot.asStateFlow()

    private val _settings = MutableStateFlow(PrivateDnsSettings())
    override val settings: StateFlow<PrivateDnsSettings> = _settings.asStateFlow()

    private val _effectiveState = MutableStateFlow(computeEffectiveState(_settings.value, _systemSnapshot.value))
    override val effectiveState: StateFlow<PrivateDnsEffectiveState> = _effectiveState.asStateFlow()

    @Volatile
    private var observerHandle: AutoCloseable? = null

    override fun startMonitoring() {
        refreshSystemDetection()
        scope.launch {
            loadPersistedSettings()
        }
        val detector = systemDetector ?: return
        if (observerHandle == null) {
            observerHandle = detector.registerObservers {
                refreshSystemDetection()
            }
        }
    }

    override fun stopMonitoring() {
        observerHandle?.let { handle ->
            runCatching { handle.close() }
        }
        observerHandle = null
    }

    override fun refreshSystemDetection(): SystemPrivateDnsSnapshot {
        val snapshot = readSystemSnapshot()
        if (_systemSnapshot.value != snapshot) {
            _systemSnapshot.value = snapshot
            cache.clear()
        }
        _effectiveState.value = computeEffectiveState(_settings.value, snapshot)
        return snapshot
    }

    override suspend fun updateSettings(transform: (PrivateDnsSettings) -> PrivateDnsSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        cache.clear()
        _effectiveState.value = computeEffectiveState(updated, _systemSnapshot.value)
        persistSettings(updated)
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val cleanHost = hostname.trim()
        if (cleanHost.isEmpty()) throw UnknownHostException("Empty hostname")
        if (cleanHost.equals("localhost", ignoreCase = true) || isIpLiteral(cleanHost)) {
            return listOf(InetAddress.getByName(cleanHost))
        }

        val state = _effectiveState.value
        val cacheKey = "${state.activeMode.name}|${state.activeEndpoint.orEmpty()}|${cleanHost.lowercase()}"
        val now = nowMs()
        val cached = cache.get(cacheKey)
        if (cached != null && !cached.isExpired(now)) {
            return cached.addresses
        }
        if (cached != null) {
            cache.remove(cacheKey)
        }

        val resolved = resolveWithEffectiveState(cleanHost, state)
        val addresses = resolved.addresses
        if (addresses.isNotEmpty()) {
            cache.put(
                cacheKey,
                CachedResolution(
                    addresses = addresses,
                    expiresAtMs = now + resolved.ttlSeconds * 1000L
                )
            )
            return addresses
        }
        throw UnknownHostException("Unable to resolve host $cleanHost")
    }

    private data class LookupOutcome(
        val addresses: List<InetAddress>,
        val ttlSeconds: Long
    )

    private fun resolveWithEffectiveState(
        hostname: String,
        state: PrivateDnsEffectiveState
    ): LookupOutcome {
        val endpoint = state.activeEndpoint?.trim()?.takeIf { it.isNotEmpty() }
        return when (state.activeMode) {
            PrivateDnsMode.CUSTOM_DOH -> {
                resolveEncrypted(hostname, state.strictFailClosed) {
                    if (endpoint == null) throw UnknownHostException("Missing DoH URL")
                    queryDualStack { recordType -> dohClient.query(hostname, endpoint, recordType) }
                }
            }
            PrivateDnsMode.CUSTOM_DOT -> {
                resolveEncrypted(hostname, state.strictFailClosed) {
                    if (endpoint == null) throw UnknownHostException("Missing DoT hostname")
                    queryDualStack { recordType -> dotClient.query(hostname, endpoint, recordType) }
                }
            }
            PrivateDnsMode.AUTO_DETECTED -> {
                if (endpoint != null && state.isPrivateDnsRoutingActive) {
                    resolveEncrypted(hostname, state.strictFailClosed) {
                        queryDualStack { recordType -> dotClient.query(hostname, endpoint, recordType) }
                    }
                } else {
                    if (state.strictFailClosed) {
                        throw UnknownHostException("Strict fail-closed enabled without active Private DNS for $hostname")
                    }
                    LookupOutcome(systemDns.lookup(hostname), FALLBACK_CACHE_TTL_SECONDS)
                }
            }
            PrivateDnsMode.SYSTEM_OS, PrivateDnsMode.DISABLED -> {
                LookupOutcome(systemDns.lookup(hostname), FALLBACK_CACHE_TTL_SECONDS)
            }
        }
    }

    private fun resolveEncrypted(
        hostname: String,
        strictFailClosed: Boolean,
        block: () -> LookupOutcome
    ): LookupOutcome {
        val attempt = runCatching(block).getOrNull()
        if (attempt != null && attempt.addresses.isNotEmpty()) {
            return attempt
        }
        if (strictFailClosed) {
            throw UnknownHostException("Private DNS strict fail-closed rejected fallback for $hostname")
        }
        return LookupOutcome(systemDns.lookup(hostname), FALLBACK_CACHE_TTL_SECONDS)
    }

    private fun queryDualStack(
        queryFn: (Int) -> DnsWireCodec.DnsWireResponse
    ): LookupOutcome {
        val v4Result = runCatching { queryFn(DnsWireCodec.TYPE_A) }.getOrNull()
        val v6Result = runCatching { queryFn(DnsWireCodec.TYPE_AAAA) }.getOrNull()

        val v6 = v6Result?.addresses.orEmpty().filterIsInstance<Inet6Address>()
        val v4 = v4Result?.addresses.orEmpty().filterIsInstance<Inet4Address>()
        val combined = interleaveIpv6AndIpv4(v6, v4)

        val ttl = listOfNotNull(
            v4Result?.minTtlSeconds?.takeIf { v4.isNotEmpty() },
            v6Result?.minTtlSeconds?.takeIf { v6.isNotEmpty() }
        ).minOrNull() ?: FALLBACK_CACHE_TTL_SECONDS

        return LookupOutcome(combined, ttl)
    }

    private fun interleaveIpv6AndIpv4(
        ipv6: List<Inet6Address>,
        ipv4: List<Inet4Address>
    ): List<InetAddress> {
        val result = ArrayList<InetAddress>(ipv6.size + ipv4.size)
        val max = maxOf(ipv6.size, ipv4.size)
        for (i in 0 until max) {
            if (i < ipv6.size) result.add(ipv6[i])
            if (i < ipv4.size) result.add(ipv4[i])
        }
        return result
    }

    private fun readSystemSnapshot(): SystemPrivateDnsSnapshot =
        detectorOverride?.invoke() ?: systemDetector?.detect() ?: SystemPrivateDnsSnapshot()

    private fun computeEffectiveState(
        currentSettings: PrivateDnsSettings,
        snapshot: SystemPrivateDnsSnapshot
    ): PrivateDnsEffectiveState {
        val mode = if (!currentSettings.userOverridden && snapshot.isActive && !snapshot.hostname.isNullOrBlank()) {
            PrivateDnsMode.AUTO_DETECTED
        } else {
            currentSettings.mode
        }

        val (endpoint, routingActive) = when (mode) {
            PrivateDnsMode.AUTO_DETECTED -> {
                val detected = snapshot.hostname?.takeIf { snapshot.isActive && it.isNotBlank() }
                if (detected != null) detected to true
                else {
                    val customFallback = currentSettings.customHostname.trim().takeIf { it.isNotEmpty() }
                    customFallback to false
                }
            }
            PrivateDnsMode.CUSTOM_DOT -> {
                val host = currentSettings.customHostname.trim().takeIf { it.isNotEmpty() }
                host to (host != null)
            }
            PrivateDnsMode.CUSTOM_DOH -> {
                val url = currentSettings.customDohUrl.trim().takeIf { it.isNotEmpty() }
                url to (url != null)
            }
            PrivateDnsMode.SYSTEM_OS, PrivateDnsMode.DISABLED -> {
                snapshot.hostname to false
            }
        }

        return PrivateDnsEffectiveState(
            activeMode = mode,
            activeEndpoint = endpoint,
            isPrivateDnsRoutingActive = routingActive,
            strictFailClosed = currentSettings.strictFailClosed,
            systemSnapshot = snapshot
        )
    }

    private suspend fun loadPersistedSettings() {
        val store = dataStore ?: return
        val prefs = runCatching { store.data.first() }.getOrNull() ?: return
        val mode = prefs[KEY_MODE]?.let { raw ->
            PrivateDnsMode.entries.firstOrNull { it.name == raw }
        } ?: PrivateDnsMode.AUTO_DETECTED
        val restored = PrivateDnsSettings(
            mode = mode,
            customHostname = prefs[KEY_CUSTOM_HOST].orEmpty(),
            customDohUrl = prefs[KEY_CUSTOM_DOH_URL].orEmpty(),
            strictFailClosed = prefs[KEY_STRICT_FAIL_CLOSED] ?: false,
            userOverridden = prefs[KEY_USER_OVERRIDDEN] ?: false
        )
        _settings.value = restored
        cache.clear()
        _effectiveState.value = computeEffectiveState(restored, _systemSnapshot.value)
    }

    private suspend fun persistSettings(value: PrivateDnsSettings) {
        val store = dataStore ?: return
        runCatching {
            store.edit { prefs ->
                prefs[KEY_MODE] = value.mode.name
                prefs[KEY_CUSTOM_HOST] = value.customHostname
                prefs[KEY_CUSTOM_DOH_URL] = value.customDohUrl
                prefs[KEY_STRICT_FAIL_CLOSED] = value.strictFailClosed
                prefs[KEY_USER_OVERRIDDEN] = value.userOverridden
            }
        }
    }

    private fun isIpLiteral(host: String): Boolean =
        IPV4_REGEX.matches(host) || host.contains(':')

    private companion object {
        const val DATASTORE_NAME = "private_dns_preferences"
        const val MAX_CACHE_ENTRIES = 512
        const val MAX_CACHE_TTL_MS = 3_600_000L
        const val FALLBACK_CACHE_TTL_SECONDS = 30L
        val IPV4_REGEX = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

        val KEY_MODE = stringPreferencesKey("private_dns_mode")
        val KEY_CUSTOM_HOST = stringPreferencesKey("private_dns_custom_host")
        val KEY_CUSTOM_DOH_URL = stringPreferencesKey("private_dns_custom_doh_url")
        val KEY_STRICT_FAIL_CLOSED = booleanPreferencesKey("private_dns_strict_fail_closed")
        val KEY_USER_OVERRIDDEN = booleanPreferencesKey("private_dns_user_overridden")
    }
}
