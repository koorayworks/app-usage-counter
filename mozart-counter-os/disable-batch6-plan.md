# 無効化 第6弾 計画（2026-12-19、未実行）

前提: 第1〜5弾で有効アプリ 104件 → 54件。再起動・Wi-Fi確認済み。
第5弾の教訓: 電話系をまとめて止めると system_server 再起動ループと
Wi-Fiサービス落ちが起きた。必須だった4件
（providers.telephony / mms / simalliance / location.fused）は戻して安定。
どれが必須かは未特定なので、この4件は今後1件ずつしか触らない。

残り54件は棚卸し（inventory/raw-packages.txt）から
初期無効化24件と第1〜4弾47件、第5弾で無効化維持の3件を引いて算出。
件数が実機報告の54件と一致することを確認済み。

## 第6弾a（低リスク、まとめて可・16件）

- com.android.providers.calendar（カレンダー本体は第2弾で無効化済み）
- com.android.wallpapercropper
- com.huawei.mmifunction（工場テスト）
- com.huawei.mmitest（工場テスト）
- com.huawei.android.projectmenu（工場メニュー）
- com.huawei.android.hwouc（OTAアップデート、ネット分離前提で不要）
- com.android.calculator2
- com.android.captiveportallogin（ネット分離で不要）
- com.android.pacprocessor（プロキシ自動設定）
- net.dinglisch.android.taskerm（車載時代）
- com.intangibleobject.securesettings.plugin（Taskerプラグイン）
- com.android.managedprovisioning（仕事用プロファイル設定）
- com.android.sharedstoragebackup
- com.android.providers.downloads.ui（DownloadProvider本体は残す）
- com.android.deskclock（時刻表示はカウンタ側で出す前提）
- com.huawei.android.wfdft（Wi-Fi Direct。Wi-Fi本体とは別だが、確認項目に入れる）

実行後は再起動して、正常起動・Wi-Fi有効・ADB接続・ホーム画面表示を確認する。
問題が出たらこの16件を全部再有効化して切り分ける（削除はしない）。

## 第6弾b（慎重に、グループごとに分けて判断）

- Bluetooth: com.android.bluetooth / com.huawei.bluetooth
  使わないなら止められるが、要否は本人判断。
- 保守用に残すか決めるもの: com.huawei.hidisk（ファイルマネージャ）、
  com.android.documentsui、Titanium Backup / Pro（最後まで残すのが安全）
- Huawei省電力系: com.huawei.systemmanager / com.huawei.powergenie /
  com.huawei.android.nff。前面サービスを殺す側の可能性がある一方、
  止めると起動に影響するかもしれない。単独で試して再起動確認する。
- com.huawei.internetaudioservice（用途不明のため単独確認）
- com.android.proxyhandler / com.android.vpndialogs
- com.android.incallui（電話系。第5弾の4件とは別に単独で）

## 触らないもの

android / androidhwext、Settings、SystemUI、Keyguard、
SettingsProvider、MediaProvider、DownloadProvider、ExternalStorageProvider、
DefaultContainerService、CertInstaller、KeyChain、PackageInstaller、Shell、
InputDevices、LatinIME＋日本語入力（どちらか1つは残す）、
UserDictionaryProvider、Nova Launcher（カウンタアプリがホームになるまで現行ホーム）、
Superuser、com.huawei.android.internal.app、
第5弾で戻した必須4件（providers.telephony / mms / simalliance / location.fused）。
