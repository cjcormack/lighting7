# Show time

A show's timing, from Start through its acts and interval to Down, and the record of each evening it
ran: the **runs**. The plan is [`plans/completed/show-time-plan.md`](plans/completed/show-time-plan.md); its D-numbers are
cited below. Session 1 landed the record, its sync and its REST; session 2 the timing map, the recorder
that writes runs and the live clock.

## The record

`models/showRuns.kt`.

- **`show_runs`** — one evening: `kind` (`ShowRunKind`: `TECH`, `DRESS`, `PREVIEW`, `PERFORMANCE`,
  `OTHER`, D11), `started_at`, `ended_at` and `ended_by` (`ShowRunEnd`: `DOWN`, or `STOPPED` by a Stop
  before Down; both null while open), the booked `curtain_at` and `interval_length` (D10), and the
  `show_report` text (at most 20 000 characters).
- **`show_run_marks`** — what the run timed: a `PHASE` (`ShowPhase`: `PRE_SHOW`, `ACT`, `INTERVAL`,
  `DOWN`), a `SCENE` inside an act, or a `STOP` (a gap), each with `started_at` and `ended_at`. A mark
  keeps its bookmark's uuid (`bookmark_uuid`, no foreign key) and snapshots of its `label`, `title` and
  first `cue_number`, so renaming or moving the bookmark leaves an old report as it was (D13). Marks
  are listed in the order they opened, ties by kind and then uuid (`DaoShowRun.orderedMarks`), so two
  desks list one run alike.
- **`projects.curtain_time`** (a local 24-hour `HH:mm`) and **`projects.interval_length`** (more than
  0, at most 4 hours) — the **show settings** (D10). A run copies them at Start, so a later edit never
  rewrites a past run.

Foreign keys are off, so deleting a run deletes its marks by hand (`deleteWithMarks`), and a project's
delete deletes its runs (`deleteShowRuns`).

## Runs sync (D12)

`showRuns/{uuid}.json`, marks embedded, from format **v66** with `minReader` 66
(`docs/sync-engineering.md` §"Version 66 — Show runs"). Each enumeration is a string in the archive: an
unknown run type reads as `OTHER`, an unknown end as `STOPPED`, and a mark of an unknown kind or phase is
dropped, each with a warning. `ProjectJson` carries `curtainTime` and `intervalLengthMs`; an invalid one
is dropped with a warning. A diverged sync merges each three-way beside *In production*
(`mergeProjectPin`): where only this desk changed it since the merge base, this desk's value stands.

## Runs are a log, not content (D13)

One set says which portable folders are logs: `RecordFolders.LOGS` (`showRuns`). Every reader takes it
from there.

- **The show history.** `JournalInterceptor.foldersOf` maps a write to `show_runs` or
  `show_run_marks` to no folder, and `HistoryService` caches `JOURNALED_FOLDERS` (the exporter's folders
  less the logs), so a run write makes no entry and, since it is not an untracked add or delete in a
  journaled folder, never clears the history. `RESTORABLE_FOLDERS` leaves `showRuns` out, so an undo
  cannot name a run.
- **The show settings** are written by `PUT …/show-settings` under `WriteOrigin.untracked()`. No tracked
  write changes those two fields, so the untracked change is patched into the entries' images, never a
  clear, and an undo of the project's row leaves them alone.
- **Snapshot restore** imports with `ProjectImporter.replaceInTransaction(keepLogs = true)`, which
  neither deletes the project's runs nor reads the snapshot's `showRuns/`, in its review and its
  restore alike. Its step-4 check ignores `showRuns/` on both sides, so a run written mid-restore does
  not refuse it. `adjustProjectJson` keeps the show settings as they are now, as it keeps *In
  production*: the review does not list them, so a restore that moved them would contradict it.
- **A pull** brings runs in, since they sync: it writes and deletes only those that differ (`RecordRestorer.putIn`),
  or replaces them all from the tree when it has to import the whole show.
- **A clone** deletes `showRuns/` from its staging export before the uuid remap, so a clone is a new
  show with no runs; it keeps the show settings.

## The timing map (D3–D8)

`show/ShowTiming.kt`, one rule computed once (P2). `compute` is pure over the running order's stacks
and their cue entries, each entry's place and the book's bookmarks; `read(project)` gathers them.

- **A place** is an anchor's earliest rect (`placed`). A follower's anchor is inactive, so a follower
  has no place, nor does an unanchored entry.
- **With act bookmarks**, an entry with a place is in the act, and the scene inside it, whose sections
  (`BookmarkSections.under`) hold it. An entry before its stack's first act entry is a **house** cue;
  after it, one with no place, or a place in no act, takes the class of the entry before it. So is one
  placed in an act an earlier stack already holds, before the stack's first entry in an act no earlier
  stack holds: the interval cue at the top of Act 2's stack, anchored just above the Act 2 bookmark, is
  inside Act 1 by its place but opens the interval. A stack whose entries all sit in an earlier stack's
  act (an act split over two stacks) has no such entry, and its entries stay in that act. A stack that
  opens mid-act and goes on into the next keeps its opening run in the earlier act only when a marker
  above its first cue names the act or scene holding the first of them (title, or label and title,
  ignoring case and spacing, as the rail matches): *Add as stack marker* on that scene's bookmark puts
  one there. A marker keeps no link to its bookmark, so the name is the link. A marker for the new act
  (*Act Two* above the interval cue) names neither, and the interval cue stays a house cue.
- **With none** (D8), each stack is an act named after it (no bookmark uuid), every entry an act
  entry; scenes still nest by place.
- **Down** (D6) is the last cue entry of the last stack that holds an act entry. `actStarts` is each
  act's first entry in show order, which *Start act now* and a countdown's target read. Down wins:
  its entry is never an act's start, so a one-cue final stack with no act bookmarks is Down, not an
  act, and draws no act boundary.

`get_prompt_book`'s cues inside a bookmark are `placed` and `inside`, so the MCP tool and the clock
cannot disagree about where a cue sits. The book lists an interval cue at the top of a stack under the
act its place is in; the clock times it as a house cue.

## The recorder (D5–D9, D17)

`show/ShowRunRecorder.kt`, one per show. `performShowActivate` (and `performShowGoTo` onto a stopped
show, which starts it) tells it of a Start before the first GO, `performShowStop` of a Stop, and
`CueStackManager.onGoLanded` of every GO once it has landed; it keeps those with events on a
running-order stack, never GO BACK, a reload's re-GO, a busk stack's GO or a transition played from the cue editor.

**Never on the GO path (P1).** Each door only puts an event, stamped from the recorder's `Clock`, on a
channel that one coroutine drains; a GO never waits on that coroutine, and anything it throws is
logged. Its writes share the pool's one connection, so they are kept small: once a run's row is
written, a GO writes only its new marks, the ends of the marks it closed and the run's end, and the
map is rebuilt only after a list or book change, never per GO. A GO's own database work can still
queue behind one such write. `onGoLanded` itself is called inside a `try`, so a listener that throws leaves the GO's
result as it was (`CueStackManagerTest`).

| Event | Does |
|---|---|
| Start, the last run stopped on this show day | resumes it: a `STOP` mark for the gap, its end cleared |
| Start, otherwise (or after *New run*) | opens a run: the last run's type (`TECH` for a show's first), the curtain time on today's show day, the show's interval |
| GO on a house cue | opens `PRE_SHOW` if no act has run, else closes the act and opens `INTERVAL`; nothing while either is open |
| GO on an act entry | another act closes the open phase and opens it; another scene (or none) closes the open scene and opens its own |
| GO on Down's entry | closes everything, a `DOWN` mark, the run ends `DOWN`; later GOs move nothing until Stop |
| Stop before Down | closes everything, the run ends `STOPPED` |
| Playhead cleared without a Stop | as Stop: its stack deleted or taken out of the running order, by hand, an undo or a sync pull, clears it (a pull that leaves the stack there keeps it), and `Show.announcePlayhead` (at once, ahead of the queued `showChanged`) or `cueStackListChanged` has the recorder check the project's playhead; a Start heard while it still thinks the show runs stops it first |
| *Start act now* | the next act's first entry, as a GO, firing nothing; refused (409 `SHOW_TIME_NO_ACT`) when no act is left, never landing on Down's entry |

The show day turns at 04:00 in the clock's zone, and a curtain time before 04:00 is booked on the next
date. A Stop closes the open phase, so an act resumed after a stop is two `ACT` marks around the `STOP`.

**The open run is in memory**, written through only while it is recorded (D17): choosing a type part
way writes it from its Start with every mark so far; choosing *Not recorded* on an open run deletes
what was written, on one that came down keeps it (deleting a finished run is an admin's), and either
way carries to the next Start on that show day, and the first Start of the next show day is recorded
with the last recorded run's type. Only a run ended by **Down** is finished: on it `PUT recording`
only sets the next Start's choice and never touches the run, its type being `PATCH`'s; on one with
no row, which has nothing to `PATCH`, its `kind` is the next opened run's type (`nextKind`, carried
over a reload), shown meanwhile as the held run's. A run ended by
a Stop is still the open run's case, since the next Start resumes it: a type chosen on a stopped run
not recorded writes it and its marks, and *Not recorded* on a stopped recorded run deletes its rows
and keeps it in memory. A Start resumes the show day's stopped run as the Start would record it,
recorded or not, so a stopped run discarded by *Not recorded* resumes not recorded and one recorded
while stopped resumes recorded. The frame's `cameDown` tells the panel which case it is in. A new row is written whole; after that the recorder writes only its end and its marks, so
the panel's type, curtain and report are the panel's. `PATCH` tells the recorder, which re-reads the
open run's type and curtain; `DELETE` on the live project goes through the recorder's loop, so no
write of its can bring the run back, and a row deleted under it anyway stops it recording that run. A
same-project reload waits for the follow-on queue, then drains the recorder (every queued event handled, every reply answered),
then carries its memory (`ShowCarry.showRun`), checked against the playhead when the next show's
recorder starts; a recorder that stops still handles what was queued on it. A desk restart forgets
a run not recorded, takes up a recorded run left open while the show's playhead is still set, and
otherwise closes it as stopped at the last moment it recorded. With the playhead set and no open run
(the run going was not recorded, or a project switch left the show running), the recorder still runs:
it holds the show day's run that came down, else opens a fresh run not recorded so the GOs are
timed, a type recording it from then. Opening it not recorded makes the day not recorded, as any run
opened not recorded does, so a Stop and Start resume it rather than the day's stopped recorded run. A
Start is sent only as the playhead is set, so one the recorder handles before anything else touches
that run is the Start that set the playhead its load read (a QLab or surface GO while the show loads):
the recorder drops the run its load chose and starts as any Start does. A stored act that is its stack (D8)
keeps no bookmark uuid, so read back it is the running-order stack of its title, else the one holding
its mark's cue number, else unmatched; the recorder's own memory and a same-desk resume keep each
mark's act exactly. The map is rebuilt on the fixtures'
`cueListChanged`, `cueStackListChanged` and `promptBookChanged`.

## The clock (D15)

`ShowRunRecorder.state` is the source of `showTime.state` (`plugins/ShowTimeSocket.kt`): whether the
show runs, the held run's uuid while it has a stored row, whether it is recorded and whether the next
Start records, the phase (none while the show runs between phases), when it began, the act's and scene's titles, the countdown's target (running between phases, the act *Start act now* opens), the run's booked curtain and
interval, and at Down the running time (the first act's start to Down, less the stops after it). The
frame turns those into `elapsedMs` and `remainingMs` at send, which a client anchors on receipt.

## REST

`routes/projectShowRuns.kt`; every endpoint and what it refuses is in `docs/api-reference.md`
§"Show Time Endpoints". Runs are listed newest first and read, changed (type, show report, booked
curtain) and deleted by uuid, the delete admin only (D16). Every run write sends
`showRuns.changed {projectId}` through `FixturesChangeListener.showRunsChanged`, as does every write of
the recorder's; a settings write sends `projectDetailsChanged`. `routes/projectShowTime.kt` is the
clock's: `GET show-time` with the map's act boundaries and Down, and *Start act now*, *New run* and
the recording switch, each answering the clock once its change has landed. There is no inbound frame.

## MCP

`get_current_state`'s `show_time` is the clock frame worked out at the call; `get_show_runs` reads the
current show's runs, one with its marks and each closed mark's length; `set_show_run` changes a run's
type and show report through the PATCH route's own write (`changeShowRun`). Without a `runId` it
takes the held run only before Down and on today's show day, so a desk left up overnight never retags
last night's run. A run not recorded is refused there, not recorded on Claude's say. `docs/mcp-engineering.md` §"Show time" has the shapes.
