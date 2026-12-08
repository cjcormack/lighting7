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
