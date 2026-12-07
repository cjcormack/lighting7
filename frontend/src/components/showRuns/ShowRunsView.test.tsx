// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { SHOW_STOPPED, type ShowRun, type ShowTimeState } from '@/api/showTimeApi'

const { data, calls, navigate } = vi.hoisted(() => ({
  data: {
    runs: [] as ShowRun[],
    live: null as unknown as ShowTimeState,
    role: 'ADMIN' as 'ADMIN' | 'OPERATOR',
    phone: false,
    now: 0,
    tickActive: false,
  },
  calls: { updateRun: vi.fn(), deleteRun: vi.fn() },
  navigate: vi.fn(),
}))
vi.mock('react-router', async (importOriginal) => ({ ...(await importOriginal<object>()), useNavigate: () => navigate }))
vi.mock('@/store/showTime', () => ({
  useShowRunsQuery: () => ({ data: data.runs, isLoading: false, isError: false }),
  useShowTime: () => data.live,
  useUpdateShowRunMutation: () => [(arg: unknown) => (calls.updateRun(arg), { unwrap: () => Promise.resolve() }), { isLoading: false }],
  useDeleteShowRunMutation: () => [(arg: unknown) => (calls.deleteRun(arg), { unwrap: () => Promise.resolve() }), { isLoading: false }],
}))
vi.mock('@/store/auth', () => ({ useAuthStatusQuery: () => ({ data: { user: { role: data.role } } }) }))
vi.mock('@/store/projects', () => ({ useProjectListQuery: () => ({ data: [] }) }))
vi.mock('@/hooks/useContainerBand', () => ({ useNarrowContainer: () => [() => {}, data.phone] }))
vi.mock('@/lib/secondTicker', () => ({
  useSecondTickWhile: (active: boolean) => {
    data.tickActive = active
    return data.now
  },
}))

import { ShowRunsView } from './ShowRunsView'

const t = (h: number, m: number) => new Date(2026, 11, 6, h, m).toISOString()

function run(uuid: string, kind: ShowRun['kind'], over: Partial<ShowRun> = {}): ShowRun {
  return {
    uuid,
    kind,
    startedAt: t(19, 0),
    endedAt: t(21, 30),
    endedBy: 'DOWN',
    curtainAt: t(19, 30),
    marks: [
      { uuid: `${uuid}-pre`, kind: 'PHASE', phase: 'PRE_SHOW', startedAt: t(19, 0), endedAt: t(19, 32) },
      { uuid: `${uuid}-a1`, kind: 'PHASE', phase: 'ACT', bookmarkUuid: 'b1', title: 'Act 1', cueNumber: '1', startedAt: t(19, 32), endedAt: t(20, 10) },
      { uuid: `${uuid}-s1`, kind: 'SCENE', bookmarkUuid: 's1', label: '1', title: 'The kitchen', startedAt: t(19, 32), endedAt: t(20, 10) },
      { uuid: `${uuid}-stop`, kind: 'STOP', startedAt: t(20, 10), endedAt: t(20, 20) },
      { uuid: `${uuid}-a1b`, kind: 'PHASE', phase: 'ACT', bookmarkUuid: 'b1', title: 'Act 1', startedAt: t(20, 20), endedAt: t(21, 30) },
      { uuid: `${uuid}-down`, kind: 'PHASE', phase: 'DOWN', startedAt: t(21, 30) },
    ],
    ...over,
  }
}

const show = (runUuid: string | null = null) =>
  render(
    <MemoryRouter>
      <ShowRunsView projectId={7} projectName="Panto" runUuid={runUuid} />
    </MemoryRouter>,
  )

const report = () => within(screen.getByRole('region', { name: 'Run report' }))

beforeEach(() => {
  data.runs = [run('r1', 'PERFORMANCE', { showReport: 'Smooth.' }), run('r2', 'TECH'), run('r3', 'PREVIEW')]
  data.live = SHOW_STOPPED
  data.role = 'ADMIN'
  data.phone = false
  data.now = Date.parse(t(22, 0))
  Object.values(calls).forEach((fn) => fn.mockReset())
  navigate.mockReset()
})

afterEach(cleanup)

describe('ShowRunsView — the list', () => {
  it('lists every run and filters by type, the newest selected first', () => {
    show()
    const list = within(screen.getByRole('navigation', { name: 'Runs' }))
    expect(list.getAllByRole('button')).toHaveLength(3)
    expect(report().getByRole('heading')).toHaveTextContent(/^Performance · .*6.* · Evening$/)
    fireEvent.click(screen.getByRole('radio', { name: 'Performances' }))
    expect(list.getAllByRole('button').map((b) => b.getAttribute('data-run'))).toEqual(['r1', 'r3'])
    fireEvent.click(screen.getByRole('radio', { name: 'Tech' }))
    expect(list.getAllByRole('button').map((b) => b.getAttribute('data-run'))).toEqual(['r2'])
  })

  it('opens a run’s report at its own path', () => {
    show()
    fireEvent.click(document.querySelector('[data-run="r2"]')!)
    expect(navigate).toHaveBeenCalledWith('/projects/7/show/runs/r2', { replace: true })
  })

  it('draws each run’s bar with its stop', () => {
    show()
    const bar = document.querySelector('[data-run="r1"] [data-run-bar]')!
    expect([...bar.querySelectorAll('[data-segment]')].map((s) => s.getAttribute('data-segment'))).toEqual(['house', 'act', 'stop', 'act'])
  })
})

describe('ShowRunsView — the report', () => {
  it('gives the four totals, the stop in its table and each act against the average', () => {
    data.runs[2] = run('r3', 'PREVIEW', {
      marks: run('r3', 'PREVIEW').marks.map((m) => (m.uuid === 'r3-a1b' ? { ...m, endedAt: t(21, 0) } : m)),
    })
    show('r1')
    expect(report().getByText('Running time').nextSibling).toHaveTextContent('1:48:00')
    expect(report().getByText('Acting time').nextSibling).toHaveTextContent('1:48:00')
    expect(report().getByText('Curtain up').nextSibling).toHaveTextContent('19:32 +2:00')
    const rows = [...document.querySelectorAll('[data-report-row]')].map((r) => r.getAttribute('data-report-row'))
    expect(rows).toEqual(['PHASE', 'PHASE', 'SCENE', 'STOP', 'PHASE', 'PHASE'])
    // Tonight's Act 1 is 1:48 against the preview's 1:18; the tech run is not averaged.
    expect(report().getAllByText('+30:00')).toHaveLength(1)
    expect(document.querySelectorAll('[data-average-tick]').length).toBeGreaterThan(0)
  })

  it('changes the run’s type and saves the show report on blur', () => {
    show('r1')
    fireEvent.click(report().getByRole('combobox', { name: 'Run type' }))
    fireEvent.click(screen.getByRole('option', { name: 'Preview' }))
    expect(calls.updateRun).toHaveBeenCalledWith({ projectId: 7, uuid: 'r1', kind: 'PREVIEW' })
    const field = report().getByLabelText('Show report')
    expect(field).toHaveValue('Smooth.')
    fireEvent.change(field, { target: { value: 'A late start.' } })
    expect(calls.updateRun).toHaveBeenCalledTimes(1)
    fireEvent.blur(field)
    expect(calls.updateRun).toHaveBeenLastCalledWith({ projectId: 7, uuid: 'r1', showReport: 'A late start.' })
  })

  it('lets an admin delete a run after a confirm, and an operator not at all', async () => {
    show('r1')
    fireEvent.click(report().getByRole('button', { name: 'Delete run' }))
    expect(calls.deleteRun).not.toHaveBeenCalled()
    fireEvent.click(screen.getByRole('button', { name: 'Delete' }))
    expect(calls.deleteRun).toHaveBeenCalledWith({ projectId: 7, uuid: 'r1' })
    cleanup()
    data.role = 'OPERATOR'
    show('r1')
    expect(report().queryByRole('button', { name: 'Delete run' })).toBeNull()
  })

  it('reads a run still open live, ticking only while one is', () => {
    show('r1')
    expect(data.tickActive).toBe(false)
    cleanup()
    const open = run('r4', 'PERFORMANCE', { endedAt: null, endedBy: null })
    open.marks = open.marks.slice(0, 2).map((m) => (m.uuid === 'r4-a1' ? { ...m, endedAt: null } : m))
    data.runs = [open, ...data.runs]
    data.live = { ...SHOW_STOPPED, projectId: 7, running: true, runId: 'r4', kind: 'PERFORMANCE', phase: 'ACT' }
    data.now = Date.parse(t(19, 42))
    show('r4')
    expect(data.tickActive).toBe(true)
    expect(report().getByText('Live')).toBeInTheDocument()
    expect(report().getByText('Running time').nextSibling).toHaveTextContent('0:10:00')
    expect(report().getByText('running')).toBeInTheDocument()
  })
})

describe('ShowRunsView — on a phone', () => {
  it('picks a run, puts the totals two by two and folds each act’s scenes', () => {
    data.phone = true
    show('r1')
    expect(screen.queryByRole('navigation', { name: 'Runs' })).toBeNull()
    expect(screen.getByRole('combobox', { name: 'Run' })).toHaveTextContent(/^Performance · .*6.* · Evening$/)
    expect(screen.getByText('Running time').closest('dl')).toHaveClass('grid-cols-2')
    expect(document.querySelector('[data-report-row="SCENE"]')).toBeNull()
    fireEvent.click(report().getAllByRole('button', { name: 'Act 1' })[0])
    expect(document.querySelector('[data-report-row="SCENE"]')).toHaveTextContent('1 The kitchen')
  })
})
