# 導 — 小米手環導航推播（v0.1-diag）

依 `小米手環導航推播_需求規格.md` 實作。這一版的目標是**產出能跑 §10 待驗證項目的儀器**，
而不是完成品 —— V1 是關卡（結果不佳應終止專案），V5 決定抽取層設計，兩者都還沒有數據。

## 0.1.1 修正：手環上出現 `andro` / `com.g` 垃圾推播

症狀：通知標題 `andro`、內文 `androidx.core.app.NotificationCompat$ProgressStyle`
（或標題 `com.g`、內文 `com.google.android.apps.maps`），而且與真正的轉彎推播交替連發。

原因（實機 dumpsys 已確認）：Maps 用**同一個通知 key** 輪流呈現「正在啟動導航…」佔位、
「步行 3 分鐘 (約 200 公尺)」行程總覽、真正的轉彎指令。前兩種沒有方向，舊版會「退用最長文字欄位」
當內文，而最長的恰好是 `androidx.core.app.extra.COMPAT_TEMPLATE` 或 Samsung 自己塞進 extras 的
`pde_noti_pkg`；它們的 maneuver key 又與真指令不同，每次交替都觸發 T1。

修正：

1. `extract/FieldNoise.kt` —— template 類別名、`pde_*`、任何長得像類別／套件名的值，一律不參與判定
   （診斷面板仍列出，標 `[雜訊·不參與判定]`）。
2. `core/ManeuverGate.kt` —— 沒有可辨識方向的通知**不推播、不動觸發器**
   （使用者在面板釘選「動作」欄位時例外）。被略過的通知另存在面板的「最近一則被略過的 Maps 通知」。
3. `FieldPolicy.select` 抽成不依賴 Context 的純函式，並新增用實機資料寫的回歸測試
   （`MapsNoiseRegressionTest`、`FieldNoiseTest`）。

已知取捨：判定表不認得的真指令（例如「抵達停靠點」）現在會被略過而不是推原文。
略過時事件記錄會留下原文，補進 `DirectionTable` 即可。

## 安裝

```
adb install -r MiBandNav-0.1-diag-debug.apk
```

> 0.1.1 起 versionCode=2。若這個版本是在**別台電腦**建置的，debug 簽章與手機上原本那版不同，
> `install -r` 會回 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，先 `adb uninstall com.eege.nav` 再裝
> （會清掉通知存取權與釘選設定，要重新勾「通知存取」）。

或直接把 APK 複製到手機點開安裝（debug 簽章，非 Play 商店來源需允許側載）。

## 開機後的設定順序

1. 開啟 App →「開啟通知存取設定」→ 勾選「導」
   - Android 13+ 會被 **Restricted Settings** 擋住（§12.4）。被擋一次之後，
     到 App info → 右上選單 → **允許受限設定**，再回來勾。
2. 允許 `POST_NOTIFICATIONS`（App 啟動時會自動要求）
3. Zepp Life → 我的裝置 → 應用提醒：**「導」開啟**、**Google Maps 保持關閉**（§12.4）
4. 按「立即發送 1 則」，確認手環會震 —— 鏈路通了才有後面的事

## 已實作

| 規格 | 實作位置 |
|---|---|
| §2 觸發規則 T1/T2/T3，不節流不排隊 | `core/TriggerEngine.kt` |
| §3.1 標題純距離、最長 5 字元 | `core/Distance.kt` |
| §3.2 內文方向在前 | `core/NavFormat.kt` |
| §3.3 App 名稱單一中文字「導」 | `res/values/strings.xml` |
| §4 方向判定，只比對開頭動詞片語 | `core/DirectionTable.kt` |
| §6 通知管理 N1–N5 | `service/Publisher.kt` |
| §7.2 三層抽取 | `extract/Layers.kt`、`extract/Extractor.kt` |
| §7.5 距離來源必須指定欄位 | `extract/FieldPolicy.kt` |
| §11 延遲 10 秒發送 | 診斷面板按鈕 |
| §12.2 listener 幽靈失效修復 | `service/ListenerRepair.kt` |
| §12.3 診斷面板 | `diag/DiagActivity.kt` |

`app/src/test/` 有 16 個單元測試，涵蓋 §4.2 的已知誤判樣本、§3.1 的字數上限、
§7.5 的 ETA 排除、§2.2 的三個觸發條件。診斷面板首頁也會把 §4.2 樣本現場跑一遍。

## 未實作

- **§5 路線表預抓（AccessibilityService）** —— §13 標記為待決，取決於 V5 結果。
  目前方向只來自通知本身；判定不出來時只報距離、不報方向（§5.2 的降級行為已就位）。
- 「下一步」欄位。`NavFormat.build()` 已預留 `nextStep` 參數，但沒有資料來源餵它。

## 兩件與規格不同的地方

**1. §7.2 Layer 2 指名的 API 不存在。**
規格寫 `NotificationCompat.DecoratedCustomViewStyle.getTextsFromContentView()`。
androidx.core 的 `DecoratedCustomViewStyle` 是用來「產生」自訂樣式通知的，沒有這個讀取方法。
改用等效的公開 API：`RemoteViews.apply()` 把對方的 RemoteViews 實體化成 View 樹，
再遞迴收集 `TextView` 的文字。同樣不碰隱藏 API，符合 §7.3。

**2. §7.5 的距離來源目前是「拒絕猜測」而非「猜對」。**
V5 還沒跑，沒人知道 Maps 把「到下個轉彎的距離」放在哪個 key。所以：

- 自動判定只接受**整個欄位就是一段距離**的欄位（`300 公尺` 可以，`300 公尺後向右轉` 不行）
- 只要**兩個欄位給出不同的距離就判定為模糊**，直接不顯示距離，標題退回原字串截前 5 字
- 面板把所有欄位逐一列出，每個都有「設為距離／設為動作」按鈕，釘選後存進 SharedPreferences

寧可少顯示，也不要出現「還有 49 公里」而實際 20 公尺後就要轉彎。
跑完 V5、釘好欄位之後，這個保守行為就不會再出現。

## 診斷面板對應的驗證項目

| 項目 | 面板上的做法 |
|---|---|
| V1 騎車震動感受度 | 「立即發送」；實騎時看事件記錄的時間戳 |
| V2 爆發延遲 | 「5 則 × 200ms」，對照各則的推播時間 |
| V3 冷連線首則延遲 | 「10 分鐘後發 1 則」（期間不要強制停止 App） |
| V4 螢幕亮著是否轉發 | §11 的延遲 10 秒按鈕，按完立刻鎖屏 |
| V5 extras 實際內容 | 「所有欄位」區塊，每個 key/value 分開列 + 圖示直接渲染 |
| V6 是否 QPR1 以上 | 狀態區的 `Build.DISPLAY` |
| V7 第一屏字數 | 「立即發送」用的是真實格式的內文，直接目視手環 |

## 重新建置

在本資料夾開終端機：

```
gradlew assembleDebug
```

APK 會出現在 `app\build\outputs\apk\debug\app-debug.apk`。跑測試是 `gradlew testDebugUnitTest`。

## 編譯環境

工具鏈在 `C:\Users\User\android-dev`：

| | 版本 |
|---|---|
| JDK | Temurin 17.0.20.1 |
| Android SDK | platform 36 / build-tools 36.0.0 / platform-tools 37.0.1 |
| Gradle | 8.11.1 |

已註冊為**使用者層級**環境變數（`HKCU\Environment`，不需要系統管理員、沒有動到系統設定）：

- `JAVA_HOME`、`ANDROID_HOME`、`ANDROID_SDK_ROOT`
- PATH 追加 `jdk17\bin`、`sdk\platform-tools`、`sdk\cmdline-tools\latest\bin`、`gradle-8.11.1\bin`

所以新開的終端機直接就有 `java`、`adb`、`gradle`、`sdkmanager`。
原本的 PATH 備份在 `C:\Users\User\android-dev\user-path-backup.txt`，要還原就把它寫回
使用者 PATH 並刪掉上面三個變數。

Android Studio 也可以直接開這個資料夾，它會自己認 `local.properties` 裡的 `sdk.dir`。
