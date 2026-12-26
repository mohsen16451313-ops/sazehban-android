package ir.sazehban.app.creative

import org.junit.Assert.*
import org.junit.Test

class IfcStepMetadataParserTest {
    private val sample = """
ISO-10303-21;
HEADER;
FILE_DESCRIPTION(('ViewDefinition [CoordinationView]'),'2;1');
FILE_NAME('metadata.ifc','2026-01-01T00:00:00',('author'),('org'),'','', '');
FILE_SCHEMA(('IFC4'));
ENDSEC;
DATA;
#1=IFCPROJECT('project-guid',$,'Project A',$,$,$,$,$,$);
#2=IFCSITE('site-guid',$,'Site A',$,$,$,$,$,$,$,$,$,$,$);
#3=IFCBUILDING('building-guid',$,'Building A',$,$,$,$,$,$,$,$);
#4=IFCBUILDINGSTOREY('storey-guid',$,'Ground Floor',$,$,$,$,$,.ELEMENT.,0.);
#5=IFCSPACE('space-guid',$,'Lobby',$,$,$,$,$,.ELEMENT.,$);
#6=IFCWALL('wall-guid',$,'External Wall',$,$,$,$,$,$);
#7=IFCRELAGGREGATES('rel-1',$,$,$,#1,(#2));
#8=IFCRELAGGREGATES('rel-2',$,$,$,#2,(#3));
#9=IFCRELAGGREGATES('rel-3',$,$,$,#3,(#4));
#10=IFCRELAGGREGATES('rel-4',$,$,$,#4,(#5));
#11=IFCRELCONTAINEDINSPATIALSTRUCTURE('rel-5',$,$,$,(#6),#4);
#12=IFCSIUNIT(*,.LENGTHUNIT.,.MILLI.,.METRE.);
#13=IFCSIUNIT(*,.AREAUNIT.,$,.SQUARE_METRE.);
ENDSEC;
END-ISO-10303-21;
""".trimIndent()

    @Test fun extractsSpatialHierarchyCountsAndUnits() {
        val result = IfcStepMetadataParser.parse(sample)
        assertEquals("IFC4", result.schema)
        assertEquals(13, result.entityCount)
        assertEquals(1, result.projectCount)
        assertEquals(1, result.siteCount)
        assertEquals(1, result.buildingCount)
        assertEquals(1, result.storeyCount)
        assertEquals(1, result.spaceCount)
        assertEquals(1, result.elementCount)
        assertEquals(4, result.aggregateRelationshipCount)
        assertEquals(1, result.containmentRelationshipCount)
        val length = result.units.first { it.unitType == "LENGTHUNIT" }
        assertEquals("MILLI", length.prefix)
        assertEquals(0.001, length.scaleToSi!!, 1e-12)
        val storey = result.spatialNodes.first { it.type == "IFCBUILDINGSTOREY" }
        assertEquals(3L, storey.parentId)
        assertEquals(listOf(5L), storey.childIds)
    }

    @Test fun handlesNestedArgumentsAndEscapedApostrophes() {
        val source = """
ISO-10303-21;
HEADER;
FILE_SCHEMA(('IFC4'));
ENDSEC;
DATA;
#1=IFCPROJECT('id',$,'Owner''s Project',$,IFCPROPERTYSINGLEVALUE('x',$,IFCLABEL('nested'),$),$,$,$,$);
ENDSEC;
END-ISO-10303-21;
""".trimIndent()
        val result = IfcStepMetadataParser.parse(source)
        assertEquals(1, result.entityCount)
        assertEquals("Owner's Project", result.spatialNodes.single().name)
    }

    @Test fun rejectsDuplicateIdsAndUnclosedRecords() {
        val duplicate = """
ISO-10303-21;HEADER;FILE_SCHEMA(('IFC4'));ENDSEC;DATA;
#1=IFCPROJECT('a',$,'A',$,$,$,$,$,$);
#1=IFCPROJECT('b',$,'B',$,$,$,$,$,$);
ENDSEC;END-ISO-10303-21;
""".trimIndent()
        assertThrows(IllegalArgumentException::class.java) { IfcStepMetadataParser.parse(duplicate) }
        val broken = "ISO-10303-21;HEADER;FILE_SCHEMA(('IFC4'));ENDSEC;DATA;#1=IFCPROJECT('x',$,'A'"
        assertThrows(IllegalArgumentException::class.java) { IfcStepMetadataParser.parse(broken) }
    }

    @Test fun rejectsRelationshipsWithMissingEntityReferences() {
        val broken = """
ISO-10303-21;HEADER;FILE_SCHEMA(('IFC4'));ENDSEC;DATA;
#1=IFCPROJECT('project',$,'Project',$,$,$,$,$,$);
#2=IFCRELAGGREGATES('rel',$,$,$,#1,(#999));
ENDSEC;END-ISO-10303-21;
""".trimIndent()
        assertThrows(IllegalArgumentException::class.java) { IfcStepMetadataParser.parse(broken) }
    }

    @Test fun rejectsConflictingSpatialParents() {
        val broken = """
ISO-10303-21;HEADER;FILE_SCHEMA(('IFC4'));ENDSEC;DATA;
#1=IFCPROJECT('project',$,'Project',$,$,$,$,$,$);
#2=IFCSITE('site',$,'Site',$,$,$,$,$,$,$,$,$,$,$);
#3=IFCBUILDING('building',$,'Building',$,$,$,$,$,$,$,$);
#4=IFCRELAGGREGATES('rel-1',$,$,$,#1,(#3));
#5=IFCRELAGGREGATES('rel-2',$,$,$,#2,(#3));
ENDSEC;END-ISO-10303-21;
""".trimIndent()
        assertThrows(IllegalArgumentException::class.java) { IfcStepMetadataParser.parse(broken) }
    }

    @Test fun refusesEmptyOrOversizedInput() {
        assertThrows(IllegalArgumentException::class.java) { IfcStepMetadataParser.parse(" ") }
    }
}
