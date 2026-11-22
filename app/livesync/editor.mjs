import { indentUnit } from '@codemirror/language'
import { EditorState } from '@codemirror/state'
import { EditorView, minimalSetup } from 'codemirror'
import { indentListItem, outdentListItem, wysiwyg } from '@type32/codemirror-rich-obsidian-editor'
import { listEditing, toggleListItem } from './editor-list.mjs'
import 'katex/dist/katex.min.css'
import '@type32/codemirror-rich-obsidian-editor/editor.css'

const tabSize = 4

let view
let extensions
let baseline
let lineEnding
let displayedId
let displayedSession

function bodyOf(state) {
    return state.doc.toString().replaceAll('\n', lineEnding)
}

function createExtensions(dark) {
    document.documentElement.classList.toggle('dark', dark)
    return [
        minimalSetup,
        wysiwyg(),
        listEditing,
        EditorState.tabSize.of(tabSize),
        indentUnit.of(' '.repeat(tabSize)),
        EditorView.lineWrapping,
        EditorView.contentAttributes.of({ 'aria-label': 'Markdown', spellcheck: 'false' }),
        EditorView.theme({
            '&': {
                height: '100%',
                colorScheme: dark ? 'dark' : 'light',
                backgroundColor: 'var(--editor-background)',
                color: 'var(--editor-foreground)',
                fontSize: '16px',
            },
            '&.cm-focused': { outline: 'none' },
            '.cm-scroller': { overflow: 'auto', lineHeight: '1.55' },
            '.cm-content': { padding: '12px' },
        }, { dark }),
        EditorView.updateListener.of(update => {
            if (update.docChanged) NativeNoteEditor.onEdit(displayedId, bodyOf(update.state))
        }),
    ]
}

function show(body, dark, opening = false) {
    extensions ??= createExtensions(dark)
    lineEnding = body.includes('\r\n') ? '\r\n' : '\n'
    let state = EditorState.create({ doc: body, extensions })
    if (opening) {
        state = state.update({ selection: { anchor: state.doc.length } }).state
    }
    const hadFocus = view?.hasFocus
    // setState leaves Android's EditContext on the previous document and selection.
    view?.destroy()
    view = new EditorView({ parent: document.querySelector('#editor'), state })
    if (hadFocus) view.focus()
    if (opening) {
        view.dispatch({ scrollIntoView: true })
    }
}

window.NoteEditor = {
    focus(session) {
        if (displayedSession !== session) return false
        view.focus()
        return view.hasFocus
    },
    toggleItem(session, task) {
        if (displayedSession !== session) return
        const transaction = toggleListItem(view.state, task)
        if (transaction) view.dispatch(transaction)
        view.focus()
    },
    changeIndent(session, increase) {
        if (displayedSession !== session) return
        const command = increase ? indentListItem : outdentListItem
        command(view)
        view.focus()
    },
    sync(id, session, storedBody, editedBody, savedBody, dark) {
        let body = editedBody ?? storedBody
        let usedSavedBody = false
        if (displayedSession !== session) {
            show(body, dark, true)
            baseline = storedBody
        } else {
            const current = bodyOf(view.state)
            if (current !== baseline && current !== body && current !== savedBody) {
                // Keep local input that arrived before Android received its change event.
                NativeNoteEditor.onSync(id, false, false)
                return
            }
            // Room may still expose the previous body immediately after the save completes.
            if (current === savedBody && body === baseline && body !== current) {
                body = current
                usedSavedBody = true
            }
            if (current !== body) show(body, dark)
            baseline = body
        }
        displayedId = id
        displayedSession = session
        NativeNoteEditor.onSync(id, true, usedSavedBody)
    },
}

NativeNoteEditor.onReady()
