import { autocompletion } from '@codemirror/autocomplete'

const hours = Array.from({ length: 24 }, (_, hour) => String(hour).padStart(2, '0'))
const quarterHours = ['00', '15', '30', '45']
const minutes = Array.from({ length: 60 }, (_, minute) => String(minute).padStart(2, '0'))

function timeLabels(digits) {
    if (digits.length < 2) {
        return hours
            .filter(hour => hour.startsWith(digits) || hour === `0${digits}`)
            .map(hour => `${hour}:00`)
    }

    const hour = digits.slice(0, 2)
    if (!hours.includes(hour)) return []

    const matchingMinutes = digits.length === 2
        ? quarterHours
        : minutes.filter(minute => minute.startsWith(digits.slice(2)))
    return matchingMinutes.map(minute => `${hour}:${minute}`)
}

export function completeTime(context) {
    const { state } = context
    if (state.readOnly || !state.selection.main.empty || state.selection.ranges.length !== 1) return null

    const match = context.matchBefore(/@[0-9０-９]{0,4}/)
    if (!match) return null
    if (match.to < state.doc.length && /[a-z0-9０-９_:]/i.test(state.sliceDoc(match.to, match.to + 1))) return null

    const digits = match.text.slice(1).normalize('NFKC')
    const options = timeLabels(digits).map(label => ({ label, apply: `${label} ` }))
    if (options.length === 0) return null

    return {
        from: match.from,
        to: match.to,
        options,
        filter: false,
        update: (_result, _from, _to, updatedContext) => completeTime(updatedContext),
    }
}

export const timeCompletion = autocompletion({
    override: [completeTime],
    icons: false,
    tooltipClass: () => 'cm-time-completion',
})
