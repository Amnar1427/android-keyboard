package org.futo.inputmethod.latin.uix.actions

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.Action

object IncognitoModeState {
    private val _flow = MutableStateFlow(false)
    val flow: StateFlow<Boolean> = _flow

    @JvmStatic
    @Volatile
    var isIncognitoEnabled: Boolean = false
        private set

    @JvmStatic
    fun setEnabled(enabled: Boolean) {
        isIncognitoEnabled = enabled
        _flow.value = enabled
    }

    @JvmStatic
    fun toggle(): Boolean {
        val next = !isIncognitoEnabled
        setEnabled(next)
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
