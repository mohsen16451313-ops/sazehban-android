package ir.sazehban.app.ai.research

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import ir.sazehban.app.data.AiKnowledgeDocumentEntity
import ir.sazehban.app.data.AiResearchSourceEntity
import ir.sazehban.app.data.SazehbanDatabase
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/**
 * Optional online ingestion for the offline-first knowledge base.
 * Downloaded material is always UNVERIFIED and is never executed as an instruction.
 */
class AiResearchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val dao = SazehbanDatabase.get(applicationContext).aiKnowledge()
        val now = System.currentTimeMillis()
        val sources = runCatching { dao.dueSources(now, MAX_SOURCES_PER_RUN) }.getOrElse { return Result.retry() }
        var hadTransientFailure = false
        for (source in sources) {
            if (isStopped) return Result.retry()
            try {
                val response = fetch(source)
                val fetchedAt = System.currentTimeMillis()
                if (response.notModified) {
                    dao.updateSourceFetch(source.id, fetchedAt, fetchedAt + REFRESH_INTERVAL_MS,
                        response.etag ?: source.etag, response.lastModified ?: source.lastModified, null)
                    continue
                }
                val documents = extractDocuments(source, response.body, fetchedAt, response.etag)
                documents.forEach { dao.insertKnowledge(it) }
                dao.updateSourceFetch(source.id, fetchedAt, fetchedAt + REFRESH_INTERVAL_MS,
                    response.etag, response.lastModified, null)
            } catch (error: Exception) {
                hadTransientFailure = true
                val attemptedAt = System.currentTimeMillis()
                dao.updateSourceFetch(source.id, attemptedAt, attemptedAt + RETRY_INTERVAL_MS,
                    source.etag, source.lastModified, error.javaClass.simpleName + ": " + (error.message ?: "خطای دریافت").take(180))
            }
        }
        return if (hadTransientFailure) Result.retry() else Result.success()
    }

    private data class FetchResponse(
        val body: String = "",
        val etag: String? = null,
        val lastModified: String? = null,
        val notModified: Boolean = false
    )

    private fun fetch(source: AiResearchSourceEntity): FetchResponse {
        val parsed = URL(source.url)
        require(parsed.protocol.equals("https", ignoreCase = true)) { "فقط نشانی HTTPS مجاز است." }
        require(parsed.port == -1 || parsed.port == 443) { "برای دریافت امن فقط پورت استاندارد HTTPS مجاز است." }
        require(parsed.userInfo == null && parsed.host.isNotBlank()) { "نشانی منبع معتبر نیست." }
        require(!isPrivateHost(parsed.host)) { "نشانی محلی یا شبکه خصوصی مجاز نیست." }

        val connection = (parsed.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "Sazehban-LocalResearch/1.0")
            setRequestProperty("Accept", "application/rss+xml, application/atom+xml, application/xml, text/html, text/plain;q=0.9")
            source.etag?.let { setRequestProperty("If-None-Match", it) }
            source.lastModified?.let { setRequestProperty("If-Modified-Since", it) }
        }
        try {
            val status = connection.responseCode
            if (status == HttpURLConnection.HTTP_NOT_MODIFIED) {
                return FetchResponse(etag = connection.getHeaderField("ETag"), lastModified = connection.getHeaderField("Last-Modified"), notModified = true)
            }
            require(status in 200..299) { "پاسخ HTTP ناموفق: $status" }
            val length = connection.getHeaderFieldLong("Content-Length", -1L)
            require(length <= MAX_RESPONSE_BYTES) { "حجم منبع از حد مجاز بیشتر است." }
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_RESPONSE_BYTES) { "حجم پاسخ از حد مجاز بیشتر است." }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val charsetName = Regex("charset=([^;\\s]+)", RegexOption.IGNORE_CASE)
                .find(connection.contentType.orEmpty())?.groupValues?.getOrNull(1)?.trim('"', '\'')
            val body = if (charsetName != null) runCatching { String(bytes, java.nio.charset.Charset.forName(charsetName)) }.getOrElse { String(bytes, Charsets.UTF_8) }
                else String(bytes, Charsets.UTF_8)
            return FetchResponse(body, connection.getHeaderField("ETag"), connection.getHeaderField("Last-Modified"))
        } finally {
            connection.disconnect()
        }
    }

    private fun extractDocuments(
        source: AiResearchSourceEntity,
        body: String,
        fetchedAt: Long,
        etag: String?
    ): List<AiKnowledgeDocumentEntity> {
        val normalized = body.replace("\u0000", "").take(MAX_RESPONSE_BYTES)
        val blocks = Regex("<(?:item|entry)\\b[^>]*>(.*?)</(?:item|entry)>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(normalized).map { it.groupValues[1] }.take(MAX_ITEMS_PER_SOURCE).toList()

        val candidates = if (blocks.isNotEmpty()) blocks else listOf(normalized)
        return candidates.mapNotNull { block ->
            val title = tag(block, "title").ifBlank { htmlTitle(block) }.ifBlank { source.label }
            val rawText = listOf(tag(block, "description"), tag(block, "summary"), tag(block, "content:encoded"),
                tag(block, "content"), block).firstOrNull { stripMarkup(it).length > 100 }.orEmpty()
            val plainText = stripMarkup(rawText).take(MAX_DOCUMENT_CHARS)
            if (plainText.length < MIN_DOCUMENT_CHARS) return@mapNotNull null
            val atomLink = Regex("""<link[^>]*href=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(block)?.groupValues?.getOrNull(1).orEmpty()
            val link = tag(block, "link").ifBlank { atomLink }.ifBlank { source.url }.let { candidate ->
                if (candidate.startsWith("https://", true)) candidate else source.url
            }
            val published = parsePublished(tag(block, "pubDate").ifBlank { tag(block, "published") }.ifBlank { tag(block, "updated") })
            val hash = sha256(source.id + "|" + link + "|" + title + "|" + plainText)
            AiKnowledgeDocumentEntity(
                id = UUID.nameUUIDFromBytes((source.id + hash).toByteArray()).toString(),
                sourceId = source.id,
                url = link,
                title = title.take(240),
                domain = source.domain,
                language = detectLanguage(title + " " + plainText),
                publishedAt = published,
                fetchedAt = fetchedAt,
                contentHash = hash,
                plainText = plainText,
                verificationState = "UNVERIFIED",
                sourceLabel = source.label,
                etag = etag
            )
        }.distinctBy { it.contentHash }
    }

    private fun tag(value: String, name: String): String {
        val escaped = Regex.escape(name)
        val match = Regex("<$escaped(?:\\s[^>]*)?>(.*?)</$escaped\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(value) ?: return ""
        return match.groupValues[1].replace(Regex("<!\\[CDATA\\[(.*?)]]>", setOf(RegexOption.DOT_MATCHES_ALL)), "$1")
            .replace(Regex("<[^>]+>"), " ").trim()
    }

    private fun htmlTitle(value: String): String =
        Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(value)?.groupValues?.getOrNull(1)?.let(::stripMarkup).orEmpty()

    private fun stripMarkup(value: String): String = value
        .replace(Regex("<script\\b[^>]*>.*?</script>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
        .replace(Regex("<style\\b[^>]*>.*?</style>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), " ")
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'")
        .replace(Regex("\\s+"), " ").trim()

    private fun parsePublished(value: String): Long? {
        if (value.isBlank()) return null
        val iso = runCatching { java.time.ZonedDateTime.parse(value).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.Instant.parse(value).toEpochMilli() }.getOrNull()
        if (iso != null) return iso
        return listOf("EEE, dd MMM yyyy HH:mm:ss z", "EEE, dd MMM yyyy HH:mm z").firstNotNullOfOrNull { pattern ->
            runCatching {
                java.text.SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    timeZone = java.util.TimeZone.getTimeZone("GMT")
                }.parse(value)?.time
            }.getOrNull()
        }
    }

    private fun detectLanguage(value: String): String = when {
        Regex("[\\u0600-\\u06FF]").containsMatchIn(value) -> "fa-ar"
        Regex("[\\u0400-\\u04FF]").containsMatchIn(value) -> "ru"
        else -> "en"
    }

    private fun isPrivateHost(host: String): Boolean {
        val normalized = host.lowercase(Locale.ROOT).trimEnd('.')
        if (normalized in setOf("localhost", "localhost.localdomain") || !normalized.contains('.')) return true
        return runCatching {
            InetAddress.getAllByName(normalized).any { address ->
                address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
                    address.isSiteLocalAddress || address.isMulticastAddress
            }
        }.getOrDefault(true)
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    companion object {
        const val WORK_NAME = "sazehban_ai_research_refresh"
        const val REFRESH_INTERVAL_MS = 12 * 60 * 60 * 1000L
        const val RETRY_INTERVAL_MS = 6 * 60 * 60 * 1000L
        private const val CONNECT_TIMEOUT_MS = 12_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val MAX_RESPONSE_BYTES = 1_500_000
        private const val MAX_DOCUMENT_CHARS = 20_000
        private const val MIN_DOCUMENT_CHARS = 120
        private const val MAX_ITEMS_PER_SOURCE = 20
        private const val MAX_SOURCES_PER_RUN = 8
    }
}
