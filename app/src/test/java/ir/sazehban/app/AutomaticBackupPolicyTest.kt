package ir.sazehban.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticBackupPolicyTest {

    @Test
    fun excludesPrivateArchivesAndLargeReimportableModelDirectories() {
        listOf(
            "automatic-backups",
            "local-ai-models",
            "local-diffusion-models",
            "sazehban-asr",
            "sazehban-speech",
            "sazehban-ocr"
        ).forEach { directory ->
            assertFalse("$directory must not be copied into a local archive",
                AutomaticBackupWorker.shouldIncludeFilesRootDirectory(directory))
        }
    }

    @Test
    fun retainsProjectDocumentsAndUserGeneratedContent() {
        listOf(
            "project-documents",
            "media_exports",
            "asr_transcripts",
            "media_requests"
        ).forEach { directory ->
            assertTrue("$directory contains user data and should remain eligible for backup",
                AutomaticBackupWorker.shouldIncludeFilesRootDirectory(directory))
        }
    }

    @Test
    fun excludesAuthenticationPreferenceFiles() {
        assertTrue("Encrypted AI credential preference must be excluded",
            "sazehban_ai_secure.xml" in AutomaticBackupWorker.EXCLUDED_PREFERENCE_FILES)
        assertTrue("Backend connection preference must be excluded",
            "sazehban_backend_connection.xml" in AutomaticBackupWorker.EXCLUDED_PREFERENCE_FILES)
        listOf(
            "sazehban_ai_secure.xml",
            "sazehban_ai_secure.xml.bak",
            "sazehban_backend_connection.xml",
            "sazehban_backend_connection.xml.bak",
            "sazehban_backend_connection.xml.new"
        ).forEach { name ->
            assertFalse("$name must never enter a local backup archive",
                AutomaticBackupWorker.shouldIncludePreferenceFile(name))
        }
        assertTrue("Ordinary workspace preferences remain eligible for backup",
            AutomaticBackupWorker.shouldIncludePreferenceFile("sazehban_data.xml"))
    }
}
