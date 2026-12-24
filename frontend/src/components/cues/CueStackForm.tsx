import { useState, useEffect, useId, useRef } from 'react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { ToggleGroup, ToggleGroupItem } from '@/components/ui/toggle-group'
import {
  Sheet,
  SheetContent,
  SheetBody,
  SheetDescription,
  SheetHeader,
  SheetTitle,
  SheetFooter,
} from '@/components/ui/sheet'
import { Blinds, Loader2 } from 'lucide-react'
import { SceneryEditor } from '@/components/scenery/SceneryEditor'
import { useSetStackSceneryMutation } from '@/store/scenery'
import { useCueStackMoveInDarkQuery } from '@/store/cueStacks'
import { MOVE_IN_DARK_OFF, NEW_STACK_MOVE_IN_DARK, stackDraftOf, stackDraftResult, type StackMoveInDarkDraft } from '@/lib/moveInDark'
import { MoveInDarkStackBlock } from './MoveInDarkStackBlock'
import { AddToBuskPageMenu } from '@/components/busking/AddToBuskPageMenu'
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog'
import type { CueStack, CueStackInput, StackOverShow } from '@/api/cueStacksApi'
import type { SceneryChange } from '@/api/sceneryApi'

const EMPTY_SCENERY: SceneryChange[] = []

/** *After the last cue* (busk-stack plan D3): one choice, so Loop and Release can never both be on. */
type AtEnd = 'STAY' | 'LOOP' | 'RELEASE' | 'CONTINUE'

const AT_END_OPTIONS: { value: AtEnd; label: string; hint: string }[] = [
  { value: 'STAY', label: 'Stay', hint: 'GO on the last cue does nothing' },
  { value: 'LOOP', label: 'Loop', hint: 'Wrap from the last cue to the first' },
  { value: 'RELEASE', label: 'Release', hint: 'One more GO, or a follow, lets the stack go' },
  { value: 'CONTINUE', label: 'Continue', hint: 'One more GO, or a follow, crosses into the next stack in the running order' },
]

/** *Over the show* (busk-stack plan D7), a busk stack's alone. */
const OVER_SHOW_OPTIONS: { value: StackOverShow; label: string; hint: string }[] = [
  { value: 'ADDS', label: 'Adds', hint: 'Its cues compose with the show’s: a chase lifts heads over the base and never darkens them' },
  { value: 'REPLACES', label: 'Replaces', hint: 'Every attribute its cue sets wins, dimmers included; the FX under them wait' },
]

/**
 * The busk pages a 409 `CUE_STACK_ON_PADS` names (lighting7 busk-stack plan D11), or null for any
 * other refusal: putting a stack with pads back into the running order asks first.
 */
export function stackOnPadsOf(error: unknown): string[] | null {
  const e = error as { status?: unknown; data?: { code?: unknown; pages?: unknown } } | null | undefined
  if (e?.status !== 409 || e.data?.code !== 'CUE_STACK_ON_PADS' || !Array.isArray(e.data.pages)) return null
  return e.data.pages.filter((p): p is string => typeof p === 'string')
}

/** `'Act 1'`, `'Act 1' and 'Act 2'`, `'Act 1', 'Act 2' and 'Act 3'`. */
function pageList(pages: string[]): string {
  const quoted = pages.map((p) => `‘${p}’`)
  return quoted.length <= 1 ? (quoted[0] ?? '') : `${quoted.slice(0, -1).join(', ')} and ${quoted[quoted.length - 1]}`
}

const DEFAULT_RELEASE_MS = 2000
const MAX_RELEASE_MS = 60_000

function atEndOf(stack: CueStack | null): AtEnd {
  if (stack?.loop) return 'LOOP'
  if (stack?.continueAtEnd) return 'CONTINUE'
  return stack?.releaseAtEnd ? 'RELEASE' : 'STAY'
}

/** Seconds as the field shows them, or null for anything outside 0–60 s. */
function releaseMsOf(text: string): number | null {
  const seconds = Number(text.trim())
  if (text.trim() === '' || !Number.isFinite(seconds)) return null
  const ms = Math.round(seconds * 1000)
  return ms >= 0 && ms <= MAX_RELEASE_MS ? ms : null
}

interface CueStackFormProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  projectId: number
  stack: CueStack | null
  /** The stack's set as the desk holds it now; edited in place and saved by itself. */
  scenery?: SceneryChange[]
  /** [options.force] puts a stack with pads back into the running order, taking its pads off (D11). */
  onSave: (input: CueStackInput, options?: { force?: boolean }) => Promise<void>
  isSaving: boolean
  /**
   * Open the cue table on the cues Move in dark's read-out counts (the sheet closes first). Absent,
   * the read-out only reads out.
   */
  onShowDarkCues?: (stackId: number) => void
}

function Switch({ id, checked, onChange }: { id?: string; checked: boolean; onChange: (on: boolean) => void }) {
  return (
    <button
      id={id}
      type="button"
      role="switch"
      aria-checked={checked}
      onClick={() => onChange(!checked)}
      className={`relative inline-flex h-6 w-11 shrink-0 cursor-pointer rounded-full border-2 border-transparent transition-colors ${
        checked ? 'bg-primary' : 'bg-muted'
      }`}
    >
      <span
        className={`pointer-events-none inline-block size-5 rounded-full bg-background shadow-lg transition-transform ${
          checked ? 'translate-x-5' : 'translate-x-0'
        }`}
      />
    </button>
  )
}

export function CueStackForm({
  open,
  onOpenChange,
  projectId,
  stack,
  scenery,
  onSave,
  isSaving,
  onShowDarkCues,
}: CueStackFormProps) {
  const [name, setName] = useState('')
  const [inRunningOrder, setInRunningOrder] = useState(true)
  const [atEnd, setAtEnd] = useState<AtEnd>('STAY')
  const [releaseTime, setReleaseTime] = useState(String(DEFAULT_RELEASE_MS / 1000))
  const [overShow, setOverShow] = useState<StackOverShow>('ADDS')
  const [setStackScenery] = useSetStackSceneryMutation()
  // A save the desk refused because busk pages name the stack: the pages, while it asks (D11).
  const [onPads, setOnPads] = useState<{ pages: string[]; input: CueStackInput } | null>(null)
  const runnable = stack == null || stack.type === 'STACK'
  // What the block opened on, so a Save that left it alone writes nothing, and one that left a time
  // alone writes it as stored: the fields show tenths of a second, and would round a stored 1.25 s.
  const [darkOpened, setDarkOpened] = useState<StackMoveInDarkDraft>(() => stackDraftOf(NEW_STACK_MOVE_IN_DARK))
  const [dark, setDark] = useState<StackMoveInDarkDraft>(darkOpened)
  const darkId = useId()
  const { data: darkPlan } = useCueStackMoveInDarkQuery(
    { projectId, stackId: stack?.id ?? 0 },
    { skip: !open || stack == null || !runnable },
  )

  // The fields start afresh when the sheet opens or names another stack, never when the same stack
  // is re-read: a host passing the live list's copy hands a new one on every GO.
  const latestStack = useRef(stack)
  useEffect(() => {
    latestStack.current = stack
  })
  const stackId = stack?.id ?? null
  useEffect(() => {
    const stack = latestStack.current
    if (open) {
      setName(stack?.name ?? '')
      setInRunningOrder(stack?.inRunningOrder ?? true)
      setAtEnd(atEndOf(stack))
      setReleaseTime(String((stack?.releaseTimeMs ?? DEFAULT_RELEASE_MS) / 1000))
      setOverShow(stack?.overShow ?? 'ADDS')
      // A new stack starts on (Q2); one from a desk that sends no setting reads off.
      const opened = stackDraftOf(stack == null ? NEW_STACK_MOVE_IN_DARK : (stack.moveInDark ?? MOVE_IN_DARK_OFF))
      setDarkOpened(opened)
      setDark(opened)
    }
  }, [open, stackId])

  const releaseMs = releaseMsOf(releaseTime)
  // Taking a stack out of the running order sets Release unless it loops (D3).
  const changeRunningOrder = (on: boolean) => {
    setInRunningOrder(on)
    if (!on && (atEnd === 'STAY' || atEnd === 'CONTINUE')) setAtEnd('RELEASE')
  }
  const atEndOptions = inRunningOrder ? AT_END_OPTIONS : AT_END_OPTIONS.filter((o) => o.value !== 'CONTINUE')

  const darkResult = stackDraftResult(dark)
  const darkTouched = JSON.stringify(dark) !== JSON.stringify(darkOpened)

  const handleSave = async () => {
    const input: CueStackInput = {
      name: name.trim(),
      loop: atEnd === 'LOOP',
    }
    if (runnable) {
      input.inRunningOrder = inRunningOrder
      input.releaseAtEnd = atEnd === 'RELEASE'
      input.continueAtEnd = atEnd === 'CONTINUE'
      input.releaseTimeMs = releaseMs ?? DEFAULT_RELEASE_MS
      // Replaces is a busk stack's alone; back in the running order a stack adds.
      input.overShow = inRunningOrder ? 'ADDS' : overShow
    }
    if (runnable && (stack == null || darkTouched)) {
      if (darkResult.value != null) {
        // A time the operator did not type over keeps its stored value, not its tenths-of-a-second face.
        const stored = stack?.moveInDark
        input.moveInDark = {
          ...darkResult.value,
          delayMs: stored != null && dark.delay === darkOpened.delay ? stored.delayMs : darkResult.value.delayMs,
          timeMs: stored != null && dark.time === darkOpened.time ? stored.timeMs : darkResult.value.timeMs,
        }
      } else if (!dark.on) {
        // Switched off over fields it now hides: off, and the stored rest kept.
        input.moveInDark = { on: false }
      }
    }
    // Keep the sheet open if the save failed — errorToastMiddleware says what went wrong, and
    // closing would discard the operator's edits behind the toast.
    try {
      await onSave(input)
    } catch (error) {
      const pages = stackOnPadsOf(error)
      if (pages != null) setOnPads({ pages, input })
      return
    }
    onOpenChange(false)
  }

  const saveTakingPadsOff = async () => {
    const pending = onPads
    setOnPads(null)
    if (pending == null) return
    try {
      await onSave(pending.input, { force: true })
    } catch {
      return
    }
    onOpenChange(false)
  }

  // Only fields on screen can hold Save back: switched off, the block hides them.
  const isValid =
    name.trim().length > 0 && !(runnable && dark.on && darkResult.value == null) && !(runnable && releaseMs == null)

  return (
    <Sheet open={open} onOpenChange={onOpenChange}>
      <SheetContent side="right" className="flex flex-col sm:max-w-md">
        <SheetHeader>
          <SheetTitle>{stack ? 'Edit Cue Stack' : 'New Cue Stack'}</SheetTitle>
          <SheetDescription>
            {stack
              ? 'Update stack settings.'
              : 'Create a stack to group cues for sequential playback.'}
          </SheetDescription>
        </SheetHeader>

        <SheetBody>
          {/* Name */}
          <div className="space-y-1.5">
            <Label htmlFor="stack-name">Name</Label>
            <Input
              id="stack-name"
              autoFocus
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="e.g. Act 1"
              onKeyDown={(e) => {
                if (e.key === 'Enter' && isValid) handleSave()
              }}
            />
          </div>

          {runnable && (
            <>
              <div className="flex items-center justify-between gap-3">
                <div>
                  <Label htmlFor="stack-running-order">In the running order</Label>
                  <p className="text-xs text-muted-foreground">
                    {inRunningOrder
                      ? 'The show’s GO reaches this stack'
                      : 'A busk stack: run from its own GO or a pad, never the show’s'}
                  </p>
                </div>
                <Switch id="stack-running-order" checked={inRunningOrder} onChange={changeRunningOrder} />
              </div>

              {!inRunningOrder && (
                <div className="space-y-1.5">
                  <Label id="stack-over-show">Over the show</Label>
                  <ToggleGroup
                    type="single"
                    aria-labelledby="stack-over-show"
                    value={overShow}
                    onValueChange={(next) => next && setOverShow(next as StackOverShow)}
                    className="w-full justify-start"
                  >
                    {OVER_SHOW_OPTIONS.map((o) => (
                      <ToggleGroupItem key={o.value} value={o.value} title={o.hint} className="flex-1">
                        {o.label}
                      </ToggleGroupItem>
                    ))}
                  </ToggleGroup>
                  <p className="text-xs text-muted-foreground">{OVER_SHOW_OPTIONS.find((o) => o.value === overShow)?.hint}</p>
                </div>
              )}

              <div className="space-y-1.5">
                <Label id="stack-at-end">After the last cue</Label>
                <ToggleGroup
                  type="single"
                  aria-labelledby="stack-at-end"
                  value={atEnd}
                  onValueChange={(next) => next && setAtEnd(next as AtEnd)}
                  className="w-full justify-start"
                >
                  {atEndOptions.map((o) => (
                    <ToggleGroupItem key={o.value} value={o.value} title={o.hint} className="flex-1">
                      {o.label}
                    </ToggleGroupItem>
                  ))}
                </ToggleGroup>
                <p className="text-xs text-muted-foreground">{AT_END_OPTIONS.find((o) => o.value === atEnd)?.hint}</p>
              </div>

              <div className="space-y-1.5">
                <Label htmlFor="stack-release-time">Release time</Label>
                <div className="flex items-center gap-2">
                  <Input
                    id="stack-release-time"
                    inputMode="decimal"
                    className="w-24"
                    value={releaseTime}
                    onChange={(e) => setReleaseTime(e.target.value)}
                    aria-invalid={releaseMs == null}
                  />
                  <span className="text-xs text-muted-foreground">s</span>
                </div>
                <p className="text-xs text-muted-foreground">
                  {releaseMs == null ? 'Between 0 and 60 seconds.' : 'How long stopping the stack fades its light; 0 snaps.'}
                </p>
              </div>
            </>
          )}

          {/* A busk stack as stored, since a pad may name only one (D9): the switch flipped and not
              yet saved has not made it one. */}
          {stack != null && stack.type === 'STACK' && stack.inRunningOrder === false && (
            <div className="flex items-center justify-between gap-3">
              <div>
                <Label>Busk pages</Label>
                <p className="text-xs text-muted-foreground">A stack pad runs it from a bank: tap is GO</p>
              </div>
              <AddToBuskPageMenu projectId={projectId} record={{ kind: 'CUE_STACK', id: stack.id, name: stack.name }} />
            </div>
          )}

          {runnable && (
            <MoveInDarkStackBlock
              draft={dark}
              onChange={setDark}
              plan={darkPlan}
              idBase={darkId}
              onShowCues={
                stack != null && onShowDarkCues
                  ? () => {
                      onOpenChange(false)
                      onShowDarkCues(stack.id)
                    }
                  : undefined
              }
            />
          )}

          {/* Set for this stack (stage-view plan session 8). Saves itself, like the cue editor's Scenery tab, rather
              than waiting for Save — a new stack has no id to hang one on, so it appears once the
              stack exists. */}
          {stack != null && stack.type === 'STACK' && (
            <div className="space-y-2 border-t pt-3">
              <Label className="flex items-center gap-1.5">
                <Blinds className="size-3.5" />
                Set for this stack
              </Label>
              <p className="text-xs text-muted-foreground">
                While this stack is live these elements take these states, under anything its cues
                change. Stopping the stack lets them go.
              </p>
              <SceneryEditor
                projectId={projectId}
                owner={`${projectId}|stack ${stack.id}|scenery`}
                scenery={scenery ?? EMPTY_SCENERY}
                withTime={false}
                addLabel="Add state"
                idPrefix={`stack-${stack.id}-set`}
                onSave={(items) => setStackScenery({ projectId, stackId: stack.id, scenery: items }).unwrap()}
              />
            </div>
          )}

          <p className="text-xs text-muted-foreground">
            Auto-advance and crossfade are configured per-cue in the cue editor.
          </p>
        </SheetBody>

        <SheetFooter className="flex-row justify-end gap-2">
          <Button variant="outline" onClick={() => onOpenChange(false)} disabled={isSaving}>
            Cancel
          </Button>
          <Button onClick={handleSave} disabled={!isValid || isSaving}>
            {isSaving && <Loader2 className="size-4 mr-2 animate-spin" />}
            {stack ? 'Save' : 'Create'}
          </Button>
        </SheetFooter>
      </SheetContent>
      <AlertDialog open={onPads != null} onOpenChange={(open) => !open && setOnPads(null)}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Take its pads off?</AlertDialogTitle>
            <AlertDialogDescription>
              {onPads != null &&
                `${stack?.name ?? 'This stack'} is on busk ${onPads.pages.length === 1 ? 'page' : 'pages'} ${pageList(onPads.pages)}. A pad runs only a busk stack, so putting it back into the running order takes its pads off.`}
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction onClick={() => void saveTakingPadsOff()}>Take the pads off</AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </Sheet>
  )
}
