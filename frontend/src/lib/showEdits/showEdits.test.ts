import { describe, expect, it } from 'vitest'
import type { CueStack, CueStackCueEntry, CueStackInput } from '@/api/cueStacksApi'
import cases from '../../../../src/test/resources/cueStack/edits.fixture.json'
import { cueRow, markerRow, stackRow } from '@/test/cueEntries'
import { drawnId, showLedger } from './ledger'
import { applyShowEdit, newShowEditIds, numberOutOfOrder, type ShowEdit } from './showEdits'

/**
 * The window's side of the shared stack cases: the desk runs the same edits through its routes in
 * `CueStackEditSharedCasesTest.kt`.
 */
interface CaseEdit {
  op: string
  cue?: string
  cues?: string[]
  entry?: string
  entries?: string[]
  label?: string
  number?: string | null
  placement?: 'ASK' | 'HERE' | 'BY_NUMBER'
  start?: number
  step?: number
  to?: string
}
interface Case {
  name: string
  stacks: Record<string, string[]>
  edit: CaseEdit
  asks?: { previous: string | null; next: string | null }
  leaves: Record<string, string[]>
}

let made = 0
function rowOf(spelled: string, sortOrder: number): CueStackCueEntry {
  const id = ++made
  if (spelled.startsWith('-- ')) return markerRow(1000 + id, spelled.slice(3), { sortOrder })
  const [, name, number] = /^(.*?)(?: (\d[\d.]*))?$/.exec(spelled)!
  return cueRow(id, { entryId: 1000 + id, name, sortOrder, cueNumber: number ?? null, cueNumberAuto: false })
}

function stacksOf(spelled: Record<string, string[]>): CueStack[] {
  const stacks = Object.entries(spelled).map(([name, rows], i) => stackRow({ id: i + 1, name, sortOrder: i, cues: rows.map(rowOf) }))
  // Put in the order they are in, which gives the auto numbers.
  return stacks.reduce<readonly CueStack[]>(
    (all, s) => applyShowEdit(all, { op: 'orderEntries', stackId: s.id, entryIds: s.cues.map((e) => e.entryId) }, newShowEditIds()),
    stacks,
  ) as CueStack[]
}

function spell(stacks: readonly CueStack[]): Record<string, string[]> {
  return Object.fromEntries(
    stacks.map((s) => [
      s.name,
      s.cues.map((e, i) => {
        expect(e.sortOrder).toBe(i)
        if (e.cueType === 'MARKER') return `-- ${e.name}`
        return e.cueNumber == null ? e.name : e.cueNumberAuto ? `${e.name} (${e.cueNumber})` : `${e.name} ${e.cueNumber}`
      }),
    ]),
  )
}

function editOf(stacks: readonly CueStack[], edit: CaseEdit): ShowEdit {
  const at = (name: string) => {
    const stack = stacks.find((s) => s.cues.some((e) => e.name === name))!
    const row = stack.cues.find((e) => e.name === name)!
    return { stackId: stack.id, entryId: row.entryId, cueId: row.id! }
  }
  const stackId = stacks[0].id
  const to = () => stacks.find((s) => s.name === edit.to)!.id
  const entryIds = () => edit.entries!.map((name) => at(name).entryId)
  switch (edit.op) {
    case 'number':
      return { op: 'entry', ...at(edit.cue!), patch: { cueNumber: edit.number, placement: edit.placement } }
    case 'order':
      return { op: 'orderEntries', stackId, entryIds: entryIds() }
    case 'sort':
      return { op: 'sortEntries', stackId }
    case 'renumber':
      return { op: 'renumber', stackId, entryIds: entryIds(), start: edit.start!, step: edit.step! }
    case 'remove':
      return { op: 'removeEntry', ...at(edit.entry!) }
    case 'delete':
      return { op: 'deleteCues', cueIds: edit.cues!.map((name) => at(name).cueId) }
    case 'addMarker':
      return { op: 'addMarker', stackId, label: edit.label! }
    case 'renameMarker':
      return { op: 'renameMarker', stackId, entryId: at(edit.entry!).entryId, label: edit.label! }
    case 'removeMarker':
      return { op: 'removeMarker', stackId, entryId: at(edit.entry!).entryId }
    case 'duplicate':
      return { op: 'duplicateCue', ...at(edit.cue!) }
    case 'add':
      return { op: 'addCue', stackId: to(), cueId: at(edit.cue!).cueId }
    case 'move':
      return { op: 'moveEntry', ...at(edit.entry!), toStackId: to() }
    default:
      throw new Error(`No ${edit.op}`)
  }
}

describe('the shared stack cases', () => {
  it.each((cases.cases as Case[]).map((c) => [c.name, c] as const))('%s', (_name, { stacks: from, edit: spelled, asks, leaves }) => {
    const stacks = stacksOf(from)
    const edit = editOf(stacks, spelled)
    if (edit.op === 'entry' && edit.patch.placement === 'ASK') {
      expect(numberOutOfOrder(stacks.find((s) => s.id === edit.stackId)!, edit.entryId, edit.patch.cueNumber!)).toEqual(asks ?? null)
    }
    expect(spell(asks == null ? applyShowEdit(stacks, edit, newShowEditIds()) : stacks)).toEqual(leaves)
  })

  it.each(cases.settings.map((c) => [c.name, c] as const))('settings: %s', (_name, { saves, leaves }) => {
    const [first, ...rest] = saves as CueStackInput[]
    const ids = newShowEditIds()
    const stacks = rest.reduce<readonly CueStack[]>(
      (all, input) => applyShowEdit(all, { op: 'saveStack', stackId: ids.stack, input }, ids),
      applyShowEdit([], { op: 'createStack', input: first }, ids),
    )
    expect(stacks).toHaveLength(1)
    expect(stacks[0]).toMatchObject(leaves)
  })
})

describe('applyShowEdit', () => {
  it('leaves what an edit does not touch the same object, so nothing draws it again', () => {
    const stacks = stacksOf({ 'Act 1': ['A', 'B'], 'Act 2': ['C'] })
    const next = applyShowEdit(stacks, { op: 'cue', stackId: 1, cueId: stacks[0].cues[0].id!, patch: { name: 'Storm' } }, newShowEditIds())
    expect(next[0].cues.map((c) => c.name)).toEqual(['Storm', 'B'])
    expect(next[0].cues[1]).toBe(stacks[0].cues[1])
    expect(next[1]).toBe(stacks[1])
  })

  it('writes a cue in every stack it is in', () => {
    const [act1, act2] = stacksOf({ 'Act 1': ['A'], 'Act 2': ['B'] })
    const cueId = act1.cues[0].id!
    const shared = applyShowEdit([act1, act2], { op: 'addCue', stackId: act2.id, cueId }, newShowEditIds())
    const next = applyShowEdit(shared, { op: 'cue', stackId: act1.id, cueId, patch: { fadeDurationMs: 500 } }, newShowEditIds())
    expect(next.flatMap((s) => s.cues.filter((c) => c.id === cueId).map((c) => c.fadeDurationMs))).toEqual([500, 500])
  })

  it('leaves a cue in no stack for the desk to say', () => {
    const stacks = stacksOf({ 'Act 1': ['A'] })
    expect(applyShowEdit(stacks, { op: 'addCue', stackId: 1, cueId: 9999 }, newShowEditIds())).toBe(stacks)
  })

  it('orders the stacks, and puts a new one last', () => {
    const stacks = stacksOf({ 'Act 1': [], 'Act 2': [] })
    const ordered = applyShowEdit(stacks, { op: 'orderStacks', stackIds: [2, 1] }, newShowEditIds())
    expect(ordered.map((s) => s.name)).toEqual(['Act 2', 'Act 1'])
    const added = applyShowEdit(ordered, { op: 'createStack', input: { name: 'An Encore', loop: false } }, newShowEditIds())
    expect(added.map((s) => s.name)).toEqual(['Act 2', 'Act 1', 'An Encore'])
  })
})

it('gives no row the first id of a thing of another kind the desk numbered the same', () => {
  const ledger = showLedger(1)
  const pending = ledger.add({ op: 'duplicateCue', stackId: 1, entryId: 1, cueId: 1 })
  ledger.learn(pending, { cue: 50, entry: 90 })
  expect(drawnId('entry', 90)).toBe(pending.ids.entry)
  expect(drawnId('cue', 50)).toBe(pending.ids.cue)
  expect([drawnId('entry', 50), drawnId('stack', 50), drawnId('stack', 90)]).toEqual([50, 50, 90])
})
