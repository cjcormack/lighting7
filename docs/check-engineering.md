# Check: one light at a time

Check brings up one fixture at a time for a focus call or a rig check (`docs/plans/phone-views-plan.md`
D9 to D20). The desk holds the check, as it holds Locate: one per show, broadcast to every window, and
still up when the phone that started it goes away. The phone's view is `frontend/docs/ui-phone.md`
§"Check".

## The state

`show/CheckManager.kt` holds a `CheckState` under a lock and publishes it as a `StateFlow`:

| Field | What it is |
|---|---|
| `active` | Whether the check holds anything. *End* sets it false and keeps the rest. |
| `order` | `BAR`, the only order so far. |
| `list` | The patches' keys in step order, fixed when the check starts. |
| `current` | The key up, or none for a check started and not yet stepped. |
| `level` | The dimmer level of the fixture up, 0–255, full at start and kept across steps. |
| `alone` | Every other fixture out while one is up; on at start. |
| `startedBy` | The signed-in user's display name, else `Desk`. |

`Show.checkManager` is carried across a same-project reload by `ShowCarry`, with the programmer store
that holds its slots, and `Show.resume` re-asserts it on the new show's rig (`reassert`) before the
programmer is republished: a fixture the reload added is held out, and the fixture up takes its locate as
the reload left it. A project switch builds a new show, so a new manager and an empty store: the check
ends with nothing to release. The state is in memory, so a desk restart drops it.

The manager writes through a `CheckRig` that it asks for afresh on every call (`Show.checkRig`, a
`ShowCheckRig`), because the manager outlives the show it was made with.

## What it asserts

Every change makes the `check` owner's slots exactly what the state asks for, through
`ProgrammerWriter.assertOwner`, in one publish over every key that moved. So a step never shows both
fixtures or neither.

- **Up** is `LocateValueResolver.resolve` for the fixture and its heads, with each DIMMER `DmxSlider`
  at `min + (max − min) × level / 255` (D11). A lantern comes to full, a colour fixture to open white, a
  moving head to its stored locate. On a head whose colour is its intensity (`HeadIntensity`'s
  `colourIsIntensity`: no dimmer of its own or its parent's) the level scales its colour mix and its
  WHITE, AMBER and UV instead, so the level strip moves a dimmerless strip too.
- **Alone** takes every other head out by `HeadIntensity`'s blackout rule, the one *Make rig safe* and
  the grand master use: DIMMER and UV to the bottom of their range, and on a head with no dimmer its
  colour mix to black and its WHITE and AMBER to 0 (D12).
- **Infrastructure is left alone**, in both: a power dimmer taken out would take what it feeds with it,
  and it is never in the list.
- Only `PUBLISHABLE` writes are made, as Locate's are. A fixture whose every property is park-masked is
  still stepped to, and reports `PARKED`.
- **A park or an unpark re-asserts the check** (`ParkManager`'s `onChanged`, wired in `Show`): a park
  takes a property out of what the check writes, and an unpark gives it back. An unpark hands the parked
  value down as an `unpark` sideband slot newer than anything the check holds, so the check asserts
  `over = {unpark}`: a slot already holding its value is put back on top of a newer `unpark` hand-down
  on its channels, and a fixture *Alone* holds out stays out. *End* then shows the hand-down.

The slots are `touched = false`. `assertOwner` leaves a slot that already holds its value where it is,
so another owner's later write over the fixture up stays on top when the level moves or the check steps,
and dragging the level does not bump *Alone*'s slots up the recency order.

What the check releases is read off the store's `check` slots, not from a list of its own. A Release or
`clearEntry` leaves `check` slots, as it leaves a layer's (`ProgrammerWriter.CLEAR_EXEMPT`): a check
leaves by its *End*, and one whose slots a Release took would still say a light is up. The operator's
values under them go. The sheet still shows the slots, owned by `check`, but its × and its Release
count pass them over (`isReleasableOwner` in `frontend/src/api/programmerWsApi.ts`).

## The order

*By bar* (`show/CheckList.kt`, `checkListByBar`): the riggings by `sortOrder`, each one's patches by
their offset along it, then the patches on no rigging (or an unknown one) in patch `sortOrder`. The rig
is `RigScope`'s, so a venue fixture the show hides is not listed, and only fixtures Locate can write
something on are.

**A bar runs from stage left.** The offset is the patch's `stageX`, along the rigging's local x. The
rigging's local +x is pushed through `worldPosition` (`show/StageCoords.kt`): where it points to
audience right (stage left, +x) the patches go by descending offset, where it points the other way by
ascending, so a bar turned 180° still starts stage left. A bar running straight up and down stage is
read from downstage, and one standing on end (rolled 90°) from the bottom. A component within 1e-6 of
zero counts as zero, so float noise in a rolled bar's sideways axis cannot decide its order. Patches on a bar with no offset follow its others. The frontend names the end it
starts from with the same rule (`frontend/src/lib/checkCard.ts`, `barStartOf`).

A key the patch has lost since the list was built is skipped and pruned on a step, and filtered out on a
resume.

## Starting, stepping and ending

- **Start** refuses under Blind (`CHECK_BLIND`, D19). A check with no list builds one at full with
  *Alone* on; one with a list resumes it, keeping its level, *Alone* and place, or goes to `at`.
- **Step** goes to the neighbour, NEXT or LAST, and stops at the ends. From a check not yet stepped,
  either goes to the first fixture.
- **End** releases every `check` slot and keeps the list and place, so the next start carries on.
  Clear (`clearProgrammerCompletely`) ends it too: `endSwept` runs the store's sweep under the manager's
  lock and ends the check in the same hold, so a level drag or a step cannot land between the two. So
  does a project switch. *End* is anyone's (D18).

Blind turned on during a check hides its light as it hides the programmer, and `reasons` says so;
`setProgrammerBlind` bumps the state's revision so `check.state` re-sends.

## Never the show's (P1)

`check` is in `ProgrammerStore.UNTRACKED_OWNERS`, so no write of it is a programmer step and undo's
restore leaves what it holds. `ProgrammerSnapshot.of` drops its slots, so Record (`TOUCHED` and `ALL`),
Update and palette Record read the value under a check, an operator's included. A sideband slot under a
property the check holds is kept, valued by `LayerResolver.beneath(CHECK, …)` — the sideband and the
operator's values over the cue layer, without the check — so an operator's raw channel, or an unpark's
hand-down that `ALL` records, survives an *Alone* check. `clearedSinceInclude` ignores a `check` slot,
and palette Record's reference-in-place passes over one to the slot under it. The programmer's own state frame
still lists the slots, owned by `check`. See `docs/lighting-composition-model.md` §"Ownership".

## Reasons

Computed when the state is sent (`ShowCheckRig.reasons`), never stored:

- `PARKED`: the fixture up has a park-masked property, and its dimmer is parked or nothing Locate would
  write is publishable.
- `BLIND`: the programmer is blind.

`check.state` is combined with `parkStateFlow`, so a park re-sends it.

## The wire

REST under `/api/rest/projects/{id}/check` (`routes/check.kt`): `GET`, `POST start`, `POST step`,
`PUT` and `POST end`, current project only, both roles, and in `projectWriteGuard`'s runtime gestures so
an operator can check a venue's rig (D26). `check.level` (inbound, `CONTINUOUS`) is the level strip and
`check.state` (outbound) the state (`plugins/CheckSocket.kt`). See `docs/api-reference.md` §"Check
Endpoints" and `docs/websocket-engineering.md` §"Check".

## Tests

`show/CheckTest.kt` (the assertion, steps, *Alone*, End, Clear, reload and switch, the reload's
re-assert, P1 and a raw channel under *Alone*, Blind, park and an unpark mid-check, a Release, palette
Record's reference, a dimmerless level, a lost key, the bar order), `fx/ProgrammerAssertOwnerTest.kt`, `routes/CheckRoutesTest.kt` and
`plugins/CheckSocketTest.kt` (the check outliving its socket).
