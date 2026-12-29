package ir.sazehban.app.ai.runtime

data class SazehbanLocalModelDescriptor(
    val id: String,
    val displayName: String,
    val fileName: String,
    val modelCardUrl: String,
    val license: String,
    val estimatedSizeLabel: String,
    val minFileBytes: Long,
    val maxFileBytes: Long,
    val minRecommendedRamBytes: Long,
    val minAvailableRamBytes: Long,
    val repositoryRevision: String? = null,
    val expectedSha256: String? = null,
    val expectedSizeBytes: Long? = null
)

/** Curated, open-license model catalog; model weights are never bundled in the APK. */
object SazehbanLocalModelCatalog {
    private const val GIB = 1024L * 1024L * 1024L
    val models = listOf(
        SazehbanLocalModelDescriptor(
            id = "qwen3-0.6b-int4",
            displayName = "Qwen3 0.6B · INT4",
            fileName = "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm",
            modelCardUrl = "https://huggingface.co/litert-community/Qwen3-0.6B",
            license = "Apache-2.0",
            estimatedSizeLabel = "حدود ۳۲۸ مگابایت",
            minFileBytes = 250_000_000L,
            maxFileBytes = 400_000_000L,
            minRecommendedRamBytes = 4L * GIB,
            // The current GPU-composite export has measured ~1.9 GiB peak RSS; reserve headroom.
            minAvailableRamBytes = 2_560L * 1024L * 1024L,
            repositoryRevision = "e6687177e00897731e7716267eebd4eba0dde7c2",
            expectedSha256 = "03e7da1eb1108b50dffaa9bb52cc7bcbad2eb0c66ca990267f480c1e545d2856",
            expectedSizeBytes = 344_671_744L
        ),
        SazehbanLocalModelDescriptor(
            id = "qwen3-1.7b-int4",
            displayName = "Qwen3 1.7B · INT4",
            fileName = "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
            modelCardUrl = "https://huggingface.co/litert-community/Qwen3-1.7B",
            license = "Apache-2.0",
            estimatedSizeLabel = "حدود ۹۳۲ مگابایت",
            minFileBytes = 850_000_000L,
            maxFileBytes = 1_050_000_000L,
            minRecommendedRamBytes = 8L * GIB,
            minAvailableRamBytes = 3_500L * 1024L * 1024L
        )
    )

    fun findById(id: String): SazehbanLocalModelDescriptor? = models.firstOrNull { it.id == id }

    fun findCandidate(fileName: String, sizeBytes: Long): SazehbanLocalModelDescriptor? =
        models.firstOrNull { it.fileName == fileName && sizeBytes in it.minFileBytes..it.maxFileBytes }
}
