package org.futo.inputmethod.custom.enter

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.navigation.NavHostController
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.actions.AllActionsMap
import org.futo.inputmethod.latin.uix.settings.BottomSpacer
import org.futo.inputmethod.latin.uix.settings.ScreenTitle
import org.futo.inputmethod.latin.uix.settings.ScrollableList
import org.futo.inputmethod.latin.uix.settings.Tip
import org.futo.inputmethod.latin.uix.settings.UserSettingsMenu
import org.futo.inputmethod.latin.uix.settings.useDataStore
import org.futo.inputmethod.latin.uix.settings.userSettingDecorationOnly
import org.futo.inputmethod.latin.uix.theme.Typography
import sh.calvin.reorderable.ReorderableColumn

/**
 * Lightweight [UserSettingsMenu] registration so Enter Key Shortcuts appears in Settings Search.
 * Navigation routes directly to [EnterLongPressEditorScreen].
 */
val EnterLongPressMenuLite = UserSettingsMenu(
    title = R.string.custom_enter_shortcuts_title,
    navPath = "enterKeyShortcuts",
    registerNavPath = false,
    settings = listOf(
        userSettingDecorationOnly {}
    )
)

/**
 * Settings screen for adding, removing, clearing, and drag-reordering shortcuts shown when
 * long-pressing the Enter key.
 */
@Composable
fun EnterLongPressEditorScreen(navController: NavHostController) {
    val pref = useDataStore(EnterLongPressActionsSetting)
    val assignedIds = remember(pref.value) { EnterLongPressManager.parseActionIds(pref.value) }
    val assignedSet = remember(assignedIds) { assignedIds.toSet() }
    val availableIds = remember(assignedSet) {
        EnterLongPressManager.AvailableActionIds.filter { it !in assignedSet }
    }
    val canAddMore = assignedIds.size < MAX_ENTER_LONG_PRESS_ACTIONS
    var showResetDialog by remember { mutableStateOf(false) }
    val view = LocalView.current

    fun saveIds(next: List<String>) {
        pref.setValue(EnterLongPressManager.serializeActionIds(next))
    }

    ScrollableList {
        ScreenTitle(
            title = stringResource(R.string.custom_enter_shortcuts_title),
            showBack = true,
            navController = navController
        )

        Tip(stringResource(R.string.custom_enter_shortcuts_tip))

        // Live popup grid preview (always LTR to match physical keyboard popup order)
        EnterPopupPreviewCard(assignedIds = assignedIds)

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = stringResource(R.string.custom_enter_shortcuts_active_header, assignedIds.size),
            style = Typography.Body.MediumMl,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
        )

        if (assignedIds.isEmpty()) {
            Text(
                text = stringResource(R.string.custom_enter_shortcuts_empty),
                style = Typography.SmallMl,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        } else {
            ReorderableColumn(
                list = assignedIds,
                onSettle = { fromIndex, toIndex ->
                    if (fromIndex != toIndex && fromIndex in assignedIds.indices && toIndex in assignedIds.indices) {
                        val next = assignedIds.toMutableList()
                        val moved = next.removeAt(fromIndex)
                        next.add(toIndex, moved)
                        saveIds(next)
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { idx, id, isDragging ->
                val action = AllActionsMap[id]
                if (action != null) {
                    key(id) {
                        ReorderableItem {
                            AssignedEnterActionRow(
                                iconRes = action.icon,
                                label = stringResource(action.name),
                                isDragging = isDragging,
                                dragHandleModifier = Modifier.draggableHandle(
                                    onDragStarted = {
                                        view.performHapticFeedback(HapticFeedbackConstants.DRAG_START)
                                    },
                                    onDragStopped = {
                                        view.performHapticFeedback(HapticFeedbackConstants.GESTURE_END)
                                    }
                                ),
                                onRemove = {
                                    saveIds(assignedIds.toMutableList().apply { removeAt(idx) })
                                }
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = stringResource(R.string.custom_enter_shortcuts_available_header),
            style = Typography.Body.MediumMl,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
        )

        if (!canAddMore) {
            Tip(stringResource(R.string.custom_enter_shortcuts_max_reached, MAX_ENTER_LONG_PRESS_ACTIONS))
        }

        availableIds.forEach { id ->
            val action = AllActionsMap[id] ?: return@forEach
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
                    Icon(
                        painter = painterResource(id = action.icon),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = stringResource(action.name),
                        style = Typography.Body.MediumMl,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(
                        onClick = { saveIds(assignedIds + id) },
                        enabled = canAddMore,
                        modifier = Modifier.heightIn(min = 40.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.custom_enter_shortcuts_add),
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (assignedIds.isNotEmpty()) {
                OutlinedButton(
                    onClick = { saveIds(emptyList()) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = stringResource(R.string.custom_enter_shortcuts_clear_all),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            OutlinedButton(
                onClick = { showResetDialog = true },
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = stringResource(R.string.custom_enter_shortcuts_reset),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        BottomSpacer()
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(stringResource(R.string.custom_enter_shortcuts_reset_confirm_title)) },
            text = { Text(stringResource(R.string.custom_enter_shortcuts_reset_confirm_body)) },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text(stringResource(R.string.per_app_profiles_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        saveIds(EnterLongPressManager.parseActionIds(DEFAULT_ENTER_LONG_PRESS_ACTIONS))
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
}

@Composable
private fun EnterPopupPreviewCard(assignedIds: List<String>) {
    val rows = remember(assignedIds) {
        if (assignedIds.isEmpty()) emptyList() else assignedIds.chunked(4)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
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
                text = "${assignedIds.size} / $MAX_ENTER_LONG_PRESS_ACTIONS",
                style = Typography.Small,
                color = if (assignedIds.size >= MAX_ENTER_LONG_PRESS_ACTIONS)
                    MaterialTheme.colorScheme.primary
                else
                    MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (rows.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.custom_enter_shortcuts_preview_none),
                    style = Typography.Small,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    // Display bottom-up feel similar to the popup anchored above Enter
                    rows.reversed().forEach { chunk ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            chunk.forEach { id ->
                                val action = AllActionsMap[id] ?: return@forEach
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        painter = painterResource(id = action.icon),
                                        contentDescription = stringResource(action.name),
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssignedEnterActionRow(
    iconRes: Int,
    label: String,
    isDragging: Boolean,
    dragHandleModifier: Modifier,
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
                .padding(horizontal = 4.dp, vertical = 4.dp),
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
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = label,
                style = Typography.Body.MediumMl,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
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
