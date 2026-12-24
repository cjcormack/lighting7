import { describe, expect, it, vi } from 'vitest'

// `parseProgrammerValue` reaches colourUtils, which reaches the api barrel.
vi.mock('@/api/lightingApi', async () => (await import('@/test/backendMock')).lightingApiMock())

import { CueRowDraft, applyCueRowEntries, compareCueRows, cueRowKey, sameCueValue } from './cueRowDraft'
import type { CueAttributeAssignment } from '@/api/cuesApi'

const STORED: CueAttributeAssignment[] = [
  { targetType: 'fixture', targetKey: 'a', attribute: 'colour', value: '#ff0000', fadeDurationMs: 1200, sortOrder: 2 },
  { targetType: 'group', targetKey: 'Front', attribute: 'dimmer', value: '100', sortOrder: 0 },
  { targetType: 'fixture', targetKey: 'a', attribute: 'position', value: '10,20', sortOrder: 5, health: { type: 'ok' } },
]

describe('compareCueRows', () => {
  const rows = (dimmer: string | null, pan = '10,20'): CueAttributeAssignment[] => [
    ...(dimmer == null ? [] : [{ targetType: 'fixture' as const, targetKey: 'a', attribute: 'dimmer', value: dimmer, sortOrder: 0 }]),
    { targetType: 'fixture', targetKey: 'a', attribute: 'position', value: pan, sortOrder: 1 },
  ]
  const draft = new CueRowDraft()
  draft.set('fixture', 'a', 'dimmer', '204')
  draft.set('fixture', 'a', 'position', '30,40')
  const both = draft.snapshot()

  it.each([
    ['saved where every row is as it was sent', rows('204', '30,40'), 'saved'],
    ['not saved where every row is as it was, whatever the rest of the cue does', [...rows('100'), STORED[1]], 'unsaved'],
    ['unclear where a row has moved on since', rows('90', '30,40'), 'unclear'],
    ['unclear where a row has gone', rows(null), 'unclear'],
  ])('is %s', (_, now, found) => {
    expect(compareCueRows(rows('100'), now, both)).toBe(found)
  })

  it('tells a row taken away by its going', () => {
    const gone = new CueRowDraft()
    gone.remove('fixture', 'a', 'dimmer')
    expect(compareCueRows(rows('100'), rows(null), gone.snapshot())).toBe('saved')
    expect(compareCueRows(rows('100'), rows('100'), gone.snapshot())).toBe('unsaved')
    expect(compareCueRows(rows('100'), rows('90'), gone.snapshot())).toBe('unclear')
  })
})

describe('applyCueRowEntries', () => {
  it('rewrites a row in place, keeping its fade and order, and drops read-only fields', () => {
    const draft = new CueRowDraft()
    // The grid writes `rgbColour`; the row is stored as `colour` — one row, not two.
    draft.set('fixture', 'a', 'rgbColour', '#00FF00')
    expect(applyCueRowEntries(STORED, draft.snapshot())).toEqual([
      { targetType: 'fixture', targetKey: 'a', attribute: 'colour', value: '#00FF00', fadeDurationMs: 1200, sortOrder: 2 },
      { targetType: 'group', targetKey: 'Front', attribute: 'dimmer', value: '100', sortOrder: 0 },
      { targetType: 'fixture', targetKey: 'a', attribute: 'position', value: '10,20', sortOrder: 5 },
    ])
  })

  it('takes a removed row away and appends a new one after the last sort order', () => {
    const draft = new CueRowDraft()
    draft.remove('group', 'Front', 'dimmer')
    draft.set('fixture', 'b', 'dimmer', '200')
    const out = applyCueRowEntries(STORED, draft.snapshot())
    expect(out.find((r) => r.targetType === 'group')).toBeUndefined()
    expect(out.at(-1)).toEqual({ targetType: 'fixture', targetKey: 'b', attribute: 'dimmer', value: '200', sortOrder: 6 })
  })

  it('keeps a group row and a fixture row of one name apart', () => {
    expect(cueRowKey('group', 'x', 'dimmer')).not.toBe(cueRowKey('fixture', 'x', 'dimmer'))
  })
})

describe('CueRowDraft.reconcile', () => {
  it('retires an entry only once the cue agrees and a cook read after its save has landed', () => {
    const draft = new CueRowDraft()
    draft.set('fixture', 'a', 'dimmer', '204')
    const stored: CueAttributeAssignment[] = [{ targetType: 'fixture', targetKey: 'a', attribute: 'dimmer', value: '204' }]
    // Unsaved: the cue agreeing is another desk's edit, not ours landing — keep it.
    draft.reconcile(stored, 100)
    expect(draft.size).toBe(1)
    draft.markSaved(draft.snapshot(), 50)
    // A cook read before the save is stale.
    draft.reconcile(stored, 40)
    expect(draft.size).toBe(1)
    draft.reconcile(stored, 60)
    expect(draft.size).toBe(0)
  })

  it('retires a removal once the row is gone', () => {
    const draft = new CueRowDraft()
    draft.remove('fixture', 'a', 'dimmer')
    draft.markSaved(draft.snapshot(), 10)
    draft.reconcile([{ targetType: 'fixture', targetKey: 'a', attribute: 'dimmer', value: '1' }], 20)
    expect(draft.size).toBe(1)
    draft.reconcile([], 20)
    expect(draft.size).toBe(0)
  })

  it('reads two spellings of one value as one', () => {
    expect(sameCueValue('#ff8800', '#FF8800')).toBe(true)
    expect(sameCueValue('128', '129')).toBe(false)
  })
})

describe('discardSaved', () => {
  it('forgets the entries whose save landed, and keeps the unsaved and the in-flight', () => {
    const draft = new CueRowDraft()
    draft.set('fixture', 'a', 'dimmer', '1')
    draft.set('fixture', 'b', 'dimmer', '2')
    draft.set('fixture', 'c', 'dimmer', '3')
    const saved = new Map([...draft.snapshot()].filter(([key]) => key === cueRowKey('fixture', 'a', 'dimmer')))
    const sending = new Map([...draft.snapshot()].filter(([key]) => key === cueRowKey('fixture', 'b', 'dimmer')))
    draft.markSending(saved)
    draft.markSaved(saved, 5)
    draft.markSending(sending)
    draft.discardSaved()
    expect(draft.get('fixture', 'a', 'dimmer')).toBeUndefined()
    expect(draft.get('fixture', 'b', 'dimmer')).toEqual({ kind: 'set', value: '2' })
    expect(draft.get('fixture', 'c', 'dimmer')).toEqual({ kind: 'set', value: '3' })
  })
})

describe('drop', () => {
  const KEY = cueRowKey('fixture', 'a', 'dimmer')
  const send = (draft: CueRowDraft, value: string) => {
    draft.set('fixture', 'a', 'dimmer', value)
    const sent = draft.unsaved()
    draft.markSending(sent)
    return sent
  }

  it('leaves the value sent before it, which the cue will have, until a cook has read that', () => {
    const draft = new CueRowDraft()
    const first = send(draft, '10')
    draft.drop(send(draft, '20'))
    expect(draft.get('fixture', 'a', 'dimmer')).toEqual({ kind: 'set', value: '10' })
    expect(draft.unsaved().size).toBe(0)
    draft.markSaved(first, 50)
    // Saved, and not read back yet: a later one taken back still leaves it.
    draft.drop(send(draft, '30'))
    expect(draft.get('fixture', 'a', 'dimmer')).toEqual({ kind: 'set', value: '10' })
    draft.reconcile([{ targetType: 'fixture', targetKey: 'a', attribute: 'dimmer', value: '10' }], 60)
    draft.drop(send(draft, '40'))
    expect(draft.get('fixture', 'a', 'dimmer')).toBeUndefined()
  })

  it('leaves nothing where none was sent before it, or that one was refused or undone', () => {
    const draft = new CueRowDraft()
    draft.drop(send(draft, '10'))
    expect(draft.size).toBe(0)
    const refused = send(draft, '10')
    const later = send(draft, '20')
    draft.markFailed(refused)
    draft.drop(later)
    expect(draft.size).toBe(0)
    draft.markSaved(send(draft, '10'), 50)
    draft.discardSaved()
    draft.drop(send(draft, '20'))
    expect(draft.size).toBe(0)
  })

  it('says a value typed over one on its way was sent, so taking the row away is written', () => {
    const draft = new CueRowDraft()
    send(draft, '10')
    draft.set('fixture', 'a', 'dimmer', '20')
    expect(draft.isSent(KEY)).toBe(true)
  })
})
