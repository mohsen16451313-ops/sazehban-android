package ir.sazehban.app.creative

import java.io.File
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
    fun acceptsGeneratedAudioInsideAppOwnedDirectory() {
        val root = File(System.getProperty("java.io.tmpdir"), "sazehban-test/media_exports")
        val audio = File(root, "narration.wav")
        draft().copy(audioUri = audio.toURI().toString()).validate(root)
    }

    @Test
    fun rejectsGeneratedAudioOutsideAppOwnedDirectory() {
        val root = File(System.getProperty("java.io.tmpdir"), "sazehban-test/media_exports")
        val outside = File(root.parentFile, "outside.wav")
        assertThrows(IllegalArgumentException::class.java) {
            draft().copy(audioUri = outside.toURI().toString()).validate(root)
        }
    }

    @Test
    fun acceptsStoryBibleBoundToTheSameProject() {
        val bible = CreativeStoryBible(
            storyId = "project-1",
            version = 1,
            title = "دفتر داستان",
            worldRules = listOf("ثبات ویژگی‌های شخصیت"),
            characters = listOf(
                CreativeCharacterProfile(
                    id = "hero",
                    displayName = "قهرمان",
                    canonicalAppearance = "لباس تاریخی آبی",
                    defaultWardrobe = "لباس تاریخی آبی",
                    lockedTraits = setOf("wardrobe")
                )
            ),
            locations = listOf(
                CreativeLocationProfile("palace", "کاخ", "تالار سنگی")
            ),
            props = listOf(
                CreativePropProfile("seal", "مهر", "مهر سلطنتی")
            )
        )
        draft().copy(storyBible = bible).validate()
    }

    @Test
    fun rejectsStoryBibleFromAnotherProject() {
        val bible = CreativeStoryBible(
            storyId = "another-project",
            version = 1,
            title = "دفتر داستان",
            worldRules = emptyList(),
            characters = emptyList(),
            locations = emptyList(),
            props = emptyList()
        )
        assertThrows(IllegalArgumentException::class.java) {
            draft().copy(storyBible = bible).validate()
        }
    }

    private fun storyBible() = CreativeStoryBible(
        storyId = "project-1", version = 1, title = "دفتر داستان",
        worldRules = emptyList(),
        characters = listOf(CreativeCharacterProfile("hero", "قهرمان", "چهره ثابت")),
        locations = listOf(CreativeLocationProfile("palace", "کاخ", "تالار سنگی")),
        props = listOf(CreativePropProfile("seal", "مهر", "مهر سلطنتی"))
    )

    @Test
    fun acceptsSceneContinuityWithKnownReferences() {
        val scene = CreativeSceneContinuity(
            sceneId = "scene-1", characterIds = listOf("hero"),
            locationId = "palace", propIds = listOf("seal")
        )
        draft().copy(storyBible = storyBible(), sceneContinuity = listOf(scene)).validate()
    }

    @Test
    fun rejectsSceneContinuityWithUnknownCharacterReference() {
        val scene = CreativeSceneContinuity(
            sceneId = "scene-1", characterIds = listOf("missing"),
            locationId = "palace", propIds = emptyList()
        )
        assertThrows(IllegalArgumentException::class.java) {
            draft().copy(storyBible = storyBible(), sceneContinuity = listOf(scene)).validate()
        }
    }

    @Test
    fun rejectsDuplicateSceneContinuityIds() {
        val scene = CreativeSceneContinuity("scene-1", emptyList(), null, emptyList())
        assertThrows(IllegalArgumentException::class.java) {
            draft().copy(sceneContinuity = listOf(scene, scene)).validate()
        }
    }

    @Test
    fun rejectsOutOfRangeImageDuration() {
        assertThrows(IllegalArgumentException::class.java) {
            draft(secondsPerImage = 1).validate()
        }
    }
}
