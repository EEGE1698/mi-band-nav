package com.eege.nav.diag

import android.graphics.drawable.Icon
import com.eege.nav.core.DirectionTable
import com.eege.nav.extract.Extraction
import com.eege.nav.extract.FieldPolicy
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * §12.3 診斷面板的資料來源。
 *
 * 面板不是拋棄式工具，而是 V1／V5／V7 的量測儀器，所以這裡保留的是**完整**內容：
 * dumpsys 會截斷、會 redact、看不到圖示，因此該看的東西都得自己留一份。
 *
 * 全部放在記憶體：只在開發期使用，重開 App 歸零是可接受的。
 */
object DiagRepository {

    private val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    data class MapsDump(
        val at: Long,
        val pkg: String,
        val key: String,
        val ongoing: Boolean,
        val extraction: Extraction,
        val selection: FieldPolicy.Selection,
        val maneuver: DirectionTable.Parsed,
        val engineState: String,
        val decision: String,
        /** §12.3 largeIcon / smallIcon 要直接渲染，所以留 Icon 讓面板自己 load */
        val smallIcon: Icon?,
        val largeIcon: Icon?,
    )

    data class PushRecord(
        val at: Long,
        val id: Int,
        val title: String,
        val body: String,
        val reason: String,
    )

    @Volatile
    var lastMaps: MapsDump? = null
        private set

    @Volatile
    var lastPush: PushRecord? = null
        private set

    private const val LOG_CAP = 300
    private val logLines = ArrayDeque<String>()

    @Synchronized
    fun event(msg: String) {
        logLines.addFirst("${ts.format(Date())}  $msg")
        while (logLines.size > LOG_CAP) logLines.removeLast()
    }

    @Synchronized
    fun log(): List<String> = logLines.toList()

    @Synchronized
    fun clearLog() = logLines.clear()

    fun recordMaps(d: MapsDump) {
        lastMaps = d
    }

    fun recordPush(id: Int, title: String, body: String, reason: String) {
        lastPush = PushRecord(System.currentTimeMillis(), id, title, body, reason)
        // V2 爆發延遲、V3 冷連線首則延遲都靠這條時間戳來對時
        event("推播 #$id [$reason]  「$title」 / 「$body」")
    }

    fun stamp(t: Long): String = ts.format(Date(t))
}
