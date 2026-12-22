package com.streamvault.player.streamcheck

import android.graphics.SurfaceTexture
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CompletableDeferred

/**
 * A video output nobody sees. Every decoded frame is consumed; a few per second are scaled down, read back and
 * passed to [onFrame] on the sampler's own thread.
 *
 * It uses a SurfaceTexture, the same path as a TextureView, because every device that can play video supports it.
 */
@OptIn(UnstableApi::class)
internal class OffscreenFrameSampler(private val onFrame: (black: Boolean, atMs: Long) -> Unit) {
    private val thread = HandlerThread("stream-check-frames").apply { start() }
    private val handler = Handler(thread.looper)
    private val pixels = ByteBuffer.allocateDirect(WIDTH * HEIGHT * 4).order(ByteOrder.nativeOrder())
    private val textureTransform = FloatArray(16)
    private var gl: GlState? = null
    private var lastSampleAtMs = 0L

    private class GlState(
        val display: android.opengl.EGLDisplay,
        val context: android.opengl.EGLContext,
        val eglSurface: android.opengl.EGLSurface,
        val program: GlProgram,
        val videoTexture: Int,
        val outputTexture: Int,
        val framebuffer: Int,
        val surfaceTexture: SurfaceTexture,
        val surface: Surface
    )

    /** The surface to decode into, or null when this device cannot set one up. */
    suspend fun open(): Surface? {
        val opened = CompletableDeferred<Surface?>()
        handler.post {
            opened.complete(
                runCatching { createGl().also { gl = it }.surface }
                    .onFailure { Log.w(TAG, "frame sampling unavailable: ${it.message}") }
                    .getOrNull()
            )
        }
        return opened.await()
    }

    /** Call after the player let go of the surface. */
    fun close() {
        handler.post {
            gl?.let(::releaseGl)
            gl = null
        }
        thread.quitSafely()
    }

    private fun createGl(): GlState {
        val display = GlUtil.getDefaultEglDisplay()
        val context = GlUtil.createEglContext(display)
        val eglSurface = GlUtil.createFocusedPlaceholderEglSurface(context, display)
        val program = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        val videoTexture = GlUtil.createExternalTexture()
        val outputTexture = GlUtil.createTexture(WIDTH, HEIGHT, /* useHighPrecisionColorComponents= */ false)
        val framebuffer = GlUtil.createFboForTexture(outputTexture)
        program.setBufferAttribute(
            "aPosition",
            GlUtil.getNormalizedCoordinateBounds(),
            GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
        )
        val surfaceTexture = SurfaceTexture(videoTexture)
        surfaceTexture.setOnFrameAvailableListener({ onFrameAvailable() }, handler)
        return GlState(
            display, context, eglSurface, program, videoTexture, outputTexture, framebuffer,
            surfaceTexture, Surface(surfaceTexture)
        )
    }

    private fun onFrameAvailable() {
        val state = gl ?: return
        runCatching {
            // Always taken, or the decoder runs out of output buffers.
            state.surfaceTexture.updateTexImage()
            val now = SystemClock.elapsedRealtime()
            if (now - lastSampleAtMs < SAMPLE_INTERVAL_MS) return
            lastSampleAtMs = now
            readFrame(state)
            onFrame(isUniformlyBlack(pixels, WIDTH * HEIGHT), now)
        }.onFailure { Log.w(TAG, "frame skipped: ${it.message}") }
    }

    private fun readFrame(state: GlState) {
        state.surfaceTexture.getTransformMatrix(textureTransform)
        GlUtil.focusFramebufferUsingCurrentContext(state.framebuffer, WIDTH, HEIGHT)
        state.program.use()
        state.program.setSamplerTexIdUniform("uTexture", state.videoTexture, /* texUnitIndex= */ 0)
        state.program.setFloatsUniform("uTextureTransform", textureTransform)
        state.program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        pixels.clear()
        GLES20.glReadPixels(0, 0, WIDTH, HEIGHT, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        // A failed read leaves zeros, which would look like a black frame.
        GlUtil.checkGlError()
    }

    private fun releaseGl(state: GlState) {
        runCatching {
            state.surfaceTexture.setOnFrameAvailableListener(null)
            state.surface.release()
            state.surfaceTexture.release()
            state.program.delete()
            GlUtil.deleteFbo(state.framebuffer)
            GlUtil.deleteTexture(state.outputTexture)
            GlUtil.deleteTexture(state.videoTexture)
            GlUtil.destroyEglSurface(state.display, state.eglSurface)
            GlUtil.destroyEglContext(state.display, state.context)
        }.onFailure { Log.w(TAG, "frame sampler release: ${it.message}") }
    }

    private companion object {
        const val TAG = "StreamCheckFrames"

        // Large enough that a small channel logo on a black picture still covers many pixels.
        const val WIDTH = 320
        const val HEIGHT = 180
        const val SAMPLE_INTERVAL_MS = 250L

        const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            uniform mat4 uTextureTransform;
            varying vec2 vTextureCoord;
            void main() {
                gl_Position = aPosition;
                vec4 coord = vec4(aPosition.x * 0.5 + 0.5, aPosition.y * 0.5 + 0.5, 0.0, 1.0);
                vTextureCoord = (uTextureTransform * coord).xy;
            }
        """
        const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES uTexture;
            varying vec2 vTextureCoord;
            void main() {
                gl_FragColor = vec4(texture2D(uTexture, vTextureCoord).rgb, 1.0);
            }
        """
    }
}
