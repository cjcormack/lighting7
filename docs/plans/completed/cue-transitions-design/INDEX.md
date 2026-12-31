# Cue transitions: design record

Source: a design session on 2026-12-22. Chris asked for a refined approach to cues and their
transitions: a more detailed timeline showing how each element fades between two cues, ways to
change how it does (curves, times, start, end), research into what other desks do, and a fit with the
current Timeline.

The page is [`cue-transitions.html`](cue-transitions.html), checked in as agreed; its mock-up works
in a browser. The live copy is
[on claude.ai](https://claude.ai/artifact/3DYVTQp8nCEcbDx9JTcrTF). The engineering half is
[`../cue-transitions-plan.md`](../cue-transitions-plan.md). Where the plan and the page disagree, the
plan wins on behaviour and the page on layout and copy.

## Asked and answered

| Question | Answer |
| --- | --- |
| How fine does timing go within a cue? | **Family, then group or fixture.** Single attributes (zoom apart from focus), and families only, were declined. |
| Where does the view live? | **A *Transition* tab in the shared cue editor's bottom pane, with a full-height button.** Opening between two Timeline rows, and a fourth full view, were declined. |
| The cue's fade goes from 5 s to 10 s: what does a lane with its own time do? | **Stays in seconds; *Stretch all* scales a transition on request.** Lanes stored as a share of the fade, and a switch per cue, were declined. |
| What does a GO pressed during a running fade do? | **Carries on from what the stage shows, for every cue.** Doing so only for cues with their own timing, and leaving it alone, were declined. |
| Which extras are in this plan? | **Each head later by with an Order, colour path, FX in and FX out lanes.** A curve the operator draws was left out. |
| How is a transition tried out? | **Scrubbed in the Stage view, and played on the rig.** |
| Which time-savers? | **Ready-made shapes, copying timing to other cues, Claude's tools.** Saving your own shapes was left out. |
| Do loose presses and *Update stage* use the lanes? | **No, a GO only.** Loose presses too, and everywhere, were declined. |
| Is the design agreed? | **Yes**, with the four details the page added after the first answers: a stepped setting changes at its lane's start, halfway or end; an FX lane goes by the group or fixture the FX runs on; *Play on the rig* fires no events or follow and is refused under the lock or during a run; the GO during a fade has a session of its own. |

## What other desks do

From web search summaries on 2026-12-22. The manuals themselves could not be opened from the session,
so check a detail before leaning on it. The page links each source.

- **ETC Eos** has Up, Down, Focus, Colour and Beam times on a cue, discrete time and delay per channel
  and parameter, curves, and colour paths. Its users say discrete timing is hard to see.
- **grandMA3** has In and Out fade and delay, times per feature group and per attribute, and times
  spread over a selection.
- **Hog 4** has fade, delay and path per parameter in a spreadsheet, and fanned times.
- **Avolites Titan** has delay and fade per attribute group with *Use Global* to go back, and fixture
  overlap.
- **MagicQ** has *View Times*, Simple by attribute type and Advanced by head.
- **Vista** draws each feature of each fixture as a bar on a timeline, dragged to retime. It is the
  closest to this design.

## Found while reading the code

Read, not reproduced. Sessions 1 and 2 reproduce the first two with a failing test.

- **Three curves play as Linear.** `CUE_CURVE_OPTIONS` (`frontend/src/lib/cueUtils.ts`) offers
  `EASE_IN`, `EASE_OUT` and `EASE_IN_OUT`, which `EasingCurve` lacks. `CueStackManager.activatePlaced`
  catches the failed `valueOf` and uses `LINEAR`. The cue routes store any string.
- **A GO during a fade jumps.** `CueCrossfadeDriver.cancel` drops the outgoing cue's rows and pins the
  incoming cue at full; the next fade then starts from there.
- **Colours cross in straight RGB**, so blue to amber passes through grey (`blendExtendedColours`).
- **An attribute only one of the two cues sets does not fade** unless it is the head's level: it lands
  at the GO, or stands until the fade ends (`composeLtp`). The design keeps this.
- **A crossfade pair is recognised by its weights adding up to 1** (`composeHtpScalar`), so Up and Down
  cannot be two weights on one head. The design gives each head and family one progress, shared by both
  cues.
