package com.emux.core

import android.content.Context
import android.os.Build

/**
 * v0.2.143: Android 12+'s PHANTOM PROCESS KILLER.
 *
 * Android 12 (API 31) started SIGKILLing the child processes apps fork once
 * more than 32 of them exist - 32 for ALL apps combined, not per app - and
 * the foreground app is not exempt. Within one app the OLDEST children die
 * first. Every Linux process EmuX runs is such a child (proot tracers and
 * every tracee: Xvfb, the session manager, the panel, each Firefox content
 * process). A full Xfce session already sits near the limit, so opening
 * Firefox (8-12 more processes) killed the oldest ones - the desktop's proot
 * tracer and Xvfb - every time. That is the "opening Firefox kills the
 * desktop" field report; the Android low-memory killer cannot do this (it
 * kills whole apps, never one child), which is why v0.2.142's memory
 * hardening did not stop it.
 *
 * An unprivileged app cannot lift the limit itself. This object detects it,
 * explains the one-time fix (a developer option on Android 14+, adb on
 * 12/13) and applies it when root is available.
 *
 * References: AOSP PhantomProcessList; agnostic-apollo, "Phantom, Cached And
 * Empty Processes" (Android-Docs).
 */
object PhantomProcs {

    /** The setting Android 12L+ reads (FeatureFlagUtils). */
    private const val MONITOR_KEY = "settings_enable_monitor_phantom_procs"

    /** The killer exists from Android 12 (API 31). */
    fun applies(): Boolean = Build.VERSION.SDK_INT >= 31

    /**
     * true = the monitor is OFF (nothing gets killed), false = ON (the default),
     * null = cannot tell: Android 12 itself has no switch, only the
     * device_config limit, which apps may not read.
     */
    fun monitorDisabled(ctx: Context): Boolean? {
        if (!applies()) return true
        if (Build.VERSION.SDK_INT < 32) return null
        val v = runCatching {
            android.provider.Settings.Global.getString(ctx.contentResolver, MONITOR_KEY)
        }.getOrNull()?.trim()?.lowercase()
        return v == "false" || v == "0"
    }

    /** True when Android may kill EmuX's Linux processes. */
    fun mayKill(ctx: Context): Boolean = applies() && monitorDisabled(ctx) != true

    /**
     * EmuX's own child processes right now (same uid, not an app process).
     * The limit counts every app's children together, so this is a lower
     * bound on what Android sees.
     */
    fun childCount(): Int = runCatching {
        val me = android.os.Process.myPid()
        val uid = android.os.Process.myUid().toString()
        var n = 0
        java.io.File("/proc").listFiles()?.forEach { d ->
            val pid = d.name.toIntOrNull() ?: return@forEach
            if (pid == me) return@forEach
            val st = runCatching { java.io.File(d, "status").readText() }.getOrNull() ?: return@forEach
            val uidLine = st.lineSequence().firstOrNull { it.startsWith("Uid:") } ?: return@forEach
            if (uidLine.split(Regex("\\s+")).getOrNull(1) != uid) return@forEach
            // App processes (":crash" etc.) are not phantom processes.
            val cmd = runCatching { java.io.File(d, "cmdline").readText() }.getOrDefault("")
            if (cmd.startsWith("com.emux")) return@forEach
            n++
        }
        n
    }.getOrDefault(-1)

    /** One-line status for the desktop history and Settings. */
    fun statusLine(ctx: Context): String {
        if (!applies()) return "Android ${Build.VERSION.RELEASE}: no child-process limit"
        val n = childCount()
        val count = if (n >= 0) "EmuX runs $n Linux processes" else "process count unavailable"
        return when (monitorDisabled(ctx)) {
            true -> "child-process limit OFF ($count)"
            false -> "child-process limit ON: Android kills Linux processes past 32 in total ($count)"
            null -> "child-process limit probably ON (Android 12 cannot be checked; $count)"
        }
    }

    /** ADB commands that lift the limit on this Android version. */
    fun adbCommands(): String = if (Build.VERSION.SDK_INT >= 32)
        "adb shell \"settings put global $MONITOR_KEY false\""
    else
        "adb shell \"/system/bin/device_config set_sync_disabled_for_tests persistent\"\n" +
            "adb shell \"/system/bin/device_config put activity_manager max_phantom_processes 2147483647\""

    /** What the user should do, for this Android version. */
    fun advice(): String {
        val sb = StringBuilder()
        sb.append("Android 12 and newer kill the Linux processes apps start once there are more than ")
            .append("32 of them across all apps. A desktop plus Firefox goes past that, and Android then ")
            .append("kills the oldest ones: the X server and the desktop session.\n\n")
        if (Build.VERSION.SDK_INT >= 34) {
            sb.append("Fix (once): Settings > System > Developer options > turn on ")
                .append("\"Disable child process restrictions\". It switches back on if you turn ")
                .append("Developer options off.\n\nOr from a computer with adb:\n")
        } else {
            sb.append("Fix (once), from a computer with adb (USB or wireless debugging):\n")
        }
        sb.append(adbCommands())
        sb.append("\n\nWith root, EmuX can apply it for you.")
        return sb.toString()
    }

    /** Lift the limit with su. Returns true when the commands ran. */
    suspend fun disableWithRoot(root: RootManager): Boolean {
        if (root.mode == RootMode.NONE) return false
        var ok = false
        if (Build.VERSION.SDK_INT >= 32) {
            ok = root.su("settings put global $MONITOR_KEY false") != null
        }
        val a = root.su("/system/bin/device_config set_sync_disabled_for_tests persistent")
        val b = root.su("/system/bin/device_config put activity_manager max_phantom_processes 2147483647")
        return ok || (a != null && b != null)
    }
}
