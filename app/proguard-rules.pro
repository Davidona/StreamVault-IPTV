# StreamVault ProGuard Rules
# ============================================================

# ── Kotlin ──────────────────────────────────────────────────
-dontwarn kotlin.**
-keep class kotlin.Metadata { *; }

# ── Hilt / Dagger ───────────────────────────────────────────
-keepclasseswithmembers class * {
    @dagger.* <methods>;
}
-keep class dagger.hilt.** { *; }
-keep class javax.inject.** { *; }
-keep class * extends dagger.hilt.android.internal.managers.ViewComponentManager$FragmentContextWrapper { *; }

# ── Retrofit / OkHttp ───────────────────────────────────────
-keepattributes Signature
-keepattributes *Annotation*
# SEC-H02: Only keep what Retrofit actually requires — interface methods & response types.
-keep,allowobfuscation interface retrofit2.Call
-keep,allowobfuscation interface retrofit2.Callback
-keep,allowobfuscation,allowshrinking class retrofit2.Response
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-dontwarn retrofit2.**
-keepclassmembers,allowobfuscation class * {
    @retrofit2.http.* <methods>;
}
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keepnames class okhttp3.internal.platform.**
-keepnames class okhttp3.internal.tls.**

# ── GSON ────────────────────────────────────────────────────
-keepattributes Signature
-keepattributes EnclosingMethod
-keep class com.google.gson.** { *; }
-keep class * implements com.google.gson.TypeAdapterFactory
-keep class * implements com.google.gson.JsonSerializer
-keep class * implements com.google.gson.JsonDeserializer
# Keep fields that GSON accesses via reflection
-keepclassmembers class com.streamvault.data.remote.** { <fields>; }
# OAuth records must retain their schema and reflective constructors across releases.
-keep class com.streamvault.data.trakt.TraktTokens { *; }
-keep class com.streamvault.data.trakt.TraktPendingLogin { *; }
-keep class com.streamvault.data.trakt.TraktDeviceCode { *; }
-keep class com.streamvault.data.trakt.TraktPendingDevice { *; }
-keep class com.streamvault.data.trakt.TraktStoredSession { *; }

# Encrypted webhook configuration/outbox uses Gson. Preserve its persisted field
# and enum names across minified updates, plus the worker restored by WorkManager.
-keep class com.streamvault.domain.playback.events.** { *; }
-keep class com.streamvault.data.webhook.StoredWebhooks { *; }
-keep class com.streamvault.data.webhook.PendingWebhook { *; }
-keep class com.streamvault.data.webhook.PlaybackWebhookRecoveryWorker { *; }

# ── Room ────────────────────────────────────────────────────
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# ── Domain models (serialized by GSON / passed across modules) ──
-keep class com.streamvault.domain.model.** { *; }
-keep class com.streamvault.domain.manager.BackupData { *; }
-keep class com.streamvault.domain.manager.ProviderBackupSnapshot { *; }
-keep class com.streamvault.domain.manager.PortableProviderPreferencesBackup { *; }
-keep class com.streamvault.domain.manager.PortablePlaybackQualityPreferenceBackup { *; }
-keep class com.streamvault.domain.manager.BackupProviderReference { *; }
-keep class com.streamvault.domain.manager.PortableCategoryReference { *; }
-keep class com.streamvault.domain.manager.PortableVirtualGroupReference { *; }
-keep class com.streamvault.domain.manager.PortableChannelReference { *; }
-keep class com.streamvault.domain.manager.ProtectedCategoryBackup { *; }
-keep class com.streamvault.domain.manager.ScheduledRecordingBackup { *; }
# Gson reads backup DTO fields reflectively. Keep every portable and *Backup wire
# type's field names stable; the importer still accepts compact aliases emitted by
# older minified releases.
-keep class com.streamvault.domain.manager.Portable* { *; }
-keep class com.streamvault.domain.manager.*Backup { *; }
-keep class com.streamvault.domain.manager.ProviderCredentials { *; }
-keep class com.streamvault.domain.settings.VodTrackPreference { *; }
-keep class com.streamvault.domain.settings.VodTrackPreferences { *; }
# Gson stores these in DataStore, backups and the restore ledger. Obfuscated field or enum
# constant names would change with the R8 mapping and silently reset or swap values.
-keep class com.streamvault.domain.sync.AutomaticSyncSettings { *; }
-keep class com.streamvault.domain.sync.AutomaticSyncStatus { *; }
-keep class com.streamvault.domain.sync.AutomaticSyncConfiguration { *; }
-keep enum com.streamvault.domain.sync.AutomaticSyncOutcome { *; }
-keep enum com.streamvault.domain.sync.RefreshSection { *; }
-keep class com.streamvault.domain.settings.PlaybackQualityPreferences { *; }
-keep class com.streamvault.domain.settings.PlaybackQualityLimit { *; }
-keep enum com.streamvault.domain.settings.PlaybackQualityProfile { *; }
-keep class com.streamvault.data.manager.BackupManagerImpl$ReplaceScopePayload { *; }
-keep class com.streamvault.data.manager.PendingBackupRestoreCoordinator$ReplaceScopePayload { *; }
# The restore job id is hashed from gson.toJson(plan), and pending provider edits are persisted
# as a Gson envelope. Obfuscated names would change the hash / break decoding between releases.
-keep class com.streamvault.domain.manager.BackupImportPlan { *; }
-keep enum com.streamvault.domain.manager.BackupConflictStrategy { *; }
-keep class com.streamvault.data.provider.ProviderConfigRevisionEnvelope { *; }
-keep class com.streamvault.data.local.entity.** { *; }
-keep class com.streamvault.data.remote.xtream.model.** { *; }

# ── Security / TLS ──────────────────────────────────────────
-keepnames class com.streamvault.data.security.CredentialCrypto
-keepclassmembers class com.streamvault.data.security.CredentialCrypto {
    <fields>;
    <methods>;
}

# ── Media3 / ExoPlayer ─────────────────────────────────────
# SEC-H01: Media3 ships its own consumer-proguard-rules.pro inside the AAR — no need
# for a broad keep here. Only explicitly keep classes loaded via reflection that the
# AAR rules don't cover (e.g., extension renderers resolved at runtime).
-keep class androidx.media3.exoplayer.DefaultRenderersFactory { *; }
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-dontwarn androidx.media3.decoder.ffmpeg.**
-dontwarn androidx.media3.**

# libtorrent4j's generated SWIG wrappers are called from the native JNI library.
-keep class org.libtorrent4j.** { *; }

# ── Coroutines ──────────────────────────────────────────────
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}

# ── Compose ─────────────────────────────────────────────────
-dontwarn androidx.compose.**

# ── Coil (image loading) ───────────────────────────────────
-dontwarn coil3.**

# ── DataStore ───────────────────────────────────────────────
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite {
    <fields>;
}

# ── General ─────────────────────────────────────────────────
-keepattributes SourceFile,LineNumberTable       # Better crash reports
-renamesourcefileattribute SourceFile
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations

# jcifs-ng loads these Bouncy Castle MD4 classes by name during NTLM authentication.
-keepnames class org.bouncycastle.jcajce.provider.digest.MD4
-keep class org.bouncycastle.jcajce.provider.digest.MD4$Mappings { *; }
-keep class org.bouncycastle.jcajce.provider.digest.MD4$Digest { *; }

# SMB3 signing also resolves AES-CMAC through Bouncy Castle's reflective registry.
# Keeping MD4 alone lets NTLM complete but fails later with "Session setup failed".
-keepnames class org.bouncycastle.jcajce.provider.symmetric.AES
-keep class org.bouncycastle.jcajce.provider.symmetric.AES$Mappings { *; }
-keep class org.bouncycastle.jcajce.provider.symmetric.AES$AESCMAC { *; }

# SLF4J's binding is optional; jcifs-ng uses the API without bundling a backend.
-dontwarn org.slf4j.impl.StaticLoggerBinder
