package com.immerlex.feature.me

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.immerlex.app.R
import com.immerlex.app.ui.UiMessage
import com.immerlex.app.ui.backupDetailOf
import com.immerlex.app.ui.failureMessage
import com.immerlex.app.ui.toUiMessage
import com.immerlex.core.backup.BackupService
import com.immerlex.core.backup.DownloadVerdict
import com.immerlex.core.backup.ExportOutcome
import com.immerlex.core.backup.ImportCandidate
import com.immerlex.core.backup.InspectOutcome
import com.immerlex.core.backup.Listing
import com.immerlex.core.backup.RemoteFile
import com.immerlex.core.backup.RestoreOutcome
import com.immerlex.core.backup.SnapshotProblem
import com.immerlex.core.db.WordDao
import java.io.File
import java.time.Instant
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 选中的那一份还没动：先算一遍本机会丢什么，交给对话框决定。 */
data class PendingSync(val name: String, val verdict: DownloadVerdict)

/** 导出好的那一份：界面拿它复制到用户挑的位置，或复制进分享目录发出去。 */
data class ExportReady(val file: File, val name: String, val bytes: Long)

/** 从文件恢复之前先让用户看一眼：这份文件装了多少东西、换上去会丢掉什么。 */
data class PendingImport(
    val name: String,
    val words: Int,
    val chapters: Int,
    val reviews: Int,
    val verdict: DownloadVerdict,
)

/** 「我的」只摆入口与一行摘要，外加同步的两个按钮：上传直接跑，下载先列文件再确认。 */
class MeViewModel(
    private val wordDao: WordDao,
    private val backup: BackupService,
) : ViewModel() {

    private val _state = MutableStateFlow(MeUi())
    val state: StateFlow<MeUi> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>()
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    /** 解开校验过的那份文件本体，对话框点「恢复」时原样交回给备份服务。 */
    private var importCandidate: ImportCandidate? = null

    init {
        refresh()
    }

    fun refresh() = viewModelScope.launch {
        val last = backup.lastRun()
        _state.value = _state.value.copy(
            loading = false,
            total = wordDao.totalCount(),
            newWords = wordDao.newCount(),
            due = wordDao.dueCount(Instant.now().epochSecond),
            lastBackupSec = last?.atSec,
            lastBackupOk = last?.ok ?: false,
            cloudConfigured = backup.isConfigured,
        )
    }

    fun uploadNow() = viewModelScope.launch {
        if (_state.value.syncing) return@launch
        _state.value = _state.value.copy(syncing = true)
        try {
            _messages.emit(backup.run().toUiMessage())
            refresh()
        } finally {
            _state.value = _state.value.copy(syncing = false)
        }
    }

    fun openDownload() = viewModelScope.launch {
        if (_state.value.syncing) return@launch
        _state.value = _state.value.copy(syncing = true)
        try {
            when (val listing = backup.listRemote()) {
                is Listing.Files ->
                    if (listing.files.isEmpty()) {
                        _messages.emit(UiMessage(R.string.backup_pick_empty))
                    } else {
                        _state.value = _state.value.copy(remote = listing.files, pickerOpen = true)
                    }

                is Listing.Failed ->
                    _messages.emit(failureMessage(listing.failure, listing.detail))
            }
        } finally {
            _state.value = _state.value.copy(syncing = false)
        }
    }

    fun closePicker() {
        _state.value = _state.value.copy(pickerOpen = false)
    }

    /** 点哪一份就当场判定，不提前查：中间又学了两个词，早先算出的警告就成假话了。 */
    fun pick(name: String) = viewModelScope.launch {
        _state.value = _state.value.copy(
            pickerOpen = false,
            pending = PendingSync(name, backup.verdict()),
        )
    }

    fun cancelPending() {
        _state.value = _state.value.copy(pending = null)
    }

    fun uploadFirst() {
        _state.value = _state.value.copy(pending = null)
        uploadNow()
    }

    fun restore() = viewModelScope.launch {
        val target = _state.value.pending ?: return@launch
        _state.value = _state.value.copy(pending = null, syncing = true)
        try {
            when (val outcome = backup.restore(target.name)) {
                is RestoreOutcome.Restored -> {
                    _messages.emit(UiMessage(R.string.backup_restored, listOf(outcome.words, outcome.chapters)))
                    _state.value = _state.value.copy(restartDetail = "")
                }

                is RestoreOutcome.Refused ->
                    _state.value = _state.value.copy(refusedIssues = outcome.issues)

                is RestoreOutcome.Failed ->
                    _messages.emit(failureMessage(outcome.failure, outcome.detail))

                is RestoreOutcome.RestartRequired ->
                    _state.value = _state.value.copy(restartDetail = backupDetailOf(outcome.detail))
            }
        } finally {
            _state.value = _state.value.copy(syncing = false)
        }
    }

    fun dismissRefused() {
        _state.value = _state.value.copy(refusedIssues = emptyList())
    }

    /** 导出只是把本机库压一份到缓存：成功后才让界面去挑放哪儿。 */
    fun beginExport() = viewModelScope.launch {
        if (_state.value.syncing || _state.value.busyFile) return@launch
        _state.value = _state.value.copy(busyFile = true)
        try {
            when (val outcome = backup.exportFile()) {
                is ExportOutcome.Exported ->
                    _state.value = _state.value.copy(
                        exportReady = ExportReady(outcome.file, outcome.name, outcome.bytes),
                    )

                is ExportOutcome.Failed ->
                    _messages.emit(failureMessage(outcome.failure, outcome.detail))
            }
        } finally {
            _state.value = _state.value.copy(busyFile = false)
        }
    }

    fun clearExport() {
        _state.value = _state.value.copy(exportReady = null)
    }

    /** 选好文件先只读一遍：本机一个字节都不动，坏文件在确认框之前就被拦下。 */
    fun inspectImport(file: File, name: String) = viewModelScope.launch {
        if (_state.value.syncing || _state.value.busyFile) return@launch
        _state.value = _state.value.copy(busyFile = true)
        try {
            when (val outcome = backup.inspectFile(file, name)) {
                is InspectOutcome.Inspected -> {
                    val candidate = outcome.candidate
                    importCandidate = candidate
                    _state.value = _state.value.copy(
                        importPending = PendingImport(
                            name = candidate.name,
                            words = candidate.unpacked.words,
                            chapters = candidate.unpacked.chapters,
                            reviews = candidate.unpacked.reviews,
                            verdict = candidate.verdict,
                        ),
                    )
                }

                is InspectOutcome.Refused ->
                    _state.value = _state.value.copy(refusedIssues = outcome.issues)

                is InspectOutcome.Failed ->
                    _messages.emit(failureMessage(outcome.failure, outcome.detail))
            }
        } finally {
            _state.value = _state.value.copy(busyFile = false)
        }
    }

    fun cancelImport() {
        importCandidate = null
        _state.value = _state.value.copy(importPending = null)
    }

    /** 本机有未同步的东西时先把它传上去，再重新判一次：多半就不再需要警告。 */
    fun uploadFirstForImport() = viewModelScope.launch {
        if (_state.value.syncing) return@launch
        _state.value = _state.value.copy(syncing = true)
        try {
            _messages.emit(backup.run().toUiMessage())
            val target = _state.value.importPending ?: return@launch
            _state.value = _state.value.copy(importPending = target.copy(verdict = backup.verdict()))
            refresh()
        } finally {
            _state.value = _state.value.copy(syncing = false)
        }
    }

    /** 没配网盘时的替代动作：先导出一份到文件，这份文件的来历照样能对上。 */
    fun exportFirstForImport() {
        cancelImport()
        beginExport()
    }

    fun confirmImport() = viewModelScope.launch {
        val candidate = importCandidate ?: return@launch
        importCandidate = null
        _state.value = _state.value.copy(importPending = null, busyFile = true)
        try {
            when (val outcome = backup.importFile(candidate)) {
                is RestoreOutcome.Restored -> {
                    _messages.emit(UiMessage(R.string.backup_restored, listOf(outcome.words, outcome.chapters)))
                    _state.value = _state.value.copy(restartDetail = "")
                }

                is RestoreOutcome.Refused ->
                    _state.value = _state.value.copy(refusedIssues = outcome.issues)

                is RestoreOutcome.Failed ->
                    _messages.emit(failureMessage(outcome.failure, outcome.detail))

                is RestoreOutcome.RestartRequired ->
                    _state.value = _state.value.copy(restartDetail = backupDetailOf(outcome.detail))
            }
        } finally {
            _state.value = _state.value.copy(busyFile = false)
        }
    }
}

data class MeUi(
    val loading: Boolean = true,
    val total: Int = 0,
    val newWords: Int = 0,
    val due: Int = 0,
    /** 上一次备份在什么时候；null = 从没备份过。 */
    val lastBackupSec: Long? = null,
    val lastBackupOk: Boolean = false,
    /** 正在上传或正在列云端目录。 */
    val syncing: Boolean = false,
    val remote: List<RemoteFile> = emptyList(),
    val pickerOpen: Boolean = false,
    val pending: PendingSync? = null,
    val refusedIssues: List<SnapshotProblem> = emptyList(),
    /** 非 null 表示必须重开应用；空串 = 正常换上，坏句子 = 没换成但连接已关。 */
    val restartDetail: String? = null,
    /** 坚果云配过没有：没配时恢复冲突框里换一种"先留一份"的说法。 */
    val cloudConfigured: Boolean = false,
    /** 正在导出，或在解开用户挑的那份文件。 */
    val busyFile: Boolean = false,
    val exportReady: ExportReady? = null,
    val importPending: PendingImport? = null,
)