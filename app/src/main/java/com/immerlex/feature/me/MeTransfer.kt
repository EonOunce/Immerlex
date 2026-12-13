package com.immerlex.feature.me

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.immerlex.app.R
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 导出：库已经压进缓存，这里只负责让用户挑放哪儿、复制过去，再问一句要不要就地分享。
 * 选择器与分享都只能由界面这一层做，所以 ViewModel 只交出一份 [ExportReady]。
 */
@Composable
fun ExportToFileEffect(
    state: MeUi,
    vm: MeViewModel,
    snackbar: SnackbarHostState,
    scope: CoroutineScope,
) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gzip")) { uri ->
        val ready = vm.state.value.exportReady
        if (uri == null || ready == null) {
            vm.clearExport()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val copied = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        ready.file.inputStream().use { it.copyTo(out) }
                    } ?: error("no stream")
                }.isSuccess
            }
            vm.clearExport()
            if (!copied) {
                snackbar.showSnackbar(context.getString(R.string.me_file_failed))
                return@launch
            }
            val result = snackbar.showSnackbar(
                message = context.getString(R.string.me_export_done, megabytesOf(ready.bytes)),
                actionLabel = context.getString(R.string.me_export_share),
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) shareExport(context, ready)
        }
    }

    // 库压好了才弹选择器：用户点完「导出到文件」到选位置之间不留一段空白。
    LaunchedEffect(state.exportReady?.name) {
        val ready = state.exportReady ?: return@LaunchedEffect
        launcher.launch(ready.name)
    }
}

/** 导入：把用户挑的那份文件先抄进缓存，再交给 ViewModel 只读地解一遍。 */
@Composable
fun rememberImportFromFile(
    vm: MeViewModel,
    snackbar: SnackbarHostState,
    scope: CoroutineScope,
): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val copied = withContext(Dispatchers.IO) { copyIncoming(context, uri) }
            if (copied == null) {
                snackbar.showSnackbar(context.getString(R.string.me_file_failed))
            } else {
                vm.inspectImport(copied.first, copied.second)
            }
        }
    }
    return remember(launcher) { { launcher.launch(arrayOf("*/*")) } }
}

private fun megabytesOf(bytes: Long): String =
    String.format(Locale.CHINA, "%.1f", bytes / 1048576.0)

/**
 * 分享目录只暴露 cache/share/，所以导出文件要先复制过去。
 * 上一次留在那儿的那份先删掉——它已经被分享过或者用户不要了。
 */
private suspend fun shareExport(context: Context, ready: ExportReady) {
    val file = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        dir.listFiles { file -> file.name.endsWith(".db.gz") }?.forEach { it.delete() }
        File(dir, ready.name).also { target ->
            ready.file.inputStream().use { input ->
                FileOutputStream(target).use { input.copyTo(it) }
            }
        }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/gzip"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, null))
}

/** @return 复制好的文件与它原来的显示名；读不出来返回 null。 */
private fun copyIncoming(context: Context, uri: Uri): Pair<File, String>? = runCatching {
    val dir = File(context.cacheDir, "backup").apply { mkdirs() }
    val target = File(dir, "import-source.db.gz")
    context.contentResolver.openInputStream(uri)?.use { input ->
        FileOutputStream(target).use { input.copyTo(it) }
    } ?: error("no stream")
    target to (displayName(context, uri) ?: target.name)
}.getOrNull()

private fun displayName(context: Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
