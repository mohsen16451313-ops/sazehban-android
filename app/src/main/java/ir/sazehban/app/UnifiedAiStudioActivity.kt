package ir.sazehban.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity

/**
 * Single-entry AI experience.
 *
 * The former studio landing page duplicated controls and sent users through
 * a second screen before they could chat. Route directly into the assistant;
 * chat, generated media and conversation history remain in one activity.
 */
class UnifiedAiStudioActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val project = ProjectIdentity.fromIntent(intent).projectName
        val initialPrompt = intent.getStringExtra("initial_prompt").orEmpty()
        startActivity(
            Intent(this, AiAssistantActivity::class.java)
                .putExtra("project_name", project)
                .putExtra("initial_prompt", initialPrompt)
        )
        finish()
    }
}
