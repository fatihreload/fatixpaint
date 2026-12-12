package com.fatih.fatixpaint

import com.fatih.fatixpaint.core.MeshFactory
import com.fatih.fatixpaint.core.MeshKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class MeshFactoryTest {
    @Test fun allPrimitivesAreValid() {
        for (k in MeshKind.values()) {
            val m = MeshFactory.build(k)
            assertTrue("${k.name} has vertices", m.vertexCount > 3)
            assertEquals("${k.name} triangles", 0, m.indices.size % 3)
            assertTrue(m.indices.isNotEmpty())
            for (i in m.indices) assertTrue("${k.name} index in range", i >= 0 && i < m.vertexCount)
            for (v in 0 until m.vertexCount) {
                val nx = m.vertices[v * 8 + 3]; val ny = m.vertices[v * 8 + 4]; val nz = m.vertices[v * 8 + 5]
                assertTrue("${k.name} normal length", abs(sqrt(nx * nx + ny * ny + nz * nz) - 1f) < 0.01f)
                for (c in 0..2) assertTrue(abs(m.vertices[v * 8 + c]) <= 0.51f)
            }
        }
    }
}
