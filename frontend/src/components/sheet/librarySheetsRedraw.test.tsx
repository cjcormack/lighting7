// @vitest-environment jsdom
import { cleanup, render } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { ReactElement } from 'react'
import type { ProjectScriptDetail } from '@/api/projectApi'
import type { SpeedMaster } from '@/api/speedMastersApi'
import type { FxMemberRow } from '@/components/fxLibrary/FxLibrarySheet'
import type { SheetTableProps } from './SheetTable'
import type { SheetRow } from './sheetModel'

type Drawn = SheetTableProps<SheetRow, string>
const tables: Drawn[] = []
vi.mock('./SheetTable', () => ({
  SheetTable: (props: Drawn) => {
    tables.push(props)
    return null
  },
}))
vi.mock('@/hooks/useMediaQuery', () => ({ useMediaQuery: () => false }))
vi.mock('@/hooks/useRecords', () => ({ useUnsavedEdge: () => () => undefined }))
vi.mock('./CopyToProjectSheet', () => ({ CopyToProjectSheet: () => null }))
vi.mock('@/store/projects', () => ({ useCopyScriptMutation: () => [vi.fn()] }))
vi.mock('@/components/scripts/useScriptDelete', () => ({ useScriptDelete: () => ({ run: vi.fn(), busy: false, dialog: null }) }))
vi.mock('@/components/speedMasters/useSpeedMasterDelete', () => ({
  useSpeedMasterDelete: () => ({ run: vi.fn(), busy: false, dialog: null }),
}))
vi.mock('@/components/saves/sendRecordEdit', () => ({ makeRecordEdit: vi.fn() }))
vi.mock('@/components/fxLibrary/useFxDefinitionDelete', () => ({ useFxDefinitionDelete: () => ({ run: vi.fn(), busy: false }) }))
const updateDefinition = vi.hoisted(() => vi.fn())
vi.mock('@/store/fxDefinitions', () => ({ useUpdateFxDefinitionMutation: () => [updateDefinition] }))
vi.mock('@/store/speedMasters', () => ({
  useSpeedMasterLiveQuery: () => ({ data: undefined }),
  setSpeedMasterBpm: vi.fn(),
  tapSpeedMaster: vi.fn(),
}))

import { FxLibrarySheet } from '@/components/fxLibrary/FxLibrarySheet'
import { ScriptSheet } from '@/components/scripts/ScriptSheet'
import { SpeedMasterSheet } from '@/components/speedMasters/SpeedMasterSheet'

afterEach(() => {
  cleanup()
  tables.length = 0
})

const SCRIPT = { id: 1, name: 'Wave', script: '', scriptType: 'GENERAL' } as unknown as ProjectScriptDetail
const SCRIPTS = [{ id: 's:1', script: SCRIPT }]
const CHECKS = new Map()
const noFx = () => []
const MASTERS: SpeedMaster[] = [
  { id: 1, uuid: 'm1', masterIndex: 1, name: 'Global', bpm: 120, source: 'MANUAL', notes: null, referenceCount: 0 },
]
const FX = [{ id: 'fx:1', name: 'Pulse', entry: { name: 'Pulse' }, source: 'builtIn' }] as unknown as FxMemberRow[]

/** Each sheet as its page draws it: the open callback made anew on every draw. */
const SHEETS: [string, (opened: (what: unknown) => void) => ReactElement][] = [
  ['FX', (opened) => (
    <FxLibrarySheet rows={FX} isCurrentProject projectName="Show" onOpen={(row) => opened(row)} onFork={vi.fn()} forking={false} />
  )],
  ['Scripts', (opened) => (
    <ScriptSheet
      projectId={1} rows={SCRIPTS} isCurrentProject projectName="Show" checks={CHECKS} onCompile={vi.fn()} compiling={false}
      onRun={vi.fn()} running={false} registeredBy={noFx} onOpenScript={(script) => opened(script)}
    />
  )],
  ['Speed masters', (opened) => (
    <SpeedMasterSheet projectId={1} masters={MASTERS} bank={MASTERS} isCurrentProject onOpenMaster={(master) => opened(master)} />
  )],
]

describe('a page that redraws', () => {
  it.each(SHEETS)('hands the %s sheet the columns it had, and still opens through its newest callback', (_name, sheet) => {
    const first = vi.fn()
    const newest = vi.fn()
    const { rerender } = render(sheet(first))
    const before = tables.at(-1)!
    rerender(sheet(newest))
    const after = tables.at(-1)!
    expect(after).not.toBe(before)
    expect(after.columns).toBe(before.columns)
    expect(after.firstColumn).toBe(before.firstColumn)
    expect(after.rows).toBe(before.rows)

    before.firstColumn.onOpen!(after.rows[0])
    expect(first).not.toHaveBeenCalled()
    expect(newest).toHaveBeenCalledTimes(1)
  })
})
