package org.futo.inputmethod.custom.adaptive

import android.content.Context
import android.graphics.Rect
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import org.futo.inputmethod.keyboard.Key
import org.futo.inputmethod.keyboard.Keyboard
import org.futo.inputmethod.latin.SuggestedWords
import org.futo.inputmethod.latin.uix.SettingsKey
import org.futo.inputmethod.latin.uix.getSettingBlocking
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min
import kotlin.math.sqrt

/** Enables next-letter boundary hitbox bias on alphabetical non-password keyboards. */
val AdaptiveHitboxEnabledSetting = SettingsKey(
    booleanPreferencesKey("custom_adaptive_hitbox_enabled"),
    true
)

/** Adaptive hitbox strength: 0 = Subtle, 1 = Balanced, 2 = Strong. */
val AdaptiveHitboxStrengthSetting = SettingsKey(
    intPreferencesKey("custom_adaptive_hitbox_strength"),
    1
)

/**
 * Predicts likely next letter keys from valid-next-codepoint sets, lightweight
 * English/Arabic bigram fallbacks, and dictionary suggestion updates, then
 * applies gentle boundary-only hitbox bias toward likely letter neighbors.
 *
 * All weight maps published to [snapshot] and [syncWeights] are never mutated
 * after publication, making reads from the touch hot path lock-free and
 * allocation-free.
 */
object AdaptiveHitboxEngine {
    // Ignore overly broad next-char sets where boosting many keys would mostly add noise.
    private const val MAX_VALID_NEXT_CODEPOINTS = 24
    // Discounted share of a variant letter's weight copied to its base Arabic key (e.g. أ -> ا).
    private const val ARABIC_BASE_VARIANT_FACTOR = 0.55f

    private const val STRENGTH_SUBTLE = 0
    private const val STRENGTH_BALANCED = 1
    private const val STRENGTH_STRONG = 2

    private val PREFIX_RANK_WEIGHTS = floatArrayOf(
        1.0f, 0.78f, 0.60f, 0.46f, 0.36f, 0.28f, 0.22f, 0.18f
    )

    private val PREDICTION_RANK_WEIGHTS = floatArrayOf(
        0.55f, 0.42f, 0.32f, 0.24f, 0.18f
    )

    private val BIGRAM_RANK_WEIGHTS = floatArrayOf(
        0.42f, 0.34f, 0.28f, 0.23f, 0.19f, 0.16f
    )

    private val BIGRAM_FALLBACK: Map<Int, IntArray> = hashMapOf(
        // English
        'q'.code to intArrayOf('u'.code),
        't'.code to intArrayOf('h'.code, 'e'.code, 'o'.code, 'i'.code, 'a'.code),
        'a'.code to intArrayOf('n'.code, 't'.code, 'r'.code, 's'.code, 'l'.code),
        'e'.code to intArrayOf('r'.code, 's'.code, 'n'.code, 'd'.code, 'a'.code),
        'i'.code to intArrayOf('n'.code, 's'.code, 't'.code, 'o'.code, 'l'.code),
        'o'.code to intArrayOf('n'.code, 'r'.code, 'u'.code, 'f'.code, 't'.code),
        's'.code to intArrayOf('t'.code, 'e'.code, 'h'.code, 'a'.code, 'o'.code),
        'h'.code to intArrayOf('e'.code, 'a'.code, 'i'.code, 'o'.code, 't'.code),
        'r'.code to intArrayOf('e'.code, 'o'.code, 'a'.code, 'i'.code, 's'.code),
        'n'.code to intArrayOf('d'.code, 't'.code, 'g'.code, 'e'.code, 'o'.code),
        'l'.code to intArrayOf('e'.code, 'l'.code, 'a'.code, 'i'.code, 'o'.code),
        // Arabic
        'ا'.code to intArrayOf('ل'.code, 'ن'.code, 'ت'.code, 'م'.code, 'س'.code, 'ع'.code),
        'ل'.code to intArrayOf('ا'.code, 'م'.code, 'ك'.code, 'ت'.code, 'ي'.code, 'ه'.code),
        'م'.code to intArrayOf('ن'.code, 'ا'.code, 'ع'.code, 'ت'.code, 'س'.code, 'د'.code),
        'و'.code to intArrayOf('ا'.code, 'ل'.code, 'م'.code, 'ن'.code, 'ع'.code, 'ت'.code),
        'ب'.code to intArrayOf('ا'.code, 'ي'.code, 'ل'.code, 'ع'.code, 'س'.code, 'ن'.code),
        'ع'.code to intArrayOf('ل'.code, 'ن'.code, 'ا'.code, 'م'.code, 'د'.code),
        'ت'.code to intArrayOf('ا'.code, 'ع'.code, 'م'.code, 'ك'.code, 'ن'.code),
        'ي'.code to intArrayOf('ا'.code, 'ن'.code, 'ت'.code, 'م'.code, 'ع'.code, 'و'.code),
        'ن'.code to intArrayOf('ا'.code, 'ي'.code, 'ه'.code, 'ت'.code, 'م'.code),
        'ف'.code to intArrayOf('ي'.code, 'ا'.code, 'ر'.code, 'ه'.code, 'ع'.code),
        'ك'.code to intArrayOf('ا'.code, 'م'.code, 'ل'.code, 'ن'.code, 'ت'.code),
        'س'.code to intArrayOf('ت'.code, 'ا'.code, 'م'.code, 'ل'.code, 'ع'.code),
        'ه'.code to intArrayOf('ا'.code, 'م'.code, 'ذ'.code, 'و'.code),
        'ر'.code to intArrayOf('ا'.code, 'ي'.code, 'ه'.code, 'م'.code, 'ب'.code),
        'د'.code to intArrayOf('ا'.code, 'ي'.code, 'ه'.code, 'ر'.code, 'م'.code)
    )

    private class WeightSnapshot(val weights: Map<Int, Float>) {
        companion object {
            val EMPTY = WeightSnapshot(emptyMap())
        }
    }

    @Volatile
    private var snapshot: WeightSnapshot = WeightSnapshot.EMPTY

    @Volatile
    private var syncWeights: Map<Int, Float> = emptyMap()

    @Volatile
    private var enabled: Boolean = true

    @Volatile
    private var strengthMode: Int = STRENGTH_BALANCED

    // Monotonic token incremented on sync updates/clears so stale async suggestion jobs drop.
    private val contextGeneration = AtomicLong(0L)

    /** Reloads the adaptive hitbox enable flag and clamped strength mode from DataStore. */
    @JvmStatic
    fun refreshSettings(context: Context) {
        enabled = context.getSettingBlocking(AdaptiveHitboxEnabledSetting)
        strengthMode = context.getSettingBlocking(AdaptiveHitboxStrengthSetting)
            .coerceIn(STRENGTH_SUBTLE, STRENGTH_STRONG)
    }

    /** Clears all published next-letter weights and invalidates in-flight suggestion updates. */
    @JvmStatic
    fun clear() {
        contextGeneration.incrementAndGet()
        syncWeights = emptyMap()
        snapshot = WeightSnapshot.EMPTY
    }

    /**
     * Rebuilds the immediate synchronous weights from dictionary [validNextCodePoints] and
     * the built-in English/Arabic bigram fallback table for the last typed character.
     */
    @JvmStatic
    fun updateSyncContext(
        typedWord: String?,
        validNextCodePoints: Set<Int>?,
        locale: Locale?
    ) {
        contextGeneration.incrementAndGet()
        val map = HashMap<Int, Float>()

        if (!validNextCodePoints.isNullOrEmpty() && validNextCodePoints.size <= MAX_VALID_NEXT_CODEPOINTS) {
            // Damp the per-key weight as the candidate set widens.
            val baseWeight = (0.55f / (1f + validNextCodePoints.size * 0.04f))
                .coerceIn(0.18f, 0.50f)
            for (cp in validNextCodePoints) {
                if (Character.isLetter(cp)) {
                    mergeWeight(map, Character.toLowerCase(cp), baseWeight)
                }
            }
        }

        if (!typedWord.isNullOrEmpty()) {
            val lastCp = typedWord.codePointBefore(typedWord.length)
            val normalizedLast = normalizeCodePoint(lastCp, locale)
            val continuations = BIGRAM_FALLBACK[normalizedLast]
            if (continuations != null) {
                val count = min(continuations.size, BIGRAM_RANK_WEIGHTS.size)
                for (i in 0 until count) {
                    mergeWeight(map, continuations[i], BIGRAM_RANK_WEIGHTS[i])
                }
            }
        }

        // Map is never mutated after publication, keeping hot-path reads lock-free.
        if (map.isEmpty()) {
            syncWeights = emptyMap()
            snapshot = WeightSnapshot.EMPTY
        } else {
            syncWeights = map
            snapshot = WeightSnapshot(map)
        }
    }

    /**
     * Merges dictionary suggestion weights on top of the current [syncWeights].
     * Safe to call from a background coroutine such as `dictionaryScope`.
     */
    @JvmStatic
    fun updateFromSuggestions(
        typedWord: String?,
        suggestedWords: SuggestedWords?,
        locale: Locale?
    ) {
        val gen = contextGeneration.get()
        val baseSync = syncWeights
        val merged = HashMap<Int, Float>(baseSync.size + 16)
        merged.putAll(baseSync)

        if (suggestedWords != null) {
            val list = suggestedWords.mSuggestedWordInfoList
            if (!typedWord.isNullOrEmpty()) {
                // Mid-word: boost the next letter of suggestions matching the current prefix.
                var matched = 0
                for (i in 0 until list.size) {
                    if (matched >= PREFIX_RANK_WEIGHTS.size) break
                    val info = list[i]
                    val word = info.mWord ?: continue
                    if (word.length <= typedWord.length) continue
                    val nextCp = findNextCodePointIfPrefixMatches(word, typedWord, locale)
                    if (nextCp == -1 || !Character.isLetter(nextCp)) continue

                    val lowerNext = Character.toLowerCase(nextCp)
                    val weight = PREFIX_RANK_WEIGHTS[matched]
                    mergeLetterWithArabicBase(merged, lowerNext, weight)
                    matched++
                }
            } else {
                // Word boundary: boost initial letters of next-word predictions only.
                var matched = 0
                for (i in 0 until list.size) {
                    if (matched >= PREDICTION_RANK_WEIGHTS.size) break
                    val info = list[i]
                    if (info.getKind() != SuggestedWords.SuggestedWordInfo.KIND_PREDICTION) continue
                    val word = info.mWord ?: continue
                    if (word.isEmpty()) continue
                    val firstCp = word.codePointAt(0)
                    if (!Character.isLetter(firstCp)) continue

                    val lowerFirst = Character.toLowerCase(firstCp)
                    val weight = PREDICTION_RANK_WEIGHTS[matched]
                    mergeLetterWithArabicBase(merged, lowerFirst, weight)
                    matched++
                }
            }
        }

        // Discard results if a newer sync update or clear() superseded this computation.
        if (gen == contextGeneration.get()) {
            snapshot = if (merged.isEmpty()) WeightSnapshot.EMPTY else WeightSnapshot(merged)
        }
    }

    /**
     * Detects the touched key on [keyboard], optionally applying gentle boundary
     * bias toward higher-probability adjacent letter keys.
     */
    @JvmStatic
    fun detectAdaptiveKey(
        keyboard: Keyboard,
        touchX: Int,
        touchY: Int,
        nearestKeys: List<Key>,
        allowBoosting: Boolean
    ): Key? {
        val count = nearestKeys.size
        if (count == 0) return null

        // Step 1: Geometric rawKey lookup.
        var rawKey: Key? = null
        var bestCenterDistSq = Float.MAX_VALUE
        for (i in 0 until count) {
            val key = nearestKeys[i]
            val hb = key.hitBox
            if (hb.contains(touchX, touchY)) {
                val centerDistSq = squaredDistToHitBoxCenter(hb, touchX, touchY)
                if (rawKey == null || centerDistSq < bestCenterDistSq) {
                    rawKey = key
                    bestCenterDistSq = centerDistSq
                }
            }
        }

        if (rawKey == null) {
            var bestEdgeDistSq = Float.MAX_VALUE
            for (i in 0 until count) {
                val key = nearestKeys[i]
                val hb = key.hitBox
                val edgeDistSq = squaredEdgeDistanceToHitBox(hb, touchX, touchY)
                val centerDistSq = squaredDistToHitBoxCenter(hb, touchX, touchY)
                if (edgeDistSq < bestEdgeDistSq ||
                    (edgeDistSq == bestEdgeDistSq && centerDistSq < bestCenterDistSq)
                ) {
                    rawKey = key
                    bestEdgeDistSq = edgeDistSq
                    bestCenterDistSq = centerDistSq
                }
            }
        }

        // Step 2: Strict guards — never bias non-alphabet layouts, password fields, or non-letters.
        val currentWeights = snapshot.weights
        if (!allowBoosting ||
            !enabled ||
            rawKey == null ||
            currentWeights.isEmpty() ||
            !keyboard.mId.isAlphabetKeyboard() ||
            keyboard.mId.passwordInput() ||
            !Character.isLetter(rawKey.code)
        ) {
            return rawKey
        }

        // Step 3: Center-core protection using rawKey.hitBox so intentional center taps never jump.
        val mode = strengthMode
        val edgeFraction = when (mode) {
            STRENGTH_SUBTLE -> 0.13f
            STRENGTH_STRONG -> 0.22f
            else -> 0.18f
        }
        val rawHb = rawKey.hitBox
        val minHorizEdge = min(touchX - rawHb.left, rawHb.right - touchX)
        val minVertEdge = min(touchY - rawHb.top, rawHb.bottom - touchY)
        if (minHorizEdge > edgeFraction * rawHb.width() &&
            minVertEdge > edgeFraction * rawHb.height()
        ) {
            return rawKey
        }

        // Step 4: Boundary-only letter neighbor bias via center-distance minus weight bonus.
        val maxBiasPx = edgeFraction * keyboard.mMostCommonKeyWidth
        val maxBiasPxSq = maxBiasPx * maxBiasPx
        val minDelta = when (mode) {
            STRENGTH_SUBTLE -> 0.28f
            STRENGTH_STRONG -> 0.15f
            else -> 0.20f
        }

        val rawWeight = currentWeights[Character.toLowerCase(rawKey.code)] ?: 0f
        var bestKey: Key = rawKey
        var bestScore = distToHitBoxCenter(rawHb, touchX, touchY) - (rawWeight * maxBiasPx)

        for (i in 0 until count) {
            val candidate = nearestKeys[i]
            if (candidate === rawKey) continue
            if (!Character.isLetter(candidate.code)) continue

            val candHb = candidate.hitBox
            if (squaredEdgeDistanceToHitBox(candHb, touchX, touchY) > maxBiasPxSq) continue

            val candWeight = currentWeights[Character.toLowerCase(candidate.code)] ?: 0f
            if (candWeight <= rawWeight + minDelta) continue

            val score = distToHitBoxCenter(candHb, touchX, touchY) - (candWeight * maxBiasPx)
            if (score < bestScore) {
                bestScore = score
                bestKey = candidate
            }
        }

        return bestKey
    }

    private fun mergeLetterWithArabicBase(
        target: MutableMap<Int, Float>,
        lowerCodePoint: Int,
        weight: Float
    ) {
        mergeWeight(target, lowerCodePoint, weight)
        val baseCp = normalizeArabicVariant(lowerCodePoint)
        if (baseCp != lowerCodePoint) {
            mergeWeight(target, baseCp, weight * ARABIC_BASE_VARIANT_FACTOR)
        }
    }

    private fun mergeWeight(target: MutableMap<Int, Float>, codePoint: Int, weight: Float) {
        val clamped = weight.coerceIn(0f, 1f)
        val existing = target[codePoint]
        if (existing == null || clamped > existing) {
            target[codePoint] = clamped
        }
    }

    private fun normalizeCodePoint(cp: Int, locale: Locale?): Int {
        val lowered = when {
            // Preserve Turkish dotted/dotless I folding rules.
            locale != null && locale.language == "tr" && cp == 'I'.code -> 'ı'.code
            locale != null && locale.language == "tr" && cp == 'İ'.code -> 'i'.code
            else -> Character.toLowerCase(cp)
        }
        return normalizeArabicVariant(lowered)
    }

    private fun normalizeArabicVariant(cp: Int): Int {
        return when (cp) {
            'أ'.code, 'إ'.code, 'آ'.code -> 'ا'.code
            'ة'.code -> 'ه'.code
            'ى'.code -> 'ي'.code
            else -> cp
        }
    }

    private fun findNextCodePointIfPrefixMatches(
        word: String,
        typedWord: String,
        locale: Locale?
    ): Int {
        var wordIdx = 0
        var typedIdx = 0
        val wordLen = word.length
        val typedLen = typedWord.length

        while (typedIdx < typedLen) {
            if (wordIdx >= wordLen) return -1
            val wordCp = word.codePointAt(wordIdx)
            val typedCp = typedWord.codePointAt(typedIdx)
            if (normalizeCodePoint(wordCp, locale) != normalizeCodePoint(typedCp, locale)) {
                return -1
            }
            wordIdx += Character.charCount(wordCp)
            typedIdx += Character.charCount(typedCp)
        }

        return if (wordIdx < wordLen) word.codePointAt(wordIdx) else -1
    }

    // Squared distances avoid sqrt() inside the candidate-comparison loops.
    private fun squaredEdgeDistanceToHitBox(rect: Rect, x: Int, y: Int): Float {
        val dx = when {
            x < rect.left -> (rect.left - x).toFloat()
            x > rect.right -> (x - rect.right).toFloat()
            else -> 0f
        }
        val dy = when {
            y < rect.top -> (rect.top - y).toFloat()
            y > rect.bottom -> (y - rect.bottom).toFloat()
            else -> 0f
        }
        return dx * dx + dy * dy
    }

    private fun squaredDistToHitBoxCenter(rect: Rect, x: Int, y: Int): Float {
        val dx = x - rect.exactCenterX()
        val dy = y - rect.exactCenterY()
        return dx * dx + dy * dy
    }

    private fun distToHitBoxCenter(rect: Rect, x: Int, y: Int): Float {
        return sqrt(squaredDistToHitBoxCenter(rect, x, y))
    }
}
