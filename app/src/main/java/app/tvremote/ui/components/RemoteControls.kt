package app.tvremote.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.tvremote.protocol.KeyDirection
import app.tvremote.protocol.TvKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/** How a key reacts to being held down. */
enum class PressBehavior {
    /** One press on release. */
    Tap,

    /** Press immediately, then repeat while held (arrows, volume, channel). */
    Repeat,

    /** Short press on release; holding sends a real long press to the TV (OK, Home, Back, Power). */
    LongPress,
}

private const val REPEAT_DELAY_MS = 400L
private const val REPEAT_INTERVAL_MS = 110L

/**
 * A remote-control button. It does its own gesture handling instead of using
 * `clickable` so it can tell the TV about long presses and repeat while held.
 */
@Composable
fun RemoteKey(
    onKey: (KeyDirection) -> Unit,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    behavior: PressBehavior = PressBehavior.Tap,
    shape: Shape = CircleShape,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val currentOnKey by rememberUpdatedState(onKey)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, label = "keyScale")
    val background by animateColorAsState(
        if (pressed) lerp(containerColor, contentColor, 0.2f) else containerColor,
        label = "keyBackground",
    )

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .alpha(if (enabled) 1f else 0.38f)
            .clip(shape)
            .background(background)
            .semantics {
                role = Role.Button
                if (contentDescription != null) this.contentDescription = contentDescription
                onClick {
                    if (enabled) currentOnKey(KeyDirection.SHORT)
                    enabled
                }
            }
            .pointerInput(behavior, enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
                    var longPressSent = false
                    val job = when (behavior) {
                        PressBehavior.Tap -> null
                        PressBehavior.Repeat -> {
                            currentOnKey(KeyDirection.SHORT)
                            scope.launch {
                                delay(REPEAT_DELAY_MS)
                                while (isActive) {
                                    currentOnKey(KeyDirection.SHORT)
                                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    delay(REPEAT_INTERVAL_MS)
                                }
                            }
                        }
                        PressBehavior.LongPress -> scope.launch {
                            delay(viewConfiguration.longPressTimeoutMillis)
                            longPressSent = true
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            currentOnKey(KeyDirection.START_LONG)
                        }
                    }
                    val up = waitForUpOrCancellation()
                    job?.cancel()
                    pressed = false
                    when (behavior) {
                        PressBehavior.Tap -> if (up != null) currentOnKey(KeyDirection.SHORT)
                        PressBehavior.Repeat -> Unit
                        // Always release a started long press, even if the gesture was cancelled.
                        PressBehavior.LongPress -> when {
                            longPressSent -> currentOnKey(KeyDirection.END_LONG)
                            up != null -> currentOnKey(KeyDirection.SHORT)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) { content() }
    }
}

/** A round icon key, the most common button on the remote. */
@Composable
fun IconKey(
    icon: ImageVector,
    contentDescription: String,
    onKey: (KeyDirection) -> Unit,
    modifier: Modifier = Modifier,
    behavior: PressBehavior = PressBehavior.Tap,
    size: Int = 56,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
) {
    RemoteKey(
        onKey = onKey,
        contentDescription = contentDescription,
        modifier = modifier.size(size.dp),
        behavior = behavior,
        containerColor = containerColor,
        contentColor = contentColor,
        enabled = enabled,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size((size * 0.45f).dp))
    }
}

/** Circular direction pad with OK in the middle. */
@Composable
fun DirectionPad(
    onKey: (Int, KeyDirection) -> Unit,
    labels: DirectionLabels,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    BoxWithConstraints(
        modifier = modifier
            .aspectRatio(1f)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        val diameter = maxWidth
        val arrowLong = diameter * 0.38f
        val arrowShort = diameter * 0.26f
        val inset = diameter * 0.03f
        val arrowShape = RoundedCornerShape(percent = 45)
        val arrowColor = Color.Transparent

        @Composable
        fun Arrow(key: Int, icon: ImageVector, label: String, align: Alignment, horizontal: Boolean) {
            RemoteKey(
                onKey = { onKey(key, it) },
                contentDescription = label,
                behavior = PressBehavior.Repeat,
                shape = arrowShape,
                containerColor = arrowColor,
                enabled = enabled,
                modifier = Modifier
                    .align(align)
                    .padding(inset)
                    .then(
                        if (horizontal) Modifier.size(width = arrowShort, height = arrowLong)
                        else Modifier.size(width = arrowLong, height = arrowShort),
                    ),
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(diameter * 0.14f))
            }
        }

        Arrow(TvKey.DPAD_UP, Icons.Filled.KeyboardArrowUp, labels.up, Alignment.TopCenter, horizontal = false)
        Arrow(TvKey.DPAD_DOWN, Icons.Filled.KeyboardArrowDown, labels.down, Alignment.BottomCenter, horizontal = false)
        @Suppress("DEPRECATION")
        Arrow(TvKey.DPAD_LEFT, Icons.Filled.KeyboardArrowLeft, labels.left, Alignment.CenterStart, horizontal = true)
        @Suppress("DEPRECATION")
        Arrow(TvKey.DPAD_RIGHT, Icons.Filled.KeyboardArrowRight, labels.right, Alignment.CenterEnd, horizontal = true)

        RemoteKey(
            onKey = { onKey(TvKey.DPAD_CENTER, it) },
            contentDescription = labels.ok,
            behavior = PressBehavior.LongPress,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            enabled = enabled,
            modifier = Modifier
                .align(Alignment.Center)
                .size(diameter * 0.4f),
        ) {
            Text("OK", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
    }
}

data class DirectionLabels(val up: String, val down: String, val left: String, val right: String, val ok: String)

/** Swipe to move the focus on the TV, tap for OK. */
@Composable
fun Touchpad(
    onKey: (Int, KeyDirection) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val haptics = LocalHapticFeedback.current
    val currentOnKey by rememberUpdatedState(onKey)
    val step = with(LocalDensity.current) { 48.dp.toPx() }

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .alpha(if (enabled) 1f else 0.38f)
            .clip(RoundedCornerShape(32.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(onTap = {
                    haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
                    currentOnKey(TvKey.DPAD_CENTER, KeyDirection.SHORT)
                })
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                var travel = Offset.Zero
                detectDragGestures(onDragStart = { travel = Offset.Zero }) { change, drag ->
                    change.consume()
                    travel += drag
                    while (abs(travel.x) >= step || abs(travel.y) >= step) {
                        val key: Int
                        if (abs(travel.x) >= abs(travel.y)) {
                            key = if (travel.x > 0) TvKey.DPAD_RIGHT else TvKey.DPAD_LEFT
                            travel = Offset(travel.x - step * (if (travel.x > 0) 1 else -1), 0f)
                        } else {
                            key = if (travel.y > 0) TvKey.DPAD_DOWN else TvKey.DPAD_UP
                            travel = Offset(0f, travel.y - step * (if (travel.y > 0) 1 else -1))
                        }
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        currentOnKey(key, KeyDirection.SHORT)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Filled.TouchApp,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(40.dp),
            )
            Text(
                hint,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp, start = 24.dp, end = 24.dp),
            )
        }
    }
}

/** Vertical +/- pill, used for volume and channel. */
@Composable
fun Rocker(
    label: String,
    upKey: Int,
    downKey: Int,
    upDescription: String,
    downDescription: String,
    onKey: (Int, KeyDirection) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(31.dp)
    Column(
        modifier = modifier
            .width(62.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RemoteKey(
            onKey = { onKey(upKey, it) },
            contentDescription = upDescription,
            behavior = PressBehavior.Repeat,
            shape = shape,
            containerColor = Color.Transparent,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().height(58.dp),
        ) { Icon(Icons.Filled.Add, contentDescription = null) }
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 4.dp),
        )
        RemoteKey(
            onKey = { onKey(downKey, it) },
            contentDescription = downDescription,
            behavior = PressBehavior.Repeat,
            shape = shape,
            containerColor = Color.Transparent,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().height(58.dp),
        ) { Icon(Icons.Filled.Remove, contentDescription = null) }
    }
}
