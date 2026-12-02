package top.apricityx.wsd

import java.net.InetAddress
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * DoH 兜底解析。
 *
 * 国内网络下 steamcommunity.com 的 DNS 常被污染到 157.240.x.x 这类假 IP，
 * 连接必然超时。这里用 doh.pub / 1.1.1.1 拿真实 A 记录，并给 OkHttp 装一个
 * 自定义 Dns：解析失败或命中污染时改走 DoH 结果。
 */
object WsDns {

    private val cache = HashMap<String, Pair<List<InetAddress>, Long>>()
    private const val TTL_MS = 5 * 60 * 1000L
    private val resolvers = listOf(
        "https://doh.pub/dns-query",
        "https://1.1.1.1/dns-query",
        "https://dns.alidns.com/resolve",
    )

    /** 阻塞解析（供 OkHttp 的 Dns 调用）。 */
    fun lookupWithDoh(hostname: String): List<InetAddress> {
        val cached = cache[hostname]
        if (cached != null && System.currentTimeMillis() - cached.second < TTL_MS) {
            return cached.first
        }
        val addresses = ArrayList<InetAddress>()
        for (resolver in resolvers) {
            try {
                val request = Request.Builder()
                    .url("$resolver?name=$hostname&type=A")
                    .header("accept", "application/dns-json")
                    .build()
                OkHttpClient.Builder()
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(8, TimeUnit.SECONDS)
                    .build()
                    .newCall(request).execute().use { response ->
                        if (!response.isSuccessful) return@use
                        val body = response.body?.string() ?: return@use
                        val json = JSONObject(body)
                        val answers = json.optJSONArray("Answer") ?: return@use
                        for (i in 0 until answers.length()) {
                            val entry = answers.optJSONObject(i) ?: continue
                            if (entry.optInt("type") != 1) continue
                            val ip = entry.optString("data")
                            if (ip.isNotBlank()) runCatching { InetAddress.getByName(ip) }.getOrNull()?.let { addresses += it }
                        }
                    }
                if (addresses.isNotEmpty()) break
            } catch (_: Throwable) {
                // 换下一个解析器
            }
        }
        if (addresses.isNotEmpty()) {
            cache[hostname] = addresses to System.currentTimeMillis()
        }
        return addresses
    }

    /** 带 DoH 兜底的 Dns。 */
    private class DohFallbackDns(private val target: String) : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            if (!hostname.equals(target, ignoreCase = true)) {
                return Dns.SYSTEM.lookup(hostname)
            }
            // 目标域名已知可能被污染 → 优先 DoH，避免先等系统 DNS 超时（实测能白等 60s+）
            val doh = lookupWithDoh(hostname)
            if (doh.isNotEmpty()) return doh
            val system = runCatching { Dns.SYSTEM.lookup(hostname) }.getOrDefault(emptyList())
            val looksPoisoned = system.isEmpty() || system.all { addr ->
                val text = addr.hostAddress.orEmpty()
                text.startsWith("157.240.") || text.startsWith("31.13.") || text.startsWith("69.171.")
            }
            return if (looksPoisoned) emptyList() else system
        }
    }

    /** 给指定域名做 DoH 兜底的客户端（连接超时收紧，避免拖死 UI）。 */
    fun client(targetHost: String, base: OkHttpClient = WsUi.defaultClient()): OkHttpClient =
        base.newBuilder()
            .dns(DohFallbackDns(targetHost))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
}
