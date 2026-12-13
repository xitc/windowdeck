package io.github.xitc.windowdeck

import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.itos.coui.backdrop.CouiBackdrop
import com.itos.coui.effect.CouiFloatingRenderer
import com.itos.coui.effect.CouiFloatingSurface
import com.itos.coui.effect.LocalCouiContourGlowEnabled
import com.itos.coui.effect.couiFloatingSurface
import com.itos.coui.navigation.CouiNavigationBarDefaults
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme

@Composable
internal fun WindowDeckBottomBar(
    selected: Int,
    onSelect: (Int) -> Unit,
    backdrop: CouiBackdrop,
    modifier: Modifier = Modifier,
) {
    val scheme = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val select by rememberUpdatedState(onSelect)
    val firstInteraction = remember { MutableInteractionSource() }
    val secondInteraction = remember { MutableInteractionSource() }
    val firstPressed by firstInteraction.collectIsPressedAsState()
    val secondPressed by secondInteraction.collectIsPressedAsState()
    val position = remember { Animatable(selected.toFloat()) }
    val pulse = remember { Animatable(1f) }
    var dragPosition by remember { mutableStateOf<Float?>(null) }
    var dragging by remember { mutableStateOf(false) }
    var release by remember { mutableIntStateOf(0) }
    var activation by remember { mutableIntStateOf(0) }
    fun activate(index: Int) {
        select(index)
        activation++
    }
    LaunchedEffect(activation) {
        if (activation != 0) {
            pulse.snapTo(0.82f)
            pulse.animateTo(1f, spring(dampingRatio = 0.40f, stiffness = 220f))
        }
    }
    LaunchedEffect(selected, release) {
        if (!dragging) {
            dragPosition?.let {
                position.snapTo(it)
                dragPosition = null
            }
            position.animateTo(selected.toFloat(), spring(dampingRatio = 0.48f, stiffness = 230f))
        }
    }
    val squash by animateFloatAsState(
        if (dragging) 1.13f else if (firstPressed || secondPressed) 0.87f else 1f,
        spring(dampingRatio = 0.56f, stiffness = 520f),
        label = "bottom bar capsule",
    )
    val glow by animateFloatAsState(
        if (firstPressed || secondPressed || dragging) 0.17f else 0f,
        label = "bottom bar highlight",
    )
    var measured by remember { mutableStateOf(IntSize.Zero) }
    val renderer = remember {
        try {
            CouiFloatingRenderer.standalone()
        } catch (error: IllegalArgumentException) {
            Log.w("WindowDeck", "Navigation glass unavailable", error)
            null
        } catch (error: IllegalStateException) {
            Log.w("WindowDeck", "Navigation glass unavailable", error)
            null
        }
    }
    val material = CouiNavigationBarDefaults.material()
    val shadow = CouiNavigationBarDefaults.transparentActionStyle(material = material).shadow
    val surface = if (renderer == null) Modifier.background(scheme.card, CircleShape) else
        Modifier.couiFloatingSurface(
            backdrop = backdrop,
            renderer = renderer,
            material = material,
            shadow = shadow,
            shape = CircleShape,
            contentLayer = rememberGraphicsLayer(),
            contourGlowEnabled = LocalCouiContourGlowEnabled.current,
        ) {
            CouiFloatingSurface(Rect(0f, 0f, measured.width.toFloat(), measured.height.toFloat()))
        }
    Box(
        modifier.padding(horizontal = 12.dp).widthIn(max = 232.dp).fillMaxWidth().height(60.dp)
            .onSizeChanged { measured = it }
            .pointerInput(rtl) {
                detectHorizontalDragGestures(
                    onDragStart = { start ->
                        val fraction = (start.x / size.width * 2f - 0.5f).coerceIn(0f, 1f)
                        dragPosition = if (rtl) 1f - fraction else fraction
                        dragging = true
                    },
                    onHorizontalDrag = { _, delta ->
                        val step = delta / (size.width / 2f)
                        dragPosition = ((dragPosition ?: position.value) + if (rtl) -step else step)
                            .coerceIn(0f, 1f)
                    },
                    onDragCancel = { dragging = false; release++ },
                    onDragEnd = {
                        activate(if ((dragPosition ?: position.value) >= 0.5f) 1 else 0)
                        dragging = false
                        release++
                    },
                )
            }.selectableGroup(),
    ) {
        // The glass renderer composites its material after drawing its own content.
        // Keep the live indicator and icons in foreground siblings above that output.
        Box(Modifier.matchParentSize().then(surface))
        Canvas(Modifier.matchParentSize().clip(CircleShape)) {
            val margin = 6.dp.toPx()
            val width = (size.width - 2 * margin) / 2
            val logical = dragPosition ?: position.value.coerceIn(-0.08f, 1.08f)
            val physical = if (rtl) 1f - logical else logical
            val center = margin + (physical + 0.5f) * width
            val pillWidth = (width - margin) * squash * pulse.value
            val pillHeight = (size.height - 2 * margin) * (2f - squash) * pulse.value
            val topLeft = Offset(center - pillWidth / 2, (size.height - pillHeight) / 2)
            val pillSize = Size(pillWidth, pillHeight)
            val radius = CornerRadius(pillHeight / 2)
            drawRoundRect(scheme.accent.copy(alpha = if (dark) 0.22f else 0.16f),
                topLeft, pillSize, radius)
            if (glow > 0f) {
                drawRoundRect(
                    Brush.radialGradient(
                        listOf(scheme.accent.copy(alpha = glow), scheme.accent.copy(alpha = 0f)),
                        center = topLeft + Offset(pillWidth / 2, pillHeight / 2),
                        radius = pillWidth / 2,
                    ),
                    topLeft, pillSize, radius,
                )
            }
        }
        val preview = dragPosition?.let { if (it >= 0.5f) 1 else 0 } ?: selected
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
            BottomTab(
                R.string.settings_home_tab, R.drawable.nav_home, R.drawable.nav_home_selected,
                selected == 0, preview == 0, { pulse.value }, firstInteraction, { activate(0) }, Modifier.weight(1f),
            )
            BottomTab(
                R.string.settings_tab, R.drawable.nav_settings, R.drawable.nav_settings_selected,
                selected == 1, preview == 1, { pulse.value }, secondInteraction, { activate(1) }, Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BottomTab(
    label: Int,
    icon: Int,
    activeIcon: Int,
    active: Boolean,
    preview: Boolean,
    pulse: () -> Float,
    interaction: MutableInteractionSource,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = CouiTheme.colorScheme
    val tint = if (preview) scheme.accent else scheme.onSurface
    val dark = CouiTheme.isDark
    Column(
        modifier.fillMaxHeight().selectable(
            selected = active, interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick,
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier.size(30.dp).graphicsLayer {
                val scale = if (preview) pulse() else 1f
                scaleX = scale
                scaleY = scale
            }.drawBehind {
                if (preview) {
                    val glowRadius = 23.dp.toPx()
                    drawCircle(
                        Brush.radialGradient(
                            0f to tint.copy(alpha = if (dark) 0.55f else 0.42f),
                            0.52f to tint.copy(alpha = if (dark) 0.28f else 0.20f),
                            1f to tint.copy(alpha = 0f),
                            center = center,
                            radius = glowRadius,
                        ),
                        radius = glowRadius,
                    )
                    drawCircle(tint.copy(alpha = if (dark) 0.19f else 0.13f))
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painterResource(if (preview) activeIcon else icon),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                colorFilter = ColorFilter.tint(tint),
            )
        }
        Text(text = stringResource(label), kind = CouiTextKind.GroupTitle, color = tint, maxLines = 1)
    }
}
