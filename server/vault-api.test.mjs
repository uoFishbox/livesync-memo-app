import assert from 'node:assert/strict'
import { once } from 'node:events'
import { createServer } from 'node:http'
import * as fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { test } from 'node:test'
import { createVaultApi } from './vault-api.mjs'

const signingKey = 'fixture-signing-key-only-for-tests'
const basic = 'Basic ' + Buffer.from('sync-user:fixture-password').toString('base64')

async function listen(server, context) {
  server.listen(0, '127.0.0.1')
  await once(server, 'listening')
  context.after(async () => {
    const closed = once(server, 'close')
    server.close()
    server.closeAllConnections()
    await closed
  })
  return 'http://127.0.0.1:' + server.address().port
}

async function fixture(context) {
  const vault = fs.mkdtempSync(path.join(os.tmpdir(), 'vault-api-'))
  const note = path.join(vault, 'ノート.md')
  fs.writeFileSync(note, '# Initial\n')
  let databaseReadable = true
  const couch = createServer((request, response) => {
    const authenticated = request.headers.authorization === basic
    response.setHeader('Content-Type', 'application/json')
    if (request.url === '/couch/_session?basic=true') {
      response.end(JSON.stringify({ userCtx: { name: authenticated ? 'sync-user' : null } }))
    } else if (request.url === '/couch/vault-notes' && authenticated && databaseReadable) {
      response.end(JSON.stringify({ db_name: 'vault-notes' }))
    } else {
      response.writeHead(401).end()
    }
  })
  const couchOrigin = await listen(couch, context)
  const server = createVaultApi({
    vault, signingKey, couchDatabaseUrl: couchOrigin + '/couch/vault-notes', couchUser: 'sync-user',
    scanInterval: 20,
  })
  const origin = await listen(server, context)
  context.after(() => fs.rmSync(vault, { recursive: true, force: true }))
  const rawRequest = (route, options) => fetch(origin + route, {
    ...options, signal: AbortSignal.timeout(5000),
  })
  const connect = (authorization = basic, database = 'vault-notes') =>
    rawRequest('/connect?database=' + database, { method: 'POST', headers: { authorization } })
  const setup = await connect()
  assert.equal(setup.status, 200)
  const { token } = await setup.json()
  assert.match(token, /^[a-f0-9]{64}$/)
  const request = (route, options) => rawRequest(route, {
    ...options,
    headers: { authorization: 'Bearer ' + token, ...options?.headers },
  })
  return {
    note, request, rawRequest, connect, denyDatabase: () => { databaseReadable = false },
    route: '/note?path=' + encodeURIComponent('ノート.md'),
  }
}

test('exposes a credential-free probe for the reverse proxy route', async context => {
  const { rawRequest } = await fixture(context)
  const health = await rawRequest('/healthz')
  assert.equal(health.status, 204)
  assert.equal(health.headers.get('x-vault-api'), 'ready')
  assert.equal((await rawRequest('/notes')).status, 401)
})

test('pairs only the configured account and database with valid CouchDB credentials', async context => {
  const { connect, request, denyDatabase } = await fixture(context)
  const badPassword = 'Basic ' + Buffer.from('sync-user:incorrect').toString('base64')
  assert.equal((await connect(badPassword)).status, 401)
  assert.equal((await connect(basic, 'other-vault')).status, 401)
  assert.equal((await request('/notes', { headers: { authorization: basic } })).status, 401)
  assert.equal((await request('/notes', { headers: { authorization: 'Bearer ' + signingKey } })).status, 401)
  denyDatabase()
  assert.equal((await connect()).status, 401)
})

test('authorizes reads and checks revisions on writes and retries', async context => {
  const { note, request, route } = await fixture(context)
  assert.equal((await request(route, { headers: { authorization: 'Bearer wrong' } })).status, 401)
  assert.equal((await request('/note?path=..%2Foutside.md')).status, 400)

  const initial = await request(route)
  const version = initial.headers.get('etag')
  assert.equal(await initial.text(), '# Initial\n')
  const write = (body, headers = { 'if-match': version }) =>
    request(route, { method: 'PUT', body, headers })

  assert.equal((await write('invalid', {})).status, 428)
  const save = await write('# New\n')
  assert.equal(save.status, 204)
  assert.notEqual(save.headers.get('etag'), version)
  assert.equal((await write('# New\n')).status, 204)
  assert.equal((await write('# Conflicting\n')).status, 412)
  assert.equal(fs.readFileSync(note, 'utf8'), '# New\n')

  fs.unlinkSync(note)
  assert.equal((await write('# Local draft\n')).status, 412)
  assert.equal((await write('# Restored\n', { 'if-none-match': '*' })).status, 204)
  assert.equal((await write('# Conflicting restore\n', { 'if-none-match': '*' })).status, 412)
  assert.equal((await request('/note?path=removed%2Frestored.md', {
    method: 'PUT', body: '# Restored folder', headers: { 'if-none-match': '*' },
  })).status, 204)
})

test('replays an external edit and delivers a live deletion', async context => {
  const { note, request } = await fixture(context)
  const snapshot = await (await request('/notes')).json()
  assert.deepEqual(Object.keys(snapshot.revisions), ['ノート.md'])
  assert.match(snapshot.revisions['ノート.md'], /^"[0-9a-f]{64}"$/)
  assert.equal((await request('/events', { headers: { 'last-event-id': 'old:0' } })).status, 409)

  fs.writeFileSync(note, '# Saved externally\n')
  const stream = await request('/events', { headers: { 'last-event-id': snapshot.cursor } })
  assert.equal(stream.status, 200)
  const reader = stream.body.getReader()
  const decoder = new TextDecoder()
  let delivery = ''
  async function until(frame) {
    while (!delivery.includes(frame)) {
      const { value, done } = await reader.read()
      assert.equal(done, false)
      delivery += decoder.decode(value, { stream: true })
    }
  }
  try {
    await until('{"path":"ノート.md","deleted":false}')
    fs.unlinkSync(note)
    await until('{"path":"ノート.md","deleted":true}')
    assert.ok(delivery.indexOf('false') < delivery.indexOf('true'))
  } finally {
    await reader.cancel()
  }
})

test('reconnects through a replay larger than the stream buffer', async context => {
  const { note, request } = await fixture(context)
  const snapshot = await (await request('/notes')).json()
  const count = 350
  const directory = path.dirname(note)
  for (let index = 0; index < count; index++) {
    fs.writeFileSync(path.join(directory, index + '-' + 'x'.repeat(120) + '.md'), '# Note\n')
  }

  const delivered = new Set()
  let cursor = snapshot.cursor
  while (delivered.size < count) {
    const before = delivered.size
    const response = await request('/events', { headers: { 'last-event-id': cursor } })
    assert.equal(response.status, 200)
    const reader = response.body.getReader()
    const decoder = new TextDecoder()
    let remaining = ''
    try {
      while (delivered.size < count) {
        const { value, done } = await reader.read()
        if (done) break
        remaining += decoder.decode(value, { stream: true })
        const frames = remaining.split('\n\n')
        remaining = frames.pop()
        for (const frame of frames) {
          const id = /^id: (.+)$/m.exec(frame)?.[1]
          if (id) {
            assert.ok(!delivered.has(id))
            delivered.add(id)
            cursor = id
          }
        }
      }
    } finally {
      await reader.cancel()
    }
    assert.ok(delivered.size > before)
  }
  assert.equal(delivered.size, count)
})
