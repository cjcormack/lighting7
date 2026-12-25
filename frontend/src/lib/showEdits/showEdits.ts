import type { CueEntryPatch, CueStack, CueStackCueEntry, CueStackCueRow, CueStackInput } from '@/api/cueStacksApi'
import { isCueRow } from '@/api/cueStacksApi'
import type { CuePatchInput } from '@/api/cuesApi'
import { autoCueNumbers, numericCueOrder, outOfOrderAt, positionForNumber, type OutOfOrderNeighbours } from '@/lib/cueNumbering'
import { cueLabel } from '@/lib/cueUtils'
import { NEW_STACK_MOVE_IN_DARK } from '@/lib/moveInDark'

/** The cue fields the stack list's rows show. */
export type CueRowPatch = Pick<CuePatchInput, 'name' | 'fadeDurationMs' | 'fadeCurve' | 'notes'>

/**
 * One edit of the show's stacks, their entries or the cues in them, as the cue table, the cards and the
 * show's list make it. An id may be one [ShowEditIds] gave, until the desk has given its own.
 */
export type ShowEdit =
  | { op: 'cue'; stackId: number; cueId: number; patch: CueRowPatch }
  | { op: 'entry'; stackId: number; entryId: number; cueId: number; patch: CueEntryPatch }
  | { op: 'orderEntries'; stackId: number; entryIds: number[] }
  | { op: 'sortEntries'; stackId: number }
  | { op: 'renumber'; stackId: number; entryIds: number[]; start: number; step: number }
  | { op: 'addMarker'; stackId: number; label: string }
  | { op: 'renameMarker'; stackId: number; entryId: number; label: string }
  | { op: 'removeMarker'; stackId: number; entryId: number }
  | { op: 'addCue'; stackId: number; cueId: number }
  | { op: 'duplicateCue'; stackId: number | null; entryId: number | null; cueId: number }
  | { op: 'moveEntry'; stackId: number; entryId: number; cueId: number; toStackId: number }
  | { op: 'removeEntry'; stackId: number; entryId: number; cueId: number }
  | { op: 'deleteCues'; cueIds: number[] }
  | { op: 'createStack'; input: CueStackInput }
  | { op: 'saveStack'; stackId: number; input: CueStackInput; force?: boolean }
  | { op: 'orderStacks'; stackIds: number[] }
  | { op: 'deleteStack'; stackId: number; deleteLooseCues?: boolean }

/** The ids of what an edit makes, the same ones however often it is worked out. */
export interface ShowEditIds {
  stack: number
  entry: number
  cue: number
}

/** Below every row id the desk gives. */
let lastId = -1

export function newShowEditIds(): ShowEditIds {
  return { stack: --lastId, entry: --lastId, cue: --lastId }
}

/** Whether [id] is of something this window has made and the desk has not saved yet. */
export const isUnsavedId = (id: number | null | undefined): boolean => id != null && id < -1

/** [stacks] with [edit] made, by the desk's own rules; what an edit leaves alone is the same object. */
export function applyShowEdit(stacks: readonly CueStack[], edit: ShowEdit, ids: ShowEditIds): readonly CueStack[] {
  switch (edit.op) {
    case 'cue':
      return mapRows(stacks, (row) => (row.id === edit.cueId ? { ...row, ...edit.patch } : row))
    case 'entry':
      return withEntries(stacks, edit.stackId, (entries) => patchedEntry(entries, edit.entryId, edit.patch))
    case 'orderEntries':
      return withEntries(stacks, edit.stackId, (entries) => numbered(inOrder(entries, edit.entryIds, (e) => e.entryId)))
    case 'sortEntries':
      return withEntries(stacks, edit.stackId, (entries) => {
        const sorted = numericCueOrder(entries.filter(isCueRow), (row) => row.cueNumber).values()
        return numbered(entries.map((e) => (isCueRow(e) ? sorted.next().value! : e)))
      })
    case 'renumber':
      return withEntries(stacks, edit.stackId, (entries) => {
        const named = new Set(edit.entryIds)
        let next = edit.start
        return numbered(
          entries.map((e) => {
            if (!isCueRow(e) || !named.has(e.entryId)) return e
            const cueNumber = String(next)
            next += edit.step
            return { ...e, cueNumber, cueNumberAuto: false }
          }),
        )
      })
    case 'addMarker':
      return withEntries(stacks, edit.stackId, (entries) => placed([...entries, markerRow(ids.entry, edit.label)]))
    case 'renameMarker':
      return withEntries(stacks, edit.stackId, (entries) => entries.map((e) => (e.entryId === edit.entryId ? { ...e, name: markerLabel(edit.label) } : e)))
    case 'removeMarker':
    case 'removeEntry':
      return withEntries(stacks, edit.stackId, (entries) => numbered(entries.filter((e) => e.entryId !== edit.entryId)))
    case 'addCue': {
      // A cue in no stack is in none of the lists, so its row is the desk's to say.
      const cue = rowOfCue(stacks, edit.cueId)
      if (cue == null) return stacks
      return withEntries(stacks, edit.stackId, (entries) => numbered([...entries, newRow(cue, { entryId: ids.entry })]))
    }
    case 'duplicateCue': {
      const cue = rowOfCue(stacks, edit.cueId, edit.entryId)
      if (cue == null || edit.stackId == null) return stacks
      const { autoAdvance, autoAdvanceDelayMs } = cue
      const copy = { id: ids.cue, entryId: ids.entry, cueUuid: undefined, name: copyName(cue.name), autoAdvance, autoAdvanceDelayMs }
      return withEntries(stacks, edit.stackId, (entries) => numbered([...entries, newRow(cue, copy)]))
    }
    case 'moveEntry': {
      const moving = stacks.find((s) => s.id === edit.stackId)?.cues.find((e) => e.entryId === edit.entryId)
      if (moving == null || !stacks.some((s) => s.id === edit.toStackId)) return stacks
      const left = withEntries(stacks, edit.stackId, (entries) => numbered(entries.filter((e) => e !== moving)))
      return withEntries(left, edit.toStackId, (entries) => numbered([...entries, moving]))
    }
    case 'deleteCues': {
      const gone = new Set(edit.cueIds)
      return stacks.map((stack) =>
        stack.cues.some((e) => e.id != null && gone.has(e.id)) ? { ...stack, cues: numbered(stack.cues.filter((e) => e.id == null || !gone.has(e.id))) } : stack,
      )
    }
    case 'createStack':
      return inShowOrder([...stacks, newStack(stacks, edit.input, ids.stack)])
    case 'saveStack':
      return withStack(stacks, edit.stackId, (stack) => savedStack(stack, edit.input))
    case 'orderStacks': {
      const at = new Map(edit.stackIds.map((id, i) => [id, i]))
      return inShowOrder(stacks.map((s) => (at.has(s.id) && at.get(s.id) !== s.sortOrder ? { ...s, sortOrder: at.get(s.id)! } : s)))
    }
    case 'deleteStack':
      return stacks.some((s) => s.id === edit.stackId) ? stacks.filter((s) => s.id !== edit.stackId) : stacks
  }
}

function withStack(stacks: readonly CueStack[], stackId: number, change: (stack: CueStack) => CueStack): readonly CueStack[] {
  return stacks.some((s) => s.id === stackId) ? stacks.map((s) => (s.id === stackId ? change(s) : s)) : stacks
}

function withEntries(stacks: readonly CueStack[], stackId: number, change: (entries: CueStackCueEntry[]) => CueStackCueEntry[]): readonly CueStack[] {
  return withStack(stacks, stackId, (stack) => ({ ...stack, cues: change(stack.cues) }))
}

function mapRows(stacks: readonly CueStack[], change: (row: CueStackCueEntry) => CueStackCueEntry): readonly CueStack[] {
  return stacks.map((stack) => {
    const cues = stack.cues.map(change)
    return cues.every((row, i) => row === stack.cues[i]) ? stack : { ...stack, cues }
  })
}

/** By [CueStack.sortOrder] then name, as the desk lists them. */
function inShowOrder(stacks: readonly CueStack[]): CueStack[] {
  return [...stacks].sort((a, b) => a.sortOrder - b.sortOrder || (a.name < b.name ? -1 : a.name > b.name ? 1 : 0))
}

/** The [named] of [entries] in that order, then any it leaves out where they were. */
function inOrder<T extends object>(entries: readonly T[], named: readonly number[], idOf: (entry: T) => number): T[] {
  const byId = new Map(entries.map((e) => [idOf(e), e]))
  const first = [...new Set(named)].flatMap((id) => byId.get(id) ?? [])
  const taken = new Set(first)
  return [...first, ...entries.filter((e) => !taken.has(e))]
}

/** [entries] with each one's place its place in the list. */
function placed(entries: readonly CueStackCueEntry[]): CueStackCueEntry[] {
  return entries.map((e, sortOrder) => (e.sortOrder === sortOrder ? e : { ...e, sortOrder }))
}

const typedNumber = (row: CueStackCueEntry): string | null => (row.cueNumberAuto ? null : row.cueNumber || null)

/** [placed], and each cue without a typed number given the one its place comes to. */
function numbered(entries: readonly CueStackCueEntry[]): CueStackCueEntry[] {
  const cues = entries.filter(isCueRow)
  const labels = autoCueNumbers(cues.map(typedNumber))
  const auto = new Map(cues.flatMap((row, i) => (typedNumber(row) == null && row.cueNumber !== labels[i] ? [[row.entryId, labels[i]]] : [])))
  return placed(entries).map((e) => (auto.has(e.entryId) ? { ...e, cueNumber: auto.get(e.entryId)!, cueNumberAuto: auto.get(e.entryId) != null } : e))
}

function patchedEntry(entries: CueStackCueEntry[], entryId: number, patch: CueEntryPatch): CueStackCueEntry[] {
  const { cueNumber, placement, ...follow } = patch
  const entry = entries.find((e) => e.entryId === entryId)
  if (entry == null) return entries
  const next = { ...entry, ...follow }
  const swapped = entries.map((e) => (e === entry ? next : e))
  const number = cueNumber || null
  if (cueNumber === undefined || number === typedNumber(entry)) return swapped
  const written = { ...next, cueNumber: number, cueNumberAuto: false }
  if (placement === 'BY_NUMBER' && number != null) {
    const others = entries.filter((e) => e !== entry)
    // The number is taken off an auto-numbered cue showing it, so that one places nothing.
    const at = positionForNumber(others.map((e) => (isCueRow(e) && !(e.cueNumberAuto && e.cueNumber === number) ? e.cueNumber : null)), number)
    if (at != null) return numbered(others.toSpliced(at, 0, written))
  }
  return numbered(entries.map((e) => (e === entry ? written : e)))
}

/**
 * The numbers a cue typed [number] would read out of order against where it is, as the desk asks before
 * it writes one ([CueEntryPatch.placement] `ASK`), or null.
 */
export function numberOutOfOrder(stack: CueStack, entryId: number, number: string): OutOfOrderNeighbours | null {
  const cues = stack.cues.filter(isCueRow)
  const at = cues.findIndex((row) => row.entryId === entryId)
  if (at < 0 || typedNumber(cues[at]) === number || cues.some((row, i) => i !== at && typedNumber(row) === number)) return null
  const typed = cues.map((row, i) => (i === at ? number : typedNumber(row)))
  const labels = autoCueNumbers(typed)
  return outOfOrderAt(typed.map((n, i) => n ?? labels[i]), at, number)
}

function rowOfCue(stacks: readonly CueStack[], cueId: number, entryId?: number | null): CueStackCueRow | null {
  const rows = stacks.flatMap((s) => s.cues.filter(isCueRow).filter((row) => row.id === cueId))
  return rows.find((row) => row.entryId === entryId) ?? rows[0] ?? null
}

/** A new place for [cue]: auto-numbered, with no follow. */
function newRow(cue: CueStackCueRow, row: Partial<CueStackCueRow>): CueStackCueRow {
  return { ...cue, uuid: undefined, cueNumber: null, cueNumberAuto: false, autoAdvance: false, autoAdvanceDelayMs: null, ...row }
}

/** The width of a cue's and a marker's name. */
const MOST_CHARS = 255
const copyName = (name: string) => `${name} (copy)`.slice(0, MOST_CHARS)
const markerLabel = (label: string) => (label.trim() === '' ? 'Separator' : label).slice(0, MOST_CHARS)

function markerRow(entryId: number, label: string): CueStackCueEntry {
  return {
    id: null,
    entryId,
    cueType: 'MARKER',
    name: markerLabel(label),
    sortOrder: 0,
    layerCount: 0,
    adHocFxCount: 0,
    autoAdvance: false,
    autoAdvanceDelayMs: null,
    fadeDurationMs: null,
    fadeCurve: 'LINEAR',
    cueNumber: null,
    cueNumberAuto: false,
    notes: null,
  }
}

const NEW_RUN_SETTINGS = { loop: false, inRunningOrder: true, releaseAtEnd: false, continueAtEnd: false, releaseTimeMs: 2000, overShow: 'ADDS' } as const

function newStack(stacks: readonly CueStack[], input: CueStackInput, id: number): CueStack {
  const blank: CueStack = {
    ...NEW_RUN_SETTINGS,
    id,
    name: input.name,
    type: input.type ?? 'STACK',
    label: null,
    sortOrder: input.sortOrder ?? Math.max(-1, ...stacks.map((s) => s.sortOrder)) + 1,
    cues: [],
    activeCueId: null,
    nextCueId: null,
    activeEntryId: null,
    nextEntryId: null,
    standbyEntryId: null,
    canEdit: true,
    canDelete: true,
    moveInDark: NEW_STACK_MOVE_IN_DARK,
  }
  return savedStack(blank, input)
}

/** [stack] with [input] saved: a setting it leaves out keeps what is stored, but for what going in or out of the running order sets. */
function savedStack(stack: CueStack, input: CueStackInput): CueStack {
  if (stack.type === 'SEPARATOR') {
    const label = input.label ?? input.name
    return { ...stack, label, name: label.trim() === '' ? stack.name : label }
  }
  const was = stack.inRunningOrder ?? NEW_RUN_SETTINGS.inRunningOrder
  const inRunningOrder = input.inRunningOrder ?? was
  const [leaves, rejoins] = [was && !inRunningOrder, !was && inRunningOrder]
  return {
    ...stack,
    name: input.name,
    loop: input.loop,
    inRunningOrder,
    releaseAtEnd: input.releaseAtEnd ?? (leaves ? !input.loop : (stack.releaseAtEnd ?? false)),
    continueAtEnd: input.continueAtEnd ?? ((stack.continueAtEnd ?? false) && !leaves),
    releaseTimeMs: input.releaseTimeMs ?? stack.releaseTimeMs,
    overShow: input.overShow ?? (rejoins ? 'ADDS' : stack.overShow),
    moveInDark: input.moveInDark == null ? stack.moveInDark : { ...(stack.moveInDark ?? NEW_STACK_MOVE_IN_DARK), ...input.moveInDark },
  }
}

// ─── What an edit is about ───────────────────────────────────────────────────

/** What [edit] is called where it is refused, by [stacks] as they were drawn when it was made. */
export function showEditWords(edit: ShowEdit, stacks: readonly CueStack[]): string {
  const stack = (id: number | null) => stacks.find((s) => s.id === id)?.name ?? 'a stack'
  const cue = (cueId: number, entryId?: number) => {
    const row = rowOfCue(stacks, cueId, entryId)
    return row == null ? 'A cue' : cueLabel(row)
  }
  const marker = (id: number) => stacks.flatMap((s) => s.cues).find((e) => e.entryId === id)?.name ?? 'A separator'
  switch (edit.op) {
    case 'cue':
      return `${cue(edit.cueId)} · ${Object.keys(edit.patch).map((field) => CUE_FIELD_WORDS[field as keyof CueRowPatch]).join(', ')}`
    case 'entry':
      return `${cue(edit.cueId, edit.entryId)} · ${edit.patch.cueNumber === undefined ? 'follow' : 'number'}`
    case 'orderEntries':
      return `The order of ${stack(edit.stackId)}`
    case 'sortEntries':
      return `${stack(edit.stackId)} sorted by cue number`
    case 'renumber':
      return `${stack(edit.stackId)} renumbered`
    case 'addMarker':
      return `A separator in ${stack(edit.stackId)}`
    case 'renameMarker':
      return `${marker(edit.entryId)} · name`
    case 'removeMarker':
      return `${marker(edit.entryId)} deleted`
    case 'addCue':
      return `${cue(edit.cueId)} added to ${stack(edit.stackId)}`
    case 'duplicateCue':
      return `${cue(edit.cueId)} duplicated`
    case 'moveEntry':
      return `${cue(edit.cueId, edit.entryId)} moved to ${stack(edit.toStackId)}`
    case 'removeEntry':
      return `${cue(edit.cueId, edit.entryId)} removed from ${stack(edit.stackId)}`
    case 'deleteCues':
      return edit.cueIds.length === 1 ? `${cue(edit.cueIds[0])} deleted` : `${edit.cueIds.length} cues deleted`
    case 'createStack':
      return edit.input.type === 'SEPARATOR' ? 'A separator between stacks' : `New stack ${edit.input.name}`
    case 'saveStack':
      return `${stack(edit.stackId)} · settings`
    case 'orderStacks':
      return 'The order of the stacks'
    case 'deleteStack':
      return `${stack(edit.stackId)} deleted`
  }
}

const CUE_FIELD_WORDS: Record<keyof CueRowPatch, string> = { name: 'name', fadeDurationMs: 'fade', fadeCurve: 'curve', notes: 'notes' }

/** Every id [edit] names, with the desk's ids for what earlier edits made. */
export function withIds<E extends ShowEdit>(edit: E, idOf: (id: number) => number): E {
  const walk = (value: unknown): unknown => {
    if (typeof value === 'number') return isUnsavedId(value) ? idOf(value) : value
    if (Array.isArray(value)) return value.map(walk)
    if (typeof value === 'object' && value != null) return Object.fromEntries(Object.entries(value).map(([k, v]) => [k, walk(v)]))
    return value
  }
  return walk(edit) as E
}

/** Every id [edit] names that the desk had not given when it was made. */
export function unsavedIdsIn(edit: ShowEdit): number[] {
  const found: number[] = []
  withIds(edit, (id) => {
    found.push(id)
    return id
  })
  return found
}

/** Whether making [edit] twice makes two of something. */
export function makesSomething(edit: ShowEdit): boolean {
  return edit.op === 'addMarker' || edit.op === 'addCue' || edit.op === 'duplicateCue' || edit.op === 'createStack'
}

/** Whether [later] was made over what [earlier] did, so goes with it: a list put in order twice, a stack's settings, an entry moved. */
export function builtOn(later: ShowEdit, earlier: ShowEdit): boolean {
  if (earlier.op === 'moveEntry') return 'entryId' in later && later.entryId === earlier.entryId
  if (earlier.op === 'orderStacks') return later.op === 'orderStacks'
  if (earlier.op === 'saveStack') return later.op === 'saveStack' && later.stackId === earlier.stackId
  const ordered = (e: ShowEdit) => (e.op === 'orderEntries' || e.op === 'sortEntries' || (e.op === 'entry' && e.patch.placement === 'BY_NUMBER') ? e.stackId : null)
  return later.op === 'orderEntries' && ordered(earlier) === later.stackId
}
