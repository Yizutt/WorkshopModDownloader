package top.apricityx.wsd

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 用用户自带的 AI 大模型接口（OpenAI 兼容 /chat/completions）翻译模组描述。
 *
 * 完全本地发起请求：Base URL、API Key、模型名都由用户在「设置」里填，
 * App 不内置任何服务商凭据。
 */
class AiTranslator(
    private val settings: AppSettings,
    private val client: OkHttpClient = defaultClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun translate(text: String, title: String = ""): String = withContext(Dispatchers.IO) {
        val base = settings.aiBaseUrl.trimEnd('/')
        require(base.isNotEmpty()) { "请先在设置里填写 AI 接口地址" }
        require(settings.aiApiKey.isNotBlank()) { "请先在设置里填写 API Key" }
        val model = settings.aiModel.ifBlank { "gpt-4o-mini" }

        val system = buildString {
            append("你是游戏模组描述翻译器。把用户提供的英文模组描述翻译成")
            append(settings.targetLanguage.ifBlank { "简体中文" })
            append("。保持原文的结构、条目编号与专有名词（游戏名、模组名、文件路径、代码标识符原样保留）。")
            append("只输出译文，不要解释、不要添加原文。")
            if (title.isNotBlank()) append("模组标题是：").append(title)
        }
        val payload = buildJsonObject {
            put("model", model)
            put("temperature", 0.2)
            put(
                "messages",
                kotlinx.serialization.json.buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "system")
                            put("content", system)
                        },
                    )
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", text.take(12000))
                        },
                    )
                },
            )
        }

        val request = Request.Builder()
            .url("$base/chat/completions")
            .header("Authorization", "Bearer ${settings.aiApiKey}")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = runCatching {
                    json.parseToJsonElement(body).jsonObject["error"].toString()
                }.getOrDefault(body.take(300))
                throw WorkshopIoException("AI 接口返回 HTTP ${response.code}：$detail")
            }
            val root = json.parseToJsonElement(body).jsonObject
            val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            val content = choice?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
                ?: throw WorkshopIoException("AI 接口未返回可用的 message.content")
            content.trim()
        }
    }

    /** 一次性探活：发一个极短请求，确认地址/密钥/模型可用。 */
    suspend fun ping(): String = withContext(Dispatchers.IO) {
        val base = settings.aiBaseUrl.trimEnd('/')
        require(base.isNotEmpty()) { "请先填写 AI 接口地址" }
        require(settings.aiApiKey.isNotBlank()) { "请先填写 API Key" }
        val request = Request.Builder()
            .url("$base/chat/completions")
            .header("Authorization", "Bearer ${settings.aiApiKey}")
            .header("Content-Type", "application/json")
            .post(
                buildJsonObject {
                    put("model", settings.aiModel.ifBlank { "gpt-4o-mini" })
                    put("max_tokens", 8)
                    put(
                        "messages",
                        kotlinx.serialization.json.buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("role", "user")
                                    put("content", "ping")
                                },
                            )
                        },
                    )
                }.toString().toRequestBody("application/json".toMediaType()),
            )
            .build()
        client.newCall(request).execute().use { response ->
            if (response.isSuccessful) "连接正常，模型可用" else "HTTP ${response.code}：${response.body?.string()?.take(200)}"
        }
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build()
    }
}

class WorkshopIoException(message: String) : Exception(message)
