package com.eege.nav.core

/**
 * §2 觸發規則。
 *
 * §2.3 明確要求「不節流、不排隊、不折疊、不丟棄任何訊息」，所以這個類別**只決定**
 * 該不該推播，決定要推就立刻推，沒有任何延遲、合併或佇列。
 *
 * §2.1 maneuver = 動作 + 街名。距離變化不算內容改變 —— 這就是為什麼 Maps 每秒更新
 * 一次通知，這裡卻不會每秒推播一次。
 */
class TriggerEngine(private val now: () -> Long = System::currentTimeMillis) {

    enum class Trigger { NEW_MANEUVER, APPROACH, TIMEOUT }

    data class Decision(val push: Boolean, val trigger: Trigger?)

    companion object {
        /** T2 接近提醒的門檻 */
        const val APPROACH_METERS = 300.0

        /** T2 只在「本段夠長」時才有意義；起始距離 ≤ 700m 的路段不會有第二次提醒。
         *  §2.2 註記此副作用已確認可接受。 */
        const val MIN_SEGMENT_METERS = 700.0

        /** T3 逾時補推 */
        const val TIMEOUT_MS = 5 * 60 * 1000L
    }

    private var currentKey: String? = null
    private var segmentStartMeters: Double? = null
    private var approachFired = false
    private var lastPushAt = 0L

    /** 診斷面板要看的內部狀態 */
    fun debugState(): String = buildString {
        append("key=").append(currentKey ?: "-")
        append("  segStart=").append(segmentStartMeters?.let { "%.0fm".format(it) } ?: "-")
        append("  approachFired=").append(approachFired)
        append("  sinceLastPush=")
        append(if (lastPushAt == 0L) "-" else "${(now() - lastPushAt) / 1000}s")
    }

    fun reset() {
        currentKey = null
        segmentStartMeters = null
        approachFired = false
        lastPushAt = 0L
    }

    /**
     * @param maneuverKey 動作 + 街名組成的識別字串（§2.1）。呼叫端不可把距離放進來。
     * @param meters      到下個轉彎的距離；解析不出來時傳 null，此時 T2 無法評估，
     *                    但 T1／T3 仍照常運作。
     */
    fun evaluate(maneuverKey: String, meters: Double?): Decision {
        val t = now()

        // T1 新指令 —— maneuver 改變就立刻推播，並把這一段的狀態重設。
        if (maneuverKey != currentKey) {
            currentKey = maneuverKey
            segmentStartMeters = meters
            approachFired = false
            lastPushAt = t
            return Decision(true, Trigger.NEW_MANEUVER)
        }

        // T2 接近提醒 —— 距離首次跌破 300m，且本段起始距離 > 700m，每段限一次。
        val start = segmentStartMeters
        if (!approachFired && meters != null && start != null &&
            start > MIN_SEGMENT_METERS && meters < APPROACH_METERS
        ) {
            approachFired = true
            lastPushAt = t
            return Decision(true, Trigger.APPROACH)
        }

        // 起始距離沒抓到時（例如第一則就解析失敗），用後續第一個抓得到的距離補登記，
        // 否則這一段永遠不會有 T2。
        if (start == null && meters != null) segmentStartMeters = meters

        // T3 逾時補推
        if (t - lastPushAt >= TIMEOUT_MS) {
            lastPushAt = t
            return Decision(true, Trigger.TIMEOUT)
        }

        return Decision(false, null)
    }
}
