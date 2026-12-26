package ir.sazehban.app.creative

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import ir.sazehban.app.ProjectIdentity
import ir.sazehban.app.data.SazehbanDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class Media3ExportWorkerTest {
    @Test
    fun realMedia3ExportRunsThroughWorkManagerOrchestratorAndRoomCheckpoint() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val source = File(context.cacheDir, "media3-worker-test.png")
        val bitmap = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.rgb(24, 32, 48))
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            for (index in 0 until 8) {
                paint.color = Color.rgb(30 + index * 24, 70 + index * 15, 210 - index * 18)
                canvas.drawRect(index * 80f, 0f, index * 80f + 42f, 360f, paint)
            }
            paint.color = Color.WHITE
            canvas.drawCircle(320f, 180f, 62f, paint)
            java.io.FileOutputStream(source).use { output ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            }
        } finally {
            bitmap.recycle()
        }
        val requestId = UUID.randomUUID().toString().replace("-", "")
        val projectId = "media3-instrumentation-project"
        val organizationId = ProjectIdentity.LOCAL_ORGANIZATION_ID
        Media3ExportWorker.persistRequest(
            context = context,
            requestId = requestId,
            projectId = projectId,
            organizationId = organizationId,
            imageUris = listOf(Uri.fromFile(source).toString()),
            secondsPerImage = 2,
            audioUri = null,
            loopAudio = false
        )
        val input = Data.Builder()
            .putString(Media3ExportWorker.KEY_PROJECT_ID, projectId)
            .putString(Media3ExportWorker.KEY_ORGANIZATION_ID, organizationId)
            .putString(Media3ExportWorker.KEY_REQUEST_ID, requestId)
            .build()
        val request = OneTimeWorkRequestBuilder<Media3ExportWorker>()
            .setInputData(input)
            .build()
        val manager = WorkManager.getInstance(context)
        try {
            manager.enqueue(request).result.get(10, TimeUnit.SECONDS)
            var info = requireNotNull(manager.getWorkInfoById(request.id).get(10, TimeUnit.SECONDS)) {
                "WorkManager did not return an initial work record."
            }
            val deadline = System.currentTimeMillis() + 120_000L
            while (info.state == WorkInfo.State.ENQUEUED || info.state == WorkInfo.State.RUNNING ||
                info.state == WorkInfo.State.BLOCKED
            ) {
                assertTrue("Media3 export exceeded 120 seconds", System.currentTimeMillis() < deadline)
                Thread.sleep(250L)
                info = requireNotNull(manager.getWorkInfoById(request.id).get(10, TimeUnit.SECONDS)) {
                    "WorkManager work record disappeared while waiting for completion."
                }
            }
            assertEquals("WorkManager export failed: ${info.state}; reason=${info.outputData.getString(Media3ExportWorker.KEY_FAILURE_REASON)}", WorkInfo.State.SUCCEEDED, info.state)
            val reference = info.outputData.getString(Media3ExportWorker.KEY_OUTPUT_REFERENCE)
            assertNotNull(reference)
            val output = File(Uri.parse(requireNotNull(reference)).path!!)
            assertTrue(output.exists() && output.length() > 4096L)
            val checksum = info.outputData.getString(Media3ExportWorker.KEY_SHA256)
            assertTrue(checksum.orEmpty().matches(Regex("[a-f0-9]{64}")))

            // Confirm the exported scene changes across presentation timestamps; a static
            // slideshow frame must not pass this animation regression check.
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(output.absolutePath)
                val firstFrame = requireNotNull(retriever.getFrameAtTime(100_000L, MediaMetadataRetriever.OPTION_CLOSEST))
                val laterFrame = requireNotNull(retriever.getFrameAtTime(1_800_000L, MediaMetadataRetriever.OPTION_CLOSEST))
                try {
                    var sampledDifference = 0L
                    for (y in 24 until minOf(firstFrame.height, laterFrame.height) step 24) {
                        for (x in 24 until minOf(firstFrame.width, laterFrame.width) step 24) {
                            val a = firstFrame.getPixel(x, y)
                            val b = laterFrame.getPixel(x, y)
                            sampledDifference += kotlin.math.abs(Color.red(a) - Color.red(b))
                            sampledDifference += kotlin.math.abs(Color.green(a) - Color.green(b))
                            sampledDifference += kotlin.math.abs(Color.blue(a) - Color.blue(b))
                        }
                    }
                    assertTrue("The camera-motion effect did not change rendered frames: $sampledDifference", sampledDifference > 1_000L)
                } finally {
                    firstFrame.recycle()
                    laterFrame.recycle()
                }
            } finally {
                retriever.release()
            }

            val database = SazehbanDatabase.get(context)
            val checkpoint = runBlocking(Dispatchers.IO) {
                database.creativeTaskCheckpoints().findCompleted(
                    organizationId, projectId, "media3-export", requestId
                )
            }
            assertNotNull("Room completion checkpoint was not persisted", checkpoint)
            assertEquals(reference, checkpoint?.outputReference)

            val history = runBlocking(Dispatchers.IO) {
                ir.sazehban.app.data.CreativeMediaExportHistoryRepository(database)
                    .recent(organizationId, projectId)
                    .singleOrNull { it.requestId == requestId }
            }
            assertNotNull("Durable export history was not persisted", history)
            assertEquals(ir.sazehban.app.data.CreativeMediaExportEntity.COMPLETED, history?.status)
            assertEquals(reference, history?.outputReference)
            assertEquals("video/mp4", history?.mimeType)
            assertTrue((history?.durationMs ?: 0L) >= 2_000L)
            assertEquals(output.length(), history?.byteCount)
            assertEquals(checksum, history?.sha256)
            assertNotNull(history?.completedAt)
        } finally {
            manager.cancelWorkById(request.id)
            source.delete()
        }
    }
}
