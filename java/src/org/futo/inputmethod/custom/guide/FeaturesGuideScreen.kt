package org.futo.inputmethod.custom.guide

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.settings.BottomSpacer
import org.futo.inputmethod.latin.uix.settings.ScreenTitle
import org.futo.inputmethod.latin.uix.settings.ScrollableList
import org.futo.inputmethod.latin.uix.settings.Tip
import org.futo.inputmethod.latin.uix.settings.UserSettingsMenu
import org.futo.inputmethod.latin.uix.settings.userSettingDecorationOnly
import org.futo.inputmethod.latin.uix.theme.Typography

private data class GuideItem(
    @DrawableRes val icon: Int,
    @StringRes val titleRes: Int,
    @StringRes val bodyRes: Int,
    val primaryRoute: String? = null,
    @StringRes val primaryLabelRes: Int? = null,
    val secondaryRoute: String? = null,
    @StringRes val secondaryLabelRes: Int? = null,
)

/**
 * Lightweight [UserSettingsMenu] registration so the Features Guide appears in Settings Search.
 * Navigation routes directly to [FeaturesGuideScreen].
 */
val FeaturesGuideMenuLite = UserSettingsMenu(
    title = R.string.custom_guide_title,
    navPath = "featuresGuide",
    registerNavPath = false,
    settings = listOf(
        userSettingDecorationOnly {}
    )
)

/**
 * Interactive, scannable guide explaining every custom feature in plain language with direct
 * navigation links to each feature's settings screen.
 */
@Composable
fun FeaturesGuideScreen(navController: NavHostController) {
    val items = listOf(
        GuideItem(
            icon = R.drawable.keyboard,
            titleRes = R.string.custom_guide_bottom_row_title,
            bodyRes = R.string.custom_guide_bottom_row_body,
            primaryRoute = "bottomRowBuilder",
            primaryLabelRes = R.string.custom_guide_open_setting,
            secondaryRoute = "actions",
            secondaryLabelRes = R.string.custom_guide_open_actions
        ),
        GuideItem(
            icon = R.drawable.move,
            titleRes = R.string.custom_guide_spacebar_title,
            bodyRes = R.string.custom_guide_spacebar_body,
            primaryRoute = "longPress",
            primaryLabelRes = R.string.custom_guide_open_setting,
            secondaryRoute = "enterKeyShortcuts",
            secondaryLabelRes = R.string.custom_guide_open_enter_shortcuts
        ),
        GuideItem(
            icon = R.drawable.keyboard_gear,
            titleRes = R.string.custom_guide_profiles_title,
            bodyRes = R.string.custom_guide_profiles_body,
            primaryRoute = "perAppProfiles",
            primaryLabelRes = R.string.custom_guide_open_setting
        ),
        GuideItem(
            icon = R.drawable.icon_spellcheck,
            titleRes = R.string.custom_guide_autocorrect_title,
            bodyRes = R.string.custom_guide_autocorrect_body,
            primaryRoute = "predictiveText",
            primaryLabelRes = R.string.custom_guide_open_setting
        ),
        GuideItem(
            icon = R.drawable.text_prediction,
            titleRes = R.string.custom_guide_hitbox_title,
            bodyRes = R.string.custom_guide_hitbox_body,
            primaryRoute = "predictiveText",
            primaryLabelRes = R.string.custom_guide_open_setting
        ),
        GuideItem(
            icon = R.drawable.keyboard_regular,
            titleRes = R.string.custom_guide_appearance_title,
            bodyRes = R.string.custom_guide_appearance_body,
            primaryRoute = "keySpacing",
            primaryLabelRes = R.string.custom_guide_open_setting
        ),
        GuideItem(
            icon = R.drawable.ic_incognito,
            titleRes = R.string.custom_guide_privacy_tools_title,
            bodyRes = R.string.custom_guide_privacy_tools_body,
            primaryRoute = "actions",
            primaryLabelRes = R.string.custom_guide_open_actions
        ),
        GuideItem(
            icon = R.drawable.globe,
            titleRes = R.string.custom_guide_app_lang_title,
            bodyRes = R.string.custom_guide_app_lang_body,
            primaryRoute = "languages",
            primaryLabelRes = R.string.custom_guide_open_setting
        ),
        GuideItem(
            icon = R.drawable.clipboard,
            titleRes = R.string.custom_guide_otp_backup_title,
            bodyRes = R.string.custom_guide_otp_backup_body,
            primaryRoute = "misc",
            primaryLabelRes = R.string.custom_guide_open_backup,
            secondaryRoute = "actions",
            secondaryLabelRes = R.string.custom_guide_open_clipboard
        ),
    )

    ScrollableList {
        ScreenTitle(
            title = stringResource(R.string.custom_guide_title),
            showBack = true,
            navController = navController
        )

        Text(
            text = stringResource(R.string.custom_guide_intro),
            style = Typography.Body.RegularMl,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        )

        Spacer(modifier = Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items.forEach { item ->
                GuideCard(item = item, navController = navController)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Tip(stringResource(R.string.custom_guide_offline_privacy_summary))

        BottomSpacer()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuideCard(
    item: GuideItem,
    navController: NavHostController
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    painter = painterResource(id = item.icon),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(item.titleRes),
                    style = Typography.Body.MediumMl,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = stringResource(item.bodyRes),
                style = Typography.SmallMl,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (item.primaryRoute != null && item.primaryLabelRes != null) {
                Spacer(modifier = Modifier.height(6.dp))
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(onClick = { navController.navigate(item.primaryRoute) }) {
                        Text(
                            text = stringResource(item.primaryLabelRes),
                            style = Typography.SmallMl,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (item.secondaryRoute != null && item.secondaryLabelRes != null) {
                        TextButton(onClick = { navController.navigate(item.secondaryRoute) }) {
                            Text(
                                text = stringResource(item.secondaryLabelRes),
                                style = Typography.SmallMl
                            )
                        }
                    }
                }
            }
        }
    }
}
