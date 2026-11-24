package com.example.task_app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.IconButtonColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class GyazoPhotoProvider : FileProvider()

private class TakeGyazoPhoto : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent =
        super.createIntent(context, input).apply {
            clipData = ClipData.newRawUri(null, input)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
}

private fun Context.gyazoPhotoDirectory() = File(cacheDir, "gyazo-photos")

private fun Context.newGyazoPhoto(): File {
    val directory = gyazoPhotoDirectory()
    val expiry = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
    directory.listFiles()?.forEach { photo ->
        if (photo.lastModified() < expiry) photo.delete()
    }
    directory.mkdirs()
    return File.createTempFile("capture-", ".jpg", directory)
}

@Composable
internal fun GyazoPhotoButton(
    document: EditorDocument?,
    editorInput: EditorInput,
    enabled: Boolean,
    colors: IconButtonColors,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentDocument by rememberUpdatedState(document)
    val canInsert by rememberUpdatedState(enabled)
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var photoName by rememberSaveable { mutableStateOf<String?>(null) }
    var photoPath by rememberSaveable { mutableStateOf<String?>(null) }
    var photoReset by rememberSaveable { mutableIntStateOf(0) }

    fun notify(message: Int) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    val camera = rememberLauncherForActivityResult(TakeGyazoPhoto()) { captured ->
        val file = photoName?.let { File(context.gyazoPhotoDirectory(), it) }
        val target = photoPath?.let { EditorDocument(it, photoReset) }
        photoName = null
        photoPath = null
        if (file == null) return@rememberLauncherForActivityResult
        if (!captured || target == null) {
            file.delete()
            return@rememberLauncherForActivityResult
        }

        editorInput.uploadingImage = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val token = try {
                    GyazoCredentials.read(context)
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    notify(R.string.gyazo_token_read_error)
                    return@launch
                }
                if (token.isNullOrBlank()) {
                    showSettings = true
                    return@launch
                }
                if (file.length() == 0L) throw IOException("Camera did not write an image")
                val markdown = GyazoClient.upload(file, token)
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                    ClipData.newPlainText("Gyazo", markdown),
                )

                // A recreated WebView may still be loading the original note when the camera returns.
                val ready = withTimeoutOrNull(10.seconds) {
                    snapshotFlow { editorInput.readyDocument }.first { it != null }
                }
                if (ready != target || currentDocument != target || !canInsert ||
                    !editorInput.insertImageMarkdown(target, markdown)
                ) {
                    notify(R.string.gyazo_copied_only)
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                notify(if (failure is GyazoAuthenticationException) R.string.gyazo_auth_error else R.string.gyazo_upload_error)
            } finally {
                file.delete()
                editorInput.uploadingImage = false
            }
        }
    }

    EditorCommand(
        icon = R.drawable.ic_vault_editor_gyazo,
        label = if (editorInput.uploadingImage) R.string.gyazo_uploading else R.string.gyazo_take_photo,
        enabled = enabled && document != null && editorInput.readyDocument == document &&
            !editorInput.uploadingImage && photoName == null,
        colors = colors,
        loading = editorInput.uploadingImage,
        onClick = {
            if (document != null && !editorInput.uploadingImage && photoName == null) {
                editorInput.uploadingImage = true
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    var file: File? = null
                    try {
                        val token = try {
                            GyazoCredentials.read(context)
                        } catch (failure: Exception) {
                            if (failure is CancellationException) throw failure
                            showSettings = true
                            return@launch
                        }
                        if (token.isNullOrBlank()) {
                            showSettings = true
                            return@launch
                        }
                        val captureFile = withContext(Dispatchers.IO) { context.newGyazoPhoto() }
                        file = captureFile
                        if (currentDocument != document || !canInsert) return@launch
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.gyazo-photos", captureFile)
                        photoName = captureFile.name
                        photoPath = document.path
                        photoReset = document.reset
                        camera.launch(uri)
                        file = null
                    } catch (failure: Exception) {
                        if (failure is CancellationException) throw failure
                        photoName = null
                        photoPath = null
                        notify(R.string.gyazo_camera_error)
                    } finally {
                        file?.delete()
                        editorInput.uploadingImage = false
                    }
                }
            }
        },
    )
    if (showSettings) GyazoTokenDialog { showSettings = false }
}
