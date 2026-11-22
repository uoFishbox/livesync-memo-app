import { Transaction } from '@codemirror/state'
import DiffMatchPatch from 'diff-match-patch'

const diff = new DiffMatchPatch()
// Bound the diff work on the WebView thread. Unmatched text becomes a single replacement.
diff.Diff_Timeout = 0.025

export function normalizeEditorBody(body) {
    return body.replace(/\r\n?/g, '\n')
}

export function resolveEditorSync(current, baseline, body, savedBody) {
    const local = normalizeEditorBody(current)
    const previous = normalizeEditorBody(baseline)
    const incoming = normalizeEditorBody(body)
    const saved = savedBody == null ? null : normalizeEditorBody(savedBody)

    // Local input can arrive before Android receives its change event.
    if (local !== previous && local !== incoming && local !== saved) return null

    // Room can still expose the previous body immediately after the save completes.
    const usedSavedBody = local === saved && incoming === previous && incoming !== local
    return { body: usedSavedBody ? current : body, usedSavedBody }
}

export function syncEditorBody(state, body) {
    const changes = []
    let offset = 0
    const parts = diff.diff_main(state.doc.toString(), state.toText(body).toString())
    for (const [operation, text] of parts) {
        if (operation === DiffMatchPatch.DIFF_EQUAL) {
            offset += text.length
            continue
        }
        let change = changes[changes.length - 1]
        if (change?.to !== offset) {
            change = { from: offset, to: offset, insert: '' }
            changes.push(change)
        }
        if (operation === DiffMatchPatch.DIFF_DELETE) {
            offset += text.length
            change.to = offset
        } else {
            change.insert += text
        }
    }
    return state.update({
        changes,
        // Input-specific filters must not rewrite the synchronized Markdown.
        filter: false,
        annotations: [Transaction.remote.of(true), Transaction.addToHistory.of(false)],
    })
}
