import { DirectFileManipulator } from '@vrtmrz/livesync-commonlib'
import { readAsBlob } from '@vrtmrz/livesync-commonlib/compat/common/utils'

const limit = 256 * 1024
const codec = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true })
const mdPath = path => typeof path === 'string' && path.endsWith('.md') &&
    !/[:\\\x00-\x1f]/.test(path) && path.split('/').every(part => part && !part.startsWith('.'))
const isDeleted = meta => meta.deleted || meta._deleted
const statusError = (status, message) => Object.assign(new Error(message), { status })

export function createSyncClient(transport) {
    let manipulator
    let pendingWrite

    async function fetch(url, options) {
        const request = new Request(url, options)
        // Initialisation must not create or migrate the user's database. Commonlib also
        // uses POST for reads by key, and content-addressed Chunk writes use _bulk_docs.
        if (!['GET', 'HEAD'].includes(request.method)) {
            const targetUrl = new URL(request.url)
            const target = decodeURIComponent(targetUrl.pathname.split('/').pop())
            const json = request.body ? await request.clone().json() : null
            const readByKey = request.method === 'POST' &&
                ['_all_docs', '_bulk_get', '_find', '_revs_diff'].includes(target)
            const noteWrite = request.method === 'PUT' && pendingWrite && target === pendingWrite.id &&
                json?._id === pendingWrite.id && json._rev === pendingWrite.revision &&
                !targetUrl.searchParams.has('rev') && targetUrl.searchParams.get('new_edits') !== 'false'
            const chunkWrite = request.method === 'POST' && pendingWrite && target === '_bulk_docs' &&
                Array.isArray(json?.docs) && json.docs.every(doc => doc._id?.startsWith('h:') && doc.type === 'leaf')
            if (!readByKey && !noteWrite && !chunkWrite) {
                return new Response(JSON.stringify({ error: 'forbidden', reason: 'Read-only setup' }), {
                    status: 403, headers: { 'Content-Type': 'application/json' },
                })
            }
        }
        return transport(request)
    }

    async function open(settings) {
        const driver = new DirectFileManipulator({
            ...settings,
            // Android's transport adds the CouchDB credentials to the chosen HTTPS origin.
            username: '',
            password: '',
            syncInternalFiles: false,
        }, { fetch })
        manipulator = driver
        await driver.ready.promise
        // Android owns the foreground changes feed. Direct chunk reads fetch on demand.
        driver.liveSyncLocalDB.managers.changeManager.teardown()
        return null
    }

    async function snapshot({ prefix = '' } = {}) {
        const revisions = Object.create(null)
        for await (const meta of manipulator.enumerateAllNormalDocs({ metaOnly: true })) {
            const path = manipulator.services.path.id2path(meta._id, meta)
            if (!isDeleted(meta) && mdPath(path) && path.startsWith(prefix) && meta.size <= limit) {
                revisions[path] = { id: meta._id, revision: meta._rev }
            }
        }
        return revisions
    }

    async function metadata(path) {
        if (!mdPath(path)) throw statusError(400, 'Unsupported Markdown path')
        const db = manipulator.liveSyncLocalDB
        return db.getDBEntryMeta(path, { conflicts: true }, true)
    }

    async function read(path) {
        return readBody(await metadata(path))
    }

    async function readChanged({ id, prefix }) {
        let meta
        try {
            // Read the winner: the feed revision may already be superseded or compacted.
            meta = await manipulator.liveSyncLocalDB.getRaw(id)
        } catch (error) {
            if (error?.status === 404 && ['missing', 'deleted'].includes(error.reason)) return null
            throw error
        }
        if (!meta || !['plain', 'newnote'].includes(meta.type) || isDeleted(meta)) return null
        const path = manipulator.services.path.id2path(id, meta)
        if (!mdPath(path) || !path.startsWith(prefix)) return null
        const note = await readBody(meta)
        return note && { ...note, path }
    }

    async function readBody(meta) {
        if (!meta || isDeleted(meta) || meta.size > limit) return null
        const document = await manipulator.liveSyncLocalDB.readDBEntryFromMeta(meta)
        if (!document || !Array.isArray(document.data)) throw statusError(503, 'Markdown chunks unavailable')
        const blob = readAsBlob(document)
        if (blob.size > limit) return null
        try {
            return { body: codec.decode(await blob.arrayBuffer()), id: meta._id, revision: meta._rev }
        } catch {
            return null
        }
    }

    async function write({ path, body, base }) {
        let meta = await metadata(path)
        const id = await manipulator.path2id(path)
        if (!meta && base === null) {
            const result = await manipulator.liveSyncLocalDB.allDocsRaw({ keys: [id] })
            const tombstone = result.rows[0]?.value
            if (tombstone?.deleted) meta = { _deleted: true, _rev: tombstone.rev }
        }
        if (meta?._conflicts?.length) throw statusError(409, 'Remote revision changed')
        const live = meta && !isDeleted(meta)
        if (live) {
            const current = await readBody(meta)
            if (current && current.body === body) return { id, revision: meta._rev }
        }
        if (base !== (live ? meta._rev : null)) throw statusError(412, 'Remote revision changed')

        const data = new Blob([body], { type: 'text/plain' })
        if (data.size > limit) throw statusError(413, 'Markdown is too large')
        const now = Date.now()
        const revision = meta?._rev
        pendingWrite = { id, revision }
        try {
            // An absent revision is omitted by PouchDB, so CouchDB rejects a concurrent creation.
            const result = await manipulator.liveSyncLocalDB.putDBEntryWithLiveBaseRevision({
                _id: id, path, data, ctime: meta?.ctime || now, mtime: now, size: data.size,
                type: 'plain', datatype: 'plain', eden: {}, children: [],
            }, revision)
            if (!result?.rev) {
                const latest = await metadata(path)
                if (latest?._rev !== revision) throw statusError(412, 'Remote revision changed')
                throw statusError(503, 'CouchDB did not confirm the save')
            }
            return { id, revision: result.rev }
        } finally {
            pendingWrite = undefined
        }
    }

    return { open, snapshot, read: ({ path }) => read(path), readChanged, write, close: () => manipulator?.close() }
}
