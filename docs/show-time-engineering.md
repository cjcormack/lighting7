# Show time

A show's timing, from Start through its acts and interval to Down, and the record of each evening it
ran: the **runs**. The plan is [`plans/show-time-plan.md`](plans/show-time-plan.md); its D-numbers are
cited below. Session 1 landed the record, its sync and its REST; nothing writes a run yet but the routes
and the tests.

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
- **A pull** (`replaceFromWorkingTree`) still replaces runs from the tree: runs sync.
- **A clone** deletes `showRuns/` from its staging export before the uuid remap, so a clone is a new
  show with no runs; it keeps the show settings.

## REST

`routes/projectShowRuns.kt`; every endpoint and what it refuses is in `docs/api-reference.md`
§"Show Time Endpoints". Runs are listed newest first and read, changed (type, show report, booked
curtain) and deleted by uuid, the delete admin only (D16). Every run write sends
`showRuns.changed {projectId}` through `FixturesChangeListener.showRunsChanged`; a settings write sends
`projectDetailsChanged`. There is no inbound frame.
