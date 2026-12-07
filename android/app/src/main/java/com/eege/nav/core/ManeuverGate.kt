package com.eege.nav.core

/**
 * 一則 Maps 通知到底是不是「轉彎指令」的閘門。
 *
 * 實機上 Maps 會用**同一個通知 key**（`com.google.android.apps.maps|1`）輪流呈現不同內容：
 *   - 「正在啟動導航…」佔位（導航剛開始的瞬間）
 *   - 「步行 3 分鐘 (約 200 公尺)」這類行程總覽
 *   - 真正的轉彎指令（「向左轉進入…」「朝…前進」）
 *
 * 前兩種沒有任何可辨識的方向。以前的做法是「沒方向也照推，內文退用最長文字」，
 * 結果它們的 maneuver key 與真指令不同，兩邊交替出現時每次都被當成 T1「新指令」，
 * 手環上就是真轉彎、垃圾、真轉彎、垃圾……不停刷。
 *
 * 所以：**沒有可辨識方向的通知不推播，也不碰 [TriggerEngine] 的狀態**。
 * 寧可少推，不可亂推（與 §5.2、§7.5 同一個原則）。
 *
 * 例外：使用者在診斷面板釘選了「動作」欄位 —— 語意已由人確認，照該欄位的原文推。
 */
object ManeuverGate {

    /** @return null 表示放行；否則是略過的原因（會顯示在診斷面板）。 */
    fun skipReason(parsed: DirectionTable.Parsed, maneuverPinned: Boolean): String? = when {
        parsed.direction != null -> null
        maneuverPinned -> null
        else -> "沒有可辨識的轉彎方向（佔位／行程總覽通知），不推播、不動觸發器"
    }
}
