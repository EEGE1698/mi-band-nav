package com.eege.nav.core

/**
 * §4 方向判定。
 *
 * §4.4 要求判定表集中管理，所以整套規則只存在於這個檔案裡；其他地方一律呼叫
 * [DirectionTable.parse]，不得自行判斷方向。整套判定綁定手機語言為繁體中文。
 *
 * §4.2 絕對禁止用「左」「右」做子字串比對。已知誤判樣本（見 [DirectionTableSamples]）：
 *   - 左岸大路、右堤街          真實路名，含方向字但不是方向
 *   - 經過典藏咖啡館 - 民權店(位於右手邊 5.7 公里)
 *   - 向左轉進入右堤街          同時含左與右，只有開頭那個算數
 *
 * §4.3 的作法：每條規則都以 `^` 錨定字串開頭，比對完整動詞片語，動詞後面的東西一律
 * 視為街名。Google Maps 繁中句型固定「動詞在前、街名在後」，所以錨定開頭就足夠。
 */
object DirectionTable {

    /** 手環上真正要區分的東西。§4.1 最低要求是能分左右，其餘為加分。 */
    enum class Side { LEFT, RIGHT, NONE }

    /**
     * @param label 顯示在內文最前面的字（§3.2 方向必須是第一個資訊）
     * @param side  左右歸類，供 §4.1 的最低要求使用
     */
    data class Direction(val label: String, val side: Side)

    /**
     * @param direction null 表示這串字不是可辨識的轉彎指令 —— 依 §5.2「寧可沒方向」，
     *                  此時只報距離。
     * @param street    動詞後面的街名，可能為空字串。
     * @param ruleId    命中的規則，診斷面板用來說明「為什麼判成這個方向」。
     */
    data class Parsed(val direction: Direction?, val street: String, val ruleId: String)

    private data class Rule(
        val id: String,
        val pattern: Regex,
        val label: String,
        val side: Side,
    )

    private fun rule(id: String, regex: String, label: String, side: Side) =
        Rule(id, Regex(regex), label, side)

    /**
     * 規則依序比對，取第一個命中者。
     *
     * 排序原則：較長、較具體的動詞排前面。目前的句型之間沒有前綴包含關係
     * （「稍微向左轉」不以「向左轉」開頭），但新增規則時仍應維持這個順序，
     * 以免將來出現「向左轉」吃掉「向左轉彎後迴轉」這類情況。
     */
    private val rules: List<Rule> = listOf(
        // ---- §4.3 已確認的句型 ----
        rule("depart", "^朝(.*?)前進", "直行", Side.NONE),
        rule("turn_left", "^向左轉(?:進入)?(.*)", "左轉", Side.LEFT),
        rule("turn_right", "^向右轉(?:進入)?(.*)", "右轉", Side.RIGHT),
        rule("keep_left", "^靠左(?:以)?(?:繼續走|繼續行駛|行駛)?(.*)", "靠左", Side.LEFT),
        rule("keep_right", "^靠右(?:以)?(?:繼續走|繼續行駛|行駛)?(.*)", "靠右", Side.RIGHT),

        // ---- §4.3「尚需補齊」清單 ----
        rule("slight_left", "^稍微向左轉(?:進入)?(.*)", "微左", Side.LEFT),
        rule("slight_right", "^稍微向右轉(?:進入)?(.*)", "微右", Side.RIGHT),
        rule("sharp_left", "^向左急轉(?:進入)?(.*)", "急左", Side.LEFT),
        rule("sharp_right", "^向右急轉(?:進入)?(.*)", "急右", Side.RIGHT),
        rule("uturn", "^(?:進行)?迴轉(?:並前往|進入)?(.*)", "迴轉", Side.NONE),
        // 圓環：動詞在開頭，出口編號在句中；仍然錨定開頭，所以不會被街名污染。
        rule("roundabout", "^在圓環(?:處)?.*?(?:走|選擇).*?出口(?:，)?(?:進入)?(.*)", "圓環", Side.NONE),
        rule("exit_num", "^走(?:第)?\\s*[0-9０-９一二三四五六七八九十]+\\s*(?:號|個)?出口(?:，)?(?:進入)?(.*)", "出口", Side.NONE),
        rule("merge", "^併入(.*)", "併入", Side.NONE),
        rule("dest_left", "^目的地在您的左(?:手)?(?:側|邊)(.*)", "目的地左", Side.LEFT),
        rule("dest_right", "^目的地在您的右(?:手)?(?:側|邊)(.*)", "目的地右", Side.RIGHT),

        // ---- 補充：實務上常見但 §4.3 未列的直行類句型 ----
        rule("continue", "^繼續(?:直行|沿著|走|行駛)(.*)", "直行", Side.NONE),
        rule("straight", "^直行(?:通過|進入)?(.*)", "直行", Side.NONE),
        rule("ramp", "^上(.*?)(?:匝道|交流道)", "上匝道", Side.NONE),
    )

    /**
     * 圓環／出口的編號要留在 label 裡（「圓環3」比「圓環」有用），
     * 但編號在句中不在群組 1，所以另外抓一次。
     */
    private val exitNumber = Regex("(?:第)?\\s*([0-9０-９一二三四五六七八九十]+)\\s*(?:號|個)?出口")

    /**
     * @param maneuverText 通知裡的動作字串，例如「向右轉進入範例東路」。
     *                     呼叫端必須傳「動作欄位」的完整內容，不要先切過。
     */
    fun parse(maneuverText: String?): Parsed {
        val text = maneuverText?.trim().orEmpty()
        if (text.isEmpty()) return Parsed(null, "", "empty")

        for (r in rules) {
            val m = r.pattern.find(text) ?: continue
            val street = (m.groupValues.getOrNull(1) ?: "").trim().trimStart('，', ',', '、')
            var label = r.label
            if (r.id == "roundabout" || r.id == "exit_num") {
                exitNumber.find(text)?.groupValues?.getOrNull(1)?.let { label = r.label + it }
            }
            return Parsed(Direction(label, r.side), street, r.id)
        }
        // 沒有任何動詞命中 —— 例如「左岸大路」「經過…(位於右手邊 5.7 公里)」。
        // 依 §5.2，這種情況只報距離，絕不猜方向。
        return Parsed(null, text, "no_match")
    }
}

/**
 * §4.2 列出的已知誤判樣本，連同期待結果一起放在程式碼裡，
 * 讓單元測試與診斷面板都能直接引用同一份資料。
 */
object DirectionTableSamples {
    /** input to expected label (null = 必須判為「無方向」) */
    val cases: List<Pair<String, String?>> = listOf(
        "左岸大路" to null,
        "右堤街" to null,
        "經過典藏咖啡館 - 民權店(位於右手邊 5.7 公里)" to null,
        "向左轉進入右堤街" to "左轉",
        "向右轉進入左岸大路" to "右轉",
        "朝左岸大路前進" to "直行",
        "靠右以繼續行駛台1線" to "靠右",
        "靠左繼續走範例北路" to "靠左",
        "稍微向左轉進入範例街15巷" to "微左",
        "向右急轉進入範例路三段" to "急右",
        "迴轉" to "迴轉",
        "在圓環處走第3個出口，進入範例東路" to "圓環3",
        "走2號出口" to "出口2",
        "併入國道一號" to "併入",
        "目的地在您的右側" to "目的地右",
    )
}
