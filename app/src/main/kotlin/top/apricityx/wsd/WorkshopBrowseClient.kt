package top.apricityx.wsd

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import top.apricityx.workshop.workshop.PublishedFileResolver
import top.apricityx.workshop.workshop.ResolvedWorkshopItem

/** 浏览结果（用于列表展示）。 */
data class BrowseEntry(
    val id: ULong,
    val title: String,
    val sizeBytes: Long,
    val subscribers: Int,
    val sourceLabel: String,
)

/**
 * 匿名浏览工坊。
 *
 * 列表页只用来抽 ID（社区站的 HTML），标题/体积/订阅数等元数据一律走 Steam 官方
 * Web API 取——社区站那套混淆类名的 HTML 不可靠，而 Web API 的字段类型有坑
 * （uint64 是带引号的字符串，见 workshop-core 的 UnsignedIds）。
 */
class WorkshopBrowseClient(
    private val client: OkHttpClient = defaultClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val resolver = PublishedFileResolver(client = client)

    suspend fun browse(
        appId: Int,
        sort: String = "toprated",
        tag: String? = null,
        keyword: String? = null,
        pages: Int = 1,
        limit: Int = 30,
    ): List<BrowseEntry> = withContext(Dispatchers.IO) {
        val ids = collectIds(appId, sort, tag, keyword, pages)
        val chosen = if (limit > 0) ids.take(limit) else ids
        if (chosen.isEmpty()) return@withContext emptyList()

        val resolved = coroutineScope {
            chosen.map { id ->
                async(Dispatchers.IO) {
                    id to runCatching { resolver.resolve(appId.toUInt(), id) }.getOrNull()
                }
            }.awaitAll()
        }

        resolved.mapNotNull { (id, item) -> item?.let { id to it } }
            .map { (id, item) -> toEntry(id, item) }
            .sortedByDescending { it.subscribers }
    }

    private fun toEntry(id: ULong, item: ResolvedWorkshopItem): BrowseEntry {
        val meta = runCatching {
            val root = json.parseToJsonElement(item.metadataJson).jsonObject
            val response = root["response"]?.jsonObject
            response?.get("publishedfiledetails")?.let { it as? kotlinx.serialization.json.JsonArray }
                ?.firstOrNull()?.jsonObject
        }.getOrNull()

        val title = meta?.get("title")?.jsonPrimitive?.content ?: item.title
        val subscribers = meta?.get("subscriptions")?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        val size = meta?.get("file_size")?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
        val sourceLabel = when (item) {
            is ResolvedWorkshopItem.DirectUrlItem -> "直链 zip"
            is ResolvedWorkshopItem.UgcManifestItem -> "SteamPipe"
        }
        return BrowseEntry(id, title, size, subscribers, sourceLabel)
    }

    /** 列表页只抽 ID，元数据另行逐条取。 */
    private fun collectIds(
        appId: Int,
        sort: String,
        tag: String?,
        keyword: String?,
        pages: Int,
    ): List<ULong> {
        val out = LinkedHashSet<ULong>()
        for (page in 1..pages.coerceAtLeast(1)) {
            val url = buildString {
                append("https://steamcommunity.com/workshop/browse/?appid=")
                append(appId)
                append("&browsesort=")
                append(sort)
                append("&section=readytouseitems&p=")
                append(page)
                if (!tag.isNullOrBlank()) append("&requiredtags%5B%5D=").append(tag)
                if (!keyword.isNullOrBlank()) append("&searchtext=").append(keyword.replace(" ", "+"))
            }
            val html = runCatching {
                client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (response.isSuccessful) response.body?.string().orEmpty() else ""
                }
            }.getOrDefault("")
            if (html.isEmpty()) break
            val found = Regex("sharedfiles/filedetails/\\?id=(\\d+)").findAll(html)
                .map { it.groupValues[1].toULong() }
                .toList()
            val before = out.size
            out.addAll(found)
            if (out.size == before) break
        }
        return out.toList()
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
