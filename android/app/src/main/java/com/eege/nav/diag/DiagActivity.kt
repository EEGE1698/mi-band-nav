package com.eege.nav.diag

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import com.eege.nav.core.DirectionTable
import com.eege.nav.core.DirectionTableSamples
import com.eege.nav.core.Distance
import com.eege.nav.extract.FieldNoise
import com.eege.nav.extract.FieldPolicy
import com.eege.nav.service.ListenerRepair
import com.eege.nav.service.ListenerState
import com.eege.nav.service.Publisher

/**
 * §12.3 診斷面板。
 *
 * 這不是拋棄式工具，而是量測儀器：V1（震動感受度）、V2（爆發延遲）、V3（冷連線延遲）、
 * V5（extras 實際內容）、V7（第一屏字數）全都靠它產生數據。
 * dumpsys 會截斷、會 redact、看不到圖示，所以該顯示的一項都不能省。
 *
 * 刻意不引入任何 UI 框架：整個畫面用程式碼堆出來，減少建置期的變數。
 */
class DiagActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var dynamic: LinearLayout
    private lateinit var policy: FieldPolicy

    private val refresh = object : Runnable {
        override fun run() {
            rebuildDynamic()
            ui.postDelayed(this, 800)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        policy = FieldPolicy(this)
        Publisher.ensureChannel(this)

        // §12.2 呼叫時機之一：App 啟動時
        ListenerRepair.rebind(this)
        requestPostNotificationsIfNeeded()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(24))
        }
        buildStatic(root)
        dynamic = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(dynamic)

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        ui.post(refresh)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(refresh)
    }

    // ------------------------------------------------------------------ 靜態區

    private fun buildStatic(root: LinearLayout) {
        root.addView(h1("導航推播 · 診斷面板"))

        root.addView(h2("權限與連線"))
        root.addView(btn("開啟「通知存取」設定") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        root.addView(btn("開啟本 App 的通知設定") {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        })
        root.addView(btn("開啟 App info（§12.4 解鎖受限設定）") {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.fromParts("package", packageName, null))
            )
        })
        root.addView(
            note(
                "§12.4 側載 App 在 Android 13+ 會被 Restricted Settings 擋住：先去「通知存取」" +
                    "開一次並被擋，再回 App info → 右上選單 → 允許受限設定。\n" +
                    "§12.4 Zepp Life 白名單：Google Maps 保持關閉，本 App 必須開啟。"
            )
        )
        root.addView(btn("§12.2 修復 listener（DISABLED→ENABLED + requestRebind）") {
            toast(ListenerRepair.rebind(this))
        })

        root.addView(h2("測試發送"))
        root.addView(btn("立即發送 1 則") { testPush("手動") })
        root.addView(btn("§11 延遲 10 秒發送（按完立刻鎖屏）") {
            toast("10 秒後發送 —— 現在按電源鍵鎖屏")
            ui.postDelayed({ testPush("§11 延遲10秒") }, 10_000)
        })
        root.addView(btn("V2 爆發：5 則 × 200ms") {
            repeat(5) { i ->
                ui.postDelayed({ testPush("V2 爆發 ${i + 1}/5") }, i * 200L)
            }
        })
        root.addView(btn("V3 冷連線：10 分鐘後發 1 則") {
            toast("10 分鐘後發送。這段期間不要強制停止本 App。")
            ui.postDelayed({ testPush("V3 冷連線") }, 10 * 60_000L)
        })
        root.addView(
            note(
                "V7（手環第一屏字數）：用「立即發送」看內文被截在哪裡。\n" +
                    "V2／V3 的時刻請對照下方事件記錄的時間戳。"
            )
        )
        root.addView(btn("§N3 清除本趟通知") { Publisher.clearTrip(this) })
        root.addView(btn("清除事件記錄") { DiagRepository.clearLog() })

        root.addView(h2("方向判定自我檢查（§4.2 已知誤判樣本）"))
        root.addView(mono(selfTestText()))
    }

    /** 把 §4.2 的已知誤判樣本直接跑一遍，裝在手機上就能確認判定表沒被改壞。 */
    private fun selfTestText(): String = buildString {
        var pass = 0
        for ((input, expected) in DirectionTableSamples.cases) {
            val got = DirectionTable.parse(input).direction?.label
            val ok = got == expected
            if (ok) pass++
            append(if (ok) "✓ " else "✗ ")
            append(input).append("  →  ").append(got ?: "無方向")
            if (!ok) append("   (期望 ").append(expected ?: "無方向").append(")")
            append('\n')
        }
        insert(0, "$pass / ${DirectionTableSamples.cases.size} 通過\n\n")
    }

    private fun testPush(reason: String) {
        // 用真實會出現的格式，這樣 V7 量到的字數才有意義
        Publisher.push(this, "300m", "右轉 範例街15巷 · 下一步 左轉範例路三段", reason)
    }

    // ------------------------------------------------------------------ 動態區

    private fun rebuildDynamic() {
        dynamic.removeAllViews()

        // ---- 狀態 ----
        dynamic.addView(h2("目前狀態"))
        val nm = getSystemService(NotificationManager::class.java)
        val importance = nm?.getNotificationChannel(Publisher.CHANNEL_ID)?.importance
        dynamic.addView(
            mono(
                buildString {
                    append("listener 連線     : ")
                    append(if (ListenerState.connected) "已連線" else "未連線")
                    if (ListenerState.lastConnectedAt > 0) {
                        append("   (最後連線 ").append(DiagRepository.stamp(ListenerState.lastConnectedAt)).append(")")
                    }
                    if (ListenerState.lastDisconnectedAt > 0) {
                        append("\n最後斷線          : ").append(DiagRepository.stamp(ListenerState.lastDisconnectedAt))
                    }
                    append("\n通知存取權        : ").append(if (ListenerRepair.isAccessGranted(this@DiagActivity)) "已授予" else "未授予")
                    append("\n通知總開關        : ").append(
                        if (NotificationManagerCompat.from(this@DiagActivity).areNotificationsEnabled()) "開" else "關（§12.4：解除安裝後仍保留）"
                    )
                    append("\nchannel importance: ").append(importance?.toString() ?: "尚未建立")
                    append("   (§N5 期望 ").append(NotificationManager.IMPORTANCE_DEFAULT).append(")")
                    append("\n本機 SDK_INT      : ").append(Build.VERSION.SDK_INT)
                    append("   Android ").append(Build.VERSION.RELEASE)
                    append("\nV6 版本字串       : ").append(Build.DISPLAY)
                }
            )
        )

        // ---- 最後一則 Maps 通知 ----
        val d = DiagRepository.lastMaps
        dynamic.addView(h2("最後一則 Google Maps 通知"))
        if (d == null) {
            dynamic.addView(
                note("尚未收到。請確認通知存取權已開，並開始一段 Google Maps 導航。")
            )
        } else {
            dynamic.addView(
                mono(
                    buildString {
                        append("時間        : ").append(DiagRepository.stamp(d.at))
                        append("\nkey         : ").append(d.key)
                        append("\nisOngoing   : ").append(d.ongoing)
                        append("\n通知形態    : ").append(d.extraction.form)
                        append("\n命中層      : ").append(
                            d.extraction.hitLayer?.let { "Layer ${it.n}（${it.label}）" } ?: "三層皆失敗"
                        )
                        append("\n本次決策    : ").append(d.decision)
                        append("\n觸發器狀態  : ").append(d.engineState)
                    }
                )
            )

            // ---- 三層結果 ----
            dynamic.addView(h2("§7.2 三層抽取"))
            for (r in d.extraction.layers) {
                dynamic.addView(
                    mono(
                        "Layer ${r.layer.n} ${r.layer.label}：${if (r.ok) "成功" else "失敗"}\n" +
                            "  ${r.note}\n  欄位數 ${r.fields.size}"
                    ).apply { setTextColor(if (r.ok) OK else DIM) }
                )
            }

            // ---- 欄位逐一列出 + 釘選 ----
            dynamic.addView(h2("§12.3 所有欄位（§7.5 在此指定距離來源）"))
            if (d.selection.ambiguous) {
                dynamic.addView(
                    note(
                        "⚠ 有兩個以上欄位都像距離，值卻不同。依 §7.5 已停止顯示距離，" +
                            "請在下方按「設為距離」釘選正確的欄位。"
                    ).apply { setTextColor(WARN) }
                )
            }
            for ((k, v) in d.extraction.fields) {
                dynamic.addView(fieldRow(k, v, d.selection))
            }

            // ---- 判定推理 ----
            dynamic.addView(h2("欄位選擇推理"))
            dynamic.addView(mono(d.selection.notes.joinToString("\n")))

            // ---- 方向判定 ----
            dynamic.addView(h2("§4 方向判定"))
            dynamic.addView(
                mono(
                    buildString {
                        append("動作來源欄位: ").append(d.selection.maneuverKey ?: "-")
                        append("\n原始字串    : ").append(d.selection.maneuverText ?: "-")
                        append("\n命中規則    : ").append(d.maneuver.ruleId)
                        append("\n方向        : ").append(d.maneuver.direction?.label ?: "無方向（只報距離）")
                        append("\n左右歸類    : ").append(d.maneuver.direction?.side ?: "-")
                        append("\n街名        : ").append(d.maneuver.street)
                        append("\n距離        : ").append(
                            d.selection.distanceMeters?.let {
                                "%.0f m  →  標題「%s」".format(it, Distance.formatTitle(it))
                            } ?: "無（標題退回原字串截前 5 字）"
                        )
                    }
                )
            )

            // ---- 圖示直接渲染（§12.3：dumpsys 看不到圖）----
            dynamic.addView(h2("§12.3 圖示（直接渲染）"))
            dynamic.addView(iconRow("smallIcon", d.smallIcon))
            dynamic.addView(iconRow("largeIcon", d.largeIcon))
        }

        // ---- 被略過的 Maps 通知（佔位／行程總覽，沒有可辨識方向） ----
        DiagRepository.lastIgnored?.let { ig ->
            dynamic.addView(h2("最近一則被略過的 Maps 通知"))
            dynamic.addView(
                mono(
                    buildString {
                        append("時間        : ").append(DiagRepository.stamp(ig.at))
                        append("\n本次決策    : ").append(ig.decision)
                        // 雜訊欄位（template 類別名、pde_* …）不列，剩下的才是 Maps 真的給了什麼
                        for ((k, v) in ig.extraction.fields) {
                            if (!FieldNoise.isNoise(k, v)) append("\n").append(k).append(" = ").append(v)
                        }
                    }
                ).apply { setTextColor(DIM) }
            )
        }

        // ---- 最後一次推播 ----
        dynamic.addView(h2("最後一次推播"))
        val p = DiagRepository.lastPush
        dynamic.addView(
            mono(
                if (p == null) "尚未推播" else buildString {
                    append("時間  : ").append(DiagRepository.stamp(p.at))
                    append("\nID    : ").append(p.id).append("   (§N1 每則新 ID)")
                    append("\n觸發  : ").append(p.reason)
                    append("\n標題  : 「").append(p.title).append("」  ").append(p.title.length).append(" 字元")
                    append("\n內文  : 「").append(p.body).append("」")
                }
            )
        )

        // ---- 事件記錄 ----
        dynamic.addView(h2("事件記錄"))
        dynamic.addView(mono(DiagRepository.log().joinToString("\n").ifEmpty { "（空）" }))
    }

    private fun fieldRow(key: String, value: String, sel: FieldPolicy.Selection): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val marks = buildString {
            if (key == sel.distanceKey) append(" [距離]")
            if (key == sel.maneuverKey) append(" [動作]")
            if (key == policy.pinnedDistanceKey) append(" 📌距離")
            if (key == policy.pinnedManeuverKey) append(" 📌動作")
            if (FieldNoise.isNoise(key, value)) append(" [雜訊·不參與判定]")
        }
        row.addView(mono("$key$marks").apply {
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(if (marks.isEmpty()) DIM else OK)
        })
        // 值可能很長，橫向捲動以免換行看不出欄位邊界
        row.addView(HorizontalScrollView(this).apply { addView(mono(value)) })

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(smallBtn("設為距離") {
            policy.pinnedDistanceKey = key
            toast("已釘選距離來源：$key")
            rebuildDynamic()
        })
        buttons.addView(smallBtn("設為動作") {
            policy.pinnedManeuverKey = key
            toast("已釘選動作來源：$key")
            rebuildDynamic()
        })
        buttons.addView(smallBtn("取消釘選") {
            if (policy.pinnedDistanceKey == key) policy.pinnedDistanceKey = null
            if (policy.pinnedManeuverKey == key) policy.pinnedManeuverKey = null
            rebuildDynamic()
        })
        row.addView(buttons)
        return row
    }

    private fun iconRow(label: String, icon: android.graphics.drawable.Icon?): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        row.addView(mono("$label  ").apply { minWidth = dp(96) })
        val drawable = runCatching { icon?.loadDrawable(this) }.getOrNull()
        if (drawable == null) {
            row.addView(mono("（無或載入失敗）"))
        } else {
            row.addView(ImageView(this).apply {
                setImageDrawable(drawable)
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                setBackgroundColor(Color.LTGRAY)
            })
        }
        return row
    }

    // ------------------------------------------------------------------ 小工具

    private fun requestPostNotificationsIfNeeded() {
        // §12.4 Android 13+ runtime 權限，未取得時通知靜默丟棄、沒有錯誤訊息
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics
    ).toInt()

    private fun h1(s: String) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        setTypeface(null, Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(10))
    }

    private fun h2(s: String) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setTypeface(null, Typeface.BOLD)
        setTextColor(ACCENT)
        setPadding(0, dp(16), 0, dp(4))
    }

    private fun mono(s: String) = TextView(this).apply {
        text = s
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextIsSelectable(true)
    }

    private fun note(s: String) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTextColor(DIM)
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun btn(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s
        isAllCaps = false
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        setOnClickListener { onClick() }
    }

    private fun smallBtn(s: String, onClick: () -> Unit) = Button(this).apply {
        text = s
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setPadding(dp(8), 0, dp(8), 0)
        minWidth = 0
        minimumWidth = 0
        setOnClickListener { onClick() }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private companion object {
        val ACCENT = Color.parseColor("#1B6EF3")
        val DIM = Color.parseColor("#666666")
        val OK = Color.parseColor("#0A7D2B")
        val WARN = Color.parseColor("#B3261E")
    }
}
