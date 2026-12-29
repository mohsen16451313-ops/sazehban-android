package ir.sazehban.app.creative

import org.junit.Assert.*
import org.junit.Test

class GeometrySceneRendererTest {
    @Test fun rendersParametricRoomFromMetricGeometry() {
        val scene = ArchitecturalGeometry.room(4.0, 5.0, 2.7)
        val frame = GeometrySceneRenderer.render(scene, 640, 360)
        assertEquals(640 * 360, frame.argbPixels.size)
        assertTrue(frame.visibleTriangleCount > 0)
        assertTrue(frame.argbPixels.any { it != scene.backgroundArgb })
    }

    @Test fun rejectsImpossibleDimensionsAndDegenerateCamera() {
        assertThrows(IllegalArgumentException::class.java) {
            ArchitecturalGeometry.room(0.2, 5.0, 2.7)
        }
        val valid = ArchitecturalGeometry.room(4.0, 5.0, 2.7)
        val broken = valid.copy(camera = GeometryCamera(valid.camera.position, valid.camera.position))
        assertThrows(IllegalArgumentException::class.java) {
            GeometrySceneRenderer.render(broken, 320, 240)
        }
    }

    @Test fun handlesCameraLookingAlongWorldVerticalAxis() {
        val scene = ArchitecturalGeometry.room(4.0, 5.0, 2.7).copy(
            camera = GeometryCamera(
                position = GeometryVec3(2.0, 2.0, 5.0),
                target = GeometryVec3(2.0, 2.0, 0.0)
            )
        )
        val frame = GeometrySceneRenderer.render(scene, 320, 240)
        assertEquals(320 * 240, frame.argbPixels.size)
    }

    @Test fun validatesTriangleIndicesAndPixelBudget() {
        val invalid = GeometryMesh("bad", listOf(
            GeometryVec3(0.0,0.0,0.0), GeometryVec3(1.0,0.0,0.0), GeometryVec3(0.0,1.0,0.0)
        ), intArrayOf(0,1,3), 0xFFFFFFFF.toInt())
        val valid = ArchitecturalGeometry.room(4.0, 5.0, 2.7)
        assertThrows(IllegalArgumentException::class.java) {
            GeometrySceneRenderer.render(valid.copy(meshes = listOf(invalid)), 320, 240)
        }
        assertThrows(IllegalArgumentException::class.java) {
            GeometrySceneRenderer.render(valid, 2049, 2048)
        }
    }
}
