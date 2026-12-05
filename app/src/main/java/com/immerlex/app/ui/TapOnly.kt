package com.immerlex.app.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope

/**
 * 只认一次轻点。长按交给文字选中（选择器吃掉后续事件，这里就取消），
 * 所以压住复制时不会顺手触发点词。题面、答后的原文、拼出来的句子都靠它。
 */
suspend fun PointerInputScope.detectTapOnly(onTap: (Offset) -> Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        val up = waitForUpOrCancellation() ?: return@awaitEachGesture
        up.consume()
        onTap(up.position)
    }
}
