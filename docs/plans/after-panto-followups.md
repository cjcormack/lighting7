# After the pantomime: follow-ups for the new year

Work deliberately left out of changes made during the pantomime run, to pick up once the run is over.
Each item says why it waited and what doing it means. When one lands, delete its section and give it
a row in [`followups.md`](followups.md)'s Completed table.

## Index

| Slug | Area | From |
|---|---|---|
| [`AP-CONTROLS-SPREAD`](#ap-controls-spread) | FE | the Controls column |
| [`AP-CONTROLS-TYPED`](#ap-controls-typed) | FE | the Controls column |
| [`AP-CONTROLS-FX`](#ap-controls-fx) | FE | the Controls column |
| [`AP-CONTROLS-TIMELINE`](#ap-controls-timeline) | FE | the Controls column |
| [`AP-CONTROLS-GROUP-MIXED`](#ap-controls-group-mixed) | FE | the Controls column |
| [`AP-FOG-CATEGORY`](#ap-fog-category) | Fixtures | the Controls column |
| [`AP-HTP-LOOSE-DIP`](#ap-htp-loose-dip) | Cues | surface playback levels |
| [`AP-LOOKS-IN-CUES`](#ap-looks-in-cues) | Programmer, cues | programming the pantomime |
| [`AP-XTOUCH-LAYER-B`](#ap-xtouch-layer-b) | Surfaces | debugging the surface at the desk |
| [`AP-SYNC-SHOW-SAFE`](#ap-sync-show-safe) | Sync | a slow GO in the 13 December 12:30 show |
| [`AP-GO-FROM-MEMORY`](#ap-go-from-memory) | Cues, surfaces | the MIDI latency investigation |
| [`AP-SURFACE-INPUT-THREAD`](#ap-surface-input-thread) | Surfaces | the MIDI latency investigation |
| [`AP-SNAP-WRITE-DIRECT`](#ap-snap-write-direct) | DMX | the MIDI latency investigation |
| [`AP-MIDI-TRACING`](#ap-midi-tracing) | Observability | the MIDI latency investigation |
| [`AP-SHOW-GO-REFETCH`](#ap-show-go-refetch) | FE | the MIDI latency investigation |
| [`AP-WAL-ON-QUIT`](#ap-wal-on-quit) | Database | the soak test of the WAL change |
| [`AP-EDIT-HOLDS-WRITER`](#ap-edit-holds-writer) | Cues, database | the soak test of the WAL change |
| [`AP-COLD-START-GO`](#ap-cold-start-go) | Cues, surfaces | the soak test of the WAL change |
| [`AP-GO-HOLDS-SURFACE`](#ap-go-holds-surface) | Cues, surfaces | the soak test of the WAL change |
| [`AP-SOAK-HARNESS`](#ap-soak-harness) | Testing | the soak test of the WAL change |

The MIDI latency investigation of 14 December (the write-up is the artifact
`https://claude.ai/artifact/5w4MdUKwnTL3qjBHphc7D9`) traced a surface button from its MIDI byte to
the Art-Net frame and matched every slow press in the 13 December show with a database wait in the
same 30 s window. Its two cheapest fixes went in during the run: a GO, back, go-to or stop no longer
announces `cueStackListChanged`, and binding health is re-judged on a throttled worker; and
`midi.queue_wait` and `midi.dropped` now measure the input queue. The five items the index credits to it
are the rest.

The Controls column is the programmer grid's and the cue editor's column for the channels no other
column covers (`frontend/docs/ui-programmer.md` §"The Controls column"). Its first version sets and
releases controls one at a time; these are what it left out.

### `AP-CONTROLS-SPREAD`

**Spread across the Controls column.** A marquee over Controls cells offers no Spread
(`spreadAttributeForColumn` answers null, and `SpreadPopover`'s `SPREAD_COLUMNS` leaves it out),
because a Controls cell is several properties and Spread spreads one. **Then**: let Spread ask which
control first, and spread that one as raw bytes, as the Speed column does (editor-kit plan D15).

### `AP-CONTROLS-TYPED`

**A typed value across a marquee of Controls cells.** A character typed at a Controls cell opens its
editor with a line saying to type into one control: the cell has no one number for the keystroke to
land in. **Then**: where every cell in the marquee shares exactly one control (a row of Fog Fury Jetts),
seed that control's field with the keystroke, as the level cell does; keep the line where they share
several.

### `AP-CONTROLS-FX`

**Starting an FX from the Controls column.** The column has no FX lens or picker of its own, and a
controls cell's FX are started from the fixture sheet's tray. **Then**: open `FxPicker` on the Controls
family from the cell, its Slot Steps on the control the editor last touched.

### `AP-CONTROLS-TIMELINE`

**The Timeline's rig columns.** The stack Timeline's rig cells compare a cue's state per family
(`docs/cue-stacks-engineering.md` §"Rig columns"), and controls fall in Beam there, unnamed. **Then**:
decide whether a control (fog above all) earns a rig column of its own, so a stack's fog cues read down
one column.

### `AP-CONTROLS-GROUP-MIXED`

**Group rows whose members' controls differ.** A group row's Controls cell lists only the controls
every member shares (`sharedControls`), in every scope, and a cue's group own row is written only for
a control they share. A group of a fog machine and a moving head therefore shows nothing of either's own
controls. **Then**: list every member's controls, each noting which members take it, and skip the rest
on write, as a marquee across fixture types already does.

### `AP-FOG-CATEGORY`

**A category of its own for fog.** The Fog Fury Jett's `fog` slider is category `OTHER`
(`fixture/dmx/AdjFogFuryJettFixture.kt`), which says nothing about what it does. It stays an attribute
(a level held for as long as fog is wanted, LTP), never a one-shot `@FixtureTrigger`. **Then**: add an
`ATMOSPHERE` category on both sides (backend `AttributeCategory`, frontend `AttributeCategory`, and the
family map in `lib/attributeFamily.ts` with the backend's `family()`), file it with the controls, and let
the Stage view and the Timeline recognise it.

### `AP-HTP-LOOSE-DIP`

**A stack crossfade dips under a loose hold on the same head.** A loose Layer 4 contributor (a pad
hold at `setAssignments`' default weight 1.0, `fx/CueHolds.kt`; a playback level at its fader's weight)
pushes an HTP bucket's weights over 1 while a stack crossfades on that head (`fx/CueCrossfadeDriver.kt`
gives the outgoing cue 1 − e and the incoming e), so `composeHtpScalar` (`fx/CueAssignmentResolver.kt`)
leaves the linear blend for max(value × weight). A playback at 30% under a stack fading 80% → 80% shows
about 40% mid-fade instead of 80%. **Then**: leave loose holds at full weight out of the crossfade pair's
sum in `composeHtpScalar`, so the pair blends linearly and the hold takes part by HTP; check pad holds
as well as playback levels.

### `AP-LOOKS-IN-CUES`

**How Looks layer into a cue in the programmer.** The intent was to build a set of Looks and compose
cues from them (`docs/lighting-composition-model.md` §"Looks, palettes and layers"). Programming the
pantomime, that is not how cues got made: getting a cue to look right means adjusting all of its Looks
and its local values together, and with Looks that is a walk between several of them. Sometimes the
change should stay in this cue and not reach the other cues using the Look, while other times the Look
is shared on purpose. Looks still seem a useful idea; the workflow around them has not been. **Then**:
revisit how a cue's Looks and local values are edited as one picture in the programmer, and how a cue
changes a Look for itself alone while still sharing it elsewhere.

### `AP-XTOUCH-LAYER-B`

**The X-Touch Compact's Layer B.** The profile (`midi/devices/XTouchCompactStandard.kt`) maps only the
hardware's Layer A MIDI: faders CC 1–9, touch CC 101–109, encoders CC 10–25, pushes notes 0–15,
buttons notes 16–54. The device's own Layer B button switches it to a second map, so on B its faders
fall to the device's stored Layer B positions (0), the desk's motor feedback on Layer A's CCs never
reaches them (the Grand Master fader sits at 0 while the desk reads 100%), and B's bindings appear not
to fire. This is the open step 7 of `FU-MANUAL-SURFACE-SETUP-S1` in
[`manual-validation.md`](manual-validation.md). A layer change also races its resync: `setBank` lands
at once (`SurfaceInputRouter`), while the motors' new positions come later off
`ActiveBankState.changes` (`SurfaceFeedbackPublisher`), and in between a move is judged against what
the fader showed on the old layer (`SoftTakeoverStateMachine.acceptInboundFader`). A fader unbound
there shows nothing and so takes any move, a jump to 0 included. **Then**: capture what the device
sends on Layer B (`receivemidi dev "X-TOUCH COMPACT"`; Behringer's factory map is believed to be
faders CC 28–36, touch CC 111–119, encoders CC 37–52, pushes notes 55–70, buttons notes 71–109), give
each control a per-layer address so input routes and feedback goes out on the active layer's numbers,
and judge a move after a layer change against the new layer's readback rather than the old one's.

### `AP-SYNC-SHOW-SAFE`

**Make a sync run safe beside a show, and let auto-sync run again during one.** In the 13 December
12:30 show the desk's writer connection was held for 4.2 s by the 12:40 auto-sync run
(`db.connection.wait`), and two GOs earlier in that show waited 227 ms and 261 ms for it. A run
snapshots, diffs and imports in long transactions on the one writer connection (`maximumPoolSize = 1`,
`docs/database-engineering.md`), so a GO, the FX tick's transactions and every other write queue behind
it. For the run, `AutoSyncScheduler` holds every project's auto-sync while a cue stack runs in this desk
(`showRunning()`, the live show's active stacks rather than a saved playhead), writing one
`AUTO_SYNC_SKIPPED` activity row per show, and a manual `Sync now` still runs whenever it is pressed.

**Then**: take the run's long work off the writer, so a GO never waits behind it:
- export the snapshot on a reader connection, which in WAL needs no writer;
- do the git and diff work outside any transaction;
- import in short transactions, or as one transaction measured and shown to stay brief.

Measure a real show's run with `db.connection.wait` and the `cue.go` spans, then remove the show-running
hold. Decide at the same time whether a manual `Sync now` during a show should warn first.

### `AP-GO-FROM-MEMORY`

**A GO that opens one transaction, not six.** A surface show GO reads the playhead
(`DaoProject.activeStackId`), the stack's row and `runState.effectiveNext` before `cueStackGo`, which
resolves the stack's uuid and then runs `advanceStack` and `activate`, each in its own transaction on
the writer. WAL took the screens' reads off that connection, so each costs a few milliseconds when
nothing else writes, but any write in front of one still delays the light. **Then**: answer the
playhead, the stack's run settings and the on-deck entry from the run state the desk already holds
(`showChanged`, `CueRunStateTracker`), and cache uuid → id for stacks, cues and entries as
`stackIdForUuid` does, invalidated on the list-change signals. Count the connection acquisitions per GO
in a `RouteIntegrationTest` before and after (`DeskMetrics.global.dbConnectionWait.count`).

### `AP-SURFACE-INPUT-THREAD`

**One input thread per surface, faders coalesced, buttons never dropped.** Each device's events run
one at a time on a `Dispatchers.Default` collector, so a slow press holds every later event, faders
included, and a long stall can overflow the 256-event `DROP_OLDEST` buffer, which may drop a release
and leave a flash on. `midi.dropped` now counts those drops. **Then**: give each surface a
single-thread dispatcher as OSC has, conflate `Move` events per control so a backlog is one write per
fader, and carry presses and releases on a queue that never drops. Changing how input is ordered is why
this waited for the run to end.

### `AP-SNAP-WRITE-DIRECT`

**A snap write that skips the changer pool.** `ControllerTransaction.apply()` blocks on `runBlocking`,
under the publish lock, until each channel's changer on the shared `ArtNet-changer` pool has taken the
write, and during a big crossfade those changers are busy with 10 ms fade steps. Faders peaked at
32 ms in the show, so this is unproven. **Then**: measure the wait inside `apply()` under a crossfade
first; if it matters, let a write with `fadeMs = 0` go straight to `currentValues`.

### `AP-MIDI-TRACING`

**Trace a surface input as OSC's messages are.** MIDI has no transaction of its own, so a `cue.go`
span cannot say which door it came through, and `midi.latency`'s `ingressButton` mixes the dispatch
with every listener a GO fires (and times a button's release too). **Then**: a sampled
`surface.input` transaction with child spans (as `osc.message` has), `ingressButton` split into
dispatch and listeners, a count of database acquisitions per input, and `egressLed`/`egressMotor`
timed from enqueue to the USB write rather than the enqueue alone (`docs/observability-engineering.md`).

### `AP-SHOW-GO-REFETCH`

**The Show view's own GO still refetches everything.** `activateProgram`, `advanceProgram` and
`goToStack` (`frontend/src/store/cueStacks.ts`) invalidate `CueStackList` in the operator's browser,
which refetches the stack list, the timeline, its rig, the move-in-dark plan, the prompt book and any
open stage-element scenery after every GO, though the `cueRunStateChanged` and `showChanged` frames
already patch what moved. The soak test of 14 December measured what the same refetch cost on the other
screens before the GO stopped announcing the list: over 20 minutes of show load each socket got 525
`cueStackListChanged` frames against 147, one per cue edit, and the screens read 30 times a second against
20. Every other window then followed about 2,300 GOs from run state alone, the Act 1 to Act 2 crossing
included. **Then**: drop `CueStackList` from those three mutations' tags, and check the
Show view, the cue table and the Prompt Book still follow a GO from run state alone. Taken by
[`ui-latency-plan.md`](ui-latency-plan.md) session 1.

The soak test of the WAL and GO changes on 14 December (the report is the artifact
`https://claude.ai/artifact/DL8DrH2Zy6DVJA1ms9W1W2`) ran the Sleeping Beauty show under load on both
builds and found the three items below. Neither loses data or stops a GO, so both wait for the run to end.

### `AP-WAL-ON-QUIT`

**The desk never folds its WAL in when it quits.** `docs/database-engineering.md` says closing the last
connection folds the WAL back in, but nothing closes the pools on a real desk: `State.shutdown()`, which
closes them, is only called by tests, and *Quit desk* ends in `exitProcess(0)`. Every quit leaves
`lighting7.db-wal` and `lighting7.db-shm` beside the database holding the latest writes (107 KB, a
minute of cue edits, in the test). SQLite replays them at the next start, so nothing is lost; a copy of
`lighting7.db` on its own is missing them. In the soak the WAL also grew steadily, about 37 KB a minute,
and reached 3.5 MB in 75 minutes without shrinking.

To reproduce: start the desk, edit a cue, quit (SIGTERM or *Quit desk*), and list the data directory.
The log has no Hikari `Shutdown initiated` line.

**Then**: close the reader and writer pools on `ApplicationStopping` and before `exitDesk()`, or run
`PRAGMA wal_checkpoint(TRUNCATE)` there, and check a quit leaves no `-wal`. Correct the doc whichever
way it goes, and say there that the three files travel together. Confirm in a long run that SQLite's
automatic checkpoint caps the WAL near 4 MB while the reader pool is busy.

### `AP-EDIT-HOLDS-WRITER`

**A cue edit still delays the next GO.** A `PATCH …/cues/{id}` answers in about 37 ms, but a GO sent
100–150 ms later waited up to 247 ms with the WAL change (630 ms before it). Over 20 minutes of show
load, GOs within 600 ms of an edit answered at p95 141 ms against 24.5 ms for the rest; GC pauses at
those moments were under 7 ms. Something the edit sets off after it answers holds the writer: the
history journal, recomposition or a list announcement's listeners.

To reproduce: with Act 1 running, send `PATCH /api/rest/projects/24/cues/35 {"notes":"x"}`, then
100–150 ms later `POST …/cue-stacks/5/advance {"direction":"FORWARD"}`, and time the GO's response.

**Then**: trace a PATCH with its knock-on work (a `cue.edit` span and `db.connection.acquire` after the
response) to find what holds the writer, and move it off the writer or into the edit's own transaction.
[`ui-latency-plan.md`](ui-latency-plan.md) session 4 cuts the journal's share and re-measures this.

### `AP-COLD-START-GO`

**The first few minutes after a desk starts are slow.** The first GO after each of four starts took
121–207 ms to reach Art-Net, against about 30 ms once warm. In the first 30 s window the desk's own
`midi.latency` for a surface button reached 183–305 ms and `midi.queue_wait` 107–217 ms, and windows
stayed above 60 ms for about five minutes. From then on, over five shows, no window passed 68 ms and
`midi.queue_wait` stayed under 11 ms. Both builds showed it, so it is not the WAL change's doing; a desk
restarted between shows, or reinstalled during the run, meets it on the first cues of the next show.

To reproduce: start the desk, start a show, GO through its first cues from the surface, and read
`midi.latency` (`ingressButton`) and `midi.queue_wait` for the first windows against later ones, or time
the first GOs to Art-Net.

**Then**: find what the first GOs pay for. Likely suspects are JIT and class loading on the GO, cook and
surface dispatch paths, first use of Exposed statements and the record cache, and show startup work still
running in the background. Trace the first GOs after a start with `cue.go` spans, then warm what the
operator's first press needs before the show is marked ready: a cue cook of each stack's first entries,
one dry dispatch through the surface router, the GO's queries, or a class-data-sharing archive for the
class loading. Until then, run a few cues before the house opens.

### `AP-GO-HOLDS-SURFACE`

**A surface GO keeps the input thread after the light has changed.** In the four-hour soak of the WAL
change (20 shows, 1,978 surface GOs, warm desk), every GO reached Art-Net within 95 ms, but the desk's
own `midi.latency` for buttons, which times the whole dispatch on the surface's input thread, reached
103–149 ms in 6 of 398 30 s windows; every GO in those windows had reached Art-Net within 65 ms. Whatever
runs after the cue is applied holds the thread, and a press made meanwhile waits behind it: the worst
`midi.queue_wait` after warm-up was 58 ms. It costs nothing unless two presses come close together, such
as a quick GO, GO or a GO then a fader.

To reproduce: GO through a stack from the surface, and compare each window's `midi.latency`
(`ingressButton`) with the GO's time to its first Art-Net change.

**Then**: put a span on the post-apply part of a surface GO (history entry, run marks, the run-state and
show publishes, feedback) to find what takes the time, then return from the input thread once the cue
is applied and run the rest elsewhere, keeping its order. `AP-SURFACE-INPUT-THREAD` would stop a slow
press holding faders, but not presses holding each other.

### `AP-SOAK-HARNESS`

**A soak harness in the repo, for the next change made during a run.** The WAL change was cleared for a
mid-run install by a throwaway harness in a cloud session; none of it survives the session, so the next
such change starts from nothing. **Then**: add `scripts/soak/`, written fresh and documented in
`docs/testing-engineering.md`, with:

- **Probe channels.** A script that patches a few spare generic dimmers into a copy of a show (one per
  stack) and makes every cue set its stack's probe, alternating full and zero. A GO is timed to its
  probe's first move, which no fade or effect already running can hide, so no cue has to be left out.
- **Art-Net capture.** An `AF_PACKET` socket on loopback with `SO_TIMESTAMPNS`, keeping outgoing ArtDMX
  only, so a frame is timed as it leaves the desk. Universes are pointed at `127.0.0.2`.
- **A GO driver.** GOs over REST (`/cue-stacks/{id}/advance`, `/activate` when stopped) and OSC with
  replies on, a warm-up show before measuring, no press during an automatic follow, simulated screens
  re-reading the allowlisted GETs, cue edits during or between shows, and auto-sync on. Project and stacks
  are arguments, not constants.
- **Analysis.** p50 to max per run, per ten-minute window and per show; screen GETs; the desk log's
  `SQLITE_BUSY`, `SQLITE_READONLY` and errors; sync activity; heap, threads, file handles and WAL size
  over time. Two runs, `main` and a branch, on copies of one data folder, compared side by side.
- **Optional diagnostics.** Java Flight Recorder on the desk, a CPU and run-queue sampler, and a copy of
  Sentry's offline cache every 0.2 s, for explaining a slow GO.
- **The surface path.** Two lines in `KtmidiAccessSource` that open libremidi's JACK API when an
  environment variable is set, with a test, and a JACK client named as the X-Touch Compact sending its
  notes and CCs. Its limits go in the doc: the dummy driver loses about 2% of messages, libremidi leaves
  a JACK client and its port objects behind on every port poll (start `jackd` with `--port-max 4096`),
  and the Windows `javax.sound.midi` layer is not exercised.

Leave out anything tied to one show: pyro timings, house moments on particular pages, the report page.
