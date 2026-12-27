package com.n1.codecbench.codec

import com.n1.codecbench.util.i18n
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean

private const val VERTEX_SHADER = """
attribute vec2 a_pos;
varying vec2 v_uv;
void main() {
    v_uv = a_pos * 0.5 + 0.5;
    gl_Position = vec4(a_pos, 0.0, 1.0);
}
"""

// 高熵动态画面：移动渐变 + 运动棋盘格 + 圆 + 细噪声，比纯色画面更接近真实解码/编码负载
private const val FRAGMENT_SHADER = """
precision highp float;
varying vec2 v_uv;
uniform float u_t;
uniform vec2 u_res;

float hash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

void main() {
    vec2 uv = v_uv;
    float t = u_t;
    vec3 col = 0.5 + 0.5 * cos(t + uv.xyx * 3.0 + vec3(0.0, 2.0, 4.0));

    vec2 q = uv * vec2(16.0, 9.0) + vec2(t * 0.7, -t * 0.4);
    float chk = step(0.5, fract(q.x)) * step(0.5, fract(q.y));
    col = mix(col, vec3(chk), 0.35);

    vec2 c = 0.5 + 0.35 * vec2(cos(t), sin(t * 1.3));
    float d = length(uv - c);
    col += vec3(0.6, 0.8, 1.0) * (1.0 - smoothstep(0.0, 0.12, d));

    float n = hash(floor(uv * u_res * 0.5) + floor(t * 30.0));
    col += (n - 0.5) * 0.08;

    gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}
"""

private const val EGL_RECORDABLE_ANDROID = 0x3142

private fun chooseConfig(display: EGLDisplay, attribs: IntArray): EGLConfig? {
    val configs = arrayOfNulls<EGLConfig>(1)
    val numConfigs = IntArray(1)
    if (!EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
        return null
    }
    return configs[0]
}

private fun compileShader(type: Int, source: String): Int {
    val shader = GLES20.glCreateShader(type)
    if (shader == 0) throw RuntimeException(i18n("glCreateShader failed", "glCreateShader 失败"))
    GLES20.glShaderSource(shader, source)
    GLES20.glCompileShader(shader)
    val status = IntArray(1)
    GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
    if (status[0] == 0) {
        val log = GLES20.glGetShaderInfoLog(shader)
        GLES20.glDeleteShader(shader)
        throw RuntimeException(i18n("Shader compile failed: $log", "着色器编译失败: $log"))
    }
    return shader
}

private fun linkProgram(vertexSource: String, fragmentSource: String): Int {
    val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
    val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
    val program = GLES20.glCreateProgram()
    if (program == 0) throw RuntimeException(i18n("glCreateProgram failed", "glCreateProgram 失败"))
    GLES20.glAttachShader(program, vs)
    GLES20.glAttachShader(program, fs)
    GLES20.glLinkProgram(program)
    val status = IntArray(1)
    GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
    GLES20.glDeleteShader(vs)
    GLES20.glDeleteShader(fs)
    if (status[0] == 0) {
        val log = GLES20.glGetProgramInfoLog(program)
        GLES20.glDeleteProgram(program)
        throw RuntimeException(i18n("Shader link failed: $log", "着色器链接失败: $log"))
    }
    return program
}

/**
 * 编码器输入 Surface 的渲染器：用 EGL + GLES2 绘制动态测试图，
 * 每帧提交时设置 EGL presentation time（即编码 PTS）。
 * 所有调用必须在创建它的同一线程上执行。
 */
class EncoderRenderer(surface: Surface, private val width: Int, private val height: Int) {

    private val display: EGLDisplay
    private val context: EGLContext
    private val windowSurface: EGLSurface
    private val program: Int
    private val posLoc: Int
    private val timeLoc: Int
    private val resLoc: Int
    private val vertexBuffer: FloatBuffer
    private var released = false

    init {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) throw RuntimeException(i18n("eglGetDisplay failed", "eglGetDisplay 失败"))
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            throw RuntimeException(i18n("eglInitialize failed", "eglInitialize 失败"))
        }
        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE
        )
        val config = chooseConfig(display, configAttribs)
            ?: run {
                // 部分 GPU 不支持 EGL_RECORDABLE_ANDROID，退回普通配置
                val fallbackAttribs = intArrayOf(
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                    EGL14.EGL_NONE
                )
                chooseConfig(display, fallbackAttribs)
                    ?: throw RuntimeException(i18n("eglChooseConfig failed (no usable EGL config)", "eglChooseConfig 失败(无可用 EGL 配置)"))
            }
        context = EGL14.eglCreateContext(
            display,
            config,
            EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
            0
        )
        if (context == EGL14.EGL_NO_CONTEXT) throw RuntimeException(i18n("eglCreateContext failed", "eglCreateContext 失败"))
        windowSurface = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        if (windowSurface == EGL14.EGL_NO_SURFACE) throw RuntimeException(i18n("eglCreateWindowSurface failed", "eglCreateWindowSurface 失败"))
        if (!EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)) {
            throw RuntimeException(i18n("eglMakeCurrent failed", "eglMakeCurrent 失败"))
        }
        program = linkProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        posLoc = GLES20.glGetAttribLocation(program, "a_pos")
        timeLoc = GLES20.glGetUniformLocation(program, "u_t")
        resLoc = GLES20.glGetUniformLocation(program, "u_res")
        if (posLoc < 0 || timeLoc < 0 || resLoc < 0) throw RuntimeException(i18n("Failed to get shader variable locations", "获取着色器变量位置失败"))
        vertexBuffer = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            position(0)
        }
    }

    fun renderFrame(timeSec: Float, ptsNs: Long) {
        if (released) throw RuntimeException(i18n("Renderer already released", "渲染器已释放"))
        if (!EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)) {
            throw RuntimeException(i18n("eglMakeCurrent failed", "eglMakeCurrent 失败"))
        }
        GLES20.glViewport(0, 0, width, height)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(program)
        GLES20.glUniform1f(timeLoc, timeSec)
        GLES20.glUniform2f(resLoc, width.toFloat(), height.toFloat())
        vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posLoc)
        EGLExt.eglPresentationTimeANDROID(display, windowSurface, ptsNs)
        if (!EGL14.eglSwapBuffers(display, windowSurface)) {
            throw RuntimeException(i18n("eglSwapBuffers failed", "eglSwapBuffers 失败"))
        }
    }

    fun release() {
        if (released) return
        released = true
        runCatching { EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT) }
        runCatching { EGL14.eglDestroySurface(display, windowSurface) }
        runCatching { EGL14.eglDestroyContext(display, context) }
        runCatching { EGL14.eglReleaseThread() }
        runCatching { EGL14.eglTerminate(display) }
    }
}

/**
 * 解码器输出 Surface 的消费端：SurfaceTexture + EGL pbuffer + 外部 OES 纹理。
 * 定期调用 consume()（在创建它的线程上）以 updateTexImage 释放解码器输出缓冲，
 * 避免硬解因输出缓冲耗尽而阻塞。使用 EGL pbuffer 不需要上屏渲染。
 */
class DecodeSink(width: Int, height: Int) {

    private val display: EGLDisplay
    private val context: EGLContext
    private val pbuffer: EGLSurface
    private val textureId: Int
    private val surfaceTexture: SurfaceTexture
    val surface: Surface
    private val frameAvailable = AtomicBoolean(false)
    private var released = false

    init {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) throw RuntimeException(i18n("eglGetDisplay failed", "eglGetDisplay 失败"))
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            throw RuntimeException(i18n("eglInitialize failed", "eglInitialize 失败"))
        }
        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
            throw RuntimeException(i18n("eglChooseConfig failed (no usable pbuffer config)", "eglChooseConfig 失败(无可用 pbuffer 配置)"))
        }
        val config = configs[0] ?: throw RuntimeException(i18n("eglChooseConfig returned null config", "eglChooseConfig 返回空配置"))
        context = EGL14.eglCreateContext(
            display,
            config,
            EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
            0
        )
        if (context == EGL14.EGL_NO_CONTEXT) throw RuntimeException(i18n("eglCreateContext failed", "eglCreateContext 失败"))
        pbuffer = EGL14.eglCreatePbufferSurface(
            display,
            config,
            intArrayOf(EGL14.EGL_WIDTH, 16, EGL14.EGL_HEIGHT, 16, EGL14.EGL_NONE),
            0
        )
        if (pbuffer == EGL14.EGL_NO_SURFACE) throw RuntimeException(i18n("eglCreatePbufferSurface failed", "eglCreatePbufferSurface 失败"))
        if (!EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)) {
            throw RuntimeException(i18n("eglMakeCurrent failed", "eglMakeCurrent 失败"))
        }
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        textureId = tex[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        surfaceTexture = SurfaceTexture(textureId)
        surfaceTexture.setDefaultBufferSize(width, height)
        surfaceTexture.setOnFrameAvailableListener { frameAvailable.set(true) }
        surface = Surface(surfaceTexture)
    }

    /** 必须在创建线程调用；有新帧时消费掉以释放缓冲 */
    fun consume() {
        if (released) return
        if (frameAvailable.compareAndSet(true, false)) {
            runCatching {
                EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)
                surfaceTexture.updateTexImage()
            }
        }
    }

    fun release() {
        if (released) return
        released = true
        runCatching { surface.release() }
        runCatching { surfaceTexture.release() }
        runCatching { EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT) }
        runCatching { EGL14.eglDestroySurface(display, pbuffer) }
        runCatching { EGL14.eglDestroyContext(display, context) }
        runCatching { EGL14.eglReleaseThread() }
        runCatching { EGL14.eglTerminate(display) }
    }
}
