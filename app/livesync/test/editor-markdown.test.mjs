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
            export { insertListNewline, wysiwyg } from '@type32/codemirror-rich-obsidian-editor'
        `,
    },
    bundle: true,
    write: false,
    format: 'esm',
    plugins: [editorMarkdown()],
})
const { EditorState, syntaxTree, insertListNewline, wysiwyg } =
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

function listEnter(state) {
    const view = { state, dispatch: transaction => { view.state = transaction.state } }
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
