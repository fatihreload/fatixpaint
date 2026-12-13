package com.fatih.fatixpaint.ui

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import com.fatih.fatixpaint.core.Cam3D
import com.fatih.fatixpaint.core.MeshFactory
import com.fatih.fatixpaint.core.MeshKind
import com.fatih.fatixpaint.core.Rig
import com.fatih.fatixpaint.core.Scene3D
import com.fatih.fatixpaint.core.SceneObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

private const val VERT = """
uniform mat4 uMVP;
uniform mat4 uModel;
uniform mat3 uNormalMat;
attribute vec3 aPos;
attribute vec3 aNormal;
attribute vec2 aUV;
varying vec3 vN;
varying vec3 vWorld;
varying vec2 vUV;
void main() {
    vec4 w = uModel * vec4(aPos, 1.0);
    vWorld = w.xyz;
    vN = uNormalMat * aNormal;
    vUV = aUV;
    gl_Position = uMVP * vec4(aPos, 1.0);
}
"""

private const val FRAG = """
precision mediump float;
uniform vec3 uColor;
uniform float uRough;
uniform float uMetal;
uniform float uEmit;
uniform float uAlpha;
uniform vec3 uLightDir;
uniform vec3 uLightColor;
uniform float uAmbient;
uniform vec3 uCamPos;
uniform sampler2D uTex;
uniform float uHasTex;
uniform float uUnlit;
varying vec3 vN;
varying vec3 vWorld;
varying vec2 vUV;
void main() {
    if (uUnlit > 0.5) {
        gl_FragColor = vec4(uColor, 1.0);
        return;
    }
    vec3 base = uColor;
    float a = uAlpha;
    if (uHasTex > 0.5) {
        vec4 t = texture2D(uTex, vUV);
        base *= t.rgb;
        a *= t.a;
    }
    vec3 n = normalize(vN);
    if (!gl_FrontFacing) n = -n;
    vec3 l = normalize(uLightDir);
    vec3 v = normalize(uCamPos - vWorld);
    vec3 h = normalize(l + v);
    float ndl = max(dot(n, l), 0.0);
    float shin = mix(128.0, 4.0, uRough);
    float spec = pow(max(dot(n, h), 0.0), shin) * (1.0 - uRough * 0.7) * step(0.0001, ndl);
    vec3 diffuse = base * (1.0 - uMetal) * (vec3(uAmbient) + ndl * uLightColor);
    vec3 specCol = mix(vec3(0.04), base, uMetal);
    vec3 col = diffuse + specCol * spec * uLightColor + base * uMetal * uAmbient * 0.6 + base * uEmit;
    gl_FragColor = vec4(col, a);
}
"""

private const val LINE_VERT = """
uniform mat4 uMVP;
attribute vec3 aPos;
void main() { gl_Position = uMVP * vec4(aPos, 1.0); }
"""

private const val LINE_FRAG = """
precision mediump float;
uniform vec4 uColor;
void main() { gl_FragColor = uColor; }
"""

private class GlMesh(val vbo: Int, val ibo: Int, val count: Int)

class SceneRenderer(private val scene: Scene3D) : GLSurfaceView.Renderer {
    @Volatile var selectedId: String? = null
    @Volatile var selectedBoneId: String? = null
    @Volatile var offscreen: Boolean = false

    private var width = 1
    private var height = 1
    private var prog = 0
    private var lineProg = 0
    private val meshes = HashMap<MeshKind, GlMesh>()
    private val texIds = HashMap<String, Int>()
    private lateinit var gridBuf: FloatBuffer
    private lateinit var axisX: FloatBuffer
    private lateinit var axisZ: FloatBuffer
    private var gridCount = 0

    private var uMVP = 0; private var uModel = 0; private var uNormalMat = 0
    private var uColor = 0; private var uRough = 0; private var uMetal = 0; private var uEmit = 0; private var uAlpha = 0
    private var uLightDir = 0; private var uLightColor = 0; private var uAmbient = 0; private var uCamPos = 0
    private var uTex = 0; private var uHasTex = 0; private var uUnlit = 0
    private var aPos = 0; private var aNormal = 0; private var aUV = 0
    private var lMVP = 0; private var lColor = 0; private var lPos = 0

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(s)
            GLES20.glDeleteShader(s)
            throw RuntimeException("Shader compile failed: $log")
        }
        return s
    }

    private fun link(v: String, f: String): Int {
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, compile(GLES20.GL_VERTEX_SHADER, v))
        GLES20.glAttachShader(p, compile(GLES20.GL_FRAGMENT_SHADER, f))
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException("Program link failed: ${GLES20.glGetProgramInfoLog(p)}")
        return p
    }

    private fun floatBuf(a: FloatArray): FloatBuffer {
        val b = ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        b.put(a)
        b.position(0)
        return b
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        prog = link(VERT, FRAG)
        uMVP = GLES20.glGetUniformLocation(prog, "uMVP")
        uModel = GLES20.glGetUniformLocation(prog, "uModel")
        uNormalMat = GLES20.glGetUniformLocation(prog, "uNormalMat")
        uColor = GLES20.glGetUniformLocation(prog, "uColor")
        uRough = GLES20.glGetUniformLocation(prog, "uRough")
        uMetal = GLES20.glGetUniformLocation(prog, "uMetal")
        uEmit = GLES20.glGetUniformLocation(prog, "uEmit")
        uAlpha = GLES20.glGetUniformLocation(prog, "uAlpha")
        uLightDir = GLES20.glGetUniformLocation(prog, "uLightDir")
        uLightColor = GLES20.glGetUniformLocation(prog, "uLightColor")
        uAmbient = GLES20.glGetUniformLocation(prog, "uAmbient")
        uCamPos = GLES20.glGetUniformLocation(prog, "uCamPos")
        uTex = GLES20.glGetUniformLocation(prog, "uTex")
        uHasTex = GLES20.glGetUniformLocation(prog, "uHasTex")
        uUnlit = GLES20.glGetUniformLocation(prog, "uUnlit")
        aPos = GLES20.glGetAttribLocation(prog, "aPos")
        aNormal = GLES20.glGetAttribLocation(prog, "aNormal")
        aUV = GLES20.glGetAttribLocation(prog, "aUV")
        lineProg = link(LINE_VERT, LINE_FRAG)
        lMVP = GLES20.glGetUniformLocation(lineProg, "uMVP")
        lColor = GLES20.glGetUniformLocation(lineProg, "uColor")
        lPos = GLES20.glGetAttribLocation(lineProg, "aPos")
        meshes.clear()
        texIds.clear()
        val g = ArrayList<Float>()
        for (i in -10..10) {
            if (i == 0) continue
            g.addAll(listOf(-10f, 0f, i.toFloat(), 10f, 0f, i.toFloat()))
            g.addAll(listOf(i.toFloat(), 0f, -10f, i.toFloat(), 0f, 10f))
        }
        gridBuf = floatBuf(g.toFloatArray())
        gridCount = g.size / 3
        axisX = floatBuf(floatArrayOf(-10f, 0f, 0f, 10f, 0f, 0f))
        axisZ = floatBuf(floatArrayOf(0f, 0f, -10f, 0f, 0f, 10f))
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = maxOf(1, w)
        height = maxOf(1, h)
        GLES20.glViewport(0, 0, width, height)
    }

    private fun meshFor(kind: MeshKind): GlMesh = meshes.getOrPut(kind) {
        val d = MeshFactory.build(kind)
        val ids = IntArray(2)
        GLES20.glGenBuffers(2, ids, 0)
        val vb = floatBuf(d.vertices)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[0])
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, d.vertices.size * 4, vb, GLES20.GL_STATIC_DRAW)
        val ib = ByteBuffer.allocateDirect(d.indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
        ib.put(d.indices)
        ib.position(0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ids[1])
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, d.indices.size * 2, ib, GLES20.GL_STATIC_DRAW)
        GlMesh(ids[0], ids[1], d.indices.size)
    }

    private fun texFor(id: String?): Int {
        if (id == null) return 0
        texIds[id]?.let { return it }
        val bmp = scene.textures[id] ?: return 0
        if (bmp.isRecycled) return 0
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        texIds[id] = t[0]
        return t[0]
    }

    private fun drawLines(vp: FloatArray, buf: FloatBuffer, count: Int, r: Float, g: Float, b: Float, a: Float) {
        GLES20.glUniformMatrix4fv(lMVP, 1, false, vp, 0)
        GLES20.glUniform4f(lColor, r, g, b, a)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        buf.position(0)
        GLES20.glEnableVertexAttribArray(lPos)
        GLES20.glVertexAttribPointer(lPos, 3, GLES20.GL_FLOAT, false, 12, buf)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, count)
        GLES20.glDisableVertexAttribArray(lPos)
    }

    private fun drawObject(o: SceneObject, vp: FloatArray, outline: Boolean, skin: FloatArray?) {
        val mesh = meshFor(o.kind)
        val base = Cam3D.modelMatrix(o, if (outline) 1.05f else 1f)
        val model = if (skin != null) FloatArray(16).also { Matrix.multiplyMM(it, 0, skin, 0, base, 0) } else base
        val mvp = FloatArray(16)
        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)
        val inv = FloatArray(16)
        val tr = FloatArray(16)
        Matrix.invertM(inv, 0, model, 0)
        Matrix.transposeM(tr, 0, inv, 0)
        val nm = floatArrayOf(tr[0], tr[1], tr[2], tr[4], tr[5], tr[6], tr[8], tr[9], tr[10])
        GLES20.glUniformMatrix4fv(uMVP, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(uModel, 1, false, model, 0)
        GLES20.glUniformMatrix3fv(uNormalMat, 1, false, nm, 0)
        val m = o.material
        val col = if (outline) 0xFF22D3EE.toInt() else m.color
        GLES20.glUniform3f(uColor, ((col shr 16) and 0xFF) / 255f, ((col shr 8) and 0xFF) / 255f, (col and 0xFF) / 255f)
        GLES20.glUniform1f(uUnlit, if (outline) 1f else 0f)
        GLES20.glUniform1f(uRough, m.roughness)
        GLES20.glUniform1f(uMetal, m.metallic)
        GLES20.glUniform1f(uEmit, m.emission)
        GLES20.glUniform1f(uAlpha, m.alpha)
        val tex = if (outline) 0 else texFor(m.texture)
        if (tex != 0) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
            GLES20.glUniform1i(uTex, 0)
            GLES20.glUniform1f(uHasTex, 1f)
        } else {
            GLES20.glUniform1f(uHasTex, 0f)
        }
        if (o.kind == MeshKind.PLANE && !outline) GLES20.glDisable(GLES20.GL_CULL_FACE) else GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(if (outline) GLES20.GL_FRONT else GLES20.GL_BACK)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mesh.vbo)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, mesh.ibo)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glEnableVertexAttribArray(aNormal)
        GLES20.glEnableVertexAttribArray(aUV)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 32, 0)
        GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, 32, 12)
        GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, 32, 24)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, mesh.count, GLES20.GL_UNSIGNED_SHORT, 0)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aNormal)
        GLES20.glDisableVertexAttribArray(aUV)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (offscreen) GLES20.glClearColor(0f, 0f, 0f, 0f) else GLES20.glClearColor(0.07f, 0.05f, 0.12f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val cam = scene.camera
        val vp = Cam3D.viewProj(cam, width.toFloat() / height)
        val eye = Cam3D.eye(cam)

        if (scene.grid && !offscreen) {
            GLES20.glUseProgram(lineProg)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            drawLines(vp, gridBuf, gridCount, 0.35f, 0.32f, 0.5f, 1f)
            drawLines(vp, axisX, 2, 0.95f, 0.3f, 0.3f, 1f)
            drawLines(vp, axisZ, 2, 0.3f, 0.5f, 0.98f, 1f)
        }

        GLES20.glUseProgram(prog)
        val ld = Cam3D.lightDir(scene.light)
        val lc = scene.light.color
        val k = scene.light.intensity
        GLES20.glUniform3f(uLightDir, ld[0], ld[1], ld[2])
        GLES20.glUniform3f(uLightColor, ((lc shr 16) and 0xFF) / 255f * k, ((lc shr 8) and 0xFF) / 255f * k, (lc and 0xFF) / 255f * k)
        GLES20.glUniform1f(uAmbient, scene.light.ambient)
        GLES20.glUniform3f(uCamPos, eye[0], eye[1], eye[2])

        val rig = if (scene.bones.isNotEmpty()) Rig.compute(scene) else null
        val skins = if (rig != null) Rig.skinMatrices(scene, rig) else emptyMap()
        val visible = scene.objects.filter { it.visible }
        GLES20.glDisable(GLES20.GL_BLEND)
        for (o in visible) if (o.material.alpha >= 0.999f) drawObject(o, vp, false, o.boneId?.let { skins[it] })

        val sel = selectedId
        if (sel != null && !offscreen) {
            visible.firstOrNull { it.id == sel }?.let { if (it.kind != MeshKind.PLANE) drawObject(it, vp, true, it.boneId?.let { b -> skins[b] }) }
        }

        val transparent = visible.filter { it.material.alpha < 0.999f }.sortedByDescending {
            val dx = it.pos[0] - eye[0]; val dy = it.pos[1] - eye[1]; val dz = it.pos[2] - eye[2]
            dx * dx + dy * dy + dz * dz
        }
        if (transparent.isNotEmpty()) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDepthMask(false)
            for (o in transparent) drawObject(o, vp, false, o.boneId?.let { skins[it] })
            GLES20.glDepthMask(true)
            GLES20.glDisable(GLES20.GL_BLEND)
        }
    
        if (rig != null && scene.rigVisible && !offscreen) drawBones(vp, rig.poseWorld)
    }

    private fun drawBones(vp: FloatArray, world: Map<String, FloatArray>) {
        GLES20.glUseProgram(lineProg)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glLineWidth(3f)
        val normal = ArrayList<Float>()
        val sel = ArrayList<Float>()
        val selId = selectedBoneId
        for (b in scene.bones) {
            val w = world[b.id] ?: continue
            val x = w[12]; val y = w[13]; val z = w[14]
            val t = if (b.id == selId) sel else normal
            b.parentId?.let { world[it] }?.let { pw -> t.addAll(listOf(pw[12], pw[13], pw[14], x, y, z)) }
            val r = 0.035f
            t.addAll(listOf(x - r, y, z, x + r, y, z, x, y - r, z, x, y + r, z, x, y, z - r, x, y, z + r))
        }
        if (normal.isNotEmpty()) drawLines(vp, floatBuf(normal.toFloatArray()), normal.size / 3, 0.2f, 0.9f, 1f, 1f)
        if (sel.isNotEmpty()) drawLines(vp, floatBuf(sel.toFloatArray()), sel.size / 3, 1f, 0.85f, 0.1f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }
}
