import assert from 'node:assert/strict'
import test from 'node:test'
import { EditorState, Transaction } from '@codemirror/state'
import { resolveEditorSync, syncEditorBody } from '../editor-sync.mjs'

test('keeps the caret on the same text after changes on both sides', () => {
    const before = 'old top\n編集中の行\nold bottom'
    const after = 'new text inserted above\r\n編集中の行\r\nnew bottom'
    const state = EditorState.create({
        doc: before,
        selection: { anchor: before.indexOf('中') },
    })

    const update = syncEditorBody(state, after)
    const normalized = after.replaceAll('\r\n', '\n')
    assert.equal(update.state.doc.toString(), normalized)
    assert.equal(update.newSelection.main.head, normalized.indexOf('中'))
    assert.equal(update.annotation(Transaction.remote), true)
    assert.equal(update.annotation(Transaction.addToHistory), false)
})

test('preserves the direction and bounds of a selection after a deletion above it', () => {
    const before = 'remove this line\nkeep this selection'
    const after = 'keep this selection'
    const start = before.indexOf('selection')
    const state = EditorState.create({
        doc: before,
        selection: { anchor: before.length, head: start },
    })

    const selection = syncEditorBody(state, after).newSelection.main
    assert.equal(selection.anchor, after.length)
    assert.equal(selection.head, after.indexOf('selection'))
})

test('a line ending change alone leaves the editor document and caret untouched', () => {
    const state = EditorState.create({ doc: 'one\ntwo', selection: { anchor: 5 } })

    const update = syncEditorBody(state, 'one\r\ntwo')
    assert.equal(update.docChanged, false)
    assert.equal(update.newSelection.main.head, 5)
})

test('applies a remote change to an unedited note with mixed line endings', () => {
    const stored = 'one\r\ntwo\nthree\rfour'
    const current = EditorState.create({ doc: stored }).doc.toString().replaceAll('\n', '\r\n')
    const incoming = 'one\r\ntwo changed\nthree\rfour'

    assert.notEqual(current, stored)
    assert.deepEqual(resolveEditorSync(current, stored, incoming, null), { body: incoming, usedSavedBody: false })
})

test('preserves actual local input when an unrelated update arrives', () => {
    assert.equal(resolveEditorSync('local\r\nedit', 'old\ntext', 'remote\nedit', null), null)
})

test('keeps a saved edit when Room still reports the previous body with different line endings', () => {
    const current = 'new\r\ntext'
    assert.deepEqual(resolveEditorSync(current, 'old\r\ntext', 'old\ntext', 'new\ntext'), {
        body: current,
        usedSavedBody: true,
    })
})
