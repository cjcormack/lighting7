# Check: one light at a time

Check brings up one fixture at a time for a focus call or a rig check (`docs/plans/completed/phone-views-plan.md`
D9 to D20). The desk holds the check, as it holds Locate: one per show, broadcast to every window, and
still up when the phone that started it goes away. The phone's view is `frontend/docs/ui-phone.md`
§"Check".

## The state

`show/CheckManager.kt` holds a `CheckState` under a lock and publishes it as a `StateFlow`:

| Field | What it is |
|---|---|
| `active` | Whether the check holds anything. *End* sets it false and keeps the rest. |
| `order` | `BAR`, `ADDRESS`, `GROUP` or `SELECTION` (§"The orders"). |
| `group` | The group whose member order the list is in, for `GROUP`. |
| `list` | The patches' keys in step order, fixed when the check starts or its order changes. |
| `apart` | The fixtures the order named that Locate can bring nothing up on: listed, never stepped to. |
| `current` | The key up, or none for a check started and not yet stepped. |
| `level` | The dimmer level of the fixture up, 0–255, full at start and kept across steps. |
| `alone` | Every other fixture out while one is up; on at start. |
| `startedBy` | The signed-in user's display name, else `Desk`. |
| `marks` | The fixtures marked `OK` (D15), kept across *End*, a resume and a new order until *New check*. |
| `nudge` | The pad's offset of the fixture up off its locate (§"The pad"); dropped when `current` changes or the check ends. |
| `pad` | The unit the pad aims on the fixture up, read when `current` changes, its locate moves or the rig moves under it (a park, a reload); none when it has no pan and tilt it can move. |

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

## The pad

A fixture up that pans and tilts gets a pad on the phone (D21). The pad sends `check.nudge {projectId,
key, pan, tilt, locatePan, locateTilt}`: the drag's whole offset off the fixture's locate, in coarse DMX
steps, a fine step being 1/256 of one, so a dropped frame is made up by the next, and the pad's locate
the drag was drawn from. The manager keeps it as `nudge` and
asserts it with the rest of the fixture up, in the same one publish:

- **Every pan and tilt unit moves by it**, the fixture's own and each head's, each from its own locate,
  so a bar of heads keeps its spread. The coarse byte goes in the unit's `position`, and the fine where
  the unit has fine channels; a unit with none rounds to the coarse step. Each is kept inside its
  range as `travelToDmx` keeps a position.
- **The pad's unit** is the fixture's own pan and tilt, else its first head's, passing over one whose
  position is parked (`CheckRig.pad`); with none left there is no pad, so a parked head offers no drag
  that would move nothing (D20), and the card names the park. The manager reads it into the state as
  `pad` when the fixture up changes, its locate moves, or a park or a reload moves the rig, so a drag's
  frames and every socket's send read it there rather than resolving Locate again. The state sends its
  locate, range and centre per axis, which is how the phone draws where it
  points and what *Centre* sends (the nudge that lands that unit at the centre of both axes, coarse mid
  with fine 0, as Locate's default). The manager keeps the nudge inside that unit's range, so dragging
  past an end and back moves at once.
- **A nudge lands only on the fixture up, off the locate it was drawn from**: one naming another key,
  another project, a fixture with no pad, or a locate other than the pad's (to half a fine step) is
  ignored, as is a non-finite one. So frames still in flight from a phone that has not seen another
  phone's step, or its own *Set locate from here*, move nothing rather than nudge off the new locate.
- **It goes when the fixture up changes** (a step, a jump to another fixture, a new order that lets it
  go) and on *End*, Clear and *New check*. A step at an end that stays put, or a jump to the fixture
  already up, keeps it; a level drag, *Alone*, a park and a same-project reload keep it.

*Set locate from here* is `POST /projects/{id}/locate/store` for the fixture up. The store reads the
desk's output, not the programmer, so it reads the check's nudged position like any other write and
needed no change for the check. Once the patch's stored locate moves, `reassertLocates` also calls
`CheckManager.locateMoved`, which reads the pad again, drops the nudge and re-asserts: Locate's value is now the point the
nudge stood at, so the fixture does not move, and a later check, or Locate, comes up there. A Focus
override that changes the stored locate (*Take venue's*), *Set locate* on the desk, an undo and the MCP
tools go the same way, and since the pad's locate moves the state is re-sent even with no nudge.
`reassertLocates` is also called for patches whose locate did not move (an undo of any rig edit to
them, an MCP write that re-sends the same locate), so `locateMoved` drops the nudge only when the pad's
pan or tilt locate differs from the one it had by more than half a fine step; otherwise it re-asserts
with the nudge kept.

## The orders

Each order names fixtures; `ShowCheckRig.fit` says what the check does with each (`CheckFit`): steps to
an operator fixture Locate can write something on, lists one it can write nothing on in `apart` (D14),
and leaves out an infrastructure fixture or a key that is not a fixture. The builders are in
`show/CheckList.kt`; `checkListing` picks one by order.

- **By bar** (`checkListByBar`): the riggings by `sortOrder`, each one's patches by their offset along
  it, then the patches on no rigging (or an unknown one) in patch `sortOrder`. The rig is `RigScope`'s,
  so a venue fixture the show hides is not listed.
- **By address** (`checkListByAddress`): `RigScope`'s patches by subnet, universe, then first channel,
  so a show's address override decides where a venue fixture falls.
- **A group** (`checkListByGroup`): the live group's members in its order, the order `GET /groups/{name}`
  lists them, a head standing for its fixture. A group the rig has not got is `CHECK_GROUP_UNKNOWN`
  (404), the order with no group `CHECK_GROUP_REQUIRED` (400), and a `group` with any other order, or
  none, `CHECK_GROUP_WITHOUT_ORDER` (400), on start and `PUT` alike.
- **Selection** (`checkListBySelection`): the desk selection as it stands when the list is built, each
  group replaced by its members by `TargetCoverage`'s rule and each head by its fixture, in the order
  selected.

The list is built when a check starts with none, or when an order is given (`start {order}` or
`PUT {order}`): a resume keeps it, so a selection moved since does not move the check. A new order keeps
the fixture up where the new list has it and lets it go where not, and keeps the marks. `PUT {order,
alone}` applies both in one publish (`CheckManager.settings`). A list rebuilt after *New check* in a
group's order whose group the rig has since lost (deleted or renamed) is built by bar instead, so the
start that would otherwise refuse it can always begin a check.

**A bar runs from stage left.** The offset is the patch's `stageX`, along the rigging's local x. The
rigging's local +x is pushed through `worldPosition` (`show/StageCoords.kt`): where it points to
audience right (stage left, +x) the patches go by descending offset, where it points the other way by
ascending, so a bar turned 180° still starts stage left. A bar running straight up and down stage is
read from downstage, and one standing on end (rolled 90°) from the bottom. A component within 1e-6 of
zero counts as zero, so float noise in a rolled bar's sideways axis cannot decide its order. Patches on a bar with no offset follow its others. The frontend names the end it
starts from with the same rule (`frontend/src/lib/checkCard.ts`, `barStartOf`).

A key the patch has lost since the list was built is skipped and pruned on a step or a jump, and filtered
out on a resume; its mark goes with it, and so does an `apart` entry.

## Starting, stepping and ending

- **Start** refuses under Blind (`CHECK_BLIND`, D19). A check with no list builds one at full with
  *Alone* on; one with a list resumes it, keeping its level, *Alone* and place, or goes to `at`.
- **Step** goes to the neighbour, NEXT or LAST, and stops at the ends. From a check not yet stepped,
  either goes to the first fixture. With `mark: OK` it marks the fixture it leaves (*OK and next*); at
  the end of the list it marks and stays, so the last fixture can be marked too.
- **Go to** brings a fixture in the list up, from the list. It needs a running check; `start {at}` is the
  door for an ended one.
- **Mark** sets or clears a fixture's mark without stepping, running or ended.
- **End** releases every `check` slot and keeps the list and place, so the next start carries on.
  Clear (`clearProgrammerCompletely`) ends it too: `endSwept` runs the store's sweep under the manager's
  lock and ends the check in the same hold, so a level drag or a step cannot land between the two. So
  does a project switch. *End* is anyone's (D18).
- **New check** (`reset`) ends it and clears the list, the place and the marks, keeping the order for
  the next start.

The tally is the list's length, the place of the fixture up, and how many of the list's fixtures are
marked. The client counts it from the state (`frontend/src/lib/check.ts`, `checkTally`): a mark from
another order's list is kept but not counted.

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

Computed when the state is sent (`ShowCheckRig.reasons`), never stored, widest first; the card names the
first (D20). Each is read from what its own frame is built from:

- `VENUE_HOLD`: the venue holds this show's output (`venueHold.status`, `venue.hold`'s source); not while
  the show runs against its pin.
- `RIG_SAFE`: *Make rig safe*'s blackout holds on this show (`State.safeBlackoutHeld`, the holder value
  `rigSafety.state`'s `blackout` is read from).
- `BLACKOUT`: the Blackout is on (`GlobalScalerState.blackoutEnabled`, the persisted one the MIDI
  `Blackout` target and `surfaceScaler.set` toggle). Its own reason, not `RIG_SAFE`'s, because the
  operator clears it somewhere else.
- `GRAND_MASTER`: the grand master is at 0 (`grandMaster.state`'s level).
- `BLIND`: the programmer is blind.
- `PARKED`: the fixture up has a park-masked property, and its dimmer is parked or nothing Locate would
  write is publishable.

`check.state` is combined with `parkStateFlow`, the venue's hold, the project's safe blackout and
Blackout, and whether the grand master is at 0, so a change to any re-sends it; a grand master drag that stays above 0
does not.

## The wire

REST under `/api/rest/projects/{id}/check` (`routes/check.kt`): `GET`, `POST start`, `POST step`,
`POST go-to`, `POST mark`, `PUT`, `POST end` and `POST reset`, current project only, both roles, and in `projectWriteGuard`'s runtime gestures so
an operator can check a venue's rig (D26). `check.level` and `check.nudge` (inbound, `CONTINUOUS`) are the
level strip and the pad, and `check.state` (outbound) the state (`plugins/CheckSocket.kt`). See `docs/api-reference.md` §"Check
Endpoints" and `docs/websocket-engineering.md` §"Check".

## Tests

`show/CheckTest.kt` (the assertion, steps, *Alone*, End, Clear, reload and switch, the reload's
re-assert, P1 and a raw channel under *Alone*, Blind, park and an unpark mid-check, a Release, palette
Record's reference, a dimmerless level, a lost key, the bar order), `show/CheckOrdersTest.kt` (the four
orders, on the rich project's rig for the two read from the patch, `apart`, a rebuilt list, marks, a jump,
*New check*, a lost key's mark and group, settings in one publish, and the venue, blackout and grand
master reasons), `fx/ProgrammerAssertOwnerTest.kt`, `routes/CheckRoutesTest.kt` and
`show/CheckNudgeTest.kt` (the nudge, coarse and fine, kept in range, on every head, dropped by a step, a
jump and *End*, carried by a reload, *Set locate from here*, a locate moved with no nudge, a frame from
the old locate, and a parked position's missing pad), `plugins/CheckSocketTest.kt` (the check
outliving its socket, the Blackout re-sending it, and a nudge for another project, fixture or locate
moving nothing).
