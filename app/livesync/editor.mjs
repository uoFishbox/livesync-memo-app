import { EditorState } from '@codemirror/state'
import { EditorView, minimalSetup } from 'codemirror'
import { wysiwyg } from '@type32/codemirror-rich-obsidian-editor'
import 'katex/dist/katex.min.css'
import '@type32/codemirror-rich-obsidian-editor/editor.css'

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
        EditorView.lineWrapping,
        EditorView.contentAttributes.of({ 'aria-label': 'Markdown', spellcheck: 'false' }),
        EditorView.theme({
            '&': {
                height: '100%',
                colorScheme: dark ? 'dark' : 'light',
                backgroundColor: dark ? '#1b1b1f' : '#fffbff',
                color: dark ? '#e4e1e9' : '#1c1b1f',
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

function show(body, dark) {
    extensions ??= createExtensions(dark)
    lineEnding = body.includes('\r\n') ? '\r\n' : '\n'
    const state = EditorState.create({ doc: body, extensions })
    if (view) {
        view.setState(state)
        view.scrollDOM.scrollTop = 0
        view.scrollDOM.scrollLeft = 0
    } else {
        view = new EditorView({ parent: document.querySelector('#editor'), state })
    }
}

window.NoteEditor = {
    sync(id, session, storedBody, editedBody, savedBody, dark) {
        let body = editedBody ?? storedBody
        let usedSavedBody = false
        if (displayedSession !== session) {
            show(body, dark)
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
