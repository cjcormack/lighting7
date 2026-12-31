# WebSocket Protocol Engineering Documentation

The desk's real-time channel: one endpoint, one polymorphic message envelope, **172 message types**
(64 inbound, 108 outbound) across twenty-five domain families. This document is the inventory and the
rules that govern it.

The inventory below is generated from the `@SerialName` declarations, which are the wire contract.
To re-check it after adding a message:

```bash
grep -rn '@SerialName' src/main/kotlin/uk/me/cormack/lighting7/plugins/*.kt
```

Anything in `plugins/` carrying a `@SerialName` and extending `InMessage`/`OutMessage` is on the
wire and belongs in a table here.

## Conventions

These are the rules the socket settled on in the post-refactor sweep (backend item F5). They are
the WS counterpart of [`api-conventions.md`](api-conventions.md), and the same decision sits
behind them: **normalize hard, no aliases.** A renamed message is renamed, not dual-emitted —
there is one client, in one adjacent repo, so a compatibility alias would only be a second
spelling that never dies.

### Naming

Message names are **dotted namespaces**: `family.verb` — `speedMasters.state`,
`programmer.clearAll`, `surfaceIdentify.begin`, `surfaceBank.bindingsChanged`. The family names the
client cache or subsystem the frame belongs to; it does **not** name the server component that
emits it (`speedMasters.listChanged` is fired from `BroadcastSocket.kt`'s fixtures listener, and
that is fine).

The flat `somethingHappened` names — `channelState`, `lookListChanged`, `cueRunStateChanged`,
`fixturesChanged` — are the older scheme. They are left alone deliberately: they are whole
families spelled consistently, and renaming them buys nothing but a client edit. What was *not*
left alone is a flat name sitting inside an otherwise-dotted family, because that is the one case
where a reader cannot tell which convention applies. Both were fixed:
`speedMasterListChanged` → `speedMasters.listChanged`, `surfaceBindingsChanged` →
`surfaceBank.bindingsChanged`.

New messages take the dotted form.

**Adding a frame needs no registration** — `OutMessage` is a sealed hierarchy and kotlinx
enumerates its subclasses at compile time — **but adding a domain does**: its intermediate
(`FooOutMessage`, `FooInMessage`) goes in the root's `@SealedIntermediates` list in
`SocketMessages.kt`. That list is what keeps the generated serializer current. kotlinx generates
the root's serializer in the root's file, and Kotlin's incremental compiler recompiles a file only
when something it *references* changes; a leaf added, removed or renamed under an intermediate in
another file changes the intermediate, and the serializer's own reference to it is
plugin-generated and untracked. Without the list, the build goes green and the first send fails
with `Serializer for subclass '…' is not found in the polymorphic scope of 'OutMessage'` (or, for a
deleted leaf, `NoClassDefFoundError` naming it), until `./gradlew :compileKotlin --rerun-tasks`.
The class literals in the annotation are tracked references, so a listed intermediate's changes
recompile the root with it. A *direct* subclass of a root needs no entry: the root's own metadata
lists it, so the compiler already recompiles the root's file for one — `BootProgressStateOutMessage`
is safe in `BootSocket.kt`. Each case was reproduced against the incremental compile before
the list went in; see `SealedSerializers.kt`.

`SealedSerializerScopeTest` enforces the list: it scans every `@Serializable` sealed hierarchy in
the main source set, and fails when a root's `@SealedIntermediates` misses an intermediate (or names
something that is not one) — on a clean build too, so CI catches a new domain before any
incremental build has gone stale. The same scan checks every leaf against its root's serializer,
which catches staleness itself in a local `./gradlew test`. The rule is not WebSocket-specific: any
other hierarchy that grows an intermediate needs the annotation on its root, and the test will say
so.

The startup guard stays as the backstop. Staleness reached a desk once, as the since-deleted
`tunnel.state` — every admin socket closed on connect — so `configureSockets` runs `SocketMessageScope.verify()` first,
comparing each root's leaves (walked through `sealedSubclasses`, fresh because a leaf's metadata
lives in its intermediate) against the generated serializer (the stale half). A mismatch refuses to
start the desk, naming every stale frame, the rebuild command, and any intermediate missing from
`@SealedIntermediates` as the likely cause. It fired again for `projectDetailsChanged`, a leaf
added under `BroadcastOutMessage` — the failure that prompted the list.

### Snapshot rule

**Every stateful family pushes its snapshot on connect.** A client should be able to render the
desk from the connect burst alone, without asking for anything.

The request messages (`channelState`, `fxState`, `programmer.state`, `speedMasters.state`,
`surfaceScaler.state`, …) stay, but their only remaining job is **explicit resync** — a tab
coming back from the background, a client that thinks it has drifted. They are not the way
initial state arrives, and a client that still asks on open just gets the frame twice.

Three mechanisms satisfy the rule, and only three:

- an explicit `scope.sendSnapshot { … }` in the family's `setupXxxSubscriptions`, for state that
  outlives a project switch;
- a subscription to a **`StateFlow`** (or a `combine` of them), which always carries a current
  value; or
- for state on the show, a cold `flow { emit(snapshot) }` handed to `scope.subscribeShow`, which
  sends it at connect and again for every show a switch or reload brings in (`programmer.state`
  with `provenanceState`, `speedMasters.state`).

A **replay-1 `MutableSharedFlow` does not count.** Its replay cache is empty until something has
happened, so the snapshot arrives only on a desk where the thing has already happened once —
which is exactly the case a fresh client cannot detect. `ParkManager.parkStateFlow` and
`FxEngine.fxStateFlow` were both this, and are both `StateFlow` now, so "nothing is parked" and
"no FX are running" are values rather than silence.

`.drop(1)` is likewise not a way to suppress a connect frame. It suppresses the first *event*,
which on a flow whose replay cache happens to be empty is the first real one — the bug that used
to leave a WebSocket's fixtures listener bound to the outgoing project after the very first
project switch.

Pure event streams — `*ListChanged` invalidations, `cloudSync*`, `programmer.entryChanged`,
`speedMasters.changed`, `effects.fired`, `effects.skipped` — have no snapshot and push nothing on connect. That is not an exception to
the rule; they simply are not state.

### Reply conventions

A write arriving over the socket is answered in one of three ways, and all three are in the
codebase today:

1. **Full family snapshot.** `speedMasters.setBpm` and `.tap` both answer `speedMasters.state`.
2. **Narrow ack or delta.** `removeFx` answers `fxChanged(REMOVED, id)`; `programmer.setBlind`
   answers `programmer.blindState`.
3. **No reply at all** — the mutation lands and the family's change stream carries it back, to
   this client along with every other. `surfaceEncoderBank.set`, `surfaceScaler.setBlackout`,
   `parkChannel` and `updateChannel` all work this way.

**For new operations, pick (3).** Everything this socket controls is shared desk state, so a
unicast reply is at best redundant with the broadcast and at worst the reason two tabs disagree:
a reply-only path leaves every other client stale, which is precisely the bug that put the
programmer layer stack on a broadcast subscription rather than trusting `handleProgrammer`'s
unicast reply. If a client needs confirmation that its own frame was the cause, that belongs in
the broadcast payload, not in a second private message.

(1) remains right where a write is a *retune* of something the client is holding a live model of
and the whole family is small — the speed-master bank is four rows. (2) is right for a failure
reply, where there is no state change to broadcast; see `fxError`.

## Connection

**Endpoint**: `ws://localhost:8413/api` — the only WebSocket route in the app.

**Plugin configuration** (`Application.configureSockets`, `plugins/Sockets.kt`):

```kotlin
install(WebSockets) {
    pingPeriod = 15.seconds
    timeout = 15.seconds
    maxFrameSize = Long.MAX_VALUE
    masking = false
    contentConverter = KotlinxWebsocketSerializationConverter(Json)
}
```

Keep-alive is Ktor's protocol-level ping; **there is no application-level `ping` message**, and a
client that sends one gets the undeserializable-frame path (logged and ignored), not a pong.

**Auth**: the upgrade is accepted and then closed with code **4401** if the desk has accounts and
`resolveCaller` (`auth/AuthGate.kt`) finds no signed-in caller — a browser cannot read a 401 on an
upgrade response, but it can read a close code. That is a valid session cookie, or, on the public
listener, a remote session's bearer token through the cloud (`docs/cloud-engineering.md` §"Remote
sessions"); the close's reason is the bearer's refusal code, `CLOUD_ACCOUNT_NOT_LINKED` for an
unlinked session, else `unauthenticated`. Bootstrap-open mode (zero accounts) admits everyone,
mirroring the REST gate. The same 4401 is used for **live revocation**: `AuthService.revocations` is
collected per connection, so disabling an operator or resetting their password closes their
already-open socket instead of leaving it streaming, and a remote session's socket waits on
`RemoteSession.ended` and closes the moment that session ends. See [`desk-accounts.md`](desk-accounts.md).

## Architecture

One `webSocket("/api")` handler, one `SocketScope` per connection, and a file per domain. The
handler itself only routes; every family owns its messages, its handler and its subscriptions.

```
                        ┌──────────── WS frame in ────────────┐
                        ▼                                     │
 ┌───────────────────────────────────────────────────┐        │
 │ plugins/Sockets.kt — webSocket("/api")            │        │
 │                                                   │        │
 │  1. resolveCaller → close 4401 if no session      │        │
 │  2. SocketScope(session, state, user)             │        │
 │  ── pre-warm-up band (touches no state.show) ──   │        │
 │  3. revocations, remote end  → close 4401         │        │
 │  4. setupMachineSubscriptions                     │        │
 │  5. bootProgress.flow → bootProgressState, until  │        │
 │     isShowReady (return on FAILED)                │        │
 │  ── show-scoped band ──────────────────────────   │        │
 │  6. setupBroadcast/Park/Fx/Project/Surface/       │        │
 │     CloudSync/Programmer/SpeedMaster Subscriptions│        │
 │  7. for (frame in incoming) → handleXxx(scope, m) │────────┘
 └───────────────────────────────────────────────────┘
        │                              │
        │ scope.send(OutMessage)       │ scope.subscribe(flow) { … }
        ▼                              ▼
 ┌──────────────────┐   ┌───────────────────────────────────────────┐
 │ per-connection   │   │ sources                                   │
 │ session channel  │   │  Fixtures ── FixturesChangeListener ──────│→ BroadcastSocket
 │                  │   │  FxEngine.fxStateFlow / provenance.flow   │
 │                  │   │  ParkManager.parkStateFlow                │
 │                  │   │  ProgrammerStore.layersFlow / lastIncluded│
 │                  │   │  SpeedMasterBank.changes / .beats         │
 │                  │   │  ProjectManager.projectChangedFlow        │
 │                  │   │  MidiRegistry / DeviceMatcher / banks     │
 │                  │   │  State.machineEventsFlow                  │
 │                  │   │  State.cloudSyncEventsFlow                │
 └──────────────────┘   └───────────────────────────────────────────┘
```

**Two bands, and the split matters.** Session revocation and `setupMachineSubscriptions` are
registered *before* the boot warm-up gate, because they read nothing off `state.show`; a change
during warm-up would otherwise be lost rather than delayed, and a `FAILED` boot returns before the
show-scoped cluster is ever reached — leaving a desk whose show didn't start with no live account
administration, which is when you want it most. Everything else touches `state.show` (fixtures, FX
engine, programmer) and must wait for `isShowReady`.

**`FixturesChangeListener` is a per-project listener.** It hangs off `show/Fixtures.kt`, whose
instance is replaced wholesale on project switch, so `setupBroadcastSubscriptions` re-registers on
`projectChangedFlow` and returns an unregister function for teardown. Machine-scoped state
(accounts, install row, updates) deliberately does **not** ride it — see `MachineSocket.kt`.

**A flow on the show is subscribed through `SocketScope.subscribeShow`, never `subscribe`.** A
project switch, and a reload, build a new `Show`, and the browser keeps its socket open across
both, so `scope.subscribe(state.show.x.flow)` binds the show that was live at connect and goes
quiet when it is replaced — until the tab reloads. `subscribeShow({ show -> flow }) { frame -> … }`
asks for the flow again on every `projectChangedFlow` event (`flatMapLatest`, behind a rendezvous
buffer so a slow tab still skips frames upstream). A family whose snapshot is an explicit push gives
it its own `subscribeShow` of a one-frame flow, so a switch re-sends it — concurrently with, and
unordered against, the family's live frames: `programmer.state` with `provenanceState`, and
`speedMasters.state`. The programmer's resync matters beyond the values: the incoming show's
`programmerRevision` counts from zero again, and a client compares revisions for change, so the
snapshot is what lands it on the new count. `grandMaster.state`,
`stackFxAmount.state` and `surfaceScaler.state` predate the helper and spell the same
`flatMapLatest` out by hand. `ShowFollowingSubscriptionsTest` holds a socket open across a switch.

**`subscribe` has subscribed when it returns.** It starts its collector undispatched, so a hot flow
handed straight in has this socket's subscriber before setup moves on, and so before the frame loop
handles anything the socket sends. A replay-0 broadcast has nothing to replay, so a collector that
started later could miss one the socket had just set off. That happened to `WindowsSocketTest`'s
window, which sent `windows.viewOptions` straight after its snapshot and never heard its own echo.
`effects.fired` and a session revocation have the same gap. A `StateFlow` handed straight in
therefore has its current value sent from setup itself. A flow through a channel-based operator
(`buffer`, `conflate`, `combine`, `flatMapLatest`, `flowOn`) starts its upstream in a coroutine of
its own and gets no such guarantee. That covers every `subscribeShow`, `history.state`,
`grandMaster.state`, `stackFxAmount.state` and the surface scaler and devices frames, so the burst
still has no guaranteed order (§"Connection lifecycle"). `SocketScopeSubscribeTest` holds this.

## Domain families

| Family | File | In | Out | Handler | Subscriptions |
|---|---|---|---|---|---|
| Boot | `BootSocket.kt` | — | 1 | — | inline in `Sockets.kt` |
| Broadcast | `BroadcastSocket.kt` | — | 18 | — | `setupBroadcastSubscriptions` |
| Busk page | `BuskSocket.kt` | 1 | 1 | `handleBusk` | `setupBuskSubscriptions` |
| Channel | `ChannelSocket.kt` | 4 | 3 | `handleChannel` | via Broadcast's listener |
| Check | `CheckSocket.kt` | 1 | 1 | `handleCheck` | `setupCheckSubscriptions` |
| Cloud sync | `CloudSyncSocket.kt` | — | 6 | — | `setupCloudSyncSubscriptions` |
| Effects | `EffectsSocket.kt` | — | 3 | — | `setupEffectsSubscriptions` |
| FX | `FxSocket.kt` | 6 | 3 | `handleFx` | `setupFxSubscriptions` |
| Grand master | `GrandMasterSocket.kt` | 1 | 1 | `handleGrandMaster` | `setupGrandMasterSubscriptions` |
| Stack FX amount | `StackFxAmountSocket.kt` | 1 | 1 | `handleStackFxAmount` | `setupStackFxAmountSubscriptions` |
| Move in dark | `MoveInDarkSocket.kt` | — | 1 | — | `setupMoveInDarkSubscriptions` |
| Show time | `ShowTimeSocket.kt` | — | 1 | — | `setupShowTimeSubscriptions` |
| Hand | `HandSocket.kt` | 2 | 1 | `handleHand` | `setupHandSubscriptions` |
| History | `HistorySocket.kt` | — | 1 | — | `setupHistorySubscriptions` |
| Locate | `LocateSocket.kt` | — | 1 | — | `setupLocateSubscriptions` |
| Machine | `MachineSocket.kt` | — | 4 | — | `setupMachineSubscriptions` |
| Park | `ParkSocket.kt` | 3 | 1 | `handlePark` | `setupParkSubscriptions` |
| Programmer | `ProgrammerSocket.kt` | 15 | 12 | `handleProgrammer` | `setupProgrammerSubscriptions` |
| Project | `ProjectSocket.kt` | 1 | 2 | `handleProject` | `setupProjectSubscriptions` |
| Recent values | `RecentValuesSocket.kt` | 1 | 1 | `handleRecentValues` | `setupRecentValuesSubscriptions` |
| Rig safety | `RigSafetySocket.kt` | — | 1 | — | `setupRigSafetySubscriptions` |
| Scenery | `ScenerySocket.kt` | — | 1 | — | `setupScenerySubscriptions` |
| Selection | `SelectionSocket.kt` | 3 | 1 | `handleSelection` | `setupSelectionSubscriptions` |
| Speed masters | `SpeedMasterSocket.kt` | 4 | 4 | `handleSpeedMasters` | `setupSpeedMasterSubscriptions` |
| Stage render | `StageRenderSocket.kt` | — | 1 | — | `setupStageRenderSubscriptions` |
| Surfaces | `SurfaceSocket.kt` | 11 | 14 | `handleSurface` | `setupSurfaceSubscriptions` |
| Windows | `WindowsSocket.kt` | 4 | 4 | `handleWindows` | `setupWindowsSubscriptions` |

Eleven families are outbound-only and therefore have no dispatch arm in `Sockets.kt`: Boot,
Broadcast, Cloud sync, Effects, History, Locate, Machine, Move in dark, Rig safety, Scenery and Stage render. Channel is the odd one: its three messages are declared in
`ChannelSocket.kt` and answered there on request, but every *unsolicited* one is fired from
`BroadcastSocket.kt`'s `FixturesChangeListener`, which is also where its connect snapshot lives —
so the family has no `setupChannelSubscriptions` of its own.

## Client → Server (63)

Every inbound frame is `{ "type": "<name>", …fields }`. Fields with a default are optional.

### Channel — `ChannelSocket.kt`

| Message | Fields | Effect |
|---|---|---|
| `channelState` | — | Resync: replies `channelState` with the whole output buffer |
| `universesState` | — | Resync: replies `universesState` |
| `channelMappingState` | — | Resync: replies `channelMappingState` |
| `updateChannel` | `universe: Int`, `id: Int`, `level: UByte`, `fadeTime: Long` | Raw channel write, routed through the programmer. No reply — the change arrives via `channelState` |

`updateChannel` is a compatibility shim for the Channels debug view and legacy fixture sliders.
Slider- and setting-backed channels lift to an attribute-level programmer entry; a colour
sub-channel lifts to the whole `rgbColour` attribute (freezing the sibling components); position
axes and channels with no backing attribute stay channel-shaped in the programmer's sideband. All
three are released by Clear.

Two kinds of channel take no write at all, dropped with a log line since the frame has no reply: a
one-shot trigger's channel or its arm (`TriggerOutput.ownerOf`, stage-view session 9), and a fixture
command's **dedicated** channel (`CommandOutput.ownerOf`, fixture optics session 7) — the Revolution's
reset channel, the Robe's control channel — which the desk holds idle between commands. A command's
*shared* channel (the MAC 250's shutter) takes the write like any attribute channel, and the output's
band guard sends a level in a command's band as idle. Fixture commands add **no** frame: they run over
REST (`POST …/patches/{id}/commands/{command}`), so the socket gains no operation and
`FU-AUTH-WS-PER-MESSAGE` stays unfired.

Which attribute a channel belongs to is `CascadePublisher.resolveChannelCoveringKey` — the one
channel→attribute lookup, read from `AttributeChannelWriter.channelKeyIndex`: one walk of the register
per `Fixtures.structureVersion`, shared with the `channelMappingState` frame's per-address
`attributes`. It reaches the **heads** of a multi-head fixture, so a head's channel
lifts to that head's attribute under its element key exactly as a whole fixture's does. Where
several keys drive an address, a single-channel attribute wins (a bundled amber is `amber`, a pan
axis `pan`) and otherwise the aggregate spanning it (`rgbColour`, `position`). Record, Clear, Blind
and provenance read a sideband slot through the same lookup.

### Park — `ParkSocket.kt`

| Message | Fields | Effect |
|---|---|---|
| `parkState` | — | Resync: replies `parkState` |
| `parkChannel` | `universe: Int`, `channel: Int`, `value: UByte` | Parks a channel; lands on the next frame of that universe. On a show on a venue it is the show's own park, replacing the venue's for this show and dropping a release of the channel. A refusal — a trigger's firing level, a command's band, an operator's park on a venue — is a unicast `parkError` |
| `unparkChannel` | `universe: Int`, `channel: Int` | Releases the park. On a show on a venue, a venue park is **released** for this show (the version untouched) and the show's own park over a venue park brings the venue's back. No reply |
| `restoreChannelPark` | `universe: Int`, `channel: Int` | A show on a venue: takes the venue's park back — drops the show's release of the channel, and its own park over the venue's. No reply |

A venue's parks are its rig: while the current project is a **venue**, an operator's `parkChannel`,
`unparkChannel` or `restoreChannelPark` is refused with `parkError VENUE_ADMIN_ONLY` and changes
nothing (venue plan D3; a zero-user desk's socket counts as an admin). In a show either role parks.
See `docs/fixtures-engineering.md` §"Venue parks".

### FX — `FxSocket.kt`

| Message | Fields | Effect |
|---|---|---|
| `fxState` | — | Resync: replies `fxState` |
| `removeFx` | `fxId: Long` | Replies `fxChanged(REMOVED, id)` |
| `pauseFx` | `fxId: Long` | Replies `fxChanged(UPDATED, id)` |
| `resumeFx` | `fxId: Long` | Replies `fxChanged(UPDATED, id)` |
| `bypassFx` / `endBypassFx` | `fxId: Long` | `POST` / `DELETE /fx/{id}/bypass` as frames. Replies `fxChanged(UPDATED, id)` \| `fxError` (`FX_NOT_FOUND`; `FX_NOT_PROGRAMMER` for a bypass of an FX the programmer does not hold) |
| `clearFx` | — | Replies `fxChanged(CLEARED)` |
| `programmer.moveFx` | `fxId: Long`, `above: Long?` | Replies `fxChanged(UPDATED, id)` per FX whose priority moved \| `fxError` |
| `programmer.fxToFront` | `fxId: Long` | Replies `fxChanged(UPDATED, id)` \| `fxError` |
| `updateFx` | `fxId: Long` plus every `PUT /fx/{id}` field (`fxType?`, `parameters?`, `cycle?`, `blendMode?`, `phaseOffset?`, `order?`, `elementMode?`, `elementFilter?`, `timing?`, `speedMasterUuid?`, `rateSpeedMasterUuid?`, `ownBpm?` and `natural?` — fx-speed plan D3, D4, a beat FX's Own tempo (a new tempo keeps the phase) and a wall-clock FX's Natural, each refused beside a master, the old `seconds?` still read by D5; `amount?`, `direction?`, `runs?` and `runForever` — effects plan session 1, edited with the phase kept; `spread?`, `wings?`, `segments?`, `parts?` — session 2, the spread's shape, `parts: 0` off, wings refused under a mirrored order; `spreadUnit?` — fx-settings plan session 4, `CYCLE` or `STEP` (the spread in the FX's own steps), refused on an FX with no steps; `start?` — moving-head-fx plan session 5, `FREE`, `RESTART`, `NEXT_BEAT` or `NEXT_BAR`, counting again from the next pass; `targets?` — apply-model plan session 2, the heads the edit is for, naming some of them splits them off) | Replies `fxChanged(UPDATED, id)` \| on a split `fxChanged(REMOVED, id)` then `fxChanged(ADDED, copy)` per copy, the edited first \| `fxError` |

Adding FX is REST (`POST /api/rest/fx/add`), not WS. **Updating one is both**: `updateFx` is
`PUT /api/rest/fx/{id}` as a frame (fixture-fx-sheets plan W3), for a live FX editor whose every
drag is a write — a frame rather than a request per 50 ms, and P4 gives it the FX family's spelling
rather than the boards' `fx.update`. Both doors call one parse, `applyFxUpdate` in
`routes/lightFx.kt` — the strict coercion (`FxSpecCoercion.Strict`), the output-type check, the
master-uuid check — so the two cannot drift, and `FxLiveEditRoutesTest` pins the frame's field list
to the request's. The id and the phase are kept (`FxEngine.updateFx`); a type swap takes the
new type's timing source with it, as the add path does. A refusal decides before anything moves.
`targets` naming some of the FX's heads is the split (apply-model plan §3.4): the FX becomes
one instance per head it paints, each where it was, and the named heads' copies take the edit, so
the frame answers the FX `REMOVED` and each copy `ADDED` rather than `UPDATED`. Only a Local
FX splits — `fxError` `FX_SPLIT_LAYER_FX` for a programmer layer's, `FX_SPLIT_NOT_LOCAL` for
a cue's or a manual one — and a shape change sent with some heads is `FX_UPDATE_REFUSED`. See
`fx-engineering.md` §"Local FX follow the selection".
It is gated exactly as `pauseFx` and `removeFx` are — an operator gesture on both roles, so
`FU-AUTH-WS-PER-MESSAGE`'s trigger (an *admin-only* operation gaining a socket command) does not
fire.

`programmer.moveFx` (FX editor plan §3.5) is the FX family's frame despite its `programmer.` name: it
re-ranks a **Local** FX among the Local FX in the programmer band — directly below `above`'s FX, or at
the bottom for a null `above` — and so answers in the FX family's frames, `fxChanged(UPDATED)` for
each FX whose priority moved (none when nothing moved) or `fxError` keyed by the moved FX:
`FX_MOVE_NOT_LOCAL` when it or `above` is not Local, `FX_NOT_FOUND` when either is not running. It
changes priorities only; nothing restarts and nothing is stored. An operator gesture, gated as
`updateFx` is, so `FU-AUTH-WS-PER-MESSAGE` does not fire either; `GESTURE` in
`TraceSampling.WS_MESSAGES`. See `fx-engineering.md` §"Programmer suppression and the priority band".

`programmer.fxToFront` (hall-notes D5) is *Bring to front*: it dates a programmer-band FX now
(`FxEngine.bringFxToFront`), so an Override FX a later value held back takes those heads back until
a value is written after it. Its priority, phase and settings are untouched. It answers
`fxChanged(UPDATED)`, or `fxError` keyed by the FX: `FX_NOT_FOUND`, or `FX_NOT_PROGRAMMER` for an FX
below the programmer band. It takes a programmer history step for a Local FX, so ⌘Z puts the old date
back. An operator gesture, `GESTURE` in `TraceSampling.WS_MESSAGES`; `FU-AUTH-WS-PER-MESSAGE` does not
fire. Where it is held back after that is the next `fxState`'s `heldBackHeads`.

### Project — `ProjectSocket.kt`

| Message | Fields | Effect |
|---|---|---|
| `projectState` | — | Resync: replies `projectState` |

Switching project is REST; the socket only reports it (`projectChanged`).

### Selection — `SelectionSocket.kt`

| Message | Fields | Reply |
|---|---|---|
| `selection.set` | `targets: [{type, key}]`, `families?: [String]`, `sourceName?: String` | none — `selection.state` broadcast |
| `selection.toggle` | `target: {type, key}`, `sourceName?: String` | none — `selection.state` broadcast |
| `selection.setFamilies` | `families?: [String]` (absent or empty = every attribute), `sourceName?: String` | none — `selection.state` broadcast |
| `selection.clear` | — | none — `selection.state` broadcast |
| `selection.subselect` | `mode: String` (`ALL` · `ODD` · `EVEN` · `FIRST_HALF` · `SECOND_HALF` · `INVERT` · `NEXT` · `PREV` · `MASTERS`), `sourceName?: String` | none — `selection.state` broadcast; an unknown mode is dropped with a log line |

The desk's one shared selection (`state/DeskSelection.kt`, `docs/lighting-composition-model.md`
§"Tier 2 — Programmer"). `toggle` is head-by-head: a group all of whose members are selected is "in", and
toggling it off narrows the entries that covered it (`fx/TargetCoverage.kt`, the rule a busk press
applies to a sibling layer). `setFamilies` is the family pill's write (apply-model plan D3): the
mask alone, the heads kept, so a client never sends back heads it may have heard of late — a `set`
from the pill would undo a toggle of the same window's still on its way. A write that changes
nothing sends no frame. No resync request: the family is `StateFlow`-backed, so a subscription is
the snapshot.

**`subselect` rewrites the targets over the rig order** (busk-further plan D12,
`docs/lighting-composition-model.md` §"The rig"): the Elements chip and the `SelectionCells` /
`SelectionNext` / `SelectionPrev` buttons share this one op, so *Next* walks the same rig on a
button and on a screen. The mask is kept and `source` stamped as for any write.

**The attribute mask is part of the selection** (multi-screen plan D2): `set` replaces the whole
fact — `families` absent or empty is every attribute, a name outside `AttributeFamily` is
dropped as the client's `parseAttributeMask` drops one — `toggle` edits the heads and keeps the
mask, `clear` drops both, and a fixture reload's prune keeps both. **`source` is never in a
payload**: the handler stamps it from the writing socket's own name (D7). This session that name is
the frame's optional `sourceName`, remembered on the `SocketScope` so a later write from the same
socket carries it without repeating it; session 2's windows registry replaces it with the announced
identity. A socket that has never named itself stamps no source — the last mover is unknown, not
the previous one. A MIDI write stamps `{kind: "surface"}`.

### Windows — `WindowsSocket.kt`

| Message | Fields | Reply |
|---|---|---|
| `windows.announce` | `windowId`, `name`, `view`, `fullscreen?` (default false), `follows?` (default true), `viewOptions?: {String: String}` (default absent) | none — `windows.state` broadcast |
| `windows.show` | `targetId`, `view` | none — rebroadcast as `windows.show` |
| `windows.rename` | `targetId`, `name` | none — rebroadcast as `windows.rename` |
| `windows.fullscreen` | `targetId`, `on` | none — rebroadcast as `windows.fullscreen` |
| `windows.follow` | `targetId`, `on` | none — rebroadcast as `windows.follow` |
| `windows.viewOptions` | `targetId`, `view`, `options: {String: String}` | none — rebroadcast as `windows.viewOptions` |

`viewOptions` is a window's **per-view options** — for the busk view its `focus`,
`sheet` and page facts (busk-further plan D13), and under every live view `immersive` (`on` |
`off`, busk-chrome plan D9: a window's fact, riding here because a top-level announce key would
drop the frame), and for the Stage view its `viewpoint` — a camera (`orbit` | `eye` | `plan` |
`front` | `side`, stage-view plan session 1), a saved `stage_viewpoints` row by its uuid
(session 2) or an unsaved seat, `seat:<seating uuid>:<seat id>` (session 3), and its `source` — the
vis source, `output` | `outputProgrammer` | `programmer` | `nextGo` | `edit` (session 3; the Screens
row offers Output and Next GO, and *Cue in edit* only while the window shows one) — under `edit` its
cue rides beside it as `editEntry` or `editCue`, applied only with one (show-cue-editing plan §3.7) —
its `workLights` — `off` | `on` (stage-view menu plan D8; the
Screens row's *Work lights · Off | On*) — and its `bodies` — `plain` | `colour` (tables-colours plan
D12; the Screens row's *Bodies · Plain | By colour*) — and its `movesInDark` — `on` | `off` (move-in-dark plan
D11; the View menu's *Moves in dark*, no Screens segment); the Stage view is not a live view and carries no `immersive`) — announced as a free `String → String` map and carried back on `windows.state`
verbatim, so the registry and the Screens sheet never learn a view's vocabulary. The
command sets them on one window **for that view only**: the target applies the options to its own
tab facts if it is showing `view` and ignores the frame otherwise, then re-announces, which is how
the registry learns them; nothing is written server-side. A client that predates the field omits it
and still announces. The two window-addressed MIDI targets (`BuskFocusSet`, `BuskSheetToggle`) send
this same frame to every connected row of a name, carrying the view that row announced.

`windows.follow` links the target to the desk selection (`on: true`) or gives it its own
(`on: false`) — the Screens sheet's *Selection · Desk | This window* segment (desk-follow plan D4).
It has `windows.fullscreen`'s exact shape, and it is a command of its own rather than a
`viewOptions` entry because follow belongs to the window, not to one of its views. The target
applies it and re-announces `follows`; nothing is written server-side. The target may **refuse** an
`on: false` its own rule forbids (a busk window in Rig or Pads focus) — that is the client's call,
because only the target knows its focus — and re-announces anyway, so a stale row corrects itself.

The desk's registry of signed-in browser windows (`state/WindowRegistry.kt`, multi-screen plan
§3.4), and the family that lets one screen move another.

**A row is keyed by the socket, not by `windowId`.** `windowId` is the tab's own `sessionStorage`
uuid — durable across a reload, but *copied* by a duplicated tab, so it is not unique; the row's
`id` is minted server-side per connection (`SocketScope.id`) and that is what everything addresses.
The row lives exactly as long as its socket: `announce` on the way in, removal in the connection's
`finally`, so a closed window disappears with no heartbeat. `announce` is sent on **every** socket
open and on every change — a route navigation, full screen, follow/local, a rename — and a
re-announce replaces that socket's row in place rather than appending one.

**The five commands are rebroadcast verbatim to every socket, sender included** (D11), the pattern
`busk.layoutChanged {pageIds}` uses: a `targetId` that is not this window's matches nothing, so no
handler needs a session lookup and the Screens sheet on every window sees the gesture. Nothing is
written server-side by a `rename` or a `follow` — the *target* applies it and re-announces. A command whose
target is disconnected is simply lost, and that is legible: that window's `view` in `windows.state`
does not move (`FU-WINDOWS-SHOW-OFFLINE`).

The family is **machine-scoped**: registered in the pre-warm-up band of `Sockets.kt` beside
`setupMachineSubscriptions`, and *not* cleared by `State`'s project collector, because a window
outlives a project switch and its `view` carries the project id. A registry in the show band would
announce nothing until the desk was warm, and the desk chip would read *Desk* for the wrong reason
(plan §10). Nothing is persisted and nothing is a table, so `SyncCoverageTest` gains no row.

### Hand — `HandSocket.kt`

| Message | Fields | Reply |
|---|---|---|
| `hand.pickUp` | `kind: "PALETTE" \| "LOOK" \| "CUE"`, `id: Int` | none — `hand.state` broadcast |
| `hand.drop` | `uuid?: String` (absent = drop whatever is held) | none — `hand.state` broadcast |

The desk's one **held record**, picked up on any window and placed on any other (multi-screen plan
§3.5, `state/HandState.kt`). It is the cross-window move, chosen over a pointer drag because the
window that saw the press keeps the pointer for the whole gesture, so the neighbour never receives
a pointer event of its own.

**There is deliberately no `hand.place`** (D12). Every target a place can land on already has a
mutation with its own validation — `POST /busk/banks/{bankId}/pads`, `assignCueSlot`,
the palette or Look press, `patchProjectCue` through `buildCueInput` — so one frame that placed would
reimplement four of them behind one name, and the four would drift. **A place is the placing
window's own mutation followed by `hand.drop`**, and Undo takes that mutation's history entry back (the rig row's place keeps an inverse). The
desk's whole share of a place is letting go.

`hand.pickUp` resolves `{kind, id}` **in the current project and nowhere else**, so a stale id from
another project picks nothing up rather than putting another project's row in the hand. A pick-up that
resolves nothing is dropped with a log line and no reply, as is an unknown `kind`: like every write
in this family it has no error channel, and the client sees the `hand.state` it already has. There
is no `pickedUpOn` field — who picked it up is the socket's own announced window, stamped by the
handler through the same `SocketScope.selectionSource` that stamps `selection.state`'s `source`
(D7), because a window that could send it could claim to be another.

**A second pick-up replaces**, and is not an error: the operator changed their mind, and there is no
other gesture that means it. `hand.drop` is idempotent and a drop that changes nothing broadcasts
nothing.

**A drop after a place should name what it is dropping.** A place is two independent round-trips —
the window's own mutation, then the drop — and another window may have picked something up in the
gap, so a bare `hand.drop` would clear an item this window never touched, on the very two-screen case
the hand exists for. With `uuid` the desk lets go only if that record is what it holds. Without it —
the chip's ×, Escape, and any client that predates the field — it lets go of whatever is there.

Every hold also carries a server-stamped `holdId`. It is what the timeout and the surface's place
match on, and it exists because `MutableStateFlow` conflates by `equals`: two pick-ups of one record
inside a single clock tick would otherwise be indistinguishable, the second assignment a no-op, and
the hand left with no armed timer.

**Project-scoped**, unlike `windows.*`: `State`'s project collector drops the hand, because the ids
it holds belong to one project's rows. Two other things end a hold — a **five-minute timeout** armed
on every pick-up, and a **reconcile** run from the `lookListChanged` / `paletteListChanged` /
`cueListChanged` listeners, so a record deleted while held leaves every window's chip. Reconcile is
about identity, not contents: a record *edited* while held keeps its place and its frozen face.
Nothing is persisted and nothing is a table, so `SyncCoverageTest` gains no row.

The **three MIDI doors** are `PickUpPad(padUuid)`, `HandPlaceInBank(bankUuid)` and `HandDrop`; a
button's place runs the same append `POST /busk/banks/{bankId}/pads` runs. See
`docs/midi-control-surface-engineering.md`.

### Venue hold — `VenueSocket.kt`

| Message | Fields | Cadence |
|---|---|---|
| `venue.hold` | `projectId?: Int`, `held: Boolean`, `pinned?: Int`, `installed?: Int`, `runAgainst: Boolean` | Connect snapshot + broadcast |

The live show's hold (venue plan P5, D7; session 6; `state/VenueHoldService.kt`): `held` while it is
behind its venue on output and every controller sends zero but for a park, `runAgainst` once the operator has lifted
that for the session, `pinned` the version the show uses and `installed` the venue's latest. A
standalone show, a venue and a show on its installed version send `held: false` with no versions.
**Outbound only**: *Run against* and Update are REST (`POST …/venue/run-against`, `…/venue/update`),
so the socket gains no operation and `FU-AUTH-WS-PER-MESSAGE` stays unfired. `StateFlow`-backed, so the
subscription is the snapshot; a frame moves when a load judges the hold (a switch, a reload, an
Update), when a publish or a venue pull installs a newer version (a live show that was not held then
reads `runAgainst`, never `held` — it is not blacked out mid-run), and on *Run against*. The client's
app-header chip reads *Blind · venue* from it and the venue banner draws held or running against.

Registered in the **show band** beside effects: the hold is the current project's.

### Busk page — `BuskSocket.kt`

| Message | Fields | Reply |
|---|---|---|
| `busk.setPage` | `pageId: Int` | none — `busk.pageState` broadcast |

Which busk page the desk is showing (`state/BuskPageState.kt`) — a desk fact of `selection.*`'s
shape, because a surface's *next page* button and a tab click are two ways of one gesture. A page
id that is not the current project's is ignored. Not to be confused with `busk.layoutChanged`,
which shares only the namespace: that one names pages whose **document** changed.

### Grand master — `GrandMasterSocket.kt`

| Message | Fields | Reply |
|---|---|---|
| `grandMaster.set` | `level: Double` | none — `grandMaster.state` follows |

The live project's grand master (venue-visit plan S5), clamped into 0–100; a non-finite level is
ignored. The Grand Master overview panel's fader, sent at frame rate (floored at 50 ms by the client), so it is
`CONTINUOUS` in `TraceSampling.WS_MESSAGES` and never traced. An operator gesture, so
`FU-AUTH-WS-PER-MESSAGE` stays unfired. `GET/PUT /projects/{id}/grand-master` reads and sets the
same value over REST, and a surface's `grandMaster` binding on a fader moves it too.

### Check — `CheckSocket.kt`

| Message | Fields | Reply |
|---|---|---|
| `check.level` | `level: Int` | none — `check.state` follows |
| `check.nudge` | `projectId: Int, key: String, pan: Double, tilt: Double, locatePan: Double, locateTilt: Double` | none — `check.state` follows |

`check.level` is the check's level, 0–255 and clamped (phone-views plan D11): the level strip on a
phone. Held for the next start when no check runs. `check.nudge` is the pad (D21): the fixture up's
whole offset off its locate, in coarse DMX steps, kept inside its range, with the pad's locate the drag
was drawn from; ignored unless `projectId` is on the rig, `key` is the fixture up and that locate is
still the pad's, so a frame from a phone that has not seen a step, a switch or a store of the locate
moves nothing. Both are sent at frame rate (floored at 50 ms by the client), so they are `CONTINUOUS` in
`TraceSampling.WS_MESSAGES`. Both roles (D26), so `FU-AUTH-WS-PER-MESSAGE` stays unfired. The commands are REST
(`POST /projects/{id}/check/start|step|end`, `PUT /projects/{id}/check`). See `docs/check-engineering.md`.

### Recent values — `RecentValuesSocket.kt`

| Message | Fields | Reply |
|---|---|---|
| `recentValues.record` | `key: String`, `value: String` | none — `recentValues.state` follows |

Puts one value at the front of the live project's list `key` (programmer-fixes plan D14–D17):
a value editor sends one when a gesture ends — a slider's commit, a picker's release, a field left,
a tap on a recent — never per frame, so it is a `GESTURE` in `TraceSampling.WS_MESSAGES`. A key or
value outside `state/RecentValues.kt`'s vocabulary is dropped and logged, and so is a `level:` key
naming an attribute no patched fixture has. A gesture of both roles on either listener, so
`FU-AUTH-WS-PER-MESSAGE` stays unfired. No REST, no MCP tool.

### Stack FX amount — `StackFxAmountSocket.kt`

| Message | Fields | Reply |
|---|---|---|
| `stackFxAmount.set` | `stackId: Int`, `amount: Double` | none — `stackFxAmount.state` follows |

One of the live project's stacks' FX amount (effects plan D10), clamped into 0–1; a non-finite
amount is ignored. A stack the live project does not have is dropped with a debug log — only a first
move reads the row, so a fader dragged at frame rate costs no database read after its first frame.
The *FX amount* slider's write, `CONTINUOUS` in `TraceSampling.WS_MESSAGES` and never traced; an
operator gesture, so `FU-AUTH-WS-PER-MESSAGE` stays unfired. `GET/PUT
/projects/{id}/cue-stacks/{sid}/fx-amount` reads and sets the same value over REST, and a MIDI
`stackFxAmount` binding moves it too.

### Show time — `ShowTimeSocket.kt`

| Message | Payload | Cast |
|---|---|---|
| `showTime.state` | `projectId: Int`, `running`, `runId?`, `recorded`, `nextRecorded`, `kind?`, `phase?`, `actLabel?`, `sceneLabel?`, `targetLabel?`, `elapsedMs?`, `remainingMs?`, `totalMs?`, `curtainAt?`, `intervalLengthMs?`, `cameDown` | Connect snapshot + broadcast |

The live show's show time (show-time plan D15; `docs/show-time-engineering.md`). `phase` is
`PRE_SHOW`, `ACT`, `INTERVAL` or `DOWN`, absent while the show is stopped and while it runs between
phases (a fresh run before its first GO, a resumed one before its next); `running` says whether the
show runs. `elapsedMs` is the time
since the phase began and `remainingMs` a countdown's time left (pre-show to `curtainAt`, an interval
to `intervalLengthMs`), negative once over, both **at send**: a client anchors them to its own clock on
receipt and ticks locally, so a wrong clock still counts right. `totalMs` is the running time at Down.
`actLabel`, `sceneLabel` and `targetLabel` (the act a countdown counts to, or, running between
phases, the act *Start act now* opens) are the bookmarks' titles,
or the stack's name for an act that is its stack. `runId` is the held run's uuid while it has a stored row, ended or
not; `recorded` says whether the held run is recorded (with none held, as `nextRecorded`), and
`nextRecorded` whether the next run this show day opens is (D17), which *Not recorded* on a run that
came down sets. `cameDown` says the held run ended at Down, whether the show has stopped since or not:
only then is the run finished, its type `PATCH`'s; a run ended by a Stop is still the open run's case. `StateFlow`-backed (`ShowRunRecorder.state`), subscribed through
`SocketScope.subscribeShow`, because the recorder is the show's; republished on a change of phase,
label, run or type, never for time alone. There is no inbound frame: writes are REST, so
`TraceSampling.WS_MESSAGES` is unchanged and `FU-AUTH-WS-PER-MESSAGE` stays unfired.

### Speed masters — `SpeedMasterSocket.kt`

The desk's only WS tempo surface. A master is addressed by uuid, and `masterUuid` null/omitted
means **master 1** on every inbound message, for a client that has no uuid to hand yet. Note the
asymmetry: outbound frames report master 1 by its *real* uuid once the bank has loaded, so a
client can ask about master 1 with a null uuid but must not expect to recognise its frames by one.

| Message | Fields | Effect |
|---|---|---|
| `speedMasters.state` | — | Resync: replies `speedMasters.state` |
| `speedMasters.setBpm` | `bpm: Double`, `masterUuid: String?` | Retunes; replies with the full bank state (a `speedMasters.error` first if refused) |
| `speedMasters.tap` | `masterUuid: String?` | Tap tempo, and land the master's beat on the tap (the tempo alone on a *Tempo only* master); replies with the full bank state (a `speedMasters.error` first if refused) |
| `speedMasters.resync` | `masterUuid: String?` | Restart every beat FX on the master from the top of its cycle, on its beat nearest the press (beat-timing D6); both roles, as a tap. Replies with the full bank state, a `speedMasters.error` first on a follower (`SPEED_MASTER_FOLLOWER`, naming its leader) or an unknown master |
| `speedMasters.scale` | `factor: Double`, `masterUuid: String?` | ×½ or ×2 (fx-speed plan D12): the running tempo times `factor`, moving the hold on a held master; replies with the full bank state (a `speedMasters.error` first if refused: `SPEED_MASTER_RANGE` where it would leave 20–300, `SPEED_MASTER_INVALID` for any other factor, which is dropped) |
| `speedMasters.requestBeat` | `masterUuid: String?` | One-shot: releases the next `speedMasters.beat` frame past the throttle. No reply |

A present-but-garbled or unknown `masterUuid` **drops** a tempo write rather than degrading it to
master 1 — a corrupt frame must not retune the global tempo — and answers a `speedMasters.error`
with `SPEED_MASTER_UNKNOWN`. A write to a *follower* (a master with a `followNum`/`followDen`
ratio, whose tempo is derived from master 1) is refused with `SPEED_MASTER_FOLLOWER`. The state
reply still goes out in every case, so a stale client re-syncs. CRUD (create / rename / delete) is REST, with a `speedMasters.listChanged`
invalidation broadcast.

### Programmer — `ProgrammerSocket.kt`

`targetType` is `fixture` or `group`; `targetKey` is that target's key. `value` uses the same
canonical grammar as a stored cue assignment: `"0".."255"` for sliders and settings, `"#rrggbb"`
(plus optional `w`/`a`/`uv` tags) for colours, `"pan,tilt"` for `position` — or a **palette
reference**, `pal:{uuid}`, naming a value palette of the current project, which the desk resolves on
each head the target reaches and holds as a reference (palette-references plan D1). An entry in
`programmer.state` then carries `reference {paletteId, paletteUuid, name, unresolved?}` beside its
resolved `value`.

| Message | Fields | Reply |
|---|---|---|
| `programmer.set` | `targetType`, `targetKey`, `attribute`, `value`, `fadeMs?`, `sourceGroup?`, `stepKey?`, `stepLabel?` | `programmer.entryChanged` (a `pal:` value: `programmer.state`, since it may land on other keys) \| `programmer.error` |
| `programmer.setColour` | `targetType`, `targetKey`, `attribute = "rgbColour"`, `r`,`g`,`b`, `w?`,`a?`,`uv?`, `fadeMs?`, `sourceGroup?`, `stepKey?`, `stepLabel?` | `programmer.entryChanged` \| `programmer.error` |
| `programmer.setPosition` | `targetType`, `targetKey`, `pan`, `tilt`, `fadeMs?`, `sourceGroup?`, `stepKey?`, `stepLabel?` | `programmer.entryChanged` \| `programmer.error` |
| `programmer.clearEntry` | `targetType`, `targetKey`, `attribute`, `fadeMs?`, `stepKey?`, `stepLabel?` | `programmer.entryCleared` \| `programmer.error` |
| `programmer.clearAll` | `fadeMs?` | `programmer.cleared` |
| `programmer.setBlind` | `blind: Boolean`, `fadeMs?` | `programmer.blindState` |
| `programmer.state` | — | `programmer.state` |
| `programmer.addLayer` | exactly one of `lookId`/`paletteId`, `targets` (a palette's only: one given for a Look, which lands whole, is refused, `programmer.error` with `code: "LOOK_LAYER_TARGETED"`), `attributeMask?`, `blendMode?`, `amount?`, `speedMasterUuid?`, `rateSpeedMasterUuid?`, `fadeMs?` — a value palette refused (`programmer.error`): it is pressed as references (palette-references plan D11) | `programmer.layerState` \| `programmer.error` |
| `programmer.removeLayer` | `layerId: Int`, `fadeMs?` | `programmer.layerState` |
| `programmer.detachLayer` | `layerId: Int` | `programmer.layerState` — the layer's values become Local `web` values and its FX Local FX, and it comes off with nothing on stage moving (`ProgrammerLayerStack.detach`; `lighting-composition-model.md` §"Detach and Apply as values") |
| `programmer.moveLayer` | `layerId: Int`, `toIndex: Int` | `programmer.layerState` |
| `programmer.patchLayer` | `layerId`, `enabled?`, `amount?`, `attributeMask?`, `blendMode?`, `targets?` (a palette layer's only; refused for a Look's as `addLayer` refuses it), `stomp?`, `fadeMs?` | `programmer.layerState` \| `programmer.error` |
| `programmer.setScenery` | `elementUuid`, `state: {visible?, open?, trimM?}`, `fadeMs?` | `programmer.sceneryState` \| `programmer.error` |
| `programmer.clearScenery` | `elementUuid?` (absent: everything held), `fadeMs?` | `programmer.sceneryState` \| `programmer.error` |
| `programmer.setTempo` | `speedMasterUuid`, `bpm` (20–300) | `programmer.tempoState` \| `programmer.error` |
| `programmer.tapTempo` | `speedMasterUuid` | `programmer.tempoState` \| `programmer.error` |
| `programmer.holdTempo` | `speedMasterUuid` | `programmer.tempoState` \| `programmer.error` |
| `programmer.clearTempo` | `speedMasterUuid?` (absent: every hold) | `programmer.tempoState` \| `programmer.error` |
| `programmer.keyStack` | `targetType`, `targetKey`, `attribute`, `requestId?` | `programmer.keyStack` (to this socket only) |
| `programmer.clearTarget` | `targetType`, `targetKey`, `fadeMs?`, `requestId?` | `programmer.targetCleared` (to this socket only) |

`stepKey` and `stepLabel` put a many-cell gesture's frames in one programmer step (`lighting-composition-model.md` §"Programmer history"); a REST write joins it with `X-History-Step`.

**The programmer's scenery** (scenery-programmer plan D1): `setScenery` holds states on one scene
element, merged over what it already holds, and `clearScenery` lets one go or all of them. A write is
checked against the element's kind — `open` only on a DRAW drape, `trimM` only on a flown piece —
and a refusal answers `programmer.error` naming every problem (`Scenery refused: state ('Moon').open
is a drawn drape's …`). `fadeMs` above 0 is the move's clock; otherwise the piece moves at its own
`travelS` (`docs/cue-stacks-engineering.md` §"Scenery"). A release's `fadeMs` is the clock it flies
home on; Clear (`programmer.clearAll`) releases everything on its own. Both are **operator gestures
of `programmer.set`'s tier** — nothing admin-only gains a WS command — so `FU-AUTH-WS-PER-MESSAGE`
does not fire.

**The programmer's tempos** (fx-speed plan D8, D11): `setTempo` holds a speed master at a tempo, or
moves its hold; `tapTempo` is one tap, counted by the desk's tap rule (the first on an unheld master
holds it where it runs), and outside Blind lands the master's beat on the tap; `holdTempo` is a rail
card's *Capture*, at the tempo it runs at; `clearTempo` lets one go or all. The hold runs at once over the master's live tempo (`docs/fx-engineering.md`
§"Live and held tempo"); a follower or an unknown master answers `programmer.error`. While the
programmer is blind a change is staged: `tempoState` marks it `staged`, and a hold let go in Blind
that still runs is listed `staged, released` at the tempo it runs. `speedMasters.state` and
`.changed` say the tempo running, the hold while held, so the rail needs nothing else. The same tier
as the scenery frames, so `FU-AUTH-WS-PER-MESSAGE` does not fire.

**The attribute stack and Release** (fixture-fx-sheets plan W1, W2). `keyStack` asks what sits
under one attribute, top first — the read behind the fixture sheet's source chip. It is a
request/reply on the asking socket, never broadcast: only the asker has the stack open, and it
re-asks when `provenanceState` moves. `clearTarget` is the sheet's *Release*: every owner's slot but
a layer's, on every attribute of the fixture and its heads (or of every member of a group), the raw
sideband on their channels, and the **local** FX on it — `FxInstance.isLocalFx`, the grid
⌫'s rule moved to the desk — the FX let go first (one over a value this Release takes stopped,
the rest shrinking to nothing over `fadeMs`, effects plan D13) and then the values released in one
sweep with one republish at `fadeMs` (`clearAll`'s order, so a key a stopped FX covered fades
rather than snapping), Locate's bookkeeping
pruned as `clearEntry` prunes it. A local FX that drives heads outside the target (a group
FX on one member's Release) is left running and named in the reply's `partial`. Both carry a
client `requestId`, echoed so a promise resolves with its own answer, and answer a target that
does not resolve with an `error` field rather than `programmer.error`, so the promise is answered
rather than left to time out. A read and an operator gesture of `clearEntry`'s tier: neither fires
`FU-AUTH-WS-PER-MESSAGE`.

`sourceGroup` is for clients that fan a group-scoped gesture out to member fixtures rather than
sending `targetType: "group"` — a group virtual dimmer over heterogeneous members, a Highlight
release restoring per-fixture values. It is validated server-side, so a client cannot assert a
hint it has not earned. On `patchLayer`, a null field means "leave alone", not "clear".

The unicast replies above are the *acknowledgement*; the authoritative update reaches every tab
through `programmer.layerState`, `programmer.includeTarget` and `provenanceState`, which are
broadcast because the programmer is shared desk state.

### Surfaces — `SurfaceSocket.kt`

| Message | Fields | Reply |
|---|---|---|
| `surfaceIdentify.begin` | `deviceTypeKey?` — wait for a touch on the desk, captured without firing (surface-setup plan D14); a second begin replaces the window's wait | `surfaceIdentify.state` |
| `surfaceIdentify.cancel` | `sessionId: String` | `surfaceIdentify.state` (`reason: cancelled`) when it was waiting |
| `surfaceBank.state` | — | `surfaceBank.state` |
| `surfaceEncoderBank.set` | `displayKey: String`, `attribute: String`, `colourAxis?` — the attached device whose strip encoders move | none — `surfaceEncoderBank.state` broadcast |
| `surfaceScaler.state` | — | `surfaceScaler.state` |
| `surfaceScaler.setBlackout` | `enabled: Boolean` | none — `surfaceScaler.state` follows |
| `surfaceScaler.setGrandMaster` | `enabled: Boolean` | none — `surfaceScaler.state` follows. `false` takes the grand master to 0, `true` back to its last level above 0 |
| `surfaceDevices.state` | — | `surfaceDevices.state` |

Identify waits are **connection-owned**: `SocketScope.ownedIdentifySessions` bounds the capture to
the window that waited, and teardown cancels its wait. No frame switches a device's layer: viewing a
layer in the app switches nothing (D13), so the desk changes layer on its own key or a *Switch layer*
binding.

## Server → Client (108)

### Boot — `BootSocket.kt`

| Message | Payload | When |
|---|---|---|
| `bootProgressState` | `status: BootStatus` (`phase`, `message`, `percent`, `ready`, `error?`) | On connect, then on every change until `isShowReady` or `FAILED` |

Outbound-only, and the only frame a client sees before the show-scoped families come up. A
`FAILED` boot sends the terminal frame and returns without wiring show subscriptions.

### Broadcast — `BroadcastSocket.kt`

Fired from the per-project `FixturesChangeListener` — bar `cueHolds.state`, a `StateFlow`
subscription, and `records.changed`, which follows the history. Everything here except
`records.changed`, `showChanged`, `cueRunStateChanged`, `cueHolds.state`,
`cuesRecomposed`, `palettePressed` and `busk.layoutChanged` is a **payload-free cache
invalidation**: the client refetches over REST (`busk.rigChanged` is dotted for the naming rule but
payload-free, since one project has one rig).

| Message | Payload | Meaning |
|---|---|---|
| `records.changed` | `projectId?`, `everything`, `records: [{folder, id, uuid, change, fields, cueId?, stackId?}]`, `window?`, `changeId?` | What a commit changed, by record (§"Changed records" below) |
| `lookListChanged` | — | A Look was created, renamed or deleted (**not** contents — that pushes `provenanceState`) |
| `paletteListChanged` | — | A palette was created, renamed or deleted (**not** contents — that pushes `cuesRecomposed`) |
| `palettePressed` | `paletteId`, `lastPressedAt` | A palette was pressed from any door; the client patches the stamp into its cached list rather than refetching. The two palette frames were `templateListChanged` / `templatePressed` until venue-visit plan D2 and have no alias |
| `cuesRecomposed` | `cueIds` | A Look/palette **contents** edit, or a forced Look delete that took their layers, changed what these cues compose to |
| `cueListChanged` | — | Cue CRUD; also fired (with `cueStackListChanged`) when a forced Look delete took cue layers |
| `cueStackListChanged` | — | Cue-stack CRUD, a stack's set, and any cue scenery write or element delete that swept scenery — the stack list carries every cue's own changes (`cues[].scenery`, scenery-programmer plan D13/D14). Never a GO, back, go-to or stop, from the routes, a surface, a busk stack pad or the MCP tools: those move only run state, which `cueRunStateChanged` and `showChanged` carry |
| `cueSlotListChanged` | — | Cue-slot CRUD; also fired when a cue or Look delete swept its slots |
| `busk.layoutChanged` | `pageIds` | The busk layout of these pages changed: page CRUD or reorder, a whole-page layout write, a pad appended to a bank, a palette / Look / cue / cue-stack delete that took pads off them, or a stack-list write that moved the places or numbers of the cues their pads name (`announceCuePadsChanged`). **Also refreshes the library lists client-side** — see below |
| `busk.rigChanged` | — | The busk **rig** changed: a whole-document write, or a group / patch delete that took tiles off it. Payload-free because there is one rig per project (busk-further plan D1); the client re-reads `GET /busk/rig` |
| `patchListChanged` | `changeId?` | Patch CRUD, a patch group's and a universe's. `changeId` is the `X-Change-Id` of the write that set it off, null where there was none: the window that sent it has the answer already, and reads nothing for it (`frontend/docs/ui-saving.md`) |
| `riggingListChanged` | — | Rigging CRUD |
| `stageRegionListChanged` | — | Stage-region CRUD |
| `stageElementListChanged` | — | Scene-element CRUD (stage-view plan session 2), through REST or the `set_scene` MCP tool. The client invalidates `StageElement` |
| `stageViewpointListChanged` | — | Saved-viewpoint CRUD, through REST or `set_scene`. The client invalidates `StageViewpoint`; a window sitting on a view that changed lands on it again only when it is picked again |
| `projectDetailsChanged` | `projectId` | A project's own row changed — name, description or stage box — through `PUT /projects/{id}`, its show settings through `PUT …/show-settings`, or the `set_stage` MCP tool; or a venue's versions moved — `POST /venues/{id}/publish` or `DELETE /venues/{id}/draft` (venue plan session 2). The client invalidates its `Project` / `ProjectList` caches, which is what redraws the Stage view's box and refetches a venue's History, draft count and Patch list markers (`store/venues.ts` provides `Project`) |
| `showRuns.changed` | `projectId` | A run of that show was written by the recorder, or changed or deleted through `PATCH` / `DELETE …/show-runs/{uuid}` (show-time plan sessions 1–2). The client refetches `GET …/show-runs` |
| `speedMasters.listChanged` | `changeId?` | Speed-master CRUD only; live BPM rides `speedMasters.changed`. `changeId` as `patchListChanged`'s |
| `scriptListChanged` | `changeId?` | A script was created, renamed, edited or deleted; `changeId` as `patchListChanged`'s |
| `fxDefinitionListChanged` | — | A user-defined FX was created, edited or deleted |
| `fixturesChanged` | — | Fixtures re-registered; `channelMappingState` follows immediately |
| `promptBookChanged` | — | Prompt-book content changed |
| `showChanged` | `projectId`, `activeStackId?`, `activeStackName?` | The active show/stack moved |
| `cueRunStateChanged` | `projectId`, `stackId`, `activeCueId?`, `nextCueId?`, `activeEntryId?`, `nextEntryId?`, `standbyEntryId?`, `nextIsArmed`, `transition`, `fadeDurationMs?`, `transitionDurationMs?`, `fadeElapsedMs?`, `autoAdvance`, `autoAdvanceDelayMs?`, `releasedAtEnd?` | One frame per transition, and one per stack-list write that can move an active stack's next (a cue entry placed, moved or removed, the list reordered or sorted, or a stack PUT, whose loop decides what follows the last entry); the client animates the fade locally, over `transitionDurationMs`: how long the last GO takes, by the cue's lanes where it has them. `fadeDurationMs` is the cue's own fade. The entry ids are which **entry** the stack is on, arms and fires next (cue model plan P2) — a stack naming one cue twice is on one of the two. `releasedAtEnd` (omitted when false) says the stack stopped by going past its last cue with *Release* set, until its next start or an armed standby (busk-stack plan D3) |
| `cueHolds.state` | `projectId`, `cues: [{cueId, priority, stackId?, holds: [{kind: STACK, stackId, entryId} \| {kind: LOOSE, seq}], edited?}]` | What holds every live cue, and whether each is edited since GO (§"Cue holds" below). `StateFlow`-backed, so the subscription is the snapshot |

**Changed records.** `records.changed` names what a change wrote to a project's stored show, so a window
reads again only what it drew from that (`history/RecordsChanged.kt`). The names come from the history's
journal, which compares each commit with what was there before, so a commit that wrote nothing new says
nothing.

- **A record** is its `folder` in the export (`cues`, `cueLayers`, `cueStackEntries`, `looks`…), its row's
  `id`, its `uuid` and a `change`: `added`, `removed` or `changed`. A changed one lists the export `fields` that
  moved. `cueId` is the cue a layer, effect, Values row, trigger or entry is on, and `stackId` the stack an entry is in.
- **When.** A door is a request, a frame, a tool call, a surface input or an OSC message. What it commits is
  told once, as its REST answer leaves or when it ends, with each record once however many commits wrote
  it. The rig, the Looks and the palettes the desk keeps in memory are brought up to date after the commit, and a window told
  sooner would read them as they were. A commit made after its door ended, or by no door, is told at once.
- **`window` and `changeId`** are the `windows.state` id of the window that made it and its `X-Change-Id`. The
  message can reach that window before the answer does.
- **`everything`**, with no records: a sync import, a snapshot restore, a history clear, more than 200
  records, or a commit in a project whose history is not built. That last has no `projectId`, since nothing
  can say whose it was.
- **What it leaves out.** A write that changes no record of the history is told by its own message alone: a
  palette press (`palettePressed`), a universe's address (`patchListChanged`), a tempo, a GO.

The frames below are all still sent. The desk's own listeners use them, and so does a browser tab opened
before an upgrade. Our browser follows `records.changed` for cues and their rows, stacks and entries, Looks,
palettes and slots, and the frames below for the rest (`frontend/src/store/records.ts`).

**`busk.layoutChanged` also has to refresh the library rows' `buskPageCount`,** and where that
happens is not obvious. The backend deliberately does **not** fire `paletteListChanged` /
`lookListChanged` alongside it: those are payload-free, so whatever follows them would read the whole
library again on every edit-mode gesture, and neither list has changed.

So the client splits it by who caused the change:

- **Its own writes** refresh the counts directly, and only when they can have moved one. An append
  always adds a pad, so it invalidates on success. A layout write compares `recordsOnPage` before and
  after the burst and invalidates only if that set moved — which means a drag, a reorder, a resize,
  or a second pad for a record already on the page all refresh nothing, and those are most gestures.
- **A foreign frame** — one the echo suppression did not swallow — invalidates both lists wholesale.
  A frame carries page ids and no records, so there is nothing finer to go on; it is rare, because it
  means another desk is editing, and the alternative is a count that is simply wrong.

`cuesRecomposed` is the one broadcast that is keyed rather than payload-free, and the reason is the
rule its two neighbours state: `lookListChanged` / `paletteListChanged` are deliberately **not**
fired for a contents edit, because they name nothing and a retune would make whatever follows them
read everything again. `records.changed` names the Look or palette a retune wrote, and not the cues it
changed: what the cues layering that record compose to moves with none of their own records written, so
it gets its own frame naming them — a handful of ids, at save cadence, refreshing
exactly those reads.

A forced Look delete fires it too, naming every cue whose layer the delete took (`republishForLookDelete`,
the same body), alongside `cueListChanged` and `cueStackListChanged` because a layer count moved.

Its ids are **every cue layering the edited record**, which is deliberately wider than the
`cuesRepublished` field on the REST responses (`lookRepublish.kt`, `programmerRoutes.kt`,
`lookRecord.kt`): that field is the live cues whose Tier 4 rows `republishForSourceEdit` actually
replaced, while `GET /cues/{id}/cooked` composes on read, so a dark cue reads stale from the same
edit. The frame answers "what should be re-read", the REST field answers "what moved on stage";
they are different questions and only accidentally the same list. **That is why the frame is
`cuesRecomposed` and not `cuesRepublished`** — the two names sat one line apart in
`republishForSourceEdit` during review and were read as the same set twice.

`cueRunStateChanged` is snapshotted on connect for every stack with run state. The snapshot is read
after the listener is registered, so it can describe a GO the listener has also queued a frame
for, and both are separate launches that can reach the socket in either order. Both go through
the socket's `CueRunStateGate`, which orders them by the server-side `CueRunState.seq` and drops a
frame older than one already sent for its stack — the stale snapshot and the `transition = false`
duplicate alike. See `docs/cue-stacks-engineering.md` §"WebSocket".

**Cue holds.** `cueHolds.state` is the hold registry's frame (`fx/CueHolds.kt`, cue model plan P3,
§3.4): per live cue, its priority, every hold on it — a stack's entry, or a loose press with its
sequence number — and `stackId`, the stack of its highest hold (absent under a loose one), which is
the stack whose FX amount weighs the cue's FX (§"Stack FX amount"). It is a `StateFlow` hosted on `State` (`State.cueHoldsFrame`) rather than on the
show, so the socket's subscription survives a project switch and a switch is just the next frame
(empty, then the new project's). The registry writes a whole frame on every hold that comes or goes
and every priority restamp, so the subscription is both the connect snapshot and the stream — no
inbound frame exists, `FU-AUTH-WS-PER-MESSAGE` does not fire and `TraceSampling.WS_MESSAGES` needs
no row. A client reads `projectId` against its own project: another's frame is nothing live here.
It is what the busk cue pad's and cue slot's two rings read (D11: solid while a `LOOSE` hold is
among its holds, outline while only stacks hold it), and what "on stage" means to the client (`useCueRings`, which replaced `useActiveCueIds`).
A held cue edited since it came on — a write to what *Update stage* sends of it, or a Look edit moving its FX — carries `edited: true`
(show-cue-editing plan §3.5; sent only while true): the *Edited since GO* chip and *Update stage…*
read it (`useCueEdited`). Its first hold and *Update stage* clear it; a Record or Update republish does not —
`docs/cue-stacks-engineering.md` §"Edited since GO and Update stage".

### Channel — `ChannelSocket.kt`

| Message | Payload | When |
|---|---|---|
| `channelState` | `channels: [{universe, id, currentLevel}]`, `snapshot?: true` | Connect snapshot (whole buffer, parked values overlaid), then per-change deltas. A whole-buffer frame — the snapshot, or the reply to a `channelState` request — carries `snapshot: true`; a delta omits it. A client must not infer the snapshot from arrival order: the delta listener is registered before the snapshot job runs |
| `universesState` | `universes: [Int]` | Connect snapshot; on `controllersChanged` |
| `channelMappingState` | `mappings: {universe: {channel: {fixtureKey, fixtureName, description, attributes: [{targetKey, attribute}]}}}` — `attributes` is every key whose channels include the address (`AttributeChannelWriter.attributeKeysByChannel`), always sent (`[]` when nothing covers it); a desk older than the field omits it, and the DMX sheet then reads every address as baseline | Connect snapshot; after `fixturesChanged`. Built once per `Fixtures.structureVersion` and shared across sockets |

### Park — `ParkSocket.kt`

| Message | Payload | When |
|---|---|---|
| `parkState` | `channels: [{universe, channel, value, owner, venueValue?}]`, `released: [{universe, channel, venueValue?}]` | Every emission of `ParkManager.parkStateFlow` — a `StateFlow`, so the empty set is a value and arrives on connect. `owner` (`SHOW | VENUE`) and `released` have no default, so both are always sent; `venueValue` is the venue's park under a show's own re-park (and on a released one, what restoring brings back), absent when there is none. A desk older than venue parks sends neither, and the client reads every park as the project's own |
| `parkError` | `code`, `message` | Unicast, to the socket whose park write was refused: `VENUE_ADMIN_ONLY` (an operator's on a venue) or `PARK_REFUSED` (a firing level on a trigger, a level that would hold a fixture command). The park list does not move |

### FX — `FxSocket.kt`

| Message | Payload | When |
|---|---|---|
| `fxState` | `activeFx: [FxDto]` | Every emission of `FxEngine.fxStateFlow` (a `StateFlow`), and as the reply to a `fxState` request. Also emitted after a compose pass in which a programmer FX's `heldBackHeads` — `{head, attribute}` for each head a later programmer value held it back on that pass, with the attribute it landed on there (hall-notes D5) — moved, since a value write is no FX mutation |
| `fxChanged` | `changeType: added\|removed\|updated\|cleared`, `fxId?` | Unicast ack for the six FX writes |
| `fxError` | `fxId: Long`, `code: FX_NOT_FOUND\|FX_UPDATE_REFUSED\|FX_SPLIT_LAYER_FX\|FX_SPLIT_NOT_LOCAL\|FX_MOVE_NOT_LOCAL\|FX_NOT_PROGRAMMER`, `message` | Unicast refusal of an `updateFx` — `PUT /fx/{id}`'s 404, 400 and 409, keyed by the FX so a refused live drag replaces one toast rather than stacking one per frame — or of a `programmer.moveFx`, keyed by the FX it moved, or of a `programmer.fxToFront` |

`fxState` is purely an FX frame. It carried `bpm` / `isClockRunning` before the speed-master
bank existed; tempo now lives on `speedMasters.*`, per-master and keyed. `FxDto` is defined in
`fx/FxDto.kt` and is the same object `GET /api/rest/fx/active` returns.

### Project — `ProjectSocket.kt`

| Message | Payload | When |
|---|---|---|
| `projectState` | `projectId`, `projectName`, `description?` | Connect snapshot, and the reply to a `projectState` request |
| `projectChanged` | `previousProjectId?`, `newProjectId`, `newProjectName` | Purely an event — fires on switches only |

### Selection — `SelectionSocket.kt`

| Message | Payload | Cast |
|---|---|---|
| `selection.state` | `targets: [{type, key}]`, `families?: [String]` (absent = every attribute), `source?: {kind: "window" \| "surface", id?, name}` (absent = nobody since the last clear) | Connect snapshot + broadcast |

`source.id` is the **windows-registry row id** of the writing socket — the id `windows.show`
addresses, not the client-minted `windowId`, which a duplicated tab shares. It is absent for a
socket that has not announced and is naming itself with session 1's `sourceName` stub, and for a
MIDI write.

### Windows — `WindowsSocket.kt`

| Message | Payload | Cast |
|---|---|---|
| `windows.state` | `windows: [{id, windowId, name, view, fullscreen, follows, user?, viewOptions?}]`, in announce order | Connect snapshot + broadcast |
| `windows.show` | `targetId`, `view` | Broadcast, verbatim |
| `windows.rename` | `targetId`, `name` | Broadcast, verbatim |
| `windows.fullscreen` | `targetId`, `on` | Broadcast, verbatim |
| `windows.follow` | `targetId`, `on` | Broadcast, verbatim |
| `windows.viewOptions` | `targetId`, `view`, `options` | Broadcast, verbatim |

The five commands travel under the **same names** in both directions — they are rebroadcast as-is,
and a second spelling would buy nothing. (`speedMasters.state` is the existing precedent for one
name on both sides.) `windows.state` is `StateFlow`-backed, so the subscription is the snapshot and
it arrives before this window has announced anything; `id` is the socket-minted row id and `user` is
the authenticated caller's display name, both stamped server-side for the reason `selection.state`'s
`source` is (D7) — a window cannot claim to be another window, or another operator.

### Stage render — `StageRenderSocket.kt`

| Message | Payload | Cast |
|---|---|---|
| `stageRender.request` | `requestId`, `token`, `projectId`, `viewpoint`, `width`, `height`, `source`, `workLights`, `timeoutMs` | **Unicast** — to the one window the desk chose |

`render_view`'s job for one window (stage-view plan session 4; `docs/mcp-engineering.md`
§"`render_view`"): draw `viewpoint` — already the Stage view's vocabulary, a camera, a saved view's
uuid or `seat:<uuid>:<id>` — offscreen at `width` × `height` from `source`, with `workLights` (a
boolean, always sent; stage-view menu plan D9) lifting the dark or not — the request's, never the
window's own — and upload the PNG. It is
the only frame in the protocol addressed to one socket: each attached socket has its own request
queue in `StageRenderService`, and a job goes down the chosen socket's queue alone, so no other
socket is ever sent it — unlike the five `windows.*` commands, which go to everyone and are acted on
by the id they name. `token` is the secret that binds the answer to this socket.

**The family is outbound-only.** The answer is a REST upload, `POST
/api/rest/stage-renders/{requestId}` (or `…/failure`), accepted only with the id, the token and the
socket's own session; a PNG is hundreds of KB and would be base64 through the one message loop the
operator's writes share. So the socket gains no inbound message, and `FU-AUTH-WS-PER-MESSAGE` is not
fired.

**Only a signed-in socket on the desk's own listener subscribes.** `setupStageRenderSubscriptions`
returns at once for a socket on the public listener (`SocketScope.remote`, decided by port — the
desk's listener is a port, not a peer address) or one with no session (bootstrap-open), so neither
is ever *attached* to the service and neither can be chosen. The socket is attached
**synchronously**, on the connection's own coroutine in the show band past the warm-up gate (a job
goes only to an announced window, and an announce is handled only past that gate), and detached in
the same connection's `finally` — so the two can never land out of order — which closes its queue
and ends a job it held at once (`RENDER_WINDOW_CLOSED`) rather than at the timeout. A request sent
before the socket's collector is running waits in its queue. Nothing is persisted.

### Hand — `HandSocket.kt`

| Message | Fields | Cadence |
|---|---|---|
| `hand.state` | `item?: {kind, id, uuid, palette?, look?, cue?, pickedUpOn?, holdId, pickedUpAtMs, expiresAtMs}` (absent = an empty hand) | Connect snapshot + broadcast |

`StateFlow`-backed, so the subscription *is* the snapshot. `item` carries the record's **own summary
DTO** — `palette` a `PaletteDto`, `look` a `LookDto`, `cue` a `BuskCueDto` — exactly as
`BuskPadDto` does, so every window draws the ghost from this frame alone with no second fetch; that
is what lets the client's ghost be frozen and hookless. Exactly one of the three is set, matching
`kind`.

`pickedUpOn` is the same `SelectionSource` shape `selection.state`'s `source` carries — `{kind:
"window" | "surface", id?, name}`, `id` being the windows-registry row id — and is absent for a
socket that has announced nothing. `holdId`, `pickedUpAtMs` and `expiresAtMs` are the **desk's** to
write, the way a windows row's `id` and `user` are: a caller that could set its own expiry could hold
the desk's hand all night, and one that could set its own `holdId` could make a guarded drop match a
hold that was not its own. `holdId` is monotonic per pick-up, so two holds are never equal — which is
what keeps `MutableStateFlow`'s `equals` conflation from swallowing a repeated pick-up.

### Scenery — `ScenerySocket.kt`

| Message | Fields | Cadence |
|---|---|---|
| `scenery.state` | `projectId?: Int`, `elements: [{elementUuid, state, from, startedAt, elapsedMs, durationMs, source}]`, `staged?: [{elementUuid, state, from, elapsedMs, durationMs}]` | Connect snapshot + broadcast |

The live scenery (stage-view plan session 8): every scene element a scenery change names or the
programmer holds, as the
desk resolves it now (`state/SceneryService.kt`, `show/SceneryResolver.kt`) — what it is going to
(`state`), what it is leaving (`from`, as drawn when the move started, so a retarget mid-move starts
where the piece is), and the move between. Each state object holds only the states the element's
kind takes: `visible`, a drawn drape's `open`, a flown piece's `trimM`. An element absent from the
list shows its base. `StateFlow`-backed, so the subscription *is* the snapshot; there is no inbound
message — scenery moves with the records that own it (a GO, a stack stopping, a Look pressed, blind,
an edit) and with the programmer's own scenery, written on the programmer's socket.

Two additions from the scenery-programmer plan (D4, D12), both optional for a client
(`api/sceneryApi.ts`'s `parseSceneryFrame` reads both since that plan's session 2, and parses a frame
without them exactly as before — P3). The programmer's Scenery table names each row's `source`; the
Stage view draws `staged` from session 4:

- **`source`** on every entry names what holds the piece: `{kind: base | set | cue | cueLook |
  programmerLook | programmer, stackId?, cueId?, label?, lookId?, name?}` — the source of the
  element's highest-ranked state. Always sent, `base` included.
- **`staged`** is present only while the programmer is **blind** and holds something that would move
  a piece: each element whose state with both programmer ranks differs from live, moving from where
  live (or an earlier staged move) has it, on the clock leaving Blind will give it. Absent — never
  empty — otherwise. The Stage view's Output + Programmer and Programmer sources draw it; Output
  draws `elements`.

`startedAt` is an ISO instant, but a client animates from **`elapsedMs`** — how far into the move the
desk was when *this* frame was sent, computed at send time so the connect snapshot is as fresh as a
broadcast — anchored to its own receive time, exactly as `cueRunStateChanged`'s `fadeElapsedMs` is,
so a tablet with a skewed clock does not replay a finished move. `elapsedMs >= durationMs` is landed.
Moves are drawn sine in-out on both sides (`SceneryService.displayedAt`, `lib/scenery.ts`), and a
piece appearing shows at once while one disappearing goes at the end.

Registered in the **show band**: the scenery is the current project's, and the service is reset and
re-attached to the new show on a switch.

### Effects — `EffectsSocket.kt`

| Message | Fields | Cadence |
|---|---|---|
| `effects.armed` | `armed: Boolean`, `armedUntil?: String`, `remainingMs?: Long`, `rehearsal: Boolean`, `tubes: [{fixture, trigger, lastFiredAt?}]`, `projectId?: Int` | Connect snapshot + broadcast |
| `effects.fired` | `fixture`, `fixtureName`, `trigger`, `label`, `at: String`, `rehearsed: Boolean`, `source: "cue" \| "panel" \| "surface"`, `cueId?: Int` | Event, every socket |
| `effects.skipped` | `reason: "UNARMED" \| "NO_CARTRIDGE" \| "STILL_FIRING" \| "ARM_DROPPED" \| "UNKNOWN_TRIGGER" \| "VENUE_HOLD"`, `message`, `tubes: [{fixture, trigger}]`, `source`, `cueId?`, `cueLabel?` | Event, every socket |

The desk's one-shot effects (stage-view plan session 9; `state/EffectsService.kt`). **There is no
inbound message**, and that is the design (P2): arming, firing and setting a cartridge are REST
(`POST …/effects/arm`, `POST …/patches/{id}/fire`, `POST …/effects/fire-loaded`, `POST …/effects/release`, `PUT …/patches/{id}/cartridges`), so the socket gains no
operation, `FU-AUTH-WS-PER-MESSAGE` stays unfired, and the public listener's refusal
(`requireEffectsAccess`) has one door to guard.

`effects.armed` is `StateFlow`-backed, so the subscription is the snapshot: the arm, whether the
programmer is blind (every fire rehearsed, nothing reaching the cannons), and every tube
holding a cartridge on this machine, with when it last fired (`effect_cartridges`, read when a show
starts; a tube not listed is empty). `remainingMs` is how long the arm had
left **when this frame was sent** — computed at send time, as `scenery.state`'s `elapsedMs` is — and
a client counts down from its own receive time; the frame is not re-sent per second. `effects.fired`
announces one tube fired — or, `rehearsed`, drawn and not sent — to every window, which draws the
burst; `effects.skipped` announces fires that did not happen (a cue's events on an unarmed desk, as
one frame for the cue; a tube with no cartridge; an arm that dropped before an event's offset; a surface's
press while disarmed or on an empty tube). Both are events with nothing to replay: a window that connects after a fire
has nothing to draw.

Registered in the **show band** beside scenery: the cannons are the current project's, and a project
switch re-attaches the service to the new show, which disarms.

### Rig safety — `RigSafetySocket.kt`

| Message | Fields | Cadence |
|---|---|---|
| `rigSafety.state` | `projectId?`, `ready`, `readySince?`, `coolingRemainingMs?`, `blackout`, `undo: [{fixture, fixtureName}]`, `notOff: [name]`, `run?: {id, role, purpose, startedAt, units: [{fixture, fixtureName, command, status, remainingMs?, code?, message?}], withoutCommand, finished, cancelled}`, `lampsOff: [{fixture, offAt, restrikeRemainingMs, coolRemainingMs}]`, `quitAllowed` | Connect snapshot + broadcast |

Bulk fixture commands, *Make rig safe*, its *Undo* and *Ready to switch off* (venue-visit plan S6;
`state/RigSafetyService.kt`, `docs/fixtures-engineering.md` §"Bulk commands and Make rig safe").
**Outbound only**: every operation is REST, so the socket gains no operation and
`FU-AUTH-WS-PER-MESSAGE` stays unfired. `StateFlow`-backed, so the subscription is the snapshot. A
unit's `status` is `QUEUED`, `WAITING` (a restrike), `RUNNING`, `DONE`, `CUT_SHORT`, `SKIPPED` (with
the refusal's `code`) or `CANCELLED`; `coolingRemainingMs` is present while the rig is made safe but
a lamp is still cooling, and `ready` is false until it has, while each lamp's `coolRemainingMs` is
kept whatever the rig's state; `remainingMs`, `restrikeRemainingMs`, `coolRemainingMs` and
`coolingRemainingMs` are measured when the frame is sent, as `effects.armed`'s are, and a client counts down from its receive time. A finished
run stays on the frame until the next. `quitAllowed` is the receiving socket's own — an admin (or a
desk with no accounts) on the desk's listener — so no window offers *Quit desk* where the route would
refuse it; the role is the one resolved at upgrade, as `cloud.state`'s is. Registered in the show
band: the run and the ready state are the live show's.

### Busk page — `BuskSocket.kt`

| Message | Payload | Cast |
|---|---|---|
| `busk.pageState` | `pageId: Int?` | Connect snapshot + broadcast |
| `busk.padHolds` | `applied: ProgrammerAppliedSourceDto[]` | Connect snapshot + broadcast |

`null` is *the desk has not been pointed at a page*, deliberately not *the first page*: the busk
view already resolves a `?page=` it cannot find against the list it fetched, so saying nothing
leaves each client on its own fallback.

`busk.padHolds` is what the palette and Look pads hold (hall-notes D6, `fx/PadHolds.kt`), in the shape
`programmer.layerState`'s `applied` carries, so a pad ring folds it as it folded the programmer's. It is
a `StateFlow` per show (`PadHolds.changes`), so the subscription is the snapshot; a cue pad's ring
stays `cueHolds.state`'s, which leaves a pad hold's cue out.

### Grand master — `GrandMasterSocket.kt`

| Message | Payload | Cast |
|---|---|---|
| `grandMaster.state` | `projectId: Int`, `level: Double` (0–100) | Connect snapshot + broadcast |

`StateFlow`-backed, so the subscription is the snapshot and every change is a whole frame; it
re-subscribes through `flatMapLatest` off `projectChangedFlow`, as `surfaceScaler.state` does,
because the scaler facade is re-created on a project switch. The level is per project and
machine-local: persisted in `project_scaler_states` (excluded from sync), so it survives a switch
away and back and a restart. It scales at transmit, after composition and FX and under park —
every DIMMER and UV channel, and the colour mix (a `DmxColour`'s RGB, WHITE and AMBER) of a head
with no dimmer; a STROBE channel and an LED ring's RING channel are cut only at 0 (`midi/GlobalScalerState.kt`). Every listener
sees the scaled output, so `channelState` and the Stage view draw the rig as the grand master
leaves it.

### Recent values — `RecentValuesSocket.kt`

| Message | Payload | Cast |
|---|---|---|
| `recentValues.state` | `projectId: Int`, `lists: {<key>: [String]}`, newest first | Connect snapshot + broadcast |

The live project's recent values (programmer-fixes plan D14–D16): per list key — `colour`,
`level:<attribute>`, `palette-level:<attribute>`, `position`, `warmth` — at most 12 values, no
repeats. `RecentValuesService` on `State` keeps every project's lists while the desk runs (runtime
only, no table, no sync), and the frame follows the live show through `SocketScope.subscribeShow`,
so switching shows and back finds each show's lists. A `level:` key's attribute must be a level —
a slider, not a pan or tilt — that some patched fixture has, and a `palette-level:` key's a palette
attribute whose intent is a percent.

### History — `HistorySocket.kt`

| Message | Payload | Cast |
|---|---|---|
| `history.state` | `projectId: Int?`, `revision: Long`, `showRevision: Long`, `undo?` / `redo?` `{id, label, kind: PROGRAMMER \| SHOW}`, `programmer: {undo, redo: [{id, label, at, source: {kind, name, window?}}]}` | Connect snapshot + per-socket broadcast |

What ⌘Z and ⇧⌘Z take (undo plan §3.7, D1, D2, D13), **for the socket's source**: `undo` is the newer
of the programmer's top step, which is anyone's, and the source's own newest show entry on the
programmer frame's project (`HistoryService.topFor`), so the two are one project's even mid-switch;
`redo` likewise. `programmer` is the programmer's steps newest
first and its redo next first, the same on every socket. The subscription combines two `StateFlow`s —
`State.programmerHistoryFrame` and `HistoryService.revision` — and builds each socket's frame from its
account (read once: a socket never changes who it is signed in as), so the subscription is the
snapshot and it outlives a project switch. `revision` is the programmer's, restarting with each show
(the Clear toast's `awaitHistoryStep` reads it); `showRevision` is the show history's, which only ever
moves. The History sheet refetches its page when either does. Undo and redo
are REST (`POST /projects/{id}/history/undo|redo`), the sheet's page is `GET /projects/{id}/history`,
so the family has no inbound frame. See `docs/undo-engineering.md`.

### Locate — `LocateSocket.kt`

| Message | Fields | Cadence |
|---|---|---|
| `locate.state` | `projectId: Int`, `targets: [{type, key}]` | Connect snapshot + broadcast |

Every located fixture and group in the live show (`LocateManager.activeTargets`), `StateFlow`-backed
and following the live show through `SocketScope.subscribeShow`. **Outbound only**:
the toggle is `POST /locate/toggle` and the surface's `LocateSelection`. It exists because a Locate can
end with no toggle — an edit to a located fixture makes its Locate the operator's values
(`show/LocateCommit.kt`, `docs/fx-engineering.md` §"Locate as a starting point") — and every window's
Locate button has to hear it. `targets` has no default, so an empty list is sent as `[]`.

### Check — `CheckSocket.kt`

| Message | Fields | Cadence |
|---|---|---|
| `check.state` | `check: {projectId, active, order, group?, list, apart, current?, level, alone, startedBy?, marks, reasons, nudge?, pad?}` | Connect snapshot + broadcast |

The live show's check, as `GET /projects/{id}/check` answers it, `StateFlow`-backed and following the
live show through `SocketScope.subscribeShow`. It is combined with `parkStateFlow`, the venue's hold,
the project's safe blackout and Blackout, and whether the grand master is at 0, since each moves `reasons` without
moving the check; the grand master is mapped to `<= 0` and de-duplicated first, so a fader drag does not
stream the frame. It outlives the socket that started it (D17): every window's Check
chip reads it, and a returning phone carries on from it. Every field is sent: `CheckStateDto` declares
no defaults, so `current` and `startedBy` arrive as `null` rather than missing.

### Stack FX amount — `StackFxAmountSocket.kt`

| Message | Payload | Cast |
|---|---|---|
| `stackFxAmount.state` | `projectId: Int`, `stacks: [{stackId, amount}]` — every stack below full | Connect snapshot + broadcast |

Each cue stack's runtime weight on its FX (effects plan D10; `docs/fx-engineering.md` §"Amount,
direction and runs"): a stack absent is at 100 %, so a fresh project's frame is an empty list.
`StateFlow`-backed (`StackFxAmounts.state`), re-subscribed through `flatMapLatest` off
`projectChangedFlow`, as `grandMaster.state` is, because the amounts live on the show's
`CueStackManager`, which a project switch replaces — and with it every stack back at full. Its own
frame rather than a field of `cueRunStateChanged`, which a fader drag would flood (§11, question 20).
Nothing is persisted; a same-project reload carries the amounts (`ShowCarry`).

### Move in dark — `MoveInDarkSocket.kt`

| Message | Payload | Cast |
|---|---|---|
| `moveInDark.state` | `projectId: Int`, `stacks: [{stackId, heads: [{target, entryId, cueId, label, state, remainingMs?, families, position?: {pan, tilt}}]}]` | Connect snapshot + broadcast |

What the live show's stacks move in the dark (move-in-dark plan D11; `docs/cue-stacks-engineering.md`
§"Move in dark"): every head a stack is moving, or waiting to, with the entry and cue it is moved
for and that cue as a GO labels it (`Q12`). `state` is `WAITING` (dark, counting the delay),
`MOVING`, `SET` or `LIT_EARLY` (lit before its GO and let go, D8); `remainingMs` is the delay or move
time left at send, absent for the other two, for a client to count down from receipt; `families`
the families its move carries; `position` the target's pan and tilt bytes when it carries Position
(the Stage view's ring). A stack absent moves nothing, so a fresh desk's frame is an empty list.
`StateFlow`-backed (`MoveInDarkService.state`), subscribed through `SocketScope.subscribeShow`,
because the service is the show's. Republished when a head's state, target
or move changes, **at most every 100 ms** (`FRAME_MS`), and never for the time left alone, so a head
counting down its delay sends one frame, not ten a second. There is no inbound frame: the settings
are stored writes over REST, so `FU-AUTH-WS-PER-MESSAGE` stays unfired.

### Speed masters — `SpeedMasterSocket.kt`

| Message | Payload | When |
|---|---|---|
| `speedMasters.state` | `masters: [{uuid?, index, name, bpm, isRunning, source, family?, followNum?, followDen?}]` | Connect snapshot, again on every project switch and reload, on request, and as the reply to every write |
| `speedMasters.changed` | `masterUuid?`, `index`, `bpm`, `source`, `timestampMs` | Live BPM push, at tap rate — a follower's derived moves ride this like any other |
| `speedMasters.beat` | `masterUuid?`, `index`, `beatNumber`, `bpm`, `timestampMs` | Every 16 beats (~8 s at 120 BPM), plus any `speedMasters.requestBeat`, plus the first beat after that master's tempo moves or a tap re-times its beat |
| `speedMasters.error` | `masterUuid?`, `code`, `message` | Unicast failure ack for a refused tempo write (`SPEED_MASTER_FOLLOWER`, or `SPEED_MASTER_RANGE` for a scale) or a dropped one (`SPEED_MASTER_UNKNOWN`, or `SPEED_MASTER_INVALID` for a scale by any factor but ×½ or ×2); always followed by the state reply |

`source` is `MANUAL` or `TAP`. `uuid`/`masterUuid` is null only for the synthetic pre-load master 1.
`family` and the `followNum`/`followDen` ratio are the routing/follow settings from the busk-view
work — all additive with null defaults, so a pre-follow client decodes today's bank untouched.
Beats are throttled deliberately: the client runs a local timer off `bpm` between frames and only
needs the server to correct its drift. A tempo move is the exception — it makes that timer wrong
about the *rate* rather than merely drifted — so `speedMasters.changed` arms the same one-shot
`requestBeat` uses and the next beat frame goes out immediately. A tap that lands the beat moves it
without always moving the tempo, so each `SpeedMasterBank.Beat` carries its clock's alignment count
(`MasterClock.alignments`, a follower its chain root's), and a beat whose count moved since that
master's last always goes out: the clock stamps the count before the alignment's first tick, so the
frame cannot lose a race with the `changes` collector.

### Machine — `MachineSocket.kt`

Machine-scoped, so registered in the pre-warm-up band and unaffected by project switches.

| Message | Payload | Recipients |
|---|---|---|
| `userListChanged` | — | **Every** socket |
| `ownAccountChanged` | — | Only sockets belonging to the changed account (and bootstrap-open sockets) |
| `installChanged` | — | Every socket |
| `fixtureNotes.changed` | — | **Every** socket, both listeners |
| `updateStateChanged` | `phase`, `availability`, `latestVersion?`, `downloadedBytes`, `totalBytes?` | Every socket |
| `cloud.state` | `state`: `configured`, `enabled`, `adoption?`, `adopted?`, `connection`, `link?` (the sidecar's status, `OFF` when absent), `retryAt?`, `lastError?`, `lastOnlineAt?`, `notice?`, `noticeAt?`, `remote?`, `remoteSwitches` (`remoteAccess`, `mcpAccess`, `approveSessions`) | Admin sockets only (and bootstrap-open ones), snapshot on connect; a pending adoption's code and links left out on the public listener |
| `remoteSession.pending` | `sessions`: `[{sid, email, displayName, linkedUser?, expiresAt}]`, oldest first, empty once none waits | Admin sockets (and bootstrap-open ones) **on the desk's own listener** only, snapshot on connect |
| `osc.state` | `state`: `enabled`, `listening` (UDP), `tcpListening`, `port`, `error?`, `received`, `dropped`, `refused`, `refusedSenders` (`[{address, count, lastAt}]`, most recent first), `recent` (`[{at, sender, address, args, outcome, detail}]`, newest first, at most 50), `warnings` (`[{id, at, changes: [{address, was, now?, reason?}]}]`, received addresses a change moved, newest first, at most 10) | **Every** socket on the desk's own listener, operators' included; none on the public listener. Snapshot on connect |
| `artNet.reachability` | `polling`, `controllers`: `[{address, state, lastReplyAt?}]`, `state` `REACHABLE \| UNREACHABLE \| UNKNOWN` (`docs/dmx-engineering.md` §"Controller reachability") | **Every** socket, both listeners. `StateFlow`-backed: snapshot on connect, then every change |

The account frames are payload-free **deliberately, not just by convention**: sockets are open to
operators while `/api/rest/users` is admin-only, so a body here would leak exactly what that gate
withholds. `ownAccountChanged` is sent first, so a demoted admin flips `isAdmin` before it
refetches the user list and takes a 403.

`fixtureNotes.changed` follows every write to the desk's notes against fixtures (phone-views plan D23): a
note written, changed, ticked off, reopened or deleted. The frontend refetches `GET /fixture-notes`. Notes
are the desk's, not a project's, so the frame is machine-scoped, and both roles write them, so every socket
gets it, remote ones too.

`updateStateChanged` is the one payload-carrying exception, and only to the payload-free half of
the convention: for an installer download the frame *is* the progress, and a bare "something
changed" at 2 Hz would mean an HTTP round-trip per tick for a several-hundred-megabyte transfer.
It carries no user data. Disabling and deleting an account are felt through a different mechanism
entirely — they revoke sessions, and the socket closes 4401.

`cloud.state` is Lighting7 Cloud's state (`CloudService.state`, cloud-p0 plan D14), what
`GET /install/cloud` answers, and the second payload-carrying frame. It is **sent to admins alone**,
since every route behind it is admin only; the role is the one resolved when the socket connected, so
a demoted admin keeps receiving it until they reconnect, their REST calls refused at once.
`StateFlow`-backed, so the subscription is the connect snapshot (`WsConnectSnapshotTest` guards it),
outbound only, every operation REST. On the public listener it leaves out a pending adoption's
`userCode` and both verification URIs (`CloudStateDto.forRemote`), since whoever holds the code can
approve the desk into an organisation of their own, and says `remote: true`, which is how the Cloud tab
knows to disable *Adopt*. It changes on an adoption's transitions, a poll's
error and each change of the control channel's status (`CONNECTING`, `ONLINE`, `RETRYING` with
`retryAt`, `OFF`), never per heartbeat. See `docs/cloud-engineering.md` §"The state".

`remoteSession.pending` is the remote sessions waiting for an admin at the desk (cloud-p1 plan D13):
`StateFlow`-backed (`CloudService.pendingSessions`), so the subscription is the snapshot, and a whole
list each time, which every admin window toasts and takes down once its session leaves the list. Only
the desk's own listener is sent it, since only there may one be allowed; *Allow* and *Deny* are REST.
Outbound only. See `docs/cloud-engineering.md` §"Remote sessions".

`osc.state` is OSC in (`OscService.state`, OSC plan §3 "Wire"): whether the desk listens, the counts
since it started, the refused senders, the last 50 messages with what each did, and the received
addresses a change has moved, which every window toasts as a new one arrives. It is the one
machine frame **every** window on the desk's own listener is sent, because the operator at the desk is
who needs to see that a QLab cue did nothing (D12); the settings behind it (`/install/osc`) are an
admin's, and nothing about OSC goes to the public listener (D5). `StateFlow`-backed and republished at
most four times a second, from a coroutine off the collector's thread, so a flood never stops it
saying so. Outbound only. See `docs/osc-engineering.md`.

### Cloud sync — `CloudSyncSocket.kt`

Emitted via `State.cloudSyncEventsFlow`, from REST handlers and from the runs the desk starts itself (the show's
end); `cloudSyncWaiting` from `WaitingChanges.recount`, whenever a project's count moves. Outbound-only, transitions only.

| Message | Payload |
|---|---|
| `cloudSyncStarted` | `projectId` |
| `cloudSyncDone` | `projectId`, `outcome`, `headSha`, `pushed`, `pulled`, `replaced`, `message` |
| `cloudSyncFailed` | `projectId`, `errorCode`, `message` |
| `cloudSyncConflictsPending` | `projectId`, `sessionId`, `conflictCount` |
| `cloudSyncLogAppended` | `projectId`, `entry: SyncLogEntryDto` |
| `cloudSyncProjectImported` | `projectId`, `projectUuid`, `name` |
| `cloudSyncWaiting` | `projectId`, `count`, `from` (the desks the waiting changes came from) |

See [`sync-engineering.md`](sync-engineering.md).

### Programmer — `ProgrammerSocket.kt`

| Message | Payload | Cast |
|---|---|---|
| `programmer.state` | `blind`, `entries: [ProgrammerEntryDto]`, `channels: [ProgrammerChannelDto]`, `lastIncluded?`, `layers: [ProgrammerLayerDto]`, `applied: [ProgrammerAppliedSourceDto]`, `layersChangedSinceInclude: Int`, `heldOutsideSource: Int` | Connect snapshot, again on every project switch and reload, + reply |
| `programmer.entryChanged` | `targetType`, `targetKey`, `attribute`, `value` | Unicast reply |
| `programmer.entryCleared` | `targetType`, `targetKey`, `attribute` | Unicast reply |
| `programmer.cleared` | `cleared: Int`, `fxCleared: Int` | Unicast reply |
| `programmer.blindState` | `blind: Boolean` | Unicast reply |
| `programmer.layerState` | `layers: [ProgrammerLayerDto]`, `applied: [ProgrammerAppliedSourceDto]`, `changedSinceInclude: Int` (the layers Update would write into the included cue, `ProgrammerStore.layerChangesSinceInclude`; 0 unless a cue is included) | **Broadcast** — every tab, on `layersFlow`, which also says the stack again when the include target or the layer baseline moves, and on `ProgrammerStore.referencesRevision`, since a value palette's ring reads its references (palette-references plan D12) |
| `programmer.includeTarget` | `target: IncludedTargetDto?` | **Broadcast** — set by Include or Record, cleared by Clear |
| `programmer.error` | `message: String`, `code?: String` (`LOOK_LAYER_TARGETED`; absent for the rest) | Unicast reply |
| `programmer.sceneryState` | `projectId?`, `elements: [{elementUuid, state}]`, `changedSinceInclude?` | Connect snapshot + **broadcast** — `StateFlow`-backed (`ProgrammerScenery.flow`); also the reply to `setScenery` / `clearScenery` |
| `programmer.tempoState` | `projectId?`, `masters: [{speedMasterUuid, bpm, staged?, released?}]`, `changedSinceInclude?` | Connect snapshot + **broadcast** — `StateFlow`-backed (`ProgrammerTempo.flow`); also the reply to the four tempo frames |
| `provenanceState` | `entries: [ProvenanceEntryDto]`, `programmerRevision: Long` | **Broadcast** — on every layer event, coalesced to ≤1 per 50 ms |
| `programmer.keyStack` | `requestId?`, `targetType`, `targetKey`, `attribute`, `blind`, `stacks: [{targetKey, layers: [KeyStackLayerDto]}]`, `error?` | Unicast reply — one stack for a fixture, one per member for a group |
| `programmer.targetCleared` | `requestId?`, `targetType`, `targetKey`, `values: Int`, `fx: Int`, `partial: [{fxId, fxType, targetKey, isGroupTarget, attribute}]`, `error?` | Unicast reply |

`applied` is the same stack resolved: one entry per Look or palette on the stack, a palette's naming
every target it covers, each group marked `all` or `some` by how many of its heads the palette holds
(`ProgrammerLayerStack.appliedState`). A Look's names none: it is lit whatever is selected
(absolute-looks plan P4), so its presence is the whole answer. It rides beside `layers` rather than replacing it — the
Layers pane edits layers, a busk pad's ring reads coverage, and the desk answers the coverage
question so the client never expands a group or matches a target itself. Because that resolution
reads **live** group membership, this frame is re-sent on `fixturesChanged` too: a patch or group
edit changes what the standing layers cover without changing a layer, and nothing else would tell
the pads. See
[`lighting-composition-model.md`](lighting-composition-model.md) §"Applied state is resolved by the
desk".

`programmer.sceneryState` lists every element the programmer holds, in the order first held, each
state object holding only the states held. `elements` is always sent, empty included: an empty
overlay is a real state, and must reach a client as "nothing held". What the stage then *shows* is
`scenery.state`'s job, where a held element's entry names `source.kind: "programmer"`.
`changedSinceInclude` (scenery-programmer plan session 3) counts the held elements Update would write
that the included cue or Look does not already say — against a baseline Include, a retargeting
Record and a Mode A Update set — and is absent until one has. It rides this frame rather than the
client diffing a snapshot of its own because the include target and the overlay are two flows, and
nothing orders their frames: a snapshot taken at the include transition could land on either side
of the overlay's Include. The source strip adds it to its value dirty count.

The four broadcast frames are broadcast for the same reason: the programmer is shared, so a
second tab reordering the stack or pressing Include must not leave the first showing a stale view.
Without the `layersFlow` subscription, a mutation that moved no value pushed no `provenanceState`
either, and other tabs kept a stale layer list indefinitely.

`ProgrammerEntryDto` carries `targetKey`, `attribute`, `value` (the canonical literal), `owner`,
`touched`, `sourceGroup?`, `owners` (every owner holding the attribute, most recent first), `underCheck?`
`{value, owner, touched, sourceGroup?, reference?}` (while `owner` is `check`, the operator's value it holds
the head over, which is what Record takes) and `layer?` `{layerId, layerSource, value}`: what the layer stack gives the property, absent where it gives
nothing. While `owner` is `layers` that is the winning value itself; under any other owner it is the value
the entry covers, and what the property goes back to when the entry is cleared.
`ProvenanceEntryDto` carries `targetKey`, `attribute`, `source`
(`PARKED`|`PROGRAMMER`|`FX`|`CUE`), `cueId?`, `cueStackId?`, `fxId?`, `layerId?` and
`layerSource?` — the last two so the desk can answer "why is this fixture this colour?" by naming
*Warm Wash* rather than *a cue* — and `bundled` (omitted when empty): for a cue-won colour whose
W / A / UV a bundled emitter's own row supplied, one `{attribute, cueId?, cueStackId?, layerId?,
layerSource?}` per emitter, because that colour's bytes came from two contributors (see
[`lighting-composition-model.md`](lighting-composition-model.md) §"A bundled emitter's own row
beats the colour's copy"). A `CUE` key a stack's Move in dark holds carries `moveInDark`
`{stackId, targetEntryId, targetCueId, label}` (omitted otherwise), the cue the head is moved for, and
no `cueId`, so the fixture sheet's chip reads *Move in dark · Q12*. A position key on which a stack keeps a dark
head where it stood, with no move for it, is a `CUE` entry with the stack as `cueStackId` and neither `cueId`
nor `moveInDark`; the chip reads *Cue*.

**`KeyStackLayerDto`** is one layer of an attribute's stack (`ProvenanceService.keyStack`), listed
top first: `PARK` (its `parkedChannels`), `PROGRAMMER_FX` (an FX in the programmer band),
`PROGRAMMER` (one owner's slot: `owner`, `value`, `ageMs`, and `universe`/`channel` on a raw
sideband slot), `FX` (any other FX, cue or manual), `MOVE_IN_DARK` (a stack's Move in dark holding a
dark head ahead of its GO, move-in-dark plan D11: the stack as `cueStackId`, the `targetEntryId`,
`targetCueId` and `label` it is moved for, its `value` and `onStage` where a `CUE` row would have
them — the `CUE` row under it is then what the cues alone compose, never on stage), `CUE` (what the cues compose to, with
the winning `cueId`, `cueStackId`, `layerId`, `layerSource` — from `underlyingSources` against the
one Tier 4 snapshot the read takes) and `BASE` (`LayerResolver.baselineFor`). Every layer carries
`onStage` — contributing to what the rig shows now, walked in output order (park, FX by
priority, the programmer, the cue, the base), an on-stage Override FX, a programmer value, a
cue value or a full park covering what is below. The FX kinds carry `fxId`, `fxType`,
`fxName`, `cycle` and its `cycleUnit` (beat-timing plan D8), `timing` (`HEAD` where `cycle` is a head's,
beats-everywhere plan D4), `blendMode`, `running`, the reported masters, and **`heldBack`** —
`FxSuppression.isSuppressed`'s answer over the engine's own suppression snapshot, and
`BlindHold`'s over one read of blind, the tick's questions asked of the same code, so the sheet's
*held back* mark cannot disagree with the rig — with **`heldBackReason`** beside it whenever it is
true: `STOMP` (a layer above stomps it), `PROGRAMMER` (the programmer's value on the key, never a
band FX), `LATER_PAD` (a later pad's value holds a pad's Replace FX back, hall-notes D6), `BLIND`
(Blind holds the programmer band, show-cue-editing plan D7) or `REPLACED` (a
replacing busk stack above it on the key, busk-stack plan D8 — a weight rather than a switch, so the
FX still paints at what that stack leaves it), asked in that order, so a stomped band FX still reads
`STOMP` under Blind. A desk that predates the field sends
none, and the client reads an unreasoned hold as `PROGRAMMER`, which every hold then was. An
FX painting every channel of the key under a sibling key — a Circle on `position` under a `pan`
row — is on that key's stack too, as provenance credits it (`lighting-composition-model.md`
§"Reading one attribute's stack"). Fields that do not belong to a layer's kind are absent.

`provenanceState` doubles as the client's cue to refetch `programmer.state` — it is the one
broadcast that fires for a programmer write made by a MIDI surface, a locate, or another tab.
A crossfade's weight ticks are layer events too, so a running fade republishes provenance at up
to ~20 Hz; each frame carries `programmerRevision`, a monotonic count of the triggers that could
have moved the programmer's value set, which a weight-only republish (winner maps carried forward
unchanged) does not bump — so the client refetches only when the revision moved, not ~10×/s for
the whole fade. It is a counter on every frame rather than a per-frame flag because the broadcast
flow is replay-1 + DROP_OLDEST and a slow tab can skip frames mid-fade: whatever frame does
arrive carries the latest revision, so an off-connection write is never stranded. A frame
omitting the field (an older server) makes the client refetch every frame — the old behaviour.

On a warm desk the connect snapshot and the replayed flow value can each deliver
`programmer.includeTarget`, `programmer.layerState` and `provenanceState` twice. Harmless: all
three are idempotent, and the client coalesces repeated provenance frames into one debounced
refetch.

### Surfaces — `SurfaceSocket.kt`

| Message | Payload | Cast |
|---|---|---|
| `surfaceIdentify.state` | `sessionId`, `waiting`, `deviceTypeKey?`, `deadlineMs?`, `remainingMs?` (the time left at send, counted down on the client's own clock as `effects.armed`'s is), `reason?` (`cancelled` \| `timeout`) — the banner, and how a wait ended without a touch | Owning connection only |
| `surfaceIdentify.captured` | `sessionId`, `deviceTypeKey`, `displayKey`, `controlId`, `part` (`MAIN` \| `PUSH`) | Owning connection only |
| `surfaceMap.state` | `projectId`, `deviceTypeKey`, `layers: {layer: {"controlId:PART": ResolvedPart}}` — every control part's resolved binding on every layer, labelled and judged by the desk (surface-setup plan D15); see `midi-control-surface-engineering.md` §"The served picture" | Connect snapshot (one per device type) + a frame per type that changed (a `StateFlow`) |
| `surfaceUses.state` | `projectId`, `uses: {subjectKey: [{deviceTypeKey, deviceLabel, controlId, part, layer?, label, does?, fromJob?}]}` — every control part acting on each group, fixture and record, keyed `group:<key>`, `fixture:<key>` or `record:<KIND>:<uuid>` (surface-setup plan session 6); see `midi-control-surface-engineering.md` §"The served picture" | Connect snapshot + a frame whenever it changed (beside the map's `StateFlow`) |
| `surfaceBank.bindingsChanged` | `projectId`, `changeType: added\|updated\|removed\|reloaded`, `bindingId?` | Broadcast |
| `surfaceBank.state` | `activeBanks: {displayKey: bank}` (null values elided), per attached device | Connect snapshot + broadcast |
| `surfaceBank.changed` | `displayKey`, `deviceTypeKey?` (null once the device has detached), `previousBank?`, `newBank?` | Broadcast delta |
| `surfaceEncoderBank.state` | `attributes: {displayKey: {attribute, colourAxis?}}`, per attached device; a device absent is on `dimmer` | Connect snapshot + broadcast (one `StateFlow`) |
| `surfaceScaler.state` | `blackoutEnabled`, `grandMasterEnabled` (the grand master's level read as `> 0`) | Connect snapshot + broadcast |
| `surfacePickup.changed` | `displayKey`, `controlId`, `state`, `target?` | Broadcast — soft-takeover pickup indicator |
| `surfaceDevices.state` | `devices: [{displayKey, displayName, typeKey?, isMatched, hasInputPort, hasOutputPort, activeBank?}]`, `activeBank` the device's own | Connect snapshot + broadcast |
| `surfaceControls.state` | `displayKey`, `controls: {controlId: {value?, physical?, touched, led: on\|off\|none, ring: on\|off\|none}}` | Connect snapshot (one per attached device, explicit `sendSnapshot`) + broadcast after every full resync; an empty `controls` map is a detach |
| `surfaceControls.changed` | `displayKey`, `controls: {controlId: …}` (only the controls that changed, at their current state) | Broadcast delta, conflated to at most one frame per device per 50 ms |

`surfaceBank.changed` carries previous→new only, so a client that never saw a switch has nothing to
render from — hence `surfaceBank.state` as its own frame, taken as a subscription to the `active`
`StateFlow` rather than a one-shot read, so a switch landing between snapshot and subscription
isn't lost by both.

`surfaceScaler.state` re-subscribes through `flatMapLatest` off `projectChangedFlow`, because
`state.show.globalScalerState` is re-created on project switch and a plain `combine` at connect
time would observe the previous project's facade forever.

`surfaceControls.*` is the control-state stream of `docs/plans/completed/midi-surface-plan.md` D7: what
`SurfaceFeedbackPublisher` *told the hardware* — the fed-back value (null for mixed, unbound or no
selection), the last inbound physical position of a fader, touch, LED and ring — written at the
publisher's send sites before any early return and stored in `midi/ControlStateTracker.kt`. The
deltas are a replay-0 stream and the snapshots fire only on a resync, so the connect frame is an
explicit `sendSnapshot` from the tracker's store. The view never recomputes a control from DMX: if
the picture and the desk disagree, the publisher is wrong, which is the bug worth finding.

## Connection lifecycle

### On connect

1. Session-cookie auth check; unauthenticated sockets are accepted and then closed `4401`.
2. `SocketScope` opened; the revocation stream is subscribed so a session revoked mid-boot closes.
3. Machine-scoped subscriptions registered (`setupMachineSubscriptions`, then
   `setupWindowsSubscriptions`) — these predate the warm-up gate because they read nothing off
   `state.show`.
4. `bootProgressState` sent, then streamed until `isShowReady`; a `FAILED` boot returns here.
5. `SocketConnection` created and added to the global `connections` set.
6. Each domain's `setupXxxSubscriptions` runs: the `FixturesChangeListener` is registered, live
   subscriptions are opened, and **every stateful family's snapshot is pushed** (§"Snapshot rule").
   The client needs to request nothing.

The snapshot burst has **no guaranteed order**: the families are set up in separate coroutines, so
a client must key off message type, never position. A client may also receive machine frames while
still showing the boot overlay — harmless, since the invalidations are idempotent.

### Message loop

```kotlin
for (frame in incoming) {
    try {
        when (val message = converter?.deserialize<InMessage>(frame)) {
            null -> System.err.println("WS /api: undeserializable frame ignored")
            else -> scope.traceMessage(message) { withContext(scope.writeOrigin(message)) { dispatch(scope, message) } }
        }
    } catch (e: CancellationException) { throw e } catch (e: Exception) { /* logged */ }
}
```

Each frame runs under its own `WriteOrigin` (`plugins/HistoryOrigin.kt`): the socket's account and
announced window, a label, and for a frame sent at drag rate a key that folds its repeats into one
programmer step (`docs/lighting-composition-model.md` §"Programmer history"). The stored records a
frame changes — a park, a learn — are one show-history entry of the same origin's, and the current
project has its record cache before the frame runs (`docs/undo-engineering.md`).

`dispatch` is the `when` over the domains (`is ChannelInMessage -> handleChannel(scope, message)`,
…). `traceMessage` (`plugins/SentryTracing.kt`) makes a gesture frame a Sentry transaction and
does nothing for a continuous or snapshot one, by `TraceSampling.WS_MESSAGES` —
`docs/observability-engineering.md` §"Sampling".

The per-message guard is load-bearing: one bad frame (unknown universe, stale fixture key,
malformed payload) must not tear down the operator's whole socket.

### Windows

A window is a **connection-scoped fact**, and the only family whose rows are created and destroyed
by the lifecycle above rather than by anything an operator does.

- **On connect**, `setupWindowsSubscriptions` runs in the machine band (step 3), so `windows.state`
  arrives while the client may still be showing the boot overlay — listing the *other* windows,
  since this one has announced nothing yet.
- **A client announces on every `open`**, which is the one kind of client-side `open` branch the
  frontend's "where a WS bridge subscribes" rule allows: re-sending what the *server* forgot. The
  registry keys by socket, so a reconnect is a new row and only the client knows what to put in it.
  Note the announce is handled in the message loop, which is behind the warm-up gate — the machine
  band buys the snapshot and the broadcast, not an earlier announce.
- **On disconnect**, `windowRegistry.remove(scope.id)` runs in the same `finally` as the learn-session
  cleanup. There is no heartbeat and no timeout: the socket closing *is* the window closing.

Note the contrast with the **hand**, which looks like a sibling and is not: `hand.*` is registered in
the *show* band (step 6) and cleared by the project collector, because it holds one project's record
ids, where a window outlives a switch and its `view` still means something afterwards.

### On disconnect

1. Connection removed from `connections`.
2. `scope.cancelAll()` cancels every subscription and pending snapshot job.
3. Learn sessions this connection owns are cancelled.
4. This connection's windows-registry row is removed, if it announced one, and it is detached from
   `render_view`'s jobs — one it held ends now, not at its timeout.
5. The fixtures listener is unregistered from whatever `Fixtures` instance is current — the project
   may have switched mid-connection, which is why `setupBroadcastSubscriptions` returns a closure
   rather than the caller holding the instance.

A send racing teardown becomes a quiet `CancellationException` (`SocketScope.send`), so collectors
unwind instead of pumping frames into a dead socket. Anything else — a serialization bug in an
`OutMessage` — stays loud and fails the session scope, so a broken message type can't silently
stale the UI.

The handler itself never ends by throwing that cancellation. A 4401 sent by a subscriber makes Ktor
cancel the outgoing channel, so a send the handler is making at that moment (a warm-up frame, a
reply) fails. A handler that throws has Ktor drop the connection, sometimes before the close frame
is written, and the client then reads 1006 rather than 4401. So `webSocket("/api")` returns instead
while its own coroutine is still active and `closeReason` is complete (Ktor completes it before it
cancels the channel), and Ktor finishes the close.

## Real-time channel updates

When DMX values change anywhere in the system:

```
ArtNetController
    │ channelChanged
    ▼
Fixtures (ChannelChangeListener)
    │ channelsChanged(universe, changes)
    ▼
FixturesChangeListener (one per WebSocket, BroadcastSocket.kt)
    │ scope.send
    ▼
WebSocket client
```

Each connected client receives only the channels that changed:

```kotlin
override fun channelsChanged(universe: Universe, changes: Map<Int, UByte>) {
    if (universe.subnet != 0) return
    fire(ChannelStateOutMessage(changes.map { ChannelState(universe.universe, it.key, it.value) }))
}
```

The connect snapshot is the whole buffer with parked values overlaid, so clients see what fixtures
are actually emitting rather than the underlying buffered value.

**A remote socket is capped** (cloud-p1 plan D14, `plugins/RemoteFrameCap.kt`). On the public listener,
where a remote session's frames cross the internet, `SocketScope.send` holds `channelState` to
`cloud.remote.channelStateHz` frames a second (default 20, 0 for no cap), merging the frames sent within
an interval — each (universe, channel) at its latest level, `snapshot` kept if any frame merged had it —
and `provenanceState`, a whole snapshot each time, to its latest frame at half that rate. The first frame
after a quiet spell goes at once. A socket on the desk's own listener is never capped. Every sender of
those two frames goes through `send`, so none of them needs to know.

**Subnet limitation**: only subnet 0 is on the wire. Universe numbers are sent as-is (0–15 within
subnet 0); frames for other subnets are dropped at the listener.

## Thread safety

- `connections`: `Collections.synchronizedSet`.
- `SocketScope.pendingBeatRequests` / `ownedIdentifySessions`: synchronized sets, mutated from both
  the frame loop and subscription collectors.
- `FixturesChangeListener` callbacks are **non-suspending and may arrive on the DMX transmission
  thread**; `BroadcastSocket.fire` bridges them with `session.launch { scope.send(…) }`, which is
  safe because `DefaultWebSocketServerSession` is its own `CoroutineScope`.
- Every subscription job is tracked by `SocketScope.subscribe`/`sendSnapshot`, so teardown is one
  `cancelAll()` rather than per-job bookkeeping — historically a source of forgotten cleanups.

## Message serialization

kotlinx.serialization polymorphism over two sealed roots, with a per-domain sealed layer between:

```kotlin
@Serializable sealed class InMessage
@Serializable sealed class OutMessage

@Serializable sealed class FxInMessage : InMessage()

@Serializable
@SerialName("removeFx")
data class RemoveFxInMessage(val fxId: Long) : FxInMessage()
```

`@SerialName` is the JSON `type` discriminator. The intermediate sealed class is what lets the
top-level dispatcher enumerate *domains* while each `handleXxx` matches its own leaves
exhaustively — the compiler then refuses to let a new message ship without a handler.

## Adding a domain

One file, five edits:

1. Define `sealed class XxxInMessage : InMessage()` (and `XxxOutMessage : OutMessage()`) with the
   leaf messages and their `@SerialName`s.
2. Add `handleXxx(scope, message)` with an exhaustive `when`.
3. Add `setupXxxSubscriptions(scope)` if the family has live state — and push its connect snapshot
   there, per §"Snapshot rule". A flow on the show goes through `scope.subscribeShow`, never
   `subscribe`, or it goes quiet at the first project switch.
4. Add one arm to the `dispatch` `when` in `Sockets.kt` and one call to setup.
5. Classify each new inbound frame in `TraceSampling.WS_MESSAGES` — continuous, snapshot or
   gesture; `TraceSamplingTest` fails until it has a row.

Register in the **pre-warm-up band** only if the family reads nothing off `state.show`; everything
show-scoped goes after the gate. Then add the family to the tables above.

## File reference

| File | Purpose |
|---|---|
| `plugins/Sockets.kt` | Plugin config, `/api` endpoint, auth + warm-up gates, frame dispatch, teardown |
| `plugins/SocketScope.kt` | Per-connection context: `send`, `subscribe`, `subscribeShow`, `sendSnapshot`, `cancelAll` |
| `plugins/RemoteFrameCap.kt` | The rate cap on a public-listener socket's `channelState` and `provenanceState` |
| `plugins/SocketMessages.kt` | The `InMessage` / `OutMessage` sealed roots |
| `plugins/SentryTracing.kt` | `traceMessage`: a gesture frame as a Sentry transaction (and the HTTP plugin) |
| `plugins/BootSocket.kt` | `bootProgressState` |
| `plugins/BroadcastSocket.kt` | `FixturesChangeListener` wiring and the 15 broadcast frames |
| `plugins/ChannelSocket.kt` | DMX channel state, mapping, `updateChannel` programmer shim |
| `plugins/CloudSyncSocket.kt` | Sync lifecycle frames |
| `plugins/FxSocket.kt` | Active-FX state, the six FX writes and their `fxError` refusal |
| `plugins/GrandMasterSocket.kt` | The grand master's level: `grandMaster.state` and `grandMaster.set` |
| `plugins/HistorySocket.kt` | What the key takes, per socket: `history.state` |
| `plugins/HistoryOrigin.kt` | The write origin the socket, REST, MCP and surface doors run each request under |
| `plugins/LocateSocket.kt` | The located targets: `locate.state` |
| `plugins/RecentValuesSocket.kt` | The value editors' recent values: `recentValues.state` and `recentValues.record` |
| `plugins/StackFxAmountSocket.kt` | Each stack's FX amount: `stackFxAmount.state` and `stackFxAmount.set` |
| `plugins/MoveInDarkSocket.kt` | What the live show moves in the dark: `moveInDark.state` |
| `plugins/ShowTimeSocket.kt` | The live show's show time: `showTime.state` |
| `plugins/MachineSocket.kt` | Accounts, install row, update state, Lighting7 Cloud state, Art-Net controller reachability (machine-scoped band) |
| `plugins/ParkSocket.kt` | Park state and park/unpark writes |
| `plugins/ProgrammerSocket.kt` | Programmer values, layer stack, include target, provenance |
| `plugins/ProjectSocket.kt` | Current project and switch events |
| `plugins/SelectionSocket.kt` | The desk selection: snapshot + broadcast, and its writes |
| `plugins/SpeedMasterSocket.kt` | Per-master tempo: state, BPM writes, tap, beat stream |
| `plugins/SurfaceSocket.kt` | MIDI learn, banks, scaler, devices, pickup, the control-state stream |
| `plugins/BuskSocket.kt` | The showing busk page: snapshot + broadcast, and `busk.setPage` |
| `plugins/ScenerySocket.kt` | `scenery.state`, the live scenery: snapshot + broadcast, built at send time |
| `plugins/WindowsSocket.kt` | The windows registry: announce, the list, and the five commands (machine-scoped band) |
| `plugins/StageRenderSocket.kt` | `render_view`'s job to one window, `stageRender.request` (signed-in sockets on the desk's own listener only) |
| `plugins/ErrorHandling.kt` | REST `StatusPages` net — not on the WS path, listed only because it shares the package |
| `plugins/HTTP.kt` | OpenAPI / Swagger UI config — likewise not WebSocket |
| `show/Fixtures.kt` | The `FixturesChangeListener` interface itself |

## Related documentation

- [API Conventions](api-conventions.md) — the REST counterpart of §"Conventions"
- [Desk Accounts](desk-accounts.md) — the 4401 close path and live revocation
- [FX System](fx-engineering.md) — what `fxState` and the `speedMasters.*` family describe
- [Composition Model](lighting-composition-model.md) — what `provenanceState` is reporting on
- [Desk Screens](desk-screens.md) — what the `windows.*` family is for: the two desk screens, the
  `?window=` contract and the secure-context rule
- [Cloud Sync](sync-engineering.md) — the `cloudSync*` lifecycle
