import { syntaxTree } from '@codemirror/language'
import { Prec } from '@codemirror/state'
import { keymap } from '@codemirror/view'

const taskMarker = '- [ ] '
const listMarker = '- '

export function deleteListMarker(view) {
    const { state } = view
    const { main, ranges } = state.selection
    if (state.readOnly || !main.empty || ranges.length > 1) return false

    const to = main.head
    const line = state.doc.lineAt(to)
    const before = state.sliceDoc(line.from, to)
    const marker = [taskMarker, listMarker].find(marker => before.endsWith(marker))
    if (!marker) return false

    const from = to - marker.length
    const mark = syntaxTree(state).resolve(from, 1)
    if (mark.name !== 'ListMark' || mark.from !== from) return false

    view.dispatch(state.update({
        changes: { from, to },
        scrollIntoView: true,
        userEvent: 'delete.backward',
    }))
    return true
}

export const listEditing = Prec.high(keymap.of([{ key: 'Backspace', run: deleteListMarker }]))

const literalBlocks = new Set(['FencedCode', 'CodeBlock', 'YAMLFrontMatter', 'TexBlock', 'HTMLBlock', 'CommentBlock'])

export function toggleListItem(state, task) {
    if (state.readOnly) return null

    const line = state.doc.lineAt(state.selection.main.head)
    const prefix = line.text.match(/^(?: {0,3}> ?)*[ \t]*/)[0]
    const from = line.from + prefix.length
    const tree = syntaxTree(state)
    const mark = tree.resolve(from, 1)
    for (let node = mark; node; node = node.parent) {
        if (literalBlocks.has(node.name)) return null
    }

    let to = from
    let insert = task ? taskMarker : listMarker
    if (mark.name === 'ListMark' && mark.from === from) {
        const spacing = state.sliceDoc(mark.to, line.to).match(/^[ \t]*/)[0]
        const checkbox = state.sliceDoc(mark.to + spacing.length, line.to).match(/^\[.\](?:[ \t]+|$)/u)
        to = mark.to + spacing.length + (checkbox?.[0].length ?? 0)
        if (task === Boolean(checkbox)) insert = ''
    }

    const changes = state.changes({ from, to, insert })
    return {
        changes,
        selection: state.selection.map(changes, 1),
        scrollIntoView: true,
        userEvent: 'input',
    }
}
