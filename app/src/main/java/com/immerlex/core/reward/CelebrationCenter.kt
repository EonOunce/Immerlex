package com.immerlex.core.reward

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** 一组刚做完的那一刻：用来让今日页的室友便签说一句、也用来判断要不要庆祝。 */
data class StudyMoment(
    val mode: String,
    val correct: Int,
    val total: Int,
    val bestStreak: Int,
    val fish: Int,
)

/**
 * 跨页的一次性事件：测验 / 连连看 / 长难句做完时发一条，今日页收一条。
 * 只是"刚才发生了什么"，不落库；发不出去（今日页不在）也不影响学习记录。
 */
class CelebrationCenter {
    private val _moments = MutableSharedFlow<StudyMoment>(extraBufferCapacity = 8)
    val moments: SharedFlow<StudyMoment> = _moments.asSharedFlow()

    fun study(moment: StudyMoment) {
        _moments.tryEmit(moment)
    }
}
