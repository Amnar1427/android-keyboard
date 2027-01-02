package org.futo.inputmethod.latin.uix.settings.pages

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.settings.Settings
import org.futo.inputmethod.latin.uix.settings.DataStoreItem
import org.futo.inputmethod.latin.uix.settings.SettingToggleRaw
import org.futo.inputmethod.latin.uix.settings.Tip
import org.futo.inputmethod.latin.uix.settings.useSharedPrefsBool
import org.futo.inputmethod.latin.uix.settings.useSharedPrefsGeneric
import org.futo.inputmethod.latin.uix.settings.useSharedPrefsInt
import org.futo.inputmethod.latin.uix.theme.Typography
import org.futo.inputmethod.v2keyboard.BottomRowItem
import org.futo.inputmethod.v2keyboard.DEFAULT_BOTTOM_ROW_LEFT_KEYS
import org.futo.inputmethod.v2keyboard.DEFAULT_BOTTOM_ROW_RIGHT_KEYS
import org.futo.inputmethod.v2keyboard.MAX_BOTTOM_ROW_CUSTOM_KEYS
import org.futo.inputmethod.v2keyboard.computeBottomRowWidthFractions
import org.futo.inputmethod.v2keyboard.parseBottomRowSides
import org.futo.inputmethod.v2keyboard.serializeBottomRowItems
import sh.calvin.reorderable.ReorderableColumn
import kotlin.math.roundToInt

@Composable
private fun useSharedPrefsString(key: String, default: String): DataStoreItem<String> {
    return useSharedPrefsGeneric(
        key = key,
        default = default,
        get = { prefs, k, d -> prefs.getString(k, d) ?: d },
        put = { prefs, k, v -> prefs.edit { putString(k, v) } }
    )
}

@Composable
private fun BottomRowItemGlyph(
    item: BottomRowItem,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val iconRes = item.iconRes()
    if (iconRes != null) {
        Icon(
            painter = painterResource(id = iconRes),
            contentDescription = stringResource(item.titleRes),
            modifier = modifier.size(if (compact) 16.dp else 20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else {
        Text(
            text = item.label ?: "?",
            fontSize = if (compact) 15.sp else 18.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
private fun BottomRowLivePreview(
    leftItems: List<BottomRowItem>,
    rightItems: List<BottomRowItem>,
    spacebarBoost: Int,
    customEnabled: Boolean,
) {
    val totalCustom = leftItems.size + rightItems.size
    val fractions = computeBottomRowWidthFractions(
        sideKeyCount = totalCustom,
        spacebarBoostPercent = spacebarBoost
    )
    val spacePct = (fractions.spacebarFraction * 100f).roundToInt()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(
                width = 1.dp,
                color = if (customEnabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                shape = RoundedCornerShape(16.dp)
            )
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.bottom_row_preview_title),
                style = Typography.Body.MediumMl,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.bottom_row_count_format, totalCustom, MAX_BOTTOM_ROW_CUSTOM_KEYS),
                style = Typography.Small,
                color = if (totalCustom >= MAX_BOTTOM_ROW_CUSTOM_KEYS)
                    MaterialTheme.colorScheme.primary
                else
                    MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(10.dp))

        // Always render physical keyboard preview left-to-right even in RTL UI locales.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Mandatory ?123 key
                Box(
                    modifier = Modifier
                        .weight(fractions.functionalFraction.coerceAtLeast(0.05f))
                        .height(42.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "?123",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                // Left custom keys
                leftItems.forEach { item ->
                    Box(
                        modifier = Modifier
                            .weight(fractions.sideKeyFraction.coerceAtLeast(0.04f))
                            .height(42.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center
                    ) {
                        BottomRowItemGlyph(item = item, compact = true)
                    }
                }

                // Mandatory spacebar
                Box(
                    modifier = Modifier
                        .weight(fractions.spacebarFraction.coerceAtLeast(0.10f))
                        .height(42.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(MaterialTheme.colorScheme.surface),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (fractions.spacebarFraction >= 0.30f) {
                            stringResource(R.string.bottom_row_space_preview, spacePct)
                        } else {
                            "$spacePct%"
                        },
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Clip
                    )
                }

                // Right custom keys
                rightItems.forEach { item ->
                    Box(
                        modifier = Modifier
                            .weight(fractions.sideKeyFraction.coerceAtLeast(0.04f))
                            .height(42.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center
                    ) {
                        BottomRowItemGlyph(item = item, compact = true)
                    }
                }

                // Mandatory Enter key
                Box(
                    modifier = Modifier
                        .weight(fractions.functionalFraction.coerceAtLeast(0.05f))
                        .height(42.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.sym_keyboard_return_lxx_light),
                        contentDescription = stringResource(R.string.bottom_row_enter_key),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
        }

        if (fractions.spacebarFraction <= 0.26f) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.bottom_row_narrow_space_warning),
                style = Typography.Small,
                color = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun AssignedKeyRow(
    item: BottomRowItem,
    isLeft: Boolean,
    isDragging: Boolean,
    dragHandleModifier: Modifier,
    onSwapSide: () -> Unit,
    onRemove: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 3.dp)
            .then(
                if (isDragging) {
                    Modifier.border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(12.dp)
                    )
                } else {
                    Modifier
                }
            ),
        shape = RoundedCornerShape(12.dp),
        color = if (isDragging) MaterialTheme.colorScheme.surfaceContainerHigh
        else MaterialTheme.colorScheme.surfaceContainerLow,
        shadowElevation = if (isDragging) 4.dp else 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = dragHandleModifier.size(44.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.move),
                    contentDescription = stringResource(R.string.bottom_row_drag_handle),
                    modifier = Modifier.size(18.dp),
                    tint = if (isDragging) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box(
                modifier = Modifier.size(28.dp),
                contentAlignment = Alignment.Center
            ) {
                BottomRowItemGlyph(item = item)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(item.titleRes),
                style = Typography.Body.MediumMl,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            TextButton(
                onClick = onSwapSide,
                contentPadding = ButtonDefaults.TextButtonContentPadding,
                modifier = Modifier.heightIn(min = 44.dp)
            ) {
                Text(
                    text = if (isLeft) stringResource(R.string.bottom_row_to_right)
                    else stringResource(R.string.bottom_row_to_left),
                    fontSize = 11.sp,
                    maxLines = 1
                )
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.close),
                    contentDescription = stringResource(R.string.bottom_row_remove),
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
fun BottomRowEditorSection() {
    val enabledPref = useSharedPrefsBool(Settings.PREF_BOTTOM_ROW_CUSTOM_ENABLED, false)
    val leftPref = useSharedPrefsString(Settings.PREF_BOTTOM_ROW_LEFT_KEYS, DEFAULT_BOTTOM_ROW_LEFT_KEYS)
    val rightPref = useSharedPrefsString(Settings.PREF_BOTTOM_ROW_RIGHT_KEYS, DEFAULT_BOTTOM_ROW_RIGHT_KEYS)
    val spaceBoostPref = useSharedPrefsInt(Settings.PREF_SPACEBAR_WIDTH_BOOST, 0)

    val (leftItems, rightItems) = parseBottomRowSides(leftPref.value, rightPref.value)
    val totalCustom = leftItems.size + rightItems.size
    val canAddMore = totalCustom < MAX_BOTTOM_ROW_CUSTOM_KEYS
    val assignedSet = (leftItems + rightItems).toSet()
    val availableItems = BottomRowItem.entries.filter { it !in assignedSet }
    var showResetDialog by remember { mutableStateOf(false) }

    fun saveSides(newLeft: List<BottomRowItem>, newRight: List<BottomRowItem>, autoEnable: Boolean = true) {
        leftPref.setValue(serializeBottomRowItems(newLeft))
        rightPref.setValue(serializeBottomRowItems(newRight))
        if (autoEnable && !enabledPref.value) {
            enabledPref.setValue(true)
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Tip(stringResource(R.string.bottom_row_vs_actions_tip))

        SettingToggleRaw(
            title = stringResource(R.string.bottom_row_custom_enable),
            subtitle = stringResource(R.string.bottom_row_custom_enable_subtitle),
            enabled = enabledPref.value,
            setValue = { enabledPref.setValue(it) }
        )

        BottomRowLivePreview(
            leftItems = leftItems,
            rightItems = rightItems,
            spacebarBoost = spaceBoostPref.value,
            customEnabled = enabledPref.value
        )

        // Left of Spacebar
        val view = LocalView.current
        Text(
            text = stringResource(R.string.bottom_row_left_header, leftItems.size),
            style = Typography.Body.MediumMl,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
        )
        if (leftItems.isEmpty()) {
            Text(
                text = stringResource(R.string.bottom_row_side_empty),
                style = Typography.Small,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        } else {
            ReorderableColumn(
                list = leftItems,
                onSettle = { fromIndex, toIndex ->
                    if (fromIndex != toIndex && fromIndex in leftItems.indices && toIndex in leftItems.indices) {
                        val next = leftItems.toMutableList()
                        val moved = next.removeAt(fromIndex)
                        next.add(toIndex, moved)
                        saveSides(next, rightItems)
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { idx, item, isDragging ->
                key(item.id) {
                    ReorderableItem {
                        AssignedKeyRow(
                            item = item,
                            isLeft = true,
                            isDragging = isDragging,
                            dragHandleModifier = Modifier.draggableHandle(
                                onDragStarted = {
                                    view.performHapticFeedback(HapticFeedbackConstants.DRAG_START)
                                },
                                onDragStopped = {
                                    view.performHapticFeedback(HapticFeedbackConstants.GESTURE_END)
                                }
                            ),
                            onSwapSide = {
                                val newLeft = leftItems.toMutableList().apply { removeAt(idx) }
                                val newRight = rightItems.toMutableList().apply { add(0, item) }
                                saveSides(newLeft, newRight)
                            },
                            onRemove = {
                                val newLeft = leftItems.toMutableList().apply { removeAt(idx) }
                                saveSides(newLeft, rightItems)
                            }
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Right of Spacebar
        Text(
            text = stringResource(R.string.bottom_row_right_header, rightItems.size),
            style = Typography.Body.MediumMl,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
        )
        if (rightItems.isEmpty()) {
            Text(
                text = stringResource(R.string.bottom_row_side_empty),
                style = Typography.Small,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        } else {
            ReorderableColumn(
                list = rightItems,
                onSettle = { fromIndex, toIndex ->
                    if (fromIndex != toIndex && fromIndex in rightItems.indices && toIndex in rightItems.indices) {
                        val next = rightItems.toMutableList()
                        val moved = next.removeAt(fromIndex)
                        next.add(toIndex, moved)
                        saveSides(leftItems, next)
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { idx, item, isDragging ->
                key(item.id) {
                    ReorderableItem {
                        AssignedKeyRow(
                            item = item,
                            isLeft = false,
                            isDragging = isDragging,
                            dragHandleModifier = Modifier.draggableHandle(
                                onDragStarted = {
                                    view.performHapticFeedback(HapticFeedbackConstants.DRAG_START)
                                },
                                onDragStopped = {
                                    view.performHapticFeedback(HapticFeedbackConstants.GESTURE_END)
                                }
                            ),
                            onSwapSide = {
                                val newRight = rightItems.toMutableList().apply { removeAt(idx) }
                                val newLeft = leftItems.toMutableList().apply { add(item) }
                                saveSides(newLeft, newRight)
                            },
                            onRemove = {
                                val newRight = rightItems.toMutableList().apply { removeAt(idx) }
                                saveSides(leftItems, newRight)
                            }
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Available items to add
        Text(
            text = stringResource(R.string.bottom_row_available_header),
            style = Typography.Body.MediumMl,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
        )

        if (!canAddMore) {
            Tip(stringResource(R.string.bottom_row_max_reached, MAX_BOTTOM_ROW_CUSTOM_KEYS))
        }

        availableItems.forEach { item ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 3.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier.size(28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        BottomRowItemGlyph(item = item)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(item.titleRes),
                        style = Typography.Body.MediumMl,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(
                        onClick = { saveSides(leftItems + item, rightItems) },
                        enabled = canAddMore,
                        modifier = Modifier.heightIn(min = 40.dp)
                    ) {
                        Text(stringResource(R.string.bottom_row_add_left), fontSize = 12.sp)
                    }
                    TextButton(
                        onClick = { saveSides(leftItems, rightItems + item) },
                        enabled = canAddMore,
                        modifier = Modifier.heightIn(min = 40.dp)
                    ) {
                        Text(stringResource(R.string.bottom_row_add_right), fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        OutlinedButton(
            onClick = { showResetDialog = true },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            Text(stringResource(R.string.bottom_row_reset))
        }

        if (showResetDialog) {
            AlertDialog(
                onDismissRequest = { showResetDialog = false },
                title = { Text(stringResource(R.string.bottom_row_reset_confirm_title)) },
                text = { Text(stringResource(R.string.bottom_row_reset_confirm_body)) },
                dismissButton = {
                    TextButton(onClick = { showResetDialog = false }) {
                        Text(stringResource(R.string.per_app_profiles_cancel))
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            leftPref.setValue(DEFAULT_BOTTOM_ROW_LEFT_KEYS)
                            rightPref.setValue(DEFAULT_BOTTOM_ROW_RIGHT_KEYS)
                            showResetDialog = false
                        }
                    ) {
                        Text(
                            stringResource(R.string.bottom_row_reset_confirm_action),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            )
        }

        Spacer(Modifier.height(4.dp))
    }
}
