package com.grocery.pricetracker.ui

import androidx.compose.ui.res.stringResource
import com.grocery.pricetracker.R
import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.grocery.pricetracker.data.Repository
import com.grocery.pricetracker.sync.ImageStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Product picture that can be replaced from the gallery or the camera, or removed. */
@Composable
fun EditableProductImage(repo: Repository, productId: Long, path: String?, name: String, size: Dp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var cameraFile by rememberSaveable { mutableStateOf<String?>(null) }

    fun apply(uri: Uri?) {
        if (uri == null) return
        scope.launch {
            val saved = withContext(Dispatchers.IO) { saveProductPhoto(context, productId, uri) }
            if (saved == null) {
                Toast.makeText(context, context.getString(R.string.read_image_failed), Toast.LENGTH_SHORT).show()
                return@launch
            }
            repo.setProductImage(productId, saved.absolutePath)
            deleteOwnImage(context, path)
        }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { apply(it) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = cameraFile?.let(::File)
        if (ok && file != null) apply(Uri.fromFile(file))
        cameraFile = null
    }
    fun launchCamera() {
        val file = File(context.cacheDir, "product_photo.jpg").apply { delete() }
        cameraFile = file.absolutePath
        camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file))
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera() else Toast.makeText(context, context.getString(R.string.camera_needed_photo), Toast.LENGTH_SHORT).show()
    }

    Box {
        Box(Modifier.clickable { menu = true }) {
            ProductImage(path, name, size)
            Icon(
                Icons.Default.Edit,
                stringResource(R.string.change_image),
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(2.dp)
                    .size(22.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
                    .padding(4.dp),
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.from_gallery)) },
                leadingIcon = { Icon(Icons.Default.PhotoLibrary, null) },
                onClick = {
                    menu = false
                    gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.paste_clipboard)) },
                leadingIcon = { Icon(Icons.Default.ContentPaste, null) },
                onClick = {
                    menu = false
                    val uri = clipboardImage(context)
                    if (uri == null) Toast.makeText(context, context.getString(R.string.clipboard_no_image), Toast.LENGTH_SHORT).show() else apply(uri)
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.take_photo)) },
                leadingIcon = { Icon(Icons.Default.CameraAlt, null) },
                onClick = {
                    menu = false
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                    if (granted) launchCamera() else permission.launch(Manifest.permission.CAMERA)
                },
            )
            if (!path.isNullOrBlank()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.remove_image)) },
                    leadingIcon = { Icon(Icons.Default.Delete, null) },
                    onClick = {
                        menu = false
                        scope.launch {
                            repo.setProductImage(productId, null)
                            deleteOwnImage(context, path)
                        }
                    },
                )
            }
        }
    }
}

/** The image currently on the clipboard (as copied in a browser, gallery or chat app), if any. */
private fun clipboardImage(context: Context): Uri? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    val clip = clipboard.primaryClip ?: return null
    for (i in 0 until clip.itemCount) {
        val uri = clip.getItemAt(i).uri ?: continue
        val type = context.contentResolver.getType(uri) ?: clip.description.getMimeType(0)
        if (type?.startsWith("image/") == true || clip.description.hasMimeType("image/*")) return uri
    }
    return null
}

/** Copies the picture into files/product_images under a fresh name, so cached thumbnails refresh. */
private fun saveProductPhoto(context: Context, productId: Long, uri: Uri): File? = runCatching {
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
    val target = File(ImageStore.dir(context), "p${productId}_${System.currentTimeMillis()}.jpg")
    if (ImageStore.save(bytes, target)) target else null
}.getOrNull()

/** Deletes a picture only if it lives in the app's own image folder. */
fun deleteOwnImage(context: Context, path: String?) {
    if (path.isNullOrBlank()) return
    val file = File(path)
    if (file.parentFile?.canonicalPath == ImageStore.dir(context).canonicalPath) file.delete()
}
