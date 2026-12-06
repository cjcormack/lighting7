import type { CheckOrder, CheckState } from '@/api/checkWsApi'
import type { FixturePatch } from '@/api/patchApi'
import type { RiggingDto } from '@/api/riggingApi'
import type { FixtureNote, FixtureNoteKind } from '@/store/fixtureNotes'

/** What a note is about, in the order the sheet offers them (phone-views plan D22). */
export const NOTE_KINDS: readonly FixtureNoteKind[] = ['LAMP', 'GEL', 'FOCUS', 'DATA', 'OTHER']

export const NOTE_KIND_LABEL: Record<FixtureNoteKind, string> = {
  LAMP: 'Lamp',
  GEL: 'Gel',
  FOCUS: 'Focus',
  DATA: 'Data',
  OTHER: 'Other',
}

export function isOpenNote(note: FixtureNote): boolean {
  return note.resolvedAt == null
}

/** A note in one line: its reason, then its text. */
export function noteLine(note: FixtureNote): string {
  return note.text ? `${NOTE_KIND_LABEL[note.kind]} · ${note.text}` : NOTE_KIND_LABEL[note.kind]
}

/** The open notes by the patch's uuid, oldest first. */
export function openNotesByPatch(notes: readonly FixtureNote[]): Map<string, FixtureNote[]> {
  const byPatch = new Map<string, FixtureNote[]>()
  for (const note of notes) {
    if (!isOpenNote(note)) continue
    const list = byPatch.get(note.patchUuid)
    if (list) list.push(note)
    else byPatch.set(note.patchUuid, [note])
  }
  return byPatch
}

/** The Notes tile's face: how many notes are open on the desk. */
export function openNotesFace(notes: readonly FixtureNote[] | undefined): string | undefined {
  if (notes == null) return undefined
  const open = notes.filter(isOpenNote).length
  return open === 0 ? 'None open' : `${open} open`
}

/** One fixture's notes in the Notes view. [key] is its key in the rig, null when it is not in it. */
export interface NotesFixture {
  patchUuid: string
  name: string
  key: string | null
  notes: FixtureNote[]
}

/**
 * A heading's fixtures: a bar, *On no bar*, *Not in this rig*, or none when nothing is on the rig. [id]
 * is unique where the title need not be: `bar:` and the bar's uuid, `no-bar`, `missing` or `all`.
 */
export interface NotesSection {
  id: string
  title: string | null
  fixtures: NotesFixture[]
}

export const NOT_IN_RIG = 'Not in this rig'
export const ON_NO_BAR = 'On no bar'

/**
 * [notes] grouped by bar through [rig], the project on the rig: the bars in their order, each one's
 * fixtures in patch order, then *On no bar*, then *Not in this rig* for the notes whose patch the rig
 * has not got, by the name each was written under. With nothing on the rig, every note is listed under
 * that name, with no heading.
 */
export function notesSections(
  notes: readonly FixtureNote[],
  rig: { patches: readonly FixturePatch[]; riggings: readonly RiggingDto[] } | null,
): NotesSection[] {
  const byPatch = new Map<string, FixtureNote[]>()
  for (const note of [...notes].sort(byCreated)) {
    const list = byPatch.get(note.patchUuid)
    if (list) list.push(note)
    else byPatch.set(note.patchUuid, [note])
  }
  const apart = (uuids: string[]): NotesFixture[] =>
    uuids
      .map((uuid) => {
        const list = byPatch.get(uuid)!
        return { patchUuid: uuid, name: list[list.length - 1].fixtureLabel, key: null, notes: list }
      })
      .sort((a, b) => a.name.localeCompare(b.name))

  if (rig == null) {
    return byPatch.size === 0 ? [] : [{ id: 'all', title: null, fixtures: apart([...byPatch.keys()]) }]
  }

  const patchByUuid = new Map(rig.patches.map((p) => [p.uuid, p]))
  const bars = [...rig.riggings].sort((a, b) => a.sortOrder - b.sortOrder)
  const barOf = new Map(bars.map((r, i) => [r.uuid, i]))
  const onBars: NotesFixture[][] = bars.map(() => [])
  const noBar: NotesFixture[] = []
  const missing: string[] = []
  const inRig: { patch: FixturePatch; fixture: NotesFixture }[] = []
  for (const [uuid, list] of byPatch) {
    const patch = patchByUuid.get(uuid)
    if (patch == null) missing.push(uuid)
    else inRig.push({ patch, fixture: { patchUuid: uuid, name: patch.displayName, key: patch.key, notes: list } })
  }
  inRig.sort((a, b) => a.patch.sortOrder - b.patch.sortOrder || a.patch.universe - b.patch.universe || a.patch.startChannel - b.patch.startChannel)
  for (const { patch, fixture } of inRig) {
    const bar = patch.riggingUuid != null ? barOf.get(patch.riggingUuid) : undefined
    if (bar != null) onBars[bar].push(fixture)
    else noBar.push(fixture)
  }

  const sections: NotesSection[] = bars
    .map((bar, i) => ({ id: `bar:${bar.uuid}`, title: bar.name, fixtures: onBars[i] }))
    .filter((section) => section.fixtures.length > 0)
  if (noBar.length > 0) sections.push({ id: 'no-bar', title: ON_NO_BAR, fixtures: noBar })
  if (missing.length > 0) sections.push({ id: 'missing', title: NOT_IN_RIG, fixtures: apart(missing) })
  return sections
}

/** How a tap on a note's fixture brings it up in Check: `go-to` in the running check, or `start {at}`. */
export type CheckJump = { kind: 'goTo' } | { kind: 'start'; order?: CheckOrder }

/**
 * How Check goes to [key], or null when it cannot. A check with a list, running or ended, goes only to a
 * key in it: `go-to` while it runs, and `start {at}`, which resumes the list, once ended. With no list
 * yet `start {at}` builds one, which never holds infrastructure; a group's or the selection's list
 * cannot be known here, so it is built *By bar*. A fixture Locate can bring nothing up on is known only
 * to the desk, which refuses the start.
 */
export function checkJump(
  check: Pick<CheckState, 'active' | 'list' | 'order'>,
  key: string,
  infrastructure: boolean,
): CheckJump | null {
  if (check.active || check.list.length > 0) {
    if (!check.list.includes(key)) return null
    return check.active ? { kind: 'goTo' } : { kind: 'start' }
  }
  if (infrastructure) return null
  return check.order === 'BAR' || check.order === 'ADDRESS' ? { kind: 'start' } : { kind: 'start', order: 'BAR' }
}

function byCreated(a: FixtureNote, b: FixtureNote): number {
  return a.createdAt.localeCompare(b.createdAt) || a.id - b.id
}
