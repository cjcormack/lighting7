# Stepped channels: design record

Source: session 2 of [`../../after-panto-plan.md`](../../after-panto-plan.md), a design session on 2026-12-23. It
took `AP-STEPPED-CHANNELS`: during the pantomime the Orbits strobed on the way up and down.

The page is [`stepped-channels.html`](stepped-channels.html), checked in as agreed. The live copy is
[on claude.ai](https://claude.ai/artifact/8pheYWSKeGui8ynQ1iQWDz). The engineering half is
[`../stepped-channels-plan.md`](../stepped-channels-plan.md). Where the plan and the page disagree, the plan
wins.

## Asked and answered

| Question | Answer |
| --- | --- |
| Four types are dark with their strobe channel at 0. What happens when a cue sets no strobe on one? | **Rest open.** Staying dark with a warning, and Record adding an open strobe, were declined. |
| When does a change between two strobe settings happen in a fade? | **The lit side decides:** one side dark keeps the lit side's strobe throughout, both lit changes half way. Always at the start, and only closed being special (opens first, closes last), were declined. |
| Both cues strobe at different speeds: does the speed fade? | **Yes.** A step was declined. |
| Two running stacks set a strobe on one head: which wins? | **The latest GO.** The highest number, as now, was declined. |
| How do other channels with several settings on one fader behave? | **Iris, frost and speed fade in range, else step half way; lists always step.** Covering only strobe, iris and frost, and only strobe, were declined. |
| What did Chris see the iris do? | **It moved while lit**, on a Source Four Revolution. A real fade, so it goes to `AP-LIT-MOVES`. |
| What does a step do in a programmer fade, a Look's own fade or *Update stage*, which cannot see the head's level? | **It lands at once, except a step to closed, which lands at the end.** Rebuilding those fades to see the whole head was declined. |
| Which plan builds it? | **Its own, in two sessions**, with cue transitions session 3 waiting for it. Adding sessions to cue transitions was declined. |
| Is the design agreed? | **Yes**, with what the page added after the first answers: the two-session split, and the Wash 42 left as it is when no strobe is set, because its dimmer and strobe share one channel. |

The plan's P1 to P4 were settled in writing it, not asked. So was what a side with no strobe counts as when
another running stack sets one: that stack's strobe, not the rest value (D2).

## Found while reading the code

**Reproduced**, in a throwaway test of `CueAssignmentResolver`, since deleted:

- An Orbit 70 going from a cue with no strobe to one at 248 is sent 0, 24, 62, 124, 186, 223, 243 and 248 at 0,
  10, 25, 50, 75, 90, 98 and 100% of the fade. The way down is the same backwards. With 248 on both sides it
  stays at 248.
- With both sides lit, 248 to 60 sweeps through 229, 201, 154, 107, 78 and 63.
- A Robe ColorSpot 575's iris going from 230 to 0 sweeps through its pulse settings. An iris only the
  incoming cue sets lands at once.

**Worked out from the declared bands**, for a straight-line fade:

| Type | Closed | Open | Shut for the first | Shuts on the way down at |
| --- | --- | --- | --- | --- |
| MAC 250 | 0–19 | 35 | 57% | 43% |
| Robe ColorSpot 575 | 0–31 | 35 | 91% | 9% |

**Read, not reproduced:**

- Only the Orbit 70, the MAC 250, the Robe ColorSpot 575 and the Fusion 100 Spot in 15-channel mode are
  closed at 0. Their open values are 248, 35, 35 and 246.
- Highest-takes-precedence picks by where a type happens to put its bands: open beats strobe on an Orbit, and
  strobe beats open on a Hex.
- Only the Robe's iris and frost declare `activeMin` and `activeMax` (1 to 179).
- Sliders that are lists: the Shehds' `controlMode`, the Laserworld's `pattern` and `drawingEffect`, the
  Scantastic's `colourPattern` sliders, `autoScroll` and `movementMacros`, the Sol Party's `intMode` and `fx`, and
  the Orbit's `staticColour`. Session 2 of the plan reads the rest.
- A playback level carries a highest-wins key by weight and a latest-wins one by its value's share, so a fader
  on a strobe gives the same output for its own level either way. Over a running cue's strobe it differs: once
  the latest wins, the fader's value does, closed included (the plan's §6).

**In Sleeping Beauty**, as synced on 19 December, from cue rows and Looks only (palette layers, FX and pad
presses not counted):

- Every stored strobe on the four types is open, and no cue lights one without setting it.
- Five fading GOs in Act 1 cross a MAC or Robe lit, and with its strobe set, on one side only.
- Six in Act 2 sweep the Orbits, with the stored dimmer at 0 on the side that sets the strobe.
