# Testing

How the suite is built, what makes it fast, and the traps that have actually bitten.

`./gradlew test` is the full suite. CI runs it on every PR; `CLAUDE.md` §"Pre-commit checks" says
when to run it locally as well, and what to run instead the rest of the time.

## Shape of the suite

~3360 tests in ~340 classes, on **JUnit 4** (`kotlin-test-junit`; `org.junit.Test`,
`@Before`/`@After`). There is no `useJUnitPlatform()` and no `junit-platform.properties`, so
JUnit 5 features — `@Execution(CONCURRENT)`, `@ResourceLock`, `@Isolated` — are not available.
Tests run in **two forked JVMs**, each taking its classes one after another (§"Two forks").

Two broad kinds:

- **Pure unit tests**, most of them — DTOs, resolvers, registries, wire formats. Collectively a few
  seconds. Add tests here by preference.
- **Integration tests** that build a real `State`: a fresh SQLite file, the full schema,
  a `Show`, and for route tests a Ktor `testApplication`. `testsupport/RouteIntegrationTest`
  is the base class; its `@Before` runs **per test method**.

## Why the suite is not ~14 minutes

It was 14 minutes until 2026-08-24. Almost all of it was fixed per-test cost, not test work —
every integration test paid the same ~1.3 s floor regardless of what it asserted. Four changes
removed it. Each is load-bearing; none is a micro-optimisation.

### 1. `SchemaUtils.create` on an empty database (~1.21 s per test)

`State.initDatabase` branches on `isEmptyDatabase()`. `createMissingTablesAndColumns`
reconciles the model against the live schema through JDBC metadata, and sqlite-jdbc answers
that by re-parsing every table's DDL: **~1220 ms for the 41 tables of 2026-08, paid whether or
not anything is missing** (an immediate second call costs the same again). A database with no
tables has nothing to reconcile, so plain `SchemaUtils.create` is equivalent there and runs in
~6 ms. Detecting the empty case costs 0.2 ms. It took the same off a new desk's first boot.

`FreshSchemaEquivalenceTest` guards it by building a database both ways and diffing
`sqlite_master`. Index *names* are excluded: Exposed's two paths name the same unique indices
differently (`projects_name` vs `projects_name_unique`) and log about it on every
reconciliation. Everything else must match.

**A non-empty database reconciles only the tables out of step with the model.** The cost grew with
the schema — tables × foreign keys × DDL length, all regex — to ~8 s per `State` on a CI runner by
2026-11, at ~70 tables, and every migration test and every desk boot paid it once or twice: the
`state` package alone was 47 % of the suite's time and the Backend job had passed 12 minutes.
`State.initDatabase` now hands `createMissingTablesAndColumns` only what `tablesOutOfStep`
(`state/SchemaDrift.kt`) finds lacking a table, column or index — matched as Exposed matches an
index, by ordered columns and uniqueness — and nothing at all for a database already up to date. On
SQLite the reconcile changes nothing in a table that lacks none of those, so the schema comes out the
same. `SchemaDriftTest` holds it there: it boots the oldest frozen database (`pre-cue-model.sql`) and
checks that a full reconcile afterwards finds nothing left to do. That test and
`FreshSchemaEquivalenceTest` are the two that still pay a full reconcile, deliberately.

### 2. One process-wide FX compilation cache (~70 ms per test)

`FxScriptCompiler`'s cache is on the **companion object**, not the instance. A compiler is
built per `Show`, and a `Show` per project switch — per *test* in the suite. With a per-instance
cache every new `Show` re-evaluated every built-in `.fx.kts` FX: even with the on-disk jar
cache warm, that is a jar load, a classloader and an evaluation each to arrive at lambdas
identical to the previous `Show`'s.

Safe because `CompiledFxScript` is immutable and its lambdas are stateless — a STATEFUL
FX's mutable state is passed in per call, never captured. `FxScriptCompilerCacheTest` pins
this with an `assertSame` across two compilers.

### 3. The build fingerprint is memoised (~55 ms per test)

`ScriptCache.buildFingerprint` is a file-level `by lazy`. `java.class.path` cannot change
within a JVM, but `buildScriptingHostConfiguration` runs once per `State`, so without the
memoisation every test walked the whole classpath again (~5170 files under `build/classes`).

A rebuild *while the app is live* under `gradle run` keeps the fingerprint the process started
with. That is correct: the JVM is still executing the old classes, and picking up new ones
already requires a restart.

### 4. The CoreMIDI listener is unregistered (memory, not time)

`State.shutdown` calls `unregisterCoreMidiChangeListener()`. CoreMIDI4J's listener list is
**static** and the callback captures `this`, so without the removal every `State` stayed
reachable for the life of the JVM along with its `Show`, both scripting hosts and every
compiled-script classloader. That is invisible in production (one `State` per process) and was
why the Test task needed `maxHeapSize = 2g`. It now passes at the 512m default; the setting is
1g for headroom.

`Show.close()` likewise closes `runnerPool` — its thread is not stopped when the dispatcher is
collected, so each discarded `Show` leaked one.

## Two speed regimes

- **Warm** (no code changed since the last run) and **cold** (any rebuild). The compiled-script
  jar cache is keyed partly on a fingerprint of the classpath, so editing any source file
  invalidates all 14 built-in FX jars and they recompile from source, once per fork. In a normal
  edit-test loop this is paid every time.

Measured on 2026-10-16 (`./gradlew test --rerun`, an M-series Mac with a desk running), the two
regimes no longer differ by more than run-to-run noise:

| | one JVM | two forks |
|---|---|---|
| warm | 225, 239 s | 117, 123 s |
| cold | 230, 252 s | 127, 128 s |

The recompile lands on whichever test class first builds a `Show` in each fork, which is why
that class can look like the slowest thing in the suite. It is not slow; it is first. Don't
optimise it.

## Test data lives under `build/test-data`

`tasks.test` pins `-Dlighting7.dataDir=build/test-data`. `State` resolves the compiled-script
cache, the prompt-book PDF store, the cloud-sync working tree and the project export root under
`appDataDir()`, which otherwise defaults to the **live desk installation**
(`~/Library/Application Support/lighting7`). Without the pin the suite reads and writes a real
installation next to a desk that may be running, and on a sandboxed machine fails with
`FileSystemException … Operation not permitted`.

`lighting7.dataDir` is read before any config is parsed (see `AppDataDir.kt`), so a system
property is the only hook — `testAppConfig` can pin `database.path` but not this.

**If you ever see `FileSystemException … Operation not permitted`, or a `MissingFieldException`
on a route DTO, suspect the pin has been lost** — the route 500s and returns `ErrorResponse`,
so a denied write disguises itself as a serialization regression.

Each fork works in its own `slot-1` or `slot-2` under it, not in the directory itself (§"Two
forks"), so a fork's script cache, exports and credential store are under `build/test-data/slot-N`.

The directory is not pruned between runs. `script-cache` accumulates a generation of jars per
build fingerprint; `clean` discards the lot.

`testAppConfig` also pins:

- `auth.bcryptCost = 4` (~2 ms) instead of the production 12 (~250 ms).
- `sync.credentialStore = "file"`, to keep the suite out of the developer's real OS keychain.
  The production default is `keychain`, whose service name (`lighting7`) is shared with the
  running desk, so a test that reached `State.credentialStore` would read and write the
  operator's actual GitHub tokens.

Each test gets its own SQLite file: `IntegrationTestDb.reset()` rotates `path` to a fresh name
in a per-JVM temp directory. That singleton is safe across processes but **not** across threads
— `reset()` then read is a two-step protocol.

## Tests that assert real elapsed time

These measure wall clock and are the first to fail on a loaded machine. Treat a failure here as
"the machine was busy" only after checking it is not a real regression, and never tighten their
bounds. CI's `Backend` job (`.github/workflows/ci.yml`) runs on a shared GitHub-hosted runner,
which is exactly that loaded machine: a failure there earns one re-run of the job, and a test
that needs re-running more than occasionally is a follow-up to fix, not a retry to automate.
That job is also always cold — `build/test-data` does not survive between runs, so it pays the
~55 s first-run FX compile every time.

| Test | What it asserts |
|---|---|
| `SpeedMasterBankTest` "deadline timer holds long-run rates exact" | a real 2500 ms window, rates within ±1.5% |
| `ArtNetStreamingTest` "the configured interval governs packet cadence" | 20 frames take ≥1600 ms **and ≤8000 ms** |
| `ArtNetParkSafetyTest`, `ActiveBankStateTest`, `CueEditSessionRegistryTest` | `withTimeout` waits of 1–5 s |
| `ArtNetFrameTimingTest` | with a 60 ms listener on every frame, the median `notify` is ≥50 ms and the median `send` and `compose` under 50 ms, then a 60 ms send is recorded as `send`; up to 5 s for each |
| `ArtNetDispatcherTest` "frames keep coming while kotlinx's shared timer thread is blocked" | holds kotlinx's `DefaultExecutor` thread for up to 1.5 s; meanwhile ≥5 frames arrive in 800 ms, none more than 400 ms apart |
| `ArtNetStallWatchdogTest` | a send blocked for 300 ms is reported as `in_frame` within 5 s and not again in the next 500 ms; a listener blocked on a lock for 300 ms is reported within 5 s |
| `CloudOutageOutputTimingTest` | a 3 s fade's Art-Net frames, connected and through three cloud failures, against one baseline fade with no connector: each run within 5 frames of the baseline's count, ending within 500 ms of its end, its p99 frame gap within 50 ms and its longest within 100 ms of the baseline's. `FadeTiming` takes out of every fade, baseline and run, the time the whole process stood still (a GC or safepoint pause, or the OS holding the JVM), which a thread that only wakes every millisecond sees, crediting a run the frames the controller dropped for it. In the full suite a G1 pause of 25 to 90 ms can land in any run and cost it frames whatever its subject does. The probe is also late when the machine is only busy, by up to 657 ms in a fade beside `npm run check` that lost no frame, so the budget counts only the stalled time in gaps the controller dropped frames in: a run may be excused at most 300 ms more of those than its baseline, above the forced full GCs of up to 240 ms measured, so a subject that pauses or starves the process for longer still fails. A stall only the output sees still counts (`FadeTimingTest`) |
| `CloudRepoSyncTest` "GOs and a fade run as they do without the cloud…" | the same fade and margins, with a GO mid-fade, while an auto-sync tick waits on a cloud repo that has hung and then finds it gone; with it hung, an edit gets the writer within 5 s |
| `LinkSidecarSafetyTest` | the same fade and margins, with the real sidecar (`-Dlighting7.link`) running, killed mid-fade and stopped mid-fade until its stdin queue fills, then a stand-in flooding its stdout and its stderr; up to 30 s for each restart to serve |
| `McpRelayLimitsTest` "a flood of calls leaves a fade as it is" | the same fade and margins, with 200 relayed MCP calls sent mid-fade |
| `OscFloodOutputTimingTest`, `ArtNetPollerOutputTimingTest` | the same fade and margins, with allowed and refused OSC senders flooding UDP and TCP, and with the Art-Net poller reading the shared socket |
| `FadeTimingTest` | a 300 ms stall of the output alone fails the comparison; a 200 ms `SIGSTOP` of the whole JVM costs at least 6 frames and is taken out; a run excused 400 ms more than its baseline fails; a probe late with no frame dropped uses none of the budget |
| `CloudChannelTest`, `CloudAdoptionTest` | waits of up to 15 s for a connection or an adoption against `FakeCloud`, and two 1.5 s waits that assert nothing reconnects |

Precedent: commit `51965fc` removed a tick-delivery assertion from `SpeedMasterBankTest` that
held only on an idle machine — it failed 3 of 4 full runs and 0 of 5 runs of the class alone.
`Dispatchers.Default` is shared with the integration tests, and it saturates.

FX run on the live clock too, so a test that compares channels must not compare one an
FX is running on: an engine tick between the two reads moves it (`ProgrammerDetachTest`
leaves out the channel its Pulse drives; see [`plans/flaky-tests-plan.md`](plans/flaky-tests-plan.md)).
The same goes for a running wall-clock effect's `accumulatedScaledMs`: every pass advances it, so
`FxOwnTempoTimingTest` asserts it inside a band rather than exactly.

A cue's crossfade or release moves between two reads as well. `CueStackManager.crossfadeClock` paces
their weights: `CueStackManagerTest` holds it, steps it, and waits for the fade's loop to reach the exact
weight, rather than sleeping through a real fade and asserting a band. A fade on a held clock never ends by
itself, and closing the show does not stop its loop, so the class steps past every fade in its `@After`.

A case that sets two times against each other takes both from one reading, or from a clock it holds, and
never reads the real clock again after some work: `RemoteSessionsTest` dates a token from the revoke it
must come before, and `ArtNetStallWatchdogTest` holds the watchdog's clock in the cases that a late check
would change.

`RouteIntegrationTest` puts a 60 s `Timeout` rule on every test so a hung one fails loudly
instead of stalling the run until the worker idle timeout (~30 min). Note that JUnit 4's
`Timeout` runs the test body on a *separate thread*, which changes thread confinement.

## Order dependence

`scripts/find-order-dependent-tests.sh` runs every test class on its own and diffs the result
against a full-suite run. A class that passes alone and fails in the suite (or vice versa) is an
ordering bug. It takes a while — it is a debugging tool, not part of the normal loop.

Known latent coupling, currently harmless but worth knowing when a test starts behaving oddly:

- `State.shutdown()` does not call `TransactionManager.closeAndUnregister(database)`, so
  `Database` objects accumulate and Exposed's `defaultDatabase` is whichever registered *first*.
  `midi/FakeDatabase.kt` connects an in-memory SQLite from a lazy `object`, so test order
  decides that default. Only `routes/cueNumbering.kt` uses ambient transaction context, which is
  why it has not bitten yet.
- `State.shutdown()` closes the connection pool, but a thread already waiting for the connection is not
  woken: it waits out Hikari's 30 s. So a queue or lock on a companion object can be held by a test that
  has ended. Give it to `State`, as `surfaceLane` is (`SurfaceLaneTest`).
- No test currently seeds `controllerType = "ARTNET"`, and it should stay that way: that path
  builds a real `ArtNetController`, which binds UDP 6454 and spawns `GlobalScope` coroutines in
  its constructor, and sends real datagrams to the network. `seedMinimalProject`
  seeds `MOCK` deliberately; use `RecordingTransport` (`testsupport/ArtNetTestSupport.kt`) to
  assert on what would have been transmitted.

## Two forks

`tasks.test` sets `maxParallelForks = 2`, which halves the suite (table under §"Two speed
regimes"). `-PtestForks=1` puts it back in one JVM, for chasing an order dependence.

**Each fork needs its own data directory.** All forks compute identical compiled-script jar
filenames, and Kotlin's `CompiledScriptJarsCache.store()` is a truncate-then-write with no lock
or tmp+rename, so two forks sharing `build/test-data` can tear each other's cached jars
(`FxFileLoader` already defends against a corrupt cached jar, which is a hint about how this
fails). `exports/` and `credentials.enc` are not config-overridable either. So the test task also
passes `-Dlighting7.dataDir.slots=2`, and `AppDataDir.kt`'s `claimSlot` has each JVM lock the first
free `slot-N.lock` under the pinned directory and use `slot-N`. A slot rather than Gradle's worker
id, because worker ids keep counting up across builds in one daemon: a directory per id would be
new every run, and the script cache would never be warm.

**Two, not more.** The wall-clock tests above are the first to fail on an oversubscribed machine,
and CI's runner has four vCPUs.

**Forking changes which classes share a JVM, and when.** That is how it found a latent race in
`ProgrammerSceneryRoutesTest`, whose socket test hung in 3 of 5 two-fork runs and 0 of 5 in one
JVM. It awaited a frame from one collector and then a frame from another (`awaitOfType` twice);
when the second arrived first, the first wait read past it and the second waited for a frame that
never came. Waiting for both in one read loop fixed it. `WsTestHelpers.kt` describes the same
hazard for `awaitEachOf`; suspect it first when a socket test times out only with forks.

## Counting queries

`statementsOf { … }` (`testsupport/StatementCount.kt`) returns the SQL a block runs on its own thread, or on a
route's. CI holds a read to a number of queries, never to a time: run it on a small show and a grown one, and
compare the statements with their values taken out (`SaveQueryCountTest`).

## Measuring the UI

Two things hold how long an edit takes to show. CI counts requests, and never fails on a time:
`frontend/src/routes/ShowPage.requests.test.tsx` mounts the Show view over the real store and WebSocket
bridges, on a fake desk (`frontend/src/test/fakeDesk.ts`) that sends the frames the real one does, and
lists exactly what one Timeline toggle, one cue-table edit and one GO ask for. An added read fails it; a
change that saves one shortens the list.

`scripts/ui-latency.mjs` measures times and bytes in headless Chromium against a running desk: click to
drawn, the same with the browser slowed four times, requests per edit and per GO, what another Show
window reloads, a real save against its dry run, a held save to the view's warning, the script time
to select a cell, and a rename in the palette and patch sheets. It edits the show and
fires GOs, so run it only on a desk that drives no rig (§"Cloud sessions" in the root `CLAUDE.md` stands
one up). To compare two builds on one desk, build each and pass its `dist`:

```bash
(cd frontend && npx vite build --outDir /tmp/after)
node scripts/ui-latency.mjs --dist /tmp/after
```

Times vary by a third between runs on a shared container, so compare runs made back to back and read the
ranges it prints. Production times are the `edit.drawn` metric (`docs/observability-engineering.md`
§"Metrics in the browser").

## Opt-in harnesses

Skipped by default via `org.junit.Assume`; each needs its flag forwarded by `tasks.test`.

```
./gradlew :test --tests "…FxEngineBenchmark"  -Dfx.benchmark=true
./gradlew :test --tests "…BenchmarkSetValues" -Ddmx.benchmark=true
./gradlew :test --tests "…ArtNetStressHarness" -Dartnet.stress=true \
    "-Dartnet.stress.args=--label=branch --scenario=timer-block --timer-block=5000:150:600"
```

`ArtNetStressHarness` boots a whole desk on loopback and times every Art-Net frame with a real UDP
receiver while it loads kotlinx's shared timer, the CPU, fades, FX and the REST and WebSocket routes.
It compares two builds run back to back from two worktrees, so it uses only API both have. Its KDoc
lists the loads; `-Dartnet.stress.args` takes them and `-Dartnet.stress.jvmArgs` sets flags for its
fork. It binds 127.0.0.1:6454, so stop any desk on the machine first.

There was a third, `CueEditProfileTest` (`-Dcueedit.profile=true`); it went with the
`cueEdit.*` family in backend-sweep item D1. Its flag-forwarding arm in `build.gradle.kts`
went too, but the `if` block around it is shared with the others above — it sets
`outputs.upToDateWhen { false }` and `showStandardStreams` for all of them, so removing the
block rather than just the arm silently costs the surviving benchmarks their numbers.

Note `:test` rather than `test`: the latter also runs `:launcher:test`, which fails the
`--tests` filter with "No tests found for given includes".

### `FxEngineBenchmark` scenarios

Seven independent rigs, one per `@Test`, because engine state, cue assignments and the FX
registry all persist per rig — sharing one would make the numbers order-dependent.

| Scenario | Rig | Exists for |
|---|---|---|
| `[beat]` / `[wall]` | 4 universes × `HexFixture`, one beat + one wall-clock `SliderTarget` each (168 fixtures, 336 FX) | the original Phase 5 harness — **frozen**, it is what the 2026-04-22 baseline was measured on |
| `[chase-beat]` / `[chase-wall]` | 40 × `LedLightbar12PixelFixture.Mode48Ch` in two groups (480 `RgbwPixel` elements), 4 group colour FX across two speed masters — FLAT and PER_FIXTURE on both clocks | sweep C1 (per-tick target re-expansion), C2 (reflective property access on the colour write path), C6 (allocation bundle) |
| `[crossfade]` | 168 `HexFixture`s, two cues × dimmer+colour rows (672 rows), 169 FX; drives `cueLayer.updateFadeWeights` at 62 fps | sweep C3 |
| `[crossfade-lanes]` | the `[crossfade]` rig and frames, on a `TransitionPlan` with an Up, a Down and a Colour lane and 40 fixtures with a lane of their own | the cost of dividing a fade into fields (`CueFades`) |
| `[crossfade-rolled]` | the same, with each head later than the last on Up, Down and Colour, and the colour round the wheel | the most fields a lane makes, one for each head, and the colour path |
| `[colour-beat]` | 168 `HexFixture`s with colour FX and a half-covered programmer band | sweep C2 — scenario 2 was claimed to cover it and does not |
| `[spawn-each]` / `[spawn-batch]` | scenario 1's fixtures, a **fresh** engine per sample, 168 dimmer FX put up as one cue GO would | sweep C7 — the only scenario that measures *adding* FX rather than ticking them |
| `[cook-split]` / `[cook-once]` | a three-layer stack over a 168-head group: a 40-row Look bound to the group, a two-row palette layer, a Look holding 24 head-bound FX | sweep C8 — the only scenario that measures `CueComposer` rather than `FxEngine` |

`[spawn-each]`/`[spawn-batch]` and `[cook-split]`/`[cook-once]` are shaped differently from the
other five on purpose: each reports both shapes in the same run, so it carries its own
before/after and does not depend on a historical block. Every other scenario spawns its FX in
rig setup, outside the measured window, which is why none of them could see C7 at all — and none
of them reaches the cook, which is why C8 needed one of its own.

The cook rig needs no engine, no `State` and no database: `CueComposer` resolves Looks and
palettes through the two lambdas it is handed, so the scenario is a straight function call over
plain snapshots. What it *does* need is the group. A bound row naming a group is what makes the
cook expand per row; the layer naming that same group is what makes the allowed-set rebuild per
row; and FX bound to individual heads inside it are what push `coversTarget` past its
name-match fast path. Point the layers at fixtures instead and every one of those paths goes
quiet while the numbers stay plausible.

The **FX** the harness applies are load-bearing for the same reason the rigs are, and they
live in `testsupport/TestFx.kt` rather than coming from the `FxRegistry`. FX maths runs
inside the measured loop, so a baseline is only comparable while that maths stays put — and the
registry's 14 built-ins are `.fx.kts` resources that are expected to evolve. `SineSlider`,
`WindowedSlider`, `HueSweepColour` and `SteppedColour` are frozen copies of the retired
`fx.effects` classes the 2026-04-22 baseline was taken against (backend-sweep item D7). Don't
"improve" their maths, and don't repoint the harness at the registry: either silently moves every
number. Behaviour of the real built-ins is covered separately, against the real registry, in
`fx/BuiltInFxBehaviourTest`.

The chase rig's fixture choice is load-bearing, not incidental. `Mode48Ch` implements
`MultiElementFixture` and deliberately does *not* implement `WithColour` itself, which is what
pushes `processGroupFx` down the element-expansion branch; its `RgbwPixel` elements are
`WithColour, WithWhite` with `bundleWithColour = true`, which is what makes each element's write
pay `ColourTarget.extendedComponent`'s `fixtureAttributes.find {}` + `KProperty1.call`. Swap in a
cheaper fixture and the harness still runs, still passes, and measures none of that — so each
scenario asserts its own shape before the warmup (`fixtureKeysCoveredBy(...).size`, FX counts,
`cueLayer.activeCueIds()`). Those guards are the only thing standing between a wrong rig and
plausible-looking microsecond numbers.

Since C1 the engine caches each FX's expansion, so those guards no longer prove it is *live* —
a cache that never invalidated would satisfy every one of them, because a benchmark rig registers
once and never repatches. The chase rig re-checks past a `patchListChanged()` to catch a cache
serving garbage, but the invalidation itself is covered by `FxExpansionCacheTest`, not here.

The crossfade scenario measures the **single-threaded** per-frame republish cost. C3 also flags
lock contention on the Tier 4 publish lock (now `CascadePublisher`'s) with concurrent programmer writes; that is a different
shape of measurement and is deliberately not in this harness.

### Recorded baselines

Since the FX editor plan's session 2 a pass folds every running FX whichever clock woke it
(`docs/fx-engineering.md` §"Architecture: one compose pass"), so `[beat]` and `[wall]` each time
all 336 FX and `[chase-beat]` / `[chase-wall]` all four. Numbers recorded before it are not
comparable with numbers after it.

Track-only — nothing asserts against these. `FU-TEST-FX-BENCH-CI-GATE` holds the ±20 %
fail-on-regression gate, deferred pending a variance study on real CI hardware.

**2026-08-24, selwyn.local, JDK 25** — the C-wave "before", captured under sweep item C0:

```
[setup] universes=4 fixtures=168 effects=336
[beat]  ticks=2400 p50=322µs p99=714µs mean=386µs allocBytes/tick=1111848
[wall]  ticks=500  p50=316µs p99=438µs mean=347µs allocBytes/tick=1104593

[setup] universes=4 bars=40 elements=480 elementsPerGroup=240 effects=4 masters=2
[chase-beat] ticks=1200 p50=1007µs p99=6703µs mean=1177µs allocBytes/tick=3441219
[chase-wall] ticks=500  p50=322µs  p99=914µs  mean=402µs  allocBytes/tick=1139358

[setup] universes=4 fixtures=168 cueRows=672 effects=169 frames=312
[crossfade] frames=312 p50=816µs p99=2108µs mean=867µs allocBytes/frame=1338020
```

The chase rig's four FX are deliberately one per branch C1 rewrites: beat FLAT, beat FLAT
on the second master, wall-clock PER_FIXTURE, wall-clock FLAT. Dropping the last one (an earlier
draft did) halves `[chase-wall]` to ~165 µs and hides the wall-clock loop's FLAT arm entirely —
the reason each mode/loop pairing gets its own `fixtureKeysCoveredBy` guard.

Two things to read off it. `[chase-beat]` costs ~3× a `[beat]` tick while running **3** FX
against 336 — that ratio is the C1/C2 signal, and it is what the C-wave should move.
`[crossfade]` at ~773 µs/frame × 62 fps is ~5 % of a core spent continuously republishing, which
is C3's case in one number.

`[beat]` reads faster here than the 600 µs recorded on 2026-04-22 in
`docs/plans/completed/cue-authoring-unification-plan.md`. That scenario's code is unchanged, so
the difference is environment (JDK, JIT, machine state), not a real improvement — which is also
the reason the CI gate wants a variance study before it picks a threshold.

Both wall-clock windows are inherently noisier than the beat ones:
`FxEngine.processWallClockTickSuspend` derives its `deltaMs` from the real
`System.currentTimeMillis()`, while the beat windows are driven by synthetic ticks.

**2026-08-24, selwyn.local, JDK 25** — after sweep item C1 (per-tick target re-expansion). Median
of four runs each side, captured back to back in one sitting; the block above is the matching
"before" median, not the single run recorded under C0.

```
[beat]       p50=319µs  (was 319µs)   allocBytes/tick=1108245  (was 1112064)
[wall]       p50=321µs  (was 316µs)   allocBytes/tick=1100577  (was 1104600)
[chase-beat] p50=964µs  (was 1023µs)  allocBytes/tick=3354364  (was 3440994)
[chase-wall] p50=263µs  (was 329µs)   allocBytes/tick=1039159  (was 1139773)
[crossfade]  p50=740µs  (was 781µs)   allocBytes/frame=no measurable change
```

Read the per-tick allocation column, not the percentiles: across the four runs each side it
varied by ~240 bytes on `[chase-beat]` and ~2.7 kB on `[chase-wall]`, while p50 on unchanged code
moves by tens of µs. `[beat]`/`[wall]` are flat, as they should be — single-fixture `SliderTarget`
rigs have no group expansion to cache, so they only confirm the validity check costs nothing.

`[crossfade]`'s **per-frame** allocation is the one figure to distrust: it bounced between 1.31 MB
and 1.41 MB across six runs on *both* sides of the change, so the medians say nothing. Its p50 did
move. If C3 wants an allocation signal out of this scenario it needs a quieter measurement first.

`[chase-beat]` moving ~6 % is the honest size of C1 on its own, not a disappointment. That
scenario's cost is dominated by two things C1 deliberately did not touch:
`SpreadOrder.RANDOM` allocating a `java.util.Random` plus a boxed permutation **per
member per call, twice per member** (~2.4 MB of the 3.35 MB/tick, C6), and the reflective
property resolution on the colour write path (C2). C1 removed the register lookups and the
per-tick list rebuilds around those, which is what `[chase-wall]` — no RANDOM FX — shows at
−20 %.

Two knock-ons for later items. C1 also cut `fixtureHasAttribute` from twice per FX per tick to
twice per rebuild, so **C2's measured win will read smaller than its sweep entry predicts** — part
of it has already been taken here. And C3's entry cites the per-crossfade-frame
`resolveFxFixtureKeys` walk as part of the cost; that walk is now cached, so C3 should be
re-measured rather than implemented against the old premise.

*(The first of those two predictions was wrong, and instructively so — see the C2 block below.)*

**2026-08-24, selwyn.local, JDK 25** — sweep item C2 (reflective property access). Median of four
runs per stage, all captured back to back in one sitting. `[colour-beat]` is new in this round, so
its "before" is the same session, not a historical figure.

```
                  before        C2a (catalogue)   C2b (indexed lookups)
[beat]        p50 311µs         96.5µs   −69%     97.5µs      —
              alloc 1 107 767   355 020  −68%     352 449     —
[wall]        p50 311.5µs       107µs    −66%     93µs        —
              alloc 1 100 544   346 745  −68%     343 922     —
[colour-beat] p50 356µs         203µs    −43%     241.5µs     — (noise, see below)
              alloc 1 099 724   719 647  −35%     712 227     −1 %
[chase-beat]  p50 965µs         948.5µs  —        961µs       —
              alloc 3 354 327   3 377 335 —       3 354 404   —
[chase-wall]  alloc 1 038 581   1 069 362 —       1 040 671   —
[crossfade]   p50 734.5µs       643.5µs  −12%     594µs       −8 %
              alloc 1 353 139   1 052 023 −22%    1 020 553   −3 %
```

**The win is the wrap, not the scan the item was named after.** `Fixture` computed
`fixtureAttributes` and its `@FixtureType` in *instance* initializers, and `FixturesWithTransaction`
binds a fixture to a tick's transaction by constructing a new instance — so every touched fixture
re-ran a full `memberProperties` scan 50×/s. `wrappedFixtureCache` deduped within a tick and
therefore hid this completely from anyone reading that code. Hoisting the scan to a per-class
`FixtureAttributeCatalogue` took two thirds of `[beat]`'s entire per-tick allocation.

**C2b — replacing the five `fixtureAttributes.find {}` scans with indexed lookups — did not
move anything measurable**, and is recorded here as a null result rather than dropped. A linear
scan over nine attributes is simply not where the time was; `[colour-beat]`'s p50 varied 171–270 µs
across the four runs, which swamps it entirely. The change was kept for the O(1) lookup and because
it removes the last linear scans from the tick, not on the strength of a number. The gated
follow-on (`KProperty1.call` → `.get`) was **not** done: C2b's null result is good evidence the
remaining cost is not in that resolution either.

`[chase-beat]`/`[chase-wall]` staying flat is a *passing check*, not a disappointment — it is what
falsifies the model if it fails. That rig drives `RgbwPixel`, a `FixtureElement`, which does not
extend `Fixture`; it constructs no `Fixture` per tick and its elements were already served by a
per-class catalogue. Its 3.35 MB/tick remains C6's Fisher-Yates. Scenario 2's KDoc claimed to
measure C2 and was corrected in the same change.

`[crossfade]`'s allocation **is** readable this time, unlike under C1. The before and after ranges
are disjoint (1.309–1.400 MB vs 1.016–1.055 MB) rather than overlapping inside one noise band, so
the ~22 % drop is real — it is the same 168 `HexFixture` wraps, paid per frame. C3 should be
re-measured against this block, not the C1 one.

**2026-08-26, selwyn.local, JDK 25** — sweep item C3 (crossfade republish). Median of four runs
each side, captured back to back in one sitting. The re-measured "before" (left column) confirmed
the item's premise was only partly spent by C1/C2: `[crossfade]` still ran the winner-set resolve,
the FX-coverage walk and a duplicate flat `state` map per frame.

```
                  before          after C3
[beat]        alloc 350 837       351 141    —
[wall]        alloc 341 370       341 389    —
[chase-beat]  alloc 2 191 780     2 196 535  —
[chase-wall]  alloc 1 040 916     1 040 382  —
[crossfade]   alloc 1 033 168     900 663    −12.8%
[colour-beat] alloc 704 795       700 786    —
```

The −12.8 % on `[crossfade]`'s per-frame allocation is the honest size of C3's cuts (winner maps
carried forward on weight ticks, FX coverage cached on a mutation-bumped epoch, the flat
`Key`-keyed composition map made lazy, plus the review round's `applySpecificity` fast path and
compound-`Key` removals) — and the figure is *readable*: the before runs varied by 93 bytes, the
after runs by 14 kB, nothing like the 100 kB band C1 saw. Every other scenario is flat, as it
should be — none of them tick fade weights.

**The timing columns from this capture are deliberately not recorded.** The after-runs' p50
varied 485–975 µs on identical `[crossfade]` code (and the *unchanged* scenarios drifted the same
way — `[chase-wall]` p99 spiked to 11.5 ms), so that column measured the machine, not the change.
An earlier same-sitting capture with quieter timings read `[crossfade]` p50 as flat (612 → 608 µs):
the frame's remaining time is what a weight tick genuinely must redo — recomposing 336 keys and
writing ~168 moved colour fallbacks — which is C6's target, not C3's. The half of C3 no
single-threaded benchmark can see is the lock: everything the item removed ran inside
the Tier 4 publish lock (now `CascadePublisher`'s), which programmer writes contend for.

Two capture notes. Absolute numbers this session are ~40 % below the 2026-08-24 session across
every scenario, unchanged code included — the same environment effect the C0 block warns about.
And the crossfade rig runs its `FxEngine` without `start()`, so the provenance emit computes
provenance *synchronously inside every measured frame* rather than coalescing as it does live —
`[crossfade]` numbers include a per-frame provenance recompute a real desk pays ~20×/s at most.

**2026-08-26 — sweep item C4 (palette colour-cache versioning): no comparison taken, and why.**
C4's cost lives on the *invalidation* path — a palette edit re-resolving `pal:` colour parameters,
and the DB read that resolve opens — and none of the five scenarios has a `pal:` parameter in it.
The harness's FX are the frozen `testsupport/TestFx.kt` copies, which do not go through
`TypedParams` at all, so nothing here calls `colourSourceVersion` once, let alone 50×/s. A
before/after pair would have measured run-to-run noise and then sat in this section looking like
evidence. What C4 would need is a sixth scenario — FX with palette-referencing colour
parameters, ticking across a palette edit — which nobody has needed enough to build; its unit
coverage is the load-count assertions in `PaletteColourSourceTest`, and its rig behaviour is
`FU-MANUAL-FX-TEMPLATE-COLOUR` step 4.

**2026-08-26 — sweep item C5 (timed-layer fires, `CueApplyData` builders, Look-edit republish): no
comparison taken, and why.** Every cost C5 removes sits off the FX tick — a timed layer's fire
coroutine, the DB reads a route thread pays building `CueApplyData`, and the per-cue transaction a
Look edit used to open. `FxEngineBenchmark` drives `FxEngine` tick and crossfade-frame paths
directly and never activates a cue through `CueStackManager`, so all five scenarios are structurally
blind to it: a before/after pair would have measured run-to-run noise. The unit coverage is
`CueApplyDataBuilderTest` (the one builder carries every field, and GO and standalone apply agree)
and `TimedLayerFireCookTest` (a Look edit between two fires survives the next one — the memo's
staleness hazard). Measuring C5 properly would need a scenario that GOes a cue holding a recurring
timed layer and counts queries, not µs.

**2026-08-26, selwyn.local, JDK 25** — sweep item C6 (per-tick allocation bundle). Median of
**eight** runs each side, all in one sitting; the "before" side ran from a `git worktree` at the
same commit rather than a stash, so the working tree was never disturbed.

```
             p50                      allocBytes/tick
[beat]        98 →  101 µs      349,245 →  319,079   (-8.6%)
[wall]        98 →   92 µs      341,233 →  309,562   (-9.3%)
[chase-beat] 640 →  360 µs    2,191,854 →  921,775  (-57.9%)
[chase-wall] 274 →  329 µs    1,038,583 →  925,855  (-10.9%)
[crossfade]  556 →  494 µs      908,334 →  748,256  (-17.6%)   per *frame*
[colour-beat] 224 → 220 µs      720,396 →  671,705   (-6.8%)
```

`[chase-beat]` is the headline: its per-tick allocation drops by well over half, because that
scenario is the one with 240 elements per group and it was building a synthetic
`DistributionMemberInfo` *and* an `FxContext` for every one of them on every tick. Caching
both per (expansion, Order) removes essentially all of it. `[crossfade]`'s 160 kB is the row
copies and the re-cook a weight tick no longer pays.

**`[chase-wall]`'s p50 went the wrong way and is not explained.** Eight runs a side puts the
medians at 274 → 329 µs while its allocation falls 11%, and the two sides' ranges (264–327 before,
255–459 after) overlap heavily. It is the least trustworthy window in the suite — 500 ticks rather
than 1200, so the least JIT-warmed, and its p99 swings 20× run to run. The obvious hypothesis, that
the now-long-lived `FxContext` array is read from old-gen memory instead of a hot TLAB, does
not survive `[chase-beat]` improving 44% on the same structure over twice as many elements. Left
recorded rather than explained; if it matters it needs the quieter measurement `FU-TEST-FX-BENCH-CI-GATE`
is waiting on anyway.

Both `[beat]` and `[wall]` move about 9% on allocation despite being single-fixture `SliderTarget`
rigs with no group expansion at all — that is the `resetActiveAttributes` scratch reuse, which is
the only part of C6 those two scenarios can see.

**2026-08-26, selwyn.local, JDK 25** — sweep item C7 (`emitStateUpdate` makes cue apply O(N²)).
Both sides in one run of the new `cue spawn cost` scenario: 168 FX put up on a fresh engine,
8 samples a side after 3 warmups, engine and instances built outside the timed window.

```
              p50        p99        mean       allocBytes/spawn
[spawn-each]  8,519 µs   14,724 µs  8,704 µs   7,353,990
[spawn-batch]   106 µs      163 µs    112 µs     162,843
```

~80× on p50 and ~45× on allocation, for the 168-FX case. The shape is the point rather than
the multiplier: `[spawn-each]` is quadratic, so the factor grows with the cue — every `addFx`
re-sorted the snapshots *and* rebuilt an `FxInstanceState` for every FX already up, each with
a group / multi-element lookup. A batched add pays that once.

The five tick scenarios are structurally blind to this and were confirmed flat; their numbers from
this session are not recorded, because `--rerun-tasks` compile load was running alongside them and
their p99s (`[chase-wall]` 19.8 ms) measured the machine. C7 does not touch a tick path — `insert`
does exactly what `addFx`'s body did, and the one rebuild still lands before anything the
calling flow publishes.

**2026-08-27, selwyn.local, JDK 25** — sweep item C8 (cook-internal repeated work), on the new
`layer stack cook cost` scenario: a three-layer stack (a 40-row Look bound to a 168-head group, a
two-row palette layer, a Look holding 24 head-bound FX) cooked 200 times after 40 warmups.
No tick scenario reaches [`CueComposer`] at all, which is why C8 needed a sixth rig rather than a
before/after on the existing five.

```
                          p50        mean       allocBytes/cook
[cook-split]  before      1,937 µs   2,115 µs   3,509,218
[cook-split]  after       1,312 µs   1,569 µs   2,299,004
[cook-once]   after       1,041 µs   1,074 µs   2,201,491
```

Two separate wins, and the table separates them deliberately. **`[cook-split]` before → after** is
the per-row and per-head hoisting *inside* `applyLayer`, which both arms share — the allowed-set
and target expansion off the row loop and onto a per-layer `LayerTargets`, the palette intent
parsed per row rather than per head, and `PaletteResolver` walking the head's attribute catalogue
once instead of twice. That is ~32 % of the cook and ~35 % of its allocation. **`[cook-split]` →
`[cook-once]`** is the consolidation: one pass over the stack, one `contributingLayers` sort
instead of three, each Look snapshot read once, and the layer's targets expanded once for both
halves rather than once each. Another ~20 %.

Read `[cook-once]` as the real number, because after C8 **nothing calls the split pair any more** —
the programmer recook and the hold registry's bring-on (`CueHolds`, every GO and loose press) all take
`cookAll`. `[cook-split]` is kept as the arm that carries the historical shape, so the scenario
stays a self-contained before/after instead of depending on this block.

The part the benchmark cannot show is the one worth having: rows and FX now come out of the
*same* resolved snapshots, so a Look edited between the two reads can no longer land its rows and
its FX on stage from different versions of itself.

The first `[cook-split]` "before" run of the session read p50 = 2,754 µs / p99 = 29 ms; the figure
above is the second, quieter run. Treat the p99 column on this scenario as unusable — the cook
allocates ~2-3 MB a time, so GC lands inside the timed window at this repeat count.

The five tick scenarios were run either side and are flat, as they must be: C8 touches no tick
path. `TypedParams`' cache fix is the one part of C8 that *is* per-tick, and it is invisible here —
it only bites an FX whose colour parameter is blank, which no benchmark rig has.

**2026-12-27, cloud container (4 cores), JDK 25** — a strobe steps across a fade (stepped-channels session 1).
Median of three runs each side, alternated in one sitting. The rig has no strobe rows, so it shows what the change
costs a fade that has none:

```
[crossfade] before p50=675µs mean=861µs allocBytes/frame=826303
[crossfade] after  p50=617µs mean=678µs allocBytes/frame=842174
```

With a strobe row for each of the 168 heads in both cues, added to the rig for the measurement only (two runs a
side), p50 went from 1175 and 1229 µs to 846 and 938 µs: a stepped strobe is written when it changes, not every
frame. With the outgoing cue's 168 shutters closed, so that its dimmers are left out of the fade, p50 was 1325, 1434
and 1358 µs against 1051, 1231 and 1137 µs for the same rig open (three alternated runs, a later and slower
sitting), and allocation about 1090 kB a frame against 930 kB.

**2026-12-27, cloud container (4 cores), JDK 25** — every other slider steps where it has to (stepped-channels session 2).
Median of eight runs each side, alternated in one sitting, three with the old tree first and five with the new:

```
[crossfade] before p50=855µs mean=1045µs allocBytes/frame=834144
[crossfade] after  p50=881µs mean=1084µs allocBytes/frame=826866
```

The p50s ran from 791 to 1131 µs before and 752 to 1174 µs after, so the difference is inside the noise. The rig has no
slider that steps: this is what the change costs a fade that has none.

**2026-12-30, the operator's Mac in an agent sandbox, JDK 25** — a GO during a fade starts from what the stage
shows (cue-transitions session 2). Median of four runs each side, all of the old tree's first:

```
[crossfade] before p50=456µs mean=488µs allocBytes/frame=800370
[crossfade] after  p50=420µs mean=436µs allocBytes/frame=799475
```

A frame's work is the same on both sides, so the difference is the machine's. What the change costs is at the GO,
which composes the cue layer once or twice more, and the benchmark has no GO during a fade.

**2026-12-30, the operator's Mac in an agent sandbox, JDK 25** — a cue's transition lanes play (cue-transitions
session 3). Median of four runs each side, alternated in one sitting. `[crossfade-lanes]` is new: the same rig and frames
on a plan with an Up, a Down and a Colour lane and 40 fixtures with a lane of their own:

```
[crossfade]       before p50=711µs mean=1255µs allocBytes/frame=818678
[crossfade]       after  p50=728µs mean=1753µs allocBytes/frame=797350
[crossfade-lanes] after  p50=864µs mean=1581µs allocBytes/frame=810962
```

The machine was busy: `[crossfade]`'s p50 ran from 592 to 913 µs before and 570 to 856 µs after, and p99 from 7 to 44 ms, so
the timings show only that neither variant is far from the old frame. The `[crossfade]` allocations do not overlap (806 to
827 kB before, 786 to 798 kB after).

**2026-12-31, the operator's Mac in an agent sandbox, JDK 25** — heads start one after another and colour goes round the wheel
(cue-transitions session 6). Median of four runs. `[crossfade-rolled]` is new: 168 heads, each on a slot of its own:

```
[crossfade]        p50=766µs  mean=1108µs allocBytes/frame=778303
[crossfade-lanes]  p50=1436µs mean=2253µs allocBytes/frame=805125
[crossfade-rolled] p50=1530µs mean=2077µs allocBytes/frame=916438
```

The machine was busy (`[crossfade-rolled]`'s p50 ran from 1088 to 2185 µs, `[crossfade-lanes]`'s from 972 to 2027), so read the order and not
the sizes. A rolled frame allocates about 110 kB more than one on lanes.

## The soak harness

`scripts/soak/` (Node 24, the repo's `.nvmrc`, for `node:sqlite`'s `backup`; no dependencies) starts the desk's fat jar on copies of a data folder, drives a
show, and times each GO from the moment its message leaves the harness to the first Art-Net frame in which its
stack's *probe* moved towards the new cue's value. It is the baseline for [`go-latency-plan.md`](plans/completed/go-latency-plan.md) §3.

```bash
./gradlew shadowJar
node scripts/soak/soak.mjs --project "Sleeping Beauty"                      # every scenario, three runs of a minute
node scripts/soak/soak.mjs --project "Sleeping Beauty" --scenarios warm,edit --runs 1
node scripts/soak/soak.mjs --project "…" --build main=../main/build/libs/lighting7.jar --build branch=build/libs/lighting7.jar
node scripts/soak/soak.mjs --project "…" --scenarios warm,behind,screens --soak 240   # a four-hour soak
node scripts/soak/soak.mjs --report build/soak/<run>/results.json                     # the report again
node --test 'scripts/soak/test/*.test.mjs'
```

`--source` is the database to copy (the installation's by default), `--stacks` the stacks to drive (else chosen from
the surface's bindings, below), `--doors` any of `rest,osc,xtouch`, `--seconds` a scenario's length and `--starts`
how many fresh desks the first GO is measured on. The report goes to stdout and everything else, each desk's data
folder and log included, under `build/soak/<time>/`. An agent's sandbox refuses writes to a `.git/config` inside the
worktree, which the sync scenario's working tree makes, so there pass `--work` a folder under `$TMPDIR`. A Mac must
stay awake for a run: a sleep in the middle stalls the harness, and its times with it (`caffeinate -s`).

**What it does to the copy, and what it never does.** The source is only read, through SQLite's backup from a
read-only connection; a desk is never started on it. In the copy every universe unicasts to `127.0.0.1` (a machine
override as well as the column), sync remotes and auto-sync are cleared, OSC is off until the harness turns it on
bound to loopback, the first admin's password becomes `soak-harness`, and sessions are dropped. Each desk's
`local.conf` turns off the cloud, Sentry, MCP and updates, binds REST to loopback, and points `java.io.tmpdir` and
JGit's config at the copy. The harness stops only the processes it started, through `POST /install/quit` first. It
binds `127.0.0.1:6454` before any desk starts, so a desk's shared Art-Net socket falls back to an ephemeral port and
sends there; it refuses to start if anything else holds it.

**Probes.** A first desk on the copy patches one generic dimmer per stack under test at the top of the universe with
most room on subnet 0, where the patch route puts every patch (`soak-probe-N`), and writes a row on every cue of its stack setting it full and zero by turns. The probe crossfades as its
cue does (a row's own fade of 0 means none is set, not a snap), so a GO is timed to the first change *towards* its cue's
value: whatever is left of the fade before moves the probe the other way. Every run then starts from a fresh copy of that prepared folder.

**The pretend X-Touch.** `soak.surfacePort` in `local.conf` makes the desk's MIDI one `LoopbackMidiAccessSource`: a
port named as an X-Touch Compact that takes MIDI bytes as UDP datagrams on that loopback port and sends the desk's
feedback back to whoever sent last. It replaces platform MIDI rather than sitting beside it, so a harness desk never
opens a real surface on the machine, and `MidiDeviceRegistry` skips its CoreMIDI and `javax.sound.midi` debug
listing for it too (under a sandbox that listing has held a harness desk's start for minutes). A desk without the key never builds it. `soak.localSyncRepos` lets a `file:`
remote sync, as the tests' `State(localSyncRepos = true)` does, so the sync scenario runs against a bare repo the
harness makes. Neither key is in `example.local.conf`.

**Stacks and controls** come from the show's own bindings. The first stack is the one whose GO shares a layer with a
level fader on a one-channel fixture and a flash (or pad), the longest of those; a stack in the running order counts
the show's GO, and the harness keeps the playhead on it. The second is a busk stack with its own GO, so its starts
never move the playhead.

**Scenarios** (`lib/scenarios.mjs`), each after unmeasured warm-up GOs through every door except `first-go`:

| Scenario | What runs |
|---|---|
| `first-go` | a fresh desk per start, signed in and the GO pressed on the surface as soon as the desk has opened it; before it only the poll of `GET /perf/midi-latency` that waits for the surface (and, when the GO goes by OSC, the `PUT /install/osc` that turns OSC on), no read of the show |
| `warm` | GOs through each door in turn |
| `edit` | a GO 10 to 120 ms after a cue in the stack (neither live nor next) is saved |
| `behind` | a fader, a flash and the other stack's GO pressed 4 ms after a GO, timed until each acts |
| `sweep` | a touched fader swept every 10 ms while GOs crossfade |
| `screens` | four screens with sockets open re-reading the show's GETs beside GOs |
| `sync` | the show synced by hand beside GOs, edits and playhead crossings, over and over: an edit to send, nothing new, another desk's change left waiting (the warm-up turns the show on), and that change taken with its review's token, one cue and ten by turns |
| `sync-venue` | the show's venue the same way: nothing new, another desk's version left waiting, and that version taken. A show on no venue has nothing to time here |
| `sync-auto` | the show and its venue on auto-sync at its shortest interval, a minute, half a minute apart, while another desk pushes a cue change and a venue version to them; nothing is synced by hand. It lasts at least three minutes, in which each project ticks about twice; give it ten (`--seconds 600`) |

The other desk is a clone of the harness's bare repo (`lib/peer.mjs`), which edits a record's canonical JSON as text, so that only
the field it means to change differs. The sync scenarios label every sample with the sync it fell in, and their report sets each
p95 during a sync beside the p95 outside one.

No GO is pressed inside the 400 ms cooldown or during an automatic follow. A press with no change within 3 s is
counted as missed, not timed. Beside the harness's own times the report gives the desk's histograms over the run
(`GET /perf/desk`, differenced): the snap-write wait inside `apply()` with its p99, the writer's queue, the surface's
input queue and handling (a press split where its cue is on stage), its lights and motors from queued to sent, the writer
connections per press, and every sync run's writer holds by phase. It also gives the longest gap between frames,
ERROR and `SQLITE_BUSY` lines in the desk's log, each run's GO p95 and the spread between runs, and for a soak, ten-minute
windows with heap, threads and WAL size.

**Adding a scenario:** write `async function name(run, { seconds })` in `lib/scenarios.mjs`, starting with
`await run.warmUp()`, measure GOs with `run.go(door, stack)` and anything else with `run.sample(kind, {door, ms})`,
then add it to `SCENARIOS` and `RUNNERS`, and a label for any new kind to `KIND_LABELS` in `lib/report.mjs`.

**Limits.** The sync scenarios' repo is a folder on the same disk, so what a run waits for on the network is not in their
times; a sync with the cloud lasts longer and overlaps more GOs. No real USB MIDI: the pretend surface skips the operating system's MIDI layer, and on Windows the
`javax.sound.midi` layer the hall PC uses. A frame is timed when the harness receives it, so its times include one
loopback hop and the frame cadence (a change waits for the next frame the desk sends). A GO's time also includes its fade's first visible step, since the
probe crossfades with its cue: about 1/255 of the fade, up to the next 16 ms tick, so times compare only between runs of the same cues. A flash bound to a pad
answers on its LED only when the press changes what the LED shows, so some presses have no answer. The times compare
only with others taken on the same machine: a Mac's with a Mac's, a cloud container's with a container's.
