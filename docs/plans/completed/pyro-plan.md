# Pyro: cartridges, an arm pad, fire all loaded, and a panel

> **Document status: DONE, 2026-12-06 — sessions 1–5 merged.** Planned 2026-12-05. Written from the design page Chris and Claude went
> through that day, with his answers to its questions (Q4 his own: 60 s with a button to extend).
> Five sessions, each one PR, each stacked on the one before while that one is unmerged, each run by
> `/next-session` (§5). The page and the record are in
> [`pyro-design/INDEX.md`](pyro-design/INDEX.md).
>
> This document is the engineering half. Where it and the page disagree, this plan wins on
> behaviour and the page on layout and copy.

## 1. Context

Chris's ask, 2026-12-05: configure which confetti tubes hold a cartridge, have an armed fire account
for that, and not have a fire clear it, so a tube can be fired again; arm from a busk pad that a
surface pad can show, lit while armed; fire from a cue, only if armed; and a pyro overview panel
that shows the state and arms and fires.

What the code says, read at `402fcb8`. `F/` is `frontend/src`, `K/` is
`src/main/kotlin/uk/me/cormack/lighting7`.

- **Triggers.** `EquinoxTwinShotMkIIFixture` declares two `@FixtureTrigger`s (`output1`, `output2`,
  labels A and B) and an arm channel (`K/fixture/FixtureTrigger.kt`). Nothing stored may hold one.
- **`K/state/EffectsService.kt`** owns the arm, every fire, the spent tubes and cue events. The arm
  is desk-wide, runtime only, lapses after `DEFAULT_ARM` (60 s), and drops on a disarm, a project
  switch, a venue hold or any stack stop. `arm()` while armed restarts the clock without moving
  `armEpoch`, so events scheduled under the arm survive an extension. Blind rehearses every fire.
- **Spent, not loaded.** `effect_tube_state` (`K/models/effectTubes.kt`, `DaoEffectTubeStates`,
  machine-local) holds a row per **spent** tube, keyed by `(patch_uuid, trigger)`. `fire` marks a
  tube spent under the lock and answers `FireOutcome.Spent` for one already spent; `reload` deletes
  the row. `K/venue/VenueAttach.kt` moves rows when a patch's uuid changes.
- **Doors.** `K/routes/projectEffects.kt`: `POST …/effects/arm {on, seconds?}`,
  `POST …/patches/{id}/fire {trigger, rehearse?}`, `POST …/patches/{id}/reload {trigger?}`, and
  `PUT …/cues/{cueId}/events`. Arm, fire and reload call `requireEffectsAccess`
  (`K/mcp/RemoteRequests.kt`): the public listener refuses them unless `remotePolicy.allowEffects`.
  No role gate. `K/plugins/EffectsSocket.kt` sends `effects.armed` (a `StateFlow`, with `spent`),
  `effects.fired` and `effects.skipped`; nothing inbound. The surface binding `Does.Fire`
  (`K/midi/SurfaceFunctions.kt`) fires one tube with `Led.None`. No OSC address and no MCP tool arms
  or fires.
- **Cue events.** `cue_events` (`K/models/cueEvents.kt`): `cue`, `patch`, `trigger`, `offset`,
  `sortOrder`, `uuid`, unique on `(cue, patch, trigger)`; `parseEvents` validates for REST and the
  MCP tools; `CueEventJson` rides in `CueJson.events`. `K/fx/CueApply.kt` builds `CueEventFire`s and
  `K/fx/CueHolds.kt` calls `EffectsService.onCueGo` on a cue's first hold only. One row is one
  `(patch, tube)`; nothing says "all".
- **Busk pads.** `K/models/buskLayout.kt`: `DaoBuskPads` has four nullable references under the
  CHECK `busk_pad_exactly_one_ref`; `enum class BuskPadKind { PALETTE, LOOK, CUE, CUE_STACK }`;
  `buskPadKind(…)` is the one decider. `K/state/BuskPadStackMigration.kt` is the rebuild that added
  the fourth. `K/routes/BuskPressService.kt` plans and applies a press over `PressRecord`. The
  client decides what is lit (`F/components/busking/BuskingView.tsx`, `BuskPad.tsx`, `padFace.ts`).
- **Surfaces.** A pad reaches a surface through `Binding(Does.Pad, Subject.Record(PAD, uuid))` or
  the `BUSK_PAGE` job (`K/midi/SurfaceJobs.kt`). `Does.Pad.led` switches on `PadRef` (Layer, Cue,
  Stack), built by `State.buildBuskRefs`; `K/midi/SurfaceFeedbackPublisher.kt` indexes
  `Led.Light`s by `Signal` and sends them. `Does.ArmInclude` and `Does.Blackout` are the lit-toggle
  precedents.
- **Frontend.** `F/components/effects/`: `CannonPanel` (tubes, arm, hold to fire, *Reload…*),
  `ArmedChip`, `CueEventsEditor`, `EffectsAnnouncer`, `useArmCountdown`; `F/store/effects.ts`
  (`useEffectsArm`), `F/api/effectsApi.ts` (`spentAt`). Overview panels are registered in
  `F/components/overviewPanels.tsx` (`OverviewPanelId`, `DESCRIPTORS`, `useOverviewPanels`) and
  mounted in `F/Layout.tsx` behind `CollapsiblePanel`.
- **Versions.** Sync writes `formatVersion = 62` (`SUPPORTED_FORMAT_VERSION = 62`).
  `SCHEMA_USER_VERSION` is 19 (`K/state/MigrationSupport.kt`).

## 2. Decisions

| # | Decision |
|---|---|
| D1 | **A tube holds a cartridge or it does not, and the operator says which** (Q1). Stored per `(patch uuid, trigger)`, machine-local. No row is empty: a new cannon, and every tube after the upgrade, fires nothing until switched on. |
| D2 | **A real fire needs the arm and a cartridge.** An empty tube sends nothing and answers `NoCartridge` (`NO_CARTRIDGE`, HTTP 409 `TRIGGER_NO_CARTRIDGE`), announced like a skip. `Spent`, `SPENT`, `TRIGGER_SPENT` and `reload` go. |
| D3 | **A fire never clears a cartridge.** It records `lastFiredAt` on the tube, shown as *fired 21:42* (Q2), and the tube fires again. Switching a cartridge off deletes the row; switching it on writes one with no fired time. |
| D4 | **Fire all loaded** is one service call: every tube with a cartridge, pulsed together under one arm check. None loaded announces `NO_CARTRIDGE` once and sends nothing. |
| D5 | **Rehearsal ignores cartridges**, as it ignored spent tubes: a rehearsed fire draws its tube, and a rehearsed *all loaded* draws every tube of every cannon. Nothing is recorded. |
| D6 | **The arm stays 60 s, with *+60 s* to extend** (Q4). Extending is `arm()` while armed: the clock restarts and the arm's epoch holds. The button is on the Pyro panel and each cannon's panel. The pad never extends. |
| D7 | **The Pyro panel is an overview panel** (Q5), id `pyro`, its toolbar button shown only when the rig has a fixture with a trigger. It and `CannonPanel` share one tube cell. |
| D8 | **A cue event may name no tube** (Q3): `patch` and `trigger` both null is *All loaded tubes*, resolved when it fires. At most one per cue. Per-tube events stay; one on an empty tube is skipped (`NO_CARTRIDGE`). |
| D9 | **The arm is a busk pad kind**, `DESK_FUNCTION`, with `busk_pads.desk_function = EFFECTS_ARM` as a fifth arm of the exactly-one CHECK. The column is an enum so a later desk function needs no rebuild. A press toggles the arm; it never fires. |
| D10 | **The arm pad's press is gated like the arm route**: refused on the public listener unless *Allow effects* is on, and refused under a venue hold. OSC's pad press reaches it behind OSC's allowlist. `set_busk_pads` may place it; no MCP tool presses, arms or fires. |
| D11 | **A surface pad showing the arm pad is lit while armed**, Blind included, through `PadRef.Function` and a `Signal.EFFECTS_ARM`. Both the `pad` binding and the `BUSK_PAGE` job carry it. |
| D12 | **Named *Pyro*** for the panel, ***cartridge*** for a tube's state, ***Arm pyro*** for the pad's default label. Glossary rows for *Pyro* and *cartridge*; *spent* and *Reload* retire. |

The plan adds three of its own:

- **P1 — Nothing new can fire.** Every change either narrows what fires (a cartridge is required) or
  adds a door that goes through `EffectsService.fire` with the arm. No session adds a path that
  writes a trigger channel, and no session lets a tool, a script or OSC arm or fire directly.
- **P2 — Fail closed.** Until the stored cartridges are read (`tubesLoaded`), no real fire is
  allowed, as today. A write that fails leaves the in-memory state and says so in the log.
- **P3 — The show never waits.** The GO hook only schedules; cartridge writes stay on the
  `effects-tubes` worker; a pad press that arms touches memory and the trigger output only.

## 3. The model

### A tube

| State | Stored | Armed fire | Shown |
|---|---|---|---|
| Empty | no row | skipped, `NO_CARTRIDGE` | *empty*, switch off, fire button inert |
| Cartridge | row, `last_fired_at` null | pulse; `last_fired_at` set | *cartridge*, amber |
| Cartridge, fired | row, `last_fired_at` set | pulse; `last_fired_at` moved | *cartridge · fired 21:42*, amber |

`effect_cartridges`: `id`, `patch_uuid` (uuid, no FK), `trigger` varchar(64),
`last_fired_at` `utcInstant` nullable, unique on `(patch_uuid, trigger)`. `MachineLocal` in
`sync/SyncDispositions.kt`.

### One fire (D2, D5)

1. Rehearsing (blind, or the caller asks): announce `effects.fired` with `rehearsed`, stop.
2. Venue hold: `Held`.
3. Not armed: `Unarmed`.
4. Cartridges not read yet: refused, as today.
5. No cartridge: `NoCartridge`.
6. Pulse for `FixtureTriggers.PULSE`, set `lastFiredAt`, publish, queue the write.

Steps 3 to 6 stay one step under the lock.

### The wire

- `effects.armed`: `spent` is replaced by `tubes: [{fixture, trigger, lastFiredAt?}]`, the tubes
  with a cartridge. The rest is unchanged.
- `PUT /projects/{id}/patches/{patchId}/cartridges` `{trigger?, fitted}`: `trigger` absent means
  every tube of the cannon. Current project only, `requireEffectsAccess`. Answers the state DTO.
  Replaces `POST …/reload`.
- `POST /projects/{id}/effects/fire-loaded` `{rehearse?}`: D4. Answers `{fired: [...]}`; 409
  `TRIGGER_NOT_ARMED`, `TRIGGER_NO_CARTRIDGE` or `VENUE_HOLD`, and, as the single fire answers them,
  `TRIGGER_STILL_FIRING` (every loaded tube inside its pulse; one among others is left out and
  announced) and `CARTRIDGES_NOT_READ` (session 2, from the code).
- `effects.fired`'s `source` gains nothing; `effects.skipped`'s `reason` swaps `SPENT` for
  `NO_CARTRIDGE`.
- A cue event on the wire: `{patchId: null, trigger: null, offsetMs}` is *all loaded*; the MCP
  tools spell it `{all: true, offsetSeconds?}`. `CueEventDto.all` is true for it.

## 4. UX

On the page (`pyro-design/pyro.html`):

- **A tube cell** (§"Cartridges replace spent"): the tube's label, a cartridge switch, its state
  line, and its hold-to-fire button. No confirm on the switch; *Reload…* and its dialog go.
- **The Pyro panel** (§"The Pyro panel"): a header with the loaded count and the arm chip
  (*Rehearsing* in Blind); *Arm · 60 s*, or *Disarm · n s* with *+60 s* beside it; a card per cannon
  with its tube cells; *Hold to fire all loaded (n)*; a *Next* line naming the first cue ahead in a
  running stack that has an event; a line for a venue hold or the last skip.
- **The arm pad** (§"The arm pad"): *Arm pyro*, with the loaded count; red with the countdown while
  armed; amber *Blind: rehearsing* in Blind. Added from the busk library. The hand cannot carry it
  and a bank's solo ignores it.
- **The cue editor's Events card** (§"Fire in a cue"): the first choice in *Add event* is *All
  loaded tubes*; its row shows *All cannons · All loaded tubes* and an offset.
- `ArmedChip` is unchanged: tap to disarm.

## 5. Implementation — five sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the
previous session's branch while that PR is open (on `main` once merged), records the previous
session's PR and head SHA in the table below, and hands the session to `/verified-ship`. A session
ends with its checks green (§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written,
and its row marked *in review* with its branch. A session's PR is titled *Pyro: session N — title*.
Never merge a later session's PR before an earlier one.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | Cartridges | merged | `claude/keen-clarke-eu0ool` | [#536](https://github.com/cjcormack/lighting7/pull/536) | 9eb2b55 |
| 2 | The Pyro panel | merged | `claude/eloquent-sagan-u18dkz` | [#539](https://github.com/cjcormack/lighting7/pull/539) | fcc37db |
| 3 | Fire all loaded, in a cue | merged | `claude/kind-lamport-x5penl` | [#542](https://github.com/cjcormack/lighting7/pull/542) | a611397 |
| 4 | The arm pad | merged | `claude/dreamy-brown-011pnf` | [#546](https://github.com/cjcormack/lighting7/pull/546) | 7e5bdae |
| 5 | The arm pad on a surface | merged | `claude/stoic-noether-9ex267` | [#547](https://github.com/cjcormack/lighting7/pull/547) | cda1262 |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — Cartridges

- **The table (D1, §3):** `DaoEffectCartridges` in `K/models/effectTubes.kt`, in `ALL_TABLES`,
  `MachineLocal` in `sync/SyncDispositions.kt`. `DaoEffectTubeStates` leaves `ALL_TABLES` and the
  code. One-shot step 20 drops `effect_tube_state` (the pattern of `RetiredRemoteAccessMigration`:
  back up first only when it holds rows), with a frozen `src/test/resources/db/pre-*.sql` and its
  test; `SCHEMA_USER_VERSION` moves to 20. Its rows meant *spent* and carry nothing over.
- **The service (D2, D3, D5, P2):** `EffectsService` keeps cartridges in memory by
  `(uuid, trigger)` with their fired time; `fire` follows §3's walk; `FireOutcome.NoCartridge`
  replaces `Spent`, `SkipReason.NO_CARTRIDGE` replaces `SPENT`; `setCartridge(fixtureKey, trigger?,
  fitted)` replaces `reload`; `ArmState.spent` becomes `tubes`; the worker's writes follow.
  `fireFromSurface` and `fireEvent` announce the new reason.
- **The uuid move:** `K/venue/VenueAttach.kt` moves `effect_cartridges` rows as it moved the old
  table's.
- **REST and WS (§3):** the `cartridges` route replaces `reload` in `routes/projectEffects.kt`; the
  fire route's 409 code; `EffectsSocket`'s `effects.armed` payload and `effects.skipped` reasons.
- **Frontend (§4):** `F/api/effectsApi.ts` and `F/store/effects.ts` carry `tubes`
  (`cartridgeOf(arm, fixtureKey, trigger)` replaces `spentAt`) and the cartridge mutation; a
  `TubeCell` component in `F/components/effects/` used by `CannonPanel`, which loses *Reload…* and
  gains *+60 s* beside Disarm (D6: the arm mutation with `on: true` while armed);
  `EffectsAnnouncer`'s copy for `NO_CARTRIDGE`.
- **Tests:** `routes/EffectsRoutesTest` (empty refuses, a cartridge fires, fires again, the fired
  time moves, switching off and on clears it, the cartridge route's gates); the service's own tests
  for the lock (two fires at once both pulse, neither loses the fired time) and for an extension
  keeping a scheduled event; `venue/VenueAttachTest`; `fx/CueHoldsTest` and `osc/OscActionsTest`
  where they assert spent; the step-20 migration test; `CannonPanel.test.tsx` and a `TubeCell` test.
- **Docs:** `docs/fixtures-engineering.md` §"@FixtureTrigger — one-shot triggers";
  `docs/cues-engineering.md` §"Cue events" (the spent bullet); `docs/websocket-engineering.md`
  §"Effects"; `docs/api-reference.md` §"Effects Endpoints"; `docs/database-engineering.md` (step
  20); `docs/sync-engineering.md` where it names effect tubes; `docs/glossary.md` (D12);
  `frontend/docs/ui-stage-views.md`'s cannons section; the KDoc on `EquinoxTwinShotMkIIFixture`.
- **Checks:** the full `./gradlew test` locally, since a migration step lands; `npm run check:quick`
  in `frontend/`.
- **Corrections found in the session:** `fx/CueHoldsTest` and `osc/OscActionsTest` assert nothing
  about spent tubes, so they are unchanged. The cartridges route answers 400 `TRIGGER_UNKNOWN` for a
  trigger the cannon lacks, as the fire route does, and 409 `CARTRIDGES_NOT_READ` until the desk has
  read the table at start, so an operator's switch cannot race that read. The lock tests are in
  `routes/EffectsRoutesTest`, which drives the service through its routes; there is no separate
  service test class. `./gradlew test --tests` over the root project's packages must be spelled
  `./gradlew :test --tests …`: unqualified, `:launcher:test` fails with "No tests found".
  Two fires inside one 300 ms pulse do not both pulse: the channel merges them into one longer
  pulse, so the cannon fires once. The second is refused (409 `TRIGGER_STILL_FIRING`, skip reason
  `STILL_FIRING`, no stamp, no `effects.fired`), and the lock test asserts that one of two
  simultaneous fires on a tube fires. *+60 s* (D6) is still `arm()` while armed, sent with
  `seconds` = what is left plus 60, capped at the desk's 600, so it never shortens a longer arm.
  Switching a cartridge with no show running is 409 `CARTRIDGES_NOT_READ`, not `TRIGGER_UNKNOWN`.

### Session 2 — The Pyro panel

- **Fire all loaded (D4, D5):** `EffectsService.fireLoaded(source, rehearse)`: one arm check, every
  cartridge pulsed, one `effects.fired` per tube, one skip when none is loaded.
  `POST …/effects/fire-loaded` in `routes/projectEffects.kt` with the fire route's gates.
- **The panel (D7, §4):** `pyro` in `F/components/overviewPanels.tsx` (the id union, a descriptor
  whose button hides when no visible patch has a trigger, the hook) and its mount in `F/Layout.tsx`
  behind `CollapsiblePanel`. `PyroPanel` in `F/components/effects/`: the header, arm and *+60 s*, a
  card per cannon built from `TubeCell`, *Hold to fire all loaded* on `HoldToFireButton`, the
  venue-hold and last-skip line.
- **The *Next* line:** from the running stacks the client already holds and each cue's `events`.
  If finding the next cue with an event needs data the client does not have, leave the line out and
  say so in the PR; do not add a route for it.
- **Tests:** `EffectsRoutesTest` for `fire-loaded` (unarmed, none loaded, two cannons with three
  cartridges pulse three, rehearsal draws all); `PyroPanel.test.tsx` (states of the header, the
  switch, hold to fire all disabled with none loaded, read-only surface); the overview panel
  registry's test if one lists ids.
- **Docs:** `frontend/docs/ui-shell.md` where it lists the overview panels;
  `frontend/docs/ui-stage-views.md`; `docs/api-reference.md`.
- **Checks:** `./gradlew compileTestKotlin` and `./gradlew test --tests` for `routes.*` and
  `state.*`; `npm run check:quick` in `frontend/`.

### Session 3 — Fire all loaded, in a cue

- **The schema (D8):** `cue_events.patch_id` and `trigger` nullable, by a rebuild
  (`rebuildFromModel`, the worked examples in `docs/database-engineering.md`), one-shot step 22 with
  its frozen `pre-*.sql`; `SCHEMA_USER_VERSION` to 22. One *all* row per cue is enforced in
  `parseEvents`, since SQLite's unique index treats nulls as distinct.
- **Write and read:** `parseEvents` accepts the all form for REST (`patchId` and `trigger` null)
  and the MCP tools (`all: true`); `CueEventDto.all`; `replaceCueEvents` keeps the all row's uuid;
  a cue copy carries it everywhere, since it names no patch.
- **Firing:** `CueEventFire` gains an all form; `fx/CueApply.kt` builds it; `EffectsService.onCueGo`
  and `fireEvent` call `fireLoaded` for it under the same epoch check.
- **Sync:** `CueEventJson.patchUuid` and `trigger` nullable; exporter and importer; the next free
  `formatVersion`, with `SUPPORTED_FORMAT_VERSION` and `minReader` moved to it, because an older
  desk would refuse or drop the event. `RichProjectFixture.kt` gains an all event with a non-zero
  offset; `ProjectRoundTripTest` and the clone test carry it.
- **Frontend:** `CueEventsEditor` offers *All loaded tubes* first, draws its row, and disables it
  once the cue has one; `CueEventsReadout`; the API type.
- **MCP:** `cueEventItemSchema` and `CUE_EVENTS_NOTE` in `ai/AiToolSchemas.kt`; `set_cue_events`,
  `create_cue`, `build_cue_stack`; `get_cue`'s report.
- **Tests:** `fx/CueHoldsTest` (armed GO fires the loaded tubes, unarmed skips, GO BACK fires
  nothing, an extension between GO and the offset keeps it); the route's parse tests; `ai.*` and
  `mcp.*`; the format guard; the step-22 migration test; `CueEventsEditor.test.tsx`.
- **Docs:** `docs/cues-engineering.md` §"Cue events"; `docs/sync-engineering.md` §"Version N — fire
  all loaded" and §"Format versioning"; `docs/api-reference.md`; `docs/mcp-engineering.md`;
  `docs/database-engineering.md` (step 22); `frontend/docs/ui-show.md` §"The cue editor".
- **Checks:** the full `./gradlew test` locally; `npm run check:quick` in `frontend/`.
- **Corrections found in the code:** step 21 was taken by `LegacyColourMigration`, and format 63 by the
  running-bank plan's session 2 while this PR was open, so this session is step 22 and `formatVersion` 64
  (writer, `minReader`, `SUPPORTED_FORMAT_VERSION`), and session 4 takes step 23 and format 65. The rebuild adds a CHECK,
  `cue_event_tube_or_all`: `patch_id` and `trigger` are both null or both set. REST spells the all
  form `patchId: null` (explicit) or `all: true`; an absent `patchId` is still refused, so a client
  that forgets it does not fire every cannon. An all event on a rig with no trigger is refused, as a
  tube on a fixture with no trigger is, unless the cue already holds one, which a re-save keeps. An
  all event leaves out the tubes its own cue's single-tube events name (`CueEventFire.ofCue`), so a
  tube fires once per cue whatever the offsets. `fireLoaded` gained the cue's label, so its own skips name the
  cue. The Pyro panel's *Next* line says when the cue fires all loaded tubes.

### Session 4 — The arm pad

- **The schema (D9):** `BuskDeskFunction { EFFECTS_ARM }`; `DaoBuskPads.deskFunction`; the CHECK
  rebuilt with five arms, modelled on `BuskPadStackMigration`, one-shot step 23 with its frozen
  `pre-*.sql`; `BuskPadKind.DESK_FUNCTION`; `buskPadKind` decides it.
- **Every list of kinds:** the design-time sweep found them in `routes/projectBusk.kt`
  (request, `resolvePadRecord`, DTO), `routes/buskLayout.kt`, `routes/BuskPressService.kt`,
  `routes/buskPress.kt`, `routes/HandService.kt`, `state/HandState.kt`, `plugins/HandSocket.kt`,
  `State.buildBuskRefs`, `ai/BuskPadTools.kt`, `sync/SnapshotRestore.kt`, and on the frontend
  `F/api/buskApi.ts`, `F/components/busking/{padFace.ts,BuskPad.tsx,BuskingView.tsx,LibraryPalette.tsx}`,
  `F/lib/{buskLayout,buskAdd,handTargets}.ts`, `F/components/dnd/edgeDrag.ts`. Grep again; the
  compiler's exhaustive `when`s find the Kotlin ones.
- **The press (D9, D10, P3):** a `PressRecord.Function`; an arm pad's press arms when disarmed and
  disarms when armed, through `EffectsService`; it takes no part in a bank's solo and holds nothing
  in `busk.padHolds`. `buskPress.kt` calls `requireEffectsAccess` for it, and a venue hold answers
  as the arm route does. The hand refuses it as it refuses a stack pad.
- **Sync:** `BuskPadJson.deskFunction`; exporter, importer; the next free `formatVersion` and
  `minReader`; `RichProjectFixture.kt` gains an arm pad; round-trip and clone tests.
- **Frontend (§4):** the pad's face from `useEffectsArm` and `useArmCountdown` (red and the
  countdown while armed, amber in Blind, the loaded count otherwise); the library's *Desk* group
  with *Arm pyro*, shown when the rig has a trigger; drag, drop and delete as any pad.
- **MCP:** `set_busk_pads` takes `function: "effectsArm"`; `get_busk_pads` reports it.
- **Tests:** press tests (toggle, the remote refusal with *Allow effects* off, the venue hold, solo
  untouched, the hand's refusal); `cloud/RemoteSessionsTest` beside the arm route's case; the
  step-23 migration test; sync tests; `BuskPad.test.tsx`, `padFace` and the library's tests.
- **Docs:** `frontend/docs/ui-busk.md` §"The busk layout"; `docs/lighting-composition-model.md`
  §"The busk layout"; `docs/sync-engineering.md` §"Version N — desk function pads";
  `docs/api-reference.md` §"Busk Endpoints"; `docs/mcp-engineering.md`;
  `docs/database-engineering.md` (step 23); `docs/osc-engineering.md` (the pad press reaches it).
- **Checks:** the full `./gradlew test` locally; `npm run check:quick` in `frontend/`.
- **Corrections found in the code:** `sync/SnapshotRestore.kt` has no list of pad kinds (a restore is
  the importer's), so it needed nothing. `osc/OscAddresses.kt` did: it names a pad by its record and
  skipped one with none, which would have dropped the arm pad from its bank's pad numbering, so it names
  it *Arm pyro*. The append, the layout write and both MCP tools share one parse of what a pad names
  (`PadTarget`: a record, or a function), so a function never travels as a fake record id. A stored
  function the desk does not know reads as a malformed pad, left out as one naming no record is. MCP
  spells the field `function` (`effectsArm`), REST and sync `deskFunction` (`EFFECTS_ARM`). An Include
  press of the arm pad is 400 `INCLUDE_NEEDS_CUE`, as a stack pad's is; a surface's armed or latched
  Include key presses it plainly and stays unspent, as the busk view never sends it as an Include.
  `get_busk_pads` reports the arm pad `held` while the desk is armed. The frontend's `buskAdd` narrows
  its record to the four record kinds, since the arm pad is placed from the busk library alone.

### Session 5 — The arm pad on a surface

- **The LED (D11):** `PadRef.Function` from `State.buildBuskRefs`; `Signal.EFFECTS_ARM` and
  `FeedbackPass.effectsArmed()` in `K/midi/SurfaceFeedback.kt`; a provider in
  `SurfaceFeedbackPublisher` collecting `EffectsService.armed` and refreshing the signal on a
  change, wired in `State.kt` beside the others; `Does.Pad.led`'s new branch, lit while armed. The
  `BUSK_PAGE` job's pads light through the same path.
- **The press from a surface:** `pressByUuid` already carries it; confirm the arm pad's refusals
  (venue hold) announce through `effects.skipped`, since no one reads a reply.
- **Labels and health:** `SurfaceLabels.kt` names the pad *Arm pyro*; `BindingHealthEvaluator`
  treats a `pad` binding on it as healthy.
- **Tests:** the feedback publisher's tests (lit on arm, off on disarm, on a lapse and on a stack
  stop; lit in Blind; re-derived when the busk page changes); a surface press test.
- **Docs:** `docs/midi-control-surface-engineering.md` §"Signals" and §"The busk press, from two
  doors"; a `docs/plans/manual-validation.md` row (§9).
- **Checks:** `./gradlew compileTestKotlin`, then `./gradlew test --tests` for `midi.*`, `routes.*`
  and `state.*`. No frontend change unless a label table mirrors `SurfaceLabels`.
- **Corrections found in the code:** the surface's press no longer goes through `pressByUuid` (session 4
  split it into `planByUuid` and `apply`), and before this session the arm pad's venue-hold refusal from a
  surface was only a log line: `SurfaceActions.pressPad` now announces a surface press's refusal as
  `effects.skipped` (`VENUE_HOLD`, source `SURFACE`) through `EffectsService.announceSurfaceRefusal`.
  An OSC press does not announce (it has its own reply and log), and a REST press still answers 409
  alone, so a window is not told twice. Session 4's behaviour changed in three places: an Include press
  of the arm pad answers 400 `INCLUDE_NEEDS_CUE` even remotely, since the effects gate now runs only
  for a non-Include press (an Include never arms); the no-show refusal of an arm-pad press carries
  `NO_SHOW` (REST body and the surface/OSC answer) rather than no code or `GO_REFUSED`; and the layout
  write's refusal reads `Bank 'X': A pad must …`. `BindingHealthEvaluator` needed nothing: the
  desk's health context already counts every pad whose kind is decided, the arm pad included; the test
  asserts it. The publisher takes `EffectsService.armed` as a value, since the service outlives a show,
  and refreshes on `armed` alone, so an extension or a fired cartridge sends nothing. The label is
  *Pad · Arm pyro*, and its light reads *Lit while the pyro is armed.* (`SurfaceNames.functionPads`). No
  frontend table mirrors these. The lapse and a stack stop reach the LED only as the arm they publish,
  which `EffectsRoutesTest` already drops on both, so the publisher's test drives the published state.

## 6. Migration

- **Step 20 (session 1):** drops `effect_tube_state`. Every tube is empty after the upgrade (D1);
  the release note says to switch cartridges on.
- **Step 22 (session 3):** rebuilds `cue_events` with `patch_id` and `trigger` nullable and the
  `cue_event_tube_or_all` CHECK. Rows carry over unchanged. (Step 21 is `LegacyColourMigration`.)
- **Step 23 (session 4):** rebuilds `busk_pads` with `desk_function` and the five-arm CHECK.
- **Sync:** session 3 takes `formatVersion` 64 and session 4 65 (63 is the running-bank plan's), each moving `minReader` with it.
  Session 1 changes no portable data.

Step numbers are the next free ones at writing; a session takes the next free number if another
plan has taken one.

## 7. Explicitly out of scope

- A surface binding that arms without a busk pad, and a lit `fire` binding.
- An OSC address for the arm or a fire.
- An MCP tool that arms, fires or sets a cartridge.
- A phone Pyro view.
- Counting cartridges or shots, and a cartridge that empties itself after a fire.
- Extending the arm from the pad, an arm with no lapse, and a per-desk arm length.
- Other desk-function pads (blackout, tap); D9's column leaves room.

## 8. Follow-ups

Session 5 touches the surface feedback path and session 4 adds a pad press an operator on the public
listener must not have without *Allow effects*; D10 is that gate, and its test is in session 4. No
session adds an inbound WS command, touches the FX tick or the Art-Net output path. Session 1 files
nothing. If session 2 leaves the *Next* line out, it files a follow-up for it.

## 9. Verification

- **Session 1:** after the upgrade both Twin Shots read *empty* and an armed hold fires nothing.
  Chris switches tube A on, arms, fires, sees *fired* with the time, and fires it again.
- **Session 2:** with three cartridges set across two cannons, *Hold to fire all loaded (3)* pulses
  three channels and leaves the fourth idle (the DMX sheet shows it); in Blind all four draw.
- **Session 3:** a cue with *All loaded tubes* fires on an armed GO and is skipped and announced on
  an unarmed one; pushed and pulled to a second desk it arrives intact, and an older desk refuses
  the repo.
- **Session 4:** the *Arm pyro* pad arms, counts down and disarms; pressed through a remote session
  with *Allow effects* off it is refused.
- **Session 5:** on the rig, the surface pad showing *Arm pyro* lights on a press, goes out at the
  lapse and when a stack stops, and stays lit in Blind (`manual-validation.md`).
