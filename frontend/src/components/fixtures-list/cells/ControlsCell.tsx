import { memo, useCallback, useMemo, useState } from 'react'
import { cn } from '@/lib/utils'
import { resolveSettingOption, useChannelValue } from '@/hooks/useAttributeValues'
import type { CellResolution } from '../columns'
import type { CellBatch, CellCommit } from '../rowModel'
import { controlsAcross, sharedControls, type CellValue, type ControlValue } from '../useRowValues'
import { EditorSurface, type CellClickBehaviour } from '../../editor/EditorSurface'
import { EditorLabelLine } from '../../editor/EditorLabelLine'
import { EditorReadout } from '../../editor/EditorReadout'
import { CellSourceChip, type CellKey } from '../../fixtureSheet/CellSourceChip'
import { LevelControl } from '../../fixtureSheet/AttributeRow'
import { toPct } from '../../editor/cellPercent'
import { headsLine, skippedLine } from '../../editor/editorCopy'
import { PaletteBands } from '../../editor/PaletteBands'
import { UNSET_CELL_TITLE, UnsetCellMark } from '../../editor/UnsetCellMark'
import { numericSeed, useEditorKeyboard } from '../../editor/useEditorKeyboard'
import { useEditorOpen } from '../../editor/useEditorOpen'
import { PressCueContext } from '../../press/pressCue'
import { SettingCell } from './SettingCell'
import type { CellClickEvent } from '../../sheet/cellSelectionModel'
import { familyForCategory } from '@/lib/attributeFamily'
import type { ControlAttributeDescriptor } from '@/lib/controlAttributes'
import type { SettingAttributeDescriptor } from '@/store/fixtures'

interface ControlsCellProps extends CellClickBehaviour {
  value: Extract<CellValue, { kind: 'controls' }>
  resolutions: NonNullable<CellResolution>[]
  label?: string
  batch?: CellBatch
  scopeLabel?: string
  /** The project an FX from the band lands in — the programmer's grid alone passes it (see `SliderCell`). */
  projectId?: number
  placeholder?: boolean
  disabled?: boolean
  autoOpen?: boolean
  autoClose?: boolean
  anchorAtButton?: boolean
  keyboardSeed?: string | null
  selectionEmpty?: boolean
  onCommit: (commit: CellCommit) => void
  onBeginEdit: (event?: CellClickEvent) => void
  sourceKeys?: readonly CellKey[]
  /** For a group whose members' controls differ: the members taking each control that not all of them have. */
  takenBy?: ReadonlyMap<string, readonly string[]>
}

/**
 * The Controls column's cell: the channels no other column covers — a macro, a mode, a timing
 * channel, a fog machine's output — which a head can have several of. It reads the one control set here by name and
 * value, else how many are set; its editor lists every control the cell's heads have between them, a slider and
 * percent field for a level and the setting cell's list for a step, each committing that control
 * alone (`CellCommit` `control`) to the heads that have it. In a group whose members differ, a control
 * only some take names them.
 *
 * A typed character lands in the one control every cell of the batch shares, and Enter there closes
 * the editor, as a level cell's does. Where they share several, or none, the cell has no one number
 * to type into, so the editor opens without a value and says so.
 *
 * Below the controls is the FX band, listing the FX on any of them. Its picker opens on Controls, for
 * the control last touched here — before any is, the first step control, which Slot Steps can drive.
 */
export const ControlsCell = memo(function ControlsCell({
  value,
  resolutions,
  label = 'Controls',
  batch,
  scopeLabel = 'Local',
  projectId,
  placeholder,
  disabled = false,
  autoOpen,
  autoClose,
  anchorAtButton,
  keyboardSeed,
  selectionEmpty,
  clickSelects,
  editorAnchorRef,
  onCommit,
  onBeginEdit,
  sourceKeys,
  takenBy,
}: ControlsCellProps) {
  const { isOpen, setOpen, keyboardOpen, atButton } = useEditorOpen({
    autoOpen,
    autoClose,
    anchorAtButton,
    keyboardSeed,
    disabled,
    selectionEmpty,
  })
  const controls = useMemo(() => controlsAcross(resolutions), [resolutions])
  const summary = controlsSummary(value)
  const heads = batch ?? { count: resolutions.length, skipped: 0, resolutions }
  const skipped = skippedLine(heads.skipped, 'controls')
  const batchResolutions = heads.resolutions
  const shared = useMemo(
    () => sharedControls(batchResolutions.filter((r) => r.kind === 'controls')),
    [batchResolutions],
  )
  const only = shared.length === 1 ? shared[0].name : null

  const done = useCallback(() => setOpen(false), [setOpen])
  const { contentRef, onKeyDown, onOpenAutoFocus } = useEditorKeyboard({
    startAt: (field) => field.closest<HTMLElement>('[data-control]')?.dataset.control === only,
    onDone: done,
  })
  const [touched, setTouched] = useState<string | null>(null)
  const fxControl =
    controls.find((a) => a.name === touched) ?? controls.find((a) => a.type === 'setting') ?? controls[0]
  const controlNames = useMemo(() => controls.map((a) => a.name), [controls])

  return (
    <EditorSurface
      open={isOpen}
      onOpenChange={setOpen}
      title={label}
      contentClassName="w-80"
      onOpenAutoFocus={onOpenAutoFocus}
      triggerOpens={!clickSelects}
      anchorRef={atButton ? editorAnchorRef : undefined}
      trigger={
        <button
          type="button"
          disabled={disabled}
          onClick={onBeginEdit}
          className="flex h-full w-full items-center rounded text-left hover:bg-accent/50"
          title={placeholder ? UNSET_CELL_TITLE : summary.title}
        >
          {placeholder ? (
            <UnsetCellMark />
          ) : (
            <span
              data-controls-summary
              className={cn('mx-1.5 truncate text-xs', summary.muted ? 'text-muted-foreground/60' : 'text-muted-foreground')}
            >
              {summary.text}
            </span>
          )}
        </button>
      }
    >
      <div ref={contentRef} onKeyDown={onKeyDown} className="space-y-2">
        <EditorLabelLine
          subject={headsLine(heads.count, scopeLabel)}
          column={label}
          chip={sourceKeys != null ? <CellSourceChip keys={sourceKeys} label={label} /> : undefined}
        />
        <PaletteBands
          projectId={projectId}
          family={fxControl != null ? familyForCategory(fxControl.category) : 'BEAM'}
          attribute={fxControl?.name ?? ''}
          fxAttributes={controlNames}
          targets={heads.targets ?? NO_TARGETS}
          palettes={false}
          pickerFamily="CONTROLS"
        >
          {controls.map((attribute) => (
            <ControlRow
              key={attribute.name}
              attribute={attribute}
              takers={takenBy?.get(attribute.name)}
              held={value.controls.find((c) => c.attribute.name === attribute.name)}
              placeholder={placeholder === true}
              disabled={disabled}
              seed={attribute.name === only ? keyboardOpen : null}
              onDone={attribute.name === only ? done : undefined}
              onTouch={setTouched}
              onCommit={onCommit}
            />
          ))}
          <EditorReadout
            lines={[
              ...(keyboardOpen && only == null
                ? [shared.length > 1 ? 'A typed value needs a control — type it into one above' : 'These heads share no control to type a value into']
                : []),
              ...(skipped ? [skipped] : []),
            ]}
          />
        </PaletteBands>
      </div>
    </EditorSurface>
  )
})

const NO_TARGETS: NonNullable<CellBatch['targets']> = []

/**
 * One control in the editor. It opens at the scope's value where the scope holds one, else at the
 * first live level of a head with it — where a level starts from, as every cell editor does. [seed] is the
 * character typed at the grid, for the percent field or the setting's type-ahead; [onDone] closes the
 * editor once a value typed here has landed, given only to the control the whole batch shares.
 * [takers] names the group's members that take it, where some do not.
 */
function ControlRow({
  attribute,
  takers,
  held,
  placeholder,
  disabled,
  seed,
  onDone,
  onTouch,
  onCommit,
}: {
  attribute: ControlAttributeDescriptor
  takers: readonly string[] | undefined
  held: ControlValue | undefined
  placeholder: boolean
  disabled: boolean
  seed: string | null
  onDone?: () => void
  onTouch: (attribute: string) => void
  onCommit: (commit: CellCommit) => void
}) {
  const live = useChannelValue(attribute.channel)
  const level = !placeholder && held?.level ? held.level : undefined
  const current = level?.max ?? live
  const commitLevel = useCallback(
    (byte: number) => {
      onTouch(attribute.name)
      onCommit({ kind: 'control', attribute: attribute.name, level: byte })
    },
    [onCommit, onTouch, attribute.name],
  )
  return (
    <div
      data-control={attribute.name}
      className="space-y-1"
      onPointerDown={() => onTouch(attribute.name)}
      // The percent field takes Enter itself and commits first; a setting closes on its pick.
      onKeyDown={(e) => {
        if (e.key === 'Enter' && e.target instanceof HTMLInputElement && e.target.type === 'number') onDone?.()
      }}
    >
      <div title={attribute.displayName} className="truncate text-[12px] font-medium">
        {attribute.displayName}
      </div>
      {takers && (
        <div data-control-takers title={takers.join(', ')} className="truncate text-[11px] text-muted-foreground">
          Only {takers.join(', ')}
        </div>
      )}
      <div className="flex min-w-0 items-center gap-2">
        {attribute.type === 'slider' ? (
          <LevelControl
            label={attribute.displayName}
            value={current}
            lowest={level && !level.isUniform ? level.min : undefined}
            min={attribute.min}
            max={attribute.max}
            readOnly={disabled}
            onDrag={commitLevel}
            onTyped={commitLevel}
            seed={numericSeed(seed)}
          />
        ) : (
          <ControlSetting
            attribute={attribute}
            level={current}
            mixed={level != null && !level.isUniform}
            disabled={disabled}
            seed={seed}
            onCommit={(byte) => {
              commitLevel(byte)
              if (seed) onDone?.()
            }}
          />
        )}
      </div>
    </div>
  )
}

/**
 * A setting control: the grid's own setting cell, its type-ahead and all, as the fixture sheet mounts
 * it. It draws no FX band of its own: the Controls editor's, below, serves every control.
 */
function ControlSetting({
  attribute,
  level,
  mixed,
  disabled,
  seed,
  onCommit,
}: {
  attribute: SettingAttributeDescriptor
  level: number
  mixed: boolean
  disabled: boolean
  /** Opens the list with this as its search. */
  seed: string | null
  onCommit: (level: number) => void
}) {
  const value = useMemo(
    () => ({
      kind: 'setting' as const,
      isUniform: !mixed,
      level,
      option: mixed ? undefined : resolveSettingOption(attribute.options, level),
    }),
    [attribute, level, mixed],
  )
  const resolutions = useMemo(() => [{ kind: 'setting' as const, attribute }], [attribute])
  const commit = useCallback(
    (c: CellCommit) => {
      if (c.kind === 'setting') onCommit(c.level)
    },
    [onCommit],
  )
  return (
    <div className="flex h-7 min-w-0 flex-1 items-center rounded-md border bg-background">
      <PressCueContext.Provider value={null}>
        <SettingCell
          value={value}
          resolutions={resolutions}
          label={attribute.displayName}
          disabled={disabled}
          autoOpen={Boolean(seed)}
          keyboardSeed={seed}
          onCommit={commit}
          onBeginEdit={noop}
        />
      </PressCueContext.Provider>
    </div>
  )
}

function noop() {}

/**
 * What a Controls cell reads: the one control set, by name and value; else how many are set, with
 * each named on the hover (absent otherwise, so the cell's own hover stands). On the wire, where
 * every control has a value, set is off 0, and a head with one control reads it whatever its level.
 */
export function controlsSummary(value: Extract<CellValue, { kind: 'controls' }>): {
  text: string
  title?: string
  muted: boolean
} {
  const held = value.controls.filter((c) => c.level != null)
  if (held.length === 1) return { text: `${held[0].attribute.displayName} ${controlReading(held[0])}`, muted: false }
  if (held.length > 1) {
    return {
      text: `${held.length} set`,
      title: held.map((c) => `${c.attribute.displayName} ${controlReading(c)}`).join(' · '),
      muted: false,
    }
  }
  if (value.controls.length === 1) {
    const only = value.controls[0].attribute
    const reading = only.type === 'slider' ? '0%' : (resolveSettingOption(only.options, 0)?.displayName ?? '0')
    return { text: `${only.displayName} ${reading}`, muted: true }
  }
  return { text: 'None set', muted: true }
}

function controlReading({ attribute, level }: ControlValue): string {
  if (!level) return '—'
  if (attribute.type === 'slider') {
    return level.min === level.max ? `${toPct(level.min)}%` : `${toPct(level.min)}–${toPct(level.max)}%`
  }
  return level.isUniform ? (level.option?.displayName ?? String(level.min)) : 'Mixed'
}
