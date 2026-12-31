# Looks in cues: change it in the cue first, and share it when you say so

> **Document status: PLANNED, 2026-12-24.** Written from the design page Chris and Claude went through
> that day, agreed at its last question. Five sessions, each one PR, each stacked on the one before while
> that one is unmerged, each run by `/next-session` (§5). The page and the record are in
> [`looks-in-cues-design/INDEX.md`](looks-in-cues-design/INDEX.md).
>
> This document is the engineering half. Where it and the page disagree, this plan wins.

## 1. Context

A cue is an ordered stack of layers, each a Look or a palette, with the cue's own values and FX on top. For
the pantomime that was given up: on 8 December every Look in Acts 1 and 2 was flattened into its cues, 98 Look
layers in 61 cues. This is `AP-LOOKS-IN-CUES` in [`after-panto-plan.md`](after-panto-plan.md), whose session 8
designed this plan. Chris gave three reasons: the cue could not be seen whole, an edit reached other cues or
might have, and it was work to find which Look held a value.

What the code does, read at `917bb7bd2`. `K/` is `src/main/kotlin/uk/me/cormack/lighting7`, `F/` is
`frontend/src`.

- **No programmer view shows a whole cue and edits it.** *Output* shows everything and is read-only. *Local*
  edits, but draws a dash where a Look gives the value. A focused layer shows one Look
  (`F/components/programmer/ProgrammerScope.tsx`, `scopedCellValue.ts`).
- **The per-cue exception already exists.** The cook lays the cue's own values over every layer
  (`K/fx/CueComposer.kt`). In the programmer, `ProgrammerStore` keeps the layers' slot beneath the operator's,
  so taking the operator's value off brings the Look's back.
- **Nothing says it happened.** The cooked answer names only the winner (`K/routes/cueCooked.kt`). The Show
  view's cue editor remembers what an own value covers only while it is open. The programmer can list a whole
  stack of values, but for one cell at a time (`programmer.keyStack`).
- **Editing a focused Look is live in every cue using it** (`PUT looks/{id}`, `K/routes/lookRepublish.kt`),
  with no warning. The Look's answer already carries `usedByCueIds` and `usedByCueNames`.
- **A layer's *Amount* is not a level.** It mixes the whole layer with what is beneath, colour included
  (`docs/lighting-composition-model.md` §"Blending").
- **A Look's FX run or not with their layer.** Changing one for a single cue means *Detach*, which turns the
  whole layer into the cue's own values and FX.

## 2. Decisions

Agreed with Chris, 2026-12-24.

| # | Decision |
|---|---|
| D1 | **One grid, all editable.** *All* replaces *Local* as what the programmer opens on: the Looks' values and your own together, exactly what Record would take. *Yours* narrows it to your own. *Output* stays, read-only, for the whole stage. |
| D2 | **Typing in *All* or *Yours* stays in this cue.** An own value over a Look's has a blue edge and a violet corner, and names the Look and the value underneath. *Back to the Look* takes yours off. |
| D3 | **Sharing is a second, named step.** *Put into the Look…* moves your value into the Look, first naming the cues that will change and those that keep a value of their own. Nothing moves in the cue you are in. |
| D4 | **It reaches the stage.** A running cue that uses the Look changes at once, as with any Look edit today, so the count says if one is running. |
| D5 | **The top Look is the one named and written to** when several set the same value. A value no Look in the cue sets can be added to any Look in the cue. |
| D6 | **Opening a Look to edit it stays**, and says at the first edit how many cues it reaches. *Keep it in this cue* is the first choice. |
| D7 | **Each Look has a level in the cue**, 0 to 100%, scaling that Look's intensity and never its colour or position. Own values are not scaled. On a head with no dimmer it dims the colour, its only intensity. Going brighter than the Look takes values of your own. |
| D8 | **A Look's FX can be changed or left out in one cue.** Changing one gives the cue its own copy and leaves the Look's out. The rest of the Look stays shared. |
| D9 | **A later edit to the Look leaves a cue's own values standing**, and the rest of the cue follows it. The edit says how many cues change and which keep values of their own. |
| D10 | **Update offers the same change to other cues** that hold the same old values on the same heads as their own values. None is ticked to begin with, and one ⌘Z takes back the lot. |
| D11 | **The Show view's cue editor and Claude get D2, D3 and D7 too.** P12 adds D8. |
| D12 | **The layer model stays, and no show is converted.** Cues with Looks open in the new grid as they are, every level at 100%. Flattened cues stay flattened. |

This plan's own, settled in writing it and not asked:

- **P1. "Nothing moves" is checked, not assumed.** The desk works out the cue with the Look changed and your
  value gone. If that is not what the cue shows now, because of a palette above the Look or a layer's mask,
  blend or *Amount*, *Put into the Look* is refused with the reason and nothing is written.
- **P2. The other cues are counted the same way.** Each cue using the Look is worked out before and after, so
  a cue whose own value or higher layer hides the change is listed as keeping its own.
- **P3. The cue you are in is saved by Update, as now.** *Put into the Look* writes the Look at once and takes
  the value out of the programmer. An included cue's own row for it goes when Update writes the cue, as after
  *Make layer*. Undo works as it does for *Make layer*.
- **P4. A palette layer is named but never written to.** Its value is coloured and named like a Look's, and
  typing over it is an own value. Palettes are edited where they are now, and have no level.
- **P5. The level scales what the grand master scales:** dimmer and UV, and the colour mix of a head with no
  dimmer. Strobe is left alone. A Look's FX on those are scaled too, or a chase in a Look at 50% would still
  peak at full.
- **P6. A level of 0 is not a disabled layer.** The Look still gives its colour and position, and its other FX
  run.
- **P7. Putting a value into a Look below 100% stores the value divided by the level.** If that is more than
  full, or the level is 0, it is refused: *raise its level first*.
- **P8. An FX left out is remembered by its uuid.** Editing it in the Look keeps it left out, even where Include
  and Update change its type, since that keeps the row. If it is deleted, or the Look is written with another FX
  in its place, the mark matches nothing and is ignored, so the new FX runs.
- **P9. The offer at Update covers a changed value only:** one that had an old value in the included cue and
  has a new one. Values added or taken off, FX and layers are not offered. It needs an included cue (Mode A).
- **P10. What matches is the stored value.** A palette reference matches only the same reference. A group's
  row matches only when the change covers the whole group alike. A cue holding some of the old values is
  listed with how many, and only those change.
- **P11. *Local* leaves the programmer's grid and its commands, and *Yours* replaces it.** The surface
  editor's *Writes to Local* and *Local FX* mean the programmer's own tier and keep the word.
- **P12. The Show view's cue editor and Claude get D8 too.** The page lists only D2, D3 and D7 for them.
- **P13. An FX that leaves its layer keeps the layer's level.** Changing an FX of a Look at 50%, or detaching
  that Look, gives an own FX with a level of 50%, scaled by P5's rule, so the level moves nothing on stage. It is
  shown with the FX, can be changed there, and no longer follows the Look's. An FX that drives no intensity
  keeps none. A Look's FX can hold one, so *Make layer* and Record keep it. An FX palette cannot, so
  recording one says that the level is dropped.
- **P14. A Look's chase runs on through a GO between two cues that share the Look at different levels.** Its
  phase is kept, and its level moves over the cue's fade, or at once on a snap. A layer's level is no part
  of what makes two FX the same.
- **P15. *Put back* never removes an own FX.** Nothing stored says which own FX was the copy, so the desk names
  any on the same target and attribute, and removing one is a separate press.
- **P16. Every way of writing a Look gives D9's counts.** Record and Update into a Look show them before they
  write. Claude's Look-editing tools give them in the answer.

## 3. What is stored

Two fields on the cue's layer and one on an FX, all in one sync version (session 3).

| Field | Where | What | Default |
|---|---|---|---|
| `level` | the cue's layer (`cue_layers`, `CueLayerJson`) | The Look's level in this cue, 0 to 1 (D7) | 1, omitted from the JSON |
| `fxLeftOut` | the cue's layer | The uuids of the Look's FX this cue leaves out (D8) | none, omitted from the JSON |
| `level` | a cue's own FX and a Look's FX | The level it kept when it left a layer, 0 to 1 (P13) | 1, omitted from the JSON |

All are additive columns, so no migration is needed. A palette's layer holds neither of its two. A clone, a
snapshot restore and undo carry all three through the exporter and importer. Apart from its level, the changed
copy of an FX is an ordinary FX of the cue's own, with no link to the Look's.

A GO reads them with the layer and FX rows it already reads, so it makes no more queries.

## 4. Meeting other plans

- **UI latency** ([`ui-latency-plan.md`](completed/ui-latency-plan.md)) redraws the sheets and sets the save rules. The
  grid and the cue editor here follow what has landed by then: an edit drawn at once, a refusal taken back,
  and only the cells that changed redrawn. Its session 6 edits the cue table and session 7 the Looks, so
  whichever is second reads the other's change.
- **Cue transitions** and **show schedule** each take a sync version. Session 3 takes the next free one (69 at
  the time of writing).
- **Stepped channels** changes how a value fades, not what a cue holds. Nothing here waits for it.
- **GO latency** ([`go-latency-plan.md`](completed/go-latency-plan.md)) moves a GO's reads to their own connections.
  Session 3 here adds nothing to them (§3). If its harness is on `main`, session 3 runs the warm GO scenario
  on both builds.
- **After-panto sessions 9 and 11** change the Controls column and group rows. Session 1 here keeps both
  working in *All* and *Yours*, in whatever form they have on `main`.
- **`FU-FE-SHARED-LOOK-EDIT-GUARD`** in [`followups.md`](followups.md#completed) is session 2's (D6).

## 5. Implementation: five sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the previous
session's branch while that PR is open (on `main` once merged), records the previous session's PR and head SHA
in the table below, and hands the session to `/verified-ship`. A session ends with its checks green
(§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written, and its row marked *in review* with
its branch. A session's PR is titled *Looks in cues: session N — title*. Never merge a later session's PR
before an earlier one.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | One editable grid | in review | `t3/looks-in-cues-session-1-one-editable` | [#662](https://github.com/cjcormack/lighting7/pull/662) | `4327c5df9` |
| 2 | Put into the Look | in review | `t3/looks-in-cues-session-2-put-into-the` | | |
| 3 | A level on each Look | planned | | | |
| 4 | A Look's FX in one cue | planned | | | |
| 5 | The same change in other cues | planned | | | |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session` fills *Branch*
when it starts a session, and *PR* and *Head SHA* for the previous one when it starts the next; whoever merges
the last fills its own.

### Session 1 — One editable grid

Takes D1, D2 and D11's part of D2.

- **The value beneath, from the desk:** the programmer's own entries say which layer's value they cover and
  what it is, whenever either changes. The cooked cue answers the same for its own rows, so it survives a save
  and a reopen. That replaces the cue editor's session-only *overrides*, an earlier call of Chris's that D11
  reverses.
- **The programmer (D1):** *All* is the opening scope, with *Yours* and *Output* beside it. A Look's cell has
  a violet edge, your own a blue one, and your own over a Look's a violet corner. The cell names the Look and
  its value.
- **Editing:** a value typed in *All* over a Look's cell starts from the Look's value and lands as your own.
  *Back to the Look* is in the cell's editor, and ⌫ does the same. ⌫ on a cell only a Look sets does nothing and says
  why.
- **The cue editor (D11):** the same corner, name and *Back to the Look*.
- **Claude (D11):** the tools that read a cue and the programmer say what an own value covers.
- **Unchanged:** a focused layer, *Output*, Blind, Fan, the selection surviving a change of scope, the fixture
  and group pages that mount the same table with no scope, and what Record, Include and Update write.
- **Tests:** what *All* draws against what Record writes, for a cue with two Looks, a palette and own values;
  a head, a group and a cell of a head each over a Look; an own value taken off showing the Look's again, on
  stage and in the grid; a Look edited elsewhere changing the value named underneath; Blind.
- **Docs:** `docs/lighting-composition-model.md`, `docs/websocket-engineering.md`, `docs/api-reference.md`,
  `docs/mcp-engineering.md`, `docs/glossary.md` (*All* and *Yours*, P11), `frontend/docs/ui-programmer.md`
  §"The programmer's scoped grid", `frontend/docs/ui-show.md` §"The cue editor".
- **Checks:** `fx.*`, `routes.*`, `plugins.*`, `ai.*` and `mcp.*`, which holds the tool tests; `npm run check:quick`.

### Session 2 — Put into the Look

Takes D3 to D6, D9, P16, D11's part of D3, and `FU-FE-SHARED-LOOK-EDIT-GUARD`.

- **The desk plans it, then does it (P1, P2):** one request answers which cues change, which keep their own
  and which are running, or the reason it is refused. A second, carrying what the first was asked, writes the
  Look and takes the own values off in one step. If the Look or the cue has moved since, it answers afresh.
- **The programmer (P3):** *Put into the Look…* on a cell and on a selection. With values from several Looks
  selected, it lists each Look with its own count. A value no Look sets asks which Look in the cue to add it
  to (D5).
- **The cue editor:** the same, on the stored cue: the Look and the cue's row change in one write and one ⌘Z.
- **Claude:** a tool that says what it would change, and does it only when told to go ahead.
- **The warning (D6, D9):** the first edit to a focused Look that other cues use is held before it is sent.
  *Keep it in this cue* lands it as your own value and goes back to *All*. *Change the Look* sends it, and the
  Look is not asked about again until it is next opened. A Look opened on its own, with no cue to keep it in,
  gives the counts and offers no *Keep it in this cue*.
- **The other ways of writing a Look (P16):** Record and Update into a Look show the same counts in their dialogs,
  and Claude's Look-editing tools answer with them.
- **Tests:** the refusals in P1; several Looks setting one value; a cue holding its own value and one with a
  higher layer, both listed as keeping theirs; a running cue moving and the included cue not moving; undo; the
  held first edit sending nothing to the desk; Record, Update and Claude writing a shared Look, each with its
  counts.
- **Docs:** `docs/lighting-composition-model.md` §"Editing a Look", `docs/api-reference.md`,
  `docs/mcp-engineering.md`, `docs/undo-engineering.md` if it needs a rule of its own,
  `frontend/docs/ui-programmer.md`, `frontend/docs/ui-show.md`; the Completed row for
  `FU-FE-SHARED-LOOK-EDIT-GUARD`.
- **Checks:** `routes.*`, `fx.*`, `history.*`, `ai.*` and `mcp.*`, which holds the tool tests; `npm run check:quick`.

### Session 3 — A level on each Look

Takes D7, D11's part of it, P13 for *Detach*, P14, and the three fields in §3.

- **Storage:** the columns, the layer's and FX's DTOs and JSON, the exporter and importer, the next free
  `formatVersion`, and Include, Update's change count, Record, cue copy, the Timeline's *Paste settings* and
  the MCP cue tools, which all list a layer's fields. The cook leaves out the FX in `fxLeftOut` from this session, so a desk that has the
  version also obeys it.
- **Copying a cue to another show** maps what it leaves out to the FX of the Look the copy uses there. Where that
  show already had a Look of the name, an FX is matched by its type, target and attribute, and one with no
  match is reported.
- ***Paste settings*** carries the level to any Look's layer, and what is left out only to a layer of the same
  Look.
- **The cook (P5, P6):** the level scales the Look's intensity before the layer blends, in cues and in the
  programmer's layers alike, and its FX on intensity with it. An own FX's level scales it the same way.
- **A GO (P14):** a shared Look's chase runs on, and its level fades with the cue.
- **The screens:** a level on each Look in the programmer's *Stack* table and the cue editor's *Looks* tab,
  dragged live in the programmer, and an own FX's level with the FX's other settings. The value named under your own is the scaled one, since that is what *Back
  to the Look* gives.
- ***Put into the Look* (P7)** allows for the level.
- **Detach (P13)** lands the scaled values, gives each intensity FX the layer's level, and leaves out what the
  cue leaves out, so none of these moves anything.
- **Tests:** a dimmer, a UV and a head with no dimmer; colour and position untouched; strobe untouched; an own
  value not scaled; a Look's dimmer chase at 50%, and the same after *Detach*, Record and *Make layer*; a GO between
  two cues sharing a Look at different levels, faded and snapped, with the chase in phase and no jump; 0%
  against disabled; P7's division and refusal; a cue copied to a show with and without a Look of the name;
  *Paste settings* onto the same Look and another; the round trip and clone with non-default values in
  `RichProjectFixture`; an older archive reading at 100%.
- **Docs:** `docs/lighting-composition-model.md` §"The cook step" and §"Blending" (level against *Amount*),
  `docs/sync-engineering.md`, `docs/api-reference.md`, `docs/mcp-engineering.md`, `docs/glossary.md`,
  `docs/fx-engineering.md`, `frontend/docs/ui-programmer.md`, `frontend/docs/ui-show.md`.
- **Checks:** a `formatVersion` bump, so the full suites run locally: `./gradlew test` and `npm run check`.

### Session 4 — A Look's FX in one cue

Takes D8, P8, P12, P13 for a changed copy, and P15. The fields and the cook's half are session 3's.

- **Leaving one out:** *Leave out here* on a Look's FX in the programmer's FX table. The layer keeps it in
  sight, marked as left out, with *Put back*.
- **Changing one:** editing a Look's FX outside a focused Look gives the cue its own copy, running on in
  phase at the layer's level (P13), and leaves the Look's out, in one step. An own FX runs above every layer's, so where that changes
  what is on stage, the desk says which FX it now covers, as *Make layer* does.
- **Put back (P15)** runs the Look's FX again, and names any own FX still on the same target and attribute, with
  *Remove* beside it.
- **The cue editor** lists the Looks' FX in its *FX* tab, which it does not today, with the same two actions.
  **Claude** can do both.
- **Unchanged:** *Detach*, an FX edited inside a focused Look (session 2's warning covers it), and a palette's
  FX.
- **Tests:** each action through Record, Include, Update and a GO; an FX on a live cue changed with no jump in
  phase or level, from a Look at 50%; the same Look in another cue still running its own; the Look's FX retuned,
  given another type by Include and Update, deleted, and swapped for another while left out (P8); *Put back*
  with an own FX on the same target, which stays and is named; undo.
- **Docs:** `docs/fx-engineering.md`, `docs/lighting-composition-model.md`, `docs/mcp-engineering.md`,
  `docs/api-reference.md`, `frontend/docs/ui-programmer.md`, `frontend/docs/ui-show.md`.
- **Checks:** `fx.*`, `routes.*`, `ai.*` and `sync.*`; `npm run check:quick`.

### Session 5 — The same change in other cues

Takes D10. It works on cues with no Looks, so it is what *Sleeping Beauty* gains as it stands.

- **Finding them (P9, P10):** Update's dialog, with a cue included, asks the desk which of the show's other
  cues hold the same old values on the same heads as their own rows. It answers with each cue's stack and
  number, how many of the changed values match, and whether it is running.
- **The offer (D10):** the cues are listed under this cue's own Update, none ticked, with *Tick all*. With
  nothing ticked, Update does exactly what it does today. A slow or failed search never holds up the Update.
- **Writing:** the included cue and the ticked ones in one request and one history entry. Only the matching
  values change, checked again as they are written, and a running cue changes at once.
- **Claude:** `update_from_programmer` names the matching cues in its answer, and writes to them only when
  they are named in the call.
- **Unchanged:** Update with nothing included (Mode B), and Update into a Look.
- **Tests:** an exact copy; a cue matching some of the values; the same value from a Look, not offered; a
  palette reference; a group's row changed whole and in part; a mask; a cue edited between the offer and the
  write; one undo for the lot; a running cue.
- **Docs:** `docs/lighting-composition-model.md` §"Record / Include / Update", `docs/api-reference.md`,
  `docs/mcp-engineering.md`, `frontend/docs/ui-programmer.md`; the Completed row for `AP-LOOKS-IN-CUES`; a
  `manual-validation.md` row for §6.
- **Checks:** `routes.*`, `history.*` and `ai.*`; `npm run check:quick`. It is the plan's last session: after
  its PR, `/next-session` §8 closes the plan.

## 6. Verification

- **Session 1:** include a cue with two Looks and read every value in it without leaving *All*.
- **Session 2:** change a front light in one cue, put it into the Look, and see the other cues named, then
  changed.
- **Session 3:** on the rig, bring a front-light Look down in one cue with one drag, with its colour
  unchanged.
- **Session 4:** slow a Look's chase in one cue, and GO to another cue using the Look with the chase as it
  was.
- **Session 5:** on a copy of *Sleeping Beauty*, repeat one of the changes made by hand in nine or ten cues,
  with one Update.
- **The whole plan:** the next show's cues are built from Looks and still hold them on opening night.

## 7. Explicitly out of scope

- **Making a Look from what several cues share**, declined for now.
- **Putting the pantomime's Looks back**, or converting any stored cue (D12).
- **A level above 100%** (D7), and a level on a palette (P4).
- **Putting an own FX into a Look.** Recording into a Look does that now.
- **The offer of D10 anywhere but Update.**
