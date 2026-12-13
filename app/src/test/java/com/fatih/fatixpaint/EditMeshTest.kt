package com.fatih.fatixpaint

import com.fatih.fatixpaint.core.EditMesh
import com.fatih.fatixpaint.core.MeshKind
import com.fatih.fatixpaint.core.SkinSegment
import com.fatih.fatixpaint.core.Skinning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditMeshTest {
    @Test fun cubeWeldsToEightVerticesTwelveTriangles() {
        val m = EditMesh.fromPrimitive(MeshKind.CUBE)
        assertEquals(8, m.vertexCount)
        assertEquals(12, m.triCount)
    }

    @Test fun allPrimitivesBecomeValidMeshes() {
        for (k in MeshKind.values()) {
            val m = EditMesh.fromPrimitive(k)
            assertTrue(k.name, m.triCount > 0)
            for (i in m.tri) assertTrue(i in 0 until m.vertexCount)
        }
    }

    @Test fun subdivideQuadruplesTriangles() {
        val m = EditMesh.fromPrimitive(MeshKind.CUBE)
        m.subdivide()
        assertEquals(48, m.triCount)
        for (i in m.tri) assertTrue(i in 0 until m.vertexCount)
    }

    @Test fun extrudeOneCubeFaceAddsWalls() {
        val m = EditMesh.fromPrimitive(MeshKind.CUBE)
        // find the two triangles whose normal points up (+Y)
        val up = (0 until m.triCount).filter { m.faceNormal(it)[1] > 0.9f }.toSet()
        assertEquals(2, up.size)
        val v0 = m.vertexCount
        m.extrude(up, 0.5f)
        assertEquals(v0 + 4, m.vertexCount)
        assertEquals(12 + 8, m.triCount) // 4 boundary edges * 2 wall triangles
        val maxY = (0 until m.vertexCount).maxOf { m.pos[it * 3 + 1] }
        assertEquals(1.0f, maxY, 0.001f)
    }

    @Test fun deleteFacesRemovesUnusedVertices() {
        val m = EditMesh.fromPrimitive(MeshKind.CUBE)
        val up = (0 until m.triCount).filter { m.faceNormal(it)[1] > 0.9f }.toSet()
        m.deleteFaces(up)
        assertEquals(10, m.triCount)
        for (i in m.tri) assertTrue(i in 0 until m.vertexCount)
    }

    @Test fun parseObjTriangulatesAndFits() {
        val obj = "v 0 0 0\nv 2 0 0\nv 2 2 0\nv 0 2 0\nf 1 2 3 4\n"
        val m = EditMesh.parseObj(obj)
        assertEquals(2, m.triCount)
        val b = m.bounds()
        assertEquals(1f, b[3] - b[0], 0.001f)
    }

    @Test fun autoWeightsFavourNearestBone() {
        val segs = listOf(SkinSegment(0, 0f, 0f, 0f, 0f, 1f, 0f), SkinSegment(1, 0f, 1f, 0f, 0f, 2f, 0f))
        val sd = Skinning.autoWeights(floatArrayOf(0f, 0.1f, 0f, 0f, 1.9f, 0f), listOf("a", "b"), segs)
        assertEquals(0, sd.idx[0].toInt()) // first vertex mostly bone a
        assertTrue(sd.w[0] > 0.8f)
        assertEquals(1, sd.idx[4].toInt()) // second vertex mostly bone b
        assertTrue(sd.w[4] > 0.8f)
        for (v in 0..1) assertEquals(1f, (0..3).sumOf { sd.w[v * 4 + it].toDouble() }.toFloat(), 0.001f)
    }
}
