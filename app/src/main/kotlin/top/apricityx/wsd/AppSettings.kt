package top.apricityx.wsd

import android.content.Context
import android.content.SharedPreferences

/** 本地设置：AI 翻译（OpenAI 兼容接口）、目标语言等。 */
class AppSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("wsd_settings", Context.MODE_PRIVATE)

    var aiEnabled: Boolean
        get() = prefs.getBoolean(KEY_AI_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_AI_ENABLED, value).apply()

    /** OpenAI 兼容接口的基地址，例如 https://api.openai.com/v1 */
    var aiBaseUrl: String
        get() = prefs.getString(KEY_AI_BASE_URL, "https://api.openai.com/v1").orEmpty()
        set(value) = prefs.edit().putString(KEY_AI_BASE_URL, value.trim()).apply()

    var aiApiKey: String
        get() = prefs.getString(KEY_AI_API_KEY, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_AI_API_KEY, value.trim()).apply()

    var aiModel: String
        get() = prefs.getString(KEY_AI_MODEL, "gpt-4o-mini").orEmpty()
        set(value) = prefs.edit().putString(KEY_AI_MODEL, value.trim()).apply()

    /** 目标语言，例如 简体中文 / English */
    var targetLanguage: String
        get() = prefs.getString(KEY_TARGET_LANG, "简体中文").orEmpty()
        set(value) = prefs.edit().putString(KEY_TARGET_LANG, value.trim()).apply()

    /** 翻译后是否自动保存到本地（下次打开直接看译文） */
    var cacheTranslation: Boolean
        get() = prefs.getBoolean(KEY_CACHE_TRANSLATION, true)
        set(value) = prefs.edit().putBoolean(KEY_CACHE_TRANSLATION, value).apply()

    /** 已保存的译文：itemId -> 译文 */
    fun translation(itemId: ULong): String? =
        prefs.getString(KEY_TRANSLATION_PREFIX + itemId, null)

    fun putTranslation(itemId: ULong, text: String) {
        prefs.edit().putString(KEY_TRANSLATION_PREFIX + itemId, text).apply()
    }

    private companion object {
        const val KEY_AI_ENABLED = "ai_enabled"
        const val KEY_AI_BASE_URL = "ai_base_url"
        const val KEY_AI_API_KEY = "ai_api_key"
        const val KEY_AI_MODEL = "ai_model"
        const val KEY_TARGET_LANG = "target_lang"
        const val KEY_CACHE_TRANSLATION = "cache_translation"
        const val KEY_TRANSLATION_PREFIX = "translation_"
    }
}
