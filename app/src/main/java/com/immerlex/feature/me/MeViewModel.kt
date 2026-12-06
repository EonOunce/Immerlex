package com.immerlex.feature.me

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.immerlex.core.backup.BackupService
import com.immerlex.core.db.WordDao
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 「我的」只摆入口与一行摘要：词库里那几个数现读一次，回到这一栏重读。 */
class MeViewModel(
    private val wordDao: WordDao,
    private val backup: BackupService,
) : ViewModel() {

    private val _state = MutableStateFlow(MeUi())
    val state: StateFlow<MeUi> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() = viewModelScope.launch {
        val last = backup.lastRun()
        _state.value = MeUi(
            loading = false,
            total = wordDao.totalCount(),
            newWords = wordDao.newCount(),
            due = wordDao.dueCount(Instant.now().epochSecond),
            lastBackupSec = last?.atSec,
            lastBackupOk = last?.ok ?: false,
        )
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
)
