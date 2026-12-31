// @vitest-environment jsdom
import { act, renderHook } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { PaletteSummary } from '@/api/palettesApi'
import type { AttributeFamily } from '@/lib/attributeFamily'

/**
 * The one press (apply-model plan §4.1): which route a source × gesture × scope sends, the pair it
 * sends, and how it reports. The desk owns every rule, so what is pinned is the send, never a
 * decision this side could get wrong in a way the desk would not catch.
 */
const calls = vi.hoisted(() => ({
  applyPalette: vi.fn(),
  togglePalette: vi.fn(),
  applyLook: vi.fn(),
  toggleLook: vi.fn(),
  absorb: vi.fn(),
  setValue: vi.fn(),
  pressPalette: vi.fn(),
  programmerFrame: vi.fn(),
  removeFx: vi.fn(),
}))
const answers = vi.hoisted(() => ({
  apply: { written: 1, skipped: [] } as Record<string, unknown>,
  look: { action: 'applied', fxCount: 0 } as Record<string, unknown>,
  absorb: 'absorbed' as string,
  lookPress: { action: 'applied', look: { id: 9, rows: [] } } as Record<string, unknown> | 'keep' | null,
  toggle: { action: 'applied', fxCount: 0 } as Record<string, unknown>,
}))
function mutation(spy: (args: unknown) => void, answer: () => unknown) {
  return () => [
    (args: unknown) => {
      spy(args)
      return { unwrap: () => Promise.resolve(answer()) }
    },
  ]
}
vi.mock('@/store/palettes', () => ({
  useApplyPaletteMutation: mutation(calls.applyPalette, () => answers.apply),
  useTogglePaletteMutation: mutation(calls.togglePalette, () => answers.toggle),
}))
vi.mock('@/store/looks', () => ({
  useApplyLookMutation: mutation(calls.applyLook, () => ({ written: 2, fxIds: [] })),
  useToggleLookMutation: mutation(calls.toggleLook, () => answers.look),
}))
vi.mock('@/store/fixtureFx', () => ({
  useRemoveFxMutation: mutation(calls.removeFx, () => undefined),
}))
// Nothing here may reach the programmer's socket: every arm is REST, and a focused Look's arm writes
// the Look. The proxy fails the test the moment anything asks for the programmer API.
vi.mock('@/api/lightingApi', () => ({
  lightingApi: new Proxy({}, { get: (_t, key) => { calls.programmerFrame(key); return undefined } }),
}))

const toast = vi.hoisted(() => ({ success: vi.fn(), warning: vi.fn(), error: vi.fn(), info: vi.fn() }))
vi.mock('sonner', () => ({ toast }))
vi.mock('@/store/errorToastMiddleware', () => ({ ignoreReportedError: () => {} }))

const scope = vi.hoisted(() => ({ current: null as null | { kind: string; layerId?: number } }))
const lookStore = vi.hoisted(() => ({ current: null as unknown }))
vi.mock('@/components/programmer/ProgrammerScope', () => ({ useProgrammerScope: () => scope.current }))
vi.mock('@/components/programmer/LookRowStore', () => ({ useLookRowStore: () => lookStore.current }))

const cueArm = vi.hoisted(() => ({ current: null as unknown }))
vi.mock('@/components/press/pressCue', () => ({ usePressCue: () => cueArm.current }))

const marquee = vi.hoisted(() => ({ current: null as unknown }))
vi.mock('@/components/fixtures-list/marqueeContext', () => ({ useMarquee: () => marquee.current }))

const desk = vi.hoisted(() => ({
  following: true,
  pair: { targets: [] as { type: string; key: string }[], families: null as AttributeFamily[] | null },
  local: { targets: [] as { type: string; key: string }[], families: null as AttributeFamily[] | null },
}))
vi.mock('@/store/selection', () => ({
  usePressFamilies: (local: AttributeFamily[] | null) => (desk.following ? desk.pair.families : local),
  useSelectionPair: () => (desk.following ? desk.pair : desk.local),
}))

const { leftOutMessage, usePress, useWindowPaletteFit, useWindowPress } = await import('./usePress')

const AMBER = {
  id: 1,
  name: 'Amber',
  kind: 'value',
  family: 'COLOUR',
  isGeneric: true,
  rows: [],
} as unknown as PaletteSummary
const BREATHE = { ...AMBER, id: 2, name: 'Breathe', kind: 'fx' } as PaletteSummary
const HEX = [{ type: 'fixture' as const, key: 'hex-1' }]

beforeEach(() => {
  for (const spy of Object.values(calls)) spy.mockClear()
  for (const spy of Object.values(toast)) spy.mockClear()
  answers.apply = { written: 1, skipped: [] }
  answers.absorb = 'absorbed'
  answers.toggle = { action: 'applied', fxCount: 0 }
  scope.current = { kind: 'all' }
  lookStore.current = null
  cueArm.current = null
  marquee.current = null
  desk.following = true
  desk.pair = { targets: HEX, families: null }
  desk.local = { targets: [], families: null }
})

async function send(...args: Parameters<ReturnType<typeof usePress>['press']>) {
  const { result } = renderHook(() => useWindowPress(1))
  let landed: Awaited<ReturnType<ReturnType<typeof usePress>['press']>> = null
  await act(async () => {
    landed = await result.current.press(...args)
  })
  return landed
}

describe('usePress — the programmer', () => {
  it('a press puts a palette on as a layer that tracks it', async () => {
    await send({ kind: 'palette', palette: AMBER }, 'press')
    expect(calls.togglePalette).toHaveBeenCalledWith({
      projectId: 1,
      paletteId: 1,
      targets: HEX,
      attributeMask: 'COLOUR',
      families: undefined,
    })
    expect(calls.applyPalette).not.toHaveBeenCalled()
  })

  it('a press says once what it left out, and nothing when it left nothing out', async () => {
    answers.toggle = { action: 'applied', fxCount: 0, omitted: ['spot-1', 'spot-4'], notCovered: ['hex-1'] }
    await send({ kind: 'palette', palette: AMBER }, 'press')
    expect(toast.info).toHaveBeenCalledWith('Amber: its spot-1, spot-4 were left out · it has nothing for hex-1', expect.anything())

    toast.info.mockClear()
    answers.toggle = { action: 'removed', fxCount: 0, omitted: ['spot-1'] }
    await send({ kind: 'palette', palette: AMBER }, 'press')
    answers.toggle = { action: 'applied', fxCount: 0 }
    await send({ kind: 'palette', palette: AMBER }, 'press')
    expect(toast.info).not.toHaveBeenCalled()
  })

  it('Apply as values is the palette’s apply route', async () => {
    await send({ kind: 'palette', palette: AMBER }, 'asValues')
    expect(calls.applyPalette).toHaveBeenCalledWith({ projectId: 1, paletteId: 1, targets: HEX, families: undefined })
    expect(calls.togglePalette).not.toHaveBeenCalled()
  })

  it('a Look presses its toggle, and Apply as values its apply, naming neither the targets nor the mask', async () => {
    // A Look lands whole (absolute-looks plan D1, D3), whatever the pair holds.
    desk.pair = { targets: HEX, families: ['COLOUR'] }
    await send({ kind: 'look', look: { id: 7, name: 'Warm' } }, 'press')
    expect(calls.toggleLook).toHaveBeenCalledWith({ projectId: 1, lookId: 7 })
    await send({ kind: 'look', look: { id: 7, name: 'Warm' } }, 'asValues')
    expect(calls.applyLook).toHaveBeenCalledWith({ projectId: 1, lookId: 7 })
  })


  it('refuses a generic palette with no targets, which the palette routes would land nowhere', async () => {
    desk.pair = { targets: [], families: null }
    expect(await send({ kind: 'palette', palette: AMBER }, 'press')).toBeNull()
    expect(await send({ kind: 'palette', palette: AMBER }, 'asValues')).toBeNull()
    expect(calls.togglePalette).not.toHaveBeenCalled()
    expect(calls.applyPalette).not.toHaveBeenCalled()
    expect(toast.error).toHaveBeenCalledWith('Select the fixtures this should land on first')
  })

  it('refuses a per-fixture palette applied as values with no targets — the apply has no own heads', async () => {
    desk.pair = { targets: [], families: null }
    expect(await send({ kind: 'palette', palette: { ...AMBER, isGeneric: false } }, 'asValues')).toBeNull()
    expect(calls.applyPalette).not.toHaveBeenCalled()
  })

  it('sends a per-fixture palette with no targets — it names its own heads', async () => {
    desk.pair = { targets: [], families: null }
    await send({ kind: 'palette', palette: { ...AMBER, isGeneric: false } }, 'press')
    expect(calls.togglePalette).toHaveBeenCalledWith(expect.objectContaining({ targets: [] }))
  })

  it('says whether the press put the record on or took it off', async () => {
    expect(await send({ kind: 'palette', palette: AMBER }, 'press')).toBe('on')
    answers.look = { action: 'removed', fxCount: 0 }
    expect(await send({ kind: 'look', look: { id: 7, name: 'Warm' } }, 'press')).toBe('off')
  })
})

describe('usePress — the pair', () => {
  it('is the desk’s while following and the window’s own when unlinked', async () => {
    await send({ kind: 'palette', palette: AMBER }, 'press')
    expect(calls.togglePalette).toHaveBeenLastCalledWith(expect.objectContaining({ targets: HEX }))

    desk.following = false
    desk.local = { targets: [{ type: 'group', key: 'wash' }], families: ['COLOUR'] }
    await send({ kind: 'palette', palette: AMBER }, 'press')
    expect(calls.togglePalette).toHaveBeenLastCalledWith(
      expect.objectContaining({ targets: [{ type: 'group', key: 'wash' }], families: ['COLOUR'] }),
    )
  })

  it('on the programmer, is the list’s own — an unlinked window presses what it shows', async () => {
    desk.following = false
    marquee.current = {
      press: { targets: [{ type: 'fixture', key: 'par-3' }], askedFamilies: ['INTENSITY'], targetFamilies: ['INTENSITY'], targetEmitters: [] },
    }
    await send({ kind: 'palette', palette: AMBER }, 'press')
    expect(calls.togglePalette).toHaveBeenLastCalledWith(
      expect.objectContaining({ targets: [{ type: 'fixture', key: 'par-3' }], families: ['INTENSITY'] }),
    )
  })

  it('takes a door’s own pair where it has one', async () => {
    const own = [{ type: 'fixture' as const, key: 'hex-9' }]
    const { result } = renderHook(() => usePress(1, { targets: own, families: null }))
    await act(async () => {
      await result.current.press({ kind: 'palette', palette: AMBER }, 'press')
    })
    expect(calls.togglePalette).toHaveBeenCalledWith(expect.objectContaining({ targets: own }))
  })
})

describe('usePress — a focused Look layer', () => {
  beforeEach(() => {
    scope.current = { kind: 'layer', layerId: 4 }
    lookStore.current = {
      projectId: 1,
      layerId: 4,
      lookId: 9,
      lookName: 'Night',
      setValue: calls.setValue,
      pressPalette: (press: unknown) => {
        calls.pressPalette(press)
        return Promise.resolve(answers.lookPress)
      },
      absorbFx: (fxIds: number[]) => {
        calls.absorb(fxIds)
        return Promise.resolve(answers.absorb)
      },
    }
    answers.lookPress = { action: 'applied', look: { id: 9, rows: [] } }
    answers.apply = {
      written: 1,
      skipped: [],
      values: [{ target: { type: 'fixture', key: 'hex-1' }, attribute: 'rgbColour', value: '#ff8800' }],
    }
  })

  it('writes a value palette’s references into the Look on a tap, and sends no programmer frame (palette-references D23)', async () => {
    const { result } = renderHook(() => useWindowPress(1))
    expect(result.current.into).toEqual({ kind: 'look', lookName: 'Night' })
    let landed: unknown
    await act(async () => {
      landed = await result.current.press({ kind: 'palette', palette: AMBER }, 'press')
    })
    expect(landed).toBe('into')
    expect(calls.pressPalette).toHaveBeenCalledWith({ paletteId: 1, targets: HEX })
    expect(calls.applyPalette).not.toHaveBeenCalled()
    expect(calls.setValue).not.toHaveBeenCalled()
    expect(calls.togglePalette).not.toHaveBeenCalled()
    expect(calls.programmerFrame).not.toHaveBeenCalled()
  })

  it('takes the references off again on a second tap', async () => {
    answers.lookPress = { action: 'removed', look: { id: 9, rows: [] } }
    expect(await send({ kind: 'palette', palette: AMBER }, 'press')).toBe('off')
    expect(calls.pressPalette).toHaveBeenCalledTimes(1)
  })

  it('carries the selection’s mask on the tap', async () => {
    desk.pair = { targets: HEX, families: ['COLOUR'] }
    await send({ kind: 'palette', palette: AMBER }, 'press')
    expect(calls.pressPalette).toHaveBeenCalledWith({ paletteId: 1, targets: HEX, families: ['COLOUR'] })
  })

  it('answers nothing for a refused tap', async () => {
    answers.lookPress = null
    expect(await send({ kind: 'palette', palette: AMBER }, 'press')).toBeNull()
  })

  it('writes a palette’s literals into the Look’s draft on ⌥click, and sends no programmer frame', async () => {
    const { result } = renderHook(() => useWindowPress(1))
    await act(async () => {
      await result.current.press({ kind: 'palette', palette: AMBER }, 'asValues')
    })
    expect(calls.pressPalette).not.toHaveBeenCalled()
    expect(calls.applyPalette).toHaveBeenCalledWith({
      projectId: 1,
      paletteId: 1,
      targets: HEX,
      families: undefined,
      write: false,
    })
    expect(calls.setValue).toHaveBeenCalledWith('hex-1', 'rgbColour', '#ff8800')
    expect(calls.togglePalette).not.toHaveBeenCalled()
    expect(calls.programmerFrame).not.toHaveBeenCalled()
  })


  it('absorbs an effect palette’s effect into the Look', async () => {
    answers.apply = { written: 0, skipped: [], fxIds: [31] }
    await send({ kind: 'palette', palette: BREATHE }, 'press')
    expect(calls.applyPalette).toHaveBeenCalledWith(expect.not.objectContaining({ write: false }))
    expect(calls.absorb).toHaveBeenCalledWith([31])
  })

  it.each(['refused', 'cancel'])('takes the started effects off again when the absorb is %s — nothing is left on stage', async (answer) => {
    answers.apply = { written: 0, skipped: [], fxIds: [31, 32] }
    answers.absorb = answer
    expect(await send({ kind: 'palette', palette: BREATHE }, 'press')).toBeNull()
    expect(calls.removeFx).toHaveBeenCalledTimes(2)
    expect(calls.removeFx).toHaveBeenCalledWith(expect.objectContaining({ id: 31 }))
    expect(calls.removeFx).toHaveBeenCalledWith(expect.objectContaining({ id: 32 }))
  })

  it('leaves a kept effect on, the programmer’s own', async () => {
    answers.apply = { written: 0, skipped: [], fxIds: [31] }
    answers.absorb = 'keep'
    expect(await send({ kind: 'palette', palette: BREATHE }, 'press')).toBe('on')
    expect(calls.removeFx).not.toHaveBeenCalled()
  })

  it('presses a palette kept out of the Look on the programmer instead', async () => {
    answers.lookPress = 'keep'
    expect(await send({ kind: 'palette', palette: AMBER }, 'press')).toBe('on')
    expect(calls.togglePalette).toHaveBeenCalledWith(expect.objectContaining({ projectId: 1, paletteId: 1, targets: HEX }))
  })

  it('starts an effect palette on every selected head, since a Look names no targets of its own', async () => {
    const both = [{ type: 'fixture' as const, key: 'hex-1' }, { type: 'fixture' as const, key: 'hex-9' }]
    desk.pair = { targets: both, families: null }
    answers.apply = { written: 0, skipped: [], fxIds: [31] }
    await send({ kind: 'palette', palette: BREATHE }, 'press')
    expect(calls.applyPalette).toHaveBeenCalledWith(expect.objectContaining({ targets: both }))
  })

  it('refuses a Look, since Looks don’t nest', async () => {
    const landed = await send({ kind: 'look', look: { id: 7, name: 'Warm' } }, 'press')
    expect(landed).toBeNull()
    expect(calls.toggleLook).not.toHaveBeenCalled()
    expect(calls.applyLook).not.toHaveBeenCalled()
    expect(toast.error).toHaveBeenCalledWith(expect.stringMatching(/Looks don’t nest/))
  })

  it('writes Local all the same for a door that asks for the programmer', async () => {
    const { result } = renderHook(() => usePress(1, { targets: HEX, families: null }, { scope: 'programmer' }))
    expect(result.current.into).toEqual({ kind: 'programmer' })
    await act(async () => {
      await result.current.press({ kind: 'palette', palette: AMBER }, 'press')
    })
    expect(calls.togglePalette).toHaveBeenCalled()
    expect(calls.setValue).not.toHaveBeenCalled()
  })
})

describe('useWindowPaletteFit — what the Stack table’s picker offers', () => {
  const fit = () => renderHook(() => useWindowPaletteFit()).result.current

  it('is the strip’s offer on the programmer: the marquee’s families, else what the heads can take', () => {
    const targets = [{ type: 'fixture', key: 'hex-1' }]
    marquee.current = { press: { targets, askedFamilies: ['COLOUR'], targetFamilies: ['COLOUR', 'BEAM'], targetEmitters: ['white'] } }
    expect(fit()).toEqual({ families: ['COLOUR'], emitters: ['white'] })
    marquee.current = { press: { targets, askedFamilies: null, targetFamilies: ['COLOUR', 'BEAM'], targetEmitters: ['white'] } }
    expect(fit()).toEqual({ families: ['COLOUR', 'BEAM'], emitters: ['white'] })
  })

  it('filters nothing with nothing selected, so a per-fixture palette naming an emitter is still offered', () => {
    marquee.current = { press: { targets: [], askedFamilies: null, targetFamilies: [], targetEmitters: [] } }
    expect(fit()).toEqual({ families: null, emitters: null })
    marquee.current = null
    expect(fit()).toEqual({ families: null, emitters: null })
  })
})

describe('usePress — in the cue editor (apply-model plan §3.6)', () => {
  function arm(action: 'applied' | 'removed' = 'applied', readOnly = false) {
    const value = {
      projectId: 1,
      cueId: 3,
      cueLabel: 'Q4',
      readOnly,
      layered: new Set<string>(),
      effects: [],
      pressLayer: vi.fn(() => Promise.resolve({ action, cue: {} })),
      landValues: vi.fn((values: readonly unknown[]) => values.length),
      pickFx: vi.fn(() => Promise.resolve(true)),
    }
    cueArm.current = value
    return value
  }

  it('a palette or a Look press is the cue’s layer press, with the pair, and nothing else is sent', async () => {
    const cue = arm()
    desk.pair = { targets: HEX, families: ['COLOUR'] }
    expect(await send({ kind: 'palette', palette: AMBER }, 'press')).toBe('on')
    expect(cue.pressLayer).toHaveBeenCalledWith({ paletteId: 1, targets: HEX, families: ['COLOUR'] })
    expect(await send({ kind: 'look', look: { id: 7, name: 'Warm' } }, 'press')).toBe('on')
    expect(cue.pressLayer).toHaveBeenLastCalledWith({ lookId: 7 })
    for (const spy of [calls.togglePalette, calls.toggleLook, calls.applyLook, calls.absorb, calls.programmerFrame]) {
      expect(spy).not.toHaveBeenCalled()
    }
  })

  it('answers off when the desk took it off, and names the cue as where presses go', async () => {
    arm('removed')
    expect(await send({ kind: 'palette', palette: AMBER }, 'press')).toBe('off')
    const { result } = renderHook(() => useWindowPress(1))
    expect(result.current.into).toEqual({ kind: 'cue', cueLabel: 'Q4' })
  })

  it('Apply as values lands a value palette’s literals as the cue’s own rows; a Look or an effect palette is refused', async () => {
    const cue = arm()
    answers.apply = { written: 1, skipped: [], values: [{ target: HEX[0], attribute: 'rgbColour', value: '#ff8800' }] }
    expect(await send({ kind: 'palette', palette: AMBER }, 'asValues')).toBe('into')
    expect(calls.applyPalette).toHaveBeenCalledWith({ projectId: 1, paletteId: 1, targets: HEX, families: undefined, write: false })
    expect(cue.landValues).toHaveBeenCalledWith([{ target: HEX[0], attribute: 'rgbColour', value: '#ff8800' }])
    expect(await send({ kind: 'palette', palette: BREATHE }, 'asValues')).toBeNull()
    expect(await send({ kind: 'look', look: { id: 7, name: 'Warm' } }, 'asValues')).toBeNull()
    expect(toast.error).toHaveBeenCalledTimes(2)
    expect(cue.pressLayer).not.toHaveBeenCalled()
  })

  it('a read-only cue refuses the press out loud and writes nothing', async () => {
    const cue = arm('applied', true)
    expect(await send({ kind: 'palette', palette: AMBER }, 'press')).toBeNull()
    expect(await send({ kind: 'palette', palette: AMBER }, 'asValues')).toBeNull()
    expect(toast.error).toHaveBeenCalledWith('Q4 is read-only here — nothing was written')
    expect(cue.pressLayer).not.toHaveBeenCalled()
    expect(calls.applyPalette).not.toHaveBeenCalled()
  })

  it('a door that writes Local whatever the window is pointed at ignores the cue', async () => {
    arm()
    const { result } = renderHook(() => usePress(1, { targets: HEX, families: null }, { scope: 'programmer' }))
    expect(result.current.into).toEqual({ kind: 'programmer' })
  })
})

describe('leftOutMessage', () => {
  it('names up to three heads, then counts the rest', () => {
    expect(leftOutMessage('DSR Focus', { omitted: ['spot-1'] })).toBe('DSR Focus: its spot-1 was left out')
    expect(leftOutMessage('DSR Focus', { notCovered: ['a', 'b', 'c', 'd', 'e'] })).toBe('DSR Focus: it has nothing for a, b and 3 more')
    expect(leftOutMessage('DSR Focus', {})).toBeNull()
  })
})
