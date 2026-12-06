# Phone views: design record

Source: a design session on 2026-12-05. Chris asked for a landing page for the desk on a phone and
for phone-specific views, a view for focusing fixtures among them. The desk opened on a phone as the
project's card grid, and its sheets were the desktop's.

The page is [`phone-views.html`](phone-views.html), with a live copy at
<https://claude.ai/artifact/Bd3vruGyuCcn5rtt7LTwN6>. That copy is private to Chris and a
convenience; the files here are the authority. The engineering half is
[`../phone-views-plan.md`](../phone-views-plan.md). Where the plan and the page disagree, the plan
wins on behaviour and the page on layout and copy.

## Asked and answered

Chris answered these on 2026-12-05, in three rounds, and agreed the page the same day.

| Question | Answer |
| --- | --- |
| Which new phone views? | **One light at a time, a rig check and quick control**, beside tiles for the Show runner and Busk. A notes list was left out here and added two questions later. |
| When does the phone landing page appear? | **Automatically on a phone.** Opt-in, and a choice remembered per phone, were declined. |
| How do you move between phone views? | **Home tiles and full-screen views**, with *Home* top left. A bottom tab bar and a top switcher were declined. |
| What is the one-light-at-a-time view called? | **Check**, covering a focus call and a rig check. *Focus* (which already names four things on the desk) and *Focus call* were declined. |
| Where do a rig check's marks live? | **"Let's add notes."** The OK tally lives on the desk until *New check*; a fault is a note. |
| How far does Check go for moving heads? | **Level, Locate and a pan and tilt pad.** Level and Locate only, and position palette touch-up from the phone, were declined. |
| The phone goes away with a light up. What does the desk do? | **Hold it and say so on every screen.** Letting go after a few minutes, and at once, were declined. |
| Which phones? | **iPhone.** |
| Where are notes stored? | **On this desk, per fixture, never synced.** In the show, and with the check until reset, were declined. |

The page's §"Decided without asking" lists six calls Claude made from those answers. Chris agreed
the page with them in it; the plan numbers them among its decisions.

## What other desks do

Read on 2026-12-05 from manufacturers' manuals, support pages and App Store listings. The page marks
what came from a search excerpt.

- **ETC Eos iRFR / aRFR:** a tab bar of modes. *Channel Check* with Next and Last; *Rem Dim* puts
  everything unselected out and restores the stage on a second press; *Highlight* isolates one
  fixture of a group. Reviews complain of no labels, no key click or haptics, and tabs under the
  iPhone's home bar. A check entered without *Check* steps the command line and leaves the lights.
- **ETC hardware RFR:** Park, Live, Playback and Patch modes. Park mode is channel check and address
  check; a thumbwheel is Next and Last; soft keys are Full, Out and RemDim.
- **MA grandMA2 web remote:** a Phone mode, one view at a time; Set, Next and Previous along the
  bottom of almost every window; three remote users at most and no remote administrator.
- **MA grandMA3 web remote:** a mirror of display 1, with no phone layout.
- **ChamSys MagicQ Remote:** opens on a connection view; a Position view with a multitouch pan and
  tilt pad; the screen stays awake while connected.
- **Avolites Titan Remote:** a bar naming the console with its response time, green, orange over
  250 ms, red over a second; Locate, and Highlight with Prev and Next through a group. Its
  programmer is separate from the console's.
- **LightChannel (third party, for Eos):** tracks which channels are focused and shows gel, dimmer
  and focus notes beside the remote. No first-party remote has notes.

Not verified from any source: volume-key stepping, a pocket lock, RDM in a console remote.

## Found while reading the code

Read at `022c9820`, and walked on the hall desk at 375 × 812 with Sleeping Beauty on the rig.

- `/` is `ProjectHomeRedirect` for every screen. A phone gets the project home's 20 cards, and the
  hamburger drawer is its only navigation.
- Highlight is the browser's: `useHighlight` sets the dimmer to 255 and restores it on release.
  Nothing on the desk knows one is on.
- Locate is the desk's: `LocateManager` holds which targets are located, their values sit in the
  programmer under the owner `locate`, and `ShowCarry` carries both across a reload. Check takes
  that shape.
- A slot written `touched = false` is left out of Record and Update (the `unpark` owner's rule), and
  `ProgrammerStore.UNTRACKED_OWNERS` is what undo skips.
- `selection.subselect`'s Next and Prev walk `BuskRigOrder`, which holds only what the busk rig has
  a tile for. Nothing walks a bar.
- A patch has a gel, a lantern and a rigging, and no free text.
- `effect_tube_states` is machine-local because it describes "the physical cannon, not the show".
  Notes are the same kind of fact.
- No `wakeLock` and no `navigator.vibrate` anywhere in the frontend. A phone on the LAN reaches the
  desk over http, which is not a secure context, so the Wake Lock API is refused there.
- The Show runner (`RunMobile`), Busk's `narrow` board, `PhoneSheet`, QR sign-in and the manifest
  already work on a phone.
