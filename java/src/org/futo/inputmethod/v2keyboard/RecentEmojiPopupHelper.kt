package org.futo.inputmethod.v2keyboard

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
import org.futo.inputmethod.latin.uix.actions.keyCode
import org.futo.inputmethod.latin.uix.lastUsedEmoji
import java.util.Locale

object RecentEmojiPopupHelper {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val FallbackEmojis = listOf(
        "😂", "❤️", "👍", "😭", "🔥",
        "🙏", "😍", "😊", "🤣", "✨",
        "👏", "🤔", "😎", "🎉", "💯",
        "😅", "👌", "🫡", "🤝", "💔"
    )

    private fun escapeMoreKeySpecText(text: String): String {
        return text
            .replace("\\", "\\\\")
            .replace("|", "\\|")
            .replace(",", "\\,")
    }

    @JvmStatic
    fun isGlobeRecentEmojiKey(code: Int): Boolean {
        val current = Settings.getInstance().current ?: return false
        return current.mGlobeLongPressRecentEmojis && code == SwitchLanguageAction.keyCode
    }

    @JvmStatic
    fun buildRecentEmojiParentKey(context: Context, originalKey: Key): Key {
        val count = (Settings.getInstance().current?.mGlobeLongPressEmojiCount ?: 10).coerceIn(3, 20)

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
                val escaped = escapeMoreKeySpecText(emoji)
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
