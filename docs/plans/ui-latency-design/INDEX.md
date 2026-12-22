# UI latency: design record

Source: a design session on 2026-12-22. Chris reported that edits in the Timeline view take a
noticeable time to apply. The session measured a real desk running *Sleeping Beauty*, read a month of
Sentry figures, and found one cause shared by most of the editing views: nothing is drawn until the
desk has saved the change and the browser has read it back.

The page is [`ui-latency.html`](ui-latency.html) (also at
<https://claude.ai/artifact/4Gw7wggdpRGPMww4vr4EDu>). The engineering half is
[`../ui-latency-plan.md`](../ui-latency-plan.md). Where the plan and the page disagree, the plan wins
on behaviour and the page on layout and copy.

## Asked and answered

| Question | Answer |
| --- | --- |
| How far should this go? | **The Timeline, the cue table and stack edits, then the library and patch lists.** The Timeline alone, and show editing alone, were declined. |
| How does a change look before the desk confirms it? | **As final, at once; a refusal takes it back and a toast says why.** A faint *saving* mark on every change, and waiting for the save, were declined. |
| How do other windows learn what changed? | **From the undo history's list of touched records, sent as one message.** Naming records at each call site, and reloading less often, were declined. |
| How far is the commit's cost cut? | **To the records the save touched, falling back to the whole folder.** Fewer queries alone, and moving the history out of the commit, were declined. |
| What happens when saves stop? | **Editing pauses after 5 seconds; reading, GO and the other controls carry on.** Editing on with a warning, and taking the unsaved changes back at once, were declined. |
| What happens to unsaved changes when the desk returns? | **A gap under 10 seconds sends them; a longer one asks *Save now* or *Discard*.** Always asking, and always sending, were declined. |
| Which session order? | **Timeline first.** Doing the desk's work first was declined. |
| Which speed targets? | **50 ms, and 100 ms with the browser slowed four times.** Looser targets, and failing CI on timings, were declined. |

Chris raised the stalled-save question. The first draft of the page had no answer to it.

## Found while reading the code

- A timeline edit's answer carries what the cells held before, never what they hold now, so the
  browser has to read the stack again.
- `useTimelineEdits` returns a `busy` flag that `StackTimeline.tsx` ignores. A second click made before
  the first has landed builds its edit from the old grid.
- `ShowView.tsx` loads the full cue list, 1.7 MB here, to find an unused name for a new separator.
- The undo journal exports each touched folder whole, inside the commit. The same edit takes 37 ms as
  a dry run and 121 ms for real.
- `SheetTable` memoises its rows, but hands every row the whole selection object, so every selection
  redraws every row.
- REST calls from the browser have no time limit. A dropped connection shows in the header, and the
  Timeline itself says nothing.
- The cue editor already draws from a local draft and reports its save state. Docked under the Timeline
  it writes the same cues through its own queue, so its saves must join the Timeline's order and pause.
