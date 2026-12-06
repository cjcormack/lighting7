# Phone views: a landing page for a phone, Check, Notes and Control

> **Document status: DONE, 2026-12-06 — sessions 1–6 merged.** Planned 2026-12-05. Written from the design page Chris and Claude went
> through that day, with his answers to its nine questions and his agreement to the six calls the
> page lists as decided without asking. Six sessions, each one PR, each stacked on the one before
> while that one is unmerged, each run by `/next-session` (§5). The page and the record are in
> [`phone-views-design/INDEX.md`](phone-views-design/INDEX.md).
>
> This document is the engineering half. Where it and the page disagree, this plan wins on
> behaviour and the page on layout and copy.

## 1. Context

Chris's ask, 2026-12-05: a landing page for the desk on a phone, and views built for a phone, one
for focusing fixtures among them. He uses an iPhone, on the hall's Wi-Fi or through a remote
session.

What a phone gets today, walked on the hall desk at 375 × 812:

1. **The desk opens on the project's card grid.** Twenty cards, the list a desk monitor gets. The
   hamburger drawer is the only navigation.
2. **Programmer and Fixtures are the desktop sheets**, with most columns off the right edge.
3. **No way to bring one light up alone and step to the next.** Highlight lasts while a finger
   holds it, and the desk does not know it is on.
4. **Nowhere to write a note against a lantern.**
5. **The screen sleeps mid-job**, and a lost connection is a small chip.
6. **What already works:** the Show runner, Busk's narrow board, the fixture sheet as a bottom
   sheet, QR sign-in and Add to Home Screen.

What the code says, read at `022c9820`. `K/` is `src/main/kotlin/uk/me/cormack/lighting7`, `F/` is
`frontend/src`.

- **Landing.** `/` is `ProjectHomeRedirect` (`F/routes/ProjectHome.tsx`): the current project's
  home, else `/projects`. `F/routes/DeviceLoginPage.tsx` ends a QR sign-in with
  `window.location.assign("/")`, and the manifest's `start_url` is `/`, so all three ways in arrive
  there. Routes are declared in `F/App.tsx`, every app route a child of `<Layout/>`.
- **Chrome.** `F/Layout.tsx` draws the sidebar at `md` and up and a drawer below it; the app header
  carries the hamburger below `md`. *Immersive* (`F/lib/immersive.ts`) hides the sidebar, the header
  and the overview panels on the four live views: `useImmersive() && isLiveViewPath(pathname)`.
  While immersive, `F/components/ShowHeader.tsx` carries the drawer button through
  `MobileDrawerContext`.
- **Telling a phone.** `useCoarsePointer` (`(pointer: coarse)`), `useMediaMatch` (safe in jsdom),
  `useNarrowContainer`. The Show page swaps to `RunMobile` under a 600 px container
  (`MOBILE_RUNNER_THRESHOLD`, `F/routes/ShowPage.tsx`). A short viewport is 500 px, in five copies
  that `F/shortViewport.test.ts` pins. There is no `useIsMobile`.
- **What already suits a phone.** `F/components/runner/mobile/RunMobile.tsx` (BACK and GO in a
  safe-area footer); Busk's `narrow` board (`F/components/busking/BuskingView.tsx`);
  `F/components/fixtureSheet/PhoneSheet.tsx`, a bottom sheet at three heights, which
  `BuskFixtureSheet` mounts modal; `useKeyboardInset` (`F/components/editor/EditorSurface.tsx`).
- **Missing.** No `wakeLock`, no `navigator.vibrate`. Safe-area padding in `PhoneSheet`,
  `RunMobile` and `EditorSurface` only. `ConnectionStatus` (`F/connection.tsx`) hides while
  connected under a 620 px header. `index.html` already sets `viewport-fit=cover`.
- **Secure context.** A phone on the LAN reaches the desk at `http://<host>:8413`, which is not a
  secure context, so `navigator.wakeLock` is absent there (`docs/desk-screens.md` says the same of
  install and Keyboard Lock). A remote session is https, framed by the cloud's shell.
- **Highlight** is `F/components/fixtures-list/useHighlight.ts`: `programmer.set` to 255 on press
  and the old value, or `clearEntry`, on release. All in the browser.
- **Locate is the model for Check.** `K/show/LocateManager.kt` holds which targets are located and
  what each wrote. `applyLocate` (`K/routes/lightLocate.kt`) resolves the values with
  `LocateValueResolver.resolve(fixture, fittedMedia, storedLocate)`, keeps those whose
  `publishability` is `PUBLISHABLE` (a parked one is `PARK_MASKED`), and writes them with
  `engine.programmer.writeAttributes(ProgrammerOwner.LOCATE, …, absorbSideband = false)`. The
  toggle is REST and the state a WebSocket frame (`K/plugins/LocateSocket.kt`: "one outbound frame
  and no inbound"). `ShowCarry` carries the manager across a same-project reload. Clear resets it
  (`K/routes/programmer.kt`, `locateManager.reset()`), and a `clearEntry` prunes it.
- **Programmer owners.** `ProgrammerOwner` (`K/fx/ProgrammerStore.kt`): `web`, `surface`, `flash`,
  `locate`, `unpark`, `include`, `layers`. Recency arbitrates between owners, and clearing one
  owner's slot falls back to the next (`docs/lighting-composition-model.md` §"Ownership"). A slot
  written `touched = false` is skipped by `RecordSource.TOUCHED`; `RecordSource.ALL` still sees it.
  `UNTRACKED_OWNERS` (`unpark`, `flash`) is what a programmer step and undo leave out.
- **Blind** stages programmer writes: `ProgrammerWriter` publishes only while
  `!programmerStore.blind`.
- **One programmer and one selection**, shared by every client by decision
  (`docs/lighting-composition-model.md` §"Tier 2", `FU-PROG-PER-USER`, rejected).
- **Stepping today.** `selection.subselect`'s `NEXT` and `PREV` walk `K/state/BuskRigOrder.kt`,
  the busk rig's tiles in order. A fixture with no tile is not in it.
- **Where a lantern hangs.** `fixture_patches.rigging` and `stageX/Y/Z`, offsets in the rigging's
  frame when it has one; `riggings` has `sortOrder`, `lengthM` and its own yaw. A patch's other
  placements are `fixture_patch_placements`. `FixturePatchDto` (`K/routes/projectPatches.kt`)
  carries name, type, mode, address, rigging, `lanternType`, `gelCode`, groups and
  `extraPlacements`, and no free text.
- **Stored locate.** `POST /projects/{id}/locate/store` and `/locate/clear`
  (`K/routes/locateStore.kt`, `F/store/locate.ts`), the Patch list's *Set locate from current*.
- **The pads.** `PositionPads` (`F/components/fixtures-list/cells/PositionCell.tsx`), the fixture
  sheet's `PositionRow`, `StageJogPad` (`F/components/editor/StageJog.tsx`).
- **Why a light may not come up.** `grandMaster.state`, `rigSafety.state`, the venue hold
  (`venue.hold`, `VenueBehindBanner`), park (`parkState`, `PARK_MASKED`) and Blind
  (`programmer.blindState`) each already reach the frontend.
- **Art-Net.** `artNet.reachability` (`F/store/artNet.ts`, `useArtNetReachability`), read today
  only by the Patch list's universe chip.
- **Machine-local tables.** `K/sync/SyncDispositions.kt` records one disposition per table in
  `ALL_TABLES`, and `SyncCoverageTest` holds it. `effect_tube_states` is `MachineLocal`: "the
  physical cannon, not the show".
- **Remote sessions** arrive on the public listener (8414). Programmer writes are allowed there;
  scripts, arming and fixture commands are not unless an admin enables them. Nothing in this plan
  runs a script, a trigger or a command.

What other desks do is in the design record. In short: the remotes people like open on status and a
small fixed set of modes; Next and Last never move; one light alone is a mode the desk holds and
undoes (Eos's Channel Check and Rem Dim); the connection is a bar; and notes beside the control are
what focusers install a second app for.

## 2. Decisions

| # | Decision |
|---|---|
| D1 | **A phone lands on Phone home** (Q2). `/` goes to the current project's Phone home on a phone, by link, QR sign-in or Home Screen icon. No setting, and nothing remembered. |
| D2 | **A phone is a touch screen whose short side is under 600 px**: `(pointer: coarse)` with a width or a height under 600. An iPad, and a narrow window on the desk's monitor, are not phones. One hook says so, and nothing else decides it. |
| D3 | **Home tiles and full-screen views** (Q3). Phone home is the hub. Every phone view draws without the app's chrome, with *Home* top left; its bottom edge is its own. Show and Busk, opened on a phone, draw the same way. |
| D4 | **Full desk stays whole.** Phone home has a *Full desk* tile to the project home and keeps the drawer. Every other route renders on a phone as it does today. |
| D5 | **Status before tiles.** The show on the rig and whether it sends, the live cue, the grand master, the Art-Net controllers that answer, and what the programmer holds. Each tile carries its view's state. A view's tile appears with the session that builds the view. |
| D6 | **The connection is a strip.** While the socket is not open, every phone view draws a red strip across its top saying so, and, in Check, what is still up. Controls that write dim until it opens. |
| D7 | **The screen stays awake** while a phone view is open: the Wake Lock API where the context is secure, and a fallback over http that session 1 measures on Chris's iPhone before the page claims it. |
| D8 | **Feedback is on screen** (Q8). An iPhone gives a web page no vibration. A step shows as the card changing and its edge flashing. |
| D9 | **Check is one view for a focus call and a rig check** (Q1, Q4). The word is *Check*; the desk's other uses of *focus* keep theirs. |
| D10 | **The desk holds the check, one at a time.** As there is one programmer and one selection, there is one check: a second phone joins it. Its state is broadcast to every window. |
| D11 | **Up is Locate's values with the dimmer at the check's level.** So a lantern comes to full, a colour fixture open white, and a moving head to its stored point. The level starts at full and is the check's, kept across steps. |
| D12 | **Alone**, on by default: every other fixture in the rig is out while a light is up. Off, the rest of the stage stays as it was. There is no dim level. |
| D13 | **NEXT and LAST** let the current fixture go and bring its neighbour up in one publish. One step per fixture, never per head. They stop at the ends of the list. |
| D14 | **Four orders.** *By bar* (the default): riggings in their order, each one's fixtures along it, then the fixtures on no bar. *By address*: universe, then first channel. *A group*: its member order. *Selection*: the desk's selection when the check starts. A fixture Locate can assert nothing on is listed apart and never stepped to. |
| D15 | **OK marks and steps on; NEXT steps without marking.** A fixture's mark is OK or none. The tally and the marks live with the check on the desk until *New check*. They are not stored. |
| D16 | **The check's values are a programmer owner of their own**, `check`. Its slots are never recorded, by `RecordSource.TOUCHED` or `ALL`, never offered to Update, and never a step for undo. |
| D17 | **A check outlives its phone** (Q7). The fixture stays up when the phone's socket closes. Every desk window carries a *Check* chip naming the fixture and who started it, with *End*. A returning phone reads the state and carries on. |
| D18 | **Ending a check puts the stage back**, releasing only the check's own slots. *End* is anyone's. Clear ends it, as Clear resets Locate. A project switch ends it. A same-project reload carries it. |
| D19 | **Blind refuses a check** by name. Blind turned on during one hides its light as it hides the programmer, and the card says so. |
| D20 | **Nothing fails silently.** When the fixture up cannot show (the grand master at 0, the rig safe, the venue's hold, a parked channel, Blind), the card names the reason in place of the level. |
| D21 | **A moving head gets a pan and tilt pad** (Q6) with *Fine*, *Centre* and *Set locate from here*. A nudge is the check's: it goes when the check steps, unless stored as the fixture's locate. |
| D22 | **A note is one line against a fixture** (Q5): a reason (*Lamp*, *Gel*, *Focus*, *Data*, *Other*) and optional text. It is open until ticked off. Written from Check, where *Save and next* steps on. |
| D23 | **Notes are this desk's, keyed by the fixture, never synced** (Q9). A table with no project column, keyed by the patch's uuid, so a note on a house lantern is there in the next show on the venue. A note whose fixture is not in the current rig is listed apart. |
| D24 | **Notes show at the desk as a count in the Patch list and a badge on the fixture sheet's header.** The Notes view is a phone view; the desk gets no page of its own. |
| D25 | **Control finds, then sets.** A filter over groups and fixtures by name, key or address, grouped by bar. A tap opens the existing fixture sheet in `PhoneSheet`. Its writes are ordinary programmer values. |
| D26 | **Both roles.** Check, notes and Control are runtime gestures, as Locate and a tap are. |

The plan adds four of its own:

- **P1 — Check never reaches the show.** D16 has a test for each of Record (both sources), Update
  and undo, taken while a check with Alone is up.
- **P2 — The phone adds and takes nothing away.** On a phone only `/` and the chrome of Show and
  Busk change. A test holds that every other route renders what it did.
- **P3 — No show data moves.** No session changes a portable table, a sync DTO or `formatVersion`.
  The one new table is machine-local (session 5).
- **P4 — No dead tiles.** Phone home never shows a tile whose view is not built, and never a tile
  that needs the rig, undimmed, for a project that is not on it.

## 3. The model

### What a phone is, and where it lands (D1 to D4)

`usePhone()` is the one test: `(pointer: coarse) and (max-width: 599px), (pointer: coarse) and
(max-height: 599px)`, through `useMediaMatch`. The routes are `projects/:id/phone` (Phone home),
`…/phone/check`, `…/phone/notes` and `…/phone/control`, with a bare `/phone` redirecting to the
current project as `/show` does. `ProjectHomeRedirect` sends a phone to `…/phone`.

The phone routes are children of `<Layout/>`, so its gates, toasts and dialogs stay, and Layout
hides its chrome for them as it does while immersive. The same holds for `show` and `busk` on a
phone, whatever the window's immersive setting, which is left as stored. A phone route opened on a
desk monitor draws as a centred column: nothing refuses it.

### The check (D10 to D20)

```
CheckState
  order        BAR | ADDRESS | GROUP | SELECTION   (+ the group's key)
  list         the patches' keys in step order, fixed when the check starts or its order changes
  current      a key in the list, or none (a check started and not yet stepped)
  level        0..255, 255 at start
  alone        true at start
  startedBy    the desk user's name
  marks        key -> OK
```

`K/show/CheckManager.kt` holds it, beside `LocateManager`, and `ShowCarry` carries it. On every
change it asserts, under `ProgrammerOwner.CHECK`, with `touched = false` and
`absorbSideband = false`:

- for `current`: `LocateValueResolver.resolve`'s assignments, the dimmer's replaced by `level`, and
  any nudge (D21) over the position's;
- with `alone`, the dimmer at 0 for every other fixture in the rig that has one. How the desk takes
  a fixture with no dimmer attribute to dark is `RigSafetyService`'s to answer: the session reads
  its blackout and uses the same rule.

A step computes the new assertion and the slots to release, and publishes once, so the stage never
shows both fixtures or neither between them. Only `PUBLISHABLE` assignments are written; a fixture
whose every assignment is `PARK_MASKED` is still stepped to, and reports `PARKED` (D20).

The rig is `RigScope`'s, so a venue fixture the show hides is not in the list. The list is fixed by
key when it is built; a key the patch has since lost is skipped and pruned.

`reasons` is computed with the state, not stored: `GRAND_MASTER` (at 0), `RIG_SAFE`, `VENUE_HOLD`,
`PARKED`, `BLIND`.

Ending releases every `CHECK` slot in one publish and keeps `marks`, `order` and `list`, so the
tally survives an *End* and the next start resumes it. *New check* clears them. The state is in
memory: a desk restart or a project switch drops it, tally included.

Another owner's write to the fixture that is up lands above the check's by recency, as between any
two owners, and stays when the check steps: the check releases only its own slots.

### The wire

Commands are REST, as Locate's toggle and GO are; the state is one broadcast frame; a drag is a
WebSocket frame, as `programmer.setPosition` is.

| Door | What it does |
|---|---|
| `GET /projects/{id}/check` | The state. |
| `POST …/check/start {order?, group?, at?}` | Starts, or resumes, at `at` or where it left off. 409 `CHECK_BLIND` under Blind. |
| `POST …/check/step {direction: NEXT \| LAST, mark?: OK}` | Steps; with `mark`, marks the fixture left. |
| `POST …/check/go-to {key}` | Jumps. |
| `PUT …/check {alone?, order?, group?}` | Settings; a new order rebuilds the list and keeps `current` where the new list has it. |
| `POST …/check/mark {key, mark: OK \| null}` | Marks without stepping. |
| `POST …/check/end` | Ends. |
| `POST …/check/reset` | *New check*: ends, and clears the marks and the list. |
| `check.level {level}` (WS, inbound) | The level strip's drag. |
| `check.nudge {projectId, key, pan, tilt, locatePan, locateTilt}` (WS, inbound, session 4) | The pad's drag; ignored unless `key` is up on the project on the rig and its pad's locate is the one the drag was drawn from. |
| `check.state` (WS, outbound) | The state with `reasons`, to every socket, on every change and on connect. |

Each is refused for a project that is not current, as Locate's are. Each inbound frame has its row
in `TraceSampling.WS_MESSAGES`.

### Notes (D22 to D24)

```
fixture_notes        machine-local, no project column
  id
  patch_uuid         the patch's uuid: stable across a venue's versions and across Detach
  fixture_label      the fixture's name when written, for a note whose fixture is not in the rig
  kind               LAMP | GEL | FOCUS | DATA | OTHER
  text               nullable, short
  created_at         utcInstant        created_by    the desk user's name
  resolved_at        utcInstant, null while open        resolved_by
```

`GET /api/rest/fixture-notes`, `POST`, `PUT /{id}` (the text, the kind, resolved or reopened) and
`DELETE /{id}`, desk-level and for both roles; a `fixtureNotes.changed` broadcast after each write.
A cloned project's patches have new uuids, so a clone starts with no notes; a detached show keeps
its uuids and its notes.

## 4. UX

On the page (`phone-views-design/phone-views.html`, §"Designs"):

- **Phone home**: the desk's name and the connection; a card for the show on the rig with *Live*,
  *Output* and *Programmer* rows; tiles two across; the signed-in user and the keep-awake line at
  the foot.
- **Check**: *Home*, the tally and the order under the header; a card with the bar and place, the
  name, then type, address, lantern and gel; an open note as an amber strip; the level strip
  between *OUT* and *FULL*; *Alone*; *Note…* and *OK and next*; LAST and NEXT across the foot, NEXT
  the larger. Tapping the name opens the list.
- **A moving head**: the pad in place of the note strip, with *Fine*, *Centre* and *Set locate
  from here* beneath.
- **The list**: the four orders as chips, then the fixtures under their bars with a mark each (OK,
  a note, the one that is up, or none) and *New check*.
- **A note**: a sheet over Check with the five reasons, a text field, *Save* and *Save and next*.
- **Notes**: *Open* and *Done* chips, notes under their bars, *Not in this rig* last. A tap on a
  note's fixture starts Check there.
- **Control**: a filter, *Groups*, then fixtures under their bars with their level; the fixture
  sheet at half height.
- **The desk is lost**: the strip, and the controls dimmed.
- **On every desk screen**: the *Check* chip in the app header beside the armed chip.

## 5. Implementation — six sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the
previous session's branch while that PR is open (on `main` once merged), records the previous
session's PR and head SHA in the table below, and hands the session to `/verified-ship`. A session
ends with its checks green (§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names
written, and its row marked *in review* with its branch. A session's PR is titled *Phone views:
session N — title*. Never merge a later session's PR before an earlier one.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | Phone home | merged | `claude/brave-hawking-ukqbb7` | [#525](https://github.com/cjcormack/lighting7/pull/525) | `5dc5de98` |
| 2 | Check: one light at a time | merged | `claude/intelligent-edison-blktvu` | [#529](https://github.com/cjcormack/lighting7/pull/529) | `86152d19` |
| 3 | Check: the list and the tally | merged | `claude/epic-albattani-6zfrko` | [#532](https://github.com/cjcormack/lighting7/pull/532) | `2fc21093` |
| 4 | Check: moving heads | merged | `claude/blissful-faraday-us7hmt` | [#534](https://github.com/cjcormack/lighting7/pull/534) | `b5750a57` |
| 5 | Notes | merged | `claude/jolly-dirac-lth0ru` | [#543](https://github.com/cjcormack/lighting7/pull/543) | `efc8ca4a` |
| 6 | Control | merged | `claude/focused-keller-jek0ii` | [#544](https://github.com/cjcormack/lighting7/pull/544) | `336a3e41` |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — Phone home

Frontend only. Read `frontend/CLAUDE.md` and `frontend/docs/ui-shell.md` first.

- **The rule (D2):** `usePhone()` in `F/hooks/`, on `useMediaMatch`. Nothing else in this plan
  tests for a phone.
- **The routes and shell (D3, §3):** `projects/:id/phone` and the bare `/phone` redirect in
  `F/App.tsx`; a `PhoneShell` that every phone view mounts in: the header with *Home* (the
  hamburger on Phone home itself), the lost-desk strip (D6, on the socket's status from
  `F/store/status`), `env(safe-area-inset-*)` on all four sides, and a body that scrolls while the
  header and a view's footer do not. Layout hides its chrome on a phone route, and on `show` and
  `busk` when `usePhone()`; there `ShowHeader`'s leading button is *Home*.
- **The landing (D1):** `ProjectHomeRedirect` sends a phone to `…/phone`. The drawer gains *Phone
  home* as its first row on a phone.
- **Phone home (D4, D5):** the status card. The show on the rig and its dot reuse what
  `AppBarSwitcher` reads; *Live* reuses the project home's Live row; *Output* reads the grand
  master and `useArtNetReachability` ("4 of 4 controllers"); *Programmer* reads what
  `ProgrammerIndicator` reads, with no Clear yet (session 6). Tiles for Show, Busk and Full desk. A
  project that is not on the rig keeps its tiles, muted as the sidebar's off-rig rows are, opening
  the same *not on the rig* page (P4).
- **Keep awake (D7):** a hook the shell mounts. Where `isSecureContext` and `navigator.wakeLock`
  exist, request a screen lock and take it again on `visibilitychange`. Otherwise the fallback: a
  silent looping inline video started by the first tap, the usual technique. A library for it needs
  a licence entry (`docs/licensing.md`); a clip of our own needs none. **Measure it on Chris's
  iPhone**, in Safari and from the Home Screen icon, over the hall's http: it is an `operator:`
  step, so ask him, and record what held under *As run*. If neither holds, the foot of Phone home
  reads *Set Auto-Lock to Never* where it would read *Screen stays awake*, and nothing pretends.
- **Tests:** `usePhone` at a phone's, an iPad's and a narrow fine-pointer window's sizes; the
  redirect each way; the shell's strip on a closed socket; a route-by-route test that a phone
  renders every route other than `/`, `show` and `busk` as before (P2); Phone home's status rows
  and the off-rig tiles.
- **Docs:** `frontend/docs/ui-shell.md` (the routes, the phone rule, the shell) and a new
  `frontend/docs/ui-phone.md` for the phone views, which later sessions extend;
  `docs/desk-screens.md`, beside what it says of the iPad; a `docs/glossary.md` row for *Phone home*; a
  `docs/plans/manual-validation.md` row: the Home Screen icon lands on Phone home, nothing sits
  under the home bar, and the screen stays awake for ten minutes.
- **Followups gate:** read `docs/plans/followups.md`'s index for `FU-AUTH-TLS-COOKIES` and
  `FU-SCREENS-LAN-URL`. Https on the hall's network would give the real wake lock: add that line to
  the first item, and say in the PR whether either gate fires.
- **Checks:** `npm run check:quick` in `frontend/`.

**As run** (2026-12-05):

- **Keep-awake is still to be measured on Chris's iPhone.** The session ran in a cloud container,
  with no iPhone to hand. Chris was asked on 2026-12-05 and it is still to be measured, on the hall
  desk once this branch runs there: `FU-MANUAL-PHONE-HOME` in `docs/plans/manual-validation.md`. Both paths are built: the wake lock where the context is secure,
  and over http a looping muted video of the desk's own (2 KB, a data URI, so no licence entry and no
  Range request for a static route to answer). Until the video is seen to hold, Phone home's foot
  claims only the lock, reading *Set Auto-Lock to Never* over http; if it holds, `keepAwakeLine`
  claims it too, and if it does not, `FU-AUTH-TLS-COOKIES` already says https would give the lock.
- **The project home's Live row moved** into `components/projectHome/HomeParts.tsx` as `LiveRow`,
  so Phone home draws the same one.
- **`ImmersiveEscape` draws *‹ Home* on a phone view.** Show and Busk's loading and not-found arms,
  and `RigGate`'s *not on the rig* page that an off-rig tile opens, draw no `ShowHeader`; without it a
  phone, with no app around them, would have had no way out.
- **The mobile drawer is mounted on a phone view at every width**, since a phone on its side is
  wider than `md`, where `Layout` drew only the desktop sidebar, and Phone home's button must open
  something.
- **Followups gate:** neither `FU-AUTH-TLS-COOKIES` nor `FU-SCREENS-LAN-URL` fires; the first gains
  the wake-lock line as asked.

### Session 2 — Check: one light at a time

Read `docs/lighting-composition-model.md` §"Ownership", `K/show/LocateManager.kt`,
`K/routes/lightLocate.kt` and `K/show/ShowCarry.kt` first.

- **The owner (D16, P1):** `ProgrammerOwner.CHECK`, in `UNTRACKED_OWNERS`, written
  `touched = false`. `RecordSource.ALL` reads `touched = false` slots today, so it gains the one
  exclusion. Find every reader of an owner or of `touched` (`ProvenanceService`, `LayerResolver`,
  `programmerUpdate.kt`, the programmer's own state frame) and decide for each whether a check's
  slot shows: the programmer sheet shows the value as held, with the check as its owner.
- **The manager (D10 to D13, D17 to D19, §3):** `CheckManager` on `Show`, carried by `ShowCarry`,
  with the state, the assertion and the single publish per change. This session's list is *By bar*
  only: riggings by `sortOrder`, each one's patches by their offset along the bar, then the patches
  on no rigging in patch order. Read `docs/fixtures-engineering.md` for the rigging's frame, order
  from stage left as the audience-right axis gives it, and say in the PR which way a bar runs.
- **Ending (D18):** *End*; `clear-all` (`K/routes/programmer.kt`, beside `locateManager.reset()`);
  a project switch. A `clearEntry` or a Release that names a key the check holds prunes it, as
  Locate's are pruned in `K/plugins/ProgrammerSocket.kt`.
- **Blind (D19):** `start` refused 409 `CHECK_BLIND`; `reasons` carries `BLIND` and `PARKED`. The
  other three reasons are session 3's.
- **The wire (§3):** `GET`, `start`, `step` (without `mark`), `PUT {alone}`, `end`; `check.level`
  with its row in `TraceSampling.WS_MESSAGES`; `check.state` to every socket.
- **The phone view (§4):** `…/phone/check` in the shell: the card (from the patch the state names),
  the level strip, *Alone*, LAST and NEXT, the step's flash (D8), the strip's "stays up" line (D6),
  and a start state before the first step. The Check tile on Phone home, outlined while a check is
  up. No list, marks, notes or pad yet.
- **The chip (D17):** in the app header beside `ArmedChip`, in the `ShowHeader` while immersive,
  and in the phone shell on views other than Check: the fixture, *Alone* when on, who started it,
  and *End*.
- **Tests:** `show.*` and `fx.*`: up is Locate's values at the level; a step publishes once and
  leaves the fixture left as it was before the check; Alone holds the rest out and lets it back;
  the socket closing changes nothing (D17); End, Clear and a project switch release every `CHECK`
  slot; a reload carries the check; P1's four tests; the Blind refusal; a parked fixture reports
  `PARKED`. The routes' tests. Frontend: the view against a fake state, the chip, the tile.
- **Docs:** a new `docs/check-engineering.md` and its line in the root `CLAUDE.md`'s list;
  `docs/lighting-composition-model.md` §"Ownership" (the owner, and what Record and undo leave
  out); `docs/api-reference.md`; `docs/websocket-engineering.md`; `frontend/docs/ui-phone.md`;
  `docs/glossary.md` rows for *Check* and *Alone*; a `manual-validation.md` row: walk out of Wi-Fi
  range mid-check, the lantern stays up, the desk's chip names it, and the phone carries on when it
  is back.
- **Followups gate:** a new inbound WS frame and a new programmer owner. Read the index's auth and
  WS items (`FU-AUTH-WS-PER-MESSAGE`: Check is for both roles, so say whether it fires) and any
  item gated on the attribute lookup's consumers.
- **Checks:** `./gradlew compileTestKotlin`, then `./gradlew test --tests` for `show.*`, `fx.*`,
  `routes.*`, `plugins.*` and `history.*`; `npm run check:quick`. A new owner reaches Record,
  Update and undo, so run the full `./gradlew test` once before the PR.

**As run** (2026-12-05):

- **A bar runs from stage left.** The offset is the patch's `stageX` along the rigging's local x; the
  rigging's +x is pushed through `worldPosition`, and the patches go from whichever end lies further to
  audience right (+x, which is stage left), so a bar turned 180° still starts stage left. A bar running
  straight up and down stage is read from downstage, and one standing on end from the bottom; a
  component within 1e-6 of zero counts as zero, in Kotlin as on the card, so float noise in a rolled
  bar's sideways axis cannot turn it. The card says which: *LX1 · 4 of 9 from SL*.
- **A `clearEntry` or Release leaves the check's slots**, as it leaves a layer's
  (`ProgrammerWriter.CLEAR_EXEMPT`), rather than pruning the check as the plan had it. The check keeps
  no list of what it holds (it reads its own slots off the store; `ProgrammerWriter.assertOwner` makes
  the `check` owner's slots exactly a set, in one publish), so a Release that took them would leave a
  check still saying a light is up that is not. A check leaves by *End*; the sheet's × and Release count
  pass its slots over.
- **P1 is one place, `ProgrammerSnapshot.of`**, not `RecordSource.ALL` alone: `TOUCHED` skips a key by
  its top slot, so a check over an operator's value would have hidden that value from Record. Dropping
  `check` slots from the snapshot makes Record (both sources), Update and palette Record read what is
  under a check, and a sideband slot under a property the check holds is valued without the check
  (`LayerResolver.beneath`), so a raw channel under *Alone* is still recorded. `clearedSinceInclude`
  ignores a `check` slot, and palette Record's reference-in-place passes over one to the slot under it.
  The programmer's state frame still lists the slots, owned by `check`, as the plan says.
- **Infrastructure is left out** of the list and of *Alone*: out, a power dimmer would take what it
  feeds with it. *Alone* uses `HeadIntensity`'s blackout rule, the one *Make rig safe* and the grand
  master use (`RigSafetyService` reads the same classification).
- **The list holds only fixtures Locate can write something on**, parked or not; session 3 lists the
  rest apart, as D14 says.
- **`check` joins `projectWriteGuard`'s runtime gestures**, so an operator can run a check on a venue
  (D26), as Locate does.
- **Followups gate:** `FU-AUTH-WS-PER-MESSAGE` does not fire: `check.level` is a both-roles runtime
  gesture (D26), the same tier as `grandMaster.set` and `programmer.set`. No open item is gated on
  the attribute lookup's consumers (`FU-FE-USE-TARGET-PROPERTIES` is completed), and the check reads
  attributes through `LocateValueResolver`, `HeadIntensity` and `AttributeChannelWriter.resolvedAttributes`,
  adding no lookup of its own.
- **The check re-asserts when the rig moves under it:** on a same-project reload (`Show.resume`, so a
  fixture the reload adds is held out), and on a park or an unpark (`ParkManager`'s `onChanged`). An
  unpark hands its value down as an `unpark` sideband slot newer than the check's, so the check asserts
  over `unpark` hand-downs (`assertOwner`'s `over`).
- **The level moves a dimmerless fixture too:** on a head whose colour is its intensity
  (`HeadIntensity`), the level scales its colour mix and its WHITE, AMBER and UV, as the grand master
  does, rather than the strip doing nothing there.
- **`useCheck` reads the WS layer through `useSyncExternalStore`**, not a form-3 cache entry:
  `check.state` moves at frame rate while the strip drags.

### Session 3 — Check: the list and the tally

- **The orders (D14):** `ADDRESS`, `GROUP` (the group's member order, as `GET /groups/{name}`
  gives it) and `SELECTION` (`K/state/DeskSelection.kt`, expanded to fixtures by
  `fx/TargetCoverage.kt`'s rule, read when the check starts). `PUT …/check {order, group}` rebuilds
  the list. The fixtures Locate asserts nothing on are returned apart.
- **Marks (D15):** `marks` in the state; `step` with `mark`; `…/check/mark`; `…/check/go-to`;
  `…/check/reset`. The tally is the list's length, the count seen (`current`'s place) and the
  count marked.
- **The reasons (D20):** `GRAND_MASTER`, `RIG_SAFE` and `VENUE_HOLD` join `reasons`, each read
  where its own frame is built. The card shows the first that applies in place of the level.
- **Frontend:** *OK and next*; the tally under the header; the list (tap the name): the four
  chips, a group picker for *A group*, the fixtures under their bars or universes with their marks,
  a jump on tap, *New check* behind a confirmation that names the tally it clears; the Check tile's
  face ("14 of 58 · LX1 Fresnel C up"); the reason on the card.
- **Tests:** each order against `RichProjectFixture`'s rig; a rebuilt list keeps `current`; a
  patch removed mid-check is skipped and pruned; marks survive End and go on reset; each reason.
  Frontend: the list, the tally, the confirmation.
- **Docs:** `docs/check-engineering.md`, `docs/api-reference.md`, `frontend/docs/ui-phone.md`.
- **Checks:** `./gradlew compileTestKotlin`, then `./gradlew test --tests` for `show.*`,
  `routes.*` and `state.*`; `npm run check:quick`.

**As run** (2026-12-05):

- **Orders on the rich project's rig:** *By bar* and *By address* are read from the patch, so they are
  tested on `seedRichProject`'s rig through their builders. *A group* and *Selection* read the live
  show's groups and the desk selection, and the rich project is not the current one, so they are tested
  on hex fixtures seeded onto the live rig.
- **Apart and infrastructure:** `ShowCheckRig.steppable` became `fit` (`STEP`, `APART`, `NEVER`). An
  infrastructure fixture stays out of both lists, as session 2 left it out of the check: it is a power
  dimmer, not a lantern to look at.
- **`start` takes `{order?, group?}` too**, as §3's table has it: an order given rebuilds the list,
  for a resume as well. `PUT {order}` works on an ended check, since the list outlives *End*.
- **Marks outlive a new order** (D15: until *New check*), so a by-bar pass's marks still stand in a
  by-address pass; the tally counts only the list's own. A mark goes with its patch.
- **`go-to` needs a running check** (`CHECK_NOT_STARTED`); `start {at}` is the door for an ended one.
- **Reasons are widest first** — `VENUE_HOLD`, `RIG_SAFE`, `BLACKOUT`, `GRAND_MASTER`, `BLIND`, `PARKED` — so the
  card's first is the one that blocks most; session 2 had sent `PARKED` before `BLIND`. `RIG_SAFE` reads
  the project's safe-blackout holder (`State.safeBlackoutHeld`), the value `rigSafety.state`'s `blackout`
  is built from, rather than the service's snapshot, which refreshes only on its own publishes.
- **`BLACKOUT` is a reason too**, a correction to D20 and §3's list: the persisted Blackout (the MIDI
  `Blackout` target, `surfaceScaler.set`) darkens the stage as *Make rig safe*'s does
  (`GlobalScalerState.modify` reads either), but the operator clears it somewhere else, so it has its
  own reason after `RIG_SAFE`, and `check.state` re-sends on it.
- **A fresh list in a lost group starts by bar.** *New check* keeps the order, `GROUP` and its group
  included; a start that rebuilds in a group the rig has since deleted or renamed builds *By bar*
  instead, since the phone's start sends no order and its chips need a running check.
- **`PUT {order, alone}` is one publish** (`CheckManager.settings`), and a `group` without the `GROUP`
  order is refused 400 `CHECK_GROUP_WITHOUT_ORDER` by `start` and `PUT` rather than ignored.
- **The list's jump, its order chips and *New check* move on only when the desk answers**; a refusal is
  the error toast, and the list or the confirmation stays. The confirmation words the tally as a place
  ("at 50 of 58, 2 OK"), since `seen` is the fixture up's place, not a count of fixtures looked at.
  *By address* names a subnet that is not 0 in its headings.
- **The Check tile's face** ("14 of 58 · LX1 Fresnel C up") was already session 2's; nothing changed.
- **`./gradlew test --tests …` also runs `:launcher:test`**, which fails with "No tests found"; the
  root project's are `./gradlew :test --tests …`.

### Session 4 — Check: moving heads

Session 2 already brings a moving head up at Locate. This session lets the phone aim it.

- **The nudge (D21, §3):** `check.nudge {pan, tilt}` with its `TraceSampling` row, held in the
  state for `current` only and dropped by a step, a jump or End. It is asserted under `CHECK` over
  Locate's position.
- **Set locate from here:** `POST /projects/{id}/locate/store` reads the fixture's values as the
  patch's stored locate. Read `K/routes/locateStore.kt` for where it reads them from: if that is
  the programmer, make sure a `CHECK` slot is read as any other; if it is the output, nothing
  changes. After a store the nudge is dropped, since Locate's value is now the same point.
- **The pad:** a full-width pad on the card for a fixture with a position, reusing `PositionPads`
  or `StageJogPad`, whichever takes a relative drag at finger size without the cell editor round
  it; *Fine* (the drag's gain), *Centre* (the nudge that lands pan and tilt at centre). The pad
  takes the note strip's place; an open note moves to a line under the name.
- **Tests:** a nudge is asserted and goes on a step; a store makes it the patch's locate and a
  later check comes up there; a fixture with no position draws no pad; the frame's refusal for a
  project that is not current.
- **Docs:** `docs/check-engineering.md`, `docs/websocket-engineering.md`,
  `frontend/docs/ui-phone.md`; a `manual-validation.md` row: nudge a Robe 575 onto a mark from the
  stage and store it.
- **Followups gate:** a new inbound WS frame, as session 2.
- **Checks:** `./gradlew compileTestKotlin`, then `./gradlew test --tests` for `show.*`,
  `routes.*` and `plugins.*`; `npm run check:quick`.

**As run** (2026-12-05):

- **The nudge is an offset off Locate, not a point:** `pan` and `tilt` in coarse DMX steps, a fine step
  being 1/256 of one, added to every pan and tilt unit of the fixture up from its own locate, so a bar of
  heads keeps its spread. Each frame carries the drag's whole offset, so a lost frame is made up by the
  next. The coarse bytes go in `position` and the fine in the unit's fine channels.
- **`check.nudge` is `{projectId, key, pan, tilt, locatePan, locateTilt}`**, a correction to §3's
  `{pan, tilt}`: a frame for a project not on the rig, for a fixture that is no longer up, or drawn from a
  locate that is no longer the pad's, is ignored, so a drag in flight from one phone while another steps,
  or a frame that crosses its own *Set locate from here*, lands nowhere rather than nudging off the new
  locate. That is the frame's refusal the tests pin; `check.level` has no project to refuse.
- **The state carries `pad`**, the unit the pad aims (the fixture's own pan and tilt, else its first
  head's, passing over a parked one) with each axis's locate, range and centre, so the phone draws where
  it points and works out *Centre*. The desk keeps the nudge inside that unit's range. The manager reads
  it when the fixture up, its locate or the rig changes and keeps it in the state, so a drag at 20 frames
  a second resolves no Locate per socket. A fixture whose position is parked has no pad (D20).
- **The nudge goes when the fixture up changes** (a step, a jump to another fixture, a new order that
  lets it go) and on *End*, Clear and *New check*; a step at an end that stays put, or a jump to the
  fixture already up, keeps it, as do the level, *Alone*, a park and a reload.
- **Set locate from here needed nothing in `locateStore.kt`:** the store reads the desk's output, so it
  reads the check's position like any other. `reassertLocates` now also tells the check
  (`CheckManager.locateMoved`), which reads the pad again, drops the nudge and re-asserts at the new
  locate; a Focus override, *Set locate* on the desk, an undo or the MCP tools moving the stored locate
  do the same, and the state is re-sent even with no nudge, since the pad's locate moved. An undo of
  any rig edit, and an MCP write, call it for patches whose locate is unchanged too, so the nudge goes
  only when the pad's locate has moved by more than half a fine step.
- **The pad is its own** (`components/check/CheckPad.tsx`): `StageJogPad` is relative but speaks stage
  metres to the aim solver, and `PositionPads`' pad is absolute and sized for the cell editor. A drag
  across the whole pad is the whole of each axis; *Fine* is 16 times finer.
- **No note strip yet**, so the pad sits between the card and the level. Session 5 moves an open note to
  a line under the name when the pad is shown, as this section says.
- **Followups gate:** `FU-AUTH-WS-PER-MESSAGE` does not fire: `check.nudge` is a both-roles runtime
  gesture (D26), as `check.level` is.

### Session 5 — Notes

Read `docs/database-engineering.md` and `docs/sync-engineering.md` §"How to add a new table" first.

- **The table (D23, §3):** `fixture_notes` in `K/models/`, in `ALL_TABLES`, created by
  `createMissingTablesAndColumns`; `SyncDisposition.MachineLocal` with its reason ("notes about the
  rig this desk drives: the lantern, not the show"). Times are `utcInstant()`, stamped `nowUtc()`
  and sent `toIsoUtc()`. It never goes near `ProjectExporter`, `ProjectImporter` or the cloner.
- **The routes (§3):** `fixture-notes` under `/api/rest`, both roles, with its row in whatever
  lists the public listener's routes (`docs/mcp-engineering.md`'s remote hardening: a note runs no
  script). `fixtureNotes.changed` after each write. A patch deleted leaves its notes: they list
  under *Not in this rig*.
- **In Check (D22):** *Note…* opens the sheet (the five reasons, the text field above the
  keyboard through `useKeyboardInset`, *Save*, *Save and next*). A fixture's open notes show on its
  card. In the list a fixture with an open note carries the note mark.
- **The Notes view (D22):** `…/phone/notes`: *Open* and *Done*, grouped by bar through the
  current rig, *Not in this rig* last; a tick resolves and a tap on a resolved note reopens; a tap
  on the fixture starts Check there (`start {at}`); a swipe or a menu deletes. The Notes tile with
  its open count. The view does not need the rig: with no project current it lists every note
  under its `fixture_label`.
- **At the desk (D24):** a *Notes* column in the Patch list (`F/routes/Patches.tsx`), off by
  default, showing the open count, and a badge on the fixture sheet's header (`SheetHeader`) that
  opens the fixture's notes in a popover with the tick.
- **Tests:** the routes; `SyncCoverageTest` with the new disposition; a clone has no notes and a
  detached show keeps them; a note outlives its patch. Frontend: the sheet, the view's groups, the
  tile's count, the column and the badge.
- **Docs:** `docs/database-engineering.md` (the table); `docs/sync-engineering.md` (the
  disposition, in the list of machine-local tables); `docs/api-reference.md`;
  `docs/websocket-engineering.md`; `frontend/docs/ui-phone.md`; a `docs/glossary.md` row for
  *Note*.
- **Checks:** the full `./gradlew test` locally: a new table reaches `ALL_TABLES` and the sync
  coverage tests. `npm run check:quick`.

**As run** (2026-12-06):

- **Nothing lists the public listener's routes:** `docs/mcp-engineering.md`'s remote hardening names
  only what the public listener refuses, and every route not refused is open there. `fixture-notes` is
  outside `adminOnly` and calls no `requireScriptAccess`, so it is open to both roles on both listeners,
  and `docs/api-reference.md` says so. There was no row to add.
- **A note has no project column:** the row is `patch_uuid` (indexed, no foreign key), `fixture_label`,
  `kind`, `text`, `created_at`, `created_by`, `resolved_at`, `resolved_by`. `createdBy` and `resolvedBy` are
  the signed-in user's name, else `Desk`, as Check's `startedBy` is. `PUT {kind?, text?, resolved?}` is the
  one write for the tick, the reopen and an edit; `text: ""` clears the text, and ticking off a note already
  done keeps its first stamp. Text is at most 500 characters.
- **`fixtureNotes.changed` is a machine frame** (`MachineSocket.kt`), payload-free, to every socket on
  both listeners, since notes are the desk's and both roles write them. Not journaled: the table has no
  sync folder, so the undo journal never sees a note.
- **The Notes view groups through the project on the rig**, whichever project the page is for, as the
  rig card does. It reads the full patch list (`usePatchListQuery`, so the file joins the infrastructure
  allowlist in `eslint.config.js`), since a note on the hazer's dimmer is in the rig and should not read
  *Not in this rig*; the fixture sheet's badge joins it too, to resolve its key to the patch's uuid.
- **The Notes tile is never muted** and is on a venue's Phone home too: notes need no rig and are not a
  show's. Its face is *3 open*, or *None open*.
- **A tap on a fixture's name** sends `start {at}` with no check running and `go-to` while one runs, the
  jump the list sends, then opens Check. Only a fixture in the rig has one (and see `checkJump` below).
- **Delete is a menu, not a swipe:** each note's *⋯* has *Delete note*. A swipe would fight the
  scroller.
- **The sheet requires a reason** and not the text. *Save and next* steps on without marking: a fixture
  with a fault is not *OK*. A refused write keeps the sheet open. With the pad shown the open notes go on
  amber lines under the name; without it, in a strip under the card.
- **The badge** draws only while the fixture has an open note, beside the name in `SheetHeader` (a new
  `notes` slot), and the Patch list fetches the notes only while its *Notes* column shows.
- **An attach moves notes** (`VenueAttach.moveNotes`), which the plan did not name: attaching a show to
  a venue rewrites its patches' uuids (paired with the venue's, or kept under a fresh one), and a note
  left on the old uuid would read *Not in this rig*. It follows `moveCartridges`; nothing else rewrites
  a patch's uuid (a clone mints new ones by design, and detach, import and restore keep them).
- **The routes are exempt from the warm-up gate** (`isWarmupExempt`): they touch only `fixture_notes`,
  so they answer while the show loads. A body that does not decode answers `FIXTURE_NOTE_INVALID`, not
  the generic 400.
- **A fixture's name in the Notes view is a tap only where Check can go** (`checkJump` in
  `lib/fixtureNotes.ts`), since the desk refuses a key not in the check's list: while a check has a list,
  running or ended, only a key in it (`go-to` while it runs, `start {at}` to resume it). With no list yet,
  any fixture but patch infrastructure, and a check last ordered by a group or the selection starts
  *By bar*, a list the phone can know. Whether Locate brings anything up on a fixture is known only to the
  desk, so a tap on one with none starts nothing and the refusal toasts.
- **The note sheet keeps the fixture *Note…* was pressed on** until it closes, so another phone's step
  does not move the note to the next fixture. *Save and next* is disabled once the check has left that
  fixture, and after the save it steps only if the check is still on it. Ending the check closes the
  sheet.
- **Followups gate:** none fires. The one new frame is outbound; the routes write no show state.

### Session 6 — Control

- **The list (D25):** `…/phone/control`: a filter over name, key and address (`2/14` matches
  universe 2, channel 14); *Groups* first, then fixtures under their bars in session 2's order,
  each with its level. The data is what the Fixtures and Groups lists already load.
- **The sheet:** a tap opens the fixture sheet in `PhoneSheet`, as `BuskFixtureSheet` mounts it,
  at half height over the list, so the list still scrolls and a second tap swaps the target. The
  sheet is the existing one, whole: this session writes no control of its own.
- **Phone home:** the *Programmer* row gains *Clear* beside its count: `programmerClearAll`, as
  the programmer's action bar calls it, with no confirmation there or here, since it is a step undo
  takes back. The Control tile gains its face.
- **Tests:** the filter; the sheet opening on a fixture and on a group; Clear from Phone home.
- **Docs:** `frontend/docs/ui-phone.md`; `frontend/docs/ui-programmer.md` where it lists the
  fixture sheet's hosts.
- **Followups gate:** the index's item gated on a further consumer of the fixture and group
  attribute lookup. Control mounts the existing sheet and should add none; say so in the PR, or
  flag it if the list's level column makes one.
- **Checks:** `npm run check:quick`.

**As run** (2026-12-06):

- **Session 2's order is mirrored in the frontend** (`controlSections` in `lib/phoneControl.ts`), since
  the list is the patch list's and no backend door gives the order: bars by `sortOrder` then id, each
  bar's fixtures by offset from the end `show/CheckList.kt` starts from, a fixture with no offset after
  the rest, then the fixtures on no bar in patch order. Which end that is moved into one function,
  `barDirectionOf` in `lib/checkCard.ts`, which Check's card (*from SL*) reads too.
- **An address matches inside a fixture's channels:** `2/14` keeps a fixture in universe 2 whose
  footprint takes in channel 14, not only one starting there; `2/` keeps the universe, and `2-14` and
  `2.14` read as `2/14`, the first being how the desk prints an address. The universe matches in every
  subnet, since the desk spells no address with one (`formatPatchAddress`).
- **The level** is the fixture's dimmer, else its elements' dimmers, else its colour's brightest
  emitter, or its elements' colours' (a dimmerless head or pixel bar, read as the stage reads it); a
  fixture with none shows no level. Groups
  show their member count, not a level, as the design page draws them.
- **The sheet is not modal**, as the Stage view's is, so "the list still scrolls and a second tap swaps
  the target" holds; the busk view's stays modal. Both mount it through `TargetFixtureSheet`
  (`components/fixtureSheet/`), the busk view's mount lifted out of `BuskFixtureSheet` with `modal` as
  the host's call, on the desk's right-hand form as on the phone's. On the bottom sheet the list gains
  half a screen at its foot while the sheet is open, and the tapped row scrolls above the sheet.
- **Phone home's *Clear*** is the action bar's own, lifted into `useProgrammerClear`: the programmer's
  stored fade and the Undo toast. It shows while the programmer holds anything the bar's Clear would
  release (`useProgrammerContent`, as the bar gates it), not only while it holds values, and is
  disabled while the desk is lost (D6).
- **The Control tile** reads *58 fixtures · 24 groups*, the design page's face, and is on a venue's
  Phone home too, since a venue's programmer is for focus; off the rig it is muted, as Check's is.
- **Followups gate:** no item fires. Control mounts the existing sheet and adds no consumer of the
  fixture and group attribute lookup (`useTargetAttributes`, `FU-FE-USE-TARGET-PROPERTIES`, completed):
  the level column reads `findDimmerAttribute` and the colour descriptor off the fixture list
  `useFixtureLookup` already loads, as the compact cards and stage markers do, through the existing
  value hooks.

## 6. Migration

- **Sessions 1 to 4, and 6:** nothing stored changes.
- **Session 5:** one new table, created on start by `createMissingTablesAndColumns`. No one-shot
  step, so `SCHEMA_USER_VERSION` does not move. No sync format change: an older desk and this one
  exchange shows as before.

## 7. Explicitly out of scope

- Position palette touch-up from the phone (Q6's third option), and any route that overwrites a
  value palette from the programmer.
- Aiming by the phone's camera or accelerometer.
- A blink to find a lantern, and a dim level for Alone.
- Notes in sync, in a snapshot, or in MCP; a notes page on the desk.
- An MCP tool or a surface binding for Check's NEXT and LAST.
- A phone layout for the Programmer, the Patch list or any other full-desk view.
- A service worker, and https on the hall's network (`FU-AUTH-TLS-COOKIES`).
- Vibration, and stepping from the volume keys: a web page on an iPhone has neither.
- A check's tally surviving a desk restart.

## 8. Follow-ups

Sessions 2 and 4 add inbound WS frames and session 2 a programmer owner; each names its followups
gate. File a follow-up for position palette touch-up only if Chris asks for it after a focus call
with D21. If session 1 finds no keep-awake that holds over http, add that finding to
`FU-AUTH-TLS-COOKIES` as a second reason for it. Sessions 1, 2 and 4 each add a
`docs/plans/manual-validation.md` row, named in their sections.

## 9. Verification

- **Session 1:** Chris opens the desk from his iPhone's Home Screen and lands on Phone home, with
  the show on the rig, its live cue and "4 of 4 controllers". Show and Busk open full screen and
  *Home* comes back. The screen is still awake ten minutes later, or the page says how to keep it
  so.
- **Session 2:** on the stage with the phone, NEXT walks LX1 lantern by lantern, each alone at
  full. Out of Wi-Fi range the lantern stays up and the desk's chip names it. *End* puts the stage
  back. A Record taken mid-check stores none of it.
- **Session 3:** a rig check of all 58 fixtures with one thumb on *OK and next* ends with a tally,
  and *By address* walks the dimmers in channel order.
- **Session 4:** a Robe 575 comes up at Locate, is nudged onto a mark from the stage, and comes up
  there in the next check.
- **Session 5:** a *Lamp* note written up the ladder shows in the Patch list at the desk, is still
  there after a restart and in the next show on the venue, and is ticked off from the phone.
- **Session 6:** from Phone home, three taps set LX2 Orbit 70 SR to 60%, and Clear on Phone home
  lets it go.
