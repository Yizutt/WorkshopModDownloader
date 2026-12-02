package top.apricityx.wsd

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.apricityx.workshop.workshop.DownloadEvent
import top.apricityx.workshop.workshop.WorkshopDownloadEngine
import top.apricityx.workshop.workshop.WorkshopDownloadRequest

/** 统一下载入口（浏览页与详情页共用）。 */
object DownloadCenter {

    private val engine by lazy { WorkshopDownloadEngine.createDefault() }

    fun download(
        scope: CoroutineScope,
        appId: Int,
        itemId: ULong,
        outputRoot: File,
        onEvent: (DownloadEvent) -> Unit,
    ): Job = scope.launch {
        val request = WorkshopDownloadRequest(
            appId = appId.toUInt(),
            publishedFileId = itemId,
            outputDir = File(outputRoot, "app_$appId/item_$itemId"),
        )
        onEvent(DownloadEvent.StateChanged(top.apricityx.workshop.workshop.DownloadState.Resolving))
        engine.download(request).collect { event ->
            onEvent(event)
            when (event) {
                is DownloadEvent.LogAppended -> WsdLog.d(event.line)
                is DownloadEvent.Failed -> WsdLog.e("下载失败：${event.message}")
                is DownloadEvent.Completed -> WsdLog.d("下载完成，共 ${event.files.size} 个文件")
                else -> Unit
            }
        }
    }
}
