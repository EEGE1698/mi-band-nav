package com.eege.nav.extract

/**
 * 不可能是「距離」或「動作」的欄位。[FieldPolicy] 判定時一律先把它們剔除。
 *
 * 診斷面板仍會列出這些欄位（V5 要看完整 extras），只是不會被拿去推播。
 *
 * 實機（Samsung / Android 16 / Maps Live Update）上實際撿到過的雜訊：
 *   - androidx.core.app.extra.COMPAT_TEMPLATE = "androidx.core.app.NotificationCompat$ProgressStyle"
 *   - android.template                         = "android.app.Notification$ProgressStyle"
 *   - pde_noti_pkg                             = "com.google.android.apps.maps"
 *     （pde_* 是 One UI 自己塞進每則通知 extras 的欄位，不是 Maps 給的）
 *
 * 這些都曾在「沒有任何欄位認得出方向」時被「退用最長文字欄位」撿走，
 * 結果手環上出現 `andro` / `com.g` 這種標題。
 */
object FieldNoise {

    /** 欄位名稱（已去掉 `L1:` 之類的層別前綴）確定是中繼資料。 */
    private val noiseKeys = setOf(
        "android.template",
        "androidx.core.app.extra.COMPAT_TEMPLATE",
    )

    private val noisePrefixes = listOf("pde_")

    /**
     * 看起來像類別名稱／套件名稱：沒有空白、至少三段、每段是合法識別字。
     * 不論欄位名稱是什麼都適用，所以日後別的廠商塞進別的 key 也擋得住。
     * 至少要兩個點，避免誤傷 `St.Louis` 這類只有一個點的字串。
     */
    private val identifier = Regex("""^[A-Za-z_][\w$]*(?:\.[A-Za-z_][\w$]*){2,}$""")

    private val layerPrefix = Regex("""^L\d+:""")

    fun isNoise(key: String, value: String): Boolean {
        val name = key.replace(layerPrefix, "")
        if (name in noiseKeys) return true
        if (noisePrefixes.any { name.startsWith(it) }) return true
        return identifier.matches(value.trim())
    }
}
