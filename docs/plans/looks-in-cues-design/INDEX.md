# Looks in cues: design record

Source: session 8 of [`../after-panto-plan.md`](../after-panto-plan.md), a design session on 2026-12-24. It
took `AP-LOOKS-IN-CUES`: getting a cue to look right was a walk between its Looks.

The page is [`looks-in-cues.html`](looks-in-cues.html), checked in as agreed. The live copy is [on
claude.ai](https://claude.ai/artifact/71MpRThvMq9tRdZa3z8SVM). The engineering half is
[`../looks-in-cues-plan.md`](../looks-in-cues-plan.md). Where the plan and the page disagree, the plan wins.

## Asked and answered

| Question | Answer |
| --- | --- |
| What made the Looks not worth keeping on 8 December, when every Look in Acts 1 and 2 was flattened into its cues? | **The cue could not be seen whole; edits reached other cues, or might have; and it was work to find the right Look.** That the levels differed anyway was offered and not picked. |
| How should the programmer show a cue that has Looks? | **One editable grid.** *All* replaces *Local* as the opening view, *Yours* narrows it, *Output* stays read-only. Making Output editable, and keeping the views with hints, were declined. |
| When you change a value that comes from a shared Look, where does the edit go? | **This cue, then share.** *Put into the Look…* is a separate step that names the cues that will change. A switch above the grid, and asking at Update, were declined. |
| Should each Look in a cue have a level of its own there? | **Yes, intensity only.** Own values only was declined. |
| Should one cue be able to change or leave out an FX that comes from a shared Look? | **Yes, per cue.** Detaching the whole Look, as now, was declined. |
| When a shared Look is edited later, what happens in a cue that changed some of its values? | **Its own values stay**, and the rest follows. The edit says how many cues change and which keep their own. Asking cue by cue was declined. |
| Should the desk help make one change across cues that have no Look? | **Offer it at Update**, with no cue ticked. Making a Look from several cues, both, and neither were declined. |
| Is the design agreed? | **Yes**, with the page's *Details agreed with it* and its five sessions in that order. |

The plan's P1 to P16 were settled in writing it, not asked. P13 adds a third stored field to the page's two: the
level an FX keeps when it leaves its Look.

## Found in the pantomime's cues

From Sleeping Beauty's synced history, which has a snapshot about every 15 minutes.

| When | Look layers in all cues |
| --- | --- |
| 5 November | 62 |
| 6 December | 99 |
| 8 December, 11:45 | 98 |
| 8 December, 12:15 | 35 |
| 8 December, 12:30 | 1 |
| 19 December | 2 |

Claude did the flattening over MCP, at Chris's request.

- **Before it, 61 cues held 98 Look layers.** At least 27 of those cues had an own value over a Look's: 145
  values, 99 of them dimmers.
- **Whole Stage**, four dimmers at 191, was in 41 cues. 25 had their own values over it, and in 17 all four
  were at one new level. One level on the Look would have covered those 17.
- **None of the 98 layers had an *Amount*, blend, mask or stomp set.**
- **Sharing was used:** Whole Stage was edited once while in 20 layers, and Fairy Snooze once while in 8.
- **After it, changes were repeated.** One snapshot has the same change in 10 cues, another in 9. Of the 76
  cues in Acts 1 and 2 with 20 or more own values, 11 are exact copies of an earlier one.

## Found while reading the code

**Read, not reproduced**, at `917bb7bd2`:

- An own value already beats every layer (`fx/CueComposer.kt`), so today's layers carry a cue's exception to a
  Look. The cue model does not have to change.
- `ProgrammerStore` keeps the layers' slot beneath the operator's.
- The cooked cue names only the winner of each value (`routes/cueCooked.kt`). The cue editor's *overrides*
  lasts only while the editor is open, which was Chris's call at the time. The new design reverses it.
- A layer's *Amount* mixes colour as well as intensity, so a level has to be a field of its own.
- How many cues use a Look is already in the Look's answer (`usedByCueIds`). The warning on editing a shared
  Look was specified in August and never built (`FU-FE-SHARED-LOOK-EDIT-GUARD`).
- The desk already has a rule for what counts as intensity, the grand master's (`docs/dmx-engineering.md`,
  `midi/GlobalScalerState.kt`).

## Not measured

- How long any cue took to get right. An edit made and undone between two snapshots is not in the history.
- Own values on a group or on one cell of a head, over a Look's value for the head. Only matching targets were
  counted, so 27 cues and 145 values are the least they can be.
