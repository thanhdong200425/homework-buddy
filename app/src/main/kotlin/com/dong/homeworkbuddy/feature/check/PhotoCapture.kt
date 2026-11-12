package com.dong.homeworkbuddy.feature.check

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dong.homeworkbuddy.BuildConfig
import com.dong.homeworkbuddy.ui.theme.HomeworkBuddyTheme
import com.dong.homeworkbuddy.ui.theme.KidButton
import com.dong.homeworkbuddy.ui.theme.KidButtonStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.max
import androidx.camera.core.Preview as CameraPreview

private const val TAG = "PhotoCapture"

/**
 * The camera with a big shutter button. Each photo is saved as `cacheDir/capture/<uuid>.jpg`,
 * then [onPhoto] gets the file. The repository copies it to `filesDir` later.
 * - Asks for the camera permission. If the child (or the parent) says no, it shows a friendly message.
 * - Debug builds also have "Chọn ảnh từ thư viện". The emulator camera is fake, so tests use real photos.
 * @param enabled false while the flow is busy (for example while it saves the last photo).
 */
@Composable
fun PhotoCapture(onPhoto: (File) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val currentOnPhoto by rememberUpdatedState(onPhoto)
    Box(modifier.background(Color.Black)) {
        if (LocalInspectionMode.current) {
            Text("Máy ảnh", color = Color.White, modifier = Modifier.align(Alignment.Center))
            ShutterButton(enabled = enabled, busy = false, onClick = {}, modifier = Modifier.align(SHUTTER_ALIGN))
        } else {
            CameraWithPermission(enabled = enabled, onPhoto = { currentOnPhoto(it) })
        }
        if (BuildConfig.DEBUG) {
            // The bottom row has 3 parts: the gallery button, a gap as wide as the shutter, and an empty part.
            // The two side parts have the same width, so the gap stays in the center under the shutter.
            // The gallery button gets at most the left part: on a narrow camera its text wraps,
            // but it never covers the shutter.
            Row(
                modifier = Modifier
                    .align(SHUTTER_ALIGN)
                    .fillMaxWidth()
                    .padding(SHUTTER_PADDING)
                    .height(SHUTTER_SIZE),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    GalleryButton(enabled = enabled, onPhoto = { currentOnPhoto(it) })
                }
                Spacer(Modifier.width(SHUTTER_SIZE + SHUTTER_GAP * 2))
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

private val SHUTTER_ALIGN = Alignment.BottomCenter
private val SHUTTER_SIZE = 120.dp
private val SHUTTER_PADDING = 24.dp

/** The free space between the debug gallery button and the shutter. */
private val SHUTTER_GAP = 16.dp

@Composable
private fun CameraWithPermission(enabled: Boolean, onPhoto: (File) -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasCameraPermission(context)) }
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        asked = true
    }
    LaunchedEffect(Unit) {
        if (!granted && !asked) launcher.launch(Manifest.permission.CAMERA)
    }
    // The parent may turn the permission on in Settings and come back.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = hasCameraPermission(context) }

    if (granted) {
        CameraView(enabled = enabled, onPhoto = onPhoto)
    } else {
        PermissionMessage(
            onAsk = { launcher.launch(Manifest.permission.CAMERA) },
            onOpenSettings = { openAppSettings(context) },
            showButtons = asked,
        )
    }
}

@Composable
private fun PermissionMessage(onAsk: () -> Unit, onOpenSettings: () -> Unit, showButtons: Boolean) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
    ) {
        Text(
            "Mình cần máy ảnh để chụp bài của em. Em nhờ anh/chị bấm \"Cho phép\" nhé.",
            color = Color.White,
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 640.dp),
        )
        if (showButtons) {
            KidButton(text = "Cho phép", onClick = onAsk)
            // After two "no" answers Android does not ask again. Then only Settings can turn it on.
            KidButton(text = "Mở cài đặt", onClick = onOpenSettings, style = KidButtonStyle.Secondary)
        }
    }
}

/** Set to false when the camera leaves the screen, so a late photo does not reach the next step. */
private class CaptureGuard {
    var alive = true
}

@Composable
private fun CameraView(enabled: Boolean, onPhoto: (File) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var surfaceRequest by remember { mutableStateOf<SurfaceRequest?>(null) }
    var cameraFailed by remember { mutableStateOf(false) }
    var capturing by remember { mutableStateOf(false) }
    var captureFailed by remember { mutableStateOf(false) }
    val guard = remember { CaptureGuard() }
    DisposableEffect(Unit) { onDispose { guard.alive = false } }

    // Preview and photo use the same 4:3 frame. With ContentScale.Fit the child sees exactly what is saved.
    val resolution = remember {
        ResolutionSelector.Builder().setAspectRatioStrategy(
            AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY,
        ).build()
    }
    val preview = remember {
        CameraPreview.Builder().setResolutionSelector(resolution).build().apply {
            setSurfaceProvider { request -> surfaceRequest = request }
        }
    }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(resolution)
            .build()
    }

    LaunchedEffect(lifecycleOwner) {
        val provider = try {
            ProcessCameraProvider.awaitInstance(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Cannot start CameraX", e)
            cameraFailed = true
            return@LaunchedEffect
        }
        try {
            val selector = chooseCamera(provider)
            if (selector == null) {
                cameraFailed = true
                return@LaunchedEffect
            }
            // Only one camera screen is visible at a time, so it is safe to unbind the old one first.
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, selector, preview, imageCapture)
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Cannot bind the camera", e)
            cameraFailed = true
        } finally {
            provider.unbind(preview, imageCapture)
        }
    }

    Box(Modifier.fillMaxSize()) {
        val request = surfaceRequest
        when {
            cameraFailed -> Text(
                "Mình chưa mở được máy ảnh. Em nhờ anh/chị xem giúp nhé.",
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
            )

            request == null -> CircularProgressIndicator(Modifier.align(Alignment.Center).size(72.dp))

            else -> CameraXViewfinder(
                surfaceRequest = request,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
        }
        if (captureFailed) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.align(Alignment.TopCenter).padding(24.dp),
            ) {
                Text(
                    "Chụp chưa được. Em bấm chụp lại nhé.",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                )
            }
        }
        if (!cameraFailed) {
            ShutterButton(
                enabled = enabled && request != null && !capturing,
                busy = capturing,
                modifier = Modifier.align(SHUTTER_ALIGN),
                onClick = {
                    capturing = true
                    captureFailed = false
                    val file = newCaptureFile(context)
                    val options = ImageCapture.OutputFileOptions.Builder(file).build()
                    imageCapture.takePicture(
                        options,
                        ContextCompat.getMainExecutor(context),
                        object : ImageCapture.OnImageSavedCallback {
                            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                capturing = false
                                if (guard.alive) onPhoto(file) else file.delete()
                            }

                            override fun onError(exception: ImageCaptureException) {
                                Log.w(TAG, "takePicture failed", exception)
                                capturing = false
                                captureFailed = true
                                file.delete()
                            }
                        },
                    )
                },
            )
        }
    }
}

/** The back camera. The front camera only when there is no back camera (some emulator setups). */
private fun chooseCamera(provider: ProcessCameraProvider): CameraSelector? = listOf(
    CameraSelector.DEFAULT_BACK_CAMERA,
    CameraSelector.DEFAULT_FRONT_CAMERA,
).firstOrNull { selector ->
    try {
        provider.hasCamera(selector)
    } catch (e: Exception) {
        false
    }
}

@Composable
private fun ShutterButton(enabled: Boolean, busy: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (enabled) Color.White else Color.White.copy(alpha = 0.5f),
        contentColor = MaterialTheme.colorScheme.primary,
        shadowElevation = 6.dp,
        // The label sits on the button itself, so TalkBack and UI tests find it also while it is busy
        // (then the icon is replaced by a spinner).
        modifier = modifier.padding(SHUTTER_PADDING).size(SHUTTER_SIZE).semantics {
            contentDescription = "Chụp ảnh"
            role = Role.Button
            if (busy) stateDescription = "Đang chụp"
        },
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(64.dp), strokeWidth = 6.dp)
            } else {
                Icon(Icons.Filled.PhotoCamera, contentDescription = null, modifier = Modifier.size(64.dp))
            }
        }
    }
}

/** Debug only: pick a photo from the gallery and use it as if the camera took it. */
@Composable
private fun GalleryButton(enabled: Boolean, onPhoto: (File) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val file = withContext(Dispatchers.IO) { copyToCaptureFolder(context, uri) }
                if (file != null) onPhoto(file)
            }
        }
    }
    KidButton(
        text = "Chọn ảnh từ thư viện",
        icon = Icons.Filled.PhotoLibrary,
        style = KidButtonStyle.Secondary,
        enabled = enabled,
        modifier = modifier,
        onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
    )
}

private fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    )
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "No settings screen", e)
    }
}

private fun newCaptureFile(context: Context): File {
    val dir = File(context.cacheDir, "capture").apply { mkdirs() }
    return File(dir, "${UUID.randomUUID()}.jpg")
}

/** Copies a picked image into the capture folder. Null when it cannot be read. */
private fun copyToCaptureFolder(context: Context, uri: Uri): File? {
    val file = newCaptureFile(context)
    return try {
        val input = context.contentResolver.openInputStream(uri) ?: return null
        input.use { source -> file.outputStream().use { source.copyTo(it) } }
        file
    } catch (e: IOException) {
        Log.w(TAG, "Cannot copy the picked image", e)
        file.delete()
        null
    } catch (e: SecurityException) {
        Log.w(TAG, "No access to the picked image", e)
        file.delete()
        null
    }
}

/**
 * Decodes a photo for the screen: the long edge is at most [maxEdgePx], turned upright (EXIF).
 * - inSampleSize (a power of 2) skips pixels while decoding. A 13 MP photo (52 MB as a bitmap) is never
 *   decoded at full size: with maxEdgePx = 2400 it becomes 2080 × 1560 (13 MB).
 * - Returns null when the file is not an image.
 */
internal fun decodePhoto(file: File, maxEdgePx: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / sample > maxEdgePx) sample *= 2
    val bitmap = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return null
    val degrees = try {
        ExifInterface(file.path).rotationDegrees
    } catch (e: IOException) {
        0
    }
    if (degrees == 0) return bitmap
    val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
    val upright = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (upright !== bitmap) bitmap.recycle()
    return upright
}

/** The photo as an [ImageBitmap], decoded on a background thread. Null while loading or when it fails. */
@Composable
fun rememberPhotoBitmap(file: File, maxEdgePx: Int): ImageBitmap? {
    if (LocalInspectionMode.current) return null
    val bitmap by produceState<ImageBitmap?>(initialValue = null, file, maxEdgePx) {
        value = withContext(Dispatchers.IO) { decodePhoto(file, maxEdgePx)?.asImageBitmap() }
    }
    return bitmap
}

/**
 * A photo from a file, or a grey box while it loads.
 * @param contentDescription what TalkBack and UI tests read, for example "Ảnh trang đề".
 */
@Composable
fun PhotoImage(
    file: File,
    maxEdgePx: Int,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    contentDescription: String = "Ảnh bài làm",
) {
    val bitmap = rememberPhotoBitmap(file, maxEdgePx)
    if (bitmap != null) {
        Image(bitmap, contentDescription = contentDescription, modifier = modifier, contentScale = contentScale)
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Filled.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(48.dp),
            )
        }
    }
}

@Preview(widthDp = 800, heightDp = 600)
@Composable
private fun PhotoCapturePreview() {
    HomeworkBuddyTheme {
        PhotoCapture(onPhoto = {}, modifier = Modifier.fillMaxWidth())
    }
}
