import { readdir, readFile, writeFile } from 'node:fs/promises'
import { createRequire } from 'node:module'
import { dirname, join, resolve } from 'node:path'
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

const editorAssets = join(dirname(process.argv[2]), '..', 'editor')
const editor = await build({
    entryPoints: ['editor.mjs'],
    outfile: join(editorAssets, 'editor.js'),
    platform: 'browser',
    bundle: true,
    minify: true,
    legalComments: 'inline',
    target: 'es2020',
    metafile: true,
})

// Some dependencies put their copyright and permission notices only in a LICENSE file.
const packages = new Set()
for (const input of Object.keys(editor.metafile.inputs)) {
    const dependency = input.match(/node_modules\/(?:@[^/]+\/)?[^/]+(?=\/[^/])/g)?.at(-1)
    if (dependency) {
        packages.add(input.slice(0, input.lastIndexOf(dependency) + dependency.length))
    }
}
const notices = await Promise.all([...packages].sort().map(async directory => {
    const files = (await readdir(directory)).filter(file => /^licen[cs]e(?:\.|$)/i.test(file))
    if (files.length === 0) throw new Error(`Missing license for ${directory}`)
    const licenses = await Promise.all(files.sort().map(file => readFile(join(directory, file), 'utf8')))
    return `${directory}\n\n${licenses.map(license => license.trim()).join('\n\n')}`
}))
await writeFile(join(editorAssets, 'THIRD_PARTY_NOTICES.txt'), notices.join('\n\n---\n\n') + '\n')
