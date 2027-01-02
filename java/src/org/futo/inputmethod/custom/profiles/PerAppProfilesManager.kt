package org.futo.inputmethod.custom.profiles

import android.content.Context
import android.content.pm.PackageManager
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.futo.inputmethod.latin.Subtypes
import org.futo.inputmethod.latin.SubtypesSetting
import org.futo.inputmethod.latin.common.Constants
import org.futo.inputmethod.latin.uix.SettingsKey
import org.futo.inputmethod.latin.uix.actions.IncognitoModeState
import org.futo.inputmethod.latin.uix.getSettingBlocking
import org.futo.inputmethod.latin.uix.setSetting
import org.futo.inputmethod.custom.autocorrect.AutocorrectMode
import org.futo.inputmethod.custom.autocorrect.AutocorrectPolicy
import java.util.Locale

/** Three-way per-app override that can defer to the global setting or force a state. */
@Serializable
enum class TriStateOverride {
    INHERIT,
    FORCE_ON,
    FORCE_OFF
}

/** Per-app autocorrect mode override; `INHERIT` defers to the global [AutocorrectPolicy] setting. */
@Serializable
enum class AutocorrectModeOverride {
    INHERIT,
    SUGGEST_ONLY,
    DIALECT_SAFE,
    STANDARD
}

/**
 * Saved keyboard overrides associated with a target Android app [packageName].
 * Persisted as JSON inside [PerAppProfilesJsonSetting].
 */
@Serializable
data class PerAppProfile(
    val packageName: String,
    val displayLabel: String = "",
    val subtypeOverride: String? = null,
    val numberRow: TriStateOverride = TriStateOverride.INHERIT,
    val incognito: TriStateOverride = TriStateOverride.INHERIT,
    val autocorrect: AutocorrectModeOverride = AutocorrectModeOverride.INHERIT
)

/** Record of a recently focused app surfaced in the Per-App Profiles picker UI. */
@Serializable
data class SeenAppEntry(
    val packageName: String,
    val displayLabel: String,
    val lastSeenMs: Long
)

/** Master toggle enabling per-app language, number-row, and incognito overrides. */
val PerAppProfilesEnabledSetting = SettingsKey(
    booleanPreferencesKey("custom_per_app_profiles_enabled"),
    true
)

/** When enabled, records manual subtype switches per app as fallback language overrides. */
val AutoRememberAppLanguageSetting = SettingsKey(
    booleanPreferencesKey("custom_auto_remember_app_language"),
    false
)

/** JSON-encoded list of configured [PerAppProfile] entries. */
val PerAppProfilesJsonSetting = SettingsKey(
    stringPreferencesKey("custom_per_app_profiles_json"),
    "[]"
)

/** JSON-encoded LRU list of recently focused [SeenAppEntry] records. */
val PerAppSeenAppsJsonSetting = SettingsKey(
    stringPreferencesKey("custom_per_app_seen_apps_json"),
    "[]"
)

/** JSON-encoded map of package name to canonical last-chosen subtype string. */
val PerAppLastLangJsonSetting = SettingsKey(
    stringPreferencesKey("custom_per_app_last_lang_json"),
    "{}"
)

/**
 * Holds the effective overrides for the currently focused app.
 * Fields are `@Volatile` so IME layout/key handling can read them without locking.
 */
object PerAppProfileRuntime {
    @Volatile
    var currentPackageName: String? = null

    @Volatile
    var subtypeOverride: String? = null

    @Volatile
    var numberRowOverride: TriStateOverride = TriStateOverride.INHERIT

    @Volatile
    var incognitoOverride: TriStateOverride = TriStateOverride.INHERIT

    /** Clears only the active subtype override so a manual switch sticks for this session. */
    @JvmStatic
    fun clearSessionSubtypeOverride() {
        subtypeOverride = null
    }
}

/**
 * Manages persistence, subtype matching, app-label resolution, and runtime focus updates
 * for per-app keyboard profiles.
 */
object PerAppProfilesManager {
    private const val MAX_SEEN_APPS = 40
    // Skip disk writes when the focused app is already near the top of the recent list.
    private const val SEEN_TOP_DEBOUNCE_COUNT = 5

    private val json = Json { ignoreUnknownKeys = true }
    // Serialize async read-modify-write JSON updates so overlapping focus/switch events don't clobber each other.
    private val seenAppsMutex = Mutex()
    private val lastLangMutex = Mutex()

    private val genericPackageSuffixes = setOf("android", "app", "mobile", "client", "main", "ui")

    /** Decodes [raw] into a list of [PerAppProfile], returning an empty list on blank or invalid JSON. */
    fun parseProfiles(raw: String): List<PerAppProfile> {
        if (raw.isBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<PerAppProfile>>(raw) }
            .getOrDefault(emptyList())
    }

    /** Encodes [profiles] to JSON, falling back to `"[]"` on serialization error. */
    fun encodeProfiles(profiles: List<PerAppProfile>): String {
        return runCatching { json.encodeToString(profiles) }.getOrDefault("[]")
    }

    /** Decodes [raw] into a list of [SeenAppEntry], returning an empty list on blank or invalid JSON. */
    fun parseSeenApps(raw: String): List<SeenAppEntry> {
        if (raw.isBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<SeenAppEntry>>(raw) }
            .getOrDefault(emptyList())
    }

    /** Encodes [entries] to JSON, falling back to `"[]"` on serialization error. */
    fun encodeSeenApps(entries: List<SeenAppEntry>): String {
        return runCatching { json.encodeToString(entries) }.getOrDefault("[]")
    }

    /** Decodes [raw] into a package-to-subtype map, returning an empty map on blank or invalid JSON. */
    fun parseLastLangMap(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return runCatching { json.decodeFromString<Map<String, String>>(raw) }
            .getOrDefault(emptyMap())
    }

    /** Encodes [map] to JSON, falling back to `"{}"` on serialization error. */
    fun encodeLastLangMap(map: Map<String, String>): String {
        return runCatching { json.encodeToString(map) }.getOrDefault("{}")
    }

    /**
     * Inserts or replaces the profile matching [profile.packageName] (trimmed) and returns the
     * list sorted alphabetically by display label (or package name when unlabeled).
     */
    fun upsertProfile(existing: List<PerAppProfile>, profile: PerAppProfile): List<PerAppProfile> {
        val cleanedPackage = profile.packageName.trim()
        val normalized = profile.copy(
            packageName = cleanedPackage,
            displayLabel = profile.displayLabel.trim(),
            subtypeOverride = profile.subtypeOverride?.takeIf { it.isNotBlank() }
        )
        val filtered = existing.filterNot { it.packageName == cleanedPackage }
        return (filtered + normalized).sortedBy {
            it.displayLabel.ifBlank { it.packageName }.lowercase(Locale.ROOT)
        }
    }

    /** Returns [existing] with any entry matching [packageName] removed. */
    fun removeProfile(existing: List<PerAppProfile>, packageName: String): List<PerAppProfile> {
        return existing.filterNot { it.packageName == packageName }
    }

    /**
     * Resolves a human-readable label for [packageName] via [PackageManager], falling back to
     * a title-cased non-generic package segment when package visibility blocks the lookup.
     */
    fun resolveAppLabel(context: Context, packageName: String): String {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return ""

        try {
            val pm = context.packageManager
            val appInfo = pm.getApplicationInfo(pkg, 0)
            val label = pm.getApplicationLabel(appInfo).toString().trim()
            if (label.isNotEmpty()) return label
        } catch (_: PackageManager.NameNotFoundException) {
            // Fall through to package-segment heuristic (zero extra permissions).
        } catch (_: Exception) {
            // Fall through on any unexpected PM error.
        }

        val segments = pkg.split('.').filter { it.isNotBlank() }
        if (segments.isEmpty()) return pkg

        val chosen = segments.lastOrNull { it.lowercase(Locale.ROOT) !in genericPackageSuffixes }
            ?: segments.last()

        return chosen
            .replace('_', ' ')
            .replace('-', ' ')
            .split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                word.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
                }
            }
    }

    /** Round-trips [rawSubtype] through [Subtypes] to produce a canonical comparison key. */
    fun canonicalSubtypeKey(rawSubtype: String): String {
        val subtype = Subtypes.convertToSubtype(rawSubtype.trim())
        return Subtypes.subtypeToString(subtype)
    }

    /**
     * Finds the entry in [enabledSubtypes] matching [candidate], accepting exact matches as
     * well as canonicalized keys (with `::` vs `:` delimiter differences collapsed).
     */
    fun matchEnabledSubtype(candidate: String?, enabledSubtypes: Set<String>): String? {
        if (candidate.isNullOrBlank() || enabledSubtypes.isEmpty()) return null
        if (candidate in enabledSubtypes) return candidate

        // Stored subtype strings may differ in canonicalization or `::` vs `:` delimiters.
        val candidateCanonical = canonicalSubtypeKey(candidate)
        val candidateCollapsed = candidateCanonical.replace("::", ":")

        return enabledSubtypes.firstOrNull { enabled ->
            val enabledCanonical = canonicalSubtypeKey(enabled)
            enabled == candidateCanonical ||
                enabled == candidateCollapsed ||
                enabledCanonical == candidateCanonical ||
                enabledCanonical.replace("::", ":") == candidateCollapsed
        }
    }

    /** Builds a display label for [rawSubtype], appending the layout name when distinct. */
    fun resolveSubtypeLabel(context: Context, rawSubtype: String): String {
        val subtype = Subtypes.convertToSubtype(rawSubtype)
        val baseName = Subtypes.getName(subtype)
        val layoutKey = subtype.getExtraValueOf(Constants.Subtype.ExtraValue.KEYBOARD_LAYOUT_SET)
            ?.takeIf { it.isNotBlank() }
        return if (layoutKey != null) {
            val layoutName = Subtypes.getLayoutName(context, layoutKey)
            if (layoutName.isNotBlank() && !layoutName.equals(baseName, ignoreCase = true)) {
                "$baseName ($layoutName)"
            } else {
                baseName
            }
        } else {
            baseName
        }
    }

    /**
     * Maps the active [PerAppProfileRuntime.numberRowOverride] to the integer code expected
     * by Java keyboard callers: `0` = inherit, `1` = force on, `2` = force off.
     */
    @JvmStatic
    fun getEffectiveNumberRowOverride(): Int = when (PerAppProfileRuntime.numberRowOverride) {
        TriStateOverride.INHERIT -> 0
        TriStateOverride.FORCE_ON -> 1
        TriStateOverride.FORCE_OFF -> 2
    }

    /**
     * Updates [PerAppProfileRuntime] and [IncognitoModeState] for the newly focused
     * [packageName], and asynchronously logs external apps into the recent list on [scope].
     *
     * Precedence for subtype selection: explicit profile override, then remembered manual
     * language (when [AutoRememberAppLanguageSetting] is enabled), then none.
     *
     * @return `true` if any effective override changed relative to the previous app.
     */
    fun onAppFocusChanged(context: Context, packageName: String?, scope: CoroutineScope): Boolean {
        val prevSubtype = PerAppProfileRuntime.subtypeOverride
        val prevNumberRow = PerAppProfileRuntime.numberRowOverride
        val prevIncognito = PerAppProfileRuntime.incognitoOverride

        val pkg = packageName?.trim()?.takeIf { it.isNotEmpty() }
        if (pkg == null) {
            PerAppProfileRuntime.currentPackageName = null
            PerAppProfileRuntime.subtypeOverride = null
            PerAppProfileRuntime.numberRowOverride = TriStateOverride.INHERIT
            PerAppProfileRuntime.incognitoOverride = TriStateOverride.INHERIT
            IncognitoModeState.setAppOverride(null)
            AutocorrectPolicy.setAppModeOverride(null)

            return prevSubtype != null ||
                prevNumberRow != TriStateOverride.INHERIT ||
                prevIncognito != TriStateOverride.INHERIT
        }

        PerAppProfileRuntime.currentPackageName = pkg

        val profilesEnabled = context.getSettingBlocking(PerAppProfilesEnabledSetting)
        val autoRememberLang = context.getSettingBlocking(AutoRememberAppLanguageSetting)
        val enabledSubtypes = context.getSettingBlocking(SubtypesSetting)

        val nextSubtype: String?
        val nextNumberRow: TriStateOverride
        val nextIncognito: TriStateOverride
        val nextAutocorrect: AutocorrectModeOverride

        if (!profilesEnabled) {
            nextSubtype = null
            nextNumberRow = TriStateOverride.INHERIT
            nextIncognito = TriStateOverride.INHERIT
            nextAutocorrect = AutocorrectModeOverride.INHERIT
        } else {
            val profiles = parseProfiles(context.getSettingBlocking(PerAppProfilesJsonSetting))
            val profile = profiles.firstOrNull { it.packageName == pkg }

            val configuredSubtype = matchEnabledSubtype(profile?.subtypeOverride, enabledSubtypes)
            val rememberedSubtype = if (configuredSubtype == null && autoRememberLang) {
                val lastLangMap = parseLastLangMap(context.getSettingBlocking(PerAppLastLangJsonSetting))
                matchEnabledSubtype(lastLangMap[pkg], enabledSubtypes)
            } else {
                null
            }

            nextSubtype = configuredSubtype ?: rememberedSubtype
            nextNumberRow = profile?.numberRow ?: TriStateOverride.INHERIT
            nextIncognito = profile?.incognito ?: TriStateOverride.INHERIT
            nextAutocorrect = profile?.autocorrect ?: AutocorrectModeOverride.INHERIT
        }

        PerAppProfileRuntime.subtypeOverride = nextSubtype
        PerAppProfileRuntime.numberRowOverride = nextNumberRow
        PerAppProfileRuntime.incognitoOverride = nextIncognito

        IncognitoModeState.setAppOverride(
            when (nextIncognito) {
                TriStateOverride.FORCE_ON -> true
                TriStateOverride.FORCE_OFF -> false
                TriStateOverride.INHERIT -> null
            }
        )
        AutocorrectPolicy.setAppModeOverride(
            when (nextAutocorrect) {
                AutocorrectModeOverride.INHERIT -> null
                AutocorrectModeOverride.SUGGEST_ONLY -> AutocorrectMode.SUGGEST_ONLY
                AutocorrectModeOverride.DIALECT_SAFE -> AutocorrectMode.DIALECT_SAFE
                AutocorrectModeOverride.STANDARD -> AutocorrectMode.STANDARD
            }
        )

        // Never list the keyboard's own settings/UI package as a recently typed-in app.
        if (pkg != context.packageName) {
            val currentSeen = parseSeenApps(context.getSettingBlocking(PerAppSeenAppsJsonSetting))
            val alreadyInTopFive = currentSeen
                .take(SEEN_TOP_DEBOUNCE_COUNT)
                .any { it.packageName == pkg }

            if (!alreadyInTopFive) {
                val appContext = context.applicationContext ?: context
                val timestamp = System.currentTimeMillis()
                scope.launch(Dispatchers.IO) {
                    seenAppsMutex.withLock {
                        val latest = parseSeenApps(appContext.getSettingBlocking(PerAppSeenAppsJsonSetting))
                        if (latest.take(SEEN_TOP_DEBOUNCE_COUNT).any { it.packageName == pkg }) {
                            return@withLock
                        }
                        val label = resolveAppLabel(appContext, pkg)
                        val updated = (listOf(SeenAppEntry(pkg, label, timestamp)) +
                            latest.filterNot { it.packageName == pkg })
                            .take(MAX_SEEN_APPS)
                        appContext.setSetting(PerAppSeenAppsJsonSetting, encodeSeenApps(updated))
                    }
                }
            }
        }

        return nextSubtype != prevSubtype ||
            nextNumberRow != prevNumberRow ||
            nextIncognito != prevIncognito
    }

    /** Clears all active runtime overrides and the incognito app override when input ends. */
    fun onFinishInput() {
        PerAppProfileRuntime.currentPackageName = null
        PerAppProfileRuntime.subtypeOverride = null
        PerAppProfileRuntime.numberRowOverride = TriStateOverride.INHERIT
        PerAppProfileRuntime.incognitoOverride = TriStateOverride.INHERIT
        IncognitoModeState.setAppOverride(null)
        AutocorrectPolicy.setAppModeOverride(null)
    }

    /**
     * Clears the current session's subtype override so the user's explicit choice stays active,
     * and persists it per app when both profiles and auto-remember are enabled.
     */
    fun recordManualLanguageChoice(context: Context, subtype: String, scope: CoroutineScope) {
        PerAppProfileRuntime.clearSessionSubtypeOverride()

        val pkg = PerAppProfileRuntime.currentPackageName?.takeIf { it.isNotBlank() } ?: return
        if (pkg == context.packageName) return
        if (subtype.isBlank()) return
        if (!context.getSettingBlocking(PerAppProfilesEnabledSetting)) return
        if (!context.getSettingBlocking(AutoRememberAppLanguageSetting)) return

        val appContext = context.applicationContext ?: context
        val canonicalSubtype = canonicalSubtypeKey(subtype)

        scope.launch(Dispatchers.IO) {
            lastLangMutex.withLock {
                val latest = parseLastLangMap(appContext.getSettingBlocking(PerAppLastLangJsonSetting))
                if (latest[pkg] == canonicalSubtype) return@withLock
                val updated = latest.toMutableMap().apply {
                    put(pkg, canonicalSubtype)
                }
                appContext.setSetting(PerAppLastLangJsonSetting, encodeLastLangMap(updated))
            }
        }
    }
}
