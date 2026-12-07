// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { parseShowTimeFrame, SHOW_STOPPED, type ShowRun, type ShowSettings, type ShowTimeState } from '@/api/showTimeApi'

const { NOW, clock, live, calls, mutation, navigate } = vi.hoisted(() => {
  const NOW = new Date(2026, 11, 7, 20, 14, 22).getTime()
  const fn = () => vi.fn()
  const calls = { updateRun: fn(), updateSettings: fn(), setRecording: fn(), startAct: fn(), newRun: fn() }
  return {
    NOW,
    navigate: vi.fn(),
    clock: { now: NOW },
    live: {
      state: null as unknown as ShowTimeState,
      run: undefined as ShowRun | undefined,
      settings: { curtainTime: '19:30', intervalLengthMs: 1_200_000 } as ShowSettings | undefined,
    },
    calls,
    mutation: (call: (arg: unknown) => void) => () => [
      (arg: unknown) => {
        call(arg)
        return { unwrap: () => Promise.resolve() }
      },
      { isLoading: false },
    ],
  }
})
vi.mock('@/lib/secondTicker', () => ({ useSecondTick: () => clock.now }))
vi.mock('react-router', () => ({ useNavigate: () => navigate }))
vi.mock('@/store/showTime', () => ({
  useShowTime: () => live.state,
  useShowActs: () => [
    { stackId: 1, firstActEntryId: 2, title: 'Act 1' },
    { stackId: 2, firstActEntryId: 9, title: 'Act 2' },
  ],
  useShowRunQuery: (_: unknown, opts: { skip?: boolean }) => ({ currentData: opts.skip ? undefined : live.run }),
  useShowSettingsQuery: () => ({ data: live.settings }),
  useUpdateShowRunMutation: mutation(calls.updateRun),
  useUpdateShowSettingsMutation: mutation(calls.updateSettings),
  useSetShowRecordingMutation: mutation(calls.setRecording),
  useStartActNowMutation: mutation(calls.startAct),
  useNewShowRunMutation: mutation(calls.newRun),
}))

import { ShowTimeChip } from './ShowTimeChip'

const at = (state: Record<string, unknown>) =>
  parseShowTimeFrame(
    { type: 'showTime.state', projectId: 1, running: true, recorded: true, nextRecorded: true, kind: 'PERFORMANCE', runId: 'r1', ...state },
    NOW,
  )

/**
 * Whether [el] shows in a chip slot [width] wide: its own and its ancestors' `hidden` and min-width
 * container variants, applied as the browser applies them, smallest first.
 */
function shownAt(el: Element | null, width: number): boolean {
  for (let node = el; node != null && node !== document.body; node = node.parentElement) {
    const classes = (node.getAttribute('class') ?? '').split(/\s+/)
    let shown = !classes.includes('hidden')
    const variants = classes
      .map((c) => /^@\[(\d+)px\]:(hidden|inline|flex|block|inline-flex)$/.exec(c))
      .filter((m): m is RegExpExecArray => m != null)
      .map((m) => ({ at: Number(m[1]), shown: m[2] !== 'hidden' }))
      .sort((a, b) => a.at - b.at)
    for (const v of variants) if (v.at <= width) shown = v.shown
    if (!shown) return false
  }
  return true
}

/** The chip's words in a slot [width] wide, as a person would read them. */
function readAt(width: number): string {
  const chip = document.querySelector('[data-show-time-chip]')!
  const walker = document.createTreeWalker(chip, NodeFilter.SHOW_TEXT)
  const words: string[] = []
  for (let n = walker.nextNode(); n != null; n = walker.nextNode()) {
    if (shownAt(n.parentElement, width) && n.textContent!.trim() !== '') words.push(n.textContent!.trim())
  }
  return words.join(' ')
}

const glyphAt = (name: string, width: number) =>
  [...document.querySelectorAll(`[data-show-time-chip] .lucide-${name}`)].some((g) => shownAt(g, width))

beforeEach(() => {
  clock.now = NOW
  live.state = SHOW_STOPPED
  live.run = undefined
  Object.values(calls).forEach((fn) => fn.mockReset())
  navigate.mockReset()
})

afterEach(cleanup)

describe('ShowTimeChip — the rungs (D1, §4)', () => {
  it('names both readouts from 320px, and a countdown names what it counts to', () => {
    live.state = at({ phase: 'ACT', actLabel: 'Act 1', elapsedMs: 2_530_000 })
    render(<ShowTimeChip projectId={1} />)
    expect(readAt(400)).toBe('Time 20:14:22 Act 1 0:42:10')
    cleanup()
    live.state = at({ phase: 'INTERVAL', targetLabel: 'Act 2', elapsedMs: 0, remainingMs: 511_000 })
    render(<ShowTimeChip projectId={1} />)
    expect(readAt(320)).toBe('Time 20:14:22 Interval Act 2 in 8:31')
  })

  it('turns words to glyphs from 272px, keeping the phase name, a countdown a minus', () => {
    live.state = at({ phase: 'INTERVAL', targetLabel: 'Act 2', elapsedMs: 0, remainingMs: 511_000 })
    render(<ShowTimeChip projectId={1} />)
    expect(readAt(300)).toBe('20:14:22 Interval −8:31')
    expect(glyphAt('clock', 300)).toBe(true)
    expect(glyphAt('hourglass', 300)).toBe(true)
    expect(glyphAt('clock', 320)).toBe(false)
  })

  it('drops the clock’s seconds from 176px, the glyph alone saying up or down', () => {
    live.state = at({ phase: 'ACT', actLabel: 'Act 2', elapsedMs: 2_411_000 })
    render(<ShowTimeChip projectId={1} />)
    expect(readAt(200)).toBe('20:14 0:40:11')
    expect(glyphAt('timer', 200)).toBe(true)
  })

  it('stacks under 176px: the clock over the act as A1, A2', () => {
    live.state = at({ phase: 'ACT', actLabel: 'Act 2', elapsedMs: 2_411_000 })
    render(<ShowTimeChip projectId={1} />)
    expect(readAt(120)).toBe('20:14 A2 0:40:11')
    cleanup()
    live.state = at({ phase: 'INTERVAL', targetLabel: 'Act 2', elapsedMs: 0, remainingMs: -134_000 })
    render(<ShowTimeChip projectId={1} />)
    expect(readAt(120)).toBe('20:14 Int +2:14')
  })

  it('gives way when the header leaves it little room: the show half alone under 96px, nothing under 80px', () => {
    live.state = at({ phase: 'ACT', actLabel: 'Act 2', elapsedMs: 2_411_000 })
    render(<ShowTimeChip projectId={1} />)
    const chip = document.querySelector('[data-show-time-chip]')
    expect(readAt(90)).toBe('A2 0:40:11')
    expect(shownAt(chip, 80)).toBe(true)
    expect(shownAt(chip, 70)).toBe(false)
    cleanup()
    live.state = SHOW_STOPPED
    render(<ShowTimeChip projectId={1} />)
    expect(readAt(60)).toBe('20:14')
    expect(shownAt(document.querySelector('[data-show-time-chip]'), 40)).toBe(false)
  })
})

describe('ShowTimeChip — its states', () => {
  it('stopped: current time, and a dashed show half that keeps its place; narrow, the clock alone', () => {
    render(<ShowTimeChip projectId={1} />)
    expect(readAt(400)).toBe('Time 20:14:22 Show –:––:––')
    expect(readAt(120)).toBe('20:14')
    expect(document.querySelector('[data-rung="show"]')!.className).toContain('@[320px]:min-w-[11rem]')
    expect(screen.getByRole('button')).toHaveAttribute('aria-label', 'Current time 20:14; show time: show stopped')
  })

  it('running between phases: current time and a show half that says so, not the stopped dashes', () => {
    live.state = at({ phase: null })
    render(<ShowTimeChip projectId={1} />)
    expect(readAt(400)).toBe('Time 20:14:22 Show Running')
    expect(readAt(120)).toBe('20:14 Show On')
    expect(document.querySelector('[data-show-time-chip]')).toHaveAttribute('data-tone', 'running')
  })

  it('turns amber when a countdown passes zero, and counts on', () => {
    live.state = at({ phase: 'PRE_SHOW', targetLabel: 'Act 1', elapsedMs: 0, remainingMs: 2_000 })
    const { rerender } = render(<ShowTimeChip projectId={1} />)
    const chip = () => document.querySelector('[data-show-time-chip]')!
    expect(chip()).toHaveAttribute('data-tone', 'down')
    clock.now = NOW + 5_000
    rerender(<ShowTimeChip projectId={1} />)
    expect(chip()).toHaveAttribute('data-tone', 'over')
    expect(readAt(400)).toContain('Pre-show Act 1 +0:03')
    expect(document.querySelector('[data-rung="show"]')!.className).toContain('text-amber-600')
  })

  it('a run not recorded keeps counting, with a slashed record glyph at every width, and says so', () => {
    live.state = at({ phase: 'ACT', actLabel: 'Act 1', elapsedMs: 60_000, recorded: false, runId: null })
    render(<ShowTimeChip projectId={1} />)
    for (const width of [90, 120, 200, 300, 400]) expect(glyphAt('circle-off', width)).toBe(true)
    expect(readAt(400)).toBe('Time 20:14:22 Act 1 0:01:00')
    expect(screen.getByRole('button').getAttribute('aria-label')).toMatch(/not recorded$/)
  })
})

describe('ShowTimeChip — the panel’s writes (D9–D11, D16, D17)', () => {
  const run: ShowRun = {
    uuid: 'r1',
    kind: 'PERFORMANCE',
    startedAt: new Date(2026, 11, 7, 19, 0).toISOString(),
    curtainAt: new Date(2026, 11, 7, 19, 30).toISOString(),
    intervalLengthMs: 1_200_000,
    marks: [{ uuid: 'm1', kind: 'PHASE', phase: 'ACT', title: 'Act 1', startedAt: new Date(2026, 11, 7, 19, 33).toISOString() }],
  }
  const open = () => fireEvent.click(screen.getByRole('button', { name: /^Current time/ }))
  const panel = () => within(document.querySelector('[data-show-time-panel]') as HTMLElement)
  const choose = (option: string) => {
    fireEvent.click(panel().getByRole('combobox', { name: 'Run type' }))
    fireEvent.click(screen.getByRole('option', { name: option }))
  }

  it('lists tonight’s log and sets the run’s curtain on its show day', () => {
    live.state = at({ phase: 'ACT', actLabel: 'Act 1', elapsedMs: 60_000 })
    live.run = run
    render(<ShowTimeChip projectId={1} />)
    open()
    expect(panel().getByText('running')).toBeInTheDocument()
    const curtain = panel().getByLabelText('Curtain up · this performance')
    expect(curtain).toHaveValue('19:30')
    fireEvent.change(curtain, { target: { value: '19:45' } })
    fireEvent.blur(curtain)
    expect(calls.updateRun).toHaveBeenCalledWith({ projectId: 1, uuid: 'r1', curtainAt: new Date(2026, 11, 7, 19, 45).toISOString() })
  })

  it('shows a run not recorded its own curtain from the frame, read-only, and never writes the show’s', () => {
    live.state = at({ phase: 'ACT', actLabel: 'Act 1', elapsedMs: 60_000, recorded: false, runId: null, curtainAt: run.curtainAt })
    render(<ShowTimeChip projectId={1} />)
    open()
    const curtain = panel().getByLabelText('Curtain up · this performance')
    expect(curtain).toHaveValue('19:30')
    expect(curtain).toBeDisabled()
  })

  it('holds the curtain read-only while a recorded run is still loading', () => {
    live.state = at({ phase: 'ACT', actLabel: 'Act 1', elapsedMs: 60_000, curtainAt: run.curtainAt })
    render(<ShowTimeChip projectId={1} />)
    open()
    const curtain = panel().getByLabelText('Curtain up · this performance')
    expect(curtain).toHaveValue('19:30')
    expect(curtain).toBeDisabled()
  })

  it('with no run at all, sets the show’s curtain time, and says it is kept with the show', () => {
    render(<ShowTimeChip projectId={1} />)
    open()
    const curtain = panel().getByLabelText('Curtain up · kept with the show')
    expect(curtain).toHaveValue('19:30')
    fireEvent.change(curtain, { target: { value: '19:45' } })
    fireEvent.blur(curtain)
    expect(calls.updateSettings).toHaveBeenCalledWith({ projectId: 1, curtainTime: '19:45', intervalLengthMs: 1_200_000 })
    expect(calls.updateRun).not.toHaveBeenCalled()
  })

  it('asks before a new run after Down, since the desk opens it at once', async () => {
    live.state = at({ phase: 'DOWN', totalMs: 8_130_000 })
    render(<ShowTimeChip projectId={1} />)
    open()
    fireEvent.click(panel().getByRole('button', { name: 'New run' }))
    expect(screen.getByText('Start a new run?')).toBeInTheDocument()
    expect(calls.newRun).not.toHaveBeenCalled()
    fireEvent.click(screen.getByRole('button', { name: 'New run' }))
    expect(calls.newRun).toHaveBeenCalledWith(1)
  })

  it('keeps the run type select controlled from before a run to during one', () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const error = vi.spyOn(console, 'error').mockImplementation(() => {})
    const { rerender } = render(<ShowTimeChip projectId={1} />)
    open()
    live.state = at({ phase: 'ACT', actLabel: 'Act 1', elapsedMs: 60_000 })
    rerender(<ShowTimeChip projectId={1} />)
    const said = [...warn.mock.calls, ...error.mock.calls].flat().join(' ')
    warn.mockRestore()
    error.mockRestore()
    expect(said).not.toMatch(/uncontrolled/i)
  })

  it('between phases, offers Start act now for the desk’s next act and asks before a new run', () => {
    live.state = at({ phase: null, targetLabel: 'Act 1' })
    render(<ShowTimeChip projectId={1} />)
    open()
    expect(panel().getByRole('button', { name: /Start act now/ })).toBeEnabled()
    fireEvent.click(panel().getByRole('button', { name: 'New run' }))
    expect(screen.getByText('Start a new run?')).toBeInTheDocument()
    expect(calls.newRun).not.toHaveBeenCalled()
  })

  it('after Down, Not recorded is the next Start’s: the finished run’s log stays, and a type turns recording back on', () => {
    live.state = at({ phase: 'DOWN', totalMs: 8_130_000, nextRecorded: false, cameDown: true })
    live.run = run
    render(<ShowTimeChip projectId={1} />)
    open()
    expect(panel().getByRole('combobox', { name: 'Run type' })).toHaveTextContent('Not recorded')
    expect(document.querySelector('[data-log-row]')).not.toBeNull()
    choose('Performance')
    expect(calls.updateRun).not.toHaveBeenCalled()
    expect(calls.setRecording).toHaveBeenCalledWith({ projectId: 1, recorded: true })
  })

  it('after Down, a type is the finished run’s, changed in place', () => {
    live.state = at({ phase: 'DOWN', totalMs: 8_130_000, cameDown: true })
    render(<ShowTimeChip projectId={1} />)
    open()
    choose('Preview')
    expect(calls.updateRun).toHaveBeenCalledWith({ projectId: 1, uuid: 'r1', kind: 'PREVIEW' })
    expect(calls.setRecording).not.toHaveBeenCalled()
  })

  it('after Down on a run with no row, a type is held for the next Start', () => {
    live.state = at({ phase: 'DOWN', totalMs: 8_130_000, runId: null, recorded: false, nextRecorded: false, cameDown: true })
    render(<ShowTimeChip projectId={1} />)
    open()
    choose('Preview')
    expect(calls.updateRun).not.toHaveBeenCalled()
    expect(calls.setRecording).toHaveBeenCalledWith({ projectId: 1, recorded: true, kind: 'PREVIEW' })
  })

  it('after a Stop, a type chosen on a run not recorded records it, since the next Start resumes it', () => {
    live.state = at({ running: false, recorded: false, nextRecorded: false, runId: null })
    render(<ShowTimeChip projectId={1} />)
    open()
    expect(panel().getByRole('combobox', { name: 'Run type' })).toHaveTextContent('Not recorded')
    choose('Dress rehearsal')
    expect(calls.setRecording).toHaveBeenCalledWith({ projectId: 1, recorded: true, kind: 'DRESS' })
    expect(calls.updateRun).not.toHaveBeenCalled()
  })

  it('after a Stop, asks before discarding a recorded run’s times', () => {
    live.state = at({ running: false })
    render(<ShowTimeChip projectId={1} />)
    open()
    choose('Not recorded')
    expect(screen.getByText('Discard this run’s times?')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Discard' }))
    expect(calls.setRecording).toHaveBeenCalledWith({ projectId: 1, recorded: false })
  })

  it('keeps the interval length with the show, in minutes', () => {
    live.state = at({ phase: 'ACT', actLabel: 'Act 1', elapsedMs: 60_000 })
    render(<ShowTimeChip projectId={1} />)
    open()
    const interval = panel().getByLabelText('Interval length · kept with the show')
    fireEvent.change(interval, { target: { value: '25' } })
    fireEvent.keyDown(interval, { key: 'Enter' })
    fireEvent.blur(interval)
    expect(calls.updateSettings).toHaveBeenCalledWith({ projectId: 1, curtainTime: '19:30', intervalLengthMs: 1_500_000 })
  })

  it('asks before Start act now, naming the act, and fires nothing until confirmed', async () => {
    live.state = at({ phase: 'INTERVAL', targetLabel: 'Act 2', elapsedMs: 0, remainingMs: 60_000 })
    render(<ShowTimeChip projectId={1} />)
    open()
    fireEvent.click(panel().getByRole('button', { name: /Start act now/ }))
    expect(screen.getByText('Start Act 2 now?')).toBeInTheDocument()
    expect(calls.startAct).not.toHaveBeenCalled()
    fireEvent.click(screen.getByRole('button', { name: 'Start Act 2' }))
    expect(calls.startAct).toHaveBeenCalledWith(1)
  })

  it('asks before discarding a recorded run’s times when Not recorded is chosen mid-run', () => {
    live.state = at({ phase: 'ACT', actLabel: 'Act 1', elapsedMs: 60_000 })
    render(<ShowTimeChip projectId={1} />)
    open()
    choose('Not recorded')
    expect(screen.getByText('Discard this run’s times?')).toBeInTheDocument()
    fireEvent.click(screen.getByRole('button', { name: 'Discard' }))
    expect(calls.setRecording).toHaveBeenCalledWith({ projectId: 1, recorded: false })
  })

  it('records a run not recorded from its Start when a type is chosen', () => {
    live.state = at({ phase: 'ACT', actLabel: 'Act 1', elapsedMs: 60_000, recorded: false, runId: null })
    render(<ShowTimeChip projectId={1} />)
    open()
    expect(panel().getByText(/nothing of this run is kept/)).toBeInTheDocument()
    choose('Dress rehearsal')
    expect(calls.setRecording).toHaveBeenCalledWith({ projectId: 1, recorded: true, kind: 'DRESS' })
  })

  it('changes a recorded run’s type in place', () => {
    live.state = at({ phase: 'ACT', actLabel: 'Act 1', elapsedMs: 60_000 })
    render(<ShowTimeChip projectId={1} />)
    open()
    choose('Preview')
    expect(calls.updateRun).toHaveBeenCalledWith({ projectId: 1, uuid: 'r1', kind: 'PREVIEW' })
  })

  it('links all runs, landing on tonight’s report when it is stored', () => {
    live.state = at({ phase: 'ACT', actLabel: 'Act 1', elapsedMs: 60_000 })
    render(<ShowTimeChip projectId={1} />)
    open()
    fireEvent.click(panel().getByRole('button', { name: 'All runs' }))
    expect(navigate).toHaveBeenCalledWith('/projects/1/show/runs/r1')
    expect(document.querySelector('[data-show-time-panel]')).toBeNull()
  })
})
