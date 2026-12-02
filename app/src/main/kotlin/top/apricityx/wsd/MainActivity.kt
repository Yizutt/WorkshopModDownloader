package top.apricityx.wsd

import android.app.Activity
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import java.io.File
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import top.apricityx.workshop.workshop.DownloadEvent
import top.apricityx.workshop.workshop.DownloadState
import top.apricityx.workshop.workshop.WorkshopDownloadEngine
import top.apricityx.workshop.workshop.WorkshopDownloadRequest

/**
 * 单界面 App：填 appid → 浏览工坊 → 点条目下载。
 *
 * 两条下载路径由 workshop-core 自动分流：
 *   * UGC 直链（缺氧等「单文件」工坊）：一个 zip，免登录、免 CM、免 entitlement
 *   * SteamPipe（CS2/TF2/Dota2 等 depot 型工坊）：CM 匿名会话 → depot key → 请求码 → manifest → 分块
 */
class MainActivity : AppCompatActivity() {

    private lateinit var appIdInput: EditText
    private lateinit var keywordInput: EditText
    private lateinit var tagInput: EditText
    private lateinit var sortSpinner: Spinner
    private lateinit var pagesInput: EditText
    private lateinit var listView: ListView
    private lateinit var statusView: TextView
    private lateinit var logView: TextView

    private val browseClient by lazy { WorkshopBrowseClient(log = { WsdLog.d(it) }) }
    private val engine by lazy { WorkshopDownloadEngine.createDefault() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WsdLog.init(filesDir)
        setContentView(buildUi())
        listView.setOnItemClickListener { _, _, position, _ ->
            val entry = currentEntries.getOrNull(position) ?: return@setOnItemClickListener
            startDownload(entry)
        }
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }

        root.addView(
            TextView(this).apply {
                text = "Steam 创意工坊下载器（匿名）"
                textSize = 18f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
        )

        appIdInput = EditText(this).apply {
            hint = "AppID（缺氧=457140，CS2=730，TF2=440）"
            setText("457140")
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        root.addView(appIdInput)

        keywordInput = EditText(this).apply { hint = "关键词（可选，如 blueprint）" }
        root.addView(keywordInput)

        tagInput = EditText(this).apply { hint = "标签（可选，如 Worldgen / Language）" }
        root.addView(tagInput)

        sortSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("toprated", "mostsubscribed", "trend", "mostrecent", "updated"),
            )
        }
        root.addView(sortSpinner)

        pagesInput = EditText(this).apply {
            hint = "抓几页（每页 30 条）"
            setText("1")
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        root.addView(pagesInput)

        root.addView(
            Button(this).apply {
                text = "浏览工坊"
                setOnClickListener { browse() }
            }
        )

        listView = ListView(this)
        root.addView(
            listView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0).apply { weight = 3f },
        )

        statusView = TextView(this).apply { text = "就绪" }
        root.addView(statusView)

        logView = TextView(this).apply {
            textSize = 11f
            setTextIsSelectable(true)
        }
        root.addView(
            logView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0).apply { weight = 1f },
        )

        root.addView(
            Button(this).apply {
                text = "打开下载目录"
                setOnClickListener { openDownloadDir() }
            }
        )
        root.addView(
            Button(this).apply {
                text = "复制日志（发给开发者排错）"
                setOnClickListener { copyLog() }
            }
        )
        return root
    }

    private var currentEntries: List<BrowseEntry> = emptyList()

    private fun browse() {
        val appId = appIdInput.text.toString().trim().toIntOrNull()
        if (appId == null) {
            toast("AppID 必须是数字")
            return
        }
        val pages = pagesInput.text.toString().trim().toIntOrNull() ?: 1
        val sort = sortSpinner.selectedItem?.toString() ?: "toprated"
        statusView.text = "正在浏览…"
        lifecycleScope.launch {
            runCatching {
                browseClient.browse(
                    appId = appId,
                    sort = sort,
                    tag = tagInput.text.toString().trim().ifBlank { null },
                    keyword = keywordInput.text.toString().trim().ifBlank { null },
                    pages = pages,
                    limit = 60,
                )
            }.onSuccess { entries ->
                currentEntries = entries
                logLine("浏览成功：${entries.size} 个条目")
                listView.adapter = object : ArrayAdapter<BrowseEntry>(
                    this@MainActivity,
                    android.R.layout.simple_list_item_1,
                    entries,
                ) {
                    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                        val view = super.getView(position, convertView, parent)
                        val entry = getItem(position)
                        (view as? TextView)?.text = buildString {
                            append(entry?.title ?: "?")
                            append("\n  #")
                            append(entry?.id)
                            append("  ")
                            append(formatSize(entry?.sizeBytes ?: 0L))
                            append("  订阅 ")
                            append(entry?.subscribers ?: 0)
                            append("  [")
                            append(entry?.sourceLabel)
                            append(']')
                        }
                        return view
                    }
                }
                statusView.text = "共 ${entries.size} 个条目"
            }.onFailure { error ->
                statusView.text = "浏览失败：${error.message}"
                WsdLog.e("浏览失败", error)
                logLine("浏览失败：${error.stackTraceToString().take(600)}")
            }
        }
    }

    private fun startDownload(entry: BrowseEntry) {
        val appId = appIdInput.text.toString().trim().toIntOrNull() ?: return
        if (entry.sourceLabel.startsWith("SteamPipe")) {
            // depot 型条目：需要游戏 entitlement；买断制游戏匿名会话拿不到 depot key
            toast("该条目走 SteamPipe，需持有该游戏才能下载")
            WsdLog.d("拒绝启动：${entry.title} 是 SteamPipe(depot) 型条目，匿名会话无游戏权限")
            return
        }
        val outputDir = File(downloadRoot(), "app_$appId/item_${entry.id}")
        statusView.text = "开始下载：${entry.title}"
        WsdLog.d("开始下载 ${entry.title} (#${entry.id}, 路径=${entry.sourceLabel}) → $outputDir")
        logLine("开始下载 ${entry.title} (${entry.id}) → $outputDir")
        lifecycleScope.launch {
            val request = WorkshopDownloadRequest(
                appId = appId.toUInt(),
                publishedFileId = entry.id,
                outputDir = outputDir,
            )
            engine.download(request).collectLatest { event ->
                when (event) {
                    is DownloadEvent.StateChanged -> {
                        statusView.text = "状态：${event.state}"
                        WsdLog.d("状态：${event.state}")
                    }
                    is DownloadEvent.LogAppended -> logLine(event.line)
                    is DownloadEvent.Progress -> statusView.text =
                        "下载中 ${formatSize(event.writtenBytes)} / ${event.totalBytes?.let { formatSize(it) } ?: "?"}" +
                            (event.totalFiles?.let { "  文件 ${event.completedFiles ?: 0}/$it" } ?: "")
                    is DownloadEvent.FileCompleted -> {
                        logLine("完成文件 ${event.file.relativePath} (${event.file.sizeBytes}B)")
                        WsdLog.d("完成文件 ${event.file.relativePath} (${event.file.sizeBytes}B)")
                    }
                    is DownloadEvent.Completed -> {
                        statusView.text = "完成，共 ${event.files.size} 个文件"
                        WsdLog.d("下载完成，共 ${event.files.size} 个文件")
                        toast("下载完成")
                    }
                    is DownloadEvent.Failed -> {
                        val hint = if (event.message.contains("401") ||
                            event.message.contains("AccessDenied") ||
                            event.message.contains("Depot key request failed")
                        ) {
                            "（该条目需游戏 entitlement；买断制游戏匿名会话无权限，换直链型模组或用账号登录）"
                        } else {
                            ""
                        }
                        statusView.text = "失败：${event.message}"
                        WsdLog.e("下载失败：${event.message}")
                        logLine("失败：${event.message}$hint")
                    }
                }
            }
        }
    }

    private fun downloadRoot(): File =
        File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir, "workshop")

    private fun openDownloadDir() {
        val dir = downloadRoot()
        dir.mkdirs()
        // 不直接开 file:// URI（Android N+ 会抛 FileUriExposedException），改为复制路径
        runCatching {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(
                android.content.ClipData.newPlainText("workshop_dir", dir.absolutePath),
            )
        }
        toast("下载目录已复制：${dir.absolutePath}")
    }

    private fun logLine(line: String) {
        WsdLog.d(line)
        logView.text = (logView.text.toString() + "\n" + line).takeLast(4000)
    }

    private fun copyLog() {
        val text = runCatching { java.io.File(WsdLog.path()).readText() }.getOrDefault("(无日志)")
        runCatching {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("wsd-log", text.take(60000)))
        }
        toast("日志已复制（也可直接从 ${WsdLog.path()} 取）")
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun formatSize(bytes: Long): String = when {
        bytes <= 0 -> "-"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / 1048576.0)
        else -> "%.2f GB".format(bytes / 1073741824.0)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
