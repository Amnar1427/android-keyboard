package org.futo.inputmethod.v2keyboard

import androidx.annotation.StringRes
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.actions.AllActionsMap

const val MAX_BOTTOM_ROW_CUSTOM_KEYS = 6
const val DEFAULT_BOTTOM_ROW_LEFT_KEYS = "comma,switch_language"
const val DEFAULT_BOTTOM_ROW_RIGHT_KEYS = "period"

enum class BottomRowItem(
    val id: String,
    val actionId: String?,
    val label: String?,
    @StringRes val titleRes: Int,
) {
    LanguageSwitch("switch_language", "switch_language", null, R.string.bottom_row_item_language),
    Emoji("emoji", "emoji", null, R.string.bottom_row_item_emoji),
    Comma("comma", null, ",", R.string.bottom_row_item_comma),
    Period("period", null, ".", R.string.bottom_row_item_period),
    CursorTouchpad("cursor_touchpad", "cursor_touchpad", null, R.string.action_cursor_touchpad_title),
    Incognito("incognito", "incognito", null, R.string.action_incognito_title),
    Clipboard("clipboard_history", "clipboard_history", null, R.string.bottom_row_item_clipboard),
    VoiceInput("voice_input", "voice_input", null, R.string.bottom_row_item_voice),
    Undo("undo", "undo", null, R.string.bottom_row_item_undo),
    Settings("settings", "settings", null, R.string.bottom_row_item_settings);

    fun iconRes(): Int? = actionId?.let { AllActionsMap[it]?.icon }

    fun toV2Key(): Key = when (this) {
        Comma -> ContextualKey(fallbackKey = BaseKey(","))
        Period -> TemplatePeriodKey
        else -> FixedActionKey(actionId!!)
    }

    companion object {
        private val byId = entries.associateBy { it.id }
        fun fromId(id: String): BottomRowItem? = byId[id]
    }
}

fun parseBottomRowItems(csv: String): List<BottomRowItem> {
    if (csv.isBlank()) return emptyList()
    val seen = LinkedHashSet<BottomRowItem>()
    csv.split(",").forEach { raw ->
        val item = BottomRowItem.fromId(raw.trim())
        if (item != null) seen.add(item)
    }
    return seen.toList()
}

fun serializeBottomRowItems(items: List<BottomRowItem>): String =
    items.joinToString(",") { it.id }

fun parseBottomRowSides(leftCsv: String, rightCsv: String): Pair<List<BottomRowItem>, List<BottomRowItem>> {
    val used = mutableSetOf<BottomRowItem>()
    val left = mutableListOf<BottomRowItem>()
    val right = mutableListOf<BottomRowItem>()

    for (item in parseBottomRowItems(leftCsv)) {
        if (left.size + right.size >= MAX_BOTTOM_ROW_CUSTOM_KEYS) break
        if (used.add(item)) left.add(item)
    }
    for (item in parseBottomRowItems(rightCsv)) {
        if (left.size + right.size >= MAX_BOTTOM_ROW_CUSTOM_KEYS) break
        if (used.add(item)) right.add(item)
    }

    return left to right
}

fun buildCustomBottomRow(
    leftCsv: String,
    rightCsv: String,
    includeOptionalZwnj: Boolean = true,
): Row {
    val (left, right) = parseBottomRowSides(leftCsv, rightCsv)
    val keys = buildList<Key> {
        add(TemplateSymbolsKey)
        left.forEach { add(it.toV2Key()) }
        add(TemplateSpaceKey)
        if (includeOptionalZwnj) add(TemplateOptionalZWNJKey)
        right.forEach { add(it.toV2Key()) }
        add(TemplateEnterKey)
    }
    return Row(bottom = keys)
}

data class BottomRowWidthFractions(
    val functionalFraction: Float,
    val sideKeyFraction: Float,
    val spacebarFraction: Float,
)

fun computeBottomRowWidthFractions(
    sideKeyCount: Int,
    spacebarBoostPercent: Int,
    baseFunctionalFraction: Float = 0.15f,
    baseSideKeyFraction: Float = 0.10f,
): BottomRowWidthFractions {
    val minSpacebar = 0.22f
    val boostFactor = 1.0f - (spacebarBoostPercent.coerceIn(0, 40) / 100.0f)
    var functional = (baseFunctionalFraction * boostFactor).coerceAtLeast(0.095f)
    var side = (baseSideKeyFraction * boostFactor).coerceAtLeast(0.070f)

    val count = sideKeyCount.coerceAtLeast(0)
    val maxNonSpace = 1.0f - minSpacebar
    val rawNonSpace = 2f * functional + count * side
    if (rawNonSpace > maxNonSpace && rawNonSpace > 0f) {
        val scale = maxNonSpace / rawNonSpace
        functional *= scale
        side *= scale
    }

    val spacebar = (1.0f - 2f * functional - count * side).coerceAtLeast(minSpacebar)
    return BottomRowWidthFractions(
        functionalFraction = functional,
        sideKeyFraction = side,
        spacebarFraction = spacebar,
    )
}
