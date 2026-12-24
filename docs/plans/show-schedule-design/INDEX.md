# Show schedule: design record

Source: session 4 of [`../after-panto-plan.md`](../after-panto-plan.md), a design session on 2026-12-24. It
took `AP-SHOW-SCHEDULE` and `AP-RUN-SLOT`: tests recorded as performances, and evenings listed as matinees.

The page is [`show-schedule.html`](show-schedule.html), checked in as agreed, with the rule on
continuing a run changed since, in review (the last two questions below). The live copy is
[on claude.ai](https://claude.ai/artifact/3QZTxMjcp8XxU35au1sJbK). The engineering half is
[`../show-schedule-plan.md`](../show-schedule-plan.md). Where the plan and the page disagree, the plan
wins.

## Asked and answered

| Question | Answer |
| --- | --- |
| How does a Start know which show it is, or that it is a test? | **Start asks**, with the show due already picked and *Test* below. A surface's GO never asks. A standing *Next Start is for* choice, and asking only when unclear, were declined. |
| How does a run get *Matinee* or *Evening*? | **From its show, and editable on the run.** A run with neither goes by when Act 1 began, before or from 17:00. From the show only, and by hand only, were declined. |
| What is a Start on a day with no show? | **A test, once the project has a schedule.** A project that never had one works as today. Always a test, and recorded as today, were declined. |
| Does the schedule sync? | **Yes**, as runs do. Keeping it on one desk was declined. |
| Where does *Reset show* leave the desk, and what does it undo? | **There is no Reset.** Chris: "I am finding the separation between stop and reset confusing. I think the only thing that we want to control is whether we discard the [show] run?" and "I think it should act the same way a normal stop would". One Stop asks *Keep this run* or *Discard this run*. Putting back the standbys, tempos and levels of the Start was declined. |
| When does a Start carry on a stopped run? | **When the operator says so.** Chris, of the Start, Stop, Start on two evenings: "I think I did this when trying to make sure we were actually starting a new run. I think we should offer a “continue previous run recording” option in the start popup". The desk deciding by itself was declined. |
| Should Claude work with the schedule? | **Read and change it.** Read only, and neither, were declined. |
| Should Stop clear more than it does? | **Every standby, on every stack.** Leaving it as now, and also stopping busk stacks and putting FX amounts back, were declined. |
| What is picked first when there is a stopped run? | **Continue, if an act had begun** and no other show is due since; otherwise the show due, as a new run. A surface's GO does the same. Always a new run, and always continue, were declined. Replaced in review: see the 30-minute question below. |
| Is the design agreed? | **Yes**, with three details the page added: *New run* leaves the show time panel, any operator may discard a run at Stop, and a run that came down is always kept. |
| Asked during the review of the plan: should how long ago the Stop was decide whether Continue is picked first? | **Yes, within 30 minutes.** Once an act had begun, Continue is picked first for 30 minutes after the Stop, even if another show's curtain is now nearer. After that, or if no act had begun, the show due is picked, as a new run, even if it is the stopped run's own show. Continue stays on offer either way, and a surface's GO does what would be picked first. A 10-minute limit, and keeping the rule as first agreed, were declined. |
| Raised by Chris during the review: is a Stop at the end of the matinee, in a post-show cue, followed quickly by a Start for the evening, in a pre-show cue, handled? | **Yes, once the matinee's last cue has fired.** The run came down at that cue, so there is nothing to continue and the evening is a new run, however soon. A Stop on an earlier cue reads as a stop in the act: Continue is picked first for 30 minutes, and the operator picks the evening in the dialog. A surface's GO would carry on the matinee's run. |

The 30-minute question arose because the first rule went wrong twice. After an accidental Stop late in a matinee the
evening's curtain is nearer, so a GO recorded the rest of the matinee as the evening show. And an afternoon test of the
evening's show from the X-Touch was carried on by the real one, because the same show was still due.

The answer on the matinee's end rests on where a run comes down: the GO on the last cue of the last stack that holds an
act (`ShowTiming.compute`, `ShowRunRecorder.apply`). In Sleeping Beauty that is cue 45, "End of Act 2", the last in its
Act 2 stack, and all 13 runs ended there.

The plan's P1 to P9 were settled in writing it, not asked.

## Found in the pantomime's runs

From Sleeping Beauty's synced copy of 19 December 2026: 13 runs, ten of them performances.

| Performance | Started | Curtain booked | Act 1 | Down | Listed as |
| --- | --- | --- | --- | --- | --- |
| Fri 11 | 17:51 | 19:00 | 19:04 | 21:19 | Evening |
| Sat 12 | 11:27 | 12:30 | 12:34 | 14:44 | Matinee |
| Sat 12 | 16:09 | 17:30 | 17:31 | 19:44 | Matinee, wrong |
| Sun 13 | 11:46 | 17:30, wrong | 12:32 | 14:43 | Matinee |
| Sun 13 | 16:18 | 17:30 | 17:31 | 19:39 | Matinee, wrong |
| Wed 16 | 17:06 | 19:00 | 19:04 | 21:16 | Evening |
| Thu 17 | 16:29 | 19:00 | 19:01 | 21:23 | Matinee, wrong |
| Fri 18 | 16:32 | 19:00 | 19:04 | 21:18 | Matinee, wrong |
| Sat 19 | 10:44 | 17:30, wrong | 12:35 | 14:51 | Matinee |
| Sat 19 | 16:28 | 17:30 | 17:31 | 19:50 | Matinee, wrong |

- When Act 1 began gives all ten slots right. The booked curtain would give the matinees of 13 and 19 December
  wrong.
- The evenings of 16 and 19 December open with stops of 3 and 12 seconds, each inside one resumed run.

## Found while reading the code

**Reproduced**, on a throwaway desk running the pantomime: start, change things, stop.

- A standby armed on Act 2 is still armed.
- Busk stacks still running, the XMAS chases, keep running.
- A stack's FX amount pulled down to 40% stays at 40%.
- A cue that sets a tempo overwrites the speed master's stored tempo: Master 1 went from 139 to 120.
- A Start with nothing scheduled was recorded as a performance, and the next Start resumed it.

**Read, not reproduced:**

- Playback levels, pad holds and cues held from pads stay as they are after a Stop.
- A Start after *Not recorded* the same day resumes the run that was not recorded, not the day's recorded one.
- Going to a cue or stack on a stopped show starts it and opens a run, through the same recorder as Start.
- The slot is worked out only in the browser. No stored run holds it, and Claude's `get_show_runs` does not say it.
