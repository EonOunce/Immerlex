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
import com.immerlex.core.backup.Listing
import com.immerlex.core.backup.RemoteFile
import com.immerlex.core.backup.RestoreOutcome
import com.immerlex.core.backup.SnapshotProblem
import com.immerlex.core.db.WordDao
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

/** 「我的」只摆入口与一行摘要，外加同步的两个按钮：上传直接跑，下载先列文件再确认。 */
class MeViewModel(
    private val wordDao: WordDao,
    private val backup: BackupService,
) : ViewModel() {

    private val _state = MutableStateFlow(MeUi())
    val state: StateFlow<MeUi> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>()
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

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
)