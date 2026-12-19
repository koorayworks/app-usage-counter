# app-usage-counter

Fire TVのYouTubeとWindows PCのRobloxなど、特定アプリの使用時間を
古いAndroidタブレット1台で集計・表示する仕組み。

```text
Fire TV監視アプリ ──┐
                     ├─ タブレット（集計・表示・SQLite保存）
Windowsエージェント ─┘
```

## 仕様

- 最前面で使っている間だけ数える（裏で起動しているだけでは数えない）
- Fire TVはYouTubeが最前面で画面が点いている間を記録
- PCは対象exeが最前面の間を記録（Alt+Tabなど3秒以内の離脱は許容）
- 今日の合計はAsia/Tokyoの0時にリセット、日跨ぎセッションは0時で分割
- 記録は自動削除せず、開始・終了・分数をセッション単位で保存
- CSV出力あり（タブレットの `/sessions.csv`）

## 構成

| ディレクトリ | 内容 |
|---|---|
| `counter-app/` | タブレット用カウンタアプリ（表示・集計・HTTP受信） |
| `firetv-app/` | Fire TV用YouTube監視アプリ |
| `windows-agent/` | Windows用PowerShellエージェント（インストール不要） |
| `mozart-counter-os/` | dtab d-02H軽量化の計画と無効化リスト |
| `DESIGN.md` | 設計メモ |

## セキュリティ方針

- 集計タブレットは古いAndroidのため、インターネットへ出さず
  Fire TVとWindows PCとだけ通信する前提
- Fire TVのADBデバッグは、監視アプリのインストール時だけ有効化し、
  入れた後はオフに戻す
- Windowsエージェントはインストール不要のPowerShellスクリプト

## ビルド

Gradleなし。JDK 17とAndroid SDK build-tools / platform-23 が必要。
`ANDROID_TOOLS` に、以下を含むディレクトリを指定する。

```text
$ANDROID_TOOLS/
  jdk/
  build-tools/android-14/
  platform/android-6.0/android.jar
```

```bash
cd counter-app && ./build.sh   # counter.apk
cd ../firetv-app && ./build.sh # firetv-watch.apk
```

## 状態

- カウンタアプリ: dtab d-02H（Android 6.0）実機で動作確認済み
- Windowsエージェント: 実機接続確認待ち
- Fire TV監視アプリ: インストールと実機確認待ち
