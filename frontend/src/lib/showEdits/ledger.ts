import type { CueStack } from '@/api/cueStacksApi'
import type { Comparison } from '@/lib/saveQueue'
import { applyShowEdit, builtOn, isUnsavedId, makesSomething, newShowEditIds, unsavedIdsIn, withIds, type ShowEdit, type ShowEditIds } from './showEdits'

/** One edit, from when it was made until the stack list holds it. */
export interface PendingShowEdit {
  readonly edit: ShowEdit
  readonly ids: ShowEditIds
  /** The stacks it changes as the desk had them when it was first sent, and as it would leave them. */
  sentOver: { stackIds: number[]; before: string; after: string } | null
}

/** The stack list with this window's edits over it. */
export interface ShowEditsView {
  stacks: CueStack[]
  /** The entries and the stacks an edit not saved yet changes. */
  unsavedEntries: ReadonlySet<number>
  unsavedStacks: ReadonlySet<number>
}

const NONE: ReadonlySet<number> = new Set()

/** The desk's id for each thing this window has made, and back: the desk counts each kind's ids apart. */
const saved = new Map<number, number>()
const madeAs: Record<keyof ShowEditIds, Map<number, number>> = { stack: new Map(), entry: new Map(), cue: new Map() }

/** The id the [kind] [id]'s row was first drawn under here, so that saving a new row does not draw it again as another. */
export const drawnId = (kind: keyof ShowEditIds, id: number): number => madeAs[kind].get(id) ?? id

/** The desk's id for [id], where it has given one. */
export const savedId = (id: number): number => saved.get(id) ?? id

/**
 * One project's edits of its stacks not yet in the stack list (`frontend/docs/ui-saving.md`). The view is
 * always the list as last read or answered, then each edit in the order it was made, so a refused edit is
 * taken out by leaving it out.
 */
export class ShowLedger {
  private edits: PendingShowEdit[] = []
  private readonly listeners = new Set<() => void>()
  private version = 0
  private drawn: { from: readonly CueStack[]; version: number; view: ShowEditsView } | null = null

  readonly subscribe = (fn: () => void): (() => void) => {
    this.listeners.add(fn)
    return () => {
      this.listeners.delete(fn)
    }
  }

  /** Moves whenever the view would. */
  readonly getVersion = (): number => this.version

  add(edit: ShowEdit): PendingShowEdit {
    const pending: PendingShowEdit = { edit, ids: newShowEditIds(), sentOver: null }
    this.edits = [...this.edits, pending]
    this.changed()
    return pending
  }

  /** Takes an edit out: refused, undone or discarded, or in the list now. */
  drop(pending: PendingShowEdit): void {
    if (!this.edits.includes(pending)) return
    this.edits = this.edits.filter((e) => e !== pending)
    this.changed()
  }

  /** Notes the desk's ids for what [pending] made; before the list has them, so they are never drawn twice. */
  learn(pending: PendingShowEdit, made: Partial<ShowEditIds>): void {
    for (const kind of ['stack', 'entry', 'cue'] as const) {
      const id = made[kind]
      if (id == null) continue
      saved.set(pending.ids[kind], id)
      madeAs[kind].set(id, pending.ids[kind])
    }
  }

  /** [edit] with the desk's ids for what earlier edits made, or null where one never came to be. */
  resolve<E extends ShowEdit>(edit: E): E | null {
    const known = withIds(edit, savedId)
    return unsavedIdsIn(known).length > 0 ? null : known
  }

  dependsOn(later: PendingShowEdit, earlier: PendingShowEdit): boolean {
    const made: number[] = Object.values(earlier.ids)
    return unsavedIdsIn(later.edit).some((id) => made.includes(id)) || builtOn(later.edit, earlier.edit)
  }

  /** What the views draw; the list itself while nothing is unsaved. */
  view(from: readonly CueStack[]): ShowEditsView {
    if (this.drawn?.from === from && this.drawn.version === this.version) return this.drawn.view
    const unsavedEntries = new Set<number>()
    const unsavedStacks = new Set<number>()
    let stacks = from
    for (const { edit, ids } of this.edits) {
      const next = applyShowEdit(stacks, withIds(edit, savedId), ids)
      note(edit, stacks, next, unsavedEntries, unsavedStacks)
      stacks = next
    }
    const view: ShowEditsView = {
      stacks: stacks as CueStack[],
      unsavedEntries: unsavedEntries.size === 0 ? NONE : unsavedEntries,
      unsavedStacks: unsavedStacks.size === 0 ? NONE : unsavedStacks,
    }
    this.drawn = { from, version: this.version, view }
    return view
  }

  /** Notes what [compare] will tell a save by, as [pending] is first sent over the desk's [stacks]. */
  sending(pending: PendingShowEdit, stacks: readonly CueStack[] | undefined): void {
    if (pending.sentOver != null || stacks == null) return
    const after = applyShowEdit(stacks, withIds(pending.edit, savedId), pending.ids)
    const was = new Map(stacks.map((s) => [s.id, s]))
    const now = new Set(after.map((s) => s.id))
    const stackIds = [...after.filter((s) => was.get(s.id) !== s).map((s) => s.id), ...stacks.filter((s) => !now.has(s.id)).map((s) => s.id)]
    pending.sentOver = { stackIds, before: contentOf(stacks, stackIds), after: contentOf(after, stackIds) }
  }

  /** Whether [stacks], just read, have [pending], where the desk no longer knows its id. */
  compare(pending: PendingShowEdit, stacks: readonly CueStack[] | undefined): Comparison {
    if (pending.sentOver == null || stacks == null) return 'unclear'
    const { stackIds, before, after } = pending.sentOver
    // An edit that shows nothing here cannot be seen here.
    if (stackIds.length === 0 || before === after) return 'unclear'
    // A new stack is under an id only the desk knows.
    if (pending.edit.op === 'createStack') return 'unclear'
    const now = contentOf(stacks, stackIds)
    return now === after ? 'saved' : now === before ? 'unsaved' : 'unclear'
  }

  /** Why [pending] can no longer be made on [read], the list just read with the edits before it over it, or null. */
  unfit(pending: PendingShowEdit, read: readonly CueStack[] | undefined): string | null {
    const edit = this.resolve(pending.edit)
    if (read == null || edit == null) return null
    const earlier = this.edits.slice(0, Math.max(0, this.edits.indexOf(pending)))
    const stacks = earlier.reduce((held, e) => applyShowEdit(held, withIds(e.edit, savedId), e.ids), read)
    const stack = 'stackId' in edit && edit.stackId != null ? stacks.find((s) => s.id === edit.stackId) : undefined
    if ('stackId' in edit && edit.stackId != null && edit.op !== 'cue' && stack == null) return 'Its stack has gone'
    if (edit.op === 'moveEntry' && !stacks.some((s) => s.id === edit.toStackId)) return 'The stack it goes to has gone'
    if ('entryId' in edit && edit.op !== 'duplicateCue' && stack != null && !stack.cues.some((e) => e.entryId === edit.entryId)) {
      return edit.op === 'renameMarker' || edit.op === 'removeMarker' ? 'The separator has gone' : 'Its cue is no longer in this stack'
    }
    return null
  }

  repeatable(pending: PendingShowEdit): boolean {
    return !makesSomething(pending.edit)
  }

  private changed(): void {
    this.version++
    for (const fn of [...this.listeners]) fn()
  }
}

/** The run's own state, and what only the desk gives. */
const NOT_THE_EDITS: ReadonlySet<string> = new Set(['activeCueId', 'nextCueId', 'activeEntryId', 'nextEntryId', 'standbyEntryId', 'uuid', 'cueUuid'])

function contentOf(stacks: readonly CueStack[], stackIds: readonly number[]): string {
  const named = new Set(stackIds)
  return JSON.stringify(
    stacks.filter((s) => named.has(s.id)),
    (key, value: unknown) => {
      if (NOT_THE_EDITS.has(key)) return undefined
      if (typeof value === 'number') return isUnsavedId(value) ? 'new' : value
      if (typeof value !== 'object' || value == null || Array.isArray(value)) return value
      return Object.fromEntries(Object.entries(value).filter(([, v]) => v != null).sort(([a], [b]) => (a < b ? -1 : 1)))
    },
  )
}

/** Adds what [edit] changes between [was] and [now]: not the auto numbers and places that only follow from it. */
function note(edit: ShowEdit, was: readonly CueStack[], now: readonly CueStack[], entries: Set<number>, stacks: Set<number>): void {
  if (was === now) return
  if (edit.op === 'orderStacks') {
    const order = new Map(was.map((s, i) => [s.id, i]))
    now.forEach((s, i) => order.get(s.id) !== i && stacks.add(s.id))
    return
  }
  const before = new Map(was.map((s) => [s.id, s]))
  for (const stack of now) {
    const held = before.get(stack.id)
    if (held === stack) continue
    if (held == null || edit.op === 'saveStack') stacks.add(stack.id)
    const rows = new Map(held?.cues.map((row) => [row.entryId, row]))
    const moves = edit.op === 'orderEntries' || edit.op === 'sortEntries'
    for (const row of stack.cues) {
      const old = rows.get(row.entryId)
      if (old === row) continue
      if (old == null || (moves && old.sortOrder !== row.sortOrder) || named(edit, row.entryId, row.id)) entries.add(row.entryId)
    }
  }
}

function named(edit: ShowEdit, entryId: number, cueId: number | null): boolean {
  if (edit.op === 'cue') return savedId(edit.cueId) === cueId
  if (edit.op === 'renumber') return edit.entryIds.some((id) => savedId(id) === entryId)
  return (edit.op === 'entry' || edit.op === 'renameMarker') && savedId(edit.entryId) === entryId
}

const ledgers = new Map<number, ShowLedger>()

/** The window's one ledger of [projectId], whichever views are mounted. */
export function showLedger(projectId: number): ShowLedger {
  let ledger = ledgers.get(projectId)
  if (ledger == null) {
    ledger = new ShowLedger()
    ledgers.set(projectId, ledger)
  }
  return ledger
}

/** For tests, which share the window's. */
export function resetShowLedgers(): void {
  ledgers.clear()
  saved.clear()
  for (const ids of Object.values(madeAs)) ids.clear()
}
