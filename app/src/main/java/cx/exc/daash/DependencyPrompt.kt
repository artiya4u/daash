// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package cx.exc.daash

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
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
                    detail = str(R.string.need_aa_about),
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
                    detail = str(R.string.need_play_about),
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
                    title = str(R.string.need_permissions),
                    detail = str(R.string.need_still, missing.joinToString(", ") { permLabel(it) }),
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
                    title = str(R.string.need_wifi),
                    detail = str(R.string.need_wifi_about),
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
                    title = str(R.string.need_mic),
                    detail = str(R.string.need_mic_about),
                    required = false,
                    action = Action.GRANT_PERMISSIONS,
                ),
            )
        }
        if (!SetupHelper.canAutoResume(ctx)) {
            add(
                Issue(
                    id = "overlay",
                    title = str(R.string.need_overlay),
                    detail = str(R.string.need_overlay_about),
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
            append(str(R.string.need_before)).append("\n")
            for (issue in required) {
                append("\n• ").append(issue.title)
                append("\n  ").append(issue.detail)
            }
            if (optional.isNotEmpty()) {
                append("\n\n").append(str(R.string.need_recommended))
                for (issue in optional) {
                    append("\n• ").append(issue.title)
                    append("\n  ").append(issue.detail)
                }
            }
        }
        val primary = required.firstOrNull() ?: optional.firstOrNull()
        val positiveLabel = when (primary?.action) {
            Action.INSTALL_ANDROID_AUTO -> str(R.string.need_install_aa)
            Action.INSTALL_PLAY_SERVICES -> str(R.string.need_install_play)
            Action.GRANT_PERMISSIONS -> str(R.string.need_grant)
            Action.ENABLE_WIFI -> str(R.string.need_wifi_settings)
            Action.OPEN_OVERLAY -> str(R.string.open_settings)
            Action.OPEN_SETUP, null -> str(R.string.open_settings)
        }
        try {
            MaterialAlertDialogBuilder(activity)
                .setTitle(str(R.string.almost_ready))
                .setMessage(body)
                .setPositiveButton(positiveLabel) { _, _ ->
                    primary?.let { fix(activity, it) } ?: MainActivity.open(activity, MainActivity.Tab.SETTINGS)
                }
                .setNeutralButton(R.string.setup_guide) { _, _ -> OnboardingActivity.start(activity, again = true) }
                .setNegativeButton(str(R.string.later), null)
                .show()
        } catch (e: Exception) {
            LogBus.log("[deps] dialog failed: $e")
            OnboardingActivity.start(activity, again = true)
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
        Manifest.permission.CAMERA -> str(R.string.perm_camera)
        Manifest.permission.ACCESS_FINE_LOCATION -> str(R.string.perm_location)
        Manifest.permission.POST_NOTIFICATIONS -> str(R.string.perm_notifications)
        Manifest.permission.RECORD_AUDIO -> str(R.string.perm_mic)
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
                Toast.makeText(activity, str(R.string.play_failed), Toast.LENGTH_SHORT).show()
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
            Toast.makeText(activity, str(R.string.app_settings_failed), Toast.LENGTH_SHORT).show()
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
                Toast.makeText(activity, str(R.string.setting_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }
}
