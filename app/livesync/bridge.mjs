import { createSyncClient } from './direct-sync.mjs'

const responses = new Map()
let nextRequest = 0

async function transport(request) {
    const id = String(++nextRequest)
    const body = request.body ? await request.text() : null
    if (request.signal.aborted) throw request.signal.reason
    return new Promise((resolve, reject) => {
        const abort = () => {
            responses.delete(id)
            NativeTransport.cancel(id)
            reject(request.signal.reason)
        }
        request.signal.addEventListener('abort', abort, { once: true })
        responses.set(id, (result) => {
            request.signal.removeEventListener('abort', abort)
            if (result.error) reject(new TypeError('CouchDB transport unavailable'))
            else {
                const empty = [204, 205, 304].includes(result.status) || request.method === 'HEAD'
                resolve(new Response(empty ? null : result.body, { status: result.status, headers: result.headers }))
            }
        })
        NativeTransport.request(id, request.url, request.method,
            JSON.stringify(Object.fromEntries(request.headers)), body)
    })
}

const client = createSyncClient(transport)

globalThis.LiveSyncAndroid = {
    response(id, result) {
        const complete = responses.get(id)
        responses.delete(id)
        complete?.(result)
    },
    async invoke(id, method, argument) {
        try {
            if (!Object.hasOwn(client, method)) throw new Error('Unknown LiveSync operation')
            const value = await client[method](argument)
            NativeTransport.complete(id, JSON.stringify({ value }))
        } catch (error) {
            NativeTransport.complete(id, JSON.stringify({
                error: true, status: Number.isInteger(error?.status) ? error.status : 0,
            }))
        }
    },
}
