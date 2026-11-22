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

export function listItemTransaction(state, task) {
    const line = state.doc.lineAt(state.selection.main.head)
    const indent = line.text.match(/^[ \t]*/)[0]
    const marker = task ? taskMarker : listMarker
    const insert = line.text === indent ? marker : '\n' + indent + marker

    return {
        changes: { from: line.to, insert },
        selection: { anchor: line.to + insert.length },
        scrollIntoView: true,
        userEvent: 'input',
    }
}
