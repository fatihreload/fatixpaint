package com.fatih.fatixpaint.ui

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import com.fatih.fatixpaint.core.Cam3D
import com.fatih.fatixpaint.core.MeshFactory
import com.fatih.fatixpaint.core.MeshKind
import com.fatih.fatixpaint.core.EditMesh
import com.fatih.fatixpaint.core.MeshGeo
import com.fatih.fatixpaint.core.Rig
import com.fatih.fatixpaint.core.Skinning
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
        gl_FragColor = vec4(uColor, uAlpha);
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

private class CustomGl(val vbo: Int, val ibo: Int, var count: Int, var version: Int, var deformed: Boolean, var smooth: Boolean)

/** What the mesh editor wants highlighted (immutable snapshot). mode: 0 vertex, 1 edge, 2 face. */
class MeshEditView(val objectId: String, val mode: Int, val verts: Set<Int>, val edges: Set<Long>, val faces: Set<Int>)

class SceneRenderer(private val scene: Scene3D) : GLSurfaceView.Renderer {
    @Volatile var selectedId: String? = null
    @Volatile var selectedBoneId: String? = null
    @Volatile var offscreen: Boolean = false
    @Volatile var editView: MeshEditView? = null
    private val customs = HashMap<String, CustomGl>()
    private var edgeObj: String? = null
    private var edgeVer = -1
    private var edgeBuf: FloatBuffer? = null
    private var edgeCount = 0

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
        customs.clear()
        edgeObj = null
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

    private fun mul(a: FloatArray, b: FloatArray): FloatArray = FloatArray(16).also { Matrix.multiplyMM(it, 0, a, 0, b, 0) }

    private fun customMesh(o: SceneObject, m: EditMesh, geo: MeshGeo, deformedPos: FloatArray?): GlMesh? {
        val tris = geo.tri.size / 3
        if (tris == 0 || tris * 3 > 65535) return null
        var ent = customs[o.id]
        val dyn = deformedPos != null
        val ver = m.version
        val sm = m.smooth
        if (ent == null) {
            val ids = IntArray(2)
            GLES20.glGenBuffers(2, ids, 0)
            ent = CustomGl(ids[0], ids[1], -1, -1, false, false)
            customs[o.id] = ent
        }
        if (dyn || ent.version != ver || ent.deformed || ent.smooth != sm || ent.count != tris * 3) {
            val soup = EditMesh.soup(geo, deformedPos ?: geo.pos, sm)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ent.vbo)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, soup.size * 4, floatBuf(soup), if (dyn) GLES20.GL_DYNAMIC_DRAW else GLES20.GL_STATIC_DRAW)
            if (ent.count != tris * 3) {
                val ib = ByteBuffer.allocateDirect(tris * 3 * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
                for (i in 0 until tris * 3) ib.put(i.toShort())
                ib.position(0)
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ent.ibo)
                GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, tris * 3 * 2, ib, GLES20.GL_STATIC_DRAW)
            }
            ent.count = tris * 3
            ent.version = ver
            ent.deformed = dyn
            ent.smooth = sm
        }
        return GlMesh(ent.vbo, ent.ibo, ent.count)
    }

    /** mode: 0 normal, 1 selection outline, 2 ground shadow (shadowMat = planar projection). */
    private fun drawObject(o: SceneObject, vp: FloatArray, mode: Int, skins: Map<String, FloatArray>, shadowMat: FloatArray? = null) {
        val outline = mode == 1
        val shadow = mode == 2
        val m = o.mesh
        val base = Cam3D.modelMatrix(o, if (outline) 1.05f else 1f)
        val mesh: GlMesh
        var model: FloatArray
        var deformed = false
        if (m != null) {
            val geo = m.geo
            val sk = m.skin
            val editing = editView?.objectId == o.id
            val useSkin = sk != null && !editing && scene.bones.isNotEmpty() && sk.w.size == geo.pos.size / 3 * 4
            if (useSkin && sk != null) {
                if (outline) return
                val out = FloatArray(geo.pos.size)
                Skinning.deform(geo.pos, Cam3D.modelMatrix(o), sk, sk.bones.map { skins[it] }, out)
                mesh = customMesh(o, m, geo, out) ?: return
                model = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
                deformed = true
            } else {
                mesh = customMesh(o, m, geo, null) ?: return
                val bs = o.boneId?.let { skins[it] }
                model = if (bs != null) mul(bs, base) else base
            }
        } else {
            mesh = meshFor(o.kind)
            val bs = o.boneId?.let { skins[it] }
            model = if (bs != null) mul(bs, base) else base
        }
        if (shadow && shadowMat != null) model = mul(shadowMat, model)
        val mvp = mul(vp, model)
        val inv = FloatArray(16)
        val tr = FloatArray(16)
        Matrix.invertM(inv, 0, model, 0)
        Matrix.transposeM(tr, 0, inv, 0)
        val nm = floatArrayOf(tr[0], tr[1], tr[2], tr[4], tr[5], tr[6], tr[8], tr[9], tr[10])
        GLES20.glUniformMatrix4fv(uMVP, 1, false, mvp, 0)
        GLES20.glUniformMatrix4fv(uModel, 1, false, model, 0)
        GLES20.glUniformMatrix3fv(uNormalMat, 1, false, nm, 0)
        val mat = o.material
        val col = if (outline) 0xFF22D3EE.toInt() else if (shadow) 0 else mat.color
        GLES20.glUniform3f(uColor, ((col shr 16) and 0xFF) / 255f, ((col shr 8) and 0xFF) / 255f, (col and 0xFF) / 255f)
        GLES20.glUniform1f(uUnlit, if (outline || shadow) 1f else 0f)
        GLES20.glUniform1f(uRough, mat.roughness)
        GLES20.glUniform1f(uMetal, mat.metallic)
        GLES20.glUniform1f(uEmit, mat.emission)
        GLES20.glUniform1f(uAlpha, if (outline) 1f else if (shadow) scene.shadowStrength else mat.alpha)
        val tex = if (outline || shadow) 0 else texFor(mat.texture)
        if (tex != 0) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
            GLES20.glUniform1i(uTex, 0)
            GLES20.glUniform1f(uHasTex, 1f)
        } else {
            GLES20.glUniform1f(uHasTex, 0f)
        }
        if ((o.kind == MeshKind.PLANE && m == null && !outline) || shadow) GLES20.glDisable(GLES20.GL_CULL_FACE) else GLES20.glEnable(GLES20.GL_CULL_FACE)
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
        if (deformed) { /* positions are already in world space */ }
    }

    private fun shadowMatrix(ld: FloatArray): FloatArray {
        val s = FloatArray(16)
        s[0] = 1f; s[4] = -ld[0] / ld[1]; s[6] = -ld[2] / ld[1]; s[10] = 1f; s[13] = 0.003f; s[15] = 1f
        return s
    }

    override fun onDrawFrame(gl: GL10?) {
        if (offscreen) GLES20.glClearColor(0f, 0f, 0f, 0f) else GLES20.glClearColor(0.07f, 0.05f, 0.12f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT or GLES20.GL_STENCIL_BUFFER_BIT)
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
        for (o in visible) if (o.material.alpha >= 0.999f) drawObject(o, vp, 0, skins)

        val sel = selectedId
        if (sel != null && !offscreen) {
            visible.firstOrNull { it.id == sel }?.let { if (it.kind != MeshKind.PLANE || it.mesh != null) drawObject(it, vp, 1, skins) }
        }

        if (scene.shadows && ld[1] > 0.05f) {
            val sm = shadowMatrix(ld)
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDepthMask(false)
            GLES20.glEnable(GLES20.GL_POLYGON_OFFSET_FILL)
            GLES20.glPolygonOffset(-2f, -2f)
            GLES20.glEnable(GLES20.GL_STENCIL_TEST)
            GLES20.glStencilFunc(GLES20.GL_EQUAL, 0, 0xFF)
            GLES20.glStencilOp(GLES20.GL_KEEP, GLES20.GL_KEEP, GLES20.GL_INCR)
            for (o in visible) if (o.kind != MeshKind.PLANE || o.mesh != null) if (o.material.alpha > 0.3f) drawObject(o, vp, 2, skins, sm)
            GLES20.glDisable(GLES20.GL_STENCIL_TEST)
            GLES20.glDisable(GLES20.GL_POLYGON_OFFSET_FILL)
            GLES20.glDepthMask(true)
            GLES20.glDisable(GLES20.GL_BLEND)
        }

        val transparent = visible.filter { it.material.alpha < 0.999f }.sortedByDescending {
            val dx = it.pos[0] - eye[0]; val dy = it.pos[1] - eye[1]; val dz = it.pos[2] - eye[2]
            dx * dx + dy * dy + dz * dz
        }
        if (transparent.isNotEmpty()) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            GLES20.glDepthMask(false)
            for (o in transparent) drawObject(o, vp, 0, skins)
            GLES20.glDepthMask(true)
            GLES20.glDisable(GLES20.GL_BLEND)
        }

        // free GL buffers of deleted custom meshes
        if (customs.isNotEmpty()) {
            val live = scene.objects.filter { it.mesh != null }.map { it.id }.toSet()
            val dead = customs.keys.filter { it !in live }
            for (id in dead) customs.remove(id)?.let { GLES20.glDeleteBuffers(2, intArrayOf(it.vbo, it.ibo), 0) }
        }

        if (!offscreen) drawEditOverlay(vp, skins)
        if (rig != null && scene.rigVisible && !offscreen) drawBones(vp, rig.poseWorld)
    }

    private fun drawEditOverlay(vp: FloatArray, skins: Map<String, FloatArray>) {
        val ev = editView ?: return
        val o = scene.objects.firstOrNull { it.id == ev.objectId } ?: return
        val m = o.mesh ?: return
        val geo = m.geo
        val bs = o.boneId?.let { skins[it] }
        val base = Cam3D.modelMatrix(o)
        val model = if (bs != null) mul(bs, base) else base
        val mvp = mul(vp, model)
        val p = geo.pos
        val ver = m.version
        if (edgeObj != o.id || edgeVer != ver || edgeBuf == null) {
            val keys = m.edges()
            val arr = FloatArray(keys.size * 6)
            for ((i, key) in keys.withIndex()) {
                val a = EditMesh.edgeA(key); val b = EditMesh.edgeB(key)
                if (a * 3 + 2 >= p.size || b * 3 + 2 >= p.size) continue
                for (c in 0..2) { arr[i * 6 + c] = p[a * 3 + c]; arr[i * 6 + 3 + c] = p[b * 3 + c] }
            }
            edgeBuf = floatBuf(arr)
            edgeCount = keys.size * 2
            edgeObj = o.id
            edgeVer = ver
        }
        GLES20.glUseProgram(lineProg)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glLineWidth(2f)
        edgeBuf?.let { drawLines(mvp, it, edgeCount, 0.7f, 0.75f, 0.95f, 0.7f) }
        val n = p.size / 3
        val r = 0.012f
        val cross = ArrayList<Float>()
        fun addCross(v: Int, size: Float) {
            if (v * 3 + 2 >= p.size) return
            val x = p[v * 3]; val y = p[v * 3 + 1]; val z = p[v * 3 + 2]
            cross.addAll(listOf(x - size, y, z, x + size, y, z, x, y - size, z, x, y + size, z, x, y, z - size, x, y, z + size))
        }
        if (ev.mode == 0 && n <= 3000) {
            for (v in 0 until n) addCross(v, r)
            if (cross.isNotEmpty()) drawLines(mvp, floatBuf(cross.toFloatArray()), cross.size / 3, 0.3f, 0.9f, 1f, 1f)
        }
        val hi = ArrayList<Float>()
        fun addEdge(a: Int, b: Int) {
            if (a * 3 + 2 >= p.size || b * 3 + 2 >= p.size) return
            hi.addAll(listOf(p[a * 3], p[a * 3 + 1], p[a * 3 + 2], p[b * 3], p[b * 3 + 1], p[b * 3 + 2]))
        }
        when (ev.mode) {
            0 -> { cross.clear(); for (v in ev.verts) addCross(v, r * 2.5f); hi.addAll(cross) }
            1 -> for (e in ev.edges) addEdge(EditMesh.edgeA(e), EditMesh.edgeB(e))
            else -> for (f in ev.faces) {
                if (f * 3 + 2 >= geo.tri.size) continue
                val a = geo.tri[f * 3]; val b = geo.tri[f * 3 + 1]; val c = geo.tri[f * 3 + 2]
                addEdge(a, b); addEdge(b, c); addEdge(c, a)
            }
        }
        GLES20.glLineWidth(4f)
        if (hi.isNotEmpty()) drawLines(mvp, floatBuf(hi.toFloatArray()), hi.size / 3, 1f, 0.85f, 0.1f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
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
