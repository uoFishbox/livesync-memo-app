import { createRequire } from 'node:module'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { build } from 'esbuild'

const require = createRequire(import.meta.url)
const manifest = require.resolve('@vrtmrz/livesync-commonlib/package.json')
const { version } = require(manifest)
const directWorker = resolve(dirname(manifest), 'dist/worker/bgWorker.direct.js')
const browserCrypto = fileURLToPath(new URL('./web-crypto.mjs', import.meta.url))

await build({
    entryPoints: ['bridge.mjs'],
    outfile: process.argv[2],
    platform: 'browser',
    bundle: true,
    minify: true,
    legalComments: 'linked',
    target: 'es2022',
    alias: { 'node:crypto': browserCrypto, crypto: browserCrypto },
    define: { MANIFEST_VERSION: JSON.stringify(version) },
    plugins: [{
        name: 'livesync-web-crypto',
        setup(builder) {
            // The headless client uses the library's direct Web Crypto functions.
            builder.onResolve({ filter: /^#worker$/ }, () => ({ path: directWorker }))
        },
    }],
})
