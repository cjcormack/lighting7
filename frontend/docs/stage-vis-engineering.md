# Stage visualisation: sources, appearance and the renderer

How the stage surfaces decide **what a fixture looks like**. Two independent seams:

- a **channel source** — which tier of the lighting cascade the numbers come from;
- a **fixture appearance** — how a fixture's colour source turns those numbers into a colour and a
  level.

And, since the stage-view plan's session 0, how the 3D view keeps within a browser's memory and
survives losing its graphics context — §"The 3D renderer"; since session 1, its cameras, the
window's viewpoint and the Positions panel — §"Cameras and viewpoints"; since session 4, how a
window draws a viewpoint offscreen for Claude — §"Rendering for `render_view`"; since session 5,
editing on the Plan, Front and Side sections, which retired the SVG plot — §"Editing on the
sections"; since session 6, the fixture bodies, their cells and beams that leave the aperture —
§"Fixture bodies"; and since the move-in-dark plan, what a dark head is moving to — §"Moves in dark"
at the end.

## The vis source

*Scenery follows the source too — §"Scenery that moves with the show (session 8)".*

The desk transmits one merged DMX frame, and until this landed every stage surface drew exactly
that. In **Blind** that is the wrong picture: the programmer is gated out of the merge, so the stage
keeps showing the pre-blind look while the operator builds a cue they cannot see. The programmer
sheet already solved this at cell granularity (`fixtures-list/ownership.ts::applyStagedValue`); the
stage did not.

`hooks/useVisSource.ts` holds the operator's choice of five:

| Source | What it draws |
|---|---|
| `output` | Final merged DMX — what the desk is transmitting. |
| `outputProgrammer` | Output with the programmer laid over it. Identical to `output` unless Blind is on. |
| `programmer` | Only what the programmer holds; every other channel reads 0, but a strobe reads its rest. |
| `nextGo` | The look the next GO would produce, over live output. |
| `edit` | The cue open in a cue editor, as it is stored, over live output (§"The fifth source: Cue in edit"). |

`programmer` is literal on purpose: an empty programmer shows an empty stage, and a fixture given
intensity but no position sits at pan/tilt 0 rather than borrowing a position from the wire. The exception is a strobe channel the
programmer leaves alone, which reads its descriptor's `rest`: a shutter closed at 0 rests open, so a dimmer
in Blind draws the head lit as leaving Blind would light it.

**What the two programmer sources do not draw is the programmer's FX.** Blind holds them as it
holds its values (show-cue-editing plan D7): a busk, Include's children and a programmer layer's
FX keep running, phase kept, and paint nothing until Blind goes off. These sources lay the
programmer's *entries* over the wire, and an FX exists only as output, so in Blind they draw a
held FX's key as the rig has it — the Pulse a Blind edit included is not drawn moving.
`FU-BLIND-FX-DRAWN` (lighting7 `docs/plans/followups.md`) is the desk-side fix if it is wanted.

It is a **module store read through `useSyncExternalStore`**, not `usePersistentState`. Two surfaces
read it — the Stage route's View menu and the globally-mounted Positions panel — and
`usePersistentState` reads its key once in a `useState` initialiser and never listens for changes,
so two components sharing a key drift apart the moment one writes.

**It is the window's, since stage-view plan session 3** — `sessionStorage` (`stage.source`), where it
was one `localStorage` value per profile (`stageVisSource`). A hall screen on Next GO and a desk
screen on Output are two facts, so the source rides `windows.viewOptions` as `source` beside
`viewpoint` under the Stage view (`stageViewOptions` in `lib/stageViewpoint.ts`), and the Screens
sheet's Stage row draws a **Source** segment from `lib/windowViews.ts`'s `STAGE_SOURCE_OPTION` —
*Output · Next GO*, the two `Screens.dc.html` §1 draws; a window on either programmer source shows
neither lit, and the View menu still offers the other three. *Cue in edit* is in both only while the
window already shows one (the descriptor's `whileShown`), since neither can name a cue. The sheet stays generic: the segment is the
descriptor's `enum` kind. A Screens row's *Copy link* carries `source=`, which the Stage route applies
on arrival and strips with `viewpoint=` (`consumeLaunchStageOptions`); `applyStageViewOptions` and
that consumer ignore a value outside the five, and `edit` without its cue. A window with nothing of its own starts from the
legacy profile value, so a desk keeps the source it had across the change.

The stored value is narrowed through `isVisSource` on read. A value written by a later build must
not reach code that has no case for it.

### The fourth source: Next GO

Previewing the look the next GO would produce is the one source that isn't a merge of what the desk
already holds — it needs a *hypothetical* cue set composed. The backend does that:
`POST /project/{id}/cue-stacks/{stackId}/preview` returns the channel values a cue would produce,
run through the real `CueAssignmentResolver`, and "next" is a server-owned concept broadcast on
`cueRunStateChanged`. See lighting7 `docs/cue-stacks-engineering.md` §"Preview compose" and
§"Standby".

`hooks/useNextGoPreview.ts` is the client half. Four decisions in it:

**It is pushed, not derived.** `createPushChannelSource` (`api/channelSource.ts`) is a channel
source whose map is *handed to it*, so it is deliberately **not** a `DerivedChannelSource` — there
is no upstream to subscribe to and `refresh`/`dispose` would mean nothing. It carries `holds`
because that is all `createOverlayChannelSource` structurally needs, and it reuses the same
`createFanOut` as the programmer source, so a channel dropping *out* of a look notifies exactly
like one changing value.

**It overlays the wire, and that is not cosmetic.** The endpoint reports only the channels the cue
asserts; everything else is *absent*, not 0. Reading absent as 0 would black out every fixture the
next cue doesn't touch. So `nextGo` resolves to
`createOverlayChannelSource(outputChannelSource, preview)`, exactly as `outputProgrammer` does, and
"nothing to preview" is expressed by emptying the source rather than by a special case.

**"Which cue" is read out of the RTK cache, not off the socket.** The target is the *current*
project (the route sits behind `withCurrentProject` and 409s otherwise), the project playhead's
stack (`projectProgramState.activeStackId` — the stack the Runner's GO fires), and that stack's
`nextCueId` from `projectCueStackList`. The global `cueRunStateChanged` subscriber in
`store/cueStacks.ts` already patches `nextCueId` into that cache, so reading it here *is* following
the run state: no second socket listener, and no re-request on a standby-only or connect-snapshot
frame that left the next cue where it was. The request names the cue id explicitly rather than
sending `null`, so the response can't answer a different cue than the effect keyed on; a superseded
response is dropped by an `ignore` flag in the effect cleanup.

**The request is a query, not a mutation, despite being a POST.** Two things follow from that, and
both are load-bearing. Several stage surfaces can be mounted at once — the Stage route's canvas and
the Positions panel Layout hangs under the header — and RTK Query collapses their identical
args into one request and one cache entry, so two open surfaces cost one request and a GO produces
one POST rather than one per surface.

The overview panel used to render whether or not it was expanded, and this paragraph used to say a
collapsed panel therefore cost nothing. It no longer renders collapsed: `CollapsiblePanel` unmounts
its body once the collapse animation finishes, taking the panel's `StageChannelSourceProvider` and
this query's subscription with it. Nothing above changes — a collapsed panel now costs nothing
because it isn't there — but reopening is a remount, so it re-subscribes, and past RTK Query's
one-minute retention of an unsubscribed entry it refetches rather than reading cache. And every subscriber sees the
same `isError`, which is what lets the status line report the *request* rather than the target.
`refetchOnMountOrArgChange` is set, so re-selecting the source recomposes instead of replaying a
cached look. `cueId` is a required arg rather than "null means the effective next", because under a
query the arg *is* the cache key: a key meaning "whatever the server currently thinks" would serve
one cue's look under another cue's identity. Being a query also puts it outside
`errorToastMiddleware` and `saveStatusSlice` entirely, both of which only see mutations.

Four limits shape what the source can promise. The first two the View menu states outright,
because an operator would otherwise read them as bugs; the last two it does not:

* **Tier 4 only.** A cue whose look is carried by a cue-band FX or a timed preset previews as
  little or nothing. The menu hint says "cue values only".
* **No show running, no preview.** With no active stack — or at the end of a non-looping stack,
  where the backend answers **400** — the source empties and the stage shows plain output. That is
  indistinguishable from a working preview unless it is stated, so `useNextGoStatus` puts "No cue on
  deck — showing output." under the menu entry, and "Preview unavailable — showing output." when
  the request itself fails. The status is read off the shared query's `isError`/`isSuccess` rather
  than off the target, so it can never name a cue the stage isn't actually drawing — there is no
  toast to fall back on, since a 400 here is an ordinary state and queries don't reach
  `errorToastMiddleware` anyway.
* **Another stack's GO doesn't refresh it.** The preview composes against every *other* stack's
  live rows, so a GO elsewhere changes the answer — but the refresh is keyed on the previewed
  stack's own `nextCueId`, which such a GO leaves alone. Within the previewed stack it is exact.
  Deliberate: the alternative is re-requesting on every run-state frame from every stack.
* **Editing the cue on deck doesn't refresh it either.** Same cause: the request effect is keyed on
  `projectId`/`stackId`/`cueId` alone, so changing the *contents* of the previewed cue — a level, a
  layer, a colour — leaves the previously composed look on the stage until the desk moves the
  next cue on. `projectCueStackList` carries no revision that moves when a cue assignment changes,
  so fixing this needs one; a partial key off `presetCount` would refresh for some
  edits and silently not for others, which is worse than the known limit. The operator's handle in
  the meantime is to reselect the source, which `refetchOnMountOrArgChange` makes recompose.
  Scenery is no exception: an edit to the cue on deck's moves, or a programmer move of a piece,
  leaves its composed scenery as it was until the next GO or a reselect, with or without the Prompt
  Book open.

### The fifth source: Cue in edit

The cue editor's header has **Show on stage** (show-cue-editing plan D13, §3.7;
`components/cues/editor/ShowOnStageButton.tsx`): it points **this window's** Stage view and
Positions plan at the cue in that editor, through the `edit` source. The source draws the stored
cue, which is the edit at most one flush behind, since the editor saves as it goes. It is lit while
the window shows that cue. Another editor's press moves the window to its cue, and a press while lit
puts the window back on Output. It works while the show is locked, because it writes nothing. It is
withheld, with the reason, for a cue the editor reads as another project's: the Stage view draws only
the show on the rig, and the preview routes are `withCurrentProject`.

**The source carries its cue.** The window's **edit target** is an entry id, or a cue id for a cue
opened from no entry (a loose one, or one in several places opened in the Cues table's sheet). It is
a second `sessionStorage` store beside the source (`stage.editTarget`, `useEditTarget`), and
`showCueOnStage` writes the target before the source, so no reader sees `edit` with the previous
cue. Everywhere the source goes, the target goes with it, inside `viewOptions` and never beside it:
`stageViewOptions` adds `editEntry` or `editCue` under `edit`, and announces `edit` with no target as
the `output` it draws. `applyStageViewOptions` and `consumeLaunchStageOptions` apply `edit` only with
a positive id beside it, an entry ahead of a cue. *Copy link* carries both (`windowSetupUrl`).

**The channels are the desk's preview, as Next GO's are** (`hooks/useEditCuePreview.ts`), pushed
into a `PushChannelSource` and overlaid on the wire:

- **An entry** goes through `GET cue-stacks/{sid}/preview?entryId=`, composed in its stack's
  context as a GO onto it would land it. Pointed at Q7 while Q1 is live in the same stack, the stage
  draws Q7, because a GO onto Q7 lets Q1 go. The window carries only the entry id, so the stack is
  found in the current project's stack list.
- **A cue with no entry** goes through `GET cues/{id}/preview`, composed as stored, as a loose press
  lands it on its first hold: above every stack and every earlier press, with nothing released. A
  press of a cue already held keeps its published rows (*Edited since GO*), but the source draws the
  stored edit, which is the point of it.

The scenery is the preview's too, moving from where the stage is when the answer lands. The three
limits are Next GO's: Tier 4 only (FX are not drawn), assertions only, no programmer. A target
the show on the rig does not hold empties the source and the stage shows output. The View menu's
status line says which case it is (`useEditCueStatus`).

**With the entry's Transition tab open in this window, it draws the moment under the playhead**: the tab reads the
desk's frames of the whole GO once (`GET …/transition/frames`) and puts them, with where its playhead is, in
`lib/transition/stagePlayhead.ts`, a store outside React. The source pushes a frame's channels only when the frame changes, and
holds each piece of scenery where its own move has it. When the tab goes, the settled cue is drawn again.

**It refetches after an edit, which Next GO does not.** `cueListChanged` names no cue, so every one
asks again. A `cuesRecomposed` whose `cueIds` hold the cue asks again too, because a Look or palette
under it has changed. Both are debounced at 300 ms (`EDIT_REFETCH_DEBOUNCE_MS`), so the frames of one
editor flush ask once. `render_view` never draws this source: `stageRenderApi` refuses a request
naming it, since it would read this window's target.

### Injection is at channel level

`api/channelSource.ts` defines `ChannelSource` — `get`, `getByKey`, `subscribeToChannel` — and
`hooks/useChannelSource.tsx` supplies one by context, defaulting to the wire. Every reader takes a
source; nothing but the source knows about layers.

Channel level rather than attribute level, because `FixtureModel`'s per-frame beam director reads 17
channels by key (pan, tilt, their fine axes, zoom, focus, iris, frost, two gobo wheels, gobo
rotation with its fine byte and its wheel's function channel, prism, prism rotation, and two
macros), and a head with framing shutters eight more (each blade's insertion and rotation). Substituting at attribute level would mean touching each of those
reads and knowing which descriptor backs each; substituting at channel level means they all work
unchanged.

`ChannelSource` deliberately has **no `getAll()`**. A composing source would have to allocate a
merged map per fixture per frame to answer it. `getByKey` keeps every source O(1) and
allocation-free, which is what that frame loop requires.

**The provider wraps only the canvases** — the `Stage3D` element in `routes/Stage.tsx`
and the Positions panel's rows and Plan tab (`components/positions/`). Not `<main>`: the docked
`StageFixtureControlPanel` (and the phone's `PhoneSheet`, portalled outside it) renders the fixture sheet (`components/fixtureSheet/FixtureSheet`), a
live editing surface that must keep reading and writing the real wire whatever the stage is
previewing. The same reasoning keeps
`useVirtualDimmer` on the default source — all of its consumers are editing controls.

R3F's `<Canvas>` is a separate reconciler root, but context still crosses it: `@react-three/fiber`
v9 wraps the Canvas root in an `its-fine` context bridge (`useBridge()`). Nothing else in this app
depends on that, so it is worth a smoke test after any R3F upgrade.

### Resolving the programmer to channels

`lib/programmerChannels.ts` turns `programmer.state` into a channel map. Two things to know:

**`ProgrammerState.channels` is the sideband, not the programmer's output.** It carries only what
the attribute model can't lift: raw `updateChannel` writes on unbacked channels, raw pan/tilt axis
writes, and unpark hand-downs. A dimmer or colour written through `programmer.set` lands in a
*attribute* entry and never appears there. Reading the picture off `channels` alone yields an almost
empty stage.

So the real work is `resolveEntryChannels`, which mirrors lighting7's `AttributeChannelWriter`:
level → one channel; colour → r/g/b plus white/amber/uv **only where the descriptor has that
channel** (the client-side stand-in for the backend's `WithWhite` / `WithAmber` / `WithUv` trait
gate); position → coarse pan/tilt only, because the backend writes no fine channels for a position
assignment either. A shape mismatch resolves to nothing rather than a guess.

The descriptor index covers **element keys as well as fixture keys**: a multi-head fixture's entries
are keyed by element key, so an index built from `Fixture.attributes` alone would drop every
per-head write.

**Sideband-last is a documented approximation.** The backend arbitrates an attribute entry against a
sideband slot on the same channel by write sequence (`ProgrammerStore.Slot.seq`), which never
reaches the client. A deliberate attribute write already absorbs the sideband beneath it, so a slot
surviving under one is not a state the backend normally holds; where the two could differ, favouring
the sideband keeps raw writes visible, which is what the sideband is for.

**`holds(key)` is not `getByKey(key) !== 0`.** The programmer legitimately holds a dimmer *at* 0, and
treating that as "no opinion" would let the wire value show through in exactly the case Blind most
needs to preview. The overlay source keys off `holds`.

That has a consequence for change notification: `notifyChanged` compares **presence as well as
value**, not value alone. A channel going from absent to held-at-0 is no change to the
programmer-only source (0 either way) but a real one to the overlay (wire value → 0). Comparing
values with absent-treated-as-0 would see nothing and wake nobody, so a cue holding a dimmer at full
would keep painting full after the operator zeroed it in a blind programmer.

Latency: `programmer.state` arrives on the backend's 100 ms provenance debounce, but
`programmerWsApi`'s `applyLocalEntry` echoes our *own* writes into `entries` immediately, so an
operator's fader drag previews at input rate.

## Fixture appearance

`components/fixtures/fixtureAppearance.tsx` answers "what colour is this fixture, and how lit", for
any of five colour sources: an RGB colour attribute, a colour wheel, a gel, a bare dimmer, or a
multi-element pixel bar (plus a placeholder for a patch with no fixture).

`FixtureAppearance` carries the hue at **full** brightness and the **linear** 0..1 level. Both raw,
because each medium curves them differently:

- the DOM marker folds `perceptualBrightness` into a box-shadow and an opacity;
- the 3D scene splits them — `level^0.6` on the lens (`lensColour`), **linear** on the cone and
  pool, because those strengths double as the `LIGHT_OFF_OPACITY` beam cull. A unit with its UV up
  throws a beam its lens does not match (§"UV light").

This is why `useColourAppearance` is not the shared piece: it returns only a pre-baked CSS string and
drops the level. It stays as it is for the swatch callers that only want the string.

### Why a render prop

Each colour source needs a *different* set of value hooks — `useColourValue` wants a
`ColourAttributeDescriptor`, `useGroupColourValues` subscribes to a variable-length channel list, a
gel fixture needs neither — so they cannot collapse behind one hook without breaking hook order.
`FixtureAppearanceSource` dispatches to a leaf component per source, each with a fixed hook set, and
hands the result to `children`. That constraint is why the SVG plot (retired in session 5) went
without live colour for so long, and the render prop is the way around it.

Consumers — **four mounting readers**: the Positions panel's `UnitChip` (DOM — one leaf per chip,
the swatch and the level off one subscription; it replaced `StageMarker` with the overview it
drew);
since the busk view's rig band, `RigTile`'s live bar and pips (`components/busking/RigTile.tsx`),
one leaf per fixture tile, which reads an element's colour off `segments` by its position in
the patch's element list; since the side sheet, `SideSheetFold`'s selection colour dot
(`components/busking/SideSheetFold.tsx`), one leaf for the first selected head; and the Colour
tab's **hidden leaf per selected head** (`components/busking/ColourSheet.tsx`), which renders
nothing and only reports into `lib/liveAppearance.ts` so *Pick* can answer in Pads focus with the
rig tiles folded away. `FixtureModel` keeps its own **imperative** mirror of the same dispatch on purpose — R3F is a separate reconciler root and
store-driven re-renders drop beat-rate changes, so the 3D path writes straight to the scene from the
channel callback. Three copies of the shape, two of the code; changing the dispatch means changing
`fixtureAppearance.tsx` and `FixtureModel`'s `ColourSync` together.

### A lantern's lamp: colour temperature, amber drift and output

A unit hung with a lantern (a generic dimmer) is drawn by its **lamp** (`lib/lamp.ts`): the lantern's
`watts`, `kelvin` and `lamp` kind from the library, the patch's own `lampWatts` / `lampKelvin` over
them (lighting7 `docs/fixtures-engineering.md` §"Lamps"). `unitLamp` picks the lantern exactly as
`bodyInputFor` does, and a placement drawn through `patchAtPlacement` keeps the patch's lamp and its
own lantern. Both colour dispatches take it as an arm after the setting arm and before the gel arm —
`LampAppearance` in `fixtureAppearance.tsx`, `LampBeamSync` in `FixtureModel` — and
`colourDispatchParity.test.tsx` holds the two equal. A fixture that is not hung with a lantern is
untouched: its gel or `fixedFixtureColour` — `UV_FIXTURE_COLOUR` (`#8b00ff`, UV alone through
`foldChannels`) for a UV-only unit, whose capabilities hold `uv` and not `colour`, else
`DEFAULT_FIXTURE_COLOUR`. A UV-only unit's dimmer-only cells take the same fallback.

- **Colour.** The black body at the colour temperature (`kelvinToLinearRgb`, a cubic fit to the
  Planckian locus), divided by the view's adapted white, `ADAPTED_WHITE_K` = 5000 K (an estimate:
  against the display's D65 a 3200 K lamp is a deep peach; at 5000 K it is a warm cream, warmer than
  the `#fff8d5` every colourless unit drew before).
- **Amber drift.** A tungsten lamp's colour temperature falls with its level, T × level^0.12 (a
  filament's T ∝ V^0.42 and its light ∝ V^3.4), so a profile at a tenth is about 2400 K. An LED's
  holds. The colour is read at the dimmer's level on every apply, so it moves with the fade.
- **Edge.** A house downlight has none: its family softness is 1, and past `MASK_EDGE_KNEE` (0.95)
  `beamMask`'s roll-off widens on to the whole field, so its pool is a bell falling away from the
  middle. Every family at or below the knee draws as it did.
- **Gel.** A gel **filters** the lamp — the lamp's linear colour times the gel swatch's — rather than
  replacing it, so a CTB on tungsten reads near daylight and a CTO goes deep amber.
- **Output.** `lampOutput` is the lumens out of the lantern (watts × 11 lm/W tungsten — a lamp's
  lumens less a profile's optics — or 80 lm/W LED, already a fitting's) over a 575 W tungsten
  profile's, so a Source Four is 1, a 1 kW Par 64 1.74 and the 15 W LED downlight 0.19. The
  beam director multiplies it into the beam's air and pool opacity **after the cull**, which stays on
  the level, so a dim lamp at a low level still draws; the lens is never scaled. The 2D readouts show
  colour and level only.

### Fitted media: where a beam's colour and gobo come from

Since the fixture optics plan's session 3 a beam's colour and gobo are the **unit's**, not the
type's. The type's descriptor carries the stock — each option's `colourPreview` or `gobo` — and a
loadable setting (`SettingAttributeDescriptor.media`, `GEL` · `GOBO` · `GOBO_OR_GEL`) can be loaded
differently per unit: `FixturePatch.media` and each `PatchPlacement.media`, `{slots: {<setting>:
{<option>: {gel?, gobo?}}}}`. Backend contract in lighting7 `docs/fixtures-engineering.md` §"Fitted
media".

**The overlay is the client's, per unit, and every surface that draws a unit goes through it.** `lib/fittedMedia.ts`'s
`fittedAttributes(attributes, media, gels)` lays a unit's slots over the type's options — a fitted
gel becomes its library colour (`GET /gels`, read through `useGelIndex`), a fitted gobo the pattern
and no colour, an empty slot open white and no pattern, a slot not fitted the stock — and every
finder below it (`findColourSource`, `findGoboAttributes`, …) reads the result, so the dispatch
itself did not change. `FixtureModel` and `FixtureAppearanceSource` both overlay **before** they
dispatch, and for a placement `patchAtPlacement` has already laid its own over the patch's, option by
option (`mediaOver`): *the placement's slot, else the patch's, else the stock*. It is the client's
because a descriptor is per fixture and a fixture with extra placements is several units; only the
surface drawing a placement knows which one it is drawing. It returns the descriptor list itself
when nothing is fitted, so a memo keyed on it does not churn for the common rig.

**The controls still name the stock string.** The surfaces that *draw* a unit overlay it — the 3D
view, the 2D appearance leaf (the Positions chips, the busk tiles, the side sheet's fold, the colour
editor's Pick) and the patch sheet's Media box and the Focus tab's list. The surfaces that *set* a
value do not: the programmer's setting cell and its column, the fixture sheet's setting rows, the
fixture card and the FX editor's setting list (`FxFields`, once `EffectParameterForm`) list a setting's options with the type's stock `colourPreview`,
because they write a DMX slot and a slot is the type's, whichever gel a unit has in it — and on a
fixture with extra placements one cell drives several units with different strings, so there is no
one fitted colour for its swatch to show. Teaching them the patch's own is
`FU-MEDIA-CONTROL-SWATCHES`.

**A gel in a filter slot multiplies the beam.** A unit's other gel-taking loadable settings — the
Revolution's media frame and its module wheel holding a dichroic — are **filters** (`mediaFilters`,
and since session 4 `colourFilters`, which adds a second colour wheel ahead of them — below):
each multiplies the beam's colour by its current slot's colour (`filterColour`, subtractive, gels
in series), and a slot with none — out of the beam, empty, a gobo — passes it unchanged. Both
dispatches apply them: the 3D syncs subscribe to the filters' channels and pass the hue through
`filteredHex`, and the 2D leaves through `Filtered` — one component per filter, the render prop's
fixed-hook-set rule. `colourDispatchParity.test.tsx` holds the two to one answer for a fitted
frame, an empty frame, a media frame in, a dichroic, and two units of one type drawing different
colours from the same scroller DMX. Only the colour is multiplied: a filter does not dim the beam.

**A second colour wheel is a filter too** (fixture-optics plan session 4). The Robe ColorSpot 575
has two wheels in series, the second of deep and corrective dichroics, and until session 4 the view
drew only the first. It **joins the filter path** rather than standing beside it: `colourFilters`
(`lib/fittedMedia.ts`) returns a wheel head's other COLOUR settings, in channel order, ahead of its
media filters, and both dispatches apply the list exactly as they applied `mediaFilters` — the 3D
syncs' `filteredHex`, the 2D leaves' `Filtered`. Physically it is the same thing as a media frame's
gel: glass in series whose current slot's colour multiplies the beam's, subtractively, and a slot
with none — open white, a scroll band — passes it. Joining keeps one multiply, one per-filter
subscription on each dispatch and one parity test; a separate path would have been a second copy of
all three on both sides. Only where the colour source is itself a **wheel**: beside an RGB colour
attribute a COLOUR setting is a preset or macro on the same emitters (the Hex's, the Orbit's), not
glass, and is left out. `colourDispatchParity.test.tsx` holds the 2D and 3D answers to one result for
a two-wheel head (yellow through cyan is green), a scroll band on wheel 2 (below), and an RGB head
with a preset setting. A **palette** still cannot address the second wheel
(`FU-TMPL-SECOND-COLOUR-WHEEL`).

### Animated colour bands

A colour band with **no single colour** — a scroll, a random or rainbow program, an auto change —
**animates through the wheel's own previews** (fixture-optics plan D8), where until session 5 it drew
black (as a source) or passed the beam unchanged (as a filter). The desk marks such an option
`noColour` (lighting7 `docs/fixtures-engineering.md` §"Beam vocabulary"); every other COLOUR option
carries a preview, which `ColourPreviewTest` enforces, so a COLOUR band is never silent. The rules
are in one pure module, `lib/colourBands.ts`, which both dispatches call, so they cannot disagree:

- **`settingColourAt(options, level, timeS)`** is the band's colour: its preview; for an animated
  band its wheel's palette (`wheelPalette` — the options' previews in level order, each once, a
  blackout left out) at that time, each colour held for most of `BAND_STEP_S` (1.2 s) and eased into
  the next over the rest; `undefined` where the band says nothing.
- **A source draws `undefined` open white and lit** (`sourceBandColour` / `sourceBandLevel`) — never
  black for want of data, which is how every Varytec beam drew before its wheel carried previews —
  and a black preview (a blackout band) dark. A **filter** passes the beam through `undefined`.
- **Time is passed in, never read from a clock inside the decode**, so the parity test and the
  profile harness stay reproducible. The 3D path hands in the scene clock; the 2D path a shared clock.

**Both dispatches, and the second wheel.** The 2D leaves (`SettingColourAppearance`, `FilterStep`)
read the band through `useSettingBandColour`, whose time is `useColourBandTime(animated)` — a
`ColourBandClockContext` that ticks at 15 Hz and re-renders the leaf **only while its band animates**
(a colour change, not a frame-rate animation; the test supplies a fixed clock). The 3D syncs read
`settingColourAt` at the ticker's time in `SettingColourBeamSync` and in `filteredHex`, so a scroll
band on the Robe's second wheel passes the first wheel's colour through its own wheel's colours in
turn, on both dispatches. Cells (`CellColourSync`) take the same rule per cell.
`colourDispatchParity.test.tsx` holds 2D = 3D for an animated band at several times — mid-hold and
mid-move — on a single wheel and on the second wheel, and pins the Varytec drawing a colour, lit, at
every DMX value.

**The 3D path invalidates every frame while — and only while — a band is live.**
`stage3d/colourTicker.ts` is a plain object `FixtureModel` drives from a `useFrame` (registered before
the beam director, so the director reads this frame's colour) with the scene clock's elapsed time.
`useLiveColour`'s `apply` answers whether what it drew animates — the source's band or any filter's —
and the arm registers with the ticker while it does: each frame re-applies the colour at the new
time and asks for the next. The first apply that answers false — the channel moved to a fixed colour
— unregisters it, and a frame with no listener asks for nothing, so a wheel parked on a colour costs
the canvas no frames. Registration happens inside `apply` because whether the band animates is a
channel fact known only there. The ticker is passed as a prop, not a context, because `ColourSync`
is rendered outside a canvas by its tests and the capture root bridges only `ChannelSourceContext`.

**A loadable wheel is never index-guessed.** `resolveGoboSlot` falls back to an option's position on
a wholly unannotated wheel; a loadable wheel's options always carry `loadable`, so they count as
annotated — a slot whose content names no pattern (empty, or a dichroic) draws open, and a fitted
gobo draws its pattern. The Revolution's stock wheel, which ships empty, therefore draws open in
every slot until a unit is fitted.

### A colour wheel in a split

A wheel parked between two adjacent slots puts half of each in the beam (wheel-colour-chase plan D9).
Where a slot splits is the desk's: each option that takes part carries `continuousLevel`, the level
in the wheel's continuous band at which it is full in the beam, and `lib/colourSplit.ts` reads a level
inside that band as the two declared slots either side of it and how far it is from the first to the
second — `fixture/dmx/ColourSplits.kt`'s rule, pinned to it by the desk's vector
(`src/test/resources/fixture/colourSplit.fixture.json`, read by `colourSplit.test.ts` for every level
0–255). Nothing is guessed from names, and a wheel with fewer than two declared levels reads no split.

- **`settingColourAt` mixes the two slots by share** (`settingSplitAt`, `mixHex`, the desk preview's
  mix) before it reads a band, so both dispatches — the 2D leaves and the 3D syncs, beam, lens and pool
  alike — draw a split as one colour, and `colourDispatchParity.test.tsx` holds them equal. A level on
  a declared slot draws that slot whole, its own preview (a MAC 250 at 12 is Purple, where it used to
  read as the Open band it sits in); a level outside the continuous band reads its indexed band as before.
- **The 2D leaf draws it in two halves.** `SettingColourAppearance` hands the appearance a `split`
  (`{a, b, share}`) while the wheel shows two colours, and the Positions chip draws them side by side,
  each its share of the swatch. Each half goes through the head's filter wheels as the mix does
  (`Filtered` carries it), so the Robe's second wheel at Open leaves the halves as they are.
- **The tables read it in words.** `SettingCell` — the programmer grid's and the fixture sheet's setting
  row — names a split level *Red / Yellow* (`splitLabel`) beside a half-and-half swatch, and a level on
  a declared slot by that slot, its swatch with it. A batch of wheel models that read one level
  differently is named by its band.
- **The 3D pool is the mix, not two halves.** A pool in two halves needs a second colour and a split
  axis in the light table, whose six texels are full; that is `FU-STAGE-SPLIT-POOL`.

### Strobe and closed shutters

A strobe channel's bands say what they do to the light (fixture-optics plan D12; lighting7
`docs/fixtures-engineering.md` §"Beam vocabulary"): closed, open, strobe, random or pulse, a flashing
band with its rate in Hz. Until session 6 the view read no strobe channel, so a closed band — dark
on the rig — drew lit: a MAC 250 at strobe 0 drew at full. The rules are one pure module,
`lib/strobeBands.ts`, which both colour dispatches call:

- **A strobe is a level factor**, multiplied into the dimmer's: `strobeFactor(props, read, timeS)` is
  the product over every strobe channel the fixture has (`findStrobeAttributes` — a slider declaring
  `strobeBands`, or a setting whose options carry `strobeKind`; the LED Lightbar has two). Because it
  is the level, the lens, the beam, the pool and the 2D markers all follow it, and a closed band culls
  the beam exactly as a dimmer at 0 does (`LIGHT_OFF_OPACITY`).
- **Closed is 0, open is 1**, and a value no band covers — a reset band, or a channel from a desk
  that declares nothing — is 1: it draws as it always did.
- **The three-flash rule** (WCAG 2.3.1): the Stage view is on screens other people watch, so it never
  draws more than three flashes in any second. A **strobe** flashes at its rate up to `FLASH_HZ_MAX`
  (3 Hz), one `FLASH_S` (0.1 s) flash at the top of each cycle; a **random** band flashes once a cycle
  at a hashed point up to `RANDOM_HZ_MAX` (2 Hz — its flashes can fall back to back, and at 2 Hz any
  second still overlaps at most three cycles), seeded by the channel's address so two heads keep their
  own dice; a **pulse** swells and fades (a raised cosine) up to 3 Hz. Anything faster draws a
  **shimmer**: lit at `SHIMMER_LEVEL` (0.6, an estimate) and rippling by `SHIMMER_DEPTH` (8%), under
  WCAG's 10% change in luminance that makes a flash. `strobeBands.test.ts` samples every kind at rates
  from 0.5 to 30 Hz and holds every one-second window to three flashes.
- **Time is passed in, never read inside it** — the `colourBands.ts` rule — so the parity test and the
  profile harness stay reproducible.

**Both dispatches.** The 3D syncs subscribe to the strobe channels beside the dimmer and multiply
`liveStrobeFactor` into each arm's intensity at the ticker's time; `CellColourSync` multiplies it into
every cell's master, as the dimmer's. The 2D dispatch wraps whichever leaf answered in a `StrobeGate`
— its own component, so its hook set is fixed — which scales the leaf's level and every pixel's by the
factor at `useColourBandTime`'s time, ticking at 15 Hz only while a band flashes (15 Hz samples a
0.1 s flash at least once). `colourDispatchParity.test.tsx` holds 2D = 3D for a MAC 250 closed, open,
flashing, mid-flash and between flashes, shimmering, on a pulse and a random band past its clamp, on
the undeclared reset band, for an RGB head, and for a setting-backed shutter.

**The 3D path asks for frames only while a strobe flashes**, through the same `colourTicker.ts` an
animated colour band uses: `useLiveColour`'s `apply` answers `strobeAnimates` (a channel on a flashing
band, and none closed — a closed one holds the product at 0) beside the colour bands' answer, so the
arm registers while it flashes and lets go when the shutter closes or opens. A slow strobe keeps the
canvas drawing through its dark part of the cycle; a closed or open one costs nothing.

### Travel time

A head does not snap to a new pan, and a scroller does not jump a frame: they travel (fixture-optics
plan D14; lighting7 `docs/fixtures-engineering.md` §"Travel and timing channels"). Until session 8
the view drew every value the moment it arrived. Now it keeps a **displayed value per channel** and
moves it toward the DMX value at the type's speed (`FixtureTypeInfo.travel`), or over the fixture's
own timing channel's duration (`SliderAttributeDescriptor.timing`). **Drawn, never output**: nothing on
this path writes a channel, a programmer value or a gesture, and `travel.test.ts` reads the three
files that draw it and fails on any writer.

**One pure module, time passed in** — `lib/travel.ts`, the `colourBands.ts` / `strobeBands.ts` rule:

- **A move is planned when the target changes**, from where the axis is drawn *now*. Its duration is
  the timing channel's (`v × timingSecondsPerStep`, however far it goes — the Revolution's "duration
  of a movement"), else `distance / rate` at the type's speed, else nothing: a family the type
  declares no speed for snaps, as everything did before. 0 on a timing channel, and anything from its
  `timingFastFrom` (the Revolution's Focus Timing at 255, "more responsive manual control"), is the
  type's speed.
- **A stream keeps a timed move's arrival.** A change within `STREAM_GAP_S` (0.5 s) of the last is the
  same stream — a desk fade. While the stream's timed move is in flight a new target lands when the
  first plan would have; once that has passed the stream follows at the type's speed; a change after
  a pause is a new move with the whole duration. A fresh duration per change would draw a fade under a
  timing channel crawling in asymptotically (Chris's call, 2026-10-05).
- **Progress is linear.** A head accelerates, but a DMX fade streams a new target every frame and
  each re-plans from where the last left off; any ease-in would make a fade crawl, and a linear plan
  re-planned every frame is exactly a rate limiter.
- **Plans are made in frames only.** A channel callback can see a change between frames, and on the
  `demand` frameloop the scene clock may not have ticked for minutes: outside a frame (`stepTravel`'s
  `nowS = null`) a change is only noted — `isTravelling` answers true, so the caller asks for a frame
  — and the next frame plans it at its own time, or the idle gap would count as time travelled and the
  first frame would land the move.

**What eases.** Pan and tilt in degrees (after the DMX → degrees decode, before a movement macro's
offset); every beam channel the director reads, in DMX — focus, zoom (a stepped zoom passes through its
steps), iris, frost, both gobo wheels (a wheel passes through the slots between), the rotation channel
with its fine byte **while its wheel indexes** (an angle turns; a spin speed or a change of band is
drawn as sent — easing a speed through its stop band would draw a stop the wheel never made), and
the framing shutters' depth and turn; and the colour family — a colour wheel, the scroller and every
colour filter. The dimmer, the strobe, the prism and the macros never travel, and an RGB mix is
electronic: only its filters' glass does. Each family stretches only under its own
timing channel, and the colour timing channel only COLOUR-category channels — the Revolution's media
frame is a `setting` its manual leaves off Colour Timing, so it travels at the colour speed untimed
(`colourTimed`).

**What it eases from — it lands, never travels, whenever the picture was replaced rather than moved:**

| Event | Drawn as |
|---|---|
| **First paint** — a fixture's first frame on a canvas | The DMX value. An axis that has never drawn is landed (`TravelAxis.ready`). |
| **A vis-source switch** (Output → Next GO, a window's own source) | The new source's values, landed. Every axis remembers the source it was drawn from. |
| **The source's values replaced wholesale** | Landed. `ChannelSource.epoch` counts replacements: the wire's whole-buffer snapshot on each (re)connect and a resync's reply (`channelsApi.snapshotEpoch`, counting the frames the desk marks `snapshot: true` — never the first after an open, since a delta can reach a fresh socket first — so a canvas that mounted before the first snapshot does not swing every head in from 0), each Next GO preview (`setChannels`), a programmer map rebuilt over new descriptors (`refresh`); an overlay sums its two sides. |
| **A project switch or a repatch** | Landed: a new patch is a new `FixtureModel` (keyed by patch id), and new channel keys reset the director's and the colour arms' axes. |
| **A `render_view` capture** | The DMX, always. `Stage3D` passes `travel={capture == null}`: a one-shot render has no history. |
| **A move made in the dark** | Landed by the time the beam comes up: the director steps the beam axes before its dark and beamless returns, as it already did pan and tilt. |

**Where it lives — the 3D view only.** The beam director keeps a `BeamTravel` (`stage3d/beamTravel.ts`,
a plain object a test drives without a canvas) and steps it at the top of each frame, before any
read; the colour syncs keep one axis per channel (`beginColourApply` in `FixtureModel.tsx`) and read
the setting and filter levels through it, so a scroller in flight reads **the unit's fitted string**
at the drawn position — `settingProp` is the fitted one (§"Fitted media") — and the beam passes
through each frame's gel rather than cross-fading the two ends. **The 2D leaves and the Positions
chips do not ease**: they are the desk's readouts of what it is sending — the chips double as
selection controls, the busk tiles' bars as levels, the colour editor's *Pick* answers the set colour
— and a readout that lags would lie about the desk. So `colourDispatchParity.test.tsx` still holds
2D = 3D exactly as before: it mounts `ColourSync` with no `travel` (as a capture does), and travel is
held to its own tests (`travelColour.test.tsx`: the plan's check — Colour Timing at 5 scrolls frame 1
to frame 9 over 5 s, through every frame between, in order — and the untimed media frame, a source
switch and a replacement landing). Mid-flight the 3D colour is the same decode at the drawn level,
never a second dispatch. The Positions panel's Plan tab is a `Stage3D`, and eases.

**Frames.** The director treats a move in flight like a macro: `bt.moving` sets `animating`, which
asks for the next frame, and a settled head asks for none. A colour arm's `apply` answers whether a
channel is drawn short of its target beside the band and strobe answers, so it registers with
`colourTicker.ts` while — and only while — a move is in flight; `useLiveColour` now tells `apply`
whether the ticker ran it (`inFrame`), the only case in which a colour move's clock may start.
`travelColour.test.tsx` holds that a landed scroller unregisters and that later frames invalidate
nothing; `beamTravel.test.ts` that a settled head reports nothing moving.

## Paired lanterns (extra placements)

A paired dimmer is one patch drawn more than once: one circuit, an SL and an SR lantern on the same
bar. The patch carries its other lanterns as `FixturePatch.extraPlacements` (backend contract in
`docs/fixtures-engineering.md` §"Extra placements (paired dimmers)"), and every stage
surface draws each one **lit from the patch's own channels** — a lantern is the fixture in a
second place, never a second fixture. Four rules keep that true:

- **`useProjectedPatches` returns the lanterns apart from the fixtures** — `points` (one per
  fixture, unchanged) and `extraPoints` (one per placed lantern, carrying `placement`). A surface
  that only draws the rig (the overview panel) draws both; the editors keep reading
  `points` for everything a gesture does. Folding the lanterns into `points` would have made every
  drag, snap, count and bulk operation meet a fixture twice, and a drag on a lantern would move the
  fixture's own placement to where that lantern hangs.
- **A lantern selects its fixture and is never dragged.** On a section while editing its press is
  the fixture's selection with no drag, a marquee over it selects the fixture once, and it is an
  alignment guide for the fixture it pairs with. In 3D it is a `FixtureModel` over the patch with the
  placement's seven geometry fields laid on (`patchAtPlacement` in `stage3d/lanterns.ts`), its own emitter slot after the
  fixtures', and **no `onEditFocus`**, so the translate gizmo can never bind to it. Lanterns are
  moved in the patch form's *Also hung at* section (`ExtraPlacementsFields`), which starts a new
  one mirrored across the centre line (`lib/extraPlacements.ts`).
- **Selection lights the pair.** Selection is by patch key, so selecting a fixture highlights every
  lantern it has, which is the answer to "which lanterns is this circuit?".
- **An unpositioned lantern is not drawn**, on either view: the 3D `worldPositionFor` reads a null
  coordinate as 0, and a lantern at the origin would be a claim about the rig.

What is left for later: dragging a lantern on a section (the bulk route already takes
`extraPlacements`, so it is a client change), and a lantern of a different type or gel from its
fixture (additive on the backend if a venue ever needs it).

## Variable-length fixtures

A lightstrip's length is a fact of the install, not of the model: the type says so with
`FixtureTypeInfo.acceptsLength`, and a patch then carries its own `lengthM` (backend contract in
`docs/fixtures-engineering.md` §"Variable-length fixtures"). A run laid round several
sides — a ring round the stage edge on one controller — is one patch whose **extra placements are
the other sides**, each with a `lengthM` of its own (null takes the patch's). Everything above about
paired lanterns holds for a side: lit from the patch, selects the patch, never dragged.

- **`lib/fixtureLength.ts` is the one reading of it.** `drawnLengthM` answers side → patch → type
  default for a type that takes a length, and the type's own length for every other type — so a
  stored length that reached a fixed-length patch some other way (an import is written as stored)
  is never drawn. The editors ask `acceptsLength` whether to offer the field at all.
- **3D**: `FixtureModel` sizes its body from `drawnLengthM`, and a side's length reaches it because
  `patchAtPlacement` lays the placement's `lengthM` over the patch's.
- **On a section**: `useProjectedPatches` gives such a fixture (and each side) a `span` — its two
  ends, projected — and the section edit layer takes a press anywhere along it
  (`edit/sectionHits.ts`), since a long run is pressed at its ends as often as its middle. A span
  that projects to a point (a run seen end-on in an elevation) is its point. The long axis is `longAxisLighting`, which
  mirrors `FixtureModel`'s body rotation exactly — a YXZ Euler of `(basePitchDeg, baseYawDeg,
  baseRollDeg)` in world space, so the rigging's pose places the body but does not turn it, pitch
  never moves the long axis, and roll is the only turn that lifts it off level (90 stands a run on
  end). Change one, change both.
- **The form**: *Length* sits under the fixture's placement, and the extra-placements section reads
  *Other sides of this run*, each side with its own *Length*. An out-of-range value is kept and
  flagged, never clamped mid-keystroke, and the form will not save it.

## The 3D renderer

Session 0 of `../docs/plans/completed/stage-view-plan.md` fixed the Stage view's renderer before anything is
added to it. The findings are in the design record (`stage-view-design/INDEX.md` §"What is wrong
today"); what follows is what the code does now and why, since each piece is easy to undo by
"tidying".

### No post-processing, DPR at 1.5

The scene is drawn straight to the canvas by `StageRender` (priority `STAGE_RENDER_PRIORITY`, after
the bodies' and emitters' flushes — R3F stops drawing on its own once any frame subscriber has a
positive priority). There is no composer and no bloom, as in the prototype
(`../docs/plans/completed/stage-view-design/prototype.html`): every fragment encodes itself for the canvas
(`linearToOutputTexel`), so the additive beams and the overlapping pools blend in display space and
two beams crossing visibly sum. The canvas clears **opaque** to `STAGE_BACKGROUND`: a beam adds at
full alpha, and over a transparent clear its faint edge would darken the CSS background behind it.
The canvas's own `antialias` reaches the bodies' edges again, and the composer's half-float targets —
which ran to hundreds of MB at a Retina full-window size with their default 8× MSAA, the likeliest
cause of Safari's "reloaded because it was using significant memory" — are gone with it.

The canvas's `dpr` is `[1, 1.5]`: at 2 every target behind the canvas holds four times the pixels of
1×. `StageEmitters` drops the volumetric march by a third above 1×, since 1.5 is still 2.25× the
shaded area.

### The frameloop renders on demand

`frameloop="demand"`: the canvas draws while something moves and not at all when the stage is still.
The rule for anything new in the scene is **a write that is not an R3F prop must ask for a frame**.
R3F already invalidates on an applied prop change, and drei's `OrbitControls` and
`TransformControls` on their own `change` events (the orbit's damping included). What else asks:

- **Channels.** `FixtureModel`'s beam director subscribes to the thirteen keys it reads per frame on
  the *active* source — so a programmer-only or Next GO preview moves the heads — and `useLiveColour`
  asks after every imperative colour write. Both go through `useStageInvalidate`
  (`stageInvalidate.tsx`), a context rather than `useThree`, because the colour syncs are rendered
  outside a canvas by their tests.
- **Time.** A movement or LED macro, a spinning gobo (the turned wheel's, while it shows a pattern —
  `stepGoboLayers`' `spinning`; a static wheel never asks) and a turning prism move with the clock, not with
  DMX, so while one runs the director asks for the next frame itself. An **animated colour band**
  (a scroll or random wheel band) asks through `colourTicker.ts` while it is live (§"Animated colour
  bands"), and so does a **flashing strobe** (§"Strobe and closed shutters"). That is the one case
  where the
  canvas keeps rendering with no channel moving. A **move in flight** (§"Travel time") asks the same
  way, through the director's `animating` and the colour arms' ticker registration, until it lands. Their `delta` is clamped to 0.1 s, which also covers
  the long gap after an idle spell.
- **A painted cloth's image landing** (§"Painted cloths"): bound as a uniform when it loads, after
  the part has drawn, so the part asks for the frame that shows it.
- **A cut cloth's mask landing** (§"Painted cloths"): `StageEmitters`' pack effect, keyed on
  `sceneMasks.version`, re-packs the colliders and invalidates, so the frame it asks for re-casts every
  beam and draws the shadows through the new holes; the atlas takes it as a texture write.
- **Imperative buffer writes from effects** — `hideSlot` when a fixture loses its beam or
  unmounts, a body's `hide` and `setActive` — and the region uniforms (below). A body's parts are
  written from its own frame loop (§"Fixture bodies"), so they need no request of their own. The light table is packed in the emitters'
  flush, which runs inside a frame (`EMITTER_FLUSH_PRIORITY`, before `StageRender`), so it needs no
  request of its own; a budget change does ask.
- **The label layer** hands the store the canvas's `invalidate`.

A hidden browser pane or background tab gets no `requestAnimationFrame`, so it draws nothing until it
is shown; that was true of the old `always` loop as well.

### Context loss

Nothing handled `webglcontextlost`, so WebKit taking the context back left a blank canvas under a
layer of labels. `ContextLossWatcher` (in `Stage3D.tsx`) now cancels the event's default — without
which the browser never offers the context back — and the view draws **3D paused** with the reason
and **Restore 3D**. The label layer is hidden with it. A browser that restores on its own
(`webglcontextrestored`) clears the state; **Restore** does not wait for that and remounts the canvas
(`canvasKey`), a fresh renderer and a fresh context, because a context taken to save memory may
never come back. The camera comes back where it was: the pose is in `sessionStorage` (§"Cameras and
viewpoints" below). **Test recovery**, at the foot of the View popover's Performance tab, drops the
context through `WEBGL_lose_context` so the path can be exercised on purpose.

### The emitters are sized by the rig

The shared emitter meshes (`StageEmitters`) used to give every slot `MAX_PRISM_LOBES` beam instances
and `MAX_WASH_PIXELS` wash instances, times the region count on the receivers — at 45 fixtures and 16
regions, 4,320 region cookies and 11,520 wash-region instances whether or not a prism or a pixel bar
was hung, every one through the vertex shader each frame. (Session 3 retired the receivers
altogether — §"Light lands through one surface shader" below.) Now `emitterNeedsForSpec` (`emitterNeeds.ts`)
says per slot what it can draw, from the fixture's **body** (§"Fixture bodies"): **no lobes** for a
body that does not emit, **one** for a single cell, **six** where it has a prism, or **one per cell**
for a body of several (a batten, a blinder, a bar of heads); and **lights**, a row of the light table
for each lobe of a single cell and at most four for a body of several, each averaging a run of cells
(`lightRuns`). `buildEmitterLayout` (`emitterLayout.ts`) turns that into per-slot offsets for the
two blocks. The per-pixel wash block a pixel strip had until session 6 is gone: a bar's cells are
beams now.

- **One statement of the rule.** `FixtureModel` draws from the same `bodySpecOf` the layout sizes
  by; two copies would drift, and a fixture that drew more than its slot was given would write into
  the next fixture's block.
- **The handle drops out-of-block writes.** Every writer bounds-checks `(slot, lobe)` and
  `(slot, light)` against the layout, and the directors draw at most `lobesFor(slot)` lobes and
  `lightsFor(slot)` lights. A frame where the patch and the layout disagree draws less, never into a
  neighbour.
- **The rebuild keys on `layout.signature`**, not the layout object, which is fresh every render;
  equal needs address identically, and rebuilding would throw away every slot's written state.

### Light lands through one surface shader

Until session 3 a beam drew its pool as instanced **cookies** — one per lobe per receiver: the stage
floor, the back wall, and every region (the region and wall and floor instances, beam and wash). A
receiver the cookies did not know about took no light, which is why the plan capped regions at 16,
and a venue made of rooms, flats and drapes would have needed cookies for each. They are gone, with
the pool shaders and `makePoolMaterial`. Light lands through **one receiver shader** instead
(`scene/surfaceShader.ts`), on every venue and set surface, every region, the stage floor, and —
without a room — the back wall and the catch floor:

- **The lights are a data texture, not a uniform array** (`scene/lightTable.ts`). The prototype's
  48-light ceiling was the uniform budget; a float `DataTexture` of six texels a light
  (`MAX_LIGHT_BUDGET` = 256 rows, read with `texelFetch` in a GLSL3 loop over `uLightCount`) has
  none. Every light has a slot in the `LightTable`, sized from the emitter layout; the directors
  write their slot each frame (`writeLight`, `clearLight`), and the emitters' flush packs the
  **budget**'s worth of the brightest lit slots into the texture, in slot order. Since session 6 a
  light carries its beam's **apex** (behind the aperture), its frame (the head's right axis and the
  tangent of the half-field; since fixture-optics session 4 the right axis is written as a direction
  in a basis built from the beam's axis, beside the gobo layers — §"Gobos on surfaces") and its
  aperture (the apex → aperture distance, the iris and a segment's aspect) — what the surface
  shader's `beamMask` shapes the pool with.
- **The light budget is the viewer's** — *Light budget* on the View popover's **Performance** tab,
  32 · 64 · 128 · 256, default 64, per machine in `localStorage` (`stage.lightBudget`,
  `scene/sceneView.ts`): the shader's cost is pixels × lights, and what a machine's GPU affords is the
  machine's fact, not a window's. A light the budget drops still draws its beam; it lands on nothing
  that frame. The tab's live block reads *Lights 64 on surfaces of 71 lit* from the canvas's stats
  store, and the container still carries `data-lights="<packed>/<lit>"` for a test or a measurement.
- **Axial beam reach is where a beam ends in the air** (`scene/beamReach.ts`). The director casts
  each lobe's axis against the scene's **colliders** — oriented boxes in three.js space turned about
  y, the regions' OBB maths: a wall a 2 cm slab behind its face, a deck its whole box — out to
  `MAX_THROW_M` (40 m), and the first hit's plane is where the beam lands (with a second face's for a
  beam split across an edge, below). The haze draws nothing more than `REACH_EPS` (3 cm) behind it.
  The surfaces read those planes only as a fallback: they are shadowed by the colliders themselves
  (the box occlusion bullet below). The **cone**
  is cut at the same plane, however far away it is, so a follow spot on the Commemoration Hall's
  balcony reaches the stage 20 m away; the hull runs on past the axial hit to where the cone's far
  rim meets the plane (`coneLandingDepth`, capped at `MAX_THROW_M`), so a grazing beam is in the air
  over the whole of its pool rather than ending square to its axis. Only a beam that meets nothing
  keeps the desk's stylised `BEAM_LENGTH` (8 m). How much of a long throw shows in the air is the
  window's Haze setting (§"Haze degrades before frame rate"): Stage clips it at the proscenium,
  Everywhere and the Positions plan (which draws only the drapes and the Set layer, no house) draw it
  whole. **A transmitting collider is skipped** (scrim plan D7, sessions 3 and 5; §"Painted
  cloths"): beam reach passes a net (`Collider.transmit` of kind `angle`) and a painted cloth where
  its axis crosses a hole (kind `mask`, its mask read at the middle of the crossing — `maskPasses`).
  **A landing passes a cut cloth whole** (session 5): a transmitting collider is never a landing
  plane (`beamReach.ts`'s `isLandingSurface` — a net, or a painted cloth whose mask holds an atlas
  layer, so one with no hole to cut still lands a beam), so the emitters' `reach` casts a landing by
  default and a beam's air runs on past a gauze or a cut cloth to the next solid surface; the haze
  splits at the cloth instead (§"The haze splits at a cloth", below). Where the axis itself stops —
  on a cut cloth's cloth — is a separate cast (`reach(…, axis)`, `landBeam`'s `axis`), and that is
  what *Focus here* is given (`reportAxisLanding`). `sightBlocked` passes a net and a hole, so a
  label behind a gauze still shows.
- **A collider holds what it draws, and carries a skin** (stage-light plan D1): how far behind its
  face the drawn surface can lie. A drape's box is exactly as deep as its pleats (`scene/pleat.ts`'s
  one fold, which the mesh, the box and the fold shadow all read: the element's `depthM` crest to
  trough, 2–30 cm — a cyc's no more than 2 cm), and its skin is that depth plus `REACH_EPS` (a cloth
  that hangs flat, any fabric but velour, is a 1 cm box, §"Painted cloths"); a cylinder's side faces take its radius, since a box round a column has its
  tangent at the front face, and its flat top and bottom `REACH_EPS` (a lamp shade's top and bottom
  its height, which its sloped side faces); every other face's is `REACH_EPS`. A collider carries the
  two (`skin` for its level faces, `capSkin` for its top and bottom), the hit takes the one for the
  face it struck — a beam on a round rostrum's top leaves the deck round it dark — and carries it on
  (`BeamHit`, the director's `SurfaceHit`, both planes of `edgeLanding`), and
  `packLanding` moves each plane back by its face's skin beyond `REACH_EPS` — so a pool on a drape
  lights its troughs with its crests and a column is lit across its face. The haze's planes
  (`aBeamLand`) take no skin: a hull drawn behind a pleat's crests sits outside the cloth on its far
  side, where — below — it would be marched through the cloth. The landed **point** is
  untouched: the beam's length, `coneLandingDepth` and *Focus here* read it. Before, a drape's box was
  10 cm deep round 5 cm pleats, the plane sat 2.5 cm in front of the crests, and only each crest's cap
  was lit — the thin stripes a backcloth drew. The same skin is what lets a surface inside its own
  box through the box occlusion test below.
  `?profileHarness=drape` (`profileHarness.ts`'s drape scene) is the scene to sweep a pool across a
  backcloth, a tab's edge and a column in.
- **A beam split across an edge lands on both faces** (`scene/landing.ts`, `edgeLanding` in
  `FixtureModel.tsx`). One plane cannot stand for a convex edge: a follow spot aimed at the front of
  the stage has its axis on the riser, and cutting at the riser's plane took the half that clears
  the lip off the deck and out of the air. The director casts eight rays round the field's rim and
  keeps a second face when a rim lands behind the first face's plane and the first face lies behind
  the rim's in turn (the riser and the deck, from either side); a rim that lands on something beyond
  instead, such as the stalls floor past the lip, is bisected back to the edge and the face just past
  it tried. Of several, the landing nearest the first face's plane wins: the deck, not a rostrum
  further upstage. Nothing is hazed **behind both** planes, which is the inside of the stage, and
  the hull is drawn until the cone has crossed both. Where the rim passes a **vertical** edge of
  the box the axis hit — a flat's or a tab's end, a leg's side — the second plane is the one
  through that edge and the lamp (`edgeShadowPlane`): the edge's shadow line, found from the box
  rather than from whichever rim ray happens to clip its end face, so a pool sliding off a tab onto
  the backcloth behind it keeps its second plane at every pan. (It was the end face itself, found by
  luck: 5 cm of target, so the drape harness's pool lost and regained its far side between DMX 46
  and 46.5.) The hull then reaches where the rim past the edge landed. A box the rim passes on
  **both** sides, as the lamp sees it — a column narrower than the beam — has two shadow lines and
  room for one, so the beam passes it: the landing moves to the nearest surface the rim reached
  beyond it and the box stays lit in front of that plane. The haze passes it; on the surfaces the
  box casts its shadow (below). A level edge (the top of a flat, the bottom of a border) keeps the face past it,
  which must bound the solid as the deck does. Both planes ride the light's fourth texel and the `aBeamLand`
  attribute, one `vec4` as the single plane did: a collider turns about y, so a face's normal is up,
  down or level and one float codes it (`landNormalCode`). In the march, behind both is an interval
  of the view ray: at an end of the chord it trims the chord, and inside it (an edge seen side-on)
  the samples in it are skipped.
- **Boxes cast shadows on surfaces** (stage-light plan session 3, D8; `scene/occlusion.ts`). After
  the mask and the gobo, the surface shader tests the segment from the fragment to the lamp — to
  `MIN_REACH_M` short of the aperture's plane, the stretch beam reach ignores in front of the lens —
  against the colliders in that light's cone. So a flat shadows the wall behind it, a column the
  backcloth, a leg the leg upstage of it, and a beam wider than a box passes it on both sides with
  the box's shadow between. No shadow map and no extra pass: two float textures beside the light
  table, which stays at six texels, and the mask atlas. **The colliders**, three RGBA texels each
  (`COLLIDER_TEXELS`, two until scrim plan session 3) — the centre and the yaw's cosine (a box
  turned by π is the same box, so the turn is folded to a sine of at least 0 and the shader takes
  `√(1 − cos²)` rather than a `cos` and a `sin`), then the half-extents and the skin, then **what
  the box does to light**: `(kind, r or atlas layer, gather or u0..u1, 0 or v0..v1)` — solid, a net
  (its thread share and how many layers it is gathered into) or a cut cloth (its mask's atlas layer
  and its uv rect, each pair packed in one float, `packUnitPair`; the plan's texel was `(kind, r or
  layer, gather, 0)`, and a mask needs its rect — a drawn half's is half the image — where it has
  no gather) — packed from the same `sceneColliders` the director casts at, whenever they change or
  a mask lands. A mask that holds no atlas layer packs solid.
  **Each packed light row's list**: the count, then one texel an entry — the direction from the
  apex to the collider's bounding sphere, octahedrally encoded; the cosine of the angle the sphere
  spans; and the collider's index and the distance to the sphere's near side, packed exactly in one
  float. `cullLightColliders` fills the lists in the emitters' flush, after `pack`, with
  `coneReachesSphere` as its test; a box whose sphere is wide for its distance (a room's 18 m wall)
  is halved along its longest axis and tried in pieces, or every wall would be in every list. A box
  the aperture sits inside is left out, as beam reach leaves it. Only the rows packed are uploaded,
  each as far as its list runs.
  - **The test answers a share, not blocked or not** (`segmentTransmit`, scrim plan D8): 1 where
    the segment misses a box, and otherwise the box's share of the crossing — 0 for a solid box,
    `open(θ)^gather` for a net (`scrimOpen.ts`, θ between the segment and the box's local z, its
    normal), and for a cut cloth 1 or 0 as its mask is a hole or cloth at the middle of the
    crossing (`texelFetch` of the atlas, a byte below 128 a hole). The light loop multiplies them
    (`lightTransmit`, in place of `lightOccluded`) and stops at the first 0; the surface's
    irradiance is multiplied by what is left. Texel 2 is fetched only once the slab test says the
    segment crosses the box, so on a GPU a miss should cost what it did — unmeasured: on
    SwiftShader every branch's code is paid, taken or not (the third-texel bullet below). The GLSL and `segmentTransmit` change
    together — since scrim plan session 5 each as a crossing (`segmentCrossing`) and its share
    (`crossingShare`), `TRANSMIT_GLSL`, which the haze reads too: `occlusion.test.ts` runs the twin
    over a fixed scene (`scene/occlusionTwin.ts` —
    solid, a sharkstooth at 0°, 45° and 80°, gathered two deep, a mask's hole and its cloth, and a
    fragment on the scrim itself), and the bench's `?only=twin` runs the GLSL over the same cases on
    a real renderer and prints both (they agreed to five places on SwiftShader).
  - **The mask atlas** (`scene/maskAtlas.ts` over `scene/sceneMasks.ts`) is an `R8`
    `DataArrayTexture`, 256 × 256 × **32**, keyed by hash: each mask with a hole resampled onto a
    layer, bottom row first. A mask with no hole (a JPEG's opaque white) takes no layer and packs
    solid, and so does a 33rd distinct mask with holes until a layer frees — counted by
    `sceneMasks.overCap()`, named on the canvas's stats store (`masksOverCap`) and in the
    Performance tab's live block (*2 cut cloths past the 32 masks — lit solid*). The texture wraps
    the cache's own bytes, the same ones beam reach reads, so a shadow and a beam's end are decided
    by one copy; it is uploaded whole when a mask lands (2 MB, a handful of times a session) rather
    than by three's per-layer updates, which a second canvas's first upload would take as the only
    layers there are.
  - **A box the fragment is inside passes it** as long as the fragment lies within the box's skin of
    the face the segment leaves by: the larger of the collider's two skins, one number for all six
    faces. So a pleated cloth inside its own box keeps lighting its troughs (whether a crest stands
    in the way is `foldLight`'s question, above), a column's face inside its square box is lit, and
    the floor under a deck — a deck's height behind the top the segment would leave by — stays
    dark. A segment that ends inside the box it starts in is not blocked by it, and a box entered
    within a millimetre of the fragment counts as one it is on. The box is the shadow's shape: a
    column throws a square-sided one. Fixture housings are surfaces like any other and take the
    same shadows, so a head standing in a flat's shadow is darker; a housing sunk more than its skin
    into a deck or a wall's box is darkened by it too.
  - **The sphere is the shader's first question.** A fragment outside an entry's cone from the apex,
    or nearer the apex than the sphere's near side, skips the box test on that one fetch. Measured
    with the occlusion bench (`/occlusion-bench.html` on the dev server, `occlusionBench.ts`) on the
    desk Mac's GPU (Chromium, ANGLE Metal on an M3 Pro) at 1024 × 640, with twelve lights each over
    every pixel: 0.97 ms a frame on the landing-plane path #67 drew; +0.106 ms a frame for
    every list entry that skips and +0.27 ms for every one that runs the box test. A bare index and
    box test, before the skip, was +0.177 ms an entry, so the skip pays wherever fewer than about
    43 % of a light's entries stand behind a given fragment. The Commemoration Hall packs 61
    colliders; its two advance-bar spots carry 11 and 8, its 9.7° balcony spot 49.
  - **The third texel's cost** (scrim plan session 3), measured only on SwiftShader — Chromium's
    software renderer, the one this session's container had — with the bench at 512 × 320, twelve
    lights, `main` and the branch interleaved over three rounds (medians, ms a frame): an entry
    skipped on its sphere went from +14.5 to +24.5, one tested from +21.8 to +32.1, one tested and
    crossed as a net (`?pass=1&scrims=1`, the share multiplied every time) +34.3, and the planes
    path from ~125 to ~136. Taking the texel-2 block out of the GLSL put the skipped entry back at
    `main`'s cost (1146 ms at 64 entries against `main`'s 1056), with the net's arm alone at 1514
    and the mask's adding the rest: SwiftShader runs a branch's code masked whether or not a lane
    takes it, so on it the cost of a box test is the code it holds, taken or not. A GPU skips a
    branch no lane in its group takes, so the desk Mac's and the iPad's numbers are owed
    (`FU-MANUAL-STAGE-LIGHT-BUDGET` step 8); none of these is a GPU's.
  - **How many boxes a light may be shadowed by is the viewer's** — *Box shadows* on the View
    popover's **Performance** tab, per machine in `localStorage` (`stage.boxShadows`,
    `scene/sceneView.ts`) beside the light budget and *Gobos on surfaces*: *64 a light* (the default,
    the list texture's width, `MAX_LIGHT_COLLIDERS`), *16 a light* or *Off*. A light whose cone reaches more than the cap falls
    back to its landing planes (texel 3, `landing.ts`'s `behindLanding`), so a lower cap takes the
    widest cones' shadows first; *Off* puts every light there, the cost the surfaces had before
    session 3. So does a scene with more colliders than the texture's 1024 rows. **The fallback
    multiplies likewise** (scrim plan D8): an overflowed row still lists the transmitting colliders
    in its cone, as many as the cap allows, and its count reads `LIST_OVERFLOW − n` — the planes
    stand for the solid boxes (they lie at the next solid surface past a net or a cut cloth, since a
    landing skips both — the cut cloth since session 5), and the listed nets and cut cloths multiply what the planes let through. *Off*
    lists none: every light on its planes alone. It is the
    machine's because the machines differ by more than any one cap suits: the same bench in Safari
    on the desk Mac matched Chromium (+0.10 ms an entry skipped, +0.27 tested; 7.5 and 18.2 ms at
    64), and on an iPad cost +0.65 and +1.86 (46.7 and 123.8 ms at 64, from 5 ms on the planes). A
    `render_view` capture keeps the default: it draws one frame, with no frame rate to guard.
  - **The haze keeps its planes for the solid boxes** (`aBeamLand`, `edgeLanding`); the cloths it
    splits at are a list of their own (the next bullet). It samples a beam pixel twelve times
    (eight above DPR 1), so a box test per sample would cost about twelve times what a surface pixel
    pays: +22 to +53 ms a frame at the bench's load for a 16-entry list, against the surfaces' +1.8
    to +4.4. So a beam in the air still stops at the planes and still passes a box it overhangs on
    both sides; its pool is shadowed properly. The march ignores depth, so the hull is the only
    thing a surface can hide it by, and a hull front face behind both planes is discarded: the hull
    ran on past them for the cone's far rim (it is folded back to them now, next bullet, but still
    dips behind both along an edge), and marched from there, on the far side of a flat or a cloth, it
    summed the beam through the surface — the whole beam showed through a wall seen from behind. So
    is one outside the room the haze is clipped to (`beamClipFor`), taken in by `REACH_EPS` for the
    flat that stands against a wall: a beam landing on the deck in a concave
    corner is cut by the deck's plane alone, and its hull ran on through the back cloth and the back
    wall and showed behind the stage house. A room's wall seen from outside still shows the beam in
    the room, being drawn from inside only.
  - **The haze splits at a cloth** (scrim plan D10, session 5; `scene/hazePlanes.ts`). A gauze or a
    cut cloth is never where a beam lands, so the chord runs on past it, and the march multiplies
    each sample by what a list of **eight transmitting planes** passes — scrims and cut cloths
    together, filled every frame **nearest the eye first** from the packed colliders (each plane a
    collider's three texels, `fillHazePlanes`, by the distance from the camera to the box's nearest
    point; a collider packed solid — a mask loading, missing or with no hole — is not one). Two
    shares, each a plane's once at its `^gather`:
    - **the eye's**: a sample behind a plane, seen from the eye, keeps what the eye sees through it —
      a gauze its `open(θ_eye)^gather`, the gauze's own blend's share (§"Light lands through one
      surface shader"), a cut cloth 1 through a hole and 0 behind cloth. The view ray is crossed
      with every plane **once a pixel** (`hazeEyeCrossings`, each plane's crossing and share), so a
      sample only compares and multiplies; on a section the ray is the camera's axis, as the gauze's
      own eye angle is.
    - **the beam's**: a sample past a plane on the beam's own path keeps the beam's share of it, from
      the sample towards the apex as far as the aperture's plane — a net at the angle that ray crosses
      it, a cut cloth by its mask where it crosses — so a shaft through a hole carries on and one
      through cloth stops. Each beam's row **names the planes it crosses**, bit k for the list's k-th
      plane, in its `aBeamFx.z` (`landing.ts`'s `hazePlanesCrossed`, the beam's cull cone against
      each box, conservatively, through `coneBox.ts`, the halving the light lists use), so a sample
      tests only those. The flush names them (`StageEmitters`' `nameHazePlanes`) after it fills the
      list, so a beam and the list it indexes are one frame's.

    **A ninth** still passes light on the surfaces — its collider is in every light's list — but its
    haze does not split: the air behind it draws whole, and its count is the list's `over`. The
    crossing, `open(θ)` and the mask lookup are the shadows' own: `occlusion.ts`'s
    `TRANSMIT_GLSL` (`segmentCrossing`, `crossingShare`, the mask atlas sampler, `SCRIM_OPEN_GLSL`),
    which `OCCLUSION_GLSL`'s `boxTransmit` is now built from, and `HAZE_PLANES_GLSL` adds only the
    two loops; `hazeSampleShare` is the twin, pinned over a fixed scene (`scene/hazeTwin.ts`) by
    `hazePlanes.test.ts`, and the bench's `?only=haze` runs the GLSL over the same cases (they agreed
    to five places on SwiftShader). **Uniforms, never a define**: the list reaches the march as
    `uHazePlaneCount` and `uHazePlanes`, written every frame the air is drawn by the emitters' flush —
    after the camera rig has moved and before the frame renders, so the list nearest this frame's eye
    is this frame's — and the planes ride a buffer write; a list changed by anything else (the
    colliders, a mask landing) has asked for its frame already, through the pack. The gathered net's
    over-coverage on the surfaces (the scrim bullet) is not the haze's: it applies each plane's share
    once.
  - **An eye standing in a beam sees the hull's back face**, and the depth test dropped that face
    wherever it lay behind the surface, taking the haze of the whole ray from the eye with it: a black
    ring round the pool, out to the hull, on the hall's *Centre stage* view inside the balcony spot.
    So for a perspective eye inside the hull, the volume's vertex shader moves every hull vertex
    behind both planes back along its line from the apex to `REACH_EPS` in front of the last one it
    crosses (`landingReach`, `scene/landing.ts`); the fold and the face both start from one test
    (`inHull`). An eye inside the hull but behind both planes — in a tab's shadow, behind the cloth —
    takes the front face: the folded hull is outside it, seen past the tab's end or hidden by the
    surface. Only that eye's hull folds, because a plane seen edge-on, as the sections see a drape,
    would lose its haze in the `REACH_EPS` margin; a section's rays each start on its own plane, so it
    keeps the unfolded hull and the old ring. And only onto the landing planes: folded onto the floor
    as well, the hull cut across the corner where the floor met the wall, and a flat standing in the
    corner was hazed through. Two pieces of the ring are left: where the cone meets a surface before
    it lands (the stage floor in front of a drape), and a thin wedge along an edge's shadow line,
    where a hull triangle spans the two planes and dips behind both. The folded hull is no longer
    convex, so a ray leaving through that dip can meet a second back face and be hazed twice; the
    surface that makes the edge hides the second one, except where its plane runs on past the box.
  - `?profileHarness=shadow` (a flat 1.5 m in front of a wall under one profile from high front
    stage left) is where a shadow is seen landing clear of what casts it. In the drape harness the
    column throws its shadow on the backcloth, and the pool swept from pan 30 to 50 in quarter steps
    at tilt 204 changes by at most 4.4 % a step (49.75 → 50, part of a steady slope) where #67 lost
    7.8 % in one (43 → 43.25). The hall's *Balcony · desk* view keeps its balance against #67: of a
    16 × 10 grid of cell means, 156 are within 0.1 of a level; the four that moved are Legs 3 SL's
    face, which Legs 2 SL now shadows from the advance bar.
- **A focus channel focuses at a distance.** Where the type declares a focus range
  (`@FixtureAttribute(focusNearM =, focusFarM =)`, `docs/fixtures-engineering.md` §"@FixtureAttribute"),
  the channel sets one focal distance from the aperture wherever the head points, so a spot focused
  on a downstage mark goes soft on an upstage one, and a cue's focus means the same distance on every
  mark (`resolveDeclaredFocusDistance`). DMX runs **linearly in 1 / distance** between the ends: a
  focus motor moves the lens linearly, and the lens's travel from infinity is very nearly
  proportional to 1 / distance. So a 2 m-to-infinity spot is under 4 m at half travel, and a long
  throw is focused in the last few percent of the channel, as on the rig. A type that declares no
  range racks over the axial throw instead (`focusRangeM`): 15 % of it to all of it, quadratic, never
  less than `BEAM_LENGTH`, so full focus is sharp wherever it lands.
- **Defocus is the relative focus error, scaled by the type's depth of field** (`focusBlur` in
  `beamMask.ts`, shared by the surfaces and the haze; fixture-optics plan D9): `dof · |f − d| / f`
  field radii at `d` from the aperture **along the axis** (`beamFocusBlur`), and an unfrosted edge on
  the focal plane is as hard as the mask draws one. The blur spreads the edge **both ways**, so a soft
  pool keeps its size, and a focus head's light reaches past its field to let it. It replaced a
  lens-radius blur circle that made a 24 m wall look the same from DMX ~140 to 255. See §"Focus" under
  §"Fixture bodies" for the model, the constants and *Focus here*.
- **A pool falls off from the aperture**, as the haze above it thins along the throw
  (`washConfig.ts`): as the square of the distance out to `FALLOFF_KNEE_M` (6 m, the prototype's
  throws) and linearly past it — how an eye adapted to the stage sees a long throw, not how a meter
  reads it. A beam narrower than 20° lands brighter by the area it does not spread over (capped for
  a pinspot), so a 15° Revolution on the balcony still lands on the back cloth 24 m away; a wider
  beam lands as the prototype drew it. The aperture also sets the distance the **focus** is measured
  from (§"Fixture bodies").
- **A finish reflects its own albedo, and exposure makes the darks read** (stage-light plan D6): the
  finish × (the room's ambient + the material's own `fill` + every light), times the exposure
  `SURFACE_LIGHT_GAIN` (4.4), rolled off once by `1 − exp(−·)` **on the luminance** and encoded
  (`rollOff`, with its TypeScript twin). Overlapping pools add, a rig at full does not clip, and the
  colour keeps its chroma: a white pool on the default red drape is red, and a colour too bright to
  keep runs to white rather than to another hue (the per-channel curve ran orange to yellow). There
  is no reflectance floor: the 10 % one made `#101012` serge reflect 18× its finish, like 35 % grey
  paint, and per channel it turned a red drape's pool grey. The exposure is four times the
  prototype's 1.1 so black serge shows a spot, dark but plainly lit; the ambient (0.003) and the
  housings' fills (`bodies/palette.ts`) are a quarter of what they were, so what no beam reaches —
  the house, the rig — reads as before, and `litByFill` draws the billboard housing on the same
  curve. A catch surface reflects as a 25 % finish, which is what it drew at before. A light row
  carries colour × level × `POOL_SCALE` (40, the prototype's typical lamp power) and the haze its own
  `VOL_GAIN`; neither moved, measured on the Commemoration Hall's balcony view against session 1: the
  haze, the housings, the seats and the walls read the same, a floor pool a little darker (101 → 88
  of 255) and the black backcloth's pool half as bright (129 → 64). `?profileHarness=cyc` (a white cyc, black serge and the
  default red drape under one light each), `=floor` (three floor finishes from the house) and
  `=rake` (a drape lit square on, at 45° and at 75°) are where these constants are judged.
  Since session 4 the finish is more than a colour: each light's share is shaped by the finish's
  **lobes** (next bullet), and what they add beside the albedo's light goes through the same
  exposure and the same one roll-off.
  **Work lights** (stage-view menu plan D6–D8, `scene/workLights.ts`; the stage-light plan's
  *Realistic / Readable*) lift the dark without touching any of that: a two-row table —
  `off {ambient 0.003, lift 0, housing 0.225}`, `on {ambient 0.02, lift 0.04, housing 0.8}` —
  applied as **uniforms, never a define**, so a switch recompiles nothing. The room's ambient
  (`uAmbient`) rises, and every surface material's directional fill gains `uLift` through the fill's
  own direction term, so faces turned different ways read differently — shape, not a flat grey. The
  lift's share alone reflects `max(albedo, uLiftAlbedoFloor)`, a floor of `LIFT_ALBEDO_FLOOR` (4 %),
  so black serge shows its folds as a dark grey; every light still sees the finish's own albedo, so
  a spot on that serge is exactly as bright either way and D6's no-floor rule stays true of the
  light. The housings' own fill (`HOUSING_FILL`) rises to the table's `housing` with the room —
  without it the matt black rig vanishes against a newly lit floor on the Plan — and the billboard
  housings follow through `litByFill`, which takes the same row (a selected housing keeps its lead
  by riding the same tint). The exposure, the roll-off, the haze, the lenses (dark glass until lit)
  and the canvas's background do not move. `SurfaceLightingProvider` takes the canvas's work
  lights, writes the shared `uAmbient` / `uLift` — every material spreads the same uniform objects,
  so one write reaches them all — and `invalidate`s, because a uniform write is not an R3F prop;
  `StageBodies` writes the housing's `uFill` and the billboards' colours the same way, from a layout
  effect, rather than rebuilding materials, which would rebuild the meshes and drop every slot's
  written state. Off is an exact 0 lift and today's constants, so it draws what it drew before the
  switch. Measured on *Balcony · desk* at level *a* (the design record, live uniforms): the floor
  pool 119 → 121 of 255 and the black backcloth's pool not at all, an unlit seat 1 → 17, the pale
  ceiling at 79 % of the floor pool — brighter levels put the ceiling over it, which is what chose
  *a*. Re-measured on the built switch (session 2, Chromium/SwiftShader at DPR 1.5, three lanterns
  up, 9 × 9 means): pools within +0–3, the ceiling soffit 23 → 96 under a floor pool of 190, a seat
  1 → 15, the riser 1 → 17; on the Plan the FOH balcony housings 40 → 85 against a floor lifted to
  20–50. The floor was judged in `?profileHarness=cyc` (Front): the serge's unlit folds read 0
  with work lights off, and 2–8 / 4–15 / 6–19 of 255 at a floor of 2 / 4 / 6 % — 2 % barely shows
  the folds, 6 % starts to read as grey cloth, so 4 %. They are **per window and
  announced** (`sessionStorage stage.workLights`, default off; `viewOptions.workLights`, a Screens
  row segment, `?workLights=` on *Copy link*), and every canvas in the window follows them: the
  Stage view and the Positions plan. A `render_view` capture takes the request's (§"Rendering for
  `render_view`").
- **A finish has lobes** (stage-light plan session 4, `scene/lobes.ts`): over Lambert, which was the
  whole BRDF, a finish may carry **Oren–Nayar** (Fujii's form) for a rough matte — a little darker
  lit square on, brighter lit from behind the eye, so plaster and cloth look flat; the **Charlie
  sheen** (Estevez & Kulla, Neubelt's visibility) for velour and serge — a grazing lobe coloured by
  √albedo, Filament's cloth default, so red velour sheens red and black serge only faintly grey; and
  **GGX** (Hammon's Smith fit, Schlick's Fresnel) for floors and paint — a highlight towards the eye,
  so a lamp's lit aperture reads as a soft streak on a satin floor. That is what *the floor shows
  the rig* means here: each light's own highlight on the surface it lights, towards the camera — no
  reflection map, no second pass. Every lobe is in **π units**, Lambert at 1, so the loop still sums
  irradiance; a lobe is compiled in only where a finish carries it (`LOBE_OREN_NAYAR`,
  `LOBE_SHEEN`, `LOBE_GGX`), and the view direction is the camera's own axis on the orthographic
  sections. **Energy**: Oren–Nayar is never normalised back to Lambert — it reflects at most what
  Lambert does at any incidence (normalised square on, it reflected up to 28 % more at grazing) — and
  the diffuse under a sheen or a specular gives up what that lobe reflects at the light's incidence
  (`sheenAlbedo`, `specularAlbedo`, closed fits to the lobes' integrals). `lobes.test.ts` integrates
  every preset over the hemisphere: within 5 % of the light that arrives at every incidence, and at
  least 87 % of Lambert square on. **The finishes** are `sceneParts.ts`'s `FINISH_LOBES`, defaulted
  by kind, a drape's role and fabric, and the part (`finishLobes`; P2, no per-element override):
  `VELOUR` for velour drapes but a cyc and for seat pads, `NET` (matte, no sheen — its own preset so
  the scrim's see-through draw can give its threads their wrap) for the two nets, `MATTE` for canvas
  and muslin, `MATTE` for a room's walls and ceiling, a cyc and a pros's
  surround, `PAINT` for flats, a pros, objects, rails and seat frames, `DECK` for platforms, region
  decks and a room's floor, `FLOOR` (the satin, the sharpest) for the stage's own floor, and
  `LAMBERT` for housings and catch surfaces. Each is an estimate judged in the material scenes.
  Against session 3 on the hall's *Balcony · desk* view, 150 of a 16 × 10 grid of cell means are
  identical; the ten that moved are the stage's two pools — the floor pool +17 % (a lamp's highlight
  turned towards the house) and the black backcloth +39 % (14 → 20 of 255; Oren–Nayar's back-scatter
  from a spot beside the camera, and the sheen on the pleats' flanks). The sheen's strength is that
  trade: at 0.1 it models the folds and holds session 2's black, at 0.3 the backcloth reads 1.8×, and
  it shows across a lit pool only past about 1. `=gloss` (three backlights on stands upstage onto
  the stage floor and a timber deck, so their highlights face the house as `=floor`'s front light
  cannot) is where the floors are judged. The occlusion bench times each lobe: on the desk Mac's GPU
  in Chromium, twelve lights over every pixel, +0.04 ms a frame for Oren–Nayar, +0.09 for the sheen,
  +0.08 for GGX — `VELOUR` and `PAINT` about one skipped box entry each.
- **Pleats shadow each other** (stage-light plan D2, D7). A drape's fold is a sine whose depth is its
  `depthM` and whose fullness that depth sets, 1.5× at 5 cm to 2× at 20 cm — the 50–100 % a stage
  drape hangs at — with a phase that wanders ±30 % by a noise seeded from the element's uuid (and the
  half, for a pair of tabs), so no two pleats are alike while every crest stays at the fold's depth.
  A drawn half measures its folds from its outer edge (`anchor`, `pleatShift`), which stays put while
  it gathers, so its folds stay with the cloth; the shift is a uniform, so a draw rebuilds no
  material.
  The mesh is drawn at ten segments a pleat with the fold's own normals, and its material gets the
  fold as uniforms (`uPleat`, `uPleatWarp`) and its frame from the mesh's `modelMatrix`, declared in
  the fragment stage. The shader takes the normal from the fold, and asks `foldLight` whether a
  crest stands between the point and the lamp: in the fold's section the ray climbs at a slope, the
  cloth beats it by most at the first crest's shoulder — where the cloth's slope equals the ray's —
  so one closed form answers it, with a 4 mm soft edge and no shadow map. A lamp nearer the cloth's
  normal than its steepest flank casts no fold shadow; raking light bands it. A trough sees less of
  the room's ambient by how steep its walls are. And a face sees only its own side of the sheet: a
  lamp further than the fold's amplitude out of the cloth's plane on the other side lights neither
  face there (`pleatFaceSeesLamp`). The back of a steep flank faces a raking lamp in front, the fold
  shadow lets its soft edge through, and the box test passes a point within the cloth's own skin, so
  black serge seen from behind showed the pool in front as faint stripes. `pleat.ts` holds the twins,
  pinned against a march along the ray.
- **A scrim is seen through** (scrim plan session 4, D9; `scene/seeThrough.ts`). A sharkstooth or
  bobbinet part — its light a `Transmit` of kind `angle` — compiles with `SCRIM`: `transparent`,
  `depthWrite: false`, `premultipliedAlpha`, its exit `vec4(encoded · cover, cover)`, so what is
  behind keeps `1 − cover` of itself. **cover is `1 − open(θ_eye)^gather`**, `scrimCover` in
  `seeThrough.ts` over `scrimOpen.ts`'s one `open(θ)` — the chunk reads `SCRIM_OPEN_GLSL`'s
  `scrimShare` through `OCCLUSION_GLSL`, there is no second copy — θ_eye from the **cloth's** normal
  (a drawn half's `pleatZ`, not its fold's: the folds are the layers `gather` counts, as the shadows
  read them) to the eye, `towardEye()`: `cameraPosition − p` in perspective, the camera's own axis on
  an orthographic section. So a gauze is 51 % cloth square on — the Front section, about half open —
  60 % at 45° and 91 % at 70° from the side of the house, and edge-on in Plan and Side it is a solid
  line. The same `open(θ)` lets the light in (the shadows, above) and lets the eye out, which is the
  reveal: front light on the threads and the set dark, the gauze reads solid; the set lit and the front
  out, it nearly vanishes. **Its threads are round**: a light's incidence reaches them through
  `scrimThreadLight` — a front light wrapped (`SCRIM_THREAD_WRAP`, 0.45 at grazing, rising to 1 square
  on, faded in over a cosine of 0.05) and a light behind glowing through them
  (`SCRIM_THREAD_GLOW`, 0.18 of its incidence), both estimates, judged by eye in the cloth scenes
  (session 6, below) and kept; the lobes (the `NET`
  preset's Oren–Nayar) shape the front light only. A painted net keeps its paint as the albedo under
  the blend and discards its painted holes as any painted face does; its light stays angle-only
  (`FU-STAGE-CUT-NET`). Measured once on SwiftShader (a one-off harness, not committed), the GPU's
  blend weight read back off a cleared target matched `scrimCover` within one 8-bit step at 0°–70°
  and gather 1 and 2. **It draws after the
  opaque surfaces and before the beams**: three draws its opaque list first, then the transparent one
  by `renderOrder` — a scrim's `SCRIM_RENDER_ORDER` (1), the beam volume's `BEAM_RENDER_ORDER` (2),
  the catch floor 0, and an edit-mode rigging guide drawn faint the scrim's own 1, since it writes no
  depth either and three then sorts the two by distance — so the additive haze lands on top of the
  gauze, and a guide in front of a gauze is not blended over by it. Writing no depth, the gauze hides
  nothing by depth: since session 5 the haze's march dims what lies behind it by the same
  `open(θ_eye)^gather` (§"The haze splits at a cloth"), once, so the air behind a gauze reads through
  it as the set does. **A gathered net
  over-covers seen obliquely** (a known approximation, Chris's call, 2026-10-09): a drawn half that
  has gathered is a sine-folded sheet, two-sided and writing no depth, and every facet a ray crosses
  blends the whole `1 − open^gather`. Square on a ray crosses it once, which is D3 and D9 exactly
  (the Front section included); obliquely it crosses two or three and the coverage compounds — a
  sharkstooth gathered two deep is 84 % cloth at 45° through one crossing and about 99 % through
  three. A dead or flown gauze hangs flat and is crossed once from anywhere. Judged in session 6 with
  the scrim scene's gauzes changed for the look to travellers 60 % open (a temporary variant; the
  shipped scene hangs them dead): the gathered halves read near-solid square
  on and solid from the side, which is how a bunched gauze looks, so it stays as recorded. One layer
  per crossing (losing D3's parity with the shadows) or a nearest-layer stencil are the ways out if a
  desk shows it reading wrong.
- **Muslin is lit from behind** (scrim plan session 4, D6). A muslin part carries `finish.translucent`
  (τ, `MUSLIN_TRANSMITTANCE` 0.45, an estimate judged in the day/night scene and kept) and compiles
  with `TRANSLUCENT`; it stays opaque — its
  `ScenePart.light` is still `'solid'` (or a cut cloth's mask), so the axis stops at it (a landing
  passes a cut cloth's mask whole, session 5) and its shadow is unchanged — and a light **behind** the face drawn, which every other surface skips
  (`facing ≤ 0`, the back-face flip), is summed into its own `accBehind` at its cosine from the back,
  with no lobes and no fold shadow (`pleatFaceSeesLamp` and `foldLight` are a face's own side's) — which
  side is the **cloth's**: a drawn half that gathers asks its plane (`pleatFaceSeesLamp`), not a fold's
  normal, so a flank turned from a lamp in front stays dark rather than taking it as one behind, and a
  lamp behind meets every flank at its cosine from the back — and
  added as `translucentTint(τ, albedo, otherSide) · accBehind`: τ times this face's paint (or finish)
  times the other face's paint, white where that side is unpainted or its image has not loaded. So
  front light shows the front paint, and back light shows the back painting's openings coloured by
  the front's dye — the day/night cloth; with no light behind the term is 0. The occlusion test lets
  the back light through the cloth's own box, because the fragment is within its skin of the face the
  segment leaves by (§"Boxes cast shadows on surfaces"); any other solid box between still stops it.
  Velour and canvas carry neither define, so nothing behind them ever lights them —
  `seeThrough.ts`'s `lightIncidence` is the loop's first question as a twin. **Nothing recompiles**:
  which define a part gets is `surfaceDrawOf(part.light, finish.translucent)`, decided when its
  material is made (`useSurfaceMaterial`'s `draw`), and the net's thread share and gather (a draw
  moves it every frame), and τ, are uniforms — `setScrimNet`, `setTranslucency`, written by
  `ScenePartMesh` in a layout effect that asks for a frame; the eye angle reads three's own
  `cameraPosition` and `viewMatrix`.
- **Gobos land too** (fixture-optics plan session 4, D10): a light carrying gobo layers samples the
  gobo atlas in its own frame, blurred by the same focus term as its edge — §"Gobos on surfaces"
  under §"Fixture bodies".
- **The beam volumes still shadow on regions** — `regionShadowMask` (`beamLobes.ts`, which was
  `beamCookies.ts`) and the region uniforms below. Only the receivers went.

The region uniforms survive for that: a region drag writes the RTK cache per frame, so the volume
shaders read each region from `uRegionCenter` / `uRegionHalf` / `uRegionYawCs` rather than a baked
buffer, and a drag is `writeRegionUniforms` and an `invalidate`. The yaw pair is `(cos yaw, sin yaw)`,
the region's own turn — `rayObbT` rotates a ray in by −yaw, and `beamReach` makes the same turn. It
was `(cos −yaw, sin −yaw)` once, which turned every shadow box the wrong way; invisible at 0° and 90°.

**A modelled room replaces the stage's own shell** (`scene/stageSurfaces.ts`). While a `ROOM` is
drawn the stage box's back wall, the catch floor and the grid (outside edit mode, where it is a
measure) give way to it, and the beams in the air clip to the lowest room floor, the furthest
upstage wall and the outermost side walls (`beamClipFor`). The stage floor stays; a room's faces
sit 4 mm outside its box (`ROOM_FACE_INSET_M`) so a region's top at the room's floor does not
z-fight it.

### UV light

A UV source puts out two things: a little visible violet, which lands and scatters like any light, and
UV, which nothing shows except a finish that fluoresces. So a light carries a UV level beside its
colour (UV light plan; `../../docs/plans/completed/uv-light-plan.md`), and a finish with a UV glow turns that level
into light. An element stores its glow as `finishUvGlow`, and a model's part and a room's floor and ceiling
their own as `uvGlow` (lighting7 `docs/fixtures-engineering.md` §"The scene document").

- **The split.** `splitUv` (`lib/colourMath.ts`) folds UV in at `UV_VISIBLE_SHARE` (0.06, one value for
  every source) for the visible hue and level, and answers `uv / 255` beside them. A Hex at blue with
  its UV up throws a blue beam. The visible fold is normalised before it is rounded (`normaliseFold`
  over `foldChannelsExact`): a share of a low level is under one step of 255, and rounding it first
  would turn the violet magenta. With no UV the answer is exactly `computeNormalizedHue` and
  `colourMagnitude`, so such a head draws what it drew.
- **The lens keeps the whole fold**, as the 2D surfaces do: both show what the unit is set to, so the
  same Hex's lens and swatch are violet. `applyColour(hex, intensity, refs, beam?)` paints the lens
  from the first two and `ColorState` from `beam`, which only a unit with its UV up passes.
  `colourDispatchParity.test.tsx` compares 2D with the lens, and holds `ColorState` to the lens where no
  UV is up.
- **Where the UV comes from.** `ColourBeamSync` and a cell with its own colour split their channels. A
  UV-only unit (`isUvOnly`), and a cell that falls back to one, throws `UV_FIXTURE_COLOUR` at the share
  of its level with its UV at the level. A gel in that colour's place carries no UV. Several heads behind
  one lens take `computeGroupColourValues`' `beamUv`, the members' mix split the same way, which the 2D
  surfaces ignore. Lamps, wheels, gels and placeholders have a UV of 0.
- **The cull** (`isLit`) is `max(poolOpacity, POOL_SCALE × uv)` against `LIGHT_OFF_OPACITY`. The visible
  share alone would cull a UV unit below about 15%.
- **The director** scales the UV with the pool: the lamp's output, an LED macro's `intensityScale` (its
  hue shift leaves UV alone) and a prism's share per lobe. A run of cells lands its cells' UV as it lands
  their colour (`runLight`). The haze draws the visible light only.
- **The side texture.** `LightRow.uv`, in the colour's scale, goes to `uLightExtra`: one RGBA texel a
  row, `.x` the UV and `.yzw` free, packed by `LightTable.pack` in the same order as the six main texels.
  A seventh main texel would have cost every surface a fetch per light. The budget ranks a light by
  `max(r, g, b, uv)`, or it would drop a UV flood first.
- **The glow** is `PartFinish.uvGlow`, one `#rrggbb`, darker for weaker; absent or black is none. A part, a floor or a ceiling
  with none of its own takes the element's (`elementFinish`, `paramsFinish`), and black there is none. A finish
  that has one compiles with `GLOW`, the only code that fetches `uLightExtra`. The light loop sums each
  light’s UV times the share its pool lands by, so the mask, gobos, shadows and folds shape the glow as
  they shape the pool. After the loop `uUvGlow × glowBase × accUv × UV_GLOW_GAIN` joins the light before
  `rollOff`. It takes no lobes. `litByGlow` (`scene/surfaceShader.ts`) is the twin the tests read.
  - `glowBase` is the paint at the pixel on a painted face or a textured model part, and white elsewhere,
    including while an image is loading. A white glow makes a cloth glow in its own colours.
  - A net's threads glow from either side, under the net's own `cover`. A muslin glows from front light
    only: the light through its weave leaves the loop before the sum.
  - A seat's frame glows with its pads only while it takes their colour: one with a `frameColour`, or a
    banquet chair's gold, has no glow (`frameFinish`, `scene/chairs.ts`).
  - An emissive finish and the catch floor never compile `GLOW`. Work lights carry no UV.
- **The two tuned values** are `UV_GLOW_GAIN` (0.3, `washConfig.ts`) and `UV_VISIBLE_SHARE` (0.06). Under the
  harness's flood a white glow reads at 92% of a white wash's encoded level. Equal gain (1.0) bleached
  orange and pink paint towards white in the roll-off; at 0.3 they keep their hue.
- **The scene to judge it in** is `?profileHarness=uv`, on the channels in `UV_HARNESS_CHANNELS`: a UV flood
  with a white wash hung beside it, over a cloth painted with a moon, fish and weed, a prop with glowing and
  plain balls, a white cyc and black tabs, and an RGB+UV head over a second prop. Its glows are
  the elements' own.
- **The field** (`components/stage/UvGlowField.tsx`, `uvGlow.ts`) is none, six presets and a strength. Only
  the one colour is stored: the strength is its brightest channel's share of 255, and a preset is
  recognised from any shade of it. A stored colour that is no preset's shade gets a swatch of its own. A
  floor or ceiling adds *As the room*, and its *None* is `#000000`, since an absent glow is the room's.

### Painted cloths

Scrim plan sessions 2–6 (`../../docs/plans/completed/scrim-plan.md` D2–D10, D12, D13). A drape's
`fabric` and a drape's or a flat's `paint` (lighting7 `docs/fixtures-engineering.md` §"The scene
document") are drawn, and since session 3 **light passes a net and a hole**: a flat front light
lights the set through a gauze, a steep wash barely does, a beam's air runs on to the next solid
surface behind the cloth, and a cut cloth's shadow follows its holes. Since session 4 **the eye
passes them too**: a net no longer draws opaque but blends over what is behind it by `open(θ_eye)`,
so a gauze lit from the front with the set dark reads solid and with the front out and the set lit
nearly vanishes — the reveal — and a muslin is lit from behind through both its paints, the day/night
cloth (§"Light lands through one surface shader"'s scrim and muslin bullets). A cut cloth stays
opaque cloth with holes in it. Since session 5 **the haze splits at both**: neither is a landing
plane, so a beam's air runs on past it, and the march keeps the eye's share of the air behind it and
the beam's share of the air past it on the beam's path — a back light's haze reads through a gauze
at `open(θ_eye)`, and shafts cross a cut cloth's holes and stop at its cloth (§"The haze splits at a
cloth").

- **Only velour pleats** (D2). `buildDrape` draws a velour drape — no `fabric` — as it always has,
  pleated by its `depthM`. Every other fabric hangs flat whatever its depth: a `sheet` part, one
  plane seen from both sides, in a collider `SHEET_HALF_M` (5 mm) either side of it. A drawn half of
  any fabric but velour folds **only as it gathers**: `pleat.ts`'s `gatherShape` takes the half's
  fullness — the cloth's half-width over the width it is gathered into, 1 while closed — and finds the
  sine at a fixed pitch (`GATHER_PITCH_M`, 15 cm) that holds that much cloth, no deeper than a drape's
  deepest fold. So it is flat at `open` 0 and deepens as it is drawn. Its pitch and wander do not move
  with the draw, so the part's material keys on them alone and the depth rides `uPleat.y`
  (`setPleatAmplitude`), as the shift rides `uPleat.z`: a draw rebuilds the geometry each frame, as it
  always did, and never the material. A drawn velour keeps its hung pleats, unchanged.
- **The finish follows the fabric.** Canvas and muslin are `MATTE`, the nets `NET`; a net or a muslin
  with no `finishColour` is off-white (`#e9e5da`), above a cyc's grey. Canvas keeps its role's colour.
- **Paint is the albedo** (D4). `PartFinish.paint` carries the hashes, a drape's and a flat's only
  (D14), and each painted part carries a **`uv` rect**: where its own x and z land on the image as seen
  from downstage. A dead, flown or one-way cloth carries the whole image. A flat's piers, sills and heads each
  carry their share of its face (`wallWithOpenings`), so an opening cuts a hole in the picture rather
  than squeezing it round the door. A bi-parting cloth's halves carry `u` 0–½ and ½–1, **compressed as they
  gather**: the picture stays whole at every `open`, the two halves meeting at ½ while closed. On
  velour the image lies on the pleats — `u` runs with the cloth's flat x, which the fold never moves —
  so seen square on it reads undistorted, shaded by its folds. `partGeometry` writes the rect onto the
  vertices with an `aPaintFace` attribute: a cloth's one sheet is the downstage face (1) and its back is
  drawn by `gl_FrontFacing`; a box's downstage face is 1, its upstage −1, its edges and reveals 0.
- **`PAINT` in the surface shader.** A painted face samples `uPaintFront` at `(u, 1 − v)` or
  `uPaintBack` at `(1 − u, 1 − v)` — rows top first (an `ImageBitmap` ignores `flipY`), and the back seen
  from behind — in place of the finish's colour and pattern. Every light, the fill and the work
  lights' lift then see the paint as they see any albedo, so work lights lift a painted cloth exactly
  as they lift a plain one. The lobes' uniforms are built per material from the finish colour, so a
  painted velour's sheen (0.1, grazing only) keeps the finish's tint rather than the picture's — a
  known approximation, not judged in session 6 (its cloth scenes paint no velour) and still open; canvas, muslin and the nets have no sheen. Both images are sampled before any branch, so their mipmap
  derivatives are defined.
- **Alpha below half is a hole** (D5): the fragment is discarded where **either** image is below
  0.5, on both faces, so a cut cloth reads from the house and from behind, and a flat's front cut-out
  shows through its back. Since session 3 the shadows and beam reach pass it too (below), and since
  session 5 the haze, through its holes only. A cut cloth is **opaque elsewhere** (D9): it keeps depth writes and
  no blend under every session-4 define — a painted muslin discards its holes and is lit from behind
  round them — so it stays cloth with holes in it, and a `render_view` capture draws it so.
- **A part says how it meets light** (D7, session 3): `ScenePart.light` is `'solid'`, `'none'` (a
  proscenium's surround strip, drawn and nothing more — it was `collides: false`) or a `Transmit`:
  `{kind: 'angle', r, gather}` for a sharkstooth (r 0.30) or a bobbinet (0.15) — estimates, judged by
  eye in the scrim scene (session 6) and kept — with `gather` the half's fullness (`gatherShape`'s, 1
  hanging open), and
  `{kind: 'mask', image, uv}` for a painted cloth or flat, its `uv` the part's paint rect, so a drawn
  half's mask is its own half of the image, compressed as it gathers. Velour, canvas, muslin and an
  unpainted cloth stay solid; a net keeps its angle even painted (its holes are its weave), so a
  cut-out painted on a gauze is drawn but passes light at the net's share (`FU-STAGE-CUT-NET`). A cloth
  painted on its back only takes the back's mask, its `u` the other way round as the shader samples
  it; one painted on both faces takes its front's, so a hole only its back has is drawn and not lit
  through. `elementColliders` carries the `Transmit` onto the collider (`Collider.transmit`);
  `partBox` is unchanged, since a net's box is the 1 cm sheet it always was.
- **A net passes `open(θ)`** (D3, `scene/scrimOpen.ts`): `(1 − r)·max(0, 1 − r/cos θ)`, θ from the
  cloth's normal — 49 %, 40 % and 9 % of a sharkstooth at 0°, 45° and 70°, nothing past ~72.5° — and
  gathered net stacks as `open^c`. One GLSL chunk (`SCRIM_OPEN_GLSL`) with its TypeScript twin, as
  `beamMask.ts` has, pinned by `scrimOpen.test.ts`. So a flat FOH (θ small) lights the set through a
  gauze and a steep overhead wash (θ large) leaves it dark — the reveal's physics. Beam reach skips a
  net outright (§"Light lands through one surface shader"): its share is the shadows'.
- **A cut cloth is cut by its mask** (D5, `scene/sceneMasks.ts`): the desk's `?variant=mask`, the
  alpha at 256 px, loaded **once per hash** from a module-level cache with `paintTextures.ts`'s
  pattern — held while the drawn scene names it (`useSceneMaskHolds`, a layout effect in `Stage3D`),
  disposed `MASK_GRACE_MS` (5 s) after nothing does, never a React context — decoded off the main
  thread to one byte a pixel. **The builders stay pure**: a part names its image, and the mask is
  looked up as a beam is cast and as the colliders are packed. A mask not yet loaded, missing, with
  no hole (a JPEG's is opaque white) or past the atlas's 32 counts as **solid**, so a painted cloth
  is never let through by mistake. Its landing re-packs the colliders and **asks for a frame**
  (`StageEmitters`' pack effect, keyed on the cache's version), which re-casts every beam; the atlas
  takes the new layer as a texture write, never a recompile. A `render_view` capture waits for the
  masks as it waits for the paint (`StageRenderJob`).
- **The texture cache** (`scene/paintTextures.ts`, D12) is module-level, keyed by hash and variant,
  and shared by every canvas — a `Texture` belongs to no renderer, each context uploads its own. Each
  is fetched once from `GET …/scene-images/{hash}?variant=display` (2048 px), or `detail` (4096 px)
  for an element whose `fullDetail` is on, decoded off the main thread (`createImageBitmap`,
  unpremultiplied) and uploaded as sRGB with mipmaps, trilinear filtering and an anisotropy of 8 (three
  clamps it to the GPU's). A part holds each image through a **slot** (`usePaintTexture`): switching
  Full detail keeps drawing the 2048 copy until the 4096 one is in, then lets it go. One nothing holds
  is disposed — its bitmap closed — after `PAINT_GRACE_MS` (5 s), so a remount or a quick switch back
  does not download it again.
- **A missing image draws unpainted.** A 404, a failed decode or a network error settles as
  `missing`, never a throw or a toast: the face draws its finish. An image that arrives later — a sync
  pull filling the store — shows once the cloth is drawn afresh (a reload, or the element's paint
  changing), since a missing entry is kept while held.
- **Binding is a uniform write.** `PAINT` is decided by whether the part is painted, when its
  material is made; the images arrive later, so they are uniforms beside `uPaintOn`, which says which
  have loaded. `setPaintTextures` swaps them without a recompile, and the part `invalidate`s, because a
  texture landing changes the picture without changing a prop (§"The frameloop renders on demand").
- **A `render_view` capture waits for the paint.** The cache is not a React context, so nothing needs
  bridging into the capture's root (`CaptureCanvas.tsx`); a part asks for its images in **layout**
  effects, so by the time the scene reports ready every image is asked for, and `StageRenderJob`
  awaits `paintTextures.settled()` — and, since session 3, `sceneMasks.settled()`, the masks being
  held in a layout effect too — before its frames. One that never comes is named in the give-up
  reason (*waiting for the painted cloths' images and masks*); a missing image settles and draws
  unpainted, a missing mask settles and is solid.
- **The estimates were judged in the cloth scenes** (session 6; `profileHarness.ts`'s
  `?profileHarness=scrim`, `=cutcloth` and `=daynight`, built from real elements through this whole
  pipeline — the design record's renderer is a sketch, not shipped). Each scene's lanterns are on
  dimmer channels of universe 1, nothing lit until one is written (`CLOTH_HARNESS_CHANNELS`): **41**
  every light in front of the cloth, **42** every light on what is behind it, and in the scrim scene
  **43** a light grazing each gauze from its wing 83° off its normal and **44** a low light on each
  gauze's back 54° off. `=scrim` is a sharkstooth gauze beside a bobbinet one, each under a flat FOH
  wash with a doorway and a column behind under a steep top light; `=cutcloth` a 9.6 × 3 m canvas
  border painted with leaves on a transparent ground, three back lights throwing through it towards
  the house; `=daynight` an 8 × 4.5 m muslin painted a day on its front and a night on its back. The
  two paintings and the leaves are drawn pixel by pixel (`harnessImages.ts`, seeded, deterministic)
  and **stored through the desk's own `POST scene-images`** on the first visit, once per project per
  page load, so the cloths go through the store, its derived copies and mask, both caches and the
  atlas as any painted cloth does; until they land the cloths draw unpainted. The images are never
  referenced by a stored element, so the desk prunes them after 7 days. What the captures showed, on
  SwiftShader at the stalls' centre and from a side seat 8 m off the centre line:
  - **r** — under the flat FOH the doorways read through both nets (the FOH passes `open(6°)` to
    them), the sharkstooth as a denser veil than the bobbinet; front out and the top light in, both
    nets all but vanish square on, and from the side seat the sharkstooth (55° off) reads as a dark
    veil with the set dimmed behind it while the bobbinet (34°) stays nearly clear. Kept: 0.30, 0.15.
  - **Wrap** — the grazing light (channel 43) lays a bright pool on each gauze while almost none of it
    reaches the set behind (only the cone's less oblique edge leaks through): the threads take side
    light and pass little of it, which is why a gauze is lit steeply for a reveal. Kept: 0.45.
  - **Glow** — the light on the gauze's back (44) shows as a soft luminous patch, dimmer than a front
    light makes, with its beam through the holes beyond: a back-lit gauze, and the reason designers
    keep light off a gauze's back. Kept: 0.18.
  - **τ** — front lit, the muslin is the day; front out and the floods behind at 90 of 255, only the
    night's openings come through, each in the front's dye — a warm yellow moon where the sun is
    painted, pale windows, bluish stars. At full the floods, 2.8 m behind, blow the openings to white:
    exposure, not τ. Kept: 0.45.
  - **Cut cloth** — the back lights' shafts come through the leaves' holes and stop at the leaves,
    and the floor is dappled; front lit, the paint reads with its holes' shadows on the serge behind.
    The dappling is blocky at a rake, the 256 px mask over 9.6 m (D12), not an estimate.

  The values stand until a desk says otherwise: `FU-MANUAL-SCRIM-ESTIMATES` in
  `../../docs/plans/manual-validation.md` is the check, on a real GPU, in Safari and on the iPad.

### Haze degrades before frame rate

The raymarched beam volumes are the costliest thing drawn per pixel and the least essential — a gobo
through fewer march steps is grainier, not wrong — and since session 6 **every** beam marches
(§"Fixture bodies"), so `HazeGovernorProbe` (in `Stage3D`) feeds
`scene/hazeGovernor.ts` the time between frames of a **continuous run** (a frame counts only when the
frame before asked for it from inside the loop, R3F's `internal.frames > 1`; on demand, the gap is
otherwise how long nothing moved). A run averaging over 28 ms steps the march down a tier (step
scale 1 → 0.66 → 0.42 → 0.25); one under 19 ms for three seconds takes a tier back; 24 frames hold a
tier before it may move. Each run is judged on its own frames: when one ends the governor drops
what it measured (`endRun`), so the recovery clock never counts through idle time and a new run
never steps on the last one's average; the tier itself is kept. A gap over a second is a pause, not
a frame — deliberately far above any frame worth governing, because a software renderer at ~700 ms
a frame is exactly the case the rule is for. The light budget is the viewer's and never touched by
it. The container carries `data-haze-tier`, and the canvas's stats store the same tier for the
Performance tab (*Haze full*, or the share of march steps left).

The View menu's **Haze** is how far the air shows the beams, per window: **Off**, **Stage** (the
default) or **Everywhere**. Off does not draw the volume mesh at all, rather than marching it to
nothing. Stage keeps the haze upstage of the most downstage shown proscenium, along its own turn, or
of the stage's downstage edge where none is modelled (`hazeClipFor` in `scene/stageSurfaces.ts`): a
front-of-house beam is otherwise a cone through the whole house, and the house is where the
audience-side camera looks through to see the stage. The plane is read from the stored elements, so
hiding Venue does not move it, and reaches the shader as one more chord clamp (`uHazeClip`) beside
the floor and the wall, so every march step lands in the haze that is drawn. A canvas that draws no
scene, or only a subset of it (the Positions plan's drapes and Set pieces, `sceneSubset`), is never
clipped. A window that stored the old on/off reads `false` as
Off and anything else as Stage.

The haze *level* is still `washConfig.ts`'s constant. The plan wanted it to follow the hazer's DMX,
but nothing in a rig says which fixture is the hazer (the Commemoration Hall's is a generic dimmer),
so that waits for a typed identity (`FU-STAGE-HAZE-FOLLOWS-HAZER`).

### Frame-rate readout

The View popover (stage-view menu plan D1, D5; `StageViewMenu.tsx`) has two tabs: **View** is what
this window sees and **Performance** what it costs. Performance leads with a live block — frames a
second and ms a frame, the lights packed of lit, the haze tier — then the machine's light budget,
gobos and box shadows, then Test recovery. Each group says whose it is, *this window* or *this
machine*. The block reads a **stats store** (`scene/stageStats.ts`) that the Stage route creates and
hands to its canvas and its menu, one per canvas, so the Positions plan's canvas never mixes in its
numbers. Three writers feed it: `FrameRateProbe`, the emitters' flush (the light counts, beside
`data-lights`) and the governor's tier (beside `data-haze-tier`).

The **readout** is the same number over the canvas: a chip in the bottom-left corner, one row above
the section HUD's cursor strip on a section in Edit, off by default and per window
(`sessionStorage stage.frameRate`, not announced: each window draws its own canvas at its own rate).
Clicking it opens the popover on Performance. `scene/frameRate.ts` is the arithmetic, pure: fps
counts the frames drawn in the trailing second; ms is the median gap between the frames less than a
second before the last one, so a run after an idle spell is judged on its own frames; the chip turns
amber past 28 ms (the governor's `SLOW_FRAME_MS`) and reads *idle* after a second with no frame. It
counts what is drawn, not what it costs: a light scene on a 60 Hz display reads 16.7 ms however
little the GPU did. GPU timing is not portable (Safari has none), and a setting's per-pixel cost
stays the occlusion bench's job.

**It never asks for a frame.** A readout that invalidated would keep the demand canvas drawing
forever and measure itself. `FrameRateProbe` (`FrameRateReadout.tsx`) runs beside
`HazeGovernorProbe` at priority 2, after the frame has rendered, and writes the reading to the store
at most four times a second. The chip paints its own DOM node from the store's listener, so no React
render is involved. A `setTimeout` flips it to idle, so a still stage stays still with the readout
on, and a hidden tab reads idle when it is shown again. The route never subscribes to the store, or
its re-render would hand the canvas new props. `FrameRateReadout.test.tsx` drives R3F's real demand
loop through a stubbed animation-frame queue and fails if the readout asks for a frame. The chip is
hidden while the context is lost (the paused card owns the canvas). A `render_view` capture neither
mounts it nor feeds the store.

### Regions hang down from `centerZ`

`centerZ` is a region's **top surface** — the deck — which is what the backend
(`models/stageRegions.kt`), the MCP schema and the aim tool always meant. The frontend drew the box
*up* from it, so project 15's "Main stage" (top at 0, 0.95 m thick) stood 0.95 m proud of the deck
and pools landed on the wrong surface. Every reader agrees now: `StageRegionMeshes`,
`computeRegionGeometry` (the emitters' OBBs), `worldCornersFor` (a section's outline and both
handle sets), and the height handles on the orbit camera (`RegionEditHandles`) and on the Front and
Side sections (`edit/SectionEditHandles.tsx`) — dragging the top moves `centerZ` and keeps the
floor, dragging the floor changes only `heightM`. The orbit camera's rotation handles sit on the
deck, where a deck at 0 keeps them above the stage floor. A region placed by a click
(`routes/Stage.tsx`) stands on the clicked height — `centerZ` is the click plus its height — and a
section's bounds reach down to the lowest region floor (`sceneBoundsLighting`). Regions authored while the frontend read `centerZ` as the floor now
draw one thickness lower; they are re-set on the desk, not migrated (the plan's P5).

### Lenses and housings

Every lens was a sphere at `0.5 + 0.5 × brightness` opacity, so a lamp at dimmer zero was half-lit in
its full hue and bloomed. `lensColour` (`bodies/palette.ts`, `paintLens` until session 6) makes a
lens dark glass at level 0 and the hue at level 1, never brighter than its level — every cell of
every body goes through it. Since session 6 a lens is a flat disc or segment on the barrel's face,
one instance per cell, and housings, yokes and hangers are matt near-black **lit by the surface
shader** like any surface, with a fill of their own (`HOUSING_FILL`) so the rig reads against a dark
room — raised with the room's when work lights are on (§"Light lands through one surface shader").
A lens mixes from dark glass to its hue in display space on `level^0.6`, and nothing glows: there
is no bloom. **Selection is the housing alone**, as the prototype has it: a selected fixture's
housing turns the desk's blue (`HOUSING_ACTIVE_COLOR`, its brighter fill folded into the instance
tint) and its label the same blue chip; there is no ring, no outline and no change to any beam, which
always shows true output. Hover lights a body only while editing; in view mode it changes the cursor.

**Bodies · By colour** (tables-colours plan D12, `scene/bodyColours.ts`) tints each housing in its
fixture's colour: `TAG_HOUSING_COLORS` in `bodies/palette.ts`, each key's dark `--tag-<key>` (the
canvas is dark in either theme; `palette.test.ts` reads `index.css` to pin them) at
`TAG_HOUSING_ALBEDO`, lit by the surface shader like the plain housing. Selection outranks it: a
selected body is the blue whatever its colour, and that albedo keeps every tint, white included,
dimmer than the selected blue (`palette.test.ts`), so a selection still reads first. It is a window's view option, off by default,
announced and set from a Screens row like the work lights, and a `render_view` capture draws plain.

**Written on change, never per frame.** `FixtureModel` hands its slot a colour key (`setTag`, an
effect on the key, so a patch refetch writes nothing), the selection as before (`setActive`), and
`StageBodies` the option (`setByColour`, a layout effect, so a rebuilt handle has it before the
bodies' own effects run). The handle keeps each slot's three inputs and the tint it last painted,
and calls `setColorAt` only when they resolve to another tint: one write per housing instance on a
recolour, every coloured slot once on a switch, none on an idle frame (`StageBodies.test.ts` counts
them). The billboard glyphs take the tint through one more per-instance attribute beside `aActive`:
`aTag`, 0 for none, else 1 + the colour's index into a `uTag[10]` uniform of the ten tints lit by
`litByFill`, read in the vertex stage (where indexing a uniform array is always allowed) and rewritten
with the work lights. **A fixture's label carries its colour's swatch** whether the bodies are plain
or not: a span before the text, rewritten only when the colour or the text moves.

### The label layer

Labels were a drei `<Html>` each — a React root and a `backdrop-blur` per label, sixty-odd over the
canvas. `StageLabel` now renders an empty anchor group and registers it with a `StageLabelStore`
(`stageLabels.ts`), which owns one plain `<div>` per label in a single layer over the canvas.
`StageLabelDriver` lays them out once per rendered frame: project each anchor, place greedily by rank
— hovered or selected first, then positions (rigging and regions), then fixtures — and hide whatever
collides, with a couple of pixels' gap. Five rules:

- **The mode is the store's, not the call sites'.** *Positions* (the default) shows the rigging,
  the regions while editing (a region draws no label outside Edit), and a fixture only while hovered
  or selected; *All fixtures* every fixture that fits;
  *None* nothing at all — not even the selection, unlike the prototype. So `FixtureModel`,
  `RiggingMeshes` and `StageRegionMeshes` mount their label unconditionally and say only its `kind`
  and whether it is `emphasised`.
- **A label is registered once per store** and restyled in place on a rename or a hover; tearing the
  `<div>` down on every hover was the churn the layer exists to avoid.
- **The flag was a boolean.** `StageViewFlags.labels` is a `StageLabelMode` now, and a desk's stored
  `true` / `false` reads as *Positions* / *None* (`toStageLabelMode`).
- **The mode is the window's**, with the Show toggles (stage-view menu plan D3): `useStageView`
  keeps them in `sessionStorage stage.viewFlags`, not announced, so the hall screen can show no
  labels while the desk screen shows them all. They were one value per browser
  (`localStorage stageViewFlags`). A window with nothing of its own reads that key once as its seed,
  field by field over the defaults, and never writes or deletes it, so a build rolled back finds it
  as it was.
- **A label behind scenery is hidden.** Once a label has found room, the sight line from the eye to
  its anchor — along the view from the camera's plane on a section — is cast against the colliders
  beams stop at (`sightBlocked` in `scene/beamReach.ts`, given them by `setOccluders`), and a hit
  hides it, leaving its room to the next. Two exceptions. A label is never hidden by a box its anchor
  sits within `LABEL_CLEAR_M` (15 cm) of, which is a region's label on its own deck. And a
  single-sided surface (`Collider.face`: a room's faces, the stage box's floor and back wall) hides
  only when the line meets its face from the front, so from an orbit outside the room the near wall
  hides nothing, as it draws nothing; the catch floor, which is light alone, hides nothing at all
  (`sight: false`). The test runs last, on labels that would be
  placed: on the Commemoration Hall, 61 colliders and every fixture labelled, the layout went from
  0.025 to 0.074 ms a frame on the desk Mac.

**The layer also projects points that are not labels** (scenery-programmer plan session 4). A
`StageAnchorTracker` (`labelStore.track(point)`) is a point in three.js world space the layout
projects on every frame it draws, through the same camera and projection a label's anchor goes through (`projectToScreen`),
into px from the canvas's top-left — before the labels, and whatever the label mode, *None*
included. Given the half-extents of a box round the point it also projects the box's eight corners
into a screen box, clamped to the canvas, corners behind the eye left out. It is how the Stage
popover follows its piece (§"Scenery that moves with the show"): the popover's anchor is a **virtual
element** whose box is that screen box on the page (the layer's container rect plus the tracker's
px), so the popover sits beside the piece rather than over its middle, and `EditorSurface`'s
`followAnchor` has floating-ui re-place it every animation frame, so it moves with the piece as the
camera orbits or the piece flies. A
point behind the eye keeps the last place it was seen rather than taking the mirrored one, and
`track` asks for a frame, since on the `demand` loop nothing else would lay the point out until
something moved. A frame the layout does not draw moves nothing, which is exactly right: a still
stage has a still popover. `stageLabels.test.ts` pins the projection for a moved and an orthographic
camera, a tracked point through the layout, and a tracked box's screen box.

### A quiet stage: no chrome, regions and bars as the real things

The stage box's wireframe, the XYZ arrows and the *FOH* / *upstage* floor text are gone; the grid
stays as Edit's measure. **Regions** are data — the playing surface, an aim target and a beam
receiver (D5) — so outside Edit a region is only a plain lit deck, drawn only where no platform links
to it; a linked platform draws its own deck and finish. In Edit a region gains a faint outline and its
name and takes a click. **Rigging is drawn by kind** (`riggingShape.ts`): a bar, pipe or boom is a
48 mm tube in `#50565e`, a truss four such chords, and a ledge, floor stand or other mount nothing
outside Edit (a faint guide inside it, so it can still be picked); a thin tube is picked through an
invisible box round it.

**Neither moves by dragging it** on the orbit or eye camera: a drag that starts on a region or a bar
always turns the camera, and a click selects it. They move by their handles — the region's centre
puck (`RegionEditHandles`) and the bar's middle cube (`RiggingEndpointHandles`), beside the corner,
height, turn and end handles. On a section a *selected* object still drags by its body, and a drag
that starts on an unselected one pans (`useSectionPress`'s `onDragInstead`), so a stage-wide region
never stands between the operator and the view.

## Cameras and viewpoints

Session 1 of the stage-view plan gave the one scene five cameras and put the plan in the overview
panel. `Stage.dc.html` and `Positions.dc.html` are the layout authority; the record's §4 "One camera,
which forgets" and §5 "Both 2D surfaces lose to label density" are the why.

### Five cameras, one scene

`StageCameraRig` (in `Stage3D`'s canvas) mounts one of three rigs for the window's viewpoint:

- **Orbit** — a perspective camera under drei's `OrbitControls`, as before.
- **Eye** — a person standing somewhere. Drag turns the head, grabbing the scene as a panorama
  does; scroll narrows or widens the lens rather than walking. It starts where the orbit camera
  stands, looking where it looks — so *orbit there, then look around* is the gesture until session
  2's saved points and seats. Pitch stops at ±85°, the lens at 15–90°.
- **Plan · Front · Side** — orthographic sections under `OrbitControls` with rotation off. Their
  screen axes are exactly `lib/stageProjection.ts`'s `h` and `v` (`sectionHits.test.ts` pins all
  three), which is what lets the section edit layer work in the projection's metres: Plan has
  upstage at the top, Front has +X to the right, Side looks from +X (audience right, stage left) with
  the house on the left.

Four rules:

- **A section's camera stands on its section plane.** `orthoSection` (`stageCameras.ts`) puts the
  camera just outside the scene's bounds on its own side, with a near plane of a centimetre. What
  lies between the section and the camera is nothing by construction, and anything beyond the
  plane on the camera's side is clipped. The bounds are the stage, every rigging's reach, every
  region (hanging **down** from `centerZ`) and every placed fixture, so today nothing of the rig is
  cut. Session 3's venue is what the planes will cut through — the ceiling in plan, the balcony in
  front, the stage-left wall in side.
- **A section refits itself until the operator moves it** — to the canvas as it resizes, and to the
  rig (and on the Plan the room) as their lists arrive — and then it is theirs. *Frame* slides it **within** the plane, so framing
  never changes what is cut.
- **The Plan is fitted to the room as well as the rig** (venue-visit plan S13): its centre and size
  take in the drawn rooms' own footprint (`orthoSection`'s `room`, `planAim.ts`'s `roomFootprint` —
  each `ROOM`'s turned `widthM × depthM`, not the padded collider bounds `beyond` is), so the house
  and the walls are on the Plan to be clicked. Only the fit moves: the plane stays the rig's, and
  Front and Side are fitted to the rig as before. It follows what the canvas draws: turning the
  Venue layer off refits an unmoved Plan to the rig, the Positions panel's plan (drapes and the Set
  only) has no room and fits the rig, and a `render_view` of the Plan frames the room as the Stage
  view does. A hall bigger than its stage draws the rig smaller when the Plan first opens, Edit
  included.
- **Each camera is a plain three.js object made the default through the store**, not drei's
  `<PerspectiveCamera makeDefault>`. drei's orthographic camera allocates a render target for a
  feature this never uses, and R3F sizes a default camera only on the *next* resize, so
  `useDefaultCamera` fits the frustum itself when it swaps one in.

The volumetric beam shader built each pixel's ray from `cameraPosition`, which fans out like a
perspective camera's. Under an orthographic camera the rays are parallel: the shader reads
`isOrthographic` (three's built-in uniform) and casts along the camera's forward axis from the
camera plane, so an ortho view draws the same haze as orbit, and `t >= 0` is the section's cut. The
beam shell's rim and the pixel strip's glow take the same flag: under ortho their view vector is the
constant view axis. The label layer projects every anchor through whatever the default camera is,
and casts its sight lines the same way: from the eye, or along the view from the camera plane on a
section.

### The viewpoint is the window's, and the pose is kept

`lib/stageViewpoint.ts` holds the viewpoint — a camera, `orbit | eye | plan | front | side`, or
since session 2 a saved view's uuid (below) — in **`sessionStorage`** — per tab, `lib/immersive.ts`'s reason: the hall screen sits on Front all night
while the desk screen orbits. It replaced the `stageViewMode` key in `localStorage`, one value per
profile. It rides `windows.viewOptions` as `viewpoint` under the new **Stage** entry in
`lib/windowViews.ts` (Stage is a window view but not a live view — no immersive), so the Screens row
draws a *Viewpoint* picker over the cameras, saved views and seats (a segment over the five cameras
until session 2) and sets it on another window. A Screens row's
*Copy link* carries `viewpoint=`, which the Stage route applies on arrival and strips. The toggle in
the route's header is the camera segment, and the **viewpoint picker** beside it lists the built-ins
and *Frame the selection*; session 2 added saved views and seats (below).

`lib/stageCameraPoses.ts` keeps the orbit pose (and the eye's, while on Eye) in `sessionStorage`,
written as the camera moves (at most every 150 ms, and once more on unmount) and read on mount — so
a route change, a reload and the context-loss *Restore* all land where the camera was left. Moving
*into* Eye from another camera forgets the eye's pose, so it seeds afresh from the orbit camera; a
remount already on Eye keeps it. The seed reads the orbit pose **noted in memory on every move**
(`noteOrbitPose`), not storage: the eye's seed is read in the render that mounts it, before the
orbit rig's unmount has flushed its pending write, so storage can be a move behind. An embedded camera (the Positions panel's plan) passes
`persistCamera={false}` and never touches the Stage view's.

### Aiming on the Plan

Venue-visit plan S13. A click on the Plan aims the selected moving heads there: the desk solves pan and
tilt from the point (`POST /programmer/aim`, lighting7 `docs/fixtures-engineering.md` §"Aiming a head
at a point"), as *Aim at point* always has; this side only says where the point is.

- **It is an armed mode.** *Aim on the plan* — in the fixture sheet's *Aim…* popover and the docked
  aim panel — puts the window on the Plan and arms it (`Stage.tsx`'s `planAimArmed`). While armed,
  `PlanAimLayer` is DOM over the canvas, as the section edit layer is, and owns the pointer: a click
  is a point, a drag pans, the wheel zooms, and nothing reaches the fixture click, the scenery
  popover or the camera's controls; a second finger makes the press a pinch, never a point. Unarmed,
  every click is what it was, and *Sit in a seat…* is withheld while armed. Esc (taken on the
  document after any open popover's, so a held record stays in the hand), *Done*, another camera,
  Edit, a selection with nothing aimable or a change of project disarms it. It is a view-mode
  gesture on the live project at tablet width and up, where the aim panel docks; the phone keeps the
  popover's typed point.
- **The click is a point in the Plan's metres.** The Plan reports where it looks to the same
  `SectionViewStore` the edit layer reads (`onSectionView` is wired while aiming as well as while
  editing), and the layer resolves a pointer from the canvas's live centre (`offsetToSection`), then
  `planPointOf` — X is `h`, Y is `−v`. `PlanAimLayer.test.tsx` pins the mapping, a point far off
  the rig, the pan and the zoom.
- **The height is the controls'.** *Head height* (the default) is 1.7 m above the top of the region
  under the click — the highest where regions overlap, `regionUnder` over the section editor's own
  outline test — or, off every region, above the deck on the stage's footprint and the house floor
  off it (`floorUnder`, the lowest shown room's `positionZ`, the confetti's floor); *At Z* is the
  typed Z, and typing a Z chooses it. Seating rake is not read. The point lands in the X, Y and Z
  fields, which stay the numeric entry for a point off the drawing, and Enter in one aims.
- **One aim in flight.** Clicks come faster than the desk answers, so the controls send one request
  at a time and only the newest click waits; an answer is shown only when nothing newer is waiting.
- **The aim panel docks for one head too while armed**: the fixture sheet's popover would close at
  the first click on the canvas, so it hands what it held (point, region, height) to the docked
  panel as its seed. *Done* gives the sheet back. A ring marks the last point sent, and the desk's
  skips read one line per reason (`skipsByReason`, `AimSkips`), in every host.
- **Several heads**: a ⇧-click on a fixture adds it to the view's selection and a ⌘-click toggles it
  (`selectionIntentFor`, the sections' rule), which is how a view-mode selection holds several movers
  for the docked aim panel.

### Saved views and seats (session 2)

A viewpoint can also be a **saved view** — a `stage_viewpoints` row, by its uuid, in the same
`viewpoint` key and the same `sessionStorage` slot. `isStageViewpoint` accepts a camera or a uuid, so
`applyStageViewOptions`, `consumeLaunchStageOptions` and the stored value all take one whether or not
this window has fetched the row yet (a reload, or a view another window names). A name that is
neither is still ignored. `components/stage3d/savedViewpoints.ts` is the pure half:

- **An `ORBIT` row lands the orbit camera** at its eye, circling its target; **an `EYE` row lands the
  eye** where it stands, facing its target, through its lens; **a `SEAT` row lands the eye at the
  seat's seated eye** (`lib/stageSeats.ts`, the backend's seat maths — 1.15 m up, 5 cm back), facing
  its target or the stage's centre line when it has none. So the three-way camera split of session 1
  holds: a saved view draws through the orbit or the eye rig, never a camera of its own.
- **Landing is once per pick, not per mount.** The rig is keyed by *camera*, and it lands a saved
  view when the window has not already landed on it — `lib/stageViewpoint.ts`'s **landed marker**
  (`stage.landedViewpoint`, per tab), which the rig writes once it has landed and a pick clears. So a
  remount (a route change, *Restore*, a reload) keeps wherever the operator has looked since, and
  picking the view again — even the one already current — lands it afresh. Two saved orbit views in
  a row move the mounted rig rather than remount it. Every landing moves the camera imperatively and
  invalidates.
- **Moving into Eye from a saved eye or seat view keeps the pose** — you are already standing there;
  from a saved orbit view, or any camera but the eye, it forgets it and seeds from the orbit camera,
  as session 1 did. Which camera a uuid draws through is noted from the rows
  (`noteSavedViewpointCameras`), falling back to the landed marker until they arrive.
- **A view that cannot be landed** — its seating deleted or reshaped so the seat is gone — is listed
  disabled (*seat gone*) in both pickers, and a window sitting on one keeps its camera where it was.

**The picker** (`StageViewpointPicker`, `Stage.dc.html` §4) lists the built-ins, then *Saved views*,
then *Seats*, *Frame the selection* and ***Save this view…***. Saving reads the live pose
(`readOrbitPose`, and `readEyePose`, which now prefers a pose noted in memory as the eye moves, for
the orbit's reason) and builds the row with `viewpointFromCamera`: the orbit saves an `ORBIT` view, the
eye an `EYE` view — or, sitting in a seat view, a `SEAT` view of the same seat with the head turned
where it now is, so it keeps following the seat. A section cannot be saved. The window moves onto the
new view, which is what announces it.

**Sit in a seat…** (session 3; the picker's item, or S — Escape cancels) arms a pick on the seating:
the seating mesh takes the pointer while armed, the seat under it is tinted and named (*Sit in row F,
seat 6*), and a click lands the Eye rig at that seat's seated eye facing the stage. Arming turns the
window's Seating layer on, since a pick needs seats to click. **An unsaved seat is a viewpoint of its
own, in the same key**: `seat:<seating uuid>:<seat id>` (`seatViewpointRef`, `parseSeatViewpointRef`),
in the same `sessionStorage` slot and announced as `viewpoint` like any other — no new top-level
announce key, which the desk's bare Json would drop. It lands through the same landed marker as a
saved view, the trigger reads *Row F, seat 6* with an *unsaved* caption, and the Screens row's picker
lists it as unsaved. *Save this view…* from there saves a `SEAT` row (`viewpointFromCamera` already
built one from a seat), and the window moves onto the new row. A seat whose seating has gone is
dropped once the scene has loaded, as a deleted saved view is. While the window sits in an unsaved
seat, the header's picker lists it first under *Seats*, marked *unsaved*, as the Screens row's does.

**A seat that sees a gauze as solid says so** (scrim plan session 6, D13;
`components/stage3d/seatScrimHint.ts`). When a seat sees a shown scrim at below half of its head-on
open (`SCRIM_HINT_RATIO`), its row in the picker carries an amber line under its name — *Forest gauze
reads near-solid from F6 (open 12 %)*, with *· 1 more* where another scrim crosses the line too and
every one named on the row's hover — and so does the canvas caption while the window sits in it, on a
line of its own. The route computes it, outside the canvas: `shownScrims` lays the desk's **live**
scenery (`useLiveScenery`) over the stored elements, landed, and builds each shown drape through the
builders, so a drawn traveller is read at its live `open` with its halves' gather; `seatScrimHint`
then reads each net part from the seat's seated eye (`seatEyeOf`, the point a `SEAT` view lands) at
its centre and four corners, through `scrimOpen.ts`'s one `scrimShare` — `open(θ)^gather`, θ from the
cloth's normal — against the same net's head-on share through the same gather. Four rules:

- **Nets only.** A part is a scrim where its light is an `angle` transmit (sharkstooth, bobbinet);
  muslin is opaque to the eye and a cut cloth's holes are holes, so neither ever flags.
- **Shown only.** A hidden drape, one its `visible` state switches off — the live scenery's included —
  and one **flown out**, its live base at the stored trim `trimsOf` calls its out, is not read; part
  of the way in, it is read where it hangs.
- **The worst point, the worst scrim.** A scrim's reading is its worst of the five points, because a
  reveal plays across the whole cloth and a gauze that reads solid over its far end from a side seat
  fails there for that seat — which a centre-only reading, the point a seat looks at most squarely,
  would never see. The hint names the scrim furthest below its own head-on and counts the others,
  rather than the nearest: the nearest gauze can read fine while a deeper one, seen more obliquely,
  is the one that fails.
- **No occlusion.** A point hidden from the seat by the proscenium or another piece is still read; the
  hint is a warning about the cloth, not a render.

A net hanging flat crosses the line where a point is 62.5° off its normal for sharkstooth and 75° for
bobbinet, so a centre seat a few rows back reads a gauze fine and the end of a near row may not; a
drawn net's gathered halves cross it sooner, since `(open(θ)/open(0))^gather` falls with every layer —
a traveller drawn fully open (each half six layers deep) flags from about 37° for sharkstooth and
51° for bobbinet.

**The Screens row's Viewpoint is a picker now** (`Screens.dc.html` §1): `lib/windowViews.ts`'s
`STAGE_VIEWPOINT_OPTION` is a `picker` kind, and the control is `StageViewpointRowPicker` — the Stage
view's own, handed to the sheet by `Layout` through `ScreensSheet`'s `controls` and loaded lazily, so
the sheet never imports the Stage view (it never learns the word) and nothing loads the scene queries
until a Stage row is on screen. It lists the cameras, the target project's saved views and its seats,
and writes the value as `windows.viewOptions {viewpoint}`.

### The scene, built by kind (session 3)

**Each element kind has a builder** in `components/stage3d/scene/builders/`, one file each, replacing
`StageSceneBoxes`. A builder is pure — an element in, **parts** out (`scene/sceneParts.ts`: boxes,
quads, cylinders, discs, pleated cloth and flat cloth (`sheet`) in the element's own lighting frame, each with a finish and
whether it stops a beam) — so `builders.test.ts` pins each kind without a canvas, and one renderer
(`StageSceneElements.tsx`) turns parts into meshes on the surface shader. The group is placed at the
element's origin — its base, a platform's top, a flown piece's trim — and turned by its yaw.

- **Room**: inward-facing quads — floor, ceiling and four walls, leaving out the sides `omit` names —
  so a camera outside still sees in. The floor and ceiling take their own finishes.
- **Proscenium**: the opening centred across the wall above its sill — two piers, a sill and a head
  that stop beams — and a surround that does not.
- **Flat**: a wall with its openings cut from its stage-right end, a pier before each and a sill and
  head around it (a door has no sill); an arch is drawn square-topped.
- **Drape**: one cloth — pleated if velour, a flat `sheet` for any other fabric — or for a `DRAW`
  operation two halves gathered to their sides by the `open` state (closed when unstated), each
  hanging from its own edge; a velour half keeps its pleats, any other folds only as it gathers. A
  one-way traveller (`drawFrom: STAGE_LEFT | STAGE_RIGHT`, the element's own sides) is one cloth
  gathered towards that side instead, closed across the whole width and open to `DRAWN_GATHER` of
  it (`drawnOneWayWidth`), carrying the whole image as a dead cloth does. A cyc
  defaults pale, a net or a muslin off-white. See §"Painted cloths".
- **Platform**: the deck hangs **below** its Z, which is its top; a rail on the edge it names. A
  platform linked to a region draws its own deck all the same; the region draws no surface under it.
- **Seating**: no parts, only seats — `seatList` in `lib/stageSeats.ts`, the same seat maths the
  backend's `SeatingParams.seat` is mirrored from, so the seats drawn are exactly the seats a `SEAT`
  view can name. One `InstancedMesh` for the block; it raycasts only while a seat pick is armed.
- **Object**: a box, cylinder, shade or disc by its `shape`, or its parts for a `MODEL` (§"Model
  objects" below). **Flown** pieces stand at `trimM`. **Emissive** finishes glow at their colour.
- **`hidden` and `states.visible: false`** build nothing, for every kind.

**The View menu's Venue · Set · Seating layers** choose which elements a window draws — per window in
`sessionStorage` (`stage.sceneLayers`, `scene/sceneView.ts`), not announced; a seating element
follows **Seating** whatever its layer. The Stage route's canvas reads the whole scene (`showScene`);
the Positions plan reads it too since the scenery-programmer plan's session 4 (D16), but draws only
the **drapes and the Set layer** (`Stage3D`'s `sceneSubset`, `plansScenery` in `lib/scenery.ts`) —
the pieces that change where light lands — and not the room, the proscenium or the seats, which
would only cover the rig. Of those it follows the window's Venue · Set · Haze, as the Stage view
does, so turning Venue off hides the house tabs in the plan too; with no house drawn, its haze is
never clipped. It reads it only while open, so the collapsed panel stays as cheap as it
was (everything below `CollapsiblePanel` unmounts).

**The ortho sections cut on purpose now.** The section plane stays **rig-derived** — Front cuts at
the rig's downstage edge, so the house and its seats in front of the plane are not drawn over the
stage — but the far plane reaches the drawn venue's bounds (`orthoSection`'s `beyond`,
`sceneElementBounds`), so a room's back wall, a balcony and the upstage flats stay in the picture
behind it. The plan section cuts the ceiling away by the same rule. Rooms face inward, so a section
camera outside the hall sees in through the side it cuts.

### Model objects

**A `MODEL` object is its parts, fitted to its box** (`builders/model.ts`; the desk's vocabulary is
lighting7 `docs/fixtures-engineering.md` §"Model objects"). Each part becomes a `ScenePart` of a
shape the renderer already draws — `box`, `cylinder` — or one of three it gained for models:
`sphere` (a `SphereGeometry` scaled to an ellipsoid), `extrude` (a `Shape` with its holes through
`ExtrudeGeometry`, the outline's `(x, z)` as three's `(x, y)`, centred on y) and `lathe`
(`LatheGeometry` about three's y, its profile turned round by `outwardProfile` when written top first,
so it faces out on a single-sided material). `modelBounds` is the desk's sum to the last digit — the
corners of each part's own box turned by `Rz(yaw) · Rx(pitch) · Ry(roll)` and unioned — and
`src/test/resources/stage/modelBounds.fixture.json` pins both sides; the bounds are scaled to the
element's `widthM × depthM × heightM`, footprint centred, lowest point on the base.

**A part's turn and the fit's scale are one `PartTransform`**, a row-major 3×3 in the lighting frame
(`S · R`), and `at` is where the part's own origin lands — not its box's centre, for an outline or a
profile drawn off it. `partGeometry` **bakes** it into the vertices (`threeTransform`, `B · m · Bᵀ`
from the lighting frame to three's) after the uvs, through `BufferGeometry.applyMatrix4`, which takes
the normals by their own matrix: the surface shader takes a normal through `mat3(modelMatrix)`, so a
non-uniform scale on the mesh would have bent them. The geometry is memoised on the shape, the uvs, the
texture's mode and tile and the transform, serialised.

**Shadows are boxes**, as for every other part: `partBox(geometry, transform)` maps the part's own box's
corners and takes the box round them. A scale alone scales the skins with it; a turned part's skins
become its box's largest half-extent, because its drawn surface can lie anywhere inside that box — it
never shadows itself, and still shadows what is behind it. An outline's holes are drawn but still stop
light (its box is whole), and `shadow: false` makes a part `light: 'none'`, drawn and nothing more, so
small details need not spend colliders. `scene.test.ts`'s "holds what it draws" covers the three new
shapes; `model.test.ts` the fit, the bounds vector and a turned part's collider holding its vertices.

**A texture is a front paint on every face.** `PartFinish.texture` takes the `PAINT` path: the part's
faces all carry `aPaintFace = 1` and their uvs (`textureUvs`), the image arrives through the same
`usePaintTexture` cache as a cloth's (`variant` follows *Full detail* as a cloth's does), and alpha
below half cuts a hole in the surface, not in the shadow. `STRETCH` keeps each shape's own uvs —
the whole image on each box face, round a cylinder, sphere or lathe — except an outline's, laid over
its extent from downstage and mirrored behind. `TILE` measures uvs in the model's units, one repeat
every `tileM`: a box's and an outline's faces by the plane they lie in, round shapes along and around.
Repetition is the shader's `PAINT_TILE` define, not the texture's wrap mode: the image object is shared
with every cloth that names the same hash and stays clamped, and the fragment samples `fract(uv)` with
`textureGrad` on the unwrapped uv's derivatives, so the wrap from 1 to 0 picks no blurry mip.

### Frame the selection (F)

F — bare, never from a field; ⇧F is full screen — and the picker's item bring the selection into
view in whatever way the current camera moves: the orbit pulls in along the direction it had until
the selection's sphere fills the lens (grandMA3's *Auto*), the eye turns its head, a section slides
within its plane and zooms to fit. What it frames is the Stage view's own selection
(`framingPoints.ts`: every lantern of a fixture, a region's middle, a rigging's position), and **the
desk selection when that is empty** — so a chip pressed in Positions, the busk band or the
programmer is framed by the Stage window that pressed nothing. A group target frames its members; an
element's key is opaque on this side and frames nothing, and so does a patch the view does not draw
(`stageHidden`, infrastructure). The orbit's pull-in takes the narrower half of the lens — on a
portrait canvas the horizontal field is the tighter. O goes back to Orbit.

### Positions

`components/positions/PositionsPanel.tsx` replaced `StageOverviewPanel` and `StageMarker` behind the
header's stage toggle, on every route. The old panel placed every name by percentage in a 420 px box
with no decluttering; no labelling scheme fixes a true-scale plan of three bars a metre apart.

- **Rows are positions, upstage first**, the stage edge marked at Y = 0. `positionRows.ts` derives
  them on every render — a unit's row is its placement's rigging, the row's depth is where the
  rigging hangs, the unit's place is its world X — and stores nothing (`FU-BUSK-RIG-PLOT`'s rule).
  A paired dimmer is one chip per row with its count; a unit on no rigging goes in one
  *Free-standing* row at its units' mean depth; a rigging with nothing on it has no row.
- **A chip is the desk selection** (`setDeskSelection`): a tap selects that unit on every window,
  ⇧ or ⌘ toggles it, and a tap on the sole selected unit clears. The swatch is live colour at
  level; a unit with neither a dimmer nor a colour (a hazer, the Twin Shot) shows no level.
- **A group chip dims** the units outside it; every row keeps its place. The filter remembers the
  project it was set in, since group ids are the desk's and would match nothing in another.
- **The Plan tab is `Stage3D` on the plan section**, lazily imported (`PositionsPlan.tsx`) so
  three.js stays the Stage route's weight. A fixture clicked there sets the desk selection, and a
  click on the one fixture selected clears it, as a chip does; *Open in Stage* from the Plan tab
  opens the Stage view on Plan.
- **Closed costs nothing.** The tab and the group filter live above `CollapsiblePanel`; every query,
  channel subscription and the canvas unmount with the body.

## Rendering for `render_view`

Session 4 of the stage-view plan gave Claude eyes (D4): the MCP tool `render_view` answers a PNG of
a stage viewpoint, and since the desk cannot draw WebGL, **a desk window draws it**. The desk half —
which window, the one-shot request, the bound upload, the named errors — is lighting7
`docs/mcp-engineering.md` §"`render_view`"; this is the window's half.

**Any window, on any route.** `StageRenderHost` (`components/stageRender/`) is mounted once in
`Layout`, so a window on Busk or the Programmer is asked as readily as one on the Stage view. It
subscribes to `stageRender.request` (`api/stageRenderApi.ts`) — a frame the desk sends to the one
socket it chose, so a frame that arrives is this window's — and draws nothing of its own. While a
request is in hand it mounts `stage3d/render/StageRenderJob.tsx`, **lazily**: the job imports
`Stage3D` and with it three.js, which therefore still loads only when the Stage view, the Positions
plan or a render first needs it, never with the app shell. The outcome goes back over REST
(`store/stageRenders.ts`) with the request's token; both endpoints are silent in
`errorToastMiddleware`, because a refused answer is the model's to hear and the operator at this
window asked for nothing. One render at a time: a request arriving mid-render is answered *busy*.

**It is the Stage view's own scene, not a copy.** The job mounts `Stage3D` itself, with a `capture`
prop, and every other prop means what it does on screen:

- **The camera** comes from `resolveViewpoint` (`savedViewpoints.ts`): a camera draws through
  itself; a saved view and an unsaved seat land through `resolveSavedViewpoint` /
  `resolveSeatViewpoint`, the maths the picker lands with. `orbit` and `eye` are the poses a fresh
  window opens on (`defaultOrbitPose`, and the eye seeded from it), not any window's current pose.
- **The scene** is `showScene` with the default layers (Venue, Set and Seating on, Haze on the
  Stage), the
  default view flags **minus labels** — the label layer is DOM over the canvas, so a frame read off
  the canvas never had them — and the machine's light budget, read, not written.
- **The work lights are the request's** (stage-view menu plan D9): `render_view`'s optional
  `workLights`, off unless asked, so a capture means the room as lit. `parseStageRenderRequest`
  reads the frame's boolean as `on` / `off`, a missing one as off (a desk that predates the field)
  and anything else as a malformed frame; the job hands it to `Stage3D`, which hands it to the
  canvas's `SurfaceLightingProvider`. This window's own work lights are never read and never
  written.
- **The light** comes through the same `StageChannelSourceProvider` as the Stage view, now with a
  `source` it can be handed (the request's, not this window's) and an `onSettled` that says when a
  derived source holds what it will hold: the programmer source once it is built over the fixture
  list, Next GO once the cue on deck is known and its preview has answered
  (`useNextGoSourceState`). The Stage view draws the wire for the frame it takes to build one; a
  one-frame render waits it out.

**The capture canvas** (`CaptureCanvas.tsx`) is what `Stage3D` renders into instead of R3F's
`<Canvas>`: an R3F root (`createRoot`) on a **detached** `<canvas>` — never put on the page, so the
window's own canvas, layout and pointer are untouched — configured with its size, `dpr: 1` (the size
asked for is the picture's), `frameloop: 'never'` and a preserved drawing buffer, and drawn with
`advance` for that root alone. Two reasons it is not `<Canvas>`: `<Canvas>` sizes itself from a
`ResizeObserver` and draws on `requestAnimationFrame`, and a background tab delivers neither — this
one renders in a hidden tab, yielding between frames by `MessageChannel` rather than timers, which a
hidden tab clamps. And an on-demand frameloop would keep drawing while a live show's channels move;
this one draws exactly the frames it is told to. `flat`, no tone mapping and `antialias` are the
view's; the clear colour is the view's CSS background, which a PNG has to have drawn. Two things
`<Canvas>` does that a bare root does not, both found by rendering from a window that had never
shown the Stage view: it registers the THREE catalogue (`extend(THREE)`) as it mounts, without which
`<ambientLight>` throws in a window that has drawn no canvas yet, so the capture canvas calls it too;
and it connects an event system, so on this root `events.connected` is `false` — anything reading
it must fall back on falsy, not on `??` (the Eye rig did). A throw inside the root is caught there
(`SceneBoundary`) and ends the render with its reason at once, since nothing above a detached
canvas would hear it. **Contexts do not cross into an R3F root by themselves**: `<Canvas>` bridges every one, and the capture canvas
bridges the one the scene reads from outside it — the vis source. A scene component that starts
reading another outside context must be bridged there too, or a render silently draws its default.

**Read-only in every sense.** No DMX and no programmer write — the view in view mode writes neither.
**No travel** (§"Travel time"): `Stage3D` hands every `FixtureModel` `travel={false}` under a capture,
so a head mid-swing on the desk's own screens is drawn where the DMX says it is going.
None of this window's facts move: `StageCameraRig`'s `oneShot` lands the render's viewpoint
**unconditionally** and records nothing — no pose in `sessionStorage`, no landed marker (it was
`persist` that marked, and a render's rig is never persisted); the layers, the source and the work
lights are the render's own, not read from or written to this window's stores. The job's container sits far
offscreen, `aria-hidden` and `inert`, holding only the scene's DOM overlays, all empty.

**When it draws.** The job fetches afresh every read the scene draws from — the project, saved
views, scene elements, patches, regions, riggings, fixtures and types — with `forceRefetch`, so a
`set_scene` a moment before is in the picture and an entry that errored earlier cannot fail this
render before its own fetch has run. Then it resolves the viewpoint once (a refetch mid-render moves
the cache `Stage3D` draws from, never the camera, and never unmounts the canvas), mounts `Stage3D`,
and waits for the capture canvas to report the scene mounted — a `Suspense` boundary around it — for
the source to settle, and for every painted cloth's image and mask to have loaded or settled missing
(`paintTextures.settled()`, `sceneMasks.settled()`, §"Painted cloths"). Then four frames a task apart (the
emitters lay out and pack the light table; the next draws through the camera the viewpoint swapped
in), and `toBlob`. It gives up three seconds before the desk would, naming what never
arrived, so Claude hears *waiting for the scene to mount* rather than a bare timeout.

**Disposal.** The host unmounts the job on its outcome, before the upload goes; R3F's `unmount`
disposes the renderer and forces the context's loss — session 0's memory rule, and a second
context on an iPad is the expensive case. A context lost mid-render (`ContextLossWatcher`) ends the
render with that reason: a render has no *Restore* to offer.

Tests: `api/stageRenderApi.test.ts` (the frame, its work lights included), `savedViewpoints.test.ts` (`resolveViewpoint`),
`stageRender/StageRenderHost.test.tsx` (a request mounts one render, its outcome goes back bound to
its id and token, busy, a throwing render, and nothing toasted) and
`stage3d/render/StageRenderJob.test.tsx` (the props `Stage3D` is handed, drawing once the scene
reports in, giving up with a reason, this window's viewpoint and landed marker untouched, and the
request's work lights drawn rather than this window's).

## Editing on the sections

Session 5 of the stage-view plan (D1) moved editing on Plan, Front and Side onto the 3D scene and
deleted the SVG plot (`components/stage2d/`, about 3,100 lines). There is one renderer now: the
scene on a section is drawn by `Stage3D`, and editing there is **`edit/SectionEditLayer.tsx`**, DOM
over the canvas as the label layer is. `svgPlotRetired.test.ts` keeps the plot gone.

**The layer owns the pointer while the view edits on a section** (`sectionEditing` in `Stage3D`:
Edit on, a section camera, not a render, no seat pick armed). It hit-tests, drags, marquees, pans and
zooms in the section's own metres — `lib/stageProjection.ts`'s `{h, v}`, v screen-down — and the
scene's own gizmo, 3D handles, placement plane and grid stand down, so R3F and `OrbitControls` never
see a press there. Three pieces make that possible:

- **The section camera reports where it looks** (`StageCameraRig`'s `onSectionView`): after every
  frame drawn, its centre in the section's metres, its zoom (pixels a metre) and the canvas's size,
  into a small store (`edit/sectionView.ts`). A section's screen axes are the projection's `h` and
  `v` exactly, so nothing more is needed; `sectionHits.test.ts` pins that for all three cameras.
  The canvas draws on demand, so **the rig asks for a frame when a listener arrives** — Edit turned
  on over a still stage draws nothing new, and without it the layer would wait, blank, for a fader —
  and `Stage3D` clears the store when editing stops or the section changes, so a layer never
  hit-tests against another camera's view.
- **A pointer is resolved from the canvas's live centre** (`offsetToSection`), never its top-left
  and the reported size. The camera keeps its centre and zoom as the canvas resizes, but the report
  lags a frame or two — and arming `+ Scenery` folds the side panel away, widening the canvas at the
  very moment of the click that places. Resolving against the reported width put that click 180 px
  off; the SVG's viewBox is `xMidYMid meet` for the same reason, so the chrome stays on the scene
  through the lag.
- **The camera takes pan, zoom and fit from the layer** (`StageCameraHandle.section`): a pan slides
  the camera and its target within the section plane, a zoom keeps the point under the pointer
  still, and both mark the section moved so it stops refitting — the rule a section's own controls
  already kept. Neither moves along the view axis, so editing never changes what a section cuts.

**What a press lands on** (`edit/sectionHits.ts`, pure and node-tested): a fixture within 12 px (a
lantern pressing as its fixture; a variable-length run along its whole span), over a bar within 7 px
(or half its thickness), over the **areas** — regions and scenery — where the **smallest outline
under the pointer wins**, so a prop on a deck is the prop and the deck beside it is the deck; a tie
goes to the region. A `ROOM` is never pressed on the canvas (it is the whole hall, and a press
anywhere would take it); it is picked from the editor's list. The plot used paint order for the
areas, which let a region hide everything standing on it.

**A drag settles exactly once, however it ends** (`useSectionDrag`). Its moves write the RTK cache
and only the settle writes the desk or rolls back, so the layer unmounting mid-drag (a section
left, Edit turned off, the context lost) settles it where it had got to, and so does a second
pointer starting a drag before the first lifts. *Sit in a seat…* is not offered while editing on a
section (`canSit`), for the same reason the SVG plot withheld it: the pick needs the pointer the
layer holds.

**Scenery on a section** is selected and dragged like a region — body drag once selected, guides and
grid snap, out-of-plane preserved — and written per frame to the RTK cache (`writeElementPlacement`)
so the builders redraw it as it moves — `sceneBuilds` keeps each element's build while the list
holds the same object (`SceneBuildCache`), so only the dragged piece is rebuilt — then `PUT` once on
release and rolled back if refused. A flown
piece with a trim slides across only in an elevation, since its Z is not where it is drawn. The
layer draws the selected element's outline, which the scene has no highlight for. Resize and yaw
handles for scenery are not built; the element form takes the numbers.

**Edit chrome never reaches a render.** The layer is `Stage3D`'s DOM outside the canvas, mounted only
while `capture` is null; the section camera's report is only wired while editing on screen; a
render's root has no event system (`events.connected` is `false` there), and nothing edit-only reads
it. `render_view` of a section drawn from a window that is editing on one draws the scene and no
grid, handles or guides.

### Parity with the SVG plot

The SVG view's gestures as they stood at the start of session 5 (plan §10), and where each lives now.
Route-level gestures were always renderer-blind; they are listed because the claim is the whole
list.

| SVG plot (`Stage2DView` and friends) | On the sections now | Plan | Front / Side |
|---|---|---|---|
| Background drag pans (4 px threshold), middle button too | the layer, through `section.panBy` | ✓ | ✓ |
| Wheel zooms about the pointer | a native non-passive listener, `section.zoomAt` | ✓ | ✓ |
| HUD: axis legend, cursor read-out, snap step, zoom − / + / fit, edge-on notice | `edit/SectionHud.tsx` | ✓ | ✓ |
| Snap-step grid (minor lines dropped under 6 px, major every 5, datum axes) | `edit/SectionGrid.tsx` over the canvas | ✓ | ✓ |
| Click selects; ⇧ adds, ⌘ toggles; click on nothing clears | the layer, `selectionIntentFor` | ✓ | ✓ |
| ⇧ / ⌘ + drag on empty space marquees fixtures (lanterns select their fixture; ⌘ adds) | `marqueeHits`, `sel.selectMany` | ✓ | ✓ |
| Drag a selected free fixture: in-plane, out-of-plane axis kept, guides then grid | `fixtureDrag` | ✓ | ✓ |
| Drop a free fixture on a bar within 12 px: hung on it, the bar lit green | `riggingUnderPoint`, `dropOntoRigging` | ✓ | ✓ |
| Drag a hung fixture: slides along its bar, snapped in bar metres, clamped to its ends; refused edge-on | `localXAlongBar` | ✓ | ✓ |
| A lantern is never dragged | `dragFor` | ✓ | ✓ |
| Drag a selected region / bar (rigid; pitch kept); bar refused edge-on | `regionDrag`, `riggingDrag` | ✓ | ✓ |
| Region corner resize (opposite corner pinned) and yaw handles, 15° snap | `RegionSectionHandles` | ✓ | — |
| Region top / floor height handles (top keeps the floor), vertical only | `RegionSectionHandles` | — | ✓ |
| Bar endpoint handles (other end pinned); hidden edge-on | `RiggingSectionHandles` | ✓ | ✓ |
| Alignment guides drawn while snapped | `AlignmentGuides` | ✓ | ✓ |
| Armed `+ Region` / `+ Rigging` / tray click places, snapped, the unseen axis from `placementDefault` | the layer's click | ✓ | ✓ |
| Unplaced tray: arm (⇧/⌘ extends), Select all, Hang all on truss…, fanned along X by the step | `edit/UnplacedTray.tsx`, on the sections | ✓ | ✓ |
| Arrow nudge by the step (⇧ ×10), coalesced, along a bar for a hung fixture | `edit/useStageNudge.ts`, the section's axes | ✓ | ✓ |
| ⌫ removes from stage, ⌘D duplicates, Esc cancels placing | the route | ✓ | ✓ |
| Bulk panel for a multi-selection (align, distribute, hang, set depth, mirror) | `edit/StageBulkPanel.tsx` | ✓ | ✓ |
| ⇧ held suspends snapping; the Snap toggle and step | `edit/useSnapGrid.ts` | ✓ | ✓ |
| Shortcut list | `edit/StageShortcutsPopover.tsx` | ✓ | ✓ |
| View flags hide regions, rigging, fixtures (and their presses) | the scene, and `SectionScene` | ✓ | ✓ |

Not carried over, on purpose: the plot's own fixture shapes, colours and label declutter (the scene
and the label layer draw those), and its stage-envelope rectangle (the stage's floor and walls are it).
Session 5 also made **a click on nothing clear the selection in view mode** too, on every camera
(`handlePointerMissed`), which the record listed as noticed on the way.

### `+ Scenery` and the element form

The Edit header's `+ Scenery` (`Edit.dc.html` §1) lists the seven kinds plus tabs and a flown piece
(`edit/sceneryKinds.ts`): each is armed and placed with a click like a region, with sizes to start
from, and opens **`EditSceneElementForm`** (`components/stage/`) in the `StageEditorPanel`, beside
the region's and the rigging's forms. The editor's list gains a *Scenery* section, the only way to
pick a room. The form draws the kind's `params` fields and saves one partial `PUT`, `params` whole
(`elementDraft.ts`); it checks nothing but a name. The desk checks it, through the
`validateStageElement` `set_scene` uses: a 400 lists every problem, and `elementProblems.ts` files
each beside the field it leads with (`params.openings[1]` under that opening), or the first it
names, or at the top — none is dropped. A reshaped seating that seat views sit in is a 409 the form
asks about (*Save anyway* forces). *Moves with* lists what moves the piece and opens each owner's own
editor (§"Scenery that moves with the show"), and a piece that travels takes its `travelS` beside
its base states. The three element endpoints are in `SILENT_ENDPOINTS`, so the route's placement and drag toast their own
failures. The design record's two builders (*Proscenium hall from measurements…*, *Ask Claude*) are
not built: the template is `set_scene`'s over MCP.

## Fixture bodies

Session 6 of the stage-view plan replaced the eight kind bodies (`stage3d/fixtureBodies/`, deleted)
with parametric **archetypes** built from parts, gave every coloured element its own lens and beam,
started every beam at its **aperture**, and shaped pool and haze with one **beam mask**. The design
is the record's §"Fixture bodies and the lantern library", items 1–3, 8, 9, 11 and 12; the
prototype proved the maths and is not the code.

### The archetype: the lantern, the type's body, then the words

`bodies/archetype.ts` is pure and node-tested: a patch, its fixture and its type in, a `BodySpec`
out — the archetype, its size, its **cells**, whether it emits, its field angle and its edge
softness. `emitterNeeds.ts`'s `bodySpecOf` is the one call, read by `Stage3D` (to size the emitters
and the body instances) and by `FixtureModel` (to draw), so the two cannot disagree about a cell.

**The archetype is chosen in three steps, first answer wins** (session 7 moved the first two in
front of what used to be the whole rule):

1. **The lantern** — for a type that takes one (`acceptsLantern`, the generic dimmer), the lantern
   the patch names, else its kind's default, from the library (`GET /lanterns`, read through
   `useLanternIndex` and handed to `bodySpecOf` as an index). The lantern gives the archetype, its
   dimensions, its lens, its field (zoomed where the focus sets one) and its oval, and the patch
   takes its family's **kind** (`LANTERN_FAMILY_KIND`: a PC is a `FRESNEL`, a flood and a cyc a
   `WASH`, a downlight `GENERIC`) — the desk derives `kindOverride` from it at the write boundary,
   and reads the lantern first in `RigBriefing.isMovingHead`, so the two sides agree. A lantern is
   never a mover. See `docs/fixtures-engineering.md` §"Lanterns and focus".
2. **The type's declared `body`** (`FixtureTypeInfo.body`, from `@FixtureType(body = …)`): an
   archetype, a mover's head and a lens diameter. A type that declares none answers `null`.
3. **The words, as they were** — the fallback for every type that says nothing:

- **A mover** is anything with a tilt axis, or of kind `MOVING_HEAD` / `SCANNER` — so a Source Four
  Revolution, a `PROFILE` that tilts, is a mover with a profile head. The head is a spot, a wash or a
  profile by the words in the type key and model (`spot`, `beam`, `mac-250`, `wash`), else by the
  type's beam edge; a mover with several coloured elements is a bar of heads (the Slender Beam Bar
  Quad — its heads tilt together until `FU-STAGE-INDEPENDENT-HEADS`).
- **A Twin Shot** is the cannon.
- **Otherwise the kind** — the patch's `kindOverride` over the type's: `PROFILE` a profile barrel (a
  box profile where the type names a Cantata, Prelude or Harmony — the library's are box profiles by
  their own archetype), `FRESNEL` a fresnel (a PC is the same archetype without the barn doors,
  which only a PC lantern from the library tells apart),
  `PAR` a can, `WASH` a flood, `STRIP` a batten — a strip of **tape** where the type takes a
  per-install length (`acceptsLength`) — `BLINDER` a blinder, `LASER` and `EFFECT` an effect box,
  `GENERIC` a house downlight (the prototype's default for a generic dimmer).

The field angle is one precedence for every fixture (fixture-optics plan D3, `resolveBeamDeg`): a
**zoom channel** that declares its angles, then the patch's `beamAngleDeg`, then the **lantern's**
(at the focus's zoom where it has one) or the **type's fixed lens** (`@FixtureType.fieldDeg` — the
Fusion 100's 10°, the Scantastic's 11°), then the **family's** (`FIELD_DEG`: a profile 26°, a fresnel
45°, a PAR 32°, a spot 16°, a wash 25°, a batten 30°, a blinder 60°…) — it was 30° for everything.
`resolveZoomDeg` reads a zoom in either form: a ZOOM slider's `degMin`/`degMax`, or a **stepped
zoom** — a ZOOM setting whose band carries `zoomDeg` (the Robe ColorSpot 575's 15°, 18° and 22°,
each again with focus correction), every DMX value in a band drawing that band's angle and never one
between two steps (D2). A zoom that declares neither answers nothing and falls through.
`findZoomAttribute` finds either form. Which bodies emit: a batten and a blinder always (their
types have no beam angle to set, so `acceptsBeamAngle` could not say), tape and the cannon never,
everything else as `acceptsBeamAngle` said before.

### Parts, instanced; three levels of detail

`bodies/bodyGeometry.ts` builds each archetype from parts — the **base** (a mover's), the **yoke**
that pans, the **head** that tilts with its accessories (shutter handles, barn doors, a colour
frame), a **lens** per cell and a **hanger** — in two levels, `full` and `simple`, shared by spec,
mount and level and **reference-counted by the canvases that draw them**: a key no canvas holds is
disposed, so every length a strip of tape is dragged through does not stay behind (a new layout
takes its hold before the old one lets go, or a key both share would be disposed mid-swap). The
numbers a body is placed by — its pivot, a standing lantern's lift, where a hanger attaches, the hit
box — are `bodyFrames`, which builds no geometry. `bodies/StageBodies.tsx` instances them **per part across the
rig**: one `InstancedMesh` per (geometry, level, part), one for every disc lens and one for every
segment lens in the rig, one for the hangers and one for the billboards. Sized by a `BodyLayout`
(each slot's spec key and mount) built beside the emitter layout in the same slot order, and rebuilt
only when its signature changes, as the emitters are — a drag, a pan or a tilt rebuilds nothing.

- **The fixture is still a node rig.** `FixtureModel` keeps its placement group (which
  TransformControls drags), a mount, a yoke and a head as empty groups, and its body director copies
  their world matrices onto the instanced parts every frame it renders, at the level its size on
  screen calls for (`bodyShownFor`: under 44 px the simple mesh, under 9 px a billboard glyph — a
  dark dot in its lens colour). It runs after the beam director, so a head's tilt is this frame's.
  A write that stores what the instance buffer already holds is dropped, so a still rig flags
  nothing for upload however often the canvas draws.
- **The pointer presses an invisible hit proxy** — a box round the body at rest, `visible: false`
  on its material so it still raycasts — so the click, the hover and the gizmo keep their plumbing.
  The instanced meshes take no pointer (`NO_RAYCAST`), and the section edit layer's hit radii never
  touched meshes.
- **Housings are lit by the surface shader**, tinted per instance (the selection's blue), so a
  beam that crosses a lantern lights it. That surfaced a bug from session 3: three defines
  `USE_INSTANCING_COLOR` in the vertex stage only (the fragment stage gets `USE_COLOR`), so the
  receiver never tinted any instance — the seat pick's hover tint included. It now tests both.

**A static lantern keeps the mover's rig** (item 3). Its yoke turns by its yaw about the vertical and
its head by its pitch, then roll, inside it, then a fixed quarter-turn that lays the barrel level
(`staticHeadQuaternion`) — so the yoke hangs or stands plumb whatever the lantern is focused at.

**Pitch 0 is level, and +pitch aims down**, as `docs/fixtures-engineering.md` defines
`base_pitch_deg` and the MCP schema states it (yaw 0 facing the audience, +yaw towards audience
right). Until session 6 the view drew a static lantern 90° of pitch off: pitch 0 straight down, and
+pitch tilting it *upstage* at yaw 0 — while the rigs authored through the schema, the Commemoration
Hall's among them, were entered level-is-zero (its ADV2 fronts at pitch 10–14, its house lights at
90, its Liteobars at 60). The quarter-turn is about the body's own X, the long axis, so
`longAxisLighting` (`lib/fixtureLength.ts`) is unchanged and roll still stands a strip on end; roll now
turns a static lantern about its own beam. Movers are untouched — their mount is their base
orientation, 0 standing and 180 hung, which `FixtureAim` solves from. `FixtureModel.test.tsx` pins the
documented directions, the long axis and the roll.

### Mounts: hung or standing

`bodies/mount.ts` (item 11): a fixture on a `LEDGE` or `FLOOR_STAND` **stands**, on anything else it
hangs, and on no rigging it hangs from nothing. The kinds are the desk's `STANDING_RIGGING_KINDS`,
which `describe_rig` reads to say a unit stands on its rigging and to flag a moving head whose base
orientation disagrees with it; `src/test/resources/stage/standingRiggingKinds.json` pins the two
lists (`mount.test.ts`, `StandingRiggingKindsTest`).

**The kind decides how a body is carried, never which way it points.** A moving head's mount is
already its `basePitchDeg` — 0 stands, 180 hangs — and `FixtureAim` solves from that, so turning a
mover over by its rigging's kind would draw a beam `aim_fixtures` does not aim. So: a standing static
lantern's yoke runs down to a plate, its pivot lifted by the yoke's height so the plate rests on the
ledge; a hung one's runs up to a clamp and a **hanger** up to the bar, drawn when the bar is more
than 2 cm above it. A mover hangs from its base only while its base is up (`basePitchDeg` about 180);
one at 0 on a bar stands on top of it. The Commemoration Hall's balcony Revolutions draw and aim
hung under a pipe until P5 makes the balcony a ledge and sets them to 0 — which `describe_rig` now
says.

### Cells

A body's **cells** (item 9) are its apertures, in the head's frame: one lens for a lantern or a
mover, and for a batten, a blinder or a bar of heads one per element that has a colour or a level of
its own — a colour attribute, a colour-wheel setting, a white or amber slider, or a dimmer (the
2-cell blinder's cells are warm and cold white sliders). The Kam Liteobar 252 is three segments, as
its type declares (`KamLiteobar252Fixture.kt:117`), not twelve. Cells without elements share the
fixture's colour. At most `MAX_CELLS` (16).

- **Every cell is its own lens, level, beam and light.** `CellColourSync` (in `FixtureModel`) reads
  each cell's element — its colour, its own dimmer, and the fixture's master — paints its lens and
  writes its beam's colour and opacity; a body of one cell keeps `ColourSync`, the fixture's own
  dispatch. Cells are 3D only: the 2D dispatch answers one colour a fixture, folding a pixel bar's
  elements into one in its multi-element arm. `ColourSync` lost that arm (and `MultiPixelColourSync`)
  with session 6, since a bar is drawn as cells, and has it again as `GroupColourBeamSync` for a
  **one-cell body over several coloured heads** — a wash whose zones are its elements (the Shehds
  19×15 in 24 channels), which otherwise fell to the default white because the fixture carries no
  colour of its own. It draws the heads' mix, the 2D arm's numbers (`computeGroupColourValues`), ahead
  of the fixture's own arms as the 2D dispatch orders it; every arm still mirrors the 2D one, which
  `colourDispatchParity.test.tsx` pins.
- **Lights on the surfaces are capped at four a fixture** (`MAX_LIGHTS_PER_FIXTURE`), each averaging
  a contiguous run of cells (`lightRuns`) — its aperture the run's span, its colour × level their
  mean — so a 12-pixel bar takes four of the surface shader's lights, not twelve. The air keeps a
  beam per cell.

### A ring round the lens

A fixture with a **`ring`** setting has an LED ring round its lens, drawn on the body and never as a
cell: it is the head's second emitter, beside the beam (the Show-Sound LEDBEAMRING's, lighting7
`docs/fixtures-engineering.md` §"Beam vocabulary"). `bodySpecFor` gives a mover's single lens a
`ring` (`RingSpec`: centred on the lens, its outer radius 1.45 of the lens's but no wider than its
face, its inner edge `RING_INNER` of that, so it clears the glass — a lens too large to leave room
gets none) and keys it into the spec, so a ringed head is its own geometry; its lens face widens to
carry the ring. `StageBodies` instances `RING_SEGMENTS` (24) arcs of
one `RING_SEGMENT` geometry per ringed body on the lens material, each the ring's world matrix turned
by its share, and draws them at full detail only — under 44 px the ring is too small to read.

`RingSync` (in `FixtureModel`) paints the segments from the ring setting and its `ring_speed` slider
through `lib/ringFx.ts`, a pure decode with time passed in: an option with `ringColour` lights
every segment that colour, one with `ringChase` runs an arc a quarter of the ring long round it — its
head bright, fading behind, in the band's colour or else each segment the hue of its place — at
0.25–1.5 turns a second over the speed's range, and any other band is dark glass. A chase registers
with the colour ticker while it runs and the ring is drawn (the body director reports when its level
of detail changes), as an animated colour band does; a still or distant ring asks for no frames. The
beam's dimmer and strobe do not reach the ring; blackout and the grand master at 0 cut its channel
on output, so the view draws it dark then too. No type declares its chase patterns or the colours within a colour band, so
every chase is drawn alike and the rates are estimates (`FU-MANUAL-SHOWSOUND-BEAMRING`). Like cells,
the ring is 3D only: the 2D dispatch and the Positions chips draw the beam alone.

### A beam leaves its aperture

Item 8: a beam leaves the **aperture** — the lens, or a cell's face — at the aperture's own size and
shape, and spreads at the field angle, so its **apex** sits `aperture radius / tan(half-field)`
behind it (`apexDistanceM`). For a 19° Source Four's 170 mm lens that is half a metre back — the
lamp — and the cone passes the lens at the lens's width; for a wide LED face it is far behind, so a
batten segment or a wash leaves as a column. It replaced the lens-point origin (`lensRef ?? head ??
group`).

- **The volume is a frustum**: the hull is laid from the apex (`composeBeamHull`, built from the
  head's own axes so a segment's rectangle lines up with the head), and the march runs from the
  aperture (`near`) to where the beam lands. A disc throws a cone frustum; a **segment** a
  rectangular one, whose chord is four half-spaces through the apex, each linear in the ray.
- **The light on the surfaces uses the same apex** for its cone test and measures its focus from
  the aperture; its reach is cast from the aperture.
- **Edge softness is data**: the family's (`SOFTNESS` — profiles and spots hard, everything else
  soft), moved towards soft by a **frost** channel (`resolveSoftness`); a focus channel lifts the
  family's cap, sharpening the edge fully at its focal distance and softening it by the blur away
  from it (`resolveEdgeHardness`, §"Focus"). `FixtureTypeInfo.beamEdge` still only picks a mover's
  head.
- **A DMX iris is drawn** (`resolveIris`: the channel runs open → closed, down to 12 % of the field).
- **Iris and frost are read over their proportional band** (`proportionalBand`): a slider declaring
  `activeMin` / `activeMax` — the Robe's iris and frost, 1–179, with closed, pulse and ramp bands
  above — is proportional only across that band, and **holds its end value** outside it, so an effect
  band draws as the band's last value (the iris at its smallest, full frost) rather than as more of
  the same; a slider declaring none runs over its own min..max.

### One beam mask, and every beam marched

`beamMask.ts` is the cross-section both the surfaces and the haze shape a beam by — the field circle
or a segment's rectangle, the iris, the softness, the focus blur — in the head's frame, with the field edge at 1;
the shutter blades are arguments in the same frame (§"The lantern's focus: the cut, the gate and
the oval"). The GLSL and a TypeScript twin are written from
one set of constants and the twin is pinned by `beamMask.test.ts`.

**Every beam in the air is raymarched** now, round or rectangular: the hollow cone shell an open beam
used to be could not show a soft edge, an iris or a shutter cut, so it went, with `makeConeMaterial`
and the shell's buffers. Three things keep the march honest:

- **The air is the prototype's.** Each sample's density is `(1 − VOL_AXIAL_FADE · t) /
  (VOL_SPREAD_NEAR + VOL_SPREAD · r)` — densest by the lamp, thinning along the throw `t` and as the
  beam's radius `r` grows — and the integral, times the beam's colour × level and the haze, is rolled
  off by `1 − exp(−VOL_GAIN · ·)` and encoded, added at full alpha. The chord is measured as the
  prototype measured it, in the cone's frame scaled by its end radius: metres side-on, shortened by
  `tan(half field)` down the axis, so a beam seen end-on stays bounded. No beam has a ceiling of its
  own any more (`CONE_SCALE` is 1); two crossing add.
- **The hull is depth-tested again**, face by face: its front face while the view ray starts outside
  the beam, so the stalls, a pros wall or a flat in front of a beam hide it as they hid the shell,
  and its back face while the ray starts inside (the camera in a beam, or a section's plane cutting
  one) — the prototype's rule, but for an eye behind both landing planes, and with the hull folded
  for an eye in the beam (§"Light lands through one surface shader", *An eye standing in a beam*).
  With `depthTest` off, as the gobo volume had it, every beam drew over the seats in front of it.

**Budget.** The march is the costliest thing per pixel and the haze governor is its only brake: 12
steps (8 above DPR 1), stepped down to a quarter before the frame rate gives. Measured once, on
2026-09-30, in the desktop app's Chromium pane on the operator's Mac — **not Safari, and not an
iPad**, which §10 of the plan still asks for — on the Commemoration Hall at a full look with haze
on (every dimmer up but the house lights, 58 of 58 lights packed, a 1606 × 2236 px canvas at the 1.5
DPR cap): an orbit drag ran at a median of 17–21 ms a frame and the governor held tier 0. So the
sizes stay as they were — 12 steps, a 64-light default budget — until the Safari and iPad passes.
`data-lights` and `data-haze-tier` on the container are what to read.

**The haze planes' cost** (scrim plan session 5, §"The haze splits at a cloth") was measured on
SwiftShader only — Chromium in the cloud session, 1280 × 720, two back lights through a gauze and a
cut cloth plus six full-width gauzes in their path, an eye drag, median ms a frame (the governor,
which an eye drag never engages, held tier 0):

| scene | `main`, haze | branch, haze | `main`, haze off | branch, haze off |
|---|---|---|---|---|
| no cloths | 298 | 380 | 183 | 185 |
| a gauze and a cut cloth (2 planes) | 277 | 495 | 203 | 216 |
| 8 planes, every one crossed by both beams | 519 | 921 | 472 | 456 |
| 8 planes, an orbit drag (the governor engaged) | 438, tier 3 | 707, tier 3 | — | — |

So on that renderer the haze's own share of a frame went from 47–115 ms to 195–465, and even a scene
with no cloth pays about 80 ms for the planes' code being in the program at all: SwiftShader runs a
masked branch's code whatever the mask, so its cost follows the code, not the work (the reason the
loops break rather than test under an `if` — that alone was 665–685 ms against 302 with no cloth —
and why a uniform `if` round the whole share bought nothing). A define that left the code out while
the scene holds no plane would remove it, and is refused: a cue revealing a gauze would recompile the
program mid-show. The governor stepped to its last tier on both, which on SwiftShader it always does;
whether it absorbs the planes on a GPU is `FU-MANUAL-STAGE-LIGHT-BUDGET`'s step 9, and if the iPad
cannot hold at the last tier with eight crossed the list shrinks (`MAX_HAZE_PLANES`, which the GLSL
holds in two `vec4`s, to 4) before the visuals do.

### Focus

Fixture-optics plan session 1 ("focus that reads"; D9, D11). The symptom was a Source Four
Revolution on the Commemoration Hall's balcony whose focus reached the back wall, 24 m away, but
could not be seen to: every focal distance past about 4 m drew the same edge on the wall.

- **The focal distance.** A FOCUS slider that declares a range (`@FixtureAttribute(focusNearM =,
  focusFarM =)`) focuses at one distance from the aperture wherever the head points, DMX linear in
  1 / distance between the ends (`resolveDeclaredFocusDistance`; the derivation is in §"Light lands
  through one surface shader"). On 2–40 m, 10–40 m is the top 16 % of the fader and one DMX step is
  about a metre at 24 m. A slider with no range racks over the throw instead.
- **The blur is a relative error times a depth of field** (`focusBlur` in `beamMask.ts`, the GLSL
  and its twin together): `dof · |f − d| / f` field radii at `d` from the aperture. The same relative
  error is the same blur at 4 m and at 24 m.
- **`d` is measured along the beam's axis** (stage-light plan D3; `beamFocusBlur`, which the surfaces
  and the haze both call): a lens's focal plane is a plane square to its axis, and *Focus here*
  solves for the axial distance to where the beam lands. On the slant, a profile focused exactly on a
  square wall still blurred at its rim by `dof · (1/cos θ − 1)`: 0.31 field radii on a 50° profile,
  whose edge was then eleven times its focused width. `beamMask.test.ts` pins the rim sharp. `dof` is the type's `depthOfField`
  (`@FixtureType(depthOfField =)`, `FixtureTypeInfo.depthOfField`, `BodySpec.depthOfField`), else its
  family's (`DEPTH_OF_FIELD` in `bodies/archetype.ts`: 3 for a profile, 2.5 for a spot). It used to
  be a lens's blur circle, `2a·|1 − d/f|` over the field radius `a·(near + d)/near`, which scaled
  with a lens radius the Revolution never declared and on a long throw stayed under the edge's hard
  limit across the whole far end of the range.
- **The cap lifts at the focal plane** (`resolveEdgeHardness` in `beamOptics.ts`). Without a focus
  channel the edge is the family's softness with frost folded in, as before. With one, the family's
  softness — which stood in for a defocus nobody modelled — is dropped, and only frost caps the edge.
  So on the plane an unfrosted beam is as hard as the mask draws (`mover:profile` was held at 0.88),
  and a frosted one stays soft even there.
- **The blur spreads an edge both ways** (stage-light plan D4). `beamMask` takes it as its own
  argument beside the softness: a penumbra as wide as the blur, **centred** on the field edge, the
  iris and the blades — all three sit in the gate the lens images — so the half-brightness point stays
  on the edge at every blur and a defocused pool keeps its size and feathers outward. `soft` keeps the
  inward roll-off for frost and the family's softness, which is what they are. Until this the blur was
  folded into the softness (`beamHardness`, gone), which rolled the edge off inward only: a soft pool
  shrank by up to 28 %, and in haze a beam looked fattest at its focal plane. Each half of the
  penumbra is capped at `FOCUS_SPREAD_MAX` (0.3 field radii, an estimate for the focus scene to judge),
  and a head with a focus channel reaches that much past its field: its light's cone bound
  (`writeLightRow`'s `cosBound`, texel 1), its haze hull and the march's cone (`composeBeamHull`, the
  volume shader's `tanBound`), and its region cull (`regionShadowMask`). A head without one keeps its
  field's bounds exactly. In numbers — the edge's width from 90 % to 10 %, in field radii — against
  the old inward roll-off, a Revolution on a 24 m wall: the same 0.018 focused on it, about 0.10 one
  DMX step off where it was 0.06, and 0.22–0.28 at ±3 m as before.
- **The depth of field rides texel 0** of the light table, packed with the focal distance
  (`packFocus` in `scene/lightTable.ts`: centimetres in the low 15 bits, twentieths of `dof` above, 24
  bits exact in a float32; `unpackFocus` in the surface shader), since all six texels were full. The
  haze carries it unpacked, in `aBeamShape.w`, its one free slot.
- **The constants are judged, not measured** (D15), and each says so with an `// Estimate:` comment.
  The profile family's 3 was tuned by eye in Chromium against a Revolution throwing 24 m at a wall:
  sharp with focus on the wall, a little soft one DMX step either side, clearly soft 3 m either side
  (`archetype.test.ts` pins those three in numbers). `?profileHarness=focus` (`profileHarness.ts`'s
  focus scene) builds that wall: three Revolutions on separate focus channels to write 243 / 246 / 249
  to, viewed on Front. The rig check is `FU-MANUAL-S4REV-OPTICS` step 8.
- **Locate parks a declared range at its middle distance** (lighting7's `LocateValueResolver`): 21 m
  on the Revolution's 2–40 m, solved back to DMX, where mid-DMX was 3.8 m. An undeclared focus keeps
  mid-DMX.
- **Focus here** (D11). A DMX fixture whose focus declares a range gets a *Focus here* button on the
  Focus tab (`StageFocusPanel`), on the live project only. It sends where the beam lands in the view
  to `POST /programmer/focus` (lighting7 `docs/fixtures-engineering.md` §"Focusing a head on a
  point"), which solves the focus channel for the distance from the head's lens to that point and
  writes it into the programmer; this side never solves, the `paletteIntent.ts` rule, and draws the
  answer's skip by name.
  - The landing is the beam director's own cast along the beam's axis from its first aperture
    (`landedPoints.ts`), lit or dark — a head is focused before it is brought up as often as after.
    Only the selected fixture on an on-screen canvas records one (`FixtureModel`'s `reportLanding`,
    never a `render_view` capture), kept per reporting canvas and forgotten when it stops
    reporting, so a deselected head never answers with a point from before it was re-aimed. A
    module map the panel reads at the press. A beam that lands on nothing sends nothing and says so.
  - The desk measures from the **lens**, so it carries the view's mover proportions (`MoverLens`):
    the pivot `0.6 × height` up the body (`bodyGeometry.ts`'s `moverSize`) and the lens half the
    head's length beyond it (the mover cell in `bodies/archetype.ts`). Change them together: the
    shared vector `src/test/resources/stage/focusInverse.fixture.json` pins both the proportions
    (`heads`, read by `archetype.test.ts`) and the inverse (`cases`, read by `beamOptics.test.ts`),
    and lighting7's `FixtureFocusTest` reads the same file.
- **The Focus tab's note** names only the optics channels a DMX type has; a type with none is told
  its optics are fixed, never that its channels set them.

### Gobos on surfaces

Fixture-optics plan session 4 (D10). Until then a gobo was drawn in the air, in the haze's march,
and never where the beam landed — so a gobo, which is how anyone judges focus and placement on a
real rig, could not be placed or focused from the Stage view. Now the surface shader draws it on the
wall and the deck.

- **One sampler, both programs** (`goboLayers.ts`'s `GOBO_LAYERS_GLSL`). The surface shader, per light
  and fragment, after `beamMask` has shaped the pool: in the beam's own frame (`g`, the field edge at
  1 along the head's right axis and the one at right angles — the frame the mask cuts in, before an
  oval's division, as the haze reads it), each layer turned by its angle, read from the gobo atlas,
  and multiplied over the mask. So the blades, the iris and an oval cut the gobo exactly as they cut
  the pool (session 2's framing shutters included), and a gate rotation turns it, because it turns
  the frame. A segment (a rectangular aperture) carries none, as in the air.
- **Blurred by the edge's own blur.** The blur level is `goboLod(blur, footprint)`: the relative
  focus error times the type's depth of field (`focusBlur`, §"Focus") — the number the pool's edge
  spreads by — or twice the pixel's footprint on the surface in field radii, whichever is wider, both
  at `GOBO_BLUR_TEXELS` (64) texels to a field radius. The haze reads the same level from the same
  blur, so a gobo sharp in the air at a distance is sharp on a wall at that distance. The footprint is
  `fwidth(vWorldPos)`, taken before the light loop: derivatives after its `continue`s are undefined.
- **The blur levels are Gaussians, as layers** (stage-light plan session 4, `goboAtlas.ts`). They
  were `generateMipmaps`' chain: each level a 2 × 2 box of the last at half the size, read
  bilinearly — so a gobo racked through focus went blocky from level 3, where a 16 px tile is
  stretched over the pool, and pulsed as the level stepped. Each pattern is now baked at seven blurs,
  all at the full 128 px: level `L` under a Gaussian of `σ = 0.238 · (2^L − 1)` texels, the ratio
  of a smoothstep's 10–90 % width to a Gaussian's, so the gobo's edge at the level `goboLod` reads
  is as wide as the pool's at that blur (`goboAtlas.test.ts` measures the two against each other,
  0.8–1.25 over blurs of 0.05–0.6). Small blurs are convolved with the sampled kernel, wide ones with
  three running boxes, so the whole chain builds in under a tenth of a second. The sampler (`goboSample`) reads the two
  levels either side of the blur and blends them by its fraction; that is the shader's because three
  allocates hand-made mip levels of an array texture but fills only level 0. The cost is a second
  bilinear read where trilinear did both, and 1.9 MB of R8 for the 278 KB the chain was. Three
  consequences: the footprint is doubled, since a level's Gaussian is a quarter of its width where a
  box level read bilinearly was about half; a gobo blurs half as much as it did at the same focus
  error, being as soft as its edge rather than twice as soft (the Revolution's spokes 3 m off a 24 m
  wall keep 61 % of their contrast); and levels 5 and 6 carry up to 8 % of a pattern's light off the
  tile, so the mush end of a rack is a little dimmer. The tests on the generated data: every level
  a Gaussian of its σ within 5 %, the blur growing at every quarter level, no kink sharper than 0.45
  of the edge's slope from level 3 up (a box chain's levels 3 and 4 measure above 0.8), and a gobo's
  contrast falling at every quarter level. In the view, a breakup racked through focus on
  `=shadow`'s wall (the Stage view's director overridden locally) loses contrast in near-even steps
  where the box chain's slope jumped (+15, then +10 of 255 a 10 cm step), and its arms blur round
  where they were staircases.
- **Two layers, multiplied** — stacked wheels. The Robe ColorSpot 575's static wheel and its rotating
  one are both drawn, in the air and on every surface; until session 4 the view drew whichever wheel
  selected a pattern and the other only while the first was open. The rule is one, in
  `store/fixtures.ts`: `findGoboAttributes` orders the wheels by **DMX channel** (layer A, then B;
  descriptor order is Kotlin reflection's and guarantees nothing), and `goboRotationWheel` gives the
  rotation channel to the wheel it **follows** — the nearest at or below its channel, which is how
  every type in the library lays them out (the Patch List's gobo column reads the same first wheel,
  so on the Robe it is now the static one). Only that wheel turns (`stepGoboLayers` in
  `beamOptics.ts`, which indexes it or spins it); the other holds still in the frame. Session 3's
  rules carry over unchanged: a loadable wheel reads the unit's fitted gobos, and is never
  index-guessed, so the Revolution's stock wheel lands an open pool.
- **Packed into one float** (`packGobos`): layer A's and layer B's pattern (5 bits each), which one
  turns (1 bit) and its angle (13 bits, 0.044° a step) — 24 bits, exact in a float32, every decode a
  division by a power of two. One angle suffices because a type has one gobo rotation channel. It
  rides the haze's `aBeamFx.y` (`aBeamFx.z` names the haze planes the beam crosses since scrim plan
  session 5) as a flat varying, and the light table's
  texel 4 `.z`.
- **Where texel 4 found the room** (`scene/lightTable.ts`'s header has the long form). Every packed
  float was full but texel 2's alpha, which has four bits spare. Texel 4 spent three floats on the
  frame's `u`, of which the shader only ever used the direction at right angles to the beam — a
  direction in a plane. It now holds that as `(cos, sin)` in an orthonormal basis built from the axis
  alone (`BEAM_FRAME_GLSL`'s `beamBasis`, Duff et al. 2017), and the third float holds the gobos.
  `frameInBasis` reads the axis as the GPU will (float32, `>= 0` for the basis's sign), so the two
  agree on which side of the basis's seam a beam pointing straight across the stage lies; the round
  trip is pinned from every side of it (`scene.test.ts`). The first cut stored one *angle*, which
  freed two floats but put a `cos` and a `sin` on every light of every lit fragment — about 5 % of a
  SwiftShader frame with no gobo in it, so the pair replaced it.
- **Asking for frames.** A spinning gobo moves the picture with no channel moving, so the director
  invalidates each frame while — and only while — the turned wheel shows a pattern and spins
  (`stepGoboLayers`' `spinning`, `goboLayers.test.ts`); an indexed, stopped or static wheel asks for
  nothing. The *Gobos on surfaces* switch invalidates when it flips.
- **The budget's fallback: *Gobos on surfaces*** (the View popover's Performance tab, per machine in
  `localStorage` as `stage.goboSurfaces`, beside the light budget: it is the machine's GPU's fact).
  *Every gobo light* (the default) or *Selected heads*, which keeps every other head's pool plain — its gobo still
  shows in the air (`goboLandsOnSurfaces` in `scene/sceneView.ts`; the director zeroes the light
  row's gobos, never the haze's). A `render_view` capture keeps the default: it draws one frame, so
  there is no frame rate to guard, and no selection to narrow to.
- **Measured on SwiftShader only** (Chromium's software renderer, which prices every pixel on the CPU,
  so these are relative costs, never a frame rate): three gobo heads (a MAC 250, a Robe with both
  wheels, a Revolution with a fitted gobo) throwing 24 m onto a back wall, pools over most of a 2200 ×
  1500 canvas, haze off, one gobo spinning to keep frames coming, the mean rAF interval over 25 s per
  run, runs interleaved. Surface gobos on: **+8 %** against the same rig with them off (704 vs
  650 ms). The frame change under them, gobos off, against `main`: **+2–3 %** (643 vs 627 ms, four
  pairs). Neither gave a reason to default to the selection, so the switch defaults to every gobo
  light. The Safari and iPad pass is step 5 of `FU-MANUAL-STAGE-LIGHT-BUDGET`.
- **Checked in Chromium**, Front, haze off, three heads hung at 2.8 m, 16 m downstage, aimed at the
  back wall 24 m away: a MAC 250's TRIPLE sharp at focus DMX 9 (the distance *Focus here* solves for
  the wall), mush at DMX 13 and 5 (about 4 m and 6 m either side); the Robe's static dots and rotating
  swirl multiplying to the dots on the swirl's arms, and its yellow and cyan wheels to green; the
  Revolution's stock wheel an open pool, a stars gobo fitted through the patch sheet's Media box
  landing, and its top and left framing shutters cutting a fitted breakup as they cut the pool.

### The lantern's focus: the cut, the gate and the oval

Session 7 gave a conventional its focus (`docs/fixtures-engineering.md` §"Lanterns and focus"), and
`BodySpec` carries what the beam needs of it: `blades` (null while every blade is out, or the lantern
has neither shutters nor barn doors), `frameTurnDeg` (the gate's turn where it has blades, plus a
PAR lamp's where it has an oval), `iris` (where it has one; a DMX iris closes it further, the
smaller winning) and `ovalRatio` (narrow over wide, as tangents of the half-angles). The focus knob
sets the edge softness within the family's range (`softnessForFocus` in `lib/lanterns.ts`: a
profile 0.04–0.9, a PC 0.3–0.85, a fresnel 0.6–1), so a fresnel at its sharpest is still softer
than a profile at its softest. Focus applies to a single-cell body only; a lantern is always one.

**The blades are arguments to `beamMask`**, in the same head frame the field circle is drawn in —
`u` along the head's right axis, `v` = beam × `u`, up for a level lantern — so the pool and the haze
cut by one rule. A blade is a straight line `depth` in from the field's edge (0.5 reaches the centre)
turned by its angle about the middle of its edge; everything past it is dark, softened by the same
edge as the field. **They are packed, not given a texel**: each blade is 12 bits — 62 depth steps
× 64 angle codes (±45° in 1.5° steps, 61 values, `packBlade`) — two to a float, so the four fit
texel 5's `.y` and `.w` (`packBlades`), and the iris moved into texel 2's alpha beside the edge
hardness (`packEdgeIris`, both to 1/1023). The haze takes them as one more instanced attribute
(`aBeamBlades`, flat varying). The GLSL and the TypeScript twin changed together and
`beamMask.test.ts` pins them — a quarter-in top blade cuts a straight edge, an angled one a sloped
one, a gate turn turns the lot, and every step from −45° to +45° packs and unpacks exactly.

**The angle's step is 1.5°, not the degree** (fixture-optics plan D5, session 2): a DMX framing
shutter turns ±45° (the Source Four Revolution's), and a seventh bit of angle would push two blades
past a float's 24-bit mantissa, so the six bits cover ±45° at 1.5° instead of ±30° at 1°. A
lantern's blades are still **stored** to ±30° (`LanternFocus`'s validation, the Focus card's slider,
`MAX_BLADE_ANGLE_DEG` in `lib/lanterns.ts`); only what the pool draws of them is rounded to the
nearest 1.5°, and the Focus card's preview (`bladeLine`, which reads the packing's
`MAX_PACKED_BLADE_ANGLE_DEG`) rounds the same way so the picture and the pool agree.

**A DMX head's framing shutters take the same path** (session 2; `docs/fixtures-engineering.md`
§"Framing shutters"). `findShutterAttributes` files a fixture's SHUTTER and SHUTTER_ROTATION
sliders by blade, in the wire's order, and the beam director reads their eight channels every
frame — depth over `0..depthMax`, angle over `degMin..degMax`, each honouring `inverted`
(`resolveDmxBlades` in `beamOptics.ts`) — and packs them with `packBlades` into its own scratch, in
place of the per-spec memo a lantern's are packed once into. A fixture with DMX blades never draws a
lantern's (`lanternBladesFor`, `beamBlades`): one source or the other, never both. The blades sit in
the head's frame, so they turn with pan and tilt. A **mover's** are packed into the frame's opposite
slots (`MOVER_BLADE_SLOTS`, a half-turn, which keeps each angle): the frame's `v` is the head's −Z,
which points away from a mover's base when it tilts out positive — down on a hung head — and a
profile mover hangs, so its blades are named as a hung head tilted out shows them (the balcony
Revolutions as aim points them: top blade, top of the pool). A head swung over the top, or a standing
one tilted out positive, cuts its top blade at the bottom, as the metal would. `FixtureModel.test.tsx`
pins each case, and a rotated blade turning about its own edge clockwise. Checked in Chromium on three
hung Revolutions aimed at a back wall 24 m away (Front camera): each frame at 255 cuts its named side
to the centre; a half-in frame 1 turns ±45° about the same point at rotation 0 and 255; a Source Four
19° lantern's blades draw as before.

**A gate or lamp turn rotates the frame, not the mask**: the director turns the head's right axis
about the beam by `frameTurnDeg` before it writes the light row and the hull, so the mask never
learns an angle it would have to spend a texel on. That is also why a lantern's own roll turns its
cut — the right axis is the head's.

**An oval is a negative aspect.** A disc is aspect 0 and a segment a positive depth-over-width; an
oval PAR writes −`ovalRatio`, and `v` is divided by its magnitude before the mask (in the surface
shader and the haze alike), so the unit circle becomes the lamp's ellipse — its wide axis along the
turned right axis. The hull is widened along the wide axis only. `FixtureModel.test.tsx` pins the
three §9 checks in unit form: a Source Four 19°'s apex puts the cone at the lens's width at the lens
(`archetype.test.ts`), a quarter-in top shutter draws a straight edge on the floor, and an oval
PAR's long axis turns with `lampRotationDeg`.

**The Stage panel is the fixture sheet's `stage` host** (fixture-fx-sheets plan session 2): the
same body as the fixture list's pop-up — rows grouped by family, each with its source mark, the FX
tray pinned at the foot — at 380px, with two Stage-only extras. **Focus** is a tab beside Values and
Channels (it needs a scene to land a beam on). **Aim at point moved onto the Position row**: it was
a block pinned under the panel, below every attribute, and is now an *Aim…* popover on the sheet's
Position row (D14's half), holding the same `StageAimControls` body — so the panel's foot is the FX
tray's alone. `StageFixtureControlPanel` passes that body as the sheet's `aim` prop only on the live
project and for a head whose pan and tilt annotate degrees (`isAimable`), and the row draws the
button only then; a multi-selection's docked aim panel in view mode is unchanged. The panel still
reads the real wire whatever the vis source says.

**On a phone the same sheet is the `phone` host** (fixture-fx-sheets plan session 6, D14): before it,
a fixture tap below 640px opened nothing, because the docked panel was gated to tablet width and up.
`StageFixtureControls` (in `StageFixtureControlPanel.tsx`) now picks the host by the cell editor's
form, `useEditorForm` — never a `sm:` width: the docked 380px panel where a cell editor would be a
popover, and `fixtureSheet/PhoneSheet` otherwise. Held upright that is a **bottom sheet with three
heights** — the header and tray (*peek*), half (where it opens), full (88svh, `EditorSurface`'s own
cap) — and a grabber: a drag follows the finger and settles on the nearest height, a drag well below
the peek closes it, a tap or Enter steps it taller (round from full to the peek), the arrow keys step
it either way. At the peek the attributes fold away, so the stage stays in view. Held landscape (a
short viewport, which beats narrow) it is the **right-hand sheet**, 380px plus the safe-area inset,
full height. Both put the safe-area inset under the tray, which is always the column's foot, so the
tray sits above the home indicator, and both give back the keyboard's bite from `visualViewport`
(`EditorSurface`'s `useKeyboardInset`) — the bottom sheet rises by it, the side sheet shortens. The
rows take finger sizes there (a 36px field at 16px text, so iOS does not zoom the page on focus; a
32px × and editor chevron; 32px tray chips, in a 48px tray row).

The phone sheet is **not modal**: the canvas behind stays live, so a tap on another fixture moves the
sheet onto it and a tap on empty stage closes it, as the docked panel behaves — an outside press is
the stage's to answer, not a dismiss, and opening it takes no focus from the canvas. It drops
**nothing** the panel has: the Focus tab lands its beam on the canvas the sheet sits over (the board
draws it on the phone), and *Aim…* opens its popover over the sheet, on the live project only, as on
the panel. The busk view's *Fixture sheet…* uses the same `PhoneSheet` on a phone — modal there, as
it opens from a menu — so a phone has one fixture sheet.

**The Focus tab** (`StageFocusPanel`, a tab of `StageFixtureControlPanel`) and the patch editor's
**Lantern** box both mount `components/lanterns/FocusCard.tsx`: the lantern and a live cross-section
of its gate (`GatePreview`), then only what the lantern can take — depth and angle per blade (or per
barn door), the gate's turn, the iris, sharp ↔ soft, zoom within its range, a PAR's lamp — and a
switch between the lanterns of a pair, which are focused separately. The tab writes each change
into the patch list's cache at once, so the Stage redraws the cut as a blade moves — **by value**
(`paintDraft`): RTK lands a cache update by applying Immer patches, which *clones* the shutters
array into the cache, so a paint that assigned the draft's own array would differ every time, and
the effect that repaints on each new `patch` looped until React gave up (found on a desk: any blade
key crashed the Stage view). It saves one `PUT` after a 350 ms pause (a placement's through the whole `extraPlacements` list, which
`toPlacementInput` carries the focus in); a refused write re-reads the list. A DMX fixture's tab
names the optics its channels drive instead — zoom, focus, iris, frost and framing shutters, those it
has — and offers *Focus here* where its focus declares a range (§"Focus"). The patch list's **Lantern** column picks the lantern
from the library, or reads out a DMX type's declared body, and its **Mount** column says *standing*
for a unit on a ledge or a floor stand.


## Scenery that moves with the show (session 8)

**The desk resolves, the canvas draws.** Cues, stacks and Looks can move scene elements — a drawn
drape's `open`, a flown piece's `trimM`, any element's `visible` — and the desk resolves what the
stage shows (lighting7 `show/SceneryResolver.kt`, `docs/cue-stacks-engineering.md` §"Scenery") and
streams it as `scenery.state` (`api/sceneryApi.ts`, `store/scenery.ts`'s form-3 `liveScenery`
entry). Each entry is a move: the state an element is going to, the one it is leaving, and how long.
This side never resolves precedence; it only draws a move.

**The source picks the scenery too.** `StageChannelSourceProvider` provides `StageSceneryContext`
beside the channel source: the live scenery for **Output** (the desk already counts the
programmer's own scenery and its live Looks, blind excepted); for **Output + Programmer** and
**Programmer** the live scenery with `scenery.state`'s `staged` laid over it — what leaving Blind
would land, scenery-programmer plan D12, `sceneryForSource` in `lib/scenery.ts` — the way their
channels preview the blind programmer, so in Blind the Programmer source draws the staged moon
flying in and Output draws it where the stage has it; and for **Next GO** the preview's `scenery`
(the whole stage as it would resolve with the cue on deck, each element with `from` and the GO's
duration), its moves started when the answer lands — so selecting Next GO draws Q2's tabs opening
as the GO would open them; and for **Cue in edit** its preview's `scenery`, likewise (§"The fifth
source: Cue in edit"). A frame with nothing staged comes back as itself, so a source switch
outside Blind rebuilds nothing. `Stage3D` reads the context itself, outside its canvas, so the
capture root's bridge carries nothing new; a `render_view` draws every move landed. The Positions
plan draws through the same provider (D16), so its drapes and Set pieces follow the window's source
as the Stage view's do.

**Drawn by laying the state over the element.** `lib/scenery.ts`'s `sceneryElements` writes each
element's interpolated state into its `params.states` before `sceneBuilds` — the builders already
read `open`, `trimM` and `visible` from there (a drawn drape's halves, a flown piece's `elementBaseZ`,
`hidden` building nothing) — so nothing in the builders changed, and **beam reach follows for free**:
the colliders come from the builds, so closed tabs stop a beam and the surface shader lights nothing
behind them. An element left at its base comes back as the same object, and one whose drawn state
has not moved since the last call too (a `WeakMap` per element), so the build cache rebuilds only
what is moving.

**The clock ticks only while something moves.** `useSceneryClock` advances `performance.now()` on
`requestAnimationFrame` and `invalidate()`s the canvas every frame **until the last move lands**,
then stops (§"The frameloop renders on demand"): a tab drawing over four seconds asks for its
frames, an idle stage asks for none. Moves are eased sine in-out, the desk's own curve
(`SceneryService.ease` / `easeSceneryT`); a piece appearing shows at once, one disappearing goes at
the end. A frame is anchored at receipt from its `elapsedMs`, never its wall-clock `startedAt`, so a
skewed tablet does not replay a finished move.

**Authoring** is one shared editor, `components/scenery/SceneryEditor.tsx` — element · time ·
remove over the element's `SceneryControl` (scenery-programmer plan session 2: the per-kind presets —
Closed / Half / Drawn, In / Out — a range between them, *Shown · Hidden*, in `commit="release"`; a
key the row does not state is drawn muted, and one it does can be unset) — mounted as the cue editor's
*Scenery* tab (with a time: blank moves with the cue's fade), *Set for this stack* in
`CueStackForm` and *Scenery while live* in `LookDetailSheet`. Each gesture saves the owner's
**whole list**, as the desk's `PUT …/scenery` takes it, and the rows are a draft the editor holds, so
a refetch landing mid-save (or while a time is typed) never puts an older list back — the
`StageFocusPanel` rule. The cue editor's Scenery tab (locked, `CueSceneryReadout`) and the phone and Prompt Book cards
(`CueDetailContent`) read the cue's own changes and, hatched, what it shows by tracking
(`CueDetails.trackedScenery`).

**A click on a piece moves it** (scenery-programmer plan session 4, D11). With Edit off, in every
camera, a click on a drawn drape, a flown piece or anything on the Set layer (`isSceneryPickable`)
opens `stage3d/SceneryPopover.tsx`: the piece's `SceneryControl` writing `programmer.setScenery` at
the window's programmer fade — the overlay the programmer's Scenery table writes, through the table's own
`useSceneryScope` (the Stage view has no programmer scope, so it is always the Local arm) — saying
what holds the piece (`source`, the top rank) and, in Blind, showing the staged state; *Release*
while the programmer holds it; *Edit element…* where the window has Edit (tablet width and up),
which turns Edit on with the piece selected; and *Moves with*. On another project's stage it is
read-only with the reason. Four rules:

- **The hit order is fixture, then rigging, then the piece**, and it is the scene's own: fixtures'
  hit proxies and rigging bars take R3F clicks and stop them, the scene's surfaces stay deaf to R3F
  (a click meant for a fixture must never land on a wall in front of it), and only a click R3F
  hands to `onPointerMissed` — nothing of the rig under it — is cast against the drawn elements
  (`ScenePicker` in `Stage3D`, which calls each mesh's own raycast, single-sided as drawn). The
  **nearest** surface decides (`pickedScenery` in `stage3d/sceneryPick.ts`): a fixed wall in front of
  a piece hides it, a room's inward-facing near wall is seen through from outside, and a click that
  meets only the venue clears the selection as before.
- **A drag or a finger pan is never a click** (`pressPicks`): released more than
  `DRAG_PX_THRESHOLD` from where it went down, it orbited, panned or turned the eye, and picks
  nothing — the threshold every camera already tells a click from a drag by.
- **The popover follows its piece.** Its anchor is the piece's box (`elementAnchorBox`: the box
  round what is drawn of it, so a flown piece's anchor flies) — its centre and corners projected by
  the label layer once per frame drawn (§"The label layer") into a screen box the popover sits
  beside rather than over — a virtual element `EditorSurface` re-places every animation frame
  (`followAnchor`). A drag on the canvas orbits rather than closes it (`keepOpenWithin`); a
  click on another piece retargets it, a click on nothing or on the rig closes it. It is a `w-72`
  popover on a desk or iPad and a bottom sheet on an upright phone (`EditorSurface`'s forms).
- **It never reaches a `render_view`**: `Stage3D` mounts it only on screen (`capture == null`), and a
  capture passes no `sceneryPopover` and casts nothing.

**What moves a piece is one read**, `GET stage-elements/{id}/scenery` (lighting7
`routes/projectScenery.kt`): every owner's own stored row for it — the cues that change it in show
order with their clocks, the stacks whose set holds it, the Looks that show it while live — never
what an owner only tracks. `components/scenery/MovesWithList.tsx` draws it in the popover (a
read-out) and in the element form (each entry a press that opens its owner's own editor in place
over the Stage view — the cue editor, Stack settings, the Look sheet, `stage/OwnerEditor.tsx` —
since a scenery change is edited on its owner and never on the element). The query is invalidated by
the cue, stack and Look lists and refetched on every mount, since a Look's own scenery write
invalidates only that Look. The form also takes the piece's **`travelS`** beside its base states,
shown only where the piece travels (a DRAW or FLY drape, a flown object); `withKindParam` drops it
with the travel. Drag handles on the piece itself are `FU-SCENERY-STAGE-HANDLES`.

Tests: `sceneryPick.test.ts` (the press, the nearest-surface pick, the venue passing through, the
anchor point), `stageLabels.test.ts` (the projection and a tracker through the layout),
`lib/scenery.test.ts` (`staged` per source, the pickable kinds, the *Moves with* lines, the plan's
subset) and `EditSceneElementForm.test.tsx` (the list, its editors, and `travelS`).

## Confetti (session 9)

**Every fire throws confetti, real or rehearsed.** `stage3d/StageConfetti.tsx` subscribes to
`effects.fired` (`api/effectsApi.ts`) and throws `FLAKES_PER_TUBE` (380) flakes from the fired tube's
muzzle: `cannonMuzzle.ts` takes the end of the drawn tube (`cannonTube` in `bodies/bodyGeometry.ts`, the one
statement of a cannon tube that the body geometry and the confetti both read) and poses it as `FixtureModel`
poses the body (placement, mount lift, yaw, `staticHeadQuaternion`), so a cannon at base pitch 0 fires level
downstage like its drawn tubes and −90 fires straight up. Trigger i of n takes side (i/(n−1))·2−1: Tube A is
the body's −X tube, B its +X. `Stage3D` passes each visible fixture's drawn `{spec, mount}` as `bodyByKey`. The frame is broadcast, so every window throws the same
burst; a rehearsed fire (Blind, or a window whose vis source is the programmer — lighting7
`docs/fixtures-engineering.md` §"@FixtureTrigger") sends nothing to the wire and is drawn exactly the
same way. A fire for a fixture this canvas has not placed draws nothing.

**The model is pure** (`confetti.ts`): a fixed pool of typed arrays — position, velocity, the floor it
settles on, a state (idle · flying · settled) and a seed per flake — stepped by `stepConfetti` with
drag, gravity capped at a flutter terminal of 0.85 m/s, and a sway, until a flake reaches its floor
and **settles**: it never moves again until its slot is thrown anew. The floor is the deck inside
the stage's footprint and the house floor (`houseFloorZ`, a modelled room's base) outside it. The
pool is `MAX_FLAKES` = five tubes plus a margin (2000), and it is a **ring**: a sixth tube in the air
reuses the oldest flakes rather than growing anything. `confetti.test.ts` pins the count, the
settle, the terminal and the ring.

**One instanced mesh, one draw call, unlit.** The pool is one `InstancedMesh` of a 3 × 2 cm plane,
allocated once per canvas, with a `MeshBasicMaterial`: it reads no light, so it touches neither the
surface shader's light table (§"Light lands through one surface shader") nor the haze program, and
the four-lights-per-fixture cap is not involved. Its vertex attributes are the plane's three
(position, normal, uv), the instance matrix's four and the instance colour — **eight**. Colours are
written once per throw, matrices every frame a flake flies; a settled flake's matrix is written flat
on the floor at a fixed turn and then left alone. The flakes are never raycast, so a click on the
stage reaches what is under them.

**It asks for frames only while a flake flies** (§"The frameloop renders on demand"). A fire
invalidates once; each frame that steps a flying flake asks for the next; when the last one settles
nothing asks again, and the settled flakes are a static draw like the rest of the stage. A hidden
pane or tab gets no `requestAnimationFrame`, so its burst waits and resumes when shown — `dt` is
clamped to 50 ms, so it does not jump.

**Measured (2026-10-01).** In the browser (Chromium, a 1280 × 800 Stage view on a bare stage with
one floor-standing Twin Shot), one rehearsed tube drew **305 frames over 5.1 s** and then **no draw
calls at all** across the next two seconds; the confetti is one `drawElementsInstanced` of 2000
instances per frame beside the rest of the scene's ~41 calls. The CPU side — `stepConfetti` plus the
matrix write, measured in Node on the same code — is a mean of **0.04 ms** a frame for one tube,
**0.07 ms** for two and **0.18 ms** for five (1900 flakes) once V8 has warmed up; a flight lasts
~5.2 s (≈315 frames at 60 Hz) whatever the count. The buffers are 128 KB of matrices and 24 KB of
colours, allocated once. Not measured: Safari on the operator's Mac, and an iPad.

## Moves in dark

**A dark head the desk is moving shows where it is going** (lighting7 move-in-dark plan D11, session
5; the desk's half is lighting7 `docs/cue-stacks-engineering.md` §"Move in dark"). A dark head draws
no beam, so the view draws three things for each head `moveInDark.state` reports with a position: a
**dashed aim line** from the head's aperture along where it points **now**, to the first surface it
meets; a **ring** where the move's pan and tilt land; and a **badge** naming the cue it is for —
*☾ Q12* once set, *☾ Q12 · 1.4s* while it travels, *☾ Q12 · in 0.6s* while it waits out the delay.
Nothing new drives the motion: the head swings at its declared speed already (§"Travel time"), so the
line follows the head and meets the ring when the head arrives.

**The desk owns the plan** (P2). `moveInDarkOverlay.ts` (pure) turns the frame into a mark per head
key — the live show's only; none for a head **lit early**, which the desk has let go and which draws
its own beam, or for a move that carries no Position; where two stacks move one head, the lower
stack id's — and answers the badge's words. The only thing worked out here is where the target's pan and
tilt land, and that is the beam's own landing: `markTargetMatrix` turns the head as the beam director
does (the mount's world matrix, the yoke's pan about y, the head's pivot, its tilt about x), and both
casts go through `FixtureModel`'s `landBeam` on the axis, as *Focus here* does (`landedPoints.ts`).
With *Light* off there are no emitters to cast against, and the landing is the deck. The ring is the
pool's size at that throw (`markRingRadiusM`, from the patch's beam angle), kept between 15 cm and 1.5 m.

**Drawn by the beam director, in the frame that turns the head.** `MoveInDarkMarker` registers an
updater that the director calls right after it sets the yoke and head for the frame, so the line is
the head as drawn, travel included, never a frame behind it. The line and ring are unlit
(`LineDashedMaterial`, `MeshBasicMaterial`), never raycast, and drawn in the fixture's placement group;
a ring that moved asks for one more frame, so the badge — a `moveInDark` label in the label layer,
shown whatever the Labels mode, placed after a hovered or selected label and before the rest — is laid out where the ring is. The badge's countdown
re-renders it every 100 ms while a time is left, and nothing else asks for a frame.

**Where it is drawn.** Per window, behind the View menu's *Moves in dark · On | Off*
(`scene/movesInDark.ts`, `sessionStorage stage.movesInDark`, off by default), announced as `movesInDark`
in `viewOptions` and carried by a Screens row's *Copy link* only while on. Only in the two Output
sources (`drawsMovesInDark`): Next GO, the programmer and a cue in edit draw other pictures. Never in a
`render_view` capture (`markFor`), which draws the room as lit, and not on the Positions plan. A
mover's only: a static lantern has no pan and tilt to move.

Tests: `moveInDarkOverlay.test.ts` (the sources and the switch, the marks, a capture's none, the badge,
the ring, and the target matrix against the director's own rig), `StageViewMenu.test.tsx`,
`stageLabels.test.ts`, `stageViewpoint.test.ts` (the announce and arrival), `screens.test.ts` (Copy
link) and `StageRenderJob.test.tsx` (no marks handed to a capture).
