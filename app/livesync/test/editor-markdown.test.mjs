import assert from 'node:assert/strict'
import test from 'node:test'
import { fileURLToPath } from 'node:url'
import { build } from 'esbuild'
import { editorMarkdown } from '../editor-markdown.mjs'

const { outputFiles } = await build({
    stdin: {
        resolveDir: fileURLToPath(new URL('..', import.meta.url)),
        contents: `
            export { EditorState } from '@codemirror/state'
            export { syntaxTree } from '@codemirror/language'
            export { deleteListMarker, toggleListItem } from './editor-list.mjs'
            export { insertListNewline, wysiwyg } from '@type32/codemirror-rich-obsidian-editor'
        `,
    },
    bundle: true,
    write: false,
    format: 'esm',
    plugins: [editorMarkdown()],
})
const { EditorState, syntaxTree, insertListNewline, deleteListMarker, toggleListItem, wysiwyg } =
    await import(`data:text/javascript;base64,${Buffer.from(outputFiles[0].text).toString('base64')}`)

function editorState(doc) {
    return EditorState.create({ doc, selection: { anchor: doc.length }, extensions: wysiwyg() })
}

function listMarks(state) {
    const marks = []
    syntaxTree(state).iterate({
        enter(node) {
            if (node.name === 'ListMark') marks.push(state.sliceDoc(node.from, node.to))
        },
    })
    return marks
}

function editorView(state) {
    const view = { state, dispatch: transaction => { view.state = transaction.state } }
    return view
}

function listEnter(state) {
    const view = editorView(state)
    return insertListNewline(view) ? view.state.doc.toString() : null
}

test('the hyphen becomes a list marker only after a space is typed', () => {
    const plain = editorState('-')
    assert.deepEqual(listMarks(plain), [])
    assert.equal(listEnter(plain), null)
    const spaced = plain.update({ changes: { from: 1, insert: ' ' }, selection: { anchor: 2 } }).state
    assert.deepEqual(listMarks(spaced), ['-'])
    assert.equal(listEnter(spaced), '')
    const restored = spaced.update({ changes: { from: 1, to: 2 } }).state
    assert.deepEqual(listMarks(restored), [])
    assert.equal(listEnter(restored), null)
})

test('space is required after a hyphen at other positions in a note', () => {
    for (const doc of ['paragraph\n-', '> -', '-\titem', '-word']) {
        assert.deepEqual(listMarks(editorState(doc)), [], doc)
    }
    assert.deepEqual(listMarks(editorState('- first\n-')), ['-'])
    assert.equal(listEnter(editorState('- first\n-')), null)
    assert.equal(listEnter(editorState('> -')), '> -\n> ')
    assert.deepEqual(listMarks(editorState('paragraph\n- ')), ['-'])
    assert.deepEqual(listMarks(editorState('> - ')), ['-'])
})

test('populated lists and other Markdown constructs keep their behavior', () => {
    assert.equal(listEnter(editorState('- item')), '- item\n- ')
    assert.equal(listEnter(editorState('- [ ] task')), '- [ ] task\n- [ ] ')
    assert.deepEqual(listMarks(editorState('* item\n\n1. item')), ['*', '1.'])
    assert.deepEqual(listMarks(editorState('---\n\n```\n- item\n```')), [])
})

test('toolbar toggles a marker on and off on an empty or populated line', () => {
    for (const [task, marker] of [[true, '- [ ] '], [false, '- ']]) {
        for (const text of ['', 'item']) {
            const before = editorState(text)
            const enabled = before.update(toggleListItem(before, task)).state
            assert.equal(enabled.doc.toString(), marker + text)
            assert.equal(enabled.selection.main.head, marker.length + text.length)
            assert.deepEqual(listMarks(enabled), ['-'])
            const disabled = enabled.update(toggleListItem(enabled, task)).state
            assert.equal(disabled.doc.toString(), text)
            assert.equal(disabled.selection.main.head, text.length)
        }
    }
})

test('toolbar switches between list and task without changing the body', () => {
    for (const [doc, task, expected] of [
        ['- item', true, '- [ ] item'],
        ['* item', true, '- [ ] item'],
        ['1. item', false, 'item'],
        ['- [x] item', true, 'item'],
        ['- [X] item', false, '- item'],
        ['- [ ] item', false, '- item'],
    ]) {
        const before = editorState(doc)
        assert.equal(before.update(toggleListItem(before, task)).state.doc.toString(), expected)
    }
})

test('toolbar keeps indentation, quotes, selection and neighboring lines', () => {
    const prefix = '> - parent\n>   '
    const doc = prefix + '- child\n>   - sibling'
    const anchor = (prefix + '- ').length
    const before = editorState(doc).update({ selection: { anchor, head: anchor + 'child'.length } }).state
    const after = before.update(toggleListItem(before, true)).state
    assert.equal(after.doc.toString(), prefix + '- [ ] child\n>   - sibling')
    assert.equal(after.sliceDoc(after.selection.main.from, after.selection.main.to), 'child')
})

test('toolbar leaves a line inside a code fence alone', () => {
    const state = editorState('```\n- item\n```').update({ selection: { anchor: 10 } }).state
    assert.equal(toggleListItem(state, true), null)
})

test('Backspace removes an entire empty task or list marker', () => {
    for (const marker of ['- [ ] ', '- ']) {
        const view = editorView(editorState(marker))
        assert.equal(deleteListMarker(view), true)
        assert.equal(view.state.doc.toString(), '')
        assert.equal(view.state.selection.main.head, 0)
    }
})

test('Backspace at the marker preserves item text and nesting', () => {
    const prefix = '- parent\n  '
    const start = prefix.length
    const state = editorState(prefix + '- [ ] task').update({ selection: { anchor: start + 6 } }).state
    const view = editorView(state)
    assert.equal(deleteListMarker(view), true)
    assert.equal(view.state.doc.toString(), prefix + 'task')
    assert.equal(view.state.selection.main.head, start)
})

test('Backspace falls through away from a Markdown marker or with selected text', () => {
    const cases = [
        editorState('- [ ] task'),
        editorState('prose - '),
        editorState('```\n- [ ] \n```').update({ selection: { anchor: 10 } }).state,
        editorState('- [ ] ').update({ selection: { anchor: 1, head: 6 } }).state,
    ]
    for (const state of cases) {
        const view = editorView(state)
        assert.equal(deleteListMarker(view), false)
        assert.equal(view.state, state)
    }
})
