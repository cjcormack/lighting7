# The Running bank: design record

Source: a design session on 2026-12-05, from a screenshot of the busk view with one stack running.
Chris's two notes: the pads move when a stack starts, stops or changes what it shows, because the
Running strip above them changes height; and the strip shouldn't be on every busk page.

The page is [`running-bank.html`](running-bank.html). The engineering half is
[`../running-bank-plan.md`](../running-bank-plan.md). Where the plan and the page disagree, the
plan wins on behaviour and the page on layout and copy.

## Asked and answered

| Question | Answer |
| --- | --- |
| Should existing pages get a Running bank when the strip goes? | **No.** Layouts stay as they are and the Running overview panel covers them. A one-time step adding a full-width bank to every page, which would write to and sync every show, was declined. |
| Does a new Running bank leave out stacks with a pad on its page? | **Yes.** The pad already shows the run and has Back and Release. Showing every stack by default was declined. |

## What it proposes

- **Fixed heights (frontend).** The Running card keeps one height: the fade or countdown time goes
  into a fixed slot on the bar's row, the settings glyphs stop wrapping, and the playhead's
  *Show view* sits in the transport row. The stack pad reserves its countdown line in every state.
- **A bank's kind (backend, sync, frontend).** `busk_banks.kind`, `PADS` or `RUNNING`, and
  `off_page_only`, carried by the layout routes, the AI's busk tools and the archive.
- **The Running bank on the page (frontend).** The strip leaves `BuskingView` and becomes a bank the
  operator places from the Library tab's *Layout* section, dragged as a bank is. It is one line of
  fixed-size cards that scrolls sideways, with a placeholder of the same height when nothing runs,
  leaving out stacks with a pad on its page. A page without one keeps the Running overview panel,
  and a cue pad's *in Chase A* line goes to the card, else the stack's pad, else the panel.

## Found while reading the code

- `RunningStripView` returns `whenEmpty` (null on the busk view) with nothing live, and
  `BuskingView` mounts it in the pad column's flow, so the first GO and the last Release move every
  pad.
- The card's glyph row is `flex-wrap`, and the time glyph (*fading 2.1 s*, *next in 1.2 s*) comes
  and goes per cue; beside *release at end · adds* it wraps at 230 px. The strip's flex row then
  stretches every card to the tallest.
- `StackFace`'s countdown is a fourth line drawn only while `auto` counts, past `STACK_SHELL`'s
  `min-h-[84px]`. The fade bar is absolute and was never the cause. The cue pad already keeps its
  *in Chase A* line's room.
- `Layout` shuts the *Running* overview panel on every `/busk` path, only so the strip isn't drawn
  twice.
- A record dragged from the palette lands only on a pad target (`dropPad`); new banks come from a
  bank's own drag (`dropBank`). So the *Running* row drags as a bank, which corrected the page's
  first draft.
