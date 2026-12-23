package com.media.companion

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * Opens the phone maker's own "auto-start / background activity" screen. Stock Android only
 * has the battery-optimisation switch; OPPO/ColorOS, Realme, Vivo, Xiaomi, Huawei and Samsung
 * ALSO keep a private list that freezes apps in the background even when that switch is on —
 * that list is the usual reason replies stop while "Battery Saver" is on.
 * Each screen has a different (undocumented) name, so we try the known ones and fall back to
 * this app's own settings page, where "Battery" / "Allow background activity" lives.
 */
object OemSettings {
    private val screens = listOf(
        // OPPO / Realme / OnePlus (ColorOS, realme UI)
        "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
        "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
        // Vivo / iQOO
        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
        // Xiaomi / Redmi / Poco
        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        // Huawei / Honor
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        // Samsung
        "com.samsung.android.lool" to "com.samsung.android.sm.battery.ui.BatteryActivity",
    )

    /** Opens the maker's auto-start screen if this phone has one; otherwise the app's settings page. */
    fun openAutoStartOrAppSettings(ctx: Context) {
        for ((pkg, cls) in screens) {
            val i = Intent().setComponent(ComponentName(pkg, cls)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                ctx.startActivity(i)
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            } catch (_: Exception) {
            }
        }
        openAppSettings(ctx)
    }

    fun openAppSettings(ctx: Context) {
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
