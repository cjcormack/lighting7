import { describe, expect, it } from 'vitest'
import type { FixturePatch } from '@/api/patchApi'
import type { RiggingDto } from '@/api/riggingApi'
import type { FixtureNote } from '@/store/fixtureNotes'
import { NO_CHECK } from '@/api/checkWsApi'
import { checkJump, noteLine, notesSections, openNotesByPatch, openNotesFace } from './fixtureNotes'

/** The Notes view's grouping, the tile's face and a note's line (phone-views plan D22 to D24). */

const note = (id: number, patchUuid: string, over: Partial<FixtureNote> = {}): FixtureNote => ({
  id,
  patchUuid,
  fixtureLabel: `Label ${patchUuid}`,
  kind: 'LAMP',
  text: null,
  createdAt: `2026-12-0${id}T10:00:00Z`,
  createdBy: 'Sam',
  resolvedAt: null,
  ...over,
})

const bar = (uuid: string, name: string, sortOrder: number) => ({ uuid, name, sortOrder }) as RiggingDto
const patch = (uuid: string, displayName: string, riggingUuid: string | null, sortOrder: number) =>
  ({ uuid, key: `key-${uuid}`, displayName, riggingUuid, sortOrder, universe: 0, startChannel: 1 }) as FixturePatch

const RIG = {
  riggings: [bar('lx2', 'LX2', 2), bar('lx1', 'LX1', 1)],
  patches: [patch('b', 'LX1 B', 'lx1', 2), patch('a', 'LX1 A', 'lx1', 1), patch('c', 'LX2 A', 'lx2', 3), patch('d', 'Floor', null, 4)],
}

describe('notesSections', () => {
  it('groups by bar in the rig’s order, each in patch order, then On no bar, then Not in this rig', () => {
    const notes = [note(1, 'gone-z', { fixtureLabel: 'Zed' }), note(2, 'd'), note(3, 'c'), note(4, 'b'), note(5, 'a'), note(6, 'gone-y', { fixtureLabel: 'Why' })]
    const sections = notesSections(notes, RIG)
    expect(sections.map((s) => [s.title, s.fixtures.map((f) => f.name)])).toEqual([
      ['LX1', ['LX1 A', 'LX1 B']],
      ['LX2', ['LX2 A']],
      ['On no bar', ['Floor']],
      ['Not in this rig', ['Why', 'Zed']],
    ])
    expect(sections[0].fixtures[0].key).toBe('key-a')
    expect(sections[3].fixtures[0].key).toBeNull()
  })

  it('keys each section apart, two bars of one name and a bar named like a fixed heading included', () => {
    const rig = {
      riggings: [bar('x', 'Boom', 1), bar('y', 'Boom', 2), bar('z', 'On no bar', 3)],
      patches: [patch('a', 'A', 'x', 1), patch('b', 'B', 'y', 2), patch('c', 'C', 'z', 3), patch('d', 'D', null, 4)],
    }
    const sections = notesSections([note(1, 'a'), note(2, 'b'), note(3, 'c'), note(4, 'd'), note(5, 'gone')], rig)
    expect(sections.map((s) => s.id)).toEqual(['bar:x', 'bar:y', 'bar:z', 'no-bar', 'missing'])
  })

  it('draws no heading for a bar with no notes', () => {
    expect(notesSections([note(1, 'c')], RIG).map((s) => s.title)).toEqual(['LX2'])
  })

  it('lists a fixture’s notes oldest first, and names one out of the rig by its latest label', () => {
    const notes = [note(3, 'gone', { fixtureLabel: 'New name' }), note(1, 'gone', { fixtureLabel: 'Old name' }), note(2, 'a'), note(1, 'a')]
    const [onBar, missing] = notesSections(notes, RIG)
    expect(onBar.fixtures[0].notes.map((n) => n.createdAt)).toEqual(['2026-12-01T10:00:00Z', '2026-12-02T10:00:00Z'])
    expect(missing.fixtures[0].name).toBe('New name')
  })

  it('lists every note under its own label, with no heading, with nothing on the rig', () => {
    const sections = notesSections([note(1, 'b', { fixtureLabel: 'Bee' }), note(2, 'a', { fixtureLabel: 'Ay' })], null)
    expect(sections).toEqual([{ id: 'all', title: null, fixtures: [expect.objectContaining({ name: 'Ay', key: null }), expect.objectContaining({ name: 'Bee' })] }])
    expect(notesSections([], null)).toEqual([])
  })
})

describe('the notes’ faces', () => {
  it('counts the open notes on the tile', () => {
    expect(openNotesFace(undefined)).toBeUndefined()
    expect(openNotesFace([note(1, 'a', { resolvedAt: '2026-12-02T10:00:00Z' })])).toBe('None open')
    expect(openNotesFace([note(1, 'a'), note(2, 'b'), note(3, 'a', { resolvedAt: '2026-12-02T10:00:00Z' })])).toBe('2 open')
  })

  it('keeps only open notes by patch', () => {
    const byPatch = openNotesByPatch([note(1, 'a'), note(2, 'a'), note(3, 'b', { resolvedAt: '2026-12-02T10:00:00Z' })])
    expect([...byPatch.keys()]).toEqual(['a'])
    expect(byPatch.get('a')!.map((n) => n.id)).toEqual([1, 2])
  })

  it('reads a note as its reason, then its text', () => {
    expect(noteLine(note(1, 'a', { kind: 'GEL' }))).toBe('Gel')
    expect(noteLine(note(1, 'a', { kind: 'FOCUS', text: 'drifts left' }))).toBe('Focus · drifts left')
  })
})

describe('checkJump', () => {
  it('goes only to a key in the list of a check that has one, running or ended', () => {
    const running = { ...NO_CHECK, active: true, list: ['a', 'b'] }
    expect(checkJump(running, 'b', false)).toEqual({ kind: 'goTo' })
    expect(checkJump(running, 'apart', false)).toBeNull()
    expect(checkJump({ ...running, active: false }, 'b', false)).toEqual({ kind: 'start' })
    expect(checkJump({ ...running, active: false }, 'apart', false)).toBeNull()
    expect(checkJump({ ...NO_CHECK, active: true }, 'a', false)).toBeNull()
  })

  it('starts a fresh check on any fixture but infrastructure, building a list it can know', () => {
    expect(checkJump(NO_CHECK, 'a', false)).toEqual({ kind: 'start' })
    expect(checkJump({ ...NO_CHECK, order: 'ADDRESS' }, 'a', false)).toEqual({ kind: 'start' })
    expect(checkJump({ ...NO_CHECK, order: 'GROUP' }, 'a', false)).toEqual({ kind: 'start', order: 'BAR' })
    expect(checkJump({ ...NO_CHECK, order: 'SELECTION' }, 'a', false)).toEqual({ kind: 'start', order: 'BAR' })
    expect(checkJump(NO_CHECK, 'hazer-dimmer', true)).toBeNull()
  })
})
