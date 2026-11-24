import { redo, redoDepth, undo, undoDepth } from '@codemirror/commands'
import { indentUnit } from '@codemirror/language'
import { Compartment, EditorState, StateEffect, StateField, Transaction } from '@codemirror/state'
import { Decoration, EditorView, placeholder } from '@codemirror/view'
import { minimalSetup } from 'codemirror'
import { indentListItem, outdentListItem, wysiwyg } from '@type32/codemirror-rich-obsidian-editor'
import { listEditing, toggleListItem } from './editor-list.mjs'
import { normalizeEditorBody, resolveEditorSync, syncEditorBody } from './editor-sync.mjs'
import { timeCompletion } from './editor-time.mjs'
import 'katex/dist/katex.min.css'
import '@type32/codemirror-rich-obsidian-editor/editor.css'

const tabSize = 4
const taskHighlightDurationMs = 1000
const editing = new Compartment()
const revealTaskLine = StateEffect.define()
const taskLineDecoration = Decoration.line({ class: 'cm-task-jump' })
const taskHighlight = StateField.define({
    create: () => Decoration.none,
    update(highlight, transaction) {
        for (const effect of transaction.effects) {
            if (effect.is(revealTaskLine)) {
                return effect.value == null ? Decoration.none : Decoration.set([taskLineDecoration.range(effect.value)])
            }
        }
        return transaction.docChanged ? Decoration.none : highlight
    },
    provide: field => EditorView.decorations.from(field),
})

let view
let extensions
let baseline
let lineEnding
let displayedId
let displayedSession
let paused = false
let taskHighlightTimeout

function bodyOf(state) {
    return state.doc.toString().replaceAll('\n', lineEnding)
}

function createExtensions(dark, hint) {
    document.documentElement.classList.toggle('dark', dark)
    return [
        minimalSetup,
        editing.of([]),
        wysiwyg(),
        listEditing,
        timeCompletion,
        taskHighlight,
        EditorState.tabSize.of(tabSize),
        indentUnit.of(' '.repeat(tabSize)),
        EditorView.lineWrapping,
        hint ? placeholder(hint) : [],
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
            '.cm-line.cm-task-jump': {
                backgroundColor: dark ? 'rgba(255, 210, 95, 0.24)' : 'rgba(255, 193, 7, 0.30)',
            },
        }, { dark }),
        EditorView.updateListener.of(update => {
            const canUndo = undoDepth(update.state) > 0
            const canRedo = redoDepth(update.state) > 0
            if (canUndo !== (undoDepth(update.startState) > 0) ||
                canRedo !== (redoDepth(update.startState) > 0)) {
                NativeNoteEditor.onHistoryChanged(displayedSession, canUndo, canRedo)
            }
            if (update.transactions.some(tr => tr.docChanged && !tr.annotation(Transaction.remote))) {
                NativeNoteEditor.onEdit(displayedId, bodyOf(update.state))
            }
        }),
    ]
}

function openDocument(body, dark, hint) {
    extensions ??= createExtensions(dark, hint)
    lineEnding = body.includes('\r\n') ? '\r\n' : '\n'
    const initial = EditorState.create({ doc: body, extensions })
    const state = initial.update({ selection: { anchor: initial.doc.length } }).state
    const hadFocus = view?.hasFocus
    // setState leaves Android's EditContext on the previous document and selection.
    clearTimeout(taskHighlightTimeout)
    view?.destroy()
    paused = false
    view = new EditorView({ parent: document.querySelector('#editor'), state })
    if (hadFocus) view.focus()
    view.dispatch({ scrollIntoView: true })
}

window.NoteEditor = {
    capture(session, token) {
        if (displayedSession !== session) {
            NativeNoteEditor.onCapture(token, 0, '', false)
            return
        }
        paused = true
        const editor = view
        editor.contentDOM.blur()
        editor.requestMeasure({
            // CodeMirror flushes pending Android input before measuring.
            read: () => queueMicrotask(() => {
                if (!paused || view !== editor || displayedSession !== session) return
                editor.dispatch({
                    effects: editing.reconfigure([EditorView.editable.of(false), EditorState.readOnly.of(true)]),
                })
                const body = bodyOf(editor.state)
                const changed = normalizeEditorBody(body) !== normalizeEditorBody(baseline)
                NativeNoteEditor.onCapture(token, displayedId, body, changed)
            }),
        })
    },
    resume(session) {
        if (displayedSession !== session || !paused) return
        paused = false
        view.dispatch({ effects: editing.reconfigure([]) })
    },
    focus(session) {
        if (displayedSession !== session || paused) return false
        view.focus()
        return view.hasFocus
    },
    blur() {
        view?.contentDOM.blur()
    },
    revealTask(session, number, text) {
        if (displayedSession !== session) return
        clearTimeout(taskHighlightTimeout)
        const editor = view
        const doc = editor.state.doc
        const line = number > 0 && number <= doc.lines ? doc.line(number) : null
        if (line?.text !== text) {
            editor.dispatch({ effects: revealTaskLine.of(null) })
            return
        }
        editor.dispatch({
            effects: [revealTaskLine.of(line.from), EditorView.scrollIntoView(line.from, { y: 'center' })],
        })
        taskHighlightTimeout = setTimeout(() => {
            editor.dispatch({ effects: revealTaskLine.of(null) })
        }, taskHighlightDurationMs)
    },
    toggleItem(session, task) {
        if (displayedSession !== session || paused) return
        const transaction = toggleListItem(view.state, task)
        if (transaction) view.dispatch(transaction)
        view.focus()
    },
    changeIndent(session, increase) {
        if (displayedSession !== session || paused) return
        const command = increase ? indentListItem : outdentListItem
        command(view)
        view.focus()
    },
    changeHistory(session, reapply) {
        if (displayedSession !== session || paused) return
        const command = reapply ? redo : undo
        command(view)
    },
    insertTimeTrigger(session) {
        if (displayedSession !== session || paused || view.state.readOnly) return
        view.focus()
        view.dispatch({
            ...view.state.replaceSelection('@'),
            userEvent: 'input.type',
            scrollIntoView: true,
        })
    },
    insertText(session, text) {
        if (displayedSession !== session || paused || view.state.readOnly) return false
        view.dispatch({
            ...view.state.replaceSelection(text),
            userEvent: 'input.paste',
            scrollIntoView: true,
        })
        return true
    },
    sync(id, session, storedBody, editedBody, savedBody, dark, hint) {
        let body = editedBody ?? storedBody
        let usedSavedBody = false
        if (displayedSession !== session) {
            openDocument(body, dark, hint)
            baseline = storedBody
        } else {
            const current = bodyOf(view.state)
            const decision = resolveEditorSync(current, baseline, body, savedBody)
            if (decision === null) {
                NativeNoteEditor.onSync(id, false, false)
                return
            }
            body = decision.body
            usedSavedBody = decision.usedSavedBody
            if (current !== body) {
                const transaction = syncEditorBody(view.state, body)
                lineEnding = body.includes('\r\n') ? '\r\n' : '\n'
                if (transaction.docChanged) view.dispatch(transaction)
            }
            baseline = body
        }
        displayedId = id
        displayedSession = session
        NativeNoteEditor.onSync(id, true, usedSavedBody)
    },
}

NativeNoteEditor.onReady()
