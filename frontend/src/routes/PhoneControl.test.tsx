// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ReactNode } from 'react'
import type { FixturePatch } from '@/api/patchApi'
import type { RiggingDto } from '@/api/riggingApi'
import type { GroupColourAttributeDescriptor } from '@/api/groupsApi'
import { NO_CHECK } from '@/api/checkWsApi'
import { TooltipProvider } from '@/components/ui/tooltip'
import { PhoneChromeContext } from '@/components/phone/phoneChromeContext'
import { resetEditorSurfaceMedia } from '@/components/editor/EditorSurface'
import { chan, groupSummary, makeFixture, sliderProp } from '@/test/fixtureFactories'

/**
 * Control against a fake rig: the groups, then the fixtures under their bars with their levels; the
 * filter by name, key and address; and a tap opening the fixture sheet over the list, not modal, on a
 * fixture or a group, a second tap moving it.
 */

let onRig = true
const sheets = vi.hoisted(() => ({ props: [] as { host: string; fixture?: { key: string }; group?: { name: string } }[] }))

vi.mock('@/components/fixtureSheet/FixtureSheet', () => ({
  FixtureSheet: (props: { host: string; fixture?: { key: string }; group?: { name: string }; titleComponent?: (p: { children?: ReactNode }) => ReactNode }) => {
    sheets.props.push(props)
    const Title = props.titleComponent ?? 'div'
    return (
      <div data-testid="sheet" data-host={props.host}>
        <Title>{props.fixture?.key ?? props.group?.name}</Title>
      </div>
    )
  },
}))

// LX1 runs across the stage, so it reads from stage left: the greater offset first.
const LX1 = { id: 1, uuid: 'r-lx1', name: 'LX1', sortOrder: 2, positionX: 0, positionY: 0, positionZ: 6 } as RiggingDto
const LX2 = { id: 2, uuid: 'r-lx2', name: 'LX2', sortOrder: 1, positionX: 0, positionY: 2, positionZ: 6 } as RiggingDto
const patch = (key: string, displayName: string, over: Partial<FixturePatch>): FixturePatch =>
  ({ uuid: `p-${key}`, key, displayName, riggingUuid: null, sortOrder: 0, universe: 1, startChannel: 1, channelCount: 1, stageX: null, stageY: 0, stageZ: 0, ...over }) as FixturePatch
const PATCHES = [
  patch('lx1-a', 'LX1 Fresnel A', { riggingUuid: 'r-lx1', stageX: -1, sortOrder: 1, startChannel: 1 }),
  patch('lx1-b', 'LX1 Fresnel B', { riggingUuid: 'r-lx1', stageX: 1, sortOrder: 2, startChannel: 2 }),
  patch('orbit-sr', 'LX2 Orbit 70 SR', { riggingUuid: 'r-lx2', stageX: 0, sortOrder: 3, universe: 2, startChannel: 10, channelCount: 16 }),
  patch('floor', 'Floor can', { sortOrder: 4, startChannel: 40 }),
  patch('pixels', 'Pixel bar', { sortOrder: 5, universe: 3, startChannel: 1, channelCount: 6 }),
]
const ORBIT = makeFixture('orbit-sr', [sliderProp('dimmer', 'dimmer', chan(11, 2))])
const LX1_B = makeFixture('lx1-b', [])
// A pixel bar with no dimmer: its colour is on its two heads.
const PIXEL_COLOUR: GroupColourAttributeDescriptor = {
  type: 'colour',
  name: 'rgbColour',
  displayName: 'Colour',
  category: 'colour',
  memberColourChannels: [
    { fixtureKey: 'pixels.pixel-0', redChannel: chan(1, 3), greenChannel: chan(2, 3), blueChannel: chan(3, 3) },
    { fixtureKey: 'pixels.pixel-1', redChannel: chan(4, 3), greenChannel: chan(5, 3), blueChannel: chan(6, 3) },
  ],
}
const PIXELS = makeFixture('pixels', [], { elementGroupAttributes: [PIXEL_COLOUR] })

vi.mock('@/store/projects', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/store/projects')>()),
  useProjectListQuery: () => ({ data: [{ id: 18, name: 'Sleeping Beauty', description: null, isCurrent: onRig, kind: 'SHOW' }], isError: false }),
}))
vi.mock('@/store/patches', () => ({ useVisiblePatchListQuery: () => ({ data: PATCHES }) }))
vi.mock('@/store/riggings', () => ({ useRiggingListQuery: () => ({ data: [LX1, LX2] }) }))
vi.mock('@/store/groups', () => ({
  useGroupListQuery: () => ({ data: [groupSummary('Front wash', 4), groupSummary('LX2 Orbits', 2)] }),
}))
vi.mock('@/hooks/useFixtureLookup', () => ({
  useFixtureLookup: () => ({
    fixtureByKey: new Map([['orbit-sr', ORBIT], ['lx1-b', LX1_B], ['pixels', PIXELS]]),
    typeByKey: new Map(),
  }),
}))
vi.mock('@/hooks/useGroupAttributeValues', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@/hooks/useGroupAttributeValues')>()),
  useGroupColourValues: () => ({
    members: [
      { fixtureKey: 'pixels.pixel-0', r: 51, g: 0, b: 0 },
      { fixtureKey: 'pixels.pixel-1', r: 0, g: 0, b: 255 },
    ],
  }),
}))
vi.mock('@/hooks/useAttributeValues', () => ({
  useSliderValue: () => 153,
  useColourValue: () => ({ r: 0, g: 0, b: 0 }),
}))
vi.mock('@/store/status', () => ({ useIsDeskConnected: () => true, useReconnectMutation: () => [vi.fn()] }))
vi.mock('@/store/check', () => ({ useCheck: () => NO_CHECK, useEndCheckMutation: () => [vi.fn(), { isLoading: false }] }))
vi.mock('@/store/venueHold', () => ({ useVenueHold: () => ({ projectId: null, held: false }) }))
vi.mock('@/components/venue/VenueHeldChip', () => ({ VenueHeldChip: () => null }))
vi.mock('@/components/rigSafety/RigSafetyBanner', () => ({ RigSafetyImmersiveChip: () => null }))

const { PhoneControl } = await import('./PhoneControl')

function draw() {
  return render(
    <TooltipProvider>
      <MemoryRouter initialEntries={['/projects/18/phone/control']}>
        <PhoneChromeContext.Provider value="/projects/18/phone">
          <Routes>
            <Route path="/projects/:projectId/phone/control" element={<PhoneControl />} />
          </Routes>
        </PhoneChromeContext.Provider>
      </MemoryRouter>
    </TooltipProvider>,
  )
}

const sectionIds = () =>
  [...document.querySelectorAll('[data-control-section]')].map((s) => s.getAttribute('data-control-section'))
const fixtureKeys = () =>
  [...document.querySelectorAll('[data-control-fixture]')].map((r) => r.getAttribute('data-control-fixture'))
const row = (key: string) => document.querySelector(`[data-control-fixture="${key}"]`) as HTMLElement
const stubMedia = (matches: (query: string) => boolean) =>
  vi.stubGlobal('matchMedia', (query: string) => ({
    matches: matches(query),
    media: query,
    onchange: null,
    addEventListener: () => {},
    removeEventListener: () => {},
    addListener: () => {},
    removeListener: () => {},
    dispatchEvent: () => false,
  }))
const filter = (text: string) => fireEvent.change(screen.getByLabelText('Filter fixtures and groups'), { target: { value: text } })

beforeEach(() => {
  onRig = true
  sheets.props = []
  vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined)
  vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => {})
  resetEditorSurfaceMedia()
  // An upright phone: narrow, so the editor kit's form is the bottom sheet.
  stubMedia((query) => query.includes('max-width'))
})
afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
  resetEditorSurfaceMedia()
})

describe('Control', () => {
  it('lists the groups, then the fixtures under their bars in Check’s order, each with its level', () => {
    draw()
    expect(sectionIds()).toEqual(['groups', 'bar:r-lx2', 'bar:r-lx1', 'no-bar'])
    expect(document.querySelector('[data-control-group="Front wash"]')).toHaveTextContent('4')
    expect(fixtureKeys()).toEqual(['orbit-sr', 'lx1-b', 'lx1-a', 'floor', 'pixels'])
    expect(within(row('orbit-sr')).getByText('60%')).toBeInTheDocument()
    expect(row('orbit-sr')).toHaveTextContent('2-010')
    // A fixture with no dimmer or colour draws no level, nor one the lookup has not got.
    expect(row('lx1-b').querySelector('[data-control-level]')).toBeNull()
    expect(row('floor').querySelector('[data-control-level]')).toBeNull()
    // A pixel bar with no dimmer reads its heads' brightest emitters.
    expect(within(row('pixels')).getByText('20-100%')).toBeInTheDocument()
  })

  it('filters by name, key and address, groups by name', () => {
    draw()
    filter('orbit')
    expect(fixtureKeys()).toEqual(['orbit-sr'])
    expect(document.querySelector('[data-control-group="LX2 Orbits"]')).not.toBeNull()
    expect(document.querySelector('[data-control-group="Front wash"]')).toBeNull()

    filter('lx1-a')
    expect(fixtureKeys()).toEqual(['lx1-a'])

    // Universe 2, channel 14: inside the Orbit's sixteen from 10.
    filter('2/14')
    expect(fixtureKeys()).toEqual(['orbit-sr'])
    expect(sectionIds()).toEqual(['bar:r-lx2'])

    filter('1/')
    expect(fixtureKeys()).toEqual(['lx1-b', 'lx1-a', 'floor'])

    filter('gobo')
    expect(screen.getByText('Nothing matches “gobo”.')).toBeInTheDocument()
  })

  it('opens the fixture sheet on a fixture over the list, not modal, and moves it on a second tap', () => {
    draw()
    expect(screen.queryByTestId('sheet')).toBeNull()
    fireEvent.click(row('orbit-sr'))
    const sheet = document.querySelector('[data-control-sheet="bottom"]') as HTMLElement
    expect(sheet).not.toBeNull()
    expect(sheet.getAttribute('data-height')).toBe('half')
    expect(sheets.props.at(-1)).toMatchObject({ host: 'phone', fixture: { key: 'orbit-sr' } })
    expect(row('orbit-sr').getAttribute('aria-current')).toBe('true')
    // Not modal: the list behind is still there to tap.
    expect(row('lx1-b').closest('[aria-hidden="true"]')).toBeNull()

    fireEvent.click(row('lx1-b'))
    expect(screen.getByTestId('sheet')).toHaveTextContent('lx1-b')
    expect(row('lx1-b').getAttribute('aria-current')).toBe('true')
    expect(row('orbit-sr').hasAttribute('aria-current')).toBe(false)
  })

  it('on the bottom sheet, gives the list room at its foot and scrolls the tapped row above the sheet', async () => {
    const scroll = vi.spyOn(Element.prototype, 'scrollIntoView')
    draw()
    expect(document.querySelector('[data-control-spacer]')).toBeNull()
    fireEvent.click(row('floor'))
    expect(document.querySelector('[data-control-spacer]')).not.toBeNull()
    await vi.waitFor(() => expect(scroll).toHaveBeenCalledWith({ block: 'nearest', behavior: 'smooth' }))
    expect(scroll.mock.contexts.at(-1)).toBe(row('floor'))
  })

  it('on a desk browser, opens the right-hand sheet, which a press outside leaves open', async () => {
    stubMedia(() => false)
    const scroll = vi.spyOn(Element.prototype, 'scrollIntoView')
    draw()
    fireEvent.click(row('orbit-sr'))
    expect(document.querySelector('[data-control-sheet="side"]')).not.toBeNull()
    expect(document.querySelector('[data-control-spacer]')).toBeNull()
    // Radix listens for an outside press from the tick after it opens.
    await act(() => new Promise((resolve) => setTimeout(resolve, 0)))
    const press = (el: Element) => {
      fireEvent.pointerDown(el)
      fireEvent.click(el)
    }
    press(screen.getByText('Groups'))
    expect(document.querySelector('[data-control-sheet="side"]')).toHaveAttribute('data-state', 'open')
    expect(row('orbit-sr').getAttribute('aria-current')).toBe('true')
    press(row('lx1-b'))
    expect(document.querySelector('[data-control-sheet="side"]')).toHaveAttribute('data-state', 'open')
    expect(row('lx1-b').getAttribute('aria-current')).toBe('true')
    expect(scroll).not.toHaveBeenCalled()
  })

  it('opens the group sheet on a group', () => {
    draw()
    fireEvent.click(document.querySelector('[data-control-group="LX2 Orbits"]') as HTMLElement)
    expect(sheets.props.at(-1)).toMatchObject({ host: 'phone', group: { name: 'LX2 Orbits' } })
  })

  it('says the project is not on the rig, and lists nothing', () => {
    onRig = false
    draw()
    expect(document.querySelector('[data-not-on-rig]')).toHaveTextContent('Sleeping Beauty isn’t on the rig.')
    expect(document.querySelector('[data-phone-control]')).toBeNull()
  })
})
