# Show schedule: a run belongs to a show, or it is a test

> **Document status: PLANNED, 2026-12-24.** Written from the design page Chris and Claude went through
> that day, agreed at its last question. Four sessions, each one PR, each stacked on the one before while
> that one is unmerged, each run by `/next-session` (§5). The page and the record are in
> [`show-schedule-design/INDEX.md`](show-schedule-design/INDEX.md).
>
> This document is the engineering half. Where it and the page disagree, this plan wins.

## 1. Context

The desk keeps a record of each evening the show runs, a *run*, and cannot tell a performance from a test.
Its label, *Matinee* or *Evening*, is often wrong too. These are `AP-SHOW-SCHEDULE` and `AP-RUN-SLOT` in
[`after-panto-plan.md`](after-panto-plan.md), whose session 4 designed this plan.

What the code does, read at `02290aa`. `K/` is `src/main/kotlin/uk/me/cormack/lighting7`, `F/` is
`frontend/src`.

- **A Start resumes the run stopped earlier that show day**, whatever it was for (`onStart`,
  `K/show/ShowRunRecorder.kt`). Otherwise it opens one of the last run's type, so a test after a performance
  is recorded as a performance.
- **Three doors start the show:** `performShowActivate` (the Start buttons and a surface's GO),
  `performShowGoTo` onto a stopped show (a screen, a surface, or Claude's `go_cue_stack`), both in
  `K/routes/projectShow.kt`. None says what the Start is for.
- **A project has one curtain time**, which every run books on its show day. Two of the pantomime's
  matinees booked the evening's 17:30.
- **The browser works out the slot** from when the run was started, before or from 17:00 (`runSlot`,
  `F/lib/showRuns.ts`). The show is started well before curtain up, so five of the pantomime's seven evenings
  read *Matinee*. When Act 1 began gets all ten performances right.
- **A Stop clears the standby of the stack it stops and no other** (`K/fx/CueStackManager.kt`,
  `K/fx/CueRunStateTracker.kt`). A standby armed on Act 2 during a test is where the real show's Act 2 opens.
- **Runs sync but are a log** (`RecordFolders.LOGS`, `K/sync/RecordFolders.kt`): undo, a snapshot restore and a
  clone leave them alone.

## 2. Decisions

Agreed with Chris, 2026-12-24.

| # | Decision |
|---|---|
| D1 | **Shows are scheduled.** Each has a date, a curtain time, a type, and *Matinee* or *Evening*, filled in from the curtain (before or from 17:00) and changeable. Any operator adds, changes or removes one. The schedule sits above the runs, on the page that lists them. |
| D2 | **Start asks what it is for**, with the answer already picked, so it is Start then Enter: *Continue previous run* when there is one, the show due, or *Test*. A surface's GO never asks and takes what the dialog would have picked. |
| D3 | **The show due** is the one on today's show day that has not come down and whose curtain is nearest. The day turns at 04:00, as now. A Start within 30 minutes of a Stop goes by D6 first. |
| D4 | **A Start with no show due is a test** once the project has had a schedule, unless D6 picks *Continue*. A type chosen in the panel records it. A project that never had one starts a new run, recorded as today, and Start asks only when there is a run to continue. |
| D5 | **A test is timed and kept nowhere**, as *Not recorded* is now. Choosing a show or a type part way records it from its Start. |
| D6 | **Start offers to carry on a stopped run.** *Continue previous run* is offered whenever today has a run stopped before it came down. Once an act had begun, it is picked first for 30 minutes after that run's Stop, whatever show is due. After that, or if no act had begun, the show due is picked, as a new run, even when it is the stopped run's own show. Starting anew leaves the stopped run in the list. A test is never offered. |
| D7 | **A run copies its show's curtain, type and slot at Start**, so a later edit of the schedule never rewrites a run. |
| D8 | **A run's slot** is the one set by hand on its report, else its show's, else worked out from when Act 1 began, before or from 17:00. Runs already recorded need no change. |
| D9 | **There is one Stop, and no Reset.** It asks *Keep this run*, picked first, or *Discard this run*, and acts on the stage the same way whichever is chosen. Any operator may discard. A run that came down is always kept, and an admin can still delete it from its report. Stopping a test or a run that came down asks nothing more than today. |
| D10 | **Every Stop of the show disarms every standby, on every stack.** Busk stacks, FX amounts, tempos and playback levels stay as now. |
| D11 | **The *New run* button goes** from the show time panel, since Start asks. The type list stays, with *Not recorded*. |
| D12 | **The schedule syncs**, in one format change with the slot. A snapshot restore, an undo and a clone leave it alone, as they do runs. |
| D13 | **Claude can list, add, change and remove scheduled shows.** |

These replace parts of the [show-time plan](completed/show-time-plan.md): its D9 (a Start resumes the day's stopped run),
the *New run* of its D16, and, for a project with a schedule, its D17's *Not recorded* carrying to the
next Start. Discarding at Stop is an exception to its D16's admin-only delete.

This plan's own, settled in writing it and not asked:

- **P1. The desk decides what is picked first**, once, for the dialog and for every Start that does not ask.
  The dialog reads its choices from the desk when it opens.
- **P2. The dialog never keeps the show from starting.** If the choices do not load, Start still starts, as a
  surface's GO does. A choice that has gone since the dialog opened (a show removed on another screen) is
  refused, and the dialog reads its choices again.
- **P3. Only the Start buttons ask.** Going to a cue or a stack on a stopped show starts it, from a screen, a surface
  or Claude, as a surface's GO does. The panel can say afterwards which show it was (D5).
- **P4. The dialog lists every show of today's that has not come down**, the show due first, so a wrong guess is
  one press to correct. The panel lists the same shows above the types.
- **P5. "Has had a schedule"** means that a scheduled show exists, or a run that was for one. Past shows stay
  stored, so the answer lasts. Adding one show by mistake and removing it changes nothing.
- **P6. A run with no show** has the project's curtain time only in a project that never had a schedule. In any
  other it books none, so the clock never counts down to the wrong show. The project's curtain time also fills in
  the form that adds a show.
- **P7. Before Act 1 has begun, a run with no slot** reads by its booked curtain, else by when it was started. A
  time between midnight and 04:00 is *Evening*. The desk works the slot out and sends it, so the list, the report,
  the CSV and Claude agree.
- **P8. A discard deletes the whole run**, the part before a *Continue* included. A Stop from a surface keeps the
  run.
- **P9. The recorder makes every change to a run under way**, in its own loop, and nothing waits on it on the
  GO path. A discarded run cannot be written back.

## 3. What is stored

| Where | What | Sync |
|---|---|---|
| New table `scheduled_shows` | `uuid`, project, the curtain as an instant, type, slot | New portable folder, in `RecordFolders.LOGS` |
| `show_runs` | A slot, null until its show or the operator sets one; the uuid of its scheduled show, with no foreign key | Two fields on the run |

The date a show is listed under is its curtain's show day. A show removed from the schedule leaves its runs as
they are. Both parts go in one sync version, the next free number (69 at the time of writing, which cue
transitions also plans to take), with `minReader` moving too: an older desk would drop the folder and push the
drop. Both database changes are additive, so neither needs a migration step.

## 4. Meeting other plans

- **[Cue transitions](completed/cue-transitions-plan.md) session 1** also moves the sync version. Whichever lands second takes
  the number after.
- **[GO latency](completed/go-latency-plan.md)** makes a GO quicker. Session 3 here adds no work to a GO: a Start's choice goes to the
  recorder as today's Start does.

## 5. Implementation: four sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the previous
session's branch while that PR is open (on `main` once merged), records the previous session's PR and head
SHA in the table below, and hands the session to `/verified-ship`. A session ends with its checks green
(§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written, and its row marked *in review* with
its branch. A session's PR is titled *Show schedule: session N — title*. Never merge a later session's PR
before an earlier one.

The slot comes first, because it mends the wrong label by itself and carries the one format change. Until session
3, a Start takes no notice of the schedule.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | Matinee or Evening, and the schedule's record | planned | | | |
| 2 | The schedule on screen and for Claude | planned | | | |
| 3 | Start asks which show | planned | | | |
| 4 | One Stop, keep or discard | planned | | | |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — Matinee or Evening, and the schedule's record

- **Reproduce first:** a run started at 16:29 whose Act 1 began at 19:01 reads *Matinee*.
- **The record (§3):** the table, the run's two fields, and all of their sync: exporter, importer, disposition,
  the log folder, the clone, a snapshot restore, undo and history. An unknown type reads as *Other* and an unknown
  slot as none, each with a warning, as a run's type does now.
- **The slot (D8, P7):** worked out on the desk and sent with each run. The operator sets it on the run's report,
  beside the type. The browser's own rule goes. Claude reads it with a run and sets it with `set_show_run`.
- **Nothing schedules a show yet.** The table is written only by a pull or an import.
- **Tests:** the pantomime's ten performances by their recorded times, all right; each step of D8 and P7, midnight
  to 04:00 included; a slot set by hand on an open run surviving the recorder's next write; the round trip, with
  every field non-default in `RichProjectFixture`; an archive from before the change; a clone with no schedule, and
  a snapshot restore and an undo that leave it; a write that makes no history entry.
- **Docs:** `docs/show-time-engineering.md`, `docs/sync-engineering.md` (the version's section),
  `docs/api-reference.md` §"Show Time Endpoints", `docs/mcp-engineering.md` §"Show time",
  `frontend/docs/ui-show.md` §"Runs"; glossary rows for *Scheduled show*, *Slot*, *Matinee* and *Evening*; the
  Completed row for `AP-RUN-SLOT` in [`followups.md`](followups.md).
- **Checks:** a `formatVersion` bump, so the full suites run locally: `./gradlew test` and `npm run check`.

### Session 2 — The schedule on screen and for Claude

- **REST and a changed frame** for listing, adding, changing and removing a scheduled show. Both roles may write.
  A venue has no schedule, as it has no runs.
- **The page (D1):** *Coming up* above the runs, soonest first, with *Add a show*, and change and remove on each. A
  show whose day has passed leaves the list and stays stored (P5). It works on a phone.
- **Adding several:** the form keeps its type and curtain for the next date, since a run of shows is entered at one
  sitting.
- **Claude (D13):** tools to list, add, change and remove, for the current show, each naming what it did.
- **Tests:** each write and its refusals, by both roles; the slot filled in from the curtain, and kept once
  changed by hand; a curtain after midnight on the evening before's show day; an edit of a show leaving a run made
  for it alone (D7); the tools; Vitest for the list and the form.
- **Docs:** `docs/api-reference.md`, `docs/websocket-engineering.md`, `docs/show-time-engineering.md`,
  `docs/mcp-engineering.md`, `frontend/docs/ui-show.md` §"Runs".
- **Checks:** `routes.*`, `ai.*`, `models.*` and `plugins.*`; `npm run check:quick`.

### Session 3 — Start asks which show

- **Reproduce first:** a Start with nothing scheduled that follows a performance records another one, and the
  next Start resumes it.
- **The choice, on the desk (D2 to D7, P1, P6):** what a Start may be for, and which is picked first, worked
  out in one place. A Start may carry a choice; one with none takes the first. A Start on a show already running
  still changes nothing.
- **The recorder:** it opens a run for a show, continues the stopped run, or times a test. A stopped run
  is resumed only when *Continue* is chosen, or picked first for a Start that does not ask: within 30 minutes of its
  Stop, once an act had begun (D6, §6). In a project with a schedule, *Not recorded* no longer carries to the next Start. In a
  project that never had one it still does, and a new run still takes the last run's type.
- **The dialog (D2, P2, P4)** on every Start button: the desk's show header, the prompt book and the phone runner.
  Enter starts what is picked. With no schedule and no run to continue, Start starts at once.
- **The panel (D5, D11, P4):** today's shows join the type list, and choosing one gives the run that show's curtain,
  type and slot. *New run* goes, with its route.
- **The clock** names the show the run is for, so the panel can show it.
- **Tests:** each row of §6; a matinee stopped in Act 2 with the evening's curtain now nearer, then a GO within 30
  minutes, which carries on the matinee; the last cue of the matinee, Stop, then a Start and, separately, a surface's
  GO minutes later, each opening the evening's own run at its pre-show; the evening's show tested into Act 1 from a surface in the afternoon and
  stopped, then the real Start hours later, which opens a new run for that show; the nearest curtain between two
  shows, and after the first came down or was stopped; a stop in the pre-show, in Act 1 and in the interval,
  then a Start; the same from a surface's GO, a go-to and `go_cue_stack`; a test turned into a show part way; a
  show removed while the dialog is open; the choices failing to load; a project with no schedule; a same-project
  reload, and a desk restart during a test; 04:00.
- **Docs:** `docs/show-time-engineering.md` §"The recorder", `docs/show-engineering.md`, `docs/api-reference.md`,
  `docs/websocket-engineering.md` §"Show time", `docs/mcp-engineering.md`, `frontend/docs/ui-show.md` §"Show
  time"; a glossary row for *Test*; `FU-MANUAL-SHOW-TIME` in [`manual-validation.md`](manual-validation.md), whose
  steps use *Not recorded* and a typed run.
- **Checks:** `show.*`, `routes.*`, `midi.*`, `ai.*` and `plugins.*`; `npm run check:quick`.

### Session 4 — One Stop, keep or discard

- **Reproduce first:** a standby armed on Act 2 is still armed after a Stop, and the next show's Act 2 opens on it.
- **Standbys (D10):** every Stop of the show, from a screen or a surface, disarms them all, and each screen hears
  it. Stopping one stack by itself clears only its own, as now.
- **The dialog (D9, P8, P9):** the confirm that Stop already has gains *Keep this run* and *Discard this run* while
  a recorded run is under way, on every Stop button. It names the run it would discard, so a dialog left open
  cannot delete a later one. A run that came down meanwhile is kept, and the show still stops.
- **Unchanged:** what a Stop does to the stage, busk stacks, FX amounts, tempos and playback levels.
- **Tests:** a Stop with standbys on the live stack, another act and a busk stack; the next Start opening Act 1 and
  then Act 2 at their first cues; keep and discard, by both roles; a discard of a continued run; a discard while a
  GO is still being recorded; a discarded run not offered by the next Start; a test and a run that came down asking
  nothing; the same stage output for keep and discard; a surface's Stop.
- **Docs:** `docs/cue-stacks-engineering.md` §"Standby", `docs/show-time-engineering.md`, `docs/show-engineering.md`,
  `docs/api-reference.md`, `frontend/docs/ui-show.md`; the Completed row for `AP-SHOW-SCHEDULE` in
  [`followups.md`](followups.md); a `manual-validation.md` row for a two-show day.
- **Checks:** `show.*`, `fx.*`, `routes.*` and `midi.*`; `npm run check:quick`. It is the plan's last session: after
  its PR, `/next-session` §8 closes the plan.

## 6. What each Start does

The first row that fits applies.

| Today | Picked first |
|---|---|
| A run stopped in the last 30 minutes, once an act had begun and before it came down | Continue previous run, whatever show is due |
| Otherwise, a show due | That show, as a new run, even if it is the stopped run's own |
| Otherwise, the project has had a schedule (P5) | Test |
| Otherwise | A new run, recorded as today |

Continue is offered whenever today has a stopped run (D6), whether or not it is picked. The 30 minutes run from that
run's Stop.

**The matinee stopped in its post-show cue, the evening started soon after.** A run comes down at the GO on the last
cue of the last stack that holds an act, and is then finished. A Stop after it leaves nothing to continue, so the next
Start is the evening show, as a new run, however soon.

**The limit:** a Stop before that cue has fired, such as on the first of several post-show cues, reads as a stop in the
act, so Continue is picked first for 30 minutes. On a screen the operator picks the show due in the dialog; a surface's
GO carries on the matinee's run.

**What changes for an existing show:** the slot of a recorded run reads by when Act 1 began, or by its booked
curtain if it never did, and can be set on the report (session 1). The Runs page gains *Coming up*, and Claude can
change the schedule (session 2). A Start after a stop in the pre-show, or more than 30 minutes after any Stop, opens
a new run, where it resumed the old one; the Start buttons ask when there is a run to continue, and *New run* goes
(session 3). A Stop asks whether to keep or discard a recorded run that has not come down, and also disarms the other
stacks' standbys (session 4). Nothing else changes until a show is scheduled.

## 7. Explicitly out of scope

- **Restoring the desk to how it was at Start**: a separate Reset was declined. So were busk stacks and FX amounts
  at Stop.
- **A cue's tempo changing a speed master's stored tempo**, which was found here and not asked about beyond Stop.
- Repeating shows, a calendar's import or export, and a schedule across projects.
- A scheduled show starting by itself.

## 8. Verification

- **Session 1:** the pantomime's runs list three matinees and seven evenings.
- **Session 2:** Chris asks Claude to add a week's shows, and they are in *Coming up*.
- **Session 3:** on a two-show day, Start then Enter records each show with its own curtain, and a test between them
  leaves nothing in the list.
- **Session 4:** after a test with a standby armed on Act 2, Stop and discard: the next show runs from its first cue,
  Act 2 opens at its own, and no run is left from the test.
