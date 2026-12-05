# Beat timing: design record

Source: a design session on 2026-12-04, following a question about when a Colour Cycle on SM1
changes colour relative to taps. A tap set the tempo and left the beat where it was, and Speed
counted in four-beat bars.

The page is [`beat-timing.html`](beat-timing.html). The engineering half is
[`../beat-timing-plan.md`](../beat-timing-plan.md). Where the plan and the page disagree, the plan
wins on behaviour and the page on layout and copy.

## Asked and answered

| Question | Answer |
| --- | --- |
| Should a single tap move the beat? | **Yes.** One tap is a re-sync on its own. Waiting for a second tap was declined. |
| Resync as a separate button, or the first tap of a run? | **A separate Resync.** The first tap restarting every cycle was declined. |
| Drop bars, or add beats-per-bar to a master? | **Drop bars.** A time signature was declined. |
| Should existing chases move to per-step speed? | **Yes, every one**, by a one-time step that leaves each playing as it did. The recommendation, no migration, was declined. |
| What does *One cycle for: Each head* mean on a per-step chase? | **Nothing: the pair is hidden and refused.** |
| Should a tap in Blind align the live beat? | **No.** Nothing a Blind tap does reaches the stage until Blind is left. |

The page says sessions 3 and 4 each bump the sync format without naming a number; the UV light
plan's session 3 takes 61 when it runs, so each takes the next free one.

## What other desks do

Read through search excerpts of the manufacturers' manuals on 2026-12-04; the manual sites could
not be fetched from the session. The page marks what was from memory.

- **ChamSys MagicQ:** tapping a Speed Master phase-syncs its chases and FX as well as setting the
  speed; *No Tap Sync* per master sets the tempo only; Ctrl+Flash resyncs the master's FX.
- **MA grandMA3:** *Learn* is *LearnSpeed* (rate) and *ReSync* (phase) together.
- **Avolites Titan:** a BPM master holds a speed and a synchronisation time; chase speed is per
  step, 60 BPM a step a second; *Edge Sync* nudges the phase.
- **Hog 4:** Tap Sync on the Go key; a chase step is a beat by default.
- **ETC Eos:** no live tap master; a rate is sampled in the effect editor.
- **Resolume, Ableton Link, SoundSwitch:** bars, phrases and a downbeat belong to these, not to any
  lighting desk read.

## Found while reading the code

- `MasterClock.tap()` is `setBpm` on the tap estimate; nothing a tap does reaches `totalTicks`.
- The clock fires its beat on ticks 1, 25, 49 and a `FREE` FX's phase 0 is at ticks 0, 96, so an FX
  steps one tick before the lamp. Read, not reproduced; session 1 tests it first.
- A paused adopted FX goes back to its cue paused: `isRunning` is in neither the settings
  `handBackAdopted` aligns nor the tags `returnAdoptedToCue` sheds.
- The spread already counts in an FX's own steps (`SpreadUnit.STEP`, resolved at expansion), which
  is the rule the speed takes.
