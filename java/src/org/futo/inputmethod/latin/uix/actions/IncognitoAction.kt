package org.futo.inputmethod.latin.uix.actions

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.Action

object IncognitoModeState {
    private val _flow = MutableStateFlow(false)
    val flow: StateFlow<Boolean> = _flow

    @Volatile
    private var manualEnabled: Boolean = false

    @Volatile
    private var appOverride: Boolean? = null

    @JvmStatic
    @Volatile
    var isIncognitoEnabled: Boolean = false
        private set

    private fun updateEffective() {
        val effective = appOverride ?: manualEnabled
        isIncognitoEnabled = effective
        _flow.value = effective
    }

    @JvmStatic
    fun setEnabled(enabled: Boolean) {
        manualEnabled = enabled
        updateEffective()
    }

    @JvmStatic
    fun setAppOverride(override: Boolean?) {
        appOverride = override
        updateEffective()
    }

    @JvmStatic
    fun toggle(): Boolean {
        val next = !isIncognitoEnabled
        if (appOverride != null) {
            appOverride = next
        } else {
            manualEnabled = next
        }
        updateEffective()
        return next
    }
}

val IncognitoAction = Action(
    icon = R.drawable.ic_incognito,
    name = R.string.action_incognito_title,
    simplePressImpl = { manager, _ ->
        val enabled = IncognitoModeState.toggle()
        manager.announce(
            manager.getContext().getString(
                if (enabled) R.string.action_incognito_enabled
                else R.string.action_incognito_disabled
            )
        )
    },
    windowImpl = null,
)
