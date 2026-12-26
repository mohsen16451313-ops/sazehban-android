package ir.sazehban.app.creative

import org.junit.Assert.*
import org.junit.Test

class CreativeEngineRegistryTest {
    private fun engine(id: String, output: String) = object : CreativeTaskEngine {
        override val engineId = id
        override fun execute(input: CreativeTaskInput) = CreativeTaskOutput(output, 90)
    }

    private fun descriptor(
        id: String,
        revision: Long = 1L,
        priority: Int = 100,
        enabled: Boolean = true,
        capabilities: Set<String> = setOf("image.generate")
    ) = CreativeEngineDescriptor(
        engineId = id,
        engineVersion = "1.0.$revision",
        revision = revision,
        priority = priority,
        enabled = enabled,
        capabilities = capabilities
    )

    @Test fun registrationRejectsDuplicateIdsAndManifestMismatch() {
        val registry = CreativeEngineRegistry()
        registry.register(engine("local-image", "a"), descriptor("local-image"))
        try {
            registry.register(engine("local-image", "b"), descriptor("local-image"))
            fail("duplicate engine id must be rejected")
        } catch (_: IllegalArgumentException) { }
        try {
            registry.register(engine("different-id", "c"), descriptor("manifest-id"))
            fail("engine/manifest mismatch must be rejected")
        } catch (_: IllegalArgumentException) { }
        assertEquals(1, registry.snapshot().size)
    }

    @Test fun replacementRequiresHigherRevisionAndSameContract() {
        val registry = CreativeEngineRegistry()
        registry.register(engine("local-image", "v1"), descriptor("local-image"))
        try {
            registry.replace(engine("local-image", "old"), descriptor("local-image", revision = 1))
            fail("same revision must not replace")
        } catch (_: IllegalArgumentException) { }
        registry.replace(engine("local-image", "v2"), descriptor("local-image", revision = 2))
        assertEquals("v2", registry.resolve("local-image")!!.execute(
            CreativeTaskInput("p", CreativeTaskSpec(
                "t", "local-image", idempotencyKey = "idempotency-key-0001"
            ), emptyMap())
        ).outputReference)
    }

    @Test fun disablingAndConditionalRemovalProtectNewerEngineRevision() {
        val registry = CreativeEngineRegistry()
        registry.register(engine("local-image", "v1"), descriptor("local-image"))
        assertTrue(registry.setEnabled("local-image", false))
        assertNull(registry.resolve("local-image"))
        assertTrue(registry.setEnabled("local-image", true))
        registry.replace(engine("local-image", "v2"), descriptor("local-image", revision = 2))
        assertFalse(registry.unregister("local-image", expectedRevision = 1))
        assertEquals(2L, registry.snapshot().single().revision)
        assertTrue(registry.unregister("local-image", expectedRevision = 2))
    }

    @Test fun capabilityCandidatesHaveDeterministicPriorityOrder() {
        val registry = CreativeEngineRegistry()
        registry.register(engine("remote-image", "r"), descriptor("remote-image", priority = 50))
        registry.register(engine("local-image", "l"), descriptor("local-image", priority = 10))
        registry.register(engine("audio", "a"), descriptor("audio", capabilities = setOf("audio.tts")))
        assertEquals(
            listOf("local-image", "remote-image"),
            registry.candidates("image.generate").map { it.descriptor.engineId }
        )
        assertTrue(registry.candidates("video.generate").isEmpty())
    }

    @Test fun legacyListConstructorStillCreatesUsableRegistry() {
        val registry = CreativeEngineRegistry.from(listOf(engine("legacy", "ok")))
        assertNotNull(registry.resolve("legacy"))
    }
}
