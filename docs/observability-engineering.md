# Observability — Sentry

The desk reports errors, logs, run sessions, traces and metrics to Sentry (`lighting7-kotlin`, EU
region), and its browsers report errors, sessions, traces, replays, feedback and metrics to
`lighting7-react` through the desk (§"The browser"). The plan is
[`plans/completed/sentry-plan.md`](plans/completed/sentry-plan.md).

## The switch

Telemetry is an **install setting**, admin only and machine-local (plan D1):

- `GET /api/rest/install/telemetry` answers `{enabled, release, environment, tracesSampleRate,
  browserDsn, replaysSessionSampleRate, replaysOnErrorSampleRate}` to any caller, signed in or not, on either listener — the frontend reads it before
  sign-in. The
  auth gate exempts the **GET only**: an exempt path carries no user, which `requireAdmin` reads as
  allowed, so a method-blind exemption would let a signed-out `PUT` through.
- `PUT /api/rest/install/telemetry` `{enabled}` is an admin's — the *Send diagnostics* switch on
  Install settings → General, shown to admins only. It stores the choice in `telemetry_settings`
  (one row, never synced), fires `installChanged`, and starts or stops Sentry without a restart;
  the tunnel refuses and stops forwarding at once, and every open browser stops its own Sentry on
  the `installChanged` frame. Off withdraws consent for what is already queued too: once the SDK
  has flushed (2 s at most) the backend's disk cache is deleted, and so is the tunnel's spool.
- An install that has never chosen reports from a `DEV` build and not from a `RELEASE` one.
- `sentry.enabled = false` in `local.conf` turns it off whatever the choice says; `enabled` in the
  GET answer is that combination.

`telemetry/TelemetrySettings.kt` holds the setting and lives in `State`. Sentry itself
(`telemetry/SentryRuntime.kt`) is started only by `Application.module()`, right after `State` —
which opens the database the choice is stored in — and never by `State` or `moduleWithState`, so
the test suite never meets it. `TelemetryTest` asserts that.

## Configuration

```hocon
sentry {
    dsn = "…"               # application.conf: the lighting7-kotlin DSN (public, not a secret)
    enabled = true          # local.conf can force off
    tracesSampleRate = ""   # empty: 1.0, or 0.2 in `release`
    idleSyncSampleRate = "" # an auto-sync run that changed nothing; empty: tracesSampleRate
    environment = ""        # empty: `release` for a RELEASE build, else `development`
    browserDsn = "…"        # application.conf: the lighting7-react DSN, all the tunnel forwards to
    replaysSessionSampleRate = ""  # empty: 0.1, or 0 in `release` (plan D13)
    replaysOnErrorSampleRate = ""  # empty: 1.0
}
```

`scripts/cloud-session.sh` writes `environment = "cloud"`. The release is
`lighting7@<version>+<shortSha>` from `BuildInfo` (D10). Only CI bakes a commit into `BuildInfo`
(`build.gradle.kts` keeps it out of local builds' inputs on purpose), so a non-packaged run with none
takes its working directory's `git rev-parse --short HEAD` at startup (`DevCommit`), and goes
without a suffix if that is not a checkout.

## What is sent

| What | From | Level |
|---|---|---|
| Issues | a logged `ERROR` (the logback `SentryAppender`, attached in code after init), and uncaught exceptions | error |
| Logs | every log line at `INFO` and above | — |
| Breadcrumbs | log lines at `INFO` and above, and the SDK's own errors (a failing transport) | — |
| Sessions | one per desk run: started at init, ended at `ApplicationStopping` — release health counts desk runs | — |
| Stall reports | `ArtNetStallWatchdog`, while an Art-Net transmit thread is stalled, at most one a minute (§"The Art-Net stall watchdog") | warning |

`DEBUG` never leaves the machine, so the `uk.me.cormack.lighting7.midi` debug logger stays local.
Logging from `io.sentry.*` and from the `telemetry` package is never sent (`LocalOnlyFilter`), and
the SDK's internal logger turns its own errors into breadcrumbs rather than log lines (D15): a
transport failure logged at `ERROR` would go round through the appender.

A logged `ERROR` is the one way a handled failure becomes an issue. StatusPages does not capture;
its catch-all and its database-error branch log under the call's scope (§"Tracing"), which adds the
`listener` tag (`local` / `public`) and the user — the desk account's **uuid and role**, nothing
else (`sendDefaultPii` stays off).

Logs take the scope's attributes, not its tags: besides release, environment and `server.address`
(the machine), each carries an `install` attribute, set on the global scope beside the tag.

Every event carries the tags `install` (install uuid), `machine` (friendly name, following a
rename), `packaged`, and `boot_phase` until the show is ready, and the context `project` (uuid and
kind, never the name) from the first ready boot and every switch.

The session sits on the root isolation scope, which every thread's scope fork shares. Turning
telemetry off and on again without a restart starts a new session, but a thread that already held a
fork keeps the ended one, so that run's release-health counts are approximate; its events are not
affected.

Offline, envelopes queue in `<appDataDir>/sentry/<dsn hash>/` (300 at most), and shutdown and flush
wait at most 2 s each, so a desk with no route out still quits promptly. The queue is sent each time
Sentry starts — at boot, or when the switch is turned back on — by
`SendCachedEnvelopeFireAndForgetIntegration`, which `SentryRuntime.resendDiskCache` registers: on the
JVM nothing else ever reads the cache, and the SDK has no connectivity signal there, so a desk that
regains its route mid-run sends the backlog at its next start, not at once (`DiskCacheResendTest`).
A shutdown keeps the queue; turning the switch off deletes it (§"The switch").

## What is not sent (`SentryFilters.beforeSend`)

- A `CancellationException`, a closed channel, or an `IOException` saying the connection was reset,
  a broken pipe or (on Windows) forcibly closed or aborted — anywhere in the cause chain.
- Anything StatusPages answers with a 4xx (`isClientErrorException` in `plugins/ErrorHandling.kt`,
  which must name every exception a handler there turns into a client error) — but only on an
  event StatusPages' own logger (`error-handling`) raises while handling a request, which the
  call's scope marks with the `listener` tag. The same exception logged at `ERROR` by a route that
  answers 500 (a `SerializationException` in a cloud-sync import), or by background work, is a
  fault, and is sent.

A log line marked `USER_SCRIPT` (`telemetry/SentryFilters.kt`) is a failure in an operator's own
script: it is sent at level `warning` with the tag `origin: user-script`. Mark a log call with it
only when the failure is in the script, and never put the script's source in the message. Today
that is the cue-trigger script runs in `CueTriggerManager`; compile errors are returned to the
editor as diagnostics and never logged at `ERROR`, so they never reach Sentry.

## Scrubbing

`TokenScrubber` runs over every event (message, its parameters, exception values, breadcrumbs,
request URL and query), every breadcrumb, and every log's body and string attributes. Its patterns
are `src/main/resources/telemetry/secret-patterns.json`, the one list of what is secret: the
browser's scrubber (`frontend/src/lib/sentryScrub.ts`) compiles the same file. It redacts:

- GitHub tokens: `ghp_`, `gho_`, `ghu_`, `ghs_`, `ghr_`, `github_pat_`.
- ngrok authtokens, by shape (`<digit><20+ alphanumerics>_<15+ alphanumerics>`) and by key
  (`authtoken: …`, `NGROK_AUTHTOKEN=…`, `--authtoken …`).
- `Bearer …` credentials, keeping the scheme.
- The one-time token in `/auth/reset/{token}` and `/auth/device/{token}`, and in the pages' own
  `/reset/{token}` and `/device/{token}` at the start of a path or right after a host — never a
  path that merely has a `device` segment further in (the fixture's negative cases use
  `/api/rest/surfaces/device/start`), whose transaction `beforeSendTransaction` would otherwise drop.
- OAuth `code=`, `state=` and `token=` query parameters, and `access_token` / `refresh_token` /
  `id_token` values.
- The `lighting7_session` cookie.

Add a pattern there when the desk starts handling a new secret, with a case in
`src/test/resources/telemetry/scrubCases.fixture.json`. Both `TokenScrubberTest` and
`sentryScrub.test.ts` run every case and fail on a pattern no case exercises; the two scrubbers
apply a match the same way (group 1 kept, the rest replaced), and those shared cases are where they
are kept in step. A pattern must mean the same in Java and JavaScript regex: no inline flags such as `(?i)`
(set `ignoreCase` instead).

## Tracing

Everything below checks `Sentry.isEnabled()` first and otherwise does nothing, so the suite — which
never starts Sentry — runs untouched; `TracingTest` proves it, and drives the rest against an
in-process Sentry whose transport sends nothing (`withTestSentry`).

### Where transactions start

| Transaction | Op | Started by | Spans |
|---|---|---|---|
| A call under `/api/` | `http.server` | `plugins/SentryTracing.kt` | DB, outbound HTTP, the operations below |
| A gesture WS frame | `websocket.message` | `traceMessage` in the socket loop | the same |
| Boot | `app.boot` | `module()` | `boot.phase` `starting` (with `db.init`, recorded before Sentry started), `show_init` (with `fx.compile`, a child per FX whose `cache` is `memory`, `disk` or `compiled`: the
parallel workers' threads hold no scope, so the cache lookup is this attribute rather than a
`cache.get` span), `fixtures` (`show.fixtures`, `show.prewarm`, and the phase `warm_up`, so `fixtures` includes its time; `warm_up` has no children, since its work runs on `ShowWarmUp`'s own scope) |
| Cue GO | `cue.go`, from before the GO's read; an advance that stays or releases at the end is one too | `CueStackManager.goSpan`: `activateEntry`, `advanceStack`, `activateAtFirstCue` | `cue.compose`, `cue.spawn`, `cue.events` (what follows the light runs in the follow-on queue, outside the span); tag `cue.door` |
| Project switch | `project.switch` | `ProjectManager.switchProject` | `project.unload`, `project.load`, `project.start`, `project.notify` |
| Sync run | `sync.run` | `RemoteSyncEngine.runSync` | `sync.export`, git `http.client`, `sync.diff`, `sync.apply` |
| Venue operations | `venue.publish`, `venue.update`, `venue.extract`, `venue.detach`, `venue.attach` | `venue/` | `venue.diff`, `venue.snapshot`, `venue.behind`; `venue.dry_run` marks the review |
| Script compile | `script.compile` | `Show.script`, on a miss in the show's own cache | `cache.get` on the compiled-jar cache, with `cache.hit` |
| MCP call through the cloud | `mcp.relay`, `mcp.call` | `cloud/McpRelay.kt` | the `mcp.server` span below |
| MCP tool call | `mcp.server` span, `tools/call <tool>` | `McpProtocol` | under the relayed call's `mcp.relay` |
| OSC message | `osc.message`, named by the address pattern it matched (`/lighting7/stack/{stack}/go`), else `unknown address` or `bad packet` | `OscHandler.handle`, on the OSC collector | `osc.resolve` (its DB spans), `osc.dispatch` (a GO's `cue.go`); tag `osc.outcome`, data `osc.queued_ms` (receipt to the collector) |
| Surface press or release | `surface.input`, named `surface press` or `surface release` | `SurfaceInputRouter.route`, on the device's collector | `surface.resolve` (a press's binding), `surface.dispatch` (a GO's `cue.go`, its DB spans); tags `surface.device` (the profile's type key), `surface.function` (what a press was bound to do, `go`) and `surface.outcome`; data `surface.queued_ms` (device thread to the collector), `surface.writer_takes`, `surface.to_cue_ms` (to its first cue on stage, for a press that made a GO) |

A `sync.run` also carries **how long it held the writer connection**, the longest single hold in each phase, in
milliseconds: `sync.writer_hold.snapshot_ms`, `…import_ms` (a pull's, or a venue version's), `…sync_state_ms`,
`…reload_ms` (the show's, after a pull) and `…other_ms` (its config, log and conflict session). A phase that never
took the writer has no value. A failed run has them too. `state/WriterHolds.kt` times them whether or not the run
is sampled, from taking the connection to giving it back, and leaves out the wait for it.

An HTTP call is continued from the caller's `sentry-trace` / `baggage` and named by its **route
template** (`GET /api/rest/auth/reset/{token}`), never the raw path. A call no API route took — a
404, or a path that fell through to the UI's catch-all — is dropped. Each call runs under a scope
forked fresh from the root, traced or not (a WebSocket upgrade has none: each of its frames is
forked on its own), so an error StatusPages logs carries the call's
`listener` tag, user and trace; the plugin is installed first in `moduleWithState` so that its
pipeline phase sits outside StatusPages'. A WS message's scope is forked per message too, and puts
`listener` on the transaction only, so the 4xx drop above stays a request's.

A span or transaction that ends in an exception is `internal_error` with the exception attached —
unless the exception is a refusal the caller is answered with a 4xx for (`isClientErrorException`,
D12), which sets that status and attaches nothing.

The operations in the table join the request or message that runs them as a child span. Started
from nowhere traced — the auto-sync scheduler, a MIDI GO, the auto-advance timer — they are their
own transaction. A cue GO is REST, MIDI or OSC, never a WS frame.

An OSC message's name is the table's pattern, never the address it carried, so a trace never holds a
show's stack or cue names. Its status follows the log's outcome: `not_found`, `invalid_argument` for
ambiguous and bad messages, `failed_precondition` for a refusal, `internal_error` for a failure.

A surface input's name is one of two constants and its tags are compiled keys, for the same reason. A fader, an encoder, a layer button or a touch is never a transaction: they are continuous, as the
continuous WS frames are.

A `cue.go` carries `cue.door`, read from the write origin the door set (`telemetry/CueDoor.kt`): `surface`, `osc`,
`mcp` (a Claude grant through the cloud), `web` (a REST call, or a local MCP call on an account's session) or `desk` (a GO nobody pressed: a follow, a reload's re-GO). Inside a sampled press or
message it is a child span, so the root already says; standing alone, its press sampled out, the tag still does.

`surface.writer_takes` is how many times the input took the writer connection on its own thread
(`perf/PressClock.kt`, counted where Hikari hands the writer over): work the input hands to another thread is not
in it.

### Sampling

`TraceSampling.sample` is the `tracesSampler`:

| Transactions | Rate |
|---|---|
| `app.boot`, `cue.go`, `sync.run` | always. When the request around one was sampled out, the operation stands alone as its own transaction rather than joining it, so it is still kept |
| an auto-sync `sync.run` that changed nothing (`NO_OP`) | `sentry.idleSyncSampleRate`, or `tracesSampleRate` when empty, decided as it is sent (`TraceSampling.keepSyncRun`): the outcome is only known at the end. A manual run, a failed one, or one that pulled or pushed is always kept |
| `websocket.message` of a continuous or snapshot type | never — the frame is handled with no Sentry work at all |
| `osc.message` | `tracesSampleRate`, and never more than five a second (`OscHandler.TRACE_BUDGET_PER_SECOND`): past the budget a message runs untraced, so a sender flooding the listener cannot spend the quota |
| `surface.input` | `tracesSampleRate`, and never more than five a second across every surface (`SurfaceInputRouter.TRACE_BUDGET_PER_SECOND`, the same `TraceBudget`). A fader sweep spends none of it, since moves are never traced. A GO a sampled-out press made is still kept, as its own `cue.go` |
| everything else, a gesture frame included | `tracesSampleRate`: 1.0, 0.2 in `release`, or `sentry.tracesSampleRate` |

The caller's sampling decision is not inherited, and its baggage loses `sentry-sample_rand` and
`sentry-sample_rate` before the trace is continued (`withoutSamplingInputs`): the SDK would
otherwise draw the call's sampling number from them, so any caller could choose to be sampled.
Errors are never sampled: a sampled-out transaction does not stop its errors being sent.

`TraceSampling.WS_MESSAGES` classifies every inbound frame type, and `TraceSamplingTest` fails until
a new one has a row:

| Kind | Frames |
|---|---|
| Continuous (never) | `updateChannel`, `programmer.set` / `setColour` / `setPosition` / `patchLayer` / `keyStack`, `updateFx`, `surfaceScaler.setGrandMaster`, `grandMaster.set`, `speedMasters.setBpm` / `tap` / `requestBeat`, `windows.announce` |
| Snapshot (never) | every state request a client sends on connect (`channelState`, `programmer.state`, …) |
| Gesture (sampled) | the rest: selection, hand, busk page, programmer layers, blind and scenery, park, FX pause, resume and remove, surface learn and banks, blackout, the windows commands, `recentValues.record` |

An idle auto-sync tick is the steady state, so it is not worth a transaction each time: at a
one-minute interval that would be about 43,000 a month for one project.

### Database, outbound HTTP and git

- **Database** (`telemetry/DbTracing.kt`). `State` hands Exposed a data source whose connections,
  taken while a span is active, open a `db.sql.transaction` span with `db.connection.acquire` — the
  wait for a connection from any pool, the writer's or a read lane's — as its first child; it
  ends when Exposed gives the connection back. `DbTracing.StatementSpans`, registered once through
  `META-INF/services/org.jetbrains.exposed.v1.core.statements.GlobalStatementInterceptor`, adds a
  `db.sql.query` span per statement: the SQL with `?` for each parameter, and `db.rows_affected` for
  a write. A query's rows are read after its span ends, so they are not counted.
- **Outbound HTTP**. `installSentry()` puts `sentry-ktor-client` on the GitHub releases check's Ktor
  `HttpClient`, the one that installs it (the Hue controller makes no HTTP calls today). No trace headers go out:
  `tracePropagationTargets` is empty, since no host the desk calls is ours. A failed response is
  the caller's to judge, not an issue.
- **Git**. `JGitClient` wraps clone, fetch and push as `http.client` spans named
  `git <verb> <url>`, the URL without its credentials.

### Scrubbing transactions

`SentryFilters.beforeSendTransaction` drops an unmatched call, and any transaction whose name the
token scrubber would change: a name is a route template or a constant, so that is a naming fault,
and the SDK gives a name no setter. It scrubs every span's description and string data, an HTTP
span's `http.query` included.

### Coroutines

A Ktor call, a WS message and the boot coroutine each run under `SentryContext`. A scope that
outlives a telemetry toggle takes `LiveSentryContext` instead, which gives each coroutine launched
on it a `SentryContext` forked from the root as it starts: a plain `SentryContext()` there would
fork every coroutine from the scopes it was built with, no-op or closed. The show's supervisor
scopes (`EffectsService`, `CommandOutput`) take it with `reportingExceptionHandler`, which logs an
escaped exception at `ERROR` so it is reported rather than only printed; the speed-master flush job
and the user-script runner take it alone.

### What is deliberately not traced

- The FX engine's tick and ArtNet's send loop: no span and no context element, nothing per frame.
  Their health is a metric (§"Metrics").
- Outbound WS frames, and the continuous and snapshot frames above.
- The UI's files, `/api/rest/status` (boot polling), `/api.json`, `/openapi`, stage-render uploads,
  the browser's tunnel (`/api/sentry`: a transaction per browser envelope would double the volume)
  and the WebSocket upgrade itself.

### Adding a span

- Inside something already traced: `Tracing.span("op", "description") { span -> … }`
  (`spanSuspending` in a coroutine). It is a child of the active span, or just runs the block.
- An operation that may also start on its own (a scheduler, a timer, a surface):
  `Tracing.transaction("op", "name") { … }` (`transactionSuspending`). Add its op to
  `TraceSampling.ALWAYS_KEEP` only if every one is worth the quota.
- On a worker thread the caller's scope is not current on, take the parent first and use
  `Tracing.childOf(parent, …)`, as `FxFileLoader`'s parallel compile does.
- A transaction is bound to a fork of the root scopes (`Sentry.forkedRootScopes`), never to the root,
  which `Sentry.init` leaves current on its thread: a thread with no scopes yet forks the root the first
  time it asks, and would run its own work under a transaction bound there. `Tracing` does this, and
  `withTestSentry` runs its block on such a fork.
- A name or description is a constant, a template or SQL with placeholders — never a path, a URL
  with credentials, a token or a script. `beforeSendTransaction` drops a name that needs scrubbing.
- Never on a per-frame path.

## Metrics

`perf/MetricsReporter` sends what `perf/DeskMetrics` recorded every 30 s through `Sentry.metrics()`
(plan D7). `SentryRuntime` starts it after `Sentry.init` and stops it before `Sentry.close`, so the
switch stops metrics with everything else. Nothing in SDK 8.60.0 reads `options.metrics.isEnabled`,
so the reporter running is the switch. Its first read on start throws away whatever was recorded
while telemetry was off, and `stop` waits up to a second for a flush in progress. The flush runs on
its own `metrics-reporter` thread and only enqueues; the SDK batches and sends on its own executor.
A failed flush is logged at `WARN` under a `telemetry` logger name, so it stays local.

Every flush reads and resets what it reports, and sends nothing for a window that recorded nothing:

- A **count** is the window's total.
- A **histogram** (a `LatencyHistogram`) is three distribution samples in milliseconds: its p50,
  p95 and max, under the attribute `stat`. Always filter or group a query by `stat`: unfiltered,
  the three are mixed. Filtered, a query reads across windows — `max(value)` where `stat` is `max`
  is the worst frame, but `p95` over the `p95` samples is a percentile of window percentiles, not
  of frames. `HistogramWindow` reads it by diffing its buckets rather
  than resetting it, so `/api/rest/perf/midi-latency`, which the MIDI histograms also feed, is
  unaffected. The max is exact. The percentiles are interpolated inside log2 buckets, so they are
  accurate to the bucket, not the nanosecond.
- A **rare event** (a GO, a boot) is one sample per occurrence, at most 50 per window (4 for boot).
- A **gauge** is read when the flush runs.

| Metric | Kind | Recorded by | Attributes |
|---|---|---|---|
| `artnet.frame.lateness` | histogram | `ArtNetController`'s loop, at the top of each frame: how far past its deadline it started | `universe` (`subnet:universe`) |
| `artnet.frame.overrun` | count | the same loop, each time it fell more than a whole interval behind and re-based its deadline | `universe` |
| `artnet.frame.compose` | histogram | `ArtNetController.sendCurrentValues`, every universe together: building the frame (park and hold overlays, transmit modifiers) | — |
| `artnet.frame.send` | histogram | the same, around the transport's send | — |
| `artnet.frame.notify` | histogram | the same, around the channel listeners, on a frame that changed something and has a listener | — |
| `fx.tick.duration` | histogram | `FxEngine`'s compose pass, around each pass (an idle pass included) | `loop`: `beat` when a master's tick woke it (alone or with the ticker), else `wall_clock` |
| `fx.active_effects` | gauge | the live show's `FxEngine.activeFxCount` | — |
| `ws.clients` | gauge | sockets past the warm-up gate | — |
| `ws.outbound.dropped` | count | frames a socket never sent, see below | `type` (the frame's `@SerialName`), `reason` (`conflated`, `closed`) |
| `midi.latency` | histogram | `MidiLatencyTracker`, read and never reset | `stage`, below |
| `midi.press.writer_takes` | event (count) | `SurfaceInputRouter`, once per press that reached a binding: how many times it took the writer on its own thread | — |
| `midi.queue_wait` | histogram | `SurfaceInputQueue`: from a device's input arriving to its collector starting on it; a merged fader move from the first of the moves in it | — |
| `midi.backlog` | count | the same: inputs that arrived with more than 256 waiting for that device. None is dropped; the surface is behind. The desk's log says how many waited | — |
| `db.connection.wait` | histogram | Hikari's `recordConnectionAcquiredNanos`, through `DbConnectionMetrics`: the writer pool only | — |
| `dmx.apply.wait` | histogram | `ControllerTransaction.apply()`, on a transaction that staged something: how long the caller waits for every controller's frame to take its writes (go-latency plan D7) | — |
| `cue.go.duration` | event (ms) | `CueStackManager.land`, from before the GO's read to its end, for a GO that lands, whether or not its span is sampled | — |
| `boot.duration` | event (s) | `module()`'s first line to the show being ready | `cache`: `cold` if the Kotlin compiler ran, else `warm` |
| `script.cache` | count | `ScriptCacheProbe.record`, once per compile | `result` (`hit`, `miss`), `cache` (`memory`, `disk`, `compiled`) |
| `sync.run` | count | `RemoteSyncEngine.runSync` | `outcome` (`no_op`, `pushed`, …, `failed`), `trigger` (`auto`, `manual`, `show_ended`) |
| `osc.messages` | count | `OscService`: a message from an allowed sender handed to the collector, one the full channel dropped, a packet from a sender not on the allowlist | `result` (`received`, `dropped`, `refused`) |
| `jvm.heap.used` | gauge (bytes) | `MemoryMXBean` | — |
| `jvm.gc.pause` | histogram | GC notifications, one per stop-the-world pause. A ZGC cycle is concurrent work and is left out | `gc` (`minor`, `major`) |

`midi.latency`'s stages:

| Stage | Times |
|---|---|
| `ingressButton` | a press that reached a binding, from its collector taking it (the binding's lookup included) to the press handled. Releases are not timed |
| `ingressButtonToCue`, `ingressButtonAfterCue` | the same press, for one that made a GO, split where its first cue is on stage, its rows and crossfade in place (`CueStackManager`, before the GO publishes its run state): the light, and what follows it. `ingressButtonAfterCue` ends in the follow-on queue, once the GO's run state is published to the screens and the surface and its scenery handed on, so it includes any wait there, is not part of `ingressButton`, and holds up no press. The playhead, which a GO on the show's own doors announces after that, is not in it |
| `ingressContinuous` | a fader's or an encoder's move, its dispatch |
| `egressLed`, `egressMotor` | queueing a light's (note) or a motor's or ring's (CC) change for the device |
| `egressLedSent`, `egressMotorSent` | the same changes from the oldest one queued for a key to its bytes written to the device, on the device's transmit thread. A change conflated into a later one counts once; one the device already shows is not sent, so not timed |

The three frame parts are read against `artnet.frame.lateness`: a frame starts late because the
frame before it ran long in one of them, or because its transmit thread woke late. The parts pool
every universe while lateness is per universe, so they settle the stall seen so far, one that hits
every universe together: lateness on all of them with no long part is a late wake-up. Lateness on
one universe alone can be matched to a long part only by its window, since the part does not say
whose frame ran long. Splitting the parts per universe would multiply their samples by the universe
count.

`ws.outbound.dropped` counts the only frames the desk's socket layer loses. `SocketScope.send` never
drops: a slow tab blocks on Ktor's outgoing channel, and while it does, the two outbound
replay-1/DROP_OLDEST flows (`ProvenanceService.flow` and `ProgrammerStore.layersFlow`) overwrite what
it has not taken yet. Their emissions carry a `seq`, and each socket's collector counts a gap as
`conflated`, so one emission skipped by three slow tabs counts three. Numbering and emitting happen
under one lock, so a gap is always a drop. A send that raced the connection closing counts as
`closed`. A `StateFlow` family's
conflation is by design (a `*.state` frame is the whole fact) and is not counted.

`GET /api/rest/perf/desk` answers every histogram above, cumulative since the desk started (the
soak harness reads it before and after each run and takes the difference), with `midiBacklog`, the
socket count, heap, threads and the last 64 sync runs: each run's project, length, and its longest and total
holds of the writer by phase (`WriterHolds`). Its `counts` are running totals: `surface.presses` (presses that
reached a binding) and `surface.press.writer_takes` (the writer connections they took), which the harness divides
for its writer-per-press figure. It is not admin-gated, like the other `/perf` reads.

GC notifications come from `jdk.management`, which is why `jlinkModules` ships it. Without it the GC
beans emit nothing, and the metric would be silent on every packaged install.

### Volume

The org is on the free plan, so what each window sends is worth knowing. On an idle desk the steady
state per window is 3 gauges, plus 3 samples for each histogram that recorded anything:
`3 × universes` for ArtNet lateness, 6 for its compose and send (notify only in a window where a channel changed), 6 for `fx.tick.duration`'s two `loop` labels (both record idle passes), usually 3 for the database and
3 for GC. With two universes that is about 27 samples a window, or about 78,000 a day.
An auto-sync run is one more count in the window it lands in: about 1,440 a day at one a minute.
Counts and events cost nothing in a window without them.

### Adding a metric

- Record it in `DeskMetrics`, in a structure allocated there: a `LatencyHistogram`, an atomic counter,
  or an `EventSamples`. A hot-path hook is an increment and nothing else: no allocation, no lock, no
  Sentry call, no logging (`MetricsReporterTest` checks the ArtNet and FX hooks allocate nothing).
- Read it in `MetricsReporter.collect`, resetting what it reads, and add a row above.
- An attribute comes from an enum, a universe number or a compiled frame type. Never a fixture key,
  a name, a uuid or anything a user typed. `MetricsReporterTest` lists the allowed keys.
- Never derive a metric from a span. Spans are sampled, and a metric must count every occurrence.

### What is deliberately not measured

- Anything per fixture, per cue, per group or per user: the cardinality is the rig's.
- Per-frame or per-tick values sent as they happen. Every hot path is aggregated first.
- Inbound WS frame rates. Traces already sample the gestures.
- `StateFlow` conflation (above), and the MIDI flows' own DROP_OLDEST buffers, which feed the
  surfaces, not a socket. A device's input queue drops nothing (`midi.backlog`).

The browser's four metrics are §"The browser"'s.

## The Art-Net stall watchdog

`perf/ArtNetStallWatchdog` reports an Art-Net transmit thread that is stalled while it is still
stalled, with what is holding it. The frame-part histograms say which part of a frame ran long, 30 s
later; the watchdog says what the thread was waiting on. `SentryRuntime` starts it after
`Sentry.init` and stops it before `Sentry.close`, as it does the metrics, so with telemetry off its
thread is not running.

Each transmit loop registers a `DeskMetrics.TransmitBeat` as it starts and drops it as it ends, so a
controller rebuilt on the same universe has its own. The loop writes two volatile fields a frame:
the frame's start, and the deadline of the next frame as it finishes. Every 10 ms the watchdog's
`artnet-watchdog` thread compares each beat's owed deadline with the clock. A loop more than 100 ms
past it is stalled, which holds at any refresh interval. Its kind goes by where the overdue time went:

- **`in_frame`**: the frame has started and has run longer than it started late, so composing,
  sending or notifying held it.
- **`late_wake_up`**: the loop is asleep past its deadline, or woke later than its frame has since
  run. Its thread was not run in time, which points at the machine (a starved CPU, Windows
  scheduling), or at the thread that times its `delay` running late. A transmit thread WAITING in
  its executor's queue with nothing queued is that second pattern: whatever times its `delay` is not
  its own executor. `ArtNetDispatcherTest` holds the transmit threads to timing their own.

A stall is reported once. At most one report goes out a minute, holding every universe stalled at
that moment; a stall that starts inside the minute is sent when the minute is up if it is still
going, and not at all if it has ended. If a frame starts or finishes while its stack is being
taken, that universe is left out of the report and looked at again on the next check, since the
stack is no longer the stall's.

A report goes to Sentry as one event per kind, at level `warning`, fingerprinted `artnet-stall` and
the kind, so the two kinds are two issues. Each event carries:

- the tags `stall.kind` and `stall.universes` (how many of that kind);
- each stalled thread, and the holder of the lock it waits on, as threads with their stacks
  (`ThreadMXBean`, with the monitors each holds);
- the context `artnet_stall`: machine and desk-process CPU load, and per universe how far past its
  deadline the frame was, how long it had been in the frame, the thread's state, the lock it waits
  on, the monitors it holds (`monitors_held`) and who holds the lock.

CPU load comes from `com.sun.management.OperatingSystemMXBean` (`jdk.management`, which `jlinkModules`
ships). Both readings cover the time since the previous read, so the watchdog reads them once a second
and the report's read covers under a second; it is null where the platform can't say.

The watchdog only reads the beats: nothing it does takes a lock a transmit thread takes, and a failed
check logs at `WARN` under a `telemetry` logger name, so it stays local. Taking a stack brings the
JVM to a safepoint, which pauses every thread, the transmit threads included, so a report takes
every stack it carries in one `getThreadInfo` call: each stalled thread's and each holder's of a lock
one waits on. A lookup with no stack (`maxDepth` 0, which needs no safepoint) finds the holders first.
Each waiter's holder is then read from the stacks' call, so if the lock changed hands after the lookup
and the new holder's stack wasn't taken, that stall names no holder rather than the old one. The call
never asks for locked synchronizers (`java.util.concurrent` locks), because finding them walks the
whole heap with every thread stopped. A `java.util.concurrent` lock's holder is named only when one
thread owns it exclusively, such as a `ReentrantReadWriteLock`'s writer; a waiter held up by readers
names no holder, and the list of monitors a thread holds leaves those locks out.

## The browser

`frontend/src/lib/sentry.ts` is the browser's Sentry, and `main.tsx` is the only module that imports
it (`sentryImports.test.ts` fails on a second), so no vitest file can start it. Everything else calls
the SDK directly — `captureReactException`, `addBreadcrumb`, `startSpan`, the Redux enhancer — and
those do nothing until a client exists.

### Starting and stopping

- `startSentry()` fetches `GET /install/telemetry`, aborted after 1 s. No answer, an error,
  `enabled: false` or no `browserDsn` means no Sentry for this page load.
- Rendering never waits. `AuthGate`, `BootGate` and their overlays render at once; only the router
  waits, because the SDK instruments a router only if `Sentry.init` ran before it was created
  (`wrapCreateBrowserRouter` reads the client then). `App` creates it once, when
  `lib/sentryReady.ts` says the fetch has settled, or after 2 s if nothing says so. The router
  already renders only after `/auth/status`, which the same desk answers, so the wait shows only on
  the public `/reset` and `/device` pages, and never for more than a second.
- `installChanged` makes every open page fetch the setting again: off closes the client (it flushes
  for up to 2 s, then drops everything), stops replay without flushing it and takes *Report a
  problem…* out of the menu; on starts it, with errors, feedback and fetch spans, but no route
  transactions and no replay until the next load, since the router and replay were bound to the
  first client. Its one page-load transaction is named by the raw path.

| Option | Value |
|---|---|
| `release` | `__LIGHTING7_RELEASE__` (§"Release and source maps"), else the GET's `release` |
| `environment`, `tracesSampleRate`, `replaysSessionSampleRate`, `replaysOnErrorSampleRate` | the GET's, so one setting governs both halves |
| `tunnel` | `/api/sentry` |
| `traceLifecycle` | `'static'`. 11.7.0's default is `'stream'`, which sends each span as it ends: a fetch with no page load or navigation open becomes a root span of its own (a transaction per auto-sync refetch), and `beforeSendTransaction` is never called, so nothing would be scrubbed. Found by session 4's live check |
| `tracePropagationTargets` | `[/^\/api\//]`: a REST call's backend transaction is in the browser's trace. The backend continues the trace and draws its own sampling decision (§"Sampling") |
| `dataCollection` | every category off. It is v11's replacement for `sendDefaultPii`, every default of which collects; 11.7.0's browser reads only `userInfo`, which on would have Sentry infer the client's IP |
| `integrations` | `reactRouterBrowserTracingIntegration` from `@sentry/react/react-router`, which binds the router hooks itself; `Lighting7Scrub` (§"Scrubbing" below); replay and feedback once their chunk has loaded (§"Replay", §"Feedback") |
| `ignoreErrors` | `ResizeObserver loop…`, WebGL context loss, and `AbortError` from an aborted fetch |

### What is sent

| What | From |
|---|---|
| Issues | uncaught errors and rejections; `FeatureErrorBoundary`, through `captureReactException` with the tag `feature` (`This page`, `The script editor`) and the component stack; the root `ErrorBoundary` in `App` for what no feature boundary contains |
| Transactions | a page load and each navigation, named by route pattern (`/projects/:projectId/busk`); fetch spans under them; a `websocket.request` span per `programmer.keyStack` or `programmer.clearTarget` round trip, only under an open page transaction (`onlyIfParent`), since the key-stack view asks once per attribute |
| Sessions | one per page load (the SDK's `page` lifecycle), so browser release health counts page loads |
| Breadcrumbs | the SDK's (clicks, console, fetch, history); the socket's open, close with its code, and reconnects; and one per Redux action, carrying its type and RTK Query endpoint but never a payload — a query's is its whole response — and not RTK Query's per-frame bookkeeping (`queryResultPatched`, subscriptions, config) |
| Replays | a page load that errors, from up to a minute before the error; a tenth of page loads whole outside `release` (§"Replay") |
| Feedback | *Report a problem…* in the user menu, with an optional screenshot and the replay buffer (§"Feedback") |
| Metrics | `ws.reconnect`, `boot.ready`, `stage.fps`, `edit.drawn` (§"Metrics in the browser") |

Every event carries the tags `window` (this tab's name, following a rename) and `view`
(`windowViewOf`'s id for the route, `other` elsewhere), and the Redux enhancer's `state` context:
`{project: {id, kind}, connection, boot: {phase, ready}}`, never the store. Its `redux_state.json`
attachment is off. The browser sets no user.

`beforeSend`, `beforeSendTransaction` and `beforeBreadcrumb` run `lib/sentryScrub.ts` (§"Scrubbing")
over the message, the transaction name, the request's URL, query and `Referer`, exception values,
breadcrumbs, and every span's description and data. A replay event and a feedback reach none of
those three hooks — 11.7.0 runs `beforeSend` only for an event with no `type` — so a client-level
integration, `Lighting7Scrub`, scrubs both in `processEvent`: a replay's `urls` and request, a
feedback's message and page URL.

### Replay

`lib/sentryLazy.ts` re-exports `replayIntegration` and `feedbackIntegration` from `@sentry/react`,
and `lib/sentry.ts` imports it with a dynamic `import()` once `Sentry.init` has run, only while
telemetry is on, then adds both to the client. Vite puts the two in a chunk of their own, served by
the desk; the entry chunk holds neither (`sentryImports.test.ts` pins the import). Not the SDK's
`lazyLoadIntegration`, which the plan named: in 11.7.0 it fetches the bundle from
`browser.sentry-cdn.com`, around the desk and nowhere at an offline venue. An error in the moment
before the chunk lands has no replay.

The options are D13's. The two rates come from the GET; `maskAllText: false`, because fixture names
and cue labels are the point of a replay; `maskAllInputs: true`; `blockAllMedia` left on, so icons
and the QR codes are drawn as placeholders; no canvas integration. Three regions carry
`data-sentry-block` and are drawn as empty boxes, because each changes every frame: the Stage view's
canvas and its label layer (`Stage3D`), the channel grid (`routes/Channels.tsx`) and each Prompt Book
page (`ScriptViewer`'s `PdfPage`). With text unmasked, what shows a credential is masked or blocked
where it is drawn: the reset and device-login links and their QR codes (`ResetQrSheet`,
`DeviceLoginSection`).

URLs are scrubbed in three places. `beforeAddRecordingEvent` runs `scrubRecordingEvent` over the
replay's own events (its breadcrumbs, navigation and network spans); `Lighting7Scrub` takes the
replay event's `urls`. The page URL in a DOM snapshot is rrweb's, and the SDK hands no hook for it,
so **a page loaded at a secret URL records no replay**: `wantsReplay` asks whether `scrub` changes
`location.href`, which a phone opening `/reset/<token>` or `/device/<token>` does.

The SDK refuses a second replay instance on a page, and its hooks are bound to the client it
started under. So turning the switch off stops replay without flushing (off withdraws consent for
the buffer too), and turning it on again in the same page starts errors, feedback and fetch spans
but no replay until the next load — as with route transactions.

**Replay is off while the show runs.** It records every DOM mutation, and on the desk's own PC
that is CPU the show needs. `main.tsx` hands each `showTime.state` frame's `running` to
`setShowRunning`, and `lib/replayShowPause.ts` does the rest: while it is true a recording replay is
stopped (a session's pending segment flushed, as `stop()` does) and its mode remembered, and when the
show stops it resumes in that mode (`start()` or `startBuffering()`) — only once that stop has
settled, since the SDK's stop clears the session when its flush returns. A chunk that lands mid-show
is held and added when the show stops, to whichever client is running then, so a held replay
survives a telemetry off→on. An error during the show therefore carries no replay.

### Feedback

*Report a problem…* sits in the user menu, never as the SDK's floating button, which would sit
over desk controls; the item is drawn only while a feedback integration is in place
(`lib/reportProblem.ts`, set by `lib/sentry.ts`, so the menu never imports it). It opens the SDK's
own form (`createForm`, `autoInject: false`) in the app's theme, with no name or email fields — the
browser sets no user (D11) — and a screenshot button. The screenshot is the SDK's: the browser asks
to share the tab (`getDisplayMedia`), and an iPad has none. Opening the form flushes the replay
buffer and the feedback names that replay, so a report carries the minute before it.

The form is in a shadow root on `<body>` (`#sentry-feedback`), so a key typed in it reaches the
desk's window and document listeners retargeted to that host, which no shortcut's field or dialog
guard recognises. `lib/sentryFeedbackKeys.ts` stops its keydown and keypress at a window capture
listener that `startSentry` installs before the first render, ahead of every shortcut; a window
key listener that must hear the form's keys (`pointerFocus.ts`'s tracker) is installed before it.
Keyups go through, so a modifier released in the form reads as released.

The screenshot is a PNG at the device's pixel ratio and travels in the feedback's envelope, so one
over the tunnel's cap would lose the feedback with it. `lib/sentryScreenshot.ts` fits it in
`Lighting7Scrub`: over 700 kB it is redrawn as a JPEG no wider than 1920 px, at quality 0.85, 0.7 or
0.5, the first that fits; one that still will not is left out and the feedback goes without it.

### Metrics in the browser

`lib/sentryMetrics.ts`, through `Sentry.metrics`, which buffers and sends only while a client is
running (the SDK flushes 5 s after the first sample of a batch):

| Metric | Kind | Recorded by | Attributes |
|---|---|---|---|
| `ws.reconnect` | count | `internalApi.ts`, on every socket open after the page's first | `cause`: `forced` (the app re-handshook after sign-in, sign-out or setup) or `dropped` (anything else: the socket closed under it, or the manual reconnect) |
| `boot.ready` | distribution (ms) | `BootGate`, the first time the show is ready on this page load: `performance.now()`, so from navigation start, waiting for the desk's own boot included. Held until Sentry has started, since the show is often ready before the telemetry fetch settles. Not sent for a page load that showed the sign-in or setup screen (`AuthGate`), which would time the operator's typing | — |
| `stage.fps` | distribution | the Stage route, every 10 s while the page is visible, from the canvas's own frame-rate probe. The canvas renders on demand, and an idle one (nothing drawn for a second) sends nothing, so this is the rate while it draws | — |
| `edit.drawn` | distribution (ms) | `hooks/useEditDrawn.ts`: one edit gesture, from its input event's own time to the first paint that shows its result, however that arrives. A gesture that sends several writes is one sample, taken when the last is drawn. Nothing is sent for an edit the desk refused or that changed nothing, one not drawn within 30 s, or a hidden page | `view`: `timeline` (a Timeline cell) or `cue_fields` (a cue's number, name, fade, follow, curve or notes, edited in the Table or the Timeline) |

`edit.drawn` compares what the view draws from before and after the edit. Two quick edits of one Timeline
cue can both be answered by the read that shows the first, so a burst reads slightly fast. A renumber of
several cues, a reorder and a new cue are not timed.

### The tunnel (`/api/sentry`)

`routes/sentryTunnel.kt` is mounted under `/api` outside the warm-up and auth gates, so the login
screen and the boot overlay report too, on both listeners, and is not traced. `BrowserTunnel.accept`
answers:

| Status | Code | When |
|---|---|---|
| 403 | `TELEMETRY_OFF` | the switch is off, or no `sentry.browserDsn` |
| 413 | `ENVELOPE_TOO_LARGE` | above 1 MB, by `Content-Length` and then by a bounded read |
| 400 | `ENVELOPE_INVALID` | the header line is not JSON naming a `dsn` |
| 403 | `ENVELOPE_DSN_REFUSED` | the `dsn` is not `sentry.browserDsn`: key, host, port and project are compared |
| 503 | `ENVELOPE_NOT_SPOOLED` | the spool could not be written |
| 200 | — | spooled as it came to `<appDataDir>/sentry-browser/`, 300 envelopes or 64 MB at most, oldest dropped. The spool is listed once, on first use, and kept as an index after that; a `.part` file a crash left half-written is swept then |

On the public listener those checks, with the listener's own (an account must exist; a POST from a
foreign `Origin` is refused), are the whole defence. Whatever is spooled can only go to
`lighting7-react`, which anyone holding its public DSN could post to directly.

Only `Application.module()` starts the forwarder (the `sentry-browser-tunnel` thread), so the suite
spools and never sends. It posts each envelope byte for byte, oldest first, to the project's
envelope endpoint, with `java.net.http` rather than a Ktor client, whose Sentry plugin would trace it.
Nothing is re-serialised: the JVM SDK's envelope model would drop what it does not know. It sends
only while telemetry is on. A 2xx deletes the envelope, and so does any other 4xx (logged at `WARN`,
locally). A 429 waits as long as `Retry-After` or `X-Sentry-Rate-Limits` says, a minute if neither
does. A network failure, a 5xx or a spool file it cannot read backs off from 5 s, doubling to 5 min;
nothing stops the worker but shutdown. A new envelope or a toggle wakes it, but does not cut a
backoff short. Turning the switch off deletes the spool (§"The switch").

### Release and source maps

- **Release** (D10). `buildFrontend` hands Vite `LIGHTING7_RELEASE`, made from `:generateBuildInfo`'s
  own version and commit and spelled as `TelemetrySettings.releaseName` spells the backend's — the
  two spellings are kept in step by hand. Only a build that carries its commit has one, which every
  release build does; otherwise the browser takes the desk's from the GET, which includes the
  checkout's commit (§"Configuration").
- **Source maps** (D14). `windows-build.yml` gives the `gradlew packageWindows` step
  `SENTRY_AUTH_TOKEN`, and only then does `vite.config.ts` load `@sentry/vite-plugin`: hidden source
  maps, debug IDs injected as it bundles (which is why it runs inside `buildFrontend`, not after it),
  the upload, the release's commits (`fetch-depth: 0`), and the maps deleted. `copyFrontend`
  excludes `*.map` as well, so none can reach the jar. The plugin's own telemetry is off. Its
  `errorHandler` rethrows, so an upload or set-commits error fails the build — the plugin's own
  default only logs one, its README notwithstanding — and a release build needs the GitHub
  integration connected in Sentry. Without the token — locally, in `ci.yml`, on a fork —
  there are no source maps and no plugin.

### Volume

Per page load: one session and one page-load transaction. Per navigation: one transaction, at
`tracesSampleRate`. A REST call makes a span only inside one of those (the SDK makes a fetch span
only under an open span), so the auto-sync's refetches cost nothing between navigations, though they
still carry the page's trace id to the backend (only with `traceLifecycle: 'static'`, above). Outside a
recording replay, nothing per WS frame, gesture or Redux action leaves the browser on its own;
errors go as they happen. A search-only URL change is a `replace` throughout
the app, which the SDK does not treat as a navigation.

Replay, feedback and metrics, measured on a test desk with 11.7.0 (2026-10-13):

- **Replay, buffering** (a page load that has not errored, so every page load in `release`): nothing
  is sent. On an error the last minute goes as segment 0: 75–90 kB compressed (550–680 kB of rrweb
  events) across the busk view, the Stage view and a library page. The tunnel's 1 MB cap leaves
  room, but a much larger rig drawing more DOM than the busk view's tiles scales that segment with it.
- **Replay, recording** (the rest of a session that has errored, or a sampled whole session): a
  segment every ~5.5 s while anything changes. Idle, 0.3–1.7 kB; on the busk view with six heads
  under two FX, ~7 kB a segment (~205 rrweb events, ~120 kB raw), about 1.3 kB/s or 4.6 MB an
  hour, almost all of it live tiles. A replay session lasts at most an hour and lapses after
  15 minutes idle; each new one is sampled again, and it is kept per tab across reloads.
- **How many replays.** In `release`, one per replay session that errors. In `development`, a tenth
  of replay sessions besides: a desk window active twelve hours is about a dozen sessions a day, so
  two windows send two or three whole-session replays a day — more than the free plan's monthly
  replay quota allows over a month. Lower `replaysSessionSampleRate` in `local.conf` if it matters.
- **Feedback**: 15–16 kB without a screenshot. A screenshot of a 1920×1080 screen at 2× is a ~3 MB
  PNG, which `fitScreenshot` turns into a ~580 kB JPEG, so the envelope stays near 600 kB.
- **Metrics**: one `boot.ready` per page load that did not sign in, one `ws.reconnect` per re-open,
  and one `stage.fps` every 10 s while a visible Stage view draws — at most 8,640 a day for a Stage
  window left open and moving. One `edit.drawn` per timed edit gesture. Each batch is one envelope, sent
  5 s after its first sample.
