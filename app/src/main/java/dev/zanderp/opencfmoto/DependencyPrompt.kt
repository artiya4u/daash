// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

/**
 * Lists what OpenCfMoto needs and offers Install / Grant / Settings actions.
 *
 * Kept deliberately light on launch: we must not block auto-connect or reconnect just because
 * Camera isn't granted (only needed to scan a new QR). Wi‑Fi-off is handled by [WifiGate], not here.
 */
object DependencyPrompt {

    private const val REQ_PERMS = 91
    @Volatile private var shownThisProcess = false

    data class Issue(
        val id: String,
        val title: String,
        val detail: String,
        val required: Boolean,
        val action: Action,
    )

    enum class Action {
        INSTALL_ANDROID_AUTO,
        INSTALL_PLAY_SERVICES,
        GRANT_PERMISSIONS,
        ENABLE_WIFI,
        OPEN_OVERLAY,
        OPEN_SETUP,
    }

    fun audit(ctx: android.content.Context, forScan: Boolean = false): List<Issue> = buildList {
        if (!SetupHelper.isAndroidAutoInstalled(ctx)) {
            add(
                Issue(
                    id = "aa",
                    title = "Google Android Auto",
                    detail = "Shows Google Maps and your music on the dash. Install it from the Play Store.",
                    required = true,
                    action = Action.INSTALL_ANDROID_AUTO,
                ),
            )
        }
        if (!SetupHelper.isPlayServicesPresent(ctx)) {
            add(
                Issue(
                    id = "gms",
                    title = "Google Play services",
                    detail = "Android Auto needs them. Install or update them from the Play Store.",
                    required = true,
                    action = Action.INSTALL_PLAY_SERVICES,
                ),
            )
        }
        val missingPerms = SetupHelper.missingConnectPermissions(ctx).toMutableList()
        if (forScan || !BikeMemory.hasSaved(ctx)) {
            missingPerms += SetupHelper.missingScanPermissions(ctx)
        }
        val missing = missingPerms.distinct()
        if (missing.isNotEmpty()) {
            add(
                Issue(
                    id = "perms",
                    title = "App permissions",
                    detail = "Still needed: ${missing.joinToString(", ") { permLabel(it) }}.",
                    required = true,
                    action = Action.GRANT_PERMISSIONS,
                ),
            )
        }
        // Wi‑Fi is advisory here only — [WifiGate] already prompts when Connect actually runs.
        if (!WifiGate.isWifiEnabled(ctx)) {
            add(
                Issue(
                    id = "wifi",
                    title = "Your phone's Wi‑Fi is off",
                    detail = "The app connects to the bike over Wi‑Fi. Turn it on first.",
                    required = false,
                    action = Action.ENABLE_WIFI,
                ),
            )
        }
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            add(
                Issue(
                    id = "mic",
                    title = "Microphone (optional)",
                    detail = "For voice commands. You can allow it later.",
                    required = false,
                    action = Action.GRANT_PERMISSIONS,
                ),
            )
        }
        if (!SetupHelper.canAutoResume(ctx)) {
            add(
                Issue(
                    id = "overlay",
                    title = "Display over other apps (optional)",
                    detail = "Lets the app bring Android Auto back after a long stop by itself.",
                    required = false,
                    action = Action.OPEN_OVERLAY,
                ),
            )
        }
    }

    fun requiredMissing(ctx: android.content.Context, forScan: Boolean = false): List<Issue> =
        audit(ctx, forScan).filter { it.required }

    /**
     * Soft launch hint — only for hard blockers (AA / Play services), and never while a connect
     * is already starting. Permissions are handled on Connect / Scan so we don't race auto-connect.
     */
    fun showOnLaunchIfNeeded(activity: Activity): Boolean {
        if (shownThisProcess) return false
        if (ConnectionState.phase.busy) return false
        val missing = requiredMissing(activity, forScan = false).filter {
            it.action == Action.INSTALL_ANDROID_AUTO || it.action == Action.INSTALL_PLAY_SERVICES
        }
        if (missing.isEmpty()) return false
        shownThisProcess = true
        show(activity, missing, alsoOptional = false)
        return true
    }

    /** Block Connect / Scan when something truly required is missing. */
    fun showForConnect(activity: Activity, forScan: Boolean = false): Boolean {
        val missing = requiredMissing(activity, forScan)
        if (missing.isEmpty()) return false
        show(activity, missing, alsoOptional = false)
        return true
    }

    private fun show(activity: Activity, required: List<Issue>, alsoOptional: Boolean) {
        val optional = if (alsoOptional) {
            audit(activity).filter { !it.required }
        } else {
            emptyList()
        }
        val body = buildString {
            append("Before you can connect to the bike, this phone needs:\n")
            for (issue in required) {
                append("\n• ").append(issue.title)
                append("\n  ").append(issue.detail)
            }
            if (optional.isNotEmpty()) {
                append("\n\nRecommended:")
                for (issue in optional) {
                    append("\n• ").append(issue.title)
                    append("\n  ").append(issue.detail)
                }
            }
        }
        val primary = required.firstOrNull() ?: optional.firstOrNull()
        val positiveLabel = when (primary?.action) {
            Action.INSTALL_ANDROID_AUTO -> "Install Android Auto"
            Action.INSTALL_PLAY_SERVICES -> "Install Play services"
            Action.GRANT_PERMISSIONS -> "Grant permissions"
            Action.ENABLE_WIFI -> "Wi‑Fi settings"
            Action.OPEN_OVERLAY -> "Open settings"
            Action.OPEN_SETUP, null -> "Open Settings"
        }
        try {
            AlertDialog.Builder(activity)
                .setTitle("Almost ready")
                .setMessage(body)
                .setPositiveButton(positiveLabel) { _, _ ->
                    primary?.let { fix(activity, it) } ?: MainActivity.open(activity, MainActivity.Tab.SETTINGS)
                }
                .setNeutralButton("Open Settings") { _, _ -> MainActivity.open(activity, MainActivity.Tab.SETTINGS) }
                .setNegativeButton("Later", null)
                .show()
        } catch (e: Exception) {
            LogBus.log("[deps] dialog failed: $e")
            Toast.makeText(activity, "Finish the steps in Settings → Get started", Toast.LENGTH_LONG).show()
            MainActivity.open(activity, MainActivity.Tab.SETTINGS)
        }
    }

    fun fix(activity: Activity, issue: Issue) {
        when (issue.action) {
            Action.INSTALL_ANDROID_AUTO -> openPlay(activity, SetupHelper.GEARHEAD_PACKAGE)
            Action.INSTALL_PLAY_SERVICES -> openPlay(activity, SetupHelper.PLAY_SERVICES_PACKAGE)
            Action.GRANT_PERMISSIONS -> {
                val mic = Manifest.permission.RECORD_AUDIO
                val needMic = ContextCompat.checkSelfPermission(activity, mic) !=
                    PackageManager.PERMISSION_GRANTED
                val missing = (
                    SetupHelper.missingConnectPermissions(activity) +
                        SetupHelper.missingScanPermissions(activity) +
                        if (needMic) listOf(mic) else emptyList()
                    ).distinct()
                if (missing.isEmpty()) {
                    openAppSettings(activity)
                } else {
                    ActivityCompat.requestPermissions(activity, missing.toTypedArray(), REQ_PERMS)
                }
            }
            Action.ENABLE_WIFI -> WifiGate.openWifiSettings(activity)
            Action.OPEN_OVERLAY -> openOverlaySettings(activity)
            Action.OPEN_SETUP -> MainActivity.open(activity, MainActivity.Tab.SETTINGS)
        }
    }

    private fun permLabel(perm: String): String = when (perm) {
        Manifest.permission.CAMERA -> "Camera (to scan the QR code)"
        Manifest.permission.ACCESS_FINE_LOCATION -> "Location (to join the bike's Wi‑Fi)"
        Manifest.permission.POST_NOTIFICATIONS -> "Notifications"
        Manifest.permission.RECORD_AUDIO -> "Microphone"
        else -> perm.substringAfterLast('.')
    }

    private fun openPlay(activity: Activity, pkg: String) {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))
        try {
            activity.startActivity(market)
        } catch (_: Exception) {
            try {
                activity.startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=$pkg"),
                    ),
                )
            } catch (_: Exception) {
                Toast.makeText(activity, "Couldn't open the Play Store", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openAppSettings(activity: Activity) {
        try {
            activity.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", activity.packageName, null),
                ),
            )
        } catch (_: Exception) {
            Toast.makeText(activity, "Couldn't open the app's settings", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openOverlaySettings(activity: Activity) {
        try {
            activity.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.fromParts("package", activity.packageName, null),
                ),
            )
        } catch (_: Exception) {
            try {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (_: Exception) {
                Toast.makeText(activity, "Couldn't open that setting", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
