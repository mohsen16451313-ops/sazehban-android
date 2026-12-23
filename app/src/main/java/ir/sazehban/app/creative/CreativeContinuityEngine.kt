package ir.sazehban.app.creative

import java.security.MessageDigest

data class CreativeCharacterProfile(
    val id: String,
    val displayName: String,
    val canonicalAppearance: String,
    val voiceProfileId: String? = null,
    val defaultWardrobe: String? = null,
    val referenceAssetIds: List<String> = emptyList(),
    val lockedTraits: Set<String> = emptySet()
)

data class CreativeLocationProfile(
    val id: String,
    val displayName: String,
    val canonicalDescription: String,
    val lightingContinuity: String? = null,
    val referenceAssetIds: List<String> = emptyList()
)

data class CreativePropProfile(
    val id: String,
    val displayName: String,
    val canonicalDescription: String,
    val referenceAssetIds: List<String> = emptyList()
)

data class CreativeStoryBible(
    val storyId: String,
    val version: Int,
    val title: String,
    val worldRules: List<String>,
    val characters: List<CreativeCharacterProfile>,
    val locations: List<CreativeLocationProfile>,
    val props: List<CreativePropProfile>
) {
    fun validate() {
        require(storyId.isNotBlank() && title.isNotBlank())
        require(version > 0)
        require(worldRules.none(String::isBlank))
        require(characters.map { it.id }.all(String::isNotBlank))
        require(locations.map { it.id }.all(String::isNotBlank))
        require(props.map { it.id }.all(String::isNotBlank))
        require(characters.map { it.id }.distinct().size == characters.size) { "شناسه شخصیت تکراری است." }
        require(locations.map { it.id }.distinct().size == locations.size) { "شناسه مکان تکراری است." }
        require(props.map { it.id }.distinct().size == props.size) { "شناسه شیء تکراری است." }
        characters.forEach {
            require(it.displayName.isNotBlank() && it.canonicalAppearance.isNotBlank())
            require(it.referenceAssetIds.none(String::isBlank))
            require(it.lockedTraits.none(String::isBlank))
        }
        locations.forEach {
            require(it.displayName.isNotBlank() && it.canonicalDescription.isNotBlank())
            require(it.referenceAssetIds.none(String::isBlank))
        }
        props.forEach {
            require(it.displayName.isNotBlank() && it.canonicalDescription.isNotBlank())
            require(it.referenceAssetIds.none(String::isBlank))
        }
    }

    /** Stable fingerprint for cache invalidation; list order does not change identity. */
    fun fingerprint(): String {
        validate()
        val canonical = buildString {
            append(storyId).append('|').append(version).append('|').append(title).append('\n')
            worldRules.sorted().forEach { append("R|").append(it).append('\n') }
            characters.sortedBy { it.id }.forEach { character ->
                append("C|").append(character.id).append('|').append(character.displayName)
                    .append('|').append(character.canonicalAppearance).append('|')
                    .append(character.voiceProfileId.orEmpty()).append('|')
                    .append(character.defaultWardrobe.orEmpty()).append('|')
                    .append(character.referenceAssetIds.sorted().joinToString(",")).append('|')
                    .append(character.lockedTraits.sorted().joinToString(",")).append('\n')
            }
            locations.sortedBy { it.id }.forEach { location ->
                append("L|").append(location.id).append('|').append(location.displayName)
                    .append('|').append(location.canonicalDescription).append('|')
                    .append(location.lightingContinuity.orEmpty()).append('|')
                    .append(location.referenceAssetIds.sorted().joinToString(",")).append('\n')
            }
            props.sortedBy { it.id }.forEach { prop ->
                append("P|").append(prop.id).append('|').append(prop.displayName)
                    .append('|').append(prop.canonicalDescription).append('|')
                    .append(prop.referenceAssetIds.sorted().joinToString(",")).append('\n')
            }
        }
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}

data class CreativeSceneContinuity(
    val sceneId: String,
    val characterIds: List<String>,
    val locationId: String?,
    val propIds: List<String>,
    val wardrobeByCharacterId: Map<String, String> = emptyMap()
)

enum class CreativeContinuitySeverity { BLOCKING, WARNING }

data class CreativeContinuityIssue(
    val severity: CreativeContinuitySeverity,
    val code: String,
    val message: String
)

object CreativeContinuityEngine {
    /**
     * Validates references and locked metadata only. It does not claim to verify
     * visual identity; that requires an image/video model and a measured QC pass.
     */
    fun validateScene(
        bible: CreativeStoryBible,
        scene: CreativeSceneContinuity
    ): List<CreativeContinuityIssue> {
        bible.validate()
        require(scene.sceneId.isNotBlank())
        val issues = mutableListOf<CreativeContinuityIssue>()
        val characters = bible.characters.associateBy { it.id }
        val locations = bible.locations.associateBy { it.id }
        val props = bible.props.associateBy { it.id }

        scene.characterIds.distinct().filterNot(characters::containsKey).forEach {
            issues += CreativeContinuityIssue(CreativeContinuitySeverity.BLOCKING,
                "UNKNOWN_CHARACTER", "شخصیت $it در دفتر داستان تعریف نشده است.")
        }
        scene.locationId?.takeIf { it !in locations }?.let {
            issues += CreativeContinuityIssue(CreativeContinuitySeverity.BLOCKING,
                "UNKNOWN_LOCATION", "مکان $it در دفتر داستان تعریف نشده است.")
        }
        scene.propIds.distinct().filterNot(props::containsKey).forEach {
            issues += CreativeContinuityIssue(CreativeContinuitySeverity.BLOCKING,
                "UNKNOWN_PROP", "شیء $it در دفتر داستان تعریف نشده است.")
        }
        scene.wardrobeByCharacterId.forEach { (characterId, wardrobe) ->
            val character = characters[characterId]
            if (character == null) {
                issues += CreativeContinuityIssue(CreativeContinuitySeverity.BLOCKING,
                    "WARDROBE_WITHOUT_CHARACTER", "لباس برای شخصیت تعریف‌نشده $characterId ثبت شده است.")
            } else if (wardrobe.isBlank()) {
                issues += CreativeContinuityIssue(CreativeContinuitySeverity.BLOCKING,
                    "EMPTY_WARDROBE", "لباس شخصیت \${character.displayName} خالی است.")
            } else if ("wardrobe" in character.lockedTraits &&
                !character.defaultWardrobe.isNullOrBlank() &&
                wardrobe != character.defaultWardrobe
            ) {
                issues += CreativeContinuityIssue(CreativeContinuitySeverity.WARNING,
                    "LOCKED_WARDROBE_CHANGED", "لباس قفل‌شده شخصیت \${character.displayName} تغییر کرده؛ تأیید کارگردان لازم است.")
            }
        }
        return issues
    }
}
