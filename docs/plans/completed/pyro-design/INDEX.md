# Pyro: design record

Source: a design session on 2026-12-05. Chris asked for the confetti cannons' state to be exposed
better: say which tubes hold a cartridge, arm from a busk pad that lights a surface pad, fire from a
cue, and see it all in one panel.

The page is [`pyro.html`](pyro.html). The engineering half is [`../pyro-plan.md`](../pyro-plan.md).
Where the plan and the page disagree, the plan wins on behaviour and the page on layout and copy.

## Asked and answered

| Question | Answer |
| --- | --- |
| What is a tube before anyone sets it? | **Empty.** Nothing fires until a cartridge is switched on. Loaded by default was declined. |
| Does the desk show that a tube has fired? | **Yes, *fired 21:42*, and it fires again.** No mark was declined. |
| What is the fire command in a cue? | **Per-tube events stay, and *All loaded tubes* joins them.** Per-tube only, and all-loaded only, were declined. |
| How long does the arm hold? | **60 s, with a button to extend it** (Chris's own answer). *+60 s* is on the Pyro panel and each cannon's panel; the pad stays a toggle. Holding the pad to extend, a pad press that extends, armed until disarmed and a per-desk length were declined. |
| Where does the Pyro panel live? | **An overview panel opened from the toolbar.** A routed view was declined. |
| Does anything left out come in? | **No.** No arm binding without a pad, no OSC arm address, no MCP arm or fire tool, no phone view. |

## Found while reading the code

- A fire command in a cue already exists: cue events (`cue_events`, portable since format 21), one
  `(patch, trigger, offset)` per row, fired on the cue's first hold and only while armed.
- The tube state is inverted from what was asked for: `effect_tube_state` holds a row per **spent**
  tube, loaded is the absence of a row, and a spent tube refuses every fire until *Reload…*.
- Arming while armed already extends without dropping the arm (`armEpoch` moves only when an arm
  begins), so *+60 s* needs no service change beyond a caller.
- Every busk pad points at a record, under a CHECK SQLite cannot alter; no pad is a desk function.
- The surface `fire` binding's LED is `Led.None`, and no binding arms.
- The page first said the next sync format was 61, from the UV light plan; `SyncDtos.kt` writes 62.
