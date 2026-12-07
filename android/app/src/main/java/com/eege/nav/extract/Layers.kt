package com.eege.nav.extract

import android.app.Notification
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

/**
 * §7.2 Layer 1 —— 標準 extras。全版本適用，Android 16 QPR1+ 最可能命中。
 *
 * 除了 §7.2 點名的幾個 key，這裡把 **所有** extras 都倒出來：§12.3 要求各欄位分開列，
 * 而 V5 還沒跑過，我們並不知道 Maps 實際用哪個 key 放「到下個轉彎的距離」。
 * 全部列出來就不必猜。
 */
object Layer1StandardExtras {

    /** §7.2 點名的欄位，排在前面顯示。字串常數是編譯期內聯的，不是 API 36 的類別引用。 */
    val NAMED = listOf(
        "android.title",
        "android.text",
        "android.bigText",
        "android.subText",
        "android.infoText",
        "android.title.big",
        // Android 16 的 shortCriticalText。key 名稱若有出入也無妨 —— 下面會把所有 key 都列出來。
        "android.shortCriticalText",
    )

    fun extract(n: Notification): LayerResult {
        val extras: Bundle = n.extras ?: return LayerResult(
            Layer.STANDARD_EXTRAS, false, "notification.extras 為 null", emptyMap()
        )

        val out = LinkedHashMap<String, String>()

        // 先放 §7.2 點名的欄位，維持固定順序
        for (k in NAMED) {
            val v = stringify(extras.get(k)) ?: continue
            if (v.isNotBlank()) out[Extraction.key(Layer.STANDARD_EXTRAS, k)] = v
        }
        // 再放其餘所有 key
        for (k in extras.keySet().orEmpty()) {
            if (k in NAMED) continue
            val v = stringify(runCatching { extras.get(k) }.getOrNull()) ?: continue
            if (v.isNotBlank()) out[Extraction.key(Layer.STANDARD_EXTRAS, k)] = v
        }

        val ok = out.isNotEmpty()
        return LayerResult(
            Layer.STANDARD_EXTRAS,
            ok,
            if (ok) "取得 ${out.size} 個欄位" else "extras 內沒有可用的文字欄位",
            out,
        )
    }

    /** 只把「看得懂的」型別轉成字串；Bitmap / Icon / PendingIntent 這類直接跳過。 */
    private fun stringify(v: Any?): String? = when (v) {
        null -> null
        is CharSequence -> v.toString()
        is Boolean, is Int, is Long, is Float, is Double -> v.toString()
        is Array<*> -> v.filterIsInstance<CharSequence>()
            .joinToString(" | ").ifBlank { null }
        else -> null
    }
}

/**
 * §7.2 Layer 2 —— 自訂 RemoteViews 內的文字，適用 Android 12–15。
 *
 * ⚠ 規格 §7.2 寫的是
 *   `NotificationCompat.DecoratedCustomViewStyle.getTextsFromContentView()`（API 24+，公開 API）。
 * androidx.core 的 `NotificationCompat.DecoratedCustomViewStyle` 並沒有這個方法 ——
 * 它是用來「產生」自訂樣式通知的，不是用來「讀取」別人的通知。
 *
 * 這裡改用等效的公開 API 作法，達成同一個目的、同樣不碰隱藏 API（§7.3）：
 *   `RemoteViews.apply()` 把對方的 RemoteViews 實體化成真的 View 樹，再遞迴收集 TextView 的文字。
 *
 * 需要 `<queries>` 宣告 Maps 套件（Android 11+ 套件可見性），已寫在 AndroidManifest 內。
 */
object Layer2CustomView {

    fun extract(ctx: Context, n: Notification): LayerResult {
        val sources = buildList {
            n.bigContentView?.let { add("big" to it) }
            n.contentView?.let { add("content" to it) }
            n.headsUpContentView?.let { add("headsUp" to it) }
        }
        if (sources.isEmpty()) {
            return LayerResult(
                Layer.CUSTOM_VIEW, false,
                "此通知沒有自訂 RemoteViews（標準樣式通知本來就沒有）", emptyMap()
            )
        }

        val out = LinkedHashMap<String, String>()
        val notes = StringBuilder()
        for ((tag, rv) in sources) {
            // §7.3 每層各自 try-catch，失敗靜默降級
            val texts = try {
                collectTexts(ctx, rv)
            } catch (t: Throwable) {
                notes.append("$tag: ${t.javaClass.simpleName} ${t.message}; ")
                continue
            }
            texts.forEachIndexed { i, s ->
                out[Extraction.key(Layer.CUSTOM_VIEW, "$tag[$i]")] = s
            }
            notes.append("$tag: ${texts.size} 段文字; ")
        }

        val ok = out.isNotEmpty()
        return LayerResult(Layer.CUSTOM_VIEW, ok, notes.toString().ifBlank { "無文字" }, out)
    }

    private fun collectTexts(ctx: Context, rv: android.widget.RemoteViews): List<String> {
        val parent = FrameLayout(ctx)
        val root = rv.apply(ctx, parent)
        val acc = ArrayList<String>()
        walk(root, acc)
        return acc
    }

    private fun walk(v: View, acc: MutableList<String>) {
        if (v is TextView) {
            val s = v.text?.toString()?.trim().orEmpty()
            if (s.isNotEmpty()) acc.add(s)
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) walk(v.getChildAt(i), acc)
        }
    }
}

/**
 * §7.2 Layer 3 —— Android 16 Live Updates / ProgressStyle。
 *
 * §7.3：API 36 的東西一律包在 SDK_INT 判斷內，且不使用反射。這裡只讀 extras 的字串 key
 * （字串常數編譯期內聯，不會在舊版產生 NoSuchFieldError），並用 `android.template` 判斷形態，
 * 因此完全不需要引用任何 API 36 的類別。
 *
 * §7.4：Live Update 的資格條件要求不得設定 customContentView，所以一旦 Maps 升格為
 * Live Update，文字必然回到標準 extras，Layer 1 就會命中，這一層只是過渡期的保險。
 */
object Layer3ProgressStyle {

    private val PROGRESS_KEYS = listOf(
        "android.progress",
        "android.progressMax",
        "android.progressIndeterminate",
        "android.shortCriticalText",
        "android.title.big",
    )

    fun extract(n: Notification): LayerResult {
        if (Build.VERSION.SDK_INT < 36) {
            return LayerResult(
                Layer.PROGRESS_STYLE, false,
                "SDK_INT=${Build.VERSION.SDK_INT} < 36，不適用", emptyMap()
            )
        }
        val extras = n.extras ?: return LayerResult(
            Layer.PROGRESS_STYLE, false, "extras 為 null", emptyMap()
        )
        val template = extras.getString("android.template").orEmpty()
        val isProgress = template.contains("ProgressStyle") ||
            PROGRESS_KEYS.any { extras.containsKey(it) }
        if (!isProgress) {
            return LayerResult(
                Layer.PROGRESS_STYLE, false,
                "template=\"$template\"，非 ProgressStyle", emptyMap()
            )
        }

        val out = LinkedHashMap<String, String>()
        for (k in PROGRESS_KEYS) {
            val v = runCatching { extras.get(k) }.getOrNull() ?: continue
            val s = v.toString().trim()
            if (s.isNotEmpty()) out[Extraction.key(Layer.PROGRESS_STYLE, k)] = s
        }
        val ok = out.isNotEmpty()
        return LayerResult(Layer.PROGRESS_STYLE, ok, "template=\"$template\"", out)
    }

    fun formOf(n: Notification): String {
        val template = n.extras?.getString("android.template").orEmpty()
        return when {
            Build.VERSION.SDK_INT >= 36 && template.contains("ProgressStyle") -> "ProgressStyle / Live Update"
            n.contentView != null || n.bigContentView != null -> "自訂 RemoteViews"
            template.isNotEmpty() -> "標準樣式（$template）"
            else -> "標準樣式"
        }
    }
}
