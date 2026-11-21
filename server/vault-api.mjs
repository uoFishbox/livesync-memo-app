import { createHash, createHmac, randomUUID, timingSafeEqual } from 'node:crypto'
import { createServer } from 'node:http'
import * as fs from 'node:fs'
import path from 'node:path'
import { pathToFileURL } from 'node:url'

const maxBytes = 256 * 1024
const historyLimit = 1024
const utf8 = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true })
const etag = bytes => '"' + createHash('sha256').update(bytes).digest('hex') + '"'

class HttpError extends Error {
  constructor(status) {
    super('HTTP ' + status)
    this.status = status
  }
}

function notePath(root, name, createParents = false) {
  const parts = name?.split('/') ?? []
  if (!name?.endsWith('.md') || parts.some(part =>
    !part || part.startsWith('.') || /[\\:*?"<>|\x00-\x1f]/.test(part) ||
    /[. ]$/.test(part) || /^(con|prn|aux|nul|com[0-9]|lpt[0-9])(?:\.|$)/i.test(part)
  )) throw new HttpError(400)

  let current = root
  for (const [index, part] of parts.entries()) {
    current = path.join(current, part)
    const last = index === parts.length - 1
    let info = fs.lstatSync(current, { throwIfNoEntry: false })
    if (!info && !last && createParents) {
      try {
        fs.mkdirSync(current, { mode: 0o700 })
      } catch (error) {
        if (error.code !== 'EEXIST') throw error
      }
      info = fs.lstatSync(current, { throwIfNoEntry: false })
    }
    if (!info && last) return current
    if (!info) throw new HttpError(404)
    if (info.isSymbolicLink() || (last ? !info.isFile() : !info.isDirectory())) {
      throw new HttpError(404)
    }
  }
  return current
}

function readNote(file) {
  const fd = fs.openSync(file, fs.constants.O_RDONLY | (fs.constants.O_NOFOLLOW ?? 0))
  try {
    const stat = fs.fstatSync(fd)
    if (!stat.isFile()) throw new HttpError(404)
    if (stat.size > maxBytes) throw new HttpError(413)
    const content = fs.readFileSync(fd)
    if (content.length > maxBytes) throw new HttpError(413)
    validateUtf8(content)
    return content
  } finally {
    fs.closeSync(fd)
  }
}

function currentRevision(file) {
  try {
    return etag(readNote(file))
  } catch (error) {
    if (error.code === 'ENOENT') return undefined
    throw error
  }
}

function validateUtf8(bytes) {
  try {
    utf8.decode(bytes)
  } catch {
    throw new HttpError(415)
  }
}

async function readBody(request) {
  if (Number(request.headers['content-length']) > maxBytes) throw new HttpError(413)
  const chunks = []
  let length = 0
  for await (const chunk of request.iterator({ destroyOnReturn: false })) {
    length += chunk.length
    if (length > maxBytes) {
      request.resume()
      throw new HttpError(413)
    }
    chunks.push(chunk)
  }
  const bytes = Buffer.concat(chunks)
  validateUtf8(bytes)
  return bytes
}

function scan(root, relative = '', notes = new Map()) {
  for (const entry of fs.readdirSync(path.join(root, relative), { withFileTypes: true })) {
    if (entry.name.startsWith('.')) continue
    const name = relative ? relative + '/' + entry.name : entry.name
    if (entry.isDirectory()) {
      try {
        scan(root, name, notes)
      } catch (error) {
        if (error.code !== 'ENOENT') throw error
      }
    } else if (entry.isFile() && name.endsWith('.md')) {
      try {
        notes.set(name, etag(readNote(notePath(root, name))))
      } catch (error) {
        if (error.code !== 'ENOENT' && ![400, 404, 413, 415].includes(error.status)) throw error
      }
    }
  }
  return notes
}

function createCouchAuth({ signingKey, couchDatabaseUrl, couchUser }) {
  if (!signingKey || Buffer.byteLength(signingKey) < 32) {
    throw new Error('VAULT_API_SIGNING_KEY must be at least 32 bytes')
  }
  if (!couchUser || !couchDatabaseUrl) {
    throw new Error('VAULT_COUCHDB_URL and VAULT_COUCHDB_USER are required')
  }
  const database = new URL(couchDatabaseUrl)
  const databasePath = database.pathname.replace(/\/+$/, '')
  if (!['http:', 'https:'].includes(database.protocol) || database.username || database.password ||
      database.search || database.hash || !databasePath) {
    throw new Error('VAULT_COUCHDB_URL must be the URL of a CouchDB database without credentials')
  }
  database.pathname = databasePath
  const separator = databasePath.lastIndexOf('/')
  const databaseName = decodeURIComponent(databasePath.slice(separator + 1))
  const session = new URL(database)
  session.pathname = databasePath.slice(0, separator + 1) + '_session'
  session.searchParams.set('basic', 'true')

  const token = createHmac('sha256', signingKey)
    .update(JSON.stringify(['vault-api', database.href, couchUser])).digest('hex')
  const digest = header => createHash('sha256').update(header).digest()
  const bearer = digest('Bearer ' + token)

  async function couchJson(url, authorization) {
    try {
      const response = await fetch(url, {
        headers: { authorization, accept: 'application/json' },
        redirect: 'error',
        signal: AbortSignal.timeout(5000),
      })
      if ([401, 403, 404].includes(response.status)) {
        await response.body?.cancel()
        throw new HttpError(401)
      }
      if (!response.ok) {
        await response.body?.cancel()
        throw new HttpError(502)
      }
      return await response.json()
    } catch (error) {
      if (error instanceof HttpError) throw error
      throw new HttpError(502)
    }
  }

  return {
    accepts: authorization => timingSafeEqual(bearer, digest(authorization)),
    async connect(requestedDatabase, authorization) {
      if (requestedDatabase !== databaseName || !/^Basic [A-Za-z0-9+/]+={0,2}$/.test(authorization)) {
        throw new HttpError(401)
      }
      const username = Buffer.from(authorization.slice(6), 'base64').toString('utf8').split(':', 1)[0]
      if (username !== couchUser) throw new HttpError(401)
      const identity = await couchJson(session, authorization)
      if (identity?.userCtx?.name !== couchUser) throw new HttpError(401)
      const target = await couchJson(database, authorization)
      if (target?.db_name !== databaseName) throw new HttpError(401)
      return token
    },
  }
}

export function createVaultApi({ vault, signingKey, couchDatabaseUrl, couchUser, scanInterval = 1000 }) {
  if (!vault) throw new Error('VAULT_PATH is required')
  const auth = createCouchAuth({ signingKey, couchDatabaseUrl, couchUser })
  const root = fs.realpathSync(vault)
  const epoch = randomUUID()
  let sequence = 0
  let notes = scan(root)
  const history = []
  const streams = new Set()

  const cursor = () => epoch + ':' + sequence
  function sendEvent(stream, event) {
    if (stream.write(event)) return true
    // Flush the buffered prefix. The client reconnects from the last applied event.
    streams.delete(stream)
    stream.end()
    return false
  }

  function refresh() {
    const current = scan(root)
    for (const name of new Set([...notes.keys(), ...current.keys()])) {
      if (notes.get(name) === current.get(name)) continue
      sequence++
      const data = JSON.stringify({ path: name, deleted: !current.has(name) })
      const frame = 'id: ' + cursor() + '\nevent: note\ndata: ' + data + '\n\n'
      history.push({ sequence, frame })
      if (history.length > historyLimit) history.shift()
      for (const stream of streams) sendEvent(stream, frame)
    }
    notes = current
  }

  const server = createServer(async (request, response) => {
    response.setHeader('Cache-Control', 'no-store')
    response.setHeader('X-Content-Type-Options', 'nosniff')
    try {
      const authorization = request.headers.authorization ?? ''
      const url = new URL(request.url, 'http://localhost')
      if (url.pathname === '/healthz' && request.method === 'GET') {
        response.writeHead(204, { 'X-Vault-API': 'ready' }).end()
        return
      }
      if (url.pathname === '/connect' && request.method === 'POST') {
        const token = await auth.connect(url.searchParams.get('database'), authorization)
        response.setHeader('Content-Type', 'application/json')
        response.end(JSON.stringify({ token }))
        return
      }
      if (!auth.accepts(authorization)) throw new HttpError(401)
      if (url.pathname === '/notes' && request.method === 'GET') {
        refresh()
        response.setHeader('Content-Type', 'application/json')
        response.end(JSON.stringify({ cursor: cursor(), revisions: Object.fromEntries(notes) }))
      } else if (url.pathname === '/events' && request.method === 'GET') {
        refresh()
        const previous = request.headers['last-event-id'] ?? ''
        const prefix = epoch + ':'
        const offset = Number(previous.slice(prefix.length))
        if (!previous.startsWith(prefix) || !Number.isSafeInteger(offset) ||
            offset < sequence - history.length || offset > sequence) throw new HttpError(409)
        response.setHeader('Content-Type', 'text/event-stream')
        response.setHeader('X-Accel-Buffering', 'no')
        response.flushHeaders()
        response.setTimeout(45000, () => response.destroy())
        streams.add(response)
        response.on('close', () => streams.delete(response))
        if (sendEvent(response, ': connected\n\n')) {
          for (const event of history) {
            if (event.sequence > offset && !sendEvent(response, event.frame)) break
          }
        }
      } else if (url.pathname === '/note' && request.method === 'GET') {
        const bytes = readNote(notePath(root, url.searchParams.get('path')))
        response.setHeader('ETag', etag(bytes))
        response.setHeader('Content-Type', 'text/markdown; charset=utf-8')
        response.end(bytes)
      } else if (url.pathname === '/note' && request.method === 'PUT') {
        const expected = request.headers['if-match']
        const creating = request.headers['if-none-match'] === '*'
        if (creating === Boolean(expected)) throw new HttpError(428)
        const bytes = await readBody(request)
        const file = notePath(root, url.searchParams.get('path'), creating)
        const revision = etag(bytes)
        const current = currentRevision(file)
        // Identical content also acknowledges a retry after a lost response.
        if (current !== revision) {
          if (creating ? current !== undefined : current !== expected) throw new HttpError(412)
          const temp = path.join(path.dirname(file), '.vault-api-' + randomUUID())
          try {
            fs.writeFileSync(temp, bytes, { mode: 0o600, flag: 'wx', flush: true })
            if (creating) {
              fs.linkSync(temp, file)
            } else {
              // The daemon is a separate writer. Recheck after preparing the replacement.
              if (currentRevision(notePath(root, url.searchParams.get('path'))) !== expected) {
                throw new HttpError(412)
              }
              fs.renameSync(temp, file)
            }
          } finally {
            fs.rmSync(temp, { force: true })
          }
        }
        response.writeHead(204, { ETag: revision }).end()
      } else {
        throw new HttpError(404)
      }
    } catch (error) {
      const status = error.status ?? ({ ENOENT: 404, ELOOP: 404, EEXIST: 412 }[error.code]) ?? 500
      if (status === 500) console.error('Vault API request failed:', error.code ?? error.name)
      if (!response.headersSent) response.writeHead(status)
      response.end()
    }
  })

  const scanTimer = setInterval(() => {
    try {
      refresh()
    } catch (error) {
      console.error('Vault scan failed:', error.code ?? error.name)
    }
  }, scanInterval)
  const heartbeat = setInterval(() => {
    for (const stream of streams) sendEvent(stream, ': ping\n\n')
  }, 15000)
  server.on('close', () => {
    clearInterval(scanTimer)
    clearInterval(heartbeat)
  })
  return server
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const server = createVaultApi({
    vault: process.env.VAULT_PATH,
    signingKey: process.env.VAULT_API_SIGNING_KEY,
    couchDatabaseUrl: process.env.VAULT_COUCHDB_URL,
    couchUser: process.env.VAULT_COUCHDB_USER,
  })
  server.listen(Number(process.env.PORT ?? 8787), process.env.VAULT_API_LISTEN_HOST ?? '127.0.0.1')
}
