package com.eege.nav

import com.eege.nav.core.DirectionTable
import com.eege.nav.core.DirectionTableSamples
import com.eege.nav.core.Distance
import com.eege.nav.core.TriggerEngine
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
