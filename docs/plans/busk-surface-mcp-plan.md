# Busk layout and control surfaces over MCP

> **Document status: DONE, 2026-12-05 — one PR.** Planned from what the code said at `ebe7aae`;
> §6 says what landed.

## 1. Context

The ask: an agent should be able to (1) manage the busk view whole and (2) set up a MIDI control
surface, the Behringer X-Touch Compact first, and then lay out the Sleeping Beauty show's surface as
the acceptance test.

What the code says. `K/` is `src/main/kotlin/uk/me/cormack/lighting7`.

- **The busk layout** is four tables, pages → columns (in a dense `row`, a width in twelfths) → banks
  (name, solo, flow) → pads, each pad an ordered reference to exactly one palette, Look, cue or busk
  stack (`K/models/buskLayout.kt`). The one structural write is the whole page, `PUT
  …/busk/pages/{id}/layout` (`applyBuskLayout` in `K/routes/projectBusk.kt`): validated shape →
  identity → references before a row is touched, then everything renumbered dense. Pages are created,
  renamed, deleted and reordered by their own routes. Every write fires `buskLayoutChanged`.
- **MCP's busk tools** (`K/ai/BuskPadTools.kt`) read the pages and add, repoint and remove pads in
  banks the desk already has; an add always appends. `FU-BUSK-AI-LAYOUT` is the open half: making a
  page, column or bank, and moving a pad. Its own sketch is "additive tools over the page implemented
  on top of the whole-page write server-side, so the route keeps its one renumbering".
- **A pad has no label and no colour.** Its face is its record's (`BuskPadDto` embeds the record's
  DTO); nothing in the model or the busk view draws a per-pad label or colour.
- **The control surface already exists**, end to end (`docs/midi-control-surface-engineering.md`):
  ktmidi transport, hot-plug, device profiles as Kotlin classes (`K/midi/devices/XTouchCompactStandard.kt`
  is the X-Touch in Standard mode, which is its MIDI mode), bindings stored per project as `Binding(does,
  on, how)` at `(device type, control, part, layer)`, jobs over regions, feedback (LEDs, motor faders
  echoed on change and resynced on layer and project change, encoder rings), soft takeover, identify
  mode, and editors in the Surfaces view. What it lacks is an MCP door.
- **"Selection-relative surface control"** in `get_current_state` is the desk's one shared selection
  (`K/state/DeskSelection.kt`): a binding on `Subject.Selection` acts on whatever the selection holds at
  the press, which is how a programmer encoder drives "the selected heads".
- **Palette ids do not line up.** `describe_rig` names a value palette only as `pal:{uuid}` (and an FX
  palette not at all), while `set_busk_pads` and `apply_palette` take an integer `paletteId` that
  nothing an agent reads ever answered, and a surface binding names a palette by uuid.
- **There is no "main playback"** by that name. The Show view's GO drives the show's **playhead**
  (`projects.active_stack_id`) through the running order: `/show/activate`, `/show/advance`,
  `/show/deactivate`, `/show/go-to` (`K/routes/projectShow.kt`). No surface function reaches it.

## 2. Decisions

| # | Decision |
|---|---|
| D1 | **A palette is named by its id or its `pal:{uuid}`, wherever a tool takes one.** `describe_rig` lists every palette with both (`id=…, `pal:{uuid}``) under its Colour and Value Palettes headings, and FX palettes under a new *FX Palettes* heading; `set_busk_pads`, `set_busk_layout`, `apply_palette` and `set_surface_mapping` accept either spelling through one parser (`K/ai/PaletteRefs.kt`), and the busk tools answer both. |
| D2 | **`set_busk_layout`: structural operations, applied through the whole-page write.** Create, rename, move and delete a page; add a row; add, move, re-width and delete a column (`SET_COLUMN` moves one to another row, or with `newRow` to a new one); add, edit, move and delete a bank; move or delete a row. A column left with no banks, or a row with no columns, goes. Each touched page's document is built from the page as stored, the operations applied to it in order, and the result handed to `applyBuskLayout`, so its validation and renumbering stay the one rule. A column or bank does not move between pages (its row would be deleted and made again, and a surface binding names a bank by uuid); a pad does, through `set_busk_pads`. New columns and banks may carry pads. |
| D3 | **`set_busk_pads` inserts and moves.** `ADD` takes an optional `position` in the bank; `MOVE` takes a pad to a `position` in its own bank or another, on any page, keeping its row and uuid. |
| D4 | **Both busk tools take `dryRun`** and run every change in one transaction: any problem, or a dry run, rolls the whole call back, so a call is one History entry or none. A dry run answers the pages as they would be (a new pad's id in it is not kept). |
| D5 | **No per-pad label or colour.** The busk view draws a pad's record's face; adding either is a schema, sync and UI change with no screen asking for it yet (`FU-BUSK-PAD-FACE`). |
| D6 | **GO, BACK, release and tap stay surface functions, not pad kinds.** A stack pad already is a busk stack's GO. BACK, stop and tap are gestures on a stack or a master that have a function each (`back`, `stop`, `tap`) and need no record a pad could name; a pad kind for them would be a second door to the same act with a face nothing draws. |
| D7 | **Mappings stay per project.** A binding names the show's records by uuid (stacks, pads, Looks, palettes, masters) and syncs with the show (`controlSurfaceBindings/`), so a desk-level map would point at nothing in the next show. A venue may hold its own bindings, for its own records; a show on a venue does not inherit them (`FU-SURFACE-VENUE-BINDINGS`). |
| D8 | **Controls are named by position, in the profile.** A profile declares `position(name, controlId, part)`; the X-Touch's are `fader 1`–`fader 8`, `main fader`, `encoder 1`–`encoder 16` and `encoder N push`, `row R strip S` (rows 1–3 above the faders, row 4 the select row beneath them), `main button` and `transport rew` · `ff` · `loop` · `rec` · `stop` · `play`, over the same MIDI note and CC numbers the profile already holds. The registry fails fast on a duplicate name or one naming no part. Positions are MCP's; REST's `control-surface-types` does not serve them. |
| D9 | **Three tools.** `list_surfaces` (the devices the desk sees, matched or not, each with its profile, layer and ports, and the profiles the build knows); `get_surface_mapping` (a device type's bindings on one layer or all, by position name, each with its label, health and whether a job derived it); `set_surface_mapping` (a batch of position → binding writes and clears, per layer — `both`, the default, also clears that position's A and B rows — `dryRun`, `projectId`, every write checked by the binding service's own refusals before any is written, then written as one `replace`: one transaction, one History entry). |
| D10 | **Main playback is the show's playhead.** Four new functions: `showGo` (the Show view's GO: start the show, GO the playhead stack, or cross into the next stack when nothing is on deck), `showBack` (GO BACK on the playhead stack), `showStop` (the show's Stop) and `showSelect` on a stack (*Make this stack live*, the go-to's stand-by; lit while it is the playhead). The routes' bodies move into `perform*` functions the routes and the surface share. |
| D11 | **`levelTo(attribute, percent)`**: a button that sets a level and leaves it, the sticky counterpart of `flash` ("hazer to zero"). |
| D12 | **Hold to fire** is `holdToFire` on a binding: a button press fires only once held for `HOLD_TO_FIRE_MS` (600 ms); a release before then fires nothing. Refused on a continuous part. An older desk ignores the field (the payload's codec ignores unknown keys), so it is safety on this build only. |
| D13 | **Record and Update are bound only where the operator chooses.** No job derives them (already so); `set_surface_mapping` refuses a `record` or `update` binding unless the call says `allowRecordAndUpdate`, which its description tells the agent to set only when the operator asked. |
| D14 | **A playback level is a Layer 4 contributor of its own** (`playbackLevel(attribute, percent?)` on a group or fixture, `fx/PlaybackLevels.kt`): rows putting the fader's share of each head's range on stage (an intensity as its full value weighted by the fader, an LTP key as the share in its value), at a loose priority minted when the level rises from 0 — so half a fader is half each head's range, composing HTP with the stacks and below the programmer. Its ids sit in the pad holds' band, so no reader keyed by cue id takes one for a stored cue, but it keeps each key's own rule rather than a pad's LTP. Clear, Record and Update read the programmer and never see it. With `percent` it is a button that sets the level ("hazer to zero"). A same-project reload carries the levels; a project switch drops them. |
| D15 | **Fine is per encoder, on its push** (`fine`, Toggle or While held; refused at bind time anywhere but an encoder's push). The X-Touch's encoders send where they are, so `midi/EncoderModes.kt` keeps each control's last position and, in fine, a fine position that moves a quarter of a coarse step a detent from where the encoder stood at the push. A `level` writes that position (`writeLevelFine`), so a slider lands between the 7-bit steps. While in fine the ring is not echoed and the jump rule takes every move; coarse again, the ring is shown its value. |
| D16 | **Highlight is the selection's dimmers at full in the momentary owner** (`highlight` on the selection, While held by default, or Toggle), the fixture sheet's Highlight on the shared selection: nothing stays in the programmer, so Record never captures it. A toggled one is latched in `SurfaceHolds` until the next press. |
| D17 | **FX size, fade times and cue scroll.** `fxSize` sets the Amount of every Local FX on the subject's heads, the ring the lead FX's. `fadeTime(IN \| OUT)` sets the surface's own fade times (`SurfaceFadeTimes`, desk-wide, runtime only, 0–600 s): the fade in is given to a cue the surface records, the fade out taken by a surface Clear or Release whose own fade is 0 — the programmer fade the browser keeps is the browser's alone. `cueScroll` steps a stack's standby (the playhead's with no subject) a cue a detent, over the live cue and no further than the stack's ends; its ring shows where the cue on deck sits. |
| D18 | **A speed master is nudged by steps** (`tempoNudge(bpmPerStep)`, default 1 BPM a detent, at most 10): `SpeedMasterBank.nudge` moves the tempo that runs, held within 20–300; the ring shows the tempo across 20–300 so the device counts on from it. |

## 3. Out of scope

The first cut left the playback level, fine and the programmer encoders out (§6 says why that was
reversed). Nothing in the acceptance layout is out of scope now.

## 4. Acceptance

Apply the whole layout in the task to the Sleeping Beauty show through `set_surface_mapping` on a desk
standing up from its cloud repo (`scripts/cloud-session.sh`), dry run first, then for real, and read it
back with `get_surface_mapping`. Every control is bound.

## 5. Tests

- `McpBuskLayoutTest`: every operation, a multi-page batch, refusals all at once and nothing written,
  dry run, one History entry.
- `McpBuskPadsTest`: insert at a position, move within and between banks and pages, `pal:` ids, dry run.
- `McpSurfaceToolsTest`: position names round-trip, friendly subjects, refusals, dry run, the record
  guard, hold to fire stored, one History entry, `list_surfaces` against a fake registry.
- `SurfaceDispatchTest`: hold to fire fires after the hold and not on an early release.
- `SurfaceShowFunctionsTest`: the four show functions through `DefaultSurfaceActions`.
- `ControlSurfaceRegistryTest`: the position rules.
- `SurfaceEncoderFunctionsTest`: D14–D18 through the dispatch — a playback level from a fader and a
  button, fine's quarter steps and its While held, Highlight held and toggled, nudge and cue scroll by
  the encoder's change, FX size and the fade times across their range.
- `SurfacePlaybackFunctionsTest`: the same against a real show — a playback level composes at its
  weight, survives Clear and is not recorded; a surface Record takes the fade in; Highlight; nudge; cue
  scroll over the live cue and to the ends.
- `SurfaceFeedbackPublisherTest`: an encoder in fine is not echoed, takes any move, and is shown its
  value again when fine goes off.

## 6. Outcome

D1–D13 landed as written above, with the corrections folded in. Two things found on the way:

- A pad with no record (one a deleted record left behind) on a page `set_busk_layout` edits goes, since
  the page is rewritten from its DTO, which drops such a pad.
- The catalogue lists the show functions after `look`, so a stack dragged onto a button is still offered
  GO first.

The first cut left the playback level, fine and the programmer encoders to follow-ups: those controls
went unbound (a programmer `level` on a playback fader would be swept by Clear and recorded into cues),
and `locate` and `tempo` stood in for Highlight and the nudge. An acceptance layout with holes in it
was not the ask, so D14–D18 were built in the same PR and the follow-ups closed
(`FU-SURFACE-PLAYBACK-LEVEL`, `FU-SURFACE-ENCODER-FINE`, `FU-SURFACE-PROGRAMMER-ENCODERS`):

- `playbackLevel` (`fx/PlaybackLevels.kt`) for the house-lights and hazer faders and the hazer's
  to-zero button.
- `fine` on encoders 1–8's pushes on layer B (`midi/EncoderModes.kt`), `level` writing between the
  7-bit steps.
- `highlight` on layer B's row 3 strip 4, where `locate` stood in.
- `fadeTime` IN and OUT, `fxSize` and `cueScroll` on layer B's encoders 9, 10, 12 and 16.
- `tempoNudge` on layer A's encoder 7, where `tempo` stood in.

Acceptance: the whole layout, 85 mappings, applied to Sleeping Beauty (project 23) through
`set_surface_mapping` — dry run, which changed nothing, then for real as one History entry — and read
back with `get_surface_mapping`: every control bound, no row with a health problem. Low smoke's fader
(layer B fader 8, and its select) drives `low-smoke-ch1` with a `level`: a fogger's first channel is its
output by convention and the fan only moves the smoke it makes, but nothing in the show says what Ch2
does, and a fader binds one fixture or group while no group holds both, so the operator should confirm
it. The run's answers are in the PR description.
