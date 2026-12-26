# UI latency: edits that draw at once, and the work behind them cut down

> **Document status: DONE, 2026-12-26 — sessions 1–8 merged.** Planned 2026-12-22. Written from the design page Chris and Claude went
> through that day, with his answers to its eight questions (all as recommended).
> Eight sessions (the eighth added 2026-12-24, after session 3 missed a budget), each one PR, each stacked on the one before while that one is unmerged, each run by
> `/next-session` (§5). The page and the record are in
> [`ui-latency-design/INDEX.md`](ui-latency-design/INDEX.md).
>
> This plan sets behaviour, budgets and order. How each session is built is that session's to decide.
> Where this document and the page disagree, this plan wins on behaviour and the page on layout and
> copy.

## 1. Context

Chris's report, 2026-12-22: a change made in the Timeline view takes long enough to apply that the UI
feels sluggish, and other views probably share the problem. They do.

Measured at `01f345f` on a real desk running *Sleeping Beauty* (Act 1, 63 entries) in a 4-core Linux
container with headless Chromium. `F/` is `frontend/src`; `K/` is
`src/main/kotlin/uk/me/cormack/lighting7`.

| Measure | Today |
|---|---|
| Timeline click to the cell changing, median of 8 | 348 ms |
| The same with the browser slowed four times | 863 ms |
| Requests one toggle sends | 11 |
| What one cue edit makes another open Show window reload | about 1.8 MB |
| The same batch of edits as a dry run, and for real (p50) | 37 ms, 121 ms |
| Script to select one Timeline cell, with 598 mounted | 71 to 131 ms |
| Old name still shown in the cue table after Enter | 145 to 243 ms |

In production over the last 30 days, a Timeline save took 177 ms at p50 and 980 ms at p95, and the
timeline read after it 211 ms and 1,417 ms. Most of those samples predate 1.11.4, which moved the
screens' reads onto their own connections; the table above includes that change.

Five causes:

1. **The screen waits for the desk.** Nothing is drawn until the save and a read have both returned.
   About 1 in 10 of the browser's 260 mutations draws its result early.
2. **Everything is read again.** The save's answer does not carry the new state
   (`F/api/stackTimelineApi.ts`), and `cueListChanged` and `cueStackListChanged` name no record, so
   every window showing cues reloads its lists.
3. **Some reads are far too big.** `F/components/runner/ShowView.tsx` loads the full 1.7 MB cue list to
   name a new separator.
4. **Each save exports every cue.** The undo journal (`K/history/JournalInterceptor.kt`) re-exports the
   touched folder whole, inside the commit, on the one writer connection.
5. **Every cell redraws.** The sheet kit (`F/components/sheet/`) hands each row the whole selection, so
   any selection redraws every mounted row. The Timeline mounts every column, on screen or not.

## 2. Decisions

| # | Decision |
|---|---|
| D1 | **An edit draws at once, as final.** The browser draws the change before the desk answers, with no mark on it. |
| D2 | **A refusal takes it back.** The change and any later one that depended on it are undone on screen, and a toast gives the desk's reason. |
| D3 | **What only the desk can work out waits.** Copied states and rig cells the desk must cook show a waiting mark until the answer. |
| D4 | **The Timeline draws unconfirmed changes over the desk's state.** Changes go to the desk one at a time, in order, and a change leaves the list only when the desk's state includes it. A late read never flicks a cell back. |
| D5 | **The answer carries the result.** The window that made an edit reads nothing again. |
| D6 | **The desk says which records changed.** One `records.changed` message, taken from the undo history's diff of the commit, covers edits from the screens, MCP and surfaces. A bulk change, or a commit the history could not follow, says *everything*. A write that changes no record the history holds keeps its own message. |
| D7 | **The commit exports what it touched.** Fewer queries first, then only the touched records, falling back to the whole folder when it cannot tell. |
| D8 | **A sheet redraws what changed.** A row redraws for its own data or its own selection. The Timeline mounts only the columns in view. |
| D9 | **Saves that fall behind say so.** Past 1 second, unsaved cells get a dashed edge and the view counts them. Editing continues until 20 changes are waiting, then pauses until the list shrinks. The browser keeps sending throughout. |
| D10 | **Saves that stop pause editing.** No answer for 5 seconds, or a dropped connection, pauses edits in that view and says how many are not saved. Reading, GO and every other control carry on. |
| D11 | **When the desk returns, a short gap saves and a longer one asks.** The browser reads the desk's state first. Within 10 seconds of the first unsaved change it sends the rest; after that it offers *Save now* and *Discard*. A desk that is behind but still answering never triggers this. |
| D12 | **Scope and order:** the Timeline, then the cue table and stack edits, then the library and patch lists. |

The plan adds six of its own:

- **P1: The show's output is not touched.** GO's own path, the FX tick and Art-Net output do not
  change. Drawing a change early sends nothing to the stage. A saved edit reaches the stage when it
  does today: a cue edit at *Update stage* or the next GO, a Look or palette value as soon as it saves.
- **P2: No change is applied twice.** Each change carries an id, and the desk recognises one it has
  already saved. The ids are in memory with the history, so a restart or a history clear (a sync
  import, a snapshot restore, a venue change) forgets them. The browser then compares states, and asks
  where it cannot tell.
- **P3: One gesture is still one undo step.** A backlog is sent change by change, never merged. The desk
  joins one source's writes to the same record within 1.5 seconds, so a backlog's gestures must be kept
  apart there too.
- **P4: The browser's rules are the desk's.** Where the browser predicts an edit's result, one shared
  set of cases tests both sides, as the prompt book's match rule does.
- **P5: CI counts, Sentry times.** CI fails on extra requests or database queries, which are the same on
  any machine. Timings go to Sentry and into each session's write-up.
- **P6: A missed undo is worse than a slow save.** The narrowed export must equal the full one in a test
  over every folder. When in doubt it exports the folder.

## 3. The model

### What a view draws (D1 to D5)

What you see is the desk's last known state with this window's unconfirmed changes applied. The
unconfirmed changes belong to the window, not to one component, so moving to another view keeps them.
A single-field edit elsewhere follows the same rule in its simplest form: change the cached record, and
put it back on a refusal.

### Budgets

| Measure | Today | Budget | Met in session |
|---|---|---|---|
| Timeline click to drawn | 348 ms | 50 ms | 3 (34 to 47 ms up to 6); 54 to 64 ms in 7, on a slower container; 18 to 19 ms in 8 |
| The same, browser slowed four times | 863 ms | 100 ms | missed in 3 (151 to 201 ms) and in 7 (276 to 338 ms, slower container); met in 8 (79 to 99 ms) |
| Requests per toggle, in the window that made it | 11 | 1 | 5 (1); 1 in 7 and 8 |
| Another Show window, per cue edit | about 1.8 MB | the named records | 5 (one request, 0.03 MB); the same in 7 and 8 |
| A real save against its dry run | 3.3× | 1.5× | 4 for the save (1.0×); 2.0× with the reads its answer carries, 2.0 to 2.3× in 7. Missed in 8 (1.8 to 2.1×): [`FU-EDIT-ANSWER-DARK-PLAN`](../followups.md#fu-edit-answer-dark-plan) |
| A hung save to a warning | never | 1 s | 2; 1.04 to 1.07 s in 7, which is the 1 s and a redraw; the same in 8 |

Session 7 measured every row again. It touches neither the Timeline nor the edit route, and the build before it gave the
same times in the same container (55 to 60 ms, and 250 to 292 ms slowed), so the times over earlier sessions' are the container's.

Session 2 stops the click waiting for the desk, and session 3 brings the drawing cost down to about the
full-speed budget. Session 8 brings the slowed one within its own. Session 5 ends the reads that followed each edit.

### How a save goes wrong (D9 to D11, P2)

| State | When | What the view does |
|---|---|---|
| Saving | under 1 second | nothing extra |
| Falling behind | the oldest change is over 1 second old | dashed edge, *Saving 3 changes*, editing continues |
| Too far behind | 20 changes waiting, the desk still answering | *Saving is behind: 20 changes waiting.* Sending goes on; editing pauses until the list shrinks |
| Stopped | no answer for 5 seconds, or connection dropped | *3 changes not saved. The desk is not answering.* Editing pauses |
| Back | a stopped desk answers again | reads the desk's state, drops what did save, then sends or asks (D11) |

The figures are starting points for tuning on a real desk. Unsaved changes are checked against the
desk's current state before they are sent, and one that no longer fits is refused by name. Closing or
reloading the window with unsaved changes asks first, because only that window holds them.

*Undo* and ⌘Z take back the newest unsaved change first. If that change is already on its way to the
desk, the undo waits for its save.

## 4. UX

On the page (`ui-latency-design/ui-latency.html`, §"Draw now, confirm after" and §"Saves that fall
behind, or stop"):

- A healthy edit looks finished the moment it is made. The toast and its *Undo* look as they do
  now.
- A refused edit goes back, with the desk's reason in a toast.
- A slow or stopped desk is stated in the view itself, with a count of what is not saved.
- Selecting and dragging in any sheet keep up with the pointer.

## 5. Implementation: eight sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the
previous session's branch while that PR is open (on `main` once merged), records the previous
session's PR and head SHA in the table below, and hands the session to `/verified-ship`. A session
ends with its checks green (§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written,
and its row marked *in review* with its branch. A session's PR is titled *UI latency: session N —
title*. Never merge a later session's PR before an earlier one.

Every session measures the budgets it names before and after, on the same machine, and records both in
its PR and its section here.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | Measure, and stop the waste | merged | `claude/dazzling-archimedes-7bmf54` | [#600](https://github.com/cjcormack/lighting7/pull/600) | c7563ce7 |
| 2 | The Timeline draws at once | merged | `claude/stoic-fermi-kg4hfn` | [#607](https://github.com/cjcormack/lighting7/pull/607) | aaf8a15a |
| 3 | Sheets redraw only what changed | merged | `claude/nifty-carson-99oof6` | [#610](https://github.com/cjcormack/lighting7/pull/610) | 5a2238e5 |
| 4 | A cheaper commit | merged | `claude/youthful-brown-r5ok3v` | [#613](https://github.com/cjcormack/lighting7/pull/613) | 8ba0cfc2 |
| 5 | Messages that name records | merged | `claude/funny-shannon-0juqog` | [#617](https://github.com/cjcormack/lighting7/pull/617) | 31dc2667 |
| 6 | Cue table and stack edits | merged | `claude/bold-fermi-12li6o` | [#621](https://github.com/cjcormack/lighting7/pull/621) | d05f97dd |
| 7 | Library and patch lists | merged | `claude/festive-newton-od3ha5` | [#623](https://github.com/cjcormack/lighting7/pull/623) | 5ac72dc0 |
| 8 | What the other sessions left slow | merged | `claude/eloquent-hypatia-rwgn8q` | [#626](https://github.com/cjcormack/lighting7/pull/626) | 17a2be05 |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — Measure, and stop the waste

- **Measure (P5):** the time from a gesture to its result being drawn, sent to Sentry. A way to repeat
  this plan's local measurements, kept in the repo for the later sessions.
- **Pin the requests:** tests that count what one Timeline toggle, one cue-table edit and one GO make
  the browser request, at today's numbers. Later sessions lower them.
- **Stop the waste:** the Show view no longer loads the full cue list, and other views that need only
  cue names or ids stop loading it where a smaller read will do.
- **`AP-SHOW-GO-REFETCH`:** a GO follows from the run state, with no reload of the stack list.
- **Tests:** the request counts; the Show view, cue table and Prompt Book follow a GO.
- **Docs:** `docs/observability-engineering.md` for the metric; the follow-up closed.
- **Checks:** `npm run check:quick`. If the metric needs the backend, its package tests.

**Measured** with `node scripts/ui-latency.mjs --dist <build>` (`docs/testing-engineering.md`
§"Measuring the UI"), both builds on one desk in one 4-core container, *Sleeping Beauty* Act 1. That
container is slower than §1's, so compare its columns with each other and not with §1. Two figures are
two runs.

| Measure | Before | After |
|---|---|---|
| The Show view reads the full cue list | yes | no |
| Another Show window reloads, per cue edit | 1.93 MB | 0.16 MB |
| Requests per toggle | 11 | 10 |
| Requests per cue-table edit | 8 | 7 |
| Requests per GO | 1 | 1 |
| Requests per GO into the next stack | 7 | 3 |
| Timeline click to drawn, median of 8 | 817, 786 ms | 615, 753 ms |
| The same, browser slowed four times | 3,641, 3,209 ms | 2,875, 2,828 ms |
| The same batch as a dry run, and for real (p50) | 118 and 305, 80 and 340 ms | 124 and 361, 149 and 388 ms |
| Script to select one Timeline cell, 546 mounted | 168, 118 ms | 146, 156 ms |
| Enter to the new name drawn in the cue table | 421, 538 ms | 568, 545 ms |

This session changed nothing the last three rows measure, so their spread is the noise. The first two
timed rows are lower in both pairs, but by little more than that spread.

**Where the plan was wrong:**

- A GO within a stack already asked for nothing but itself. The reload `AP-SHOW-GO-REFETCH` names came
  with a Start, a GO into the next stack and a go-to, so the tests pin both kinds of GO.
- The pinned lists are the numbers after this session's cuts, not before them.
- The full cue list still loads where a view needs more than names: the Cues page, the cue picker,
  *Copy from show*, the record options and the pyro panel, each only while open.

### Session 2 — The Timeline draws at once

- **Drawing (D1 to D4, P4):** unconfirmed changes over the desk's timeline, sent in order, taken back on
  a refusal, with a waiting mark for what only the desk can work out.
- **The answer (D5):** a timeline edit's answer carries the entries it changed and what the window
  derives from them, rig cells and Move in dark included.
- **Falling behind and stopping (D9 to D11, P2, P3):** the states in §3, a time limit on a save, the id
  on each change, and the question on closing the window. Built so sessions 6 and 7 can reuse it.
- **The docked cue editor:** it writes the same cues, so its saves share the Timeline's order and pause.
- **Undo (P3):** it takes back an unsaved change as §3 says.
- **Tests:** the shared cases on both sides; quick clicks that build on each other; a refusal in the
  middle of a run; an answer that is slow, dropped, lost after the save, or late behind a read; 20
  changes waiting on a desk that still answers; a desk restart and a history clear; a gap either side
  of 10 seconds; Undo and ⌘Z before, during and after a save; a cue-editor save between two Timeline
  edits.
- **Docs:** `frontend/CLAUDE.md` gets the rule in a line; the detail goes in a frontend engineering doc.
  `docs/api-reference.md` for the answer.
- **Checks:** `npm run check:quick`, and the timeline-edit and history package tests.

**Measured** with `node scripts/ui-latency.mjs`, which now times a hung save too, three times a side in
one cloud container, *Sleeping Beauty* Act 1. The runs alternated before and after, each on a fresh desk
after 60 s idle. *Before* is `c7c8506b`, browser and desk. Each column gives the three runs in order, and a
timed figure is a run's median.

| Measure | Before | After |
|---|---|---|
| A hung save to a warning | never | 1,090, 1,093, 1,095 ms |
| Timeline click to drawn, median of 8 | 339, 394, 393 ms | 77, 72, 70 ms |
| The same, browser slowed four times | 785, 1,079, 1,048 ms | 291, 265, 304 ms |
| Requests per toggle | 10, 10, 17 | 10, 10, 10 |
| The same batch as a dry run, and for real (p50) | 80 and 150, 59 and 173, 57 and 169 ms | 75 and 205, 49 and 195, 66 and 274 ms |
| Requests per cue-table edit | 7, 7, 11 | 7, 7, 7 |

A click draws far sooner but is still over budget: 70 to 77 ms against 50, and 265 to 304 ms slowed against
100. Session 3 has both. **A real save got slower**, by 22 to 105 ms in the three pairs, because its answer
now carries the reads the window would have made after it (D5); no click waits for it. It is 2.7 to 4.2×
its dry run (1.9 to 3.0× before), where session 4's budget is 1.5×. The warning is drawn just after the
1 second limit.

On that desk five quick clicks drew as they were made and all saved. With its process paused, three
changes drew, the view warned and then took no more. Resumed, they saved once each. Paused past
10 seconds, the window dropped the one that had saved and asked about the other two.

**Where the plan was wrong:**

- Requests per toggle do not fall here. The window that made the edit reads nothing on its answer but the
  cue open in the editor, and the desk's own frames still make it read the rest, until session 5.
- The desk's state alone cannot always say whether a change saved. An FX added, a press or a changed
  field looks the same made twice or by someone else, so after a restart or a history clear those ask.
  So do edits a read does not show at all, such as an own row that lands nothing or an effect's delay:
  nothing having moved does not mean they were not saved.
- Asking is not enough for P2, because *Save now* on a change the desk already has could make it twice. A
  `breakRun` on a cell that starts its run already now changes nothing, and the few edits that cannot be
  repeated (a press, a cut, a block moved over itself, a list's edit) are named and not sent again.
- The docked editor is not the only editor of a cue. The cue table, the Cards and the hand save as
  before, outside the queue, until sessions 6 and 7.
- "A late read never flicks a cell back" needs an order between reads and saves that REST did not have,
  so every read of a project now carries a count of the saves it holds (`X-Saved-Revision`).
  The docked editor's fields need the same order, and count this window's own answered writes for it.
- An id the desk has not saved is not one it never will: after a pause it can answer the question before it
  reads the change, which it then saved though the operator had discarded or undone it. So being asked
  settles an id: one not saved is refused from then on, and is sent again under a new one.
- A change id alone made each autosave flush of one drag or typed note its own undo, where they had
  been folded within 1.5 s. The window now names the gesture as well (`X-Change-Gesture`).
- Session 4's ratio has to say what it counts, since the real save now does the reads as well.

### Session 3 — Sheets redraw only what changed

- **Rows (D8):** a selection redraws the rows it touches, on every sheet that uses the kit, the
  programmer's included.
- **Columns (D8):** the Timeline mounts the columns in view, keeping its frozen columns, group headers,
  keyboard moves and drag selection.
- **Data:** a changed cell redraws its row, not the grid.
- **Budget:** 50 ms and 100 ms from click to drawn.
- **Tests:** render counts for a selection and a toggle; selection, keyboard and drag across columns that
  are not mounted.
- **Docs:** the sheet kit's section in the frontend docs.
- **Checks:** `npm run check` in full, since every sheet shares the kit.

**Measured** with `node scripts/ui-latency.mjs --dist <build>`, both builds on one desk in one cloud
container, *Sleeping Beauty* Act 1, the runs alternating before and after. *Before* is `main` with session 2
in it. Each column gives the three runs in order, and each figure is a run's median.

| Measure | Before | After |
|---|---|---|
| Timeline cells mounted | 546 | 182 |
| Timeline click to drawn, median of 8 | 51, 58, 71 ms | 36, 54, 51 ms |
| The same, browser slowed four times | 219, 252, 262 ms | 151, 201, 170 ms |
| Script to select one Timeline cell | 51, 73, 68 ms | 43, 51, 42 ms |
| Requests per toggle | 10, 10, 10 | 10, 10, 10 |

**The 100 ms budget is not met.** At full speed a click is about at its 50 ms; slowed four times it takes 151
to 201 ms. The grid is no longer the cost: in a profiled toggle one row redrew for its own change and at most three
more for the run through it, 14 cells each. What is left, slowed, is about 70 ms of React (some 26 ms of it
the Timeline working out its columns, cells and runs, the rest its bars, the docked editor and the app bar),
about 30 ms of layout and painting, and 17 to 25 ms of Sentry's session replay recording the change. Taking
those down is session 8's, with `FU-TIMELINE-CLICK-SLOWED`.

**Where the plan was wrong:**

- The row memo was there already. A selection broke it through the props every row shared, and a toggle
  because the Timeline rebuilt every column with the new cells inside it. So a row now carries what its cells
  draw, and its columns say only what a column is.
- The programmer's grid is not on the kit: `FixturesTable` is its own table, and has the same rule.
- Not every column can be mounted by view. A kit editor lives in its cell and would close as it scrolled away,
  so Cue #, Name, Fade and Follow stay mounted, and so does every header, which the drag selection measures.
- An open editor closed only when nothing was selected any more. It now closes when its own row leaves the
  selection, because no other row hears of the change.

### Session 4 — A cheaper commit

- **The export (D7, P6):** fewer queries for a folder, then only the touched records, with the
  whole-folder fallback.
- **The stack list:** its read in a fixed number of queries, whatever the number of stacks.
- **Re-measure `AP-EDIT-HOLDS-WRITER`:** the journal is the likely cause of a GO delayed by an edit, and
  unproven. Close the item if the delay has gone; otherwise record what was found in it.
  [`go-latency-plan.md`](../go-latency-plan.md) session 3 takes a GO's reads off the writer, so if it has landed, time the edit's hold on
  the writer as well as the GO.
- **Budget:** a real save within 1.5× of its dry run.
- **Tests:** narrowed export equal to full, over every folder and every kind of write the rich project
  fixture can make; undo and redo unchanged; query counts for a save and for the stack list.
- **Docs:** `docs/undo-engineering.md`; `FU-HISTORY-RESTAGE-COST` closed.
- **Checks:** the full `./gradlew test` locally, since every write goes through the journal.

**Measured** on one cloud container, *Sleeping Beauty* Act 1, a fresh desk for each run, three runs a side.
*Before* is `9252f89f`. Each edit is one palette put on or taken off one cell, dry and real in turn, 60 of each a
run. The columns give each run's median.

| Measure | Before | After |
|---|---|---|
| The batch as a dry run | 57, 53, 50 ms | 55, 61, 57 ms |
| The same for real, with the reads its answer carries | 196, 199, 186 ms | 112, 131, 112 ms |
| The two as a ratio | 3.5, 3.8, 3.7× | 2.0, 2.1, 2.0× |
| A cue's notes saved | 65, 66, 64 ms | 33, 40, 36 ms |
| The stack list | 32, 31, 28 ms | 11, 15, 12 ms |
| A GO 100 to 150 ms after a cue edit, two runs of 100 | 23, 23 ms | 22, 24 ms |
| A GO with no edit before it | 16, 16 ms | 15, 16 ms |

**The save meets the budget; the request does not.** Timed inside the desk, the batch and its commit take 45 ms
against 44 ms for the dry run, and the journal 1.6 ms of that. The rest of the request is the three reads
session 2 put in the answer: 15 ms for the entries, 11 ms for the rig cells and 22 ms for Move in dark. They run
after the commit, on the screens' connections, so nothing queues behind them. Session 8 has them.

**`AP-EDIT-HOLDS-WRITER` stays open.** An edit adds about 7 ms to the next GO, the same before and after, so the
journal was not the cause: it runs inside the commit, before the edit answers. Neither build showed the
item's 141 ms at p95. For about 200 ms after the answer the desk's own listeners to the cue list read on the
writer's connection; the item names them.

**Where the plan was wrong:**

- Knowing the touched rows takes more than the statements: a deleted or moved embedded row no longer says
  whose it was. SQLite triggers on the desk's own connection note it as each row changes.
- Deleting a record changes what others write, where they name it. Such a commit exports every folder it
  touched whole.
- A record's row id can change with nothing else, when it is deleted and written again as it was. The history's cache
  now follows it, or a later delete would be missed.

### Session 5 — Messages that name records

- **The message (D6):** `records.changed` after each commit, with the records, the window that made the
  change and the change's id. *Everything* for a sync import, a snapshot restore, a history clear or a
  commit in a project with no history.
- **The browser:** a window re-reads the named records and what is derived from them, and ignores the
  echo of its own confirmed change. The old messages stay for what listens to them on the desk.
- **Outside the history:** a write that changes no record the history holds, such as a palette press or a
  universe's address, keeps its own message, and browsers still follow it.
- **Budget:** one request per toggle in the window that made it; named records only in the others.
- **Tests:** a commit from each door names its records; a bulk change says everything; a palette or patch
  change still reaches the views derived from it; a palette press and a universe's address still reach
  other windows; rig cells and Move in dark are right after a toggle that read nothing; the request
  counts from session 1 at their budgets.
- **Docs:** `docs/websocket-engineering.md` and `docs/api-reference.md`.
- **Checks:** the full suites locally, since every view's freshness depends on this.

**Measured** with `node scripts/ui-latency.mjs --dist <build>` in one cloud container, *Sleeping Beauty* Act 1,
each build on its own desk, the runs alternating before and after. *Before* is `cb17c13b`. Each column gives the
three runs in order, and each time is a run's median.

| Measure | Before | After |
|---|---|---|
| Requests per toggle | 10, 10, 10 | 1, 1, 1 |
| Requests per cue-table edit | 7, 11, 7 | 4, 4, 4 |
| Another Show window reloads, per cue edit | 0.16 MB in 6 requests | 0.03 MB in 1 |
| Timeline click to drawn | 35, 44, 39 ms | 47, 40, 39 ms |
| The same, browser slowed four times | 197, 185, 172 ms | 193, 207, 193 ms |
| One edit for real | 84, 89, 80 ms | 114, 90, 82 ms |
| Cue table: Enter to the new name drawn | 164, 150, 144 ms | 169, 182, 177 ms |

**Both budgets are met.** The click takes what it did, since it was already drawn before any request. A
cue-table edit draws its new name about 25 ms later: it waits for one read that answers for the whole stack's
views, where the stack list alone used to bring it. Session 6 draws it before the desk answers.

**Where the plan was wrong:**

- The message goes out when the request, frame, tool call, surface input or OSC message is done, and not
  after each commit. The desk brings its rig, Looks and palettes in memory up to date after the commit, so a window
  told at the commit could read them as they were. One gesture's commits are one message.
- An answer with only the three reads left a toggle at five requests: the cue open in an editor and its cooked
  values, and the stack list's row. The edit now names its open cues and the answer has those too.
- Naming a cue is not enough for a window to read only that cue, because the stack's reads answer for the whole
  stack. `GET …/timeline/cues` answers for some of its cues, with the same body as an edit's own answer.
- A tempo is stored with the show, and so is a stack's place while it runs. In a project whose history is not
  built those would have said *everything* all evening, so they say nothing there and keep their own messages.
- Browsers follow the names for cues and their rows, stacks and entries, Looks, palettes and slots. The patch,
  groups, scene, Prompt Book, busk pages, scripts, speed masters and surfaces are named too, but their views still
  follow the older messages, which only they send.
- A stack renamed or reordered, or its Timeline columns changed, still reads the stack list whole.

### Session 6 — Cue table and stack edits

- **Edits (D1, D2, D5):** names, numbers, times, notes, order, separators, new and deleted cues, and
  stack settings draw at once and take their result from the answer.
- **Stalling (D9 to D11):** session 2's states on these views.
- **Undo (P3):** gestures made separately stay separate entries when a backlog is sent.
- **Tests:** each edit draws before its answer; a refusal restores it; two edits to one cue, sent
  together from a backlog, undo one at a time; request counts per edit.
- **Docs:** the rule's doc from session 2 lists what now follows it.
- **Checks:** `npm run check:quick`, and the cue and cue-stack package tests.

**Measured** with `node scripts/ui-latency.mjs --dist <build>`, both builds on one desk (this session's) in one
cloud container, *Sleeping Beauty* Act 1, the runs alternating before and after. *Before* is session 5, as
it was before it was replayed onto `main` (`31dc2667`). Each column gives the three runs in order, and each time is a run's median.

| Measure | Before | After |
|---|---|---|
| Cue table: Enter to the new name drawn | 220, 185, 203 ms | 32, 44, 37 ms |
| Requests per cue-table edit | 4, 4, 4 | 1, 1, 1 |
| Another Show window reloads, per cue edit | 0.03 MB in 1 request | 0.03 MB in 1 |
| Timeline click to drawn | 34, 40, 37 ms | 40, 39, 41 ms |
| The same, browser slowed four times | 150, 175, 204 ms | 206, 191, 182 ms |

This session did not set out to change the last two rows. The slowed click was higher in two of the three pairs
and lower in the third. The runs were repeated after the review's fixes, in the same order: the name drawn went from
189, 153, 196 ms to 44, 41, 36 ms, and the slowed click from 191, 141, 188 ms to 174, 199, 177 ms, so its spread is
the noise. In a browser with every save held back 1.5 seconds, a rename, a duplicate and a
reorder were each drawn at the first look, 120 ms after the edit, and a refused rename went back with the desk's reason.

**Where the plan was wrong:**

- One request per edit holds for a cue's own fields. An edit that moves cues, or adds or renames a separator, also
  reads where cues are in the script and where the acts start: both follow from the prompt book's anchors, and
  a separator above a stack's first cue can name its act. An open Timeline reads its stack again too. Nothing drawn
  in the table waits for them.
- Not every new cue can draw first. One recorded from the programmer, a copy left in no stack and a cue added
  from no stack wait for the desk (D3), and so does a busk stack put back in the running order.
- A move or a deleted cue reaches several stacks, so these edits have one ledger a project, where the Timeline
  has one a stack.
- The GO bar and the phone's Current and Next cards draw the same list. They read it as the desk has it, because
  an unsaved edit must not reach them (P1). So *Remove from stack* on one of those cards, which used to change
  the card before the desk answered, now waits. The stack tabs, the Prompt Book's rail and the phone's cue list
  draw it at once, less anything the desk has no id for.
- For the same reason a cue moved to another stack cannot be armed, gone to or put in the programmer there until
  the desk has moved it (*Not saved yet*). It can still be edited.
- Moving several cues to another stack no longer stops at the first the desk refuses. Each is its own save, so the
  rest go and the refused one is named.

### Session 7 — Library and patch lists

- **Edits:** palettes, Looks, groups, the patch and the remaining sheets on the same rule. An edit whose
  result the browser cannot predict, such as a patch address the desk validates, may wait and say so.
- **Undo (P3):** as session 6.
- **Make it the default:** the doc says how a new edit follows the rule, and which kinds of edit are
  exempt and why.
- **Tests:** as session 6, for these lists.
- **Docs:** the rule's doc; every budget re-measured and recorded in this plan.
- **Checks:** `npm run check:quick`, and the package tests of each route touched.

**Measured** with `node scripts/ui-latency.mjs --dist <build>`, which now also renames a palette and a fixture in
their sheets. Both builds ran on one desk (this session's) in one cloud container, *Sleeping Beauty* Act 1, alternating before
and after. *Before* is `main` at `e22ee887`. Each column gives the three runs in order, and each time is a run's median.

| Measure | Before | After |
|---|---|---|
| Palette sheet: Enter to the new name drawn | 110, 126, 126 ms | 34, 34, 38 ms |
| Requests per palette edit | 2, 2, 2 | 1, 1, 1 |
| Patch sheet: Enter to the new name drawn | 266, 235, 230 ms | 69, 66, 60 ms |
| Requests per patch edit | 7, 7, 7 | 3, 3, 3 |
| Timeline click to drawn | 55, 60, 56 ms | 55, 64, 54 ms |
| The same, browser slowed four times | 269, 292, 250 ms | 338, 276, 294 ms |
| Requests per toggle | 1, 1, 1 | 1, 1, 1 |
| A hung save to a warning | 1048, 1046, 1040 ms | 1068, 1047, 1044 ms |
| One edit as a dry run, and for real | 69 and 152, 74 and 152, 71 and 155 ms | 70 and 152, 70 and 159, 75 and 150 ms |
| Cue table: Enter to the new name drawn | 46, 55, 44 ms | 58, 51, 45 ms |
| Another Show window reloads, per cue edit | 0.03 MB in 1 request | 0.03 MB in 1 |

A fixture's rename still makes two more requests, for the running rig's fixtures and their types, because the desk
rebuilds the rig for it. In a browser with saves held back 1.5 seconds, a palette given another's name was drawn at once and went back with
the desk's reason, and a fixture's rename was drawn at once, marked unsaved after a second, and undone with ⌘Z.

**Where the plan was wrong:**

- The desk does not validate a patch address in this edit. The window works out overlaps itself, so an
  address draws at once like the rest.
- `records.changed` names a patch, speed master or script, but their views follow the older messages, which did not say whose
  change they told of. `patchListChanged`, `speedMasters.listChanged` and `scriptListChanged` now carry the change's id, so the
  window that made it reads nothing again.
- "The remaining sheets" are not all the same kind of edit. An FX definition and a fixture's notes are not part of a
  project's routes, so the desk keeps no id for their changes, and they wait. So does anything the desk may ask about first,
  such as deleting a palette in use. The rig's and stage's forms, the busk pages, the cue slots and the Prompt Book are no
  session's, and stay as they were. `frontend/docs/ui-saving.md` §"What is exempt" lists each with its reason.
- A mount, lantern, angle or gel set over several fixtures was one request and one undo each. It is now one undo, and one
  request, since the desk's bulk route takes those fields. An address, a key or a role is still a
  request and an undo a fixture once saved, since the desk joins a gesture's saves only on the same records.
- The FX editor's *Update* and the busk speed rail's ratio said nothing when the desk refused them, because
  the sheets' own handling had silenced the shared toast. They now say so.

### Session 8 — What the other sessions left slow

- **Measure first:** the `edit.drawn` times in Sentry for a release that carries sessions 2 to 7, a real slow
  device if Chris has one, and `scripts/ui-latency.mjs`. An item whose real times are already within budget
  is closed with those figures and no code.
- **The Timeline click (`FU-TIMELINE-CLICK-SLOWED`):** a toggle works out again only what the changed cue
  touches, and the bars, the docked editor and the app bar redraw only for their own changes.
- **Page redraws:** on the FX, Scripts and Speed masters pages an inline open callback redraws every row when
  the page itself redraws. Found by reading in session 3.
- **Session replay:** 17 to 25 ms of a slowed click is Sentry recording it. Measure it, and ask Chris before
  changing what is recorded.
- **What sessions 4 to 7 leave:** each adds a line here for any budget it misses or slow path it finds and
  does not fix.
  - Session 4: a timeline edit's answer spends about 48 ms on its three reads, 22 of them planning Move in
    dark for the whole stack. With them a real save is 2.0× its dry run, against 1.5×.
  - Session 5: another window's read after a cue edit does the same work, Move in dark for the whole stack
    included.
  - Session 6: an edit that moves cues, or adds or renames a separator, still reads the script places and the show
    time map after its answer.
  - Session 7: a fixture's name, key or address rebuilds the rig, a role changes who is listed, and every window then reads the fixtures and their
    types again. The patch sheet draws a rename in 60 to 69 ms in a container where the palette sheet takes 34 to 38.
- **Budget:** 100 ms from click to drawn with the browser slowed four times, and still 50 ms at full speed.
- **Tests:** redraw counts for whatever is fixed.
- **Docs:** `frontend/docs/ui-kit.md` if a rule changes; `docs/observability-engineering.md` if replay does;
  the follow-up closed.
- **Checks:** `npm run check:quick`, or `npm run check` in full if the sheet kit changes.

**Measured** with `node scripts/ui-latency.mjs --dist <build>`, in one cloud container with 4 cores, *Sleeping Beauty* Act 1. *Before* is
`main` at `c5de4839`, and the two builds alternated on one desk running this session's code. Each column gives the three runs in
order, and each time is a run's median.

| Measure | Before | After |
|---|---|---|
| Timeline click to drawn | 35, 46, 35 ms | 18, 19, 19 ms |
| The same, browser slowed four times | 154, 146, 144 ms | 87, 79, 99 ms |
| Requests per toggle | 1, 1, 1 | 1, 1, 1 |
| A hung save to a warning | 1031, 1029, 1031 ms | 1021, 1021, 1030 ms |
| Script to select one Timeline cell | 38, 50, 32 ms | 33, 27, 38 ms |
| One edit as a dry run, and for real | 45 and 83, 44 and 85, 44 and 85 ms | 44 and 92, 43 and 84, 45 and 83 ms |
| Cue table: Enter to the new name drawn | 33, 33, 34 ms | 30, 33, 33 ms |
| Palette sheet: Enter to the new name drawn | 25, 30, 29 ms | 26, 20, 20 ms |
| Patch sheet: Enter to the new name drawn | 37, 39, 39 ms | 45, 39, 44 ms |
| Another Show window reloads, per cue edit | 0.03 MB in 1 request | 0.03 MB in 1 |

A toggle draws 139 components again where it drew 839, and the React work of a slowed click fell from 86 to 31 ms. The desk's
half is in both columns: with `main`'s desk, the same edits took 105 and 101 ms for real, against 46 and 43 dry.

**Each item:**

- **Real times:** none could close anything. The newest release, 1.11.4, is older than session 1, and Sentry holds no `edit.drawn`
  sample. No real slow device was tried: "slowed" is Chromium's own throttle.
- **The Timeline click:** fixed. Columns, cells, runs and predictions are kept against the cue they came from, a cell redraws only for its
  own part of the row (`SheetColumn.sameRow`), and the filters, the cue's verbs and the app bar no longer follow every
  save. The request starts once the edit is painted, which took the last 20 ms or so.
- **Page redraws:** fixed in the three sheets, so a page may pass any callback.
- **Session replay:** 13 to 19 ms of a slowed click (90 and 84 ms with it, 71 and 71 without). The budget is met with it on, and
  it already stops while a show runs, so what is recorded is unchanged.
- **Session 4's and 5's reads:** partly fixed. They run side by side, so another window's read takes 19 to 33 ms where it took 44 to 46.
  Move in dark is still planned for the whole stack, so the 1.5× is missed. The edit is on screen by then.
- **Session 6's reads:** closed with figures. After an edit that moves cues, the script places take 4 to 5 ms (6.5 KB) and
  the show time map 3 to 5 ms (0.6 KB). Both do depend on the order, so they are right to be read.
- **Session 7's reads:** closed with figures. The fixtures take 4 to 15 ms (431 KB) and their types 2 to 6 ms (349 KB), after the edit is
  drawn. The desk does rebuild the rig for a name, a key or an address. A patch rename draws in 39 to 45 ms, within
  the 50 ms of a Timeline click.

**Where the plan was wrong:**

- "A toggle works out again only what the changed cue touches" was the smaller part. Most of the redraws came from views reading the
  whole save state, which is a new object at each edit made and saved.
- Drawing less was not enough on its own: at 139 redraws the slowed click still took 100 to 104 ms. Starting the request in the click's own
  frame was the rest.
- The slow patch sheet of session 7 was that container. Here it draws in 37 to 45 ms on either build.

## 6. Migration

None. No stored data, sync format or schema changes. A change's id lives in memory with the history,
and is forgotten with it (P2). An older browser tab keeps working through a desk upgrade, because the old
messages stay.

## 7. Explicitly out of scope

- A different data library, or a local database in the browser.
- GO's own path and the surfaces, which are [`go-latency-plan.md`](../go-latency-plan.md)'s, and sync, which is [`sync-beside-show-plan.md`](../sync-beside-show-plan.md)'s.
- Moving the undo history out of the commit.
- Editing with no desk. Unsaved changes are held to survive a stall, not to work offline.
- The programmer's live values, which go over the WebSocket, and the cue editor's own drafting, which
  already draws at once. Its saves under the Timeline are in session 2.

## 8. Follow-ups

- Session 1 takes `AP-SHOW-GO-REFETCH`. Session 4 takes `FU-HISTORY-RESTAGE-COST`. Each session
  closes its own. Session 4 re-measured
  [`AP-EDIT-HOLDS-WRITER`](../followups.md#ap-edit-holds-writer), found its cause outside the journal, and left it open.
  [`go-latency-plan.md`](../go-latency-plan.md) session 3 has it.
- Session 3 missed the 100 ms budget with the browser slowed four times (151 to 201 ms).
  Session 8 took the rest and closed `FU-TIMELINE-CLICK-SLOWED`.
- Session 8 leaves [`FU-EDIT-ANSWER-DARK-PLAN`](../followups.md#fu-edit-answer-dark-plan): a real save is still 1.8 to 2.1×
  its dry run, most of the difference being Move in dark planned for the whole stack.
- The `AP-` items were held until the pantomime run is over. Merging a session changes no running desk;
  Chris chooses the release that carries it.

## 9. Verification

- **Session 1:** the Show view opens and follows GOs without a full cue list in the network log.
- **Session 2:** on Act 1's Timeline, five quick clicks draw as they are made and all save. With the
  desk's process paused, the view warns and then stops taking edits; resumed, nothing is lost or
  applied twice.
- **Session 3:** dragging a selection across the Timeline keeps up on Chris's laptop.
- **Session 4:** undo and redo of a cue, stack, palette and patch edit restore exactly what they did
  before.
- **Session 5:** an edit on one screen appears on a second, whose network log shows only that record.
- **Session 6:** a cue rename, a reorder and a new cue draw at once in the cue table.
- **Session 7:** the budgets table in §3, measured again, with every row met or its miss explained.
- **Session 8:** the slowed click is within 100 ms, or real devices are shown not to need it.
