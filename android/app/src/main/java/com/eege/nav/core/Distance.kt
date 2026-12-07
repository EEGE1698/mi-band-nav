package com.eege.nav.core

import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * §3.1 標題格式 + §7.5 距離來源。
 *
 * §7.5 是這個檔案存在的理由：Maps 通知裡同時有「到下個轉彎的距離」與「總剩餘距離 / ETA」，
 * 抓錯會讓手環顯示「還有 49 公里」而實際 20 公尺後就要轉彎。因此：
 *
 *   1. 這裡只提供「給我一個欄位的字串，我告訴你它是不是距離」的能力，
 *      **不提供**「在一坨文字裡找第一個數字」的 API。挑欄位是 [FieldPolicy] 的事。
 *   2. [parseStrict] 要求整個欄位就是一段距離，其他一律拒絕。自動判定只用這個。
 *   3. [parseLeading] 允許「距離開頭、後面接別的」，只在使用者已於診斷面板釘選欄位、
 *      也就是語意已經人工確認過之後才使用。
 */
object Distance {

    /** 拒絕原因，診斷面板要顯示「為什麼這個欄位沒被當成距離」。 */
    enum class Reject { NONE, EMPTY, LOOKS_LIKE_ETA, NO_UNIT, NOT_PURE }

    data class Result(val meters: Double?, val reject: Reject)

    /** 帶有這些特徵的欄位是 ETA / 總剩餘，不是「到下個轉彎的距離」。 */
    private val clock = Regex("""\d{1,2}:\d{2}""")
    private val etaWords = listOf("抵達", "分鐘", "小時", "剩餘", "預計", "目的地", "行程")

    /** 整個欄位就是一段距離。 */
    private val pureDistance = Regex(
        """^\s*([0-9]+(?:[.,][0-9]+)?)\s*(公尺|公里|m|km)\s*$""",
        RegexOption.IGNORE_CASE,
    )

    /** 欄位以距離開頭，後面還有別的東西。 */
    private val leadingDistance = Regex(
        """^\s*([0-9]+(?:[.,][0-9]+)?)\s*(公尺|公里|m|km)(?![a-zA-Z])""",
        RegexOption.IGNORE_CASE,
    )

    private fun looksLikeEta(s: String): Boolean =
        clock.containsMatchIn(s) || etaWords.any { s.contains(it) }

    private fun toMeters(number: String, unit: String): Double? {
        val v = number.replace(',', '.').toDoubleOrNull() ?: return null
        return when (unit.lowercase(Locale.US)) {
            "公尺", "m" -> v
            "公里", "km" -> v * 1000.0
            else -> null
        }
    }

    /** 自動判定用：整個欄位必須就是一段距離。 */
    fun parseStrict(raw: String?): Result {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return Result(null, Reject.EMPTY)
        if (looksLikeEta(s)) return Result(null, Reject.LOOKS_LIKE_ETA)
        val m = pureDistance.find(s)
            ?: return Result(null, if (leadingDistance.containsMatchIn(s)) Reject.NOT_PURE else Reject.NO_UNIT)
        val meters = toMeters(m.groupValues[1], m.groupValues[2])
        return Result(meters, if (meters == null) Reject.NO_UNIT else Reject.NONE)
    }

    /** 使用者已在診斷面板釘選欄位後才用：允許距離之後還接別的文字。 */
    fun parseLeading(raw: String?): Result {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return Result(null, Reject.EMPTY)
        val m = leadingDistance.find(s) ?: return Result(null, Reject.NO_UNIT)
        val meters = toMeters(m.groupValues[1], m.groupValues[2])
        return Result(meters, if (meters == null) Reject.NO_UNIT else Reject.NONE)
    }

    /**
     * §3.1 標題 —— 純距離，不含任何中文，最長 5 字元。
     *
     *   < 1000 m      整數 + m      20m / 300m / 950m
     *   1 – 99.9 km   一位小數 + k  1.3k / 18.8k
     *   ≥ 100 km      整數 + k      188k
     */
    fun formatTitle(meters: Double): String {
        if (meters.isNaN() || meters < 0) return "?"
        val m = meters.roundToLong()
        if (m < 1000L) return "${m}m"
        val km = meters / 1000.0
        // 先四捨五入到一位小數再判斷分界，否則 99.97 km 會印成 6 字元的 "100.0k"
        val km1 = (km * 10).roundToLong() / 10.0
        val s = if (km1 < 100.0) String.format(Locale.US, "%.1fk", km1) else "${km.roundToInt()}k"
        return s.take(5)
    }

    /** §3.1 解析失敗時退回原字串截前 5 字。 */
    fun fallbackTitle(raw: String?): String = raw?.trim().orEmpty().take(5).ifEmpty { "--" }
}
