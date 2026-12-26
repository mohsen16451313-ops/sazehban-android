package ir.sazehban.app.creative

import kotlin.math.PI
import kotlin.math.abs

sealed interface DxfEntity {
    val layer: String
    data class Line(val x1: Double, val y1: Double, val x2: Double, val y2: Double, override val layer: String) : DxfEntity
    data class Polyline(val points: List<Pair<Double, Double>>, val closed: Boolean, override val layer: String) : DxfEntity
    data class Circle(val x: Double, val y: Double, val radius: Double, override val layer: String) : DxfEntity
    data class Arc(val x: Double, val y: Double, val radius: Double, val startDegrees: Double, val endDegrees: Double, override val layer: String) : DxfEntity
    data class Text(val x: Double, val y: Double, val height: Double, val value: String, override val layer: String) : DxfEntity
}

data class DxfBounds(val minX: Double, val minY: Double, val maxX: Double, val maxY: Double) {
    val width: Double get() = maxX - minX
    val height: Double get() = maxY - minY
}

data class DxfMeasurement(
    val entityCount: Int,
    val lineLengthM: Double,
    val polylineLengthM: Double,
    val closedPolylineAreaM2: Double,
    val circleCircumferenceM: Double,
    val circleAreaM2: Double,
    val arcLengthM: Double,
    val textCount: Int,
    val bounds: DxfBounds?,
    val unitName: String,
    val scaleToMetres: Double
)

data class DxfDrawing(val entities: List<DxfEntity>, val measurement: DxfMeasurement)

object DxfDrawingParser {
    private const val MAX_SOURCE_CHARS = 10_000_000
    private const val MAX_ENTITIES = 100_000
    private const val MAX_POLYLINE_VERTICES = 100_000
    private const val MAX_ABS_COORDINATE = 1.0e12

    fun parse(source: String): DxfDrawing {
        require(source.isNotBlank() && source.length <= MAX_SOURCE_CHARS) { "فایل DXF خالی یا بیش از حد بزرگ است." }
        val lines = source.trimEnd('\r', '\n').replace("\r\n", "\n").replace('\r', '\n').split('\n')
        require(lines.size >= 4 && lines.size % 2 == 0) { "ساختار جفت‌کد DXF ناقص است." }
        val codes = ArrayList<Pair<Int, String>>(lines.size / 2)
        var i = 0
        while (i + 1 < lines.size) {
            val code = lines[i].trim().toIntOrNull() ?: throw IllegalArgumentException("کد گروه DXF در خط ${i + 1} معتبر نیست.")
            codes += code to lines[i + 1].trimEnd()
            i += 2
        }

        var unitsCode = 0
        var inHeader = false
        var expectUnits = false
        var inEntities = false
        val entities = ArrayList<DxfEntity>()
        var cursor = 0
        while (cursor < codes.size) {
            val (code, value) = codes[cursor]
            if (code == 0 && value == "SECTION") {
                val section = codes.getOrNull(cursor + 1)?.takeIf { it.first == 2 }?.second
                inHeader = section == "HEADER"
                inEntities = section == "ENTITIES"
                cursor += 2
                continue
            }
            if (code == 0 && value == "ENDSEC") {
                inHeader = false
                inEntities = false
                cursor++
                continue
            }
            if (inHeader) {
                if (code == 9) expectUnits = value == "$" + "INSUNITS"
                else if (expectUnits && code == 70) {
                    unitsCode = value.trim().toIntOrNull() ?: 0
                    expectUnits = false
                }
            }
            if (inEntities && code == 0) {
                val type = value.uppercase()
                val fields = linkedMapOf<Int, MutableList<String>>()
                cursor++
                while (cursor < codes.size && codes[cursor].first != 0) {
                    val (fieldCode, fieldValue) = codes[cursor]
                    fields.getOrPut(fieldCode) { mutableListOf() }.add(fieldValue.trim())
                    cursor++
                }
                if (type == "POLYLINE") {
                    val flags = fields[70]?.firstOrNull()?.toIntOrNull() ?: 0
                    require(flags and (8 or 16 or 64) == 0) {
                        "چندخطی سه‌بعدی یا دارای مختصات غیرصفحه‌ای فعلاً پشتیبانی نمی‌شود."
                    }
                    val points = mutableListOf<Pair<Double, Double>>()
                    while (cursor < codes.size && codes[cursor].first == 0 && codes[cursor].second.uppercase() == "VERTEX") {
                        cursor++
                        val vertexFields = linkedMapOf<Int, MutableList<String>>()
                        while (cursor < codes.size && codes[cursor].first != 0) {
                            val (vertexCode, vertexValue) = codes[cursor]
                            vertexFields.getOrPut(vertexCode) { mutableListOf() }.add(vertexValue.trim())
                            cursor++
                        }
                        fun coordinate(code: Int): Double {
                            val value = vertexFields[code]?.firstOrNull()?.toDoubleOrNull()
                                ?: throw IllegalArgumentException("مختصات چندخطی قدیمی در کد $code نامعتبر است.")
                            require(value.isFinite() && abs(value) <= MAX_ABS_COORDINATE) { "مختصات چندخطی قدیمی خارج از محدوده عددی امن است." }
                            return value
                        }
                        points += coordinate(10) to coordinate(20)
                        require(points.size <= MAX_POLYLINE_VERTICES) { "تعداد رأس‌های چندخطی از حد مجاز بیشتر است." }
                    }
                    require(cursor < codes.size && codes[cursor].first == 0 &&
                        codes[cursor].second.uppercase() == "SEQEND") {
                        "پایان دنباله چندخطی قدیمی DXF (SEQEND) پیدا نشد."
                    }
                    cursor++
                    while (cursor < codes.size && codes[cursor].first != 0) cursor++
                    require(points.size >= 2) { "چندخطی قدیمی DXF کمتر از دو رأس دارد." }
                    val layer = fields[8]?.firstOrNull()?.ifBlank { "0" } ?: "0"
                    entities += DxfEntity.Polyline(points, (flags and 1) != 0, layer)
                } else {
                    parseEntity(type, fields)?.let { entities += it }
                }
                require(entities.size <= MAX_ENTITIES) { "تعداد اجزای DXF از حد مجاز بیشتر است." }
                continue
            }
            cursor++
        }
        require(entities.isNotEmpty()) { "در بخش ENTITIES هیچ عنصر پشتیبانی‌شده‌ای پیدا نشد." }
        val (unitName, scale) = unitScale(unitsCode)
        return DxfDrawing(entities, measure(entities, unitName, scale))
    }

    private fun parseEntity(type: String, f: Map<Int, List<String>>): DxfEntity? {
        fun number(code: Int, default: Double? = null): Double {
            val raw = f[code]?.firstOrNull()
            val value = raw?.toDoubleOrNull() ?: default
                ?: throw IllegalArgumentException("مقدار عددی کد $code در DXF معتبر نیست.")
            require(value.isFinite() && abs(value) <= MAX_ABS_COORDINATE) { "مقدار عددی کد $code در DXF خارج از محدوده امن است." }
            return value
        }
        val layer = f[8]?.firstOrNull()?.ifBlank { "0" } ?: "0"
        return when (type) {
            "LINE" -> DxfEntity.Line(number(10), number(20), number(11), number(21), layer)
            "LWPOLYLINE" -> {
                val xs = f[10].orEmpty().map { raw -> raw.toDoubleOrNull()?.takeIf { it.isFinite() && abs(it) <= MAX_ABS_COORDINATE } ?: error("مختصات X چندخطی نامعتبر یا خارج از محدوده است.") }
                val ys = f[20].orEmpty().map { raw -> raw.toDoubleOrNull()?.takeIf { it.isFinite() && abs(it) <= MAX_ABS_COORDINATE } ?: error("مختصات Y چندخطی نامعتبر یا خارج از محدوده است.") }
                require(xs.size >= 2 && xs.size == ys.size && xs.size <= MAX_POLYLINE_VERTICES) { "چندخطی DXF مختصات ناقص یا بیش از حد مجاز دارد." }
                DxfEntity.Polyline(xs.indices.map { xs[it] to ys[it] }, ((f[70]?.firstOrNull()?.toIntOrNull() ?: 0) and 1) != 0, layer)
            }
            "CIRCLE" -> DxfEntity.Circle(number(10), number(20), number(40).also { require(it > 0) }, layer)
            "ARC" -> DxfEntity.Arc(number(10), number(20), number(40).also { require(it > 0) }, number(50), number(51), layer)
            "TEXT", "MTEXT" -> DxfEntity.Text(number(10), number(20), number(40, 1.0).coerceAtLeast(0.0), f[1]?.firstOrNull().orEmpty(), layer)
            else -> null
        }
    }

    private fun unitScale(code: Int): Pair<String, Double> = when (code) {
        1 -> "inch" to 0.0254
        2 -> "foot" to 0.3048
        3 -> "mile" to 1609.344
        4 -> "millimetre" to 0.001
        5 -> "centimetre" to 0.01
        6 -> "metre" to 1.0
        7 -> "kilometre" to 1000.0
        10 -> "yard" to 0.9144
        13 -> "micrometre" to 0.000001
        14 -> "decimetre" to 0.1
        0 -> throw IllegalArgumentException("واحد فایل DXF مشخص نشده است؛ برای جلوگیری از متره اشتباه، واحد را در فایل تعیین کنید.")
        else -> throw IllegalArgumentException("واحد DXF با کد $code هنوز پشتیبانی نمی‌شود؛ واحد فایل را مشخص کنید.")
    }

    private fun measure(items: List<DxfEntity>, unit: String, scale: Double): DxfMeasurement {
        var line = 0.0; var polyline = 0.0; var area = 0.0; var circumference = 0.0; var circleArea = 0.0; var arc = 0.0
        var texts = 0
        val points = mutableListOf<Pair<Double, Double>>()
        items.forEach { entity ->
            when (entity) {
                is DxfEntity.Line -> {
                    val dx = entity.x2 - entity.x1; val dy = entity.y2 - entity.y1
                    line += kotlin.math.hypot(dx, dy) * scale
                    points += entity.x1 to entity.y1; points += entity.x2 to entity.y2
                }
                is DxfEntity.Polyline -> {
                    val p = entity.points
                    for (n in 0 until p.lastIndex) polyline += kotlin.math.hypot(p[n + 1].first - p[n].first, p[n + 1].second - p[n].second) * scale
                    if (entity.closed) {
                        polyline += kotlin.math.hypot(p.first().first - p.last().first, p.first().second - p.last().second) * scale
                        // Translate to the first vertex before applying the shoelace formula.
                        // This avoids catastrophic cancellation for plans with large world coordinates.
                        val originX = p.first().first
                        val originY = p.first().second
                        var twice = 0.0
                        var compensation = 0.0
                        p.indices.forEach { n ->
                            val a = p[n]
                            val b = p[(n + 1) % p.size]
                            val term = (a.first - originX) * (b.second - originY) -
                                (b.first - originX) * (a.second - originY)
                            val corrected = term - compensation
                            val next = twice + corrected
                            compensation = (next - twice) - corrected
                            twice = next
                        }
                        area += abs(twice) * 0.5 * scale * scale
                    }
                    points += p
                }
                is DxfEntity.Circle -> {
                    circumference += 2.0 * PI * entity.radius * scale
                    circleArea += PI * entity.radius * entity.radius * scale * scale
                    points += (entity.x-entity.radius) to (entity.y-entity.radius)
                    points += (entity.x+entity.radius) to (entity.y+entity.radius)
                }
                is DxfEntity.Arc -> {
                    var sweep = (entity.endDegrees - entity.startDegrees) % 360.0
                    if (sweep < 0) sweep += 360.0
                    arc += entity.radius * Math.toRadians(sweep) * scale
                    points += (entity.x-entity.radius) to (entity.y-entity.radius)
                    points += (entity.x+entity.radius) to (entity.y+entity.radius)
                }
                is DxfEntity.Text -> { texts++; points += entity.x to entity.y }
            }
        }
        val bounds = if (points.isEmpty()) null else DxfBounds(
            points.minOf { it.first } * scale, points.minOf { it.second } * scale,
            points.maxOf { it.first } * scale, points.maxOf { it.second } * scale
        )
        return DxfMeasurement(items.size, line, polyline, area, circumference, circleArea, arc, texts, bounds, unit, scale)
    }
}
