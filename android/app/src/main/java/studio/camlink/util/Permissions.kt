package studio.camlink.util

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

object AppPermissions {
    val camera: String = Manifest.permission.CAMERA
    val microphone: String = Manifest.permission.RECORD_AUDIO
    val notifications: String = Manifest.permission.POST_NOTIFICATIONS
    val readMediaImages: String = Manifest.permission.READ_MEDIA_IMAGES
    val readExternalStorage: String = Manifest.permission.READ_EXTERNAL_STORAGE
    val writeExternalStorage: String = Manifest.permission.WRITE_EXTERNAL_STORAGE

    fun isGranted(context: Context, permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun galleryPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) readMediaImages else readExternalStorage

    fun galleryGranted(context: Context): Boolean = isGranted(context, galleryPermission())

    fun needsLegacyWritePermission(): Boolean = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P

    fun streamingPermissions(includeAudio: Boolean): List<String> = buildList {
        add(camera)
        if (includeAudio) add(microphone)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(notifications)
        if (needsLegacyWritePermission()) add(writeExternalStorage)
    }

    fun photoPermissions(): List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(readMediaImages)
        } else {
            add(readExternalStorage)
            if (needsLegacyWritePermission()) add(writeExternalStorage)
        }
    }
}

/**
 * Permission snapshot that is recreated after every system permission result so
 * Compose screens observe the new grant state without a legacy callback bus.
 */
class PermissionController(
    val context: Context,
    private val launcher: ActivityResultLauncher<Array<String>>,
) {
    val cameraGranted: Boolean = AppPermissions.isGranted(context, AppPermissions.camera)
    val microphoneGranted: Boolean = AppPermissions.isGranted(context, AppPermissions.microphone)
    val notificationsGranted: Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            AppPermissions.isGranted(context, AppPermissions.notifications)
    val galleryGranted: Boolean = AppPermissions.galleryGranted(context)
    val storageWriteGranted: Boolean =
        !AppPermissions.needsLegacyWritePermission() ||
            AppPermissions.isGranted(context, AppPermissions.writeExternalStorage)

    fun request(permissions: Collection<String>) {
        val missing = permissions.distinct().filterNot { AppPermissions.isGranted(context, it) }
        if (missing.isNotEmpty()) launcher.launch(missing.toTypedArray())
    }

    fun requestStreaming(includeAudio: Boolean) {
        request(AppPermissions.streamingPermissions(includeAudio))
    }

    fun requestCameraAndMicrophone() {
        request(listOf(AppPermissions.camera, AppPermissions.microphone))
    }

    fun requestGallery() {
        request(AppPermissions.photoPermissions())
    }

    fun requestStorageIfNeeded(): Boolean {
        if (!AppPermissions.needsLegacyWritePermission() || storageWriteGranted) return true
        request(listOf(AppPermissions.writeExternalStorage))
        return false
    }

    fun canShowRationale(permission: String): Boolean {
        val activity = context.findActivity() ?: return false
        return activity.shouldShowRequestPermissionRationale(permission)
    }
}

@Composable
fun rememberPermissionController(): PermissionController {
    val context = LocalContext.current
    var permissionGeneration by remember { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        permissionGeneration++
    }
    return remember(permissionGeneration, launcher) {
        PermissionController(context, launcher)
    }
}

fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is android.content.ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
