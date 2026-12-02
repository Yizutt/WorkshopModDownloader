package top.apricityx.wsd

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
    private val log: (String) -> Unit = {},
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
        log("浏览页抽取到 ${ids.size} 个 id（app=$appId sort=$sort tag=$tag kw=$keyword pages=$pages）")
        if (ids.isEmpty()) return@withContext emptyList()

        val chosen = if (limit > 0) ids.take(limit) else ids
        val gate = Semaphore(6)
        var failed = 0
        val resolved = coroutineScope {
            chosen.map { id ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        val item = runCatching { resolver.resolve(appId.toUInt(), id) }
                            .onFailure { error ->
                                failed++
                                log("解析 $id 失败：${error::class.java.simpleName}: ${error.message}")
                            }
                            .getOrNull()
                        id to item
                    }
                }
            }.awaitAll()
        }
        log("解析完成：成功 ${resolved.count { it.second != null }} / 失败 $failed")

        val entries = resolved.mapNotNull { (id, item) -> item?.let { id to it } }
            .mapNotNull { (id, item) -> toEntry(id, item) }
        log("列表条目 ${entries.size} 条（已剔除合集等不支持类型）")
        entries.sortedByDescending { it.subscribers }
    }

    /** file_type=2 是「合集」，workshop-core 对它会直接抛异常，这里直接过滤掉。 */
    private fun toEntry(id: ULong, item: ResolvedWorkshopItem): BrowseEntry? {
        val meta = runCatching {
            val root = json.parseToJsonElement(item.metadataJson).jsonObject
            val response = root["response"]?.jsonObject
            val details = response?.get("publishedfiledetails")
                ?.let { it as? JsonArray }?.firstOrNull()?.jsonObject
            details
        }.getOrNull()

        val fileType = meta?.get("file_type")?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        if (fileType == 2) {
            log("跳过合集条目 $id（file_type=2，workshop-core 不支持合集）")
            return null
        }

        val title = meta?.get("title")?.jsonPrimitive?.content ?: item.title
        val subscribers = meta?.get("subscriptions")?.jsonPrimitive?.content?.toIntOrNull() ?: 0
        val size = meta?.get("file_size")?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
        val sourceLabel = when (item) {
            // UGC 直链：免登录、免 CM、免 entitlement —— 都能直接下
            is ResolvedWorkshopItem.DirectUrlItem -> "直链 zip ✓"
            // SteamPipe：需要游戏 entitlement；买断制游戏匿名会话拿不到 depot key
            is ResolvedWorkshopItem.UgcManifestItem -> "SteamPipe ⚠ 需游戏权限"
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
        // steamcommunity.com 的 DNS 常被污染到假 IP，用带 DoH 兜底的客户端
        val browseClient = WsDns.client("steamcommunity.com", client)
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
            var html = ""
            for (attempt in 1..3) {
                html = runCatching {
                    browseClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                        if (response.isSuccessful) response.body?.string().orEmpty() else {
                            log("浏览页 HTTP ${response.code}")
                            ""
                        }
                    }
                }.onFailure { error -> log("浏览页第 $attempt 次失败：${error.message}") }.getOrDefault("")
                if (html.isNotEmpty()) break
                Thread.sleep(800L * attempt)
            }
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
