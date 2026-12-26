package ir.sazehban.app.creative

import org.junit.Assert.*
import org.junit.Test

class DxfDrawingParserTest {
    @Test fun parsesMetricEntitiesAndComputesTakeoff() {
        val dxf = """0
SECTION
2
HEADER
9
${'$'}INSUNITS
70
4
0
ENDSEC
0
SECTION
2
ENTITIES
0
LINE
8
WALL
10
0
20
0
11
3000
21
4000
0
LWPOLYLINE
8
ROOM
70
1
10
0
20
0
10
4000
20
0
10
4000
20
3000
10
0
20
3000
0
CIRCLE
10
1000
20
1000
40
500
0
TEXT
10
0
20
0
40
250
1
ROOM A
0
ENDSEC
0
EOF
"""
        val result = DxfDrawingParser.parse(dxf)
        assertEquals(4, result.measurement.entityCount)
        assertEquals(5.0, result.measurement.lineLengthM, 1e-6)
        assertEquals(14.0, result.measurement.polylineLengthM, 1e-6)
        assertEquals(12.0, result.measurement.closedPolylineAreaM2, 1e-6)
        assertEquals(Math.PI * 0.25, result.measurement.circleAreaM2, 1e-6)
        assertEquals(1, result.measurement.textCount)
        assertEquals("millimetre", result.measurement.unitName)
        assertEquals(4.0, result.measurement.bounds!!.width, 1e-6)
    }

    @Test fun computesClosedAreaAccuratelyAtLargeWorldCoordinateOffsets() {
        val dxf = """0
SECTION
2
HEADER
9
${'
        val dxf = """0
SECTION
2
HEADER
9
${'$'}INSUNITS
70
99
0
ENDSEC
0
SECTION
2
ENTITIES
0
LINE
10
0
20
0
11
1
21
1
0
ENDSEC
"""
        try { DxfDrawingParser.parse(dxf); fail("unknown units must be rejected") }
        catch (expected: IllegalArgumentException) { assertTrue(expected.message!!.contains("واحد")) }
    }

    @Test fun rejectsTruncatedGroupPairs() {
        try { DxfDrawingParser.parse("0\nSECTION\n2"); fail("truncated file must fail") }
        catch (expected: IllegalArgumentException) { assertTrue(expected.message!!.contains("جفت")) }
    }
    @Test fun rejectsMissingUnitsInsteadOfTreatingDrawingUnitsAsMetres() {
        val dxf = """0
SECTION
2
ENTITIES
0
LINE
10
0
20
0
11
1000
21
0
0
ENDSEC
"""
        try { DxfDrawingParser.parse(dxf); fail("missing units must fail closed") }
        catch (expected: IllegalArgumentException) { assertTrue(expected.message!!.contains("واحد")) }
    }

    @Test fun parsesLegacyTwoDimensionalPolylineVertices() {
        val dxf = """0
SECTION
2
HEADER
9
${'$'}INSUNITS
70
6
0
ENDSEC
0
SECTION
2
ENTITIES
0
POLYLINE
8
ROOM
70
1
0
VERTEX
10
0
20
0
0
VERTEX
10
4
20
0
0
VERTEX
10
4
20
3
0
VERTEX
10
0
20
3
0
SEQEND
0
ENDSEC
0
EOF
"""
        val result = DxfDrawingParser.parse(dxf)
        assertEquals(1, result.measurement.entityCount)
        assertEquals(14.0, result.measurement.polylineLengthM, 1e-6)
        assertEquals(12.0, result.measurement.closedPolylineAreaM2, 1e-6)
        assertEquals("ROOM", result.entities.single().layer)
    }

    @Test fun rejectsLegacyPolylineWithoutSequenceEnd() {
        val dxf = """0
SECTION
2
HEADER
9
${'$'}INSUNITS
70
6
0
ENDSEC
0
SECTION
2
ENTITIES
0
POLYLINE
70
0
0
VERTEX
10
0
20
0
0
VERTEX
10
1
20
0
0
LINE
10
0
20
0
11
1
21
1
0
ENDSEC
"""
        try { DxfDrawingParser.parse(dxf); fail("missing SEQEND must fail") }
        catch (expected: IllegalArgumentException) { assertTrue(expected.message!!.contains("SEQEND")) }
    }

}
}INSUNITS
70
4
0
ENDSEC
0
SECTION
2
ENTITIES
0
LWPOLYLINE
70
1
10
1000000000000
20
1000000000000
10
1000000004000
20
1000000000000
10
1000000004000
20
1000000003000
10
1000000000000
20
1000000003000
0
ENDSEC
0
EOF
"""
        val result = DxfDrawingParser.parse(dxf)
        assertEquals(12.0, result.measurement.closedPolylineAreaM2, 1e-6)
    }

    @Test fun rejectsCoordinatesOutsideSafeNumericRange() {
        val dxf = """0
SECTION
2
HEADER
9
${'
        val dxf = """0
SECTION
2
HEADER
9
${'$'}INSUNITS
70
99
0
ENDSEC
0
SECTION
2
ENTITIES
0
LINE
10
0
20
0
11
1
21
1
0
ENDSEC
"""
        try { DxfDrawingParser.parse(dxf); fail("unknown units must be rejected") }
        catch (expected: IllegalArgumentException) { assertTrue(expected.message!!.contains("واحد")) }
    }

    @Test fun rejectsTruncatedGroupPairs() {
        try { DxfDrawingParser.parse("0\nSECTION\n2"); fail("truncated file must fail") }
        catch (expected: IllegalArgumentException) { assertTrue(expected.message!!.contains("جفت")) }
    }
    @Test fun rejectsMissingUnitsInsteadOfTreatingDrawingUnitsAsMetres() {
        val dxf = """0
SECTION
2
ENTITIES
0
LINE
10
0
20
0
11
1000
21
0
0
ENDSEC
"""
        try { DxfDrawingParser.parse(dxf); fail("missing units must fail closed") }
        catch (expected: IllegalArgumentException) { assertTrue(expected.message!!.contains("واحد")) }
    }

    @Test fun parsesLegacyTwoDimensionalPolylineVertices() {
        val dxf = """0
SECTION
2
HEADER
9
${'$'}INSUNITS
70
6
0
ENDSEC
0
SECTION
2
ENTITIES
0
POLYLINE
8
ROOM
70
1
0
VERTEX
10
0
20
0
0
VERTEX
10
4
20
0
0
VERTEX
10
4
20
3
0
VERTEX
10
0
20
3
0
SEQEND
0
ENDSEC
0
EOF
"""
        val result = DxfDrawingParser.parse(dxf)
        assertEquals(1, result.measurement.entityCount)
        assertEquals(14.0, result.measurement.polylineLengthM, 1e-6)
        assertEquals(12.0, result.measurement.closedPolylineAreaM2, 1e-6)
        assertEquals("ROOM", result.entities.single().layer)
    }

    @Test fun rejectsLegacyPolylineWithoutSequenceEnd() {
        val dxf = """0
SECTION
2
HEADER
9
${'$'}INSUNITS
70
6
0
ENDSEC
0
SECTION
2
ENTITIES
0
POLYLINE
70
0
0
VERTEX
10
0
20
0
0
VERTEX
10
1
20
0
0
LINE
10
0
20
0
11
1
21
1
0
ENDSEC
"""
        try { DxfDrawingParser.parse(dxf); fail("missing SEQEND must fail") }
        catch (expected: IllegalArgumentException) { assertTrue(expected.message!!.contains("SEQEND")) }
    }

}
}INSUNITS
70
6
0
ENDSEC
0
SECTION
2
ENTITIES
0
LINE
10
1e100
20
0
11
1
21
1
0
ENDSEC
"""
        try { DxfDrawingParser.parse(dxf); fail("out-of-range coordinates must fail closed") }
        catch (expected: IllegalArgumentException) { assertTrue(expected.message.orEmpty().contains("محدوده")) }
    }

    @Test fun rejectsUnknownUnitsInsteadOfGuessing() {
        val dxf = """0
SECTION
2
HEADER
9
${'$'}INSUNITS
70
99
0
ENDSEC
0
SECTION
2
ENTITIES
0
LINE
10
0
20
0
11
1
21
1
0
ENDSEC
"""
        try { DxfDrawingParser.parse(dxf); fail("unknown units must be rejected") }
        catch (expected: IllegalArgumentException) { assertTrue(expected.message!!.contains("واحد")) }
    }

    @Test fun rejectsTruncatedGroupPairs() {
        try { DxfDrawingParser.parse("0\nSECTION\n2"); fail("truncated file must fail") }
        catch (expected: IllegalArgumentException) { assertTrue(expected.message!!.contains("جفت")) }
    }
    @Test fun rejectsMissingUnitsInsteadOfTreatingDrawingUnitsAsMetres() {
        val dxf = """0
SECTION
2
ENTITIES
0
LINE
10
0
20
0
11
1000
21
0
0
ENDSEC
"""
        try { DxfDrawingParser.parse(dxf); fail("missing units must fail closed") }
        catch (expected: IllegalArgumentException) { assertTrue(expected.message!!.contains("واحد")) }
    }

    @Test fun parsesLegacyTwoDimensionalPolylineVertices() {
        val dxf = """0
SECTION
2
HEADER
9
${'$'}INSUNITS
70
6
0
ENDSEC
0
SECTION
2
ENTITIES
0
POLYLINE
8
ROOM
70
1
0
VERTEX
10
0
20
0
0
VERTEX
10
4
20
0
0
VERTEX
10
4
20
3
0
VERTEX
10
0
20
3
0
SEQEND
0
ENDSEC
0
EOF
"""
        val result = DxfDrawingParser.parse(dxf)
        assertEquals(1, result.measurement.entityCount)
        assertEquals(14.0, result.measurement.polylineLengthM, 1e-6)
        assertEquals(12.0, result.measurement.closedPolylineAreaM2, 1e-6)
        assertEquals("ROOM", result.entities.single().layer)
    }

    @Test fun rejectsLegacyPolylineWithoutSequenceEnd() {
        val dxf = """0
SECTION
2
HEADER
9
${'$'}INSUNITS
70
6
0
ENDSEC
0
SECTION
2
ENTITIES
0
POLYLINE
70
0
0
VERTEX
10
0
20
0
0
VERTEX
10
1
20
0
0
LINE
10
0
20
0
11
1
21
1
0
ENDSEC
"""
        try { DxfDrawingParser.parse(dxf); fail("missing SEQEND must fail") }
        catch (expected: IllegalArgumentException) { assertTrue(expected.message!!.contains("SEQEND")) }
    }

}
