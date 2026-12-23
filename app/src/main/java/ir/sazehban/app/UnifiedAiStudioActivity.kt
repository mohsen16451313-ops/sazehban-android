package ir.sazehban.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

class UnifiedAiStudioActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val project = intent.getStringExtra("project_name").orEmpty()
        val suppliedProjectId = intent.getStringExtra("project_id")?.takeIf { it.isNotBlank() }
        val projectId = suppliedProjectId ?: run {
            // Stable fallback for legacy callers. New project entry points should pass the
            // database project UUID through the project_id extra to avoid same-name collisions.
            val identity = project.trim().ifBlank { "unassigned-project" }
            val key = java.security.MessageDigest.getInstance("SHA-256")
                .digest(identity.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val preferences = getSharedPreferences("media_project_identity_v1", MODE_PRIVATE)
            preferences.getString(key, null) ?: java.util.UUID.randomUUID().toString().also {
                preferences.edit().putString(key, it).apply()
            }
        }
        setContent {
            SazehbanTheme {
                UnifiedAiStudioScreen(
                    projectName = project,
                    onOpenAssistant = {
                        startActivity(Intent(this, AiAssistantActivity::class.java).putExtra("project_name", project))
                    },
                    onOpenMedia = {
                        startActivity(
                            Intent(this, MediaStudioActivity::class.java)
                                .putExtra("project_name", project)
                                .putExtra("project_id", projectId)
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun UnifiedAiStudioScreen(
    projectName: String,
    onOpenAssistant: () -> Unit,
    onOpenMedia: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().background(colors.background).padding(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("هوش مصنوعی و استودیو", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    if (projectName.isBlank()) "ابزارهای هوشمند سازه‌بان" else "پروژه فعال: $projectName",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
            }
            Surface(color = colors.primaryContainer, shape = RoundedCornerShape(16.dp)) {
                Text("AI", modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp), color = colors.onPrimaryContainer, fontWeight = FontWeight.Bold)
            }
        }

        // One clear entry point for the most common task.
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(26.dp),
            colors = CardDefaults.cardColors(containerColor = colors.primary),
            elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
        ) {
            Column(
                Modifier.fillMaxWidth().background(
                    Brush.linearGradient(listOf(Color(0xFF145B62), Color(0xFF1E7477)))
                ).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(Modifier.fillMaxWidth().height(38.dp)) {
                    PersianGeometryMark(Modifier.align(Alignment.TopEnd).size(38.dp))
                    Text("چه کاری انجام دهیم؟", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                Text(
                    "سؤال بپرسید، اطلاعات را بررسی کنید یا برای پروژه گزارش تهیه کنید.",
                    color = Color(0xFFE2F1EF),
                    style = MaterialTheme.typography.bodyMedium
                )
                Button(
                    onClick = onOpenAssistant,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF145B62))
                ) {
                    Text("شروع کار با دستیار", fontWeight = FontWeight.Bold)
                }
            }
        }

        Text("ابزارهای استودیو", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(color = colors.tertiaryContainer, shape = RoundedCornerShape(16.dp)) {
                    Text("▶", modifier = Modifier.padding(15.dp), color = colors.onTertiaryContainer, style = MaterialTheme.typography.titleLarge)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("ساخت ویدئو و رسانه", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("عکس، متن، گویندگی و تدوین خروجی", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Button(onClick = onOpenMedia, shape = RoundedCornerShape(14.dp)) {
                    Text("ورود")
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.surfaceVariant,
            shape = RoundedCornerShape(18.dp)
        ) {
            Row(
                Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("✓", color = colors.primary, fontWeight = FontWeight.Bold)
                Text(
                    "کارهای اصلی در دسترس‌اند؛ تنظیمات تخصصی فقط هنگام نیاز نمایش داده می‌شوند.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
        }
    }
}


@Composable
private fun PersianGeometryMark(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val centerX = size.width / 2f
        val centerY = size.height / 2f
        val outerRadius = size.minDimension * 0.44f
        val innerRadius = outerRadius * 0.48f
        val path = Path()
        for (index in 0 until 16) {
            val angle = -PI / 2.0 + index * PI / 8.0
            val radius = if (index % 2 == 0) outerRadius else innerRadius
            val x = centerX + cos(angle).toFloat() * radius
            val y = centerY + sin(angle).toFloat() * radius
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(
            path = path,
            color = Color(0xFFFFE7B8).copy(alpha = 0.52f),
            style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
        )
        drawCircle(
            color = Color(0xFFFFE7B8).copy(alpha = 0.42f),
            radius = outerRadius * 0.16f,
            center = androidx.compose.ui.geometry.Offset(centerX, centerY),
            style = Stroke(width = 1.dp.toPx())
        )
    }
}
