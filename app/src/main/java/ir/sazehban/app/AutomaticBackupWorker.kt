package ir.sazehban.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.zip.ZipFile

/**
 * Creates a complete local archive of the Room database, app-private documents,
 * recoverable app-private files and non-secret SharedPreferences. Model weights and no-backup
 * storage are deliberately excluded: they are large/re-importable or explicitly marked sensitive.
 *
 * The archive remains in app-private storage. It is not an off-device backup.
 * Authentication/session preferences and encrypted API-key material are deliberately excluded.
 */
class AutomaticBackupWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        val context = applicationContext
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val backupDir = File(context.filesDir, "automatic-backups")
        val snapshot = File(context.cacheDir, "sazehban-db-snapshot-$stamp.sqlite")
        val temporaryArchive = File(backupDir, "sazehban-$stamp.tmp")
        val finalArchive = File(backupDir, "sazehban-$stamp.zip")

        return try {
            if (!backupDir.exists() && !backupDir.mkdirs()) return Result.retry()

            val database = context.getDatabasePath("sazehban-local.db")
            if (!database.isFile) {
                // Do not report a successful "full" backup if the primary database is absent.
                return Result.retry()
            }

            // Checkpoint the WAL, then hold an exclusive write transaction while copying
            // the main database file. This works on older Android SQLite builds too; if a
            // reader prevents a complete checkpoint, the worker retries instead of saving
            // a potentially inconsistent database image.
            SQLiteDatabase.openDatabase(database.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                val checkpoint = db.rawQuery("PRAGMA wal_checkpoint(FULL)", null)
                checkpoint.use { cursor ->
                    check(cursor.moveToFirst()) { "بررسی WAL پایگاه داده ناموفق بود." }
                    val busy = cursor.getInt(0)
                    val logFrames = cursor.getInt(1)
                    val checkpointedFrames = cursor.getInt(2)
                    check(busy == 0 && (logFrames < 0 || logFrames == checkpointedFrames)) {
                        "پایگاه داده در حال استفاده است؛ پشتیبان‌گیری در نوبت بعد تکرار می‌شود."
                    }
                }
                db.beginTransaction()
                try {
                    FileInputStream(database).use { input ->
                        FileOutputStream(snapshot).use { output -> input.copyTo(output) }
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
            check(snapshot.isFile && snapshot.length() > 0L) { "تهیه نسخه سالم از پایگاه داده ناموفق بود." }
            // Validate the copied SQLite file before treating it as a recoverable snapshot.
            SQLiteDatabase.openDatabase(snapshot.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { snapshotDb ->
                val integrity = snapshotDb.rawQuery("PRAGMA integrity_check", null)
                integrity.use { cursor ->
                    check(cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)) {
                        "سلامت پایگاه داده در نسخه پشتیبان تأیید نشد."
                    }
                }
            }

            val checksums = JSONArray()
            ZipOutputStream(FileOutputStream(temporaryArchive)).use { zip ->
                addFile(zip, snapshot, "database/sazehban-local.sqlite", checksums)

                val filesRoot = context.filesDir
                addDirectory(zip, filesRoot, filesRoot, "files", checksums)

                // Preserve workspace preferences, but never export authentication/session
                // credentials or encrypted API-key material tied to Android Keystore.
                val preferencesDir = File(context.applicationInfo.dataDir, "shared_prefs")
                if (preferencesDir.exists()) {
                    val preferenceFiles = preferencesDir.listFiles()
                        ?: error("خواندن تنظیمات پشتیبان ناموفق بود.")
                    preferenceFiles.filter {
                        it.isFile && shouldIncludePreferenceFile(it.name)
                    }
                        .sortedBy { it.name }
                        .forEach { addFile(zip, it, "shared_prefs/${it.name}", checksums) }
                }

                val manifest = JSONObject()
                    .put("format", "sazehban-full-local-backup")
                    .put("schemaVersion", 4)
                    .put("createdAtEpochMs", System.currentTimeMillis())
                    .put("appId", context.packageName)
                    .put("database", "database/sazehban-local.sqlite")
                    .put("fileCount", checksums.length())
                    .put("files", checksums)
                    .put("excludedRootDirectories", JSONArray(BACKUP_EXCLUDED_ROOT_DIRECTORIES.sorted()))
                    .put("excludedData", JSONArray(listOf("noBackupFilesDir", "shared_prefs/sazehban_ai_secure.xml", "shared_prefs/sazehban_backend_connection.xml")))
                    .put("restorePolicy", "Restore is not automated by this worker; verify archive before any manual recovery. Model weights must be re-imported.")
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }

            check(temporaryArchive.isFile && temporaryArchive.length() > 0L) { "فایل پشتیبان خالی است." }
            // Verify every archived byte before publishing this as the newest backup.
            verifyArchive(temporaryArchive, checksums.length())
            if (!temporaryArchive.renameTo(finalArchive)) {
                temporaryArchive.copyTo(finalArchive, overwrite = true)
                check(finalArchive.length() == temporaryArchive.length()) { "ثبت نهایی فایل پشتیبان ناموفق بود." }
                temporaryArchive.delete()
            }

            backupDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".zip") }
                ?.sortedByDescending { it.lastModified() }
                ?.drop(7)
                ?.forEach { it.delete() }

            Result.success()
        } catch (_: Exception) {
            temporaryArchive.delete()
            Result.retry()
        } finally {
            snapshot.delete()
        }
    }

    private fun verifyArchive(archive: File, expectedFileCount: Int) {
        ZipFile(archive).use { zip ->
            val manifestEntry = zip.getEntry("manifest.json") ?: error("فهرست پشتیبان وجود ندارد.")
            val manifest = zip.getInputStream(manifestEntry).bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
            check(manifest.optString("format") == "sazehban-full-local-backup") { "قالب پشتیبان معتبر نیست." }
            val files = manifest.optJSONArray("files") ?: error("فهرست فایل‌های پشتیبان ناقص است.")
            check(files.length() == expectedFileCount && manifest.optInt("fileCount", -1) == expectedFileCount) {
                "تعداد فایل‌های پشتیبان با فهرست آن مطابقت ندارد."
            }
            val seen = HashSet<String>()
            for (index in 0 until files.length()) {
                val item = files.getJSONObject(index)
                val path = item.getString("path")
                check(seen.add(path)) { "مسیر تکراری در پشتیبان پیدا شد." }
                val entry = zip.getEntry(path) ?: error("یکی از فایل‌های پشتیبان وجود ندارد: " + path)
                val digest = MessageDigest.getInstance("SHA-256")
                var size = 0L
                zip.getInputStream(entry).use { input ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        digest.update(buffer, 0, count)
                    }
                }
                val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                check(size == item.optLong("sizeBytes", -1L) && actualHash.equals(item.optString("sha256"), ignoreCase = true)) {
                    "صحت یکی از فایل‌های پشتیبان تأیید نشد: " + path
                }
            }
        }
    }

    private fun addDirectory(
        zip: ZipOutputStream,
        root: File,
        current: File,
        archivePrefix: String,
        checksums: JSONArray
    ) {
        val children = current.listFiles()
            ?: error("خواندن فهرست پوشه پشتیبان ناموفق بود: ${current.name}")
        children.sortedBy { it.name }.forEach { child ->
            if (child.isDirectory) {
                val excluded = current == root && !shouldIncludeFilesRootDirectory(child.name)
                if (!excluded) {
                    addDirectory(zip, root, child, archivePrefix, checksums)
                }
            } else if (child.isFile) {
                val relative = child.relativeTo(root).invariantSeparatorsPath
                addFile(zip, child, "$archivePrefix/$relative", checksums)
            }
        }
    }

    private fun addFile(zip: ZipOutputStream, file: File, archivePath: String, checksums: JSONArray) {
        val initialLength = file.length()
        val initialModified = file.lastModified()
        val digest = MessageDigest.getInstance("SHA-256")
        val entry = ZipEntry(archivePath)
        var copied = 0L
        zip.putNextEntry(entry)
        FileInputStream(file).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
                zip.write(buffer, 0, count)
                copied += count
            }
        }
        zip.closeEntry()
        check(
            copied == initialLength &&
                file.length() == initialLength &&
                file.lastModified() == initialModified
        ) { "فایل هنگام پشتیبان‌گیری تغییر کرد؛ اجرای بعدی دوباره تلاش می‌کند: ${file.name}" }
        checksums.put(
            JSONObject()
                .put("path", archivePath)
                .put("sizeBytes", copied)
                .put("sha256", digest.digest().joinToString("") { "%02x".format(it) })
        )
    }

    companion object {
        internal val BACKUP_EXCLUDED_ROOT_DIRECTORIES = setOf(
            "automatic-backups",
            "local-ai-models",
            "local-diffusion-models",
            "sazehban-asr",
            "sazehban-speech",
            "sazehban-ocr"
        )
        internal val EXCLUDED_PREFERENCE_FILES = setOf(
            "sazehban_ai_secure.xml",
            "sazehban_backend_connection.xml"
        )
        internal fun shouldIncludeFilesRootDirectory(name: String): Boolean =
            name !in BACKUP_EXCLUDED_ROOT_DIRECTORIES

        // Android AtomicFile may leave a sibling ".bak" while preferences are being
        // committed. Exclude those transient copies as well as the primary secret XML.
        internal fun shouldIncludePreferenceFile(name: String): Boolean =
            EXCLUDED_PREFERENCE_FILES.none { secret ->
                name == secret || name.startsWith("$secret.")
            }
    }
}
