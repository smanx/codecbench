package com.n1.codecbench.util

import android.content.Context
import android.os.Build
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import java.util.Locale

enum class Lang(val code: String) {
    EN("en"),
    ZH("zh")
}

/**
 * 应用语言管理：
 *  - 默认按系统语言自动检测：检测到中文相关环境（language=zh / script=Hans|Hant / 地区 CN,TW,HK,MO）用中文，否则英文；
 *  - 用户手动切换后持久化覆盖，后续启动保持手动选择；
 *  - 读取 current / isZh 时会订阅 Compose 状态，切换后界面自动重组刷新。
 */
object LanguageManager {

    private const val PREFS = "codecbench_lang"
    private const val KEY = "lang"
    private val CHINESE_COUNTRIES = setOf("CN", "TW", "HK", "MO")

    private val state = mutableStateOf(Lang.EN)
    val current: Lang get() = state.value
    val isZh: Boolean get() = state.value == Lang.ZH
    val uiState: State<Lang> get() = state

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY, null)
        state.value = when (saved) {
            Lang.EN.code -> Lang.EN
            Lang.ZH.code -> Lang.ZH
            else -> detectSystemLanguage(context)
        }
    }

    fun detectSystemLanguage(context: Context): Lang {
        if (Build.VERSION.SDK_INT >= 24) {
            val locales = context.resources.configuration.locales
            for (i in 0 until locales.size()) {
                if (isChineseLocale(locales.get(i))) return Lang.ZH
            }
        }
        return if (isChineseLocale(Locale.getDefault())) Lang.ZH else Lang.EN
    }

    fun isChineseLocale(locale: Locale): Boolean {
        val language = locale.language.orEmpty().lowercase(Locale.ROOT)
        val script = locale.script.orEmpty().lowercase(Locale.ROOT)
        val country = locale.country.orEmpty().uppercase(Locale.ROOT)
        return language.startsWith("zh") || script == "hans" || script == "hant" ||
            country in CHINESE_COUNTRIES
    }

    fun toggle(context: Context) {
        setLanguage(context, if (current == Lang.ZH) Lang.EN else Lang.ZH)
    }

    fun setLanguage(context: Context, lang: Lang) {
        state.value = lang
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, lang.code)
            .apply()
    }

    /** 清除手动覆盖，恢复按系统环境自动检测 */
    fun resetToAuto(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY)
            .apply()
        state.value = detectSystemLanguage(context)
    }

    /** 单元测试用 */
    fun setForTest(lang: Lang) {
        state.value = lang
    }
}

/** 按当前语言返回英文或中文文案；在 Composable 中调用会随语言切换自动重组 */
fun i18n(en: String, zh: String): String = if (LanguageManager.isZh) zh else en

val isZhLang: Boolean get() = LanguageManager.isZh
