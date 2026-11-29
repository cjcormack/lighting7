import { useCallback, useMemo, useRef } from 'react'
import { useNavigate } from 'react-router'
import { toast } from 'sonner'
import { Eraser, PanelBottom, SlidersHorizontal } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { EditorSurface } from '@/components/editor/EditorSurface'
import type { CueTarget } from '@/api/cuesApi'
import type { TimelineEditOp, TimelineEditResponse, TimelineRigCell } from '@/api/stackTimelineApi'
import { CueRowStoreProvider, type CueTimelineSender } from '@/components/cues/editor/CueRowStore'
import { CueValuesViewProvider } from '@/components/cues/editor/CueValuesView'
import { CueValuesGrid } from '@/components/cues/editor/CueValuesGrid'
import { useInclude } from '@/components/programmer/useInclude'
import { publishIncludeSelection } from '@/store/includeSelection'
import { replaceDeskSelectionTargets } from '@/store/selection'
import { useProgrammerElsewhere } from '@/store/windows'
import { setShowInclude } from '@/lib/showInclude'
import { RIG_FAMILIES, rigSourceWords, rigValueWords, type TimelineColumn } from '@/lib/stackTimeline'
import { PROGRAMMER_ELSEWHERE_TOAST_ID } from './CueActions'

const FAMILY_WORD: Record<string, string> = { INTENSITY: 'Intensity', COLOUR: 'Colour', POSITION: 'Position', BEAM: 'Beam' }
const GESTURE_WORD = { values: 'set', press: 'pressed', fx: 'FX picked' } as const

/**
 * A rig cell's popover (lighting7 timeline-rig plan D15, §3.4): what the cue lands the fixture or group
 * in, family by family, each row naming where its value comes from; the programmer's own value
 * controls over the target's rows — the cue editor's Values grid, narrowed to it — whose every write,
 * a value, a palette band's press or an FX pick, goes through the Timeline's write door as one request
 * per gesture, in its toast and Undo; and the ways out:
 * *Clear own rows*, *Edit in programmer* (an Include with the target selected, staying put where
 * another window already shows the programmer, as the cue action set does) and *Open in pane*.
 * Nothing reaches the stage.
 */
export function TimelineRigPopover({
  anchor,
  projectId,
  cueId,
  entryId,
  cueName,
  cueNumber,
  cueLabel,
  column,
  target,
  cell,
  locked,
  onRefused,
  onClose,
  onSend,
  onOpenPane,
}: {
  anchor: () => Element | null
  projectId: number
  cueId: number
  entryId: number
  cueName: string
  cueNumber: string | null
  cueLabel: string
  column: TimelineColumn
  target: CueTarget
  cell: TimelineRigCell | undefined
  locked: boolean
  onRefused?: () => void
  onClose: () => void
  /** One gesture's ops through the Timeline's write door; answers the desk's reply, or null when it did not land. */
  onSend: (ops: TimelineEditOp[], label: string) => Promise<TimelineEditResponse | null>
  onOpenPane: () => void
}) {
  const anchorRef = useRef<{ getBoundingClientRect(): DOMRect } | null>(null)
  anchorRef.current = { getBoundingClientRect: () => anchor()?.getBoundingClientRect() ?? new DOMRect() }
  const regionRef = useRef<HTMLDivElement | null>(null)
  const navigate = useNavigate()
  const { includeCue } = useInclude(projectId)
  const elsewhere = useProgrammerElsewhere(projectId)
  const focus = useMemo<CueTarget>(() => ({ type: target.type, key: target.key }), [target.type, target.key])
  const title = `${column.name} in ${cueLabel}`

  const sendRef = useRef(onSend)
  sendRef.current = onSend
  const timeline = useCallback<CueTimelineSender>(
    (ops, gesture) => sendRef.current(ops, `${column.name} ${GESTURE_WORD[gesture]}`),
    [column.name],
  )

  const guarded = (action: () => void) => () => (locked ? onRefused?.() : action())
  const clearOwn = guarded(() => {
    void onSend([{ op: 'stateClear', cueId, target }], `${column.name}'s own rows cleared`)
    onClose()
  })

  const editInProgrammer = guarded(async () => {
    const there = elsewhere
    const response = await includeCue(cueId, entryId)
    if (response == null) return
    setShowInclude({ projectId, cueId, entryId })
    const programmer = `/projects/${projectId}/programmer`
    onClose()
    if (there == null) {
      publishIncludeSelection(target.type === 'fixture' ? [target.key] : [], target.type === 'group' ? [target.key] : [])
      navigate(programmer)
      return
    }
    replaceDeskSelectionTargets([target])
    const cue = cueNumber ? `Q${cueNumber} ${cueName}` : cueName
    toast(`${cue} loaded into the programmer on ${there.name}, ${column.name} selected`, {
      id: PROGRAMMER_ELSEWHERE_TOAST_ID,
      action: { label: 'Open here', onClick: () => navigate(programmer) },
    })
  })

  const families = RIG_FAMILIES.flatMap((name) => cell?.families.filter((f) => f.family === name) ?? [])
  return (
    <EditorSurface
      open
      onOpenChange={(open) => !open && onClose()}
      title={title}
      align="center"
      anchorRef={anchorRef}
      contentClassName="w-[min(40rem,calc(100vw-2rem))] space-y-3 p-3"
    >
      <div className="space-y-3" data-timeline-rig-popover>
        <div className="flex items-baseline gap-2">
          <b className="min-w-0 truncate text-sm">{column.name}</b>
          {column.rig?.typeName && <span className="shrink-0 text-xs text-muted-foreground">{column.rig.typeName}</span>}
          <span className="ml-auto shrink-0 font-mono text-xs">{cueLabel}</span>
        </div>
        <dl className="grid grid-cols-[72px_1fr_auto] items-baseline gap-x-2 gap-y-0.5 text-xs" data-timeline-rig-sources>
          {families.length === 0 && cell?.fx.length === 0 && (
            <dd className="col-span-3 text-muted-foreground">{cueLabel} lands nothing on {column.name}.</dd>
          )}
          {cell == null && <dd className="col-span-3 text-muted-foreground">{cueLabel} lands nothing on {column.name}.</dd>}
          {families.map((f) => (
            <div key={f.family} className="contents" data-timeline-rig-source={f.family}>
              <dt className="text-muted-foreground">{FAMILY_WORD[f.family] ?? f.family}</dt>
              <dd className="min-w-0 truncate">
                {rigValueWords(f)}
                {f.reference ? <span className="text-muted-foreground"> · pal: {f.reference}</span> : null}
              </dd>
              <dd className={f.own ? 'font-medium text-sky-300' : 'text-muted-foreground'}>{rigSourceWords(f)}</dd>
            </div>
          ))}
          {cell?.fx.map((fx) => (
            <div key={`${fx.fxType}|${fx.attribute ?? ''}|${fx.exact}|${fx.via ?? ''}`} className="contents" data-timeline-rig-source="FX">
              <dt className="text-muted-foreground">FX</dt>
              <dd className="min-w-0 truncate">
                <span className="text-violet-300">∿</span> {fx.fxType}
                {fx.attribute ? ` · ${fx.attribute}` : ''}
              </dd>
              <dd className="text-muted-foreground">{fx.exact ? 'own' : fx.via ? `from ${fx.via}` : 'over more than it'}</dd>
            </div>
          ))}
        </dl>
        <div ref={regionRef} className="max-h-[22rem] overflow-auto rounded-md border" data-key-region data-timeline-rig-values>
          <CueRowStoreProvider projectId={projectId} cueId={cueId} entryId={entryId} readOnly={locked} timeline={timeline}>
            <CueValuesViewProvider focus={focus}>
              <CueValuesGrid region={regionRef} readOnlyReason={locked ? 'The show is locked — unlock to edit' : null} onRequestUnlock={onRefused} compact />
            </CueValuesViewProvider>
          </CueRowStoreProvider>
        </div>
        <p className="text-[11px] text-muted-foreground">A change writes an own row for {column.name} in {cueLabel}, and sends nothing to the stage.</p>
        <div className="flex flex-wrap items-center gap-2">
          <Button
            variant="outline"
            size="sm"
            disabled={cell?.own !== true}
            title={cell?.own === true ? `Hand ${column.name} back to its group and ${cueLabel}'s Looks` : `${cueLabel} holds no rows of ${column.name}'s own`}
            onClick={clearOwn}
            data-timeline-rig-clear
          >
            <Eraser className="size-3.5" />
            Clear own rows
          </Button>
          <span className="flex-1" />
          <Button
            variant="ghost"
            size="sm"
            title={elsewhere ? `Include ${cueLabel} with ${column.name} selected — the programmer on ${elsewhere.name} shows it` : `Include ${cueLabel} and open the programmer with ${column.name} selected`}
            onClick={editInProgrammer}
            data-timeline-rig-programmer
          >
            <SlidersHorizontal className="size-3.5" />
            Edit in programmer
          </Button>
          <Button
            variant="ghost"
            size="sm"
            onClick={() => {
              onOpenPane()
              onClose()
            }}
            data-timeline-rig-pane
          >
            <PanelBottom className="size-3.5" />
            Open in pane
          </Button>
        </div>
      </div>
    </EditorSurface>
  )
}
