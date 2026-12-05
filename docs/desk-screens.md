# Desk screens — two windows, one programmer

The theatre desk runs two touch screens and, usually, an iPad. Every console makes a second screen
a **view on one programmer** rather than a second programmer, and so does this one: the fixture
selection, its attribute mask, the busk page, blind, the fade and the programmer's layer stack are
all **desk facts** — one value, server-owned, broadcast to everyone (`state/DeskSelection.kt`,
`docs/lighting-composition-model.md` §"Tier 2 — Programmer"). A window is a *viewport*, and the only things it
owns are what it is looking at and how it is framed.

**Two of those a window may decline to follow**, and the desk keeps holding them either way: the
selection (`lib/deskFollow.ts` in the client) and, since 2026-09-16, the busk page
(`lib/buskPageFollow.ts`). Each is a per-tab flag defaulting to follow, and each is marked either
way: a small link badge while it follows, a dashed chip while it does not — *This window* for the
selection, *Page: Own* for the page — and each is the toggle: press the badge to leave, the chip to
come back. Both can also be set from any window's Screens sheet: the selection with
`windows.follow`, the page with the row's *Page · Paged with the desk | Own page* segment. The
page is a **paging group** — every window paged with the desk, and the MIDI page buttons, page
together — so its badge names the other windows in the group, and a tab click on one pages them all.
The selection can only be declined where the window both selects and acts, which is busk Split and
the Programmer; Rig and Pads focus always follow
([`plans/completed/desk-follow-plan.md`](plans/completed/desk-follow-plan.md) D1–D11). The two flags
are deliberately independent — a second screen showing a *position* page while the first shows
a *colour* page, both pressing onto the one selection, is the case the page half was added for. The
desk fact does not change: a hardware *next page* button still moves `BuskPageState`, and every
window paged with the desk still moves with it.

This document is the operator-facing half: how a desk screen is opened, what names it, and the one
platform rule that silently breaks the whole thing when it is got wrong. The wire is in
[`websocket-engineering.md`](websocket-engineering.md) §"Windows"; the decisions and their reasons
are in [`plans/completed/multi-screen-plan.md`](plans/completed/multi-screen-plan.md) §2–§3.

## The one rule: open the desk screens at `http://localhost:8413/`

The desk serves **plain HTTP**. Three of the browser features a chromeless desk screen wants are
**secure-context** features — they exist only on an origin the browser considers
potentially-trustworthy:

| Feature | Used for | Secure context? |
|---|---|---|
| Web app installation (manifest `display`) | the chromeless launch with no Esc trap | yes |
| `Keyboard.lock(['Escape'])` | keeping Esc for the app instead of the browser | yes |
| Window Management (`getScreenDetails`) | *Open on Display 2* | yes |
| Fullscreen API (`requestFullscreen`) | the in-app *Full screen* item | **no** |

`http://localhost` **is** potentially-trustworthy; a LAN address such as `http://192.168.1.20:8413/` is not. So:

- **The two desk screens must be opened at `http://localhost:8413/`.** This is why the launcher's
  tray items hard-code that URL, and why *Copy link for another device* — which mints a LAN
  address — is a separate item.
- **The iPad gets none of the three.** It reaches the desk over the LAN, so it has the Fullscreen
  API and nothing else. That is the whole of the iPad story: *Add to Home Screen* on the copied
  link, which gives `standalone` from the manifest, plus the in-app *Full screen* item with
  Safari's own overlay button and swipe-down exit.
- **A phone gets none of them either, and no wake lock.** An iPad is not a phone: a phone is a touch
  screen whose short side is under 600 px (phone-views plan D2), and it lands on Phone home rather
  than the project's home (`frontend/docs/ui-phone.md`). Over the LAN the Wake Lock API is refused as
  the three above are, so Phone home keeps the screen on with a looping muted video instead, and a
  remote session, which is https, gets the real lock.

Nothing in the UI announces this. A desk screen that will not install, whose Esc keeps leaving
full screen, and whose *Open on Display 2* row is missing, has almost certainly been opened at a
LAN address. `FU-DESK-TLS` is the item for making the LAN origin trustworthy; until then, the rule
above is the whole mitigation.

## Opening a desk screen

### Windows — the tray items

The launcher's tray menu carries **Open Screen 1** and **Open Screen 2** beside *Open*. Each
spawns the installed browser in app mode:

```
msedge.exe --app=http://localhost:8413/?window=Screen%201
```

- **Edge first, then Chrome** (`launcher/DeskScreens.kt`), because a Windows desk has Edge and a
  second browser is the operator's own choice. Both `Program Files` roots are searched, and
  Chrome's per-user install under `%LOCALAPPDATA%` — a Chrome installed without admin rights is
  still a desk browser.
- **The items are absent, not disabled, where there is nothing to open them with**: on macOS, and
  on a Windows host with neither browser installed. `--app=` is a Chromium flag; a greyed-out item
  saying "use Chrome" would be a worse answer than no item.
- **Where each window opens is not remembered yet.** The two screens land wherever the browser
  last put them and the operator drags one across. `--window-position` is `FU-LAUNCHER-SCREEN-POSITION`.

### macOS — Add to Dock

Safari is a first-class desk browser here, not a fallback, and it has no `--app=`. The durable
route is **Add to Dock** (Safari 17, macOS Sonoma) on `http://localhost:8413/?window=Screen%201`,
then macOS full screen from the window's green button. That is OS full screen rather than the
Fullscreen API, so Esc does not leave it and no Keyboard Lock is needed — which is just as well,
because Safari has none.

The macOS tray therefore gains **no** screen items. Whether Safari will hold two Dock apps of one
origin with two different `?window=` start URLs, and whether it keeps the query on launch, is not
documented and is desk check S2.7; `FU-LAUNCHER-SCREEN-POSITION` covers whatever that finds.

### Anything else — the copied link

*Copy link for another device* in the Screens sheet mints `http://<lanUrl>/?window=<name>`. That is
how the iPad and any ad-hoc laptop arrive. They are ordinary windows in the registry and can be
moved from any other screen.

The desk no longer advertises a `lighting7-<host>.local` name, so a bookmark or home-screen icon
saved at that name no longer resolves: re-add it from a freshly copied link.

## What names a window

A window's name is what the Screens sheet lists, what the desk chip reads (*Desk · from Screen 1*)
and what a `selection.state` `source` carries.

- **`?window=Screen%202` on the launch URL wins**, once. It is read at boot into that tab's
  `sessionStorage` and stripped from the address bar. This is what makes a tray item, a Dock app
  and an *Add to Home Screen* icon name their windows without a per-browser store.
- **`sessionStorage`, never `localStorage`.** The two desk screens are two windows of one browser
  profile, and `localStorage` is shared by the profile — a name kept there would be one name for
  both screens. `sessionStorage` is per tab and survives a reload, which is exactly the lifetime a
  window name wants.
- **A tab opened by hand** gets *Window* plus a short suffix, and can be renamed for the life of
  that tab — from its own user menu or from any other window's Screens sheet.
- **A duplicated tab copies its `sessionStorage`**, so two windows can carry the same name and the
  same client-minted `windowId`. They are still two rows and still separately addressable: the id
  the desk uses is minted per socket, not by the client.

### What a name keeps

A **given** name — from `?window=` or a rename — also keeps that window's settings, so *Screen 2*
closed and reopened from the tray comes back as it was (hall-notes plan D13). They live in
`localStorage` under `desk.window.{name}.{key}` (`windowStorageArea` in
`frontend/src/lib/syncStore.ts`): one profile's two screens have two names, so two sets. A minted
*Window 3f9a* is never opened again, so its tab keeps `sessionStorage` as before; `windowIdentity`
marks a minted name (`desk.windowNameMinted`, `1` or `0`) to tell the two apart, and reads a tab
from before the flag as minted when its name has the minted shape. Three settings use it: the cue
sheet's **Editor** toggle, the editor pane's **height**, and the Prompt Book's **zoom**. The rest of
a window's facts (follow, the busk focus, the Programmer's table) are still the tab's.

The settings are the **name's**, not the tab's: two windows open at once under the same given name
share one set, and each sees the other's writes the next time it loads.

A **rename** copies this window's settings under the new name, replacing whatever that name already
held, so the window looks the same after the rename and after a reload.

## A window can be asked to render

Claude's `render_view` tool (stage-view plan session 4, `mcp-engineering.md` §"`render_view`")
needs a picture of a stage viewpoint, and the desk cannot draw WebGL itself — so it asks **one
open window** to draw it offscreen and send the frame back. What the operator should know:

- **Any signed-in desk window will do, on any view.** It need not be on the Stage view; a window on
  Busk or the Programmer is asked just the same. A window on the desk machine itself is asked
  before a tablet on the LAN, and among those the one that has been open longest. A phone or laptop
  reaching the desk through Remote access is never asked.
- **Nothing on its screen changes.** The picture is drawn on a canvas of its own that is never put
  on the page, with that window's viewpoint, camera, layers and source untouched, no DMX written
  and nothing toasted — mid-show, the operator sees nothing. It costs that window's GPU a moment,
  one render at a time.
- **With no window open, Claude is told so** (`RENDER_NO_WINDOW`) and should ask for one. A window
  in a background tab still renders; a machine that is asleep does not, and the tool times out
  naming the window it asked.

## A window can show the cue in edit

The cue editor's *Show on stage* (show-cue-editing plan D13) points the Stage view and Positions
plan of the window the editor is in at that cue, drawn as stored and never sent. A window on the
Stage view announces it as `source: 'edit'` with `editEntry` or `editCue` inside `viewOptions`, and
*Copy link* carries both. Another screen cannot be pointed at a cue from the Screens sheet: its Source
segment offers *Cue in edit* only while that window already shows one, so the row can only leave it.
A picker over every cue was declined. To put the hall screen on a cue, open the cue's editor there,
for instance from the Stage view's *Moves with*, or use a copied link.

## Edit in programmer with the programmer on the other screen

With the programmer on one screen and the Show, Timeline, Prompt Book or Cues table on the other,
*Edit in programmer* and *Blind edit in programmer* load the cue and leave the pressing window
where it is (timeline-rig plan D1–D3). Only a window signed in as the same user and showing the
programmer of the same project counts; with none, the press opens the programmer in this window. The cue's
heads go to the desk selection, so a programmer that follows the selection has them selected. A toast
names the screen the cue went to, with *Open here* to bring the programmer to this window instead.
*Open in FX editor* works the same way, turning the other screen's programmer to its FX table on
*Selection* with the FX picked.

## Kiosk mode

Not built, and nothing to build. For a screen nobody should be able to leave — a front-of-house
tablet, a lobby display — use the browser's or the OS's own kiosk mode:

```
msedge.exe --kiosk http://localhost:8413/?window=Lobby --edge-kiosk-type=fullscreen
```

It is a stronger guarantee than anything the app can offer from inside a page, and it is a
launch-time decision rather than an app setting, which is why it lives here as a note rather than
as a control in the Screens sheet.

## Related documentation

- [WebSocket Protocol](websocket-engineering.md) §"Windows" — the `windows.*` family: the registry,
  the announce, and the five commands one screen sends another; §"Stage render" — the one job the
  desk sends a single window
- [Composition Model](lighting-composition-model.md) — why the selection is one desk fact and not
  one per window
- [Windows Updates](windows-updates.md) — the launcher these tray items live in
- [`plans/completed/multi-screen-plan.md`](plans/completed/multi-screen-plan.md) — the decisions, the browser support
  matrix (§3.6) and the sessions
