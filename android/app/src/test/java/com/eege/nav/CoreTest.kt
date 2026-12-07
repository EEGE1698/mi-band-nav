package com.eege.nav

import com.eege.nav.core.DirectionTable
import com.eege.nav.core.DirectionTableSamples
import com.eege.nav.core.Distance
import com.eege.nav.core.ManeuverGate
import com.eege.nav.core.NavFormat
import com.eege.nav.core.TriggerEngine
import com.eege.nav.extract.FieldNoise
import com.eege.nav.extract.FieldPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectionTableTest {

    /** §4.2 的已知誤判樣本，一個都不能錯。 */
    @Test
    fun knownSamples() {
        for ((input, expected) in DirectionTableSamples.cases) {
            assertEquals(input, expected, DirectionTable.parse(input).direction?.label)
        }
    }

    /** §4.2：絕不可用「左」「右」做子字串比對。 */
    @Test
    fun streetNamesContainingDirectionWordsAreNotDirections() {
        val streets = listOf(
            "左岸大路", "右堤街", "左轉彎道路段", "右堤路", "範例東路六段",
            "經過典藏咖啡館 - 民權店(位於右手邊 5.7 公里)",
        )
        for (s in streets) assertNull(s, DirectionTable.parse(s).direction)
    }

    /** 同時含左與右時，只有開頭那個算數。 */
    @Test
    fun onlyLeadingVerbCounts() {
        val p = DirectionTable.parse("向左轉進入右堤街")
        assertEquals(DirectionTable.Side.LEFT, p.direction?.side)
        assertEquals("右堤街", p.street)
    }

    @Test
    fun blankIsNoDirection() {
        assertNull(DirectionTable.parse(null).direction)
        assertNull(DirectionTable.parse("   ").direction)
    }
}

class DistanceTest {

    /** §3.1 三個範圍的格式，且最長 5 字元。 */
    @Test
    fun titleFormat() {
        assertEquals("20m", Distance.formatTitle(20.0))
        assertEquals("300m", Distance.formatTitle(300.0))
        assertEquals("950m", Distance.formatTitle(950.0))
        assertEquals("1.3k", Distance.formatTitle(1300.0))
        assertEquals("18.8k", Distance.formatTitle(18_800.0))
        assertEquals("188k", Distance.formatTitle(188_000.0))
    }

    @Test
    fun titleNeverExceedsFiveChars() {
        var m = 1.0
        while (m < 5_000_000.0) {
            assertTrue("$m -> ${Distance.formatTitle(m)}", Distance.formatTitle(m).length <= 5)
            m *= 1.07
        }
    }

    /** 99.97 km 不可印成 6 字元的 "100.0k"。 */
    @Test
    fun kilometreBoundary() {
        assertEquals("100k", Distance.formatTitle(99_970.0))
        assertEquals("99.9k", Distance.formatTitle(99_900.0))
        assertEquals("1.0k", Distance.formatTitle(999.6))
    }

    @Test
    fun strictAcceptsOnlyPureDistanceFields() {
        assertEquals(300.0, Distance.parseStrict("300 公尺").meters)
        assertEquals(300.0, Distance.parseStrict("300公尺").meters)
        assertEquals(1300.0, Distance.parseStrict("1.3 公里").meters)
        assertEquals(1300.0, Distance.parseStrict("1.3km").meters)
    }

    /** §7.5 的核心防線：ETA／總剩餘欄位不可被當成「到下個轉彎的距離」。 */
    @Test
    fun strictRejectsEtaAndMixedFields() {
        assertNull(Distance.parseStrict("18:32 · 25 分鐘 · 12 公里").meters)
        assertNull(Distance.parseStrict("49 公里 · 1 小時 5 分鐘").meters)
        assertNull(Distance.parseStrict("預計 14:05 抵達").meters)
        assertNull(Distance.parseStrict("300 公尺後向右轉").meters)
        assertNull(Distance.parseStrict("範例東路").meters)
    }

    /** 釘選後才允許「距離開頭、後面接別的」。 */
    @Test
    fun leadingIsPermissiveOnlyAtTheFront() {
        assertEquals(300.0, Distance.parseLeading("300 公尺後向右轉").meters)
        assertNull(Distance.parseLeading("向右轉 300 公尺後").meters)
    }

    @Test
    fun fallbackTitleTruncatesToFive() {
        assertEquals("向右轉進入", Distance.fallbackTitle("向右轉進入範例東路"))
        assertEquals("--", Distance.fallbackTitle(null))
    }
}

class TriggerEngineTest {

    private var t = 0L
    private fun engine() = TriggerEngine { t }

    /** T1：maneuver 改變就推播；距離變化不算改變（§2.1）。 */
    @Test
    fun t1OnlyOnManeuverChange() {
        val e = engine()
        assertEquals(TriggerEngine.Trigger.NEW_MANEUVER, e.evaluate("右轉|範例東路", 900.0).trigger)
        t += 1000
        assertTrue(!e.evaluate("右轉|範例東路", 880.0).push)
        t += 1000
        assertTrue(!e.evaluate("右轉|範例東路", 860.0).push)
        t += 1000
        assertEquals(TriggerEngine.Trigger.NEW_MANEUVER, e.evaluate("左轉|範例路", 400.0).trigger)
    }

    /** T2：起始 > 700m 的路段，距離首次跌破 300m 推一次，每段限一次。 */
    @Test
    fun t2FiresOncePerSegment() {
        val e = engine()
        e.evaluate("右轉|範例東路", 900.0)
        t += 1000
        assertTrue(!e.evaluate("右轉|範例東路", 400.0).push)
        t += 1000
        assertEquals(TriggerEngine.Trigger.APPROACH, e.evaluate("右轉|範例東路", 290.0).trigger)
        t += 1000
        assertTrue(!e.evaluate("右轉|範例東路", 200.0).push)
    }

    /** §2.2 已知副作用：起始距離 ≤ 700m 的路段不會有第二次提醒。已確認可接受。 */
    @Test
    fun t2SkippedForShortSegments() {
        val e = engine()
        e.evaluate("右轉|範例東路", 600.0)
        t += 1000
        assertTrue(!e.evaluate("右轉|範例東路", 290.0).push)
        t += 1000
        assertTrue(!e.evaluate("右轉|範例東路", 100.0).push)
    }

    /** T3：同一 maneuver 距上次推播 ≥ 5 分鐘補推一次。 */
    @Test
    fun t3AfterFiveMinutes() {
        val e = engine()
        e.evaluate("直行|台1線", 5000.0)
        t += 4 * 60_000
        assertTrue(!e.evaluate("直行|台1線", 4000.0).push)
        t += 61_000
        assertEquals(TriggerEngine.Trigger.TIMEOUT, e.evaluate("直行|台1線", 3000.0).trigger)
    }

    /** 距離解析不出來時，T1／T3 仍須運作（§5.2 寧可沒方向也要即時）。 */
    @Test
    fun worksWithoutDistance() {
        val e = engine()
        assertEquals(TriggerEngine.Trigger.NEW_MANEUVER, e.evaluate("右轉|範例東路", null).trigger)
        t += 5 * 60_000
        assertEquals(TriggerEngine.Trigger.TIMEOUT, e.evaluate("右轉|範例東路", null).trigger)
    }
}

/**
 * 實機回歸（Samsung S25 / Android 16 / Google Maps Live Update）。
 *
 * 欄位內容是 `adb shell dumpsys notification --noredact` 撈到的真實 extras，
 * key 加上 Layer 1 的 `L1:` 前綴，與 [com.eege.nav.extract.Layer1StandardExtras] 的輸出一致
 * （數字、布林也會被轉成字串，所以 `0`、`true` 這類值也在裡面）。
 *
 * 症狀：手環上出現標題 `andro`、內文 `androidx.core.app.NotificationCompat$ProgressStyle`，
 * 或標題 `com.g`、內文 `com.google.android.apps.maps`，而且與真轉彎交替連發。
 */
class MapsNoiseRegressionTest {

    private val template = "androidx.core.app.NotificationCompat\$ProgressStyle"
    private val platformTemplate = "android.app.Notification\$ProgressStyle"

    /** 導航剛開始的佔位通知。真正撿到過的垃圾是 pde_noti_pkg（One UI 塞的）。 */
    private val placeholder = linkedMapOf(
        "L1:android.title" to "正在啟動導航…",
        "L1:android.progress" to "0",
        "L1:android.progressMax" to "0",
        "L1:android.showWhen" to "true",
        "L1:android.colorized" to "true",
        "L1:pde_noti_pkg" to "com.google.android.apps.maps",
        "L1:pde_noti_id" to "1",
        "L1:pde_enqueued_time_ms" to "1792507220675",
    )

    /** 行程總覽形態（使用者截圖上方那張卡片）。沒有轉彎方向。 */
    private val tripOverview = linkedMapOf(
        "L1:android.title" to "步行 3 分鐘 (約 200 公尺)",
        "L1:android.subText" to "12:30 抵達 · 範例生活館 中央店(社區店)",
        "L1:android.template" to platformTemplate,
        "L1:androidx.core.app.extra.COMPAT_TEMPLATE" to template,
        "L1:android.progress" to "0",
        "L1:android.progressMax" to "687",
        "L1:pde_noti_pkg" to "com.google.android.apps.maps",
    )

    /** 真正的轉彎指令（Live Update 形態）。距離在 android.ongoingActivityNoti.* 裡。 */
    private val liveUpdate = linkedMapOf(
        "L1:android.title" to "朝範例路123巷4弄前進",
        "L1:android.subText" to "12:00 抵達",
        "L1:android.ongoingActivityNoti.primaryInfo" to "0 公尺",
        "L1:android.ongoingActivityNoti.chipExpandedText" to "0 公尺",
        "L1:android.ongoingActivityNoti.nowbarPrimaryInfo" to "0 公尺",
        "L1:android.ongoingActivityNoti.secondaryInfo" to "前往範例路123巷4弄",
        "L1:android.ongoingActivityNoti.nowbarSecondaryInfo" to "前往範例路123巷4弄",
        "L1:android.template" to platformTemplate,
        "L1:androidx.core.app.extra.COMPAT_TEMPLATE" to template,
        "L1:android.progress" to "0",
        "L1:android.progressMax" to "687",
        "L1:pde_noti_pkg" to "com.google.android.apps.maps",
        "L3:android.progress" to "0",
        "L3:android.progressMax" to "687",
    )

    private fun select(fields: Map<String, String>) = FieldPolicy.select(fields, null, null)

    @Test
    fun placeholderNeverSurfacesThePackageName() {
        val sel = select(placeholder)
        assertEquals("正在啟動導航…", sel.maneuverText)
        val parsed = DirectionTable.parse(sel.maneuverText)
        assertNull(parsed.direction)
        assertTrue(ManeuverGate.skipReason(parsed, sel.maneuverPinned) != null)
    }

    @Test
    fun tripOverviewNeverSurfacesTheTemplateName() {
        val sel = select(tripOverview)
        // 修正前這裡是 androidx.core.app.NotificationCompat$ProgressStyle（標題變成 "andro"）
        assertTrue(sel.maneuverText != template)
        assertTrue(sel.maneuverText != platformTemplate)
        assertNull(sel.distanceMeters)
        val parsed = DirectionTable.parse(sel.maneuverText)
        assertTrue(ManeuverGate.skipReason(parsed, sel.maneuverPinned) != null)
    }

    @Test
    fun liveUpdateStillProducesTheRealInstruction() {
        val sel = select(liveUpdate)
        assertEquals(0.0, sel.distanceMeters)
        assertEquals(false, sel.ambiguous)
        val parsed = DirectionTable.parse(sel.maneuverText)
        assertEquals("直行", parsed.direction?.label)
        assertEquals("範例路123巷4弄", parsed.street)
        assertNull(ManeuverGate.skipReason(parsed, sel.maneuverPinned))

        val push = NavFormat.build(sel.distanceMeters, sel.maneuverText, parsed)
        assertEquals("0m", push.title)
        assertEquals("直行 範例路123巷4弄", push.body)
    }

    /** 核心症狀：垃圾通知與真指令交替出現時，TriggerEngine 只能看到真指令。 */
    @Test
    fun alternatingJunkDoesNotRetriggerT1() {
        var t = 0L
        val engine = TriggerEngine { t }
        var pushes = 0
        // Maps 每秒更新；真轉彎與垃圾通知交替
        val feed = listOf(placeholder, liveUpdate, tripOverview, liveUpdate, tripOverview, liveUpdate, placeholder, liveUpdate)
        for (fields in feed) {
            t += 1000
            val sel = select(fields)
            val parsed = DirectionTable.parse(sel.maneuverText)
            if (ManeuverGate.skipReason(parsed, sel.maneuverPinned) != null) continue
            val key = (parsed.direction?.label ?: "?") + "|" + parsed.street
            if (engine.evaluate(key, sel.distanceMeters).push) pushes++
        }
        assertEquals(1, pushes)
    }

    @Test
    fun pinnedManeuverBypassesTheGate() {
        // 使用者釘選了某欄位當動作 —— 語意由人確認，即使判定表不認得也放行
        val sel = FieldPolicy.select(tripOverview, null, "L1:android.title")
        assertTrue(sel.maneuverPinned)
        assertNull(ManeuverGate.skipReason(DirectionTable.parse(sel.maneuverText), sel.maneuverPinned))
    }
}

class FieldNoiseTest {

    @Test
    fun classAndPackageNamesAreNoise() {
        assertTrue(FieldNoise.isNoise("L1:x", "androidx.core.app.NotificationCompat\$ProgressStyle"))
        assertTrue(FieldNoise.isNoise("L1:x", "android.app.Notification\$ProgressStyle"))
        assertTrue(FieldNoise.isNoise("L1:x", "com.google.android.apps.maps"))
    }

    @Test
    fun knownMetadataKeysAreNoiseWhateverTheValue() {
        assertTrue(FieldNoise.isNoise("L1:android.template", "x"))
        assertTrue(FieldNoise.isNoise("L1:androidx.core.app.extra.COMPAT_TEMPLATE", "x"))
        assertTrue(FieldNoise.isNoise("L1:pde_noti_id", "1"))
    }

    @Test
    fun realInstructionsAndStreetsAreNotNoise() {
        val ok = listOf(
            "向左轉進入右堤街", "朝範例路123巷4弄前進", "0 公尺", "300 公尺", "12:00 抵達",
            "步行 3 分鐘 (約 200 公尺)", "7-ELEVEN", "台1線", "St.Louis", "範例東路六段",
        )
        for (s in ok) assertTrue(s, !FieldNoise.isNoise("L1:android.title", s))
    }
}
