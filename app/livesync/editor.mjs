import { EditorView, minimalSetup } from 'codemirror'
import { wysiwyg } from '@type32/codemirror-rich-obsidian-editor'
import 'katex/dist/katex.min.css'
import '@type32/codemirror-rich-obsidian-editor/editor.css'

let view
let baseline
let lineEnding

function bodyOf(state) {
    return state.doc.toString().replaceAll('\n', lineEnding)
}

function show(body, dark) {
    const focused = view?.hasFocus
    view?.destroy()
    document.documentElement.classList.toggle('dark', dark)
    lineEnding = body.includes('\r\n') ? '\r\n' : '\n'
    view = new EditorView({
        parent: document.querySelector('#editor'),
        doc: body,
        extensions: [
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
                if (update.docChanged) NativeNoteEditor.onEdit(bodyOf(update.state))
            }),
        ],
    })
    if (focused) view.focus()
}

window.NoteEditor = {
    sync(id, body, storedBody, savedBody, dark) {
        if (!view) {
            show(body, dark)
            baseline = storedBody
        } else {
            const current = bodyOf(view.state)
            if (current !== baseline && current !== body && current !== savedBody) {
                // Keep local input that arrived before Android received its change event.
                NativeNoteEditor.onSync(id, false)
                return
            }
            // Room may still expose the previous body immediately after the save completes.
            if (current === savedBody && body === baseline) body = current
            if (current !== body) show(body, dark)
            baseline = body
        }
        NativeNoteEditor.onSync(id, true)
    },
}
