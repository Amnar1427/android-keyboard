package org.futo.inputmethod.v2keyboard

import android.content.ClipboardManager
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.futo.inputmethod.keyboard.Key
import org.futo.inputmethod.keyboard.KeyConsts
import org.futo.inputmethod.keyboard.internal.MoreKeySpec
import org.futo.inputmethod.latin.settings.Settings
import org.futo.inputmethod.latin.uix.DataStoreHelper
import org.futo.inputmethod.latin.uix.EmojiTracker
import org.futo.inputmethod.latin.uix.actions.IncognitoModeState
import org.futo.inputmethod.latin.uix.actions.SwitchLanguageAction
import org.futo.inputmethod.latin.uix.actions.clipboard.ClipboardHistoryManager
import org.futo.inputmethod.latin.uix.actions.keyCode
import org.futo.inputmethod.latin.uix.lastUsedEmoji
import java.util.Locale

object SpacebarPopupHelper {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val FallbackEmojis = listOf(
        "😂", "❤️", "👍", "😭", "🔥",
        "🙏", "😍", "😊", "🤣", "✨",
        "👏", "🤔", "😎", "🎉", "💯",
        "😅", "👌", "🫡", "🤝", "💔"
    )

    private val QuickActionSpecs = listOf(
        "!icon/action_cursor_touchpad|!code/action_cursor_touchpad",
        "!icon/action_incognito|!code/action_incognito",
        "!icon/action_clipboard_history|!code/action_clipboard_history",
        "!icon/action_emoji|!code/action_emoji",
        "!icon/action_voice_input|!code/action_voice_input",
        "!icon/action_undo|!code/action_undo",
        "!icon/action_select_all|!code/action_select_all",
        "!icon/action_paste|!code/action_paste",
    )

    private fun isSpacebarPopupMode(mode: Int): Boolean =
        mode == Settings.SPACEBAR_MODE_RECENT_EMOJIS ||
            mode == Settings.SPACEBAR_MODE_RECENT_CLIPBOARD ||
            mode == Settings.SPACEBAR_MODE_QUICK_ACTIONS

    @JvmStatic
    fun isSpacebarPopupKey(code: Int): Boolean {
        if (code != org.futo.inputmethod.latin.common.Constants.CODE_SPACE) return false
        val current = Settings.getInstance().current ?: return false
        return isSpacebarPopupMode(current.mSpacebarHoldMode)
    }

    @JvmStatic
    fun isSpacebarStandardTimeoutMode(code: Int): Boolean {
        if (code != org.futo.inputmethod.latin.common.Constants.CODE_SPACE) return false
        val current = Settings.getInstance().current ?: return false
        return isSpacebarPopupMode(current.mSpacebarHoldMode) ||
            current.mSpacebarHoldMode == Settings.SPACEBAR_MODE_SWITCH_NEXT_LANGUAGE
    }

    @JvmStatic
    fun getSwitchLanguageActionCode(): Int = SwitchLanguageAction.keyCode

    @JvmStatic
    fun isSpacebarRecentEmojiMode(): Boolean {
        return Settings.getInstance().current?.mSpacebarHoldMode == Settings.SPACEBAR_MODE_RECENT_EMOJIS
    }

    private fun escapeMoreKeySpecText(text: String): String {
        return text
            .replace("\\", "\\\\")
            .replace("|", "\\|")
            .replace(",", "\\,")
    }

    private fun escapeLabelForSpec(text: String): String {
        val escaped = escapeMoreKeySpecText(text)
        return if (escaped.startsWith("!")) "\\$escaped" else escaped
    }

    private fun escapeOutputForSpec(text: String): String {
        val escaped = escapeMoreKeySpecText(text)
        return if (
            escaped.startsWith("!") ||
            escaped.startsWith("0x") ||
            escaped.startsWith("0X")
        ) {
            "\\$escaped"
        } else {
            escaped
        }
    }

    private fun buildPreviewLabel(text: String, maxChars: Int = 11): String {
        val singleLine = text.replace(Regex("[\\r\\n\\t]+"), " ").trim()
        return if (singleLine.length > maxChars) {
            singleLine.take(maxChars - 1).trimEnd() + "…"
        } else {
            singleLine
        }
    }

    @JvmStatic
    fun buildSpacebarPopupParentKey(context: Context, originalKey: Key): Key {
        val settings = Settings.getInstance().current
        val mode = settings?.mSpacebarHoldMode ?: Settings.SPACEBAR_MODE_RECENT_EMOJIS
        val itemCount = settings?.mSpacebarPopupItemCount ?: 10

        return when (mode) {
            Settings.SPACEBAR_MODE_RECENT_CLIPBOARD ->
                buildRecentClipboardPopup(context, originalKey, itemCount)
            Settings.SPACEBAR_MODE_QUICK_ACTIONS ->
                buildQuickActionsPopup(originalKey)
            else ->
                buildRecentEmojiPopup(originalKey, itemCount)
        }
    }

    private fun buildRecentEmojiPopup(originalKey: Key, rawCount: Int): Key {
        val count = rawCount.coerceIn(3, 20)
        val recent = runCatching {
            DataStoreHelper.getSetting(lastUsedEmoji, "")
                .split("<|>")
                .filter { it.isNotBlank() }
                .distinct()
        }.getOrDefault(emptyList())

        val emojis = (recent + FallbackEmojis)
            .distinct()
            .take(count)

        val specs = mutableListOf<MoreKeySpec>()
        for (emoji in emojis) {
            runCatching {
                val escaped = escapeLabelForSpec(emoji)
                specs.add(MoreKeySpec(escaped, false, Locale.ROOT))
            }
        }
        // Full emoji panel shortcut as the last tile
        runCatching {
            specs.add(MoreKeySpec("!icon/action_emoji|!code/action_emoji", false, Locale.ROOT))
        }

        val total = specs.size.coerceAtLeast(1)
        val cols = when {
            total <= 6 -> total
            total <= 18 -> 6
            else -> 7
        }
        val columnAndFlags = (cols and KeyConsts.MORE_KEYS_COLUMN_NUMBER_MASK) or
            KeyConsts.MORE_KEYS_FLAGS_FIXED_COLUMN or
            KeyConsts.MORE_KEYS_FLAGS_FIXED_ORDER

        return originalKey.copy(
            moreKeys = specs,
            moreKeysColumnAndFlags = columnAndFlags,
            isFastLongPress = true
        )
    }

    private fun buildRecentClipboardPopup(context: Context, originalKey: Key, rawCount: Int): Key {
        val count = rawCount.coerceIn(3, 8)
        val fromHistory = ClipboardHistoryManager.latestTextSnippets
        val snippets = if (fromHistory.isNotEmpty()) {
            fromHistory.take(count)
        } else {
            runCatching {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = cm.primaryClip
                val text = clip?.getItemAt(0)?.coerceToText(context)?.toString()?.takeIf { it.isNotBlank() }
                if (text != null) listOf(text) else emptyList()
            }.getOrDefault(emptyList())
        }

        val specs = mutableListOf<MoreKeySpec>()
        for (raw in snippets) {
            val trimmed = raw.take(2000)
            if (trimmed.isBlank()) continue
            runCatching {
                val label = escapeLabelForSpec(buildPreviewLabel(trimmed))
                val output = escapeOutputForSpec(trimmed)
                specs.add(MoreKeySpec("$label|$output", false, Locale.ROOT))
            }
        }
        // Full clipboard manager shortcut as the last tile
        runCatching {
            specs.add(MoreKeySpec("!icon/action_clipboard_history|!code/action_clipboard_history", false, Locale.ROOT))
        }

        val total = specs.size.coerceAtLeast(1)
        val cols = if (total <= 2) total else 2
        val columnAndFlags = (cols and KeyConsts.MORE_KEYS_COLUMN_NUMBER_MASK) or
            KeyConsts.MORE_KEYS_FLAGS_FIXED_COLUMN or
            KeyConsts.MORE_KEYS_FLAGS_FIXED_ORDER or
            KeyConsts.MORE_KEYS_FLAGS_HAS_LABELS

        return originalKey.copy(
            moreKeys = specs,
            moreKeysColumnAndFlags = columnAndFlags,
            isFastLongPress = true
        )
    }

    private fun buildQuickActionsPopup(originalKey: Key): Key {
        val specs = QuickActionSpecs.mapNotNull { spec ->
            runCatching { MoreKeySpec(spec, false, Locale.ROOT) }.getOrNull()
        }
        val cols = 4.coerceAtMost(specs.size.coerceAtLeast(1))
        val columnAndFlags = (cols and KeyConsts.MORE_KEYS_COLUMN_NUMBER_MASK) or
            KeyConsts.MORE_KEYS_FLAGS_FIXED_COLUMN or
            KeyConsts.MORE_KEYS_FLAGS_FIXED_ORDER

        return originalKey.copy(
            moreKeys = specs,
            moreKeysColumnAndFlags = columnAndFlags,
            isFastLongPress = true
        )
    }

    @JvmStatic
    fun recordRecentEmojiFromPopup(context: Context, emoji: String?) {
        if (emoji.isNullOrBlank() || IncognitoModeState.isIncognitoEnabled) return
        val appContext = context.applicationContext ?: context
        ioScope.launch {
            runCatching {
                with(EmojiTracker) {
                    appContext.useEmoji(emoji)
                }
            }
        }
    }
}
