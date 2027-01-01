package org.futo.inputmethod.latin.uix.actions

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.common.Constants
import org.futo.inputmethod.latin.uix.Action
import org.futo.inputmethod.latin.uix.ActionWindow
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToLong

@Composable
private fun CircularCursorTouchpad(
    modifier: Modifier = Modifier,
    onMoveCursor: (Direction) -> Unit,
    onTickHaptic: () -> Unit,
) {
    val density = LocalDensity.current
    val stepXPx = remember(density) { with(density) { 16.dp.toPx() } }
    val stepYPx = remember(density) { with(density) { 22.dp.toPx() } }
    val deadzonePx = remember(density) { with(density) { 4.dp.toPx() } }

    val currentOnMove by rememberUpdatedState(onMoveCursor)
    val currentOnHaptic by rememberUpdatedState(onTickHaptic)

    var isDragging by remember { mutableStateOf(false) }
    var knobOffset by remember { mutableStateOf(Offset.Zero) }
    val maxKnobRadiusRef = remember { floatArrayOf(1f) }
    var activeX by remember { mutableStateOf(0) } // -1 left, 0 none, +1 right
    var activeY by remember { mutableStateOf(0) } // -1 up, 0 none, +1 down

    // Outer-edge continuous joystick repeat
    LaunchedEffect(isDragging) {
        if (!isDragging) {
            activeX = 0
            activeY = 0
            return@LaunchedEffect
        }
        while (isActive && isDragging) {
            val dist = hypot(knobOffset.x, knobOffset.y)
            val norm = (dist / maxKnobRadiusRef[0].coerceAtLeast(1f)).coerceIn(0f, 1f)
            if (norm > 0.65f) {
                val ax = abs(knobOffset.x)
                val ay = abs(knobOffset.y)
                var moved = false
                if (ax > ay * 0.45f) {
                    currentOnMove(if (knobOffset.x < 0f) Direction.Left else Direction.Right)
                    activeX = if (knobOffset.x < 0f) -1 else 1
                    moved = true
                } else {
                    activeX = 0
                }
                if (ay > ax * 0.45f) {
                    currentOnMove(if (knobOffset.y < 0f) Direction.Up else Direction.Down)
                    activeY = if (knobOffset.y < 0f) -1 else 1
                    moved = true
                } else {
                    activeY = 0
                }
                if (moved) {
                    currentOnHaptic()
                }
                // Faster repeat as the finger moves closer to the rim (130ms -> 45ms)
                val t = ((norm - 0.65f) / 0.35f).coerceIn(0f, 1f)
                val intervalMs = (130f - 85f * t).roundToLong()
                delay(intervalMs)
            } else {
                delay(30L)
            }
        }
    }

    val ringColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
    val surfaceColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
    val activeSurfaceColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
    val guideColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
    val arrowIdleColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    val arrowActiveColor = MaterialTheme.colorScheme.primary
    val knobColor = MaterialTheme.colorScheme.primary
    val knobCenterColor = MaterialTheme.colorScheme.onPrimary

    BoxWithConstraints(
        modifier = modifier.padding(4.dp),
        contentAlignment = Alignment.Center
    ) {
        val diameterPx = with(density) {
            minOf(maxWidth.toPx(), maxHeight.toPx()).coerceAtLeast(1f)
        }
        val padRadius = diameterPx / 2f
        val knobRadius = (padRadius * 0.24f).coerceAtLeast(14f)
        val travelRadius = (padRadius - knobRadius - with(density) { 4.dp.toPx() }).coerceAtLeast(1f)

        maxKnobRadiusRef[0] = travelRadius

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(travelRadius, stepXPx, stepYPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val center = Offset(size.width / 2f, size.height / 2f)

                        fun clampToPad(deltaFromCenter: Offset): Offset {
                            val d = hypot(deltaFromCenter.x, deltaFromCenter.y)
                            return if (d > travelRadius) {
                                val scale = travelRadius / d
                                Offset(deltaFromCenter.x * scale, deltaFromCenter.y * scale)
                            } else {
                                deltaFromCenter
                            }
                        }

                        isDragging = true
                        var accX = 0f
                        var accY = 0f
                        knobOffset = clampToPad(down.position - center)
                        currentOnHaptic()

                        var pointerId = down.id
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId }
                                ?: event.changes.firstOrNull()
                                ?: break

                            if (!change.pressed) {
                                change.consume()
                                break
                            }

                            pointerId = change.id
                            val delta = change.positionChange()
                            change.consume()

                            val fromCenter = change.position - center
                            knobOffset = clampToPad(fromCenter)

                            // Precision 2D drag stepping inside the inner zone
                            val dist = hypot(knobOffset.x, knobOffset.y)
                            val inOuterJoystick = dist > travelRadius * 0.65f
                            if (!inOuterJoystick) {
                                accX += delta.x
                                accY += delta.y

                                var moved = false
                                while (accX >= stepXPx) {
                                    currentOnMove(Direction.Right)
                                    accX -= stepXPx
                                    activeX = 1
                                    moved = true
                                }
                                while (accX <= -stepXPx) {
                                    currentOnMove(Direction.Left)
                                    accX += stepXPx
                                    activeX = -1
                                    moved = true
                                }
                                while (accY >= stepYPx) {
                                    currentOnMove(Direction.Down)
                                    accY -= stepYPx
                                    activeY = 1
                                    moved = true
                                }
                                while (accY <= -stepYPx) {
                                    currentOnMove(Direction.Up)
                                    accY += stepYPx
                                    activeY = -1
                                    moved = true
                                }

                                if (moved) {
                                    currentOnHaptic()
                                } else if (abs(delta.x) < deadzonePx && abs(delta.y) < deadzonePx) {
                                    // Keep current highlight gently
                                }
                            } else {
                                // Reset accumulators so returning from rim doesn't overshoot
                                accX = 0f
                                accY = 0f
                            }
                        }

                        isDragging = false
                        knobOffset = Offset.Zero
                        activeX = 0
                        activeY = 0
                    }
                }
        ) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val strokePx = 2.dp.toPx()

            // Pad fill
            drawCircle(
                color = if (isDragging) activeSurfaceColor else surfaceColor,
                radius = padRadius,
                center = center
            )

            // Outer ring
            drawCircle(
                color = if (isDragging) arrowActiveColor.copy(alpha = 0.7f) else ringColor,
                radius = padRadius - strokePx / 2f,
                center = center,
                style = Stroke(width = strokePx)
            )

            // Subtle joystick zone ring (65% threshold)
            drawCircle(
                color = guideColor,
                radius = travelRadius * 0.65f,
                center = center,
                style = Stroke(width = 1.dp.toPx())
            )

            // Subtle crosshair lines
            drawLine(
                color = guideColor,
                start = Offset(center.x - padRadius * 0.52f, center.y),
                end = Offset(center.x + padRadius * 0.52f, center.y),
                strokeWidth = 1.dp.toPx()
            )
            drawLine(
                color = guideColor,
                start = Offset(center.x, center.y - padRadius * 0.52f),
                end = Offset(center.x, center.y + padRadius * 0.52f),
                strokeWidth = 1.dp.toPx()
            )

            // Directional chevrons
            val chevDist = padRadius * 0.78f
            val chevHalf = 5.dp.toPx()
            val chevDepth = 4.5.dp.toPx()
            val chevStroke = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

            // Up
            drawPath(
                path = Path().apply {
                    moveTo(center.x - chevHalf, center.y - chevDist + chevDepth * 0.5f)
                    lineTo(center.x, center.y - chevDist - chevDepth * 0.5f)
                    lineTo(center.x + chevHalf, center.y - chevDist + chevDepth * 0.5f)
                },
                color = if (activeY == -1) arrowActiveColor else arrowIdleColor,
                style = chevStroke
            )
            // Down
            drawPath(
                path = Path().apply {
                    moveTo(center.x - chevHalf, center.y + chevDist - chevDepth * 0.5f)
                    lineTo(center.x, center.y + chevDist + chevDepth * 0.5f)
                    lineTo(center.x + chevHalf, center.y + chevDist - chevDepth * 0.5f)
                },
                color = if (activeY == 1) arrowActiveColor else arrowIdleColor,
                style = chevStroke
            )
            // Left
            drawPath(
                path = Path().apply {
                    moveTo(center.x - chevDist + chevDepth * 0.5f, center.y - chevHalf)
                    lineTo(center.x - chevDist - chevDepth * 0.5f, center.y)
                    lineTo(center.x - chevDist + chevDepth * 0.5f, center.y + chevHalf)
                },
                color = if (activeX == -1) arrowActiveColor else arrowIdleColor,
                style = chevStroke
            )
            // Right
            drawPath(
                path = Path().apply {
                    moveTo(center.x + chevDist - chevDepth * 0.5f, center.y - chevHalf)
                    lineTo(center.x + chevDist + chevDepth * 0.5f, center.y)
                    lineTo(center.x + chevDist - chevDepth * 0.5f, center.y + chevHalf)
                },
                color = if (activeX == 1) arrowActiveColor else arrowIdleColor,
                style = chevStroke
            )

            // Live circular thumb puck
            val puckCenter = center + knobOffset
            drawCircle(
                color = knobColor,
                radius = knobRadius,
                center = puckCenter
            )
            drawCircle(
                color = knobCenterColor.copy(alpha = 0.85f),
                radius = knobRadius * 0.28f,
                center = puckCenter
            )
        }
    }
}

@Composable
fun CursorTouchpadScreen(
    onCodePoint: (Int) -> Unit,
    onEvent: (Int, Int) -> Unit,
    moveCursor: (direction: Direction, wordMode: Boolean, selectMode: Boolean) -> Unit,
    onTickHaptic: () -> Unit,
) {
    val shiftState = remember { mutableStateOf(false) }
    val ctrlState = remember { mutableStateOf(false) }

    Row(modifier = Modifier.fillMaxSize()) {
        // Left column: Select (Shift), Word Jump (Ctrl), Select All
        Column(
            modifier = Modifier
                .weight(1.0f)
                .fillMaxHeight()
        ) {
            TogglableKey(
                onToggle = { shiftState.value = it },
                toggled = shiftState.value,
                modifier = Modifier
                    .weight(1.0f)
                    .fillMaxWidth()
            ) {
                IconWithColor(
                    iconId = R.drawable.shift,
                    iconColor = it
                )
            }
            TogglableKey(
                onToggle = { ctrlState.value = it },
                toggled = ctrlState.value,
                modifier = Modifier
                    .weight(1.0f)
                    .fillMaxWidth()
            ) {
                IconWithColor(
                    iconId = R.drawable.ctrl,
                    iconColor = it
                )
            }
            ActionKey(
                modifier = Modifier
                    .weight(1.0f)
                    .fillMaxWidth(),
                repeatable = false,
                color = MaterialTheme.colorScheme.primaryContainer,
                onTrigger = { onEvent(KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON) }
            ) {
                IconWithColor(
                    iconId = R.drawable.maximize,
                    iconColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }

        // Center: Interactive 2D circular touchpad / joystick
        CircularCursorTouchpad(
            modifier = Modifier
                .weight(2.6f)
                .fillMaxHeight(),
            onMoveCursor = { direction ->
                moveCursor(direction, ctrlState.value, shiftState.value)
            },
            onTickHaptic = onTickHaptic
        )

        // Right column: Copy, Cut, Paste, Backspace
        Column(
            modifier = Modifier
                .weight(1.0f)
                .fillMaxHeight()
        ) {
            ActionKey(
                modifier = Modifier
                    .weight(1.0f)
                    .fillMaxWidth(),
                repeatable = false,
                color = MaterialTheme.colorScheme.primaryContainer,
                onTrigger = { onEvent(KeyEvent.KEYCODE_C, KeyEvent.META_CTRL_ON) }
            ) {
                IconWithColor(
                    iconId = R.drawable.copy,
                    iconColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            ActionKey(
                modifier = Modifier
                    .weight(1.0f)
                    .fillMaxWidth(),
                repeatable = false,
                color = MaterialTheme.colorScheme.primaryContainer,
                onTrigger = { onEvent(KeyEvent.KEYCODE_X, KeyEvent.META_CTRL_ON) }
            ) {
                IconWithColor(
                    iconId = R.drawable.scissors,
                    iconColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            ActionKey(
                modifier = Modifier
                    .weight(1.0f)
                    .fillMaxWidth(),
                repeatable = false,
                color = MaterialTheme.colorScheme.primaryContainer,
                onTrigger = { onEvent(KeyEvent.KEYCODE_V, KeyEvent.META_CTRL_ON) }
            ) {
                IconWithColor(
                    iconId = R.drawable.clipboard,
                    iconColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            ActionKey(
                modifier = Modifier
                    .weight(1.0f)
                    .fillMaxWidth(),
                repeatable = true,
                color = MaterialTheme.colorScheme.primaryContainer,
                onTrigger = { onCodePoint(Constants.CODE_DELETE) }
            ) {
                IconWithColor(
                    iconId = R.drawable.delete,
                    iconColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}

val CursorTouchpadAction = Action(
    icon = R.drawable.ic_cursor_touchpad,
    name = R.string.action_cursor_touchpad_title,
    simplePressImpl = null,
    persistentState = null,
    canShowKeyboard = true,
    windowImpl = { manager, _ ->
        object : ActionWindow() {
            @Composable
            override fun windowName(): String {
                return stringResource(R.string.action_cursor_touchpad_title)
            }

            @Composable
            override fun WindowContents(keyboardShown: Boolean) {
                val view = LocalView.current
                CursorTouchpadScreen(
                    onCodePoint = { code ->
                        manager.sendCodePointEvent(code)
                        manager.performHapticAndAudioFeedback(code, view)
                    },
                    onEvent = { keyCode, meta ->
                        manager.sendKeyEvent(keyCode, meta)
                        manager.performHapticAndAudioFeedback(Constants.CODE_TAB, view)
                    },
                    moveCursor = { direction, wordMode, selectMode ->
                        val metaState = 0 or
                            (if (selectMode) KeyEvent.META_SHIFT_ON else 0) or
                            (if (wordMode) KeyEvent.META_CTRL_ON else 0)

                        when {
                            metaState == 0 && direction == Direction.Left ->
                                manager.activateAction(ArrowLeftAction)
                            metaState == 0 && direction == Direction.Right ->
                                manager.activateAction(ArrowRightAction)
                            metaState == 0 && direction == Direction.Up ->
                                manager.activateAction(ArrowUpAction)
                            metaState == 0 && direction == Direction.Down ->
                                manager.activateAction(ArrowDownAction)

                            direction == Direction.Left ->
                                manager.cursorLeft(1, stepOverWords = wordMode, select = selectMode)
                            direction == Direction.Right ->
                                manager.cursorRight(1, stepOverWords = wordMode, select = selectMode)
                            direction == Direction.Up ->
                                manager.sendKeyEvent(KeyEvent.KEYCODE_DPAD_UP, metaState)
                            direction == Direction.Down ->
                                manager.sendKeyEvent(KeyEvent.KEYCODE_DPAD_DOWN, metaState)
                        }
                    },
                    onTickHaptic = {
                        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                            HapticFeedbackConstants.TEXT_HANDLE_MOVE
                        } else {
                            HapticFeedbackConstants.CLOCK_TICK
                        }
                        view.performHapticFeedback(constant)
                    }
                )
            }
        }
    }
)
