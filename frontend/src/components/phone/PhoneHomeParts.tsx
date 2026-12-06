import { Link } from 'react-router'
import { ChevronRight } from 'lucide-react'
import type { ProjectSummary } from '@/api/projectApi'
import { LiveRow, StatusRow } from '@/components/projectHome/HomeParts'
import { OffRigDot } from '@/components/NotOnRig'
import { keepAwakeLine, useKeepAwakeState } from '@/hooks/useKeepAwake'
import { controlFaceOf, outputLineOf, programmerLineOf, stacksFaceOf } from '@/lib/phoneHome'
import { RIG_DOT_LABEL, rigDotOf, type RigDot } from '@/lib/projectSwitch'
import { useShowViewPath } from '@/lib/showPosition'
import { checkFixtureName } from '@/lib/check'
import { openNotesFace } from '@/lib/fixtureNotes'
import { phoneCheckPath, phoneControlPath, phoneNotesPath } from '@/lib/phoneViews'
import { useProgrammerFade } from '@/lib/programmerFade'
import { cn } from '@/lib/utils'
import { Button } from '@/components/ui/button'
import { useProgrammerClear } from '@/components/programmer/useProgrammerClear'
import { useProgrammerContent } from '@/components/programmer/useProgrammerContent'
import { OFF_RIG_LABEL, navItems, type NavItem } from '@/navigation'
import { useArtNetReachability } from '@/store/artNet'
import { useAuthStatusQuery } from '@/store/auth'
import { useCheck } from '@/store/check'
import { useProjectCueStackListQuery } from '@/store/cueStacks'
import { useFixtureNoteListQuery } from '@/store/fixtureNotes'
import { useGroupListQuery } from '@/store/groups'
import { useGrandMasterLevel } from '@/store/grandMaster'
import { useProgrammerSummaryQuery } from '@/store/programmer'
import { useRigSafety } from '@/store/rigSafety'
import { useVisiblePatchListQuery } from '@/store/patches'
import { useIsDeskConnected } from '@/store/status'
import { useVenueHold } from '@/store/venueHold'

/**
 * Phone home's card for the show on the rig: its name and dot, as the app
 * bar's switcher reads them, then *Live*, *Output* and *Programmer*. It names the project on the
 * rig whichever project the page is for.
 */
export function RigCard({ current }: { current: ProjectSummary | null }) {
  const dot = useRigDot(current)
  if (current == null) {
    return (
      <section data-rig-card="" className="rounded-lg border bg-card px-3 py-3 text-sm text-muted-foreground">
        Nothing on the rig
      </section>
    )
  }
  return (
    <section data-rig-card="" className="rounded-lg border bg-card">
      <div className="flex items-center gap-2 px-3 pt-3 pb-1">
        <span
          aria-hidden
          data-rig-dot={dot}
          title={RIG_DOT_LABEL[dot]}
          className={cn(
            'size-2.5 shrink-0 rounded-full',
            dot === 'sending' && 'bg-green-500',
            dot === 'held' && 'bg-amber-500',
            dot === 'blackout' && 'border-[1.5px] border-foreground',
            dot === 'offline' && 'bg-muted-foreground/50',
          )}
        />
        <span className="min-w-0 flex-1 truncate font-semibold">{current.name}</span>
        <span className="shrink-0 text-xs text-muted-foreground">On the rig</span>
      </div>
      {/* Wide enough for *Programmer*, the longest label. */}
      <dl className="divide-y text-sm [&_dt]:w-20">
        <LiveRow projectId={current.id} />
        <OutputRow dot={dot} />
        <ProgrammerRow projectId={current.id} />
      </dl>
    </section>
  )
}

function useRigDot(current: ProjectSummary | null): RigDot {
  return rigDotOf(current?.id, useVenueHold(), useRigSafety(), useIsDeskConnected())
}

function OutputRow({ dot }: { dot: RigDot }) {
  const level = useGrandMasterLevel()
  const reachability = useArtNetReachability()
  return (
    <StatusRow label="Output" fact="output">
      {outputLineOf(dot, level, reachability)}
    </StatusRow>
  )
}

/**
 * The programmer's entry count and blind state, as `ProgrammerIndicator` reads them, and *Clear*: the
 * programmer action bar's, at its fade, with no confirmation since undo takes it back. It is there
 * while the programmer holds anything the bar's Clear would release, and waits for the desk (D6).
 */
function ProgrammerRow({ projectId }: { projectId: number }) {
  const { data: summary } = useProgrammerSummaryQuery()
  const { hasContent } = useProgrammerContent(projectId)
  const connected = useIsDeskConnected()
  const fade = Number(useProgrammerFade()) || 0
  const clear = useProgrammerClear(projectId)
  return (
    <StatusRow
      label="Programmer"
      fact="programmer"
      actions={
        hasContent && (
          <Button variant="outline" size="sm" disabled={!connected} onClick={() => clear(fade)} data-programmer-clear="">
            Clear
          </Button>
        )
      }
    >
      {programmerLineOf(summary?.entryCount ?? 0, summary?.blind ?? false)}
    </StatusRow>
  )
}

/** The live views Phone home opens, by their sidebar rows: Show, then Busk. */
const TILE_NAV_IDS = ['program', 'fx'] as const

/**
 * One tile per view a phone opens, two across, and none for a view the project has not got (a
 * venue has no Show or Busk). Check comes first, outlined while a check is up, then Notes, which are
 * the desk's and need no rig, then Control. Off the rig the live views' tiles are muted, as the sidebar's rows are,
 * and open the same *not on the rig* page. *Full desk* is the project's home, where nothing is taken
 * away.
 */
export function PhoneTiles({ project }: { project: ProjectSummary }) {
  const onRig = project.isCurrent
  const { data: stacks } = useProjectCueStackListQuery(project.id, { skip: !onRig })
  const isVenue = project.kind === 'VENUE'
  const showPath = useShowViewPath(project.id)
  const faces: Record<string, string | undefined> = {
    program: stacksFaceOf(onRig ? stacks?.length : undefined),
  }
  const live = TILE_NAV_IDS.map((id) => navItems.find((item) => item.id === id)).filter(
    (item): item is NavItem => item != null && !(isVenue && item.hiddenInVenue),
  )
  return (
    <div className="grid grid-cols-2 gap-2" data-phone-tiles="">
      <CheckTile project={project} />
      <NotesTile projectId={project.id} />
      <ControlTile project={project} />
      {live.map((item) => (
        <Tile
          key={item.id}
          id={item.id}
          to={item.id === 'program' ? showPath : item.path(project.id)}
          label={item.label}
          face={onRig ? faces[item.id] : OFF_RIG_LABEL}
          offRig={!onRig}
        />
      ))}
      <Tile id="full-desk" to={`/projects/${project.id}`} label="Full desk" face="Everything else" more />
    </div>
  )
}

/** Check's tile: the fixture up and where it is in the list, while a check is up. */
function CheckTile({ project }: { project: ProjectSummary }) {
  const onRig = project.isCurrent
  const check = useCheck()
  const { data: patches } = useVisiblePatchListQuery(project.id, { skip: !onRig || !check.active })
  const running = onRig && check.active
  const name = checkFixtureName(check, patches)
  const position = check.current != null ? check.list.indexOf(check.current) + 1 : 0
  const face = !onRig
    ? OFF_RIG_LABEL
    : !running
      ? 'One light at a time'
      : name != null
        ? `${position} of ${check.list.length} · ${name} up`
        : 'Running'
  return (
    <Tile id="check" to={phoneCheckPath(project.id)} label="Check" face={face} offRig={!onRig} outlined={running} />
  )
}

/** Notes' tile: how many are open on the desk. Notes are the desk's, so it is never muted off the rig. */
function NotesTile({ projectId }: { projectId: number }) {
  const { data: notes } = useFixtureNoteListQuery()
  return <Tile id="notes" to={phoneNotesPath(projectId)} label="Notes" face={openNotesFace(notes)} />
}

/** Control's tile: how many fixtures and groups the rig has to set, read only while the project is on it. */
function ControlTile({ project }: { project: ProjectSummary }) {
  const onRig = project.isCurrent
  const { data: patches } = useVisiblePatchListQuery(project.id, { skip: !onRig })
  const { data: groups } = useGroupListQuery(undefined, { skip: !onRig })
  const face = onRig ? (controlFaceOf(patches?.length, groups?.length) ?? 'Find and set') : OFF_RIG_LABEL
  return <Tile id="control" to={phoneControlPath(project.id)} label="Control" face={face} offRig={!onRig} />
}

function Tile({
  id,
  to,
  label,
  face,
  offRig = false,
  more = false,
  outlined = false,
}: {
  id: string
  to: string
  label: string
  face?: string
  offRig?: boolean
  more?: boolean
  outlined?: boolean
}) {
  return (
    <Link
      to={to}
      data-phone-tile={id}
      data-off-rig={offRig ? '' : undefined}
      data-outlined={outlined ? '' : undefined}
      className={cn(
        'flex min-h-20 flex-col gap-1 rounded-lg border bg-card p-3 transition-colors active:bg-accent',
        offRig && 'text-muted-foreground',
        outlined && 'border-primary ring-1 ring-primary',
      )}
    >
      <span className="flex items-center gap-1 font-semibold">
        {label}
        {more && <ChevronRight className="size-4" />}
        {offRig && <OffRigDot className="ml-auto" />}
      </span>
      <span className="text-xs text-muted-foreground">{face ?? ' '}</span>
    </Link>
  )
}

/** The signed-in user, and whether the screen is being kept awake. Inside `PhoneShell`. */
export function PhoneHomeFoot() {
  const { data: auth } = useAuthStatusQuery()
  const keepAwake = useKeepAwakeState()
  return (
    <div className="mt-auto flex items-center gap-2 pt-2 text-xs text-muted-foreground" data-phone-home-foot="">
      <span className="min-w-0 truncate">{auth?.user?.displayName}</span>
      <span className="ml-auto shrink-0" data-keep-awake={keepAwake}>
        {keepAwakeLine(keepAwake)}
      </span>
    </div>
  )
}
