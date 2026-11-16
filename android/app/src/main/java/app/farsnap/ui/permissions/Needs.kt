package app.farsnap.ui.permissions

import android.Manifest
import android.os.Build
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.WifiTethering
import app.farsnap.R
import app.farsnap.link.WifiDirectHost

/** What the camera phone asks for. Only the camera is required; the rest degrade gracefully. */
val CameraRoleNeeds = listOf(
    PermissionNeed(Manifest.permission.CAMERA, Icons.Rounded.PhotoCamera, R.string.perm_camera, R.string.perm_camera_why, required = true),
    PermissionNeed(Manifest.permission.RECORD_AUDIO, Icons.Rounded.Mic, R.string.perm_mic, R.string.perm_mic_why),
    // Below Android 13, Wi-Fi Direct needs location; Farsnap never reads it.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        PermissionNeed(WifiDirectHost.permission, Icons.Rounded.WifiTethering, R.string.perm_nearby, R.string.perm_nearby_why)
    } else {
        PermissionNeed(WifiDirectHost.permission, Icons.Rounded.LocationOn, R.string.perm_location, R.string.perm_location_why)
    },
)

/**
 * The remote uses the camera to scan the QR, and Wi-Fi Direct to find cameras nearby without it.
 * Both optional: remembered cameras and cameras on the same Wi-Fi need neither.
 */
val RemoteRoleNeeds = listOf(
    PermissionNeed(Manifest.permission.CAMERA, Icons.Rounded.QrCodeScanner, R.string.perm_camera, R.string.perm_scan_why),
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        PermissionNeed(WifiDirectHost.permission, Icons.Rounded.WifiTethering, R.string.perm_nearby, R.string.perm_nearby_find_why)
    } else {
        PermissionNeed(WifiDirectHost.permission, Icons.Rounded.LocationOn, R.string.perm_location, R.string.perm_location_find_why)
    },
)
