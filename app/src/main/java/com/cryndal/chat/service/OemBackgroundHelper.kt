/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.cryndal.chat.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

data class OemBackgroundGuidance(
    val brandLabel: String,
    val title: String,
    val instructions: String,
    val hasDedicatedAutoStart: Boolean
)

/**
 * Detects aggressive OEM Android skins (especially Transsion: Infinix XOS, itel OS, Tecno HiOS)
 * and provides direct 1-tap battery exemption & Auto-Start / Phone Master settings launchers.
 */
object OemBackgroundHelper {

    private val manufacturer: String
        get() = (Build.MANUFACTURER ?: "").lowercase()

    private val brand: String
        get() = (Build.BRAND ?: "").lowercase()

    private val display: String
        get() = (Build.DISPLAY ?: "").lowercase()

    fun isTranssion(): Boolean {
        return manufacturer.contains("infinix") ||
            manufacturer.contains("itel") ||
            manufacturer.contains("tecno") ||
            manufacturer.contains("transsion") ||
            brand.contains("infinix") ||
            brand.contains("itel") ||
            brand.contains("tecno") ||
            display.contains("xos") ||
            display.contains("hios") ||
            display.contains("itel")
    }

    private fun isXiaomi(): Boolean =
        manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco")

    private fun isOppoRealme(): Boolean =
        manufacturer.contains("oppo") || manufacturer.contains("realme") || manufacturer.contains("oneplus")

    private fun isVivo(): Boolean =
        manufacturer.contains("vivo") || manufacturer.contains("iqoo")

    private fun isHuawei(): Boolean =
        manufacturer.contains("huawei") || manufacturer.contains("honor")

    private fun isSamsung(): Boolean =
        manufacturer.contains("samsung")

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
    }

    fun getGuidance(context: Context): OemBackgroundGuidance {
        return when {
            isTranssion() -> OemBackgroundGuidance(
                brandLabel = "Infinix XOS / itel OS / Tecno HiOS",
                title = "Fix XOS / itel OS / HiOS Background Killing",
                instructions = "1. Tap 'Allow Unrestricted Battery' below.\n" +
                    "2. Tap 'Auto-Start Settings' → enable Cryndal Chat in Auto-start / App Freeze / Phone Master.\n" +
                    "3. In Recents screen, tap Cryndal Chat's lock icon so swiping Clear All won't stop it.",
                hasDedicatedAutoStart = hasResolvableAutoStartIntent(context)
            )
            isXiaomi() -> OemBackgroundGuidance(
                brandLabel = "Xiaomi / Redmi / POCO",
                title = "Fix MIUI / HyperOS Background Killing",
                instructions = "1. Set Battery Saver to 'No restrictions'.\n" +
                    "2. Enable 'Autostart' for Cryndal Chat.\n" +
                    "3. Lock Cryndal Chat in Recents to prevent clearing.",
                hasDedicatedAutoStart = hasResolvableAutoStartIntent(context)
            )
            isOppoRealme() -> OemBackgroundGuidance(
                brandLabel = "OPPO / Realme / OnePlus",
                title = "Fix ColorOS / OxygenOS Background Killing",
                instructions = "1. Allow 'Background activity' and turn off battery optimization.\n" +
                    "2. Enable 'Auto-launch' / 'Allow background running'.\n" +
                    "3. Lock Cryndal Chat in Recents.",
                hasDedicatedAutoStart = hasResolvableAutoStartIntent(context)
            )
            isVivo() -> OemBackgroundGuidance(
                brandLabel = "Vivo / iQOO",
                title = "Fix Funtouch / OriginOS Background Killing",
                instructions = "1. Enable 'High background power consumption'.\n" +
                    "2. Enable 'Autostart' for Cryndal Chat.\n" +
                    "3. Lock Cryndal Chat in Recents.",
                hasDedicatedAutoStart = hasResolvableAutoStartIntent(context)
            )
            isHuawei() -> OemBackgroundGuidance(
                brandLabel = "Huawei / Honor",
                title = "Fix EMUI / MagicOS Background Killing",
                instructions = "1. Set App Launch to 'Manage manually' and enable Auto-launch, Secondary launch & Run in background.\n" +
                    "2. Lock Cryndal Chat in Recents.",
                hasDedicatedAutoStart = hasResolvableAutoStartIntent(context)
            )
            isSamsung() -> OemBackgroundGuidance(
                brandLabel = "Samsung One UI",
                title = "Fix One UI Background Sleeping",
                instructions = "1. Set Battery usage to 'Unrestricted'.\n" +
                    "2. Add Cryndal Chat to 'Never sleeping apps' in Device Care.\n" +
                    "3. Lock Cryndal Chat in Recents.",
                hasDedicatedAutoStart = hasResolvableAutoStartIntent(context)
            )
            else -> OemBackgroundGuidance(
                brandLabel = Build.MANUFACTURER?.replaceFirstChar { it.uppercase() } ?: "Android",
                title = "Keep Cryndal Running in Background",
                instructions = "Set Battery usage to 'Unrestricted' and lock Cryndal Chat in Recents so calls & messages arrive reliably.",
                hasDedicatedAutoStart = hasResolvableAutoStartIntent(context)
            )
        }
    }

    fun requestIgnoreBatteryOptimization(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            openAppDetails(context)
            return
        }
        val pkgUri = Uri.fromParts("package", context.packageName, null)
        val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching { context.startActivity(directIntent) }.isSuccess
        if (!launched) {
            val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(listIntent) }.isFailure) {
                openAppDetails(context)
            }
        }
    }

    fun openAutoStartSettings(context: Context) {
        for (intent in candidateAutoStartIntents()) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (intent.resolveActivity(context.packageManager) != null) {
                if (runCatching { context.startActivity(intent) }.isSuccess) return
            }
        }
        openAppDetails(context)
    }

    fun openAppDetails(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun hasResolvableAutoStartIntent(context: Context): Boolean {
        return candidateAutoStartIntents().any { it.resolveActivity(context.packageManager) != null }
    }

    private fun candidateAutoStartIntents(): List<Intent> = listOf(
        // Transsion (Infinix XOS, itel OS, Tecno HiOS)
        componentIntent("com.transsion.phonemaster", "com.cyin.himgr.autostart.AutoStartActivity"),
        componentIntent("com.transsion.phonemaster", "com.transsion.phonemaster.MainActivity"),
        componentIntent("com.transsion.power", "com.transsion.power.ui.activity.PowerSavingActivity"),
        componentIntent("com.itel.autobootmanager", "com.itel.autobootmanager.activity.AutoBootManagerActivity"),
        componentIntent("com.cyin.himgr", "com.cyin.himgr.autostart.AutoStartActivity"),
        // Xiaomi / Redmi / POCO
        componentIntent("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        componentIntent("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
        // OPPO / Realme / OnePlus
        componentIntent("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
        componentIntent("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
        componentIntent("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
        componentIntent("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
        // Vivo / iQOO
        componentIntent("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
        componentIntent("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
        // Huawei / Honor
        componentIntent("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        componentIntent("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"),
        // Samsung Device Care
        componentIntent("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"),
        componentIntent("com.samsung.android.sm", "com.samsung.android.sm.ui.battery.BatteryActivity")
    )

    private fun componentIntent(pkg: String, cls: String): Intent =
        Intent().setComponent(ComponentName(pkg, cls))
}
