# Sync beside a show: design record

Source: session 10 of [`../../after-panto-plan.md`](../../after-panto-plan.md), a design session on 2026-12-25. It took
`AP-SYNC-SHOW-SAFE`: making a sync run safe beside a show, and letting auto-sync run during one.

The page is [`sync-beside-show.html`](sync-beside-show.html), checked in as agreed. The live copy is
[on claude.ai](https://claude.ai/artifact/MuLKiNTiiGvciTScooMRXK). The engineering half is
[`../sync-beside-show-plan.md`](../sync-beside-show-plan.md). Where the plan and the page disagree, the plan wins.

## Asked and answered

| Question | Answer |
| --- | --- |
| While a show runs, what should auto-sync do with another desk's changes? | **They wait for the end**, with a count on screen. This desk's own still go out. Taking them in as they arrive, and no auto-sync in a show, were declined. |
| Should *Sync now* ask first during a show? | **Only if changes are waiting.** It sends at once, then names what is waiting and what would move on stage, with *Take them now* or *After the show*. Always warning, and never asking, were declined. |
| What happens to an edit saved while a pull runs? | **It is kept.** The sync works the merge out again, and the same record on both desks is the usual conflict. Locking editing was declined. |
| How long may a sync hold the write connection during a show? | **50 ms, or 100 for changes taken by hand.** 20 ms, and no figure, were declined. |
| What does *Take them now* do with changes that reload the fixtures? | **Allows them, and names the fixtures.** They never come in by themselves during a show. Making them always wait was declined. |
| What proves it safe enough to lift the hold on auto-sync? | **The harness, in the last session**: GOs beside a sync as quick as GOs without one. A setting, and a hall check first, were declined. |
| Is the order right? | **Yes, six sessions**: a reload finds what was running, an edit is kept, reading off the write connection, pull only what changed, changes that wait, auto-sync during a show. Shorter waits first, and fixing only the faults, were declined. |
| Is the design agreed? | **Yes**, as the page stands. |
| What counts as the end of the show? Asked once the plan was drafted. | **Someone presses Stop on it, or 30 minutes pass with no stack running.** A restart or a gap between acts does not count, and a long interval with nothing running could. Only when Stop is pressed, and a minute with nothing running, were declined. |

The plan's P1 to P12 were settled in writing it, not asked. They refine the page in these places:

- A show is on from its first stack until it ends, restarts included, and changes wait on every project (P1, P2).
- A conflict stops this desk's changes going out until it is resolved (P3), and so does a merge that would not import (P4).
- A pull that needs the whole import can pass 100 ms when taken by hand, as can a large one. The dialog says so (P5, P6).
- A run that keeps meeting new edits gives up after three tries (P7).
- A venue's new versions wait too (P12).
- The page's fifth session is two in the plan, 5 and 6, so there are seven. The order is the one agreed.

The page says cues and stacks are found by their permanent ids after a reload. The plan does that in the import: a
record found by its uuid keeps its row id, so everything else that holds a row id is right too.

## How it was measured

*Sleeping Beauty* (139 cues, 4,882 cue rows, 3,597 tombstones) and its venue, imported from local copies of their repos into
a desk with mock output, on a 4-core cloud container. A throwaway build at `9fb889f3` recorded every hold of the write
connection over 3 ms and what took it. Act 1 was started and taken to its lit cues. A second working copy pushed
commits to the local repo. One writer saved every 5 ms and a surface GO was pressed every 300 ms through each run. Nothing went to the cloud.

The samples are small and from one machine, so the figures show causes and not a baseline.

## Found by measuring

- **Runs:** about 1 s with nothing new, 1.2 to 1.4 s for a push, 2.2 to 3.0 s for a pull, 2.3 to 2.6 s for a merge.
- **The worst wait for an edit** was 207 to 313 ms in a run with nothing new, 200 to 242 in a push, 477 to 663 in a pull and 495 to
  530 in a merge. GOs mostly took 4 to 60 ms, up to 356 behind an export and 662 behind an import.
- **Edits lost during a pull:** 18 of 33, 19 of 35 and 19 of 34 new stacks.
- **A pull stops the show:** three of three. The active stack and the playhead were gone, and channels at a level fell from
  about 80 to 7 within 4 s. The next GO started Act 1 from the top.
- **The export on a read-only connection:** 201 to 347 ms in eight tries, with no hold of the writer.
- **Undo's upsert** (`RecordRestorer.bringBack`) renaming cues in the running show: 24, 27 and 42 ms for one, 30 and 45 for ten, 81 for a
  hundred. The show was not rebuilt, and the playhead and levels did not move.
- **The installed desk**, from 30 days of sampled traces: 59 runs with nothing new, 3 that pushed and none that pulled. The snapshot step took 750 ms
  typically, 4.5 s at the 95th percentile and 13.8 s at worst, which includes git work that holds nothing.

## Read, not reproduced

- An applied conflict and a restored snapshot use the same import, so they should stop the show as a pull does. A restore already
  refuses when a write lands during it, so it loses no edit.
- A fast-forward's import commits before git's HEAD moves, so a desk that stops between them has the pulled show, and the next diff
  finds nothing to do. A merge moves HEAD first (`RemoteSyncEngine.autoMerge`), so a desk that stops there restarts with the old show on top of the
  other desk's commit, and its next sync sends that desk's changes back out undone. The plan's session 2 puts the import first.
- The tables' row ids are `AUTOINCREMENT`, so a deleted record's is never used again and every pull renumbers.
  `ProjectReloadCarryTest` reloads without importing, which is why it passes.
- The three-way diff compares both sides with `sync_state`, not with the merge base. That is why the plan's P4 moves it for what was sent.
- `RecordRestorer.bringBack` neither deletes records nor restores run records, and makes a step ⌘Z takes back. An untracked add or delete clears the
  undo history (`../../../undo-engineering.md` §"Untracked writes"). The plan's session 4 changes these for a pull.

## Not measured

The hall PC, Windows, a real cloud connection, a venue's sync, an applied conflict and a restored snapshot.
