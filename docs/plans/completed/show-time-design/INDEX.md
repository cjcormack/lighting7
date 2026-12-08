# Show time: design record

Source: a design session on 2026-12-07, from a request for the current time and show time on the
show views. The page is the Design canvas *Show view clocks — current time and show time*
(<https://claude.ai/artifact/EDDYDFAGJv1jFCptiAqqrE>, private to Chris): a spec artboard, the Show
view at 1440, 1024, 768 and the 390 phone runner, and the run report at 1440 and on a phone. The
engineering half is [`../show-time-plan.md`](../show-time-plan.md). Where the plan and the page
disagree, the plan wins on behaviour and the page on layout and copy.

## Asked and answered

| Question | Answer |
| --- | --- |
| Where do the clocks go? | **One chip in `ShowHeader`**, so Show, Prompt Book, Busk and Programmer all carry it and it stays in immersive mode. After the view's own actions, before the immersive toggle. |
| What is show time? | **The phase of the evening, not one stopwatch.** Pre-show and interval count down; an act counts up from its first cue; Down holds the total. |
| Pause for the interval, or time per act? | **Per act, with pre-show and interval as phases of their own.** Both of Chris's act stacks open with house cues that cover the pre-show and the interval. |
| Countdown to a set time? | **Pre-show counts down to curtain up, the interval down its length**; an act counts up. Tied to the Prompt Book's contents: an `ACT` bookmark is an act. |
| 12-hour clock? | **No; 24-hour only** for now. |
| What ends the show? | **The last act's last cue**, usually house lights to full. A Stop before it ends the run as stopped. |
| Keep the times? | **Yes, every run, with a run report per run.** |
| Tag a run? | **Yes: Tech run, Dress rehearsal, Preview, Performance, Other**, defaulting to the last run's. Averages use performances and previews only. |
| Can a run go unrecorded? | **Yes: *Not recorded*, the last choice in the run type select**, for programming and testing. The clock still counts; nothing is kept. It lasts the show day, so the next day's first run is recorded. |
| Should run history sync? | **Yes**: it belongs to the show, so a backup desk and a restore keep it. |
| Time scenes too? | **Yes: `SCENE` bookmarks, by the same rule**, shown under their acts in the report. |

## Found while reading the code

- The show starts with `performShowActivate` (`routes/projectShow.kt`), which GOes the running
  order's first stack at its first cue; there is no separate "house open" event, so the first GO is
  the pre-show's start.
- `CueStackManager.activateEntry` is every GO, with `fireEvents = false` for GO BACK and a reload.
- "The cues inside" a bookmark is computed only inside `get_prompt_book` (`ai/SetupTools.kt`), from
  each entry's anchor's earliest rect, followers excluded.
- An **untracked add or delete of a record clears the project's history**
  (`docs/undo-engineering.md` §"Untracked writes"). A recorder writing rows on every GO would wipe
  the operator's undo, so the run tables stay out of the history.
- The glossary already uses *Hold* (a Pulse's) and *Note* (a fixture fault), so the page's "held" and
  "Show report notes" are renamed: a gap is a **stop**, the text is the **show report**.
