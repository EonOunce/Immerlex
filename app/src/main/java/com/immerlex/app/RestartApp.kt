package com.immerlex.app

import android.content.Context
import android.content.Intent
import kotlin.system.exitProcess

/**
 * 恢复备份换掉了本机数据库文件，而 Room 的连接已经关闭：进程继续活着只会读到已经不存在的库。
 * 先当着用户的面把首页排进任务栈（此刻应用还看得见，不受后台启动限制），再结束进程，
 * 由系统在新进程里把它拉起来。
 *
 * 旧写法是排一个 AlarmManager 闹钟再去死：闹钟非精确、常晚几秒，那时应用已不在前台，
 * Android 14+ 会以“Background activity launch blocked”拦下这次启动，用户被丢回桌面。
 */
fun Context.restartApp() {
    val launch = Intent(this, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    startActivity(launch)
    exitProcess(0)
}
