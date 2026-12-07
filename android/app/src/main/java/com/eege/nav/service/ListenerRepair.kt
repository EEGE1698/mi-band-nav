package com.eege.nav.service

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import com.eege.nav.diag.DiagRepository

/**
 * §12.2 NotificationListenerService 幽靈失效。
 *
 * 現象：開發期間服務逐漸不可靠直到完全停止。套件更新時系統會 unbind 服務，
 * 但缺乏機制通知它不會重新綁定。**這是框架層行為，不是程式錯誤。**
 *
 * 修法：把 listener 元件 DISABLED → ENABLED（兩次皆帶 DONT_KILL_APP），
 * 接著呼叫 requestRebind()。
 *
 * 呼叫時機：App 啟動時、onListenerDisconnected() 回呼內、診斷面板手動按鈕。
 *
 * 注意：此法非 100% 有效，部分裝置上服務死亡後無法救回，重開機仍是最後手段。
 */
object ListenerRepair {

    fun component(ctx: Context) = ComponentName(ctx, MapsListenerService::class.java)

    fun rebind(ctx: Context): String {
        val cn = component(ctx)
        return try {
            val pm = ctx.packageManager
            pm.setComponentEnabledSetting(
                cn,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
            pm.setComponentEnabledSetting(
                cn,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
            NotificationListenerService.requestRebind(cn)
            DiagRepository.event("已送出 rebind 請求（DISABLED→ENABLED + requestRebind）")
            "已送出 rebind 請求"
        } catch (t: Throwable) {
            DiagRepository.event("rebind 失敗：${t.javaClass.simpleName} ${t.message}")
            "rebind 失敗：${t.message}"
        }
    }

    /** 使用者是否已在系統設定裡授予通知存取權。連線狀態另見 [ListenerState]。 */
    fun isAccessGranted(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(
            ctx.contentResolver, "enabled_notification_listeners"
        ).orEmpty()
        val cn = component(ctx)
        return enabled.split(':').any {
            val c = ComponentName.unflattenFromString(it)
            c != null && c.packageName == cn.packageName && c.className == cn.className
        }
    }
}

/** §12.3 診斷面板要顯示 listener 連線狀態，由 onListenerConnected/Disconnected 維護。 */
object ListenerState {
    @Volatile var connected: Boolean = false
    @Volatile var lastConnectedAt: Long = 0L
    @Volatile var lastDisconnectedAt: Long = 0L
}
