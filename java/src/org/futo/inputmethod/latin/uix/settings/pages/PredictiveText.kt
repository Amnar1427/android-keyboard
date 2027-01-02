package org.futo.inputmethod.latin.uix.settings.pages

import android.content.Intent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.booleanResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.settings.Settings
import org.futo.inputmethod.latin.uix.USE_TRANSFORMER_FINETUNING
import org.futo.inputmethod.latin.uix.settings.DropDownPickerSettingItem
import org.futo.inputmethod.latin.uix.settings.NavigationItemStyle
import org.futo.inputmethod.latin.uix.settings.SettingItem
import org.futo.inputmethod.latin.uix.settings.Tip
import org.futo.inputmethod.latin.uix.settings.UserSetting
import org.futo.inputmethod.latin.uix.settings.UserSettingsMenu
import org.futo.inputmethod.latin.uix.settings.useDataStore
import org.futo.inputmethod.latin.uix.settings.useDataStoreValue
import org.futo.inputmethod.latin.uix.settings.useSharedPrefsBool
import org.futo.inputmethod.latin.uix.settings.userSettingDecorationOnly
import org.futo.inputmethod.latin.uix.settings.userSettingNavigationItem
import org.futo.inputmethod.latin.uix.settings.userSettingToggleDataStore
import org.futo.inputmethod.latin.uix.settings.userSettingToggleSharedPrefs
import org.futo.inputmethod.custom.adaptive.AdaptiveHitboxEnabledSetting
import org.futo.inputmethod.custom.adaptive.AdaptiveHitboxStrengthSetting
import org.futo.inputmethod.custom.autocorrect.AutocorrectMode
import org.futo.inputmethod.custom.autocorrect.AutocorrectModeSetting
import org.futo.inputmethod.custom.autocorrect.FastLearnedWordsJsonSetting
import org.futo.inputmethod.custom.autocorrect.FastUndoLearnEnabledSetting
import org.futo.inputmethod.custom.autocorrect.FastUndoLearner

private val visibilityCheckLMEnabled = @Composable {
    useSharedPrefsBool(Settings.PREF_KEY_USE_TRANSFORMER_LM, true).value
}

val PredictiveTextMenu = UserSettingsMenu(
    title = R.string.prediction_settings_title,
    navPath = "predictiveText", registerNavPath = true,
    settings = listOf(
        userSettingToggleSharedPrefs(
            title = R.string.prediction_settings_transformer,
            key = Settings.PREF_KEY_USE_TRANSFORMER_LM,
            default = { true }
        ),

        // if(transformerLmEnabled) {
        //userSettingToggleDataStore(
        //    title = R.string.prediction_settings_transformer_finetuning,
        //    subtitle = R.string.prediction_settings_transformer_finetuning_subtitle,
        //    setting = USE_TRANSFORMER_FINETUNING
        //).copy(visibilityCheck = visibilityCheckLMEnabled),

        userSettingNavigationItem(
            title = R.string.prediction_settings_transformer_models,
            style = NavigationItemStyle.HomeTertiary,
            navigateTo = "models",
            icon = R.drawable.cpu
        ).copy(visibilityCheck = visibilityCheckLMEnabled),

        userSettingNavigationItem(
            title = R.string.prediction_settings_transformer_advanced_params,
            style = NavigationItemStyle.HomeSecondary,
            navigateTo = "advancedparams",
            icon = R.drawable.code
        ).copy(visibilityCheck = visibilityCheckLMEnabled),

        userSettingDecorationOnly { Tip(stringResource(R.string.prediction_settings_transformer_alpha_notice)) }
            .copy(visibilityCheck = visibilityCheckLMEnabled),
        // }

        userSettingNavigationItem(
            title = R.string.edit_personal_dictionary,
            style = NavigationItemStyle.HomePrimary,
            icon = R.drawable.book,
            navigate = { nav ->
                nav.navigate("pdict")
            }
        ),

        userSettingNavigationItem(
            title = R.string.prediction_settings_word_blacklist,
            style = NavigationItemStyle.HomeSecondary,
            icon = R.drawable.file_text,
            navigateTo = "blacklist"
        ),

        // TODO: It doesn't make a lot of sense in the case of having autocorrect on but show_suggestions off
        userSettingToggleSharedPrefs(
            title = R.string.auto_correction,
            subtitle = R.string.auto_correction_summary,
            key = Settings.PREF_AUTO_CORRECTION,
            default = {true},
            icon = {
                Icon(painterResource(id = R.drawable.icon_spellcheck), contentDescription = null,
                    tint = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f))
            }
        ).copy(searchTags = R.string.auto_correction_tags),

        UserSetting(
            name = R.string.custom_autocorrect_mode_title,
            visibilityCheck = {
                useSharedPrefsBool(Settings.PREF_AUTO_CORRECTION, true).value
            }
        ) {
            val mode = useDataStore(AutocorrectModeSetting)
            val suggestOnly = stringResource(R.string.custom_autocorrect_mode_suggest_only)
            val dialectSafe = stringResource(R.string.custom_autocorrect_mode_dialect_safe)
            val standard = stringResource(R.string.custom_autocorrect_mode_standard)
            val activeSubtitle = when (AutocorrectMode.fromId(mode.value)) {
                AutocorrectMode.SUGGEST_ONLY -> stringResource(R.string.custom_autocorrect_mode_desc_suggest_only)
                AutocorrectMode.DIALECT_SAFE -> stringResource(R.string.custom_autocorrect_mode_desc_dialect_safe)
                AutocorrectMode.STANDARD -> stringResource(R.string.custom_autocorrect_mode_desc_standard)
            }
            DropDownPickerSettingItem(
                label = stringResource(R.string.custom_autocorrect_mode_title),
                subtitle = activeSubtitle,
                options = listOf(
                    AutocorrectMode.SUGGEST_ONLY.id,
                    AutocorrectMode.DIALECT_SAFE.id,
                    AutocorrectMode.STANDARD.id
                ),
                selection = mode.value,
                onSet = { mode.setValue(it) },
                getDisplayName = {
                    when (AutocorrectMode.fromId(it)) {
                        AutocorrectMode.SUGGEST_ONLY -> suggestOnly
                        AutocorrectMode.DIALECT_SAFE -> dialectSafe
                        AutocorrectMode.STANDARD -> standard
                    }
                }
            )
        },

        userSettingToggleDataStore(
            title = R.string.custom_fast_undo_learn_title,
            subtitle = R.string.custom_fast_undo_learn_subtitle,
            setting = FastUndoLearnEnabledSetting
        ),

        UserSetting(
            name = R.string.custom_fast_learned_reset_title,
            visibilityCheck = {
                val raw = useDataStoreValue(FastLearnedWordsJsonSetting)
                FastUndoLearner.countPersistedWords(raw) > 0
            }
        ) {
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val raw = useDataStoreValue(FastLearnedWordsJsonSetting)
            val count = remember(raw) { FastUndoLearner.countPersistedWords(raw) }
            var showClearDialog by remember { mutableStateOf(false) }

            SettingItem(
                title = stringResource(R.string.custom_fast_learned_reset_title),
                subtitle = stringResource(R.string.custom_fast_learned_count_subtitle, count),
                onClick = { showClearDialog = true }
            ) {}

            if (showClearDialog) {
                AlertDialog(
                    onDismissRequest = { showClearDialog = false },
                    title = { Text(stringResource(R.string.custom_fast_learned_reset_confirm_title)) },
                    text = { Text(stringResource(R.string.custom_fast_learned_reset_confirm_body, count)) },
                    dismissButton = {
                        TextButton(onClick = { showClearDialog = false }) {
                            Text(stringResource(R.string.per_app_profiles_cancel))
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showClearDialog = false
                                scope.launch {
                                    FastUndoLearner.clearLearnedWords(context)
                                }
                            }
                        ) {
                            Text(
                                stringResource(R.string.custom_fast_learned_reset_confirm_action),
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                )
            }
        },

        userSettingToggleSharedPrefs(
            title = R.string.prediction_settings_smart_keyhit_detection,
            subtitle = R.string.prediction_settings_smart_keyhit_detection_subtitle,
            key = Settings.PREF_USE_DICT_KEY_BOOSTING,
            default = {true}
        ),

        userSettingToggleDataStore(
            title = R.string.custom_adaptive_hitbox_title,
            subtitle = R.string.custom_adaptive_hitbox_subtitle,
            setting = AdaptiveHitboxEnabledSetting
        ).copy(visibilityCheck = {
            useSharedPrefsBool(Settings.PREF_USE_DICT_KEY_BOOSTING, true).value
        }),

        UserSetting(
            name = R.string.custom_adaptive_hitbox_strength_title,
            visibilityCheck = {
                useSharedPrefsBool(Settings.PREF_USE_DICT_KEY_BOOSTING, true).value
                    && useDataStore(AdaptiveHitboxEnabledSetting).value
            }
        ) {
            val strength = useDataStore(AdaptiveHitboxStrengthSetting)
            val subtle = stringResource(R.string.custom_adaptive_hitbox_subtle)
            val balanced = stringResource(R.string.custom_adaptive_hitbox_balanced)
            val strong = stringResource(R.string.custom_adaptive_hitbox_strong)
            val strengthSubtitle = when (strength.value) {
                0 -> stringResource(R.string.custom_adaptive_hitbox_desc_subtle)
                2 -> stringResource(R.string.custom_adaptive_hitbox_desc_strong)
                else -> stringResource(R.string.custom_adaptive_hitbox_desc_balanced)
            }
            DropDownPickerSettingItem(
                label = stringResource(R.string.custom_adaptive_hitbox_strength_title),
                subtitle = strengthSubtitle,
                options = listOf(0, 1, 2),
                selection = strength.value,
                onSet = { strength.setValue(it) },
                getDisplayName = {
                    when (it) {
                        0 -> subtle
                        2 -> strong
                        else -> balanced
                    }
                }
            )
        },

        userSettingToggleSharedPrefs(
            title = R.string.prefs_show_suggestions,
            subtitle = R.string.prefs_show_suggestions_summary,
            key = Settings.PREF_SHOW_SUGGESTIONS,
            default = {true}
        ),

        userSettingToggleSharedPrefs(
            title = R.string.use_personalized_dicts,
            subtitle = R.string.use_personalized_dicts_summary,
            key = Settings.PREF_KEY_USE_PERSONALIZED_DICTS,
            default = {true}
        ),

        //if(!transformerLmEnabled) {
        userSettingToggleSharedPrefs(
            title = R.string.bigram_prediction,
            subtitle = R.string.bigram_prediction_summary,
            key = Settings.PREF_BIGRAM_PREDICTIONS,
            default = { booleanResource(R.bool.config_default_next_word_prediction) }
        ).copy(visibilityCheck = {
            // Opposite of visibilityCheckLMEnabled
            !useSharedPrefsBool(Settings.PREF_KEY_USE_TRANSFORMER_LM, true).value
        })
        //}
    )
)