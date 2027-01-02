package org.futo.inputmethod.custom.typography

import android.graphics.Typeface
import android.os.Build
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import org.futo.inputmethod.latin.uix.SettingsKey
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/** Font family ID: defer to the active theme or system default typeface. */
const val KEY_FONT_SYSTEM = 0
/** Font family ID: standard `sans-serif`. */
const val KEY_FONT_SANS = 1
/** Font family ID: `sans-serif-condensed`. */
const val KEY_FONT_CONDENSED = 2
/** Font family ID: `serif`. */
const val KEY_FONT_SERIF = 3
/** Font family ID: `monospace`. */
const val KEY_FONT_MONO = 4
/** Font family ID: `casual`. */
const val KEY_FONT_CASUAL = 5

/** Selected key-label font family ID (`KEY_FONT_*`). */
val KeyFontFamilySetting = SettingsKey(intPreferencesKey("custom_key_font_family"), KEY_FONT_SYSTEM)
/** User multiplier applied on top of the active theme's key-label size multiplier. */
val KeyTextSizeScaleSetting = SettingsKey(floatPreferencesKey("custom_key_text_size_scale"), 1.0f)
/** Explicit key-label font weight (`100`..`900`), or `0` to defer to the active theme. */
val KeyFontWeightSetting = SettingsKey(intPreferencesKey("custom_key_font_weight"), 0)

/**
 * Resolves key-label [Typeface] families, caches weighted variants, and composes user
 * typography overrides with the active theme defaults.
 */
object KeyTypographyManager {
    private val weightedTypefaceCache = ConcurrentHashMap<Long, Typeface>()

    /**
     * Resolves a base [Typeface] for [fontFamilyId], returning `null` for [KEY_FONT_SYSTEM]
     * or unknown IDs so callers preserve the theme/system default.
     */
    @JvmStatic
    fun resolveBaseTypeface(fontFamilyId: Int): Typeface? = when (fontFamilyId) {
        KEY_FONT_SYSTEM -> null
        KEY_FONT_SANS -> Typeface.create("sans-serif", Typeface.NORMAL)
        KEY_FONT_CONDENSED -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
        KEY_FONT_SERIF -> Typeface.create("serif", Typeface.NORMAL)
        KEY_FONT_MONO -> Typeface.create("monospace", Typeface.NORMAL)
        KEY_FONT_CASUAL -> Typeface.create("casual", Typeface.NORMAL)
        else -> null
    }

    /**
     * Returns a cached [Typeface] derived from [base] at [weight] (clamped to `100`..`900`).
     * Falls back to binary normal/bold on pre-API 28 devices that lack variable weight creation.
     */
    @JvmStatic
    fun applyWeightCached(base: Typeface, weight: Int): Typeface {
        val clampedWeight = weight.coerceIn(100, 900)
        // Pack base identity hash (high 32 bits) and unsigned weight (low 32 bits) into a
        // primitive Long key to avoid allocating wrapper key objects on draw lookups.
        val cacheKey =
            (System.identityHashCode(base).toLong() shl 32) or (clampedWeight.toLong() and 0xFFFFFFFFL)
        weightedTypefaceCache[cacheKey]?.let { return it }

        // Variable-weight Typeface.create(base, weight, italic) requires API 28 (Pie).
        val weighted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(base, clampedWeight, false)
        } else {
            Typeface.create(base, if (clampedWeight >= 600) Typeface.BOLD else Typeface.NORMAL)
        }
        // Converge on a single cached instance across concurrent callers without locking.
        return weightedTypefaceCache.putIfAbsent(cacheKey, weighted) ?: weighted
    }

    /** Returns [userWeight] when explicitly set (`> 0`), otherwise the rounded [themeWeight]. */
    @JvmStatic
    fun effectiveWeight(userWeight: Int, themeWeight: Float?): Int? =
        if (userWeight > 0) userWeight else themeWeight?.roundToInt()

    /** Multiplies [themeMultiplier] by [userScale] and clamps to `[0.70f, 1.50f]`. */
    @JvmStatic
    fun effectiveTextSizeMultiplier(userScale: Float, themeMultiplier: Float): Float =
        (themeMultiplier * userScale).coerceIn(0.70f, 1.50f)

    /** Clears the cached weighted [Typeface] map. */
    @JvmStatic
    fun clearInternalCache() {
        weightedTypefaceCache.clear()
    }
}
