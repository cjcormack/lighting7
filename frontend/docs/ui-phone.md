# Phone views

The views a phone gets in place of the full desk (`../../docs/plans/phone-views-plan.md`). Each
session of that plan adds its view here. How a route is told it is a phone view, and what `Layout`
hides for one, is in [ui-shell.md](ui-shell.md) §"Phones".

### Phone home

**`/projects/:id/phone` is where a phone lands** (D1, D5; `routes/PhoneHome.tsx`). `/` sends a
phone there, by link, by QR sign-in (which ends at `/`) or from the Home Screen icon (the manifest's
`start_url` is `/`); bare `/phone` sends any screen to the current project's, or to `/projects` with
nothing on the rig. It does not need the project on the rig, so it has no `RigGate`.

From the top, in `PhoneShell` with the drawer's button where the other views have *‹ Home*:

- **The header**: the desk's name (`useDeskName`) and the connection, *Connected*, *Remote* (in
  remote mode, `isRemoteMode`) or *Lost*.
- **The rig card** (`RigCard` in `components/phone/PhoneHomeParts.tsx`) names the project on the rig
  whichever project the page is for, with the switcher's dot (`rigDotOf`). Under it, as the project
  home's status block draws its lines: **Live** is the project home's own `LiveRow`
  (`components/projectHome/HomeParts.tsx`); **Output** is *Sending · GM 100% · 4 of 4 controllers*,
  the dot as a word, the grand master and how many of `artNet.reachability`'s controllers answer
  (`outputLineOf` in `lib/phoneHome.ts`); **Programmer** is what `ProgrammerIndicator` reads, the
  value count and Blind. *Clear* joins it with Control. With nothing on the rig the card says so.
- **The tiles**, two across: Check first (§"Check"), outlined while a check is up with *14 of 58 ·
  LX1 Fresnel C up* on its face, and *One light at a time* otherwise; then Show and Busk, from their sidebar rows (`navItems`' `program` and `fx`,
  so the label, path and venue rule are the sidebar's), then *Full desk*, the project's home, where
  nothing is taken away (D4). Show's face is its stack count. A tile arrives with the session that
  builds its view (P4), and a venue gets none for the views it has not got. Off the rig, Check, Show and
  Busk are muted with the sidebar's hollow dot and *Needs the project on the rig*, read no counts, and
  open the view's own route, whose `RigGate` draws the *not on the rig* page; Phone home says above
  them that the project is not on the rig.
- **The foot**: the signed-in user, and the keep-awake line.

### The phone shell

`components/phone/PhoneShell.tsx` is the whole screen of a phone view, since `Layout` draws no
chrome around one:

- **The lost-desk strip** (D6): red, across the top, *Lost the desk. Retrying…* with *Retry now*,
  whenever the socket is not open. A view says what is still up through `lostLine`: Check's *LX1
  Fresnel C stays up.* The socket retries by itself; the button skips its wait. The shell
  carries `data-desk-lost` meanwhile, for the views whose controls write to dim them.
- **The header**: *‹ Home* (`PhoneHomeButton`, to the path `PhoneChromeContext` gives), or the
  drawer's button on Phone home, or a view within a view's `back` (Check's list: *‹ Check*); the
  view's title; a view's own `action` (the list's *New check*); the Check chip (§"The Check chip") on every view
  but Check, which passes `checkChip={false}`; *Blind · venue* (`VenueHeldChip`, for the viewed
  project) and the end-of-night chip (`RigSafetyImmersiveChip`), the ones `ShowHeader` draws while
  immersive, since `Layout` does not draw `VenueBehindBanner` or `RigSafetyBanner` around a phone
  view; the connection's dot.
- **The body** is the one scroller, `overscroll-contain`; a view's footer sits under it and does not
  scroll. The shell is `flex-1 min-h-0` in `Layout`'s `<main>`, which is a flex column on a phone
  route, so a banner above it shortens the shell rather than scrolling its header away.
- **The safe areas** pad all four sides (`env(safe-area-inset-*)`; `index.html` sets
  `viewport-fit=cover`), so nothing is under the notch or the home bar either way up.
- On a desk monitor the shell is a centred column, `max-w-md`: nothing refuses a phone route there.

### Check

**`/projects/:id/phone/check` brings up one light at a time** (phone-views plan D9 to D20;
`routes/PhoneCheck.tsx`). The desk holds the check (`../../docs/check-engineering.md`), so the view
reads `check.state` and sends commands: a second phone shows the same check, and the light stays up
when the phone goes (D17). Off the rig it says the project is not on it and offers nothing.

- **The start state**, with no check running: *Start check*, or *Carry on from LX1 Fresnel C* where an
  ended check stopped, which resumes its list and place.
- **Under the header**: the tally, *14 of 58 · 12 OK* (`checkTally` in `lib/check.ts`: the place
  of the fixture up and the list's fixtures marked OK, so a mark kept from another order does not
  count), the order (*By bar ▾*, a group's order by the group's name), which opens the list, and *End*.
- **The card**, from the patch the state names (`checkCardOf` in `lib/checkCard.ts`): the bar and the
  place along it, *LX1 · 4 of 9 from SL*, counted in the check's own list and named from the end the
  desk starts from (`barStartOf`, the backend's rule: stage left, or downstage on a bar running up and
  down stage); the name; then the type, the address, the lantern and the gel. A fixture on no bar is
  *On no bar*. The card is keyed by the fixture, so its edge flashes on every step (D8,
  `check-step-flash` in `index.css`): an iPhone gives a page no vibration. The name opens the list;
  a fixture marked OK carries an *OK* that takes the mark back.
- **The level strip** between *OUT* and *FULL*, 0–255 shown as a percentage, sent as it moves
  (`check.level` through `useLiveFader`). **The first reason replaces it** while the light cannot
  show (D20): the desk sends them widest first, the venue's hold, *Make rig safe*, the Blackout, the
  grand master at 0, Blind, then a park, so the card names the one that blocks most.
- **The pad**, for a fixture that pans and tilts (`check.pad`; `components/check/CheckPad.tsx`), under
  the card and above the level: a 4:3 grid with a dot where the pad's unit points (`padPoint` in
  `lib/checkPad.ts`). A drag is relative, from wherever the dot is: across the whole pad is the whole of
  each axis's travel, up the screen is up the tilt, and *Fine* makes it 16 times finer (`dragNudge`); a
  *Fine* toggled mid-drag goes on from where the drag is. It sends `check.nudge` with the locate the drag
  was drawn from, floored at 50 ms (`useLivePush`), the release sending the last move (kept in a ref, not
  read from a render), and draws the finger's nudge over the desk's until the desk says the same or a
  fader's hold passes. *Centre* sends the nudge that lands the unit at
  the centre of both axes (`centreNudge`); *Set locate from here* is `POST …/locate/store` for the
  fixture up, and lets go of the finger's nudge at once, as a moved locate does, so the dot is never
  drawn at the new locate plus the old offset. A step drops the nudge on the desk, and the pad is keyed by the fixture. The note strip
  this would replace is session 5's.
- ***Alone***, a switch: *everything else is out*, or *the rest stays as it was*.
- ***OK and next*** marks the fixture and steps on (`step {mark: OK}`); at the end of the list it
  marks and stays. NEXT steps without marking (D15).
- **LAST and NEXT across the footer**, NEXT the larger, each disabled at its end of the list. Before
  the first step the card is a line saying NEXT brings up the first light.
- **The list** (`components/check/CheckList.tsx`), in the shell with *‹ Check* and *New check*: the
  four orders as chips, *A group* opening the rig's groups to pick from (`PUT …/check {order,
  group}`); then the list in step order under headings (`checkListSections` in `lib/checkList.ts`):
  the bar, or the universe *By address* (with its subnet when that is not 0), a new heading wherever the next fixture's changes, so a group
  crossing bars reads as it steps. Each row has its mark (✓ OK, ▶ the one up, or none yet), its name
  and its address; a tap brings it up (`go-to`) and goes back to the card once the desk has it (a
  refusal is the error toast, and the list stays). The fixtures Locate can
  bring nothing up on are listed last under *Nothing to bring up* and do nothing. *New check* asks
  first, naming the tally it clears (*at 2 of 3, 1 OK*), then `reset`s.
- **While the desk is lost** the strip says the fixture *stays up*, and every control that writes is
  disabled until the socket opens (D6).

`check.state` moves at frame rate while a strip drags, so `useCheck` (`store/check.ts`) reads
`api/checkWsApi.ts`'s last frame through `useSyncExternalStore` rather than a form-3 cache entry; it
touches `lightingApi` only when a reader renders, so the app header's chip is safe on the first render
path. Each command's answer is offered to the WS layer unless a `check.state` frame overtook it.

### The Check chip

**Every desk window says a check is up** (D17; `components/check/CheckChip.tsx`): *Check · LX1
Fresnel C · Alone · Chris* with *End*, which is anyone's. It sits in the app header beside the ARMED
chip, in the `ShowHeader` while immersive, and in the phone shell on every view but Check. Nothing
while no check runs. *End* is disabled while the desk is lost. It reads the fixture's name from the
patch list (`lib/check.ts`'s `checkFixtureName`), not the card's lib, which imports the 3D math.

`routes/PhoneCheck.test.tsx` pins the view and the list against a fake state,
`components/check/CheckChip.test.tsx` the chip, `lib/checkCard.test.ts` which end a bar is read from,
`lib/checkList.test.ts` the tally, the list's headings and the state's parse, and
`routes/PhoneHome.test.tsx` the tile.

### Keep awake

**The shell holds the screen on while it is mounted** (D7; `hooks/useKeepAwake.ts`):

- Where `isSecureContext` and `navigator.wakeLock` both hold, a screen wake lock, taken again on
  `visibilitychange`, since the browser releases it on hide. That is a remote session (https) or
  `localhost`.
- Otherwise, over the hall's http, a muted, looping, inline video, out of sight, started at once and
  again on the first `pointerdown`, since Safari may refuse to play before a tap. The clip is the
  desk's own (`lib/keepAwakeClip.ts`, 2 KB, so no licence entry), two seconds of a 16 px black frame
  with a silent track, a data URI because Safari asks a video for a Range request a static route
  might not answer. It was made with:

  ```bash
  ffmpeg -f lavfi -i color=c=black:s=16x16:r=1:d=2 -f lavfi -i anullsrc=r=8000:cl=mono -t 2 -c:v libx264 -profile:v baseline -level 3.0 -pix_fmt yuv420p -tune stillimage -c:a aac -b:a 8k -movflags +faststart -map_metadata -1 -fflags +bitexact -flags:v +bitexact -flags:a +bitexact keep-awake.mp4
  ```

**Phone home claims only the lock.** Its foot reads *Screen stays awake* while one is held and *Set
Auto-Lock to Never* otherwise, the video included (`keepAwakeLine`): whether the video keeps an
iPhone awake is `FU-MANUAL-PHONE-HOME`'s measurement, and the page does not promise it. The lock is
requested once at a time: a hide and show while a request is pending takes no second one, and a lock
that arrives after the shell unmounts is released at once. An iPhone gives a web page no vibration, so feedback is on screen (D8).

`hooks/useKeepAwake.test.tsx` pins both paths and the line; `routes/PhoneHome.test.tsx` the landing,
the card's rows, the tiles on and off the rig and for a venue, the foot and the strip.
