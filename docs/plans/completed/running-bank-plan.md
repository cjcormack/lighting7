# The Running bank: what's running, where you put it, at a size that holds

> **Document status: DONE, 2026-12-06 — sessions 1–3 merged.** Planned 2026-12-05, written from the design page Chris and Claude went
> through that day, with his answers to its two questions, both as recommended. Three sessions, each
> one PR, each stacked on the one before while that one is unmerged, each run by `/next-session`
> (§5). The page and the record are in [`running-bank-design/INDEX.md`](running-bank-design/INDEX.md).
>
> This document is the engineering half. Where it and the page disagree, this plan wins on
> behaviour and the page on layout and copy.

## 1. Context

Chris's two notes, 2026-12-05, from a screenshot of the busk view with one stack running: the pads
move when a stack starts, stops or changes what it shows, because the Running strip above them
changes height; and the strip shouldn't be on every busk page.

What the code says, read at `2e0c4c5`. `F/` is `frontend/src`, `K/` is
`src/main/kotlin/uk/me/cormack/lighting7`.

- **The strip.** `F/components/busking/RunningStrip.tsx` (show-run-fixes plan, session 5).
  `RunningStripView` returns `whenEmpty` (null on the busk view) with nothing live, so
  `F/components/busking/BuskingView.tsx` (`<div ref={runningRef}><RunningStrip … /></div>`, under
  the page strip, not in Rig focus or edit mode) inserts and removes a card's height above the pads
  on the first GO and the last Release. `runningStacks` orders busk stacks, then a show stack still
  on off the playhead, then the playhead. `revealRunningCard` scrolls a card into view; the cue
  pad's *in Chase A · 2 / 4* line calls it through `padBehaviour`'s `onRevealStack`.
- **The card.** `RunningCard` is `w-[230px]` with no fixed height. Its glyph row is `flex-wrap`
  and holds the at-end glyph, a busk stack's adds / replaces, and `RunTime`, which draws
  *fading 2.1 s* or *next in 1.2 s* only while a fade or a follow runs; with both settings glyphs it
  wraps at 230 px. The strip's flex row stretches every card to the tallest. The playhead's card has
  a *playhead* glyph in its name row and one *Show view* button.
- **The stack pad.** `StackFace` in `F/components/busking/BuskPad.tsx`, in `STACK_SHELL`
  (`min-h-[84px]`): name, live cue, *→ next*, and `StackCountdown`, a fourth line drawn only while
  `auto` counts, which takes the pad past 84 px. `StackFadeBar` is absolute and adds no height. A
  cue pad keeps its *in Chase A* line's room (`ui-busk.md` §"The busk layout").
- **The overview panel.** `F/components/RunningOverviewPanel.tsx` wraps the same strip;
  `F/Layout.tsx` hides it on any `/busk` path (`!pathHasSegment(location.pathname, '/busk')`) so the
  strip isn't drawn twice. Its descriptor is `running` in `F/components/overviewPanels.tsx`.
- **The layout model.** `K/models/buskLayout.kt`: `busk_banks` has `name`, `solo`, `flow` (a
  `BuskFlow` name in a `varchar`, default `WRAP`, no CHECK) and `uuid`. The layout PUT
  (`applyBuskLayout`, `K/routes/projectBusk.kt`) validates shape, identity and references, and
  `BuskLayoutBank` defaults `flow` to `"WRAP"`. `appendBuskPad` appends a pad to a bank by id: the
  *Add to busk page* menu (`F/lib/buskAdd.ts`, `BuskPagePicker`) and `set_busk_pads`'s `ADD`
  (`K/ai/BuskPadTools.kt`) reach it. `get_busk_pads` writes each bank's `name`, `solo` and `flow`.
- **The edit model.** `F/lib/buskLayout.ts`: a record dragged from the palette (`palette:<kind>:<id>`)
  lands only on a pad target (`dropPad`); a bank dragged by its grip lands under a bank, in a
  gutter or on the new-row zone (`dropBank`). `toLayoutRequest` is the one place ids are read.
  `F/components/busking/LibraryPalette.tsx`'s Library tab lists records; `BuskBank.tsx`'s header
  has the name field, the Solo switch and a menu of column width, Flow, Duplicate and Delete.
- **OSC** addresses a pad as `/busk/…/bank/<n>/…` by the bank's index on its page
  (`K/osc/OscAddresses.kt`), counting every bank.
- **Sync.** `BuskBankJson` (`K/sync/dto/SyncDtos.kt`) has `uuid`, `sortOrder`, `name`, `solo`,
  `flow` with no defaults (`sync-engineering.md`: structural fields always written) and `pads`.
  The writer is at `formatVersion = 62` (`SUPPORTED_FORMAT_VERSION`, `K/sync/ProjectImporter.kt`).
  The importer reads an unknown flow as `WRAP`. `RichProjectFixture` builds a busk page with
  off-default structural fields.

## 2. Decisions

| # | Decision |
|---|---|
| D1 | **A bank has a kind, `PADS` or `RUNNING`.** `busk_banks.kind`, a `varchar` with default `PADS`, as `flow` is. A `RUNNING` bank holds no pads: the layout PUT refuses one with pads, and `appendBuskPad` refuses to append to one. |
| D2 | **A Running bank shows the live stacks** in `runningStacks`' order: busk stacks, a show stack still on off the playhead, the playhead. GO, Back and Release are the strip's, and the playhead's card has *Show view*. |
| D3 | **Leave out stacks with a pad on the page** (Q2): `busk_banks.off_page_only`, default true, read only on a `RUNNING` bank. A stack is on the page when any `PADS` bank on it holds a stack pad for it. The bank's header says *N on this page*; a tap on it highlights those pads. |
| D4 | **One line, fixed height.** A Running bank's cards sit in one row that scrolls sideways; with no card to show it draws a placeholder of the card's height (*Nothing running*, or *Nothing else running · N on this page*). `solo` and `flow` are stored but neither read nor shown on a `RUNNING` bank. |
| D5 | **The card has one height in every state** (§4): six rows, none wrapping; the fade or countdown time in a fixed slot on the bar's row; the playhead's *playhead* glyph on the settings row and *Show view* in the transport row. |
| D6 | **The stack pad reserves its countdown line** in every state, and its shell's minimum is the four-line height. |
| D7 | **Placing one:** a *Layout* section heads the Library tab with one row, *Running*, dragged as a bank is: under a bank, into a gutter, or onto the new-row zone. It makes a new `RUNNING` bank named *Running*. A page may hold more than one. |
| D8 | **The strip leaves the busk view**, and existing pages get no Running bank (Q1). The Running overview panel opens on a busk page that shows no Running bank, and stays shut on one that does. |
| D9 | **The cue pad's *in Chase A* line** goes to the stack's card in a Running bank on the page; else to the stack's own pad on the page, highlighted; else it opens the Running overview panel at the card. |
| D10 | **A `RUNNING` bank keeps its place in the bank count** OSC numbers by, as an empty bank does, so placing one renumbers later banks exactly as placing any bank does. |
| D11 | **Named *Running bank*** on screen and in docs; `RUNNING` on the wire and in the archive. A glossary row. |

The plan adds two of its own:

- **P1 — No show-path change.** Nothing here touches a press, a stack, the cook or the output. The
  Running bank reads the run state the backend already broadcasts (`useStackRun`) and sends the
  strip's requests; the backend learns a stored kind and two refusals.
- **P2 — An edit never loses the kind.** Every client path that writes a page (`toLayoutRequest`,
  duplicate, the first-open generator, `set_busk_pads`) keeps a bank's `kind` and `offPageOnly`, and
  the server's `BuskLayoutBank` takes either left out as the named bank's stored value, and as `PADS`
  and true on a new bank, so a client that predates them writes pad banks as before and loses no
  Running bank's kind. Session 2 lands the wire and the client's carrying of it together.

## 3. The model

### A bank

| Field | Column | Wire (`BuskBankDto`, `BuskLayoutBank`) | Archive (`BuskBankJson`) |
|---|---|---|---|
| kind | `busk_banks.kind`, `varchar(16)`, default `PADS` | `kind: "PADS" \| "RUNNING"`; omitted on a layout write keeps a named bank's, and a new bank's is `PADS` | `kind`, default `PADS`, so omitted for a pad bank |
| off-page only | `busk_banks.off_page_only`, `bool`, default true | `offPageOnly`; omitted on a layout write keeps a named bank's, and a new bank's is true | `offPageOnly`, default true |

Both columns are additive (`createMissingTablesAndColumns`), so no migration step. Unlike the other
structural fields, both archive fields **have** defaults: an archive written before them must still
decode, and a pad bank's JSON stays byte-for-byte what it was.

### Sync

A v62 reader drops both keys (`ignoreUnknownKeys`) and imports a Running bank as an empty pad bank
named *Running*, then writes that back on its next push: a degraded record
(`sync-engineering.md`, v8 and v13). So the writer and `minReader` move to the next free version, as
the recent entries in `SyncDtos.kt` do. An unknown kind on import reads as `PADS`, as an unknown
flow reads as `WRAP`.

## 4. UX

On the page (`running-bank-design/running-bank.html`):

- **The card,** 230 × 148 px: a live dot and the name; the live cue and its place
  (*Q3 XMAS · A (slow) · 3 / 5*); *→ next* (or *→ release*, *last cue*); the bar, with a 66 px slot
  on its right reading *2.1 s* in green while the fade runs, *next 1.2 s* in amber while a follow
  counts, blank otherwise, in `tabular-nums`; the settings glyphs on one line; Back, GO, Release, or
  *Show view* for the playhead.
- **The Running bank:** the bank header (name; *N on this page* when the filter leaves stacks out),
  then one row of cards scrolling sideways, or the placeholder at the card's height.
- **Editing it:** grip and name field as any bank; *Only stacks off this page* in Solo's place; the
  menu has column width, Duplicate and Delete, no Flow; the body draws the placeholder, never live
  cards.
- **The stack pad:** four lines in every state, the fourth blank unless a follow counts.

## 5. Implementation — three sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the
previous session's branch while that PR is open (on `main` once merged), records the previous
session's PR and head SHA in the table below, and hands the session to `/verified-ship`. A session
ends with its checks green (§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written,
and its row marked *in review* with its branch. A session's PR is titled
*Running bank: session N — title*. Never merge a later session's PR before an earlier one.

Session 1 stands alone: the cards and the stack pad stop changing size, though the strip still
appears and disappears. Session 2 puts the kind on the wire with nothing yet drawing it. Session 3
draws the bank and removes the strip.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | Fixed heights | merged | `claude/nifty-cannon-nhry4x` | [#540](https://github.com/cjcormack/lighting7/pull/540) | 596466b |
| 2 | A bank's kind | merged | `claude/wizardly-hypatia-l80k59` | [#541](https://github.com/cjcormack/lighting7/pull/541) | 6cdd2f8 |
| 3 | The Running bank on the page | merged | `claude/gifted-archimedes-80vxyb` | [#545](https://github.com/cjcormack/lighting7/pull/545) | f1ed55d |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — Fixed heights

- **The card (D5, §4):** in `F/components/busking/RunningStrip.tsx`, `RunningCard` takes a fixed
  height; `RunBar` and the time share one row, the time in a fixed-width right-aligned slot
  (`tabular-nums`) that `RunTime` fills with the short forms (*2.1 s*, *next 1.2 s*) or leaves
  blank; the settings row (`Glyph`s) loses `flex-wrap` and clips; *playhead* moves to the settings
  row; *Show view* sits in the transport row at the buttons' height. `RunningStripView` and the
  overview panel change only by the card. Export `RunningCard` and `runningStacks` for session 3 if
  they aren't already.
- **The stack pad (D6):** `StackFace` in `F/components/busking/BuskPad.tsx` draws its fourth line in
  every state (blank when stopped, empty or not counting); `STACK_SHELL`'s minimum becomes the
  four-line height. The drag ghost (`run == null`) draws the same four lines.
- **Tests:** `RunningStrip.test.tsx`: a card renders the same rows fading, counting and holding (the
  time slot present and blank when idle; no wrap class on the settings row), and the playhead's card
  has the same row structure with *Show view*. jsdom has no layout, so assert structure and classes,
  not pixels. A `BuskPad` test that a stack pad's countdown line exists, blank, when stopped.
- **Docs:** `frontend/docs/ui-busk.md` §"The busk layout" (the strip's card and the stack pad's
  reserved line).
- **Checks:** `npm run check:quick` in `frontend/`. No backend change.

### Session 2 — A bank's kind

- **The columns (D1, D3, §3):** `kind` and `offPageOnly` on `DaoBuskBanks` / `DaoBuskBank` in
  `K/models/buskLayout.kt`, with a `BuskBankKind` enum beside `BuskFlow`, and the model's KDoc.
- **The routes (D1, P2):** `BuskBankDto` and `BuskLayoutBank` carry both, defaulted; `applyBuskLayout`
  refuses an unknown kind and a `RUNNING` bank with pads (`BUSK_LAYOUT_INVALID`, naming the bank);
  `appendBuskPad` refuses a `RUNNING` bank with its own 400 code, which `set_busk_pads`' `ADD`
  reports per change. `get_busk_pads` writes `kind` (and `offPageOnly` for a Running bank), and
  both tools' descriptions say a Running bank holds no pads.
  *As built:* the code is `BUSK_BANK_RUNNING`, and `set_busk_pads` refuses a `MOVE` into a Running
  bank as well as an `ADD`. `set_busk_layout` (`K/ai/BuskLayoutTool.kt`, which landed after this
  plan was read) rewrites a whole page from its DTO on every edit, so it is a page writer under P2:
  it carries both fields and takes them on `ADD_BANK` and `SET_BANK`. `BuskLayoutBank`'s two fields
  are nullable rather than defaulted: a default would have a client that predates them turn a named
  Running bank back into a pad bank, so a field left out keeps the stored value and only a new bank
  takes `PADS` and true.
- **Sync (§3):** `BuskBankJson.kind` and `offPageOnly` with defaults; `ProjectExporter` and
  `ProjectImporter` carry them (an unknown kind reads `PADS`); the writer and `minReader` move to
  the next free version with a comment in `SyncDtos.kt`; `RichProjectFixture` gains a `RUNNING` bank
  with `offPageOnly = false`; `ProjectRoundTripTest` and the clone test see it.
- **The client's carrying (P2):** `F/api/buskApi.ts`'s `BuskBank` gains `kind` and `offPageOnly`;
  `toLayoutRequest`, `newBank` (kind `PADS`), `duplicateBank` and `libraryStarterLayout` keep or set
  them; `F/lib/buskAdd.ts` leaves `RUNNING` banks out of the *Add to busk page* choices; a pad drop
  onto a `RUNNING` bank's body or pads is refused in `dropTargetFor` / `dropPad` (nothing draws one
  yet, but the model refuses it now). The busk view draws nothing new: a `RUNNING` bank from the
  archive or a test draws as an empty bank until session 3.
- **Tests:** `routes/` busk layout tests (round-trip of both fields; a Running bank with a pad
  refused; append to one refused; a request without the fields writes `PADS`, true); the AI tool
  tests for `get_busk_pads` and `set_busk_pads`' refusal (in `mcp/`, not `ai/`: `McpBuskPadsTest`,
  and `McpBuskLayoutTest` for `set_busk_layout`); `ProjectRoundTripTest` and the clone test;
  a sync test that an archive with `kind: "RUNNING"` and an unknown kind import as `RUNNING` and
  `PADS`; `buskLayout.test.ts` (`toLayoutRequest` keeps both, duplicate keeps both, a pad drop on a
  Running bank is refused) and `buskAdd.test.ts`.
- **Docs:** `docs/lighting-composition-model.md` §"The busk layout"; `docs/sync-engineering.md`, the
  version's section; `docs/api-reference.md` where it lists the busk layout's bank fields and codes;
  `docs/mcp-engineering.md` if it describes the busk tools' bank fields.
- **Checks:** `./gradlew compileTestKotlin`, then `./gradlew test --tests` for `routes.*`, `sync.*`
  and `mcp.*`; the full `./gradlew test` locally, since a `formatVersion` moves; `npm run check:quick`
  in `frontend/`.

### Session 3 — The Running bank on the page

- **The bank (D2–D4, §4):** `RunningBank` in `F/components/busking/`, drawn by `BuskPage.tsx` for a
  `RUNNING` bank in place of `BuskBankCluster`: the header (name; *N on this page*), one row of
  session 1's cards in a sideways scroller (`overscroll-contain`), the placeholder at the card's
  height, the off-page filter over the page's stack pads. In edit mode: grip, name field, the
  *Only stacks off this page* switch, the menu without Flow, the placeholder body, and the bank
  draggable as any bank.
- **Placing (D7):** a *Layout* section heading `LibraryPalette`'s Library tab with the *Running* row;
  a new drag id for it (`F/lib/buskLayout.ts`), parsed as a bank-shaped source so `dropBank`'s
  targets take it and mint `newBank('Running')` with kind `RUNNING`; `BuskEditProvider`'s `canLand`
  follows.
- **The strip leaves (D8):** `BuskingView` drops `RunningStrip` and `runningRef`; `Layout`'s rule
  for the Running overview panel becomes "not while the busk view shows a Running bank", from a
  small per-window fact the busk view writes (beside `F/lib/buskWindow.ts`'s, or a flag in
  `F/store/busk.ts`; the session picks, and says which).
- **The line and the highlight (D3, D9):** `onRevealStack` tries the card in a Running bank on the
  page, then the stack's pad on the page, then opens the overview panel and reveals the card there.
  The highlight on a pad is a short-lived ring, used by both this and *N on this page*, and off
  under `prefers-reduced-motion` beyond a static ring.
  *As built:* the per-window fact is `F/lib/runningPanel.ts`, a sibling of `buskWindow.ts` held in
  memory rather than `sessionStorage` (the mounted busk view writes it and clears it on unmount), and
  it also carries the line's request to open the panel at a card. The busk view counts as showing a
  Running bank while its page holds one and the page is drawn, so Rig focus offers the panel.
  The plan missed that `Layout` draws no overview panel while chromeless (Immersive, and Show and
  Busk on a phone), where the strip used to be the only answer to "what is running?". So `Layout`
  also writes whether it can draw the panel, and where it cannot, the busk view keeps drawing the
  strip above the pads on a page without a Running bank, holding a card's height with a
  *Nothing running* placeholder while nothing runs; D8 holds on the chromed desk. The app bar's
  *Running* toggle (and its palette row) is disabled while the busk view draws a Running bank. The line
  tries a card anywhere on the page (a Running bank, or that strip), then the stack's pad, then the
  panel, and asks for the panel only while it can open: drawable, and not held shut by a Running
  bank. Otherwise it scrolls to and rings the page's Running bank or strip, which is also what a
  Running bank on the page without the stack's card answers. The panel opens with `show`, never
  `toggle`; a request is dropped once the panel cannot answer it, is spent only when its card is
  revealed (the body watches for the cards to render), and lapses after two seconds. Each highlight
  is a new generation, so a second tap flashes the ring again.
  `canLand` lives in `F/components/busking/buskDnd.ts`, not `BuskEditProvider`; the *Running* row
  drags as `busk-layout` with the id `layout:running`, and `newRunningBank()` mints the bank.
  `RunningStrip.tsx` stays for the overview panel, and its card buttons' requests became
  `useRunningControls`, which the busk view hands the bank through `PadBehaviour.running`.
- **Glossary (D11):** a `done` row for *Running bank* in `docs/glossary.md` keyed to
  `frontend/docs/ui-busk.md`, and the Running strip's mention retired where docs name it.
- **Tests:** `RunningBank.test.tsx` (order, the filter on and off, the count, the placeholder's two
  texts, editing draws no live cards); the palette's *Running* row and its drop in
  `buskLayout.test.ts`; `BuskingView` no longer draws the strip; the `Layout` panel rule both ways;
  the line's three destinations.
- **Docs:** `frontend/docs/ui-busk.md` (§"The busk layout": the Running bank replaces the strip's
  paragraph; the cue pad's line); `frontend/docs/ui-shell.md` where it lists the overview panels and
  says the Running panel is shut on the busk view.
- **Checks:** `npm run check:quick` in `frontend/`. No backend change.

## 6. Migration

- **Schema:** two additive columns on `busk_banks` (session 2). No one-shot step, no
  `SCHEMA_USER_VERSION` move.
- **Sync:** session 2 takes the next free `formatVersion` when it runs and moves `minReader` with
  it. Another plan (pyro) may take a version first; take the next free one.
- **Pages:** none change (Q1). After session 3, a page shows a Running bank only once the operator
  places one; until then the overview panel answers "what is running?".

## 7. Explicitly out of scope

- Adding a Running bank to existing pages, in a step or on first open.
- A Running bank on a surface or the phone, and an OSC address for a card.
- Choosing which stacks a Running bank shows beyond the off-page switch (by name, busk only, no
  playhead).
- Changing what the strip's GO, Back and Release send, or the overview panel's own layout.
- Any other layout element kind (a clock, a note); D1's column leaves room.

## 8. Follow-ups

No session touches a gate in `followups.md`: nothing adds a WS command, touches the FX tick or the
Art-Net path, or adds a consumer of attribute lookup. Session 1 files nothing. If session 3's panel
rule needs more than a per-window fact (for example, a second desk screen on the busk view), it
files the gap rather than widening the scope.

## 9. Verification

- **Session 1:** on the desk, an auto-following busk stack runs through three cues and the pads
  under the strip don't move after the strip first appears; a stack pad whose follow counts keeps
  its row's height.
- **Session 2:** a page with a Running bank made through the layout PUT survives an edit in the
  busk view, a push and a pull to a second desk; an older desk refuses the repo.
- **Session 3:** Chris places a Running bank beside Bank 1 on Page 1, leaves Page 2 without one,
  and runs a stack from its pad, one from MIDI and the show: Page 1's pads never move, the bank
  shows the MIDI stack and the playhead with *1 on this page*, and Page 2 offers the Running
  overview panel.
