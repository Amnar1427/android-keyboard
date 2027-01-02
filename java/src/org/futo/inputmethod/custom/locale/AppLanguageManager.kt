package org.futo.inputmethod.custom.locale

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.datastore.preferences.core.stringPreferencesKey
import org.futo.inputmethod.latin.uix.SettingsKey
import java.util.Locale

/**
 * Supported in-app UI languages for the custom edition.
 *
 * Persisted using stable BCP-47 tags (or `"system"` to follow Android's system locale).
 */
enum class AppLanguage(val tag: String) {
    SYSTEM("system"),
    ARABIC("ar"),
    ENGLISH("en");

    companion object {
        /** Maps a stored tag back to an [AppLanguage], falling back to [SYSTEM]. */
        @JvmStatic
        fun fromTag(tag: String?): AppLanguage =
            entries.firstOrNull { it.tag.equals(tag, ignoreCase = true) } ?: SYSTEM
    }
}

/** DataStore preference mirroring the selected [AppLanguage.tag] for settings UI and backups. */
val AppLanguageSetting = SettingsKey(
    key = stringPreferencesKey("custom_app_language"),
    default = AppLanguage.SYSTEM.tag
)

/**
 * Manages per-app UI locale selection across Android versions.
 *
 * - On Android 13+ (API 33+), delegates to [LocaleManager.setApplicationLocales] so the OS
 *   automatically recreates activities, updates RTL layout direction, and syncs with the
 *   system *App Languages* page (`android:localeConfig`).
 * - On Android 12 and below (API < 33), stores the choice in a synchronous [SharedPreferences]
 *   file so [wrapContext] can apply the locale and layout direction inside `attachBaseContext`.
 */
object AppLanguageManager {
    private const val PREFS_NAME = "custom_app_locale_prefs"
    private const val KEY_TAG = "tag"

    /** Returns the currently active [AppLanguage] for this app. */
    @JvmStatic
    fun currentLanguage(context: Context): AppLanguage {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val localeManager = context.getSystemService(LocaleManager::class.java)
            val appLocales = localeManager?.applicationLocales
            if (appLocales != null && !appLocales.isEmpty) {
                val lang = appLocales.get(0)?.language?.lowercase(Locale.ROOT)
                return when (lang) {
                    "ar" -> AppLanguage.ARABIC
                    "en" -> AppLanguage.ENGLISH
                    else -> AppLanguage.SYSTEM
                }
            }
            return AppLanguage.SYSTEM
        }

        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TAG, AppLanguage.SYSTEM.tag)
        return AppLanguage.fromTag(saved)
    }

    /**
     * Applies [language] to the application UI immediately.
     *
     * Always updates the synchronous [SharedPreferences] mirror; on API 33+ updates
     * [LocaleManager], and on older Android versions updates the JVM default [Locale] and
     * recreates [activity] when supplied.
     */
    @JvmStatic
    fun applyLanguage(context: Context, language: AppLanguage, activity: Activity? = null) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TAG, language.tag)
            .apply()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val localeManager = context.getSystemService(LocaleManager::class.java) ?: return
            val targetLocales = if (language == AppLanguage.SYSTEM) {
                LocaleList.getEmptyLocaleList()
            } else {
                LocaleList.forLanguageTags(language.tag)
            }
            localeManager.applicationLocales = targetLocales
            return
        }

        if (language != AppLanguage.SYSTEM) {
            val locale = Locale.forLanguageTag(language.tag)
            Locale.setDefault(locale)
        }
        activity?.recreate()
    }

    /**
     * Wraps [base] with the selected locale and layout direction for pre-Android 13 devices.
     * On API 33+, returns [base] unchanged because [LocaleManager] manages resources natively.
     */
    @JvmStatic
    fun wrapContext(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return base
        }

        val saved = base.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TAG, AppLanguage.SYSTEM.tag)
        val language = AppLanguage.fromTag(saved)
        if (language == AppLanguage.SYSTEM) {
            return base
        }

        val locale = Locale.forLanguageTag(language.tag)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    /** Unwraps nested [ContextWrapper] instances to locate the host [Activity], if any. */
    @JvmStatic
    fun findActivity(context: Context): Activity? {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }
}
