package com.eege.nav.extract

import android.app.Notification
import android.content.Context

/**
 * §7.2 依序嘗試三層，取第一個解析成功者，並記錄命中層數。
 *
 * 實作上三層**都會跑**，因為 §12.3 要求診斷面板顯示「三層抽取各自的結果與成敗」；
 * 但 [Extraction.hitLayer] 仍然只記第一個成功的層，欄位也依層別順序合併，
 * 讓 §7.5 的欄位選擇優先採用低層別的結果。
 *
 * §7.3 實作紀律：每層各自 try-catch，失敗靜默降級；parser 失敗不得造成崩潰。
 */
object Extractor {

    fun extract(ctx: Context, n: Notification): Extraction {
        val results = ArrayList<LayerResult>(3)

        results += safely(Layer.STANDARD_EXTRAS) { Layer1StandardExtras.extract(n) }
        results += safely(Layer.CUSTOM_VIEW) { Layer2CustomView.extract(ctx, n) }
        results += safely(Layer.PROGRESS_STYLE) { Layer3ProgressStyle.extract(n) }

        val merged = LinkedHashMap<String, String>()
        for (r in results) merged.putAll(r.fields)

        return Extraction(
            hitLayer = results.firstOrNull { it.ok }?.layer,
            layers = results,
            fields = merged,
            form = runCatching { Layer3ProgressStyle.formOf(n) }.getOrDefault("未知"),
        )
    }

    private inline fun safely(layer: Layer, block: () -> LayerResult): LayerResult =
        try {
            block()
        } catch (t: Throwable) {
            LayerResult(layer, false, "例外：${t.javaClass.simpleName} ${t.message}", emptyMap())
        }
}
