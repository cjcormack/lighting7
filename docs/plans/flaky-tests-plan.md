# Flaky tests

> **Document status: STANDING.** This is both the register of flaky tests and a plan that
> `/next-session` runs. Unlike a feature plan it never moves to `completed/`: it stays here, and is
> idle whenever every session row is `merged`. To queue a fix, add a session (§6).

## 1. Context

The register lists tests that pass and fail on the same commit, one test per row. A session that
meets a red CI run checks here before root-causing it (root `CLAUDE.md` §"Follow-ups"). A run of
`/next-session` takes the next session (§5) and fixes the rows that session names.

Engineering follow-ups live in [`followups.md`](followups.md). The suite's own rules (the forks, the
pinned data dir, the tests that assert real elapsed time, the order-dependence script) are in
[`../testing-engineering.md`](../testing-engineering.md).

**A test goes in the register only once it has failed on a commit it also passes on.** A failure
that reproduces every time is a bug, not a flake. Record:

- where it was seen failing, as a CI run (or "local") and its commit;
- how often it fails, if you measured it;
- the suspected cause, and whether you traced it or only suspect it.

## 2. Decisions

| # | Decision |
|---|---|
| D1 | **Never skip, disable, quarantine or retry a flaky test** to get CI green: no `@Ignore`, no `it.skip`, no Vitest `retry`, no rerun plugin. Fix it, or leave it in the register and re-run. |
| D2 | **Reproduce before fixing.** A session first makes the failure happen on demand: a test that forces the interleaving (as `FxRemovalRaceTest` does), a delay injected while diagnosing, or a measured recipe (*fails 6 of 20 runs beside `./gradlew test`*). The fix is judged against that. A session that cannot reproduce a row records what it tried in that row's *Suspected cause*, leaves the row open, and says so in its PR. |
| D3 | **Fix the code or the test, and say which.** When the flake is a real race that a client or the rig could meet (a snapshot published before it is complete, an order two writers can take either way), fix the code under test. When only the test is wrong about timing, fix the test. A wall-clock wait is never the fix for a race. |
| D4 | **A timeout is raised only for work that is large and fixed in size**, such as a cold import of many modules. The raise goes at the site, with the measurement in a comment. Anything else that times out under load has its work cut down. |
| D5 | **Done means**: the recipe from D2 passes 20 of 20 runs under the load that failed it, the row moves to [§4 Fixed](#4-fixed), and anything durable goes in `testing-engineering.md`. |

The plan's own rules:

- **P1: sessions are independent but run in order.** `/next-session` stacks a session on the
  previous one's branch while that PR is open. Nothing here needs another session's code, so
  merging each PR before running the next is simplest.
- **P2: the register belongs to every session.** Any session, from any plan, adds an Open row
  when it sees a flake. Only a session of this plan moves a row to Fixed, unless another change
  fixes a flake in passing, in which case that change moves the row and cites its own commit.

## 3. Open

*Session* names the session (§5) that takes the row. It is blank for a row no session has taken yet.

| Test | Seen failing | Suspected cause | Session |
|---|---|---|---|
| `BrowserTunnelTest`, `kotlinx.coroutines.test.UncaughtExceptionsBeforeTest` at `BrowserTunnelTest.kt:66` | Seen locally on `claude/cloud-p2-pjlf5a` (cloud-p2 session 6, uncommitted on 79c1e2f, 2026-11-13, Linux cloud container), 1 of 1 full `:test`; passed in narrowed re-runs and in the next full `./gradlew check shadowJar` on the same tree. | Not traced. The exception is one an earlier test in the same fork leaked into `runTest`'s handler, so the culprit is that earlier test, not this one; which one was not found. Session 8 fixed the one leak that has been named (`TelemetryTest`'s row in §4): an auto-sync tick that outlived its desk's pool. Session 16 fixed a second, a `FakeCloud` channel that outlived its server. This row printed no leak, so whether it was either culprit is unknown; if it fails again, `tasks.test`'s print names the leaker. | 8 |
| `InstallCloudRoutesTest` "the backup settings change only on the desk's own listener, and Back up now needs an adopted desk", `kotlinx.coroutines.test.UncaughtExceptionsBeforeTest` | Seen locally on `claude/sharp-turing-53xue6` (moving-head FX session 1, uncommitted on 2cf43a9, 2026-11-28, Linux cloud container), 1 of 1 runs of the `mcp`, `ai`, `fx` and `routes` packages together; passed in a narrowed re-run on the same tree. | Not traced. As `BrowserTunnelTest`'s row: an exception an earlier test in the same fork leaked into `runTest`'s handler, so the culprit is that earlier test; nothing in that session touched cloud routes or backups. Session 8 fixed the one leak that has been named (`TelemetryTest`'s row in §4): an auto-sync tick that outlived its desk's pool. Session 16 fixed a second, a `FakeCloud` channel that outlived its server. This row printed no leak, so whether it was either culprit is unknown; if it fails again, `tasks.test`'s print names the leaker. | 8 |
| `FixtureColoursTest` "the bulk path colours a marquee of patches in one request and names every bad colour at once", `kotlinx.coroutines.test.UncaughtExceptionsBeforeTest` | Seen locally on `claude/trusting-tesla-c2obg1` (timeline-rig session 2, uncommitted on 8e834e9, 2026-11-29, Linux cloud container), 1 of 1 runs of the `sync`, `venue`, `history`, `models`, `routes` and `fx` packages together; passed in a narrowed re-run on the same tree. | Not traced. As `BrowserTunnelTest`'s row: an exception an earlier test in the same fork leaked into `runTest`'s handler, so the culprit is that earlier test. Session 8 fixed the one leak that has been named (`TelemetryTest`'s row in §4): an auto-sync tick that outlived its desk's pool. Session 16 fixed a second, a `FakeCloud` channel that outlived its server. This row printed no leak, so whether it was either culprit is unknown; if it fails again, `tasks.test`'s print names the leaker. | 8 |
| `McpRenderViewTest` "an oversize or non-PNG upload is refused, and ends the render with the reason", `kotlinx.coroutines.test.UncaughtExceptionsBeforeTest` at `McpRenderViewTest.kt:396` | CI run 46510442285 on main (9e5c636, 2026-11-30, the merge of #490), 1 of 5478 tests; the whole `:test` passed locally on the same commit. | Not traced. As `BrowserTunnelTest`'s row: an exception an earlier test in the same fork leaked into `runTest`'s handler. The five rows of this kind name four different victims, so they are most likely one culprit. `tasks.test` now prints each leaked exception's stack trace into the log above the failure (`Leaked into …`), so the next CI occurrence names it without the report artifact. Session 8 fixed the one leak that has been named (`TelemetryTest`'s row in §4): an auto-sync tick that outlived its desk's pool. Session 16 fixed a second, a `FakeCloud` channel that outlived its server. This row printed no leak, so whether it was either culprit is unknown; if it fails again, `tasks.test`'s print names the leaker. | 8 |
| `MoveInDarkServiceTest` "a head an Intensity FX lit stays where a fading GO took it dark", expected `[(10, 10)]` but was `[(10, 10), (128, 128)]` at `MoveInDarkServiceTest.kt:1085` | Seen locally on `claude/youthful-brown-r5ok3v` (UI latency session 4, uncommitted on 9252f89f, 2026-12-24, Linux cloud container), 1 of 2 full `:test`; the class then passed 13 of 13 runs alone on the same tree, 8 of them beside five busy loops, and 8 of 8 that way on 9252f89f. | Not traced. The head was seen at its home position as the GO took the FX off. The Wave crosses zero, so a GO at that moment may find the head dark already. | |
| `ShowUndoTest` "a patch edit undoes, and the key takes the newer of a step and an entry", `java.lang.AssertionError` | CI run 51943124001 on `claude/festive-newton-od3ha5` (1ddccd04, 2026-12-26, a commit that changes one Markdown file), 1 of 6161 tests; the same code passed on main (c5de4839) minutes before. | Suspected, not reproduced. The test adds a Look and at once puts a programmer value, then expects undo to take the value as the newer. Both are stamped with `System.currentTimeMillis()`, and `showTakes` (`plugins/HistorySocket.kt`) gives the show entry a tie (`entry.lastAt >= step.at`), so two writes in one millisecond undo the Look first. The log names no line, so another of the test's assertions may be the one that failed. An order both histories share, in place of the clock, would settle a tie for undo and redo alike. | |
| `IncludeAdoptionRouteTest` "including a live cue's Look layer with an Add effect hands the layer the cue's instance", "the frame expected:<{1=130}> but was:<{1=100}>" at `IncludeAdoptionRouteTest.kt:63` | Seen locally on `claude/funny-hopper-kuvsz6` (uncommitted on 64584a14, 2026-12-26, Linux cloud container), 1 of 2 runs of the `history`, `routes`, `sync`, `midi` and `ai` packages together; the test passed 3 of 3 runs alone on the same tree. | Not traced. The frame lost the Add effect's 30 over the cue's 100 at some moment as the programmer took the running effect over. | |
| `PatchSheet.test.tsx` (frontend) "takes a second re-key while the first is still going out, in the order they were made", `AssertionError: expected [ 'foh-3', 'foh-4' ] to deeply equal [ Array(4) ]` at `PatchSheet.test.tsx:603` | Seen locally on main's 5ae8fe46 (2026-12-27, Linux cloud container), 2 of 3 runs of the test alone. | Not traced. The second re-key's two writes had not gone out when the test read the calls. | |
| `StrobeOnStageTest` "a follow steps half way too", `java.lang.AssertionError: cue 1 settled: stands at 0.0` | Seen locally on `claude/eager-newton-4l59qy` (stepped channels session 2, uncommitted on 20f2918f, 2026-12-27, Linux cloud container), 1 of 1 quick runs; the class then passed 5 of 5 on the same tree and 1 of 1 on 20f2918f. | The test waits for `hasAssignments(cue 2)`, then steps the fake clock, but `CueStackManager.activateEntry` puts the assignments in before `crossfades.start` reads the clock, so the fade can start after the step and its weight stays 0. Reproduced on 20f2918f: `Thread.sleep(200)` before `crossfades.start` fails it with the same message. | |

## 4. Fixed

*Fixed in* is the commit, or the session whose *Head SHA* (§5) carries the fix.

| Test | Fixed in | What it was |
|---|---|---|
| `PatchSheet.test.tsx` (frontend) "takes a second re-key while the first is still going out, in the order they were made", `expected [ 'foh-3', 'foh-4' ] to deeply equal [ Array(4) ]` | the commit that adds this row | Seen on main's CI run 52079401340 (5ae8fe4, 2026-12-27, the merge of #630, which touched no frontend file), 1 of 2812 tests in its shard; locally 2 of 3 runs of the file alone on the same commit (Linux cloud container). Traced, the test: session 3's cause again. Its second Apply came within `useSheet`'s 33 ms commit floor of the first, so it was held on a timer, and the test asserted all four keys at once. Freezing `Date.now` for `useLivePush` alone failed it 2 of 2, and only it in the file. It asserts through `waitFor` now: 20 of 20 with the clock frozen and 20 of 20 without |
| `SurfaceProgrammerFunctionsTest` "Record appends a new cue to the stack it names, holding every touched value", `TimeoutCancellationException` from `awaitLane`'s 5 s `withTimeout` at `SurfaceProgrammerFunctionsTest.kt:76` | session 17 | Seen locally on `claude/kind-lamport-x5penl` (pyro session 3, uncommitted on fcc37db, 2026-12-05, Linux cloud container), 1 of 5764 tests in 1 of 1 full `:test`; the class passed in a re-run on the same tree. Reproduced, a test fault (D3): every desk in the test JVM shared one serial lane, and closing a desk's pool does not wake a lane job already waiting for its connection, so an ended test's Update could hold the lane for Hikari's 30 s while this case's Record queued behind it. Forced, the lane was held for 30.0 s; unforced, 1 of 3,743 desks under a CPU soak held up the next desk's Record for 29,952 ms. Each desk now has its own lane (`State.surfaceLane`); `SurfaceLaneTest` closes a desk with a press waiting for its connection and records on the next |
| `RemoteHardeningTest` "a desk with no accounts is closed remotely, so nobody can create the first admin", `kotlinx.coroutines.test.UncaughtExceptionsBeforeTest` at `RemoteHardeningTest.kt:81` | session 16 | Seen locally on `claude/kind-lamport-x5penl` (pyro session 3, uncommitted on fcc37db, 2026-12-05, Linux cloud container), 1 of 1 runs of the `fx`, `routes`, `state`, `sync`, `ai`, `mcp` and `models` packages together; passed in a narrowed re-run on the same tree. The `Leaked into` print named the exception, `RejectedExecutionException: event executor terminated` and then `complete already`, from Ktor's `NettyHttpResponsePipeline`. Reproduced, a fault in the test support (D3): `FakeCloud.close()` stopped its Netty server with a desk's WebSocket channel still open or closing. The coroutine that writes a channel runs on the channel's event loop, and one that ended in that loop's last pass threw out of its own failure handling into the global handler, which keeps it for the next `runTest` in the fork. Forced, 40 of 40 stops leaked it; with nothing forced, 5 of 8,200 stops with the clients closing at the same moment. Which earlier test leaked it in the sighting is not known: any with a desk on the fake could. `close()` now ends its channels, and waits until they have, before it stops the server. |
| `TracingTest` "a database transaction waits for its connection first, and its SQL carries no values", `IllegalArgumentException` from a `single { … }` at `TracingTest.kt:266` (an inlined line) | session 15 | Seen on #429's CI run 43236693946 (9ed9064, 2026-11-12), 1 of 5077 tests; the `telemetry` package passed 3 of 3 forced runs locally, and the whole `:test` 5077 of 5077 on the same commit. Reproduced, a test fault (D3): the case bound its `db test` transaction to Sentry's root scopes, which `Sentry.init` leaves current on the test's thread, and any thread with no scopes of its own forks the root, transaction included. A connection taken on another thread before the case finished `db test` put a second `db.sql.transaction` span under it. A transaction on a new thread inside that window failed it with the row's exception; it was not seen failing unforced. With the window held open for 20 s, the case's own desk filled it unforced, mostly from the `BindingHealth` and `SurfaceMapService` coroutines it starts. `withTestSentry` now runs its block on a fork of the root, as the desk binds its own transactions. |
| `RemoteSessionsTest` "revoking more accounts than the deny set holds revokes everything, so it stays bounded", `AssertionError` at `RemoteSessionsTest.kt:138` (`assertRefused`; the status and code were not recorded) | session 14 | Seen locally on `claude/dazzling-archimedes-o2glgs` (busk-surface-mcp, uncommitted on ebe7aae, 2026-12-05, Linux cloud container), 1 of 1 full `./gradlew check shadowJar`; passed alone on the same tree. Reproduced, a test timing fault (D3): the case stamped 4,097 revokes with one `at`, then expected a token dated one second before *now* to be refused. Once the revokes and the open run far enough past a second, that token was minted after the revoke and is rightly not covered. With 2 s injected after the revokes it failed 2 of 2 runs, answering 403 `CLOUD_ACCOUNT_NOT_LINKED`. The revokes alone take 436 to 611 ms idle and 662 to 908 ms under an 8-process CPU soak; it was not seen failing unforced. The token is now dated from the revoke's own `at`. |
| `ArtNetStallWatchdogTest` "a frame that started late is a late wake-up until it has run longer than it was late", `AssertionError` at `ArtNetStallWatchdogTest.kt:204` | session 14 | Seen locally on `claude/dazzling-archimedes-o2glgs` (busk-surface-mcp, uncommitted on ebe7aae, 2026-12-05, Linux cloud container), 1 of 1 full `./gradlew check shadowJar`; passed alone on the same tree. Reproduced, a test timing fault (D3): the watchdog's clock was the real one plus an offset, so a stall of more than 120 ms before the first `check()` made the frame longer than it was late. With 150 ms injected there it failed 2 of 2 runs, `expected:<LATE_WAKE_UP> but was:<IN_FRAME>`; it was not seen failing unforced. The case now holds the clock and steps it, as do the two others that pass one: "a stall that ends inside the interval is not sent" had the same gap, and failed 2 of 2 runs with 150 ms injected before its last `check()`. |
| `CueStackManagerTest` "a GO mid-release onto the released cue fades it up from where it stands", "never below where it stood" | session 13 | Seen locally in the `fx`, `routes`, `plugins`, `midi`, `ai` and `show` packages together on `claude/sharp-einstein-g3eg0r` (2026-12-04; 1 of 3 such runs on its base ce84e37, 3 of 5 on its change) and in a full `:test` beside `npm run check` on `claude/zen-planck-ldt4a8` (2026-12-21), 1 of 1; 0.021 to 0.027 under, against a tolerance of 0.02. Traced, a test timing fault (D3): the case read the weight, then sent a GO, and the 800 ms release went on down while the GO read its cue from the database, so a GO that took more than a tick (16 ms) started lower than the reading. On main the class failed this way 3 of 5 runs under an 8-process CPU soak, and in 1 run with no load. The crossfades now run on a clock the class holds and steps, so the weight cannot move between the reading and the GO, and every weight is asserted exactly. |
| `CueStackManagerTest` "a stop 40 percent into a fade-in falls from where it stood, never from full" (the failing assertion was not recorded) | session 13 | Seen locally on `claude/upbeat-shannon-xit68y` (moving-head FX session 7, uncommitted on 5449f94, 2026-11-29, Linux cloud container), 1 of 1 runs of the `mcp`, `routes`, `fx` and `ai` packages together. As the row above: a real 400 ms wait into a 1 s fade, with the weight asserted in 0.2..0.7. With 350 ms more injected before the read it failed at 0.738; it was not seen failing unforced. |
| `OscFloodOutputTimingTest` "a fade runs as it does with no OSC while allowed and refused senders flood TCP", 115 frames against a baseline of 121 | session 12 | Seen locally on `claude/happy-heisenberg-vh2hqw` before its first commit (surface-setup session 2, 2026-11-09, Linux cloud container), 1 of 1 forced runs of five packages while `npm run check:quick` ran beside it; passed alone, and the `osc` package passed 2 of 2 forced runs. Traced, a test timing fault (D3): a G1 pause in the test's own JVM, not load from another process as the row and the draft suspected. In the full suite the fork carries about 200 MB live, and a G1 pause comes every few seconds of allocation and lasts 25 to 90 ms. The controller drops the frames a stall of more than about 50 ms costs, and a fade with nothing allocating beside it (the baseline) rarely meets a pause. In a full `:test` beside `npm run check`, every fade that lost frames or had a gap over 45 ms had a pause in it. `FadeTiming` now takes out of every fade the time a probe thread that only wakes every millisecond saw the whole process stand still; a stall only the output sees still fails (`FadeTimingTest`). The allowed flood allocates enough to bring a pause into most runs. CPU load from other processes barely moves a thread that sleeps 25 ms at a time, which is why the 2026-12-01 soak (10 of 10 runs under eight busy processes) and this session's bursty load (15 pairs, busy loops 2 s on and 3 s off) reproduced nothing. |
| `OscFloodOutputTimingTest` "a fade runs as it does with no OSC while allowed and refused senders flood the listener", 110 frames against a baseline of 121 (the UDP case) | session 12 | Seen locally on `claude/beautiful-heisenberg-fvjsu7` before its first commit (surface-setup session 3, 2026-11-09, Linux cloud container), 1 of 1 runs of six packages while the full `npm run check` ran beside it; passed alone. As the TCP row: a G1 pause in the run, brought on by the flood's allocation. |
| `LinkSidecarSafetyTest` "a fade runs as it does with no sidecar while the sidecar is killed, hangs and floods", 112 frames against a baseline of 121 at `LinkSidecarSafetyTest.kt:125` | session 12 | Seen locally on `claude/epic-keller-ch6t6k` (hall-notes session 5, uncommitted on 93e5e93, 2026-11-30, Linux cloud container), 1 of 1 full `:test`; passed alone on the same tree. As the `OscFloodOutputTimingTest` TCP row: a G1 pause in the run. The *sidecar running* case floods nothing, so the pause came from the adoption and the sidecar's start before it. |
| `ArtNetPollerOutputTimingTest` "a fade through the shared socket is unchanged with the poller reading it", `AssertionError` at `ArtNetPollerOutputTimingTest.kt:39` (`assertLike`; the frame counts were not recorded) | session 12 | Seen locally on `claude/great-carson-1hq769` (beat-timing session 3, uncommitted on a633e65, 2026-12-04, Linux cloud container), 1 of 1 full `:test` while `npm` ran beside it; passed in a re-run on the same tree. As the `OscFloodOutputTimingTest` TCP row: a G1 pause in the run; the full `:test` beside `npm run check` lost two frames this way in this class (119 against 121, a 60 ms pause). |
| `RemoteSessionsTest` "capabilities follow the switches", `NoSuchElementException` at `RemoteSessionsTest.kt:597` in CI's trace (an inlined frame's line, past the file's end; the source line is :542, the case's first `received.first { … Hello }`) | the commit that adds this row | Seen on main's CI run 50846042656 (8098d29, 2026-12-21, the merge of #588), attempt 1, 1 of 6016 tests. Traced, a test timing fault (D3): the `@Before` waits until the desk is online with the cloud's keys, but `FakeCloud` sends the Welcome and the keys before its read loop starts recording frames, so the desk can be online before the fake has recorded its Hello, and a bare `first` throws. Reproduced with a 500 ms delay injected before the fake's read loop, which failed the case in the one run tried; the case now waits for the Hello and passed with the delay in place. |
| `McpShowTimeTest` "get_show_runs lists the runs, and one run answers with each mark's length", `NoSuchElementException` at `McpShowTimeTest.kt:116` (the `single()` in `runEvening`) | the commit that adds this row | Seen on main's CI run 50837205831 (008d6ad, 2026-12-21, the merge of #586), attempt 1, 1 of 6016 tests; attempt 2 passed on the same commit. Traced, a code race (D3): `ShowRunRecorder.start()` runs `load()` on the recorder's own coroutine, and a `load()` that ran after a Start had set the playhead found a show running with no open run, took it for one left running unrecorded, opened a run not recorded and made the day not recorded; the Start queued behind it then resumed that run, so the evening wrote no `show_runs` row. Reproduced with a 500 ms sleep injected in `load()`, which failed five of the class's ten cases. On the rig a QLab or surface GO that starts the show while it loads (a cold boot or a project switch; REST, WS and MCP wait for the show to be ready, and a same-project reload carries its recorder) would leave that evening not recorded, with no error. A Start is sent only as the playhead is set, so the recorder now takes a Start that reaches it before anything else has touched the run its `load()` chose as the Start that set the playhead, drops that run and starts as any Start does; with the sleep in place the class passed, and `ShowRunRecorderTest` sends a Start before the recorder loads and asserts a recorded run. |
| `RemoteSessionsTest` "a revoke naming the account closes its socket", `AssertionError` at `Assert.java:89` | session 11 | Seen on #490's CI run 46505713531 (93e5e93, 2026-11-30), attempt 1, 1 of 5478 tests; it passed in attempt 2 on the same commit. Traced, a code race (D3), not the token's second or the control channel the row and the draft suspected: the socket closed 1006, not 4401. The remote-session subscriber's `close(4401)` makes Ktor cancel the session's outgoing channel, so a send the `/api` handler itself was making (its first warm-up `bootProgressState` frame) threw `CancellationException`, and a handler that throws has Ktor drop the connection, sometimes before the close frame is written. In four runs of a loop of account revokes under an 8-process CPU soak (one of 150 revokes, three of 300), 5 of 1,050 revokes on main closed 1006, and in the two instrumented runs each 1006 had the handler throw from that send. On the rig a remote client would read an abnormal close rather than *session ended*. `webSocket("/api")` now returns instead of throwing when such a send fails while its own coroutine is still active and the close has begun, so Ktor finishes the close |
| `SurfaceProgrammerFunctionsTest` "Update writes the programmer back into the cue a Record left included", `TimeoutCancellationException` from `awaitLane`'s 5 s `withTimeout` | session 10 | Seen on main's CI run 46517720725 (ab40b8d, 2026-11-30, the merge of #491), attempt 2, 1 of 5478 tests; attempt 4 passed. Traced, a code race (D3), not the shared lane the row suspected: Record set `lastIncludedTarget` and then read the programmer again for Update's baseline, so the case's move to 30 straight after the target could be stamped as recorded, and Update wrote nothing. A 200 ms sleep injected between the two failed it 3 of 3 runs. Record, into a cue or a Look, now takes its baseline and what it writes from one programmer snapshot; `RecordBaselineRaceTest` moves the fader while each Record waits at its write and asserts Update writes it |
| `FxOwnTempoTimingTest` "a new Own tempo moves only the rate, so the phase is kept", `AssertionError` at `Assert.java:89` | session 9 | Seen on main's CI run 46532122790 (d83bdda, 2026-11-30, the merge of #495), 1 of 5497 tests; #495's branch passed CI on 916ee14. Traced, a test timing fault (D3): the case set a running Own-tempo Wave's `accumulatedScaledMs` to 1234.5 and asserted it exactly after a REST update, while the engine's 50 Hz wall-clock pass advanced it whenever the round trip spanned a pass. With a 200 ms sleep injected after the write it failed every run (`expected:<1234.5> but was:<1574.4999999999995>`). The case now writes 1 000 000, rewrites it until a pass has advanced past it (so no pass that read the old value can still store over it), and asserts the accumulator at or above it and below 1 100 000, which a reset or a rescale by 132/100 or 100/132 falls outside |
| `TelemetryTest` "GET answers a signed-out caller on the public listener too", `kotlinx.coroutines.test.UncaughtExceptionsBeforeTest` at `TelemetryTest.kt:186` | session 8 | Seen on #482's CI run 46269417081 (c54970e, 2026-11-29), on #490's run 46505713531 (93e5e93, 2026-11-30, attempt 2) and on main's run 46529933939 (552f027, 2026-11-30, attempt 2), each 1 of about 5,500 tests and passing on the same commit otherwise. Traced from the third, whose `Leaked into` print named it; the first two printed nothing, so they are attributed by signature only. A code race (D3): `AutoSyncScheduler.stop()` only cancels its scope, and a tick blocked in JDBC or JGit does not see the cancel, so it ran on after `State.shutdown` closed the pool. Its failure reached `classifyTick`'s catch-all, whose `syncLogger.error` threw out of the loop into the global coroutine handler, which keeps it for the next `runTest` in the fork. With a tick held on a latch across `stop()` and `State.shutdown()`, `AutoSyncSchedulerShutdownTest` failed 5 of 5 runs with the same closed-pool `ExposedSQLException`. A loop that has been stopped now ends quietly on whatever its last tick throws |
| `McpFxHeadAimTest` "a re-hang reaches a running FX's aim", `AssertionError` at `McpFxHeadAimTest.kt:127` | session 7 | Seen on #490's CI run 46505713531 (93e5e93, 2026-11-30), attempt 1, 1 of 5478 tests; it passed in attempt 2 on the same commit. Traced, a test timing fault (D3): every reload in `seed()` queues a read of the show's placements on the `rig-placements` worker, and one can run before either head is hung, storing a placement for `spot-fine` with no `world`. `seed()` waited only for a placement to exist, so it took that one and the case aimed before the read after the hang had landed, and `aimAt` answered null. On the rig an FX aims from the new placements a read later, which is what the worker is for. With a 300 ms sleep injected between the worker's read and its store, the class's other case failed 3 of 3 runs at the same assertion. `seed()` now waits until both heads' placements have a `world` |
| `WindowsSocketTest` "viewOptions is rebroadcast as-is and an announced options map comes back on state", `TestTimedOutException` at `RouteIntegrationTest`'s 60 s rule | session 6 | Seen on #347's CI run 41968017539 (fbff1a4, 2026-11-05), 1 of 4408 tests; 3 of 3 runs of the class alone passed. Traced, a code race (D3): `SocketScope.subscribe` only scheduled its collector, so screen 2 could send `windows.viewOptions` straight after its snapshot, before its collector of the replay-0 command broadcast had subscribed, and wait for its own echo until the 60 s rule. A 500 ms delay on that collector's start timed the case out at the rule, with two other command cases in the class. `subscribe` now starts its collector undispatched, so it has subscribed before it returns. `SocketScopeSubscribeTest` holds the scope's dispatcher, so only an undispatched start can subscribe before `subscribe` returns, and failed 5 of 5 runs on main |
| `useEditCuePreview.test.tsx` (frontend) "asks again once a slow preview settles, when an edit lands while it is in flight" | 77097f0 | Seen locally in `npm run check:quick` beside a Gradle test run (2026-10-31, on or near main's ade1846; the commit was not recorded), 1 of 1; 8 of 8 alone on the same tree. Traced, a test timing fault (D3): the preview answered on a 400 ms real timer, and the second edit's 300 ms debounce had to fire inside it, so the case held only while the gap between the second request going out and the test's next `listChanged` stayed under about 100 ms. Under load the edit landed late, its timer fired after the request had settled, and the third request went out before the case's "still 2" assertion. Pinned to one core beside six busy loops, the old case failed 1 of 10 runs with `expected [ …(3) ] to have a length of 2 but got 3`. The case now runs `setTimeout` on the fake clock and holds each preview answer until it releases it, so the timer always fires while the request is pending; with the hook's wait-for-the-request path removed it fails every run. Under the same load the file passed 20 of 20 runs |
| `RigSafetyRoutesTest` "output during the cool-down drops it, and making safe again keeps each lamp's cool time", at its assertion "each lamp still says when its mains can be cut" | session 5 | Seen locally running the `routes` package with six others on `claude/fx-settings-s2` before its first commit (2026-10-26, Linux cloud container), 1 of 1 package runs; 14 of 14 alone. Traced, a code race (D3): `CommandOutput` completed a hold's `done` before its end hook told the restrike ledger, so a *Make rig safe* run could finish, and the test move its clock 240 s on, before the ledger stamped a lamp's off time from that clock. The hook now runs first. "a run is not finished until the restrike ledger holds its lamps" forces the gap: it failed 5 of 5 runs on main |
| `ProjectActionPlaces.test.tsx` (frontend), *for a show behind its venue*: `Test timed out in 5000ms` | session 4 | Seen locally in a full `npm run check` on `claude/fx-editor-followups-s2` (2026-10-26, Linux cloud container, a backend suite and two review agents running beside it), 1 of 1; passed alone. Traced: load on a synchronous case that rendered three surfaces (the Projects card, the home's ⋮ and ⌘K), about 0.5 s alone and 0.8 s for the file's cold first case. Vitest fails a synchronous test that returns after its 5 s. Pinned to one core beside six busy loops, the first case timed out in 5 of 5 runs on main, at 7.5 to 8.5 s. Each case is now one test per place, each comparing that place's actions with the set written out, so no test renders more than once |
| `errorToastMiddleware.test.ts` (frontend) "only names endpoints that actually exist", a 5005 ms timeout | session 4 | Seen locally in a full `npm run check` on `claude/colour-everywhere-else` (2026-10-19), 1 of 2 full runs, at a load average of ~8; 10 of 10 alone. Traced: the test imported 33 store modules to fill `restApi.endpoints`, about 0.9 s alone, and two of them were most of it: `oauthGithub` imports the navigation tree (350 ms) and `cues` the app store (278 ms). Pinned as above, it timed out in 5 of 5 runs on main. It now reads the endpoint names from the store modules' source (`name: build.query(…)` or `build.mutation(…)`) and imports none; that read gives exactly the 315 endpoints `restApi` holds with every store module loaded |
| `PatchSheet.test.tsx` (frontend) "opens the ten swatches on Set and picks one; the same colour again sends nothing" and the Gel column's "takes the first match on Enter, and Open white clears a gel", and `AppliedTables.test.tsx` (frontend) "the Scenery table > draws Open only on a drawn drape…": the second write not yet sent when asserted | session 3 | Seen locally: PatchSheet's swatch case 4 of 4 runs of the file on 500dc85 (2026-10-23, macOS), AppliedTables every run of the file on b6964df and `claude/terminology-s3` (2026-10-23); PatchSheet passed in that commit's CI run, AppliedTables alone and in a full `npm run check`. The Gel case was never seen failing; it makes the same two commits, and the forcing below found it with the other two. Traced: no popover was left open, and nothing a case leaves behind reaches the next. `useSheet` sends every commit from a cell's editor through `useLivePush` with a 33 ms floor, so a second commit within 33 ms of the first is held on a timer and lands when the floor lifts. Each case makes two commits and asserted the second one synchronously, which holds only on a machine slow enough to take 33 ms between them. That the Mac running PatchSheet's file was fast enough to fail, and CI and a full run were not, is inferred rather than measured, and so is why the swatch case passed alone there (a cold first case is slower). The writes were never lost, so the tests were wrong (D3): each asserts its second write through `waitFor`. Freezing `Date.now` for `useLivePush` alone forces it: the three cases failed every run on the base, and nothing else in the frontend suite failed |
| `RigSafetyRoutesTest` "make rig safe that cannot turn every lamp off blacks out but is not ready", a bare `AssertionError` | session 2 | Seen on #253's CI run 39954841494 (ab01733, 2026-10-23), 1 of 3796 tests. Two causes, both traced, either enough to fail it. The test held mac2 busy with a 2 s reset and needed the rig-safe POST to reach mac2 inside those 2 s; it now holds mac2 until teardown. And the snapshot it read could be torn, as in the row below: one with the run finished but the blackout not yet set fails `assertTrue(after.blackout)` |
| `RigSafetyRoutesTest` "undo strikes the lamps it turned off once their restrike time is up, then releases the blackout", `only the selection's lamp expected:<[mac1]> but was:<[]>` | session 2 | Seen locally in a full `./gradlew test` on `claude/terminology-s4` (2026-10-23). Traced, a code race (D3): `BulkCommandRun.execute()` published the run finished before `RigSafetyService` had acted on its end (the blackout, *Undo*'s lamps, `notOff`), so every window could see a finished *Make rig safe* with nothing to undo. A run now reads finished only once its end has been acted on. "a run is not finished until its end has been acted on" forces the window: it failed 5 of 5 runs on main |
| `StageRenderJob.test.tsx`, `BuskingView.test.tsx` and `store/cues.test.tsx` (frontend), an unhandled `ReferenceError: cancelAnimationFrame is not defined` after a file's tests pass, or `Hook timed out in 10000ms` on `test/setup.ts`'s closing frame wait | session 1 | Seen locally, each passing alone: `StageRenderJob` 1 of 2 runs of `npm run check:quick` on `claude/fixture-colours` (2026-10-19) and its hook timeout in 1 full `npm run check` on `claude/fx-editor-s5` (2026-10-25); `BuskingView` 1 of 1 `check:quick` on `claude/fx-editor-s4` (2026-10-24); `store/cues` 1 full `npm run check` on `claude/fx-editor-followups-s2` (2026-10-26). Traced: RTK Query's subscription middleware dispatches an auto-batched `subscriptionsUpdated` from a 500 ms timer after a subscription changes, and `resetApiState` does not cancel it, so a file's last render can notify after setup's one-frame wait. Batched on a frame, RTK's 100 ms fallback timer then outlived jsdom and called the deleted `cancelAnimationFrame`. The hook timeout was not load: a batched dispatch under fake timers (`StageRenderJob`'s) started jsdom's frame interval on the fake clock, so after `useRealTimers` no frame came for the rest of the file. Every store a test builds now batches to the end of the tick (`setup.ts` wraps `configureStore`) and the frame wait is gone; `storeBatching.test.tsx` forces both, failing 4 of 4 cases on main |
| `FxApplyOrderKeptTest` and `SameTypeFxWriteBackTest`, any case that awaits the dimmer after its FX come off (`clearStage`, a Look pressed off) | 48eb0ea | Traced: a removal reset what it uncovered without `passLock`, so a compose pass that had read the old FX list committed the removed FX's frame over the reset, and with nothing left running no later pass painted it out. After its commit a pass now resets what the FX in its list that are no longer in the engine leave uncovered; `FxRemovalRaceTest` forces the interleavings. Seen on `claude/eager-archimedes-ka6utl` and main's 5ee8331 (`FxApplyOrderKeptTest` alone, 2 of 10 runs); 10 of 10 runs of both passed after the fix |
| `CueSpeedMastersTest` "GO, GO TO, GO BACK and auto-advance each set the cue's masters, and a tap wins until the next cue" | a3949db | Traced: `activateEntry` sets the cue's tempo before the stack's active cue moves, so waiting on the BPM could end before the GO landed; the test now waits on the active cue |
| `ProgrammerDetachTest` "detach keeps the layer's effects running as Local effects" | 7a9c7cd | Traced: a running Pulse moved hex-1's dimmer channel between the test's two reads of hex-1's channels, whatever Detach did. The comparison now leaves out the channel the Pulse drives, found from the dimmer attribute (`DmxSlider.channelNo`), and the FX is asserted on its own. Seen on `main`'s CI (run 401, 1933e64), both attempts of #183's run 402 and 2 of 10 local runs; 20 of 20 passed after the fix |
| `StackTimeline.editing.test.tsx` (frontend) "one cell > a put-back toast carries no Undo", and the two ⌘Z tests beside it | d6d620f | Traced: ⌘Z undoes only while `canUndo`, which the press sets when its answer comes back, and the tests pressed ⌘Z as soon as the edit was sent. Seen locally on `claude/terminology-s4` and on #261's CI (frontend shard 1); with answers delayed 50 ms all three failed every time. They now wait for the press's toast, called once the Undo step is recorded. The three tests went with `canUndo` and the Timeline's own Undo (timeline-rig plan session 5), whose ⌘Z and toast *Undo* are now the History's |

## 5. Implementation: sessions

Each session is one PR, run by `/next-session`, which cuts the branch, records the previous
session's PR and head SHA in the table below, and hands the session to `/verified-ship`. A session
ends with:

- its checks green (root `CLAUDE.md` §"Pre-commit checks");
- D5's 20 runs recorded under its section;
- its rows moved to §4 with *Fixed in* `session N`, or left open with what it learnt (D2);
- its row in the table below marked *in review*.

A session's PR is titled *Flaky tests: session N — title*.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | The jsdom teardown frame | merged | `claude/flaky-tests-s1` | [#298](https://github.com/cjcormack/lighting7/pull/298) | c29dd54 |
| 2 | Rig safety's timing | merged | `claude/flaky-tests-s2` | [#300](https://github.com/cjcormack/lighting7/pull/300) | 9dc4e15 |
| 3 | The sheet's commit floor | merged | `claude/flaky-tests-s3` | [#301](https://github.com/cjcormack/lighting7/pull/301) | 5194d0d |
| 4 | Timeouts under load | merged | `claude/flaky-tests-s4` | [#303](https://github.com/cjcormack/lighting7/pull/303) | f932c5d |
| 5 | The ledger after the clock moves | merged | `claude/flaky-tests-s5` | [#308](https://github.com/cjcormack/lighting7/pull/308) | 5ff756b |
| 6 | A socket's own broadcast | merged | `claude/elegant-bell-n17686` | [#378](https://github.com/cjcormack/lighting7/pull/378) | 17255d0 |
| 7 | A placement read before the hang | merged | `claude/ecstatic-johnson-ddpl90` | [#494](https://github.com/cjcormack/lighting7/pull/494) | e8aaecb |
| 8 | A sync tick after its desk has gone | merged | `claude/amazing-cray-qjq75j` | [#497](https://github.com/cjcormack/lighting7/pull/497) | 42f4b39 |
| 9 | An Own tempo read while it runs | merged | `claude/sleepy-goldberg-gxtt4d` | [#499](https://github.com/cjcormack/lighting7/pull/499) | 3141826 |
| 10 | A serial lane the whole JVM shares | merged | `claude/loving-sagan-ni8yh2` | [#502](https://github.com/cjcormack/lighting7/pull/502) | 44972e0 |
| 11 | A close the handler cut short | merged | `claude/keen-lamport-2iwh0v` | [#503](https://github.com/cjcormack/lighting7/pull/503) | b20c1f6 |
| 12 | One baseline for a busy machine | merged | `claude/zen-planck-ldt4a8` | [#590](https://github.com/cjcormack/lighting7/pull/590) | 8e2f4d4 |
| 13 | A fade the test has to outrun | merged | `claude/happy-clarke-g4rxba` | [#592](https://github.com/cjcormack/lighting7/pull/592) | 9cdda1e |
| 14 | A clock that runs on while the test works | merged | `claude/busy-pasteur-0qoz7x` | [#594](https://github.com/cjcormack/lighting7/pull/594) | 17cba67 |
| 15 | A span any thread can join | merged | `claude/nifty-mccarthy-prngml` | [#597](https://github.com/cjcormack/lighting7/pull/597) | fa61653 |
| 16 | A channel still open when its server stops | merged | `claude/ecstatic-hypatia-qgqgz2` | [#601](https://github.com/cjcormack/lighting7/pull/601) | 69fa300 |
| 17 | Lane work that outlives its test | in review | `claude/stoic-lovelace-bqpq4h` | | |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next. Whoever merges the last session fills in that session's own.

### Session 1 — The jsdom teardown frame

Rows: `StageRenderJob.test.tsx`, `BuskingView.test.tsx`, `store/cues.test.tsx`. All three have one
signature: `ReferenceError: cancelAnimationFrame is not defined` after a file's tests pass, or the
closing frame wait timing out.

- **What is there.** `frontend/src/test/setup.ts`'s `afterAll` waits one animation frame before a
  jsdom file's environment goes, so that RTK's auto-batch (a `requestAnimationFrame` raced against a
  100 ms timer) settles first. Its module comment gives the reasoning. That wait is not enough:
  either a dispatch lands after it, or the frame never comes under load and the hook times out
  (10 s).
- **Reproduce (D2).** Find the dispatch that queues the late notification, by logging the store's
  last dispatch per file or by delaying jsdom's frame in a copy of the setup. A test that forces it
  should fail on `main`.
- **Fix in one place, not per file.** Candidates to weigh, not a prescription: giving every test
  store an auto-batch that needs no frame (RTK's `autoBatchEnhancer({ type: 'tick' })` or
  `'timer'`); keeping a reference to `cancelAnimationFrame` past teardown; or waiting in `afterAll`
  for the store to be idle rather than for one frame. Whichever you pick must not change the app's
  production store. If it touches how the store batches, check that no test relies on frame timing.
- **Recipe for D5.** `npm run check` while `./gradlew test` runs beside it, 20 times, with none of
  the three files failing. If that is too slow, run the three files in a loop under the same load.
- **Docs.** Update `setup.ts`'s module comment to describe what the fix does now.
- **Result (2026-10-26, Linux cloud container, 4 cores).** The late dispatch is RTK Query's
  `subscriptionsUpdated`, from a 500 ms timer `resetApiState` does not cancel, seen queued after
  setup's frame wait by logging RTK's 100 ms timers. The hook timeout is not load: under fake
  timers the auto-batch's frame starts jsdom's frame interval on the fake clock, and after
  `useRealTimers` no frame comes. The plan's first candidate is the fix: `setup.ts` wraps
  `configureStore` so every store a test builds batches with `{ type: 'tick' }`, and the frame
  wait is gone. `storeBatching.test.tsx` forces both signatures on the app store and on a store a
  test builds: 4 of 4 cases fail on main, the last with `Hook timed out in 10000ms`, and with
  batching off the end-of-tick case fails. The full frontend suite passed with the fix (522 files,
  6281 tests), so no test relied on frame timing.
- **D5.** The three files in a loop under an 8-process CPU soak (load 10 to 21): on main 1 of 20
  runs failed (`StageRenderJob`'s hook timeout); with the fix, plus `storeBatching.test.tsx`, 0 of
  20 failed (load 6 to 17). `./gradlew test` was not run beside it; the soak stood in for it.

### Session 2 — Rig safety's timing

Rows: both `RigSafetyRoutesTest` rows.

- **"cannot turn every lamp off".** The test makes mac2 busy with a 2 s hold and relies on wall time
  for the rig-safe POST to land inside it. Hold mac2 deterministically instead: a hold that ends
  only when the test lets it go, through a seam on `CommandOutput` if none exists. Then mac2 is busy
  whatever the runner's speed. Check the class's other `holdMsFor = { 2_000 }` cases (the bulk run
  refused per unit, undo refused in flight) for the same pattern, and fix them the same way.
- **"undo strikes the lamps".** Trace `state/RigSafetyService.kt`: can a `rigSafety.state` with
  `run.finished` be published before `undo` is filled in? If so, this is D3's code case. A client
  would see the same torn snapshot, so the service publishes both in one update. If not, find what
  empties `undo` and record it.
- **Recipe for D5.** The class 20 times under a full `./gradlew test` or a CPU soak, plus whatever
  forcing test the trace yields.
- **Docs.** `docs/fixtures-engineering.md` §"Bulk commands and Make rig safe", if the service's
  publish order changes.
- **Result (2026-10-26, Linux cloud container, 4 cores).** Both rows are fixed, and the second is
  D3's code case. `BulkCommandRun.execute()`'s `finally` publishes the run with `finished` set, and
  only then does `RigSafetyService.begin` run its end: the blackout, *Undo*'s lamps, `notOff`. So a
  `rigSafety.state` with the run finished and those empty reached every window, and the frontend
  re-enabled *Undo* and *Release* while the server still refused them `COMMAND_RUN_BUSY`.
  `RigSafetyService.publish` now reports a run finished only once `active` no longer names it, which
  `begin` clears after the end has been acted on. The torn snapshot fails the first row as well: its
  first assertion is the blackout. Its 2 s hold was the plan's suspicion too. The class's three
  2 s holds (that row's, the per-unit refusal's, and undo refused in flight) are now held until
  teardown, which ends them. `holdMsFor` was seam enough, so `CommandOutput` gained none. The new
  "a run is not finished until its end has been acted on" reads the published snapshot from inside the
  window, through an Unconfined collector on `safeBlackout`. On main it failed 5 of 5 runs
  (`finished=true`, `undo=[]`, `blackout=false`). *Cancel* now follows the same rule: a run the frame
  still shows in flight answers 204 rather than 409 `COMMAND_NO_RUN`, and stops nothing once its
  last hold has ended.
- **D5.** The class, including the new test, 20 times under an 8-process CPU soak (load 2 to 11):
  20 of 20 passed. A full `./gradlew test` was not run beside it; the soak stood in for it.

### Session 3 — The sheet's commit floor

Rows: `PatchSheet.test.tsx` and `AppliedTables.test.tsx`. Both pass alone and fail after a sibling
case.

- **Reproduce.** Run each failing case alone, then after each earlier case in its `describe` (`-t`
  with a pattern matching both), to name the case that breaks it. Then find what that case leaves
  behind: an open Radix popover portal, a stub's call history, a module-level store, focus. Setup's
  `afterEach(cleanup)` unmounts renders, and `resetPointerFocus` resets one module's record. Check
  what neither reaches.
- **Fix the leak where it lives.** If it is a component holding state past unmount, that is D3's
  code case. If the tests share a stub or a store between cases, reset it per case. If the leak can
  bite any jsdom file, fix it in `setup.ts`.
- **Why CI passes PatchSheet** is worth one look (Linux and macOS jsdom timing, or the shard's
  ordering), but not a blocker.
- **Recipe for D5.** Each file 20 times on macOS and on Linux, or in whichever environments the
  session has.
- **Result (2026-10-26, Linux cloud container, 4 cores).** The plan's reading was wrong: nothing a
  case leaves behind reaches the next. Neither row reproduced here as found, on Node 22, 24 or 26,
  on this branch, on 500dc85 or on b6964df. A Vitest setup file that froze `Date.now` made both fail
  with their recorded assertions, AppliedTables' case run alone as well as in its file, and the Gel
  case's second half with them, though it was never seen failing. Why the swatch case passed alone
  on the Mac and failed after the Gel case is not shown; a cold first case taking longer than 33 ms
  between its commits would explain it. Logging that clock's callers led to `useSheet`'s commit
  path: every commit from a cell's editor (not a key typed over the marquee) goes through
  `useLivePush` at `COMMIT_INTERVAL_MS` (33 ms), and a commit inside the floor of the last send, for
  the same cell or another, waits on a timer and lands when it lifts, as `useSheet.test.ts` pins.
  Each case made two commits and checked the second at once, so it passed only where 33 ms went by
  between them. On the rig the write lands 33 ms late at most, so D3 puts the fault in the tests,
  and each now asserts its second write through `waitFor`. The forcing recipe is a setup file that
  freezes `Date.now` only when `useLivePush` is on the stack: on the base each file failed 5 of 5
  runs, and the whole frontend suite under it (522 files, 6281 tests) failed only these three cases.
  Frontend `CLAUDE.md`'s note on the sheet's throttle says to assert a second commit through
  `waitFor`. Why CI passed is inferred, not measured: its shared runner, like this container, takes
  longer than 33 ms between the two commits.
- **D5.** With `useLivePush`'s clock frozen, each file passed 20 of 20 runs; without it, each passed
  20 of 20.

### Session 4 — Timeouts under load

Rows: `ProjectActionPlaces.test.tsx` and `errorToastMiddleware.test.ts`.

- **Measure first.** Time each test alone and beside `./gradlew test` to find where the time goes:
  transform and import, render, or waiting.
- **`errorToastMiddleware`** imports about 35 store modules cold. That is D4's fixed, large work, so
  a raised timeout at the site, with its measurement, is acceptable. Cutting the imports (only the
  endpoints the test names, or the endpoint list read without loading each slice) is better if it
  keeps what the test proves.
- **`ProjectActionPlaces`** renders three menus in one case. Split it, or find the render that is
  slow under load. A raised timeout is not the fix here (D4).
- **Recipe for D5.** `npm run check` beside `./gradlew test`, 20 times, or the two files in a loop
  under the same load.
- **Result (2026-10-26, Linux cloud container, 4 cores).** Both rows are fixed, by cutting the work;
  no timeout was raised. Under an 8-process CPU soak (load around 12) the whole frontend suite passed
  once, with `errorToastMiddleware`'s test at 1.7 s and `ProjectActionPlaces`' first two cases at
  2.7 s and 1.6 s, so the recipe below pins the load instead: the two files run on one core beside
  busy loops pinned to it. Beside four loops `ProjectActionPlaces` timed out 2 of 2; beside six both
  timed out 5 of 5. The plan was wrong about `errorToastMiddleware` in one respect: its time was not
  the 33 modules' transform but two graphs they pull in, the navigation tree through `oauthGithub` and
  the app store through `cues`, so cutting the imports was possible without weakening the test. A
  scan of `src/store/*.ts` for `name: build.query|mutation` declarations matched `restApi.endpoints`
  with every store module loaded, 315 names each, so the test now reads the source; a renamed entry
  still fails it. `ProjectActionPlaces` was render time, not waiting: every case is synchronous. The
  case that timed out under the recipe was the file's first, which pays the cold first render of
  each surface; the row's *behind its venue* case is the second, on the same three renders. Each case
  is now three tests, one render each, against the set that place must offer, written out as the two
  venue cases already were. The slowest test in the file alone is now 0.37 s, the first.
  `saveStatusSlice.test.ts`'s "only names endpoints that actually exist" imports the same way and
  took 1.6 s under the soak; it has not been seen failing, so it is left as it is (§7), and the same
  source read would fix it.
- **D5.** The two files pinned to one core beside six busy loops: on main both timed out in 5 of 5
  runs; with the fix, 20 of 20 passed. The slowest test in `errorToastMiddleware.test.ts` took 28 to
  54 ms. In `ProjectActionPlaces.test.tsx` the slowest was always the first, at 3.2 to 4.4 s (3.7 s
  on average), against 7.5 to 8.5 s for the old first case. Under this load the file's cold first
  render, which every jsdom file pays, is most of the 5 s, and splitting cannot cut it. `./gradlew
  test` was not run beside it; the pinned loops stood in for it.

### Session 5 — The ledger after the clock moves

Rows: the `RigSafetyRoutesTest` cool-down row. It is one test; "each lamp still says when its mains
can be cut" is its assertion message, not a second case.

- **What is there (read, not reproduced).** `CommandOutput.finish` completes a hold's `done` and
  only then calls `onEnded`, the hook through which `RigSafetyService.commandEnded` writes a
  lamp-off into the restrike ledger (`lampOffs`) at `clock()`. The bulk run waits on `done`, so
  *Make rig safe*'s end, which sets `coolUntilMs` from `now + coolDownMs`, can run before the
  ledger has a lamp's row, and the test's `awaitSnapshot("cooling")` can return then. The test then
  moves the clock to `t0 + 240_000`. A ledger write after that records `offAtMs = t0 + 240_000`, so
  that lamp's `coolRemainingMs` is 600 000 rather than 360 000, and the case's last
  `again.lampsOff.all { it.offAtMs == t0 }` would fail the same way. `makeSafe` already allows for
  the lag ("This run's lamp-offs may end before the ledger hears of them"); the test does not.
- **Reproduce (D2).** A delay between `done.complete` and `onEnded`, injected while diagnosing,
  should fail the case on every run. If it does not, the trace is wrong: record what was tried in
  the row and look again. Then write a forcing test that holds the ledger write back through a seam,
  as session 2's test did with `safeBlackout`, and check that it fails on `main`.
- **Code or test (D3).** Decide whether a window can meet the gap. `rigSafety.state` can carry a
  finished, cooling *Make rig safe* with a lamp missing from `lampsOff`, and the Rig safety panel's
  per-lamp countdown reads `lampsOff`. If that frame reaches a client, this is D3's code case, as
  session 2's was. One fix is for the ledger to hear of a hold's end before `done` completes; only
  `Show` wires `onEnded`, but check what else awaits `done`. Another is for the run's end to wait for
  the ledger. If only a test can see the gap, because only a test jumps the clock, fix the test: wait
  until the ledger holds both lamps before moving `rig.clock`. Either way, check the class's other
  cases that move `rig.clock` after an await ("made safe, the rig is cooling…", "undo strikes the
  lamps…", "a strike inside a lamp's restrike time…") for the same gap.
- **Tests.** The class and the `routes` package locally; the full suite is CI's.
- **Recipe for D5.** The class 20 times under an 8-process CPU soak, plus the forcing test, and the
  `routes` package run that failed it if the time allows.
- **Docs.** `docs/fixtures-engineering.md` §"Bulk commands and Make rig safe", if the ledger's order
  changes.
- **Result (2026-10-27, Linux cloud container, 4 cores).** The trace held, and it is D3's code case.
  A 300 ms sleep between `done.complete` and `onEnded` failed 4 of the class's 15 cases on main. This
  row's case was one of them. With both ledger writes late, `lampsOff` was still empty when "each
  lamp still says…" ran, so that check passed vacuously and the case failed on the next assertion,
  "the lamps were already off and cooling" (`t0 + 840 000` for `t0 + 600 000`). The row's failure,
  at "each lamp still says…", needs one write late and one in time. Of the three cases the section
  guessed, only "a strike inside a lamp's restrike time waits…" failed; "made safe, the rig is
  cooling…" and "undo strikes the lamps…" did not. Two it did not guess failed too: "make rig safe
  lamps off every lamped unit…" (`lampsOff` empty) and "a selection's run is ready when the lamps
  outside it are already off…". That case and the strike case each waited out their 5 s, since the
  ledger did not yet hold the lamps the run reads. A client meets the same gap: a `rigSafety.state` with *Make rig safe*
  finished could miss a lamp from `lampsOff`, and the single command's answer could come back before
  the ledger knew of it. `CommandOutput` now calls `onEnded` before it completes `done`, on all three
  ways a hold ends, so anything that awaits a hold sees the ledger that follows it. `makeSafe` still
  counts this run's lamps from its end as well, and its comment now says that this covers a lamp the
  ledger missed. "a run is not finished until the restrike ledger holds its lamps" forces the gap by
  slowing the ledger's clock read while `commandEnded` is on the stack, and fails 5 of 5 runs on
  main.
- **D5.** The class, including the new test, 20 times under an 8-process CPU soak (load 4 to 11):
  20 of 20 passed. The `routes` package run that first failed it was not repeated under load; the
  soak stood in for it.

### Session 6 — A socket's own broadcast

Rows: the `WindowsSocketTest` viewOptions row.

- **What is there (read, not reproduced).** `setupWindowsSubscriptions` subscribes to two flows:
  the registry's `windows` `StateFlow`, which is the connect snapshot, and its `commands`, a
  replay-0 `SharedFlow`. `SocketScope.subscribe` starts each collector with `launchIn(session)`,
  which only schedules it. In the failing case, screen 2 sends `windows.viewOptions` as soon as its
  snapshot arrives, then waits for the echo of its own command. If its `commands` collector has not
  subscribed by the time the command is broadcast, nothing is replayed, and the wait runs into the
  60 s rule. The class's other command cases first wait for their announce to come back, which
  gives the collector time to start.
- **Reproduce (D2).** Delay the `commands` collector's start while diagnosing, and expect the case
  to time out at the 60 s rule. Then write a forcing test that emits on a replay-0 flow as soon as
  `subscribe` returns, and check that it fails on `main`.
- **Code or test (D3).** A client meets the same gap: a window that has just connected can miss a
  command aimed at it or its own echo. So can any replay-0 broadcast a socket subscribes to
  (`effects.fired`, a session revocation). So this is the code's to fix, in `subscribe`, not in the
  test.
- **Tests.** The class, the forcing test and, since `subscribe` carries every socket family, the
  full backend suite locally.
- **Recipe for D5.** The class and the forcing test 20 times under an 8-process CPU soak.
- **Docs.** `docs/websocket-engineering.md`, beside the rule for `subscribeShow`.
- **Result (2026-11-07, Linux cloud container, 4 cores).** The trace held, and it is D3's code case.
  With the `commands` collector's start delayed 500 ms, the row's case timed out at the 60 s rule, as
  on CI. So did "show, rename, fullscreen and follow are rebroadcast…" and "a follow aimed at a
  disconnected window…": their announce round trip is shorter than the delay. `subscribe` now
  launches its collector with `CoroutineStart.UNDISPATCHED`, so the collector runs in `subscribe`
  up to its first suspension, which for a hot flow is after it has subscribed. That covers every
  replay-0 family subscribed through `subscribe` at once. A `StateFlow`'s current value is now sent
  from setup itself. `subscribeShow` keeps its gap, because its buffer starts the upstream in a
  coroutine of its own. A socket that sets a tempo straight after connecting could still miss its
  own `speedMasters.changed`. Nothing has been seen failing that way, so it is left as it is. The
  forcing test, `SocketScopeSubscribeTest`, gives the scope a dispatcher that runs nothing until
  the test drains it, so a dispatched start cannot win by luck. It then counts the flow's
  subscribers as soon as `subscribe` returns, and emits once. With main's start it failed 5 of 5
  runs (`subscribers 0, received nothing`). The full backend suite passed with the fix
  (4626 tests).
- **D5.** The class and the forcing test, 20 times under an 8-process CPU soak (load 6 to 14):
  20 of 20 passed. The old code was not run under the soak; the forcing test stands in for it.

### Session 7 — A placement read before the hang

Rows: the `McpFxHeadAimTest` re-hang row.

- **What is there (read, not reproduced).** Line 127 is the first `assertNotNull(head.aimAt(…))`,
  before the re-hang. `FxHead.aimAt` answers null when `HeadAimer` finds no rig, no placement, or a
  placement with no `world`. `RigPlacements` reads every placement again on its `rig-placements`
  worker whenever the register changes, and `seed()` reloads the register four times:
  after each `seedFixture`, after `seedGroup` and after the hang. A read queued by an early reload
  can run before `place()` commits and store a placement for `spot-fine` with `world = null`.
  `seed()`'s `awaitPlaced("spot-fine") { it != null }` accepts that placement, so it hardly waits,
  and the case aims before the read after the hang has landed. The same holds for the other case;
  which of the two loses depends on when the early read runs.
- **Reproduce (D2).** Inject a sleep between the worker's read and its store, so that a read taken
  before the hang is stored late. If the trace is right, a case fails at `aimAt`.
- **Code or test (D3).** On the rig the worker lags a patch change by one read, and an FX tick a
  moment later aims from the new placements, so the code does what it says. The test is wrong to
  accept a placement read before the hang: fix `seed()`'s wait.
- **Tests.** The class and the `mcp` package locally; the full suite is CI's.
- **Recipe for D5.** The class 20 times under an 8-process CPU soak.
- **Result (2026-11-30, Linux cloud container, 4 cores).** The trace held, and the fault is the
  test's. With a 300 ms sleep injected between the worker's read and its store, "aimAt lands the
  bytes aim_fixtures writes" failed 3 of 3 runs at `assertNotNull(…, "spot-fine")`; the re-hang
  case passed under that delay, so which case loses depends on when the early read runs. `seed()`
  now waits until both heads' placements have a `world`. One run straight after the edit, with the
  sleep still in, failed the same way; it was not explained, and no second race was found (a stale
  build is the likeliest reading).
- **D5.** With the sleep in, the class 20 consecutive times under an 8-process CPU soak (load 4.6
  to 10.5): 20 of 20 passed. With the sleep removed, the class 20 times under the same soak (load 9
  to 11.5): 20 of 20 passed.

### Session 8 — A sync tick after its desk has gone

Rows: the five `kotlinx.coroutines.test.UncaughtExceptionsBeforeTest` rows (`BrowserTunnelTest`,
`InstallCloudRoutesTest`, `FixtureColoursTest`, `TelemetryTest`, `McpRenderViewTest`). Each victim
is the next `runTest` in its fork after an earlier test leaked an exception into the global
coroutine handler, so the five are one culprit until shown otherwise.

- **What is there.** `TelemetryTest`'s third sighting printed the leak (`tasks.test`'s `Leaked into
  …`, from #491): an `ExposedSQLException`, *HikariDataSource (HikariPool-1124) has been closed*,
  thrown by `SyncLogger.write` from `AutoSyncScheduler.classifyTick`'s `catch (t: Throwable)`, in
  the coroutine `launchLoopFor` starts. Read from that trace and the code, not reproduced:
  `State.shutdown` calls `autoSyncScheduler.stop()`, which only cancels the scheduler's scope, and
  closes the pool at its end. A tick blocked in JDBC or JGit on `Dispatchers.IO` does not see the
  cancel, so it runs on, fails against the closed pool, and its catch-all then calls
  `syncLogger.error`, which throws out of the catch. The scope is a bare `SupervisorJob` with no
  handler, so the exception reaches the global handler, where `kotlinx-coroutines-test` keeps it
  for the next `runTest`. A loop's first tick waits a full interval (at least `MIN_INTERVAL_MS`,
  60 s) unless a cloud's `sync.changed` nudges it, so the desks most likely to tick under test are
  route-test desks with a cloud channel and an imported or moved project (`CloudSyncImporter`,
  `CloudMove` and the `cloudSync` routes call `reschedule`). Which test it was is not known.
  A tick that runs past `stop()` is also what a desk quitting from its menu can meet, so this is
  probably a code race (D3), not only the tests'.
- **Reproduce (D2).** Hold a tick inside `engine.runSync` (a fake engine or a latch), call
  `State.shutdown()`, then release it: with the trace right, the loop's exception reaches the
  global handler (`Thread.setDefaultUncaughtExceptionHandler`, or a `runTest` straight after, which
  fails with `UncaughtExceptionsBeforeTest`). That test should fail on `main`.
- **Code or test (D3).** If the reproduction holds, fix the code: no tick may outlive `stop()` into
  a closed pool (for example, `stop()` waits a bounded time for in-flight ticks before `shutdown`
  goes on to close the pool), and a failure of the loop's own logging must not escape the loop.
  Choosing between those, or both, is the session's; a wall-clock wait in a test is not the fix.
- **Tests.** The `sync` package, and the `cloud`, `routes` and `telemetry` packages that call into
  it or were victims; the full suite is CI's.
- **Recipe for D5.** The reproducing test 20 times under an 8-process CPU soak. The five victims
  never failed often enough to loop on their own; if the session finds another leaker on the way,
  it says so here and leaves the rows open (D2).
- **Result (2026-11-30, Linux cloud container, 4 cores).** The trace held, and the race is the
  code's. `AutoSyncScheduler` takes two defaulted constructor seams, its `scope` and the tick's
  `runSync`, so `AutoSyncSchedulerShutdownTest` can hold a tick inside a blocking call, call
  `stop()` and then `State.shutdown()` in `State`'s own order, release it, and catch whatever leaks
  with its scope's handler. With the loop as on main it failed 5 of 5 runs, each with *HikariDataSource
  … has been closed* from the catch-all's `syncLogger.error`. The loop now ends quietly on whatever
  its last tick throws once it has been stopped, and its own activity rows (the catch-all's
  `RUN_FAILED`, the blocked transition's row and `AUTO_SYNC_RECOVERED`) are written so that a failed
  write is logged rather than thrown, so a running loop outlives a row it cannot write; anything else
  a running loop throws still escapes as before. The second case of the same test holds that with a
  trigger refusing every activity row, and fails without it. The tests
  that most likely leaked it, read rather than reproduced: `CloudRepoSyncTest`'s nudge case calls
  `scheduler.nudge` twice after spacing its clock, and each wakes its show's loop into a real sync,
  which `stop()` in its `finally` cannot end before `@After` shuts the desk down. `stop()` does not
  wait for a tick in flight: a tick can be a network push to a hung cloud, and shutdown must not
  wait on the cloud. Only `TelemetryTest`'s row moved to §4: the other four printed no leak, so they
  stay open with that said. Found on the way and left for a followup: a tick whose blocking
  call fails after its loop was cancelled can still write a false `RUN_FAILED` row from the catch-all, and a failure
  that is not a `SyncException` writes two (`RemoteSyncEngine.withProjectLock`'s and the
  catch-all's, whose comment that nothing else writes one is stale).
- **D5.** With the fix, the new test 20 consecutive times under a CPU soak of 16 busy loops (load
  6.1 to 9.7): 20 of 20 passed. On main's loop it fails every run, unloaded, so the soak only shows
  the fix holds under load.

### Session 9 — An Own tempo read while it runs

Rows: the `FxOwnTempoTimingTest` row.

- **What is there (traced while drafting).** The case adds a Wave on Own tempo 100, sets the running
  instance's `accumulatedScaledMs` to 1234.5, sends a REST update to Own tempo 132 and asserts the
  accumulator is still 1234.5. The FX engine runs in route tests (`Show` starts it): its wall-clock
  ticker wakes a pass every 20 ms (`WALL_CLOCK_INTERVAL_MS`), and while any wall-clock effect is
  running each pass calls `advanceWallClock`, adding the time since the last pass at the effect's
  `ownTempoScale` (`FxEngine.kt`, the `wallClockRunning` loop). So the case holds only while the
  update's round trip fits inside one pass, which the in-process `testApplication` client usually
  manages. With `Thread.sleep(200)` injected after the write, the case failed its first run:
  `expected:<1234.5> but was:<1574.4999999999995>`.
- **Reproduce (D2).** That injected sleep, while diagnosing: the case fails every run.
- **Code or test (D3).** The test's. A running effect's accumulator is meant to advance between the
  write and the read, on the rig as here. What the case proves is that a new Own tempo neither
  resets the accumulator, rescales it nor swaps the instance, so it can assert exactly that,
  independent of how many passes ran. Two ways: hold the engine's passes across the write and the
  read, if a seam exists or is cheap to add, or set the accumulator far from anything a reset or a
  rescale by 132/100 or 100/132 could produce and assert it lies at or above the written value and
  well below the rescaled one. A wall-clock wait is not the fix.
- **Siblings.** The other tests that set `accumulatedScaledMs` (`FxAmountDirectionRunsTest`,
  `FxStartTest`, `FxSpeedPhaseTest`, `FxSplitTest`) were not read for the same gap. Check whether
  any of them sets it on an effect in a running engine and then reads it back.
- **Tests.** The class, and the `routes` and `fx` packages locally; the full suite is CI's.
- **Recipe for D5.** The class 20 times under an 8-process CPU soak, and the case 20 times with the
  200 ms sleep injected.
- **Docs.** `testing-engineering.md` §"Tests that assert real elapsed time", whose paragraph on FX
  running on the live clock names `ProgrammerDetachTest`, if this case's lesson belongs beside it.
- **Result (2026-12-01, Linux cloud container, 4 cores).** The trace held, and the fault is the
  test's. The engine has no seam to hold its passes, and adding one to production code for a test
  was not worth it; pausing the effect would stop the advance only because it was the one wall-clock
  effect running, and would exercise the update on a paused effect. So the case writes 1 000 000 and
  asserts the accumulator lies at or above it and below 1 100 000. The write races a pass's
  non-atomic `accumulatedScaledMs += …`: a pass that read the old value stores over it, so the case
  rewrites it until a read shows a pass has advanced it, after which, passes being serial under
  `passLock`, no stale store is pending. Then the band: a reset, or a rescale by 132/100
  (1 320 000) or 100/132 (about 757 600), falls outside, and reaching the top would take about 45 s
  of advance at the new tempo, inside a class whose rule is 60 s. `assertSame` still proves the
  update did not swap the instance. The four siblings build their own `FxEngine` and never start it,
  so nothing advances their accumulators behind them; none changed. `FxLiveEditRoutesTest` runs the
  engine and asserts `accumulatedScaledMs` exactly, but on beat-timed Waves: a pass advances only
  wall-clock effects' accumulators (`FxEngine.kt`'s `advanceWallClock` loop), so it is safe and
  unchanged. `testing-engineering.md` names
  the case beside `ProgrammerDetachTest`.
- **D5.** With the 200 ms sleep injected after the rewrite loop, the case 20 times: 20 of 20 passed.
  The class 20 times under an 8-process CPU soak (load 6.6 to 10.8): 20 of 20 passed.

### Session 10 — A serial lane the whole JVM shares

Rows: the `SurfaceProgrammerFunctionsTest` row.

- **What is there (read while drafting, not reproduced).** `DefaultSurfaceActions.record` and
  `update` (`midi/SurfaceActions.kt`) each launch their work on `GlobalScope` through
  `onSerialLane`, on `historyDispatcher` (`Dispatchers.IO.limitedParallelism(1)`) under
  `historyMutex`. Both are on the companion object, so every `DefaultSurfaceActions` in the test JVM
  shares one lane: the surface's undo and redo (`launchHistoryMove`), Record and Update, from every
  test class that builds one (`HistoryControlsTest`, the `Surface*Test`s in `midi`, `OscActionsTest`,
  `OscMastersTest`, `OscAddressWarningTest`, `PalettePressLogTest`, `IncludeFromPadRouteTest` among
  them). Nothing joins or cancels a lane job when its test ends, so a job an earlier test queued can
  still be running, or blocked, when this case presses. The case waits for each press with
  `awaitLane`, a 5 s `withTimeout` polling every 10 ms: first for `lastIncludedTarget` to name a cue
  after Record, then for the recorded hex-1 value to change after Update. The report did not say
  which wait timed out. A second way to time out was also read: `onSerialLane` catches and logs
  (`Surface record failed`, `Surface update failed`) any exception the block throws, and a
  `RecordCoreResult` or `UpdateCoreResult` refusal is only logged too, so a press that fails under
  load never reaches either wait's condition and the case reports a timeout rather than the reason.
  Which of the two it was is unknown; CI's log of that run (46517720725), if it still holds the
  test's stdout, would show a `Surface …` warning for the second.
- **Reproduce (D2).** Hold the lane before the case presses: queue a lane job (an undo, or a job
  through an `internal` seam if one is cheap) that blocks longer than 5 s, and the case should time
  out at the first or second `awaitLane`. Separately, a delay or an injected throw inside
  `performProgrammerRecord`/`performProgrammerUpdate` while diagnosing shows how the second way
  reports. Then measure the class beside a package that leaves lane work behind (`history` or `osc`)
  under the CPU soak the earlier sessions used.
- **Code or test (D3).** Decide from what reproduces. If another test's leftover lane work is the
  cause, the fault is the tests' sharing a JVM-wide lane, and the fix is that a test's lane work is
  finished before the next test starts (join the jobs `onSerialLane` and `launchHistoryMove` return,
  or wait for the lane to drain in teardown), not a longer timeout. If the lane being JVM-wide is
  itself wrong for a desk (one `State` per process on the rig, so probably not), say so. If a press
  failed, make the test fail with the press's reason rather than a timeout. A wall-clock wait is not
  the fix (D3).
- **Siblings.** The other classes above that wait on lane work with a fixed timeout may share the
  gap; read them and fix any that do in the same way.
- **Tests.** The class, and the `midi`, `osc` and `history` packages locally; the full suite is
  CI's.
- **Recipe for D5.** The class 20 times under an 8-process CPU soak, and the reproduction 20 times
  with the fix.
- **Docs.** `testing-engineering.md`, if a rule about lane work outliving its test belongs there.
- **Result (2026-12-01, Linux cloud container, 4 cores).** The lane was not the cause; a race in
  `performProgrammerRecord` (`routes/programmerSurface.kt`) was (D3). It set `lastIncludedTarget` and
  then stamped Update's baseline (`recordedValues`) by reading the programmer again. The case's first
  wait ends on the target and moves hex-1 to 30 straight after, so a lane thread descheduled between
  the two lines stamped 30 as recorded; Mode A Update found nothing changed and the second wait
  timed out. With a 200 ms sleep injected between the two lines the case failed 3 of 3 runs with the
  CI signature. On the rig, a fader moved while a Record ran was taken as recorded and the next
  Update skipped it. Now Record, and Record into a Look (`performProgrammerRecordLook`, which stamped
  the same way), read one `ProgrammerSnapshot` (`routes/programmerCapture.kt`) and derive both the
  baseline and what they write from it, so the two always agree; a stage-snapshot Record writes from
  the stage, as before. `RecordBaselineRaceTest` holds the pool's one connection to stop each Record
  at its write after collecting (the Look one is first held in its collection by the patch's lock,
  since it reads the database before collecting), moves the fader, and asserts Update writes the
  moved value; with the baseline stamped late again, both cases fail. Nothing reproduced showed the
  JVM-wide lane holding this case up, so it is unchanged, and no other test waits on
  `lastIncludedTarget` before writing. No doc changed: the lesson is the code's.
- **D5.** With the fix and the 200 ms sleep injected after the target is set, the class and
  `RecordBaselineRaceTest` 20 times under an 8-process CPU soak (load 9.9 to 13.6): 20 of 20 passed.

### Session 11 — A close the handler cut short

Rows: the `RemoteSessionsTest` row.

- **What is there (read while drafting, not reproduced).** `closedOn` (`cloud/RemoteSessionsTest.kt`)
  opens session `SID`, mints `stillInDate`, opens a socket on the public listener, calls
  `fake.revoke(installId, accountId = …)`, and waits 5 s for the socket's close. Then it asserts the
  close was 4401, the session is gone, `stillInDate` is refused `401 TOKEN_REVOKED`, and `SID` cannot
  open again. The row's candidate is already handled: `stillInDate` is minted before the revoke, and
  `Denial.covers` (`cloud/RemoteSessions.kt`) takes `iat <= atSecond`, so a revoke stamped by the
  cloud's clock after it covers it in any second. That guard came with fbcc3a0, before the failing
  commit. What is left is narrower than the row says. JUnit 4's `assertEquals` on two strings
  throws `ComparisonFailure`, not a bare `AssertionError`, so a wrong error *code* is ruled out.
  The bare `AssertionError` at `Assert.java:89` is `fail()`, reached from one of four places: the
  close not 4401 (or null), the session still found, the status not 401, or `SID` opening again.
  The revoke reaches the desk only over the control channel: `FakeCloud.send` writes to whatever
  `sessions[installId]` holds, and this class runs the channel with a 1 s heartbeat and a 2 s
  handshake timeout. A channel that drops and reconnects under load could take the frame on the old
  connection and lose it, so the desk never hears the revoke. Whether a lost revoke surfaces as this
  `AssertionError` or as `withTimeout`'s `TimeoutCancellationException` out of `webSocket { }` is
  unknown; settle it first. The siblings `a revoke naming the session` and `a revoke of everything`
  go through the same channel, and have not been seen failing.
- **Reproduce (D2).** Two candidates, cheapest first. (a) Lose the revoke: drop the channel
  (`fake.dropChannel()`) just before `end()` in a copy of the case, and see which assertion fails and
  with what; if it is not a bare `AssertionError`, this is not the row. (b) Delay the desk's handling
  of the `revoke` (a sleep injected in `RemoteSessions.revoke` while diagnosing) past the 5 s wait,
  and see the same. If neither gives the CI signature, measure the class 20 times under the 8-process
  CPU soak the earlier sessions used, and record what each assertion saw.
- **Code or test (D3).** If the cloud's `revoke` can be lost on a reconnect, decide from the
  protocol whether that is the desk's bug (the cloud re-sends revokes it has not seen acknowledged,
  or the desk asks for them at `hello`; `docs/cloud-protocol.md` says which) or only `FakeCloud`'s
  (it writes to a connection it knows is closing). Fix the side that is wrong, and if it is the
  test's, have `closedOn` send the revoke only on a connection that is online. A longer wait is not
  the fix.
- **Tests.** The class, and the `cloud` package locally; the full suite is CI's.
- **Recipe for D5.** The reproduction 20 times with the fix, and the class 20 times under an
  8-process CPU soak.
- **Docs.** `docs/cloud-engineering.md` or `docs/cloud-protocol.md` if a revoke's delivery changes;
  `testing-engineering.md` only if a rule about `FakeCloud`'s channel belongs there.
- **Result (2026-12-01, Linux cloud container, 4 cores).** Neither candidate was it. A revoke lost to a
  dropped channel, and one sent after 6 s, each fail with `TimeoutCancellationException` from the 5 s
  wait, not an `AssertionError`. The draft was also wrong that a bad code was ruled out: a null
  `code()` against a string is a bare `AssertionError` too. CI's log (the reports could not be fetched)
  shows the error wrapped in another, coroutine stack recovery's copy, so it came from inside
  `testApplication`. A loop of revokes on fresh linked accounts, each socket revoked straight after
  its first frame, under an 8-process CPU soak, found it. Four runs on main (one of 150 revokes, then
  three of 300, the last two with the handler instrumented) closed **1006** in 5 of 1,050 revokes,
  and `assertEquals(4401, 1006)` is the CI signature. The cause is a race in `plugins/Sockets.kt` (D3).
  The remote-session subscriber's `close(4401)` makes Ktor's outgoing processor write the close and
  then cancel the session's outgoing channel. A send the `/api` handler itself is making at that moment
  then throws `CancellationException: Channel was cancelled`. In the trace it was the first warm-up
  `bootProgressState` frame, and a reply to an inbound frame would do the same. Ktor treats a handler
  that throws as failed and drops the raw connection, sometimes before the close frame is written.
  Instrumented, about 1 revoke in 9 had the handler throw, and both 1006s in those runs were among them. On the rig a
  remote client would read an abnormal close, not *session ended*; so would a desk socket closed 4401
  by a revocation. The route body is now `serveApi`, and `webSocket("/api")` returns instead of
  rethrowing a `CancellationException` while its own coroutine is still active and the session's
  `closeReason` is complete, so Ktor's `joinSession` waits for the close to be written. Ktor 3.6.2
  completes `closeReason` in `sendCloseSequence` before its outgoing processor cancels the channel,
  so the check holds in this race. A cancellation of the handler itself (the server stopping), or one
  with no close begun, still propagates. In passing, `serveApi` now runs everything after its
  `SocketScope` exists inside one `try`/`finally`: before, a setup call that threw leaked the
  connection and its broadcast listener, and the FAILED-boot return left the pre-warm-up
  subscriptions running. No forcing test: nothing holds Ktor's raw writer between the close being
  queued and written without a hook in production code, and a loop that loses about 1 close in 200 is a
  weak guard, so the loop stays out of the suite. `websocket-engineering.md` says why the handler never
  ends by throwing; the channel and `FakeCloud` are unchanged.
- **D5.** With the fix, 20 runs under an 8-process CPU soak (load 7.8 to 14.9), each the class's 31 cases
  and the 300-revoke loop: 20 of 20 passed, and all 6,000 revokes closed 4401.

### Session 12 — One baseline for a busy machine

The cause the drafting bullets suspect, load between the baseline and a run, was wrong: it was a GC pause
in the test's own JVM (*Result*).

Rows: the two `OscFloodOutputTimingTest` rows, the `LinkSidecarSafetyTest` row and the
`ArtNetPollerOutputTimingTest` row.

- **What is there (read while drafting, not reproduced).** All four go through
  `testsupport/FadeTiming.kt`. A test takes one `fade()` (or `fadeThrough`) as its baseline, then runs
  the same 3 s fade with its subject running and calls `assertLike(baseline, run, …)`: the run's
  frame count within 5 of the baseline's (`FRAME_MARGIN`), its end within 500 ms, its p99 gap within
  50 ms and its longest gap within 100 ms. `ArtNetController` drops the frames a stall costs rather
  than bursting them, so a stall shows as lost frames, and 5 frames is about 125 ms of stall over the
  whole fade. The three recorded failures are all the frame count (115, 110 and 112 against 121; the
  `ArtNetPollerOutputTimingTest` failure's numbers were not recorded) and all came from runs with
  something else loading the machine: `npm` beside the packages, or the full suite's other fork.
  `CloudOutageOutputTimingTest` and `McpRelayLimitsTest` use the same helper and have not been seen
  failing. The suspected cause is the comparison, not any subject: the baseline is taken once, at the
  start, and load that arrives *between* the baseline and a run costs that run frames on its own. A
  steady load costs the baseline as much as the run, which would explain why the 8-process soak of
  2026-12-01 (the TCP row's *Suspected cause*) never reproduced it; the `LinkSidecarSafetyTest` failure
  was on the *sidecar running* case, which floods nothing, so there the subject cannot have cost the
  frames. Unknown: whether a bursty load of the size the full suite's other fork makes is enough to
  cost 6 to 11 frames, and whether any subject (the allowed OSC flood, which took 3.2 to 3.5 s of CPU
  in the 2026-12-01 measurements, is the heaviest) costs frames by itself on a 4-core machine.
- **Reproduce (D2).** A load that changes between the baseline and the run. Cheapest first: (a) run
  each class beside a bursty load, busy loops on every core switched on for a few seconds and off for a
  few seconds, out of phase with the 3 s fades, and record each assertion's numbers; (b) pin the class
  and the busy loops to the same two cores (`taskset`) to make it worse; (c) as a forcing check while
  diagnosing, start the busy loops in a run's `midway` hook only, which should fail every case. A
  failure under (a) or (b) on the *sidecar running* case, or with the refused senders, shows the
  comparison is at fault; record how often each case fails.
- **Code or test (D3).** If the subject is innocent, the test is wrong about timing: fix
  `FadeTiming`, so all five classes get it, not each test. The fix must measure the machine at the time
  of the run rather than at the start, without retrying (D1) and without widening a margin to swallow
  the load (`testing-engineering.md` §"Tests that assert real elapsed time" forbids tightening them;
  widening one hides the subject's stalls too). One option is to bracket each run with baselines and
  compare it with the worse of the two; another is to measure what the subject cost directly (the
  controller's own late or dropped ticks while the subject runs against those while it does not).
  Whatever is chosen must still fail when the subject does stall the output: a run with a stall
  injected in `midway` (a `Thread.sleep` on the controller's path, or the (c) load pinned to the
  controller's core) must fail `assertLike`. If instead a subject is found to cost frames on its own,
  that is a show-safety bug (NFR-SAFE-1, -2) and the code is what gets fixed.
- **Tests.** The five `FadeTiming` classes (`osc`, `link`, `dmx`, `cloud` packages' timing tests)
  locally; the full suite is CI's. `LinkSidecarSafetyTest` needs the host's sidecar, which the Gradle
  `test` task builds and passes as `-Dlighting7.link`.
- **Recipe for D5.** Neither (a) nor (b) failed, so the reproduction is a full GC forced in the run's
  `midway` over a large ballast (*Result*): 40 baseline-and-run pairs with the fix. Then the five classes
  and `FadeTimingTest` 20 times beside a looping `npm run check`, the output-only stall failing the
  comparison every time.
- **Docs.** `testing-engineering.md` §"Tests that assert real elapsed time": its
  `CloudOutageOutputTimingTest` row describes the one-baseline comparison, and the rows after it say
  "the same fade and margins", so update them with whatever `FadeTiming` now compares.
- **Result (2026-12-21, Linux cloud container, 4 cores).** The draft's cause was wrong: no load from
  another process reproduced it. Fifteen baseline-and-run pairs beside eight busy loops switched 2 s on
  and 3 s off lost no frame (120 or 121 each, longest gap 32 ms), nor did 40 pairs beside the whole
  suite's other fork. The transmit loop sleeps on its own thread, and the scheduler wakes a thread like
  that promptly however busy the machine is. A full `:test` beside `npm run check`, with `FadeTiming`
  printing each fade and the JVM's GC time, found it: of 26 fades in the five classes, every one that
  lost frames (118 and 119 against 121) or had a gap over 45 ms had a G1 pause in it (60 to 99 ms of
  GC; the GC log shows young and mixed pauses of 25 to 87 ms and a 55 ms remark, with about 200 MB
  live). Of the eight baselines, which have nothing allocating beside them, one had a pause, of 29 ms,
  and lost nothing. The allowed OSC floods
  allocate enough to bring a pause into most runs; the *sidecar running* case has the adoption and the
  sidecar's start just before it. Reproduced with a full GC forced in the run's `midway` over a 4 million
  object ballast: the pauses lasted 64 to 170 ms, and the old comparison failed 10 of 40 pairs, all
  with pauses of 141 to 170 ms (115 frames against 121). The fix is the test's (D3): on the rig a GC pause is the JVM's, not
  any subject's, and these tests hold the subject to what it costs the output. `FadeTiming` runs a
  probe thread through each fade that parks for 1 ms at a time and records every wake-up more than 5 ms
  late as a span the whole process stood still. Each frame gap loses the stalled time inside it and is
  credited the frames that time would have held, never more than the run is short of one frame a
  period. A gap is credited only the frames the controller drops, which it does once it is more than a
  period behind (a gap of more than three periods), so a stall it caught up on is credited nothing. The
  fade is placed by the wall clock, so only stalled time in the last gap is taken off the end. Baseline
  and run are both measured this way and the margins are unchanged. The excuse is bounded: a run may be
  excused at most 300 ms more than its baseline (`STALL_BUDGET_MS`), counting only the stalled time in
  gaps the controller dropped frames in, so a subject that pauses the JVM through its own allocation, or
  starves every thread of CPU, for longer still fails. The probe is also late when the machine is only
  busy: beside `npm run check` it saw up to 657 ms of stall in fades that lost no frame, and a budget on
  all of it failed 1 of 3 runs of the six classes (an allowed OSC flood, 351 ms against 13, all 121
  frames sent). Stalled time in a gap the controller did not drop frames in changes no count, so it is
  not counted. A stall only the output sees is
  not taken out: `FadeTimingTest` holds the transmit thread for 300 ms and the comparison fails, and
  stops the whole JVM with `SIGSTOP` for 200 ms, costing at least 6 frames, and it passes.
- **D5.** Against the final `FadeTiming`, beside a looping `npm run check`: the forced-GC reproduction
  passed 40 of 40 pairs, with full GCs of 77 to 237 ms, each excused within 12 ms of the JVM's GC time;
  the old comparison failed 15 of the 40. The five classes and `FadeTimingTest` together passed 20 of 20
  runs (load 4.9 to 17.3), `FadeTimingTest`'s output-only stall failing the comparison in every one. Of
  the 360 subject fades in those runs, 14 had the probe see over 300 ms of stall, and 2 used any of the
  budget (44 and 66 ms, both a flood of MCP calls); the worst sent 3 frames fewer than its baseline, so no
  pause that cost frames beyond the old margin landed in them.

### Session 13 — A fade the test has to outrun

Rows: the two `CueStackManagerTest` rows.

- **What is there (read while drafting, not reproduced).** The class runs real fades of 300 ms to 2 s
  and times them with `pause(ms)`, a real `delay`. `CueCrossfadeDriver` ramps each cue's weight from
  `System.currentTimeMillis()` in a loop that ticks every 16 ms, so a test's reads hold only while the
  test thread keeps pace with the fade. *a GO mid-release onto the released cue* reads `stood`, then
  calls `activateEntry`, which reads the cue from the database before `CueHolds.acquire` takes it out of
  the release (`forgetOutgoing`) and reads the weight it fades up from. The release steps on all that
  time: at 800 ms from full, the 0.02 tolerance is 16 ms, one tick. Both recorded failures (0.021 and
  0.027 under) are that size, so the GO's own work under load is enough. *a stop 40 percent into a
  fade-in* pauses 400 ms of a 1 s fade and asserts the weight in 0.2..0.7, so 300 ms of delay
  between the GO and the read fails it, and its other reads (0.05 tolerances, 50 ms at that fade) have
  the same gap; which assertion failed was not recorded.
- **Reproduce (D2).** A sleep injected in `CueStackManager`'s activation before the holds are taken
  (30 ms) should fail the first with the recorded message every run; one of 350 ms between the fade-in's
  GO and the read should fail the second. Then the class beside an 8-process CPU soak on main, for a
  count of which cases fail unforced.
- **Code or test (D3).** The test's, if the reproduction holds: the GO rises from where the cue stands
  when it takes it, which is right on the rig; the test compares that with an earlier reading. The fix
  is to stop racing the fade rather than to widen a band: give `CueCrossfadeDriver` a clock, as
  `MoveInDarkService` and `GoCooldown` have, which the class holds still and steps, and wait for the
  driver's loop to reach the weight that clock gives. The assertions can then be exact.
- **Siblings.** Every other case in the class that reads a weight or waits out a fade with `pause` has
  the same gap; move them with the two. The follow case times a follow, which the driver's clock does not
  pace.
- **Tests.** The class, and the `fx` package locally; the full suite is CI's.
- **Recipe for D5.** The class 20 times under an 8-process CPU soak, with the sleep that forced the first
  row still injected.
- **Docs.** `testing-engineering.md` §"Tests that assert real elapsed time", if the class's rule belongs
  there.
- **Result (2026-12-22, Linux cloud container, 4 cores).** The reading held for the first row. With 30 ms
  injected between the GO taking the release out of the stack's slot and taking its cue, *a GO
  mid-release onto the released cue* failed 2 of 2 runs, 0.043 and 0.065 under; it also failed the one
  run with nothing injected and no load (0.021), and 3 of 5 runs of the class on main under an 8-process
  CPU soak, the only case to fail there. *a stop 40 percent into a fade-in* failed with 350 ms injected
  before its read (0.738, over 0.7) and was never seen failing unforced, so its row's cause is the
  reproduced one, not a traced occurrence. The fault is the test's (D3): the GO rises from the weight the cue has
  when it takes it. `CueCrossfadeDriver` now takes a clock, which `CueStackManager.crossfadeClock` supplies:
  the system's on the desk, one the class steps in the test. It paces the weights only; effects'
  envelopes, follows and the reported fade time stay on the system clock. After each step a case waits
  for the driver's own loop to bring the cue to the weight that clock gives, and asserts it to 1e-9, so
  the bands and tolerances are gone from every case, not only these two. With the GO made to
  fade up from 0 instead of from where the cue stands, both cases that cover it fail.
  A fade on a held clock never ends by itself, and closing the show does not stop its loop: three cases
  left a release running until the fork exited, so the class steps past every fade in its `@After`.
  Found in passing and left alone: a release's tick can write its weight after a restart has snapped
  the cue on, and leave it part-lit (`FU-CUE-RESTART-STALE-TICK` in [`followups.md`](followups.md)).
- **D5.** With the 30 ms sleep still injected, the class 20 times under an 8-process CPU soak (load 7.9 to
  12.4): 20 of 20 passed.

### Session 14 — A clock that runs on while the test works

Rows: the `RemoteSessionsTest` "revoking more accounts than the deny set holds…" row and the
`ArtNetStallWatchdogTest` row. Both compare a time taken at the start of the case with one the real
clock gives after some work, and hold only while that work is quick.

- **What is there (read while drafting, not reproduced).** *revoking more accounts…* takes `at`, sends
  `MAX_DENIALS + 1` (4,097) revokes stamped with it, and then mints a token with `iat` one second before
  *now*. `RemoteSessions.Denial.covers` compares whole seconds (`iat <= atSecond`), so the token is
  covered only if the revokes and the `open` took less than about 1 to 2 s, depending on where in its
  second `at` fell. They are not cheap: every `revoke` calls `pruneDenials`, which visits every account
  already held, so the loop makes about 8 million map updates. Past that the token was minted after the
  revoke, is rightly not covered, and the unlinked session answers 403 `CLOUD_ACCOUNT_NOT_LINKED`, not
  401 `TOKEN_REVOKED`. The row does not record which status it saw. *a frame that started late…* runs
  the watchdog on `System.nanoTime() + offset`: at 160 ms the frame that started 140 ms late has run for
  20 ms, and once it has run for 140 ms it reads as `IN_FRAME`, so 120 ms of stall between `due` and the
  first `check()` fails it.
- **Reproduce (D2).** A 2 s sleep after the revokes should fail the first every run with a 403; a 150 ms
  sleep before the first `check()` should fail the second every run. Then each class beside an 8-process
  CPU soak on main, for a count of unforced failures, and how long the revoke loop takes idle and soaked.
- **Code or test (D3).** The test's in both, if the reproduction holds: a token minted after a revoke is
  meant to be accepted (*a revoke covers a token by the cloud's time* asserts it), and a frame that has
  run longer than it was late is meant to be blamed. The first should mint its token from the revoke's
  own `at`; the second should hold the watchdog's clock, which its constructor already takes, and step it.
- **Siblings.** *a stall that ends inside the interval is not sent* finishes a frame at the clock's *now*
  and expects the next `check()` within the 100 ms threshold, so it has the same gap. Look for others in
  the two classes.
- **Tests.** The `cloud` and `perf` packages locally; the full suite is CI's.
- **Recipe for D5.** The two classes 20 times under an 8-process CPU soak, with both sleeps that forced
  the rows still injected.
- **Docs.** `testing-engineering.md` §"Tests that assert real elapsed time", if the rule belongs there.
- **Result (2026-12-22, Linux cloud container, 4 cores).** The reading held for both rows. With the sleeps
  injected, each case failed 2 of 2 runs: the first with a 403 `CLOUD_ACCOUNT_NOT_LINKED`, the second
  with `IN_FRAME`. The sibling failed 2 of 2 with 150 ms injected. Unforced, the two classes passed 10 of
  10 runs on main under an 8-process CPU soak (load 7.5 to 12.8), so the rows' cause is the reproduced
  one, not a traced occurrence. The 4,097 revokes took 436 and 611 ms idle and 662 to 908 ms soaked, and
  the token is only accepted once the clock has crossed two second boundaries since `at`, which needs
  more than 1 s. The faults are the tests' (D3) and no code under test changed: the token is dated
  from the revoke's `at`, and the three watchdog cases that pass a clock hold it. The watchdog's other
  cases use real threads and assert only lower bounds or waits of up to 10 s, so they stay on the real
  clock.
- **One gap left in `RemoteSessionsTest`.** *a token that runs out unrefreshed closes its socket* reads
  `now` and mints a token the desk ends at the second `now + 2`, so the upgrade and the first frame have
  1 to 2 s, less the application's startup when the upgrade is its first request. Past that it fails with
  `ClosedReceiveChannelException` at `incoming.receive()`. Run alone, it passed 3 of 3; with a sleep
  before the upgrade it failed 1 of 2 at 250 and at 500 ms, and 2 of 2 at 1, 2 and 3 s. It has not been
  seen failing unforced. It was left: a session's deadline is its token's `exp` plus the skew, and only
  a later token moves it, so a live socket cannot be expired from the test, and `State` gives the cloud
  no clock to hold without a product change. The class's other real-clock cases have a minute or more of
  margin, or wait up to 5 to 15 s for something to happen.
- **D5.** With the two rows' sleeps and the sibling's still injected, the two classes 20 times under an
  8-process CPU soak (load 9.4 to 13.4): 20 of 20 passed.

### Session 15 — A span any thread can join

Rows: the `TracingTest` row.

- **What is there (read while drafting, not reproduced).** `Sentry.init` makes its *root* scopes the
  current ones on the thread that calls it (Sentry 8.69.0, `Sentry.java`), and `withTestSentry` calls it
  on the test's thread. The case then starts `db test` with `isBindToScope`, so the transaction is bound
  to the root scope itself. A thread with no scopes of its own, or with no-op ones from before the init,
  takes a fork of the root the first time it asks (`Sentry.getCurrentScopes`), and a fork copies the
  scope's transaction. So any other thread that takes a connection between the case's
  `startTransaction` and its `finish` finds `db test` active, and `DbTracing`'s data source opens a
  second `db.sql.transaction` span under it; `single` then throws. `RouteIntegrationTest` starts a whole
  desk before the case, and an earlier test's desk may still have work in flight, so there are threads
  to do it; which one did in the CI run is not known. An Exposed retry in the case's own transaction
  would leave the same two spans, and is not ruled out by the row.
- **Reproduce (D2).** Inside the window, run one `transaction(state.database)` on a new thread and join
  it: with the reading right, the case fails every run with the row's `IllegalArgumentException`. A retry
  can be told apart by its spans: it reuses the case's thread, and its first span is rolled back.
- **Code or test (D3).** The test's, if the reproduction holds and the desk never binds a transaction to
  the root: `Tracing.transaction`, `traceWsMessage` and `BootTrace` all bind to a fork of it. Check the
  HTTP plugin's and the OSC handler's too; a product path that binds to the root is a code fault, and
  every thread's spans would join it on the rig. The fix is for the case to bind to a fork, as the desk
  does, and the place for it is probably `withTestSentry`, which can run its block on a fork of the root
  made current, so no case can bind to the root. Filtering the second span out of the assertion is not
  the fix.
- **Siblings.** *an operation joins a traced request…* starts two transactions the same way, and asserts
  the exact list of names. The other users of `withTestSentry` (`OscTracingTest`, `MetricsReporterTest`)
  and `DiskCacheResendTest`, which calls `Sentry.init` itself, need reading for the same gap, and for
  assertions that a background thread's own transaction would break.
- **Tests.** A test that keeps the reproduction, with the other thread's transaction inside the window;
  it must fail on main. Then the `telemetry`, `osc` and `perf` packages locally; the full suite is CI's.
- **Recipe for D5.** `TracingTest` and the reproducing test 20 times under an 8-process CPU soak.
- **Docs.** `docs/observability-engineering.md` or `testing-engineering.md`, if the rule about binding to
  the root belongs in one.
- **Result (2026-12-22, Linux cloud container, 4 cores).** The reading held. With one
  `transaction(state.database)` on a new thread inside the window, a copy of the case failed with the
  row's `IllegalArgumentException`: two `db.sql.transaction` spans, on two threads, neither rolled back.
  With nothing forced and the window held open for 20 s, a freshly started desk put spans from its own
  coroutines under `db test`, nearly all from two: `BindingHealth` (`State`) and `SurfaceMapService`
  (`midi/SurfaceMap.kt`), both of which read the show as it starts. Either could be what CI met; the run's
  spans were not kept, so which it was is not known. The fault is the test's (D3): every product path
  (`Tracing.transaction` and its suspending form, which the OSC handler uses, `traceWsMessage`, the HTTP
  plugin and `BootTrace`) binds to a fork of the root. `withTestSentry` now makes a fork current for its
  block, so no case can bind to the root, and *a transaction bound in a test is not joined by another
  thread's database work* holds that; with the helper as on main it fails.
- **Siblings.** *an operation joins a traced request…* is covered by the helper. `OscTracingTest` and
  `MetricsReporterTest` bind nothing to the root, and `DiskCacheResendTest` starts no transaction. Left
  alone: the cases that assert every transaction captured (four in `TracingTest`, two in `OscTracingTest`)
  would still see one a background thread starts for itself, such as an auto-sync run. The desk
  started none in the 20 s window.
- **D5.** `TracingTest`, with the new case, 20 times under an 8-process CPU soak (load 6.2 to 11.6),
  each in a JVM of its own, since a pooled thread keeps the scopes an earlier case gave it: 20 of 20
  passed.

### Session 16 — A channel still open when its server stops

Rows: the `RemoteHardeningTest` row. The four session-8 rows printed no leak, so they stay open; the
`SurfaceProgrammerFunctionsTest` row is a different fault and is left for a session of its own.

- **What is there (read while drafting).** `FakeCloud` is the only real Netty server a test in those
  packages starts, and its `close()` calls `server.stop(0, 500)` with desks still on its WebSocket
  channel. The "large body" the row names is that channel: Ktor 3.6.3 sends an upgraded response through
  `respondWithBigBody`, on a coroutine that lives as long as the socket and runs on the socket's event
  loop. HTTP/1 answers from bytes, whatever their size, go out whole and never start one. When the socket's
  writer closes, the coroutine marks the call finished and then posts a flush to the loop. In the loop's
  last pass, after it has stopped taking tasks, the post throws *event executor terminated*; the
  coroutine's catch then fails the promise it has just completed, and *complete already* escapes into the
  global handler. The next `runTest` in the fork fails with it.
- **Reproduce (D2).** On main, stopping the fake while 10 to 200 raw clients close their sockets leaked the
  row's exception in 5 of 8,200 stops, so that rate cannot judge a fix. Forced: a Netty shutdown hook on
  the channel's loop, kept to the pass before the loop stops taking tasks, ends the socket's writer and
  holds the loop for 100 ms. That leaked in 10 of 10 stops, with the row's stack (`scheduleFlush` under
  `respondWithBigBody`, from the last `confirmShutdown`). It reaches into Ktor's engine by reflection and
  takes more than a second a stop, so it is a diagnosis, not a test to keep.
- **Code or test (D3).** The test support's. No product server is stopped except as the desk exits, where
  the public listener has a one-second quiet period. `FakeCloud.close()` should take no more channels, end
  the ones it has and wait for their calls to finish before it stops the server: a finished call has
  queued its last write while the loop still takes tasks. A longer quiet period would only make the race
  rarer, and would cost every test that starts a fake.
- **Tests.** A test of `FakeCloud` that fails on main. With a channel open, main's `close()` makes Netty log
  *Failed to submit a listener notification task* in nearly every stop (300 of 300 with 1 channel), from
  the same late end of the session, so its absence is a check that needs no forcing. Then the `cloud`,
  `mcp`, `sync`, `backup`, `link` and `routes` packages, whose tests use the fake; the full suite is CI's.
- **Recipe for D5.** The forced stop, 10 stops a run, 20 runs under an 8-process CPU soak.
- **Docs.** None expected.
- **Result (2026-12-23, Linux cloud container, 4 cores).** The reading held, against Ktor 3.6.3's sources,
  the version the build runs. On main the forced stop leaked the row's exception in 40 of 40 stops over four
  runs. The fault is the test support's (D3) and no product code changed. `FakeCloud.close()` now refuses
  new channels, cancels the open ones and waits until no request to the channel's path is still being
  answered, then stops the server. It waits on the request because Ktor finishes an upgraded one only once
  the socket's job has ended and its write side is closed, so the last write is queued while the loop still
  takes tasks. `FakeCloudTest` holds it: with a channel open at the close, Netty must log no refused work.
  With `close()` as on main it failed 3 of 3 runs.
- **A stall found in review.** The first version cancelled a channel's session, and forgot it once the
  fake's handler returned. Ktor still has the socket to close then, and could hang there: `close()` had
  nothing left to cancel, waited its 10 s and threw. A real Ktor client stopped within 1.5 ms of its
  `welcome` hung the call in 10 of 22,500 stops, and `close()` threw in each. The fake now cancels the job
  Ktor serves the channel on, until that job ends. Ktor hung as often (10 of 22,500), but each of those
  closes took 4 to 12 ms, none threw and Netty logged no refused work. Observed: a flush that is never
  answered, under Ktor's own `close()`. Read from the source, not observed: how it is lost.
  `WebSocketWriter.drainQueueAndSerialize` holds the flush request in a local when a write throws, so
  nothing completes it.
- **What this does not show.** The four session-8 rows have no printed exception, so this leak may or may
  not have been theirs. They stay open.
- **D5.** The forced stop, 10 stops a run, with `FakeCloudTest`, 20 times under an 8-process CPU soak (load
  5.6 to 10.3), on the final code: 20 of 20 passed, with no leak in 200 stops.

### Session 17 — Lane work that outlives its test

Rows: the `SurfaceProgrammerFunctionsTest` "Record appends…" row.

- **What is there (read while drafting, not reproduced).** Every `DefaultSurfaceActions` in the test JVM
  shares one serial lane (session 10), and nothing waits for a lane job when its test ends. In JUnit's
  method order *Update writes the programmer back…* runs first in the class, and *Record appends…* is the
  next case to use the lane, six cases later. *Update writes…* ends when it reads the new value, which the
  Update has committed but not finished with: `performProgrammerUpdate` goes on to the database again. If
  `State.shutdown` closes the pool while that job waits for its one connection, the suspicion is that
  Hikari never wakes it, so it waits out the 30 s `connectionTimeout` (nothing sets one) with the lane
  held. *Record appends…* then queues behind it, and its first `awaitLane` gives up at 5 s.
- **Also possible.** Record holds the pool's one connection while it reads the patch
  (`toCueDetails` under `Fixtures.registerLock`), so a thread holding that lock and wanting the connection
  would deadlock with it until the same 30 s. And `awaitLane`'s own `cuesIn` can wait for the connection:
  `withTimeout` only acts at the `delay`, so a long wait there reads as the same timeout. A refused or
  failed press is only logged, so it would look the same too.
- **Reproduce (D2).** Hold the pool's connection as `RecordBaselineRaceTest` does until a lane job waits for
  it, shut that desk down, and time how long the job keeps the lane. Then press Record on a second desk:
  with the reading right, the case's first wait fails every time with the row's exception. If the job is
  let go at once, look for the lock order above before anything else.
- **Code or test (D3).** A desk has one `State` a process and its lane dies with it, so a lane held past
  its desk is probably the tests' fault; say so if a product path can meet it. The fix is that a desk's
  lane work has finished, or can no longer hold the lane, before the next test starts. A longer timeout is
  not the fix. If it is the lock order, that is a code fault the rig could meet.
- **Siblings.** Every test that presses undo, redo, Record or Update through a real `DefaultSurfaceActions`
  (`SurfacePlaybackFunctionsTest` and `HistoryControlsTest` among them), as culprit or victim. The fix
  should cover them without each having to remember it.
- **Tests.** A test that keeps the reproduction and fails on main. Then the `midi`, `osc`, `history` and
  `routes` packages locally; the full suite is CI's.
- **Recipe for D5.** The class and the reproducing test 20 times under an 8-process CPU soak.
- **Docs.** `testing-engineering.md`, if a rule about lane work outliving its test belongs there.
- **Result (2026-12-23, Linux cloud container, 4 cores).** The reading held. With the pool's connection
  held, a surface undo waiting for it and the desk shut down, the undo kept the lane for 30.0 s: closing a
  Hikari pool does not wake a thread already waiting for a connection. With nothing forced, 3,743 desks
  each pressed Record and Update as *Update writes…* does and shut down as soon as the new value could be
  read, under an 8-process CPU soak. One of them held up the next desk's Record, for 29,952 ms. The fault is
  the tests' (D3): the rig runs one desk a process, so no other desk's press can queue behind its lane.
- **Fix.** The lane is now the desk's (`State.surfaceLane`, a `SurfaceLane`), where it was on
  `DefaultSurfaceActions`' companion. Every `DefaultSurfaceActions` of a desk still shares one lane, so
  presses run in the same order. A stuck job still waits out its 30 s, on its own desk's lane. The
  alternative was to wait for the lane in `State.shutdown`, which would take those 30 s or need a bound that
  leaves the gap. `SurfaceLaneTest` keeps the forced case; with one lane shared by the JVM, as on main, it
  failed 3 of 3 runs.
- **Siblings.** The change covers them: no test's lane work can reach another's desk.
- **The lock order.** Read, not found: a patch rebuild reads the database before it takes
  `Fixtures.registerLock`, and opens no transaction under it.
- **D5.** `SurfaceProgrammerFunctionsTest`, `SurfaceLaneTest` and `RecordBaselineRaceTest`, whose
  connection hold moved to `testsupport`, 20 times under an 8-process CPU soak (load 12.9 to 14.1): 20 of 20
  passed.

## 6. Adding a session

To queue a fix for open rows that no session has taken:

1. Add a row to the Sessions table, numbered after the last, with *Status* `planned`.
2. Add its `### Session N — title` section: the rows it takes, what is known, how to reproduce, and
   the recipe for D5.
3. Put *N* in each taken row's *Session* column.

Group rows that probably share a cause into one session. A row whose cause is unknown can be a
session of its own. Do this on a branch and merge it like any other change, so that `/next-session`
finds it on `main`.

`/next-session` does this itself when every session has merged and an Open row has no session: it
drafts the next session on that session's own branch, then runs it, so the section and the fix
land in one PR.

## 7. Explicitly out of scope

- Speeding up the suite. `testing-engineering.md`'s rules apply, and a session that finds a slow
  test that is not flaky leaves it alone.
- Tests that fail every time. Those are bugs, fixed where they are found.
- CI configuration (runners, shards, retries; D1).
