package top.apricityx.wsd

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 主界面：底部三个页签 —— 浏览 / 已下载 / 设置。
 *
 * 浏览页：填 AppID + 关键词/标签/排序/页数 → 列出工坊条目（直链/SteamPipe 标注、
 * 已安装 / 有更新徽标），点条目进详情页。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var settings: AppSettings
    private val browseClient by lazy { WorkshopBrowseClient(log = { WsdLog.d(it) }) }
    private val resolver by lazy {
        top.apricityx.workshop.workshop.PublishedFileResolver(client = WsUi.defaultClient())
    }

    private lateinit var content: FrameLayout
    private lateinit var statusView: TextView
    private lateinit var listContainer: LinearLayout
    private lateinit var searchCard: MaterialCardView
    private lateinit var libraryContainer: LinearLayout
    private lateinit var settingsContainer: LinearLayout

    private var appIdInput: EditText? = null
    private var keywordInput: EditText? = null
    private var tagInput: EditText? = null
    private var pagesInput: EditText? = null
    private var sortSpinner: Spinner? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WsdLog.init(filesDir)
        settings = AppSettings(this)
        setContentView(buildRoot())
    }

    // ---------------------------------------------------------------- 布局

    private fun buildRoot(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF6F7F9.toInt())
        }

        val header = TextView(this).apply {
            text = "Steam 创意工坊下载器"
            textSize = 19f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(WsUi.dp(this@MainActivity, 16), WsUi.dp(this@MainActivity, 14), 0, WsUi.dp(this@MainActivity, 6))
        }
        root.addView(header)

        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0).apply { weight = 1f })

        val nav = BottomNavigationView(this).apply {
            menuInflater.inflate(R.menu.bottom_nav, menu)
            setOnItemSelectedListener { item ->
                when (item.itemId) {
                    R.id.nav_browse -> { showBrowse(); true }
                    R.id.nav_library -> { showLibrary(); true }
                    else -> { showSettings(); true }
                }
            }
        }
        root.addView(nav)
        showBrowse()
        return root
    }

    private fun input(hint: String, initial: String = ""): EditText =
        TextInputEditText(this).apply {
            this.hint = hint
            setText(initial)
            setSingleLine()
        }

    private fun field(label: String, view: View): View =
        TextInputLayout(this).apply {
            hint = label
            addView(view)
            setPadding(0, WsUi.dp(this@MainActivity, 4), 0, WsUi.dp(this@MainActivity, 4))
        }

    // ---------------------------------------------------------------- 浏览

    private fun showBrowse() {
        content.removeAllViews()
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(WsUi.dp(this@MainActivity, 12), WsUi.dp(this@MainActivity, 8), WsUi.dp(this@MainActivity, 12), WsUi.dp(this@MainActivity, 24))
        }
        scroll.addView(col)

        searchCard = MaterialCardView(this).apply {
            radius = WsUi.dp(this@MainActivity, 16).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(Color.WHITE)
            val inner = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(WsUi.dp(this@MainActivity, 12), WsUi.dp(this@MainActivity, 12), WsUi.dp(this@MainActivity, 12), WsUi.dp(this@MainActivity, 12))
            }
            appIdInput = input("AppID", "457140")
            keywordInput = input("关键词（可选）")
            tagInput = input("标签（可选，如 Worldgen）")
            pagesInput = input("页数", "1")
            sortSpinner = Spinner(this@MainActivity).apply {
                adapter = android.widget.ArrayAdapter(
                    this@MainActivity,
                    android.R.layout.simple_spinner_dropdown_item,
                    listOf("toprated", "mostsubscribed", "trend", "mostrecent", "updated"),
                )
            }
            inner.addView(field("AppID（缺氧 457140 / CS2 730 / TF2 440）", appIdInput!!))
            inner.addView(field("关键词", keywordInput!!))
            inner.addView(field("标签", tagInput!!))
            inner.addView(
                TextView(this@MainActivity).apply {
                    text = "排序"
                    textSize = 12f
                    setTextColor(0xFF6B7280.toInt())
                    setPadding(WsUi.dp(this@MainActivity, 4), WsUi.dp(this@MainActivity, 6), 0, 0)
                },
            )
            inner.addView(sortSpinner!!)
            inner.addView(field("抓几页（每页 30 条）", pagesInput!!))
            inner.addView(
                MaterialButton(this@MainActivity).apply {
                    text = "浏览工坊"
                    setOnClickListener { browse() }
                },
            )
            addView(inner)
        }
        col.addView(searchCard)

        statusView = TextView(this).apply {
            text = "输入 AppID 后点「浏览工坊」"
            setPadding(WsUi.dp(this@MainActivity, 4), WsUi.dp(this@MainActivity, 10), 0, WsUi.dp(this@MainActivity, 4))
        }
        col.addView(statusView)

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        col.addView(listContainer)
        content.addView(scroll)
    }

    private fun browse() {
        val appId = appIdInput?.text?.toString()?.trim()?.toIntOrNull() ?: run {
            statusView.text = "AppID 必须是数字"
            return
        }
        val pages = pagesInput?.text?.toString()?.trim()?.toIntOrNull() ?: 1
        val sort = sortSpinner?.selectedItem?.toString() ?: "toprated"
        currentAppId = appId
        statusView.text = "正在浏览…"
        listContainer.removeAllViews()
        lifecycleScope.launch {
            runCatching {
                browseClient.browse(
                    appId = appId,
                    sort = sort,
                    tag = tagInput?.text?.toString()?.trim()?.ifBlank { null },
                    keyword = keywordInput?.text?.toString()?.trim()?.ifBlank { null },
                    pages = pages,
                    limit = 60,
                )
            }.onSuccess { entries ->
                val installed = InstalledMods.scan(downloadRoot()).associateBy { it.itemId }
                statusView.text = "共 ${entries.size} 个条目"
                if (entries.isEmpty()) {
                    statusView.text = "没有条目（换个 AppID / 关键词，或稍后重试：steamcommunity 偶尔抽风）"
                    return@onSuccess
                }
                // 先把列表渲染出来，更新徽标异步补（否则要等 N 次额外请求）
                renderEntries(entries, installed, emptyMap())
                lifecycleScope.launch {
                    val remote = loadRemoteUpdated(appId, entries.map { it.id })
                    renderEntries(entries, installed, remote)
                }
            }.onFailure { error ->
                statusView.text = "浏览失败：${error.message}"
                WsdLog.e("浏览失败", error)
            }
        }
    }

    private suspend fun loadRemoteUpdated(appId: Int, ids: List<ULong>): Map<ULong, Long> = runCatching {
        val gate = Semaphore(6)
        coroutineScope {
            ids.map { id ->
                async(Dispatchers.IO) {
                    gate.withPermit {
                        val item = runCatching { resolver.resolve(appId.toUInt(), id) }.getOrNull()
                        val updated = item?.let { resolved ->
                            runCatching {
                                Json { ignoreUnknownKeys = true }
                                    .parseToJsonElement(resolved.metadataJson).jsonObject
                                    .get("response")?.jsonObject?.get("publishedfiledetails")
                                    ?.let { it as? JsonArray }?.firstOrNull()?.jsonObject
                                    ?.get("time_updated")?.jsonPrimitive?.content?.toLongOrNull()
                            }.getOrNull()
                        }
                        id to updated
                    }
                }
            }.awaitAll().mapNotNull { (id, updated) -> updated?.let { id to it } }.toMap()
        }
    }.getOrDefault(emptyMap())

    private fun renderEntries(
        entries: List<BrowseEntry>,
        installed: Map<ULong, InstalledMod>,
        remoteUpdated: Map<ULong, Long>,
    ) {
        listContainer.removeAllViews()
        entries.forEach { entry ->
            val local = installed[entry.id]
            val hasUpdate = remoteUpdated[entry.id]?.let { local != null && it > local.updatedEpoch } == true
            listContainer.addView(buildEntryCard(entry, local != null, hasUpdate))
        }
    }

    private fun buildEntryCard(entry: BrowseEntry, installed: Boolean, hasUpdate: Boolean): View {
        val card = MaterialCardView(this).apply {
            radius = WsUi.dp(this@MainActivity, 14).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(Color.WHITE)
            isClickable = true
            setOnClickListener {
                startActivity(
                    Intent(this@MainActivity, ModDetailActivity::class.java)
                        .putExtra(ModDetailActivity.EXTRA_APP_ID, entry.appIdOrDefault())
                        .putExtra(ModDetailActivity.EXTRA_ITEM_ID, entry.id.toString()),
                )
            }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(WsUi.dp(this@MainActivity, 14), WsUi.dp(this@MainActivity, 12), WsUi.dp(this@MainActivity, 14), WsUi.dp(this@MainActivity, 12))
        }
        col.addView(
            TextView(this).apply {
                text = entry.title
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            },
        )
        col.addView(
            TextView(this).apply {
                text = "#${entry.id} · ${WsUi.formatSize(entry.sizeBytes)} · 订阅 ${entry.subscribers}"
                textSize = 12f
                setTextColor(0xFF6B7280.toInt())
            },
        )
        val badges = WsUi.row(this)
        badges.addView(
            WsUi.badge(
                this,
                if (entry.sourceLabel.startsWith("直链")) "直链 ✓" else "SteamPipe ⚠",
                if (entry.sourceLabel.startsWith("直链")) 0xFF2E7D32.toInt() else 0xFFEF6C00.toInt(),
            ),
        )
        if (installed) badges.addView(WsUi.badge(this, "已安装", 0xFF1565C0.toInt()))
        if (hasUpdate) badges.addView(WsUi.badge(this, "有更新", 0xFFC62828.toInt()))
        col.addView(badges)
        card.addView(col)
        return card
    }

    private fun BrowseEntry.appIdOrDefault(): Int = currentAppId

    private var currentAppId: Int = 457140

    // ---------------------------------------------------------------- 已下载

    private fun showLibrary() {
        content.removeAllViews()
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(WsUi.dp(this@MainActivity, 12), WsUi.dp(this@MainActivity, 12), WsUi.dp(this@MainActivity, 12), WsUi.dp(this@MainActivity, 24))
        }
        scroll.addView(col)
        val installed = InstalledMods.scan(downloadRoot())
        col.addView(
            TextView(this).apply {
                text = "已下载 ${installed.size} 个模组"
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(WsUi.dp(this@MainActivity, 4), 0, 0, WsUi.dp(this@MainActivity, 8))
            },
        )
        libraryContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(libraryContainer)
        content.addView(scroll)

        if (installed.isEmpty()) {
            libraryContainer.addView(
                TextView(this).apply {
                    text = "还没有下载记录。去「浏览」页找模组吧。"
                    setPadding(WsUi.dp(this@MainActivity, 4), WsUi.dp(this@MainActivity, 8), 0, 0)
                },
            )
            return
        }
        // 与远端对比时间戳，标记可更新
        lifecycleScope.launch {
            val remote = loadRemoteUpdated(installed.first().appId, installed.map { it.itemId })
            val marked = InstalledMods.markUpdates(installed, remote)
            libraryContainer.removeAllViews()
            marked.forEach { mod ->
                libraryContainer.addView(
                    MaterialCardView(this@MainActivity).apply {
                        radius = WsUi.dp(this@MainActivity, 14).toFloat()
                        cardElevation = 0f
                        setCardBackgroundColor(Color.WHITE)
                        isClickable = true
                        setOnClickListener {
                            startActivity(
                                Intent(this@MainActivity, ModDetailActivity::class.java)
                                    .putExtra(ModDetailActivity.EXTRA_APP_ID, mod.appId)
                                    .putExtra(ModDetailActivity.EXTRA_ITEM_ID, mod.itemId.toString()),
                            )
                        }
                        val inner = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(WsUi.dp(this@MainActivity, 14), WsUi.dp(this@MainActivity, 12), WsUi.dp(this@MainActivity, 14), WsUi.dp(this@MainActivity, 12))
                        }
                        inner.addView(
                            TextView(this@MainActivity).apply {
                                text = mod.title
                                textSize = 15f
                                setTypeface(typeface, android.graphics.Typeface.BOLD)
                            },
                        )
                        inner.addView(
                            TextView(this@MainActivity).apply {
                                text = "#${mod.itemId} · ${WsUi.formatSize(mod.sizeBytes)} · ${WsUi.formatDate(mod.updatedEpoch)}"
                                textSize = 12f
                                setTextColor(0xFF6B7280.toInt())
                            },
                        )
                        val badges = WsUi.row(this@MainActivity)
                        badges.addView(WsUi.badge(this@MainActivity, "已安装", 0xFF1565C0.toInt()))
                        if (mod.hasUpdate) badges.addView(WsUi.badge(this@MainActivity, "有更新", 0xFFC62828.toInt()))
                        inner.addView(badges)
                        addView(inner)
                    },
                )
            }
        }
    }

    // ---------------------------------------------------------------- 设置

    private fun showSettings() {
        content.removeAllViews()
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(WsUi.dp(this@MainActivity, 12), WsUi.dp(this@MainActivity, 12), WsUi.dp(this@MainActivity, 12), WsUi.dp(this@MainActivity, 24))
        }
        scroll.addView(col)

        val card = MaterialCardView(this).apply {
            radius = WsUi.dp(this@MainActivity, 16).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(Color.WHITE)
            val inner = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(WsUi.dp(this@MainActivity, 14), WsUi.dp(this@MainActivity, 14), WsUi.dp(this@MainActivity, 14), WsUi.dp(this@MainActivity, 14))
            }
            inner.addView(
                TextView(this@MainActivity).apply {
                    text = "AI 翻译（可选）"
                    textSize = 15f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                },
            )
            inner.addView(
                TextView(this@MainActivity).apply {
                    text = "用你自己提供的 OpenAI 兼容接口翻译模组描述。App 不内置任何密钥，请求全部由你的设备发出。"
                    textSize = 12f
                    setTextColor(0xFF6B7280.toInt())
                    setPadding(0, WsUi.dp(this@MainActivity, 6), 0, WsUi.dp(this@MainActivity, 6))
                },
            )
            val enabled = input("启用 AI 翻译").apply {
                setText(if (settings.aiEnabled) "1" else "0")
                setSingleLine()
            }
            val base = input("接口地址", settings.aiBaseUrl)
            val key = input("API Key", settings.aiApiKey)
            val model = input("模型名", settings.aiModel)
            val lang = input("目标语言", settings.targetLanguage)
            inner.addView(field("启用（1/0）", enabled))
            inner.addView(field("Base URL，例如 https://api.openai.com/v1", base))
            inner.addView(field("API Key", key))
            inner.addView(field("模型名", model))
            inner.addView(field("目标语言", lang))
            inner.addView(
                MaterialButton(this@MainActivity).apply {
                    text = "保存并测试连接"
                    setOnClickListener {
                        settings.aiEnabled = enabled.text.toString().trim() == "1"
                        settings.aiBaseUrl = base.text.toString()
                        settings.aiApiKey = key.text.toString()
                        settings.aiModel = model.text.toString()
                        settings.targetLanguage = lang.text.toString()
                        WsdLog.d("保存 AI 设置：enabled=${settings.aiEnabled} model=${settings.aiModel}")
                        val hint = TextView(this@MainActivity).apply {
                            text = "测试中…"
                            textSize = 12f
                        }
                        inner.addView(hint)
                        lifecycleScope.launch {
                            val result = runCatching { AiTranslator(settings).ping() }
                            hint.text = "AI：${result.getOrElse { "失败：${it.message}" }}"
                            WsdLog.d("AI 测试：${result.getOrElse { "失败 ${it.message}" }}")
                        }
                    }
                },
            )
            addView(inner)
        }
        col.addView(card)

        col.addView(
            MaterialCardView(this).apply {
                radius = WsUi.dp(this@MainActivity, 16).toFloat()
                cardElevation = 0f
                setCardBackgroundColor(Color.WHITE)
                val inner = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(WsUi.dp(this@MainActivity, 14), WsUi.dp(this@MainActivity, 14), WsUi.dp(this@MainActivity, 14), WsUi.dp(this@MainActivity, 14))
                }
                inner.addView(
                    TextView(this@MainActivity).apply {
                        text = "下载目录"
                        textSize = 15f
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                    },
                )
                inner.addView(
                    TextView(this@MainActivity).apply {
                        text = downloadRoot().absolutePath
                        textSize = 12f
                        setTextColor(0xFF6B7280.toInt())
                    },
                )
                addView(inner)
            },
        )

        col.addView(
            MaterialButton(this).apply {
                text = "复制日志（发给开发者排错）"
                setOnClickListener { copyLog() }
            },
        )
        settingsContainer = col
        content.addView(scroll)
    }

    // ---------------------------------------------------------------- 公共

    fun downloadRoot(): File =
        File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir, "workshop")

    private fun copyLog() {
        val text = runCatching { java.io.File(WsdLog.path()).readText() }.getOrDefault("(无日志)")
        runCatching {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("wsd-log", text.take(60000)))
        }
        android.widget.Toast.makeText(this, "日志已复制", android.widget.Toast.LENGTH_SHORT).show()
    }
}
