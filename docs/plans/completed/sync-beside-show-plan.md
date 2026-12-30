# Sync beside a show: a run never darkens the stage, loses an edit or holds up a GO

> **Document status: DONE, 2026-12-29 — sessions 1–7 merged.** Planned 2026-12-25. Written from the design page Chris and Claude went through
> that day, agreed at its last question. Seven sessions, each one PR, each stacked on the one before while
> that one is unmerged, each run by `/next-session` (§5). The page and the record are in
> [`sync-beside-show-design/INDEX.md`](sync-beside-show-design/INDEX.md). The page has six sessions in the same order. Its fifth is
> two here, 5 and 6, since it was too much for one PR.
>
> This document is the engineering half. Where it and the page disagree, this plan wins.

## 1. Context

Auto-sync holds off while a show runs, because a run held the database's one write connection for 4.2 s in the
13 December 12:30 show. This plan takes `AP-SYNC-SHOW-SAFE` from
[`after-panto-plan.md`](../after-panto-plan.md#ap-sync-show-safe) §6, whose session 10 designed it, and ends by
lifting that hold.

Measuring found two faults worse than the wait. Both happen today with *Sync now*. Measured at `9fb889f3` on
*Sleeping Beauty* in a 4-core cloud container, Act 1 running, with a second desk's commits in a local repo.
`K/` is `src/main/kotlin/uk/me/cormack/lighting7`.

- **A pull takes the stage dark**, three times of three. The import (`ProjectImporter.replaceInTransaction`) deletes
  the show's records and inserts them again, so every one gets a new row id, and clears the playhead. The reload that
  follows carries the live cues by row id (`K/show/ShowCarry.kt`), so it finds none: `Cue stack not found: 5`. The levels
  fade out over 2 s, and the next GO starts Act 1 from its first cue. `ProjectReloadCarryTest` misses it because it
  reloads without an import.
- **A pull loses edits**: 56 of 102 new stacks saved while one ran were gone afterwards, and the run reported success.
  The import replaces the show with a tree worked out from a snapshot taken before them.
- **Each phase holds the writer**, and everything that writes waits behind it:

| Phase | When | Writer held |
|---|---|---|
| Export for the snapshot | every run, even with nothing new | 196 to 385 ms |
| Import | a pull or merge | 480 to 665 ms |
| `sync_state` rewritten, about 9,000 rows | after a push, pull or merge | 183 to 428 ms |
| `sync_state` and tombstones read | every run | 18 to 48 ms each |

Two things already in the desk do better. The same export on a read-only connection took 200 to 350 ms and never held the
writer. Undo's upsert (`K/history/RecordRestorer.kt`) put changed cues into the running show in one transaction: 24 to
42 ms for one, 30 to 45 for ten, 81 for a hundred, with no reload and Act 1 still on its cue.

## 2. Decisions

Agreed with Chris, 2026-12-25.

| # | Decision |
|---|---|
| D1 | **Another desk's changes wait for the end of the show**, with a count on screen. This desk's own changes still go out. Taking them in as they arrive, and never auto-syncing in a show, were declined. |
| D2 | **Sync now sends at once, and asks only if changes are waiting.** It names them and what would move on stage, and offers *Take them now* or *After the show*. Always warning, and never asking, were declined. |
| D3 | **An edit saved during a sync is kept.** The run notices it and works the merge out again. The same record changed on both desks is a conflict, as now. Locking editing was declined. |
| D4 | **While a show runs, a sync holds the writer for at most 50 ms**, or 100 ms for changes taken by hand. Read in the cloud container. 20 ms, and no figure, were declined. |
| D5 | **Changes that reload the fixtures never come in by themselves during a show.** *Take them now* allows them, and names the fixtures. Making them always wait was declined. |
| D6 | **The last session lifts the hold on auto-sync**, once the GO latency harness shows GOs beside a sync as quick as GOs without one. A setting, and a hall check first, were declined. |
| D7 | **A pull is all or nothing**: one transaction, so a desk that stops part way has the show as it was. Splitting the import was rejected, since it could leave half a pull. |
| D8 | **The show ends when someone presses Stop on it**, or after 30 minutes with no stack running if nobody does. A restart or a gap between acts does not end it. A long interval with nothing running could. Only Stop, and a minute with nothing running, were declined. |

This plan's own, settled in writing it and not asked:

- **P1. A show is on from the first cue stack that starts until D8 ends it**, and that is what *while a show runs* means
  here. The hold on auto-sync, until session 7 removed it, saw only stacks running now, so it is not the test. The desk saves that a
  show is on, on this machine only, so a restart keeps it, and the 30 minutes then start again. Stop ends it even if a
  stack started outside the show still runs. Waiting changes come in at the end with auto-sync off too, since *After the
  show* promised it.
- **P2. While a show runs, incoming changes wait for every project on the desk**, not only the one on stage, because all
  share the writer.
- **P3. A conflict stops this desk's changes going out.** It opens a conflict session as now, and
  nothing is sent until it is resolved. Applying the resolution during a show is taking changes by hand, so it says the
  same things first and has the same limit.
- **P4. Sending without taking merges aside.** The run commits the merge and pushes it, and leaves this desk's branch
  and database where they were. The next run sees the remote ahead and works the waiting changes out again, so nothing
  new is stored. `sync_state` moves on for the records this desk sent and not for those waiting. Otherwise a second edit
  to a sent record would read as a conflict with this desk's own push. The import is what stops a broken merge being
  pushed today, and here it has not run, so the merged tree is checked by the import's rules first, without holding the
  writer: in a scratch database, for one. A merge that would not import is not pushed, and the run fails as it does now.
- **P5. Some pulls cannot go in record by record**: an older format's tree, a new venue pin, a venue's version, a record
  the upsert refuses. They use the whole import and a reload, which session 1 makes safe. During a show they count as
  D5's: they wait, and *Take them now* says the whole show will reload and that a GO may wait behind it. This is the one
  exception to D4's 100 ms.
- **P6. A large set taken by hand may pass 100 ms**, since the time grows with the number of records. Session 6 finds
  the size where it does, and the dialog says above it that a GO may wait.
- **P7. A run that keeps finding new edits gives up cleanly** after three tries. A try that meets an edit leaves the
  database and git's HEAD where they were before it. The run says the show is being edited, and leaves the changes
  waiting for the next run.
- **P8. A pull is not an undo step, and no longer clears the history** when it goes in record by record.
- **P9. Sync reads on a connection of its own**, neither the screens' four nor a GO's, so it stands in front of neither.
- **P10. A restored snapshot stays as it is**: an admin's own act with its own review. It gains session 1's
  fix, and the sync it runs first is a sync by hand.
- **P11. Run records are neither counted nor listed** among waiting changes. They come in with the rest.
- **P12. A venue's new versions wait as records do**, and are counted as one change each. Publishing during a show still
  sends. It reads from the repo's tags whether its number is taken, since the version that took it may be waiting, and
  says so. Making its own version holds the writer as it does today, being an act by hand.

## 3. The targets

| Figure, while a show runs | Now | Target | Session |
|---|---|---|---|
| Live stacks and playhead after a pull | none, 3 of 3 | as before it | 1 |
| Edits lost in a pull | 56 of 102 | none | 2 |
| Longest writer hold, nothing new or a push | 428 ms | 50 ms | 3 |
| Longest writer hold, changes taken by hand | 665 ms | 100 ms (P5, P6) | 4 |
| Changes auto-sync brings in | all of them | none until the show ends (D8) | 5, 6 |
| GOs beside a sync | worst 662 ms | each p95 within 10 ms of GOs without one | 7 |

Sessions 1 to 6 read theirs with tests and a run on a copy of *Sleeping Beauty*, and need no harness. Session 7 reads the last on
the harness, over three runs, and the hold figures again. The 10 ms is what the harness itself is held to between two
runs of one build.

## 4. Meeting other plans

- **[GO latency](go-latency-plan.md)** session 1 builds the harness, with a sync scenario; its session 3 takes a GO's
  reads off the writer. Session 7 here needs both, and adds to the sync scenario. What its D4 leaves waiting on the
  writer (crossing stacks, starting and stopping, the show's go-to, any edit) waits at most 50 ms for a sync once this
  plan is done.
- **Read connections:** its session 3 and session 3 here each add a small pool beside the screens'. Whichever lands second
  uses the first's way of making one.
- **Reloads:** its P8 and P9 warm the desk and rebuild the undo history after a reload. A pull that
  reloads nothing and keeps the history (session 4) needs neither.
- **[UI latency](ui-latency-plan.md) session 4** shortens an edit's own commit. It does not touch sync.
- **Plans that add a synced table or field** add it to the exporter, importer and undo's restore, as they do now, and a
  pull then carries it.

## 5. Implementation: seven sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the previous
session's branch while that PR is open (on `main` once merged), records the previous session's PR and head
SHA in the table below, and hands the session to `/verified-ship`. A session ends with its checks green
(§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written, and its row marked *in review* with
its branch. A session's PR is titled *Sync beside a show: session N — title*. Never merge a later session's PR
before an earlier one.

The hold on auto-sync stays until session 7. No session syncs with a real show's repo: each uses a local one it makes.
A session that misses its target records the figure here and asks Chris before going further than its scope.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | A reload finds what was running | merged | `claude/nice-gauss-qsrrux` | [#634](https://github.com/cjcormack/lighting7/pull/634) | 87929ca0 |
| 2 | An edit during a sync is kept | merged | `claude/modest-rubin-xt9vmv` | [#635](https://github.com/cjcormack/lighting7/pull/635) | 058b6e01 |
| 3 | Reading off the write connection | merged | `claude/sleepy-hypatia-0whx46` | [#638](https://github.com/cjcormack/lighting7/pull/638) | 46a0a3b8 |
| 4 | Pull only what changed | merged | `claude/nifty-pasteur-i3wo7n` | [#639](https://github.com/cjcormack/lighting7/pull/639) | 39aef6a7 |
| 5 | Sending without taking | merged | `claude/relaxed-ramanujan-3ek3ei` | [#640](https://github.com/cjcormack/lighting7/pull/640) | 4768960e |
| 6 | Changes that wait | merged | `t3/sync-beside-show-session-6-changes-that` | [#643](https://github.com/cjcormack/lighting7/pull/643) | 11f548a6 |
| 7 | Auto-sync during a show | merged | `t3/sync-beside-show-session-7-auto-sync` | [#648](https://github.com/cjcormack/lighting7/pull/648) | 7aab1fb7 |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — A reload finds what was running

**Moves:** the live stacks after a pull. Useful alone: *Sync now* during a show stops darkening the stage.

- **Reproduce first:** a test that pulls a change into a running show through the engine and finds no live stack.
- **A replaced record keeps its row id.** The import looks each record up by its uuid and gives it the id it had, as undo
  does; only a new record takes a new one. Everything that names a record by row id then still finds it: the live
  cues, the standbys, loose holds, playback levels, the programmer's layers and the selection.
- **The playhead stays** where it was when its stack survives, and clears when the pull deletes that stack.
- **Every caller gains:** a pull, a merge, an applied conflict, a restored snapshot and a venue's Discard share the
  import. An applied conflict and a restore are expected to go dark today but were not tried, so each is tested here.
- **Tests:** each caller with a running stack, a standby, a loose hold and a playback level, all there afterwards at the
  same levels with no frame at zero; a pull that deletes the live cue, and one that deletes its stack; the import's
  existing round trips; a first import and a clone still taking new ids.
- **Docs:** `docs/dmx-engineering.md` §"Handing the rig from one show to the next" and `docs/sync-engineering.md`
  §"Remote sync" and §"Restoring a snapshot", whose notes of this fault go; `docs/key-concepts.md` §"DMX Control", the same.
- **Checks:** `sync.*`, `state.*`, `show.*`, `venue.*` and `history.*`.

Found in doing it:

- **An applied conflict, a restore and a Discard did go dark.** `ImportDuringShowTest` fails for all five callers without
  the kept ids.
- **Playback levels and the selection are not held by row id**, but by fixture or group key and attribute, so they came
  through a pull before this. The tests hold them all the same.
- **A row with a kept id is inserted on its own.** Exposed inserts a table's pending rows as one batch and works their
  ids out on SQLite by counting back from the last. Where kept ids have a gap, a cue or an entry was then written
  under the wrong parent. Undo's restore, which session 4 builds on, inserts with kept ids too and shares the fix.
- **Clearing the playhead strands what it left on stage.** A stack held for the playhead's next GO now comes back by its
  kept id, but that GO never comes once the pull has cleared the playhead. `Show.resume` leaves it stopped then, and it fades out.

### Session 2 — An edit during a sync is kept

**Moves:** edits lost in a pull, to none.

- **Reproduce first:** a write between the snapshot and the import, on each path, lost today.
- **The import checks for writes since the run's snapshot**, inside its own transaction, and stops before changing
  anything if there are any. A snapshot restore already does this (`WriteLanded` in `K/sync/SnapshotRestore.kt`), by
  exporting the show again. The session looks for a cheaper check, since that export is on the writer.
- **Then the run starts again** from a new snapshot, up to three tries (P7). The edit is then this desk's own change: it
  merges, or it is a conflict (D3).
- **Every path that imports:** a fast-forward, a merge, a merge retried after a rejected push, and an applied conflict.
  A venue's draft replaced by a pull is included.
- **Git moves after the import, on every path.** A fast-forward imports from a scratch copy and then moves HEAD. A
  merge, its retry and an applied conflict move HEAD to the other desk's commit first, so a run that then stopped would
  leave the old show on top of it, and the next snapshot would send that back as this desk's work. They import from a
  scratch copy too.
- **An applied conflict** checks for edits since its session opened, and starts again if it finds one. A resolution
  stands while its record is as it was then on both desks. A record edited since is asked about again, whichever side
  was chosen.
- **A run record written by a GO is not an edit.** `show_runs` syncs, and a recorded show marks it as cues go, so
  counting it would use up the three tries. The check leaves out `RecordFolders.LOGS`, as a snapshot restore's does, and
  the import keeps a run record this desk has changed since the snapshot. If the pull changes that one too, the run
  starts again, as for an edit.
- **A write the desk makes itself** (the debounced tempo) counts as an edit. The playhead and other state that is not
  synced does not, or a GO would restart every run.
- **Tests:** an edit, an add and a delete landing during each path, each kept; the same record on both desks opening a
  conflict; edits on every try giving up, and the next sync sending no revert, on each path; a desk stopped between
  import and HEAD; an edit to a record already resolved as the other desk's; GOs in a recorded show during a run,
  neither restarting it nor losing a mark.
- **Docs:** `docs/sync-engineering.md` §"Remote sync", the run's steps, a merge's and an applied conflict's, and the new
  refusal; `docs/api-reference.md` if it has a code.
- **Checks:** `sync.*`, `venue.*` and `routes.*`.

Found in doing it:

- **The cheaper check is a count of table writes.** `history/TableWrites.kt` says which tables have been written since
  the run began, and only their folders are exported. A run nothing was written during exports nothing.
- **A try that gives up leaves its snapshot commit.** P7 has HEAD where it was before the try. What the code keeps
  is that HEAD never takes the other desk's commit. The commits of this desk's own edits stay, as after any failed run.
- **A retry after a rejected push snapshots again.** Its merge is in the database by then, so edits since are on top of
  that. `sync_state` moves to the remote tip the merge took in, or a record the peer changed twice would read as changed here.
- **An applied conflict merges with the other desk's current commit.** It worked its merge out against the commit its
  session opened at, then laid it over the newest one, so a record pushed between the two could be lost.
- **A pull into a venue's draft had the guard, with a gap.** It judged the draft clean and then read what to compare
  with, so an edit between the two was taken for the clean draft. The two are now the other way round. The speed
  masters stay outside the check: a tempo is not the hall's, and any pull into a clean draft replaces it.

### Session 3 — Reading off the write connection

**Moves:** the longest hold of a run with nothing to take, to 50 ms.

- **The export, the tombstones and `sync_state` are read on a read-only connection** (P9), the export in one transaction
  there so the snapshot is of one moment. Each is checked for a hidden write first.
- **`sync_state` is written as what changed.** A run writes only the rows whose hash, tombstone or sync commit differs in
  a way a later diff reads. A first sync still writes them all.
- **Rows left alone keep the commit they were last synced at**, and `readSyncStateMeta` reads old formats by that commit. The
  session checks that a row kept from an older format still diffs as unchanged.
- **Session 2's check still holds** with the snapshot read elsewhere: a write that commits after the read is seen.
- **The hold, reported:** a `sync.run` trace gains the longest time each phase held the writer, which session 7 and the
  hall both read.
- **Tests:** a snapshot while the writer is held; the writer never held over the limit by a run with nothing new, counted
  as connection use rather than time; a `sync_state` after each outcome equal to what the full rewrite would leave; the
  pool closed on quit with no `-wal` left.
- **Docs:** `docs/database-engineering.md` (the pools), `docs/sync-engineering.md` (what holds the writer),
  `docs/observability-engineering.md` (the trace).
- **Checks:** the full `./gradlew test` locally, since the lane reaches across packages.

Found in doing it:

- **Nothing the reads touch writes.** The export was taken on the read-only connection for a full fixture project and
  matched the writer's, file for file.
- **"Nothing new" needs a mark of its own.** Rows now keep different commits, so a run no longer asks whether they all
  name HEAD. It asks whether `sync_configs.lastSyncedSha` is HEAD and there are rows. Only a run that finds this desk
  and the remote equal asks: a push, pull or merge compares every row. A pull-only desk on an empty remote used to
  record its own HEAD there with nothing agreed, and now records nothing.
- **A row is also written when the repo has lost its commit**, as in a working tree made again. Left alone, an
  older format's row would have nothing to be read from.
- **A venue version's export moved too**, being the same read, and a venue pull's reads of the draft. A version coming in is timed as `import`.
- **The import's own check still exports on the writer** the folders written since the snapshot. It runs only when there
  were such writes, and is session 4's to narrow.
- **A project's first sync can pass the limit.** It writes every `sync_state` row in one transaction: 37 to 81 ms for
  *Sleeping Beauty*'s 9,245. In parts, a stop half way would leave records with no base, which the next run reads as
  conflicts. A project added from its repo has its rows from the import, so its first sync doesn't do this.

The longest single hold, on a copy of *Sleeping Beauty* (139 cues) syncing with a local repo in the cloud container:

| Run | Before | After |
|---|---|---|
| Nothing new, 10 runs before and 15 after | 132 to 278 ms | 1 to 11 ms |
| A push of 1 cue, 8 runs | 242 to 375 ms | 1 to 5 ms |
| A push of 100 cues, 3 runs | 242 to 299 ms | 2 ms |

The container was busier for the runs before, and for 5 of the 15 after, which include the 11 ms.

### Session 4 — Pull only what changed

**Moves:** the hold of changes taken by hand, to 100 ms. A pull stops reloading the show.

- **A pull or merge puts in only the records that differ**, adds and deletes included, through undo's restore
  (`ProjectImporter.restore` and `KindEffects`), in one transaction. No show is rebuilt, unless a rig record needs the
  fixtures rebuilt as its own edit would.
- **What undo's path lacks today:** run records (`SHOW_RUNS`), which it does not restore; the cue number clashes a pull
  resolves; PDFs and scene images, which are fetched as now.
- **The undo history stays** (P8). A pull is an untracked write, and today one that adds or deletes a record
  clears the history, so the rebase learns to take a pull's.
- **A cue that is live and changed by the pull** behaves as one changed by undo or by hand: it is marked edited since its GO.
- **What cannot go in this way** takes the whole import and a reload (P5).
- **Session 2's check narrows** to the records the pull touches, so an edit elsewhere in the show no longer restarts a run.
  Such an edit is still in the database, and goes out with the next snapshot.
- **Tests:** for every synced folder, a pull that adds, changes and deletes a record leaves the same project as the
  whole import would; the show not rebuilt, the playhead and levels unmoved; a changed address rebuilding the fixtures;
  a refused record falling back; ⌘Z after a pull taking back the operator's last edit and never the pull; a failure part
  way leaving everything as it was.
- **Docs:** `docs/sync-engineering.md` §"Remote sync"; `docs/undo-engineering.md` §"Untracked writes" and §"Clear points";
  `docs/dmx-engineering.md`, which lists what reloads.
- **Checks:** the full `./gradlew test` locally; the hold for 1, 10 and 100 changed cues on *Sleeping Beauty*, recorded
  here.

Found in doing it:

- **Undo's restore lacked more than the list above.** It did not write the curtain time or interval length, and it took
  a live entry off its stack before a refusal could still roll back. A pull lets go of entries only once nothing can refuse it.
- **More takes the whole import than P5 lists.** Also: a record the tree keeps that names one it takes away; a row the
  import's own passes would change or refuse; a project that is not a show, or whose origin moved. After writing, each
  record is read back and compared with the tree, and a difference is a refusal.
- **A clashing cue number brings its rival with it**, or the pull would settle the clash by whichever entry changed.
- **Some of the operator's edits leave the undo history.** A record the pull adds or takes away, or whose rows both
  changed, leaves every entry that held it, since no undo of it could keep the pull's. The rest stay.
- **An edit that adds a record naming one the pull takes away** restarts the run too, though the pull doesn't touch it.
- **A live light whose address a pull changes goes dark at its new address until its cue's next GO**, unless the pull
  changes that cue too. The fixtures rebuild as for the address edited by hand, which does the same; the reload used
  to bring the light up there.
- **A pulled tempo retunes the running clock only if no stack is running**, the operator's choice (2026-12-27). While
  one runs, the tempo applies at the next load. A tap is saved as the tempo, so a retune would bring another desk's
  tap into the show.
- **The reload also did what `KindEffects` did not**: it compiled a pulled trigger's script before the first GO, and
  registered a pulled FX definition before a held pad used it. A pull now does both.
- **An entry moved to another stack leaves its old one as a removed entry does**, detached and its standby dropped.
  Undo lacked this too.

The longest single hold, on a copy of *Sleeping Beauty* with a cue live, syncing with a local repo in the cloud
container. Each changed cue has a new note and one changed level row's order. It is the `import` phase every time.
*Whole import* is the same pull from a desk one format behind, which also reloads the show; it has two runs a size.

| Changed cues | Record by record | Whole import |
|---|---|---|
| 1 (8 runs) | 24 to 64 ms | 1,595 to 1,599 ms |
| 10 (7 runs) | 44 to 95 ms | 1,347 to 2,277 ms |
| 100 (7 runs) | 217 to 419 ms | 1,245 to 1,597 ms |

**100 cues at once passes the 100 ms limit**, which P6 allows for a large set.

### Session 5 — Sending without taking

**Moves:** what another desk's changes do to a running show, to nothing. Useful alone: *Sync now* during a show sends this desk's
work and leaves the rest for a sync after it.

- **Whether a show is on** (D8, P1): the rule, and what the desk saves of it, with one place that answers.
- **A run while a show is on sends and does not take** (D1, P2, P4). With both sides changed it merges aside, checks the
  merge would import, and pushes. A conflict opens its session (P3).
- **The merge's PDFs and images** come from the merged tree's own records, not from this desk's database, which does not
  yet have the other desk's (P4).
- **A venue's repo the same** (P12): `VenueRepoSync.exchangeIn` imports every new version before it pushes this desk's,
  and publishing runs it too. While a show is on, both push and leave the new versions waiting.
- **The server decides, not the screen.** A run asked for by any door sends without taking, and its answer says what is
  waiting. Taking during a show needs its own explicit request, which has no button until session 6.
- **Tests:** a run with changes each side while a stack runs, sent and not taken, then the same record edited again and
  sent with no conflict; two runs in a row; a third desk pulling the merge; a Look deleted here while the other desk
  adds a layer using it, which is not pushed; the other desk's new prompt-book PDF and scene image still in the pushed
  tree; a venue version waiting while this desk's goes out, and a publish refused for a number that is waiting; a show
  still on between two stacks, after a restart and at 29 quiet minutes, and over at Stop and at 30.
- **Docs:** `docs/sync-engineering.md` (a section on changes that wait, and the venue exchange), `docs/api-reference.md`.
- **Checks:** `sync.*`, `venue.*`, `show.*`, `state.*` and `routes.*`.

Found in doing it:

- **`sync_state` moves to this desk's own commit, not the merge.** Every record there is on the remote now, or waits and is
  still what the two last agreed. `lastSyncedSha` is that commit too: with the merge's, a crash between a later take's import
  and its bookkeeping would look finished.
- **A send whose answer is lost** would have made a conflict of the record edited again. The next run sees the two desks agree
  further on than `lastSyncedSha`, catches the rows up, and takes its snapshot again so a deletion is marked.
- **The merge is checked by the real import**, in a copy of the database, and its PDF and images are read from that copy.
- **A show can start while a run is under way.** The import asks again inside its transaction, and the run starts again and waits.
- **A reload is not a start.** It GOes the running stacks again, which would have begun a show that Stop had ended.
- **A restored snapshot's own two syncs take**, as an applied conflict does (P10). The first takes what waits, and the review
  is then worked out again, so it covers every desk's changes. If it no longer matches the one the admin accepted, the
  restore is refused and the changes it took stay in the running show.
- **A curtain time, interval length, *In production* or venue pin changed on both desks stays this desk's** in a merge made
  aside. The remote's used to stand, but here it waits unseen.
- **A cloud move is refused while changes wait**: this desk's history is not then the old remote's.
- **A show another desk re-pins to a waiting venue version stops sending**: the run is refused `VENUE_MISSING`, as for any
  version the desk lacks, until the version is in. Session 6's venues-before-shows order ends it at the show's end.
- **The *Sync now* toast** says the desk's sentence when something waits. It said *Already in sync*.

### Session 6 — Changes that wait

**Moves:** what waits, onto the screen and into the show at its end.

- **The count:** *3 changes waiting from Office desk*, on the Sync tab and the show's home, with *They come in when the
  show stops. Your own changes are still being sent.* It is counted again after each run and after a restart. Until
  session 7, only *Sync now* finds changes while a stack runs.
- **The end of the show** (D8): the waiting changes come in as an ordinary run, put off if a stack starts first. Venues
  go before shows, so a new pin finds its version.
- **Sync now** (D2, D5): sends, then opens the dialog if changes are waiting. It lists each record and what it is, what
  would move on stage and the fixtures that would reload. *Take them now* re-checks what is waiting, and asks again if
  it has changed.
- **What would move** starts from `RecordRestorer.movesFor`, as undo's confirm does. That names fixture reloads, parks,
  and Looks and palettes in use. It does not name a deletion, so this session adds a running stack that would stop and a
  held cue that would go.
- **Applying a conflict** during a show says the same things first (P3).
- **Tests:** the changes arriving at Stop and after 30 quiet minutes, with auto-sync on and off, and not between two
  stacks or after a restart; a restart with changes waiting; the dialog with and without moves and fixtures; a pull that
  deletes the running stack, and one that deletes a held cue, each named; a venue version taken by hand; a set that
  changed while the dialog was open.
- **Docs:** `docs/sync-engineering.md`, `docs/api-reference.md`, `frontend/docs/ui-shell.md`; a `manual-validation.md`
  row for two desks.
- **Checks:** `sync.*`, `history.*`, `routes.*` and `plugins.*`; `npm run check:quick`; the dialog and the count looked
  at in a browser, at desk and phone widths.

Found in doing it:

- **P6's size is 10 records**, from session 4's table: 10 changed cues took 44 to 95 ms, 100 took 217 to 419 ms. It was
  not measured again. Above 10, or for a whole import, the dialog says a GO may wait.
- **What waits is read from git alone**: what the remote changed since the merge base that HEAD does not already hold.
  Nothing is stored, so a restart counts it again from the two shas.
- **The token is a hash of the waiting records and their hashes**, and a take sent with it is refused `WAITING_CHANGED`
  if the set moved, so *Take them now* asks again rather than taking what nobody saw.
- **Undo's confirm names deletions now too.** The running stack and held cue are added in `RecordRestorer.movesOf`,
  which undo shares, and they come first.
- **Whether a take would be the whole import is worked out against the merge the take would make**: HEAD's tree with
  each file the remote changed since the merge base as the remote has it, so this desk's unsent commits do not count. A
  record both desks changed is taken as the remote has it, so a conflict's choice can still differ from the review.
- **Applying a resolved conflict does not always take.** During a show it is refused `WAITING_UNCONFIRMED` until it is
  sent with `take=true`, which the conflict panel sends from the same review as *Take them now*, held to its token.
- **The count is worked out again whenever the sync lock is let go**, not only after a run: an apply, a restore and a
  bring-back move HEAD too. One project's counts run one at a time.
- **A failed run at the show's end is owed, not dropped**: the count stands with the show off and the run is tried again
  every two minutes until one succeeds.
- **A stack entry is counted as its stack's change** (or its cue's, when the cue changed too), since an entry alone is
  not something the operator knows as a change.

### Session 7 — Auto-sync during a show

**Needs:** cjcormack/lighting7 docs/plans/completed/go-latency-plan.md session 1 merged
**Needs:** cjcormack/lighting7 docs/plans/completed/go-latency-plan.md session 3 merged

**Moves:** GOs beside a sync, to those without one.

- **Extend the harness first.** Its sync scenario makes a manual sync with nothing new and one with a change to import,
  which no longer imports during a show. This session gives it a push, changes waiting on the other side, changes taken
  by hand through session 5's request, auto-sync at its shortest interval, and a venue's repo.
- **Then measure** each on this session's base. GOs, crossings between stacks and edits are read inside and outside each run.
- **Then auto-sync** the same way, in a build with the hold off.
- **If every figure in §3 is met, remove the hold** (D6): `showRunning()` no longer refuses a tick, and the
  `AUTO_SYNC_SKIPPED` row it wrote goes. A run then sends and does not take, by session 5.
- **If one is missed, the hold stays.** The figure is recorded here, and Chris decides what follows.
- **A venue's sync** has not been measured before. If only that misses, venues alone stay held, and this plan says so.
- **Tests:** a tick during a show sends an edit and takes nothing; a nudge from the cloud the same; the cloud down or
  hung during a show leaving GOs untouched, by the show-safety rules in `docs/cloud-engineering.md`; the new scenarios
  on a small show.
- **Docs:** `docs/sync-engineering.md` §"Auto-sync (Phase 8)", whose pointer to this plan goes;
  `docs/testing-engineering.md`, the harness's new scenarios; the Completed row for `AP-SYNC-SHOW-SAFE` in
  [`followups.md`](../followups.md); a `manual-validation.md` row for the hall PC (§6).
- **Checks:** `sync.*`, `state.*` and `cloud.*`; the harness's sync and warm scenarios. It is the plan's last session:
  after its PR, `/next-session` §8 closes the plan.

Measured on a copy of *Sleeping Beauty* on an M-series Mac, three runs of each, with bare repos on the same disk for the
cloud's. Every figure in §3 is met, the venue's too, so the hold is gone. D4's hold limits are for the cloud container,
so these holds are not that reading: sessions 3 and 4 have it (at most 11 ms with nothing new, 5 ms for a push of 1 cue,
95 ms for 10 cues taken). The first two rows are this session's base (cd0a1c24), the
third a build with the hold off.

| p95 during a sync / outside one | GO | Cue edit | Show's go-to |
|---|---|---|---|
| The show by hand: an edit sent, nothing new, changes left waiting, 1 and 10 taken (84 syncs) | 51.1 / 55.5 ms | 12.6 / 15.2 ms | 2.7 / 4.8 ms |
| Its venue by hand: nothing new, a version left waiting, a version taken (216) | 57.6 / 57.5 ms | 20.6 / 12.9 ms | 7.5 / 4.8 ms |
| Both on auto-sync at one minute, ten minutes a run (54) | 53.0 / 57.4 ms | 6.0 / 13.5 ms | 2.8 / 4.8 ms |

The most any single run's p95 rose during a sync was 8.1 ms, a cue edit's beside the venue.

| Longest writer hold | Measured | Target |
|---|---|---|
| Nothing new, a push, or changes left waiting, by hand | 2.6 ms, a venue's 3.8 ms | 50 ms |
| An auto-sync tick | 0.8 ms | 50 ms |
| 1 or 10 cues taken by hand | 16.4 ms | 100 ms |
| A venue version taken by hand | 67.7 ms | none (P5) |

- **Auto-sync took nothing**: the show's 27 ticks all pushed, and what the other desk had pushed to each repo was waiting
  at the end of every run. The venue's 27 found nothing to send and lasted 70 ms, too short for a GO to fall in, so its row
  by hand is what says a GO is as quick beside one.
- **A warm GO** has a p95 of 52.3 ms on the base and 53.1 ms with the hold off.
- **The show's first push** still holds the writer longer, 99 to 124 ms here, as session 3 found; the venue's held it 1.7 ms.
- **The cloud is not in these figures.** A sync with it waits longer on the network, without the writer, which a test
  checks by making an edit with the cloud hung. The hall PC's run-through (§6) is the check with the real one.

Found in doing it:

- **The harness's probe faded.** A cue row's own fade of 0 means none is set, so the probe crossfaded with its cue, and a GO pressed
  during the last one's fade was timed to that fade's next frame: about 6% read under 1 ms. A GO is now timed to
  the probe's first move towards its own cue's value.
- **A take was measured as a whole import.** The harness's change put `notes` on a busk page, which has no such field.
  It now changes a cue, so a take is record by record, as a desk's edit is.
- **The harness missed sync runs.** The desk lists only its last 64, and a venue run makes more. The harness now reads them
  every 10 s; the venue's figures are from three runs taken again after that.
- **The desk's sync runs now name their project** in `GET /perf/desk`, to tell the venue's ticks from the show's.

## 6. Verification

- **Session 1:** with a cue up, *Sync now* pulls another desk's change and the stage holds.
- **Session 2:** edits made on one desk while it pulls are all there afterwards, and reach the other.
- **Session 4:** a pulled cue change shows in the cue list with nothing on stage moving.
- **Sessions 5 and 6:** two desks edit through an act and an interval. Each sends, the one running the show counts the
  other's changes, and they arrive when Stop is pressed.
- **Session 7**, on the hall PC with the cloud, once: a run-through with auto-sync on at one minute, then the longest hold in
  `sync.run` and the slowest GO in `cue.go`, recorded beside §3's figures.

## 7. Explicitly out of scope

- **Taking other desks' changes in during a show by themselves** (D1).
- **A shorter cue edit**, which is UI latency session 4's.
- **Holds that are not sync's**: move in dark's plan and the undo history's rebuild, which are GO latency's.
- **Making the whole import faster.** It stays for a first import, a restore and P5's cases.
