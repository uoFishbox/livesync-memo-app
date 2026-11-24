import assert from 'node:assert/strict'
import test from 'node:test'
import { CompletionContext, insertCompletionText } from '@codemirror/autocomplete'
import { EditorState } from '@codemirror/state'
import { completeTime } from '../editor-time.mjs'

function context(doc, pos = doc.length) {
    const state = EditorState.create({ doc, selection: { anchor: pos } })
    return new CompletionContext(state, pos, false)
}

function labels(result) {
    return result.options.map(option => option.label)
}

test('time completion opens at @ and narrows as digits are typed', () => {
    const initial = completeTime(context('@'))
    assert.equal(initial.options.length, 24)
    assert.equal(initial.options[0].label, '00:00')
    assert.deepEqual(labels(completeTime(context('@9'))), ['09:00'])

    const hour = initial.update(initial, 0, 3, context('@13'))
    assert.deepEqual(labels(hour), ['13:00', '13:15', '13:30', '13:45'])
    const partial = hour.update(hour, 0, 4, context('@133'))
    assert.ok(labels(partial).includes('13:34'))
    assert.deepEqual(labels(partial.update(partial, 0, 5, context('@1334'))), ['13:34'])
})

test('time completion narrows as full-width and half-width digits are mixed', () => {
    let result = completeTime(context('@'))
    for (const [query, halfWidth] of [['@１', '@1'], ['@１３', '@13'], ['@１３3', '@133'], ['@１３3４', '@1334']]) {
        result = result.update(result, 0, query.length, context(query))
        assert.deepEqual(labels(result), labels(completeTime(context(halfWidth))), query)
    }
    assert.deepEqual(labels(completeTime(context('@１３３４'))), ['13:34'])
})

test('applying a completion replaces the trigger and moves the caret after the space', () => {
    for (const [query, label] of [['@13', '13:15'], ['@1334', '13:34'], ['@１３', '13:15'], ['@１3３４', '13:34']]) {
        const prefix = '- [ ] 開始 '
        const suffix = '予定\n別の行'
        const { state, pos } = context(prefix + query + suffix, prefix.length + query.length)
        const result = completeTime(new CompletionContext(state, pos, false))
        const option = result.options.find(option => option.label === label)
        const after = state.update(insertCompletionText(state, option.apply, result.from, result.to)).state
        assert.equal(after.doc.toString(), prefix + label + ' ' + suffix)
        assert.equal(after.selection.main.head, prefix.length + label.length + 1)
    }
})

test('invalid times and unrelated text do not offer completions', () => {
    for (const doc of ['13', '@24', '@1360', '@9999', '@13345', '@13:34', '@13x', '@ 13']) {
        assert.equal(completeTime(context(doc)), null, doc)
    }
    assert.equal(completeTime(context('@1334', 3)), null)
    assert.equal(completeTime(context('@13３４', 3)), null)
    assert.equal(completeTime(context('@１３３４５')), null)
    assert.deepEqual(labels(completeTime(context('@0000'))), ['00:00'])
    assert.deepEqual(labels(completeTime(context('@2359'))), ['23:59'])
})
