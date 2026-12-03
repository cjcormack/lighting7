# Show run fixes: design record

Source: a design session on 2026-12-02, from four notes made running a show: the first cue snaps
on, the house lights flicker between Act 1 and Act 2, the Prompt Book's cue rail doesn't follow the
show, and a busk stack can't be watched.

The page is [`show-run-fixes.html`](show-run-fixes.html). The engineering half is
[`../show-run-fixes-plan.md`](../show-run-fixes-plan.md). Where the plan and the page disagree, the
plan wins on behaviour and the page on layout and copy.

## Asked and answered

| Question | Answer |
| --- | --- |
| Should every first GO fade, busk pads included? | **Yes, everywhere.** Fading show stacks only, busk pads still snapping, was declined. |
| What does Act 1 go out over at the act break? | **Act 2 Q1's fade time**, as a GO within a stack. Act 1's release time was declined. |
| How does the Prompt Book rail follow? | **As the Table does:** centre when out of view, a 10 s pause after a hand scroll. Always centring was declined. |
| Where does a busk stack's run show? | **All three:** the Show view's drill and overview, a Running strip in the busk view, and the strip as an overview panel. |

## Found while reading the code

- The first-GO snap and the act-break flicker share a line: `useCrossfade` in
  `CueStackManager.activatePlaced` requires a live stack. The act break adds a second cause:
  `/show/advance` releases the old stack in one DMX commit and starts the new one in another, with
  database work between.
- Go-to already orders the act break correctly (`holdUntilPlayheadGo`); advance never used it.
- The resolver's HTP compose is a weighted sum while the weights sum to at most 1, so a crossfade
  between two cues at one level holds that level.
- The frontend already animates a fade on a first GO the backend snaps.
- Every stack's run state is already broadcast; only the views and the fade hooks are
  playhead-only. The stack pad's fade bar ignores `fadeElapsedMs` and draws only a GO heard since it
  mounted.
- `CueStackManager`'s class KDoc says a stack stop snaps; stops fade over the release time.
