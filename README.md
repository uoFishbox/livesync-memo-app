# Android と Obsidian の直接同期

Obsidian の Self-hosted LiveSync で現在使っている **CouchDB 用 Setup URI** と、**その URI のパスフレーズ**を Android アプリに入力します。アプリは URI に含まれる HTTPS の CouchDB に接続します。既存の Obsidian Vault の同期設定を使います。

## 利用条件

- HTTPS による CouchDB のユーザー名・パスワード認証と、初期化済みの LiveSync データベース。
- Android から CouchDB への HTTPS 到達性。
- Android 用ビルド環境に Node.js 22 LTS 以降と npm。Gradle が固定した Commonlib を APK に同梱します。

Android は Setup URI を端末上で復号し、CouchDB 認証情報と Vault の暗号化設定を Android Keystore で保護します。Markdown 本文は Room に保持します。常用の同期で使うのは CouchDB です。

## この端末の同期フォルダ

接続画面、または接続後の **同期設定** で、Vault 内の相対パスを **同期フォルダ** に入力します。たとえば `Personal/Notes` を指定すると、そのフォルダとサブフォルダ内を同期します。空欄にすると Vault 全体が対象になります。フォルダ名の大文字・小文字は Vault の表記に合わせてください。

同期対象の変更はこの端末に保存されます。対象外になったノートの下書きは Room に残り、再度そのフォルダを対象にしたときに再送されます。暗号化された CouchDB では、対象ファイルを特定するために Vault 全体のメタデータを参照し、Markdown 本文は指定フォルダ内だけを取得します。

## 同期の確認

1. Android と Obsidian で同じ既存ノートを開き、片方ずつ編集して保存します。Android の前景表示では CouchDB の変更フィードで更新を取り込みます。
2. Android をオフラインにして保存し、再接続後に下書きが送られることを確認します。WorkManager がバックグラウンドで未送信の下書きを再試行します。
3. 両方で同じ行を書き換え、下書きが保持されることを確認します。CouchDB 自体に既に競合リビジョンがある場合は、Obsidian で解消してから Android の下書きを再送できます。

対象は UTF-8 の `.md` ファイル（1件256 KiBまで）です。Android は通常の Markdown ノートの編集を扱います。添付ファイル、S3、P2P、JWT、および追加 HTTP ヘッダーを使う接続方式は対象外です。

検証コマンドは `./gradlew :app:testDebugUnitTest`、`./gradlew :app:assembleDebug`、`node --test app/livesync/test/direct-sync.test.mjs` です。
