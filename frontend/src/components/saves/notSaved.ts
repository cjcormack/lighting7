import { toast } from 'sonner'

/**
 * The one toast that names each change the desk refused (`docs/ui-saving.md`), whichever view made it.
 * Several can be refused at once, and only a few toasts are ever on screen, so while it is up another
 * refusal joins its list rather than taking its place.
 */
let shown: { id: string; lines: Map<string, number> } | null = null
let lastId = 0

const READ_MS = 4_000
const READ_MORE_MS = 2_000
const READ_AT_MOST_MS = 20_000

/** Says that [change] was not saved, named as it was made, and [why], a sentence each. */
export function sayNotSaved(change: string, ...why: string[]): void {
  const list = (shown ??= { id: `not-saved-${++lastId}`, lines: new Map() })
  const line = [change, ...why].map(sentence).join(' ')
  list.lines.set(line, (list.lines.get(line) ?? 0) + 1)
  const count = [...list.lines.values()].reduce((sum, n) => sum + n, 0)
  const over = () => {
    if (shown === list) shown = null
  }
  toast.error(count === 1 ? `Not saved: ${line}` : `${count} changes not saved`, {
    id: list.id,
    description: count === 1 ? undefined : [...list.lines].map(([text, n]) => (n === 1 ? text : `${text} (${n} times)`)).join('\n'),
    descriptionClassName: 'max-h-[50vh] overflow-y-auto whitespace-pre-line',
    duration: Math.min(READ_MS + READ_MORE_MS * (list.lines.size - 1), READ_AT_MOST_MS),
    onAutoClose: over,
    onDismiss: over,
  })
}

/**
 * Says that [change], which the desk may have already, was not sent again, since that could make it
 * twice; [taken] later changes built on it went with it.
 */
export function sayNotSentAgain(change: string, taken: number): void {
  const why = ['The desk may have it already, so look before you make it again', ...wentWith(taken)]
  toast.error(`Not sent again: ${[change, ...why].map(sentence).join(' ')}`, { id: 'not-sent-again', duration: READ_MS + READ_MORE_MS })
}

/** What a toast says of [taken] later changes that went with the one it names. */
export function wentWith(taken: number): string[] {
  return taken === 0 ? [] : [`${taken} later change${taken === 1 ? '' : 's'} went with it`]
}

/** What something made or moved here says to being armed or opened before the desk has it so. */
export const sayNotSavedYet = (): void => void toast('Not saved yet', { id: 'not-saved-yet' })

/** For tests, whose mocked toasts never close. */
export function resetNotSaved(): void {
  shown = null
}

function sentence(text: string): string {
  return /[.!?…]$/.test(text) ? text : `${text}.`
}
