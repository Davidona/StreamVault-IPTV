package com.streamvault.data.network.dns

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.streamvault.domain.network.PrivateDnsController
import com.streamvault.domain.network.PrivateDnsEffectiveState
import com.streamvault.domain.network.PrivateDnsEndpoints
import com.streamvault.domain.network.PrivateDnsMode
import com.streamvault.domain.network.PrivateDnsSettings
import com.streamvault.domain.network.PrivateDnsTestOutcome
import com.streamvault.domain.network.PrivateDnsTestResult
import com.streamvault.domain.network.SystemPrivateDnsSnapshot
import com.streamvault.domain.util.BoundedExpiringCache
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Dns

/**
 * The app-wide OkHttp [Dns] (API clients, Media3, Coil and auxiliary clients).
 *
 * By default ([PrivateDnsMode.SYSTEM_OS]) every lookup goes straight to Android with no caching or
 * other change, so Android's own Private DNS keeps applying exactly as before. Only when the user
 * picks a custom DoH or DoT server in Settings are lookups sent to that server, for StreamVault only.
 */
@Singleton
class UniversalPrivateDnsResolver private constructor(
    private val appContext: Context?,
    private val systemDetector: PrivateDnsSystemDetector?,
    private val detectorOverride: (() -> SystemPrivateDnsSnapshot)?,
    private val dotClient: DoTClient,
    private val dohClient: DoHClient,
    private val systemDns: Dns,
    private val nowMs: () -> Long,
    private val settingsLoadTimeoutMs: Long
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
        nowMs = ::monotonicMillis,
        settingsLoadTimeoutMs = SETTINGS_LOAD_TIMEOUT_MS
    )

    internal constructor(
        detectSystem: () -> SystemPrivateDnsSnapshot,
        dotClient: DoTClient = DoTClient(),
        dohClient: DoHClient = DoHClient(),
        systemDns: Dns = Dns.SYSTEM,
        nowMs: () -> Long = ::monotonicMillis
    ) : this(
        appContext = null,
        systemDetector = null,
        detectorOverride = detectSystem,
        dotClient = dotClient,
        dohClient = dohClient,
        systemDns = systemDns,
        nowMs = nowMs,
        settingsLoadTimeoutMs = 0L
    )

    private data class CachedResolution(val addresses: List<InetAddress>, val expiresAtMs: Long)

    private data class LookupOutcome(val addresses: List<InetAddress>, val ttlSeconds: Long)

    /** The server answered that the name does not exist; never retried through Android's DNS. */
    private class NegativeAnswerException(hostname: String) : UnknownHostException("No address for $hostname")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val storeDispatcher by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "PrivateDnsSettings").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    }
    private val cache = BoundedExpiringCache<String, CachedResolution>(
        maxEntries = MAX_CACHE_ENTRIES,
        ttlMillis = MAX_CACHE_TTL_MS,
        clock = nowMs
    )

    private val dataStore: DataStore<Preferences>? by lazy {
        val ctx = appContext ?: return@lazy null
        PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            // Own thread: lookups on shared IO threads may wait for this store at start-up.
            scope = CoroutineScope(storeDispatcher + SupervisorJob()),
            produceFile = { ctx.preferencesDataStoreFile(DATASTORE_NAME) }
        )
    }
    private val writeLock = Mutex()
    private val loadStarted = AtomicBoolean(false)
    private val settingsLoaded = CountDownLatch(if (appContext == null) 0 else 1)

    private val _systemSnapshot = MutableStateFlow(SystemPrivateDnsSnapshot())
    override val systemSnapshot: StateFlow<SystemPrivateDnsSnapshot> = _systemSnapshot.asStateFlow()

    private val _settings = MutableStateFlow(PrivateDnsSettings())
    override val settings: StateFlow<PrivateDnsSettings> = _settings.asStateFlow()

    private val _effectiveState = MutableStateFlow(computeEffectiveState(_settings.value, _systemSnapshot.value))
    override val effectiveState: StateFlow<PrivateDnsEffectiveState> = _effectiveState.asStateFlow()

    /** While a custom server keeps failing, non-strict lookups go to Android without waiting on it again. */
    @Volatile
    private var endpointFailedUntilMs: Long = 0L

    @Volatile
    private var observerHandle: AutoCloseable? = null

    /** Reads saved settings in the background. Safe to call more than once; lookups wait briefly for it. */
    fun loadSettings() {
        if (!loadStarted.compareAndSet(false, true)) return
        CoroutineScope(SupervisorJob() + storeDispatcher).launch {
            try {
                loadPersistedSettings()
            } finally {
                settingsLoaded.countDown()
            }
        }
    }

    override fun startMonitoring() {
        loadSettings()
        scope.launch { refreshSystemDetection() }
        val detector = systemDetector ?: return
        synchronized(this) {
            if (observerHandle == null) {
                observerHandle = detector.registerObservers { scope.launch { refreshSystemDetection() } }
            }
        }
    }

    override fun stopMonitoring() {
        synchronized(this) {
            observerHandle?.let { handle -> runCatching { handle.close() } }
            observerHandle = null
        }
    }

    override fun refreshSystemDetection(): SystemPrivateDnsSnapshot {
        val snapshot = detectorOverride?.invoke() ?: systemDetector?.detect() ?: SystemPrivateDnsSnapshot()
        _systemSnapshot.value = snapshot
        _effectiveState.value = computeEffectiveState(_settings.value, snapshot)
        return snapshot
    }

    override suspend fun updateSettings(transform: (PrivateDnsSettings) -> PrivateDnsSettings) {
        writeLock.withLock {
            val updated = sanitize(transform(_settings.value))
            applySettings(updated)
            persistSettings(updated)
        }
    }

    /** Applies restored backup values the same way the settings screen would. */
    suspend fun restoreFromBackup(values: Map<String, String>) {
        if (BACKUP_KEYS.none(values::containsKey)) return
        updateSettings { current ->
            current.copy(
                mode = values[BACKUP_KEY_MODE]?.let(PrivateDnsMode::fromStorage) ?: current.mode,
                customHostname = values[BACKUP_KEY_HOSTNAME] ?: current.customHostname,
                customDohUrl = values[BACKUP_KEY_DOH_URL] ?: current.customDohUrl,
                strictFailClosed = values[BACKUP_KEY_STRICT]?.toBooleanStrictOrNull() ?: current.strictFailClosed
            )
        }
    }

    /** Current settings as backup key/values. */
    suspend fun backupValues(): Map<String, String> {
        awaitSettings()
        val value = _settings.value
        return mapOf(
            BACKUP_KEY_MODE to value.mode.name,
            BACKUP_KEY_HOSTNAME to value.customHostname,
            BACKUP_KEY_DOH_URL to value.customDohUrl,
            BACKUP_KEY_STRICT to value.strictFailClosed.toString()
        )
    }

    override suspend fun test(settings: PrivateDnsSettings): PrivateDnsTestResult = withContext(Dispatchers.IO) {
        val candidate = sanitize(settings)
        val state = computeEffectiveState(candidate, _systemSnapshot.value)
        if (candidate.mode != PrivateDnsMode.SYSTEM_OS && !state.isPrivateDnsRoutingActive) {
            return@withContext PrivateDnsTestResult(PrivateDnsTestOutcome.INVALID_ENDPOINT)
        }
        val started = nowMs()
        val ok = runCatching {
            if (candidate.mode == PrivateDnsMode.SYSTEM_OS) {
                systemDns.lookup(TEST_HOSTNAME).isNotEmpty()
            } else {
                queryEncrypted(TEST_HOSTNAME, state).addresses.isNotEmpty()
            }
        }.getOrDefault(false)
        PrivateDnsTestResult(
            outcome = if (ok) PrivateDnsTestOutcome.WORKING else PrivateDnsTestOutcome.UNREACHABLE,
            elapsedMs = (nowMs() - started).coerceAtLeast(0L)
        )
    }

    override fun lookup(hostname: String): List<InetAddress> {
        awaitSettingsBlocking()
        val state = _effectiveState.value
        // Default path: Android resolves exactly as it would without this class.
        if (!state.isPrivateDnsRoutingActive) return systemDns.lookup(hostname)

        val cleanHost = hostname.trim().trimEnd('.')
        if (cleanHost.isEmpty()) throw UnknownHostException("Empty hostname")
        if (isIpLiteral(cleanHost) || isLocalName(cleanHost)) {
            return systemDns.lookup(cleanHost)
        }

        val cacheKey = "${state.activeMode.name}|${state.activeEndpoint.orEmpty()}|${cleanHost.lowercase()}"
        val now = nowMs()
        cache.get(cacheKey)?.let { cached ->
            if (now < cached.expiresAtMs) return cached.addresses
            cache.remove(cacheKey)
        }

        val resolved = resolveEncrypted(cleanHost, state)
        cache.put(cacheKey, CachedResolution(resolved.addresses, now + resolved.ttlSeconds * 1000L))
        return resolved.addresses
    }

    private fun resolveEncrypted(hostname: String, state: PrivateDnsEffectiveState): LookupOutcome {
        if (!state.strictFailClosed && nowMs() < endpointFailedUntilMs) {
            return LookupOutcome(systemDns.lookup(hostname), FALLBACK_CACHE_TTL_SECONDS)
        }
        return try {
            queryEncrypted(hostname, state).also { endpointFailedUntilMs = 0L }
        } catch (negative: NegativeAnswerException) {
            // The resolver answered; a filtering service blocking a name must not be bypassed.
            endpointFailedUntilMs = 0L
            throw negative
        } catch (failure: IOException) {
            if (state.strictFailClosed) {
                throw UnknownHostException("Secure DNS is unavailable and fallback is blocked for $hostname").apply {
                    initCause(failure)
                }
            }
            endpointFailedUntilMs = nowMs() + ENDPOINT_BACKOFF_MS
            LookupOutcome(systemDns.lookup(hostname), FALLBACK_CACHE_TTL_SECONDS)
        }
    }

    private fun queryEncrypted(hostname: String, state: PrivateDnsEffectiveState): LookupOutcome {
        val endpoint = state.activeEndpoint ?: throw IOException("No secure DNS server configured")
        val types = listOf(DnsWireCodec.TYPE_A, DnsWireCodec.TYPE_AAAA)
        val answers = try {
            when (state.activeMode) {
                PrivateDnsMode.CUSTOM_DOH -> dohClient.queryAll(hostname, endpoint, types)
                PrivateDnsMode.CUSTOM_DOT -> dotClient.queryAll(hostname, endpoint, types)
                PrivateDnsMode.SYSTEM_OS -> throw IOException("System mode does not use a secure DNS server")
            }
        } catch (e: RuntimeException) {
            throw IOException("Secure DNS lookup failed", e)
        }

        val v4 = answers[DnsWireCodec.TYPE_A]?.addresses.orEmpty().filterIsInstance<Inet4Address>()
        val v6 = answers[DnsWireCodec.TYPE_AAAA]?.addresses.orEmpty().filterIsInstance<Inet6Address>()
        if (v4.isEmpty() && v6.isEmpty()) {
            val allNegative = types.all { answers[it]?.isNegativeAnswer == true }
            if (allNegative || answers.values.any { it.rcode == DnsWireCodec.RCODE_NXDOMAIN }) {
                throw NegativeAnswerException(hostname)
            }
            throw IOException("Secure DNS server returned no usable answer for $hostname")
        }
        val ttl = listOfNotNull(
            answers[DnsWireCodec.TYPE_A]?.minTtlSeconds?.takeIf { v4.isNotEmpty() },
            answers[DnsWireCodec.TYPE_AAAA]?.minTtlSeconds?.takeIf { v6.isNotEmpty() }
        ).minOrNull() ?: FALLBACK_CACHE_TTL_SECONDS
        // IPv4 first: OkHttp 4 tries addresses in order without Happy Eyeballs, and Android only
        // returns AAAA records on networks with IPv6, which this resolver cannot know per lookup.
        return LookupOutcome(v4 + v6, ttl)
    }

    private fun computeEffectiveState(
        currentSettings: PrivateDnsSettings,
        snapshot: SystemPrivateDnsSnapshot
    ): PrivateDnsEffectiveState {
        val endpoint = when (currentSettings.mode) {
            PrivateDnsMode.CUSTOM_DOH -> currentSettings.customDohUrl.trim()
                .takeIf(PrivateDnsEndpoints::isValidDohUrl)
            PrivateDnsMode.CUSTOM_DOT -> currentSettings.customHostname.trim().trimEnd('.')
                .takeIf(PrivateDnsEndpoints::isValidHostname)
            PrivateDnsMode.SYSTEM_OS -> null
        }
        return PrivateDnsEffectiveState(
            activeMode = currentSettings.mode,
            activeEndpoint = endpoint,
            isPrivateDnsRoutingActive = endpoint != null,
            strictFailClosed = currentSettings.strictFailClosed && endpoint != null,
            systemSnapshot = snapshot
        )
    }

    private fun sanitize(value: PrivateDnsSettings): PrivateDnsSettings = value.copy(
        customHostname = value.customHostname.trim().take(MAX_ENDPOINT_CHARS),
        customDohUrl = value.customDohUrl.trim().take(MAX_ENDPOINT_CHARS)
    )

    private fun applySettings(value: PrivateDnsSettings) {
        _settings.value = value
        cache.clear()
        endpointFailedUntilMs = 0L
        _effectiveState.value = computeEffectiveState(value, _systemSnapshot.value)
    }

    private fun awaitSettingsBlocking() {
        if (settingsLoaded.count == 0L) return
        loadSettings()
        runCatching { settingsLoaded.await(settingsLoadTimeoutMs, TimeUnit.MILLISECONDS) }
    }

    private suspend fun awaitSettings() {
        if (settingsLoaded.count == 0L) return
        loadSettings()
        withContext(Dispatchers.IO) { awaitSettingsBlocking() }
    }

    private suspend fun loadPersistedSettings() {
        val store = dataStore ?: return
        val prefs = runCatching { store.data.first() }.getOrNull() ?: return
        writeLock.withLock {
            applySettings(
                PrivateDnsSettings(
                    mode = PrivateDnsMode.fromStorage(prefs[KEY_MODE]),
                    customHostname = prefs[KEY_CUSTOM_HOST].orEmpty(),
                    customDohUrl = prefs[KEY_CUSTOM_DOH_URL].orEmpty(),
                    strictFailClosed = prefs[KEY_STRICT_FAIL_CLOSED] ?: false
                )
            )
        }
    }

    private suspend fun persistSettings(value: PrivateDnsSettings) {
        val store = dataStore ?: return
        store.edit { prefs ->
            prefs[KEY_MODE] = value.mode.name
            prefs[KEY_CUSTOM_HOST] = value.customHostname
            prefs[KEY_CUSTOM_DOH_URL] = value.customDohUrl
            prefs[KEY_STRICT_FAIL_CLOSED] = value.strictFailClosed
        }
    }

    /**
     * Names only the local network can resolve (`nas`, `jellyfin.lan`). A public server answers
     * "no such name" for them, which is never retried through Android's DNS.
     */
    private fun isLocalName(host: String): Boolean =
        !host.contains('.') || LOCAL_SUFFIXES.any { host.endsWith(it, ignoreCase = true) }

    private fun isIpLiteral(host: String): Boolean = IPV4_REGEX.matches(host) || host.contains(':')

    companion object {
        const val BACKUP_KEY_MODE = "privateDnsMode"
        const val BACKUP_KEY_HOSTNAME = "privateDnsHostname"
        const val BACKUP_KEY_DOH_URL = "privateDnsDohUrl"
        const val BACKUP_KEY_STRICT = "privateDnsStrictFailClosed"
        val BACKUP_KEYS = listOf(BACKUP_KEY_MODE, BACKUP_KEY_HOSTNAME, BACKUP_KEY_DOH_URL, BACKUP_KEY_STRICT)

        private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".home.arpa", ".internal")

        private const val DATASTORE_NAME = "private_dns_preferences"
        private const val MAX_CACHE_ENTRIES = 512
        private const val MAX_CACHE_TTL_MS = 3_600_000L
        private const val FALLBACK_CACHE_TTL_SECONDS = 30L
        private const val ENDPOINT_BACKOFF_MS = 30_000L
        private const val SETTINGS_LOAD_TIMEOUT_MS = 2_000L
        private const val MAX_ENDPOINT_CHARS = 512
        private const val TEST_HOSTNAME = "example.com"
        private val IPV4_REGEX = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

        private val KEY_MODE = stringPreferencesKey("private_dns_mode")
        private val KEY_CUSTOM_HOST = stringPreferencesKey("private_dns_custom_host")
        private val KEY_CUSTOM_DOH_URL = stringPreferencesKey("private_dns_custom_doh_url")
        private val KEY_STRICT_FAIL_CLOSED = booleanPreferencesKey("private_dns_strict_fail_closed")

        private fun monotonicMillis(): Long = System.nanoTime() / 1_000_000L
    }
}
