# VR 雙次甩頭辨識

**影片始終固定在眼前。** 頭部姿態只用來辨識指令，重新定中不改變左右眼畫面。小幅方向組合、個人校準及連續快轉的建議見[播放畫面與頭部操作決策紀錄](vr-head-gestures/interaction.md)。

## 已實作的幅度模型

頭部穩定約 2 秒後，當下的姿勢就成為中點。從中點甩出、回中，再做一次同類動作，第二次回中時輸出一個手勢。換姿勢後保持穩定即可重新定中。

**[辨識函式](vr-head-gestures/HeadGestures.java) · [實驗報告與重跑方法](vr-head-gestures/experiments.md) · [完整資料夾](vr-head-gestures/)**

這份 Java 成品可獨立辨識六種手勢，尚未綁定播放指令。[早期的停留與側傾操作](vr-input.md)仍在實驗 APK 中。以下角度與時間只描述合成測試所用的幅度模型，尚未經真人校準。

## 成品用法

使用 [HeadGestures.java](vr-head-gestures/HeadGestures.java) 即可，不需要測試檔。類別及方法限同一個 `dev.upnp.lab` 套件使用。每段連續感測建立一個實例，螢幕方向改變時重新建立。`rotation` 是 `Display.getRotation()` 回傳的 0、1、2 或 3。

```java
HeadGestures gestures = new HeadGestures(rotation);
float[] matrix = new float[9];
```

每收到一筆旋轉向量事件，先轉成裝置原始座標的矩陣，再傳入感測器時間戳記。時間單位為毫秒，矩陣陣列可重用。

```java
SensorManager.getRotationMatrixFromVector(matrix, event.values);
HeadGestures.Gesture gesture = gestures.sample(event.timestamp / 1_000_000, matrix);
```

完成配對的那一筆會回傳下表中的一個手勢，其餘回傳 `null`。

## 幅度模型的六種手勢

幅度取**單次離開中點後的最大偏角**。例如往上 30° 再回中，峰值為 30°。來回路程不相加。

| 輸出 | 每次的方向 | 峰值 | 兩次動作的例子 |
|---|---|---|---|
| `UP` | 上 | 20°–40° | 上 27° 回中，上 33° 回中 |
| `DOWN` | 下 | 20°–40° | 下 32° 回中，下 27° 回中 |
| `LEFT` | 左 | 20°–40° | 左 32° 回中，左 27° 回中 |
| `RIGHT` | 右 | 20°–40° | 右 29° 回中，右 34° 回中 |
| `VERTICAL` | 上或下 | 50°–75° | 上 62° 回中，下 56° 回中 |
| `HORIZONTAL` | 左或右 | 50°–75° | 左 57° 回中，右 61° 回中 |

大幅度的兩次動作可同向或反向。小幅度先上 30° 回中、再下 30° 回中，方向不同，不會合成一次上下甩頭。峰值落在 40° 與 50° 之間時不分類。

## 感測資料與座標

沿用 [LabActivity](../lab/src/main/java/dev/upnp/lab/LabActivity.java) 的 [Android 遊戲旋轉向量](https://developer.android.com/develop/sensors-and-location/sensors/sensors_position#sensors-pos-gamerot)，也可使用一般旋轉向量。加速度計的三軸讀值以 m/s² 表示，陀螺儀以 rad/s 表示角速度。模型使用兩者融合後的姿態，只追蹤旋轉。

[旋轉向量](https://developer.android.com/develop/sensors-and-location/sensors/sensors_motion)的四元數順序為 `(x, y, z, w)`。每個分量在 [−1, 1] 內，平方和為 1。`q` 和 `−q` 表示同一姿態。以 [SensorManager.getRotationMatrixFromVector](https://developer.android.com/reference/android/hardware/SensorManager#getRotationMatrixFromVector(float%5B%5D,%20float%5B%5D)) 取得按列儲存的 3×3 旋轉矩陣。

### 定中

令 `R` 為裝置座標轉到世界座標的矩陣，三個欄向量依序為 `X, Y, Z`。手機螢幕朝佩戴者，視線指向 `−Z`。

1. 保留一段連續樣本。任兩筆姿態的相對轉角必須在 5° 內，包含側傾。判定式為 `trace(AᵀB) ≥ 1 + 2 cos(5°)`。
2. 新樣本超出範圍時，捨棄到最後一筆不相容的樣本為止，保留其後連續穩定的資料。時間不遞增或間隔超過 120 ms 時，清空樣本並重新定中。
3. 滿 2 秒時計算中點座標軸，清除未完成的動作，開始下一輪穩定觀測。新中點成立前，沿用上一組已確立的軸。

設 `α = 螢幕旋轉值 × 90°`，`unit` 表示正規化，`×` 為向量外積。以穩定區間內各筆的欄向量求和。

```text
back  = unit(Σ Z)
up    = unit(back × (cos(α) Σ X − sin(α) Σ Y))
right = up × back
```

### 方向與幅度

把目前視線 `v = −Z` 投影到中點座標。右、上為正，向前正視時偏角為 0°。

```text
x = v · right
y = v · up
f = v · (−back)
θ = atan2(√(x² + y²), f) × 180 / π
```

當 `θ ≥ 20°`，若 `|x| ≥ 1.5 |y|` 則依 x 正負判右或左，若 `|y| ≥ 1.5 |x|` 則依 y 正負判上或下。主方向容許約 34° 的偏斜。只有側傾時視線不變。單次動作中，達到 20° 的樣本若方向互相衝突或太接近對角線，該次作廢，等回中再開始。

## 時序

```text
中點 ── 達 12° ── 峰值 ── 回到 8° 內 ── 達 12° ── 峰值 ── 回到 8° 內
       └────── 第一次 ──────┘          └────── 第二次 ──────┘
                           └─ ≤450 ms ─┘                 同類才輸出
```

- 每次離開到回中須為 100–700 ms，離開後 350 ms 內須到達峰值。超過 75° 或逾時的動作須回中才能再開始。
- 在相鄰兩筆偏角間用線性內插估算跨越 12° 和 8° 的時間。由 `θ₀` 變到 `θ₁` 時，跨越門檻 `b` 的時刻為 `t₀ + (t₁ − t₀)(b − θ₀)/(θ₁ − θ₀)`。
- 兩次間隔從第一次回中算到第二次離開。不同類或間隔過久時，以最新的有效動作開始新一對。無效動作中斷配對。輸出後兩次都已消耗，連做三次只會輸出一次。

## 合成驗證

2026-12-17 的完整驗證涵蓋 100,000 次換中點、600,000 組雙甩、3,552 組邊界測試及 32 條 Android SDK 交叉驗證軌跡，全部通過。各組的判定方式及執行環境見[實驗報告](vr-head-gestures/experiments.md)。

從專案根目錄可重跑資料夾中的完整實驗，或指定一個種子只跑一輪合成測試。

```sh
sh docs/vr-head-gestures/run
sh docs/vr-head-gestures/run 20261217
```

資料夾保存本次驗證的版本。要測試專案中目前的[辨識函式](../lab/src/main/java/dev/upnp/lab/HeadGestures.java)和[合成測試](../lab/HeadGestureCheck.java)，使用 `sh lab/run gestures` 或 `sh lab/run gestures 1`。
