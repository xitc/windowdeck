package io.github.xitc.windowdeck

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

internal data class DeviceInfo(
    val model: String,
    val systemVersion: String,
    val systemBuild: String,
    val launcherVersion: String,
    val moduleVersion: String,
)

internal enum class RootStatus {
    IDLE,
    CHECKING,
    GRANTED,
    DENIED,
    UNAVAILABLE,
    TIMEOUT,
    INTERRUPTED,
}

internal object DeviceInfoReader {
    private const val COLOROS_LAUNCHER = "com.android.launcher"

    fun read(context: Context): DeviceInfo {
        val marketName = systemProp("ro.vendor.oplus.market.name")
            .ifEmpty { systemProp("ro.product.marketname") }
        val oplusDisplay = systemProp("ro.build.version.oplusrom.display")
        val oplusRom = systemProp("ro.build.version.oplusrom")
        val otaVersion = systemProp("ro.build.display.ota")

        val model = HomeStatusInfo.formatModel(marketName, Build.MODEL, Build.MANUFACTURER)
        val systemVersion = HomeStatusInfo.formatSystemVersion(
            oplusDisplay,
            oplusRom,
            Build.VERSION.RELEASE,
        )
        val systemBuild = HomeStatusInfo.formatSystemBuild(otaVersion, Build.DISPLAY)
        val launcherVersion = readLauncherVersion(context)
        val moduleVersion = HomeStatusInfo.buildVersion(Version.NAME, Version.CODE)
        return DeviceInfo(
            model = model,
            systemVersion = systemVersion,
            systemBuild = systemBuild,
            launcherVersion = launcherVersion,
            moduleVersion = moduleVersion,
        )
    }

    private fun readLauncherVersion(context: Context): String {
        val pm = context.packageManager
        val targetPackage = resolveLauncherPackage(pm)
        if (targetPackage != null) {
            try {
                val info = pm.getPackageInfo(targetPackage, PackageManager.PackageInfoFlags.of(0))
                return HomeStatusInfo.formatLauncherVersion(info.versionName, info.longVersionCode)
            } catch (_: PackageManager.NameNotFoundException) {
            } catch (_: Throwable) {
            }
        }
        return HomeStatusInfo.formatLauncherVersion(null, 0L)
    }

    private fun resolveLauncherPackage(pm: PackageManager): String? {
        try {
            pm.getPackageInfo(COLOROS_LAUNCHER, PackageManager.PackageInfoFlags.of(0))
            return COLOROS_LAUNCHER
        } catch (_: Throwable) {
        }
        return try {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            pm.resolveActivity(home, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
                ?.activityInfo?.packageName
        } catch (_: Throwable) {
            null
        }
    }

    private fun systemProp(key: String): String = try {
        val clazz = Class.forName("android.os.SystemProperties")
        val get = clazz.getMethod("get", String::class.java, String::class.java)
        (get.invoke(null, key, "") as? String)?.trim().orEmpty()
    } catch (_: Throwable) {
        ""
    }
}
