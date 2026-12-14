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
