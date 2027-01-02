package org.futo.inputmethod.custom.autocorrect

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.futo.inputmethod.latin.uix.SettingsKey
import org.futo.inputmethod.latin.uix.actions.IncognitoModeState
import org.futo.inputmethod.latin.uix.getSettingBlocking
import org.futo.inputmethod.latin.uix.setSetting
import java.util.Locale

/**
 * Enables or disables fast local learning from autocorrect undos and repeated
 * user-typed commits.
 */
val FastUndoLearnEnabledSetting = SettingsKey(
    key = booleanPreferencesKey("custom_fast_undo_learn_enabled"),
    default = true
)

/**
 * Stores normalized learned/protected words as a JSON array of strings in
 * oldest-to-most-recently-used order (capped by [FastUndoLearner]).
 */
val FastLearnedWordsJsonSetting = SettingsKey(
    key = stringPreferencesKey("custom_fast_learned_words_json"),
    default = "[]"
)

/**
 * Tracks words the user explicitly wants left untouched by autocorrect, either
 * immediately after undoing an auto-correction or after typing the same word
 * repeatedly in the current session.
 *
 * All lookups on the typing hot path go through the immutable-by-convention
 * [protectedWords] snapshot for lock-free O(1) reads. State mutations are
 * serialized with [stateLock], and DataStore writes are serialized separately
 * on [persistScope] via [persistMutex] to avoid blocking input threads.
 *
 * Strict privacy guard: whenever [IncognitoModeState.isIncognitoEnabled] is
 * true or [FastUndoLearnEnabledSetting] is false, no words are recorded,
 * promoted, or persisted.
 */
object FastUndoLearner {
    private const val MAX_LEARNED_WORDS = 500
    private const val MAX_SESSION_ENTRIES = 512
    private const val SESSION_PROMOTION_THRESHOLD = 2
    private const val MIN_WORD_LENGTH = 2
    private const val MAX_WORD_LENGTH = 48

    private val json = Json { ignoreUnknownKeys = true }
    private val stateLock = Any()
    private val persistMutex = Mutex()
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var enabled: Boolean = true

    /**
     * Normalized protected word keys published as a fresh immutable snapshot
     * after every change so [isProtected] never needs to acquire [stateLock].
     */
    @Volatile
    private var protectedWords: Set<String> = emptySet()

    // Insertion-ordered set acting as an LRU cache (head = oldest, tail = MRU).
    // Guarded by stateLock.
    private val learnedLru = LinkedHashSet<String>()
    private var lastLruKey: String? = null

    // Access-ordered in-memory frequency tracker for non-auto-replaced commits.
    // Never persisted directly and cleared on clearLearnedWords. Guarded by stateLock.
    private val sessionCounts = LinkedHashMap<String, Int>(64, 0.75f, true)

    /**
     * Captures the application context and loads persisted learner settings.
     * Safe to call multiple times across IME lifecycle callbacks.
     */
    @JvmStatic
    fun init(context: Context) {
        val resolved = context.applicationContext ?: context
        appContext = resolved
        refreshSettings(resolved)
    }

    /**
     * Reloads [FastUndoLearnEnabledSetting] and [FastLearnedWordsJsonSetting]
     * from DataStore and rebuilds the in-memory LRU and [protectedWords] snapshot.
     */
    @JvmStatic
    fun refreshSettings(context: Context) {
        val resolved = context.applicationContext ?: context
        appContext = resolved

        val nextEnabled = resolved.getSettingBlocking(FastUndoLearnEnabledSetting)
        val rawWords = resolved.getSettingBlocking(FastLearnedWordsJsonSetting)
        val decoded = parseWords(rawWords)

        enabled = nextEnabled

        // Re-normalize on load so persisted entries always match the exact key
        // format used by runtime lookups (e.g., if normalization rules evolve),
        // and enforce the LRU cap even if stored JSON exceeds MAX_LEARNED_WORDS.
        synchronized(stateLock) {
            learnedLru.clear()
            lastLruKey = null
            for (word in decoded) {
                val key = validateAndNormalize(word) ?: continue
                moveOrAddToLruLocked(key)
            }
            evictExcessLruLocked()
            publishSnapshotLocked()
        }
    }

    /**
     * Returns true if [word] (after normalization) is currently protected from
     * autocorrection. Uses a lock-free O(1) lookup against [protectedWords].
     */
    @JvmStatic
    fun isProtected(word: CharSequence?): Boolean {
        if (word.isNullOrBlank()) return false
        val current = protectedWords
        if (current.isEmpty()) return false
        val key = normalizeKey(word)
        return key.isNotEmpty() && current.contains(key)
    }

    /**
     * Records an explicit undo of an autocorrection, immediately protecting
     * [originalTyped] on the first undo and persisting asynchronously.
     *
     * No-ops when incognito mode is active, learning is disabled, either input
     * is null/blank, both normalize to the same key, or [originalTyped] fails
     * length/letter validation.
     */
    @JvmStatic
    fun recordUndoCorrection(
        context: Context,
        originalTyped: CharSequence?,
        autoCorrectedTo: CharSequence?
    ) {
        // Privacy & opt-out gate before doing any normalization or state work.
        if (!canLearnNow()) return
        if (autoCorrectedTo.isNullOrBlank()) return

        val originalKey = validateAndNormalize(originalTyped) ?: return
        val correctedKey = normalizeKey(autoCorrectedTo)
        if (correctedKey.isEmpty() || originalKey == correctedKey) return

        val changedOrderOrAdded: Boolean
        synchronized(stateLock) {
            // Re-check under lock in case settings or incognito flipped concurrently.
            if (!canLearnNow()) return
            sessionCounts.remove(originalKey)
            changedOrderOrAdded = moveOrAddToLruLocked(originalKey)
            evictExcessLruLocked()
            publishSnapshotLocked()
        }

        if (changedOrderOrAdded) {
            schedulePersist(context)
        }
    }

    /**
     * Tracks a non-auto-replaced word committed by the user during the current
     * session. Once the same normalized word is committed at least
     * [SESSION_PROMOTION_THRESHOLD] times, it is promoted into [protectedWords]
     * and persisted asynchronously.
     *
     * No-ops when incognito mode is active, learning is disabled, or [typedWord]
     * fails length/letter validation.
     */
    @JvmStatic
    fun recordCommittedTypedWord(context: Context, typedWord: CharSequence?) {
        // Privacy & opt-out gate: never track typed frequencies in incognito mode.
        if (!canLearnNow()) return

        val key = validateAndNormalize(typedWord) ?: return
        var promoted = false

        synchronized(stateLock) {
            if (!canLearnNow()) return

            if (learnedLru.contains(key)) {
                // Keep frequently typed protected words warm in memory without
                // triggering disk I/O on every commit.
                moveOrAddToLruLocked(key)
                return
            }

            val nextCount = (sessionCounts[key] ?: 0) + 1
            if (nextCount >= SESSION_PROMOTION_THRESHOLD) {
                sessionCounts.remove(key)
                moveOrAddToLruLocked(key)
                evictExcessLruLocked()
                publishSnapshotLocked()
                promoted = true
            } else {
                sessionCounts[key] = nextCount
                evictExcessSessionEntriesLocked()
            }
        }

        if (promoted) {
            schedulePersist(context)
        }
    }

    /**
     * Returns the number of currently protected learned words in memory.
     */
    @JvmStatic
    fun getLearnedWordCount(): Int = protectedWords.size

    /**
     * Safely counts the persisted words directly from [rawJson] so Settings UI shows the
     * accurate count even before [LatinIME.onCreate] initializes the in-memory cache.
     */
    @JvmStatic
    fun countPersistedWords(rawJson: String?): Int {
        if (rawJson.isNullOrBlank()) return 0
        return parseWords(rawJson).size
    }

    /**
     * Clears all learned words from memory, resets session frequency tracking,
     * and persists `"[]"` to DataStore. Always allowed regardless of incognito
     * or enabled state so users can erase stored data at any time.
     */
    suspend fun clearLearnedWords(context: Context) {
        val targetContext = context.applicationContext ?: appContext ?: context
        // Hold persistMutex across the clear so an older queued write cannot
        // finish afterward and resurrect deleted words.
        persistMutex.withLock {
            synchronized(stateLock) {
                learnedLru.clear()
                lastLruKey = null
                sessionCounts.clear()
                protectedWords = emptySet()
            }
            targetContext.setSetting(FastLearnedWordsJsonSetting, "[]")
        }
    }

    private fun canLearnNow(): Boolean {
        return enabled && !IncognitoModeState.isIncognitoEnabled
    }

    private fun normalizeKey(word: CharSequence): String {
        val trimmed = word.toString().trim()
        if (trimmed.isEmpty()) return ""
        // Keep normalization consistent across Arabic and non-Arabic paths so
        // diacritics/variant Alef/Ta Marbuta/case differences map to one key.
        return if (ArabicDialectEngine.isArabicWord(trimmed)) {
            ArabicDialectEngine.normalizeArabic(trimmed).trim()
        } else {
            trimmed.lowercase(Locale.ROOT)
        }
    }

    private fun validateAndNormalize(word: CharSequence?): String? {
        if (word.isNullOrBlank()) return null
        val trimmed = word.toString().trim()
        if (trimmed.length !in MIN_WORD_LENGTH..MAX_WORD_LENGTH) return null
        // Reject pure digits, punctuation, or symbols that carry no letters.
        if (trimmed.none { it.isLetter() }) return null

        val normalized = normalizeKey(trimmed)
        if (normalized.length !in MIN_WORD_LENGTH..MAX_WORD_LENGTH) return null
        if (normalized.none { it.isLetter() }) return null
        return normalized
    }

    private fun moveOrAddToLruLocked(key: String): Boolean {
        val existed = learnedLru.contains(key)
        if (existed) {
            if (lastLruKey == key) return false
            // Removing and re-adding moves the entry to the tail (MRU) in LinkedHashSet.
            learnedLru.remove(key)
        }
        learnedLru.add(key)
        lastLruKey = key
        return true
    }

    private fun evictExcessLruLocked() {
        // Bound persisted vocabulary size so JSON serialization and DataStore
        // reads stay fast and predictable.
        val iterator = learnedLru.iterator()
        while (learnedLru.size > MAX_LEARNED_WORDS && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
        if (learnedLru.isEmpty()) {
            lastLruKey = null
        }
    }

    private fun evictExcessSessionEntriesLocked() {
        // Bound transient memory usage during long typing sessions.
        val iterator = sessionCounts.entries.iterator()
        while (sessionCounts.size > MAX_SESSION_ENTRIES && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }

    private fun publishSnapshotLocked() {
        // Copy into a brand-new HashSet so concurrent lock-free readers on the
        // typing thread never observe in-place mutation.
        protectedWords = if (learnedLru.isEmpty()) emptySet() else HashSet(learnedLru)
    }

    private fun schedulePersist(context: Context) {
        val targetContext = context.applicationContext ?: appContext ?: context
        appContext = targetContext
        persistScope.launch {
            persistMutex.withLock {
                // Re-check privacy gates right before disk I/O in case incognito
                // or opt-out was toggled after this coroutine was scheduled.
                if (!canLearnNow()) return@withLock
                val snapshot = synchronized(stateLock) { learnedLru.toList() }
                targetContext.setSetting(FastLearnedWordsJsonSetting, encodeWords(snapshot))
            }
        }
    }

    private fun parseWords(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<String>>(raw) }
            .getOrDefault(emptyList())
    }

    private fun encodeWords(words: List<String>): String {
        return runCatching { json.encodeToString(words) }
            .getOrDefault("[]")
    }
}
