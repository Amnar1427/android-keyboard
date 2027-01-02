package org.futo.inputmethod.custom.motion

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import org.futo.inputmethod.keyboard.Key
import org.futo.inputmethod.latin.uix.SettingsKey
import org.futo.inputmethod.latin.uix.getSettingBlocking

/** Enables press/release scale and corner-radius morphing animations on keys. */
val KeyMorphingEnabledSetting = SettingsKey(booleanPreferencesKey("custom_key_morphing_enabled"), false)

/**
 * Tracks per-key press/release morph progress for smooth scale and corner-radius transitions.
 *
 * Uses caller-supplied monotonic timestamps (`nowNanos`) and an unsynchronized [HashMap], so
 * instances must only be accessed from the UI/drawing thread.
 */
class KeyMorphAnimator {
    private class MorphState(
        var startProgress: Float,
        var targetProgress: Float,
        var startTimeNanos: Long,
        var durationNanos: Long
    )

    private val activeStates = HashMap<Key, MorphState>()

    companion object {
        private const val PRESS_DURATION_NANOS = 50_000_000L // 50ms crisp ease-out cubic
        private const val RELEASE_DURATION_NANOS = 135_000_000L // 135ms smooth ease-out settle

        @Volatile
        private var cachedEnabled: Boolean = false

        /** Returns the last refreshed morph-enabled state without blocking the UI thread. */
        @JvmStatic
        fun isEnabled(): Boolean = cachedEnabled

        /** Reloads [KeyMorphingEnabledSetting] into [cachedEnabled] for instant toggle updates. */
        @JvmStatic
        fun refreshSettings(context: Context) {
            cachedEnabled = try {
                context.getSettingBlocking(KeyMorphingEnabledSetting)
            } catch (_: Throwable) {
                false
            }
        }

        /**
         * Reads [KeyMorphingEnabledSetting] synchronously and updates [cachedEnabled],
         * defaulting to `false` if DataStore cannot be queried.
         */
        @JvmStatic
        fun isEnabledBlocking(context: Context): Boolean {
            val value = try {
                context.getSettingBlocking(KeyMorphingEnabledSetting)
            } catch (_: Throwable) {
                false
            }
            cachedEnabled = value
            return value
        }
    }

    /**
     * Starts or retargets [key] toward the pressed state (`1.0f`).
     * Re-taps resume from the currently evaluated progress so the animation never snaps.
     */
    fun onKeyPressed(key: Key, nowNanos: Long) {
        val current = activeStates[key]
        if (current != null) {
            val startProgress = evaluateProgress(current, nowNanos)
            current.startProgress = startProgress
            current.targetProgress = 1.0f
            current.startTimeNanos = nowNanos
            current.durationNanos = PRESS_DURATION_NANOS
        } else {
            activeStates[key] = MorphState(
                startProgress = 0f,
                targetProgress = 1.0f,
                startTimeNanos = nowNanos,
                durationNanos = PRESS_DURATION_NANOS
            )
        }
    }

    /**
     * Retargets an active [key] toward the released state (`0.0f`), preserving its current
     * interpolated progress if the press has not yet settled.
     */
    fun onKeyReleased(key: Key, nowNanos: Long) {
        val current = activeStates[key] ?: return
        val startProgress = evaluateProgress(current, nowNanos)
        current.startProgress = startProgress
        current.targetProgress = 0.0f
        current.startTimeNanos = nowNanos
        current.durationNanos = RELEASE_DURATION_NANOS
    }

    /**
     * Returns the eased morph progress in `[0, 1]` for [key] at [nowNanos].
     * Lazily evicts completed release entries to keep [activeStates] bounded.
     */
    fun getProgress(key: Key, nowNanos: Long): Float {
        val state = activeStates[key] ?: return 0f
        val elapsed = nowNanos - state.startTimeNanos
        if (state.targetProgress == 0f && elapsed >= state.durationNanos) {
            activeStates.remove(key)
            return 0f
        }
        return evaluateProgress(state, nowNanos)
    }

    /** Maps morph [progress] (`0`..`1`) to a key scale factor (down to `0.945f` at full press). */
    fun getScale(progress: Float): Float =
        1.0f - (0.055f * progress.coerceIn(0f, 1f))

    /** Maps morph [progress] (`0`..`1`) to a corner-radius multiplier (down to `0.68f` at full press). */
    fun getCornerRadiusMultiplier(progress: Float): Float =
        1.0f - (0.32f * progress.coerceIn(0f, 1f))

    /**
     * Prunes finished zero-target entries and reports whether any key is still actively
     * interpolating. Held keys that have reached target 1.0f remain stored for visual state
     * without triggering continuous invalidation until released.
     */
    fun hasActiveAnimations(nowNanos: Long): Boolean {
        var hasAnimating = false
        val iterator = activeStates.entries.iterator()
        while (iterator.hasNext()) {
            val state = iterator.next().value
            val elapsed = nowNanos - state.startTimeNanos
            if (elapsed >= state.durationNanos) {
                if (state.targetProgress == 0f) {
                    iterator.remove()
                }
            } else {
                hasAnimating = true
            }
        }
        return hasAnimating
    }

    /**
     * Replaces the contents of [out] with all currently tracked keys (animating or held).
     * Writes into a caller-owned collection to avoid per-frame allocations during redraws.
     */
    fun collectAnimatingKeys(out: MutableCollection<Key>) {
        out.clear()
        out.addAll(activeStates.keys)
    }

    /** Drops all tracked key states, e.g. on keyboard switch or detach. */
    fun clear() {
        activeStates.clear()
    }

    private fun evaluateProgress(state: MorphState, nowNanos: Long): Float {
        if (state.durationNanos <= 0L) return state.targetProgress.coerceIn(0f, 1f)
        val rawT = ((nowNanos - state.startTimeNanos).toFloat() / state.durationNanos.toFloat())
            .coerceIn(0f, 1f)
        // Ease-out cubic: fast initial travel that decelerates smoothly into the target.
        val inv = 1f - rawT
        val eased = 1f - inv * inv * inv
        return (state.startProgress + (state.targetProgress - state.startProgress) * eased)
            .coerceIn(0f, 1f)
    }
}
