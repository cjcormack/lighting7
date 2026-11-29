import { useMemo, useRef } from 'react'
import type { CueAdHocFx } from '@/api/cuesApi'
import { EditorSurface } from '@/components/editor/EditorSurface'
import { FxPicker } from '@/components/fx/FxPicker'
import { storedFxOf } from '@/components/fx/draftFx'
import { fxTargetOf } from '@/components/fx/selectionFxTarget'
import { pickerFamilyOf } from '@/components/fx/fxEditorModel'
import { useFixtureLookup } from '@/hooks/useFixtureLookup'
import { useGroupListQuery } from '@/store/groups'
import type { TimelineColumn } from '@/lib/stackTimeline'

/**
 * *On* in an FX column with no cell to copy (lighting7 timeline-rig plan D19): the FX picker in draft
 * on the column's target, so a tap stores the effect it starts from in that cue — an `fxOn` with the
 * effect — and nothing runs.
 */
export function TimelineFxPickPopover({
  anchor,
  column,
  cueLabel,
  onPick,
  onClose,
}: {
  anchor: () => Element | null
  column: TimelineColumn
  cueLabel: string
  onPick: (effect: CueAdHocFx) => void
  onClose: () => void
}) {
  const anchorRef = useRef<{ getBoundingClientRect(): DOMRect } | null>(null)
  anchorRef.current = { getBoundingClientRect: () => anchor()?.getBoundingClientRect() ?? new DOMRect() }
  const { fixtures } = useFixtureLookup()
  const { data: groups } = useGroupListQuery()
  const effect = column.effect
  const target = useMemo(() => {
    if (effect == null || (effect.targetType !== 'fixture' && effect.targetType !== 'group')) return null
    return fxTargetOf([{ type: effect.targetType, key: effect.targetKey }], fixtures, groups)
  }, [effect, fixtures, groups])
  return (
    <EditorSurface
      open
      onOpenChange={(open) => !open && onClose()}
      title={`${column.name} in ${cueLabel}`}
      anchorRef={anchorRef}
      contentClassName="w-80 space-y-2 p-2"
    >
      <div data-timeline-fx-pick>
        <p className="px-1 pb-1 text-xs text-muted-foreground">
          The FX {cueLabel} starts on {column.sub}. It is stored in the cue; nothing runs.
        </p>
        {fixtures == null || groups == null ? (
          <p className="px-1 text-xs text-muted-foreground">Loading the rig…</p>
        ) : target == null ? (
          <p className="px-1 text-xs text-muted-foreground">{column.sub} is not on the rig.</p>
        ) : (
          <FxPicker
            target={target}
            initialFamily={column.families[0] ? pickerFamilyOf(column.families[0]) : null}
            draft={{
              current: null,
              onPick: (pick) => {
                onPick(storedFxOf(pick, target))
                onClose()
              },
            }}
          />
        )}
      </div>
    </EditorSurface>
  )
}
