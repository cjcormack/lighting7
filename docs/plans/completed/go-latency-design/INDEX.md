# GO latency: design record

Source: session 6 of [`../../after-panto-plan.md`](../../after-panto-plan.md), a design session on 2026-12-24. It
took `AP-SOAK-HARNESS`, `AP-MIDI-TRACING`, `AP-GO-FROM-MEMORY`, `AP-GO-HOLDS-SURFACE`, `AP-SURFACE-INPUT-THREAD`,
`AP-COLD-START-GO` and `AP-SNAP-WRITE-DIRECT`: how fast a press on a surface reaches the light, and what makes some slow.

The page is [`go-latency.html`](go-latency.html), checked in as agreed. The live copy is
[on claude.ai](https://claude.ai/artifact/2WhbgCx7dgb61PjNnStXUW). The engineering half is
[`../go-latency-plan.md`](../go-latency-plan.md). Where the plan and the page disagree, the plan wins.

## Asked and answered

| Question | Answer |
| --- | --- |
| What should a surface GO be held to, from press to changed Art-Net? | **Even it out.** Warm: 95% within 55 ms, none over 75. First after a start: within 120 ms. Beside a cue edit: the same as warm. The next press or fader behind a GO: 95% within 20 ms, none over 40. Warm 95% within 40 ms, and fixing only the two worst cases, were declined. |
| How does a GO stop waiting for the database? | **Read connections of its own**, its reads gathered into one. Answering from memory was declined, now or as a follow-up: every edit, undo and sync would have to refresh the copy, and a miss fires the wrong cue. |
| How far does the soak harness go? | **Trimmed, with the X-Touch**: the web, OSC and a pretend X-Touch in the desk behind a start-up switch; probe channels, cue edits, screens and sync; short runs or hours. The full note (JACK, Java Flight Recorder, a CPU sampler, Sentry captures), and leaving the X-Touch out, were declined. |
| May the desk take longer to start, so the first GO is quick? | **Yes, before it says ready**, 1 to 2 s longer. Warming just after ready was declined. |
| What order do things keep once the work after a GO leaves the button's thread? | **Presses and faders act strictly in the order made, and the rest runs in one queue of its own, also in order.** Letting faders overtake, and leaving the work where it is, were declined. |
| How much of the input-queue rework is done? | **Never lose a press.** Presses and releases are never dropped, and waiting moves of one fader merge into the latest. A thread per device, and doing nothing, were declined. |
| Should snap writes skipping the fade workers be dropped? | **Yes**, reopened only if the harness shows a wait over 20 ms. Keeping it on the list was declined. |
| Is the order right? | **Yes, five sessions**: the harness, tracing, reads off the write connection, a warm start, listening sooner. A warm start second, and tracing last, were declined. |
| Is the design agreed? | **Yes**, as the page stands. |

The plan's P1 to P11 were settled in writing it, not asked. They refine the page in three places:

- The run record stays on the press, since the recorder stamps its times when told, and every action uses the queue, not a GO alone (P2, P3).
- Encoder moves, and those of a driven fader nobody is touching, are not merged (P5).
- After a start, the history is rebuilt in the background when something clears it, and no press waits for it (P8, P9).

The page's *95% within 56 ms* for a warm GO today is the worst of 12, not a 95th percentile.

## How it was measured

*Sleeping Beauty*, imported from the cloud with its 97 surface bindings, on a 4-core cloud container. A throwaway build at
`9252f89` timed each step, and heard a pretend X-Touch Compact over loopback. *Light* is the first Art-Net frame with a
changed value after the cue is applied. Each scenario is 12 GOs, or 24 beside an edit, so the figures show the causes
and not a baseline.

The prototype used the same build with two changes: the reads of a GO, and of what follows a GO or an edit, on the screens'
reader pool; and the history, every cue's read and each stack's run state gone through once before ready.

## Found by measuring

- **The first input after a start loads the undo history on its own thread** (`HistoryService.ensure`, from
  `SurfaceInputRouter`): 488 and 624 ms. No note had it. Any input does it, a fader too, and OSC, REST, the WebSocket and
  MCP share the lazy load. With the history already loaded, a first GO's cue was applied after 137 ms.
- **A warm surface GO takes the writer about ten times**, six before the light: the playhead, the stack, what is next, the
  stack again by its uuid, the advance and the cue. That is about 10 ms of its 13 to the cue being applied.
- **After the light the thread waits 12 to 29 ms**, 52 on a first GO, for the surface's redraw to read the playhead. `planMoveInDark`
  holds the writer at that moment.
- **After a cue edit** the readers in front of a GO are move in dark's plan, `SceneryService.load`, the run recorder's checks, the
  bindings' health and the palette and Look snapshots.
- **Snap writes barely wait:** 2,335 calls to `apply()` had a 99th percentile of 3.2 ms and a worst of 8.9 ms. The FX pass's
  4,116 had 2.8 and 6.5.
- **400 fader moves 15 ms apart**, with 8 GOs among them, were handled in 0.5 ms typically, 1.3 ms at the 95th percentile and
  33 ms at worst.
- **The prototype's figures** are in the plan's §1. Its fader behind a GO still took up to 25 ms, so the 20 ms target needs
  session 5 as well as session 3.

## Read, not reproduced

- None of the six reads before the light writes. Crossing to the next stack (`performShowAdvance`) and starting the show
  (`performShowActivate`) set the playhead, so they do. So do stopping it (`performShowStop`) and the show's go-to (`performShowGoTo`).
- A second operator GO on one stack within 400 ms is refused (`GoCooldown`), so two GOs on a stack never queue.
- An input buffer holds 256 events and drops the oldest, which could be a release (`KtMidiController`).
- A run state carries a sequence number, and the sockets already hold back one older than what they sent (`CueRunStateGate`).
- A transaction inside another joins the outer one, so a read cannot change connection part way.

## Not measured

A real X-Touch, Windows, the hall PC, and a sync beside a GO. `AP-EDIT-HOLDS-WRITER` had not been re-measured, as UI
latency session 4 had not run.
