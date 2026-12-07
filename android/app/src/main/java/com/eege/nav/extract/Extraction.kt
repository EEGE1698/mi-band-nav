package com.eege.nav.extract

/**
 * §7.2 三層抽取的結果模型。
 *
 * 欄位 key 一律加上層別前綴（`L1:android.title`、`L2:big[3]`…），因為：
 *   - §12.3 要求各欄位分開列出，才能辨識距離來源
 *   - §7.5 的釘選功能要能唯一指到某一層的某一個欄位
 */
enum class Layer(val n: Int, val label: String) {
    STANDARD_EXTRAS(1, "標準 extras"),
    CUSTOM_VIEW(2, "RemoteViews 文字"),
    PROGRESS_STYLE(3, "ProgressStyle / Live Update"),
}

data class LayerResult(
    val layer: Layer,
    val ok: Boolean,
    /** 失敗原因或補充說明，直接顯示在診斷面板上 */
    val note: String,
    val fields: Map<String, String>,
)

data class Extraction(
    /** 第一個成功的層；三層都失敗時為 null。§7.2 要求記錄命中層數。 */
    val hitLayer: Layer?,
    val layers: List<LayerResult>,
    /** 所有層的欄位合併，依層別排序，key 已加前綴 */
    val fields: LinkedHashMap<String, String>,
    /** 目前判定的通知形態，例如 "標準"／"自訂 RemoteViews"／"ProgressStyle" */
    val form: String,
) {
    companion object {
        fun key(layer: Layer, name: String) = "L${layer.n}:$name"
    }
}
