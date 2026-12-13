package com.fatih.fatixpaint.ui

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import com.fatih.fatixpaint.core.Scene3D
import kotlinx.coroutines.CancellationException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Renders a Scene3D into Bitmaps with transparent background using an EGL pbuffer (no on-screen view). */
object OffscreenGl {

    fun render(
        scene: Scene3D, w: Int, h: Int, count: Int,
        setup: (Int) -> Unit, onProgress: (Float) -> Unit, cancelled: () -> Boolean
    ): List<Bitmap> {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val ver = IntArray(2)
        if (!EGL14.eglInitialize(display, ver, 0, ver, 1)) throw IllegalStateException("EGL init failed")
        val cfgs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        for (stencil in intArrayOf(8, 0)) {
            val attribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16, EGL14.EGL_STENCIL_SIZE, stencil, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE
            )
            EGL14.eglChooseConfig(display, attribs, 0, cfgs, 0, 1, num, 0)
            if (num[0] > 0 && cfgs[0] != null) break
        }
        if (num[0] <= 0 || cfgs[0] == null) throw IllegalStateException("No suitable EGL config")
        val ctx = EGL14.eglCreateContext(display, cfgs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        val surf = EGL14.eglCreatePbufferSurface(display, cfgs[0], intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0)
        val result = ArrayList<Bitmap>()
        try {
            if (!EGL14.eglMakeCurrent(display, surf, surf, ctx)) throw IllegalStateException("EGL make current failed")
            val renderer = SceneRenderer(scene)
            renderer.offscreen = true
            renderer.onSurfaceCreated(null, null)
            renderer.onSurfaceChanged(null, w, h)
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            val ints = IntArray(w * h)
            for (i in 0 until count) {
                if (cancelled()) throw CancellationException("cancelled")
                setup(i)
                renderer.onDrawFrame(null)
                buf.clear()
                GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
                val ib = buf.asIntBuffer()
                for (y in 0 until h) {
                    val src = (h - 1 - y) * w
                    val dst = y * w
                    for (x in 0 until w) {
                        val c = ib.get(src + x)
                        ints[dst + x] = (c and 0xFF00FF00.toInt()) or ((c and 0xFF) shl 16) or ((c shr 16) and 0xFF)
                    }
                }
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.setPixels(ints, 0, w, 0, 0, w, h)
                result.add(bmp)
                onProgress((i + 1).toFloat() / count)
            }
            return result
        } catch (t: Throwable) {
            result.forEach { it.recycle() }
            throw t
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surf)
            EGL14.eglDestroyContext(display, ctx)
            EGL14.eglTerminate(display)
        }
    }
}
