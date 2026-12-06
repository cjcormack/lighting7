import { memo, useCallback, useMemo } from 'react'
import { cn } from '@/lib/utils'
import { resolveSettingOption, useChannelValue } from '@/hooks/useAttributeValues'
import type { CellResolution } from '../columns'
import type { CellBatch, CellCommit } from '../rowModel'
import { sharedControls, type CellValue, type ControlValue } from '../useRowValues'
import { EditorSurface, type CellClickBehaviour } from '../../editor/EditorSurface'
import { EditorLabelLine } from '../../editor/EditorLabelLine'
import { EditorReadout } from '../../editor/EditorReadout'
import { CellSourceChip, type CellKey } from '../../fixtureSheet/CellSourceChip'
import { LevelControl } from '../../fixtureSheet/AttributeRow'
import { toPct } from '../../editor/cellPercent'
import { headsLine, skippedLine } from '../../editor/editorCopy'
import { UNSET_CELL_TITLE, UnsetCellMark } from '../../editor/UnsetCellMark'
import { useEditorKeyboard } from '../../editor/useEditorKeyboard'
import { useEditorOpen } from '../../editor/useEditorOpen'
import { SettingCell } from './SettingCell'
import type { CellClickEvent } from '../../sheet/cellSelectionModel'
import type { ControlAttributeDescriptor } from '@/lib/controlAttributes'
import type { SettingAttributeDescriptor } from '@/store/fixtures'

interface ControlsCellProps extends CellClickBehaviour {
  value: Extract<CellValue, { kind: 'controls' }>
  resolutions: NonNullable<CellResolution>[]
  label?: string
  batch?: CellBatch
  scopeLabel?: string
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
}

/**
 * The Controls column's cell: the channels no other column covers — a macro, a mode, a timing
 * channel, a fog machine's output — which a head can have several of. It reads the one control set here by name and
 * value, else how many are set; its editor lists every control the cell's heads share, a slider and
 * percent field for a level and the setting cell's list for a step, each committing that control
 * alone (`CellCommit` `control`).
 *
 * A typed character opens the editor without a value: the cell has no one number to type into.
 */
export const ControlsCell = memo(function ControlsCell({
  value,
  resolutions,
  label = 'Controls',
  batch,
  scopeLabel = 'Local',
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
}: ControlsCellProps) {
  const { isOpen, setOpen, keyboardOpen, atButton } = useEditorOpen({
    autoOpen,
    autoClose,
    anchorAtButton,
    keyboardSeed,
    disabled,
    selectionEmpty,
  })
  const { contentRef, onKeyDown, onOpenAutoFocus } = useEditorKeyboard({ onDone: () => setOpen(false) })

  const controls = useMemo(
    () => sharedControls(resolutions.filter((r) => r.kind === 'controls')),
    [resolutions],
  )
  const firstHead = resolutions[0]?.kind === 'controls' ? resolutions[0] : null
  const summary = controlsSummary(value)
  const heads = batch ?? { count: resolutions.length, skipped: 0, resolutions }
  const skipped = skippedLine(heads.skipped, 'controls')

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
        {controls.map((attribute) => (
          <ControlRow
            key={attribute.name}
            attribute={attribute}
            headAttribute={firstHead?.attributes.find((a) => a.name === attribute.name) ?? attribute}
            held={value.controls.find((c) => c.attribute.name === attribute.name)}
            placeholder={placeholder === true}
            disabled={disabled}
            onCommit={onCommit}
          />
        ))}
        <EditorReadout
          lines={[
            ...(keyboardOpen ? ['A typed value needs a control — type it into one below'] : []),
            ...(skipped ? [skipped] : []),
          ]}
        />
      </div>
    </EditorSurface>
  )
})

/**
 * One control in the editor. It opens at the scope's value where the scope holds one, else at the
 * first head's live level — where a level starts from, as every cell editor does.
 */
function ControlRow({
  attribute,
  headAttribute,
  held,
  placeholder,
  disabled,
  onCommit,
}: {
  attribute: ControlAttributeDescriptor
  headAttribute: ControlAttributeDescriptor
  held: ControlValue | undefined
  placeholder: boolean
  disabled: boolean
  onCommit: (commit: CellCommit) => void
}) {
  const live = useChannelValue(headAttribute.channel)
  const level = !placeholder && held?.level ? held.level : undefined
  const current = level?.max ?? live
  const commitLevel = useCallback(
    (byte: number) => onCommit({ kind: 'control', attribute: attribute.name, level: byte }),
    [onCommit, attribute.name],
  )
  return (
    <div data-control={attribute.name} className="space-y-1">
      <div title={attribute.displayName} className="truncate text-[12px] font-medium">
        {attribute.displayName}
      </div>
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
          />
        ) : (
          <ControlSetting attribute={attribute} level={current} mixed={level != null && !level.isUniform} disabled={disabled} onCommit={commitLevel} />
        )}
      </div>
    </div>
  )
}

/** A setting control: the grid's own setting cell, its type-ahead and all, as the fixture sheet mounts it. */
function ControlSetting({
  attribute,
  level,
  mixed,
  disabled,
  onCommit,
}: {
  attribute: SettingAttributeDescriptor
  level: number
  mixed: boolean
  disabled: boolean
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
      <SettingCell value={value} resolutions={resolutions} label={attribute.displayName} disabled={disabled} onCommit={commit} onBeginEdit={noop} />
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
