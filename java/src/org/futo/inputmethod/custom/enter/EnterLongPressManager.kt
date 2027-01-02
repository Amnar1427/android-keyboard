package org.futo.inputmethod.custom.enter

import android.content.Context
import androidx.datastore.preferences.core.stringPreferencesKey
import org.futo.inputmethod.latin.uix.SettingsKey
import org.futo.inputmethod.latin.uix.actions.AllActionsMap
import org.futo.inputmethod.latin.uix.getSettingBlocking

/** Exact upstream default shortcut list shown when long-pressing the Enter key. */
const val DEFAULT_ENTER_LONG_PRESS_ACTIONS =
    "switch_language,text_edit,clipboard_history,emoji,undo,redo"

/** Maximum number of user-configured shortcuts shown in the Enter long-press popup. */
const val MAX_ENTER_LONG_PRESS_ACTIONS = 8

/**
 * DataStore key storing the ordered comma-separated action IDs for the Enter key
 * long-press popup. An empty string means zero custom shortcuts.
 */
val EnterLongPressActionsSetting = SettingsKey(
    key = stringPreferencesKey("custom_enter_long_press_actions"),
    default = DEFAULT_ENTER_LONG_PRESS_ACTIONS
)

/**
 * Manages the user-customizable shortcut popup displayed when long-pressing Enter.
 *
 * Contextual editor shortcuts (Shift+Enter on multiline IME action fields, or
 * Previous/Next on form navigation fields) are still appended automatically when
 * required by the target text field so core navigation is never lost.
 */
object EnterLongPressManager {
    /**
     * Curated catalog of safe, user-facing action IDs verified to exist in [AllActionsMap]
     * with registered `!icon/action_<id>` and `!code/action_<id>` entries.
     */
    val AvailableActionIds: List<String> = listOf(
        "emoji",
        "clipboard_history",
        "text_edit",
        "switch_language",
        "undo",
        "redo",
        "cursor_touchpad",
        "incognito",
        "voice_input",
        "paste",
        "copy",
        "cut",
        "select_all",
        "settings",
        "themes",
        "keyboard_modes"
    ).filter { AllActionsMap.containsKey(it) }

    private val AvailableActionSet: Set<String> = AvailableActionIds.toSet()

    @Volatile
    private var cachedActionIds: List<String> = parseActionIds(DEFAULT_ENTER_LONG_PRESS_ACTIONS)

    /**
     * Parses a comma-separated list of action IDs, removing duplicates and unknown IDs
     * and capping the result at [MAX_ENTER_LONG_PRESS_ACTIONS].
     *
     * An empty or blank string is intentionally valid and represents zero custom shortcuts.
     */
    fun parseActionIds(csv: String): List<String> {
        if (csv.isBlank()) return emptyList()
        val result = LinkedHashSet<String>()
        for (raw in csv.split(",")) {
            val id = raw.trim()
            if (id in AvailableActionSet) {
                result.add(id)
                if (result.size >= MAX_ENTER_LONG_PRESS_ACTIONS) break
            }
        }
        return result.toList()
    }

    /** Serializes an ordered list of action IDs back to comma-separated form. */
    fun serializeActionIds(ids: List<String>): String =
        ids.filter { it in AvailableActionSet }
            .distinct()
            .take(MAX_ENTER_LONG_PRESS_ACTIONS)
            .joinToString(",")

    /** Returns the currently cached ordered list of custom Enter shortcut IDs. */
    @JvmStatic
    fun getCachedActionIds(): List<String> = cachedActionIds

    /** Reloads [EnterLongPressActionsSetting] synchronously from DataStore into memory. */
    @JvmStatic
    fun refreshSettings(context: Context) {
        val raw = try {
            context.getSettingBlocking(EnterLongPressActionsSetting)
        } catch (_: Throwable) {
            DEFAULT_ENTER_LONG_PRESS_ACTIONS
        }
        cachedActionIds = parseActionIds(raw)
    }

    /**
     * Builds the `MoreKeySpec` string for the Enter key popup using the user's configured
     * actions plus any required contextual keys (Shift+Enter or Previous/Next).
     *
     * Returns an empty string when no shortcuts should be shown at all.
     */
    @JvmStatic
    fun buildMoreKeysSpec(
        includeShiftEnter: Boolean,
        includeNavigation: Boolean
    ): String {
        val tokens = ArrayList<String>(MAX_ENTER_LONG_PRESS_ACTIONS + 2)
        for (id in cachedActionIds) {
            tokens.add("!icon/action_$id|!code/action_$id")
        }

        if (includeShiftEnter) {
            tokens.add("!icon/enter_key|!code/key_shift_enter")
        } else if (includeNavigation) {
            tokens.add("!icon/previous_key|!code/key_action_previous")
            tokens.add("!icon/next_key|!code/key_action_next")
        }

        if (tokens.isEmpty()) return ""

        val cols = tokens.size.coerceIn(1, 4)
        return "!fixedColumnOrder!$cols,!needsDividers!,!hasLabels!," + tokens.joinToString(",")
    }
}
