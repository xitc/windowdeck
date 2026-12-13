package io.github.xitc.windowdeck

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.itos.coui.backdrop.couiBackdrop
import com.itos.coui.backdrop.rememberCouiBackdrop
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.Dialog
import com.itos.coui.effect.couiButtonFeedback
import com.itos.coui.input.CouiHapticFeedback
import com.itos.coui.input.performCouiHapticFeedback
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider
import com.itos.coui.layout.Group
import com.itos.coui.layout.Item
import com.itos.coui.slider.Slider
import com.itos.coui.switch.Switch
import kotlin.math.roundToInt
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text
import com.itos.coui.theme.CouiTheme
import kotlinx.coroutines.delay

@Composable
internal fun WindowDeckSettings(activity: MainActivity, modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    CouiTheme(darkTheme = dark) {
        var page by rememberSaveable { mutableIntStateOf(0) }
        var showWallpaper by remember { mutableStateOf(false) }
        var showSize by remember { mutableStateOf(false) }
        var draftSize by remember { mutableIntStateOf(activity.mainPercent) }
        var slotMenu by remember { mutableIntStateOf(-1) }
        var showSlotMenu by remember { mutableStateOf(false) }
        var showShortcutPin by remember { mutableStateOf(false) }
        val homeScroll = rememberLazyListState()
        val settingsScroll = rememberLazyListState()
        val background = CouiPageDefaults.themeColors().background
        val backdrop = rememberCouiBackdrop { drawRect(background); drawContent() }
        BackHandler(enabled = page == 1) { page = 0 }
        Box(modifier.fillMaxSize().background(background).windowInsetsPadding(WindowInsets.safeDrawing)) {
            val pageModifier = Modifier.fillMaxSize().couiBackdrop(backdrop)
            val padding = PaddingValues(top = 18.dp, bottom = 92.dp)
            if (page == 0) {
                HomeTab(
                    activity = activity,
                    state = homeScroll,
                    contentPadding = padding,
                    modifier = pageModifier,
                )
            } else {
                LazyColumn(pageModifier, state = settingsScroll, contentPadding = padding) {
                    item { PageHeading(R.string.settings_tab) }
                    item {
                        WorkbenchGroup(
                            activity,
                            onWallpaper = { showWallpaper = activity.canChangeWallpaper() },
                            onSize = {
                                draftSize = activity.mainPercent
                                showSize = true
                            },
                            onPinShortcut = {
                                if (activity.canPinShortcut()) showShortcutPin = true
                            },
                        )
                    }
                    item { SideGroup(activity) }
                    item {
                        Group(title = stringResource(R.string.settings_apps)) {
                            activity.labels.forEachIndexed { slot, label ->
                                if (slot > 0) Divider()
                                val title = if (slot == 0) stringResource(R.string.slot_main)
                                    else stringResource(R.string.slot_side, slot)
                                PreferenceItem(title, value = label) {
                                    if (activity.canClearSlot(slot)) {
                                        slotMenu = slot
                                        showSlotMenu = true
                                    } else activity.selectApp(slot)
                                }
                            }
                        }
                    }
                    item {
                        Group(title = stringResource(R.string.settings_compatibility)) {
                            SettingsItem(R.string.settings_video,
                                onClick = activity::showVideoCompatibility)
                        }
                    }
                    item {
                        Group(title = stringResource(R.string.settings_diagnostics)) {
                            SettingsItem(R.string.settings_diagnostics_start,
                                onClick = activity::startDiagnostics)
                            Divider()
                            SettingsItem(R.string.settings_diagnostics_stop,
                                onClick = activity::previewDiagnostics)
                        }
                    }
                }
            }
            val status = activity.status
            LaunchedEffect(status, activity.launching) {
                if (status.isNotEmpty() && !activity.launching) {
                    delay(5500)
                    activity.clearStatus()
                }
            }
            if (page == 1 && status.isNotEmpty()) {
                val colors = CouiPageDefaults.themeColors()
                Box(
                    Modifier.align(Alignment.BottomCenter).padding(start = 20.dp, end = 20.dp, bottom = 82.dp)
                        .background(colors.card, CouiPageDefaults.shape).padding(12.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    Text(text = status, kind = CouiTextKind.ItemSummary)
                }
            }
            WindowDeckBottomBar(page, { page = it }, backdrop, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
        }
        SettingsDialogs(
            activity, showWallpaper, { showWallpaper = false },
            showSize, { showSize = false }, draftSize, { draftSize = it },
            slotMenu, showSlotMenu, { showSlotMenu = false },
            showShortcutPin, { showShortcutPin = false },
        )
    }
}

@Composable
private fun PageHeading(title: Int) {
    Text(
        modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() },
        text = stringResource(title),
        kind = CouiTextKind.HomeTitle,
    )
}

@Composable
private fun WorkbenchGroup(
    activity: MainActivity,
    onWallpaper: () -> Unit,
    onSize: () -> Unit,
    onPinShortcut: () -> Unit,
) {
    Group(title = stringResource(R.string.settings_workbench)) {
        SettingsItem(R.string.wallpaper, onClick = onWallpaper)
        Divider()
        SettingsItem(R.string.settings_size,
            value = stringResource(R.string.settings_percent, activity.mainPercent), onClick = onSize)
        Divider()
        SettingsToggle(R.string.settings_corner, activity.corner, activity::setCornerEntry)
        Divider()
        SettingsItem(R.string.workbench_resume, enabled = !activity.launching) {
            activity.launch(resume = true)
        }
        Divider()
        SettingsItem(R.string.tile_add, onClick = activity::addWorkbenchTile)
        Divider()
        SettingsItem(R.string.shortcut_add, onClick = onPinShortcut)
        Divider()
        SettingsItem(R.string.workbench_start, enabled = !activity.launching) {
            activity.launch(resume = false)
        }
    }
}

@Composable
private fun SideGroup(activity: MainActivity) {
    Group(title = stringResource(R.string.settings_side)) {
        SettingsToggle(R.string.settings_trapezoid,
            activity.trapezoid, activity::setSideTrapezoid)
        Divider()
        SettingsToggle(R.string.settings_original_add,
            activity.originalPlus, activity::setOriginalAdd)
    }
}

@Composable
private fun SettingsItem(
    title: Int,
    value: String? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    PreferenceItem(
        stringResource(title), value, enabled, onClick,
    )
}

@Composable
private fun PreferenceItem(
    title: String,
    value: String? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val colors = CouiPageDefaults.themeColors()
    Item(
        enabled = enabled,
        onClick = onClick,
        trailing = {
            if (value != null) {
                Text(
                    modifier = Modifier.padding(start = 12.dp).widthIn(max = 136.dp),
                    text = value,
                    kind = CouiTextKind.ItemValue,
                    color = if (enabled) colors.accent else colors.summary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    ) {
        Text(text = title, kind = CouiTextKind.ItemTitle, color = if (enabled) colors.title else colors.disabled)
    }
}

@Composable
private fun SettingsToggle(title: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    val view = LocalView.current
    val interaction = remember { MutableInteractionSource() }
    Item(
        modifier = Modifier.couiButtonFeedback(interactionSource = interaction, list = true)
            .toggleable(checked, interaction, indication = null, role = Role.Switch) {
                view.performCouiHapticFeedback(CouiHapticFeedback.Switch)
                onChange(it)
            },
        trailing = {
            Switch(checked = checked, onCheckedChange = null, onDragCheckedChange = onChange,
                interactionSource = interaction)
        },
    ) {
        Text(text = stringResource(title), kind = CouiTextKind.ItemTitle)
    }
}

@Composable
private fun SettingsDialogs(
    activity: MainActivity,
    showWallpaper: Boolean,
    closeWallpaper: () -> Unit,
    showSize: Boolean,
    closeSize: () -> Unit,
    draftSize: Int,
    updateSize: (Int) -> Unit,
    slot: Int,
    showSlot: Boolean,
    closeSlot: () -> Unit,
    showShortcutPin: Boolean,
    closeShortcutPin: () -> Unit,
) {
    val cancel = stringResource(R.string.settings_cancel)
    Dialog(
        visible = showWallpaper,
        title = stringResource(R.string.wallpaper),
        onDismissRequest = closeWallpaper,
        confirmAction = CouiDialogAction(stringResource(R.string.wallpaper_choose), {
            closeWallpaper()
            activity.pickWallpaper()
        }, style = CouiDialogActionStyle.Primary),
        neutralAction = CouiDialogAction(stringResource(R.string.wallpaper_restore), {
            closeWallpaper()
            activity.restoreWallpaper()
        }),
        dismissAction = CouiDialogAction(cancel, closeWallpaper),
    )

    val sizeTitle = stringResource(R.string.settings_size)
    Dialog(
        visible = showSize,
        title = sizeTitle,
        message = stringResource(R.string.settings_size_detail),
        onDismissRequest = closeSize,
        actionRows = listOf(
            listOf(CouiDialogAction(stringResource(R.string.settings_reset), {
                updateSize(CardLayout.MAIN_DEFAULT_PERCENT)
            })),
            listOf(
                CouiDialogAction(cancel, closeSize),
                CouiDialogAction(stringResource(R.string.settings_save), {
                    activity.saveMainSize(draftSize)
                    closeSize()
                }, style = CouiDialogActionStyle.Primary),
            ),
        ),
    ) {
        Text(text = stringResource(R.string.settings_percent, draftSize), kind = CouiTextKind.ItemValue)
        Slider(
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = sizeTitle },
            value = draftSize.toFloat(),
            onValueChange = { updateSize(it.roundToInt()) },
            valueRange = CardLayout.MAIN_MIN_PERCENT.toFloat()..CardLayout.MAIN_MAX_PERCENT.toFloat(),
            steps = CardLayout.MAIN_MAX_PERCENT - CardLayout.MAIN_MIN_PERCENT - 1,
        )
    }

    if (slot >= 0) {
        Dialog(
            visible = showSlot,
            title = stringResource(R.string.slot_menu, slot + 1),
            onDismissRequest = closeSlot,
            confirmAction = CouiDialogAction(stringResource(R.string.slot_replace), {
                closeSlot()
                activity.selectApp(slot)
            }, style = CouiDialogActionStyle.Primary),
            dismissAction = CouiDialogAction(cancel, closeSlot),
            neutralAction = CouiDialogAction(stringResource(R.string.slot_remove), {
                closeSlot()
                activity.clearSlot(slot)
            }),
        )
    }

    ShortcutPinDialog(
        visible = showShortcutPin,
        components = activity.shortcutComponents(),
        appLabels = activity.shortcutLabels(),
        initialLayoutMode = PaneLayout.LEFT_RIGHT,
        sideRight = activity.sideRightPreference(),
        onDismiss = closeShortcutPin,
        onConfirm = { customName, chosenMode ->
            closeShortcutPin()
            activity.pinDesktopShortcut(customName, chosenMode)
        },
    )
}
