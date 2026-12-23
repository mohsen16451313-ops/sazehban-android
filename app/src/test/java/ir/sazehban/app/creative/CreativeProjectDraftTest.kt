package ir.sazehban.app.creative

import org.junit.Assert.assertThrows
import org.junit.Test

class CreativeProjectDraftTest {
    private fun draft(
        projectId: String = "project-1",
        images: List<String> = listOf("content://media/image/1"),
        secondsPerImage: Int = 5
    ) = CreativeProjectDraft(
        projectId = projectId,
        projectName = "پروژه آزمایشی",
        scenario = "صحنه اول",
        narration = "روایت آزمایشی",
        imageUris = images,
        audioUri = null,
        secondsPerImage = secondsPerImage,
        loopAudio = false,
        updatedAt = 1L
    )

    @Test
    fun acceptsValidDraft() {
        draft().validate()
    }

    @Test
    fun rejectsBlankProjectId() {
        assertThrows(IllegalArgumentException::class.java) {
            draft(projectId = " ").validate()
        }
    }

    @Test
    fun rejectsMoreThanFortyImages() {
        assertThrows(IllegalArgumentException::class.java) {
            draft(images = (1..41).map { "content://media/image/$it" }).validate()
        }
    }

    @Test
    fun rejectsImageUriWithoutPersistableContentScheme() {
        assertThrows(IllegalArgumentException::class.java) {
            draft(images = listOf("https://example.com/image.jpg")).validate()
        }
    }

    @Test
    fun rejectsAudioUriWithoutPersistableContentScheme() {
        assertThrows(IllegalArgumentException::class.java) {
            draft().copy(audioUri = "file:///tmp/audio.wav").validate()
        }
    }

    @Test
    fun rejectsOutOfRangeImageDuration() {
        assertThrows(IllegalArgumentException::class.java) {
            draft(secondsPerImage = 1).validate()
        }
    }
}
