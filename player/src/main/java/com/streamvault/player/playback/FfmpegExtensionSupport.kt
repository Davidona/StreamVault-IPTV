package com.streamvault.player.playback

import android.os.Handler
import androidx.annotation.VisibleForTesting
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import com.streamvault.domain.model.DecoderMode

internal data class FfmpegExtensionAvailability(
    val available: Boolean,
    val version: String?
)

internal data class FfmpegAudioFallbackRequest(
    val requestedMode: DecoderMode,
    val extensionAvailable: Boolean,
    val supportedMimeTypes: List<String>,
    val fallbackMode: DecoderMode?
)

/**
 * Single source of truth for the FFmpeg audio fallback decision. A positive answer makes the engine
 * re-prepare the stream, which reconnects to the provider; that is accepted for audio-codec failures
 * because the alternative is playback without audio.
 */
internal fun shouldAttemptFfmpegAudioFallback(request: FfmpegAudioFallbackRequest): Boolean {
    if (request.requestedMode != DecoderMode.AUTO) return false
    if (!request.extensionAvailable) return false
    if (request.fallbackMode != DecoderMode.SOFTWARE) return false
    return request.supportedMimeTypes.isNotEmpty()
}

@UnstableApi
internal class FfmpegExtensionSupport(
    private val reflectiveLibrary: ReflectiveFfmpegLibrary = ReflectiveFfmpegLibrary(),
    private val audioRendererFactory: (Handler, AudioRendererEventListener, AudioSink) -> Renderer? =
        ::createReflectiveFfmpegAudioRenderer
) {
    /** The bundled FFmpeg audio renderer on [audioSink], or null when it is not packaged. */
    fun createAudioRenderer(
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        audioSink: AudioSink
    ): Renderer? = audioRendererFactory(eventHandler, eventListener, audioSink)

    fun availability(): FfmpegExtensionAvailability = reflectiveLibrary.availability()

    fun supportsFormat(mimeType: String?): Boolean = reflectiveLibrary.supportsFormat(mimeType)

    fun supportedAudioMimeTypes(mimeTypes: Collection<String>): List<String> =
        mimeTypes
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinct()
            .filter(::supportsFormat)
}

@UnstableApi
private fun createReflectiveFfmpegAudioRenderer(
    eventHandler: Handler,
    eventListener: AudioRendererEventListener,
    audioSink: AudioSink
): Renderer? = runCatching {
    Class.forName("androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer")
        .getConstructor(Handler::class.java, AudioRendererEventListener::class.java, AudioSink::class.java)
        .newInstance(eventHandler, eventListener, audioSink) as Renderer
}.getOrNull()

@UnstableApi
internal class ReflectiveFfmpegLibrary(
    @get:VisibleForTesting
    internal val libraryClassProvider: () -> Class<*>? = {
        runCatching { Class.forName(FFMPEG_LIBRARY_CLASS_NAME) }.getOrNull()
    }
) {
    fun availability(): FfmpegExtensionAvailability {
        val libraryClass = libraryClassProvider() ?: return FfmpegExtensionAvailability(false, null)
        val available = invokeBooleanStatic(libraryClass, "isAvailable") ?: return FfmpegExtensionAvailability(false, null)
        val version = if (available) invokeStringStatic(libraryClass, "getVersion") else null
        return FfmpegExtensionAvailability(available = available, version = version)
    }

    fun supportsFormat(mimeType: String?): Boolean {
        if (mimeType.isNullOrBlank()) return false
        val libraryClass = libraryClassProvider() ?: return false
        val normalizedMimeType = mimeType.trim()
        return invokeBooleanStatic(
            clazz = libraryClass,
            methodName = "supportsFormat",
            parameterTypes = arrayOf(String::class.java, String::class.java),
            args = arrayOf(normalizedMimeType, null)
        ) ?: invokeBooleanStatic(libraryClass, "supportsFormat", normalizedMimeType) ?: false
    }

    private fun invokeBooleanStatic(clazz: Class<*>, methodName: String, vararg args: Any): Boolean? =
        runCatching {
            val parameterTypes = args.map { it::class.java }.toTypedArray()
            clazz.getMethod(methodName, *parameterTypes).invoke(null, *args) as? Boolean
        }.getOrNull()

    private fun invokeBooleanStatic(
        clazz: Class<*>,
        methodName: String,
        parameterTypes: Array<Class<*>>,
        args: Array<Any?>
    ): Boolean? =
        runCatching {
            clazz.getMethod(methodName, *parameterTypes).invoke(null, *args) as? Boolean
        }.getOrNull()

    private fun invokeStringStatic(clazz: Class<*>, methodName: String): String? =
        runCatching {
            clazz.getMethod(methodName).invoke(null) as? String
        }.getOrNull()

    private companion object {
        private const val FFMPEG_LIBRARY_CLASS_NAME = "androidx.media3.decoder.ffmpeg.FfmpegLibrary"
    }
}
