package top.apricityx.wsd

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 模组详情页：预览图、作者、订阅、评分、体积、更新时间、标签、完整描述，
 * 支持用用户自己的 AI 接口翻译描述，并可直接下载 / 更新。
 */
class ModDetailActivity : AppCompatActivity() {

    private lateinit var settings: AppSettings
    private val resolver by lazy {
        top.apricityx.workshop.workshop.PublishedFileResolver(client = WsUi.defaultClient())
    }
    private val json = Json { ignoreUnknownKeys = true }

    private var appId: Int = 0
    private var itemId: ULong = 0uL

    private lateinit var titleView: TextView
    private lateinit var metaView: TextView
    private lateinit var tagsView: TextView
    private lateinit var descView: TextView
    private lateinit var translationView: TextView
    private lateinit var statusView: TextView
    private lateinit var actionButton: MaterialButton
    private lateinit var imageView: ImageView

    private var rawJson: String = ""
    private var title: String = ""
    private var description: String = ""
    private var previewUrl: String = ""
    private var remoteUpdated: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WsdLog.init(filesDir)
        settings = AppSettings(this)
        appId = intent.getIntExtra(EXTRA_APP_ID, 0)
        itemId = intent.getStringExtra(EXTRA_ITEM_ID)?.toULongOrNull() ?: 0uL
        setContentView(buildUi())
        load()
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF6F7F9.toInt())
        }
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(WsUi.dp(this@ModDetailActivity, 12), WsUi.dp(this@ModDetailActivity, 12), WsUi.dp(this@ModDetailActivity, 12), WsUi.dp(this@ModDetailActivity, 24))
        }
        scroll.addView(col)

        col.addView(
            TextView(this).apply {
                text = "← 返回"
                textSize = 14f
                setTextColor(0xFF2563EB.toInt())
                setPadding(WsUi.dp(this@ModDetailActivity, 4), WsUi.dp(this@ModDetailActivity, 4), 0, WsUi.dp(this@ModDetailActivity, 8))
                setOnClickListener { finish() }
            },
        )

        imageView = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFFE5E7EB.toInt())
        }
        col.addView(
            MaterialCardView(this).apply {
                radius = WsUi.dp(this@ModDetailActivity, 16).toFloat()
                cardElevation = 0f
                setCardBackgroundColor(Color.WHITE)
                addView(
                    imageView,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, WsUi.dp(this@ModDetailActivity, 180)),
                )
            },
        )

        titleView = TextView(this).apply {
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(WsUi.dp(this@ModDetailActivity, 4), WsUi.dp(this@ModDetailActivity, 12), 0, 0)
        }
        col.addView(titleView)

        metaView = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFF6B7280.toInt())
            setPadding(WsUi.dp(this@ModDetailActivity, 4), WsUi.dp(this@ModDetailActivity, 4), 0, 0)
        }
        col.addView(metaView)

        tagsView = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFF7C3AED.toInt())
            setPadding(WsUi.dp(this@ModDetailActivity, 4), WsUi.dp(this@ModDetailActivity, 6), 0, 0)
        }
        col.addView(tagsView)

        statusView = TextView(this).apply {
            textSize = 13f
            setPadding(WsUi.dp(this@ModDetailActivity, 4), WsUi.dp(this@ModDetailActivity, 6), 0, 0)
        }
        col.addView(statusView)

        actionButton = MaterialButton(this).apply {
            text = "下载"
            setOnClickListener { startDownload() }
        }
        col.addView(actionButton)

        col.addView(
            TextView(this).apply {
                text = "描述"
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(WsUi.dp(this@ModDetailActivity, 4), WsUi.dp(this@ModDetailActivity, 14), 0, WsUi.dp(this@ModDetailActivity, 4))
            },
        )
        descView = TextView(this).apply {
            textSize = 13f
            setTextIsSelectable(true)
            setPadding(WsUi.dp(this@ModDetailActivity, 4), 0, 0, 0)
        }
        col.addView(descView)

        col.addView(
            MaterialButton(this).apply {
                text = "翻译为${settings.targetLanguage.ifBlank { "简体中文" }}"
                setOnClickListener { translate() }
            },
        )
        translationView = TextView(this).apply {
            textSize = 13f
            setPadding(WsUi.dp(this@ModDetailActivity, 4), WsUi.dp(this@ModDetailActivity, 8), 0, 0)
        }
        col.addView(translationView)

        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0).apply { weight = 1f })
        return root
    }

    private fun load() {
        statusView.text = "加载中…"
        lifecycleScope.launch {
            runCatching { resolver.resolve(appId.toUInt(), itemId) }.onSuccess { item ->
                rawJson = item.metadataJson
                title = item.title
                val details = parseDetails(rawJson)
                description = details?.get("description")?.jsonPrimitive?.content
                    ?: details?.get("short_description")?.jsonPrimitive?.content.orEmpty()
                previewUrl = details?.get("preview_url")?.jsonPrimitive?.content.orEmpty()
                remoteUpdated = details?.get("time_updated")?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
                val creator = details?.get("creator")?.jsonPrimitive?.content.orEmpty()
                val subs = details?.get("subscriptions")?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                val size = details?.get("file_size")?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
                val fileUrl = details?.get("file_url")?.jsonPrimitive?.content.orEmpty()
                val votes = details?.get("vote_data")?.jsonObject
                val up = votes?.get("votes_up")?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                val down = votes?.get("votes_down")?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                val tags = details?.get("tags")?.let { it as? JsonArray }
                    ?.mapNotNull { it.jsonObject["tag"]?.jsonPrimitive?.content }
                    ?.joinToString(" · ").orEmpty()

                titleView.text = title
                metaView.text = "#$itemId · ${WsUi.formatSize(size)} · 订阅 $subs · 评分 $up/$down · " +
                    WsUi.formatDate(remoteUpdated) + "\n作者 ID $creator"
                tagsView.text = tags

                val local = InstalledMods.scan(downloadRoot(this@ModDetailActivity)).firstOrNull { it.itemId == itemId }
                statusView.text = when {
                    local == null -> "未安装 · ${if (fileUrl.isNotBlank()) "直链 zip（免登录可下）" else "SteamPipe（需持有该游戏）"}"
                    remoteUpdated > local.updatedEpoch -> "已安装，且有新版本（可更新）"
                    else -> "已安装（最新）"
                }
                actionButton.text = when {
                    local == null -> "下载"
                    remoteUpdated > local.updatedEpoch -> "更新"
                    else -> "重新下载"
                }

                settings.translation(itemId)?.let {
                    translationView.text = it
                }

                if (previewUrl.isNotBlank()) {
                    lifecycleScope.launch {
                        WsUi.loadBitmap(previewUrl)?.let { imageView.setImageBitmap(it) }
                    }
                }
                descView.text = description.ifBlank { "（无描述）" }
            }.onFailure { error ->
                statusView.text = "加载失败：${error.message}"
                WsdLog.e("详情加载失败", error)
            }
        }
    }

    private fun parseDetails(raw: String): kotlinx.serialization.json.JsonObject? = runCatching {
        val root = json.parseToJsonElement(raw).jsonObject
        root["response"]?.jsonObject?.get("publishedfiledetails")
            ?.let { it as? JsonArray }?.firstOrNull()?.jsonObject
    }.getOrNull()

    private fun translate() {
        if (description.isBlank()) {
            statusView.text = "这个条目没有描述文本"
            return
        }
        if (!settings.aiEnabled) {
            statusView.text = "请先在「设置」里启用 AI 翻译"
            return
        }
        translationView.text = "翻译中…"
        lifecycleScope.launch {
            runCatching { AiTranslator(settings).translate(description, title) }.onSuccess { text ->
                translationView.text = text
                if (settings.cacheTranslation) settings.putTranslation(itemId, text)
                WsdLog.d("翻译完成（${text.length} 字）")
            }.onFailure { error ->
                translationView.text = "翻译失败：${error.message}"
                WsdLog.e("翻译失败", error)
            }
        }
    }

    private fun startDownload() {
        actionButton.isEnabled = false
        statusView.text = "下载中…"
        val root = downloadRoot(this@ModDetailActivity)
        DownloadCenter.download(lifecycleScope, appId, itemId, root) { event ->
            when (event) {
                is top.apricityx.workshop.workshop.DownloadEvent.StateChanged ->
                    statusView.text = "状态：${event.state}"

                is top.apricityx.workshop.workshop.DownloadEvent.Progress ->
                    statusView.text = "下载中 ${WsUi.formatSize(event.writtenBytes)} / " +
                        (event.totalBytes?.let { WsUi.formatSize(it) } ?: "?")

                is top.apricityx.workshop.workshop.DownloadEvent.Completed -> {
                    statusView.text = "下载完成，共 ${event.files.size} 个文件"
                    actionButton.isEnabled = true
                    load()
                }

                is top.apricityx.workshop.workshop.DownloadEvent.Failed -> {
                    statusView.text = "失败：${event.message}"
                    actionButton.isEnabled = true
                }

                else -> Unit
            }
        }
    }

    companion object {
        const val EXTRA_APP_ID = "app_id"
        const val EXTRA_ITEM_ID = "item_id"

        fun downloadRoot(context: android.content.Context): File = File(
            context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
            "workshop",
        )
    }
}
