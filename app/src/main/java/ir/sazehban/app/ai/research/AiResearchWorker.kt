package ir.sazehban.app.ai.research

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import ir.sazehban.app.data.AiKnowledgeDocumentEntity
import ir.sazehban.app.data.AiResearchSourceEntity
import ir.sazehban.app.data.SazehbanDatabase
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Proxy
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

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
        val uri = AiResearchNetworkPolicy.parseAndValidate(source.url)
        val host = requireNotNull(uri.host)
        // Resolve once, reject every non-public answer, and pin this exact address list.
        // OkHttp keeps the original hostname for TLS SNI and certificate validation.
        val pinnedAddresses = AiResearchNetworkPolicy.resolvePublicAddresses(host)
        val normalizedHost = host.lowercase(Locale.ROOT)
        val client = OkHttpClient.Builder()
            .dns(Dns { requestedHost ->
                if (!requestedHost.equals(normalizedHost, ignoreCase = true)) {
                    throw UnknownHostException("Research request attempted to resolve an unexpected host.")
                }
                pinnedAddresses
            })
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(CONNECT_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout(CALL_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            .build()

        val request = Request.Builder()
            .url(source.url)
            .get()
            .header("User-Agent", "Sazehban-LocalResearch/1.0")
            .header("Accept", "application/rss+xml, application/atom+xml, application/xml, text/html, text/plain;q=0.9")
            .apply {
                source.etag?.let { header("If-None-Match", it) }
                source.lastModified?.let { header("If-Modified-Since", it) }
            }
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                if (response.code == 304) {
                    return@use FetchResponse(
                        etag = response.header("ETag"),
                        lastModified = response.header("Last-Modified"),
                        notModified = true
                    )
                }
                require(response.isSuccessful) { "پاسخ HTTP ناموفق: ${response.code}" }
                val body = requireNotNull(response.body) { "پاسخ منبع خالی است." }
                val length = response.header("Content-Length")?.toLongOrNull() ?: -1L
                require(length <= MAX_RESPONSE_BYTES) { "حجم منبع از حد مجاز بیشتر است." }
                val bytes = body.byteStream().use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count.toLong()
                        require(total <= MAX_RESPONSE_BYTES) { "حجم پاسخ از حد مجاز بیشتر است." }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                }
                val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                FetchResponse(
                    body = String(bytes, charset),
                    etag = response.header("ETag"),
                    lastModified = response.header("Last-Modified")
                )
            }
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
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

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    companion object {
        const val WORK_NAME = "sazehban_ai_research_refresh"
        const val REFRESH_INTERVAL_MS = 12 * 60 * 60 * 1000L
        const val RETRY_INTERVAL_MS = 6 * 60 * 60 * 1000L
        private const val CONNECT_TIMEOUT_MS = 12_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val CALL_TIMEOUT_MS = 35_000
        private const val MAX_RESPONSE_BYTES = 1_500_000
        private const val MAX_DOCUMENT_CHARS = 20_000
        private const val MIN_DOCUMENT_CHARS = 120
        private const val MAX_ITEMS_PER_SOURCE = 20
        private const val MAX_SOURCES_PER_RUN = 8
    }
}
