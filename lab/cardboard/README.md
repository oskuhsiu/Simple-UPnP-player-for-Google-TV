# Cardboard 雙眼播放器

`dev.upnp.lab` 可從本機 MP4 播放影片。Media3 解碼一次，OpenGL ES 將同一影格依原比例固定在左右眼。這個 APK 沒有相機或 INTERNET 權限，也不讀寫正式播放器的歷史。

## 安裝

在專案根目錄使用 JDK 17、Android SDK 36 及 adb。多台裝置時先設定 `ANDROID_SERIAL`。使用獨立的測試裝置，安裝會更新同套件的實驗 APK 並置換它的 `files/video.mp4`。要從乾淨安裝開始，請選用尚未裝過實驗套件的模擬器。

```sh
export JAVA_HOME="$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
sh lab/cardboard/run build
sh lab/cardboard/run install /path/to/video.mp4
sh lab/cardboard/run start watch01
```

建置指令為 `./gradlew -PvrLab=cardboard :lab:assembleDebug`。產物在 `lab/cardboard/build/outputs/apk/debug/lab-debug.apk`。從啟動器開啟 Cardboard Player 也可觀看。

## 觀看

選「開始播放」試用 10°–15°，或「小幅動作」試用 5°–10°。選「校準後觀看」時，先自然觀看，再依序朝上、下、左、右各做兩組雙次動作。每組提示 3 秒，每次動作都要回中。出現「重試」時只重做畫面上的那一組。校準期間影片保持原播放狀態，設定只用於當次觀影。

入盒倒數 5 秒。保持自然姿勢約 2 秒即可操作，換姿勢後也會自動定中。每個箭頭表示向該方向移動再回中。

| 動作 | 效果 |
| --- | --- |
| ↓↓ | 暫停或續播 |
| ←←、→→ | 後退、前進 15 秒，停在片頭或片尾 |
| 第二次同向水平動作保持偏向 | 達到有效幅度並保持 500 毫秒後跳 15 秒，此後每隔至少 350 毫秒跳一次，回中即停 |
| ↑↑ | 顯示或隱藏控制列 |
| ←→、→← | 收起已顯示的控制列 |
| ↑↓、↓↑ | 只記錄手勢 |
| 點螢幕 | 暫停或續播 |
| 返回鍵或長按螢幕 | 退出 |

感測樣本相隔超過 120 毫秒會停止連跳並清除未完成手勢。回到前景時維持暫停。無旋轉向量時只能手持操作。

## 重跑

完整驗證使用 Python 3、Android 37.0 SDK 原始碼，以及長度 180 秒、可精確跳轉的本機 MP4。建議 H.264、640×360、10 fps。四角依左上、右上、左下、右下分別放紅綠藍黃標記，中央放逐格變化的編號。

```sh
sh lab/cardboard/run gestures 20261217 1 2 3 4 5 6 7 8 9
python3 -B lab/cardboard/check.py
```

第一行對兩組試驗設定各驗證十輪，每輪 10,000 個分層抽樣的中點。每個中點檢查六種組合、單次動作、跨軸、斜向、超時與側傾。另檢查 SDK 座標、四個螢幕方向、配對 449／451 毫秒及保持 499／500 毫秒。

第二行會依序啟動試次。執行時保持模擬器前景。每輪的輸入和播放結果在 `lab/cardboard/build/trials/試次名稱/`。可將情境名稱接在指令後單獨執行。

| 情境 | 核對結果 |
| --- | --- |
| quiet、live | 無手勢時無指令，播放中暫停、前進 15 秒及續播 |
| fixed | 從開始播放起第 1、3、5、7、9、11、13、15、18、19、21 秒用 `adb exec-out screencap -p` 另存截圖。每眼的四角、比例及影格編號一致，控制列只出現在第 18、19 秒的截圖 |
| standard、small、personal | 每組手勢一個事件，停在第 60 秒時依序跳至 45、60、75、60 秒。校準情境先重試左向，再以獨立軌跡操作 |
| held | 六次短跳與保持偏向分別跳過同一段 90 秒片頭。回中停止，長時間保持時可到達 0 和 180 秒 |
| gap、background、error、exit | 連跳時分別停止送樣、重播前背景事件、開啟不存在的影片或退出，停止後不補跳 |
| session | 校準、控制列、兩軸門檻兩側、換姿勢、短跳、連跳、回中、感測中斷、背景恢復、自行續播及播放錯誤。第 32、34、37 秒可另存同一影格的截圖比對控制列顯隱 |

personal 和 session 會重播錄下的矩陣，核對取樣時間、手勢、指令、狀態和跳轉距離。暫停時核對絕對位置，播放中按實際時鐘前進。驗證 Android 生命週期時，另以 Home 切換背景後返回，確認倒數取消、已播放影片保持暫停，並測試返回和長按退出。

## 取回及重播自己的試次

等試次退出後再取檔。名稱限 1–48 個英數字、底線或連字號，每輪使用新名稱。重播用相同影片、初始播放位置與模式，三種模式為 `standard`、`small`、`personal`。例如先用上述 watch01 選擇「校準後觀看」，再執行以下指令。

```sh
sh lab/cardboard/run pull watch01
sh lab/cardboard/run replay watch01 --es mode personal
```

需要從第 60 秒暫停開始時，在 start 和 replay 兩端都加上 `--el position 60000 --ez paused true`。模擬無旋轉感測時，在 start 加上 `--ez nosensor true`。

- `input.csv` 的姿態列為起播後感測毫秒、demo 或 pose、螢幕旋轉值 0–3、九個依列排列的旋轉矩陣元素。其餘列記錄時間與中斷、切換或退出事件。
- `events.csv` 依序記錄毫秒、操作前後的 Media3 位置（毫秒）、播放意圖、控制列顯示狀態、事件及其資料。direction 記錄方向、較小峰值、偏斜、回中誤差、速度與間隔。settings 依水平和垂直列出回中、離開、有效幅度與配對時間。decoder 記錄解碼器初始化次數與輸出影格數。
