import { useMemo, useState } from 'react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Select, SelectContent, SelectGroup, SelectItem, SelectLabel, SelectTrigger, SelectValue } from '@/components/ui/select'
import { Sheet, SheetBody, SheetContent, SheetDescription, SheetFooter, SheetHeader, SheetTitle } from '@/components/ui/sheet'
import { entryUndoAction } from '@/components/history/historyActions'
import { isCueRow, type CueStack } from '@/api/cueStacksApi'
import { cueLabel } from '@/lib/cueUtils'
import { isUnsavedId } from '@/lib/showEdits/showEdits'
import { useProjectCueStackListQuery } from '@/store/cueStacks'
import { ignoreReportedError } from '@/store/errorToastMiddleware'
import { savedCue } from './editor/queuedCueSave'
import { useTransitionSave } from './editor/useTransitionSave'

export interface TimingCue {
  cueId: number
  name: string
  /** Its number in the stack [stackId]. */
  cueNumber: string | null
  stackId: number | null
}

/** The cues *Copy timing to…* was pressed on: the first lends its timing, and any others start ticked. */
export interface CopyTimingTarget {
  projectId: number
  cues: readonly TimingCue[]
}

interface CueGroup {
  key: string
  name: string
  cues: TimingCue[]
}

type Place = Pick<TimingCue, 'cueId' | 'stackId'>

const placeKey = ({ cueId, stackId }: Place) => `${stackId}/${cueId}`

const nameOf = ({ cueNumber, name }: TimingCue) => (cueNumber ? `Q${cueNumber} ${name}` : name)

/** Every cue a stack holds, by stack, once in each and there at the place [asked] names, then those of [asked] that none does. */
function groupsOf(stacks: readonly CueStack[], asked: readonly TimingCue[]): CueGroup[] {
  const groups = stacks
    .filter((stack) => stack.type === 'STACK')
    .map((stack): CueGroup => {
      const cues = new Map<number, TimingCue>()
      for (const row of stack.cues) {
        if (!isCueRow(row) || isUnsavedId(row.id) || cues.has(row.id)) continue
        const pressed = asked.find((cue) => cue.cueId === row.id && cue.stackId === stack.id)
        cues.set(row.id, pressed ?? { cueId: row.id, name: row.name, cueNumber: row.cueNumber ?? null, stackId: stack.id })
      }
      return { key: String(stack.id), name: stack.name, cues: [...cues.values()] }
    })
  const held = new Set(groups.flatMap((g) => g.cues.map((c) => c.cueId)))
  const loose = asked.filter((cue) => !held.has(cue.cueId))
  return [...groups, { key: 'loose', name: 'In no stack', cues: loose }].filter((g) => g.cues.length > 0)
}

/**
 * *Copy timing to…*: one cue's lanes, fade and curve given to every cue ticked, in any stack, as one change to
 * undo. Mounted by `CueActionDialogsProvider`, above the views it is opened from.
 */
export function CopyTimingSheet({ target, onClose }: { target: CopyTimingTarget; onClose: () => void }) {
  const { projectId, cues: asked } = target
  const { data: stacks } = useProjectCueStackListQuery(projectId)
  const groups = useMemo(() => groupsOf(stacks ?? [], asked), [asked, stacks])
  const all = groups.flatMap((g) => g.cues)
  const cueAt = ({ cueId, stackId }: Place) => all.find((c) => c.cueId === cueId && c.stackId === stackId) ?? all.find((c) => c.cueId === cueId)
  const [source, setSource] = useState<Place>(asked[0])
  const from = cueAt(source) ?? asked[0]
  const fromId = from.cueId
  /** Each cue ticked, and the stack it was ticked in, whose number names it. */
  const [ticked, setTicked] = useState<ReadonlyMap<number, number | null>>(() => new Map(asked.slice(1).map((c) => [c.cueId, c.stackId])))
  const to = [...new Set(all.map((c) => c.cueId))].flatMap((cueId) => {
    const stackId = ticked.get(cueId)
    return stackId === undefined || cueId === fromId ? [] : (cueAt({ cueId, stackId }) ?? [])
  })

  // The request is made by a stack, though it may write to any: the source's own, so its answer is that one's reads.
  const stackId = from.stackId ?? to.find((c) => c.stackId != null)?.stackId ?? stacks?.find((s) => s.type === 'STACK')?.id
  const save = useTransitionSave(projectId, stackId ?? 0)

  const tick = (cues: readonly TimingCue[], on: boolean) =>
    setTicked((was) => {
      const next = new Map(was)
      for (const { cueId, stackId } of cues) {
        if (on) next.set(cueId, stackId)
        else next.delete(cueId)
      }
      return next
    })

  const copy = () => {
    const what = to.length === 1 ? cueLabel(to[0]) : `${to.length} cues`
    save(savedCue(projectId, { ...from, id: from.cueId }), `timing to ${what}`, [{ op: 'transitionCopy', fromCueId: from.cueId, cueIds: to.map((c) => c.cueId) }])
      .then(({ answer, requestIds, undone }) => {
        if (undone) return
        if (answer?.changed.length === 0) toast(`${to.length === 1 ? `${what} has` : 'They have'} that timing already`)
        else toast.success(`Copied timing from ${cueLabel(from)} to ${what}`, { action: entryUndoAction(projectId, requestIds) })
      })
      .catch(ignoreReportedError)
    onClose()
  }

  return (
    <Sheet open onOpenChange={(open) => !open && onClose()}>
      <SheetContent className="flex flex-col sm:max-w-md" data-copy-timing-sheet>
        <SheetHeader>
          <SheetTitle>Copy timing to…</SheetTitle>
          <SheetDescription>The cues ticked take this cue’s transition lanes, fade and curve in place of their own.</SheetDescription>
        </SheetHeader>
        <SheetBody>
          <div className="flex items-center gap-2 text-sm">
            <span className="text-muted-foreground">From</span>
            <Select value={placeKey(from)} onValueChange={(v) => setSource(all.find((c) => placeKey(c) === v) ?? source)}>
              <SelectTrigger size="sm" aria-label="Copy timing from" className="min-w-0 flex-1">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {groups.map((group) => (
                  <SelectGroup key={group.key}>
                    <SelectLabel>{group.name}</SelectLabel>
                    {group.cues.map((cue) => (
                      <SelectItem key={cue.cueId} value={placeKey(cue)}>
                        {nameOf(cue)}
                      </SelectItem>
                    ))}
                  </SelectGroup>
                ))}
              </SelectContent>
            </Select>
          </div>
          <div className="space-y-3 text-sm">
            {groups.map((group) => {
              const others = group.cues.filter((c) => c.cueId !== fromId)
              if (others.length === 0) return null
              const on = others.filter((c) => ticked.has(c.cueId)).length
              return (
                <fieldset key={group.key} className="space-y-1">
                  <label className="flex items-center gap-2 font-medium">
                    <input
                      type="checkbox"
                      aria-label={`Every cue of ${group.name}`}
                      checked={on === others.length}
                      ref={(box) => {
                        if (box != null) box.indeterminate = on > 0 && on < others.length
                      }}
                      onChange={(e) => tick(others, e.target.checked)}
                    />
                    {group.name}
                  </label>
                  {others.map((cue) => (
                    <label key={cue.cueId} className="flex items-center gap-2 pl-5">
                      <input type="checkbox" checked={ticked.has(cue.cueId)} onChange={(e) => tick([cue], e.target.checked)} />
                      <span className="min-w-0 truncate">{nameOf(cue)}</span>
                    </label>
                  ))}
                </fieldset>
              )
            })}
          </div>
        </SheetBody>
        <SheetFooter className="flex-row justify-end gap-2">
          <Button variant="outline" onClick={onClose}>
            Cancel
          </Button>
          <Button onClick={copy} disabled={to.length === 0 || stackId == null}>
            {to.length === 0 ? 'Copy' : `Copy to ${to.length} cue${to.length === 1 ? '' : 's'}`}
          </Button>
        </SheetFooter>
      </SheetContent>
    </Sheet>
  )
}
