package org.futo.inputmethod.custom.autocorrect

import android.content.Context
import androidx.datastore.preferences.core.intPreferencesKey
import org.futo.inputmethod.latin.Dictionary
import org.futo.inputmethod.latin.SuggestedWords
import org.futo.inputmethod.latin.SuggestedWords.SuggestedWordInfo
import org.futo.inputmethod.latin.uix.SettingsKey
import org.futo.inputmethod.latin.uix.getSettingBlocking
import java.util.Locale

/**
 * User-selectable autocorrect policy modes for custom suggestion handling.
 *
 * Persisted as an integer ID via [AutocorrectModeSetting] so DataStore stays decoupled
 * from enum declaration order or future renames.
 */
enum class AutocorrectMode(val id: Int) {
    /**
     * Never auto-commit corrections on space or punctuation.
     *
     * Suggestions remain visible as tappable chips, and Arabic words still receive optional
     * orthographic normalization and [ArabicDialectEngine] suggestions without replacing user input.
     */
    SUGGEST_ONLY(0),

    /**
     * Dialect-aware conservative autocorrect (default).
     *
     * - Protects any word learned or reverted via [FastUndoLearner].
     * - Recognizes Arabic script words via [ArabicDialectEngine.isArabicWord] (never treating
     *   Latin words typed on an Arabic layout as Arabic).
     * - Known valid MSA and Gulf/Saudi colloquial words are never auto-corrected; if a distinct
     *   canonical spelling exists (e.g., `مشكله` -> `مشكلة`), it is offered passively right after
     *   the typed word chip.
     * - Unknown Arabic words receive passive [ArabicDialectEngine] suggestion chips; heuristic
     *   dialect guesses are never force-committed, while upstream autocorrect candidates are only
     *   preserved when the typed word is not protected.
     * - Non-Arabic words follow upstream behavior unless protected by [FastUndoLearner].
     */
    DIALECT_SAFE(1),

    /**
     * Upstream FUTO Keyboard autocorrect behavior, with one safeguard: words explicitly protected
     * by [FastUndoLearner] (reverted via Backspace) are never auto-corrected again.
     */
    STANDARD(2);

    companion object {
        /**
         * Resolves a persisted integer [id] to its corresponding [AutocorrectMode].
         *
         * Falls back to [DIALECT_SAFE] if an unrecognized or legacy value is stored.
         */
        @JvmStatic
        fun fromId(id: Int): AutocorrectMode =
            entries.firstOrNull { it.id == id } ?: DIALECT_SAFE
    }
}

/**
 * Persistent global preference key storing the active [AutocorrectMode.id].
 *
 * Defaults to [AutocorrectMode.DIALECT_SAFE] so Arabic dialect typing is safe out of the box.
 */
val AutocorrectModeSetting = SettingsKey(
    key = intPreferencesKey("custom_autocorrect_mode"),
    default = AutocorrectMode.DIALECT_SAFE.id
)

/**
 * Central policy filter applied to [SuggestedWords] before they reach the suggestion strip and
 * spacebar auto-commit logic.
 *
 * All reads on the typing hot path use `@Volatile` cached state and take zero-allocation fast
 * paths whenever the original [SuggestedWords] instance already satisfies the active policy.
 * When changes are required, this policy copies into fresh lists and preserves all upstream
 * metadata (`mTypedWordInfo`, `mTypedWordValid`, `mIsObsoleteSuggestions`, `mInputStyle`,
 * `mSequenceNumber`, and `mHighlightedCandidate`) instead of mutating upstream instances in place.
 */
object AutocorrectPolicy {
    private const val MAX_DIALECT_SUGGESTIONS = 3
    // Strictly below the typed word's MAX_SCORE while staying ahead of heuristic dialect chips
    // if any downstream consumer inspects numeric scores.
    private const val CANONICAL_ORTHOGRAPHY_SCORE = SuggestedWordInfo.MAX_SCORE - 1

    @Volatile
    private var globalMode: AutocorrectMode = AutocorrectMode.DIALECT_SAFE

    @Volatile
    private var appModeOverride: AutocorrectMode? = null

    /**
     * Reloads the global [AutocorrectMode] from DataStore into the volatile in-memory cache.
     *
     * Call during IME initialization and whenever user preferences change so [apply] never blocks
     * on DataStore I/O on each keystroke.
     */
    @JvmStatic
    fun refreshSettings(context: Context) {
        val storedId = context.getSettingBlocking(AutocorrectModeSetting)
        globalMode = AutocorrectMode.fromId(storedId)
    }

    /**
     * Sets or clears a temporary per-app mode override (e.g., from per-app profiles).
     *
     * Pass `null` to inherit the user's global [AutocorrectMode].
     */
    @JvmStatic
    fun setAppModeOverride(mode: AutocorrectMode?) {
        appModeOverride = mode
    }

    /**
     * Returns the mode currently governing [apply], preferring [appModeOverride] over [globalMode].
     */
    @JvmStatic
    fun effectiveMode(): AutocorrectMode = appModeOverride ?: globalMode

    /**
     * Applies the active [AutocorrectMode], [FastUndoLearner] protection, and Arabic dialect
     * safety rules to [suggestions] for the given active [locale].
     *
     * Design note on Arabic auto-correction in [AutocorrectMode.DIALECT_SAFE]:
     * This policy intentionally never promotes heuristic [ArabicDialectEngine.suggestCorrections]
     * entries to `mWillAutoCorrect = true`. Without a full morphological Arabic dictionary, silent
     * auto-commit of heuristic guesses causes frustrating mis-corrections on valid regional words;
     * offering them as tappable passive chips gives users one-tap cleanup without hijacking input.
     *
     * @param suggestions Upstream candidate batch produced by the suggestion engine.
     * @param locale Active keyboard locale; retained in the signature for policy context while
     *   dialect checks intentionally gate on [ArabicDialectEngine.isArabicWord] so English words
     *   typed on an Arabic layout are never misclassified as Arabic.
     * @return The original [suggestions] instance when no change is needed, or a fresh copy with
     *   updated `mWillAutoCorrect` and/or injected Arabic suggestion chips.
     */
    @JvmStatic
    fun apply(suggestions: SuggestedWords, locale: Locale?): SuggestedWords {
        // Fast exit for non-typing suggestion batches where autocorrect policy does not apply.
        if (suggestions.isEmpty() ||
            suggestions.isPunctuationSuggestions() ||
            suggestions.isPrediction() ||
            suggestions.mIsObsoleteSuggestions
        ) {
            return suggestions
        }

        val typedWordInfo = suggestions.mTypedWordInfo
        val typedWord = typedWordInfo?.mWord
        if (typedWord.isNullOrBlank()) {
            return suggestions
        }

        val mode = effectiveMode()
        val isProtected = FastUndoLearner.isProtected(typedWord)
        // Script-check the actual word rather than relying on locale alone so Latin words typed
        // while an Arabic subtype is active (e.g., code, URLs, brand names) stay untouched.
        val isArabicWord = ArabicDialectEngine.isArabicWord(typedWord)
        val prevWordsContext = typedWordInfo.mPrevWordsContext ?: ""

        return when (mode) {
            AutocorrectMode.STANDARD -> {
                // Global safeguard: even in STANDARD mode, never override a word the user
                // explicitly reverted with Backspace or protected via FastUndoLearner.
                if (isProtected && suggestions.mWillAutoCorrect) {
                    rebuild(suggestions, suggestions.mSuggestedWordInfoList, willAutoCorrect = false)
                } else {
                    suggestions
                }
            }

            AutocorrectMode.SUGGEST_ONLY -> {
                val chipsToInject = if (isArabicWord) {
                    collectArabicChips(
                        suggestions = suggestions,
                        typedWord = typedWord,
                        prevWordsContext = prevWordsContext,
                        includeCanonical = true,
                        includeDialectCorrections = true
                    )
                } else {
                    emptyList()
                }

                // Zero-allocation path when autocorrect is already off and no chips are added.
                if (!suggestions.mWillAutoCorrect && chipsToInject.isEmpty()) {
                    return suggestions
                }

                buildWithInjectedChips(
                    original = suggestions,
                    typedWord = typedWord,
                    chipsToInject = chipsToInject,
                    willAutoCorrect = false
                )
            }

            AutocorrectMode.DIALECT_SAFE -> {
                if (!isArabicWord) {
                    // Non-Arabic words retain upstream behavior except for FastUndo protection.
                    return if (isProtected && suggestions.mWillAutoCorrect) {
                        rebuild(suggestions, suggestions.mSuggestedWordInfoList, willAutoCorrect = false)
                    } else {
                        suggestions
                    }
                }

                if (ArabicDialectEngine.isKnownValidWord(typedWord)) {
                    // Valid MSA or Saudi/Gulf colloquial word (e.g., عشان، ليش، ابي):
                    // never clobber it with autocorrect, and only offer a distinct canonical
                    // spelling (e.g., مشكله -> مشكلة) passively right after the typed word chip.
                    val canonicalChip = collectArabicChips(
                        suggestions = suggestions,
                        typedWord = typedWord,
                        prevWordsContext = prevWordsContext,
                        includeCanonical = true,
                        includeDialectCorrections = false
                    )

                    if (!suggestions.mWillAutoCorrect && canonicalChip.isEmpty()) {
                        return suggestions
                    }

                    buildWithInjectedChips(
                        original = suggestions,
                        typedWord = typedWord,
                        chipsToInject = canonicalChip,
                        willAutoCorrect = false
                    )
                } else {
                    // Unknown Arabic word: keep upstream autocorrect only if the word is not
                    // protected and upstream itself marked a strong candidate. Heuristic dialect
                    // corrections are always passive chips (never forced to auto-commit).
                    val effectiveWillAutoCorrect = suggestions.mWillAutoCorrect && !isProtected
                    val dialectChips = collectArabicChips(
                        suggestions = suggestions,
                        typedWord = typedWord,
                        prevWordsContext = prevWordsContext,
                        includeCanonical = false,
                        includeDialectCorrections = true
                    )

                    if (effectiveWillAutoCorrect == suggestions.mWillAutoCorrect && dialectChips.isEmpty()) {
                        return suggestions
                    }

                    buildWithInjectedChips(
                        original = suggestions,
                        typedWord = typedWord,
                        chipsToInject = dialectChips,
                        willAutoCorrect = effectiveWillAutoCorrect
                    )
                }
            }
        }
    }

    /**
     * Builds deduplicated passive [SuggestedWordInfo] chips for an Arabic [typedWord].
     *
     * Uses exact-string deduplication against existing entries and [typedWord] itself so chips
     * never duplicate the user's input or an upstream suggestion.
     */
    private fun collectArabicChips(
        suggestions: SuggestedWords,
        typedWord: String,
        prevWordsContext: String,
        includeCanonical: Boolean,
        includeDialectCorrections: Boolean
    ): List<SuggestedWordInfo> {
        val existingWords = HashSet<String>(suggestions.mSuggestedWordInfoList.size + 4)
        existingWords.add(typedWord)
        for (info in suggestions.mSuggestedWordInfoList) {
            existingWords.add(info.mWord)
        }

        val injected = ArrayList<SuggestedWordInfo>(MAX_DIALECT_SUGGESTIONS + 1)

        if (includeCanonical) {
            val canonical = ArabicDialectEngine.canonicalOrthographyFor(typedWord)
            if (!canonical.isNullOrBlank() && existingWords.add(canonical)) {
                injected.add(
                    createPassiveChip(
                        word = canonical,
                        prevWordsContext = prevWordsContext,
                        score = CANONICAL_ORTHOGRAPHY_SCORE
                    )
                )
            }
        }

        if (includeDialectCorrections) {
            val dialectSuggestions = ArabicDialectEngine.suggestCorrections(
                rawWord = typedWord,
                maxResults = MAX_DIALECT_SUGGESTIONS
            )
            for (candidate in dialectSuggestions) {
                val word = candidate.word
                if (word.isNotBlank() && existingWords.add(word)) {
                    injected.add(
                        createPassiveChip(
                            word = word,
                            prevWordsContext = prevWordsContext,
                            score = candidate.score
                        )
                    )
                }
            }
        }

        return injected
    }

    /**
     * Creates a passive suggestion chip using [SuggestedWordInfo.KIND_CORRECTION] without
     * `KIND_FLAG_APPROPRIATE_FOR_AUTO_CORRECTION` and with [Dictionary.DICTIONARY_HARDCODED]
     * so it is neither misclassified as user-typed nor treated as an auto-commit target.
     */
    private fun createPassiveChip(
        word: String,
        prevWordsContext: String,
        score: Int
    ): SuggestedWordInfo = SuggestedWordInfo(
        word,
        prevWordsContext,
        score,
        SuggestedWordInfo.KIND_CORRECTION,
        Dictionary.DICTIONARY_HARDCODED,
        SuggestedWordInfo.NOT_AN_INDEX,
        SuggestedWordInfo.NOT_A_CONFIDENCE
    )

    /**
     * Copies [original]'s suggestion list into a fresh [ArrayList], inserts [chipsToInject] at a
     * safe slot, respects [SuggestedWords.MAX_SUGGESTIONS], and rebuilds with full metadata.
     */
    private fun buildWithInjectedChips(
        original: SuggestedWords,
        typedWord: String,
        chipsToInject: List<SuggestedWordInfo>,
        willAutoCorrect: Boolean
    ): SuggestedWords {
        val originalList = original.mSuggestedWordInfoList
        val updatedList = ArrayList<SuggestedWordInfo>(originalList.size + chipsToInject.size)
        updatedList.addAll(originalList)

        if (chipsToInject.isEmpty()) {
            return rebuild(
                original = original,
                suggestedWordInfoList = updatedList,
                willAutoCorrect = willAutoCorrect,
                highlightedCandidate = original.mHighlightedCandidate
            )
        }

        // Preserve the typed word chip at INDEX_OF_TYPED_WORD (0) so getWordCountToShow() and the
        // suggestion strip continue treating slot 0 as the raw typed word.
        val hasTypedWordAtStart = updatedList.isNotEmpty() && (
            updatedList[SuggestedWords.INDEX_OF_TYPED_WORD].isKindOf(SuggestedWordInfo.KIND_TYPED) ||
                updatedList[SuggestedWords.INDEX_OF_TYPED_WORD].mWord == typedWord
            )
        val afterTypedIndex = if (hasTypedWordAtStart) {
            SuggestedWords.INDEX_OF_AUTO_CORRECTION
        } else {
            SuggestedWords.INDEX_OF_TYPED_WORD
        }

        // If upstream autocorrect remains active, never insert passive dialect chips into slot 1
        // (INDEX_OF_AUTO_CORRECTION), because getAutoCorrectCandidate() reads slot 1 directly.
        val insertIndex = if (willAutoCorrect && updatedList.size > SuggestedWords.INDEX_OF_AUTO_CORRECTION) {
            maxOf(afterTypedIndex, SuggestedWords.INDEX_OF_AUTO_CORRECTION + 1)
        } else {
            afterTypedIndex
        }.coerceAtMost(updatedList.size)

        val remainingCapacity = (SuggestedWords.MAX_SUGGESTIONS - updatedList.size).coerceAtLeast(0)
        val toInsert = if (chipsToInject.size > remainingCapacity) {
            chipsToInject.subList(0, remainingCapacity)
        } else {
            chipsToInject
        }

        if (toInsert.isNotEmpty()) {
            updatedList.addAll(insertIndex, toInsert)
        }

        // Shift mHighlightedCandidate only when items were inserted at or before it so the strip
        // stays scrolled to the same upstream candidate.
        val shiftedHighlight = original.mHighlightedCandidate?.let { idx ->
            if (toInsert.isNotEmpty() && idx >= insertIndex) {
                (idx + toInsert.size).coerceAtMost(updatedList.lastIndex)
            } else {
                idx
            }
        }

        return rebuild(
            original = original,
            suggestedWordInfoList = updatedList,
            willAutoCorrect = willAutoCorrect,
            highlightedCandidate = shiftedHighlight
        )
    }

    /**
     * Reconstructs [SuggestedWords] using the full 9-argument constructor so every upstream flag,
     * raw suggestion list, sequence number, input style, and highlight index is preserved without
     * mutating [original]'s backing collections.
     */
    private fun rebuild(
        original: SuggestedWords,
        suggestedWordInfoList: ArrayList<SuggestedWordInfo>,
        willAutoCorrect: Boolean,
        highlightedCandidate: Int? = original.mHighlightedCandidate
    ): SuggestedWords {
        val copiedList = if (suggestedWordInfoList === original.mSuggestedWordInfoList) {
            ArrayList(original.mSuggestedWordInfoList)
        } else {
            suggestedWordInfoList
        }
        val copiedRaw = original.mRawSuggestions?.let { ArrayList(it) }

        return SuggestedWords(
            copiedList,
            copiedRaw,
            original.mTypedWordInfo,
            original.mTypedWordValid,
            willAutoCorrect,
            original.mIsObsoleteSuggestions,
            original.mInputStyle,
            original.mSequenceNumber,
            highlightedCandidate
        )
    }
}
