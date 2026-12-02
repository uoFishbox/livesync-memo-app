# Simple Journal

An Android app for editing Markdown notes offline and syncing with an existing Obsidian vault through Self-hosted LiveSync and CouchDB.

## Setup

1. Make sure your Android device can reach an initialized LiveSync database over HTTPS. Use CouchDB username and password authentication.
2. Enter your CouchDB Setup URI from Obsidian and its passphrase in the app.
3. To sync a single folder and its subfolders, enter a case-sensitive vault-relative path such as `Personal/Notes`. Leave the field blank to sync the entire vault.

Offline edits are saved on the device and retried when the connection returns. Sync supports UTF-8 `.md` files up to 256 KiB each. Attachments, S3, P2P, JWT, and custom HTTP headers are unsupported.

## Build and test

Building and testing require Node.js 22 LTS or later and npm.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
node --test app/livesync/test/direct-sync.test.mjs
```
