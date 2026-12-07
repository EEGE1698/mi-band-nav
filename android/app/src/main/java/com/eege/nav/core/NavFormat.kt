package com.eege.nav.core

/**
 * §3 顯示格式。
 *
 * §P3 標題被 App 圖示擋住，可用寬度只有中文約 3.5 字 / 英文約 5 字（已實測），
 * 所以標題是**純距離、不含任何中文**，把僅有的寬度全部讓給數字。
 * 方向與街名放內文，內文不限字數、可滑動（§3.2）。
 */
object NavFormat {

    data class Push(val title: String, val body: String)

    /**
     * @param meters      到下個轉彎的距離；null 代表 §7.5 判定不出來或模糊，此時標題退回原字串。
     * @param rawForTitle 標題退回時要截前 5 字的原字串（§3.1）
     * @param maneuver    方向判定結果
     * @param nextStep    下一步的描述，沒有就傳 null（§5 路線表未實作時通常為 null）
     */
    fun build(
        meters: Double?,
        rawForTitle: String?,
        maneuver: DirectionTable.Parsed,
        nextStep: String? = null,
    ): Push {
        val title = if (meters != null) Distance.formatTitle(meters) else Distance.fallbackTitle(rawForTitle)

        // §3.2 方向必須是第一個資訊；空格與換行盡量少。
        val head = maneuver.direction?.label
        val street = maneuver.street.trim()
        val body = buildString {
            when {
                head != null && street.isNotEmpty() -> append(head).append(' ').append(street)
                head != null -> append(head)
                // 判定不出方向時只報街名／原文 —— §5.2「寧可沒方向」
                else -> append(street)
            }
            if (!nextStep.isNullOrBlank()) append(" · 下一步 ").append(nextStep.trim())
        }.ifBlank { "—" }

        return Push(title, body)
    }
}
