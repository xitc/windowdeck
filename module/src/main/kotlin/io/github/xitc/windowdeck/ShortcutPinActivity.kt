package io.github.xitc.windowdeck

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.itos.coui.theme.CouiTheme

/** Lightweight transparent COUI dialog Activity invoked from the live workbench menu. */
class ShortcutPinActivity : ComponentActivity() {
    private var dialogVisible by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val rawComponents = intent.getStringArrayExtra(ShortcutGroup.EXTRA_COMPONENTS)
        val normalized = ShortcutGroup.normalize(rawComponents)
        if (normalized == null) {
            Toast.makeText(this, R.string.shortcut_need_two_apps, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val rawLabels = intent.getStringArrayExtra(ShortcutGroup.EXTRA_LABELS)
        val alignedLabels = ShortcutGroup.alignLabels(rawComponents, rawLabels, normalized)
        val initialMode = ShortcutGroup.normalizeLayoutMode(
            intent.getIntExtra(ShortcutGroup.EXTRA_LAYOUT_MODE, PaneLayout.LEFT_RIGHT),
        )
        val sideRight = intent.getBooleanExtra(ShortcutGroup.EXTRA_SIDE_RIGHT, false)

        setContent {
            CouiTheme(darkTheme = isSystemInDarkTheme()) {
                Box(Modifier.fillMaxSize()) {
                    ShortcutPinDialog(
                        visible = dialogVisible,
                        components = normalized.toList(),
                        appLabels = alignedLabels.toList(),
                        initialLayoutMode = initialMode,
                        sideRight = sideRight,
                        onDismiss = {
                            dialogVisible = false
                            finish()
                        },
                        onConfirm = { customName, chosenMode ->
                            val result = ShortcutIconRenderer.requestPin(
                                this@ShortcutPinActivity,
                                normalized,
                                alignedLabels,
                                customName,
                                chosenMode,
                                sideRight,
                            )
                            Toast.makeText(
                                applicationContext,
                                pinMessageRes(result),
                                Toast.LENGTH_SHORT,
                            ).show()
                            dialogVisible = false
                            finish()
                        },
                    )
                }
            }
        }
    }

    override fun finish() {
        super.finish()
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
    }

    companion object {
        internal fun pinMessageRes(result: ShortcutIconRenderer.PinResult): Int = when (result) {
            ShortcutIconRenderer.PinResult.REQUESTED -> R.string.shortcut_pin_requested
            ShortcutIconRenderer.PinResult.UPDATED -> R.string.shortcut_pin_updated
            ShortcutIconRenderer.PinResult.UNSUPPORTED -> R.string.shortcut_pin_unsupported
            ShortcutIconRenderer.PinResult.INVALID -> R.string.shortcut_need_two_apps
            ShortcutIconRenderer.PinResult.FAILED -> R.string.shortcut_pin_failed
        }
    }
}
