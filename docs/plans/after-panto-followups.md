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
| [`AP-WAL-ON-QUIT`](#ap-wal-on-quit) | Database | the soak test of the WAL change |
| [`AP-EDIT-HOLDS-WRITER`](#ap-edit-holds-writer) | Cues, database | the soak test of the WAL change |
| [`AP-COLD-START-GO`](#ap-cold-start-go) | Cues, surfaces | the soak test of the WAL change |
| [`AP-GO-HOLDS-SURFACE`](#ap-go-holds-surface) | Cues, surfaces | the soak test of the WAL change |
| [`AP-SOAK-HARNESS`](#ap-soak-harness) | Testing | the soak test of the WAL change |
| [`AP-BACK-MOVE-IN-DARK`](#ap-back-move-in-dark) | Cues | running the pantomime |
| [`AP-STEPPED-CHANNELS`](#ap-stepped-channels) | Cues, fixtures | running the pantomime |
| [`AP-LIT-MOVES`](#ap-lit-moves) | Cues, programmer | programming the pantomime |
| [`AP-SHOW-SCHEDULE`](#ap-show-schedule) | Show time | running the pantomime |
| [`AP-RUN-SLOT`](#ap-run-slot) | Show time, FE | running the pantomime |

The MIDI latency investigation of 14 December (the write-up is the artifact
`https://claude.ai/artifact/5w4MdUKwnTL3qjBHphc7D9`) traced a surface button from its MIDI byte to
the Art-Net frame and matched every slow press in the 13 December show with a database wait in the
same 30 s window. Its two cheapest fixes went in during the run: a GO, back, go-to or stop no longer
announces `cueStackListChanged`, and binding health is re-judged on a throttled worker; and
`midi.queue_wait` and `midi.dropped` now measure the input queue. The four items the index credits to it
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

The five items below are Chris's notes from programming and running the show, added on 23 December. What
each says about the code was read, not reproduced.

### `AP-BACK-MOVE-IN-DARK`

**GO BACK swings a head to neutral and back again.** Pressing back, the FOH Revolutions (`Source4RevolutionFixture`
heads) move noticeably to a neutral position, then return to the position they were already in, which an
early *Move in dark* had set.

A likely cause: Q12 lights a head that Move in dark placed during Q11. Once Q12's fade ends, the move's
rows are let go and only Q12 holds the position (`MoveInDarkService.endHandOvers`). Going back to Q11,
which keeps the head dark and sets no position, nothing holds it when the fade ends, so it goes to the
baseline, pan and tilt 128 (`FxTarget.baselineFallback`). The head has only just gone dark, so the service
waits its delay (1 s by default) and then moves it to Q12's position, where it began. A GO forward out of a
lit cue into one that sets no position would swing by way of neutral too.

**Then**: reproduce it first in `MoveInDarkServiceTest`, sampling pan and tilt from Q12 back to Q11. If the
cause holds, keep a head where it is when a GO takes it dark and the plan has a move for it, until that
move starts; one whose next position is where it stands then never moves. Decide whether a dark head
with no move ahead should also stay put rather than go to neutral. Check a GO forward, a GO BACK during a
fade, and *Late*.

### `AP-STEPPED-CHANNELS`

**Channels that must not fade.** Some channels a head needs in order to work at all are faded with
everything else. The Orbits strobe on the way up and down, as their strobe channel runs between 0 and 97%.
Iris and other beam channels do the same kind of thing.

97% is DMX 248, the Orbit 70's *LEDs open* band, and 0 is its *LEDs off* band. Everything between is strobe,
pulse and random flash (`fixture/dmx/Gear4MusicOrbit70Fixture.kt`). The desk already knows this, as the
channel declares its `StrobeBand`s, but the channel is a slider, and `CueAssignmentResolver` blends every
slider in a straight line. Only a `DmxFixtureSetting` changes in one step, half way. The Robe ColorSpot 575's
iris likewise has pulse bands beside its proportional range (`activeMin` / `activeMax`).

[`cue-transitions-plan.md`](cue-transitions-plan.md) does not cover this. Its *settings change at* (D6) is for
stepped settings on Colour and Beam lanes, while a strobe channel is a slider in the Intensity family, so it
would fade along the *Intensity up* and *Intensity down* lanes. Settle this before that plan's session 3, or
as part of it.

**Then**: blend within a proportional range and step between bands, using the bands the fixture declares.
Decide when the step falls: a shutter should open before the level comes up and close after it has gone,
which half way does not give. Decide also what a cue that sets no strobe means on a head whose 0 is closed.
List every fixture type's banded sliders, and check every path that fades: a cue's crossfade, a release, a
programmer fade, a playback fader's level, Move in dark's ramp and a fade under an FX.

### `AP-LIT-MOVES`

**Ugly moves while lit, between cues.** Movers often moved visibly on a GO: the Shehds would run a beam or
movement FX through a song, then swing back to their natural wash position in the next cue. *Move in dark*
cannot help a head lit on both sides, and a venue like TCH has too few fixtures to rest one while it moves.
This needs design work first; what is wanted is tools to understand, see and mitigate these moves.

What exists: the stack's static plan already names heads that will move lit into a cue, and why
(`MoveInDarkPlanner.staticPlan`, `LIT_BEFORE` and the other reasons), but it compares the two cues' position
rows only. A head swinging on a movement FX over the same stored position is not listed, which is the
Shehds' case. The transitions plan adds a Position lane, a *Transition* tab and scrubbing on the Stage view.

**Then**: explore these, starting from the pantomime's own worst GOs:

- **Find them.** List a stack's lit moves, movement FX included, with how far and how fast each head swings.
- **See them.** Draw a head's path through the GO on the Stage view and in the *Transition* tab.
- **Mitigate them.** Dip a head out, move it and bring it back within the fade; delay or slow the move behind
  another change; ease a movement FX to rest before the GO, or leave it at the nearest point; have other
  heads cover the wash; or suggest which heads to use for an FX, given what the next cue needs of them.

### `AP-SHOW-SCHEDULE`

**Schedule and run a specific show, and reset one under way.** A test run of the stack looks like a real
performance and has to be tidied up afterwards. There is also no way to start the show, step through a few
cues to test the desk, and return to the pre-show state as though it had not happened.

What exists: *Not recorded* and *New run* in the show time panel (`docs/show-time-engineering.md`), and an
admin can delete a run. Each has to be remembered at the time. A new run takes the last run's type, so a test
after a performance is recorded as a performance, and a Start on the same show day resumes a stopped run, so
the real show can carry on from the test.

**Then**: design two things:

- **Scheduled shows**: a list of dates, curtain times and types. A Start is for the scheduled show the
  operator picks or confirms, and anything else is a test, not recorded.
- **Reset show**: stop the show, discard the run under way after a confirm, and leave the next Start to begin
  afresh. Decide whether the pre-show state is a stopped show or the first cue standing, and what a reset
  does about whatever else the test changed (armed standbys, tempos, playback levels, fired events).

Decide whether the schedule syncs, as runs do.

### `AP-RUN-SLOT`

**Early evening shows are listed as matinees.** *Matinee* or *Evening* is worked out in the browser from when
the run was started, against a fixed 17:00 (`runSlot`, `frontend/src/lib/showRuns.ts`). The show is started
before curtain up, so a 17:00 curtain started at 16:30 reads as a matinee, and nothing can change it.

**Then**: let the operator set a run's slot, as they do its type. Without one, judge by the booked curtain
where there is one, and make the hour an evening begins a show setting or drop the guess. A stored slot is a
portable field on the run, so it needs its sync work (`docs/sync-engineering.md`). If `AP-SHOW-SCHEDULE`
comes first, the slot can come from the scheduled show.
