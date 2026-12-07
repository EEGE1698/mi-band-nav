package com.eege.nav.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.eege.nav.R
import com.eege.nav.diag.DiagRepository

/**
 * §6 通知管理。
 *
 *   N1 每則推播使用新的 notification ID
 *   N2 不取消先前通知 —— Zepp Life 會把手機端的清除同步到手環，取消等於把手環上的訊息也抹掉
 *   N3 導航結束時統一清除本趟通知
 *   N4 手環緩衝區有限，舊訊息被擠出可接受
 *   N5 channel 先用 IMPORTANCE_DEFAULT 確保鏈路暢通
 */
object Publisher {

    const val CHANNEL_ID = "nav"
    private const val FIRST_ID = 1000

    private val tripIds = ArrayList<Int>()
    private var nextId = FIRST_ID

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        // §N5：先用 IMPORTANCE_DEFAULT 確保鏈路暢通，之後再視情況調降。
        val ch = NotificationChannel(CHANNEL_ID, "導航推播", NotificationManager.IMPORTANCE_DEFAULT)
        ch.description = "轉發給 Zepp Life 的轉彎提示"
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
    }

    /**
     * §N1 每次都用新的 ID，§N2 不動先前的通知。
     * §2.3 不節流、不排隊、不折疊 —— 呼叫到就發，沒有任何延遲。
     */
    fun push(ctx: Context, title: String, body: String, reason: String) {
        ensureChannel(ctx)
        val id = nextId++
        tripIds += id

        val n = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nav)
            .setContentTitle(title)
            .setContentText(body)
            // 內文不限字數、可滑動查看（§3.2）
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            // 每則都要真的響一次，否則手環不會震
            .setOnlyAlertOnce(false)
            .setAutoCancel(false)
            .setLocalOnly(false)
            .build()

        try {
            NotificationManagerCompat.from(ctx).notify(id, n)
            DiagRepository.recordPush(id, title, body, reason)
        } catch (se: SecurityException) {
            // §12.4：Android 13+ 沒拿到 POST_NOTIFICATIONS 時通知會被靜默丟棄
            DiagRepository.event("推播失敗（缺 POST_NOTIFICATIONS 權限）: ${se.message}")
        }
    }

    /** §N3 導航結束時統一清除本趟通知。 */
    fun clearTrip(ctx: Context) {
        val nm = NotificationManagerCompat.from(ctx)
        val n = tripIds.size
        tripIds.forEach { runCatching { nm.cancel(it) } }
        tripIds.clear()
        DiagRepository.event("導航結束，清除本趟 $n 則通知（§N3）")
    }
}
