package io.github.xitc.windowdeck

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.Dialog
import com.itos.coui.input.CouiHapticFeedback
import com.itos.coui.input.performCouiHapticFeedback
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import kotlin.math.roundToInt

@Composable
internal fun ShortcutPinDialog(
    visible: Boolean,
    components: List<String>,
    appLabels: List<String>,
    initialLayoutMode: Int,
    sideRight: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (customName: String, layoutMode: Int) -> Unit,
) {
    if (!visible) return
    val normalized = remember(components) {
        ShortcutGroup.normalize(components.toTypedArray()) ?: emptyArray()
    }
    if (normalized.size < ShortcutGroup.MIN_APPS) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val alignedLabels = remember(components, appLabels, normalized) {
        ShortcutGroup.alignLabels(components.toTypedArray(), appLabels.toTypedArray(), normalized)
    }
    val defaultName = remember(alignedLabels) { ShortcutGroup.defaultLabel(alignedLabels) }
    var draftName by remember(defaultName) { mutableStateOf("") }
    var layoutMode by remember(initialLayoutMode) {
        mutableIntStateOf(ShortcutGroup.normalizeLayoutMode(initialLayoutMode))
    }

    val context = LocalContext.current
    val iconBitmaps = remember(normalized) {
        normalized.map { comp ->
            val drawable = ShortcutIconRenderer.loadAppIcon(context, comp)
            ShortcutIconRenderer.drawableToBitmap(drawable, 144)
        }
    }

    val view = LocalView.current
    val previewTitle = ShortcutGroup.resolveLabel(draftName, alignedLabels)
    val cancel = stringResource(R.string.settings_cancel)

    Dialog(
        visible = true,
        title = stringResource(R.string.shortcut_dialog_title),
        onDismissRequest = onDismiss,
        confirmAction = CouiDialogAction(
            stringResource(R.string.shortcut_dialog_confirm),
            {
                view.performCouiHapticFeedback(CouiHapticFeedback.Switch)
                onConfirm(draftName, layoutMode)
            },
            style = CouiDialogActionStyle.Primary,
        ),
        dismissAction = CouiDialogAction(cancel, onDismiss),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ShortcutDesktopPreviewCard(
                icons = iconBitmaps,
                title = previewTitle,
                layoutMode = layoutMode,
                sideRight = sideRight,
            )

            ShortcutAppChipRow(
                icons = iconBitmaps,
                labels = alignedLabels.toList(),
                components = normalized.toList(),
            )

            LayoutModePillSelector(
                layoutMode = layoutMode,
                onSelect = { next ->
                    if (next != layoutMode) {
                        view.performCouiHapticFeedback(CouiHapticFeedback.Switch)
                        layoutMode = next
                    }
                },
            )

            ShortcutNameField(
                value = draftName,
                placeholder = defaultName,
                onValueChange = { text ->
                    draftName = if (text.length <= ShortcutGroup.MAX_LABEL_LENGTH) text
                    else text.take(ShortcutGroup.MAX_LABEL_LENGTH)
                },
            )
        }
    }
}

@Composable
private fun ShortcutDesktopPreviewCard(
    icons: List<Bitmap>,
    title: String,
    layoutMode: Int,
    sideRight: Boolean,
) {
    val dark = CouiTheme.isDark
    val scheme = CouiTheme.colorScheme
    val pulse = remember { Animatable(1f) }
    var initialized by remember { mutableStateOf(false) }
    LaunchedEffect(layoutMode) {
        if (!initialized) {
            initialized = true
        } else {
            pulse.snapTo(0.93f)
            pulse.animateTo(1f, spring(dampingRatio = 0.52f, stiffness = 360f))
        }
    }

    val stageGradient = if (dark) {
        Brush.linearGradient(listOf(Color(0xFF1F2735), Color(0xFF151922)))
    } else {
        Brush.linearGradient(listOf(Color(0xFFE7EFF9), Color(0xFFDCE4F2)))
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(stageGradient)
            .border(
                width = 0.75.dp,
                color = if (dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f),
                shape = RoundedCornerShape(18.dp),
            )
            .padding(vertical = 16.dp, horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedWorkbenchIconPreview(
                icons = icons,
                layoutMode = layoutMode,
                sideRight = sideRight,
                darkPlate = false,
                modifier = Modifier
                    .size(72.dp)
                    .graphicsLayer {
                        scaleX = pulse.value
                        scaleY = pulse.value
                    },
            )
            Text(
                text = title,
                kind = CouiTextKind.ItemSummary,
                color = if (dark) Color(0xFFE6ECF7) else Color(0xFF1F2633),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(
                    if (layoutMode == PaneLayout.TASKBAR) R.string.shortcut_preview_hint_dock
                    else if (layoutMode == PaneLayout.TOP_BOTTOM) R.string.shortcut_preview_hint_tb
                    else R.string.shortcut_preview_hint_lr,
                    icons.size,
                ),
                kind = CouiTextKind.GroupTitle,
                color = scheme.onSurface.copy(alpha = 0.55f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun AnimatedWorkbenchIconPreview(
    icons: List<Bitmap>,
    layoutMode: Int,
    sideRight: Boolean,
    darkPlate: Boolean,
    modifier: Modifier = Modifier,
) {
    val iconSizeDp = 72.dp
    val density = LocalDensity.current
    val sizePx = with(density) { iconSizeDp.toPx() }
    val targetTiles = remember(icons.size, layoutMode, sideRight, sizePx) {
        ShortcutGroup.iconTiles(icons.size, layoutMode, sideRight, sizePx)
    }
    val tileSpring = spring<Float>(dampingRatio = 0.72f, stiffness = 360f)

    val outerShape = RoundedCornerShape(17.dp)
    val plateBrush = if (darkPlate) {
        Brush.linearGradient(listOf(Color(0xFF282C34), Color(0xFF1B1E25)))
    } else {
        Brush.linearGradient(listOf(Color(0xFFF9FAFC), Color(0xFFE7ECF3)))
    }

    Box(
        modifier = modifier
            .shadow(elevation = 6.dp, shape = outerShape, ambientColor = Color(0x33000000), spotColor = Color(0x33000000))
            .clip(outerShape)
            .background(plateBrush)
            .border(0.75.dp, Color.Black.copy(alpha = 0.10f), outerShape),
    ) {
        // Animated rail pocket + subtle 3-dot indicator on primary tile
        val animatedTiles = icons.indices.map { index ->
            val target = targetTiles[index]
            val l by animateFloatAsState(target[0], tileSpring, label = "tile_l_$index")
            val t by animateFloatAsState(target[1], tileSpring, label = "tile_t_$index")
            val w by animateFloatAsState(target[2], tileSpring, label = "tile_w_$index")
            val h by animateFloatAsState(target[3], tileSpring, label = "tile_h_$index")
            val r by animateFloatAsState(target[4], tileSpring, label = "tile_r_$index")
            floatArrayOf(l, t, w, h, r)
        }

        Canvas(Modifier.fillMaxSize()) {
            if (animatedTiles.size >= 2) {
                var left = Float.MAX_VALUE
                var top = Float.MAX_VALUE
                var right = -Float.MAX_VALUE
                var bottom = -Float.MAX_VALUE
                for (i in 1 until animatedTiles.size) {
                    val tile = animatedTiles[i]
                    if (tile[0] < left) left = tile[0]
                    if (tile[1] < top) top = tile[1]
                    if (tile[0] + tile[2] > right) right = tile[0] + tile[2]
                    if (tile[1] + tile[3] > bottom) bottom = tile[1] + tile[3]
                }
                val pad = size.width * 0.028f
                val pW = (right - left) + pad * 2f
                val pH = (bottom - top) + pad * 2f
                val pR = minOf(pW, pH) * 0.30f
                drawRoundRect(
                    color = Color(0x12182738),
                    topLeft = Offset(left - pad, top - pad),
                    size = Size(pW, pH),
                    cornerRadius = CornerRadius(pR, pR),
                )
            }
            if (animatedTiles.isNotEmpty()) {
                val main = animatedTiles[0]
                val dotR = maxOf(1.1f, size.width * 0.011f)
                val dotY = maxOf(dotR * 2f, main[1] - size.width * 0.030f)
                val cx = main[0] + main[2] * 0.5f
                val step = dotR * 3.0f
                val dotColor = Color(0xB31D2433)
                drawCircle(dotColor, dotR, Offset(cx - step, dotY))
                drawCircle(dotColor, dotR, Offset(cx, dotY))
                drawCircle(dotColor, dotR, Offset(cx + step, dotY))
            }
        }

        // Draw side icons first, primary icon on top
        for (i in icons.indices.reversed()) {
            val tile = animatedTiles[i]
            val shape = RoundedCornerShape(with(density) { tile[4].toDp() })
            val isPrimary = i == 0
            Box(
                modifier = Modifier
                    .offset { IntOffset(tile[0].roundToInt(), tile[1].roundToInt()) }
                    .size(with(density) { tile[2].toDp() }, with(density) { tile[3].toDp() })
                    .shadow(if (isPrimary) 2.5.dp else 1.dp, shape, ambientColor = Color(0x28000000), spotColor = Color(0x28000000))
                    .clip(shape)
                    .background(Color.White)
                    .border(0.5.dp, Color.Black.copy(alpha = if (isPrimary) 0.14f else 0.09f), shape),
            ) {
                Image(
                    bitmap = icons[i].asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun ShortcutAppChipRow(
    icons: List<Bitmap>,
    labels: List<String>,
    components: List<String>,
) {
    val scheme = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val chipBg = if (dark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.045f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icons.forEachIndexed { index, bitmap ->
            val isPrimary = index == 0
            val isClone = ShortcutGroup.splitComponentAndUser(components.getOrNull(index) ?: "")[1] != "0"
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (isPrimary) scheme.accent.copy(alpha = if (dark) 0.20f else 0.12f) else chipBg)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp).clip(RoundedCornerShape(4.dp)),
                )
                Text(
                    text = labels.getOrElse(index) { "" },
                    kind = CouiTextKind.GroupTitle,
                    color = if (isPrimary) scheme.accent else scheme.onSurface.copy(alpha = 0.82f),
                    maxLines = 1,
                )
                if (isPrimary) {
                    Text(
                        text = stringResource(R.string.shortcut_badge_main),
                        kind = CouiTextKind.GroupTitle,
                        color = scheme.accent.copy(alpha = 0.85f),
                        maxLines = 1,
                    )
                } else if (isClone) {
                    Text(
                        text = stringResource(R.string.shortcut_badge_clone),
                        kind = CouiTextKind.GroupTitle,
                        color = scheme.onSurface.copy(alpha = 0.55f),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun LayoutModePillSelector(
    layoutMode: Int,
    onSelect: (Int) -> Unit,
) {
    val scheme = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val selectedIndex = when (layoutMode) {
        PaneLayout.TASKBAR -> 2
        PaneLayout.TOP_BOTTOM -> 1
        else -> 0
    }
    val slide by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 420f),
        label = "layout mode selector",
    )
    val trackBg = if (dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.055f)
    val thumbBg = if (dark) scheme.accent.copy(alpha = 0.28f) else Color.White

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(trackBg)
            .padding(3.dp),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val segmentWidth = size.width / 3f
            val x = slide * segmentWidth
            drawRoundRect(
                color = thumbBg,
                topLeft = Offset(x, 0f),
                size = Size(segmentWidth, size.height),
                cornerRadius = CornerRadius(size.height * 0.5f, size.height * 0.5f),
            )
        }
        Row(Modifier.fillMaxSize()) {
            LayoutModeOption(
                text = stringResource(R.string.shortcut_layout_lr),
                selected = selectedIndex == 0,
                onClick = { onSelect(PaneLayout.LEFT_RIGHT) },
                modifier = Modifier.weight(1f),
            )
            LayoutModeOption(
                text = stringResource(R.string.shortcut_layout_tb),
                selected = selectedIndex == 1,
                onClick = { onSelect(PaneLayout.TOP_BOTTOM) },
                modifier = Modifier.weight(1f),
            )
            LayoutModeOption(
                text = stringResource(R.string.shortcut_layout_dock),
                selected = selectedIndex == 2,
                onClick = { onSelect(PaneLayout.TASKBAR) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun LayoutModeOption(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = CouiTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            kind = CouiTextKind.ItemSummary,
            color = if (selected) scheme.accent else scheme.onSurface.copy(alpha = 0.65f),
            maxLines = 1,
        )
    }
}

@Composable
private fun ShortcutNameField(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
) {
    val scheme = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val fieldBg = if (dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.shortcut_name_label),
                kind = CouiTextKind.GroupTitle,
                color = scheme.onSurface.copy(alpha = 0.65f),
            )
            if (value.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.settings_reset),
                    kind = CouiTextKind.GroupTitle,
                    color = scheme.accent,
                    modifier = Modifier.clickable { onValueChange("") },
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(fieldBg)
                .border(
                    width = 0.75.dp,
                    color = if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.07f),
                    shape = RoundedCornerShape(14.dp),
                )
                .padding(horizontal = 14.dp, vertical = 11.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    kind = CouiTextKind.ItemSummary,
                    color = scheme.onSurface.copy(alpha = 0.42f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = scheme.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Normal,
                ),
                cursorBrush = SolidColor(scheme.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
