# Show Engineering Documentation

This document describes the Show system — how a project organises its performance as an ordered list of cue stacks. **A project IS a show**: there is no separate ShowSession concept. Show entries belong directly to the project.

## Overview

A **project** owns the show — an ordered list of cue stacks and section markers in performance order. It provides:
- **Ordered entries** — cue stacks and section markers in performance order
- **The playhead** — which stack of the running order the show's GO acts on (`DaoProject.activeStackId`)
- **Navigation** — activate, advance (FORWARD/BACKWARD), go-to, deactivate

Key behaviours:
- The show is **active** when `activeStackId` is non-null. Activating sets it; deactivating clears it.
- `/activate` picks the first stack of the running order, sets `activeStackId`, and starts it.
- `/deactivate` clears `activeStackId` and stops the playhead's stack, and any stack a go-to left on stage.
- `advance` and `go-to` only target stacks in the running order (separators and busk stacks are skipped or refused).
- `go-to` takes a cue and a mode (hall notes D11): `STANDBY` moves the playhead without firing, the stack it left keeping the stage until the next GO.
- `deactivatePrevious` defaults to `true` on advance: the previous stack is held, then let go by the new stack's first GO (§"Advance Flow"); `false` leaves it running.
- Activation delegates to `CueStackManager` for the actual cue stack lifecycle.
- Repeat `/activate` on an already-active show is a no-op (no cue stack reset) — the running show is not disrupted.

## Data Model

### Database Tables

```
projects
├── id (auto-increment PK)
├── name (varchar 50, unique)
├── description (varchar 255, nullable)
├── is_current (bool)
└── active_entry_id (integer, nullable — deferrable FK → show_entries)

show_entries
├── id (auto-increment PK)
├── project_id (FK → projects, ON DELETE CASCADE)
├── cue_stack_id (nullable FK → cue_stacks, ON DELETE SET NULL)
├── entry_type (varchar 20, default "STACK" — STACK or MARKER)
├── sort_order (integer)
└── label (varchar 255, nullable)
```

### Key Design Decisions

- **Circular FK** — `projects.active_entry_id` references `show_entries.id` while entries reference `projects`. Resolved with a `DEFERRABLE INITIALLY DEFERRED` constraint added via manual SQL in `State.kt` (`migrateProjectActiveEntryFk`).
- **Nullable `cue_stack_id`** — MARKER entries have no associated cue stack.
- **`active_entry_id` is explicit** — not derived from runtime state, survives server restart.
- **No "is active" flag** — when `active_entry_id` is non-null, the show is running. There is at most one active show per project (because there is only one show per project).

### Entry Types

- **STACK** — references a cue stack; can be activated/navigated.
- **MARKER** — inert section divider (e.g. "15 min interval"); invisible to advance/go-to.

## REST API

All endpoints under `/api/rest/projects/{projectId}/show`.

| Method | Endpoint | Description |
|--------|----------|-------------|
| GET    | `/`                  | Get the show state with entries |
| POST   | `/add-stack`         | `{ cueStackId, sortOrder?, label? }` |
| POST   | `/add-marker`        | `{ label, sortOrder? }` |
| PUT    | `/entries/{entryId}` | Update label/sortOrder |
| DELETE | `/entries/{entryId}` | Remove entry |
| POST   | `/reorder`           | `{ entryIds: [3, 1, 5] }` |
| POST   | `/activate`          | Start the first stack of the running order |
| POST   | `/deactivate`        | Stop the playhead's stack, and any stack a go-to left on stage |
| POST   | `/advance`           | `{ direction, deactivatePrevious? }` — skips separators and busk stacks |
| POST   | `/go-to`             | `{ stackId, entryId?, mode? }` — `FIRE` (default) or `STANDBY`; 400 for a separator or a marker entry, 404 `CUE_NOT_IN_STACK`, 409 `CUE_STACK_NOT_IN_SHOW` for a busk stack |

### DTOs

- `ShowDetails` — projectId, **activeEntryId**, entries, canEdit
- `ShowEntryDto` — id, entryType, sortOrder, label, cueStackId, cueStackName
- `ShowActivateResponse` — projectId, activeEntryId, activatedStackId, activatedStackName
- `AddStackToShowRequest` — cueStackId, sortOrder?, label?
- `AddMarkerToShowRequest` — label, sortOrder?
- `UpdateShowEntryRequest` — label?, sortOrder?
- `ReorderEntriesRequest` — entryIds: List<Int>
- `AdvanceShowRequest` — direction ("FORWARD"|"BACKWARD"), deactivatePrevious? (default true)
- `GoToStackRequest` — stackId, entryId?, mode (`FIRE` | `STANDBY`, default `FIRE`)

### Activate Flow

1. If `project.activeEntryId` is non-null, short-circuit — return current state without resetting the running cue stack.
2. Resolve the project's first STACK entry (sorted by `sortOrder`).
3. Set `project.activeEntryId = firstStack.id`.
4. Call `CueStackManager.activateAtFirstCue` — the target stack's armed standby, else its first cue entry.
5. Broadcast `showChanged(projectId, activeEntryId, activatedStackId, activatedStackName)`.

If the show is empty (no STACK entries), activation completes without starting a cue stack — `activeEntryId` stays null and the broadcast carries null fields.

### Advance Flow

1. Resolve the next or previous stack of the running order, and set `project.activeStackId`.
2. If `deactivatePrevious` (default true), hold the previous stack while it is live (`CueStackManager.holdUntilPlayheadGo`), as a go-to does. One stopped and still releasing is left to finish; one stopped and settled is torn down (`deactivateStack`).
3. Start the new stack — `CueStackManager.activateAtFirstCue`, its armed standby else its first cue entry. That is an operator GO on the playhead's stack, so it lets the held stack go once its cue is on: the act break is one GO, and a level both stacks hold stays where it is. If the new stack has no cue to start at, the held stack is let go at once (`deactivateHeld`) and the advance is refused.
4. Broadcast `showChanged(projectId, activeStackId, activeStackName)`.

A stack set to *After the last cue: Continue* runs this flow itself: a GO or a follow past its last cue
entry, while it is the playhead's stack and not the last in the running order, is `performShowContinue`,
an advance FORWARD with `deactivatePrevious` and `keepOnRefusal`: a refused GO puts the playhead back
and leaves the stack live, rather than letting it go (`docs/cue-stacks-engineering.md` §"After the last cue").

### Go-To Flow (`performShowGoTo`)

1. Check the stack (in the running order, not a separator) and the entry (in the stack, not a marker); nothing moves on a refusal.
2. Set `project.activeStackId`. The stack it left, while live, is held (`CueStackManager.holdUntilPlayheadGo`): it keeps the stage until an operator's GO on the playhead's stack, which lets it go after the incoming cue is on.
3. `STANDBY` arms the entry, when named, and fires nothing. `FIRE` GOes on the entry, else at the armed standby or the first cue — the GO that lets the held stack go.
4. Broadcast `showChanged(projectId, activeStackId, activeStackName)`.

A held stack goes out over the GO's fade time and curve, as a cue a GO takes off within a stack does, not over its own release time: the GO hands its fade (`GoFade`) to `releaseHeldForPlayheadGo`, which releases each held stack through `CueStackManager.release` with `Departure.RELEASE`, its ramp paced by the GO's own fade so the two are written in one weight update a tick (`CueCrossfadeDriver.startRelease`'s `pacedBy`), the incoming cue's HTP levels crossing with the held stack's cues as with the GO's own outgoing cue (`CueAssignmentResolver.crossedLevel`). A GO that snaps (a 0 s or null fade, a re-fire) lets the held stacks go at once (`deactivateStack`), after its cue is on, as do the GOs below that land nothing new.

Every operator GO on the playhead's stack releases what is held — the client's `/cue-stacks/{id}/activate`, a surface GO, MCP's `go_cue_stack`, `/show/advance` — because `CueStackManager.activate` checks whether the stack it fires is the playhead's; so do a GO that stays on the last cue and a Release at the end (`advanceStack`). A follow, on either stack, and a reload's re-GO release nothing, and an operator's GO on the held stack itself takes it out of the hold. A same-project reload carries the hold (`ShowCarry.heldForPlayheadGo`). Clearing the playhead — the show's Stop, deleting its stack, an undo — stops the held stacks over their release times, and `/show/deactivate` still stops them when there is no playhead.

### Deactivate Flow

1. Clear `project.activeStackId = null`.
2. Stop the playhead's stack, and any stack held by a go-to, via `CueStackManager.stopStack`.
3. Broadcast `showChanged(projectId, null, null)`.

It also ends the show for cloud sync, whose incoming changes wait while one is on, even when nothing was running to stop:
[sync-engineering.md](sync-engineering.md#changes-that-wait).

### Show time

Activate, a go-to onto a stopped show and Deactivate also tell the show's run recorder
(`show/ShowRunRecorder.kt`) that the show started or stopped, and every landed GO reaches it through
`CueStackManager.onGoLanded`, off the GO's path. It times the evening's phases and records the run:
`docs/show-time-engineering.md` §"The timing map" and §"The recorder".

## WebSocket

### Messages

```json
{"type": "showEntriesChanged"}
```

Broadcast on entry CRUD operations (add, remove, reorder, update entry).

```json
{
  "type": "showChanged",
  "projectId": 42,
  "activeStackId": 10,
  "activeStackName": "Act 1 Cues"
}
```

Broadcast on any change to `activeStackId` — activate, deactivate, advance, go-to. Carries `projectId` rather than a session id since the show is the project. When deactivating, the stack fields are `null`.

## Implementation Files

| File | Purpose |
|------|---------|
| `models/showEntries.kt` | Exposed table object and entity for `show_entries` (`DaoShowEntries` / `DaoShowEntry`) |
| `models/projects.kt` | `DaoProjects` includes `active_entry_id`; `DaoProject` has `showEntries` referrer |
| `routes/projectShow.kt` | REST route handlers and DTOs |
| `plugins/Sockets.kt` | WebSocket message types and broadcast |
| `show/Fixtures.kt` | `FixturesChangeListener` interface (`showEntriesChanged`, `showChanged`) |
| `state/State.kt` | Table registration, drop migration for old session tables, deferrable FK migration for `projects.active_entry_id` |
