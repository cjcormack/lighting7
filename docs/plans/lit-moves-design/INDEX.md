# Lit moves: design record

Source: session 12 of [`../after-panto-plan.md`](../after-panto-plan.md), a design session on 2026-12-26. It took
`AP-LIT-MOVES`: tools to find, see and fix heads that move while lit between cues.

The page is [`lit-moves.html`](lit-moves.html), checked in as agreed. The live copy is
[on claude.ai](https://claude.ai/artifact/J2dtnTmnRCUtJpVHo8GNNw). The engineering half is
[`../lit-moves-plan.md`](../lit-moves-plan.md). Where the plan and the page disagree, the plan wins on behaviour and
the page on layout and copy.

## Asked and answered

| Question | Answer |
| --- | --- |
| Which lit moves looked worst from the house? Offered: Wannabe, Blind Date, Carabossy, songs ending. | **"Hard to say as sometimes it looked deliberate."** None was named, which led to *Meant*. |
| What should count as a lit move worth reporting? | **15° or more, faster than 20° a second**, for a head lit on both sides of the GO, plus any head turning over, any movement FX starting or ending, and a lit iris, gobo, colour wheel or scroller travelling. 30° or more, and every lit move, were declined. |
| Where should a stack's lit moves be listed? | **The ▲ on each cue, plus a *Lit moves* list** opened from the stack's Move in dark block. Only the ▲, and a view of its own, were declined. |
| Which fixes should be in? | **Go the short way, Slow it down, Dip it.** Other heads covering the wash, and suggesting heads for an FX, were declined. |
| How do you tell the desk a move is meant? | **Mark a head's move, or every head of a GO.** Stored with the cue and synced, and counted again if it changes by more than 15°. Marking the whole cue, and no marking, were declined. |
| Should the desk ever fix a move by itself? | **No, only on a press.** Taking the short way at every GO was declined. |
| How should a path be drawn? | **A line on the floor.** Ghost beams, and both, were declined. |
| Should the desk help stop new turn-overs? | **No, the list is enough.** Aiming the way nearest where the head is now was declined. |
| Is the design agreed? | **Yes**, as the page stands: a mark also lapses when a different cue comes before it, and there are seven sessions, three that can start now and four that wait for cue transitions. |

The plan's P1 to P12 were settled in writing it, not asked. They refine the page in these places:

- A turn-over needs another way at least 45° shorter (P2).
- The ▲ keeps the heads it warns of today that come up as they move, though the page counts only heads lit on both
  sides (P6).
- *Go the short way* can turn either cue of the pair, and proposes one (P9).
- A head whose position or beam only one of the two cues sets steps from or to its rest. It counts, and is not offered
  *Slow it down* or *Dip it* (P12).
- *Slow it down* does not clear a turn-over or an FX from the count, which takes them at any speed (session 6).
- A dip takes a quarter of its lane to go out and a quarter to come back (P11).

## How it was measured

*Sleeping Beauty* as pushed on 19 December, imported pull-only into a desk with no rig, on a cloud container, code at
`ad35fc513`. Throwaway scripts did the reading, and nothing went to the cloud.

- **Stored moves:** each entry's composed channels from `GET …/cue-stacks/{id}/preview`, with nothing on stage, turned into
  degrees and compared with the entry before, for the 20 movers in Acts 1 and 2.
- **FX:** five GOs played on the desk with the channel stream recorded, one run each. Where the FX is in its path at the GO
  changes the answer, so these are examples.
- **The floor paths** on the page come from the venue's patch, with pan and tilt moving together in a straight line.

What the rig did was not measured, and no aim was checked on a real head.

## Found by measuring

- **Nine lit moves over 100°, in seven GOs, all turn-overs:**

| GO | Head | Turned | Shortest way |
| --- | --- | --- | --- |
| Act 1 Q14 → Q14.5 | LX1 Shehds SR | 137° | 43° |
| Act 1 Q15 → Q16 | LX1 Shehds SR | 137° | 43° |
| Act 1 Q23 → Q24 | LX2 Shehds SL | 179° | 1° |
| Act 1 Q25 → Q26 | LX2 Shehds SL | 179° | 1° |
| Act 1 Q33 → Q34 | LX1 Shehds SR | 137° | 43° |
| Act 2 Q40 → Q41 | LX1 Shehds SL | 152° | 28° |
| Act 2 Q41 → Q42 | LX2 Shehds SR | 157° | 23° |
| Act 2 Q41 → Q42 | LX2 Shehds SL | 205° | 25° |
| Act 2 Q41 → Q42 | LX1 Shehds SL | 152° | 28° |

- **A movement FX ending**, the Shehds' top speed in degrees a second:

| GO | Fade | During the FX | Coming back |
| --- | --- | --- | --- |
| Act 1 Q5 → Q6 | 1 s | 23 | 29 |
| Act 1 Q27 → Q28 | 0.5 s | 24 | 50 to 57 |
| Act 2 Q41 → Q42, with three turn-overs | 1 s | 53 | 81 to 229 |
| Act 2 Q6 → Q7 | 0.5 s | 308 | 220 to 267 |
| Act 2 Q8 → Q9 | 0.5 s | 308 | 219 to 290 |

- **The static plan** names 358 lit lines over the two acts, 252 of them only colour. All 358 are `LIT_BEFORE`. Act 1 Q28,
  Big Spender's end, has none.
- **The agreed rule** finds 21 GOs by position and FX. A lit iris changes at three more, Act 1 Q36, Q37 and Q44, all on the
  Revolutions. A snap was taken as fast as the type's declared `Travel`, which is mostly an estimate.

## Read, not reproduced

- `aimAt` (`show/FixtureAim.kt`) picks the pose nearest each axis's zero, so two points close together can come out as
  different ways round.
- An additive Path FX adds to the stored pan and tilt, so around a turned pose it runs mirrored in tilt.
- A head's position comes from a cue's own row, a row that points to a palette, a Look or a palette layer. Some are shared,
  so turning one changes every cue that uses it.
- Changing a Look or palette that is on stage republishes it, so a turned head would move at once.
- Move in dark reads darkness from the output, so a dip would look to it like a head gone dark.
