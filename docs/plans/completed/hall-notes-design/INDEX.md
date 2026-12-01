# Hall notes: design record

Source: a design session on 2026-11-30. Chris brought eight notes from testing the rig and
programming the pantomime at The Commemoration Hall the day before, and the manual for an Equinox UV
Power Flood (EQLED029).

The page is [`hall-notes.html`](hall-notes.html). The engineering half is
[`../hall-notes-plan.md`](../hall-notes-plan.md). Where the plan and the page disagree, the plan
wins on behaviour and the page on layout and copy.

## Asked and answered

| Question | Answer |
| --- | --- |
| What makes a programmer FX the latest against a value? | **Starting it, pressing it again, or *Bring to front*.** Editing its parameters does not. Re-dating on any edit, and a later value stopping the FX for good, were declined. |
| How does Include arm for a busk pad? | **One press arms it for the next pad and it disarms itself; a double press latches it.** One-shot only and latch only were declined. |
| What does picking a cue in a stack that is not live do? | **It becomes next and GO fires it.** Firing at once is in the row's menu. Firing on the pick was declined. |
| Where is a window's setting kept? | **Under the window's name on this machine.** One value for the desk, and leaving it per tab, were declined. |
| Which phone layout for the FX view? | **The list first, the inspector as a sheet, the graph behind a chip.** The small fix to today's layout was declined. |
| How are the UV Power Flood's four rows modelled? | **As four elements resting at full.** Four plain sliders, and master only, were declined. |
| What did channel 3 do at the Hall at 0? | **Not tested.** The type follows the manual and a manual-validation row asks for the check. |

## What the other desks do (note 1 and note 2)

Read from search excerpts of the manuals; the session's network policy did not open the manual sites.

- **ChamSys MagicQ.** An FX is a layer added to the base level. *Programmer overrides FX* (off except
  in Hog II Warp mode) gives a channel with a base level in the programmer "an implicit zero FX", so
  playback FX are ignored on it; FX added to the programmer still run. INC then an Execute item loads
  it into the programmer.
- **Avolites Titan.** A shape is *Overlay* (the default) or *LTP* per playback; under LTP a more
  recent playback of equal or higher priority takes the attribute and killing it restores the shape.
  The programmer is High priority. *Block shape* is now *Mask FX*.
- **grandMA3.** An absolute phaser is replaced by a later absolute value by plain LTP; a relative one
  rides on the absolute value. *Stomp* stops one deliberately.

None dates an FX by its output changing; all date it by when it was started or stored.
