package io.github.xitc.windowdeck

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.input.CouiHapticFeedback
import com.itos.coui.input.performCouiHapticFeedback
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme

private val StatusGreen = Color(0xFF24B232)
private val StatusAmber = Color(0xFFF08222)
private val StatusRed = Color(0xFFEB493D)

@Composable
internal fun HomeTab(
    activity: MainActivity,
    state: LazyListState,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier, state = state, contentPadding = contentPadding) {
        item { HomeHeader(activity.deviceInfo.moduleVersion) }
        item { Spacer(Modifier.height(14.dp)) }
        item {
            LspStatusCard(
                summary = activity.lspSummary,
                checking = activity.checkingLsp,
                onRefresh = activity::refreshLspStatus,
            )
        }
        item { Spacer(Modifier.height(12.dp)) }
        item {
            RootStatusCard(
                status = activity.rootStatus,
                resultText = activity.rootResult,
                checking = activity.checkingRoot,
                onCheck = activity::checkRoot,
            )
        }
        item { Spacer(Modifier.height(6.dp)) }
        item { DeviceInfoGroup(activity.deviceInfo) }
    }
}

@Composable
private fun HomeHeader(moduleVersion: String) {
    val scheme = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            modifier = Modifier.semantics { heading() },
            text = stringResource(R.string.settings_title),
            kind = CouiTextKind.HomeTitle,
        )
        Box(
            modifier = Modifier
                .padding(bottom = 5.dp)
                .clip(CircleShape)
                .background(if (dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.055f))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = "v$moduleVersion",
                kind = CouiTextKind.GroupTitle,
                color = scheme.onSurface.copy(alpha = 0.65f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun LspStatusCard(
    summary: HomeStatusInfo.LspSummary,
    checking: Boolean,
    onRefresh: () -> Unit,
) {
    val scheme = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }

    val targetTint = when (summary.state) {
        HomeStatusInfo.LspState.ACTIVE -> StatusGreen
        HomeStatusInfo.LspState.NEEDS_RESTART, HomeStatusInfo.LspState.PARTIAL -> StatusAmber
        HomeStatusInfo.LspState.CHECKING -> scheme.accent
        HomeStatusInfo.LspState.INACTIVE -> if (dark) Color(0xFF9BA3B0) else Color(0xFF6B7485)
    }
    val tint by animateColorAsState(targetTint, tween(240), label = "lsp_tint")

    val titleRes = when (summary.state) {
        HomeStatusInfo.LspState.ACTIVE -> R.string.home_lsp_active
        HomeStatusInfo.LspState.NEEDS_RESTART -> R.string.home_lsp_needs_restart
        HomeStatusInfo.LspState.PARTIAL -> R.string.home_lsp_partial
        HomeStatusInfo.LspState.CHECKING -> R.string.home_lsp_checking
        HomeStatusInfo.LspState.INACTIVE -> R.string.home_lsp_inactive
    }
    val subtitleRes = when (summary.state) {
        HomeStatusInfo.LspState.ACTIVE ->
            if (summary.canvasOnDemand()) R.string.home_lsp_active_ondemand_desc
            else R.string.home_lsp_active_desc
        HomeStatusInfo.LspState.NEEDS_RESTART -> R.string.home_lsp_needs_restart_desc
        HomeStatusInfo.LspState.PARTIAL ->
            if (summary.canvasVersion.isEmpty() && summary.canvasProcess == HomeStatusInfo.CanvasProcess.RUNNING) {
                R.string.home_lsp_partial_canvas_desc
            } else {
                R.string.home_lsp_partial_desc
            }
        HomeStatusInfo.LspState.CHECKING -> R.string.home_lsp_checking_desc
        HomeStatusInfo.LspState.INACTIVE -> R.string.home_lsp_inactive_desc
    }

    val shape = RoundedCornerShape(22.dp)
    val cardColors = CouiPageDefaults.themeColors()
    val washAlpha = when (summary.state) {
        HomeStatusInfo.LspState.ACTIVE -> if (dark) 0.16f else 0.10f
        HomeStatusInfo.LspState.NEEDS_RESTART, HomeStatusInfo.LspState.PARTIAL -> if (dark) 0.16f else 0.10f
        HomeStatusInfo.LspState.CHECKING -> if (dark) 0.14f else 0.08f
        HomeStatusInfo.LspState.INACTIVE -> if (dark) 0.08f else 0.045f
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(shape)
            .background(cardColors.card)
            .background(
                Brush.linearGradient(
                    listOf(tint.copy(alpha = washAlpha), tint.copy(alpha = washAlpha * 0.25f)),
                ),
            )
            .border(
                width = 0.75.dp,
                color = tint.copy(alpha = if (dark) 0.28f else 0.22f),
                shape = shape,
            )
            .couiButtonFeedback(interactionSource = interaction, list = false)
            .clickable(interactionSource = interaction, indication = null) {
                view.performCouiHapticFeedback(CouiHapticFeedback.Switch)
                onRefresh()
            }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(tint.copy(alpha = if (dark) 0.22f else 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                LspStatusGlyph(
                    state = summary.state,
                    color = tint,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(titleRes),
                        kind = CouiTextKind.ItemTitle,
                        color = cardColors.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = stringResource(subtitleRes),
                    kind = CouiTextKind.ItemSummary,
                    color = cardColors.summary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(tint.copy(alpha = if (dark) 0.20f else 0.13f))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    text = stringResource(if (checking) R.string.home_checking_short else R.string.home_refresh),
                    kind = CouiTextKind.GroupTitle,
                    color = tint,
                    maxLines = 1,
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(scheme.onSurface.copy(alpha = if (dark) 0.10f else 0.07f)),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HostScopePill(
                label = stringResource(R.string.home_host_canvas),
                version = summary.canvasVersion,
                upToDate = summary.canvasUpToDate,
                onDemand = summary.canvasOnDemand(),
                missingWhileRunning = summary.canvasVersion.isEmpty() && summary.canvasProcess == HomeStatusInfo.CanvasProcess.RUNNING,
                checking = checking && summary.canvasVersion.isEmpty() && !summary.canvasOnDemand(),
                modifier = Modifier.weight(1f),
            )
            HostScopePill(
                label = stringResource(R.string.home_host_launcher),
                version = summary.launcherVersion,
                upToDate = summary.launcherUpToDate,
                onDemand = false,
                missingWhileRunning = false,
                checking = checking && summary.launcherVersion.isEmpty(),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun HostScopePill(
    label: String,
    version: String,
    upToDate: Boolean,
    onDemand: Boolean,
    missingWhileRunning: Boolean,
    checking: Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val dotColor = when {
        upToDate -> StatusGreen
        version.isNotEmpty() -> StatusAmber
        missingWhileRunning -> StatusAmber
        onDemand -> StatusGreen.copy(alpha = 0.72f)
        checking -> scheme.accent
        else -> scheme.onSurface.copy(alpha = 0.28f)
    }
    val subText = when {
        version.isNotEmpty() -> version
        missingWhileRunning -> stringResource(R.string.home_host_not_injected)
        onDemand -> stringResource(R.string.home_host_ondemand)
        checking -> stringResource(R.string.home_checking_short)
        else -> stringResource(R.string.home_host_unobserved)
    }
    val subColor = when {
        version.isNotEmpty() || missingWhileRunning -> dotColor
        onDemand -> scheme.onSurface.copy(alpha = 0.62f)
        else -> scheme.onSurface.copy(alpha = 0.48f)
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (dark) Color.White.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.65f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                kind = CouiTextKind.GroupTitle,
                color = scheme.onSurface.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subText,
                kind = CouiTextKind.GroupTitle,
                color = subColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RootStatusCard(
    status: RootStatus,
    resultText: String,
    checking: Boolean,
    onCheck: () -> Unit,
) {
    val scheme = CouiTheme.colorScheme
    val dark = CouiTheme.isDark
    val cardColors = CouiPageDefaults.themeColors()
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }

    val targetTint = when (status) {
        RootStatus.GRANTED -> StatusGreen
        RootStatus.DENIED, RootStatus.UNAVAILABLE, RootStatus.TIMEOUT, RootStatus.INTERRUPTED -> StatusRed
        RootStatus.IDLE, RootStatus.CHECKING -> scheme.accent
    }
    val tint by animateColorAsState(targetTint, tween(220), label = "root_tint")

    val subtitleRes = when (status) {
        RootStatus.GRANTED -> R.string.home_root_granted_desc
        RootStatus.DENIED -> R.string.home_root_denied_desc
        RootStatus.UNAVAILABLE -> R.string.home_root_unavailable_desc
        RootStatus.TIMEOUT -> R.string.home_root_timeout_desc
        RootStatus.INTERRUPTED -> R.string.home_root_interrupted_desc
        RootStatus.CHECKING -> R.string.home_root_checking_desc
        RootStatus.IDLE -> R.string.home_root_idle_desc
    }
    val chipLabel = when (status) {
        RootStatus.IDLE, RootStatus.CHECKING -> stringResource(R.string.root_checking)
        RootStatus.GRANTED -> stringResource(R.string.root_granted)
        else -> resultText.ifEmpty { stringResource(R.string.home_retry) }
    }
    val canRetry = !checking && status != RootStatus.GRANTED && status != RootStatus.IDLE

    val shape = RoundedCornerShape(20.dp)
    val baseModifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp)
        .clip(shape)
        .background(cardColors.card)
        .border(
            width = 0.75.dp,
            color = if (status == RootStatus.IDLE || status == RootStatus.CHECKING) {
                if (dark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.04f)
            } else {
                tint.copy(alpha = if (dark) 0.28f else 0.20f)
            },
            shape = shape,
        )
    val interactiveModifier = if (canRetry) {
        baseModifier
            .couiButtonFeedback(interactionSource = interaction, list = false)
            .clickable(interactionSource = interaction, indication = null) {
                view.performCouiHapticFeedback(CouiHapticFeedback.Switch)
                onCheck()
            }
    } else {
        baseModifier
    }
    Row(
        modifier = interactiveModifier.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(tint.copy(alpha = if (dark) 0.20f else 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            RootStatusGlyph(
                granted = status == RootStatus.GRANTED,
                color = tint,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(R.string.root_check),
                kind = CouiTextKind.ItemTitle,
                color = cardColors.title,
                maxLines = 1,
            )
            Text(
                text = stringResource(subtitleRes),
                kind = CouiTextKind.ItemSummary,
                color = cardColors.summary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(tint.copy(alpha = if (dark) 0.22f else 0.12f))
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text(
                text = chipLabel,
                kind = CouiTextKind.GroupTitle,
                color = tint,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DeviceInfoGroup(info: DeviceInfo) {
    Group(title = stringResource(R.string.home_device_info)) {
        DeviceInfoRow(
            title = stringResource(R.string.home_device_model),
            value = info.model,
        )
        Divider()
        DeviceInfoRow(
            title = stringResource(R.string.home_system_version),
            value = info.systemVersion,
            summary = info.systemBuild.takeIf { it.isNotEmpty() },
        )
        Divider()
        DeviceInfoRow(
            title = stringResource(R.string.home_launcher_version),
            value = info.launcherVersion,
        )
    }
}

@Composable
private fun DeviceInfoRow(
    title: String,
    value: String,
    summary: String? = null,
) {
    val colors = CouiPageDefaults.themeColors()
    Item(
        summary = summary?.let { detail ->
            {
                Text(
                    text = detail,
                    kind = CouiTextKind.ItemSummary,
                    color = colors.summary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        trailing = {
            Text(
                modifier = Modifier.padding(start = 12.dp).widthIn(max = 196.dp),
                text = value,
                kind = CouiTextKind.ItemValue,
                color = colors.summary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
    ) {
        Text(
            text = title,
            kind = CouiTextKind.ItemTitle,
            color = colors.title,
            maxLines = 1,
        )
    }
}

@Composable
private fun LspStatusGlyph(
    state: HomeStatusInfo.LspState,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val shield = Path().apply {
            moveTo(w * 0.50f, h * 0.08f)
            lineTo(w * 0.86f, h * 0.22f)
            lineTo(w * 0.86f, h * 0.50f)
            cubicTo(w * 0.86f, h * 0.72f, w * 0.68f, h * 0.86f, w * 0.50f, h * 0.93f)
            cubicTo(w * 0.32f, h * 0.86f, w * 0.14f, h * 0.72f, w * 0.14f, h * 0.50f)
            lineTo(w * 0.14f, h * 0.22f)
            close()
        }
        drawPath(shield, color = color, style = stroke)
        when (state) {
            HomeStatusInfo.LspState.ACTIVE -> {
                val check = Path().apply {
                    moveTo(w * 0.33f, h * 0.52f)
                    lineTo(w * 0.46f, h * 0.65f)
                    lineTo(w * 0.70f, h * 0.39f)
                }
                drawPath(check, color = color, style = stroke)
            }
            HomeStatusInfo.LspState.NEEDS_RESTART, HomeStatusInfo.LspState.PARTIAL -> {
                drawLine(color, Offset(w * 0.50f, h * 0.33f), Offset(w * 0.50f, h * 0.56f), stroke.width, StrokeCap.Round)
                drawCircle(color, radius = w * 0.055f, center = Offset(w * 0.50f, h * 0.69f))
            }
            HomeStatusInfo.LspState.CHECKING -> {
                drawCircle(color, radius = w * 0.06f, center = Offset(w * 0.35f, h * 0.52f))
                drawCircle(color, radius = w * 0.06f, center = Offset(w * 0.50f, h * 0.52f))
                drawCircle(color, radius = w * 0.06f, center = Offset(w * 0.65f, h * 0.52f))
            }
            HomeStatusInfo.LspState.INACTIVE -> {
                drawLine(color, Offset(w * 0.38f, h * 0.40f), Offset(w * 0.62f, h * 0.64f), stroke.width, StrokeCap.Round)
                drawLine(color, Offset(w * 0.62f, h * 0.40f), Offset(w * 0.38f, h * 0.64f), stroke.width, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun RootStatusGlyph(
    granted: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.10f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.10f, h * 0.14f),
            size = Size(w * 0.80f, h * 0.72f),
            cornerRadius = CornerRadius(w * 0.20f, w * 0.20f),
            style = stroke,
        )
        if (granted) {
            val check = Path().apply {
                moveTo(w * 0.31f, h * 0.51f)
                lineTo(w * 0.45f, h * 0.64f)
                lineTo(w * 0.70f, h * 0.38f)
            }
            drawPath(check, color = color, style = stroke)
        } else {
            // Crisp "#" superuser prompt glyph
            drawLine(color, Offset(w * 0.41f, h * 0.33f), Offset(w * 0.37f, h * 0.67f), stroke.width, StrokeCap.Round)
            drawLine(color, Offset(w * 0.63f, h * 0.33f), Offset(w * 0.59f, h * 0.67f), stroke.width, StrokeCap.Round)
            drawLine(color, Offset(w * 0.31f, h * 0.44f), Offset(w * 0.69f, h * 0.44f), stroke.width, StrokeCap.Round)
            drawLine(color, Offset(w * 0.29f, h * 0.57f), Offset(w * 0.67f, h * 0.57f), stroke.width, StrokeCap.Round)
        }
    }
}
