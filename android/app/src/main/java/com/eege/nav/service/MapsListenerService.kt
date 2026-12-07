package com.eege.nav.service

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.eege.nav.core.DirectionTable
import com.eege.nav.core.ManeuverGate
import com.eege.nav.core.NavFormat
import com.eege.nav.core.TriggerEngine
import com.eege.nav.diag.DiagRepository
import com.eege.nav.extract.Extractor
import com.eege.nav.extract.FieldPolicy

/**
 * 資料鏈路的第一段：接住 Google Maps 每秒更新的導航通知，翻譯後發出自己的本地通知，
 * 再由 Zepp Life 的 NotificationListener 轉發到手環。
 *
 * §2.3 不節流、不排隊、不折疊、不丟棄 —— 這個服務裡沒有任何 Handler.postDelayed 或佇列，
 * [TriggerEngine] 說要推就當場推。
 */
class MapsListenerService : NotificationListenerService() {

    companion object {
        const val MAPS_PKG = "com.google.android.apps.maps"
    }

    private val engine = TriggerEngine()
    private lateinit var policy: FieldPolicy

    /** 目前正在追的那則 Maps 導航通知，用來在它消失時判定導航結束（§N3） */
    private var navKey: String? = null

    override fun onCreate() {
        super.onCreate()
        policy = FieldPolicy(this)
        Publisher.ensureChannel(this)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        ListenerState.connected = true
        ListenerState.lastConnectedAt = System.currentTimeMillis()
        DiagRepository.event("onListenerConnected")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        ListenerState.connected = false
        ListenerState.lastDisconnectedAt = System.currentTimeMillis()
        DiagRepository.event("onListenerDisconnected —— 依 §12.2 立刻嘗試 rebind")
        // §12.2 呼叫時機之一
        ListenerRepair.rebind(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val s = sbn ?: return
        // §12.4 自我回呼：onNotificationPosted 會收到自己發出的通知，必須過濾
        if (s.packageName == packageName) return
        if (s.packageName != MAPS_PKG) return

        try {
            handleMaps(s)
        } catch (t: Throwable) {
            // §7.3 parser 失敗不得造成崩潰
            DiagRepository.event("處理 Maps 通知時例外：${t.javaClass.simpleName} ${t.message}")
        }
    }

    private fun handleMaps(s: StatusBarNotification) {
        val n = s.notification
        val extraction = Extractor.extract(this, n)
        val selection = policy.select(extraction.fields)
        val maneuver = DirectionTable.parse(selection.maneuverText)

        val ongoing = s.isOngoing
        val skipReason = ManeuverGate.skipReason(maneuver, selection.maneuverPinned)
        var decision: String
        // 被 ManeuverGate 擋下的通知：不推播、不動觸發器，也不蓋掉診斷面板上「最後一則有效通知」。
        var gated = false

        if (!ongoing) {
            // Maps 也會發非導航的通知（例如「已儲存」）。只有常駐的那則才是導航中。
            decision = "略過：非常駐通知（isOngoing=false）"
        } else if (skipReason != null) {
            // Maps 用同一個 key 輪流呈現「正在啟動導航…」「步行 3 分鐘…」與真正的轉彎指令。
            // 沒有方向的那幾種若照推，會與真指令交替觸發 T1，手環被刷屏（見 ManeuverGate）。
            navKey = s.key
            gated = true
            decision = "略過：$skipReason"
            // 連續相同的略過只記一次，免得 Maps 每秒更新就把事件記錄洗光
            DiagRepository.eventOnce("略過 Maps 通知「${selection.maneuverText ?: "（無文字）"}」：$skipReason")
        } else {
            navKey = s.key

            // §2.1 maneuver = 動作 + 街名，距離不參與識別
            val maneuverKey = (maneuver.direction?.label ?: "?") + "|" + maneuver.street
            val d = engine.evaluate(maneuverKey, selection.distanceMeters)

            if (d.push) {
                val out = NavFormat.build(
                    meters = selection.distanceMeters,
                    rawForTitle = selection.distanceKey?.let { extraction.fields[it] }
                        ?: selection.maneuverText,
                    maneuver = maneuver,
                )
                val reason = when (d.trigger) {
                    TriggerEngine.Trigger.NEW_MANEUVER -> "T1 新指令"
                    TriggerEngine.Trigger.APPROACH -> "T2 接近提醒"
                    TriggerEngine.Trigger.TIMEOUT -> "T3 逾時補推"
                    null -> "?"
                }
                Publisher.push(this, out.title, out.body, reason)
                decision = "推播（$reason）"
            } else {
                decision = "不推播（maneuver 未變、未跌破 300m、未逾時）"
            }
        }

        val dump = DiagRepository.MapsDump(
            at = System.currentTimeMillis(),
            pkg = s.packageName,
            key = s.key,
            ongoing = ongoing,
            extraction = extraction,
            selection = selection,
            maneuver = maneuver,
            engineState = engine.debugState(),
            decision = decision,
            smallIcon = runCatching { n.smallIcon }.getOrNull(),
            largeIcon = runCatching { n.getLargeIcon() }.getOrNull(),
        )
        if (gated) DiagRepository.recordIgnored(dump) else DiagRepository.recordMaps(dump)
    }

    /**
     * §N3 導航結束：偵測到我們一直在追的那則 Maps 通知消失，就統一清除本趟通知。
     */
    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val s = sbn ?: return
        if (s.packageName != MAPS_PKG) return
        if (s.key != navKey) return

        navKey = null
        engine.reset()
        Publisher.clearTrip(this)
    }
}
