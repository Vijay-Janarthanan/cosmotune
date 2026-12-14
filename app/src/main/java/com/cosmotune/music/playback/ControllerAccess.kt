package com.cosmotune.music.playback

import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.OptIn
import androidx.core.app.NotificationManagerCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession

/**
 * Who may connect to the player: this app, the system, cars, watches, the assistant, and apps the listener gave notification
 * access (edge panels, game boosters). Any other installed app is turned away, so it cannot browse the library or drive playback.
 *
 * Adapted from kushagrasinghx/BitChord (GPL-3.0). Media3's own "trusted" answer is not enough: it looks the caller up by package, which fails for
 * every other app under Android 11's package visibility. The listener list and a uid check need no visibility.
 */
@OptIn(UnstableApi::class)
internal fun mayControl(context: Context, session: MediaSession, controller: MediaSession.ControllerInfo): Boolean = isControllerAllowed(
    packageName = controller.packageName,
    ownPackage = context.packageName,
    uid = controller.uid,
    trusted = controller.isTrusted,
    car = session.isAutomotiveController(controller) || session.isAutoCompanionController(controller),
    mediaControlGranted = controller.packageName in NotificationManagerCompat.getEnabledListenerPackages(context) ||
        MEDIA_CONTROL_PERMISSIONS.any { context.checkPermission(it, -1, controller.uid) == PackageManager.PERMISSION_GRANTED },
)

internal fun isControllerAllowed(
    packageName: String,
    ownPackage: String,
    uid: Int,
    trusted: Boolean,
    car: Boolean,
    mediaControlGranted: Boolean,
): Boolean = packageName == ownPackage || trusted || car || mediaControlGranted || packageName in KNOWN_CONTROLLERS ||
    // Android's own processes (the system, Bluetooth, the phone); apps start at 10000 for each user of the phone.
    (uid >= 0 && uid % 100_000 < 10_000)

private val MEDIA_CONTROL_PERMISSIONS = listOf("android.permission.MEDIA_CONTENT_CONTROL", "android.permission.STATUS_BAR_SERVICE")

private val KNOWN_CONTROLLERS = setOf(
    "android",
    "com.android.systemui",
    "com.android.bluetooth",
    "com.google.android.gms",
    "com.google.android.googlequicksearchbox",
    "com.google.android.projection.gearhead",
    "com.google.android.wearable.app",
    // What Android 8.1 and older report for every caller, the lock screen and headsets included.
    "android.media.session.MediaController",
)
