package top.apricityx.wsd

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 本地已下载的模组。 */
data class InstalledMod(
    val itemId: ULong,
    val appId: Int,
    val title: String,
    val sizeBytes: Long,
    val updatedEpoch: Long,
    val dir: File,
    val hasUpdate: Boolean = false,
    val remoteUpdatedEpoch: Long = 0L,
)

/**
 * 扫描本地下载目录，识别「已安装」，并与远端 time_updated 对比判断「有更新」。
 *
 * 目录结构由 workshop-core 产生：<root>/app_<appId>/item_<itemId>/
 * 其中 metadata.json 是 Web API 原始 JSON（含 time_updated / title / publishedfileid）。
 */
object InstalledMods {

    private val json = Json { ignoreUnknownKeys = true }

    fun scan(root: File): List<InstalledMod> {
        val out = mutableListOf<InstalledMod>()
        root.listFiles()?.filter { it.isDirectory && it.name.startsWith("app_") }?.forEach { appDir ->
            val appId = appDir.name.removePrefix("app_").toIntOrNull() ?: 0
            appDir.listFiles()?.filter { it.isDirectory && it.name.startsWith("item_") }?.forEach { itemDir ->
                val itemId = itemDir.name.removePrefix("item_").toULongOrNull() ?: return@forEach
                val meta = readMeta(itemDir)
                out += InstalledMod(
                    itemId = itemId,
                    appId = appId,
                    title = meta?.get("title")?.jsonPrimitive?.content ?: "模组 $itemId",
                    sizeBytes = meta?.get("file_size")?.jsonPrimitive?.content?.toLongOrNull() ?: dirSize(itemDir),
                    updatedEpoch = meta?.get("time_updated")?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
                    dir = itemDir,
                )
            }
        }
        return out.sortedByDescending { it.updatedEpoch }
    }

    /** 标记哪些本地模组远端有新版本（需要远端元数据）。 */
    fun markUpdates(installed: List<InstalledMod>, remoteUpdated: Map<ULong, Long>): List<InstalledMod> =
        installed.map { mod ->
            val remote = remoteUpdated[mod.itemId]
            if (remote != null && remote > mod.updatedEpoch) {
                mod.copy(hasUpdate = true, remoteUpdatedEpoch = remote)
            } else {
                mod
            }
        }

    private fun readMeta(dir: File): kotlinx.serialization.json.JsonObject? {
        val file = File(dir, "metadata.json")
        if (!file.isFile) return null
        return runCatching {
            val root = json.parseToJsonElement(file.readText()).jsonObject
            val response = root["response"]?.jsonObject
            response?.get("publishedfiledetails")
                ?.let { it as? JsonArray }?.firstOrNull()?.jsonObject
        }.getOrNull()
    }

    private fun dirSize(dir: File): Long =
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
}
