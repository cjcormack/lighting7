# GO latency: a press never waits for work that is not its own

> **Document status: DONE, 2026-12-30 — sessions 1–5 merged.** Planned 2026-12-24. Written from the design page Chris and Claude went through
> that day, agreed at its last question. Five sessions, each one PR, each stacked on the one before while
> that one is unmerged, each run by `/next-session` (§5). The page and the record are in
> [`go-latency-design/INDEX.md`](go-latency-design/INDEX.md).
>
> This document is the engineering half. Where it and the page disagree, this plan wins.

## 1. Context

A warm GO from a surface reaches Art-Net in about 35 ms. Some take far longer, and a press or fader made
just after a GO waits for it to finish. The seven items on this are in
[`after-panto-plan.md`](../after-panto-plan.md) §6, whose session 6 designed this plan: `AP-SOAK-HARNESS`,
`AP-MIDI-TRACING`, `AP-GO-FROM-MEMORY`, `AP-COLD-START-GO`, `AP-GO-HOLDS-SURFACE` and
`AP-SURFACE-INPUT-THREAD` are taken here. `AP-SNAP-WRITE-DIRECT` was measured and rejected, and later reopened to investigate (D7).

What happens, measured at `9252f89` on *Sleeping Beauty* with its own X-Touch bindings, in a 4-core cloud
container with a pretend X-Touch. `K/` is `src/main/kotlin/uk/me/cormack/lighting7`.

- **The first press after a start loads the show's undo history on the input thread**
  (`HistoryService.ensure`, called by `SurfaceInputRouter`): 488 and 624 ms in two starts. The rest of a
  first GO, about 140 ms, is code and queries running for the first time.
- **A GO makes about ten trips to the writer**, the one connection that every write uses. Six come before
  the light, and none of the six writes.
- **After the light, the input thread redraws the surface.** For that it reads the playhead, and waits 12
  to 29 ms behind `planMoveInDark` (`K/fx/MoveInDarkPlans.kt`), which holds the writer to plan the next move.
- **After a cue edit, work that only reads queues on the writer in front of a GO**: move in dark, scenery,
  the run recorder, the bindings' health check, and the palette and Look snapshots.

A prototype moved those reads to reader connections, and loaded the history and every cue before the desk
said it was ready. It was throwaway code, and none of it is kept.

| Press to the first changed Art-Net frame, typical / worst | Now | Prototype |
|---|---|---|
| First GO after a start (one start each) | 654 ms | 96 ms |
| Warm GO | 37 / 56 ms | 32 / 52 ms |
| GO beside a cue edit | 52 / 142 ms | 24 / 50 ms |

| Behind a warm GO, typical / worst | Now | Prototype |
|---|---|---|
| Input thread held | 40 / 61 ms | 20 / 26 ms |
| A fader moved 4 ms after the press, until it is handled | 27 / 59 ms | 14 / 25 ms |

A frame leaves every 25 ms or so, so up to 25 ms of a light figure is the wait for the next one. The samples are
small: 12 GOs a scenario, 24 beside an edit. Session 1 replaces them with a baseline.

## 2. Decisions

Agreed with Chris, 2026-12-24.

| # | Decision |
|---|---|
| D1 | **Four targets**, read on the harness in the cloud container (§3). The hall PC is checked once, by hand. *Changed 2026-12-30: the fourth is judged on the desk's own clock (§3), and the hall PC settles it.* |
| D2 | **A GO reads on connections of its own**, which never wait for a write, and its reads before the light become one. Answering from memory was declined: a missed refresh would fire the wrong cue. |
| D3 | **Those connections are not the four the screens use**, so tablets reloading cannot stand in front of a GO. |
| D4 | **What reads and then writes on what it read stays on the writer.** Crossing stacks, starting or stopping the show, and the show's go-to (even to the stack the playhead is on) write the playhead, so they can still wait behind a long write, as an edit does. Shortening those is [sync beside a show](sync-beside-show-plan.md)'s. |
| D5 | **The harness is trimmed**: GOs over the web, OSC and a pretend X-Touch, with cue edits, screens and a sync beside them. JACK, Java Flight Recorder, the CPU sampler and Sentry captures are left out. |
| D6 | **The desk warms up before it says it is ready**, and may take 1 to 2 s longer to start. |
| D7 | **Snap writes stay as they are.** The longest wait in 6,451 writes was 9 ms. It reopens only if the harness shows one over 20 ms, a figure session 1 adds to its report. *Session 5's runs did, on both builds, so it was reopened on 2026-12-30 as an investigation only ([`AP-SNAP-WRITE-DIRECT`](../followups.md#ap-snap-write-direct)). Snap writes still stay as they are.* |
| D8 | **Presses and faders act strictly in the order made.** What follows a GO's light runs in one queue of its own, also in order. A fader never overtakes a GO. |
| D9 | **A press or release is never dropped.** When input backs up, waiting moves of one fader merge into the latest. A thread per device was declined. |

This plan's own, settled in writing it and not asked:

- **P1. Every door gains.** The reads and the queue belong to the GO, not to the surface, so a GO over REST, OSC,
  Claude or an automatic follow takes the same path.
- **P2. The light is never in the queue.** Everything that changes the stage stays on the GO: the cue's rows,
  the crossfade, the stacks a GO releases, move in dark's hold. The queue takes the announcements to screens, the
  surface's lights and scenery. The run record stays on the GO: the recorder stamps the time when it is told, and already
  hands the work to a loop of its own.
- **P3. One queue for every action.** Follow-on work of those kinds goes through the same queue whatever caused it: a GO,
  a Stop, a Start, a go-to, a change of standby, a loose hold taken or let go. Otherwise a Stop just behind a GO would clear
  the scenery first, and the GO's late piece would put it back.
- **P4. A read inside a transaction already open on the writer stays there**, so nothing misses its own
  uncommitted write.
- **P5. A merged fader never crosses a press.** Waiting moves of one fader merge into the latest, past other controls'
  moves. A press, release, touch or layer change on that device is a barrier, so a fader moved before a GO still lands
  before it. An encoder's moves are not merged, nor a driven fader's with no finger on it, because the jump rule would
  refuse the merged step as a jump.
- **P6. A full buffer grows.** Past today's 256 waiting inputs it drops nothing, and counts and logs the backlog.
- **P7. A failed warm-up never stops a start.** It is logged, and the desk goes on to ready.
- **P8. A switch or a reload warms afterwards.** The desk warms on a background thread once the show is running. A reload
  of the same project (a pull, a restore, a venue change) holds the rig frozen until the show has resumed, so nothing is
  warmed before then.
- **P9. No press or GO waits for the undo history to load.** After anything clears it, or a load fails, it is rebuilt in the
  background, once any reload is done. A press acts at once meanwhile. What it writes before the rebuild is not in the history, so ⌘Z cannot take
  it back. The rebuild holds the writer, half a second or so on *Sleeping Beauty*, so what D4 lists can wait that
  long. Record, Update and edits from a screen or Claude still wait for the history, so they can be undone.
- **P10. The harness never touches a real rig or repo.** It runs on copies of a data folder, with every universe
  on loopback, and syncs only with a repo it makes.
- **P11. A target missed is not worked round.** The session records the figure here, and asks Chris before
  going further than its scope.

## 3. The targets

| Figure | Now (container, §1) | Now (harness, Mac) | Target | Session |
|---|---|---|---|---|
| Warm GO, to changed Art-Net | worst of 12, 56 ms | 98% within 55 ms, p95 50, worst 58 ms (87 GOs) | 95% within 55 ms, none over 75 | held by all |
| First GO after a start, to changed Art-Net | 654 ms | p50 54, worst 68 ms (15 starts) | within 120 ms | 4 |
| GO beside a cue edit, to changed Art-Net | worst 142 ms | 98% within 55 ms, p95 46, worst 57 ms (87 GOs) | as a warm GO | 3 |
| The next press or fader behind a GO, from arriving to the desk having acted on it, on the desk's own clock (changed, below) | worst 59 ms | to changed Art-Net: fader p95 48, worst 48 ms (18); another stack's GO p95 75, worst 75 ms (18) | 95% within 20 ms, none over 40 | 5 |

The harness column is session 1's baseline, taken on the operator's Mac (Apple Silicon), not the cloud container D1
names: it compares only with other runs on that Mac, and the container figures stay as they were. See the Session 1
results below.

After session 5, on the same Mac, the first three rows are met.

**The fourth row's measure was changed on 2026-12-30, after session 5's results were seen.** It was first judged to changed
Art-Net, and **judged so it was missed**: a fader's p95 was 36 ms and its worst 37 (17 of 36 within 20 ms), and another stack's GO's
46 and 55 ms (none of 36 within 20 ms, 13 over 40). Chris changed it because that figure includes the wait for the next frame, up to 25 to
37 ms here, which nothing in this plan shortens. The limits are the same. On the new measure the six behind-a-GO
runs on the Mac are inside them for a press, and for a fader as far as it is timed. The hour's soak had one fader move over 40 ms, which
may or may not have been behind a GO, so the target is not yet shown met (Session 5 results). The hall PC with the real X-Touch settles it (§6).

Each is judged on the GOs of three runs together, and the first on five starts, each within the target. *Beside an
edit* is a GO 10 to 120 ms after a cue is saved. A GO that writes the playhead (D4) is reported apart, since it can still wait
on another write.

## 4. Meeting other plans

- **[Sync beside a show](sync-beside-show-plan.md)** lets auto-sync run during one. Its session 7 needs sessions 1 and 3 here, and
  adds to the harness's sync scenario to measure with it. D4 is its problem to finish: once a GO reads apart from the writer, a sync can still hold up
  every action D4 lists, and every edit. It limits that to 50 ms.
- **[UI latency](ui-latency-plan.md) session 4** makes a cue edit's commit shorter and re-measures
  `AP-EDIT-HOLDS-WRITER`. Session 3 here stops a GO waiting for that commit. Whichever lands second measures with
  both in.
- **[Show schedule](../show-schedule-plan.md) session 3** changes what a surface's GO does on a stopped show. That GO
  writes, so it stays on the writer.
- **[Cue transitions](../cue-transitions-plan.md)** and [stepped channels](stepped-channels-plan.md) change what a GO
  reads and applies. Whatever they add to a GO reads as D2 says.

## 5. Implementation: five sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the previous
session's branch while that PR is open (on `main` once merged), records the previous session's PR and head
SHA in the table below, and hands the session to `/verified-ship`. A session ends with its checks green
(§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written, and its row marked *in review* with
its branch. A session's PR is titled *GO latency: session N — title*. Never merge a later session's PR
before an earlier one.

Measuring comes first. From session 2 each one runs the harness on its base and on its branch, and records both
under its section here. The base is the previous session's branch while stacked on it, and `main` once that is merged. Session 1
compares nothing, since a build without it has no pretend X-Touch.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | The harness | merged | `t3/go-latency-session-1-the-harness-stacked` | [#644](https://github.com/cjcormack/lighting7/pull/644) | `1bb5c348` |
| 2 | Tracing a surface press | merged | `t3/go-latency-session-2-tracing-a-surface` | [#645](https://github.com/cjcormack/lighting7/pull/645) | `6b63ee32` |
| 3 | A GO's reads off the writer | merged | `t3/go-latency-session-3-a-gos-reads-off-the` | [#646](https://github.com/cjcormack/lighting7/pull/646) | `4c08d83f` |
| 4 | A warm start | merged | `claude/go-latency-s4` | [#651](https://github.com/cjcormack/lighting7/pull/651) | `26093d72` |
| 5 | Listening sooner | merged | `t3/go-latency-session-5-listening-sooner` | [#652](https://github.com/cjcormack/lighting7/pull/652) | `a148687a` |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — The harness

**Moves:** no figure. It sets the baseline for all four.

- **`scripts/soak/`** starts the desk on a copy of a data folder, drives a show and reports. The project, stacks, doors
  and length are arguments. Given two builds, it runs both on copies of one folder and sets the results side by side.
- **Probe channels:** it patches one spare dimmer per stack into the copy and makes every cue set it, alternating full
  and zero, so a GO is timed to a move that no fade or running effect can hide.
- **Capture:** a receiver on loopback times each Art-Net frame, as `ArtNetStressHarness` does. It needs no root.
- **The doors (D5):** REST, OSC with replies on, and a pretend X-Touch Compact. That one is a second
  `MidiAccessSource` in the desk, fed over loopback and there only when a start-up switch is set. Its presses and faders go
  through the show's own bindings, and it hears what the desk sends back. A normal start never opens it.
- **The scenarios**, about a minute each: the first GO after a start; warm GOs; a GO beside a cue edit; a fader, a
  flash and another stack's GO right behind a GO; a fader sweep through a crossfade; screens re-reading beside GOs; a
  sync beside GOs. Any mix can run for hours as a soak.
- **The sync scenario, for [sync beside a show](sync-beside-show-plan.md) session 7:** a manual sync, since auto-sync holds off while a show runs, against a
  repo the harness makes (P10), once with nothing new and once with a change to import. That session adds the rest:
  a push, changes waiting or taken by hand, and auto-sync. It records each
  run's length by phase, how long the writer was held or waited for, and the GOs, edits and stack crossings made
  during it against those made outside it. The desk's sync tests already use a `file://` remote. If a running desk
  refuses one, the session brings in a stand-in for the cloud.
- **The snap-write wait (D7):** the desk times the wait inside `ControllerTransaction.apply()` as a metric of its own.
- **The report:** p50, p95 and worst per scenario and per ten minutes of a soak; the desk's own metrics, with the p99 and
  worst snap-write wait; errors and
  `SQLITE_BUSY` in its log; heap, threads and WAL size over a soak.
- **Warm-up is excluded** from every scenario but the first, and no GO is pressed during an automatic follow or inside
  the 400 ms in which a second GO is refused.
- **Baseline:** three runs of each scenario on *Sleeping Beauty*, written into §3's *Now* column. If a target
  is already met or looks out of reach on the fuller figures, say so to Chris.
- **Tests:** the pretend X-Touch is absent without its switch, and with it a press and a fader reach a binding; the
  probe patch on a small show; the analysis on a recorded capture.
- **Docs:** `docs/testing-engineering.md`, a section on the harness, its limits and how to add a scenario; `docs/observability-engineering.md` for the new metric. The limits: no real
  USB MIDI, no Windows MIDI layer, and a container's times compare only with each other. The Completed row for
  `AP-SOAK-HARNESS` in [`followups.md`](../followups.md).
- **Checks:** `midi.*`, `dmx.*`, `telemetry.*` and `state.*`; the script's own tests; one full run of the harness.

**Session 1 results.** Taken with `scripts/soak/` on a copy of *Sleeping Beauty*, three runs of a minute per scenario
and five starts per first-GO run, on the operator's Mac (Apple Silicon, on AC, kept awake). These compare only with
other runs on the same Mac; the container figures in §1 stay as they are. GOs went through REST, OSC and the pretend
X-Touch in turn: Act 1 by the show's GO, its second stack (*Carabossy Trigger*) by its own GO on layer A. A frame
left every 25 to 35 ms in every run, so up to that much of each light figure is the wait for the next frame.

| Scenario | GOs | p50 | p95 | worst | within 55 ms | p95 by run (ms) |
|---|---|---|---|---|---|---|
| First GO after a start | 15 | 54 | 68 | 68 | 53% | 63 / 65 / 68 |
| Warm | 87 | 32 | 50 | 58 | 98% | 50 / 50 / 54 |
| Beside a cue edit | 87 | 30 | 46 | 57 | 98% | 55 / 41 / 46 |
| Behind (a fader, a flash or another stack's GO 4 ms after) | 54 | 36 | 51 | 59 | 98% | 52 / 59 / 51 |
| Fader sweep through a crossfade | 87 | 32 | 50 | 60 | 99% | 49 / 50 / 50 |
| Four screens re-reading | 87 | 34 | 49 | 60 | 99% | 51 / 46 / 54 |
| Manual syncs beside GOs | 87 | 27 | 51 | 58 | 99% | 51 / 49 / 52 |

- **Behind a GO, until it acts:** a fader 28 / 48 / 48 ms (p50 / p95 / worst, 18), the other stack's GO to its
  probe 48 / 75 / 75 ms (18). The flash is a pad on this show, whose LED answers a press only when it changes what
  it shows: 12 answered (p50 53 ms, one at 2.2 s), 6 did not within 3 s, so it is not a figure to judge by. The
  desk's own figures behind a GO: input queue wait p95 17, worst 21 ms; a press handled p99 29 ms.
- **Snap-write wait (D7):** p99 0.5 ms and worst 4.8 ms in the last run of each scenario (the report gives the
  desk's figures for that run), so D7 stands.
- **The writer:** waits for it reach the 16.8 or 33.6 ms bucket in every scenario's last run (p99 16.8 ms).
- **Screens:** 5,184 reads, p50 6, p95 14, worst 51 ms.
- **Sync beside GOs** (from a later run of the sync scenario alone, once it took its change; the first only fetched
  it): the warm-up's GOs turn the show on, so a sync without `take` sends and leaves other desks' changes waiting.
  With nothing new it answers `PUSHED` in 2.4 to 2.6 s; after a change is pushed to the repo it fetches it, leaves it
  waiting and answers `PUSHED` in 6.6 to 6.7 s. Taking it with its review's token answers `MERGED` in 6.3 s and holds
  the writer 548 to 555 ms at a time in `import`. No other run held it more than 2.7 ms at a time, apart from the
  first, which sets the repo up and holds it 103 to 143 ms in `sync_state`. GOs during a sync: p95 51 ms (17), outside
  51 ms (70); edits during 9 ms, outside 24 ms; playhead go-tos during 7 ms, outside 17 ms. Only one GO (32 ms) landed
  inside a take in the three runs, so what the take's import does to a GO is not measured yet.
- **A take reloads the show:** the change was a field on one busk page, and the take reloaded the whole show; while
  it did, the copy logged its venue fixtures and a probe as missing, and FX then failed to find venue fixtures.
  Whether a desk with its cloud does the same, or only a copy with no cloud to fetch its venue from, is not known.
- **The log:** no ERROR and no `SQLITE_BUSY` line in any run.
- **§6 for this session:** each scenario's three runs agree on the GO p95 within 10 ms except *beside a cue edit*,
  whose runs spread 14 ms (55, 41 and 46 ms): with 29 GOs a run, a p95 is the second-worst GO. Recorded as missed
  (P11).
- **For Chris:** on this Mac the warm, first and beside-an-edit targets are already met by the baseline, so sessions 3
  and 4 can show no gain here; the container figures in §1 are where they move. The behind-a-GO target (95% within
  20 ms) is missed by every follower, with the fader at p95 48 ms and the other stack's GO at 75 ms.

Corrections to this section, from the code:

- **A stand-in cloud was not needed, but a switch was.** A running desk refuses a `file:` remote (`NOT_A_CLOUD_REPO`),
  so `soak.localSyncRepos` lets the harness's desk take one, as the tests' `State(localSyncRepos = true)` does.
- **The pretend X-Touch replaces platform MIDI rather than sitting beside it**, so a harness desk on the operator's
  machine never opens a real surface; `MidiDeviceRegistry` skips its CoreMIDI debug listing for it too.
- **The probes are on the stacks the surface drives**, Act 1 through the show's GO (the only way this show binds it),
  so the harness keeps the playhead on Act 1 and starts the second stack by its own GO.
- **A change to import needs a take.** With the show on (`ShowOn`, which the warm-up's GOs turn on), `POST …/sync/run`
  without `take` leaves other desks' changes waiting, so the scenario times that fetch and then the take
  (`take=true&expect=` the token from `GET …/sync/waiting/review`) apart.
- **The probes faded**, found later (sync-beside-show session 7): a row's own fade of 0 means none is set, so a GO pressed during
  the fade before it was timed to that fade's next frame, about 6% of them under 1 ms. The tables in this plan up to
  session 3 were taken so. The harness now times a GO to the probe's move towards its own cue's value.
- **The Completed row for `AP-SOAK-HARNESS`** is in `followups.md` as planned; its note stays in
  `after-panto-plan.md` §6 (that plan's P1).

### Session 2 — Tracing a surface press

**Moves:** no figure. It lets the hall's desk show the same ones.

- **A trace per surface press:** a sampled `surface.input` transaction with child spans, under a budget, as
  `osc.message` has. A `cue.go` inside it then says which door it came through.
- **The light and the rest apart:** `midi.latency`'s button stage times presses only, split into the time until the
  cue is applied and the time after it.
- **Connections per press:** how many times an input took the writer, so session 3 has a count to bring down.
- **The way out:** the lights and motors are timed from queued to sent, where today only the queueing is.
- **Nothing new on the GO path but the timers**: the harness's warm GO is unchanged.
- **Tests:** a press, a release and a fader each traced or counted as they should be; the budget holding under a fader
  sweep; no show content in a trace.
- **Docs:** `docs/observability-engineering.md`; the Completed row for `AP-MIDI-TRACING` in
  [`followups.md`](../followups.md).
- **Checks:** `midi.*`, `telemetry.*`, `osc.*` and `fx.*`; the harness's warm scenario on both builds.

**Session 2 results.** The harness's warm scenario on a copy of *Sleeping Beauty*, base (session 1's head, `1bb5c348`)
and branch side by side, three runs of a minute each, three times over, on the operator's Mac (Apple Silicon) in an
agent session. GOs through REST, OSC and the pretend X-Touch in turn; up to a frame (25 to 37 ms here) of each figure is
the wait for the next one.

| Warm GO, to changed Art-Net | GOs | p50 | p95 | worst | within 55 ms | p95 by pair of runs (ms) |
|---|---|---|---|---|---|---|
| Base | 261 | 33 | 50 | 54 | 100% | 49 / 51 / 48 |
| Branch | 261 | 31 | 51 | 66 | 98.5% | 51 / 48 / 52 |

- **The GO is unchanged within the noise:** the p95s agree within 1 ms pooled, and the branch was the faster in one
  pair of the three. Two branch GOs went over 60 ms (64 and 66, both by the X-Touch, in different pairs); none on base.
  The press's added work is a few timers and counters, and both stay inside the warm target (none over 75).
- **What the desk now says of a warm press** (branch, last run of the final pair, 12 presses, log2 buckets): handled
  p50 16.8, p99 24 ms; until its cue was on stage p50 8.4, p99 9.2 ms; after it p50 8.4, p99 15.3 ms. Each press took
  the writer **8 times**, the count session 3 brings down. A light's change took p99 25.5 ms from queued to sent, a
  motor's p99 25.7 ms (241), most of it the 17 ms transmit tick.

Corrections to this section, from the code:

- **A `cue.go` carries `cue.door`** (`surface`, `osc`, `mcp`, `web`, `desk`), from the write origin. Nested in a sampled
  press it is a child span, but a press sampled out or over the budget leaves its `cue.go` standing alone, where only a
  tag can say the door.
- **"Applied" is the cue on stage:** its rows and crossfade in place, inside the GO, before it publishes its run state
  and resolves scenery. Stamped where the GO returns, the split put that announcing work before the light and read
  0.3 ms after it.
- **`ingressButton` starts where the collector takes the press**, not at its dispatch, so the undo history's lazy load
  and the binding's lookup are in it; the session 1 baseline's *Surface press handled* also counted releases.
- **Faders, encoders, layer buttons and touches are never traced**, so a sweep spends none of the budget, which is
  OSC's, now shared (`TraceBudget`).
- **Writer connections are counted on the press's own thread**, where Hikari hands the writer over: what a press hands
  to another thread is not in the count. `GET /perf/desk` gives running totals, which the harness reports per press.

### Session 3 — A GO's reads off the writer

**Moves:** the GO beside a cue edit, to a warm GO's figures. It also brings down the wait behind a GO.

- **Reproduce first:** hold the writer in a test and GO within a stack. Today the GO waits for it.
- **Show reads (D2, D3):** a small pool of read-only connections beside the screens' one, for a GO and what follows
  it. As on the screens' lane, a write there fails.
- **The GO:** the playhead, the stack, what is next and the cue are read in one transaction there, so they
  agree with each other. A GO within a stack takes the writer not at all before its light.
- **What follows a GO or an edit** and only reads moves too: the run state, the surface's playhead,
  move in dark's plan, scenery, the run recorder's checks, the bindings' health, and the palette and Look snapshots. Each is checked for a hidden
  write first (D4).
- **Unchanged:** which cue a GO fires, on every kind of stack and at every end; and what D4 lists, which stays on the writer.
- **Tests:** a GO, GO BACK and the stack's own go-to while the writer is held (the show's go-to writes, D4); a GO straight after an edit
  commits firing the edited cue; an edit still uncommitted leaving the GO on the old one; the count of writer trips per GO;
  every screen connection busy and the GO still landing; a write on the new lane refused; the pool closed on quit, with no
  `-wal` left.
- **Docs:** `docs/database-engineering.md` (three pools), `docs/cue-stacks-engineering.md`; the Completed row for
  `AP-GO-FROM-MEMORY`; what was measured added to
  [`AP-EDIT-HOLDS-WRITER`](../followups.md#ap-edit-holds-writer).
- **Checks:** the full `./gradlew test` locally, since the lane reaches across packages; the harness's warm,
  edit and behind-a-GO scenarios on both builds.

**Session 3 results.** The harness's warm, edit and behind scenarios on a copy of *Sleeping Beauty*, base (session 2's
head, `6b63ee32`) and branch side by side, three runs of each, on the operator's Mac (Apple Silicon) in an agent session.
Up to a frame (25 to 37 ms here) of each figure is the wait for the next one.

| Scenario · figure (ms) | Base p50 / p95 / worst | Branch p50 / p95 / worst | p95 by run, base · branch |
|---|---|---|---|
| warm · GO (87) | 33.3 / 47.7 / 54.9 | 34.1 / 48.5 / 54.4 | 49.7 / 46.1 / 49.3 · 53.3 / 47.0 / 44.0 |
| edit · GO (87) | 31.6 / 45.6 / 51.3 | 29.3 / 44.2 / 49.2 | 45.2 / 44.4 / 47.6 · 41.2 / 47.2 / 44.2 |
| edit · edit saved (87) | 16.4 / 24.5 / 31.9 | 16.1 / 22.9 / 30.0 | |
| behind · GO (54) | 35.0 / 50.1 / 51.0 | 34.8 / 55.5 / 60.1 | 50.1 / 51.0 / 43.9 · 50.7 / 60.1 / 55.5 |
| behind · fader (18) | 25.7 / 45.2 / 45.2 | 21.1 / 35.8 / 35.8 | |
| behind · another stack's GO (18) | 42.2 / 75.6 / 75.6 | 37.3 / 55.5 / 55.5 | |

What the desk says of the last run of each, base → branch:

| Desk figure | warm | edit | behind |
|---|---|---|---|
| Writer taken per surface press | 8.0 → 0.0 | 8.0 → 0.0 | 7.0 → 0.2 |
| Wait for the writer, p99 | 33.6 → 1.0 | 16.8 → 1.0 | 33.6 → 1.0 |
| Press handled, p99 | 27.8 → 8.3 | 20.5 → 7.3 | 28.5 → 12.7 |
| After its cue was on stage, p50 | 16.8 → 1.0 | 8.4 → 0.5 | 16.8 → 1.0 |
| Surface input queue wait, p99 | 0.1 → 0.1 | 0.1 → 0.1 | 21.9 → 3.2 |

- **A press no longer takes the writer**, and what followed its light, which queued there, now takes a millisecond.
  Behind a GO the next press waited p99 3.2 ms in the surface's queue, from 21.9.
- **The GO beside an edit is a warm GO's on this Mac in both builds**: base showed no stall like the container's 142 ms,
  so the edit target is held, not newly met. The branch's edit GO is 1.4 ms faster at p95, inside the noise.
- **Behind a GO, the target is still missed (P11):** the fader's p95 is 35.8 ms against 95% within 20. Session 5's
  listening sooner is the rest of it.
- **The behind scenario's own GOs** read p95 55.5, worst 60.1 ms on the branch, 94% within 55, against 50.1 and 100% on
  base. Its runs spread 9.3 ms and the warm GO, with no press behind it, was unchanged, so this is taken as noise on 54
  GOs. It is recorded and not worked round; the next session's behind run shows whether it holds.

Corrections to this section, from the code:

- **The pool has three connections** (`ReadLane.SHOW`, `DbLane.showRead`), and the reads that follow a GO share it with
  the GO.
- **The show's GO reads twice on the show lane**: once to decide between starting, crossing to the next stack and
  advancing this one, then the stack's own GO. A decision to start or cross goes to the writer (D4).
- **Where the GO's read comes before it**, in `advanceStack` and a first GO, it is done in the same transaction as the
  choice of what is next, inside the `cue.go` span and its metric, which start before every GO's read.
- **`stackIdForUuid` caches only the stacks it finds**; a miss reads again on the show lane.
- **A stack's stop reads its release time on the show lane too.**
- **`FxFadeTest`'s "a run carried across a GO onto another start keeps its place"** fails most runs of its class on
  session 2's head as on this branch, and is in [`flaky-tests-plan.md`](../flaky-tests-plan.md).

### Session 4 — A warm start

**Moves:** the first GO after a start, from about 650 ms to within 120.

- **Reproduce first:** the harness's first-GO scenario, five starts.
- **Before ready (D6, P7):** load the show's undo history, then rehearse what a GO reads for each cue of each stack,
  with nothing applied, announced or recorded.
- **After a clear, a switch or a reload (P8, P9):** the history is rebuilt and the cues rehearsed in the background, after
  the show has resumed. Surface and OSC input stop loading the history themselves, and so does a GO from any other door.
- **A budget:** 2 s added to a start on *Sleeping Beauty*. Past it, the rehearsal stops where it is, running order first,
  and the desk says it is ready.
- **The boot screen** names the step, as it names the others.
- **If 120 ms is still missed**, look next at a dry run through the surface router, then at class loading, and
  apply P11.
- **Tests:** the history loaded at ready; a rehearsal that changes no output, sends no message and writes nothing; a
  cue that fails to read, and a history that fails to load, still reaching ready; an empty project; the budget; a
  project switch; a press after a pull, acting while the history is still loading; a reload lifting its freeze before any
  warming; an edit from a screen after a pull, which ⌘Z takes back.
- **Docs:** `docs/undo-engineering.md` (when the cache is built, and what a press writes before it is), `docs/show-scripts-engineering.md` (the boot
  phases); the Completed row for `AP-COLD-START-GO`.
- **Checks:** `show.*`, `history.*`, `state.*`, `fx.*`, `midi.*`, `osc.*`, `plugins.*`, `mcp.*`, `sync.*` and `venue.*`; `npm run check:quick` if the boot screen changes; the harness's
  first-GO scenario on both builds, with the time to ready.

**Session 4 results.** The harness's first-GO scenario on a copy of *Sleeping Beauty*, base (`main` at `cf783553`) and
branch side by side, three runs of five starts each, on the operator's Mac (Apple Silicon, on battery) in an agent
session. Every first GO was pressed on the pretend X-Touch. Up to a frame (25 to 37 ms here) of each figure is the wait
for the next one.

| Figure (ms) | Base p50 / p95 / worst | Branch p50 / p95 / worst | p95 by run, base · branch |
|---|---|---|---|
| First GO after a start (15) | 51.4 / 69.4 / 69.4 | 44.6 / 54.1 / 54.1 | 61.5 / 64.5 / 69.4 · 49.9 / 50.1 / 54.1 |
| Start to ready, polled every 250 ms (15) | 1,584 / – / 1,836 | 2,342 / – / 5,901 | |

- **The first GO is now a warm GO's on this Mac:** all 15 within 55 ms, from 60% on base. Base already met the 120 ms
  target here, so it is held on this Mac. The container, where the 654 ms was measured, was not run again.
- **A start takes about 0.75 s longer**, inside the 2 s budget: the history 0.15 to 0.17 s, and all 150 cues rehearsed
  in 0.43 to 0.49 s. The 5.9 s start is the branch's first, which most likely compiled the built-in FX for the new
  build.
- **An earlier side-by-side run was thrown away**, since the Mac slept with its lid closed during it.

Corrections to this section, from the code:

- **The boot screen needed no frontend change:** the `CUE_PREWARM` phase existed unused, and the screen shows whatever
  message it is sent.
- **The start waits on the warm-up rather than running it**, so a history load or a cue that hangs cannot hold it past
  the budget.
- **A history load and a project switch exclude each other** (`ProjectManager.betweenSwitches`). A reload asked for
  during a load waits for it before it freezes the rig.
- **A cleared history is loaded half a second later**, so the reload that usually follows a clear goes first.
- **A surface's Record and Update wait for the history themselves**, on the surface's serial lane, since the surface's
  door no longer does.
- **A busk pad's press counts as a GO**, since a pad can GO a stack, and *Release all pads* as a stop.
- **`surface.history` is gone** from a press's trace with the load it timed.

### Session 5 — Listening sooner

**Moves:** the next press or fader behind a GO, to 95% within 20 ms and none over 40.

- **Reproduce first:** the harness's behind-a-GO scenario, and a test that overflows an input buffer and loses a
  flash's release.
- **The queue (D8, P1, P2, P3):** once the cue is applied, a GO hands the rest to one queue for the desk and returns. Every
  other action hands over the same kinds of work, and the queue runs in order. A run state older than one already announced is not announced after it, as
  the sockets already ensure.
- **Input (D9, P5, P6):** presses and releases never dropped, waiting fader moves merged. Order within a device is kept.
- **A quit or a project switch** drops what is queued. A reload of the same project finishes it first, so what the show
  carries over is up to date. The run record is not in the queue, and is finished as now.
- **A slow or failing piece of follow-on work** holds up only the queue, is logged, and the next piece runs.
- **Session 2's split** still times the light and the rest, with the rest now timed in the queue.
- **Tests:** GO then a fader, a flash, a bank change and another stack's GO, each acting in order; GO then Stop at once, with
  the scenery left stopped and the run record in order; two stacks' GOs announced in
  order; the queue blocked and presses still acting; a flood of fader moves with a press and a release inside it, none
  lost and the last fader value landing; two faders moved together, each merged; a fast encoder turn during a hold-up,
  taken whole; fader, GO, fader on one device landing in that order; a quit with work
  queued.
- **Docs:** `docs/cue-stacks-engineering.md` and `docs/midi-control-surface-engineering.md` (what a GO does before and after its light),
  `docs/observability-engineering.md` (`midi.dropped` and the backlog); the Completed rows for `AP-GO-HOLDS-SURFACE` and
  `AP-SURFACE-INPUT-THREAD`; a `manual-validation.md` row for the hall PC (§6).
- **Checks:** `midi.*`, `fx.*`, `show.*`, `osc.*`, `routes.*` and `plugins.*`; every harness scenario on both builds, and an hour's soak. It is
  the plan's last session: after its PR, `/next-session` §8 closes the plan.

**Session 5 results.** Every harness scenario on a copy of *Sleeping Beauty*, base (session 4's head, `26093d72`) and
branch side by side, three runs of each, on the operator's Mac (Apple Silicon, on battery until the last sync runs) in
an agent session. No run had an error or a busy database. Up to a frame (25 to 37 ms here) of each figure is the wait for the next one.

| Scenario · figure (ms) | Base p50 / p95 / worst | Branch p50 / p95 / worst | p95 by run, base · branch |
|---|---|---|---|
| first-go · GO (15) | 43.0 / 64.3 / 64.3 | 41.2 / 57.2 / 57.2 | 64.3 / 53.6 / 39.3 · 55.4 / 57.2 / 52.3 |
| warm · GO (87) | 34.7 / 51.9 / 57.9 | 33.6 / 49.3 / 56.9 | 51.5 / 54.2 / 51.9 · 49.1 / 45.1 / 49.9 |
| edit · GO (87) | 31.5 / 46.8 / 51.5 | 32.4 / 47.7 / 51.3 | 47.8 / 46.8 / 45.7 · 44.3 / 50.4 / 50.2 |
| edit · edit saved (87) | 15.0 / 21.8 / 26.3 | 16.1 / 22.5 / 27.1 | |
| sweep · GO (87) | 36.8 / 51.2 / 59.9 | 36.4 / 52.1 / 56.7 | 55.9 / 50.5 / 50.0 · 51.6 / 52.4 / 51.5 |
| screens · GO (87) | 36.4 / 53.0 / 55.4 | 33.6 / 49.3 / 58.0 | 53.3 / 54.2 / 47.4 · 45.2 / 50.7 / 49.1 |
| screens · read | 5.2 / 12.6 / 68.8 | 4.7 / 13.1 / 266 | |
| sync · GO (152, 164) | 35.0 / 52.0 / 55.5 | 33.8 / 51.5 / 61.3 | 55.3 / 49.2 / 53.2 · 51.2 / 50.9 / 54.3 |
| sync-venue · GO (111, 116) | 37.5 / 51.5 / 331 | 32.7 / 50.5 / 109 | 50.0 / 46.1 / 57.9 · 52.1 / 50.3 / 49.3 |
| sync-auto · GO (362, 357) | 38.0 / 55.3 / 67.6 | 37.3 / 55.5 / 74.1 | 52.0 / 56.3 / 56.4 · 55.3 / 54.8 / 57.5 |

Behind a GO, two sets of three runs pooled, the second with the builds in the other order:

| Behind · figure (ms) | Base p50 / p95 / worst | Branch p50 / p95 / worst | Within 20 · within 40, base → branch |
|---|---|---|---|
| The GO itself (108) | 32.9 / 49.8 / 54.8 | 34.6 / 47.8 / 54.7 | |
| Fader (36) | 22.3 / 29.9 / 31.7 | 20.5 / 35.6 / 37.4 | 15 · 36 → 17 · 36 |
| Another stack's GO (36) | 35.0 / 45.4 / 47.1 | 36.1 / 45.9 / 54.6 | 0 · 25 → 0 · 23 |
| Surface input queue wait, worst of six runs | 7.6 | 3.0 | |
| Surface press handled, worst of six runs | 15.6 | 12.1 | |

- **Judged to changed Art-Net, as it was set, the target behind a GO is missed (P11).** It asks for 95% within 20 ms and none over 40.
  On the branch 47% of faders and none of the other stack's GOs are within 20 ms, and 13 of those 36 GOs are over 40. No fader
  is. The branch is no faster than base here: session 3 had already cut what follows the light to about a millisecond.
- **Chris then changed the measure to the desk's own clock** (§3), since a frame leaves only every 25 ms or more. The desk records
  the wait in the surface's queue and the handling after it as separate figures, so no p95 of the two together exists. Their
  worsts bound it: in each of the branch's six runs the worst wait plus the worst handling is at most 14.9 ms for a press (198) and
  7.4 ms for a fader (36), so every press was inside 20 ms.
- **What that does not cover:** the GOs in front are counted with the presses behind them. Every timed press made a GO, so no
  plain flash was measured. A fader's handling is timed from its binding being found, so the pick-up check and the lookup before it are not in it. Nothing before
  the desk's MIDI input thread is seen, nor the next frame. The X-Touch was a pretend one.
- **The new measure does not show this session to be faster either:** base's bound is 21.1 ms for a press in its worst run and
  under 18 in the other five. The gain on this clock came before it: in session 1 the wait alone was 21 ms at worst and a press's
  handling 29 at p99.
- **What this session does change** shows in the tests, not in these figures. With the follow-on work stuck, presses still act. A
  flash let go inside a flood of turns goes out, where base left it on.
- **D7's condition is met, on both builds.** The longest snap-write wait was over 20 ms in four of base's runs (21.5 sweep, 28.2
  sync, 21.3 sync-venue, 22.0 sync-auto) and two of the branch's (43.2 edit, 23.6 screens), and
  82.3 ms in the hour's soak of the branch. The p99 stayed at 8.4 ms or less in every run. The cause is not known: it could be
  the desk, or the Mac pausing it. Chris reopened
  [`AP-SNAP-WRITE-DIRECT`](../followups.md#ap-snap-write-direct) as an investigation; snap writes were not changed.
- **The other targets hold:** a warm GO, a first GO and a GO beside an edit are each inside theirs.
- **The 266 ms screen read was not repeated:** the second set's worst was 49.9 ms on the branch and 47.6 on base.
- **A flash behind a GO is not judged:** 6 of 18 had no answer within 3 s on either build, as in session 1.

**The hour's soak**, every load mixed, on the branch's build alone (2026-12-30). An earlier one was thrown away: the lid was closed
26 minutes in. This one had no sleep, and its longest gap between frames was 106 ms.

| From minute | 0 | 10 | 20 | 30 | 40 | 50 |
|---|---|---|---|---|---|---|
| GOs | 219 | 231 | 218 | 217 | 232 | 222 |
| p95 / worst (ms) | 49.9 / 65.2 | 47.1 / 66.2 | 49.6 / 70.0 | 47.1 / 54.2 | 49.8 / 60.6 | 49.9 / 70.1 |

- **It did not slow down.** All 1,341 GOs: p50 31.8, p95 48.6, worst 70.1 ms, 99% within 55, so a warm GO's target holds for the hour.
- **Nothing failed:** no error, no busy database and no backlog. The heap ended at 170 MB after 121 to 163 in between, threads stayed at 77 to
  79, and the WAL grew steadily from 0.1 to 3.3 MB.
- **A snap write waited 82.3 ms**, the longest yet, with p99 0.5 ms over 273,669.
- **On the desk's clock no press took over 12.7 ms to handle** (800), but one of 57,841 fader moves took 51.2 ms and one input
  waited 37.2 ms in the queue. The p99s were 0.5 and 0.1 ms. The desk does not record whether that move was behind a GO, so the hour does not
  show that none is over 40.
- **To changed Art-Net behind a GO**, 43 of 57 faders were within 20 ms and all within 40 (p95 29.3, worst 33.4), and 2 and 42 of another
  stack's 51 GOs (p95 44.4, worst 44.6).

Corrections to this section, from the code:

- **A fader with no motor merges only while it moves one way** (P5). It picks up by crossing the value, so 10, 90, 30
  merged to 30 would never cross 50.
- **A run-state frame is taken when the action happens**, and only its stack's list is read in the queue. Read whole there,
  a GO and a Stop just behind it would send the same stopped state twice and lose the GO's.
- **The run recorder heard of a cleared playhead from the message to the screens**, which is now queued, so it is told directly.
- **The pyro arm is dropped on the caller's thread**, not in the queue, when a stack stops.
- **`midi.dropped` is now `midi.backlog`** (`midiBacklog` in `/perf/desk`), since nothing is dropped.
- **A reload waits at most 5 s for the queue**, so a stuck piece cannot stop it.

## 6. Verification

- **Session 1:** two runs of one build agree on each p95 to within 10 ms.
- **Session 2:** after an evening in the hall, a slow press in Sentry names what it waited for.
- **Session 3:** GOs pressed while a cue is being edited land as they do otherwise.
- **Session 4:** restart the desk, start the show and GO at once: the light follows the press.
- **Session 5**, on the hall PC with the real X-Touch, once: GO through Act 1 with a fader moved behind each GO, then
  read `midi.latency` and `midi.queue_wait` as [`FU-MANUAL-GO-LATENCY`](../manual-validation.md#fu-manual-go-latency) says. Wait and
  handling together, 95% within 20 ms and none over 40, is the fourth target met. They are recorded beside §3's figures.

## 7. Explicitly out of scope

- **A faster warm GO.** At 95% within 40 ms it would need answers from memory (D2).
- **Changing snap writes** (D7). Why one can wait over 20 ms is a follow-up to investigate, [`AP-SNAP-WRITE-DIRECT`](../followups.md#ap-snap-write-direct).
- **A shorter sync or a shorter edit**, which belong to [sync beside a show](sync-beside-show-plan.md) and UI latency session 4.
- **The 400 ms in which a second GO on one stack is refused.**
- **Running the harness in CI.** Its times mean nothing on a shared runner.
