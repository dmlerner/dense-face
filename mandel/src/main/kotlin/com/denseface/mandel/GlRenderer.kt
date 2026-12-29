package com.denseface.mandel

import android.content.Context
import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.cos
import kotlin.math.sin

/**
 * GLES 3.0 Mandelbrot on one EGL surface; must be created, used and released on one thread.
 * [window] null: a pbuffer at the display's native size [w]x[h], read back into a Bitmap per frame (the
 * complication; the governor may render a smaller square in its corner, see [Governor.face]).
 * [window] set: draws straight to that Surface at its size [w]x[h] and swaps (the viewer).
 */
class GlRenderer(
    context: Context,
    private val window: Surface? = null,
    private val w: Int = faceSize(context),
    private val h: Int = w,
    /** Draw the Julia set J(c) (julia.frag; render's cx, cy are c) instead of the Mandelbrot dive. */
    val julia: Boolean = false,
) {
    private val app = context.applicationContext
    private var grey: Boolean? = null
    private var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surf: EGLSurface = EGL14.EGL_NO_SURFACE
    private var prog = 0
    private var tex = 0
    private val px = if (window == null) ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder()) else null
    private val orbit: FloatBuffer = ByteBuffer.allocateDirect(TEX_W * 2 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val loc = HashMap<String, Int>()
    /**
     * The viewer aims at [VIEWER_FPS], so it gets a smaller GPU budget per frame than the complication's
     * 10 fps, and may render below native size to keep it (magic-todo 02mw: 480 px watch).
     */
    val governor = if (window == null) Governor.face(minOf(w, h)) else Governor(
        256, loMs = 1000.0 / VIEWER_FPS * 0.4, hiMs = 1000.0 / VIEWER_FPS * 0.8,
        budgetMs = 1000.0 / VIEWER_FPS, scales = Governor.VIEWER_SCALES,
    )
    private var radius = minOf(w, h) / 2f
    /**
     * Disc radius the glow (distance estimate) is measured against: the old fixed 300 px for the face, so it
     * looks as it did, only sharper; native for the viewer. Fixed, so a scale change doesn't shift the glow.
     */
    private val deRadius = if (window == null) Governor.FACE_MIN_PX / 2f else minOf(w, h) / 2f
    /** Size actually rendered: [w]x[h], or smaller into [fbo] and blitted up to the window. */
    private var rw = w
    private var rh = h
    private var fbo = 0
    private var rbo = 0
    var lastMs = 0.0; private set

    init {
        dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2)
        check(EGL14.eglInitialize(dpy, v, 0, v, 1)) { "eglInitialize" }
        val cfgAttr = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x40 /* ES3 */, EGL14.EGL_SURFACE_TYPE, if (window == null) EGL14.EGL_PBUFFER_BIT else EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE,
        )
        val cfgs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        check(EGL14.eglChooseConfig(dpy, cfgAttr, 0, cfgs, 0, 1, n, 0) && n[0] > 0) { "eglChooseConfig" }
        ctx = EGL14.eglCreateContext(dpy, cfgs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        check(ctx != EGL14.EGL_NO_CONTEXT) { "eglCreateContext" }
        surf = if (window == null) EGL14.eglCreatePbufferSurface(dpy, cfgs[0], intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0)
        else EGL14.eglCreateWindowSurface(dpy, cfgs[0], window, intArrayOf(EGL14.EGL_NONE), 0)
        check(surf != EGL14.EGL_NO_SURFACE) { "eglCreate*Surface" }
        check(EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) { "eglMakeCurrent" }

        val src = context.resources.openRawResource(if (julia) R.raw.julia else R.raw.mandel).bufferedReader().use { it.readText() }
        prog = link(src)
        GLES30.glUseProgram(prog)
        val t = IntArray(1)
        GLES30.glGenTextures(1, t, 0)
        tex = t[0]
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RG32F, TEX_W, 1, 0, GLES30.GL_RG, GLES30.GL_FLOAT, null)
        GLES30.glUniform1i(u("uRef"), 0)
        GLES30.glUniform3f(u("uView"), w / 2f, h / 2f, if (window == null) 1f else -1f)
        GLES30.glUniform1f(u("uRadius"), radius)
        // the viewer has no text over it, so it runs the palette brighter than the face background
        val peak = if (window == null) Palette.PEAK else Palette.VIEWER_PEAK
        GLES30.glUniform4f(u("uCol"), Palette.CYCLE.toFloat(), Palette.FLOOR.toFloat(), peak.toFloat(), Palette.DE_FALLOFF.toFloat())
        setPalette()
        GLES30.glViewport(0, 0, w, h)
        Log.i(TAG, "GL ${w}x$h ${GLES30.glGetString(GLES30.GL_RENDERER)} / ${GLES30.glGetString(GLES30.GL_VERSION)}")
    }

    private fun u(name: String) = loc.getOrPut(name) { GLES30.glGetUniformLocation(prog, name) }

    /** Uploads the colour or greyscale palette (Settings.grey) when it differs from the one in use. */
    private fun setPalette() {
        val g = Settings.grey(app)
        if (g == grey) return
        grey = g
        val stops = Palette.stops(g)
        GLES30.glUniform3fv(u("uPal[0]"), 8, FloatArray(24) { stops[it / 3][it % 3].toFloat() }, 0)
    }

    /**
     * Render at [scale] of the target. Window: below 1 it draws into an RGBA8 renderbuffer of that size and
     * blits it up. Pbuffer: it draws into the bottom-left [rw]x[rh] of the pbuffer and reads only that back.
     */
    private fun setScale(scale: Double) {
        val nw = if (scale >= 1.0) w else maxOf(1, Math.round(w * scale).toInt())
        val nh = if (scale >= 1.0) h else maxOf(1, Math.round(h * scale).toInt())
        if (nw == rw && nh == rh) return
        rw = nw; rh = nh
        if (window == null) {
            // pbuffer: viewport only, the readback takes the smaller rect
        } else if (rw == w && rh == h) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        } else {
            if (fbo == 0) {
                val ids = IntArray(1)
                GLES30.glGenFramebuffers(1, ids, 0); fbo = ids[0]
                GLES30.glGenRenderbuffers(1, ids, 0); rbo = ids[0]
            }
            GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, rbo)
            GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_RGBA8, rw, rh)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
            GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_RENDERBUFFER, rbo)
            check(GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE) { "fbo ${rw}x$rh" }
        }
        radius = minOf(rw, rh) / 2f
        GLES30.glUniform3f(u("uView"), rw / 2f, rh / 2f, if (window == null) 1f else -1f)
        GLES30.glUniform1f(u("uRadius"), radius)
        GLES30.glViewport(0, 0, rw, rh)
        Log.i(TAG, (if (window == null) "face" else "viewer") + " renders at ${rw}x$rh (scale %.2f) on ${w}x$h".format(scale))
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "shader: " + GLES30.glGetShaderInfoLog(s) }
        return s
    }

    private fun link(frag: String): Int {
        val vs = compile(GLES30.GL_VERTEX_SHADER, """#version 300 es
            void main() { vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2)); gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0); }""")
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, frag)
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, vs); GLES30.glAttachShader(p, fs)
        GLES30.glLinkProgram(p)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "link: " + GLES30.glGetProgramInfoLog(p) }
        return p
    }

    /** Reference orbit at the view centre in double, as floats; stops after the first |Z| > 2. */
    private fun uploadOrbit(cx: Double, cy: Double, nMax: Int): Int {
        orbit.clear()
        var x = 0.0; var y = 0.0
        var len = 0
        for (k in 0..nMax) {
            orbit.put(x.toFloat()); orbit.put(y.toFloat()); len++
            if (x * x + y * y > 4.0) break
            val nx = x * x - y * y + cx
            y = 2 * x * y + cy
            x = nx
        }
        orbit.flip()
        GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, len, 1, GLES30.GL_RG, GLES30.GL_FLOAT, orbit)
        return len
    }

    /**
     * Renders one frame: the view centred on ([cx], [cy]), 3 * 2^-[z] wide, of the Mandelbrot set, or with
     * [julia] of J([cr] + i[ci]). Pbuffer: blocks until the pixels are read back and returns them as a new Bitmap.
     * Window: waits for the GPU (so the governor sees the real cost), swaps, returns null.
     */
    fun render(cx: Double, cy: Double, z: Double, angle: Double, cr: Double = 0.0, ci: Double = 0.0): Bitmap? {
        val t0 = System.nanoTime()
        setScale(governor.scale)
        setPalette()
        val nMax = governor.nMax
        if (julia) {
            GLES30.glUniform2f(u("uC"), cr.toFloat(), ci.toFloat())
            GLES30.glUniform2f(u("uCtr"), cx.toFloat(), cy.toFloat())
        }
        else GLES30.glUniform1i(u("uRefLen"), uploadOrbit(cx, cy, nMax))
        GLES30.glUniform1i(u("uMax"), nMax)
        val pitch = 3.0 * Math.pow(2.0, -z) / (2 * radius)
        GLES30.glUniform1f(u("uPitch"), pitch.toFloat())
        GLES30.glUniform1f(u("uDePitch"), (pitch * radius / deRadius).toFloat())
        GLES30.glUniform2f(u("uRot"), cos(angle).toFloat(), sin(angle).toFloat())
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        if (px == null) {
            if (fbo != 0 && (rw != w || rh != h)) {
                GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, 0)
                GLES30.glBlitFramebuffer(0, 0, rw, rh, 0, 0, w, h, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_LINEAR)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
            }
            GLES30.glFinish()
            lastMs = (System.nanoTime() - t0) / 1e6
            governor.add(lastMs)
            check(EGL14.eglSwapBuffers(dpy, surf)) { "eglSwapBuffers" }
            return null
        }
        px.clear()
        GLES30.glReadPixels(0, 0, rw, rh, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, px)
        lastMs = (System.nanoTime() - t0) / 1e6
        governor.add(lastMs)
        val bmp = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888)
        px.rewind()
        bmp.copyPixelsFromBuffer(px)
        return bmp
    }

    fun release() {
        if (dpy == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(dpy, surf)
        EGL14.eglDestroyContext(dpy, ctx)
        EGL14.eglTerminate(dpy)
        dpy = EGL14.EGL_NO_DISPLAY
    }

    companion object {
        const val TAG = "LiveMandel"

        /** The face background is full screen: render it at the display's size (480 on the 45 mm watch). */
        fun faceSize(context: Context): Int =
            context.applicationContext.resources.displayMetrics.let { maxOf(1, minOf(it.widthPixels, it.heightPixels)) }
        const val TEX_W = 1024
        const val VIEWER_FPS = 30
    }
}
