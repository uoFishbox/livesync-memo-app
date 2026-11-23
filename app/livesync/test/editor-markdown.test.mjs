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
            export { EditorView } from '@codemirror/view'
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
const { EditorState, EditorView, syntaxTree, insertListNewline, deleteListMarker, toggleListItem, wysiwyg } =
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

test('standalone and linked HTTPS images keep their preview while editing', () => {
    const imageUrl = 'https://example.com/image.jpg?size=64'
    const pageUrl = 'https://example.com/page'
    const image = `![Image](${imageUrl})`
    const linkedImage = `[${image}](${pageUrl})`
    for (const markdown of [`![](${imageUrl})`, linkedImage]) {
        const doc = markdown + '\n\n投稿の本文\n'
        const preview = editorState(doc)
        assertImagePreview(preview, imageUrl, 0, markdown.length)
        const positions = [doc.indexOf(imageUrl)]
        if (markdown === linkedImage) positions.push(doc.indexOf(pageUrl))
        for (const anchor of positions) {
            const editing = preview.update({ selection: { anchor } }).state
            assertImagePreview(editing, imageUrl, markdown.length, markdown.length)
            const returnedToPreview = editing.update({ selection: { anchor: doc.length } }).state
            assertImagePreview(returnedToPreview, imageUrl, 0, markdown.length)
            assert.equal(editing.doc.toString(), doc)
        }
    }
})

function assertImagePreview(state, url, from, to) {
    const images = []
    for (const decorations of state.facet(EditorView.decorations)) {
        if (typeof decorations === 'function') continue
        for (let range = decorations.iter(); range.value; range.next()) {
            const imageUrl = range.value.widget?.props?.filePath
            if (imageUrl) images.push({ url: imageUrl, from: range.from, to: range.to })
        }
    }
    assert.deepEqual(images, [{ url, from, to }], String(syntaxTree(state)))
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
