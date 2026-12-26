package ir.sazehban.app.creative

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Explicit metric geometry. Coordinates are metres; Z is vertical. */
data class GeometryVec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(other: GeometryVec3) = GeometryVec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: GeometryVec3) = GeometryVec3(x - other.x, y - other.y, z - other.z)
    operator fun times(scale: Double) = GeometryVec3(x * scale, y * scale, z * scale)
    fun dot(other: GeometryVec3) = x * other.x + y * other.y + z * other.z
    fun cross(other: GeometryVec3) = GeometryVec3(
        y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x
    )
    fun normalized(): GeometryVec3 {
        val length = sqrt(dot(this))
        require(length > 1e-9 && length.isFinite()) { "بردار دوربین یا هندسه طول معتبر ندارد." }
        return this * (1.0 / length)
    }
}

data class GeometryMesh(
    val id: String,
    val vertices: List<GeometryVec3>,
    val triangleIndices: IntArray,
    val argb: Int
) {
    fun validate() {
        require(id.isNotBlank())
        require(vertices.size in 3..100_000)
        require(triangleIndices.isNotEmpty() && triangleIndices.size % 3 == 0)
        require(triangleIndices.all { it in vertices.indices })
        require(vertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
    }
}

data class GeometryCamera(
    val position: GeometryVec3,
    val target: GeometryVec3,
    val verticalFovDegrees: Double = 48.0,
    val nearPlane: Double = 0.05
) {
    fun validate() {
        require(verticalFovDegrees in 10.0..120.0)
        require(nearPlane in 0.001..10.0)
        require((target - position).dot(target - position) > nearPlane * nearPlane)
    }
}

data class GeometryScene(
    val id: String,
    val meshes: List<GeometryMesh>,
    val camera: GeometryCamera,
    val backgroundArgb: Int = 0xFFF2F3F5.toInt()
) {
    fun validate() {
        require(id.isNotBlank() && meshes.isNotEmpty() && meshes.size <= 256)
        camera.validate()
        meshes.forEach(GeometryMesh::validate)
        require(meshes.sumOf { it.triangleIndices.size / 3 } <= 500_000)
    }
}

data class GeometryRenderFrame(
    val width: Int,
    val height: Int,
    val argbPixels: IntArray,
    val visibleTriangleCount: Int,
    val sceneId: String
) {
    init { require(width > 0 && height > 0 && argbPixels.size == width * height) }
}

/**
 * Deterministic CPU triangle rasterizer with perspective projection, a depth
 * buffer and diffuse lighting. It renders supplied metric geometry, not AI
 * image hallucinations. It intentionally does not claim CAD/BIM file parsing.
 */
object GeometrySceneRenderer {
    private data class Projected(val x: Double, val y: Double, val depth: Double)

    fun render(scene: GeometryScene, width: Int = 1280, height: Int = 720): GeometryRenderFrame {
        scene.validate()
        require(width in 64..2048 && height in 64..2048)
        require(width.toLong() * height <= 4_194_304L)
        val camera = scene.camera
        val forward = (camera.target - camera.position).normalized()
        val worldUp = GeometryVec3(0.0, 0.0, 1.0)
        // Avoid a singular camera basis when the view direction is parallel to Z.
        val referenceUp = if (abs(forward.dot(worldUp)) > 0.98) GeometryVec3(0.0, 1.0, 0.0) else worldUp
        val right = forward.cross(referenceUp).normalized()
        val up = right.cross(forward).normalized()
        val focal = (height * 0.5) / kotlin.math.tan(Math.toRadians(camera.verticalFovDegrees) * 0.5)
        val pixels = IntArray(width * height) { scene.backgroundArgb }
        val depth = DoubleArray(width * height) { Double.POSITIVE_INFINITY }
        val light = GeometryVec3(-0.45, -0.55, 0.70).normalized()
        var visible = 0

        fun project(point: GeometryVec3): Projected? {
            val relative = point - camera.position
            val z = relative.dot(forward)
            if (z <= camera.nearPlane) return null
            return Projected(
                width * 0.5 + relative.dot(right) * focal / z,
                height * 0.5 - relative.dot(up) * focal / z,
                z
            )
        }

        scene.meshes.forEach { mesh ->
            val projected = mesh.vertices.map(::project)
            val color = mesh.argb
            for (i in mesh.triangleIndices.indices step 3) {
                val ia = mesh.triangleIndices[i]
                val ib = mesh.triangleIndices[i + 1]
                val ic = mesh.triangleIndices[i + 2]
                val a3 = mesh.vertices[ia]
                val b3 = mesh.vertices[ib]
                val c3 = mesh.vertices[ic]
                val normalRaw = (b3 - a3).cross(c3 - a3)
                if (normalRaw.dot(normalRaw) < 1e-12) continue
                val normal = normalRaw.normalized()
                val pa = projected[ia] ?: continue
                val pb = projected[ib] ?: continue
                val pc = projected[ic] ?: continue
                val area = edge(pa.x, pa.y, pb.x, pb.y, pc.x, pc.y)
                if (abs(area) < 1e-8) continue
                val minX = max(0, kotlin.math.floor(min(pa.x, min(pb.x, pc.x))).toInt())
                val maxX = min(width - 1, kotlin.math.ceil(max(pa.x, max(pb.x, pc.x))).toInt())
                val minY = max(0, kotlin.math.floor(min(pa.y, min(pb.y, pc.y))).toInt())
                val maxY = min(height - 1, kotlin.math.ceil(max(pa.y, max(pb.y, pc.y))).toInt())
                if (minX > maxX || minY > maxY) continue
                val shade = (0.28 + 0.72 * max(0.0, normal.dot(light))).coerceIn(0.18, 1.0)
                val shaded = shade(color, shade)
                var triangleVisible = false
                for (y in minY..maxY) for (x in minX..maxX) {
                    val px = x + 0.5
                    val py = y + 0.5
                    val w0 = edge(pb.x, pb.y, pc.x, pc.y, px, py) / area
                    val w1 = edge(pc.x, pc.y, pa.x, pa.y, px, py) / area
                    val w2 = 1.0 - w0 - w1
                    if (w0 < -1e-8 || w1 < -1e-8 || w2 < -1e-8) continue
                    val inverseZ = w0 / pa.depth + w1 / pb.depth + w2 / pc.depth
                    if (inverseZ <= 0.0) continue
                    val z = 1.0 / inverseZ
                    val index = y * width + x
                    if (z < depth[index]) {
                        depth[index] = z
                        pixels[index] = shaded
                        triangleVisible = true
                    }
                }
                if (triangleVisible) visible++
            }
        }
        return GeometryRenderFrame(width, height, pixels, visible, scene.id)
    }

    private fun edge(ax: Double, ay: Double, bx: Double, by: Double, px: Double, py: Double) =
        (px - ax) * (by - ay) - (py - ay) * (bx - ax)

    private fun shade(argb: Int, factor: Double): Int {
        val a = (argb ushr 24) and 0xff
        val r = (((argb ushr 16) and 0xff) * factor).toInt().coerceIn(0, 255)
        val g = (((argb ushr 8) and 0xff) * factor).toInt().coerceIn(0, 255)
        val b = ((argb and 0xff) * factor).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }
}

/** Parametric room/block geometry in real metre units for early architectural previews. */
object ArchitecturalGeometry {
    fun room(widthM: Double, depthM: Double, heightM: Double, wallM: Double = 0.15): GeometryScene {
        require(widthM in 1.0..100.0 && depthM in 1.0..100.0 && heightM in 1.0..20.0)
        require(wallM in 0.05..0.5 && wallM * 2 < min(widthM, depthM))
        val meshes = listOf(
            box("floor", 0.0, 0.0, -0.08, widthM, depthM, 0.08, 0xFFB7A58B.toInt()),
            box("back-wall", 0.0, depthM - wallM, 0.0, widthM, wallM, heightM, 0xFFE7E1D6.toInt()),
            box("left-wall", 0.0, 0.0, 0.0, wallM, depthM - wallM, heightM, 0xFFD8E1E5.toInt()),
            box("right-wall", widthM - wallM, 0.0, 0.0, wallM, depthM - wallM, heightM, 0xFFD8E1E5.toInt())
        )
        val target = GeometryVec3(widthM * 0.5, depthM * 0.5, heightM * 0.42)
        val position = GeometryVec3(widthM * 1.65, -depthM * 1.8, heightM * 1.45)
        return GeometryScene("room-${widthM}x${depthM}x${heightM}", meshes,
            GeometryCamera(position, target))
    }

    private fun box(id: String, x: Double, y: Double, z: Double,
                    width: Double, depth: Double, height: Double, color: Int): GeometryMesh {
        require(width > 0 && depth > 0 && height > 0)
        val v = listOf(
            GeometryVec3(x,y,z), GeometryVec3(x+width,y,z),
            GeometryVec3(x+width,y+depth,z), GeometryVec3(x,y+depth,z),
            GeometryVec3(x,y,z+height), GeometryVec3(x+width,y,z+height),
            GeometryVec3(x+width,y+depth,z+height), GeometryVec3(x,y+depth,z+height)
        )
        val indices = intArrayOf(
            0,2,1, 0,3,2, 4,5,6, 4,6,7,
            0,1,5, 0,5,4, 1,2,6, 1,6,5,
            2,3,7, 2,7,6, 3,0,4, 3,4,7
        )
        return GeometryMesh(id, v, indices, color)
    }
}
