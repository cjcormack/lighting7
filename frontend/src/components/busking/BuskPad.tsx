import { useRef } from 'react'
import { useDraggable, useDroppable } from '@dnd-kit/core'
import { AudioWaveform, Eye, Flame, Hand, Layers, ListChecks, Play, RotateCcw, Square, StepBack, Undo2, X } from 'lucide-react'
import { cn } from '@/lib/utils'
import {
  ContextMenu,
  ContextMenuContent,
  ContextMenuItem,
  ContextMenuSeparator,
  ContextMenuTrigger,
} from '@/components/ui/context-menu'
import { dispatchSyntheticContextMenu, useLongPress } from '@/hooks/useLongPress'
import { registerDragOverlay } from '@/components/dnd/dragOverlayRegistry'
import type { BuskPad } from '@/api/buskApi'
import type { CueRing } from '@/api/cueHoldsApi'
import type { CueStack } from '@/api/cueStacksApi'
import { DISARMED, type EffectsArmState } from '@/api/effectsApi'
import { useAnimatedProgress, useFadeRemainMs } from '@/hooks/useAnimatedProgress'
import { nextInLabel, stackRunPositionLabel, useStackRun, type StackRun } from '@/hooks/useStackRun'
import { heldByLabel, stackPadCueLabel, type StackHolding } from './stackPad'
import { buskPadId, type PadAddress } from '@/lib/buskLayout'
import { useStackPadHighlight } from '@/lib/buskHighlight'
import { useBuskEdit } from './BuskEditProvider'
import type { FxPresence } from './buskingTypes'
import { FxPadDetail } from './FxPadDetail'
import {
  armPadState,
  FX_GLYPH_CLASS,
  PAD_FACE_SHELL,
  PAD_SHELL,
  padFaceOf,
  padPresenceClass,
  type ArmPadTone,
  type PadFace,
} from './padFace'
import { buskDragData, DROP_DEPTH, liftsBank, type BuskDropData, type BuskPadDragData } from './buskDnd'
import { tapVerb } from '@/components/press/PressGestures'
import type { PressInto } from '@/hooks/usePress'
import { CopyOscAddressMenu } from '@/components/osc/CopyOscAddressMenu'
import { AssignToSurfaceMenuItem } from '@/components/surfaces/AssignToSurface'
import { useCurrentProjectQuery } from '@/store/projects'
import { useEffectsArmQuery } from '@/store/effects'
import { useArmCountdown } from '@/components/effects/useArmCountdown'
import { useCannons } from '@/components/effects/useCannons'

/** A busk pad presses the programmer: it has no focused Look to write into. */
const PROGRAMMER_INTO: PressInto = { kind: 'programmer' }

/**
 * One pad, whatever it holds.
 *
 * There were two pad components before the layout: the library pool's three-state toggle and the
 * pinned-cue grid's two-state one. A bank mixes all three kinds in one grid, so they converge here
 * — one shell, one geometry, one edit affordance, and two *faces* inside it, because a cue really
 * does say something different (a number, a name and a stack, lit green when it is on stage) from a
 * template or a Look (a name, a detail line, and a three-rung presence ring in the accent colour).
 */

function LookFace({
  face,
  pad,
  presence,
  live,
}: {
  face: PadFace
  pad: BuskPad
  presence: FxPresence
  live: boolean
}) {
  return (
    <>
      <span className="flex items-center gap-1.5">
        {/* An effect template has no value to preview, so the FX glyph stands where a swatch would
            — the same substitution the palette sheet's Value column and the picker make. */}
        {face.isFx && <AudioWaveform className={FX_GLYPH_CLASS} />}
        {face.swatch && (
          <span
            aria-hidden
            className="size-3 shrink-0 rounded shadow-[inset_0_0_0_1px_rgba(255,255,255,0.15)]"
            style={{ background: face.swatch }}
          />
        )}
        <span
          className={cn(
            'text-sm font-medium leading-tight',
            presence !== 'none' ? 'text-primary' : 'text-foreground',
          )}
        >
          {face.name}
        </span>
      </span>
      <span className="mt-0.5 line-clamp-1 text-[10px] leading-tight text-muted-foreground">
        {live && pad.kind === 'PALETTE' && pad.palette?.kind === 'fx' ? (
          <FxPadDetail palette={pad.palette} />
        ) : (
          face.detail
        )}
      </span>
    </>
  )
}

function CueFace({ face }: { face: PadFace }) {
  return (
    <>
      {/* No dimming for an auto number: `BuskCue` does not carry `cueNumberAuto`, and a pad names
          one cue rather than a run of them, so the provisional/typed distinction has nothing to
          contrast against here. */}
      <span className="font-mono text-[13px] font-bold tabular-nums">{face.cueNumber ?? '—'}</span>
      <span className="line-clamp-1 text-[11px] text-muted-foreground">{face.name}</span>
      <span className="line-clamp-1 text-[9px] text-muted-foreground/70">{face.stackName}</span>
    </>
  )
}

const CUE_SHELL = 'flex-col items-start gap-0.5 px-2.5 py-2 text-left'

/** Taller than a cue pad: four lines in every state, and the fade, so the row never grows. */
const STACK_SHELL = 'min-h-[88px] flex-col items-start gap-0.5 px-2.5 py-2 text-left'

/**
 * A stack pad's face, four lines in every state: its name, then the live cue, the next and the
 * auto-advance countdown while it runs; *stopped* and the cue a tap starts on while it is not; *no
 * cues* for an empty one. A line with nothing to say is drawn blank. A running stack adds its
 * position (*2 / 4*) and a loop glyph. [run] is null in the drag ghost, which is hookless and draws
 * the frozen face.
 */
function StackFace({
  face,
  name,
  run,
}: {
  face: PadFace
  /** The stack's live name (the list's), so a rename by any door shows; the frozen face's in the ghost. */
  name: string
  run: StackRun | null
}) {
  const position = run != null ? stackRunPositionLabel(run.position) : null
  return (
    <>
      <span className="line-clamp-1 text-[13px] font-semibold leading-tight">{name}</span>
      {run == null ? (
        <>
          <span className="line-clamp-1 text-[10px] text-muted-foreground">{face.detail}</span>
          <BlankLine />
          <CountdownLine />
        </>
      ) : run.empty ? (
        <>
          <span className="line-clamp-1 text-[11px] text-muted-foreground">no cues</span>
          <BlankLine />
          <CountdownLine />
        </>
      ) : run.running ? (
        <>
          <span className="line-clamp-1 text-[11px]">
            {run.live != null ? stackPadCueLabel(run.live) : '—'}
            {position != null && <span className="text-muted-foreground"> · {position}</span>}
          </span>
          <span className="line-clamp-1 text-[10px] text-muted-foreground">
            {run.loop && <RotateCcw aria-label="loops" className="mr-0.5 inline size-2.5 align-[-1px]" />}
            {run.next != null
              ? `→ ${stackPadCueLabel(run.next)}`
              : run.atEnd === 'RELEASE'
                ? '→ release'
                : run.atEnd === 'CONTINUE'
                  ? '→ next stack'
                  : 'last cue'}
          </span>
          <StackCountdown auto={run.auto} />
        </>
      ) : (
        <>
          <span className="line-clamp-1 text-[11px] text-muted-foreground">— stopped</span>
          <span className="line-clamp-1 text-[10px] text-muted-foreground">
            {run.next != null ? `GO starts ${stackPadCueLabel(run.next)}` : '\u00a0'}
          </span>
          <CountdownLine />
        </>
      )}
      {run != null && run.running && <StackFadeBar fade={run.fade} />}
    </>
  )
}

const ARM_TONE_CLASS: Record<ArmPadTone, string> = {
  idle: 'bg-card',
  armed: 'border-red-500 bg-red-600/25 ring-1 ring-red-500/50',
  blind: 'border-amber-500 bg-amber-500/20 ring-1 ring-amber-500/40',
}

/** The arm pad's face: *Arm pyro* over the desk's arm, or over its frozen line in the hookless ghost. */
function ArmPadFace({ face, arm }: { face: PadFace; arm: EffectsArmState | null }) {
  const tone = arm == null ? 'idle' : armPadState(arm.armed, arm.rehearsal, null, 0).tone
  return (
    <>
      <span className="flex items-center gap-1.5">
        <Flame className={cn('size-3 shrink-0', tone === 'armed' ? 'text-red-500' : tone === 'blind' ? 'text-amber-500' : 'text-muted-foreground')} />
        <span className="text-sm font-medium leading-tight">{face.name}</span>
      </span>
      <span className="mt-0.5 line-clamp-1 text-[10px] leading-tight text-muted-foreground tabular-nums">
        {arm == null ? face.detail : <ArmPadDetail arm={arm} />}
      </span>
    </>
  )
}

/** Below the pad so only an arm pad ticks with the countdown and follows the rig's cannons. */
function ArmPadDetail({ arm }: { arm: EffectsArmState }) {
  const seconds = useArmCountdown(arm)
  const { data: project } = useCurrentProjectQuery()
  const cannons = useCannons(project?.id ?? null)
  const keys = new Set(cannons.map((c) => c.key))
  const loaded = arm.tubes.filter((t) => keys.has(t.fixture)).length
  return <>{armPadState(arm.armed, arm.rehearsal, seconds, loaded).detail}</>
}

function BlankLine() {
  return (
    <span aria-hidden className="text-[10px]">
      {'\u00a0'}
    </span>
  )
}

/** *next in 1.2 s* while the server will roll the stack on; its line blank otherwise. */
function StackCountdown({ auto }: { auto: StackRun['auto'] }) {
  const remainMs = useFadeRemainMs(auto)
  return <CountdownLine>{remainMs == null ? undefined : nextInLabel(remainMs)}</CountdownLine>
}

/** Hookless, so the drag ghost can draw it. */
function CountdownLine({ children }: { children?: string }) {
  return (
    <span data-stack-countdown className="line-clamp-1 text-[10px] text-blue-400 tabular-nums">
      {children ?? '\u00a0'}
    </span>
  )
}

/**
 * The live cue's fade, drawn under the face from the server's anchor (`useStackRun`): a pad mounted
 * mid-fade, after a page turn or a reconnect, draws it from where it stands, and one mounted after it
 * finished draws nothing.
 */
function StackFadeBar({ fade }: { fade: StackRun['fade'] }) {
  const progress = useAnimatedProgress(fade)
  if (progress == null || progress >= 1) return null
  return (
    <span aria-hidden className="absolute inset-x-2 bottom-1 h-0.5 overflow-hidden rounded-full bg-green-500/20">
      <span className="block h-full bg-green-500" style={{ width: `${progress * 100}%` }} />
    </span>
  )
}

export interface BuskPadButtonProps {
  pad: BuskPad
  at: PadAddress
  /** For a template or Look pad. A cue pad reads {@link cueRing} instead. */
  presence: FxPresence
  /**
   * For a cue pad (D11): `loose` — a press holds it, drawn solid, and the next press lets it go;
   * `stack` — live only because a stack holds it, drawn as an outline, and a press takes it loose;
   * null — off.
   */
  cueRing: CueRing
  editing: boolean
  onPress: () => void
  /** ⌥click and the menu's *Apply as values* — a palette or Look pad's literals, with no layer. */
  onApplyValues?: () => void
  /** False when the busk pair names no target, which the menu's first verb has to say. */
  hasSelection?: boolean
  onRemove: () => void
  /** The hold menu's *View* — the library is where a record is actually edited. */
  onInspect: () => void
  /** The hold menu's *Pick up* — this record into the desk's hand (multi-screen plan §3.5). */
  onPickUp: () => void
  /** A stack pad's stack as the stack list holds it, for its live face. */
  stack?: CueStack
  /** A stack pad's menu: one cue back. */
  onStackBack?: () => void
  /** A stack pad's menu: stop the stack over its release time (busk-stack plan D6). */
  onStackRelease?: () => void
  /** The stack holding a cue pad's cue, named under it while only a stack holds it. */
  heldBy?: StackHolding | null
  onRevealStack?: (stackId: number) => void
}

export function BuskPadButton({
  pad,
  at,
  presence,
  cueRing,
  editing,
  onPress,
  onApplyValues,
  hasSelection = true,
  onRemove,
  onInspect,
  onPickUp,
  stack,
  onStackBack,
  onStackRelease,
  heldBy = null,
  onRevealStack,
}: BuskPadButtonProps) {
  const face = padFaceOf(pad)
  const isCue = face.kind === 'CUE'
  const isStack = face.kind === 'CUE_STACK'
  const isArm = face.kind === 'DESK_FUNCTION'
  const stackView = useStackRun(isStack ? stack : null)
  const { data: armData } = useEffectsArmQuery(undefined, { skip: !isArm })
  const arm = armData ?? DISARMED
  const armTone = armPadState(arm.armed, arm.rehearsal, null, 0).tone
  const name = isStack ? (stack?.name ?? face.name) : face.name
  const id = buskPadId(at)
  const heldLine = isCue && cueRing === 'stack' && !editing && heldBy != null ? heldBy : null
  const { source, foreign } = useBuskEdit()
  const highlight = useStackPadHighlight(isStack ? pad.cueStack?.id : null)
  const draggingBank = liftsBank(source)

  const { attributes, listeners, setNodeRef: setDragRef, isDragging } = useDraggable({
    id,
    data: { type: 'busk-pad', at, face } satisfies BuskPadDragData,
    disabled: !editing,
  })
  // Not a droppable while a bank is lifted — a bank lands on the bank zones, and a pad that stayed
  // droppable would win the collision (it is the deepest thing there) for a drop that then refuses.
  const { setNodeRef: setDropRef } = useDroppable({
    id,
    data: { type: 'busk-drop', target: { kind: 'pad', at }, depth: DROP_DEPTH.pad } satisfies BuskDropData,
    disabled: !editing || draggingBank || foreign,
  })
  // One node carries the drag ref, the drop ref and the context-menu trigger. Merging them here —
  // rather than wrapping `body` in a `<div ref={triggerRef}>` — is what keeps the pad itself the
  // direct child of the bank's CSS Grid: an extra wrapper becomes the grid item and takes the row's
  // `align-items: stretch` for itself, leaving the pad's visible shell sized to its own content in
  // a taller row. `CueSlotCell` merges its three refs onto one node for the same reason.
  const triggerRef = useRef<HTMLElement | null>(null)
  const setRef = (node: HTMLElement | null) => {
    setDragRef(node)
    setDropRef(node)
    triggerRef.current = node
  }

  /**
   * The hold opens the pad's **menu**, where it used to navigate straight to the library.
   *
   * On a palette or Look pad it names the tap's verb first (*Put on* / *Take off these heads*), then
   * *Apply as values*, *Pick up* and *View*; a cue pad's is *Pick up* and *View*. A hold cannot mean
   * two things, so it is the menu and never a press. The dispatch is {@link dispatchSyntheticContextMenu}, shared with
   * `CueSlotCell`: it reaches a Radix context menu from a touch hold, leaves right-click working on
   * a mouse for free, and — the part that is not merely convenience — **clears Radix's own 700ms
   * touch timer** through the trigger's `onContextMenu`, so one finger cannot arm two hold
   * detectors. (`PalettePressButton`'s chip has no such dispatch, which is exactly why it must not
   * use a `ContextMenuTrigger` at all; see the note there.)
   *
   * ⌥click is *Apply as values* on a palette or Look pad (apply-model plan D8). The press fires on
   * `pointerup`, which carries no modifier of its own here, so the down's is kept in `altRef`.
   */
  const altRef = useRef(false)
  const valuesOnAlt = !isCue && !isStack && !isArm && onApplyValues != null
  const { handlers: holdHandlers } = useLongPress({
    onLongPress: (origin) => dispatchSyntheticContextMenu(triggerRef.current, origin),
    onPress: () => (valuesOnAlt && altRef.current ? onApplyValues?.() : onPress()),
    disabled: editing,
  })
  const handlers = {
    ...holdHandlers,
    onPointerDown: (e: React.PointerEvent) => {
      altRef.current = e.altKey
      holdHandlers.onPointerDown(e)
    },
  }

  const body = (
    <div ref={setRef} data-busk-stack-pad={isStack ? pad.cueStack?.id : undefined} className="relative">
      <button
        type="button"
        {...(editing ? attributes : {})}
        {...(editing ? listeners : handlers)}
        // The notes are off the pad's face — the mock has room for a name and one line of detail.
        title={editing ? name : (face.notes ?? name)}
        aria-pressed={isArm ? arm.armed : isStack ? (stackView?.running ?? false) : isCue ? cueRing === 'loose' : presence !== 'none'}
        className={cn(
          PAD_SHELL,
          'w-full',
          isStack ? STACK_SHELL : isCue ? CUE_SHELL : PAD_FACE_SHELL,
          isArm
            ? ARM_TONE_CLASS[armTone]
            : isStack
            ? cn('bg-card', stackView?.running && 'border-green-500 bg-green-500/25 ring-1 ring-green-500/50')
            : isCue
            ? cn(
                'bg-card',
                cueRing === 'loose' && 'border-green-500 bg-green-500/25 ring-1 ring-green-500/50',
                cueRing === 'stack' && 'border-green-500/80 ring-1 ring-green-500/35',
              )
            : padPresenceClass(presence),
          editing
            ? 'cursor-grab'
            : cn('active:scale-95', isCue || isStack ? 'hover:bg-accent' : 'hover:brightness-110'),
          // Room for the held-by line on every cue pad, so a chase moving on reflows no row.
          isCue && 'pb-6',
          // The source stays in place and ghosted while it is lifted; the dashed slot elsewhere in
          // the bank is where it would land.
          isDragging && 'opacity-40',
        )}
      >
        {isArm ? (
          <ArmPadFace face={face} arm={arm} />
        ) : isStack ? (
          <StackFace face={face} name={name} run={stackView} />
        ) : isCue ? (
          <CueFace face={face} />
        ) : (
          <LookFace face={face} pad={pad} presence={presence} live />
        )}
        {!isCue && !isStack && !isArm && presence !== 'none' && (
          <div
            className={cn(
              'absolute top-1.5 right-1.5 size-2 rounded-full',
              presence === 'all' ? 'bg-primary' : 'bg-primary/50',
            )}
          />
        )}
      </button>
      {heldLine != null && (
        // A sibling of the pad, not inside it: a tap here reads the stack, where the pad's takes the
        // cue loose.
        <button
          type="button"
          onClick={() => onRevealStack?.(heldLine.stack.id)}
          className="absolute inset-x-1 bottom-1 line-clamp-1 rounded px-1.5 text-left text-[9px] text-green-500 hover:bg-accent"
        >
          {heldByLabel(heldLine)}
        </button>
      )}
      <HighlightRing generation={highlight} className="rounded-lg" />
      {editing && (
        <button
          type="button"
          onClick={onRemove}
          aria-label={`Remove ${face.name}`}
          // Top-*left*, because the presence dot owns the other corner.
          className="absolute -top-[7px] -left-[7px] grid size-[18px] place-items-center rounded-full border bg-muted text-muted-foreground hover:bg-accent hover:text-foreground"
        >
          <X className="size-2.5" strokeWidth={2.5} />
        </button>
      )}
    </div>
  )

  const verb = tapVerb(
    PROGRAMMER_INTO,
    presence,
    hasSelection,
    !(pad.kind === 'PALETTE' && (pad.palette?.isGeneric ?? true)),
    pad.kind === 'LOOK',
  )

  // No menu while editing: there the pad is a drag handle, `useLongPress` is disabled and the only
  // gestures are drag and the cross.
  if (editing) return body

  // The arm pad's menu (pyro plan D9): its tap named. No *Pick up* and no *View*: it holds no record.
  if (isArm) {
    return (
      <ContextMenu>
        <ContextMenuTrigger asChild>{body}</ContextMenuTrigger>
        <ContextMenuContent>
          <ContextMenuItem onSelect={onPress}>
            <Flame className="mr-2 size-4" />
            {arm.armed ? 'Disarm' : 'Arm'}
          </ContextMenuItem>
          {pad.id != null && <PadOscAddress padId={pad.id} />}
          {pad.uuid != null && (
            <AssignToSurfaceMenuItem target={{ name: face.name, subjects: [{ type: 'record', kind: 'PAD', uuid: pad.uuid }] }} menu="context" />
          )}
        </ContextMenuContent>
      </ContextMenu>
    )
  }

  // A stack pad's menu (busk-stack plan D9): GO, Back and Release where each does something, and
  // View. No *Pick up*: the hand carries palettes, Looks and cues, and a stack pad stays put.
  if (isStack) {
    const running = stackView?.running ?? false
    return (
      <ContextMenu>
        <ContextMenuTrigger asChild>{body}</ContextMenuTrigger>
        <ContextMenuContent>
          {(stackView?.canGo ?? false) && (
            <ContextMenuItem onSelect={onPress}>
              <Play className="mr-2 size-4" />
              GO
            </ContextMenuItem>
          )}
          {(stackView?.canBack ?? false) && onStackBack != null && (
            <ContextMenuItem onSelect={onStackBack}>
              <StepBack className="mr-2 size-4" />
              Back
            </ContextMenuItem>
          )}
          {running && onStackRelease != null && (
            <ContextMenuItem onSelect={onStackRelease}>
              <Square className="mr-2 size-4" />
              Release
            </ContextMenuItem>
          )}
          {pad.id != null && <PadOscAddress padId={pad.id} />}
          {pad.uuid != null && (
            <AssignToSurfaceMenuItem target={{ name: face.name, subjects: [{ type: 'record', kind: 'PAD', uuid: pad.uuid }] }} menu="context" />
          )}
          <ContextMenuSeparator />
          <ContextMenuItem onSelect={onInspect}>
            <Eye className="mr-2 size-4" />
            View
          </ContextMenuItem>
        </ContextMenuContent>
      </ContextMenu>
    )
  }

  return (
    <ContextMenu>
      <ContextMenuTrigger asChild>{body}</ContextMenuTrigger>
      <ContextMenuContent>
        {/* The tap's verb, named, then *Apply as values* — the press gestures every chip and pad
            share (apply-model plan §4.1). A cue pad is playback, outside the model. */}
        {!isCue && (
          <>
            <ContextMenuItem onSelect={onPress}>
              {verb.gesture === 'off' ? <Undo2 className="mr-2 size-4" /> : <Layers className="mr-2 size-4" />}
              {verb.label}
            </ContextMenuItem>
            {onApplyValues != null && (
              <ContextMenuItem onSelect={onApplyValues}>
                <ListChecks className="mr-2 size-4" />
                Apply as values
              </ContextMenuItem>
            )}
            <ContextMenuSeparator />
          </>
        )}
        <ContextMenuItem onSelect={onPickUp}>
          <Hand className="mr-2 size-4" />
          Pick up
        </ContextMenuItem>
        {pad.id != null && <PadOscAddress padId={pad.id} />}
        {pad.uuid != null && (
          <AssignToSurfaceMenuItem target={{ name: face.name, subjects: [{ type: 'record', kind: 'PAD', uuid: pad.uuid }] }} menu="context" />
        )}
        <ContextMenuSeparator />
        <ContextMenuItem onSelect={onInspect}>
          <Eye className="mr-2 size-4" />
          View
        </ContextMenuItem>
      </ContextMenuContent>
    </ContextMenu>
  )
}

/** The pad's OSC address: the busk view shows the current project's pages, so it is that project's. */
function PadOscAddress({ padId }: { padId: number }) {
  const { data: project } = useCurrentProjectQuery()
  if (project == null) return null
  return <CopyOscAddressMenu projectId={project.id} records={[{ kind: 'PAD', id: padId }]} menu="context" />
}

/** The pad-shaped placeholder that opens where a drop would land. */
export function BuskDropSlot({ tall = false }: { tall?: boolean }) {
  return (
    <div
      aria-hidden
      // Never a droppable, and never hit-testable: if the slot could be the thing you are over, it
      // would open under the pointer, shift the layout, and take itself away again.
      className={cn(
        'pointer-events-none rounded-lg border-2 border-dashed border-primary bg-primary/5',
        tall ? 'min-h-[56px]' : 'min-h-[56px]',
      )}
    />
  )
}

/** The lifted pad under the cursor. Hookless by contract — see `PadFace`. */
function PadGhost({ face }: { face: PadFace }) {
  const isCue = face.kind === 'CUE'
  const isStack = face.kind === 'CUE_STACK'
  return (
    <div
      className={cn(
        PAD_SHELL,
        isStack ? STACK_SHELL : isCue ? CUE_SHELL : PAD_FACE_SHELL,
        'w-[120px] border-primary bg-card opacity-90 shadow-lg',
      )}
      style={{ transform: 'rotate(-2deg)' }}
    >
      {face.kind === 'DESK_FUNCTION' ? (
        <ArmPadFace face={face} arm={null} />
      ) : isStack ? (
        <StackFace face={face} name={face.name} run={null} />
      ) : isCue ? (
        <CueFace face={face} />
      ) : (
        <LookFace face={face} pad={{ kind: face.kind }} presence="none" live={false} />
      )}
    </div>
  )
}

/**
 * A busk highlight's ring round its `relative` host: it flashes, or holds still under reduced
 * motion. Keyed on the generation, so each highlight flashes afresh.
 */
export function HighlightRing({ generation, className }: { generation: number | null; className?: string }) {
  if (generation == null) return null
  return (
    <span
      key={generation}
      data-busk-highlight
      aria-hidden
      className={cn(
        'pointer-events-none absolute inset-0 shadow-[0_0_0_3px_var(--primary)] motion-safe:animate-[busk-pad-highlight_0.8s_ease-in-out_2]',
        className,
      )}
    />
  )
}

/**
 * Registered at module scope so `Layout.tsx`'s overlay can draw a busk pad without the app shell
 * ever importing one. A busk drag cannot happen without this module being loaded.
 */
registerDragOverlay((active) => {
  const tab = active.data.current
  if (tab?.type === 'busk-page-tab') {
    return (
      <div
        className="rounded-lg border border-primary bg-card px-4 py-1.5 text-[13px] font-semibold opacity-90 shadow-lg"
        style={{ transform: 'rotate(-2deg)' }}
      >
        {String(tab.name ?? 'Page')}
      </div>
    )
  }
  const data = buskDragData(active)
  if (data == null) return null
  if (data.type === 'busk-layout' || data.type === 'busk-bank') {
    const caption =
      data.type === 'busk-layout' || data.kind === 'RUNNING'
        ? 'live stacks, one line'
        : `${data.padCount} ${data.padCount === 1 ? 'pad' : 'pads'}`
    return (
      <div
        className="w-[130px] rounded-[10px] border border-primary bg-card p-2.5 opacity-90 shadow-lg"
        style={{ transform: 'rotate(-2deg)' }}
      >
        <div className="truncate text-[11px] font-semibold">{data.name || 'Bank'}</div>
        <div className="mt-1 text-[10px] text-muted-foreground">{caption}</div>
      </div>
    )
  }
  return <PadGhost face={data.face} />
})
