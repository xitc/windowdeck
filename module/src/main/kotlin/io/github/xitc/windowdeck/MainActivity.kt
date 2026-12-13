package io.github.xitc.windowdeck

import android.app.StatusBarManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private lateinit var components: Array<String>
    private lateinit var diagnostics: DiagnosticsSettings
    internal val labels = mutableStateListOf<String>()
    internal var mainPercent by mutableIntStateOf(0)
        private set
    internal var corner by mutableStateOf(false)
        private set
    internal var trapezoid by mutableStateOf(false)
        private set
    internal var originalPlus by mutableStateOf(false)
        private set
    internal var status by mutableStateOf("")
        private set
    internal var rootResult by mutableStateOf("")
        private set
    internal var rootStatus by mutableStateOf(RootStatus.IDLE)
        private set
    internal var checkingRoot by mutableStateOf(false)
        private set
    internal var lspSummary by mutableStateOf(
        HomeStatusInfo.evaluateLsp(
            HomeStatusInfo.buildVersion(Version.NAME, Version.CODE),
            "",
            "",
            true,
        ),
    )
        private set
    internal var checkingLsp by mutableStateOf(false)
        private set
    internal lateinit var deviceInfo: DeviceInfo
        private set
    internal var launching by mutableStateOf(false)
        private set
    private var wallpaperImporting = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lspProbeGeneration = 0
    private var lastLauncherProbe = ""
    private var lastCanvasProbe = ""
    private var canvasProcess = HomeStatusInfo.CanvasProcess.UNKNOWN

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        components = WorkbenchLaunch.selectedComponents(this)
        val preferences = getPreferences(MODE_PRIVATE)
        val defaults = listOf(R.string.slot_calculator, R.string.slot_system_settings)
        components.indices.forEach { slot ->
            val default = getString(defaults.getOrElse(slot) { R.string.slot_empty })
            labels.add(preferences.getString("label$slot", default) ?: default)
        }
        mainPercent = MainWindowSettings.local(this)
        corner = CornerEntrySettings.local(this)
        trapezoid = SideWindowSettings.local(this)
        originalPlus = preferences.getBoolean(HangPlace.PREF, HangPlace.DEFAULT)
        diagnostics = DiagnosticsSettings(this, savedInstanceState)
        deviceInfo = DeviceInfoReader.read(this)
        SettingsTheme.systemBars(this)
        setContent { WindowDeckSettings(this) }
        checkRoot()
        refreshLspStatus()
    }

    override fun onResume() {
        super.onResume()
        if (!checkingRoot && rootStatus != RootStatus.GRANTED) {
            checkRoot()
        } else if (rootStatus == RootStatus.GRANTED) {
            refreshCanvasProcessAsync()
        }
        refreshLspStatus()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private val chooseWallpaper = registerForActivityResult(ActivityResultContracts.OpenDocument()) { image ->
        if (image == null || wallpaperImporting) return@registerForActivityResult
        wallpaperImporting = true
        status = getString(R.string.wallpaper_saving)
        val app = applicationContext
        Thread({
            val outcome = try {
                WorkbenchWallpaper.importImage(app, image)
                R.string.wallpaper_saved
            } catch (_: Exception) {
                R.string.wallpaper_failed
            } catch (_: OutOfMemoryError) {
                R.string.wallpaper_failed
            }
            runOnUiThread {
                wallpaperImporting = false
                if (!isDestroyed) status = getString(outcome)
            }
        }, "WindowDeckWallpaperImport").start()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        diagnostics.save(outState)
    }

    @Deprecated("The existing diagnostics document request uses the Java settings helper.")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == DiagnosticsSettings.EXPORT_REQUEST) diagnostics.onResult(resultCode, data)
    }

    internal fun refreshLspStatus() {
        val generation = ++lspProbeGeneration
        checkingLsp = true
        lastLauncherProbe = ""
        lastCanvasProbe = ""
        val expected = deviceInfo.moduleVersion
        lspSummary = HomeStatusInfo.evaluateLsp(expected, "", "", canvasProcess, true)
        if (rootStatus == RootStatus.GRANTED) {
            refreshCanvasProcessAsync()
        }
        val session = try {
            HandoffDiagnostics.call(this, HandoffDiagnostics.LIVE_PROBE_START, null)
        } catch (_: Throwable) {
            null
        }
        if (session == null) {
            checkingLsp = false
            lspSummary = HomeStatusInfo.evaluateLsp(expected, "", "", canvasProcess, false)
            return
        }
        try {
            HandoffDiagnostics.requestVersions(this, session)
        } catch (_: Throwable) {
        }
        val checkpoints = longArrayOf(120L, 320L, 650L, 1000L)
        checkpoints.forEachIndexed { idx, delayMs ->
            val isFinal = idx == checkpoints.lastIndex
            mainHandler.postDelayed({
                if (isDestroyed || generation != lspProbeGeneration) return@postDelayed
                val reply = try {
                    HandoffDiagnostics.call(this, HandoffDiagnostics.LIVE_PROBE_READ, null)
                } catch (_: Throwable) {
                    null
                }
                val launcher = reply?.getString(HandoffDiagnostics.LIVE_LAUNCHER).orEmpty()
                val canvas = reply?.getString(HandoffDiagnostics.LIVE_CANVAS).orEmpty()
                lastLauncherProbe = launcher
                lastCanvasProbe = canvas
                val doneEarly = launcher.isNotEmpty() && (canvas.isNotEmpty() || canvasProcess == HomeStatusInfo.CanvasProcess.STOPPED)
                val stillChecking = !isFinal && !doneEarly
                lspSummary = HomeStatusInfo.evaluateLsp(expected, launcher, canvas, canvasProcess, stillChecking)
                if (!stillChecking) {
                    checkingLsp = false
                    lspProbeGeneration++
                }
            }, delayMs)
        }
    }

    private fun refreshCanvasProcessAsync() {
        Thread({
            val proc = probeCanvasProcessWithRoot()
            runOnUiThread {
                if (!isDestroyed && proc != HomeStatusInfo.CanvasProcess.UNKNOWN) {
                    canvasProcess = proc
                    lspSummary = HomeStatusInfo.evaluateLsp(
                        deviceInfo.moduleVersion,
                        lastLauncherProbe,
                        lastCanvasProbe,
                        canvasProcess,
                        checkingLsp,
                    )
                }
            }
        }, "WindowDeckCanvasProbe").start()
    }

    private fun probeCanvasProcessWithRoot(): HomeStatusInfo.CanvasProcess {
        var process: Process? = null
        return try {
            process = ProcessBuilder(
                "su",
                "-c",
                "if pidof com.oplus.pscanvas >/dev/null 2>&1; then echo UP; else echo DOWN; fi",
            ).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            if (!process.waitFor(5, TimeUnit.SECONDS) || process.exitValue() != 0) {
                HomeStatusInfo.CanvasProcess.UNKNOWN
            } else if (output.contains("UP")) {
                HomeStatusInfo.CanvasProcess.RUNNING
            } else {
                HomeStatusInfo.CanvasProcess.STOPPED
            }
        } catch (_: Throwable) {
            HomeStatusInfo.CanvasProcess.UNKNOWN
        } finally {
            if (process?.isAlive == true) process.destroyForcibly()
        }
    }

    internal fun checkRoot() {
        if (checkingRoot) return
        checkingRoot = true
        rootStatus = RootStatus.CHECKING
        rootResult = getString(R.string.root_checking)
        Thread({
            var process: Process? = null
            var observedCanvas = HomeStatusInfo.CanvasProcess.UNKNOWN
            val outcomeStatus = try {
                process = ProcessBuilder(
                    "su",
                    "-c",
                    "if [ \"\$(id -u)\" = 0 ]; then echo ROOT_OK; if pidof com.oplus.pscanvas >/dev/null 2>&1; then echo CANVAS_UP; else echo CANVAS_DOWN; fi; else exit 1; fi",
                ).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().use { it.readText() }
                when {
                    !process.waitFor(20, TimeUnit.SECONDS) -> RootStatus.TIMEOUT
                    process.exitValue() == 0 && output.contains("ROOT_OK") -> {
                        observedCanvas = when {
                            output.contains("CANVAS_UP") -> HomeStatusInfo.CanvasProcess.RUNNING
                            output.contains("CANVAS_DOWN") -> HomeStatusInfo.CanvasProcess.STOPPED
                            else -> HomeStatusInfo.CanvasProcess.UNKNOWN
                        }
                        RootStatus.GRANTED
                    }
                    else -> RootStatus.DENIED
                }
            } catch (_: IOException) {
                RootStatus.UNAVAILABLE
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                RootStatus.INTERRUPTED
            } finally {
                if (process?.isAlive == true) process.destroyForcibly()
            }
            val outcomeText = when (outcomeStatus) {
                RootStatus.GRANTED -> R.string.root_granted
                RootStatus.DENIED -> R.string.root_denied
                RootStatus.TIMEOUT -> R.string.root_timeout
                RootStatus.UNAVAILABLE -> R.string.root_unavailable
                RootStatus.INTERRUPTED -> R.string.root_interrupted
                RootStatus.CHECKING -> R.string.root_checking
                RootStatus.IDLE -> R.string.root_action
            }
            runOnUiThread {
                if (!isDestroyed) {
                    checkingRoot = false
                    rootStatus = outcomeStatus
                    rootResult = getString(outcomeText)
                    if (observedCanvas != HomeStatusInfo.CanvasProcess.UNKNOWN) {
                        canvasProcess = observedCanvas
                        lspSummary = HomeStatusInfo.evaluateLsp(
                            deviceInfo.moduleVersion,
                            lastLauncherProbe,
                            lastCanvasProbe,
                            canvasProcess,
                            checkingLsp,
                        )
                    }
                }
            }
        }, "WindowDeckRootCheck").start()
    }

    internal fun clearStatus() {
        status = ""
    }

    internal fun setCornerEntry(value: Boolean) {
        if (CornerEntrySettings.save(this, value)) corner = value
        else status = getString(R.string.corner_save_failed)
    }

    internal fun setSideTrapezoid(value: Boolean) {
        if (SideWindowSettings.save(this, value)) trapezoid = value
        else status = getString(R.string.trapezoid_save_failed)
    }

    internal fun setOriginalAdd(value: Boolean) {
        getPreferences(MODE_PRIVATE).edit().putBoolean(HangPlace.PREF, value).apply()
        originalPlus = value
    }

    internal fun canChangeWallpaper(): Boolean {
        if (wallpaperImporting) status = getString(R.string.wallpaper_saving)
        return !wallpaperImporting
    }

    internal fun pickWallpaper() {
        try {
            chooseWallpaper.launch(arrayOf("image/*"))
        } catch (_: ActivityNotFoundException) {
            status = getString(R.string.wallpaper_no_picker)
        }
    }

    internal fun restoreWallpaper() {
        val file = WorkbenchWallpaper.file(this)
        file.delete()
        val restored = !file.baseFile.exists()
        status = getString(if (restored) R.string.wallpaper_restored else R.string.wallpaper_restore_failed)
    }

    internal fun saveMainSize(percent: Int) {
        MainWindowSettings.saveLocal(this, percent)
        mainPercent = MainWindowSettings.local(this)
    }

    internal fun addWorkbenchTile() {
        val manager = getSystemService(StatusBarManager::class.java)
        if (manager == null) {
            status = getString(R.string.tile_manual)
            return
        }
        manager.requestAddTileService(
            ComponentName(this, WorkbenchTile::class.java), getText(R.string.workbench_tile_label),
            Icon.createWithResource(this, R.drawable.ic_workbench_tile), mainExecutor,
        ) { result ->
            when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> status = getString(R.string.tile_added)
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> status = getString(R.string.tile_present)
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> Unit
                else -> status = getString(R.string.tile_manual)
            }
        }
    }

    internal fun canClearSlot(slot: Int): Boolean = slot >= 2 && components[slot].isNotEmpty()

    internal fun clearSlot(slot: Int) {
        if (canClearSlot(slot)) savePick(slot, "", getString(R.string.slot_empty))
    }

    internal fun selectApp(slot: Int) {
        val excluded = components.mapIndexedNotNull { index, flat ->
            if (index == slot) return@mapIndexedNotNull null
            val (component, user) = WorkbenchLaunch.userPart(flat)
            ComponentName.unflattenFromString(component)?.let { "${it.packageName}/$user" }
        }.toSet()
        AppPicker.show(this, excluded) { component, label, user ->
            savePick(slot, WorkbenchLaunch.componentWithUser(component, user), label)
        }
    }

    private fun savePick(slot: Int, component: String, label: String) {
        components[slot] = component
        labels[slot] = label
        getPreferences(MODE_PRIVATE).edit().putString("component$slot", component)
            .putString("label$slot", label).apply()
    }

    internal fun canPinShortcut(): Boolean {
        val valid = ShortcutGroup.normalize(components) != null
        if (!valid) status = getString(R.string.shortcut_need_two_apps)
        return valid
    }

    internal fun shortcutComponents(): List<String> = components.toList()

    internal fun shortcutLabels(): List<String> = labels.toList()

    internal fun sideRightPreference(): Boolean =
        MainWindowSettings.readLayout(this).getBoolean(SideWindowSettings.RIGHT, false)

    internal fun pinDesktopShortcut(customName: String, layoutMode: Int) {
        val result = ShortcutIconRenderer.requestPin(
            this,
            components,
            labels.toTypedArray(),
            customName,
            layoutMode,
            sideRightPreference(),
        )
        status = getString(ShortcutPinActivity.pinMessageRes(result))
    }

    internal fun showVideoCompatibility() = NativeVideoSettings.show(this)
    internal fun startDiagnostics() = diagnostics.start()
    internal fun previewDiagnostics() = diagnostics.preview()

    internal fun launch(resume: Boolean) {
        if (launching) return
        val command = WorkbenchLaunch.command(components, trapezoid, resume)
        if (command == null) {
            status = WorkbenchLaunch.SELECT_APPS
            return
        }
        launching = true
        status = getString(R.string.workbench_launching)
        WorkbenchLaunch.send(command) { _, message ->
            if (!isDestroyed) {
                launching = false
                status = message
            }
        }
    }
}
