package ir.sazehban.app.creative

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Device-side stress test: every iteration runs the metric geometry rasterizer,
 * encodes a real PNG with Android Bitmap, fsyncs it, validates the PNG signature,
 * and computes SHA-256. No fixture image is copied or reused.
 */
@RunWith(AndroidJUnit4::class)
class GeometryRendererThousandRealPngRendersTest {
    @Test
    fun rendersAndValidatesOneThousandIndependentPngFiles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val renderer = AndroidGeometryPngRenderer(context)
        val outputs = ArrayList<File>(1_000)
        var successes = 0
        val failures = ArrayList<String>()
        val startedAt = System.nanoTime()

        repeat(1_000) { index ->
            try {
                val widthM = 3.6 + (index % 9) * 0.1
                val depthM = 4.2 + (index % 7) * 0.1
                val heightM = 2.5 + (index % 5) * 0.05
                val result = renderer.renderRoom(
                    widthM = widthM,
                    depthM = depthM,
                    heightM = heightM,
                    pixelWidth = 160,
                    pixelHeight = 120
                )
                assertTrue("Render $index produced no visible triangles", result.visibleTriangles > 0)
                assertEquals(160, result.width)
                assertEquals(120, result.height)
                assertTrue("Render $index output file is missing or empty", result.file.isFile && result.file.length() > 128L)
                val signature = ByteArray(8)
                result.file.inputStream().use { input -> assertEquals(8, input.read(signature)) }
                assertTrue("Render $index did not produce a PNG", signature.contentEquals(
                    byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)
                ))
                assertTrue("Render $index SHA-256 is invalid", result.sha256.matches(Regex("[a-f0-9]{64}")))
                outputs += result.file
                successes++
            } catch (error: Throwable) {
                failures += "render[$index] ${error.javaClass.simpleName}: ${error.message}"
            }
        }

        val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
        try {
            assertEquals("Expected 1,000 successful real PNG renders; failures=$failures; elapsedMs=$elapsedMs", 1_000, successes)
            assertEquals("A render output path was reused", 1_000, outputs.map { it.absolutePath }.toSet().size)
        } finally {
            outputs.forEach { it.delete() }
        }
    }
}
