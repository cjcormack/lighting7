# Stepped channels: a fade never runs a head through its strobes

> **Document status: DONE, 2026-12-27 — sessions 1–2 merged.** Planned 2026-12-23. Written from the design page Chris and Claude went through
> that day, agreed at its last question. Two sessions, each one PR, the second stacked on the first
> while that one is unmerged, each run by `/next-session` (§5). The page and the record are in
> [`stepped-channels-design/INDEX.md`](stepped-channels-design/INDEX.md).
>
> This document is the engineering half. Where it and the page disagree, this plan wins.

## 1. Context

A strobe channel is a list of settings laid end to end on one fader: closed, open, strobe, pulse, random.
The desk fades it like a dimmer, so a head passes through every setting on the way. It is
`AP-STEPPED-CHANNELS` in [`after-panto-plan.md`](../after-panto-plan.md), whose session 2 designed this plan.

What the code does, read at `9689407`. `K/` is `src/main/kotlin/uk/me/cormack/lighting7`.

- **STROBE takes the highest value** (`AttributeCategory.STROBE`, `K/fixture/FixtureAttribute.kt`), so
  `composeHtpScalar` (`K/fx/CueAssignmentResolver.kt`) scales a strobe by its cue's weight, up from 0.
- **`interpolate` blends every slider in a straight line.** Only a `DmxFixtureSetting` steps, at half way.
  A replacing stack blends the same way (`blendTowards`).
- **Reproduced:** an Orbit 70 going from a cue with no strobe to one at 248 is sent 0, 24, 62, 124, 186,
  223, 243, 248, which is strobe, pulse and random flash in turn. A fade out does the same backwards.
- **A late shutter, from the same cause.** The MAC 250 and Robe ColorSpot 575 open at 35, just above
  closed. By their bands the shutter stays shut for the first 57% (MAC) or 91% (Robe) of a fade up, and
  shuts 43% or 9% into a fade down.
- **Four types are closed at 0:** `gear4music-orbit-70-13ch`, `martin-mac-250-mode-4`,
  `robe-color-spot-575-mode-2` and `fusion-100-spot-mkii-15ch`. Every other strobe slider is open at 0.
- **The bands are declared already.** `StrobeBandsTest` holds every STROBE slider to bands that cover its
  range. `DmxSlider.rest` is the value a channel sits at when nothing holds it; only the Equinox UV Power
  Flood's rows use it.
- **The other fades ramp one channel at a time** and do not know the head's level: `resetToFallback`
  (`K/fx/FxTarget.kt`) through `fadeToValue`, run by `K/dmx/TickerState.kt`.

## 2. Decisions

Agreed with Chris, 2026-12-23.

| # | Decision |
|---|---|
| D1 | **The four types that are closed at 0 rest open.** A cue need not mention the shutter: one that sets only a dimmer lights the head (an Orbit 70, which is RGBW, once it also has a colour). |
| D2 | **The lit side decides when a strobe steps.** In a fade between two settings, if one side is dark the head keeps the lit side's strobe for the whole fade. If both are lit, it changes half way, as a gobo does. A side is dark when its level is 0 or its shutter is closed. A side that sets no strobe counts as what composes beneath it: the strobe another running stack sets on the head, else resting. |
| D3 | **Two values inside one setting still fade:** a slow strobe speeds up to a fast one. |
| D4 | **The latest strobe wins.** When two running stacks both set a strobe on one head, the latest GO wins, as with colour. STROBE becomes latest-takes-precedence. |
| D5 | **Iris, frost and speed fade inside their normal range**, and step half way if either end is outside it. |
| D6 | **A slider that is really a list always steps:** control mode, pattern, macro, static colour. Any other slider fades as now. One test lists every slider in the library and which kind it is, so a new type has to say. |
| D7 | **A fade that ramps one channel steps at once, and to closed at the end.** That is a programmer fade, a Look's or row's own fade, and *Update stage*. |
| D8 | **The Wash 42 is an exception to D1.** Its dimmer and strobe share one channel, so it does not rest open, and where a cue sets no strobe the channel stays the dimmer's. |
| D9 | **A closed cue's dimmer is left out of a fade.** Extends D2, chosen by Chris on 2026-12-27 in session 1's review. A cue behind a closed shutter gives no light, so in every fade D2 covers its level counts as 0: a GO from dimmer 255 and closed to dimmer 50 and open fades cleanly from 0 to 50, and the reverse fades 50 to 0, then lands closed with its stored dimmer. Without it the head flashed near full as the open side took the shutter. Whose shutter counts: at each end of a fade, before it and after it, one is on the head, the topmost stack's that sets a strobe there, and a cue's level counts only at an end where that one is open. So a cue with no strobe is closed by the one it lands on, two closed stacks handing over keep a head dark over a lit one, and a closed cue that lands while its stack's release still runs adds nothing until the release ends. A cue left out as it goes out stays out until it has gone. A cue standing behind a closed shutter, or one that a higher strobe opens, sends its dimmer as stored, and another cue or stack that lights the head keeps its own level. Declined: staying shut until half way, and keeping the flash. |

This plan's own:

- **P1. A side's level is what its own cue gives the head:** the channels `HeadIntensity` calls its levels, an
  element's parent and a parent's elements included, and a dimmerless head's colour. An FX the cue runs on
  one of those levels counts as lighting it. A head with no level channel counts as lit, as it does for Move
  in dark. A side whose cue sets no level takes it from beneath, as D2 does a strobe, so a head another stack
  still lights is not dark.
- **P2. Neither side lit: the step is at half way**, unseen. Where one side is closed the head stays closed for
  the whole fade, so an FX the closed cue runs on its dimmer (which D9 does not leave out) lights nothing.
- **P3. "Setting" means a declared band.** Two bands that do the same thing, such as the Orbit's five open
  ones, are still two settings; a step between them shows nothing.
- **P4. No stored show changes shape.** Nothing here needs a schema step or a sync version.

## 3. Every path that fades

| Path | What it does | Session |
|---|---|---|
| Cue crossfade, GO BACK, follow | D2 and D3, one side being the outgoing cue and the other the incoming, each with what composes beneath it where it sets no strobe | 1 |
| Stopping a stack | D2 and D3, against what composes beneath. With nothing there, the strobe holds until the light has gone, then rests open | 1 |
| A stack handing over to another, and a replacing stack | D2 and D3, between the stack and what it takes over from or covers | 1 |
| A playback fader | On a dimmer it never touches the strobe, which rests open under it. On a strobe it still picks the raw value, which now wins outright over every stack's strobe, closed included (D4) | 1 |
| A reload bringing the rig up, as a venue Update does | A strobe goes to its new value at once, with the other channels fading. So does a list, or an iris, frost or speed crossing the edge of its range (session 2) | 1, 2 |
| Blackout, or the grand master at 0 | Sends 0 to a strobe channel, as now | none |
| Iris, frost, speed and list sliders in any of the cue fades above | D5 and D6 | 2 |
| Programmer fade, a Look's or row's own fade, *Update stage* | D7 | 2 |
| An FX fading in or out | On a strobe or a list slider it takes over at half weight, as an FX on a gobo does. On an iris, frost or speed, D5, except that below half weight an FX leaving the range mixes toward its edge (session 2's *As built*) | 2 |
| Move in dark | Never moves a strobe. An iris it moves follows D5, unseen | 2 |

An attribute other than a strobe that only one of the two cues sets behaves as now: it lands at the GO, or
stands until the fade ends.

## 4. Meeting other plans

- **[Cue transitions](../cue-transitions-plan.md) session 3 waits for session 2 here.** Its Up and Down lanes then
  time these steps: a head coming up keeps its strobe for the whole lane, and half way means half way along
  the lane.
- **Cue transitions session 2** (a GO during a fade) and **after-panto session 3** (loose holds) work in the same
  crossfade code. Whichever lands second reads the other's change first. Once a GO during a fade starts from
  the stage, the outgoing side's strobe and level are the ones that hold shows.

## 5. Implementation: two sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the previous
session's branch while that PR is open (on `main` once merged), records the previous session's PR and head
SHA in the table below, and hands the session to `/verified-ship`. A session ends with its checks green
(§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written, and its row marked *in review* with
its branch. A session's PR is titled *Stepped channels: session N — title*. Never merge a later session's PR
before an earlier one.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | Shutters rest open, and a GO steps | merged | `claude/dazzling-rubin-vtcgcb` | [#631](https://github.com/cjcormack/lighting7/pull/631) | 20f2918f |
| 2 | Every other channel and fade | merged | `claude/eager-newton-4l59qy` | [#633](https://github.com/cjcormack/lighting7/pull/633) | c69b9968 |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — Shutters rest open, and a GO steps

- **Reproduce first:** resolver tests showing an Orbit 70 swept through its strobes on a fade up and a fade
  down, a MAC 250 and a Robe 575 opening late and shutting early, and an open to strobe change with both
  sides lit running through every band between.
- **Rest open (D1, D8):** the four types' strobe channels rest at their open value. The Wash 42 does not. A
  type whose strobe is closed at 0 has to rest open or be named as an exception, held by a library test.
- **Latest wins (D4):** STROBE becomes latest-takes-precedence. A playback fader on a strobe gives the same
  output as before for its own level, and now wins over a running cue's strobe, whichever is higher (§6).
- **The lit side (D2, D3, P1 to P3)** in the cue crossfade, GO BACK, a follow, a stop, a stack handing over and
  a replacing stack. The resolver has to know each side's level for the head, on its elements and its parent
  too. A strobe stored as a setting follows the same rule. A Wash 42 side that sets a strobe is lit by it.
- **Unchanged:** a fade where neither cue changes the strobe; every other attribute; blackout and the grand
  master; a pad hold on a strobe, which stays latest on top.
- **Tests:** the reproduced cases, now steady; the lit side up, down and with both lit, for closed, open,
  strobe and pulse; two speeds in one band; a side with no strobe, over nothing and over another running
  stack's strobe, lit and dark beneath, with no jump when the outgoing row goes; neither lit; a dimmerless
  head, a head with elements, and a head lit only by an FX; a stop, over nothing and over another stack's
  strobe; a handover and a replacing stack; two stacks strobing one head; the Wash 42; a playback fader on a
  strobe, alone and over a running cue's, its closed setting included; the four types' rest values, and
  blackout still closing them.
- **Docs:** `docs/lighting-composition-model.md` (the rules by category, §"Tier 5", §"Crossfade behaviour");
  `docs/fixtures-engineering.md` §"Strobe" and §"DmxSlider"; `docs/cue-stacks-engineering.md` §"Crossfade"; a
  `manual-validation.md` row for the Orbits, a MAC 250 and a Robe fading up and down on the rig.
- **Checks:** `fx.*`, `fixture.*`, `show.*`, `routes.*` and `midi.*`; the `[crossfade]` benchmark before and after,
  recorded in `docs/testing-engineering.md`.

### Session 2 — Every other channel and fade

- **Reproduce first:** a Robe iris fading from a pulse setting to open; a list slider (the Shehds' control
  mode) running through its programs between two cues; a programmer fade of an Orbit's strobe sweeping its
  bands; an FX on a strobe fading in through them.
- **Each slider's kind (D5, D6):** fades, fades inside a range, or steps. Category alone does not decide: the
  Orbit's `staticColour` is a COLOUR slider and the Sol Party's `fx` an OTHER one, and both are lists. Read every
  slider in the library and declare what its type's manual says. The library test names each one, so a new
  slider fails until it is placed.
- **In range:** only the Robe's iris and frost declare a normal range today (`activeMin` and `activeMax`,
  1 to 179). 0 is their open or none, and joins the range without a jump, so a fade to it stays smooth. A speed
  slider with a band that is not a speed declares the range that is. *As built:* the MAC 250's two speeds already
  declared theirs (3 to 245, `speedFastest` and `speedSlowest`), and so did the Revolution's focus timing, whose 255
  is as fast as it can (`timingFastFrom`), so its range is 0 to 254. No type needed a new range.
- **The per-channel fades (D7):** a programmer fade and its clear, a Look's or row's own fade and *Update stage*.
  Within one setting they ramp as now. Everything but a strobe going to closed steps at once. *As built:* this
  replaces session 1's rule that a strobe row's own fade snaps where another cue sets the strobe too.
- **FX (§3):** an FX on a strobe or a list slider takes over at half weight, at both ends of its envelope. A
  steady FX at full weight is unchanged, and so is one blending on an ordinary slider. *As built:* on an iris, frost or
  speed this departs from D5 read literally. Where the level underneath is inside the range and the FX's is outside,
  an FX below half weight mixes toward the range's edge rather than holding the level underneath; from half weight up
  its own level is sent. One tick cannot tell a steady FX from an oscillating one, and holding made an oscillating FX
  jump twice a cycle as it passed the edge. A level underneath that is outside the range still holds until half weight.
- **Tests:** the reproduced cases; a range crossed, left and entered, and 0 joining it; a list slider in a
  crossfade, a programmer fade and under an FX; a step to closed landing last; clearing a strobing head over
  2 s stopping the strobe at once; an iris Move in dark carries; the library list.
- **Docs:** `docs/fixtures-engineering.md` (a slider's kind, and what a new type declares);
  `docs/lighting-composition-model.md` §"Crossfade behaviour", §"Fades" and §"Fade envelopes";
  `docs/fx-engineering.md` §"Blend Modes"; the Completed row for `AP-STEPPED-CHANNELS` in
  [`followups.md`](../followups.md); a `manual-validation.md` row for a programmer fade on a strobing head.
- **Checks:** `fx.*`, `fixture.*`, `dmx.*`, `show.*` and `routes.*`; the `[crossfade]` benchmark. It is the plan's
  last session: after its PR, `/next-session` §8 closes the plan.

## 6. What changes for an existing show

Each PR's description says its own.

- **A stored cue that raises one of the four types with no strobe set is dark today and will light** (session
  1). Sleeping Beauty's cue rows and Looks, as synced on 19 December, have none.
- **Two stacks strobing one head:** the latest GO wins, not the higher number (session 1).
- **A playback fader on a strobe takes it from the running cue**, whichever is higher, until it is back at 0
  (session 1). Low on its travel is closed on the four types: the first third of a Robe's fader shuts a head the
  cue has lit, where today the cue's open wins. It follows from D4 and the fader picking the raw value.
- **An idle strobe channel on the four types reads 248, 35 or 246** in the DMX sheet, not 0 (session 1).
- **A stored FX on one of the four types' strobes in Max or Add now starts from the open value**, 248, 35 or 246,
  not 0 (session 1). On an Orbit 70 a Max FX does nothing unless a cue lowers the strobe, and an Add one runs up to
  255. A Replace FX, the default, is unchanged.
- **A list-type slider jumps half way through a fade** where it ran through its programs (session 2).

## 7. Explicitly out of scope

- **An iris or any beam channel moving while lit.** That is a real fade, and belongs to
  [`AP-LIT-MOVES`](../after-panto-plan.md#ap-lit-moves).
- Warning about a cue that lights a head with its shutter closed, and Record adding an open strobe (both
  declined for D1).
- Rebuilding the per-channel fades to see the whole head (declined for D7).
- Choosing on a cue when its strobe steps.

## 8. Verification

- **Session 1:** on the rig, an Orbit fades up and down with no flicker, a MAC 250 and a Robe 575 follow their
  dimmers from the first moment to the last, and a cue with only a dimmer lights each of them (for the Orbit, a dimmer and a colour).
- **Session 2:** clearing a strobing head over 2 seconds stops the strobe and fades the light, and a Shehds'
  control mode changes once in a fade.
