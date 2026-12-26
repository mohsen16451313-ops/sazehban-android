package ir.sazehban.app.creative

/**
 * Bounded IFC STEP metadata reader.
 *
 * It reads IFC-SPF records and spatial relationships without pretending to
 * decode product geometry. Unsupported geometry is deliberately omitted.
 */
data class IfcStepEntity(
    val id: Long,
    val type: String,
    val arguments: List<String>
)

data class IfcSpatialNode(
    val id: Long,
    val type: String,
    val globalId: String?,
    val name: String?,
    val parentId: Long?,
    val childIds: List<Long>
)

data class IfcUnitInfo(
    val unitType: String,
    val name: String,
    val prefix: String?,
    val scaleToSi: Double?
)

data class IfcStepSummary(
    val schema: String?,
    val entityCount: Int,
    val typeCounts: Map<String, Int>,
    val projectCount: Int,
    val siteCount: Int,
    val buildingCount: Int,
    val storeyCount: Int,
    val spaceCount: Int,
    val elementCount: Int,
    val spatialNodes: List<IfcSpatialNode>,
    val units: List<IfcUnitInfo>,
    val aggregateRelationshipCount: Int,
    val containmentRelationshipCount: Int
)

object IfcStepMetadataParser {
    private const val MAX_SOURCE_CHARS = 30_000_000
    private const val MAX_ENTITIES = 500_000
    private const val MAX_ARGUMENTS = 2_000
    private const val MAX_NESTING = 128

    fun parse(source: String): IfcStepSummary {
        require(source.isNotBlank() && source.length <= MAX_SOURCE_CHARS) {
            "فایل IFC خالی یا بزرگ‌تر از ۳۰ مگابایت است."
        }
        val schema = Regex("FILE_SCHEMA\\s*\\(\\s*\\(\\s*'([^']+)'", RegexOption.IGNORE_CASE)
            .find(source)?.groupValues?.getOrNull(1)
        val entities = scanEntities(source)
        require(entities.isNotEmpty()) { "هیچ رکورد IFC STEP معتبر پیدا نشد." }
        val byId = entities.associateBy { it.id }
        require(byId.size == entities.size) { "شناسه رکورد IFC تکراری است." }

        val aggregateChildren = linkedMapOf<Long, MutableList<Long>>()
        val parentByChild = linkedMapOf<Long, Long>()
        fun assignParent(child: Long, parent: Long) {
            require(byId.containsKey(child) && byId.containsKey(parent)) { "رابطه IFC به شناسه رکورد ناموجود اشاره می‌کند." }
            require(child != parent) { "یک رکورد IFC نمی‌تواند والد خودش باشد." }
            val previous = parentByChild.putIfAbsent(child, parent)
            require(previous == null || previous == parent) { "رکورد IFC بیش از یک والد ساختاری/مکانی دارد: #$child" }
        }
        var aggregateCount = 0
        var containmentCount = 0
        entities.forEach { entity ->
            when (entity.type) {
                "IFCRELAGGREGATES" -> {
                    val parent = entity.arguments.getOrNull(4)?.reference()
                        ?: throw IllegalArgumentException("والد رابطه IFCRELAGGREGATES معتبر نیست.")
                    val children = entity.arguments.getOrNull(5)?.references().orEmpty()
                    require(children.isNotEmpty() && children.distinct().size == children.size) {
                        "فهرست فرزندان رابطه IFCRELAGGREGATES خالی یا تکراری است."
                    }
                    children.forEach { child -> assignParent(child, parent) }
                    aggregateCount++
                    aggregateChildren.getOrPut(parent) { mutableListOf() }.addAll(children)
                }
                "IFCRELCONTAINEDINSPATIALSTRUCTURE" -> {
                    val children = entity.arguments.getOrNull(4)?.references().orEmpty()
                    val parent = entity.arguments.getOrNull(5)?.reference()
                        ?: throw IllegalArgumentException("ساختار مکانی رابطه IFCRELCONTAINEDINSPATIALSTRUCTURE معتبر نیست.")
                    require(children.isNotEmpty() && children.distinct().size == children.size) {
                        "فهرست عناصر رابطه IFCRELCONTAINEDINSPATIALSTRUCTURE خالی یا تکراری است."
                    }
                    require(byId.containsKey(parent) && children.all { byId.containsKey(it) }) {
                        "رابطه IFCRELCONTAINEDINSPATIALSTRUCTURE به شناسه رکورد ناموجود اشاره می‌کند."
                    }
                    // Spatial containment is not the same relation as decomposition;
                    // keep it out of the single-parent aggregation hierarchy map.
                    containmentCount++
                }
            }
        }

        // A decomposition hierarchy must be acyclic. Use iterative path colouring to
        // avoid recursion depth failures on large IFC files.
        val hierarchyState = HashMap<Long, Int>(parentByChild.size)
        parentByChild.keys.forEach { start ->
            if (hierarchyState[start] == 2) return@forEach
            val path = mutableListOf<Long>()
            var current: Long? = start
            while (current != null && hierarchyState[current] == null) {
                hierarchyState[current] = 1
                path += current
                current = parentByChild[current]
            }
            require(current == null || hierarchyState[current] != 1) {
                "چرخه در روابط تجزیه فضایی IFC شناسایی شد."
            }
            path.forEach { hierarchyState[it] = 2 }
        }

        val spatialTypes = setOf(
            "IFCPROJECT", "IFCSITE", "IFCBUILDING",
            "IFCBUILDINGSTOREY", "IFCSPACE"
        )
        val spatialNodes = entities.asSequence()
            .filter { it.type in spatialTypes }
            .map { entity ->
                IfcSpatialNode(
                    id = entity.id,
                    type = entity.type,
                    globalId = entity.arguments.getOrNull(0)?.ifcString(),
                    name = entity.arguments.getOrNull(2)?.ifcString(),
                    parentId = parentByChild[entity.id],
                    childIds = aggregateChildren[entity.id].orEmpty().distinct()
                )
            }.toList()

        val unitEntities = entities.filter { it.type == "IFCSIUNIT" || it.type == "IFCCONVERSIONBASEDUNIT" }
        val units = unitEntities.mapNotNull { unit ->
            if (unit.type == "IFCSIUNIT") {
                val unitType = unit.arguments.getOrNull(1)?.trim()?.removePrefix(".")?.removeSuffix(".") ?: return@mapNotNull null
                val prefix = unit.arguments.getOrNull(2)?.let { token ->
                    token.takeIf { it.startsWith(".") && it.endsWith(".") }?.removeSurrounding(".")
                }
                val name = unit.arguments.getOrNull(3)?.trim()?.removeSurrounding(".") ?: return@mapNotNull null
                val scale = siScale(prefix, name, unitType)
                IfcUnitInfo(unitType, name, prefix, scale)
            } else {
                val unitType = unit.arguments.getOrNull(1)?.trim()?.removeSurrounding(".") ?: return@mapNotNull null
                val name = unit.arguments.getOrNull(2)?.ifcString() ?: unit.arguments.getOrNull(3)?.ifcString() ?: "واحد تبدیل‌مبنا"
                IfcUnitInfo(unitType, name, null, null)
            }
        }

        val typeCounts = entities.groupingBy { it.type }.eachCount().toSortedMap()
        val elementCount = entities.count { it.type.startsWith("IFC") &&
            (it.type.startsWith("IFCBUILDINGELEMENT") || it.type in setOf(
                "IFCDOOR", "IFCWINDOW", "IFCFURNISHINGELEMENT", "IFCFLOWTERMINAL",
                "IFCDISTRIBUTIONELEMENT", "IFCSTAIR", "IFCRAILING", "IFCPLATE",
                "IFCMEMBER", "IFCBEAM", "IFCCOLUMN", "IFCWALL", "IFCSLAB",
                "IFCROOF", "IFCCURTAINWALL", "IFCFOOTING", "IFCPILE"
            ))
        }
        return IfcStepSummary(
            schema = schema,
            entityCount = entities.size,
            typeCounts = typeCounts,
            projectCount = typeCounts["IFCPROJECT"] ?: 0,
            siteCount = typeCounts["IFCSITE"] ?: 0,
            buildingCount = typeCounts["IFCBUILDING"] ?: 0,
            storeyCount = typeCounts["IFCBUILDINGSTOREY"] ?: 0,
            spaceCount = typeCounts["IFCSPACE"] ?: 0,
            elementCount = elementCount,
            spatialNodes = spatialNodes,
            units = units,
            aggregateRelationshipCount = aggregateCount,
            containmentRelationshipCount = containmentCount
        )
    }

    private fun scanEntities(source: String): List<IfcStepEntity> {
        val result = ArrayList<IfcStepEntity>()
        var cursor = Regex("\\bDATA\\s*;", RegexOption.IGNORE_CASE).find(source)?.range?.last?.plus(1)
            ?: throw IllegalArgumentException("بخش DATA در فایل IFC پیدا نشد.")
        while (cursor < source.length) {
            while (cursor < source.length && (source[cursor].isWhitespace() || source[cursor] == ',')) cursor++
            if (cursor >= source.length || source.regionMatches(cursor, "ENDSEC", 0, 6, true)) break
            if (source[cursor] != '#') { cursor++; continue }
            val start = cursor++
            val idStart = cursor
            while (cursor < source.length && source[cursor].isDigit()) cursor++
            val id = source.substring(idStart, cursor).toLongOrNull()
                ?: throw IllegalArgumentException("شناسه رکورد IFC در موقعیت $start معتبر نیست.")
            while (cursor < source.length && source[cursor].isWhitespace()) cursor++
            require(cursor < source.length && source[cursor++] == '=') { "علامت مساوی رکورد IFC پیدا نشد." }
            while (cursor < source.length && source[cursor].isWhitespace()) cursor++
            val typeStart = cursor
            while (cursor < source.length && (source[cursor].isLetterOrDigit() || source[cursor] == '_')) cursor++
            val type = source.substring(typeStart, cursor).uppercase()
            require(type.startsWith("IFC") && type.length in 4..96) { "نوع رکورد IFC در شناسه #$id معتبر نیست." }
            while (cursor < source.length && source[cursor].isWhitespace()) cursor++
            require(cursor < source.length && source[cursor++] == '(') { "آغاز آرگومان‌های رکورد #$id پیدا نشد." }

            val args = ArrayList<String>()
            var tokenStart = cursor
            var depth = 1
            var inString = false
            while (cursor < source.length && depth > 0) {
                val ch = source[cursor]
                if (ch == '\'') {
                    if (inString && cursor + 1 < source.length && source[cursor + 1] == '\'') {
                        cursor += 2
                        continue
                    }
                    inString = !inString
                } else if (!inString) {
                    when (ch) {
                        '(' -> {
                            depth++
                            require(depth <= MAX_NESTING) { "عمق ساختار IFC بیش از حد مجاز است." }
                        }
                        ')' -> {
                            depth--
                            if (depth == 0) {
                                args += source.substring(tokenStart, cursor).trim()
                                break
                            }
                        }
                        ',' -> if (depth == 1) {
                            args += source.substring(tokenStart, cursor).trim()
                            require(args.size <= MAX_ARGUMENTS) { "تعداد آرگومان‌های رکورد IFC بیش از حد مجاز است." }
                            tokenStart = cursor + 1
                        }
                    }
                }
                cursor++
            }
            require(depth == 0 && !inString) { "رکورد IFC #$id بسته نشده یا رشته آن ناقص است." }
            require(cursor + 1 < source.length && source[cursor + 1] == ';') {
                "پایان رکورد IFC #$id با ; مشخص نشده است."
            }
            cursor += 2
            result += IfcStepEntity(id, type, args)
            require(result.size <= MAX_ENTITIES) { "تعداد رکوردهای IFC از حد مجاز بیشتر است." }
        }
        return result
    }

    private fun String.reference(): Long? = Regex("^\\s*#(\\d+)\\s*$").matchEntire(this)?.groupValues?.get(1)?.toLongOrNull()
    private fun String.references(): List<Long> = Regex("#(\\d+)").findAll(this).mapNotNull { it.groupValues[1].toLongOrNull() }.toList()
    private fun String.ifcString(): String? = trim().takeIf { it.startsWith("'") && it.endsWith("'") }
        ?.removeSurrounding("'")?.replace("''", "'")

    private fun siScale(prefix: String?, name: String, unitType: String): Double? {
        val base = when (name.uppercase()) {
            "METRE" -> 1.0
            "SQUARE_METRE" -> 1.0
            "CUBIC_METRE" -> 1.0
            else -> return null
        }
        val factor = when (prefix?.uppercase()) {
            null -> 1.0
            "EXA" -> 1e18
            "PETA" -> 1e15
            "TERA" -> 1e12
            "GIGA" -> 1e9
            "MEGA" -> 1e6
            "KILO" -> 1e3
            "HECTO" -> 1e2
            "DECA" -> 1e1
            "DECI" -> 1e-1
            "CENTI" -> 1e-2
            "MILLI" -> 1e-3
            "MICRO" -> 1e-6
            "NANO" -> 1e-9
            else -> return null
        }
        val power = when (unitType.uppercase()) {
            "LENGTHUNIT" -> 1
            "AREAUNIT" -> 2
            "VOLUMEUNIT" -> 3
            else -> return null
        }
        return Math.pow(factor, power.toDouble()) * base
    }
}
