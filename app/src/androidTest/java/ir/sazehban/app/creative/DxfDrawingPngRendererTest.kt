package ir.sazehban.app.creative

import android.content.Context
import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DxfDrawingPngRendererTest {
    @Test
    fun rendersParsedDxfAsRealPngThatCanBeDecoded() {
        val source = """0
SECTION
2
HEADER
9
${'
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
5000
21
0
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
5000
20
0
10
5000
20
4000
10
0
20
4000
0
CIRCLE
10
2500
20
2000
40
500
0
ENDSEC
0
EOF
"""
        val drawing = DxfDrawingParser.parse(source)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val result = DxfDrawingPngRenderer.render(drawing, context.cacheDir, 800, 600)
        try {
            assertTrue(result.file.isFile && result.file.length() > 128)
            assertEquals(800, result.width)
            assertEquals(600, result.height)
            assertTrue(result.sha256.matches(Regex("[a-f0-9]{64}")))
            val decoded = BitmapFactory.decodeFile(result.file.absolutePath)
            assertTrue(decoded != null)
            assertEquals(800, decoded!!.width)
            assertEquals(600, decoded.height)
            decoded.recycle()
        } finally {
            result.file.delete()
        }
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
LINE
8
WALL
10
0
20
0
11
5000
21
0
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
5000
20
0
10
5000
20
4000
10
0
20
4000
0
CIRCLE
10
2500
20
2000
40
500
0
ENDSEC
0
EOF
"""
        val drawing = DxfDrawingParser.parse(source)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val result = DxfDrawingPngRenderer.render(drawing, context.cacheDir, 800, 600)
        try {
            assertTrue(result.file.isFile && result.file.length() > 128)
            assertEquals(800, result.width)
            assertEquals(600, result.height)
            assertTrue(result.sha256.matches(Regex("[a-f0-9]{64}")))
            val decoded = BitmapFactory.decodeFile(result.file.absolutePath)
            assertTrue(decoded != null)
            assertEquals(800, decoded!!.width)
            assertEquals(600, decoded.height)
            decoded.recycle()
        } finally {
            result.file.delete()
        }
    }
}
