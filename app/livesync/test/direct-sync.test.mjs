import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { test } from 'node:test'
import { runInNewContext } from 'node:vm'
import { DirectFileManipulator } from '@vrtmrz/livesync-commonlib'
import PouchCore from 'pouchdb-core'
import memory from 'pouchdb-adapter-memory'
import { createSyncClient } from '../direct-sync.mjs'

const PouchDB = PouchCore.plugin(memory)
const options = {
    url: 'https://fixture.invalid/couch',
    database: 'notes',
    username: '',
    password: '',
    passphrase: 'fixture-encryption-key',
    obfuscatePassphrase: 'fixture-encryption-key',
    encryptInternalMetadata: true,
    E2EEAlgorithm: 'v2',
}

function fixtureTransport(db, origin = 'https://fixture.invalid') {
    return async request => {
        const url = new URL(request.url)
        assert.equal(url.origin, origin)
        const route = decodeURIComponent(url.pathname.replace(/^\/couch\/notes\/?/, ''))
        const data = request.body ? await request.json() : undefined
        function keys(fields) {
            const result = {}
            for (const key of fields) {
                if (!url.searchParams.has(key)) continue
                const param = url.searchParams.get(key)
                try { result[key] = JSON.parse(param) }
                catch { result[key] = param }
            }
            return result
        }
        try {
            let result
            if (!route && request.method === 'GET') result = await db.info()
            else if (route === '_all_docs') {
                result = await db.allDocs({
                    ...keys(['startkey', 'endkey', 'limit', 'skip', 'include_docs', 'conflicts', 'inclusive_end']),
                    ...data,
                })
            } else if (route === '_changes') {
                result = await db.changes({
                    ...keys(['since', 'limit', 'include_docs', 'conflicts', 'descending']),
                    ...data, live: false,
                })
            } else if (route === '_bulk_docs') result = await db.bulkDocs(data)
            else if (route === '_bulk_get') result = await db.bulkGet(data)
            else if (route === '_revs_diff') result = await db.revsDiff(data)
            else if (request.method === 'GET') {
                result = await db.get(route, keys(['rev', 'revs', 'conflicts', 'open_revs']))
            } else if (request.method === 'PUT') result = await db.put({ ...data, _id: route })
            else assert.fail('Unexpected request: ' + request.method + ' ' + route)
            return Response.json(result)
        } catch (error) {
            if (!error.status || error.code === 'ERR_ASSERTION') throw error
            return Response.json({ error: error.name, reason: error.reason ?? error.message }, { status: error.status })
        }
    }
}

test('edits an encrypted and path-obfuscated LiveSync note at its CouchDB revision', async () => {
    const db = new PouchDB('notes', { adapter: 'memory' })
    const transport = fixtureTransport(db)
    const peer = new DirectFileManipulator(options, { fetch: (url, init) => transport(new Request(url, init)) })
    let beforePut
    const client = createSyncClient(async request => {
        if (beforePut && request.method === 'PUT') {
            const action = beforePut
            beforePut = undefined
            await action(request)
        }
        return transport(request)
    })
    const path = 'Vault/ノート.md'
    const initial = '# 初期本文\n'
    const next = '# Android から編集\n'
    const writePeer = async (body, notePath = path) => {
        const data = new Blob([body], { type: 'text/plain' })
        const now = Date.now()
        assert.equal(await peer.put(notePath, data, { ctime: now, mtime: now, size: data.size }), true)
    }
    try {
        await peer.ready.promise
        peer.liveSyncLocalDB.managers.changeManager.teardown()
        await writePeer(initial)
        await writePeer('# Sibling\n', 'Vault Backup/Other.md')
        await writePeer('# Nested\n', 'Vault/Nested/Other.md')
        await client.open(options)
        const before = await client.read({ path })
        assert.equal(before.body, initial)
        assert.deepEqual((await client.snapshot())[path], { id: await peer.path2id(path), revision: before.revision })
        assert.deepEqual(Object.keys(await client.snapshot({ prefix: 'Vault/' })).sort(), [
            'Vault/Nested/Other.md', path,
        ])

        const written = await client.write({ path, body: next, base: before.revision })
        const { revision } = written
        assert.notEqual(revision, before.revision)
        assert.equal((await client.read({ path })).body, next)
        assert.deepEqual(await client.write({ path, body: next, base: before.revision }), written)
        await assert.rejects(
            client.write({ path, body: '# Stale edit\n', base: before.revision }),
            { status: 412 },
        )
        const raw = await db.get(await peer.path2id(path))
        assert.notEqual(raw.path, path)
        assert.equal(raw._rev, revision)
        assert.equal((await peer.get(path)).data.join(''), next)

        let concurrentRevision
        beforePut = async () => {
            // Move the CouchDB head while the Android writer still holds the old revision.
            concurrentRevision = (await db.put({ ...raw, mtime: raw.mtime + 1 })).rev
        }
        await assert.rejects(client.write({ path, body: '# Racing edit\n', base: revision }), { status: 412 })
        assert.equal((await client.read({ path })).revision, concurrentRevision)
        await writePeer('# Obsidian から更新\n')
        const remote = await client.read({ path })
        assert.equal(remote.body, '# Obsidian から更新\n')

        await db.remove(raw._id, remote.revision)
        assert.equal(await client.read({ path }), null)
        await client.write({ path, body: '# Restored\n', base: null })
        assert.equal((await client.read({ path })).body, '# Restored\n')

        const dailyPath = 'Vault/Daily/2026-11-21.md'
        const created = await client.write({ path: dailyPath, body: '', base: null })
        assert.equal((await peer.get(dailyPath)).data.join(''), '')
        assert.deepEqual(await client.read({ path: dailyPath }), { ...created, body: '' })
        assert.deepEqual(await client.write({ path: dailyPath, body: '', base: null }), created)
        await client.write({ path: dailyPath, body: '# Daily note\n', base: created.revision })
        assert.equal((await peer.get(dailyPath)).data.join(''), '# Daily note\n')

        const racedPath = 'Vault/Daily/2026-11-22.md'
        let racedRevision
        beforePut = async request => {
            // Simulate a separate writer after the app has already checked for the file.
            const document = await request.clone().json()
            assert.equal(document._rev, undefined)
            racedRevision = (await db.put(document)).rev
        }
        await assert.rejects(client.write({ path: racedPath, body: '', base: null }), { status: 412 })
        assert.equal((await client.read({ path: racedPath })).revision, racedRevision)
        await writePeer(initial, racedPath)
        await assert.rejects(client.write({ path: racedPath, body: '', base: null }), { status: 412 })
        assert.equal((await client.read({ path: racedPath })).body, initial)
    } finally {
        await client.close()
        await peer.close()
        await db.destroy()
    }
})

test('reads only a changed encrypted note by ID and handles deletion and retries', async () => {
    const db = new PouchDB('notes-changes', { adapter: 'memory' })
    const transport = fixtureTransport(db)
    const peer = new DirectFileManipulator(options, { fetch: (url, init) => transport(new Request(url, init)) })
    const requests = []
    let failure
    const client = createSyncClient(async request => {
        requests.push(request.clone())
        if (failure) return Response.json(failure.body, { status: failure.status })
        return transport(request)
    })
    const path = 'Vault/受信.md'
    const writePeer = async body => {
        const data = new Blob([body], { type: 'text/plain' })
        const now = Date.now()
        assert.equal(await peer.put(path, data, { ctime: now, mtime: now, size: data.size }), true)
    }

    try {
        await peer.ready.promise
        peer.liveSyncLocalDB.managers.changeManager.teardown()
        await writePeer('initial')
        await db.bulkDocs(Array.from({ length: 300 }, (_, i) => ({
            _id: 'Other/note-' + i + '.md', type: 'plain', path: 'Other/note-' + i + '.md', size: 0,
        })))
        await client.open(options)
        const checkpoint = (await db.info()).update_seq
        await writePeer('next')
        const id = await peer.path2id(path)
        const feed = await db.changes({ since: checkpoint })
        const change = feed.results.find(row => row.id === id)

        // The winner can advance between receiving the feed and fetching the document.
        await writePeer('newest')
        requests.length = 0
        const note = await client.readChanged({ id: change.id, prefix: 'Vault/' })
        assert.deepEqual(note, { path, id, revision: (await db.get(id))._rev, body: 'newest' })
        assert.notEqual(note.revision, change.changes[0].rev)
        assert.equal(requests.filter(request => decodeURIComponent(new URL(request.url).pathname).endsWith('/' + id)).length, 1)
        for (const request of requests) {
            if (!new URL(request.url).pathname.endsWith('/_all_docs')) continue
            assert.equal(request.method, 'POST', 'Chunk reads must be by key')
            assert.ok(Array.isArray((await request.json()).keys))
        }

        requests.length = 0
        assert.equal(await client.readChanged({ id, prefix: 'Elsewhere/' }), null)
        assert.equal(requests.length, 1, 'Only metadata is read for an excluded path')

        failure = { status: 503, body: { error: 'unavailable' } }
        await assert.rejects(client.readChanged({ id, prefix: 'Vault/' }), { status: 503 })
        failure = { status: 404, body: { error: 'not_found', reason: 'Database does not exist.' } }
        await assert.rejects(client.readChanged({ id, prefix: 'Vault/' }), { status: 404 })
        failure = undefined
        await db.remove(id, note.revision)
        assert.equal(await client.readChanged({ id, prefix: 'Vault/' }), null)
    } finally {
        await client.close()
        await peer.close()
        await db.destroy()
    }
})

test('the bundled browser runtime sends requests through the Android transport', { timeout: 10_000 }, async () => {
    const bundlePath = new URL('../../build/generated/livesync/assets/livesync/runtime.js', import.meta.url)
    const bundle = await readFile(bundlePath, 'utf-8')
    const db = new PouchDB('notes-bundle', { adapter: 'memory' })
    const settings = { ...options, url: 'https://bundle.invalid/couch' }
    const transport = fixtureTransport(db, new URL(settings.url).origin)
    const peer = new DirectFileManipulator(settings, { fetch: (url, init) => transport(new Request(url, init)) })
    const calls = new Map()
    const context = {
        crypto: globalThis.crypto, console,
        URL, URLSearchParams, Blob, Request, Response, Headers, AbortController, AbortSignal,
        TextEncoder, TextDecoder, atob, btoa, performance, setTimeout, clearTimeout,
        DOMException, File, structuredClone, EventTarget, Event, CustomEvent, MessageEvent,
        ReadableStream, WritableStream, TransformStream,
        navigator: { userAgent: 'Mozilla/5.0 Chrome/133.0' },
        location: new URL('https://appassets.androidplatform.net/livesync/index.html'),
        setInterval, clearInterval, queueMicrotask,
        fetch: () => assert.fail('The bundle must send requests through NativeTransport'),
        NativeTransport: {
            async request(id, url, method, headers, body) {
                try {
                    const response = await transport(new Request(url, { method, headers: JSON.parse(headers), body }))
                    context.LiveSyncAndroid.response(id, {
                        status: response.status,
                        body: await response.text(),
                        headers: Object.fromEntries(response.headers),
                    })
                } catch {
                    context.LiveSyncAndroid.response(id, { error: true })
                }
            },
            cancel() {},
            complete(id, output) { calls.get(id)(JSON.parse(output)) },
        },
    }
    const invoke = async (name, argument = null) => {
        const result = await new Promise(resolve => {
            calls.set(name, resolve)
            void context.LiveSyncAndroid.invoke(name, name, argument)
        })
        calls.delete(name)
        assert.notEqual(result.error, true)
        return result.value
    }
    let opened = false
    try {
        await peer.ready.promise
        peer.liveSyncLocalDB.managers.changeManager.teardown()
        const body = '# From LiveSync\n'
        const data = new Blob([body], { type: 'text/plain' })
        const now = Date.now()
        assert.equal(await peer.put('Example.md', data, { ctime: now, mtime: now, size: data.size }), true)
        runInNewContext('globalThis.window = globalThis; globalThis.self = globalThis;\n' + bundle, context)
        await invoke('open', settings)
        opened = true
        assert.deepEqual(await invoke('snapshot', { prefix: 'Other/' }), {})
        const note = await invoke('read', { path: 'Example.md' })
        assert.equal(note.body, body)
        const changed = await invoke('readChanged', { id: note.id, prefix: '' })
        assert.deepEqual(changed, { ...note, path: 'Example.md' })
        const updated = '# From Android\n'
        await invoke('write', { path: 'Example.md', body: updated, base: note.revision })
        assert.equal((await peer.get('Example.md')).data.join(''), updated)

        const dailyPath = 'Daily/2026-11-21.md'
        const daily = await invoke('write', { path: dailyPath, body: '', base: null })
        assert.equal((await peer.get(dailyPath)).data.join(''), '')
        assert.deepEqual(await invoke('read', { path: dailyPath }), { ...daily, body: '' })
    } finally {
        if (opened) await invoke('close')
        await peer.close()
        await db.destroy()
    }
})
