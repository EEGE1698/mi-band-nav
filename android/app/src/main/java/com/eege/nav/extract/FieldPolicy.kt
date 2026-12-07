package com.eege.nav.extract

import android.content.Context
import com.eege.nav.core.DirectionTable
import com.eege.nav.core.Distance

/**
 * §7.5 —— 決定「哪個欄位是到下個轉彎的距離」「哪個欄位是動作」。
 *
 * 規格的紅線是：**必須指定來源欄位，禁止「找第一個數字」**。抓錯會讓手環顯示
 * 「還有 49 公里」而實際 20 公尺後就要轉彎。所以這裡的行為是：
 *
 *   - 使用者在診斷面板釘選了欄位 → 完全照釘選的欄位讀，不再猜。
 *   - 沒釘選 → 自動判定，但只接受「整個欄位就是一段距離」（[Distance.parseStrict]），
 *     而且**只要有兩個欄位給出不同的距離就判定為模糊**，寧可不顯示距離。
 *
 * 模糊時 [Selection.distanceMeters] 為 null，標題退回 §3.1 的「原字串截前 5 字」，
 * 同時在診斷面板標紅要求釘選。這是刻意的：V5 還沒跑，寧可少顯示，不可顯示錯的。
 *
 * 判定前會先用 [FieldNoise] 剔除中繼資料欄位（template 類別名、One UI 的 pde_* 等）。
 * 實際判定邏輯在 companion 的純函式 [select]，不依賴 Context，方便單元測試。
 */
class FieldPolicy(ctx: Context) {

    private val prefs = ctx.getSharedPreferences("field_policy", Context.MODE_PRIVATE)

    var pinnedDistanceKey: String?
        get() = prefs.getString(KEY_DISTANCE, null)
        set(v) = prefs.edit().apply { if (v == null) remove(KEY_DISTANCE) else putString(KEY_DISTANCE, v) }.apply()

    var pinnedManeuverKey: String?
        get() = prefs.getString(KEY_MANEUVER, null)
        set(v) = prefs.edit().apply { if (v == null) remove(KEY_MANEUVER) else putString(KEY_MANEUVER, v) }.apply()

    data class Selection(
        val distanceMeters: Double?,
        val distanceKey: String?,
        val maneuverText: String?,
        val maneuverKey: String?,
        /** 動作欄位是使用者在面板釘選的（語意已由人確認） */
        val maneuverPinned: Boolean,
        /** 兩個以上欄位給出不同距離 —— 依 §7.5 一律不顯示距離 */
        val ambiguous: Boolean,
        /** 給診斷面板看的推理過程 */
        val notes: List<String>,
    )

    fun select(fields: Map<String, String>): Selection =
        select(fields, pinnedDistanceKey, pinnedManeuverKey)

    companion object {
        private const val KEY_DISTANCE = "pinned_distance_key"
        private const val KEY_MANEUVER = "pinned_maneuver_key"

        fun select(
            allFields: Map<String, String>,
            pinnedDistanceKey: String?,
            pinnedManeuverKey: String?,
        ): Selection {
            val notes = ArrayList<String>()

            // 先剔除雜訊欄位；使用者明確釘選的欄位例外（人說了算）。
            val noisy = allFields.filter { (k, v) ->
                FieldNoise.isNoise(k, v) && k != pinnedDistanceKey && k != pinnedManeuverKey
            }
            val fields = if (noisy.isEmpty()) allFields else allFields - noisy.keys
            if (noisy.isNotEmpty()) notes += "已剔除 ${noisy.size} 個雜訊欄位：" + noisy.keys.joinToString("、")

            // ---------- 距離 ----------
            var distMeters: Double? = null
            var distKey: String? = null
            var ambiguous = false

            val pinD = pinnedDistanceKey
            if (pinD != null && fields.containsKey(pinD)) {
                // 釘選過 = 語意已由人確認，允許「距離開頭、後面接別的」
                val r = Distance.parseLeading(fields[pinD])
                distMeters = r.meters
                distKey = pinD
                notes += "距離：使用釘選欄位 $pinD → " +
                    (r.meters?.let { "%.0f m".format(it) } ?: "解析失敗(${r.reject})")
            } else {
                if (pinD != null) notes += "距離：釘選欄位 $pinD 這次不存在，改為自動判定"
                val hits = fields.mapNotNull { (k, v) ->
                    val r = Distance.parseStrict(v)
                    r.meters?.let { k to it }
                }
                when {
                    hits.isEmpty() -> notes += "距離：沒有任何欄位是純距離"
                    hits.map { it.second }.distinct().size == 1 -> {
                        distKey = hits.first().first
                        distMeters = hits.first().second
                        notes += "距離：自動判定 $distKey → %.0f m".format(distMeters)
                        if (hits.size > 1) notes += "（${hits.size} 個欄位值相同，不算模糊）"
                    }
                    else -> {
                        ambiguous = true
                        notes += "距離：模糊！" + hits.joinToString("、") { "${it.first}=%.0fm".format(it.second) } +
                            " —— 依 §7.5 不顯示距離，請在下方釘選正確欄位"
                    }
                }
            }

            // ---------- 動作 ----------
            var manText: String? = null
            var manKey: String? = null
            var manPinned = false

            val pinM = pinnedManeuverKey
            if (pinM != null && fields.containsKey(pinM)) {
                manKey = pinM
                manText = fields[pinM]
                manPinned = true
                notes += "動作：使用釘選欄位 $pinM"
            } else {
                if (pinM != null) notes += "動作：釘選欄位 $pinM 這次不存在，改為自動判定"
                // 優先選「方向判定表認得的」欄位 —— 這比任何欄位名稱猜測都可靠
                val matched = fields.entries.firstOrNull { (k, v) ->
                    k != distKey && DirectionTable.parse(v).direction != null
                }
                if (matched != null) {
                    manKey = matched.key
                    manText = matched.value
                    notes += "動作：自動判定 $manKey（方向判定表命中 " +
                        "${DirectionTable.parse(matched.value).ruleId}）"
                } else {
                    // 判定表都不認得 —— 退而求其次挑最長的非距離文字，至少街名還在。
                    // 注意：這只是給診斷面板看的；呼叫端（MapsListenerService）在沒有方向時
                    // 不會推播，見 ManeuverGate。
                    val longest = fields.entries
                        .filter { it.key != distKey && Distance.parseStrict(it.value).meters == null }
                        .maxByOrNull { it.value.length }
                    manKey = longest?.key
                    manText = longest?.value
                    notes += if (longest != null)
                        "動作：判定表無命中，最長文字欄位是 ${longest.key}（沒有方向 → 這則不會推播）"
                    else
                        "動作：找不到任何可用欄位"
                }
            }

            return Selection(
                distanceMeters = if (ambiguous) null else distMeters,
                distanceKey = distKey,
                maneuverText = manText,
                maneuverKey = manKey,
                maneuverPinned = manPinned,
                ambiguous = ambiguous,
                notes = notes,
            )
        }
    }
}
