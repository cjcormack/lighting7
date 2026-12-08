# Show time: the clock on the show views, and a report for every run

> **Document status: DONE, 2026-12-08 — sessions 1–5 merged.** Planned 2026-12-07, written from the design canvas Chris and Claude went
> through that day, with his answers to its questions. Five sessions, each one PR, each stacked on
> the one before while that one is unmerged, each run by `/next-session` (§5). The record is
> [`show-time-design/INDEX.md`](show-time-design/INDEX.md).
>
> This document is the engineering half. Where it and the page disagree, this plan wins on
> behaviour and the page on layout and copy.

## 1. Context

Chris asked for the current time and show time on the show views. The design grew in three steps:
show time follows the evening rather than one stopwatch (pre-show and interval count down, an act
counts up), the desk keeps every run with its type, and it times scenes as well as acts.

What the code says, read at `b4a4d09`. `F/` is `frontend/src`, `K/` is
`src/main/kotlin/uk/me/cormack/lighting7`.

- **Starting and stopping.** `performShowActivate` (`K/routes/projectShow.kt`) sets
  `DaoProject.activeStackId` to the running order's first stack and calls
  `CueStackManager.activateAtFirstCue`; `performShowStop` clears it and stops the playhead's stack.
  Both end in `fixtures.showChanged`. The running order is `DaoProject.orderedStacks()` (same file).
- **Every GO** is `CueStackManager.activateEntry(state, stackId, entryId, scope, fireEvents,
  setTempo, operator)` (`K/fx/CueStackManager.kt`). `fireEvents = false` is GO BACK and a reload;
  `operator = false` is a follow or a reload's re-GO. A stack's band comes from `inRunningOrder`.
- **Bookmarks.** `prompt_book_bookmarks` rows have a kind (`PromptBookBookmarkKind`: `ACT`, `SCENE`,
  `NUMBER`, `OTHER`), a title, a label and a place (`page`, `y`). `K/promptbook/BookmarkSections.kt`
  is the section rule (`ordered`, `ends`, `inside`, `under`): a section runs to the next bookmark of
  its kind or an `ACT`. "The cues inside" a bookmark exists only inside `get_prompt_book`
  (`K/ai/SetupTools.kt`, the `bookmarks` array): each entry's place is its anchor's earliest rect,
  and a follower's anchor is inactive.
- **History.** Every portable write is journalled. An **untracked add or delete of a record clears
  the project's history** (`docs/undo-engineering.md` §"Untracked writes"). Undo restores and
  `SnapshotRestore` replace what they cover.
- **Sync** writes `SUPPORTED_FORMAT_VERSION = 65` (`K/sync/ProjectImporter.kt`), `minReader` 65
  (§"Version 65" of `docs/sync-engineering.md`). `SyncDisposition.Portable(folder, embeddedField)`
  nests a child table's rows in its parent's file. The project row is `ProjectJson`
  (`K/sync/dto/SyncDtos.kt`).
- **Time columns.** `utcInstant()` and `nowUtc()` (`K/models/timeColumns.kt`); an interval is
  `duration("…")`, nanoseconds, never an `_ms` name; on the wire instants are ISO strings and
  durations `…Ms: Long` (`docs/database-engineering.md`).
- **A live value over WS** follows the live show the way `grandMaster.state` does
  (`K/plugins/GrandMasterSocket.kt`). `moveInDark.state` anchors a time left to the browser's clock
  on receipt (`endsAtMs`, `F/api/moveInDarkApi.ts`), which is how a phone with a wrong clock still
  counts right.
- **The header.** `ShowHeader` (`F/components/ShowHeader.tsx`) is the 40px row the four live views
  share, drawn while immersive too and on the phone runner (`PhoneHomeButton`). Its right group:
  immersive-only chips, the save pill, the view's `actions`, the immersive toggle, the switcher,
  Start/Stop and the running dot. Chips are 28px. Start/Stop shows its word from 420px of header.
- **The words.** The glossary has *Hold* (a Pulse's) and *Note* (a fixture fault), so a gap in a run
  is not a hold and its text is not notes (D14). *Run* in code would meet `CueRunState` and an FX's
  runs, so the record is `ShowRun`.

## 2. Decisions

| # | Decision |
|---|---|
| D1 | **One chip in `ShowHeader`**, after the view's `actions` and before the immersive toggle, so every chip that comes and goes is to its left. Left half: current time, the browser's clock. Right half: show time. 24-hour only. |
| D2 | **Show time is a phase**: `PRE_SHOW`, `ACT`, `INTERVAL`, `DOWN`, or none while stopped. Pre-show counts down to curtain up, an interval down its booked length, an act up from its first cue; Down holds the total. Past zero a countdown turns amber and counts on (`+2:14`). |
| D3 | **An act is an `ACT` bookmark.** A cue entry's place is its anchor's earliest rect; an entry with no active anchor takes the place of the entry before it in its stack. An entry is in the act whose section holds its place. |
| D4 | **House cues come before an act.** In each running-order stack, the entries before its first act entry are house cues. A GO on one is the pre-show while no act has run in this run, else the interval. |
| D5 | **The phase moves on a GO, and only forward.** Any `activateEntry` with `fireEvents` on a running-order stack (an operator's GO or a follow); never GO BACK, a reload or a busk stack. A GO in a different act, or on a house cue after an act, closes the open phase and opens the next. |
| D6 | **Down is the last entry** of the last running-order stack that holds an act entry, usually house lights to full. Its GO closes the run (`endedBy = DOWN`) and the chip holds the total; the show keeps running until Stop. |
| D7 | **A scene is a `SCENE` bookmark**, timed by the same rule nested in its act: a GO on an entry in another scene closes the open scene and opens it. An act's entries before its first scene belong to no scene. `NUMBER` and `OTHER` are not timed. |
| D8 | **No act bookmarks, no prompt book:** each running-order stack is one act named after the stack, every entry an act entry, no house phases; Down is the last stack's last entry. |
| D9 | **A run is Start to Down.** Start opens a run, or resumes the project's last run if it ended `STOPPED` on the same show day (the day turns at 04:00 desk time); the gap is a **stop** mark. *New run* in the panel starts afresh. A Stop before Down ends the run `STOPPED`. |
| D10 | **Two show settings, portable on the project:** `curtainTime` (a local `HH:mm`) and `intervalLength` (a duration). A run books its own `curtainAt` (that time on the run's show day, editable in the panel) and copies `intervalLength`, so later edits never rewrite a run. |
| D11 | **Run types**: `TECH`, `DRESS`, `PREVIEW`, `PERFORMANCE`, `OTHER`, on screen *Tech run*, *Dress rehearsal*, *Preview*, *Performance*, *Other*. A new run takes the last run's (D17 for *Not recorded*). Averages in the report are over `PREVIEW` and `PERFORMANCE` runs only. |
| D12 | **Runs sync.** `show_runs` and `show_run_marks` are `Portable` (`showRuns/`, marks embedded), format **v66**, `minReader` 66: a v65 desk would drop the folder and push the drop. |
| D13 | **Runs are a log, not show content.** The recorder's writes and the panel's edits stay out of the show history (no entry, no clear); `SnapshotRestore` and an undo restore leave runs as they stand; a clone carries none. A mark keeps its bookmark's uuid and a snapshot of its label and title, so renaming or moving a bookmark leaves old reports alone; averages match by uuid. |
| D14 | **Words**: *show time*, *run*, *run type*, *run report*, *not recorded*, *pre-show*, *interval*, *down*, *stop* (a gap), and *show report* (the run's text). Not *hold*, not *notes*. Glossary rows in session 1. |
| D15 | **The desk owns the clock.** `showTime.state` carries the phase, its labels, and `elapsedMs` / `remainingMs` at send; the client anchors them to its clock on receipt, as `moveInDark.state` does, and ticks locally. Writes are REST, so no inbound WS frame is added. |
| D16 | **Operators may** set a run's type, its show report and curtain, the show settings, *Start act now*, *New run* and *Not recorded*; **deleting a run** is `requireAdmin()`. |
| D17 | **A run can be not recorded**, for programming and testing the show. *Not recorded* is the last choice in the run type select, below a rule, and is not a type: the chip keeps counting, and nothing is written or synced. The recorder holds the open run in memory either way, so choosing a type part way through writes the run from its Start, and choosing *Not recorded* on a recorded run discards it after a confirm. *Not recorded* carries to the next Start on the same show day; the first Start of a new show day takes the last recorded run's type, so a performance is never left unrecorded by yesterday's programming. While not recorded, the chip shows a slashed record glyph. |

The plan adds three of its own:

- **P1 — Never on the GO path.** The recorder reads the GO after it lands, off the GO's thread (a
  channel the recorder's coroutine drains), and its failures are logged, never thrown. A GO never
  waits on a database write of the recorder's, and a recorder fault never refuses a GO. A
  `CueStackManager` test pins that a recorder that throws leaves the GO's result unchanged.
- **P2 — One rule, desk-side.** The timing map (D3–D8) is computed on the desk, once, by
  `K/show/ShowTiming.kt`, a pure function of stacks, entries, anchors and bookmarks. The frontend
  reads what it needs (the act boundaries, the phase) and never re-derives it. `get_prompt_book`'s
  "cues inside" moves onto the same helper.
- **P3 — Nothing without a run.** With the show stopped, the chip shows current time and a reserved,
  dashed show half; nothing is written. A project with no runs exports byte for byte as at v65 but
  for `formatVersion.json`, as long as `curtainTime` and `intervalLength` are unset.

## 3. The model

### The timing map (D3–D8)

`ShowTiming.map(project)` answers, per running-order stack in order: each cue entry's class (`HOUSE`
or `ACT`, with the act's bookmark and, inside it, the scene's), and which entry is Down. It is
rebuilt when stacks, entries, anchors or bookmarks change (`cueStackListChanged`,
`promptBookChanged`) and read by the recorder on each GO.

| Entry | Class |
|---|---|
| Before its stack's first act entry | `HOUSE` |
| Its place inside an `ACT` section | `ACT(act)`, and `SCENE(scene)` if a `SCENE` section holds it |
| No active anchor | the class of the entry before it in its stack |
| No act bookmarks at all (D8) | `ACT(stack)` |

### The recorder

`K/show/ShowRunRecorder.kt`, one per show, fed by `performShowActivate`, `performShowStop` and each
landed GO (P1).

| Event | Open phase | Writes |
|---|---|---|
| Start, no resumable run | — | a run (`kind` or *Not recorded* by D17, `curtainAt`, `intervalLength`), then the GO below |
| Start, resumable run (D9) | — | a `STOP` mark for the gap; the run reopens |
| GO, `HOUSE` | none, or `PRE_SHOW` / `INTERVAL` | opens `PRE_SHOW` if no act has run, else closes the act and opens `INTERVAL` |
| GO, `ACT(a)` | another phase | closes it, opens `ACT(a)` |
| GO, `SCENE(s)` | another scene | closes it, opens `SCENE(s)` |
| GO, Down's entry | any | closes all; `DOWN` mark; `endedAt`, `endedBy = DOWN` |
| Stop before Down | any | closes all; `endedAt`, `endedBy = STOPPED` |
| *Start act now* (REST) | any | as a GO on the next act's first entry, without firing it |
| *Not recorded* chosen (REST) | any | deletes the run and its marks; the run stays open in memory |
| A type chosen on a not-recorded run | any | writes the run and every mark so far |

The open run lives in memory (`ShowRunRecorder`'s open run), and each row above writes through to the
tables only while the run is recorded (D17). A not-recorded run resumes after a Stop the same way
while the desk stays up; a restart forgets it.

### Storage (D10–D13)

| Table | Columns |
|---|---|
| `show_runs` | `uuid`, `project_id`, `kind`, `started_at` `utcInstant`, `ended_at` nullable, `ended_by` nullable (`DOWN`, `STOPPED`), `curtain_at` nullable, `interval_length` `duration` nullable, `show_report` text nullable |
| `show_run_marks` | `uuid`, `run_id` (cascade), `kind` (`PHASE`, `SCENE`, `STOP`), `phase` nullable, `bookmark_uuid` nullable, `label` and `title` (snapshots), `cue_number` (the first cue's, snapshot), `started_at`, `ended_at` nullable |
| `projects` | `curtain_time` varchar(5) nullable, `interval_length` `duration` nullable |

Archive: `showRuns/<uuid>.json` with its `marks` array; `ProjectJson` gains `curtainTime` and
`intervalLengthMs`. Both tables are additive (`createMissingTablesAndColumns`).

### The wire

| | Shape |
|---|---|
| `showTime.state` (out) | `projectId`, `runId` (null while not recorded), `recorded`, `kind`, `phase`, `actLabel`, `sceneLabel`, `targetLabel` (*Act 2*), `elapsedMs`, `remainingMs` (countdowns), `totalMs` (Down), `curtainAt`, `intervalLengthMs` |
| `GET /projects/{id}/show-time` | the same, plus the timing map's act boundaries per stack (`firstActEntryId` per act) |
| `GET /projects/{id}/show-runs`, `GET …/show-runs/{uuid}` | runs with their marks |
| `PATCH …/show-runs/{uuid}` | `kind`, `showReport`, `curtainAt` |
| `DELETE …/show-runs/{uuid}` | admin |
| `POST …/show-time/start-act`, `POST …/show-time/new-run` | D9, the recorder's table |
| `PUT …/show-time/recording` | `recorded`, and `kind` when turning recording on (D17) |
| `PUT /projects/{id}/show-settings` | `curtainTime`, `intervalLengthMs` |

## 4. UX

On the page: the spec artboard, the four views and the two run reports.

- **The chip** (D1, D2) by the header's own width, by container query, not the viewport:

  | Header width | Chip |
  |---|---|
  | 1000px and up | *TIME 20:14:22 · ACT 1 0:42:10*; a countdown names its target (*INTERVAL Act 2 in 8:31*) |
  | 800–1000px | clock and stopwatch (counting up) or hourglass (counting down) glyphs, the phase name kept, a countdown as `−8:31` |
  | 480–800px | current time without seconds, the glyph and the value |
  | under 480px | stacked, 11px: current time over `A1 0:42:10` / `Int +2:14`; stopped, current time only |

  Green counting up, blue counting down, amber over time, grey at Down. Tabular digits; the show
  half keeps its width while stopped, so Stop lands where Start was. On the unlocked amber wash the
  chip keeps its card fill. The aria label and tooltip say both readouts in words. A run that is
  not recorded adds a slashed record glyph after the show half, and *not recorded* to its label (D17).
- **The panel**, a press on the chip: *Tonight* with the run type select (its last choice *Not
  recorded*, below a rule; choosing it on a recorded run asks *Discard this run's times?*), the big figure, a bar of
  the evening, the log (phase, start, end, length, against curtain or booked length), *Curtain up ·
  this performance* and *Interval length · kept with the show*, *Copy show report*, *Start act now…*,
  *New run*, *All runs →*.
- **In the stack** (`StackDetail`), a divider before each act's first entry: the act's name and
  *act starts — show time counts up from the next GO*, folded into a stack marker of the same name
  where one is there, as the Prompt Book's rail folds headings.
- **Contents** (`BookmarkContents`): an `ACT` row carries the stopwatch glyph and its tooltip says it
  times show time.
- **Runs** (`/projects/:id/show/runs`, ⌘K *Show runs*): the list (filters All, Performances,
  Rehearsals, Tech; a run not recorded is never listed; each run's date, slot, type, total, and a bar of house, acts and stops), and the
  report: type select, title, four totals (running time, acting time, interval, curtain up), the
  evening's timeline with scene ticks and the booked curtain, the table of phases with scenes under
  their acts (cues, up, length, a bar with the average's tick, against the average), the show report,
  *Copy report*, *Export all runs (CSV)*. On a phone the list is a picker, the totals two by two, acts
  expand to their scenes.

## 5. Implementation — five sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the
previous session's branch while that PR is open (on `main` once merged), records the previous
session's PR and head SHA in the table below, and hands the session to `/verified-ship`. A session
ends with its checks green (§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written,
and its row marked *in review* with its branch. A session's PR is titled *Show time: session N —
title*. Never merge a later session's PR before an earlier one.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | Runs as records | merged | claude/epic-goldberg-7xdfgz | [#561](https://github.com/cjcormack/lighting7/pull/561) | bb7590b |
| 2 | The recorder and the live clock | merged | claude/show-time-hqlmo4 | [#562](https://github.com/cjcormack/lighting7/pull/562) | 8f86d66 |
| 3 | The header chip and its panel | merged | claude/pensive-edison-t5oehl | [#563](https://github.com/cjcormack/lighting7/pull/563) | b556bf9 |
| 4 | Runs and the run report | merged | claude/show-time-g4nuzt | [#564](https://github.com/cjcormack/lighting7/pull/564) | a974e9e |
| 5 | Show time over MCP | merged | claude/practical-sagan-d7le55 | [#565](https://github.com/cjcormack/lighting7/pull/565) | a3ed64e |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — Runs as records

The tables, their sync and their REST, with nothing writing runs yet but the routes and the tests.

- **Schema (§3, D10, D11):** `show_runs`, `show_run_marks`, the two `projects` columns, in
  `K/models/` with `ALL_TABLES`; the enums `ShowRunKind`, `ShowRunEnd`, `ShowRunMarkKind`,
  `ShowPhase`.
- **Sync, v66 (D12):** `ProjectExporter` and `ProjectImporter` carry runs and their marks and the two
  project fields; `SyncDispositions` gives `show_runs` `Portable("showRuns")` and `show_run_marks`
  `Portable("showRuns", embeddedField = "marks")`. `SUPPORTED_FORMAT_VERSION` and `minReader` to 66,
  `MIN_SUPPORTED_FORMAT_VERSION` stays 5; the comment block above the constants gains v66.
- **A log, not content (D13):** the history's record cache leaves both tables out, so no write to
  them makes an entry or clears the history; `SnapshotRestore` and the undo restore keep the
  project's runs as they stand; `ProjectCloner` drops runs (the clone is a new show). Read
  `docs/undo-engineering.md` and `docs/sync-engineering.md` §"Restoring a snapshot" first; where the
  restore's import cannot leave a folder alone, the session records how it keeps them instead.
- **REST (§3, D16):** list, get, `PATCH`, `DELETE` (admin) runs; `PUT show-settings`. Changes
  broadcast as `showRuns.changed` (out only). Route DTOs send instants as ISO strings and durations
  as `…Ms`.
- **Words (D14):** glossary rows under §"The show" for *Show time*, *Run*, *Run type*, *Run report*,
  *Not recorded*, *Pre-show*, *Interval*, *Down*, *Stop* (a gap in a run) and *Show report*, status `planned`, their
  *In code* the identifiers above.
- **Tests:** `RichProjectFixture` gains two runs (one `PERFORMANCE` ended `DOWN` with phase and scene
  marks, one `TECH` ended `STOPPED` with a stop mark), a non-default show report, and both project
  fields; `ProjectRoundTripTest` carries them; the clone test shows a clone with no runs; a restore
  test shows runs surviving a snapshot restore; the format guard at 66; `SyncCoverageTest` passes;
  a history test shows a run write leaves the journal untouched; the routes' tests, admin delete
  included.
- **Docs:** `docs/show-time-engineering.md` (new): the record, D12, D13; one pointer line in the root
  `CLAUDE.md` §"Engineering Documentation". `docs/sync-engineering.md` §"Version 66 — Show runs";
  `docs/database-engineering.md` for the tables; `docs/api-reference.md` for the routes.
- **Checks:** the full `./gradlew test` locally, since `formatVersion` moves. No frontend change.
- **As built:** `RecordFolders.LOGS` is the one set that names `showRuns/` a log, read by the
  journal, the history's record cache, the snapshot restore and the clone. The restore's import cannot
  leave a folder alone by itself, so `replaceInTransaction` takes `keepLogs`. Three additions: a
  `GET show-settings` beside the `PUT`, for session 3's panel (project details do not carry them); the
  settings `PUT` is untracked, so D13's "the panel's edits" covers the settings too; and a snapshot
  restore keeps the show settings as they stand, as it keeps *In production*, since its review does not
  list them. An interval is at most 4 hours.

### Session 2 — The recorder and the live clock

- **The timing map (P2, D3–D8):** `K/show/ShowTiming.kt`, pure, over stacks, entries, anchors and
  bookmarks through `BookmarkSections`. `get_prompt_book`'s `entries` per bookmark moves onto it,
  output unchanged.
- **The recorder (P1, D5–D9, §3):** `K/show/ShowRunRecorder.kt`, fed from `performShowActivate`,
  `performShowStop` and a landed `activateEntry` with `fireEvents` on a running-order stack, through
  a channel; a clock it is handed (`java.time.Clock`), so tests drive time.
- **Not recorded (D17):** the open run in memory, written through only while recorded; `PUT
  show-time/recording`; the show-day rule for the next Start's choice.
- **The clock (D15):** `showTime.state` on every phase change and on connect, following the live show
  as `grandMaster.state` does; `GET show-time` with the act boundaries; `POST start-act` and
  `new-run`. Add the outbound frames to `docs/websocket-engineering.md`; no inbound frame, so
  `TraceSampling.WS_MESSAGES` is unchanged.
- **Tests (`show.*`):** `ShowTimingTest`: Chris's shape (two stacks opening with house cues, act and
  scene bookmarks), an unanchored entry taking the previous place, a follower, no bookmarks (D8), a
  stack with house cues only, Down's entry. `ShowRunRecorderTest` on a fixed clock: a full evening
  (pre-show, Act 1 with scenes, interval, Act 2, Down), GO BACK and a reload moving nothing, a busk
  stack's GO ignored, a Stop and a same-day resume writing a stop mark, a next-day Start opening a
  new run, *Start act now*, a recorder that throws leaving the GO's result unchanged (P1). Not
  recorded: a whole evening writes no row and the export has no `showRuns/` file; choosing a type at
  the interval writes the pre-show and Act 1 marks; choosing *Not recorded* mid-run deletes the run;
  the same show day's next Start stays not recorded, the next day's takes the last recorded type.
  `McpPromptBook*` tests still pass on the moved helper.
- **Docs:** `docs/show-time-engineering.md` gains the map and the recorder; `docs/show-engineering.md`
  a paragraph pointing at it; `docs/api-reference.md` for `show-time`.
- **Checks:** `./gradlew compileTestKotlin`, then `./gradlew test --tests` for `show.*`, `fx.*`,
  `routes.*`, `ai.*` and `mcp.*`. No frontend change.
- **As built:** the map is `ShowTiming.TimingMap` (`Map` would shadow Kotlin's). A go-to onto a
  stopped show starts it, so `performShowGoTo` tells the recorder of a Start too. `GET show-time`
  nests the frame under `clock` beside `acts` (each stack's first entry of each act, with `title`,
  `label` and `bookmarkUuid`) and `down`. The wire's labels are the bookmarks' titles. A show's first
  run, with no run to take a type from, is a `TECH` run. A GO on an entry in no scene closes an open
  scene. `totalMs` is the first act's start to Down, less the stops after it. A desk restart takes up a
  recorded run left open while the playhead is set, and otherwise closes it as stopped (a set playhead
  with no open run left the recorder dormant until session 3); a same-project
  reload drains the recorder, then carries its memory (`ShowCarry.showRun`). `PUT recording` with no run
  in memory is 409 `SHOW_TIME_NO_RUN`; *Not recorded* on an ended run keeps it and applies to the next
  Start (as built here a type then rewrote the finished run, and a Start after it resumed the stopped
  recorded run; session 3 fixed both). The recorder follows the playhead: one cleared by a stack delete, an undo or a sync pull stops
  it. A live project's run `DELETE` goes through the recorder. Down wins (operator's decision): Down's
  entry is never an act's start, so a one-cue final stack under D8 is Down rather than an act, and
  *Start act now* with only Down left is 409 `SHOW_TIME_NO_ACT`. A D8 act mark stores no bookmark, so
  read back from the table it matches its stack by title, then by cue number.

### Session 3 — The header chip and its panel

- **Store (D15):** `F/api/showTimeApi.ts` (the frame, anchored on receipt as `moveInDarkApi.ts`
  anchors `endsAtMs`) and `F/store/showTime.ts`; the REST hooks for runs, settings, start-act and
  new-run in RTK Query, the `ShowRun` tag invalidated by `showRuns.changed`.
- **The chip (D1, D2, §4):** `F/components/ShowTimeChip.tsx` in `ShowHeader`'s right group after
  `actions`; its four rungs by the header's width; the stopped and immersive forms; the phone's
  stacked form through the same component. One ticking source per window (a 1 s timer the chip
  subscribes to), so four mounted views do not run four timers.
- **The panel (§4, D9–D11, D16):** a popover from the chip: tonight's log, the type select, curtain and
  interval fields (the run's curtain, the project's interval), *Not recorded* in the type select
  with its confirm, *Copy show report* (plain text, one
  line per phase and scene), *Start act now…* (confirm naming the act), *New run*, *All runs →*
  (the route lands in session 4; until then the link is not drawn).
- **The stack and the book (§4):** `StackDetail`'s act divider from `GET show-time`'s boundaries,
  folding into a same-named marker; `BookmarkContents`' glyph on `ACT` rows.
- **Tests:** the chip at each rung (a render per width), the stopped form, the not-recorded glyph,
  countdown → amber past zero, the anchoring with a skewed clock, the panel's writes; `ShowHeader.test.tsx` keeps its
  order; the stack divider and the fold; the Contents glyph.
- **Docs:** `frontend/docs/ui-show.md` §"Show time" (new); `frontend/CLAUDE.md`'s pointer line for
  `ui-show.md` gains it. Mind the rule there: no container-query class written in prose or comments.
- **Checks:** `npm run check:quick` in `frontend/`. No backend change.
- **As built:** the act divider is drawn in the stack's Cards view; the Table and the Timeline draw
  none yet. The panel's curtain field is the held run's curtain while the desk holds a run (written once
  the recorded run has loaded, read-only from the frame while it loads or for a run not recorded),
  and the show's `curtainTime`, which nothing else on screen sets, only with no run at all. A run not recorded has no rows over REST,
  so its log is a line saying so. A pre-show or interval with nothing booked to count to (no curtain,
  no interval length) counts its time up, in blue. *New run* asks first while the show runs, Down included, since the desk then opens the run at
  once. The chip
  reads `GET show-time`'s acts too, for *A1* and the act *Start act now…* names (the act after the
  running one by title, or the countdown's target). The chip draws in a slot of its own between the header's
  two fixed groups, sharing the leftover room with the breadcrumbs, and its rungs follow that slot
  rather than the header, so it gives way before Start/Stop leaves the row; it is not drawn on a
  venue. jsdom evaluates no container query, so the chip's rung tests apply its min-width classes to
  decide what shows at each width.
- **As built, the backend (operator's decision: session 2's recorder bugs are fixed here):**
  `showTime.state` and `GET show-time`'s clock gain `running`, `nextRecorded` and `cameDown`, and the panel reads
  `running`, not `phase != null`: a run open between phases (a fresh run before its first GO, a
  resumed one before its next) draws *Show Running*, offers *Start act now…* (`targetLabel` then names
  the act it opens) and confirms *New run*. `runId` is the held run's uuid whenever it has a stored
  row and `recorded` whether the held run is recorded, so a finished run stays readable after *Not
  recorded* and a deleted one drops its `runId`; `nextRecorded` is the next Start's choice. Only a run
  ended by Down is finished, which the frame's `cameDown` says (running or stopped since): on it `PUT
  recording` only sets that choice and ignores `kind`, so after Down the select shows the next Start's
  choice, *Not recorded* only sets it, and a type is the finished run's `PATCH` plus a `PUT {recorded:
  true}`. A run ended by a Stop is the open run's case: a type chosen on it while not recorded writes it
  and every mark so far, *Not recorded* on it while recorded deletes its rows after the panel's confirm,
  and the next same-day Start resumes it either way, recorded or not as the Start would record. A restart with
  the playhead set and no open run holds the show day's run that came down, else opens a fresh run not
  recorded, so GOs are timed (the forgotten next-Start choice falls back to D17's rule).

### Session 4 — Runs and the run report

- **The route:** `projects/:projectId/show/runs` (and `/:runUuid`), owned by `F/routes/ShowPage.tsx`'s
  module as a part of the Show resource; ⌘K *Show runs* in `F/navigation.ts`; the panel's *All runs →*.
- **The list and the report (§4, D11, D13):** the filters, each run's bar, the report's totals,
  timeline, phase and scene table with averages over previews and performances matched by bookmark
  uuid, the show report (saved on blur), *Copy report*, *Export all runs (CSV)* (one row per run and
  phase or scene), delete for an admin. A run still open reads live from `showTime.state`.
- **Phone:** the picker, totals two by two, acts that expand to their scenes.
- **Tests:** averages exclude tech and dress runs and match a renamed bookmark by uuid; a stop shows in
  the bar and the table; the CSV's header and a row; the phone layout's picker; the live run.
- **Docs:** `frontend/docs/ui-show.md` §"Runs"; the glossary rows flip to `screen` with their keys
  where the screen now says the word.
- **Checks:** `npm run check:quick` in `frontend/`. No backend change.
- **As built:** the page is `ShowRunsPage`, exported from `ShowPage.tsx` and drawing
  `components/showRuns/`, under no `RigGate`: runs are stored, so it opens off the rig. ⌘K's row is
  a ⌘K-only list (`showRunsNavItems`), as the Programmer's tables are. Two readings the plan left
  open: *Performances* lists previews too (the averaged types), *Rehearsals* dress runs, and *Other*
  runs only under *All*; a run's slot is *Matinee* before 17:00 and *Evening* from then. The
  averages are over previews and performances that came down, the run on screen left out; a
  pre-show or interval with no bookmark matches by its place among its kind, and an act split by a
  stop is measured whole on its second row. The report's type select offers no *Not recorded*,
  since discarding a stored run is deleting it. *All runs →* lands on tonight's report while the
  run is stored. *Show time* stays `planned` in the glossary: no screen yet says those words, only
  the chip's spoken label. Per-cue timings are filed as `FU-SHOW-TIME-PER-CUE` (§8).
- **As built, session 3's bugs (operator's decision: fixed here, with the backend change that needs):**
  `ShowHeader`'s chip group is `shrink-0` again, so ARMED and Offline are never clipped and the chip
  alone gives way; a run a restart opens not recorded makes the show day not recorded
  (`openRun`), so Stop then Start resumes it, not the day's stopped recorded run; after Down on a run
  with no row, a type chosen in the panel is sent as `PUT recording`'s `kind` and the recorder holds
  it as the next opened run's (`nextKind`), where before it was dropped; the log and *Copy show
  report* know Down by its phase, so an act titled *Down* is an act. A recorder reply now completes after the clock
  it made is published, so `PUT recording` answers that clock, not the one before.

### Session 5 — Show time over MCP

- **Tools:** `get_current_state` gains `showTime` (the phase and its numbers); a new `get_show_runs`
  (list, or one run with its marks) and `set_show_run` (type, show report); `ai/AiToolSchemas.kt` and
  `ai/AiTools.kt`.
- **Instructions:** one sentence in `mcp/McpProtocol.kt`'s `instructions()`: show time follows the
  act bookmarks, and a run's report answers "how long did Act 1 run".
- **Tests:** `ai.*` and `mcp.*` for the new tools and the state field; the instructions' text test if
  one pins it.
- **Docs:** `docs/mcp-engineering.md`; a `docs/plans/manual-validation.md` row (§9); the glossary rows
  flip to `done`.
- **Checks:** `./gradlew compileTestKotlin`, then `./gradlew test --tests` for `ai.*` and `mcp.*`. No
  frontend change.
- **As built:** the tools' executors are `ai/ShowTimeTools.kt`, beside the schemas in
  `AiToolSchemas.kt` and the dispatch in `AiTools.kt`. `get_current_state`'s part is `show_time`
  (the other parts are snake case) and answers as `showTime`. `get_show_runs` lists without marks
  and reads one run with them, each closed mark carrying `lengthMs`; `current` marks the run the
  clock holds. `set_show_run` writes through the PATCH route's write, now `changeShowRun` in
  `routes/projectShowRuns.kt`, and takes no curtain; without `runId` it is the held run only while
  that has not come down and started on today's show day (a desk left up overnight holds last night's
  run until the next Start), so after Down Claude names the run. On a run not recorded it refuses
  rather than turning recording on, which stays the operator's in the panel. The instructions'
  sentence points at `get_show_runs` with a `runId`, not the report, since only the one-run form
  carries the marks' lengths: a departure from the plan's wording.
  No test pinned the instructions' text, so `McpShowTimeTest` does. The manual-validation row is
  `FU-MANUAL-SHOW-TIME`, the whole of §9 in one evening, since no earlier session filed one.
  Every glossary row of the plan is `done`; *Show time* is keyed by the two docs that say it.

## 6. Migration

Two new tables and two `projects` columns, all additive through `createMissingTablesAndColumns`; no
data step and no `SCHEMA_USER_VERSION` move. A v65 archive imports with no runs and no show settings,
which is a valid show.

## 7. Explicitly out of scope

- A 12-hour clock.
- Timing `NUMBER` and `OTHER` bookmarks (a musical's numbers overlap scenes and want a view of their
  own).
- Per-cue timings in the report (each cue's GO against its average).
- A big-clock view for a second screen or the stage manager's desk.
- Detecting a hold inside an act without a Stop.
- A run log for a venue (`ProjectKind.VENUE`): runs are a show's.

## 8. Follow-ups

The recorder reads every GO but adds nothing to it (P1), so `FU-*` items gated on the FX tick, ArtNet
output or a new WS command do not fire; the session that touches `activateEntry` says so in its PR.
Per-cue timings (§7) are filed as a follow-up once session 4 lands, Trigger-gated on Chris asking for
them.

## 9. Verification

- **Session 1:** a project with two runs round-trips through push and pull to a second desk; a v65
  desk refuses the repo; a snapshot restore keeps the runs.
- **Session 2:** a dress run of the current show records pre-show, both acts with their scenes, the
  interval and Down at house lights to full, and GO BACK during Act 2 changes nothing. A
  programming session run as *Not recorded* leaves no run behind, on this desk or after a push.
- **Session 3:** the chip reads right at every width on the desk, a laptop and the phone runner;
  Start no longer moves Stop; the interval counts down and turns amber past its length.
- **Session 4:** the week's runs list with their types, and a performance's report shows Act 1's
  scenes against the performance average.
- **Session 5:** Claude answers how long Act 2 ran last night, and tags tonight's run as a preview.
