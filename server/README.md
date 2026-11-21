# 以前の中継サーバーの構成

現行の Android アプリは CouchDB に直接接続します。接続手順は [プロジェクトの README](../README.md) を参照してください。以下は中継方式の構成資料です。

Android で編集して「保存」を押すと、Markdown が端末の Room に保存され、送信待ちになります。サーバーは既存の CouchDB と Vault を同期する LiveSync CLI と、Android 向け API の 2 プロセスで構成します。

## Docker Compose で起動

既存の CouchDB に接続する CLI と Vault API を起動します。Docker の名前付きボリュームに CLI の状態と Vault の Markdown を保存します。API は Docker ホストの `127.0.0.1:8787` から、同じホスト上の HTTPS リバースプロキシで公開できます。

1. Docker ホストの `server/` で `.env.example` を `.env` にコピーします。データベース名まで含んだ CouchDB URL、ユーザー名、ランダムな署名鍵を設定します。URL にはコンテナから到達できるアドレスを使います。コンテナ内の `127.0.0.1` はそのコンテナ自身を指します。
2. 初回に以下を Bash で実行します。使用する Setup URI は既存の Vault に接続するものです。

   ```bash
   docker compose run --rm --no-deps livesync init-settings /data/settings.json
   IFS= read -rs -p 'Setup URI: ' setup_uri
   printf '\n'
   IFS= read -rs -p 'Setup URI passphrase: ' setup_passphrase
   printf '\n'
   printf '%s\n' "$setup_passphrase" | docker compose run --rm --no-deps -T livesync \
       --settings /data/settings.json setup "$setup_uri"
   unset setup_uri setup_passphrase
   ```

3. 設定の取り込みが成功したら起動します。CLI のログで同期状況を確認します。

   ```sh
   docker compose up -d --wait
   docker compose logs --tail=50 livesync
   curl -i http://127.0.0.1:8787/healthz
   ```

4. 既存 CouchDB の公開 HTTPS ホストに、下記の Nginx 例と同じ `/vault-api/` の転送を追加します。Android から使う公開 URL に対して `curl -i https://couch.example.com/vault-api/healthz` を実行し、`204` と `X-Vault-API: ready` が返ることを確認します。この確認には認証情報が不要です。CouchDB 認証と実際の同期は、続けて Android と Obsidian で確認します。

CLI イメージは既定でバージョンを固定しています。既存のプラグインに合わせて変更する場合は `.env` で `LIVESYNC_CLI_IMAGE` を指定します。 [公式 CLI コンテナ](https://github.com/vrtmrz/obsidian-livesync/blob/main/src/apps/cli/README.md#docker)

## 個別に起動する場合

1. テスト用の CouchDB と Obsidian Vault を用意し、Obsidian の LiveSync をライブ同期に設定します。使用する CLI とプラグインのバージョン、暗号化、対象ファイル設定を揃えます。
2. Obsidian で発行した Setup URI を CLI の設定へ取り込みます。CLI のデータディレクトリと空のサーバー Vault を分け、専用ユーザーで以下を起動します。Setup URI の取り込み手順は [CLI の README](https://github.com/vrtmrz/obsidian-livesync/blob/main/src/apps/cli/README.md#use-cases) を参照してください。

   ```sh
   livesync-cli /srv/livesync-db --settings /srv/livesync-db/settings.json --vault /srv/vault daemon
   ```

3. Node.js 22 以降で以下の環境変数を設定し、`node server/vault-api.mjs` を起動します。API は既定で `127.0.0.1:8787` に待ち受けます。CLI と API は同じ専用ユーザーで起動します。

   | 環境変数 | 設定値 |
   | --- | --- |
   | `VAULT_PATH` | `/srv/vault` または公開対象のサブフォルダ |
   | `VAULT_COUCHDB_URL` | CLI が同期する CouchDB データベースの内部 URL。例は `http://127.0.0.1:5984/obsidiannotes` |
   | `VAULT_COUCHDB_USER` | Setup URI に含まれる CouchDB ユーザー名 |
   | `VAULT_API_SIGNING_KEY` | 32 バイト以上のランダムな署名鍵。API ホストに保存 |
4. Setup URI に入っている CouchDB の HTTPS ホストと同じポートの `/vault-api/` を Vault API に転送します。転送時に `/vault-api/` を取り除き、`Authorization` ヘッダーを保持します。SSE の `/vault-api/events` はレスポンスのバッファリングを無効にし、15 秒より長い読み取りタイムアウトを設定します。CouchDB の資格情報を受ける `POST /vault-api/connect` では Authorization ヘッダーをアクセスログに出さないようにします。
   Nginx の場合は、既存の HTTPS サーバー設定に次の location を追加します。

   ```nginx
   location /vault-api/ {
       proxy_pass http://127.0.0.1:8787/;
       proxy_http_version 1.1;
       proxy_set_header Authorization $http_authorization;
       proxy_buffering off;
       proxy_read_timeout 60s;
   }
   ```

5. Android の接続画面に、現行の Obsidian LiveSync でコピーした Setup URI と、その URI 専用のパスフレーズを入力します。一時 URI は有効期間内に使用してください。CouchDB は HTTPS のユーザー名・パスワード認証に対応します。

Android は Setup URI を端末内で開き、CouchDB のユーザー名とパスワードを `/vault-api/connect` に HTTPS で送ります。API は設定したユーザーとデータベースへのアクセスを CouchDB で確認し、同期用トークンを発行します。Android はこのトークンを Android Keystore で保護して保存します。CouchDB の認証情報を変更して既存の Android 接続も取り消す場合は、`VAULT_API_SIGNING_KEY` を更新し、Android で Setup URI を再入力します。

## 挙動の確認

- Obsidian と Android で交互に保存し、双方の表示が更新されることを確認します。
- Android をオフラインにして保存し、再起動しても下書きが残り、接続回復後に送信されることを確認します。
- 切断中に両側で別の行を編集して自動マージを確認します。同じ行の編集や Obsidian 側での削除では、Android に競合が表示され、どちらの内容を採用するか選べます。
- API 再起動時は SSE カーソルが切り替わり、Android はノート一覧を再取得します。

API は指定ディレクトリ内の UTF-8 の `.md` を対象とし、1 秒ごとの走査で更新を通知します。ノートは 256 KiB までです。ファイル名変更は旧パスの削除と新パスの追加として扱います。API と CLI はファイルを共有するため、同時書き込みや CouchDB からの伝播待ちには Vault の版照合で検出できない時間帯があります。「Vault と同期済み」は Vault への反映を表します。ホストでは復号済みのノートを扱います。

サーバーのテストはプロジェクトルートで `node --test server/vault-api.test.mjs` を実行します。
