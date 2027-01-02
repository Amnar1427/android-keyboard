package org.futo.inputmethod.custom.profiles

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.SubtypesSetting
import org.futo.inputmethod.latin.uix.settings.BottomSpacer
import org.futo.inputmethod.latin.uix.settings.ScreenTitle
import org.futo.inputmethod.latin.uix.settings.ScrollableList
import org.futo.inputmethod.latin.uix.settings.SettingToggleDataStore
import org.futo.inputmethod.latin.uix.settings.UserSettingsMenu
import org.futo.inputmethod.latin.uix.settings.useDataStore
import org.futo.inputmethod.latin.uix.settings.useDataStoreValue
import org.futo.inputmethod.latin.uix.settings.userSettingDecorationOnly
import org.futo.inputmethod.latin.uix.settings.userSettingToggleDataStore
import org.futo.inputmethod.latin.uix.theme.Typography

/**
 * Lightweight [UserSettingsMenu] entry for the Per-App Profiles screen.
 * `registerNavPath = false` because navigation routes to the dedicated [PerAppProfilesScreen]
 * composable instead of an auto-generated settings list.
 */
val PerAppProfilesMenuLite = UserSettingsMenu(
    title = R.string.per_app_profiles_title,
    navPath = "perAppProfiles",
    registerNavPath = false,
    settings = listOf(
        userSettingDecorationOnly {},
        userSettingToggleDataStore(
            title = R.string.per_app_profiles_enabled_title,
            setting = PerAppProfilesEnabledSetting
        ),
        userSettingToggleDataStore(
            title = R.string.per_app_profiles_auto_lang_title,
            subtitle = R.string.per_app_profiles_auto_lang_subtitle,
            setting = AutoRememberAppLanguageSetting
        )
    )
)

/**
 * Settings screen for managing per-app keyboard overrides: master toggles, configured app
 * profiles, manual package entry, and recently focused apps discovered by the IME.
 */
@Composable
fun PerAppProfilesScreen(navController: NavHostController) {
    val context = LocalContext.current

    val profilesEnabled = useDataStoreValue(PerAppProfilesEnabledSetting)
    val profilesJsonStore = useDataStore(PerAppProfilesJsonSetting)
    val seenAppsJson = useDataStoreValue(PerAppSeenAppsJsonSetting)
    val enabledSubtypes = useDataStoreValue(SubtypesSetting)

    val configuredProfiles = remember(profilesJsonStore.value) {
        PerAppProfilesManager.parseProfiles(profilesJsonStore.value)
    }

    // Exclude already-configured packages so apps never appear in both lists at once.
    val seenApps = remember(seenAppsJson, configuredProfiles) {
        val configuredPackages = configuredProfiles.map { it.packageName }.toSet()
        PerAppProfilesManager.parseSeenApps(seenAppsJson)
            .filterNot { it.packageName in configuredPackages }
    }

    val subtypeOptions = remember(enabledSubtypes, context) {
        enabledSubtypes.map { raw ->
            raw to PerAppProfilesManager.resolveSubtypeLabel(context, raw)
        }.sortedBy { it.second.lowercase() }
    }

    var editingProfile by remember { mutableStateOf<PerAppProfile?>(null) }
    var editingExisting by remember { mutableStateOf(false) }
    var showAddManualDialog by remember { mutableStateOf(false) }

    ScrollableList {
        ScreenTitle(
            title = stringResource(R.string.per_app_profiles_title),
            showBack = true,
            navController = navController
        )

        Text(
            text = stringResource(R.string.per_app_profiles_subtitle),
            style = Typography.Body.RegularMl,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 2.dp)
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Top master toggles card group
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            SettingToggleDataStore(
                title = stringResource(R.string.per_app_profiles_enabled_title),
                setting = PerAppProfilesEnabledSetting
            )
            SettingToggleDataStore(
                title = stringResource(R.string.per_app_profiles_auto_lang_title),
                subtitle = stringResource(R.string.per_app_profiles_auto_lang_subtitle),
                setting = AutoRememberAppLanguageSetting,
                disabled = !profilesEnabled
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Configured Apps section
        ScreenTitle(
            title = stringResource(R.string.per_app_profiles_configured_header),
            showBack = false
        )

        if (configuredProfiles.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                Text(
                    text = stringResource(R.string.per_app_profiles_empty),
                    style = Typography.Body.RegularMl,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp)
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                configuredProfiles.forEachIndexed { index, profile ->
                    ConfiguredProfileRow(
                        profile = profile,
                        enabledSubtypes = enabledSubtypes,
                        shape = RoundedCornerShape(16.dp),
                        onClick = {
                            editingProfile = profile
                            editingExisting = true
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Add App Manually button (outlined style matching upstream FUTO settings)
        OutlinedButton(
            onClick = { showAddManualDialog = true },
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.per_app_profiles_add_manual),
                style = Typography.Body.MediumMl
            )
        }

        // Recently Used Apps section
        if (seenApps.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            ScreenTitle(
                title = stringResource(R.string.per_app_profiles_recent_header),
                showBack = false
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                seenApps.forEachIndexed { index, entry ->
                    SeenAppRow(
                        entry = entry,
                        shape = RoundedCornerShape(16.dp),
                        onClick = {
                            editingProfile = PerAppProfile(
                                packageName = entry.packageName,
                                displayLabel = entry.displayLabel
                            )
                            editingExisting = false
                        }
                    )
                }
            }
        }

        BottomSpacer()
    }

    val currentEditorProfile = editingProfile
    if (currentEditorProfile != null) {
        ProfileEditorDialog(
            initialProfile = currentEditorProfile,
            isExisting = editingExisting,
            subtypeOptions = subtypeOptions,
            onDismiss = { editingProfile = null },
            onSave = { updated ->
                val next = PerAppProfilesManager.upsertProfile(configuredProfiles, updated)
                profilesJsonStore.setValue(PerAppProfilesManager.encodeProfiles(next))
                editingProfile = null
            },
            onDelete = {
                val next = PerAppProfilesManager.removeProfile(
                    configuredProfiles,
                    currentEditorProfile.packageName
                )
                profilesJsonStore.setValue(PerAppProfilesManager.encodeProfiles(next))
                editingProfile = null
            }
        )
    }

    if (showAddManualDialog) {
        AddManualAppDialog(
            onDismiss = { showAddManualDialog = false },
            onContinue = { packageName, optionalLabel ->
                // Reuse the existing profile editor if the manually entered package already exists.
                val existing = configuredProfiles.firstOrNull { it.packageName == packageName }
                showAddManualDialog = false
                if (existing != null) {
                    editingProfile = existing
                    editingExisting = true
                } else {
                    val label = optionalLabel.ifBlank {
                        PerAppProfilesManager.resolveAppLabel(context, packageName)
                    }
                    editingProfile = PerAppProfile(
                        packageName = packageName,
                        displayLabel = label
                    )
                    editingExisting = false
                }
            }
        )
    }
}

/** Renders a configured [PerAppProfile] row with chips summarizing its active overrides. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConfiguredProfileRow(
    profile: PerAppProfile,
    enabledSubtypes: Set<String>,
    shape: androidx.compose.ui.graphics.Shape,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val resolvedLabel = remember(profile.displayLabel, profile.packageName) {
        profile.displayLabel.ifBlank {
            PerAppProfilesManager.resolveAppLabel(context, profile.packageName)
        }
    }

    val matchedSubtype = remember(profile.subtypeOverride, enabledSubtypes) {
        PerAppProfilesManager.matchEnabledSubtype(profile.subtypeOverride, enabledSubtypes)
    }

    val chips = buildList {
        if (matchedSubtype != null) {
            add(
                stringResource(R.string.per_app_profiles_language_label) +
                    ": " +
                    PerAppProfilesManager.resolveSubtypeLabel(context, matchedSubtype)
            )
        }
        if (profile.numberRow != TriStateOverride.INHERIT) {
            add(
                stringResource(R.string.per_app_profiles_number_row_label) +
                    ": " +
                    triStateLabel(profile.numberRow)
            )
        }
        if (profile.incognito != TriStateOverride.INHERIT) {
            add(
                stringResource(R.string.per_app_profiles_incognito_label) +
                    ": " +
                    triStateLabel(profile.incognito)
            )
        }
        if (profile.autocorrect != AutocorrectModeOverride.INHERIT) {
            add(
                stringResource(R.string.per_app_profiles_autocorrect_label) +
                    ": " +
                    autocorrectOverrideLabel(profile.autocorrect)
            )
        }
    }

    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = resolvedLabel,
                    style = Typography.Heading.RegularMl,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = profile.packageName,
                    style = Typography.SmallMl,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (chips.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        chips.forEach { text ->
                            OverrideChip(text = text)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Icon(
                imageVector = Icons.Default.Edit,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/** Renders a recently focused [SeenAppEntry] row that opens the profile editor when tapped. */
@Composable
private fun SeenAppRow(
    entry: SeenAppEntry,
    shape: androidx.compose.ui.graphics.Shape,
    onClick: () -> Unit
) {
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 18.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.displayLabel.ifBlank { entry.packageName },
                    style = Typography.Heading.RegularMl,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = entry.packageName,
                    style = Typography.SmallMl,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** Compact pill label displaying a single active override summary on a profile row. */
@Composable
private fun OverrideChip(text: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Text(
            text = text,
            style = Typography.SmallMl,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

/** Modal dialog for editing (or creating/deleting) a [PerAppProfile]'s overrides. */
@Composable
private fun ProfileEditorDialog(
    initialProfile: PerAppProfile,
    isExisting: Boolean,
    subtypeOptions: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onSave: (PerAppProfile) -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val enabledSubtypeSet = remember(subtypeOptions) {
        subtypeOptions.map { it.first }.toSet()
    }
    // Re-match against currently enabled subtypes so disabled entries fall back to Inherit.
    var selectedSubtype by remember(initialProfile) {
        mutableStateOf(
            PerAppProfilesManager.matchEnabledSubtype(
                initialProfile.subtypeOverride,
                enabledSubtypeSet
            )
        )
    }
    var numberRow by remember(initialProfile) { mutableStateOf(initialProfile.numberRow) }
    var incognito by remember(initialProfile) { mutableStateOf(initialProfile.incognito) }
    var autocorrect by remember(initialProfile) { mutableStateOf(initialProfile.autocorrect) }

    val displayTitle = initialProfile.displayLabel.ifBlank {
        PerAppProfilesManager.resolveAppLabel(context, initialProfile.packageName)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = {
            Column {
                Text(
                    text = displayTitle,
                    style = Typography.Heading.MediumMl,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = initialProfile.packageName,
                    style = Typography.SmallMl,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Language selector
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.per_app_profiles_language_label),
                        style = Typography.SmallMl,
                        color = MaterialTheme.colorScheme.primary
                    )

                    LanguageOptionRow(
                        label = stringResource(R.string.per_app_profiles_inherit),
                        selected = selectedSubtype == null,
                        onClick = { selectedSubtype = null }
                    )

                    subtypeOptions.forEach { (rawSubtype, label) ->
                        LanguageOptionRow(
                            label = label,
                            selected = selectedSubtype == rawSubtype,
                            onClick = { selectedSubtype = rawSubtype }
                        )
                    }
                }

                // Number row selector
                TriStateSelector(
                    label = stringResource(R.string.per_app_profiles_number_row_label),
                    value = numberRow,
                    onChange = { numberRow = it }
                )

                // Incognito selector
                TriStateSelector(
                    label = stringResource(R.string.per_app_profiles_incognito_label),
                    value = incognito,
                    onChange = { incognito = it }
                )

                // Autocorrect mode selector
                AutocorrectOverrideSelector(
                    label = stringResource(R.string.per_app_profiles_autocorrect_label),
                    value = autocorrect,
                    onChange = { autocorrect = it }
                )
            }
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isExisting) {
                    TextButton(
                        onClick = onDelete,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.per_app_profiles_delete))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.per_app_profiles_cancel))
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        initialProfile.copy(
                            displayLabel = displayTitle,
                            subtypeOverride = selectedSubtype,
                            numberRow = numberRow,
                            incognito = incognito,
                            autocorrect = autocorrect
                        )
                    )
                },
                shape = RoundedCornerShape(20.dp)
            ) {
                Text(stringResource(R.string.per_app_profiles_save))
            }
        }
    )
}

/** Single selectable language option row inside [ProfileEditorDialog]. */
@Composable
private fun LanguageOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = Typography.Body.MediumMl,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/** Three-segment selector (`INHERIT` / `FORCE_ON` / `FORCE_OFF`) for boolean overrides. */
@Composable
private fun TriStateSelector(
    label: String,
    value: TriStateOverride,
    onChange: (TriStateOverride) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = Typography.SmallMl,
            color = MaterialTheme.colorScheme.primary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TriStateOverride.entries.forEach { state ->
                val isSelected = value == state
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .clickable { onChange(state) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = triStateLabel(state),
                            style = Typography.SmallMl,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/** Dialog for manually entering an app package name (and optional display label). */
@Composable
private fun AddManualAppDialog(
    onDismiss: () -> Unit,
    onContinue: (packageName: String, optionalLabel: String) -> Unit
) {
    var packageName by remember { mutableStateOf("") }
    var optionalLabel by remember { mutableStateOf("") }

    // Reject blank entries or strings containing spaces before opening the profile editor.
    val cleanedPackage = packageName.trim()
    val isValidPackage = cleanedPackage.isNotEmpty() && !cleanedPackage.contains(' ')

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                text = stringResource(R.string.per_app_profiles_add_manual),
                style = Typography.Heading.MediumMl
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = packageName,
                    onValueChange = { packageName = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.per_app_profiles_package_placeholder)) },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = optionalLabel,
                    onValueChange = { optionalLabel = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.per_app_profiles_label_placeholder)) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.per_app_profiles_cancel))
            }
        },
        confirmButton = {
            Button(
                onClick = { onContinue(cleanedPackage, optionalLabel.trim()) },
                enabled = isValidPackage,
                shape = RoundedCornerShape(20.dp)
            ) {
                Text(stringResource(R.string.per_app_profiles_save))
            }
        }
    )
}

/** Four-option selector (`INHERIT` / `SUGGEST_ONLY` / `DIALECT_SAFE` / `STANDARD`) for autocorrect overrides. */
@Composable
private fun AutocorrectOverrideSelector(
    label: String,
    value: AutocorrectModeOverride,
    onChange: (AutocorrectModeOverride) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = Typography.SmallMl,
            color = MaterialTheme.colorScheme.primary
        )
        AutocorrectModeOverride.entries.forEach { option ->
            LanguageOptionRow(
                label = autocorrectOverrideLabel(option),
                selected = value == option,
                onClick = { onChange(option) }
            )
        }
    }
}

/** Maps a [TriStateOverride] value to its localized label resource. */
@Composable
private fun triStateLabel(state: TriStateOverride): String = when (state) {
    TriStateOverride.INHERIT -> stringResource(R.string.per_app_profiles_inherit)
    TriStateOverride.FORCE_ON -> stringResource(R.string.per_app_profiles_force_on)
    TriStateOverride.FORCE_OFF -> stringResource(R.string.per_app_profiles_force_off)
}

/** Maps an [AutocorrectModeOverride] value to its localized label resource. */
@Composable
private fun autocorrectOverrideLabel(mode: AutocorrectModeOverride): String = when (mode) {
    AutocorrectModeOverride.INHERIT -> stringResource(R.string.per_app_profiles_inherit)
    AutocorrectModeOverride.SUGGEST_ONLY -> stringResource(R.string.custom_autocorrect_mode_suggest_only)
    AutocorrectModeOverride.DIALECT_SAFE -> stringResource(R.string.custom_autocorrect_mode_dialect_safe)
    AutocorrectModeOverride.STANDARD -> stringResource(R.string.custom_autocorrect_mode_standard)
}
