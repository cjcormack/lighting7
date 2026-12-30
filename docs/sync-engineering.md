# Cloud Sync — Engineering

This is the engineering reference for the cloud-sync subsystem. The big-picture
design and rationale live in [`docs/plans/completed/cloud-sync.md`](plans/completed/cloud-sync.md);
this doc captures the contracts and operational details that current code
relies on so that future contributors don't reinvent them.

The subsystem ships in eight phases (see the design doc). **Today, Phases 1
through 8 are in-tree** — UUID columns, canonical JSON, manual export/import,
the install-identity / `machine_override` tables, a per-project local git
working tree, remote push/pull, the multi-master
three-way diff with a flat conflict-resolution flow, Phase 6's polished
conflict UX (MANUAL resolution + crash recovery for sessions caught mid-apply),
Phase 7's correctness-corner work (tombstones for deletion propagation,
`EDIT_DELETE` / `DELETE_EDIT` conflict kinds, and an in-engine push-rejected
retry), and Phase 8's quality-of-life additions: a periodic auto-sync
scheduler, a persisted activity log, parsed commit attribution, and history
pagination.

## Architecture overview

Each synced project is a git repository Lighting7 Cloud hosts (cloud-p2 plan): each install keeps a
working tree under `appDataDir()/sync/{projectUuid}/repo/`, pushes and pulls via JGit over the cloud's
smart HTTP, and resolves conflicts in the UI. Phase 1 defined the file format. Phase 3 puts a real
on-disk JGit-backed working tree behind it so every change can be captured as a local commit; phase 4
adds the remote, which was a GitHub repo until the cloud-p2 plan moved every project to the cloud.

The repo split is:

* **Portable** (synced, lives in JSON): project content — cues, presets, fixture
  patches, scripts, etc.
* **Machine-local** (never synced): controller IPs and similar per-rig
  configuration. From Phase 2, the canonical storage is the
  `machine_overrides` table accessed via the `Overrides` helper. The
  legacy `DaoUniverseConfigs.address` column is retained in the schema
  but is unused. The one-shot startup migration that moved prior values
  into `machine_overrides` was removed on 2026-08-24 along with the rest
  of the migrations — see
  [`InstallBootstrap.kt`](../src/main/kotlin/uk/me/cormack/lighting7/state/InstallBootstrap.kt).
* **Machine-local runtime state** (never synced): grand master level and blackout, per project in
  `project_scaler_states`, written through so a restart keeps them.
  (AI conversation history was here until the in-app chat was removed; its
  `ai_conversations` table is no longer declared, and an existing database
  keeps the table as an orphan nothing reads.)

Parked DMX channels are portable: operators use park to pin "house lights at
50%" or to protect a hot-powered fixture plugged into a dimmer, both of which
need to follow the project. They sit alongside the rest of the project graph in
`parkedChannels/{uuid}.json` and three-way diff with the same record-level
semantics as cues or fixture patches.

## Repo layout (Phase 1)

Phase 1 ships a flatter layout than the eventual git-repo layout. Everything
lives directly under the export folder:

```
formatVersion.json
project.json                   # v24+: `kind` (absent = SHOW), and a show's pin — `venueUuid`,
                               # `venueVersion`, `venueRepo` (a hint); see §"Version 24"; a
                               # standalone show's origin — `detachedFromVenueUuid`,
                               # `detachedFromVersion` — where it was detached from (no version);
                               # `inProduction`, omitted while true (no version);
                               # v66: `curtainTime` (HH:mm) and `intervalLengthMs`, the show
                               # settings, omitted when unset
installs.json                  # populated with the local install's identity (Phase 2)
showHides/{uuid}.json          # v24+: a show on a venue's hides of venue records (recordKind,
                               # recordUuid)
showOverrides/{uuid}.json      # v24+ (venue plan session 5): a show's facet overrides of venue
                               # patches (recordUuid, facet, value, base); NAME from v56
showParkReleases/{uuid}.json   # v27+: a show on a venue's releases of venue parks (universe,
                               # channel)
showColours/{uuid}.json        # v36+: a show on a venue's recolours of venue patches and groups
                               # (recordUuid, colour)
showGroupOrders/{uuid}.json    # v44+: a show on a venue's orders of venue groups' members
                               # (groupUuid, members)
venueVersion.json              # v24+, a venue repo only: which version the tagged commit is
showEntries/{uuid}.json
cueStacks/{uuid}.json          # v20+: its set embedded as `scenery` (elementUuid, state)
cues/{uuid}.json               # what a cue is; v20+: `scenery` embedded, each change an
                               # elementUuid, a state object and an optional transitionMs; v69+:
                               # `transition`, its lanes. Before
                               # v32 it also carried its place: cueStackUuid, sortOrder, cueNumber,
                               # cueNumberAuto, autoAdvance(DelayMs), cueType
cueStackEntries/{uuid}.json    # v32+: one place in a stack's list — cueStackUuid, cueUuid (a cue
                               # entry) or kind MARKER + label, a double ordinal, the number only
                               # when explicit, the follow; see §"Version 32"
cueAttributeAssignments/{uuid}.json  # carries cueUuid; `cuePropertyAssignments/` before v38
cueLayers/{uuid}.json          # carries cueUuid + lookUuid or paletteUuid + optional speedMasterUuid
cueAdHocFx/{uuid}.json         # carries cueUuid + optional speedMasterUuid; `cueAdHocEffects/` before v38
cueTriggers/{uuid}.json        # carries cueUuid + scriptUuid
fixturePatches/{uuid}.json     # carries universeConfigUuid + optional riggingUuid; a paired
                               # dimmer's other lanterns embedded as `extraPlacements` (v14+);
                               # a lightstrip's `lengthM`, and each placement's (v15+);
                               # the operator's `headNumber` (v16+); the lantern and its
                               # focus — `lanternType`, `zoomDeg`, `lampRotationDeg`, `shutters`
                               # (four `{depth, angleDeg}`), `gateRotationDeg`, `iris`,
                               # `focusSoftness` — on the patch and on each placement (v19+);
                               # the unit's fitted `media` — `{slots: {<setting>: {<option>:
                               # {gel?, gobo?}}}}` — on the patch and on each placement (v22+)
universeConfigs/{uuid}.json    # `address` deliberately omitted (machine-local)
riggings/{uuid}.json           # truss/bar/boom pose; fixtures hang off these (v3+)
stageRegions/{uuid}.json       # rectangular platforms describing the deck (v3+)
stageElements/{uuid}.json      # v18+: the scene document — venue and set elements, each kind's
                               # `params` a nested object (a platform's `regionUuid` inside it)
stageViewpoints/{uuid}.json    # v18+: saved views and seats; a seat view names its seating by
                               # `seatElementUuid`
fixtureGroups/{uuid}.json      # members embedded inline
looks/{uuid}.json              # rows and FX (`fx`, `effects` before v38) embedded inline; v20+: `scenery` too
palettes/{uuid}.json           # rows or one FX (`fx`) embedded inline; one attribute family each
                               # (v6+). `templates/` before v38
speedMasters/{uuid}.json       # named tempo buses; bpm is the starting default. Also carries
                               # optional `family` (`usage` before v38) + `followNum`/`followDen` + `followTargetUuid`
                               # (busk-view routing and follow — additive nullable fields, no
                               # formatVersion bump; the exporter writes the ratio through the
                               # sanitising `followRatio` getter, the importer writes it verbatim
                               # and the bank degrades a malformed pair, a dangling target or a
                               # cycle to manual). `followTargetUuid` is a uuid reference like
                               # any other, so ExportUuidRemapper re-points it on clone; null
                               # with a ratio set means master 1, which is what every export
                               # written before follow targets says
fxDefinitions/{uuid}.json
cueSlots/{uuid}.json           # exactly one of cueUuid / lookUuid (lookUuid v10+)
buskPages/{uuid}.json          # v10+: the busk layout — columns, banks and pads embedded inline;
                               # a pad names a palette (`paletteUuid`), Look or cue by uuid
buskRig/{uuid}.json            # v12+: the busk rig — one document per row, tiles embedded inline;
                               # a tile names a group or a patch by uuid and an element by its element key.
                               # v13+: a row also carries `flow` (a BuskFlow name, default SCROLL)
                               # and `width` (a share in twelfths, default 12) — the bank's two
                               # layout facts; both default so a v12 archive decodes
parkedChannels/{uuid}.json     # (universe, channel, value) — the channel's parked output
controlSurfaceBindings/{uuid}.json
surfaceJobs/{uuid}.json        # v55+: a surface region's job — device type, region, bank, kind and items
showRuns/{uuid}.json           # v66+: one run of the show, its marks embedded — a log, not content (D13)
scripts/{uuid}.kts             # raw Kotlin script body for git-friendly diffs
scripts/{uuid}.meta.json       # metadata sidecar (name, scriptType)
promptBooks/{uuid}.json        # script reference by content hash (scriptHash)
promptBookAnchors/{uuid}.json  # carries entryUuid (v32+; cueUuid before); normalized region rects
promptBookAnnotations/{uuid}.json  # carries promptBookUuid; note/strikethrough/freetext
promptScripts/{sha256}.pdf     # the script PDF itself — binary blob, content-addressed (v4+)
sceneImages/{sha256}.{png|jpg} # an image a cloth is painted with (v23+) or a model's part textured with (v25+) — binary blob, content-addressed
```

### Prompt books

Prompt-book records sync as JSON like everything else. **As of format v4 the
script PDF travels too**, as a binary blob at `promptScripts/{sha256}.pdf`
(see [Version 4](#version-4--prompt-book-pdf-binaries)). `promptBooks/{uuid}.json`
carries the PDF's SHA-256 (`scriptHash`), which is the script's identity (never
the filename); the blob's filename *is* that hash. Anchor and annotation regions
are validated on import against the book's `pageCount` (same invariant as the
REST routes — see `checkPromptBookRegion`); an anchor's may be a line, one rect of `h` 0, from v57.
From v58 the book's bookmarks travel as `promptBookBookmarks/{uuid}.json`, each checked on import by
`checkPromptBookBookmark` (`docs/prompt-book-engineering.md` §"Bookmarks").

The bytes live in a per-install content-addressed store
(`<appDataDir>/prompt-scripts/{projectUuid}/{hash}.pdf`, `State.promptScriptPath`)
and are copied to/from the repo as **raw bytes only** — never through the
text/`walkTree` machinery. See [Version 4](#version-4--prompt-book-pdf-binaries)
for the full contract. The legacy "PDF missing on this install" re-import card
(re-attach by hash) survives as a fallback for books whose bytes reached no peer
(e.g. created before v4).

Beside each PDF in the store the desk keeps the script's **text index**, `{hash}.text.json`. It is
derived from the bytes, so it is never exported or synced and has no disposition: a desk that pulls
a show builds its own from the PDF, `hydrateStore` asking for the build as it copies each one in
(`docs/prompt-book-engineering.md` §"The text index").

The exporter writes this layout one **record kind** at a time: `ProjectExporter.KINDS` holds one
`RecordKind(folder, write)` per folder, `project.json` the record `project` keyed by the project's
uuid, a script its body and meta together. A kind writes to a `RecordSink` — `DirSink`, the files
above, or `MapSink`, each record's canonical JSON, row id and sync hash in memory (`RecordImage`).
`export` runs every kind into a `DirSink`; `exportKinds(projectId, folders, sink)` runs some, inside
the caller's transaction when there is one, and is how `VenueDiff` reads a project's records without
a temp folder. `exportRows` narrows a folder to the row ids it is given, for the undo journal
(`docs/undo-engineering.md` §"The journal"). Which tables make up a folder is `SyncDispositions` (§"How to add a new table").

A future phase may re-nest cue children under their parent stack folder
(`cueStacks/{stackUuid}/cues/{cueUuid}/...`) so `git diff` scopes to the
edited stack — that's a `formatVersion` bump when it lands.

## Canonical JSON contract

Round-trip stability is a correctness concern, not a stylistic one. Two
exports of semantically identical state must produce byte-identical files;
otherwise every commit is dominated by incidental key reorderings, breaking
diff readability and making three-way merge useless.

The contract is implemented in
[`sync/CanonicalJson.kt`](../src/main/kotlin/uk/me/cormack/lighting7/sync/CanonicalJson.kt):

* **`prettyPrint = true`, 2-space indent** — diffs are human-readable.
* **`explicitNulls = false`** — null fields are omitted. Adding a new optional
  field is therefore forward-compatible: existing repos serialise without it,
  older readers skip it (`ignoreUnknownKeys = true`).
* **`encodeDefaults = false`** — fields equal to their default are omitted.
  Combined with the previous setting, a fresh DTO with default state encodes
  to `{}`.
* **Recursive key sort** — kotlinx.serialization's `JsonObject` is a
  `LinkedHashMap` that preserves insertion order, which depends on
  `@Serializable` property declaration order. We re-walk the encoded
  `JsonElement` and sort keys alphabetically before stringifying. Without this
  step, a property reorder in source code produces noisy diffs.
* **Trailing newline** — POSIX-friendly; also avoids the "no newline at end
  of file" diff marker.

Anything that round-trips through the sync layer must use `canonicalEncode()`,
not a raw `Json.encodeToString`.

## UUID contract

Every synced DAO carries a `uuid: UUID` column. JSON foreign keys are by UUID
(e.g. `cueStackUuid`, `presetUuid`); int ids are local-only handles that
never appear in exported files.

The DAO declaration is:

```kotlin
import org.jetbrains.exposed.v1.core.java.javaUUID

val uuid = javaUUID("uuid").autoGenerate()
```

Use `javaUUID()`, **not** `uuid()`. Since Exposed 1.x, `Table.uuid()` returns a
`Column<kotlin.uuid.Uuid>`, whereas this whole identity layer — `ProjectExporter`,
`ProjectImporter`, the sync DTOs and the canonical JSON — is built on
`java.util.UUID`. `javaUUID()` is the `java.util.UUID` column type. Both share the
same `BasicUuidColumnType` (which is where `sqlType()` lives), so the two store
identically on disk; the difference is purely the Kotlin type you get back, and
mixing them would fracture the identity layer.

`autoGenerate()` ensures every new row gets a UUID. UUID-collision protection
on import is enforced at the application layer in `ProjectImporter` (a
fast `find { uuid eq targetUuid }` lookup before insert), not via a unique
index — random UUIDs make accidental collisions astronomically unlikely.

New tables default to **not synced** until explicitly added to
`ProjectExporter` / `ProjectImporter`. Don't rely on auto-discovery.

**An edit keeps a child's uuid.** A record whose children are written as whole lists — a cue's
layers, ad-hoc FX, attribute assignments and script hooks (`writeCueChildren`), a Look's rows
and FX (`writeLookChildren`) — reconciles the incoming list against what is stored, by each
child's natural key, rather than deleting every child and creating it again. A child that survives
the write is updated in place and keeps its uuid, so a one-value edit is one changed file in the
working tree, one changed record in the three-way diff and one line in the history, not "every
child replaced". The keys and the pairing rule are in `docs/cues-engineering.md` §"Key Design
Decisions". Each child already carried its uuid in the archive, so this needed no `formatVersion`
change; a palette's rows still churn (`FU-SYNC-CHILD-UUID-CHURN`).

## Ordinal contract

**Cue stack entries** (`cueStackEntries/`, v32) carry `ordinal: Double` (cue model plan P6). Every
desk plays a stack's list in `(ordinal, uuid)` order — `ENTRY_ORDER` in `models/cueStackEntries.kt`,
the uuid compared as its canonical text, which is its 16 bytes unsigned — never by the local int id,
which a desk mints in whatever order an import reads its files.

* **A write changes as few entries as it can.** `writeEntryOrder` keeps the longest run of entries
  whose ordinals already ascend in the new order and gives the others room between their kept
  neighbours (`planEntryOrdinals`): an insert or a drag takes the midpoint, an append counts on in
  whole numbers. The caller names a **fresh** entry — just made, or moved in from another stack — so
  its placeholder or old-stack ordinal never counts as in order and only it is written. So a drag or
  an insert rewrites one file. It never writes a tie, and when doubles leave no room it
  renormalises the stack `1.0, 2.0, …` — still the order given.
* **Two desks inserting into one gap** both take the same midpoint. The three-way diff sees two new
  records and keeps both, and the tie plays in uuid order on every desk. The next write to that stack
  that keeps one of the pair moves the other off the shared ordinal.
* **A copy re-mints uuids.** `copy_to_project` writes the source's order out after copying a stack,
  so a tie cannot flip. A clone (`ProjectCloner`) copies ordinals verbatim under fresh uuids, so two
  entries a merge left on one ordinal may play the other way round in the clone — the only order a
  clone does not keep, and only for entries that were inserted into one gap at once.

**Every other ordered table** still keeps `sortOrder: Int` (`FU-SYNC-ORDINAL-DOUBLE`); exports sort
their embedded child arrays by `(sortOrder, uuid)` so the canonical output is deterministic.

## Format versioning

`formatVersion.json` at repo root carries `{ formatVersion, minReader }`.
Current writer emits `formatVersion = 69`, `minReader = 69`. Rules for future
phases:

* New optional field → no version bump (`ignoreUnknownKeys = true`).
* New required field, removed field, or semantic change → bump
  `formatVersion`.
* Truly breaking change → bump both `formatVersion` and `minReader`.

**The first rule has a sharp edge, and v8 is where it showed.** "Optional" means *optional to the
parser*; the question the rule is really asking is what an older reader does with the field
missing. Where the answer is a valid state, no bump is needed — `SpeedMasterJson`'s four
routing/follow fields are the worked example: a null family means "routes nothing", so a v7 reader
handles a v8 master correctly by ignoring them. Where the answer is a **degraded record**, the
writer must bump so the older install refuses the repo instead. Ask "would an older reader import
this record wrong, and then write its mistake back?" rather than "is the field nullable?".

**v13 is the worked example of a semantic change on an existing field.** The rig row's two new
fields alone would have been the `SpeedMasterJson` case — absent is a valid state (every row was a
whole scrolling line) — but the same change widened `BuskBankJson.flow` (and the row's) with
`SCROLL`, and a v12 reader imports an unknown flow as `WRAP` and writes that back on its next
wipe-then-export push, re-flowing the bank for every peer. That is the degraded-record answer, so
the writer bumped; `minReader` stays at 5 because every earlier archive still decodes.

**A detached show's origin (venue-attach plan Att.1) took no bump, by the same question.** A v35
reader ignores `detachedFromVenueUuid` and `detachedFromVersion` and imports the show as what it is, a
standalone show, which loads, outputs and draws exactly as on a desk that reads them; its next push
writes them away. What that loses is the origin alone, and a show with no origin is a valid state: every
show detached before Att.1 is one, and an attach of one falls back to the no-origin rule (every venue
record the show lacks comes in, each offered a hide in the review) rather than doing anything silently.
So no record degrades, and the writer is still v35.

**An FX parameter's editor metadata (fx-settings plan session 1) took no bump, by the same
question.** A user FX definition's `parameters` may carry `label`, `min`, `max`, `step`, `unit`,
`options`, `role`, `shownWhen` and `pair`. A v40 reader ignores them and imports the definition with
none, which is a valid state — the editor guesses for a parameter that declares nothing — and its next
push writes them away. The one record that would degrade is a `choice` stripped of its options, and
nothing on the desk authors a `choice` yet: no built-in declares one and the definition sheet does not
offer the type. Session 2's `minReader` 41 closed that before one could exist (§"Version 41 — Wave");
a choice with no options takes any value (`choiceProblem`, `TypedParams.choice`). The writer stayed v40.

**Deferred Look FX going (absolute-looks plan D2) took no bump, by the same question.** Nothing
new is written: every Look FX this desk exports names a fixture, a group or a selection, which a
v37 reader imports as what it is. The change is on the reading side. A `deferred` FX, which ran on
whatever applied its Look, is dropped from any archive by `importLooks` with a warning, as
`loadLookSnapshot` drops one an older database holds. An older desk that still writes one loses it
here, and this desk's next push writes the Look without it; that is the decision, not a degraded
record, and the Look it leaves is a valid v37 state. So the writer is still v37.

A Look layer naming no targets (absolute-looks plan D1, P8) took none either, by the same question.
Every Look layer this desk exports names none, which a v37 reader imports as what it is: a layer of
the whole Look. `importCueLayers` drops the targets of a Look layer from any archive with a warning,
naming its cue and Look, as `state/LookLayerTargetsMigration.kt` cleared the ones this database held;
an older desk's targeted Look layer comes in whole, and this desk's next push writes it naming none.

**A master's `usage` gaining `beam` (effects plan session 6) took no bump, by the same question.**
`usage` is a free string on the wire: an older reader imports `beam` verbatim, its bank routes
nothing on it (no FX in its library is `beam`), its write boundary re-validates a usage only when
a PUT changes it, and its exporter writes the column back as it found it. Nothing degrades, so a v34
writer is still v34.

**The FX library's changes (terminology plan session 3) took no bump either, because the old names
are read rather than written.** Four FX ids were renamed (`Triangle`, `ColourPulse`, `Strobe` and
`ZoomBreathe` are `Ramp`, `ColourWave`, `DimmerStrobe` and `ZoomWave`), Breathe went, the `pingPong`
parameter became Direction Bounce, Colour Cycle took literal colours only, `SPLIT` folded into
`EDGES_IN` and the composite mode and category went. Every archive's FX goes through
`sync/LegacyNames.kt` on import (§"Old names"), whatever its `formatVersion`, so an older archive
imports onto today's names. An older desk reading a newer archive meets an id or Order it lacks and
runs nothing for that FX until it is updated, and plays a bouncing FX it knows wrong (§"Old names"):
the cases session 4's `formatVersion` 38 closes.

### Old names

`sync/LegacyNames.kt` is the one place an old name lives (terminology plan P3, P5): the registry, the
REST layer and the client know only today's. It maps by **field**, never by version, because an old
name never returns with a new meaning in the same field — so it applies to every archive, and to a
tree that mixes two. The importer's `DirSource` (`sync/RecordSource.kt`) reads each folder under its old names too and passes
every record through `LegacyNames.record` before decoding it, a record in today's folder winning over
its namesake in an old one; then every FX goes through `LegacyNames.rewriteFx`, then `consolidateFx`. `RecordHasher` keys a
record in an old folder by today's name, so a merge across the rename pairs a record with itself.

| Where | Old | Today |
|---|---|---|
| folder | `templates/`, `cueAdHocEffects/`, `cuePropertyAssignments/` | `palettes/`, `cueAdHocFx/`, `cueAttributeAssignments/` |
| a stored FX, in any home | `effectType`, `category`, `propertyName`, `beatDivision`, `distribution`, `stepTiming` (boolean), `size`, `nShot`, `blocks`, `groups` | `fxType`, `family`, `attribute`, `cycle`, `order`, `timing` (`HEAD` / `CYCLE`), `amount`, `runs`, `segments`, `parts` |
| a Look's and a palette's FX | `effects`, `effect` | `fx` |
| a value row (Look, palette, cue) | `propertyName` | `attribute` |
| a cue layer | `templateUuid`, `propertyMask` | `paletteUuid`, `attributeMask` |
| a busk pad | `templateUuid` | `paletteUuid` |
| a speed master | `usage` | `family` |
| an FX definition | `effectId`, `category`, `effectMode`, `compatibleProperties`, `defaultStepTiming` (boolean) | `fxId`, `family`, `fxMode`, `compatibleAttributes`, `defaultTiming` |
| `fxType` | `Triangle`, `ColourPulse`, `Strobe`, `ZoomBreathe` | `Ramp`, `ColourWave`, `DimmerStrobe`, `ZoomWave` |
| a stored FX's `fxType`, `family`, `parameters` and `attribute` (v41) | `SineWave`, `RampUp`, `RampDown`, `Ramp`, `SquareWave`, `Pulse`, `DimmerStrobe`, `ZoomWave`, `IrisPulse`, `FrostPulse`, `FocusPull`, and their parameters | `Wave` on its shape, with Wave's parameters (§"Version 41 — Wave") |
| a stored FX's `fxType`, `family` and `parameters` (v42) | `Circle`, `Figure8`, `RandomPosition`, `Sweep`, `PanSweep`, `TiltSweep`, and their parameters | `Path` on its shape, with Path's parameters (§"Version 42 — Path") |
| a stored FX's `parameters` (v42) | Flicker's `min`, `max`; Candle Flicker's `baseLevel`, `min`, `max`, `smoothing`; Fluorescent Flicker's `offLevel`, `onLevel`, `flickerDurationMs`, `flickerSpeed`; Lightning Strike's `minBrightness`, `maxBrightness`; Colour Strobe's `onRatio`; Colour Cycle's `fadeRatio` | `low`, `high`; `base`, `low`, `high`, `settle`; `low`, `high`, `burstMs`, `speed`; `low`, `high`; `width`; `between` and `fade` |
| `order` | `LINEAR`, `CENTER_OUT`, `EDGES_IN`, `SPLIT` | `NORMAL`, `CENTRE_OUT`, `CENTRE_IN`, `CENTRE_IN` |
| `family`, a master's too | `dimmer`, `palette` | `intensity`, `steps` |
| an FX's `family` | `composite` | the family of its output: `intensity` for Lightning Strike and any slider, else `colour` or `position` |
| a palette reference, in an FX parameter or a row's value | `tmpl:{uuid}`, any case | `pal:{uuid}` |
| a surface binding's `targetType` and payload `type` | `pressTemplate`, `stackEffectSize`, `fixtureProperty`, `groupProperty`, `selectionProperty` | `pressPalette`, `stackFxAmount`, `fixtureAttribute`, `groupAttribute`, `selectionAttribute` |
| a surface binding's attribute target, a flash's nested one included | `propertyName` | `attribute` |
| Circle's, Figure 8's and Random Position's parameters | `panCenter`, `tiltCenter` | `panCentre`, `tiltCentre` |
| a palette press's payload | `templateUuid` | `paletteUuid` |
| an FX definition's `fxMode` | `COMPOSITE` | `STANDARD` (its script must then return one output; logged) |
| a script's `scriptType` | `FX_CALC_COMPOSITE` | `FX_CALC` (likewise) |

A cue's `fadeCurve` is an easing curve, not an Order, and its `LINEAR` stays. The attribute
bindings and the centre parameters are v39's (§"Version 39 — attributes and centres").

`LegacyNames.rewriteFx` is §4.2's rewrite of one stored FX, shared with database step 4
(`state/FxLibraryMigration.kt`, `PRAGMA user_version` 4), which ran it once over every Look, cue and
palette FX this database held, each named in the log:

- Breathe becomes Sine Wave a quarter-cycle on (phase offset + 0.75, Direction Forward), the same curve.
- A `pingPong` on Colour Fade, Focus Pull or a sweep becomes Direction Bounce at half the cycle, its
  phase offset (kept modulo 2, Bounce's parity), spread and runs doubled, which plays the same
  (`LegacyFxOutputTest`). A spread above 1 stops at 2 and the Ping-pong Order sweeps the halved cycle;
  both are logged, as their output moves. `pingPong: false` is dropped.
- A Colour Cycle over palettes alone becomes Palette Steps over them, keeping `fadeRatio` — each
  palette now lands on each head for itself, the one deliberate change of output (D14). A mixed one
  takes each palette's colour now.
- A script FX's `colourList` takes each palette's colour now; a list left with none is black, as it
  played. A script FX's own id and parameters are never renamed.
- Lightning Strike drops the colour parameters it computed and never applied.

What keeps the maps by field is that nothing written today holds an old name: every boundary that
writes or starts an FX refuses a retired id and a `pingPong` on the five FX that bounce
(`LegacyNames.writeProblem`, through `routes/storedFxRules.kt`), no FX definition may take a retired
id (`fxDefinitions.kt`, `registerFx`), and every field and value the v38 rename moved is written
only under its new name.

**An absent `pingPong` is the one rewrite not by name.** Before session 3 a bouncing FX naming none
ran with it on, its default; since, one naming none means what its Direction says. Step 4 ran once,
before this database could hold the second kind, so it read an absent one as on. A v37 archive can
hold either, so a session-3 desk stamped `project.json` with `fxLibrary: 2` (`LegacyNames.FX_LIBRARY`):
a v37 archive without it reads an absent `pingPong` as on, one with it as today's. From v38 the
version says it — every v38 archive is written against library 2 — so `project.json` no longer
carries `fxLibrary`, and `ProjectJson.fxLibrary` is read, never written
(`LegacyNames.absentPingPongIsOn`). A merge with a v37 remote that says no library first writes an
explicit `pingPong: "true"` into each bouncing FX that names none in the records the remote supplies,
then drops the remote's `fxLibrary` (`RemoteSyncEngine.spellOutRemotePingPong`), before the merged
tree takes this desk's `formatVersion`.

The two mixed-version cases session 3 left open — an older desk playing a bouncing FX written since as
`pingPong` on, and writing `project.json` back without `fxLibrary` — are closed by v38: no desk older
than v38 reads a v38 archive (§"Version 38").

**v5 is the worked example of a truly breaking change.** FX presets and named palettes collapsed
into `looks/`, and `cuePresetApplications/` became `cueLayers/`. `CuePresetApplicationJson.presetUuid`
— a *required* field — disappeared, so both numbers moved. A v4 repo's preset applications name a
`presetUuid` that resolves to nothing, and there is no in-place upgrade: reading one would import a
project whose cues had lost their composition entirely, which is worse than refusing it. Hence
`MIN_SUPPORTED_FORMAT_VERSION = 5` as well.

Note the gate lives in **two compiled-in constants** (`SUPPORTED_FORMAT_VERSION` and
`MIN_SUPPORTED_FORMAT_VERSION` in `ProjectImporter.kt`), not in the DTO. `FormatVersionJson.minReader`
is *written* but never read by the importer, so bumping the DTO alone leaves the gate wide open. It
also cuts the other way, and session 3 proved it: bumping the DTO to 6 while `SUPPORTED` stayed at 5
made the importer **refuse its own export**, which surfaced as every clone and round-trip test failing
with an `ImportError`. Move both, or neither.

**v7 is the worked example of a removed field.** The positional colour list went: `palette` left
`looks/`, `cues/` and `cueStacks/`, and `updateGlobalPalette` left `cues/`. `minReader` stayed at
**5**, because every removed field has a default — a v5 or v6 archive still imports and simply drops
colour lists nothing reads any more. Only the writer's number moved, which is what makes an older
install refuse a v7 repo rather than silently write those fields back on its next push.

**Fixture optics session 7 is the worked example of a data change that needs no version.** Five
reset options left their settings and became fixture commands (`docs/fixtures-engineering.md`
§"@FixtureCommand"), and the Varytec's and the Shehds' `reset` settings left their types. No field of
any DTO changed: a row stores a setting by its level (`"251"`), never by an option's name, so an older
archive decodes exactly as before. What changed is which stored rows the desk keeps — every import ends
with `stripCommandRows` beside `stripTriggerRows`, dropping a row that names a command or holds a
command's band on an attribute sharing its channel, and logging how many went. An older reader that
imports such a row back would hold nothing worse than it held before; on this desk the output's band
guard sends it as idle until the next import strips it. `remote_access_settings.allow_commands` is a
column on a machine-local table, so the dispositions in `SyncDispositions` are unchanged.

**FX editor session 3b is the worked example of an order that needed no version.** A Look's FX
already carried `sortOrder` (`LookFxJson.sortOrder`, omitted at 0), the exporter wrote them by
`(sortOrder, uuid)` and the importer read the field; what changed is that Record now writes it in
apply order and a press spawns by it, ties in id order (`docs/fx-engineering.md` §"Programmer
suppression and the priority band"). An archive whose Look FX all say 0, as every Look did before
Record numbered them, imports them in file order, since the importer inserts them as listed. Record
and an explicit list now write distinct orders (one whose orders do not rise is renumbered by
position); a tie survives only in a home written before, and in its copies and imports. A desk plays
such a tie in id order, but an export lists it by uuid, so a clone or an import of a tied home may
play it the other way round.

### Version 69 — Transition lanes

A cue's transition lanes (`docs/cue-stacks-engineering.md` §"Transition lanes"): `CueJson` gains `transition`, a
list of `CueTransitionLaneJson`, each `kind` and whichever of `target`, `startMs`, `timeMs`, `curve`, `perHeadMs`,
`order`, `colourPath` and `settingsAt` the lane sets. A target travels by key, as a layer's does.
`SUPPORTED_FORMAT_VERSION = 69`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, and **`minReader` moves to 69**: a
v68 reader would import each cue without its lanes and push the loss to every peer. An older archive's cues have
none. The importer leaves out a lane that breaks a rule, with a warning, and keeps the rest. A project with no
lanes exports byte for byte as at v68 (only `formatVersion.json` says 69). The column is additive.

`CueJson.fadeCurve` is unchanged in shape. `LegacyNames.record` reads the three names the screens once offered,
`EASE_IN`, `EASE_OUT` and `EASE_IN_OUT`, as `SINE_IN`, `SINE_OUT` and `SINE_IN_OUT` in any archive, and the
importer reads any other unknown name as `LINEAR` with a warning.

### Version 68 — UV glow

What a scenery finish glows under UV (`docs/fixtures-engineering.md` §"The scene document"):
`StageElementJson` gains `finishUvGlow`, `#rrggbb` or absent for none. A model part and a room's floor and
ceiling carry their own as `uvGlow` inside `params`, which the sync has always copied whole.
`SUPPORTED_FORMAT_VERSION = 68`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, and **`minReader` moves to 68**:
a v67 reader would import each element without its glow and push it away for every peer. An older archive's
scene glows nowhere. `RichProjectFixture` glows its day/night cloth, a part of its garden arch and its sea
cave's floor. A project with no glow exports byte for byte as at v67 (only `formatVersion.json` says 68).
The column is additive.

### Version 67 — Continue

A stack's *After the last cue: Continue* (`docs/cue-stacks-engineering.md` §"After the last cue"):
`CueStackJson` gains `continueAtEnd` (default false). `SUPPORTED_FORMAT_VERSION = 67`;
`MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, and **`minReader` moves to 67**: a v66 reader would run the
stack as one that stays at its end and push it back so. An older archive's stack does not continue.
Imported as stored, but off on a busk stack and beside Loop or Release, which win, so a stored stack
always satisfies the write boundary. `RichProjectFixture`'s `show-1` continues. A project with no stack
set to Continue exports byte for byte as at v66 (only `formatVersion.json` says 67). The column is
additive.

### Version 66 — Show runs

Show-time plan D12 (`docs/show-time-engineering.md`): a new folder, `showRuns/{uuid}.json`, one run of
the show with its `marks` embedded (`ShowRunJson`, `ShowRunMarkJson`), and two `ProjectJson` fields,
`curtainTime` (`HH:mm`) and `intervalLengthMs`. Every enumeration in a run is a string: the importer
reads an unknown run type as `OTHER` and an unknown end as `STOPPED`, and drops a mark of an unknown kind
or phase, each with a warning, so a later desk's new value never fails the archive. An invalid curtain
time or interval length is dropped with a warning. Marks are written in the order they opened (ties by
kind, then uuid). `RichProjectFixture` carries a `PERFORMANCE` run ended `DOWN` and a `TECH` run ended
`STOPPED`, and both project fields. `SUPPORTED_FORMAT_VERSION = 66`; `MIN_SUPPORTED_FORMAT_VERSION`
**stays 5**, and **`minReader` moves to 66**: a v65 reader would push its pull without the runs, and a
peer would read that as each run deleted. Both tables are additive.

Runs sync, but they are a log (D13), named once as `RecordFolders.LOGS`: the show history never journals
them, a snapshot restore and an undo leave them as they stand (`replaceInTransaction(keepLogs = true)`,
§"Restoring a snapshot"), and a clone carries none. A pull replaces them from the tree like any folder.

### Version 65 — Desk function pads

Pyro plan D9: a busk pad may be a **desk function** rather than a record — `BuskPadJson` gains
`deskFunction`, the fifth of its exactly-one references, a name: today only `EFFECTS_ARM`, the arm pad
(`docs/lighting-composition-model.md` §"The busk layout"). A name rather than a uuid, so there is nothing
to remap: a clone and a restore keep it as written. The importer drops, with a warning, a pad naming a
function this desk does not know, and a pad naming one beside a record, as it drops any pad that names
two. `RichProjectFixture`'s `moves` bank carries an arm pad. `SUPPORTED_FORMAT_VERSION = 65`;
`MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, and **`minReader` moves to 65**: a v64 reader would drop the
arm pad as naming nothing and push the drop. A project with no arm pad exports byte for byte as at v64
(only `formatVersion.json` says 65). The column took schema step 23, a table rebuild
(`docs/database-engineering.md`).

### Version 64 — Fire all loaded

Pyro plan D8: a `CueEventJson` may name **all loaded tubes** — `patchUuid` and `trigger` both omitted —
which fires every tube holding a cartridge when it fires (`docs/cues-engineering.md` §"Cue events"). At
most one a cue; the importer drops a second, and an event naming one of the two and not the other, with a
warning, as it drops a repeated tube. The clone remapper has no patch to re-point, so a clone keeps it, and
a cue copy carries it into any project. `RichProjectFixture`'s build cue has one at 2 s.
`SUPPORTED_FORMAT_VERSION = 64`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, and **`minReader` moves to
64**: both fields are required to a v63 reader, which could not decode the cue.

### Version 63 — A bank's kind

Running-bank plan D1, D3: `BuskBankJson` gains `kind`, `PADS` or `RUNNING`, and `offPageOnly`, read
only on a Running bank (`docs/lighting-composition-model.md` §"The busk layout"). Unlike the bank's
other structural fields both have defaults (`PADS`, true), so an older archive decodes and a pad bank's
JSON is byte for byte what it was at v62. The importer reads an unknown kind as `PADS`, as it reads an
unknown flow as `WRAP`, and drops, with a warning, any pads an archive gives a Running bank. A clone
keeps both. `SUPPORTED_FORMAT_VERSION = 63`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, and
**`minReader` moves to 63**: a v62 desk would drop both keys, import a Running bank as an empty pad bank
named *Running*, and push that back. `RichProjectFixture`'s *running* bank is a Running bank with
`offPageOnly` false. Both columns are additive, so no schema step.

### Version 62 — Speed per step

Beat-timing plan D8, D9: a stored FX — `LookFxJson`, `PaletteFxJson` and `CueAdHocFxJson` — gains
`cycleUnit`, what `cycle` counts on a step FX: `STEP`, one of its steps (the cycle that runs is
`cycle × steps`), or `CYCLE`, the whole cycle (`docs/fx-engineering.md` §"Speed per step"). It is omitted
when null, which an FX with no steps always is. The importer stores it canonically
(`CycleUnit.canonical`: `step` as `STEP`, an unknown spelling as null). A clone keeps it.

An archive's built-in step FX with no unit — every one written before v62 — imports as database step 19
leaves one (beat-timing plan D13): `STEP` at `cycle ÷ steps`, or `CYCLE` on `timing: HEAD` or
with no step, whatever the archive's format. The importer runs `state/CycleUnitConversion.kt`, which the
step shares, over the project once every record is written (`convertCycleUnits`, as `convertPaletteLayers`
runs after the palettes), since a Palette Steps FX counts the palettes it names and looks import before
them; a palette sharing its uuid with another counts as the first by id, the copy the engine reads. An FX
the project's definitions take keeps its null. The desk writes no new null on a step FX
(`CycleUnit.toStored`), so the rewrite finds nothing in an export of today's desk. So a pull from an older desk, a snapshot restore
and its review (which compares that import in today's format) all read an old chase as the per-step one the
show holds. `LegacyNames.record` does not rewrite it, the count needing other records: a sync base from
before the step differs from the next export, which pushes the rewrite as a local change.
`SUPPORTED_FORMAT_VERSION = 62`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, and **`minReader` moves to
62**: a v61 desk would run half a beat a colour as a half-beat cycle and push the unit away on its next
export. `RichProjectFixture`'s *Steps chase* Look is half a beat a colour, the *steps-chase* palette an
explicit `CYCLE`, and the cue's step chase two beats a colour.

**Legacy colour FX on import** (beats-everywhere plan D11, D12), at no version of its own: a stored Colour
Fade or Colour Wave that Colour Cycle plays within one DMX step imports as that Colour Cycle, counting per
step, as database step 21 leaves it (`docs/fx-engineering.md` §"Path, Colour Cycle and the renamed
parameters"). The importer runs `state/LegacyColourConversion.kt`, which the step shares, after
`convertCycleUnits` (`convertLegacyColours`); one it cannot move stays on its legacy FX, and one the project's
definitions take, or every one where they take Colour Cycle's id, is left alone. The layout is unchanged and a v62 desk already plays a per-step Colour Cycle,
so neither `formatVersion` nor `minReader` moves: a v62 desk that pushes a legacy row back has it moved again
on the next import. As at step 19, a pull, a snapshot restore and its review all read the move, and a sync
base from before it pushes the rewrite as a local change.

### Version 61 — Tempo only

Beat-timing plan D5: `SpeedMasterJson` gains `tapSync`, whether a tap lands the master's beat as well as
its tempo (`docs/fx-engineering.md` §"Speed Masters"). It is omitted at true, the default, so a master
that keeps it exports byte for byte as at v60, and an older archive's masters all read as true. A clone
keeps it. `SUPPORTED_FORMAT_VERSION = 61`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, and **`minReader`
moves to 61**: a v60 desk would import a *Tempo only* master as tapping the beat and push the setting
away on its next export. `RichProjectFixture`'s *House Tempo* is *Tempo only*.

### Version 60 — Where an FX starts

Moving-head-fx plan D13: a stored FX — `LookFxJson`, `PaletteFxJson` and `CueAdHocFxJson`, through
`StoredFxFields.start` — gains `start`, `RESTART`, `NEXT_BEAT` or `NEXT_BAR`, where the FX is in its
cycle when it is pressed (`docs/fx-engineering.md` §"Phase Calculation"). It is omitted for `FREE`, the
default, so an FX that keeps it exports byte for byte as at v59, and an older archive's FX all read as
`FREE`. The importer stores it canonically (`FxStart.canonical`: `restart` as `RESTART`, `FREE` as null),
and a clone keeps it. `SUPPORTED_FORMAT_VERSION = 60`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, and
**`minReader` moves to 60**: a v59 desk would run each such FX on its master's grid and push the start
away on its next export.

### Version 59 — Timeline rig columns

Timeline-rig plan §3.1 (D5, D9, P7): a stack's Timeline may carry **rig columns**, a fixture or group
each, in the operator's order. They travel embedded in the stack's record as `CueStackJson.rigColumns`,
an ordered list of `{uuid, patchUuid | groupUuid, showHeads}` (`CueStackRigColumnJson`, `showHeads`
omitted at false); list order is the column order, so no `sortOrder` is written. The column's own `uuid`
keeps it the same column through History, an import and a clone, and its target is a uuid like every
other reference, so a clone re-points it. A column whose patch or group the archive (or, for a show on a
venue, the pinned version) lacks reads as absent, with a warning: a column is an enrichment, never a
reason to refuse its stack. `SUPPORTED_FORMAT_VERSION = 59`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**,
since an older archive's stacks have none, and **`minReader` moves to 59**: a v58 desk would drop the
columns and write its stacks back without them. `RichProjectFixture`'s stack has two columns, one with
`showHeads`.

### Version 58 — Bookmarks

Prompt-book navigation plan D3: a new folder, `promptBookBookmarks/`, one record per bookmark
(`PromptBookBookmarkJson`: `uuid`, `kind`, `title`, `label?`, `page`, `y`), the book's child as anchors
and notes are, so it names no book. `SUPPORTED_FORMAT_VERSION = 58`; `MIN_SUPPORTED_FORMAT_VERSION`
**stays 5**, since an older archive holds none and reads as before; **`minReader` moves to 58**, by
v55's reasoning: a v57 reader skips a folder it does not know and its next wipe-then-export push would
drop every bookmark for every peer. `RichProjectFixture` carries two, one labelled.

### Version 57 — A line anchor

Prompt-book navigation plan D12: a prompt-book anchor's region may be **one rect of `h` 0**, a line
across the page between two lines of the script (`docs/prompt-book-engineering.md` §"The store"). No
field and no folder is new: `promptBookAnchors/` carries the rect as it carries any. An older archive
holds none and reads as before. `SUPPORTED_FORMAT_VERSION = 57`; `MIN_SUPPORTED_FORMAT_VERSION`
**stays 5**, and **`minReader` moves to 57**: a v56 importer runs `checkPromptBookRegion` over every
anchor and refuses the whole archive as invalid over such a rect, and a clean refusal is what the gate
is for. `RichProjectFixture`'s second anchor is a line, so the round-trip and the clone carry one.

### Version 56 — A show's name for a venue fixture

Venue-rig-fixes plan D24–D27: a show's facet override may be `NAME`, the show's name for a venue fixture,
its value `{displayName}` (`docs/fixtures-engineering.md` §"Facet overrides"). No field and no folder is
new: the override travels in `showOverrides/` as every facet does, and a clone keeps it. An older archive
holds none and reads as before. `SUPPORTED_FORMAT_VERSION = 56`; `MIN_SUPPORTED_FORMAT_VERSION` **stays
5**, and **`minReader` moves to 56**: a v55 desk would fail to decode the enum value in `showOverrides/`,
and a clean refusal is what the gate is for.

### Version 55 — Surface jobs

Surface-setup plan session 5 (D11): a profile's controls are grouped into **job regions**, and a region
holds a **job** — a kind and its items — per layer, which the desk derives each control's binding from
(`docs/midi-control-surface-engineering.md` §"Jobs"). Jobs replace the strip: a `controlSurfaceBindings`
record whose control is a strip id (`strip-1`…`strip-8`, `strip-master`) and whose function is `strip`.
The new folder is `surfaceJobs/{uuid}.json` (`SurfaceJobJson`: `deviceTypeKey`, `region`, `bank`, `kind`
and `items`, the items as the canonical JSON `encodeJobItems` writes, `[]` omitted).

An older archive's strip rows become jobs **on import**, through `SurfaceStripJobs.convert` — the same
translate database step 17 runs (P4): strips of one region and bank become one job of the kind most of
them name (groups win a tie), an empty strip its gap, and a strip of the other kind its controls' own
bindings where the control has none of its own. A job's uuid is derived from the uuids of the strip rows
it replaces, and a binding's from its strip's uuid and control, so two desks importing one archive write
the same records. A strip row on a profile this desk does not have is kept as an unknown binding.
`LegacyV54ArchiveTest` holds a frozen v54 archive, `src/test/resources/sync/legacy-v54/`, to that.

`SUPPORTED_FORMAT_VERSION = 55`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, and **`minReader` moves to
55** (D18): a v54 desk would drop the folder and leave the regions bound to nothing.

### Version 54 — Auto numbers from position

Venue-rig-fixes plan session 2 (D6–D8): every auto cue number is derived from position and the typed
numbers alone (`docs/cue-stacks-engineering.md` §"Auto Numbering"), so a reader can derive every one,
and `cueStackEntries/{uuid}.json` carries `cueNumber` only when typed. No field and no folder is new.
`heldAutoNumbers`, which wrote the auto numbers venue-visit D11 held in place, is gone. What changed is
the rule a reader derives the left-out numbers by: two auto cues before a typed 30 are 1, 2 where a v53
reader derives 28, 29.

`SUPPORTED_FORMAT_VERSION = 54`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, and **`minReader` moves to
54** with the writer: a v53 desk would show this desk's archives' auto numbers differently. A v53-or-older
archive's carried numbers are typed or held autos, which nothing tells apart, so the importer takes every
one as typed, as it always did (`CueStackEntrySyncTest`); an entry whose held number this desk no longer
writes reads as a local change on the next sync, not a conflict.

### Version 53 — The surface binding grammar

Surface-setup plan session 1: a surface binding is a `Binding` — `{does, on, how}`, a function with its
own parameters, the subject it acts on and how a button drives it (`docs/midi-control-surface-engineering.md`
§"Binding model") — rather than a `BindingTarget`, and a record names cues, stacks and the rest by
uuid only. `ControlSurfaceBindingJson.targetPayload` holds the `Binding` as `BindingJson` writes it and
`targetType` its function's id; the record gains `part`, `MAIN` (omitted) or an encoder's `PUSH`, a
binding of its own.

`SUPPORTED_FORMAT_VERSION = 53`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**: `LegacyNames.record` puts an
older archive's binding into the grammar through `SurfaceGrammar.row`, the translate database step 15
shares (P4), after the older renames — an encoder holding a button variant as its push, a flash's raw
max as a percentage, an on/off form as its toggle with a How. An archive's ints are another desk's, so a
cue or stack named by int alone stays as it was and reads as unknown, kept byte for byte.
**`minReader` moves to 53** with the writer (D18): a v52 reader would decode every binding as unknown and
push it back so. `LegacyV52ArchiveTest` imports `src/test/resources/sync/legacy-v52/`, `RichProjectFixture`
as main exported it at v52 with a GO added on an X-Touch encoder (frozen: never regenerate it), and
re-exports it with only its bindings translated.

A base `sync_state` taken at a commit before v53 is re-hashed from that commit's blob through
`LegacyNames.record` (`RemoteSyncEngine.readSyncStateMeta`, now gated on
`LegacyNames.SURFACE_GRAMMAR_FORMAT_VERSION`), so a binding nobody touched reads as unchanged rather than
as a conflict (`PreV53BaseSyncTest`).

### Version 52 — Stack pads

A busk pad may name a busk stack (busk-stack plan D9; `docs/lighting-composition-model.md` §"The busk
layout"): `BuskPadJson` gains `cueStackUuid`, the fourth of its exactly-one references, read through the
`cueStackMap` the importer already builds. `SUPPORTED_FORMAT_VERSION = 52`, `MIN_SUPPORTED_FORMAT_VERSION`
stays 5, and **`minReader` moves to 52** with the writer: a v51 reader would drop a stack pad as naming
nothing and push the drop. An older archive's pads name the other three. A stack pad whose stack the
archive does not carry, or that names a separator, is dropped with a warning like any other pad; one
naming a stack in the running order is imported as stored, and its press is that stack's GO.
`RichProjectFixture`'s `moves` bank carries a stack pad on its busk stack. A project with no stack pad
exports byte-for-byte as at v51 (only `formatVersion.json` says 52).

### Version 51 — Over the show

A busk stack's *Over the show* (busk-stack plan D7; `docs/lighting-composition-model.md` §"Replacing
stacks"): `CueStackJson` gains `overShow`, `ADDS | REPLACES` (default `ADDS`).
`SUPPORTED_FORMAT_VERSION = 51`, `MIN_SUPPORTED_FORMAT_VERSION` stays 5, and **`minReader` moves to 51**
with the writer: a v50 reader would run a replacing stack as one that adds and push it back so. An
older archive's stack adds. Imported as stored, but for Replaces on a stack in the running order, or a
value the desk does not know, which read as Adds, so a stored stack always satisfies the write
boundary. `RichProjectFixture`'s busk stack is on Replaces. A project with no replacing stack exports
byte-for-byte as at v50 (only `formatVersion.json` says 51). The stacks' ranks are runtime and never
synced.

### Version 50 — Busk stacks

A stack's run settings (busk-stack plan D1, D3, D6; `docs/cue-stacks-engineering.md` §"The running
order and busk stacks"): `CueStackJson` gains `inRunningOrder` (default true), `releaseAtEnd` (default
false) and `releaseTimeMs` (default 2000). `SUPPORTED_FORMAT_VERSION = 50`, `MIN_SUPPORTED_FORMAT_VERSION`
stays 5, and **`minReader` moves to 50** with the writer: a v49 reader would read a busk stack as one in
the running order and push it back so. An older archive's stack reads as in the running order, staying
at its end, with a 2 s release. Imported as stored, but for Release beside Loop (Loop wins) and a
release time outside 0–60 s (clamped), so a stored stack always satisfies the write boundary.
`RichProjectFixture` carries a busk stack with Release and a 3 s release time. A project with no busk
stack and no release time changed exports byte-for-byte as at v49 (only `formatVersion.json` says 50).

### Version 49 — Own tempo

*Seconds* became **Own tempo** (fx-speed plan D3, D5; `docs/fx-engineering.md` §"Own tempo"): a beat
FX that follows no master keeps its `cycle` in beats and runs at a tempo of its own. `LookFxJson`,
`PaletteFxJson` and `CueAdHocFxJson` gain `ownBpm` (20–300, omitted when null) and no longer write
`seconds`, which stays in the DTOs **read only** (on `StoredFxFields`, so the importer reads it on all
three): a beat FX's `seconds` imports as Own tempo 120 at twice its cycle — exactly the output it had —
and a wall-clock FX's as Natural, told apart by name — a built-in or one of the archive's FX
definitions on the wall clock, compared as the registry resolves a name — as database step 12 tells
them (`ProjectImporter.importedClock`, `LegacyNames.Context.wallClock`); such a row imports with no master, as step 12 writes
it (a row already on Own tempo keeps its masters verbatim, as before, and the spawn ignores them beside it). `SUPPORTED_FORMAT_VERSION = 49`, `MIN_SUPPORTED_FORMAT_VERSION` stays 5, and
**`minReader` moves to 49** with the writer: a v48 reader would run an Own tempo FX on master 1, at
the master's tempo, and write `ownBpm` away on its next push. `RichProjectFixture` stores an Own tempo
of 96.5 on every shape. A project with no FX on Seconds or Own tempo exports byte-for-byte as at v48
(only `formatVersion.json` says 49).

### Version 48 — Numeric cue numbers

A cue entry's `cueNumber` is a **number**: 0 to 9999.9999, at most four decimal places, in its
canonical spelling (`docs/cue-stacks-engineering.md` §"Cue Number Model"). No field and no folder is
new, so a show whose numbers were already canonical exports byte-for-byte as at v47 but for
`formatVersion.json`. What changed is the value domain and the auto-numbering rule a reader derives the
left-out numbers by: whole numbers, a decimal only where none is free (between explicit 3 and 4 a v48
reader derives `3.5`, a v47 one `3.1`). The importer reads every archive's numbers through
`canonicalCueNumber`, clearing one that is not a number with a warning, as database step 11 does.
`SUPPORTED_FORMAT_VERSION = 48`, `MIN_SUPPORTED_FORMAT_VERSION` stays 5, and **`minReader` moves to 48**
with the writer: a v47 desk would show a v48 archive's auto numbers differently and keep writing
free-form numbers this desk clears, so it refuses the repo instead of trading numbers with it.

### Version 47 — Palette references

Palette-references plan session 1 (D1, D7; `docs/lighting-composition-model.md` §"A palette reference
is a value"): a cue row's or a Look row's `value` may be a palette reference, `pal:{uuid}`, resolved
per head on the reading desk. No field and no folder is new: the reference is the row's value, so a
show with none exports byte-for-byte as at v46. `cue_attribute_assignments.palette_uuid` and
`look_rows.palette_uuid`, the indexed columns that say which rows reference a palette, are derived
from the value by the row's setter on import and never exported. A clone needs nothing: the remapper's
blind uuid substitution rewrites the uuid inside the value. The importer refuses an archive whose row
references a palette it does not hold (`PALETTE_REFERENCE_INVALID`, naming each row) once every
record is in. `SUPPORTED_FORMAT_VERSION = 47`, `MIN_SUPPORTED_FORMAT_VERSION` stays 5, and **`minReader`
moves to 47** with the writer: a v46 reader refuses a Look row holding `pal:` at its own write boundary
and reads a cue row's as nothing, so its next push would lose the references or the rows.

**A v46 archive's plain palette layers arrive as rows** (session 2, D17): below v47 the importer runs
database step 10's decision (`state/PaletteLayerConversion.kt`) over the imported project, so each
plain cue palette layer lands as reference rows on its cue — row uuids named from the layer, target
and attribute, so two desks pulling one archive write the same records — and every other palette
layer stays a layer, logged with why.

### Version 46 — Move in dark on a cue

Move-in-dark plan session 3 (D3, D13; `docs/cue-stacks-engineering.md` §"Move in dark"): a cue's own
setting travels on its record, `CueJson`'s `moveInDarkMode`, `moveInDarkDelayMs`, `moveInDarkTimeMs`
(absent the stack's) and `moveInDarkLive`, and `CueAttributeAssignmentJson.moveInDark`, the per-row
flag the setting retires, is no longer written. Every field defaults to what an older cue reads as, so
a cue on *Stack* exports byte-for-byte as at v45. The importer gives a cue whose older archive flags a
row the mode `EARLY`, as database step 9 does, clamps a delay or time into 0–30 s, reads an unknown
mode as *Stack* and drops blank and repeated live keys. `SUPPORTED_FORMAT_VERSION = 46`;
`MIN_SUPPORTED_FORMAT_VERSION` stays 5 and **`minReader` stays 43**. The writer's number moves by the
sharp-edge rule: a v45 reader would import every cue on *Stack* and its next push would write the
setting away for every peer. No table was added: the columns are on `cues`, already portable.

### Version 45 — Move in dark on a stack

Move-in-dark plan session 1 (D2; `docs/cue-stacks-engineering.md` §"Move in dark"): a stack's setting
travels on its own record, `CueStackJson`'s `moveInDark`, `moveInDarkWhen`, `moveInDarkDelayMs`,
`moveInDarkTimeMs` and `moveInDarkFamilies` (sorted by name). Every field defaults to what an older
stack reads as — off, Early, 1 s, 2 s, all three families — so a stack left there exports
byte-for-byte as at v44, and an older archive's stacks import off. `SUPPORTED_FORMAT_VERSION = 45`;
`MIN_SUPPORTED_FORMAT_VERSION` stays 5 and **`minReader` stays 43**. The writer's number moves by the
sharp-edge rule: a v44 reader would import every stack off and its next push would write the setting
away for every peer. The importer clamps a delay or time into 0–30 s and drops an unknown `when` or
family (none left is all three), so a stored stack always passes the write boundary. No table was
added: the columns are on `cue_stacks`, already portable.

### Version 44 — a show's order of a venue group

Group-order plan session 1 (D9; `docs/groups-engineering.md` §"Member order"): a show on a venue's
orders of its venue's groups travel as **`showGroupOrders/{uuid}.json`** (`ShowGroupOrderJson`:
`uuid`, `groupUuid`, `members` — the venue patch uuids in the show's order). `show_group_orders` is
`Portable("showGroupOrders")` in `SyncCoverageTest`, read from `seedShowOnVenue`'s export, which
chases front-wash the other way. A show with none exports byte-for-byte as at v43.
`SUPPORTED_FORMAT_VERSION = 44`; `MIN_SUPPORTED_FORMAT_VERSION` stays 5, and **`minReader` stays 43**:
a missing folder is no orders. The writer's number moves by the sharp-edge rule: a v43 reader would
import the show without its orders and its next wipe-then-export push would write them away for every
peer.

**Imported as stored**, as a recolour is: the members name the pinned version's patches, which the
merge reads, so one naming a patch the version lacks is kept and skipped there. An order naming a
group the version lacks is kept, one an archive repeats for a group is kept once, and one in a project
on no venue is dropped. Both its group and its members name venue records, never the show's archive,
so a clone remaps only its own `uuid`. `replaceFromWorkingTree` and the project delete sweep a show's
orders with its recolours.

### Version 43 — Each head later by

fx-settings plan session 4: a stored FX — a Look's, a cue's ad-hoc one or a palette's — carries
`spreadUnit`, `STEP` where its `spread` counts the FX's own steps (each head that many steps after the
one before) rather than a share of the cycle (`docs/fx-engineering.md` §"The spread's shape"). Absent
is `CYCLE`, so every older record means what it meant, and the writer omits it at `CYCLE`; the column
is `spread_unit`, null for `CYCLE`. The importer stores the unit as the archive says it
(`SpreadUnit.canonical`), and checks nothing about the FX: a `STEP` on a type with no steps runs as
`CYCLE`.

`SUPPORTED_FORMAT_VERSION = 43`; `MIN_SUPPORTED_FORMAT_VERSION` stays 5. **`minReader` moves to 43**:
a v42 reader would run a `STEP` spread as a share of the cycle, staggering the chase it was set to
align, and its next push would write the unit away. `RichProjectFixture`'s *Steps chase* Look holds a
Colour Cycle at `STEP` 2.

### Version 42 — Path

fx-settings plan session 3: Path replaces Circle, Figure 8, Random Position, Sweep, Pan Sweep and
Tilt Sweep; Colour Cycle's `fadeRatio` is `between` (`CUT` where it was 0, else `FADE`) and `fade`; and
the Flicker family's, Lightning Strike's and Colour Strobe's parameters take their normalised names
(`docs/fx-engineering.md` §"Path, Colour Cycle and the renamed parameters"). A stored FX holding any of
them is read through `LegacyNames.absorbFx` after `consolidateFx`, whatever the archive's
`formatVersion`, and database step 8 (`state/FxSiblingsMigration.kt`) does the same to a database's
rows; nothing a head does moves (`LegacyEquivalenceTest`). Colour Wave and Colour Fade were not
rewritten here; since v62 the shapes Colour Cycle plays are (§"Version 62"). A record below 42 that holds a key under a new name its old FX never read (a
stray `low` on a Flicker) loses it, since the new script would start reading it. As at v41, no folder or field is renamed, so a converted record reads as this
desk's change and is pushed in the new form.

`SUPPORTED_FORMAT_VERSION = 42`; `MIN_SUPPORTED_FORMAT_VERSION` stays 5. **`minReader` moves to 42**:
a v41 reader knows no Path, and would read a renamed parameter as absent, so a Flicker would run at its
defaults. `RichProjectFixture`'s Swirl Look holds a Path Circle and a Path Line with both ends set.

### Version 41 — Wave

fx-settings plan session 2: Wave replaces Sine Wave, Ramp Up, Ramp Down, Ramp, Square Wave, Pulse,
Dimmer Strobe, Zoom Wave, Iris Pulse, Frost Pulse and Focus Pull (`docs/fx-engineering.md` §"Wave").
A stored FX on one of those ids, in a Look, a cue or a palette, is read through
`LegacyNames.consolidateFx` after `rewriteFx`, whatever the archive's `formatVersion`: its `fxType`
is `Wave`, its `family` `intensity`, its parameters Wave's at the values the old script read (its
shape, `low` and `high` for `min` and `max` or `offValue` and `onValue` or `start` and `end`, `width`,
`attack`, `hold`, `curve`), and a beam one naming no `attribute` names the one it drove (so on a group
where only some heads have it, it now runs on those, where it ran on none; logged as output that moves). Database step
7 (`state/FxConsolidationMigration.kt`) does the same to a database's rows. No folder or field is
renamed, so `RecordHasher` hashes an older desk's record as it was written: after the upgrade a
converted record reads as this desk's change and is pushed in the Wave form, which every desk
converting it writes byte for byte, and one an older desk edited meanwhile is a conflict, as any record
both sides changed is.

`SUPPORTED_FORMAT_VERSION = 41`; `MIN_SUPPORTED_FORMAT_VERSION` stays 5. **`minReader` moves to 41**:
a v40 reader knows no Wave, so would refuse to start or skip every level FX in the show. Wave's
`shape` is the first `choice` a stored FX holds, which session 1's note above waited on.
`RichProjectFixture`'s level FX are Waves: Sines, one with its `low` set, and Pulses with their `hold` set.

### Version 40 — Fixtures

FX editor follow-ups plan session 2: a stored FX's `elementMode` — a cue's ad-hoc FX, a Look's, a
palette's — may be `WHOLE`, *Over: Fixtures* (`docs/fx-engineering.md` §"Element Mode: what *Over*
counts"). Nothing is renamed or moved, and an FX without the field still imports as `PER_FIXTURE`.
`SUPPORTED_FORMAT_VERSION = 40`; `MIN_SUPPORTED_FORMAT_VERSION` stays 5. **`minReader` moves to 40**:
a v39 reader keeps the string but its lenient parse runs each `WHOLE` FX as `PER_FIXTURE`, so the
show would play differently there with nothing but a warning in its log. `RichProjectFixture`'s selection FX is `WHOLE`.

### Version 39 — attributes and centres

Terminology plan session 6: the two stored names session 5 left behind. A surface binding's attribute
targets are `fixtureAttribute`, `groupAttribute` and `selectionAttribute` (`targetType` and the
payload's `type`), and their `propertyName` — `encoderBankSet`'s too, and a flash's nested target's —
is `attribute`. Circle's, Figure 8's and Random Position's `panCenter` and `tiltCenter` are
`panCentre` and `tiltCentre` in every Look, cue and palette FX (D20); a script FX's own parameters
keep their author's words. `LegacyNames` reads the old names in any archive (`bindingPayload`,
`centreParameters`), and every write boundary refuses an old centre (`LegacyNames.writeProblem`).

`SUPPORTED_FORMAT_VERSION = 39`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**. `LegacyV38ArchiveTest`
imports `src/test/resources/sync/legacy-v38/`, `RichProjectFixture` as main exported it at v38 with a
Circle, a group binding and a flash added for the names that moved (frozen: never regenerate it), and
re-exports it with only those names moved. **`minReader` moves to 39**: a v38 reader would hold every
attribute binding as one it does not know, dead, and run each centre at its default. Database step 6,
`state/AttributeNamesMigration.kt`, renames a database's copies (`docs/database-engineering.md`), and names
in a warning each stored script and FX definition that still says an old centre, which it leaves as
it is.

A base `sync_state` took at a commit before v39 is re-hashed from that commit's blob, as one before v38
is (below), so a binding or a Circle nobody touched reads as unchanged rather than as a conflict
(`PreV39BaseSyncTest`).

### Version 38 — the glossary's words

Terminology plan session 4 (§4.4, the storage half of §4.3): the archive says what the screen says.
Three folders and every field §"Old names" lists take their new names, and four stored values that are
also wire values move with them — the Order constants (`NORMAL`, `CENTRE_OUT`, `CENTRE_IN`), palette
references (`pal:{uuid}`), the family values (`intensity`, and `steps` for the Steps FX's library
family) and the two surface binding names (`pressPalette`, `stackFxAmount`). A stored FX's Timing is
`timing`, `CYCLE` or `HEAD`, where it was the boolean `stepTiming`; an FX definition's is `defaultTiming`.
`project.json` no longer writes `fxLibrary`, since the version implies it.

`SUPPORTED_FORMAT_VERSION = 38`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, because every old name is
read through `LegacyNames` — `LegacyV37ArchiveTest` imports `src/test/resources/sync/legacy-v37/`,
`RichProjectFixture` as main exported it at v37 (frozen: never regenerate it), and re-exports it as the
same archive with only its names moved. **`minReader` moves to 38**, the truly breaking case: a v37
reader would find every renamed required field (`effectType`, `beatDivision`, `distribution`) missing
and refuse each FX, or read a renamed optional one (`size`, `nShot`, `templateUuid`) as absent and
write it away on its next push. As the doc above says, what actually stops an older desk is its own
`SUPPORTED_FORMAT_VERSION` of 37, which refuses a v38 repo before the working tree moves; `minReader`
says the same to a reader that checks it.

The database moved in the same session — database step 5, `state/TerminologyMigration.kt`,
`PRAGMA user_version` 5, backed up first to `<db>.pre-terminology-<utc>.db` (`docs/database-engineering.md`) —
and so did the sync engine's machine-local record keys (`sync_state.table_name`,
`sync_session_conflict.table_name`), so the first sync after the upgrade sees each record under its
new folder rather than a deletion and an addition.

A record is **hashed in today's words** (`RecordHasher.recordHash`, the record put through
`LegacyNames.record` first), so a v37 file and this desk's export of the same record hash alike. The
hash `sync_state` holds for a commit made before v38 is of the old bytes, so the three-way diff
re-hashes such a base from that commit's own blob (`RemoteSyncEngine.readSyncStateMeta`, which
re-hashes a base from any commit before the newest renaming version, now v53); without it
every record would read as changed here, and a peer's edit to one this desk never touched would be a
conflict. `PreV38BaseSyncTest` is that case.

### Version 37 — FX runs

Stack-timeline plan session 1 (D7, §3.4; `docs/cues-engineering.md` §"FX runs"):
`CueAdHocFxJson` gains `runUuid`, the run key ad-hoc FX of neighbouring cues share, omitted
when null, so a project with no runs exports byte-for-byte as at v36 (only `formatVersion.json` says 37).
`SUPPORTED_FORMAT_VERSION = 37`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5** — a missing key is no run,
so a v36 archive imports with none (C5: nothing joins its FX for it). The writer's number moves by
the sharp-edge rule: a v36 reader would import every FX out of its run, and its next
wipe-then-export push would write the keys away for every peer.

**Imported as stored**: nothing checks that a key's rows sit in neighbouring cues or that a cue holds
it once. A key is not an identity — the field is `runUuid`, never `uuid` — so `ExportUuidRemapper`
collects none and a clone keeps every key as it is, its runs whole; the cue copier is what gives a
copy fresh ones. `RichProjectFixture` keys the Pulse in `open` and `build`, neighbours in `show-1`.

### Version 36 — fixture colours

Tables-colours plan session 3 (D7, D10; `docs/fixtures-engineering.md` §"Fixture colours"):
`FixturePatchJson` and `FixtureGroupJson` gain `colour`, one of the desk's ten keys, omitted when
none, and a show on a venue's recolours of its venue's patches and groups travel as
**`showColours/{uuid}.json`** (`ShowColourJson`: `uuid`, `recordUuid` — the venue patch or group —
`colour`). `show_colours` is `Portable("showColours")` in `SyncCoverageTest`, read from
`seedShowOnVenue`'s export like the hides. A project with no colours exports byte-for-byte as at v35
(only `formatVersion.json` says 36). `SUPPORTED_FORMAT_VERSION = 36`; `MIN_SUPPORTED_FORMAT_VERSION`
**stays 5** — a missing colour is none, so every older archive imports as before. The writer's number
moves by the sharp-edge rule: a v35 reader would import every patch and group without its colour, and
every show without its recolours, and its next wipe-then-export push would write them away for every
peer.

**Imported as stored**, as a gel code is: a key this desk does not know (another desk's) is kept, reads
as none here (`FixtureColours.read`) and is written back unchanged, so it survives a round trip
through an older or newer desk; one longer than the column (16) is dropped with a warning. A recolour
naming a record the pinned version lacks is kept, as a hide is, one an archive repeats for a record is
kept once, and one in a project on no venue is dropped. The recolour names a venue record, never one
of the show's archive, so a clone remaps only its own `uuid`. `replaceFromWorkingTree` and the
project delete sweep the show's recolours with its hides and overrides. `RichProjectFixture` colours
`hex-1` and `front-wash`; `seedShowOnVenue` recolours its overridden venue patch and the venue's
first group.

### Version 35 — speed masters on a cue

Venue-visit plan S16 (D20; `docs/cues-engineering.md` §"Speed masters on a cue"): `CueJson` gains
`speedMasters` ([`CueSpeedMasterJson`]: `speedMasterUuid`, `bpm`), the masters the cue sets on every
GO into it, in order. Empty is omitted, so a project whose cues set no tempo exports byte-for-byte as at
v34 (only `formatVersion.json` says 35). The master is named by uuid, so `ExportUuidRemapper`
re-points it on a clone with no change there. `SUPPORTED_FORMAT_VERSION = 35`;
`MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, since a missing list sets nothing. The writer's number
moves by the sharp-edge rule: a v34 reader would import every cue without its tempos and its next
wipe-then-export push would write them away for every peer. Imported as stored: a uuid the archive's
masters lack is kept, and skipped at GO as a master deleted under the cue is. Stored as a JSON column
on `cues` (`speed_masters`), not a table, so `SyncCoverageTest` gained no row. `RichProjectFixture`'s
*open* cue sets master 1 and a follower.

### Version 34 — one FX over a selection

Effects plan session 3 (venue-visit R4.3; `docs/fx-engineering.md` §"Over a selection"): an FX's
target may be a **selection**, an ordered list of fixtures and groups. No field moved and no column was
added — `LookFxJson` and `CueAdHocFxJson` carry it in the `targetType` / `targetKey` they
always had, as `targetType: "selection"` and a `targetKey` holding the list's canonical JSON,
`[{"key":"par-1","type":"fixture"},{"key":"Front wash","type":"group"}]` (keys alphabetical, no
whitespace, in selection order — `FxTargetsRef.Selection.key`). `SUPPORTED_FORMAT_VERSION = 34`;
`MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, since nothing older uses the value. The writer's number
moves by the sharp-edge rule: a v33 reader stores a target it cannot spawn, so every cue and Look
holding one would skip that FX. Imported as stored; a key that does not parse is refused where
the FX spawns. `target_key` is `text` rather than `varchar(255)` on `look_effects` and
`cue_ad_hoc_effects`, since a selection's key outgrows 255 characters; SQLite enforces no width, so
an existing database needs no migration. The list names fixtures and groups by key, not uuid, so a clone needs no remap —
and a rename rewrites the keys inside it (`ai/RigKeyReferences.kt`). `RichProjectFixture` carries one
Look FX and one cue ad-hoc FX over a selection. A project with none exports byte-for-byte as
at v33 (only `formatVersion.json` says 34).

### Version 33 — the spread's shape

Effects plan session 2 (venue-visit R4.2; `docs/fx-engineering.md` §"The spread's shape"):
`LookFxJson`, `PaletteFxJson` and `CueAdHocFxJson` gain `spread` (default 1.0), `wings`
and `blocks` (default 1) and `groups` (default 0, off), each omitted at its default, and the three
tables gain the columns `spread`, `spread_wings`, `spread_blocks` and `spread_groups` with the same
defaults (prefixed because `GROUPS` is an SQLite keyword). `SUPPORTED_FORMAT_VERSION = 33`;
`MIN_SUPPORTED_FORMAT_VERSION` **stays 5** — each field defaults to what a row without it meant, so
every older archive decodes and plays as before. The writer's number moves by the sharp-edge rule: a
v32 reader would run a 50 % ripple over the whole cycle and two wings as one, and its next
wipe-then-export push would write all four away for every peer. Imported as stored: a value out of
range is clamped where the FX spawns, not refused here. `RichProjectFixture` sets all four to
non-defaults on every stored shape. A project that shapes no spread exports byte-for-byte as at v32
(only `formatVersion.json` says 33).

### Version 32 — cue stack entries

Cue model plan session 3 (venue-visit R1.3, §3.9): a stack's list leaves the cue files. A cue is what
a state is (D2), and each place in a list is its own record.

* `cues/{uuid}.json` drops `cueStackUuid`, `sortOrder`, `cueNumber`, `cueNumberAuto`, `autoAdvance`,
  `autoAdvanceDelayMs` and `cueType`.
* `cueStackEntries/{uuid}.json` (`CueStackEntryJson`), one file per entry: `{uuid, cueStackUuid,
  cueUuid?, kind?, label?, ordinal, cueNumber?, autoAdvance?, autoAdvanceDelayMs?}`. `kind` is
  omitted for a cue entry; a marker says `MARKER` and carries its `label` (D12). `ordinal` is a double
  (§"Ordinal contract"). **`cueNumber` is written when explicit** (P5): every reader derives the rest
  from position (`renumberAutoEntries`, per stack, after the entries land), so a drag changes one file
  rather than every auto-numbered entry after it. From 2026-10-16 to v54 the exporter also wrote the
  auto numbers venue-visit D11 held in place, which a reader takes as explicit (§"Version 54"). The
  exporter writes
  entries from the rows themselves, never through a cue's "one" entry, so a shared or loose
  cue (session 4) already travels: several entries may name one cue, and a cue no entry names is loose.
* `promptBookAnchors/` names the entry it marks (`entryUuid`) instead of a cue (D4).
* One file per entry is the merge story: two desks adding to one stack add two records, a drag
  rewrites one, and a renumber rewrites only the entries whose written number changed — the one
  renumbered, and any neighbour whose number it now holds.

`SUPPORTED_FORMAT_VERSION = 32`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**. The writer's number moves
because a v31 reader would import every cue with no stack and its next wipe-then-export push would
write every stack empty for every peer.

**The pre-v32 reader.** A v5–v31 archive (`formatVersion < CUE_ENTRIES_FORMAT_VERSION`) still imports.
Its cue files are decoded a second time as `LegacyCuePlacementJson`, read only, and each cue becomes
one entry in its `cueStackUuid` stack with `ordinal = sortOrder` — strictly, the place's 0-based rank
by `(sortOrder, uuid)` in its stack, which *is* the sortOrder for any archive a desk with entries wrote
(each cue's index in its list) and closes an older archive's gaps the same way on every desk — its
number (explicit only when
`cueNumberAuto` is false), its follow, and **its cue's uuid as the entry's uuid**. A MARKER cue becomes
a marker entry labelled with its name, under the file's uuid. A cue with no stack is loose — the old
"Unsorted" fallback is gone. An anchor's `cueUuid` resolves to the entry with that uuid, which is its
cue's one entry or the marker. Naming the entry after its cue is what lets two desks that read one v31
repo write v32 that agree: each writes the same `cueStackEntries/{uuid}.json` for the same place.

**The entries already on a desk** were minted at random — by the cue model migration and by every v31
import — so the desk names them the same way once, at startup (`state/CueEntryUuidMigration.kt`):
every cue's one entry takes its cue's uuid, every entry's ordinal becomes its 0-based position in its
stack (the session-1 migration renormalised a desk's own rows to `1.0, 2.0, …`, a pull since then
stored the archive's `0.0, 1.0, …`, and the two must write the same bytes), and `PRAGMA user_version`
is set to 1 so it never runs again. The positions follow the order the desk played until then —
ordinal, then **id** — not the uuid order it plays from then on, so two entries an older archive left
on one ordinal keep their places on stage; two desks that played such a tie differently write different
positions, which their first sync settles as an ordinary change. It must not: from session 4 a cue's remaining entry after *Remove from stack* is not the place
it had before the bump, and renaming it would resurrect the uuid its removed sibling's tombstone
retired. Without it, the first sync of two desks after the bump would merge both desks' entries for
every cue, and every cue would sit twice in its stack.

**After a merge two explicit numbers can clash** in one stack (two desks each typed `14.5`). The
importer resolves every stack before a row is written: the entry with the lower uuid keeps the number
and the other is made auto, so `uq_entry_number_per_stack` never sees the pair and a pull never aborts
on it. Numbers compare in their canonical spelling, as the index does (the importer reads an archive's numbers through `canonicalCueNumber`, clearing one that is not a number). Each clash is answered in
`ProjectImporter.Result.numberClashes`, returned by the engine's import (`importTree`) to the path that
ran it, which puts it on the `SyncRunResult` it answers (a push-rejected retry that imports again
answers its own), carried by `SyncRunResult.numberClashes` and said in the run's
message — which the activity log and the sync-done notification (`SyncNotifications.tsx`) show; the
Sync tab's own success toasts are fixed strings and do not — and on the two import responses. The merge
commit itself still holds both numbers; the merging desk's next snapshot writes the loser without one,
and every desk that reads the merged tree resolves it alike in the meantime.

**What an archive can no longer abort a pull with.** An entry naming a stack or a cue the archive
lacks — a peer's new entry merged with this side's delete — is dropped with a warning, and so is an
anchor naming an entry that is not there, or naming none at all; of two anchors on one entry (two desks each marked it) the
lower uuid is kept. The next snapshot writes each drop as a deletion. A v31 archive's cue naming an
unknown stack is still refused, as before.

`ExportUuidRemapper`, `ProjectCloner` and `KeptUuidCopy` needed no cue code: an entry's links are
`…Uuid` fields and its identity is its `uuid`, so a clone re-points them blind (the order caveat is
in §"Ordinal contract"). `copy_to_project` copies whole stacks, so a cue two copied stacks share is
copied once and shared in the target. `RichProjectFixture` carries two markers, an explicit number
beside an auto one, a follow, two entries sharing an ordinal, a cue in two stacks anchored at both
places, a cue twice in one stack and a loose cue on a busk pad (§3.2 of the plan).

### Version 31 — stored locate

`FixturePatchJson` gains `locate` (venue-visit plan D6, D17; `docs/fixtures-engineering.md` §"Stored
locate"): the pan and tilt bytes Locate points each of a patch's units at,
`[{head?, pan, tilt, panFine?, tiltFine?}]`, empty — omitted — for none.
`SUPPORTED_FORMAT_VERSION = 31`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5** — a missing locate is the
centre, so every older archive decodes as before. The writer's number moves by the sharp-edge rule: a
v30 reader would import every patch with no stored locate and its next wipe-then-export push would
write them away for every peer. Imported as stored, canonicalised, with no type check: the write
boundary refuses a unit the type does not pan and tilt, and Locate ignores an entry it cannot place. A
venue patch's locate is part of its **Focus** facet, so a show's override of it travels in
`showOverrides/` under the same number. A patch with no stored locate exports byte-for-byte as at v30.

### Version 30 — Amount, direction and runs

Effects plan session 1 (venue-visit R4.1; `docs/fx-engineering.md` §"Amount, direction and runs"):
`LookFxJson`, `PaletteFxJson` and `CueAdHocFxJson` gain `size` (default 1.0), `direction`
(default `FORWARD`) and `nShot` (default null), each omitted at its default, and the three tables
(`look_effects`, `template_effects`, `cue_ad_hoc_effects`) gain the columns `size`, `direction` and
`n_shot` with the same defaults. `SUPPORTED_FORMAT_VERSION = 30`; `MIN_SUPPORTED_FORMAT_VERSION`
**stays 5** — each field defaults to what a row without it meant, so every older archive decodes and
plays as before. The writer's number moves by the sharp-edge rule: a v29 reader would run a 40 %
Sine Wave at full amount, a backward cycle forward and a single run forever, and its next wipe-then-export
push would write all three away for every peer. `RichProjectFixture` sets all three to non-defaults
on every stored shape. A project that uses none exports byte-for-byte as at v29 (only
`formatVersion.json` says 30).

### Version 29 — Seconds

An FX may run on *Seconds* (venue-visit plan D7, S15; replaced by Own tempo at v49, above): its
own cycle, with no speed master. `LookFxJson`, `PaletteFxJson` and `CueAdHocFxJson` gain
`seconds` (default false, so omitted), and a beat FX's `beatDivision` is then its cycle in
**seconds**. `SUPPORTED_FORMAT_VERSION = 29`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5** — the field
defaults to false, so every older archive decodes as before. The writer's number moves by the
sharp-edge rule, and it is a semantic change on an existing field as much as a new one: a v28 reader
would import a ten-second Sine Wave as ten beats of master 1 and write the flag away on its next push.
A row the desk writes holds no master beside the flag (`RichProjectFixture` keeps its masters there,
dormant, only so the clone test's remap still has a reference to rewrite). A wall-clock FX with no
rate master is on Seconds with or without the flag, so an older archive's wall-clock rows mean what they
meant. A project with no FX on Seconds exports byte-for-byte as at v28 (only `formatVersion.json`
says 29).

### Version 28 — centre-relative positions

A palette's position row gains a second unit (venue-visit plan D3, P3): `pos:<pan>,<tilt>`,
centre-relative coarse DMX — `-128..127` on each axis, 0 the centre of travel (DMX 128), the same
fraction of travel on every head — beside the `deg:` travel degrees every earlier row holds. **No
field moved**: `PaletteRowJson.value` is a string the importer stores verbatim, and a `deg:` row
exports byte-for-byte as before. What moved is the value's meaning, which is the sharp-edge rule's
semantic-change arm: a v27 reader parses a `pos:` row as no intent, so `CueComposer`, a press and
the resolves-to panel skip it with a warn — it would run every new position palette, and every aim
saved as one, as nothing — while its next push wrote the row back unchanged. `SUPPORTED_FORMAT_VERSION
= 28` so a v27 install refuses the repo instead; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, because
a `deg:` row still resolves as angles (`PaletteResolver.resolvePosition` takes both units) and there
are no migrations — a stored row becomes `pos:` only when an editor saves a moved position.
`RichProjectFixture`'s per-fixture position palette holds one row in each unit, so a round trip that
rewrote either would show.

**A decimal `pos:` needs no version** (moving-head-fx D8, P1). A `pos:` may carry a fraction of a step
to three places (`pos:12.25,-3.5`), which this desk lands on a head's fine channels. It is still a value
string the importer stores verbatim (`ProjectRoundTripTest`'s decimal case), and every reader since
v28 parses its axes as doubles and rounds them to whole steps, so an older desk runs it at the nearest
coarse step and pushes it back unchanged; `PaletteIntentTest` holds that older parse against what this
desk writes. A press of a position palette also writes `panFine` / `tiltFine` references beside
`position`, which reach a cue as ordinary reference rows when the programmer is recorded; an older
desk resolves a reference on a fine property to nothing, and leaves the fine as it was.

### Version 27 — venue parks

A venue's parks are its rig, versioned with it (`docs/fixtures-engineering.md` §"Venue parks"): a
venue's `parkedChannels/` were already in every version it froze, and from v27 a show on a venue
**inherits** its pinned version's, overlaid by its own `parkedChannels/` (a re-park of a venue park at
another value) and less its new **`showParkReleases/{uuid}.json`** (`ShowParkReleaseJson`: `uuid`,
`universe`, `channel`) — the venue parks it releases for its run. A release is keyed by **channel**,
never by the venue park's uuid, so it survives the venue unparking a channel and parking it again; one
with no venue park on its channel at the pin is dormant and kept. `show_park_releases` is
`Portable("showParkReleases")` in `SyncCoverageTest`, read from `seedShowOnVenue`'s export like the
hides. `SUPPORTED_FORMAT_VERSION = 27`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5** — a missing folder
is no releases. The writer's number moves by the sharp-edge rule: a v26 reader would import a show
without its releases and write them away on its next push, and would run the show without its venue's
parks. The importer drops a release in a project on no venue (with a warn, as a hide), keeps one
repeated for a channel once, and keeps the park where an archive both parks and releases a channel (a
merge). `replaceFromWorkingTree` and a project delete sweep the show's releases; Detach writes the
venue parks the show ran into its own rows, uuids kept, and drops its releases, so a detached show
exports no `showParkReleases/`. A clone remaps only a release's own `uuid`. A show with none writes no
folder, so its records export byte-for-byte as at v26 (only `formatVersion.json` says 27).

### Version 26 — lamps

`FixturePatchJson` gains `lampWatts` and `lampKelvin`: a lantern-hung patch's own lamp power and
colour temperature at full (`docs/fixtures-engineering.md` §"Lamps"), each null — omitted — taking the
lantern library's. `SUPPORTED_FORMAT_VERSION = 26`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**. A
patch with neither exports byte-for-byte as at v25. The writer's number moves by the sharp-edge rule:
a v25 reader imports every lamp as its lantern's and its next wipe-then-export push writes the patch
file without them, putting every peer's lamps back to the library's. Imported as stored, with no type
check: the write boundary refuses a lamp on a type with no lantern. A venue patch's lamp is part of
its **Focus** facet, so a show's override of it travels in `showOverrides/` under the same number.

### Version 25 — model textures

Bumped when a scene image could texture a part of a `MODEL` object (`docs/fixtures-engineering.md`
§"Model objects"). `SUPPORTED_FORMAT_VERSION = 25`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**. The
parts are keys of the object's `params` — `shape: MODEL` and `parts`, each part's `texture.image` a
scene image's SHA-256 — which `StageElementJson` already carries whole, so no DTO changed and the keys
alone would need no bump (§"A params key added later needs no bump"). The images do, for v23's reason
one step on: `SceneImageRepoSync.referencedHashes` now reads part textures beside paint
(`sceneImageHashesOf`), and a v24 install reconciles `sceneImages/` to the hashes **it** reads as
referenced — paint only — so its next push would delete every model texture while its re-export kept
the parts that name them. Emitting v25 makes such an install refuse the repo as too new instead. A
model with no texture changes nothing else in the archive.

### Version 24 — venues and shows on them

Bumped when venues began to sync (venue plan session 4, §3.4, D8, P7 — `docs/plans/completed/venue-plan.md`).
`SUPPORTED_FORMAT_VERSION = 24`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 5**, so a v24 install reads
every earlier repo: every new key defaults, and a missing folder is no hides. The writer emits
`formatVersion = 24`. What lands under the one number:

* **`project.json` says what the project is.** `kind` — `SHOW | VENUE | VENUE_VERSION` — omitted for
  a show, its default, so a standalone show's `project.json` is byte-identical to v23's. A show on a
  venue adds its **pin**, `venueUuid` (the venue project's uuid) and `venueVersion`, and `venueRepo`,
  a hint naming where the venue syncs — `owner/repo` for a GitHub remote, else the URL. The hint the
  show arrived with is kept and written back as it is (`projects.venue_repo`, a column added for it),
  so every desk that imported the show writes the same bytes whatever it has attached; a show made on
  this desk, with none, names the venue's own attached repo when there is one.
* **A show's archive is its own rows only** — which is all the exporter ever wrote, since every
  table there reads the project's own back-reference and never `RigScope`'s effective rig. Its links
  into the venue (a patch on a venue universe or rigging, a group member, a busk tile, a cue event, a
  scenery change on a venue element) are the venue records' uuids, as every link already is.
  **`showHides/{uuid}.json`** carries the show's hides (`ShowHideJson`: `uuid`, `recordKind`,
  `recordUuid`); `show_hides` is `Portable("showHides")` in `SyncCoverageTest`.
* **The importer seeds its maps from the pinned snapshot.** Before a row lands, `populateProject`
  fills `universeMap`, `riggingMap`, `elementMap`, `patchMap` and `groupMap` with every row of the
  pinned version — hidden or not, since a show group may hold a hidden venue patch — and lays the
  archive's own rows over them, so a link resolves to the show's own row where it has one (a Preset
  seating it copied keeps the venue's uuid) and the venue's otherwise. A pin whose snapshot is not on
  the desk is refused before anything is written: **409 `VENUE_MISSING`** (`ImportError.code`),
  naming the venue — by name when an older version of it is here, else by uuid — the versions held
  and the repo hint (`venue/VenuePins.kt`). It is refused on the manual import, the cloud-sync import
  (add a remote project), a clone, and a pull (below).
* **`showOverrides/{uuid}.json`** carries a show's facet overrides of venue patches (venue plan
  session 5; `ShowOverrideJson`: `uuid`, `recordUuid` — the venue patch — `facet`, and `value` and
  `base`, each the facet's fields as `models/patchFacets.kt` shapes them; `fixtures-engineering.md`
  §"Facet overrides"). `show_overrides` is `Portable("showOverrides")` in `SyncCoverageTest`. **Still
  v24, no bump**: session 4's reader reserved the folder — it wrote none and refused an archive
  holding any file in it (`RESERVED_FOLDERS`, 422 on import, `FORMAT_TOO_NEW` before a pull moves the
  working tree), because dropping one would load a different rig, an overridden address. Session 5's
  reader imports it (`importShowOverrides`: guarded uuid parsing, each value and base decoded and
  normalised, an override naming a patch the pinned version lacks kept, a repeat for one patch and
  facet kept once) and `RESERVED_FOLDERS` is empty, the mechanism kept for the next folder that needs
  it. **So a session-4 desk refuses a session-5 show that carries overrides** — intended: every v24
  desk either applies them or refuses the show, and none silently drops one. A show with none writes
  no folder and still syncs with a session-4 desk.
* **A venue syncs as its own repo** of tagged versions — §"Venue repos".

Why the number moves: v4's reason, twice. A v23 reader would import a pinned show as a standalone one
whose links name rows it does not have (and fail on the first, or import a rig with holes), and its
next wipe-then-export push would write the pin and every hide away.

**A pull checks the pin before it moves the tree.** Beside the pre-pull `formatVersion.json` check,
`RemoteSyncEngine` reads the fetched `project.json` and refuses — before `resetHard` — a remote of
another kind than the local project (`PROJECT_MISMATCH`), a show pinned to a version this desk lacks
(`SyncErrorCode.VENUE_MISSING`), and a remote holding a reserved folder (`FORMAT_TOO_NEW` — none
since session 5, which reads `showOverrides/`). Moving the
tree first would let the next snapshot write the old pin back over the remote's.
`replaceFromWorkingTree` takes the pin from the tree (a peer's Update moves it, venue plan session 6),
refuses an archive of another kind, sweeps the show's hides, facet overrides and recolours, and now also deletes a show's cue events and scenery **through
their owners** (cue, stack, Look) — they may name venue patches and elements, which the old sweep
through the project's own patches and elements never reached, leaving orphans with
`PRAGMA foreign_keys` off. The project delete takes the same sweep.

**A clone keeps the pin.** `ProjectCloner` is export → fresh uuids → import as before: the remapper
mints a uuid for every identity in the archive — the show's own rows and its hides' own `uuid` — and
the venue's records are no identity of the show's archive, so every link into the venue (and a hide's
or an override's `recordUuid`) keeps naming the venue's records. An override's value is remapped by the
same blind substitution: a show-owned rigging or universe it names becomes the clone's copy, a venue's
is kept. The clone is a show on the same version, loading the
same rig. The archive carries `kind`, so the importer takes it from there (a venue's clone is still a
venue with no versions). `VENUE_CLONE_PENDING` is gone.

**A detached show is a standalone show** (venue plan session 7, `docs/fixtures-engineering.md`
§"Detach"), and needs no `formatVersion` change. Detach writes the venue's rig into the show's own
rows, uuids kept, and clears its pin, so the next export is the v24 layout of a standalone show: no
`venueUuid` / `venueVersion` / `venueRepo` in `project.json`, no `showHides/` or `showOverrides/`, the
venue's records among the show's own. A peer still pinned pulls it as any change: `mergeProjectPin`
takes the remote's pin (none) when its own is the merge base's, `replaceFromWorkingTree` writes the
show's rows and the empty pin and sweeps its hides, overrides and recolours, and the importer seeds no maps from
a snapshot because the archive names none. A desk that never had the venue imports it as any
standalone show (`VenueRepoSyncTest`). The venue's repo is not touched.

**A detached show records its origin** (venue-attach plan D1, §4.3): `project.json` gains
`detachedFromVenueUuid` and `detachedFromVersion`, the venue and the version it was detached from,
both optional and omitted when absent, and written only for a standalone show (a pinned show's pin
stands in their place, and an importer reads neither for one). `mergeProjectPin` merges them with the
pin, as one value, since Detach writes both in one transaction. The venue uuid names a project outside
the archive, so `ExportUuidRemapper` leaves it alone and a clone keeps it. An importer that finds only
one of the two, or a uuid that does not parse, reads no origin rather than failing: the origin only
steers an attach's matching.

**A show's *In production* travels too** (show-view-fixes plan D16): `project.json`'s `inProduction`,
whether a running show locks its editing views. True is the default and is omitted, so a show in
production writes the same bytes as before the field and an older archive, which never says it, reads
as in production; only a show switched off writes `inProduction: false`. A new optional field, so no
`formatVersion` bump: an older reader ignores it (`ignoreUnknownKeys`). It merges three-way beside the
pin (`mergeProjectPin`): where only this desk changed it since the merge base this desk's value wins,
since a desk that turned it on for a performance must not lose the lock to another desk's older
commit; otherwise the remote's stands, but for a merge made while a show is on (§"Changes that wait"). A clone keeps it, and an undo of the project's fields puts it
back with them.

**A show's settings merge the same way** (show-time plan D10): `project.json`'s `curtainTime` and
`intervalLengthMs` each merge three-way in `mergeProjectPin`, so a time only this desk changed since the
merge base survives a diverged sync.

**What a loaded show does with a missing snapshot.** Every way in refuses one, and a venue a show
pins refuses delete, so it takes a hand-edited database. Then `RigScope` still answers the show's own
rows (its lists and writes work), but nothing loads it: `ProjectManager.switchProject` refuses it with
`VENUE_MISSING` (the set-current route, and MCP's `switch_project`, answer 409), and a desk that
**starts** with one current loads **no rig** — no fixture, no controller — logging the refusal, so
the desk comes up, outputs nothing, and can switch away. Refusing to output is better than outputting
the show's additions without the rig they sit on.

`RichProjectFixture` stays a standalone show; the venue half is `testsupport/VenueTestSupport.kt`'s
`seedShowOnVenue` — the rich project extracted into a venue, a v2 published, and the show given a
hide, an addition on a venue universe, a show group holding a venue patch, and (session 5) three
facet overrides of one venue patch — Address, Position on a show-owned boom, Media — every value
non-default. `SyncCoverageTest` exports both. `ProjectRoundTripTest` round-trips the show (its
overrides with it), round-trips a venue's versions through its repo onto a fresh desk (and refuses the
show there until the venue is in, `VENUE_MISSING`), imports a v23 archive and imports an archive
holding `showOverrides/`; `ProjectCloneTest` clones the show; `VenueRepoSyncTest` covers the venue
repo between two desks.

### Version 23 — painted cloths

Bumped when the images painted on scene cloths began travelling in the repo (scrim plan session 1,
P2 — `docs/plans/completed/scrim-plan.md`). `SUPPORTED_FORMAT_VERSION = 23`; `MIN_SUPPORTED_FORMAT_VERSION`
**stays 5**, so a v23 install still reads every earlier repo: a missing folder is no images, and
every key defaults. The writer emits `formatVersion = 23`.

Three things land together under the one number, so no later scrim session touches sync:

* a drape's `fabric` (`CANVAS · MUSLIN · SHARKSTOOTH · BOBBINET`, absent velour) and a drape's or a
  flat's `paint` (`{front?, back?}`, each an image's SHA-256), as keys of the element's `params`,
  which `StageElementJson` already carries whole — no DTO changes;
* a new top-level `sceneImages/{sha256}.{png|jpg}` directory holding the raw image bytes. There is
  **no JSON DTO** — the file is the content, keyed by its own SHA-256, which is what a `paint` side
  names;
* the `.gitattributes` rule `sceneImages/** binary`.

The params keys alone would need no bump (§"A params key added later needs no bump" below). The
folder does, for v4's reason exactly: a v22 install lacks the wipe-preserve and reconcile logic, so
on its next snapshot it would delete `sceneImages/` and **revert every image onto its peers** — while
re-exporting the elements, keys intact, that name them. Emitting v23 makes such an install refuse the
repo as too-new instead.

The images follow the prompt-book PDFs' contract (§"Version 4") point for point, through
[`SceneImageRepoSync`](../src/main/kotlin/uk/me/cormack/lighting7/sync/SceneImageRepoSync.kt):

* **Only referenced images travel.** The referenced set is every hash a stage element's
  `params.paint` names, and since v25 every `params.parts[].texture.image`
  (`SceneImageRepoSync.referencedHashes`, read leniently with `sceneImageHashesOf`), so an upload
  whose element was never saved stays on the machine that made it
  until the store's prune takes it.
* **store → tree** (`reconcileTree`) on every export and snapshot, and on the auto-merge path after
  the DB is merged: copies each referenced image the tree lacks, deletes every file whose hash is no
  longer referenced (or whose name is not an image's), and **never deletes a referenced hash's file
  even when the store lacks the bytes**, so a store-less install cannot drop the repo's copy.
* **tree → store** (`hydrateStore`) on every pull, after a fast-forward or a merge, and on manual
  import — which is also what fills a **clone's** store, since cloning is export → import
  (`ProjectCloner` needs nothing of its own). The store takes a file only when its bytes are what its
  name says: a PNG or a JPEG whose SHA-256 is the name, at most 25 MB. A file that is not is logged
  and skipped; the element then reads "Image missing on this machine" and draws unpainted.
* **Binaries never touch the text machinery.** `RecordHasher.BINARY_DIRS` is the one list of the
  two binary folders: the record scan, `JGitClient.walkTree` and `ExportUuidRemapper` skip both, and
  `SyncWorkingTree.cleanTrackedFiles` preserves both through the snapshot wipe. The binary
  `.gitattributes` rule is **back-filled** onto existing repos like the PDFs' was.
* **Content-addressed, so git merges them trivially** — a path always holds the same bytes, so an
  image is only ever added or removed, never conflicted, and needs no UUID remap on clone.

What does **not** travel: the derived copies (the 2048 and 4096 px display copies and the 256 px
mask, made per machine on first request) and an element's *Full detail* switch, a
`machine_overrides` row (§"Machine-local data"). `RichProjectFixture` paints a muslin drape front
(a PNG with holes) and back (a JPEG) and a flat front, the images made in code; `ProjectRoundTripTest`
asserts the images' bytes survive an export, a wiped store and an import, and that a v22 archive
still imports. No table is added, so the dispositions in `SyncDispositions` are unchanged.

### Version 22 — fitted media

**v22 adds one optional field in two places** (fixture optics plan session 3, D6; P2 is the plan's
one bump): `FixturePatchJson` and `PatchPlacementJson` each carry `media` — what a unit has loaded in
its loadable settings, `docs/fixtures-engineering.md` §"Fitted media". It is null by default and
omitted then, so a rig with nothing fitted exports byte-for-byte as at v21. `RichProjectFixture`
patches a Revolution (`rev-1`) whose patch fits a gel, a gobo and an empty frame and whose placement
fits its own frame and a media-frame gel, all off the default. Two things about the shape:

- **`media` travels as a nested object**, `{slots: {<attribute>: {<option>: {gel?, gobo?}}}}`, not as
  the JSON text the column stores, so a diff reads per slot; canonical JSON sorts its keys like any
  other object's. An empty slot travels as `{}` — fitted with nothing, which is not the same as no
  entry — and is kept. A column that will not parse exports as nothing fitted, the tolerance every
  reader of it has.
- **A placement's media is its own**, layered over the patch's option by option when it is drawn,
  so the round trip carries each placement's as it stands; nothing is flattened into the patch.

**Imported as stored**: neither the gel library nor the fixture type is consulted, so a gel a newer
desk's library holds — or a slot a newer definition declares — survives a round trip through this
one, and the unit draws that slot as its stock. The write boundary checks what an operator or a model
writes, not what an archive carries.

**It bumped `formatVersion`** by the sharp-edge rule, v19's reason exactly: a v21 reader ignores the
key, imports every unit with the type's stock string, and its next wipe-then-export push rewrites the
patch files without it — reloading every peer's scrollers with ETC's stock string. `minReader` stays
at 5: missing media is the stock. No table is added (`media` is a column on two portable tables), so
the dispositions in `SyncDispositions` are unchanged; cloning carries it because the exporter does.

### Version 21 — cue events

**v21 adds one list in one place** (stage-view plan session 9, D15, D16): `CueJson` carries `events`,
a list of `CueEventJson` — `uuid`, `patchUuid`, `trigger` (the trigger's name on its fixture type,
`output1`), `offsetMs` and `sortOrder`. The rows are the `cue_events` table, embedded in their cue
as its scenery is, so `SyncCoverageTest` records it `Portable("cues", "events")`, and
`RichProjectFixture` patches a Twin Shot (`cannon-1`) and gives a cue two events, both off the
default offset and the second off the default sort order. An empty list is omitted, so a project with no
cannon cues exports byte-for-byte as at v20; an event at GO omits its `offsetMs` as a zero sort order
is omitted. Three things about the shape:

- **The patch is a uuid on the wire and a foreign key in the table.** Patches already import before
  cues, so each cue's events resolve their patch directly; the clone remapper re-points `patchUuid`
  like any other uuid string. An event is **dropped with a warning**, the cue kept, when the archive
  lacks its patch (the patch's delete would have swept it on the writing desk), when the patch's type
  has no such trigger, or when it names a tube the cue already fires (one row per tube, a unique
  index). Its offset is clamped into 0–10 minutes.
- **The record is the event, never its firing.** Whether a tube holds a **cartridge** is the physical
  cannon in this hall, not the project — `effect_cartridges` is machine-local (§"Machine-local data") — and the
  desk's **arm** is runtime only. Neither travels, and a restart disarms.
- **An import strips any row naming a trigger.** Until v21 the Twin Shot's `output1`, `output2` and
  `master` were plain sliders, so a v20 archive may hold a Look, palette or cue row (or an FX)
  raising one; every import ends with `stripTriggerRows` over the imported project, the same pass the
  one-off startup strip ran, and logs how many went. A trigger can no longer be stored at all
  (`TRIGGER_NOT_STORABLE`), so the pass has nothing to find in a v21 archive.

**It bumped `formatVersion`** by the sharp-edge rule: a v20 reader imports every cue without its
events, and its next wipe-then-export push writes them away for every peer. `minReader` stays at 5:
missing events are none. **It went without `FU-AUTH-ATTRIBUTION`'s columns, as v18–v20 did** (stage-view
plan §11 Q2, passed again on Chris's instruction for this session): attribution still needs its own
design for machine-local users, and this was the plan's last bump to fold it into, so the gate now
waits for its own trigger rather than a planned bump.

### Version 20 — scenery on cues, stacks and Looks

**v20 adds one list in three places** (stage-view plan session 8, D11–D13): `CueJson`,
`CueStackJson` and `LookJson` each carry `scenery`, a list of `SceneryChangeJson` — `uuid`,
`elementUuid`, `state` and `sortOrder`, and on a cue `transitionMs`. The rows are the
`cue_scenery`, `cue_stack_scenery` and `look_scenery` tables, embedded in their owner as a Look's
rows are (an owner says one thing about each element, and the change is part of the owner's
record), so `SyncCoverageTest` records them `Portable("cues", "scenery")`, `("cueStacks",
"scenery")` and `("looks", "scenery")`, and `RichProjectFixture` seeds two on each owner with every
optional field off its default. An empty list is omitted, so a project with no scenery exports
byte-for-byte as at v19. Three things about the shape:

- **The element is a uuid on the wire and a foreign key in the table.** The importer brings
  elements in **first** now — they reference nothing that has to precede them (a platform's region
  is a uuid inside its params) — so each owner's import resolves its changes' elements directly. A
  change naming an element the archive lacks is dropped with a warning: its element's delete would
  have swept it on the writing desk (`deleteSceneryForElements`), and the column cannot dangle. The
  clone remapper re-points `elementUuid` like any other uuid string.
- **`state` travels as a nested object** (`visible`, `open`, `trimM`), not as the JSON text the
  column stores, and is stored as the archive holds it, unparsed; every reader tolerates one it
  cannot read, and the resolver ignores a state the element's kind no longer takes.
- **`transitionMs` is a cue's only** — its own clock for the move; absent moves with the cue's
  fade. A stack's set and a Look's scenery have none.

**It bumped `formatVersion`** by the sharp-edge rule: a v19 reader imports every cue, stack and Look
without its scenery, and its next wipe-then-export push writes it away for every peer. `minReader`
stays at 5: missing scenery is none. It went without `FU-AUTH-ATTRIBUTION`'s columns, as v18 and v19
did (stage-view plan §11 Q2) — the plan's last bump, 21, is still there to fold it into.

### Version 19 — lanterns and focus

**v19 adds seven optional fields in two places** (stage-view plan session 7, D9 and D14):
`FixturePatchJson` and `PatchPlacementJson` each carry `lanternType` (a lantern id from the desk's
library, `docs/fixtures-engineering.md` §"Lanterns and focus"), `zoomDeg`, `lampRotationDeg`,
`shutters`, `gateRotationDeg`, `iris` and `focusSoftness`. Every one is null by default and omitted
then, so a project that names no lantern exports byte-for-byte as it did at v18. Two things about
the shape:

- **`shutters` travels as a list of four objects** — `{depth, angleDeg}`, top · bottom · left ·
  right — not as the JSON text the column stores, so a diff reads per blade. The exporter parses the
  column and the importer writes it back as compact JSON; a column that will not parse exports as
  no shutters, the same tolerance every reader of it has.
- **A placement's fields are its own.** A null `lanternType` there means *the fixture's lantern*,
  but the six focus fields are never inherited — each lantern of a pair is focused separately — so
  the round trip carries each placement's values as it stands.

**`kindOverride` is unchanged on the wire** but is now derived at the write boundary from a patch's
lantern (a Source Four makes it a `PROFILE`); the importer writes it verbatim, as it writes every
record, and does not re-derive it — the archive already holds what the writing desk derived.

**It bumped `formatVersion`** by the sharp-edge rule, for v17's reason: a v18 reader ignores the
keys, imports every unit as its kind's default lantern with no focus, and its next wipe-then-export
push rewrites the patch files without them — unfocusing every peer's rig. `minReader` stays at 5: a
missing lantern is the kind's default and missing focus is open. A lantern id this desk's library
does not hold (an archive from a newer desk) is imported as stored and drawn as the kind's default.
It went without `FU-AUTH-ATTRIBUTION`'s columns, as v18 did (stage-view plan §11 Q2).

### Version 18 — the scene document

**v18 adds two record folders** (stage-view plan session 2, D2 and D6): `stageElements/{uuid}.json`,
the named venue and set elements the Stage view draws, and `stageViewpoints/{uuid}.json`, the saved
views and seats. Both tables are portable — the venue is project content, and "Row F" is the venue's,
not this Mac's — so both are wired through the exporter and importer, `SyncCoverageTest` records
them `Portable`, and `RichProjectFixture` seeds a seating, a platform and a drape with every optional
column off its default.

Three things about the shape:

- **An element's `params` travels as a nested object**, not a string. The canonical encoder sorts its
  keys like any other object's, a diff reads per field, and — the reason it had to be an object — the
  clone remapper's blind uuid substitution reaches a platform's `regionUuid` inside it. The desk
  stores it as canonical compact JSON (`models/stageScene.kt`); the importer stores what the archive
  holds **without reparsing it**, as it stores every other record verbatim, and every reader of the
  params tolerates a document it cannot read (a seating that will not parse simply has no seats).
- **A seat view names its seating by `seatElementUuid`**, a uuid rather than an FK, like every other
  cross-record reference here. Elements are imported before viewpoints, and a reference the archive
  lacks is kept and dangles; a reader treats it as no seat, and the Stage view's picker lists such a
  view disabled.
- **Pose and size default to 0 and are omitted then**, so a seating (whose size comes from its rows)
  carries no `widthM` / `depthM` / `heightM` at all.

**A params key added later needs no bump**, because of the first point. `travelS` (scenery-programmer
plan D6, P2; written at v22) is an optional key on a `DRAW`/`FLY` drape's and a flown object's params —
the seconds for the piece's full travel. Absent it is omitted, so a scene without one exports as before;
an older desk stores the params it receives verbatim, decodes them with `ignoreUnknownKeys` and so
keeps a `travelS` it does not read, and writes it back unchanged on its next export. It cannot
*edit* such an element, though: its own write boundary (`parseElementParams`) refuses the key it does
not know (`unknown field 'travelS'`), from its form and its `set_scene` alike, until it is updated —
mixed-version editing, not sync. It is portable —
how long the venue's tabs take to draw is the venue's — and `RichProjectFixture`'s house tabs carry
one, so the round trip and the clone test it. A drawn drape's `drawFrom` (`STAGE_LEFT · STAGE_RIGHT`,
a one-way traveller's side; absent is bi-parting) rides the same way, and the house tabs carry that too.
The programmer's scenery (`state/ProgrammerScenery.kt`)
is runtime only and never reaches an archive.

**It bumped `formatVersion`** by the sharp-edge rule: a v17 reader ignores both folders, imports every
project with no scene, and its next wipe-then-export push writes none back — deleting every peer's
venue. `minReader` stays at 5: both folders read as empty when missing, so every older archive
imports with an empty scene (`ProjectRoundTripTest` pins that).

**It went without `FU-AUTH-ATTRIBUTION`'s columns** (stage-view plan §11 Q2, passed on 2026-09-29):
attribution needs its own design for machine-local users, and the plan's three later bumps (19–21)
are still there to fold it into.

### Version 17 — fixture roll

**v17 adds one optional field in two places.** `FixturePatchJson.baseRollDeg` and
`PatchPlacementJson.baseRollDeg` are a body's roll about its local Z — the third turn of
its `YXZ` Euler, which is what stands a lightstrip on end (a ring's upright side), since yaw and
pitch alone keep its length level (`docs/fixtures-engineering.md` §"Per-patch fields"). Both are
null by default and omitted then, so a project with no roll exports byte-for-byte as it did at v16.

**It bumped `formatVersion`** by the sharp-edge rule, for v15's reason: a v16 reader ignores the
key, imports every rolled body lying flat, and its next wipe-then-export push rewrites the patch
file without it — laying every peer's ring down again. `minReader` stays at 5: a missing roll is 0.

### Version 16 — head numbers

**v16 adds one optional field.** `FixturePatchJson.headNumber` is the operator's number for a head —
a ChamSys head number carried across a migration (`docs/fixtures-engineering.md` §"Head numbers").
Null by default and omitted then, so a project with no numbers exports byte-for-byte as it did at
v15.

**It bumped `formatVersion`** by the sharp-edge rule, for v15's reason: a v15 reader ignores the
key, imports every patch unnumbered, and its next wipe-then-export push rewrites every patch file
without it — unnumbering every peer's rig. `minReader` stays at 5: a missing number is unnumbered.
The importer writes the number as stored, **without a uniqueness check**: numbers are unique per
project only at the write boundary, and a merge of two peers' renumbers must import rather than
refuse the project. The patch list rings a shared number so the operator can fix it.

### Version 15 — variable-length fixtures

**v15 adds one optional field in two places.** `FixturePatchJson.lengthM` is a variable-length
fixture's installed length (a lightstrip cut to its run — `docs/fixtures-engineering.md`
§"Variable-length fixtures"), and `PatchPlacementJson.lengthM` is one side's own length when the run
is laid in segments (a ring round the stage edge: one patch, a placement per side). Both are null
by default and omitted then, so a project with no lengths exports byte-for-byte as it did at v14.

**It still bumped `formatVersion`**, by the sharp-edge rule: a v14 reader ignores the key, imports
the strip at its type's default length, and its next wipe-then-export push rewrites the patch file
without it — shortening every peer's ring back to a metre. That is a degraded record written back,
so a v14 install must refuse a v15 repo. `minReader` stays at 5: a missing length is the default.
The importer writes the value as stored and does not check the type; the write boundary is where a
length on a fixed-length type is refused, and the stage views ignore one that arrives anyway.

### Version 14 — paired placements

**v14 adds one embedded array.** `FixturePatchJson.extraPlacements` carries a patch's other
lanterns — a paired dimmer driving an SL and an SR unit from one address — from the
`fixture_patch_placements` table (`docs/fixtures-engineering.md` §"Extra placements (paired
dimmers)"). Each entry is `{uuid, label?, riggingUuid?, stageX?, stageY?, stageZ?, baseYawDeg?,
basePitchDeg?}`, in list order, so the table's `sort_order` is not on the wire. The entry's own
`uuid` is an identity and `riggingUuid` a reference, so a clone's `ExportUuidRemapper` rewrites
both with no change of its own; the importer resolves the rigging against the archive's
`riggings/` and refuses an archive naming one it lacks, as it does for the patch's own
`riggingUuid`.

The list is omitted when empty, so a project with no pairs exports byte-for-byte as it did at v13.
**It still bumped `formatVersion`**, by the sharp-edge rule above: a v13 reader ignores the key,
imports a paired patch as a single lantern, and its next wipe-then-export push rewrites the patch
file without the list — deleting every peer's lanterns. That is a degraded record written back,
so a v13 install must refuse a v14 repo. `minReader` stays at 5: a missing list is an empty one.

### Version 12 — the busk rig

**v12 adds one folder.** `buskRig/{uuid}.json` is the busk view's target band as the operator
built it (`docs/plans/completed/busk-further-plan.md` §3.1–3.2,
`docs/lighting-composition-model.md` §"The rig"): one document per **row** with its tiles nested, the way a page carries its columns, so a drag
on the band changes one file. A tile names its group or patch by uuid as `groupUuid` / `patchUuid`,
exactly one set — the `BuskPadJson` pattern, two-armed — plus `cellMode`, `cellSplit`, `label` and,
for a tile that is one element, its `elementKey`, carried **verbatim**: element keys are opaque, the
write boundary validates one against the live fixture on the next write, and the importer cannot
(the project being imported is not the live show).

The plan's first draft put the rig in a single top-level `buskRig.json`. Session 2 amended that
before writing it, because `RecordHasher` treats every top-level file as metadata and filters it
out of the record scan: a rig outside `{table}/{uuid}.json` would export and import but never
propagate through the three-way diff, so a rig built on one desk would silently never reach
another. A record folder needs no special case anywhere — hashing, tombstones,
`ExportUuidRemapper` and `SyncCoverageTest` all see it as they see `buskPages/`.

`minReader` stays at **5**: a missing folder reads as an empty rig, which is today's band (D1), so
every older archive imports untouched. The writer's number moves for v10's reason: a rig changes
what the band offers and what *Next* walks, so a v11 reader — which would import no rig and on its
next wipe-then-export push write none back, deleting every peer's — must refuse the repo instead.

Three importer details. The rig imports **after** the patches and groups its tiles name, and the
replace path sweeps the existing rig **before** it deletes the existing groups and patches — a tile
is a plain FK onto both with no cascade, so the old order would block them. A tile whose group or
patch the archive does not carry, or which names none or both, **warns and is dropped** while the
row imports without it (the pad's posture: a tile is an enrichment of its record); a row left with
no tiles is dropped too, because the write boundary refuses an empty row and one must never be read
back. A `cellMode` the desk does not know falls back to `PIPS` rather than losing the tile.

### Version 11 — tolerant binding payloads, and uuids beside the ints

**v11 changes no folder and no field.** `controlSurfaceBindings/{uuid}.json` still carries
`targetPayload` as the opaque string it always was; what moves is what that string may *contain*,
in two ways.

New `type` discriminators. Session 1 of `docs/plans/completed/midi-surface-plan.md` adds the
selection-relative targets (`selectionProperty`, `selectTarget`, `clearSelection`,
`locateSelection`), and later sessions add more (strips, the encoder bank, records on buttons).
Rather than bump the writer for each, the **reader** changed: `ControlSurfaceBindingService`
decodes each row on its own and keeps an undecodable one as a `BindingTarget.Unknown` — health
`unknownTarget`, dead in the list, rebindable, and re-written byte-for-byte — instead of failing
the whole project load on the first discriminator it does not know. That is what lets `minReader`
stay at **5**: a v11 archive read by a v11 desk from before a later session loads with those rows
dead and everything else live.

Uuids beside the ints. `fireCue` carries `cueUuid` beside `cueId`, and `cueStackGo` / `Back` /
`Pause` carry `stackUuid` beside `stackId`. The service fills the uuid on every create and update
(the REST picker and MIDI Learn still address rows by int), dispatch and health resolve by the uuid
alone when one is present, and `ExportUuidRemapper`'s blind substitution rewrites it on a clone —
so a cloned or cross-install-imported project keeps its cue bindings, which is the first half of
`FU-SYNC-BINDING-PAYLOAD-UUIDS`. A pre-v11 row with no uuid is dispatched by its int exactly as
before. The int is kept for one version so the tolerant decode never sees a row it cannot read;
dropping it is a later `formatVersion`.

The writer's number moves because a v10 reader had neither tolerance: one new discriminator failed
its whole binding load (and, because `ensureLoaded` never marked the project loaded, retried the DB
read on every MIDI event), so it must refuse the repo rather than import a project whose surface
is dead.

Since v53 (§"Version 53 — The surface binding grammar") a binding names its records by uuid alone,
the int is gone, and a row this build cannot read is `Does.Unknown`, kept byte for byte as before.

### Version 10 — busk pages and Look slots

**v10 adds one folder and one field.** `buskPages/{uuid}.json` is the busk layout
(`docs/plans/completed/busk-layout-plan.md`): one document per page with its columns, banks and pads
embedded inline the way a Look carries its rows, so a drag changes one file. A pad names its
palette, Look or cue by uuid as `templateUuid` / `lookUuid` / `cueUuid`, exactly one set — the
`CueLayerJson` pattern, three-armed. And `CueSlotJson.lookUuid` joins `cueUuid` on a cue slot: a
Look, pressed whole.

`minReader` stays at **5**: a missing folder reads as empty and the field defaults to null, so
every older archive imports untouched. The writer's number moves for v9's reason, verbatim: a
layout changes what a busk press *does* on stage (a solo bank releases its siblings), so a v9
reader — which would import no pages, never read the folder, and on its next wipe-then-export push
write none back, deleting every peer's pages — must refuse the repo instead.

Three importer details. Pages import **after** palettes, Looks and cues so every pad resolves in
one pass. A pad whose record the archive does not carry, or which names none or two, **warns and is
dropped** while the page imports without it, because a pad is an enrichment of its record (a place
on a page), not content; the stored sort orders are kept as written, and the gap a dropped pad
leaves is harmless because every reader sorts rather than indexes. A cue **slot** naming *two* arms,
or a Look the archive lacks, still **aborts** — a slot claiming to be two things is malformed input,
not a state. A slot naming **neither** is the one lenient case, and it is the removal below:
`ignoreUnknownKeys` turns a pre-removal stack slot into a slot with no arm, so that one warns and
drops with the pad's reasoning (a slot, like a pad, is an enrichment of the record it names).
`ExportUuidRemapper` needs no change: every reference is a `{table}Uuid` string and every identity a
`uuid`, so a clone's pads point at the clone's records by construction.

The structural fields of a page (`row`, `sortOrder`, `width`, `name`, `solo`, `flow`) have **no
defaults** in their DTOs, so canonical JSON always writes them — a layout is positions, and a
position omitted for being zero would read as a document with holes. Only the three pad references
default.

**Session 3 of the same plan removed, under this same number**: `templateGroups/`,
`PaletteJson.groupUuid` and `sortOrder`, `LookJson.sortOrder`, `CueJson.pinnedToBusk` and
`CueSlotJson.cueStackUuid`. No v11, because nothing but the dev desk wrote v10 between the two
sessions, so no peer could hold a repo the later reader would import wrong and push back.

A v10 archive written *before* that session may still carry `cueStackUuid` on a slot. The key is
unknown now, `ignoreUnknownKeys` drops it, and the slot arrives naming nothing — so the importer
**warns and drops that slot** rather than failing the pull. That is the pad's rule applied to a
slot, and it is why the arity check splits: two arms aborts, none warns.

### Version 9 — palette groups *(removed at v10)*

> Palette groups no longer exist: v10's session 3 deleted the folder, the field and the feature
> when the busk page took over ordering and exclusivity. Kept as the record, the way §"Version 7"
> keeps the retired `palette` story — a reader meeting a v9 archive still imports it, ignoring the
> folder and the key.

**v9 was a second instance of the v6 shape**: a new folder, `templateGroups/{uuid}.json` (name and
top-level `sortOrder` only), plus one optional reference on the palette, `PaletteJson.groupUuid`.
Membership lives on the palette rather than in a member list on the group, so a group document
never changes when a palette joins or leaves it — one record moves per drag, not two.

`minReader` stays at **5**: a missing folder reads as empty and the field defaults to null, so every
older archive imports untouched. Only the writer's number moves, and the reason is the one the v8
note above frames as the real question — *would an older reader import this record wrong, and then
write its mistake back?* A v8 reader would import every palette ungrouped and never look at the
folder; its next push is wipe-then-export, which writes no `templateGroups/` and no `groupUuid`,
deleting every peer's groups. That is not the SpeedMaster "null is a valid state" case: a group
changes what a busk press *does* (its siblings release), so silently dropping one changes behaviour
on stage. Bumping the writer makes a v8 install refuse the repo, which is the only outcome that
loses nothing.

Two importer details, both deliberate: groups import **before** palettes so the reference
resolves in one pass, and a `groupUuid` naming a group the archive does not carry **warns and
imports the palette ungrouped** rather than aborting the pull — a group is an enrichment of the
palette (its place and its siblings), not its content, so a palette that has lost its group is
still a whole palette. Contrast a cue layer, which is nothing without its source and does abort.
`ExportUuidRemapper` needs no change for the same reason it needed none at v8: `groupUuid` is a
uuid string, so a clone's palettes point at the clone's groups by construction.

### Version 8 — a palette may hold an FX

**v8 is the worked example of an optional field that still needs a bump.** `template_effects`
travels inline as `TemplateJson.effect: TemplateEffectJson? = null` (now `PaletteJson.fx`) — one new optional field with a
null default, which the rule of thumb above would wave through.

It bumps anyway, because that field is the *record's whole content* rather than an enrichment. A
palette holds values **or** one FX (fx-templates D1), so an FX palette has no rows at all:
a v7 reader would import it as a hollow, rows-less palette — one its own write boundary would
refuse — and then write that hollow record back over the FX on its next push. `minReader` stays
at **5**, since every older archive still imports untouched; only the writer's number moves, which
is exactly the v6/v7 shape.

Nothing else in the sync layer needed changing, and that is worth recording: `ExportUuidRemapper`
collects identities from *any* field named `uuid` at any nesting depth and substitutes blindly
across the JSON text, so the nested `effect.uuid`, both speed-master references, and a `tmpl:{uuid}`
colour reference **inside the `parameters` map** are all re-pointed on clone with no field-aware
code. A new inline child is remapped correctly by construction.

### Version 6 — palettes as their own entity

**v6 is the worked example of a one-directional break.** Palettes got their own tables, so the
export gained a `templates/` folder and `CueLayerJson.lookUuid` became *optional* beside a new
`templateUuid` — exactly one of the two is set.

Only `formatVersion` moved; **`minReader` deliberately stayed at 5**. A v5 repo still imports
unchanged: it has no `templates/` folder (a missing directory reads as empty) and every one of its cue
layers carries a `lookUuid`. What the bump buys is the *other* direction — a v5 install must refuse a
v6 repo, where a cue layer may carry `templateUuid` alone and a v5 reader would take `lookUuid`'s null
straight into `UUID.fromString`. That is a **Java platform type**, so Kotlin permits the null with no
compile-time stop and it fails as a bare NPE naming nothing. The importer's own null check is written
out longhand for that reason.

### Version 2 — FOH stage geometry

Bumped when the FOH 3D stage view landed. Additive changes only; `minReader`
stayed at `1` because v1 readers tolerate the new optional fields via
`ignoreUnknownKeys`. Specifically:

* `FixturePatchJson` gained `stageZ` (depth, metres), `baseYawDeg`,
  `basePitchDeg` — see `docs/fixtures-engineering.md` for the FOH-relative
  coordinate system. The pre-existing `stageX` / `stageY` fields are
  reinterpreted as **metres** in the same coordinate system; before v2 they
  were a UI-internal 0–100 percentage.
* `ProjectJson` gained `stageWidthM`, `stageDepthM`, `stageHeightM` —
  per-venue stage bounds for the renderer.

Reinterpreting `stageX` / `stageY` is the closest thing to a semantic break
in v2; bumping `formatVersion` makes that explicit even though the wire
shape is technically backward-compatible. There is no live data migration —
the project repo this lighting rig was bootstrapped against had only test
coordinates, and they are expected to be re-placed in metres.

### Version 3 — Riggings, stage regions, Z-up

Bumped when riggings became a first-class entity, stage regions arrived, and
the coordinate system flipped from Y-up to Z-up. Both `SUPPORTED_FORMAT_VERSION`
and `MIN_SUPPORTED_FORMAT_VERSION` are 3 — older repos are **rejected on
import** (HTTP 422 with a "re-export from a newer install" message). No
graceful v2-to-v3 migration code: this project hasn't shipped beyond the dev
box, so backwards-reader plumbing would be dead weight. (Once the project
runs on a real lighting console, the next breaking bump should add a
v3-to-v4 reader instead of repeating this shortcut.)

Wire-format changes:

* `FixturePatchJson` lost `riggingPosition` (the legacy free-text string)
  and gained `riggingUuid` (FK to a Rigging by UUID).
* `FixturePatchJson.stageY` / `stageZ` swap meaning — `stageY` is now depth
  (was height), `stageZ` is now height (was depth). Same field names,
  different axes.
* New `RiggingJson` table — pose (position + yaw/pitch/roll), name, optional
  `kind` advisory label.
* New `StageRegionJson` table — rectangular platforms describing the
  playable surface beyond the project bounding box.

Local DB migration (removed): `State.migrateRiggingsV3` ran on PG installs that
still had a `rigging_position` column — it went with the PostgreSQL-gated
migrations, before the 2026-08-24 removal of the rest. It read each distinct legacy string, minted
a Rigging row per `(projectId, riggingPosition)` pair (name = the legacy
string, geometry null), updated `fixture_patches.rigging_id` to point at the
new row, swapped `stage_y` ↔ `stage_z` on every patch (Y-up → Z-up), and dropped
the `rigging_position` column. Idempotent — gated on the column's existence.

On import (manual fresh-import or post-pull replace), an export whose
`formatVersion` is greater than `SUPPORTED_FORMAT_VERSION` is rejected (HTTP 422);
same if it is less than `MIN_SUPPORTED_FORMAT_VERSION`. On pull, the remote
`formatVersion.json` is read straight from the fetched git ref **before** the
working tree is touched (see "Pre-pull formatVersion check" under
[Remote sync (Phase 4)](#remote-sync-phase-4)) so a too-new repo can't corrupt
the local working tree. When Phase 5+ migrations land, they live at
`sync/migrations/V{n}_to_V{n+1}.kt` and run before the importer's three-way diff.

### Version 4 — Prompt-book PDF binaries

Bumped when the script PDF a prompt book is bound to began travelling in the
repo. `SUPPORTED_FORMAT_VERSION = 4`; `MIN_SUPPORTED_FORMAT_VERSION` **stays 3**
so a v4 install still reads pre-v4 (JSON-only) repos. The writer always emits
`formatVersion = 5`.

The bump is deliberately a hard gate rather than a graceful additive change: a
pre-v4 install lacks the wipe-preserve/reconcile logic below, so on its next
snapshot it would delete `promptScripts/` and **revert the PDF onto every peer**.
Emitting v4 makes such an install refuse the repo as too-new (the same
`formatVersion > SUPPORTED` check used everywhere else), which is the protection.
For that to work the value must actually be on disk: `FormatVersionJson`
force-encodes both fields with `@EncodeDefault(ALWAYS)`, because the canonical
encoder's `encodeDefaults = false` would otherwise omit them (serialising the
whole object to `{}`) and every reader would fall back to its own compiled-in
default — silently defeating the gate. This also fixes that latent gap for good.

Wire-format / repo-layout change: a new top-level `promptScripts/{sha256}.pdf`
directory holding the raw PDF bytes. There is **no JSON DTO** — the file is the
content, keyed by its own SHA-256 (which is also the book record's `scriptHash`).

**Binaries never touch the text machinery.** PDFs are content-addressed and
immutable, so they are *not records*: they're excluded from `RecordHasher`, the
three-way diff, and `JGitClient.walkTree` (which UTF-8-decodes blobs and would be
lossy — and, at up to 100 MB each, expensive). They move only as raw bytes via
[`PromptScriptRepoSync`](../src/main/kotlin/uk/me/cormack/lighting7/sync/PromptScriptRepoSync.kt):

* **store → tree** (`reconcileTree`) — on every export/snapshot, and on the
  auto-merge path after the DB is merged. Copies the referenced hash's PDF from
  the local store into `promptScripts/`, deletes orphaned hashes (a `scriptHash`
  change or a deleted book), and — critically — **never deletes a referenced
  hash's file even if the store lacks the bytes**, so a store-less install can't
  drop the repo copy. The merge call is what puts the *winning* side's PDF into
  the merge commit, since the record overlay only writes JSON.
* **tree → store** (`hydrateStore`) — on every pull (from the real git checkout,
  post-`resetHard`) and on manual import (from the export folder). Copies
  `promptScripts/*.pdf` into the local store so the book renders without a manual
  re-import.

Supporting pieces:

* `promptScripts/` is exempt from the snapshot **wipe**
  (`SyncWorkingTree.isPreserved`) — see the no-data-loss rule above. Unchanged
  PDFs keep their mtime, so `stageAll` treats them as no-change and they aren't
  re-committed.
* `.gitattributes` gains `promptScripts/** binary` so git skips EOL
  normalisation and textual diffing. The rule is **back-filled** onto
  already-initialised repos (`writeMetadataFiles` appends it if missing).
* `walkTree` prunes the `promptScripts/` subtree, so the diff input and the
  fast-forward scratch reconstruction never see (and never corrupt) the bytes.

There is no live migration: a pre-v4 repo simply has no `promptScripts/` dir;
the first v4 push adds it and stamps `formatVersion = 5`.

## Machine-local data

Per-rig fields (controller IPs and similar) live in the `machine_overrides`
table — keyed by `(projectId, tableName, recordUuid, fieldName)` with a
canonically-encoded `valueJson`. Reads and writes go through the
`Overrides` helper in
[`sync/Overrides.kt`](../src/main/kotlin/uk/me/cormack/lighting7/sync/Overrides.kt),
which serialises values via the same `canonicalEncode` / `canonicalDecode`
pair used for synced documents. Typed accessors exist for strings
(`getString`/`setString`) and ints (`getInt`/`setInt`) over a shared generic
core; a malformed row decodes to `null` rather than throwing, because an
override is advisory data in a table a user can hand-edit.

The universe-configs route is the consumer, with two fields:

| Field | Accessors | Runtime effect |
|-------|-----------|----------------|
| `address` | `resolveUniverseAddress` / `setUniverseAddress` | Controller IP. Changing it rebuilds controllers via `DbFixtureLoader`. |
| `refreshIntervalMs` | `resolveUniverseRefreshIntervalMs` / `setUniverseRefreshIntervalMs` | Art-Net transmit interval, `23..1000` ms, default 25. Hot-swaps on the running controller — no rebuild. See [dmx-engineering.md §Refresh interval](dmx-engineering.md#refresh-interval). |

`PUT /api/rest/projects/{id}/universe-configs/{configId}` upserts either; `GET`
reads them back, reporting `refreshIntervalMs` as an *effective* value plus a
`refreshIntervalOverridden` flag so the UI can distinguish "the default" from
"pinned on this desk". Clearing the interval needs the explicit
`resetRefreshInterval` flag rather than a `null`, because kotlinx-serialization
cannot tell an absent property from an explicit null — `address` sidesteps that
with an empty-string sentinel, which has no `Int` equivalent.

Both are dropped when the universe row is deleted: overrides FK to the
*project*, not the universe, so anything left behind is an orphan keyed by a
UUID that no longer exists.

The transmit interval is machine-local for the same reason the IP is — it
exists to suit the node and fixtures physically present at one venue, and must
not follow the project to the next rig. Runtime DMX output picks both up in
[`DbFixtureLoader`](../src/main/kotlin/uk/me/cormack/lighting7/show/DbFixtureLoader.kt).

The legacy `DaoUniverseConfigs.address` column is retained for schema
compatibility but is no longer the source of truth. The one-shot startup
migration in `State.initDatabase` that moved pre-Phase-2 values into
`machine_overrides` and nulled the column was removed on 2026-08-24 with the
rest of the migrations (see
[`InstallBootstrap.kt`](../src/main/kotlin/uk/me/cormack/lighting7/state/InstallBootstrap.kt)),
having already run everywhere it needed to. A future phase can drop the column.

The exporter never serialises override values: machine-local fields stay
in the local SQLite DB by construction. On import, no override rows are
created — the operator re-enters per-rig values via the universe-configs
UI on the importing machine.

This is the precedent for any future per-install field. The decision tree
in `CLAUDE.md` §"Database changes and cloud sync" guides which side of the
portable/machine-local line a new field falls on.

**A scene element's *Full detail* is an override** (scrim plan D12): `stage_elements` /
`displayDetail` = `"4096"` on the element's uuid, set by `PUT stage-elements/{id}/display-detail` and
answered as `StageElementDto.fullDetail`, so a hero cloth loads its 4096 px copy on this desk only.
Deleting the element deletes the row; a clone carries it with every other override. The images'
derived copies are machine-local too, as files beside the store's originals (`derived/`), and never
reach a repo.

**`effect_cartridges` is machine-local in its own table** (pyro plan D1; it replaced stage-view plan
session 9's `effect_tube_state` at database step 20) — the "wholly machine-local" branch of that tree,
like `sync_configs`, rather than an override: a row is a one-shot tube holding a cartridge
(`patch_uuid`, `trigger`, `last_fired_at` as a nullable `utcInstant`), and an empty tube is the absence
of a row. What is loaded in a confetti cannon on this rig is a fact about the physical cannon in
this hall, not about the project, so it never travels, is never cloned (`SyncCoverageTest` records it
`MachineLocal`) and is never wiped by an import. It is keyed by the patch's **uuid** with no foreign
key, so a row survives a re-import of its project (an import keeps uuids) and simply stops mattering
for a patch that is gone. `state/EffectsService.kt` reads it into memory when a show starts and writes
it off the firing path, on its own worker thread, so a fire never waits on SQLite.

**`fixture_notes` is machine-local in its own table** (phone-views plan D23), the same branch as
`effect_cartridges`: a note against a fixture, written from Check on a phone, is about the lantern this
desk drives, not the show. It has no project column, is keyed by the patch's **uuid** with no foreign key,
and keeps the fixture's name (`fixture_label`) for when the patch has gone, so a note survives a re-import,
a detach, an unpatch and a struck project, and the Notes view lists it under *Not in this rig*. An attach
that gives a show's patch a new uuid (paired with the venue's, or kept under a fresh one) moves its notes
with it, as it moves its cartridges (`VenueAttach.moveNotes`). It is never exported, imported or cloned
(`SyncCoverageTest` records it `MachineLocal`; `FixtureNotesRoutesTest` holds the clone and the detach,
`VenueAttachTest` the attach), and the undo journal never sees it, having no sync folder.

## Install identity

Each install carries a stable identity — one row in the `installs` table,
bootstrapped on first DB init by
[`State.ensureInstallRow`](../src/main/kotlin/uk/me/cormack/lighting7/state/State.kt)
with `friendlyName` defaulting to the system hostname. The user can rename
it via `PUT /api/rest/install`; the UUID is immutable.

The exporter writes the local install's identity into `installs.json` so
exported folders carry a "produced by" stamp for human readers and for
future cloud-sync attribution. Phase 1 wrote an empty stub; Phase 2 fills
it. The importer treats `installs.json` as informational — it doesn't
copy the foreign install's identity into the local install row.

**A change confined to `installs.json` is not a commit.** Every snapshot
unions the local install into the registry, so a new install's first snapshot
of a project it pulled — and any install's snapshot after a rename — differs
from HEAD in that file and nothing else. `SnapshotEngine` puts the file back
to HEAD and reports no changes, so a desk that has edited nothing has nothing
to push; the registration rides along with the install's first real commit,
which is the first commit the history view needs to credit it for. Until
then a sync from it is `NO_OP`. When that first commit reaches the remote as
an auto-merge, the merge tree starts from the remote's `installs.json`, so
`autoMerge` unions the local side's registry back in — but only into a merge
that commits anyway, or it would be the registration-only commit again.
`SnapshotEngineTest` and `PullOnlySyncTest` pin both halves, the merge's
included.

The install row is machine-local; it never leaves the local SQLite DB.

## Project import semantics

The Phase 1 importer is intentionally restrictive — it's the manual-backup
case, not multi-master sync. Import:

1. Validates `formatVersion == 3` (422 otherwise — too old or too new).
2. Refuses (409) if a project with the imported UUID already exists. The
   operator can delete that project or skip the import; merge is Phase 5+.
3. Refuses (409) if the imported name collides with an existing project's
   name (unique index). The operator supplies a `nameOverride` to
   disambiguate.
4. Forces `isCurrent = false` and `activeEntryId = null` on insert. The
   operator puts the imported project on the rig explicitly, with *Make
   current*.
5. Resolves UUID-keyed FKs in topological order: `projects → scripts →
   fxDefinitions → looks → … → cues → cue-children → showEntries →
   cueSlots → controlSurfaceBindings → surfaceJobs`.
6. Wraps the whole sequence in a single
   `transaction(state.database) { … }` — any FK or validation failure
   rolls back atomically.

### Importer modes

The importer's per-kind functions read a `RecordSource` (`sync/RecordSource.kt`) and run in one of two
modes (undo plan §3.5):

- **Insert**, every whole import and clone: a `DirSource` over the archive's folders (old folder names
  and old words read through `LegacyNames`), every record a new row. An import that replaces a project
  (`replaceInTransaction`: a snapshot restore, a venue's Discard, and a pull, merge or applied conflict that cannot
  go in record by record) notes
  the project's row ids before it deletes the rows, and inserts each record it finds by uuid with the id it
  had, so what the running show names by id is still there. A Look's and a palette's rows and FX, a patch's
  placements and a group's members keep theirs too; other embedded rows, and records new to the desk, take new ones.
- **Upsert**, an undo or redo (`ProjectImporter.restore`, `docs/undo-engineering.md` §"Restore"), records brought
  back from a snapshot, and a pull, merge or applied conflict (§"Pull → DB"): an
  `ImageSource` over record images, already in today's words. A record found by
  uuid within the project is updated in place — a Look's and a palette's rows and FX, a patch's
  placements and a group's members matched by uuid and kept, its other embedded children deleted and
  inserted again from the image — and one not found is
  inserted with the row id its image kept (`DaoX.new(rowId)`; the tables are
  `AUTOINCREMENT`, so an id is never reused). The uuid → row maps start from the project's rows, the
  pinned venue's under them for a show on one, so a restored record links to whatever it names as it now
  stands. A stack's entries are renumbered only in the stacks the upsert touched, and the explicit
  numbers it writes are freed first. Each folder is read only when the undo restores one of its records.

Every portable folder runs in both modes (`RESTORABLE_FOLDERS`, undo plan session 5), and so does the
project's own fields. A script's record is its meta with its body as `body` from either source:
`DirSource` reads `{uuid}.meta.json` and `{uuid}.kts` together, as `MapSink` writes one. A new portable
folder's import function must take the `Run`, place its rows through `Run.row` (and an embedded child
through `Run.children`), and add its delete to `ProjectImporter.deleteRecord`, its folder to
`RESTORE_ORDER` and its row to `KindEffects`: `RecordRestoreTest` fails until it has, and its identity
test then covers it.

## Project cloning

`POST /project/{id}/clone` is implemented **on top of this export format**, in
`sync/ProjectCloner.kt`: export the source to a temp dir → mint fresh UUIDs →
import under the new name. There is deliberately no table-by-table clone
walker. The previous hand-written one covered 5 of 21 project-owned tables, so
clones silently lost their patch list, fixture groups, universes, cue-layer
assignments, cue triggers, cue slots, FX definitions, riggings, stage regions,
parked channels, surface bindings and prompt book. Routing clone through
export/import means a table is cloned the moment it's wired into the exporter
and importer — no third place to remember.

`ExportUuidRemapper` does the identity minting, schema-agnostically in both
directions. **Which identities exist** is read out of the documents: the value
of any field named `uuid`, at any nesting depth. That deliberately does *not*
use `RecordHasher.scanRecordKeys` — that enumerates records by filename, and a
record embedded in a parent document (a fixture group's `members`, an FX
preset's `propertyAssignments`) is not one, so those identities went unremapped
until this was fixed. Every reference field is named `{table}Uuid` rather than
`uuid`, so a reference never mints an identity of its own. **How they're
replaced** is a blind UUID-for-UUID substitution across the JSON, which
preserves the graph without knowing a single field name; a table added later,
as a folder or as an embedded array, is handled with no change to the remapper.

Because the substitution isn't field-aware, a UUID inside a free-text column
(`cues.notes`, an FX definition's `script`, a binding's `targetPayload`) is
rewritten too. For a reference that's correct; for prose it's a cosmetic edit
to a string naming a record that no longer exists in this project. Field-level
exclusions would buy that back at the cost of the per-table knowledge the class
exists to avoid.

Left untouched: `installs.json` (install identities, not records — exempt from
both collection and substitution), the `scripts/{uuid}.kts` bodies and any
other non-JSON sidecar (only `.json` documents are parsed and rewritten;
filenames are still renamed), and the `promptScripts` PDFs and `sceneImages`
images (binary, content-addressed — `RecordHasher.BINARY_DIRS`).

A clone is a **distinct sync identity**: new project UUID, new record UUIDs, no
`sync_configs` / `sync_state` / linked repo / session history. It is not
`isCurrent` and doesn't inherit `activeStackId`.

**Known limitation, narrowed at v11.** `control_surface_bindings.targetPayload` addresses
cues and stacks by *integer row id* as well as by uuid. A row written **before v11** carries only
the int, which nothing can translate: a clone's or a cross-install import's pre-v11 cue/stack
bindings resolve to `MissingCue` / `MissingStack` and must be rebound (or re-saved, which fills the
uuid). Every row written at v11 or later carries the uuid and clones correctly. The second half of
`FU-SYNC-BINDING-PAYLOAD-UUIDS` — project-scoping `CueStackManager`'s lookups so a stale int can
never reach another project's row — is still open in
[`docs/plans/followups.md`](plans/followups.md).

One deliberate exception to "the export is the whole story": clones **do**
inherit `machine_overrides`, notably the per-universe controller IPs. Those are
excluded from the export because they're per-rig, but a clone lands on the same
machine as its source, so carrying them means a cloned project can output DMX
without re-entering every address. The copy translates each `recordUuid`
through the clone's UUID mapping, and is best-effort after the import commits —
mirroring the PDF hydrate, since a missing IP is fixable in the universe editor
and not worth discarding a clone over.

## Guarding coverage

Three tests form a closed loop over "everything is carried everywhere". Each
pins a different pair, and they share one fixture — `testsupport/
RichProjectFixture.kt`, which seeds a project with rows in every portable table
and non-default values in the interesting nullable columns:

| Test | Pins | Catches |
| --- | --- | --- |
| `ProjectRoundTripTest` | importer → exporter | importer drops a field the exporter writes |
| `ProjectCloneTest` | clone → exporter | clone drops a table, field, or mis-wires an FK |
| `SyncCoverageTest` | exporter → schema | a new table has no recorded disposition, or is declared portable but produces no export output |
| `RecordKindsTest` | `MapSink` → `DirSink`, kind → folder | a record kind missing for a disposition's folder; the in-memory records differing from the files, or one kind's output from its folder of a whole export |
| `ExportGoldenTest` | exporter → its own past bytes | any change to what the exporter writes, intended or not |

`SyncCoverageTest` exists because the round-trip test has a blind spot worth
naming: it compares two *exports*, so a field missing from both the exporter
and the importer is missing symmetrically and passes. It closes that from the
other end, asserting against `models/Schema.kt`'s `ALL_TABLES` — the same list
`State` builds the schema from. Adding a table there without recording a
disposition (portable / machine-local / excluded) fails the build.

Its granularity is the table, not the column: a portable table whose fields are
partly missing from the exporter still satisfies it. Field-level fidelity is
the fixture's job, which is why the fixture sets non-default values — a column
left at its default is omitted from canonical JSON, so a copier that drops it
looks correct.

`ExportGoldenTest` hashes the rich fixture's export, and a show on a venue's, with every uuid
replaced by a token taken from where the uuid appears (colour refinement over the files that name
it), since the fixtures mint random uuids. The hashes were recorded before the exporter was cut into
record kinds; a deliberate format change records new ones in the same commit.

`ProjectCloneTest` compares source and clone by inverting the clone's UUID
mapping and demanding byte-identical exports. That's stronger than normalising
UUIDs away: it pins every FK to the *corresponding* record, so a clone that
wired two group members to the same patch would still fail.

Its companion test — that source and clone share no identities — scans both
exports for UUIDs with a plain regex rather than asking `ExportUuidRemapper`
what it considers an identity. That independence is the whole point: the first
version of that assertion compared the remapper's own returned mapping, whose
keys and values are disjoint by construction, so it passed while embedded-child
UUIDs were being copied verbatim. A guard computed from the thing it guards
proves nothing.

## Working tree (Phase 3)

Each project gets its own per-UUID JGit working tree at
`<state.syncWorkingTreeRoot>/{projectUuid}/repo/`. The default root is
`appDataDir().resolve("sync")` (so `~/Library/Application Support/lighting7/sync/…`
on macOS); override via the `sync.workingTreeRoot` knob in `local.conf` to
point at a different volume or, in tests, at a temp directory.

Two metadata files live at the working-tree root and are written-once by
[`SyncWorkingTree.ensureInitialised`](../src/main/kotlin/uk/me/cormack/lighting7/sync/SyncWorkingTree.kt):

* **`.gitignore`** — excludes OS junk (`.DS_Store`, `Thumbs.db`, `desktop.ini`).
* **`.gitattributes`** — `* text=auto eol=lf`. This is load-bearing: without
  it, a Windows install committing into the same repo as a macOS install
  would produce a diff for every file on first push.

The repo is initialised with `--initial-branch=main` so HEAD points at
`refs/heads/main` from the unborn state — JGit's default is `master`
regardless of the host's git config, which would surprise anyone running
`git log` on the result.

### Wipe-then-export idempotent strategy

Snapshots use a wipe-then-re-export approach in
[`SnapshotEngine`](../src/main/kotlin/uk/me/cormack/lighting7/sync/SnapshotEngine.kt):

1. Open or init the repo via `SyncWorkingTree.ensureInitialised`.
2. **Delete** every file under the working tree except `.git/`,
   `.gitignore`, `.gitattributes` (`SyncWorkingTree.cleanTrackedFiles`).
3. Re-run `ProjectExporter.export(projectId, path)` to repopulate the
   tree from the current DB state.
4. `git add -A` (modelled by `JGitClient.addAll`, which combines
   `AddCommand` for new/modified files with `RmCommand` for missing
   tracked files).
5. If `git status` is clean (nothing staged), short-circuit and return
   `SnapshotResult.NoChanges`. Otherwise, commit.

The wipe is what makes deletions surface: if a cue stack is deleted from
the DB and we only re-ran the exporter without the wipe, the stale
`cueStacks/{uuid}.json` would linger and `git status` would report no
change. The wipe + re-export forces the tree to mirror the DB exactly,
so deletions show up as removed files in the next commit.

### Snapshot commit format

Author identity comes from the `installs` row:

* **author/committer name**: `friendlyName`
* **author/committer email**: `{shortInstallUuid}@lighting7.local` where
  `shortInstallUuid` is the first 8 hex chars of the install UUID.

Commit message format: `{friendlyName}: {summary} [install:{shortUuid}]`,
where `summary` is the user-supplied message or, if absent,
`Snapshot {ISO-8601 timestamp}`. The `[install:{shortUuid}]` suffix is the
attribution marker that future cloud-sync phases will use to thread
multi-install history together — keep the format stable.

### `sync_configs` table

```
sync_configs
  id PK
  project_id FK -> projects (UNIQUE)
  repo_url VARCHAR? NULL          -- populated in phase 4
  branch VARCHAR DEFAULT 'main'
  enabled BOOLEAN DEFAULT false   -- toggled in phase 4
  auto_sync_enabled BOOLEAN DEFAULT false
  auto_sync_interval BIGINT? NULL -- java.time.Duration, nanoseconds
  last_synced_sha VARCHAR? NULL   -- last successful push sha (phase 4+)
  last_synced_at TEXT? NULL      -- UTC instant, 'YYYY-MM-DD HH:MM:SS.mmmZ'
  repo_name VARCHAR? NULL         -- a cloud repo's name, cached from the cloud (cloud-p2 plan D2)
```

Phase 3 reads/writes only `branch`. The other fields exist so the form on
`/projects/{id}/sync` can collect remote details ahead of phase 4, but the
backend ignores them today. The table is **machine-local** — never
serialised to the cloud repo (storing PATs or remote URLs in synced JSON
would be a credential leak waiting to happen).

The `sync_configs` row for a project is created lazily on first read by
`ensureSyncConfig` in
[`routes/cloudSync.kt`](../src/main/kotlin/uk/me/cormack/lighting7/routes/cloudSync.kt),
so the UI form always has data to render even on the very first visit.

### REST surface

All endpoints live under `/api/rest/projects/{projectId}/sync/...`:

| Method | Path | What it does |
|---|---|---|
| GET | `/config` | `sync_configs` row, with `cloud` |
| PUT | `/config` | Update `repo_url` (a cloud repo's only, else `GITHUB_RETIRED` or `NOT_A_CLOUD_REPO`) / `branch` / auto-sync |
| POST | `/cloud` | *Sync to the cloud*: make the project's cloud repo (or attach the one it has), then its first sync (§"The cloud") |
| GET | `/api/rest/cloud-sync/repos` | The org's cloud repos, each with `syncedHere`, `projectId` and `kind` |
| GET | `/status` | `{ workingTreePath, hasRepo, head, dirty }` |
| GET | `/log?limit=50` | Recent `CommitInfo[]` |
| POST | `/snapshot` | Take a snapshot commit (refused while session active) |
| POST | `/run` | Run the full pipeline (returns `CONFLICTS_PENDING` if same-record conflicts) |
| GET | `/conflicts` | Active session + flat conflict list |
| POST | `/resolve` | Set `LOCAL` / `REMOTE` per record |
| POST | `/apply` | Apply resolutions, commit, push |
| POST | `/abort` | Drop the active session |
| GET | `/restore/{sha}` | What restoring that snapshot would do (§"Restoring a snapshot") |
| POST | `/restore` | `{sha, token, note?}`: restore it as a new commit on top |
| POST | `/restore/records` | `{sha, records, token?, dryRun?}`: bring chosen records back (§"Bringing records back") |

JGit calls are blocking and run inside `withContext(Dispatchers.IO) {…}`;
the snapshot engine wraps that boundary itself, route handlers wrap their
own log/status calls.

### Restoring a snapshot

`sync/SnapshotRestore.kt` (sync-restore plan, `docs/plans/completed/sync-restore-plan.md`) puts a show back to
one of its snapshots — HEAD or an ancestor of it — as a **new commit on top**, never a reset or a
force-push, so a peer reaches it by fast-forward or merge like any other commit. It goes **through the
database**: the target's tree is extracted to a scratch directory (`JGitClient.extractTree`, binaries
included), imported by `ProjectImporter.replaceInTransaction` — `replaceFromWorkingTree` without its
history clear — and the next snapshot writes it. So deletion markers come from `sync_state` as they do
for any deletion, the commit is in today's format, and an older snapshot is read as an older archive is.
Shows only, admins only, REST only: a venue answers `VENUE_DRAFT_NOT_SYNCED`.

**The review is the restore rolled back.** In one transaction: the project exported to memory
(`exportRecords`), the target imported, exported again, judged against its venue (`ShowBehind.judge`),
rolled back. The two exports are compared by record key and hash, both in today's format — never two git
trees, which would count a format change as an edit — into `BACK` (only in the target), `GONE` (only
now) and `CHANGED`, grouped by folder in the exporter's order and labelled by `RecordLabeler.name`. The
project record is not listed: the fields that differ are `project` (name, description, stage size,
origin) and `venue` (the pin, `behind` at the restored pin, and `runAgainst`). Two of the project's
fields never come back: *In production* stays as it is now, and so does the name when another project
now holds the snapshot's (`project.nameKept`). The show's runs and its show settings (curtain time,
interval length) are a log and its panel's, not show content (D13): the restore's import is told
`keepLogs`, so it neither deletes the project's runs nor reads the snapshot's `showRuns/`, the step-4
write check ignores that folder, and `adjustProjectJson` keeps both settings as they are now. The review's `token` is the SHA-256 of the target sha,
every listed record's `(folder, uuid, change)` and the `project`, `venue` and `addresses` fields — never
the head, so a snapshot that changes nothing listed keeps it. `noChanges` is no record, no project field
and the same pin.

**Addresses follow the records.** A universe or patch the target makes the show's own again, whose uuid
the show's venue (now's pin or the target's) holds a machine override for — a snapshot from before an
Extract — gets that override copied to the show's id, as Detach copies one (`addresses.copied`). A
restored universe left with no address on this desk — its rows went in an Attach — is named in
`addresses.missing`.

**The restore**, under the project's sync lock for its whole run (`RemoteSyncEngine.restore`):

1. **Sync first**, with a repo attached, through the engine's own run under the lock it holds. A
   conflict session, from before or opened now, refuses `SESSION_PENDING`; a remote that can't be reached
   — a `GitTransportException` (JGit's transport failure under a name of its own, a 30-second idle
   timeout among them), `AUTH_FAILED`, `GITHUB_RETIRED`, `NOT_A_CLOUD_REPO`, `PUSH_REJECTED`, `CLOUD_NOT_ADOPTED`, or a cloud refusal —
   restores on this desk only, said in `notes` (a push's refused credentials arrive as a
   `GitAuthException` and count the same); any other failure refuses with its code, a failed import of
   the pulled tree as `RESTORE_UNREADABLE` (or its own `VENUE_MISSING` / `PROJECT_MISMATCH`). A bad
   note or a blank sha or token is refused before this step.
2. **Check**: the review computed again; `noChanges` → `RESTORE_NO_CHANGES`, a different token →
   `RESTORE_REVIEW_STALE` with the new review in the body.
3. **Snapshot** `Before restoring {shortSha}`, usually nothing after the first sync. `before` is HEAD
   now: the show as it stood, and restoring it is the undo.
4. **Import**, in one transaction: the project exported again and compared with `before`'s records; a
   write that landed since step 3 refuses `RESTORE_REVIEW_STALE` (the step-3 snapshot stays). Then the
   import and the override copies; after it commits, the history's clear point (*Restored a snapshot*)
   and both stores hydrated from the scratch tree (`PromptScriptRepoSync`, `SceneImageRepoSync`), so a
   PDF or an image the store had lost comes back.
5. **Snapshot** `Restored {shortSha} from {yyyy-MM-dd HH:mm} UTC[: note]` with a
   `Restored-From: {full sha}` trailer after a blank line, which `CommitInfo.restoredFrom` reads (only
   as a line of its own). The activity log gets one `RESTORED` row with the counts.
6. **Reload** the live show with carry, which keeps what was running as a pull imported whole does (§"Remote sync", step 10); when the review said `runAgainst` — the restored pin is behind
   its venue on output and the show is not held now — `VenueHoldService.runAgainstOnLoad` first, so the
   running show is never held by its own restore.
7. **Push**, when the first sync reached the remote and the desk pushes: the engine's run again, merging
   as any sync does. A diverged merge takes the remote's name, description and stage size
   (`mergeProjectPin` keeps only the pin, the origin and *In production*), and `notes` says which it
   took. A push that fails here is a note, never a failed restore: the restore has committed, and the
   next sync pushes it. A pull-only desk keeps the restore in its working tree and says so.

The database moves before git (steps 4, 5), as a fast-forward does. The POST emits `cloudSyncStarted`
and `cloudSyncDone` / `cloudSyncFailed` — no `cloudSyncDone` when the push opened a conflict session,
which announced itself — and `projectDetailsChanged` for the show and the venues it was and is on.
Step 4 compares a script's body as git stores it, with CRLF line endings made LF by the working tree's
`eol=lf`. No table, column or `formatVersion` change: a restore commit is
an ordinary snapshot with a trailer in its message.

**On the desk**, each History row's menu (`frontend/src/components/cloudSync/HistoryPanel.tsx`) has
*Review and restore…*, off on the newest row and absent on a venue's, and *Copy commit id*; a restore's
commit is marked with the snapshot it went back to. `RestoreReviewDialog.tsx` draws the review, takes
the note, puts a `RESTORE_REVIEW_STALE` answer's review in its place, and toasts the done restore with
*Undo*, which opens the review of `before` through the Sync tab's `?review={sha}`.

### Bringing records back

`POST …/sync/restore/records` `{sha, records: [{folder, uuid}], token?, dryRun?}` (sync-restore plan
session 3) puts back only the records chosen from the review — each a `BACK` or `CHANGED` one; a `GONE`
one, one as the snapshot has it, `project.json` or a folder outside `RESTORABLE_FOLDERS` is 400
`RESTORE_INVALID`, since taking a record away is an ordinary delete. **Also needed** joins them,
transitively: every record the target holds and the show lacks that a chosen one names by uuid (a
`…Uuid` field, a `…Uuids` list or each `pal:` reference in a value, a list's included, the field saying
the folder where it can), the prompt book an anchor or note sits in, and every such record that is
**part of** a selected one — a cue's rows, layers, FX, triggers and stack entries, an entry's
prompt-book anchors, and a stack's entries only when the stack itself is chosen, so a cue of a deleted
stack brings the stack back with that cue's place alone. A reference by key (a cue row's fixture)
brings nothing. P7 holds as for a restore: the venue's machine overrides for a universe or patch it
brings back are copied to the show's id, and a universe left with no address here is named
(`addresses`). `dryRun` answers the selection, chosen first, its `addresses`, its `token` — the SHA-256
of the target sha, each selected record's folder, uuid, change and its hashes now and then, and the
addresses — and, on the live project while a cue is held, `moves`: what it moves on stage, in undo's
confirm's words (`RecordRestorer.movesFor`), which the dialog shows above *Bring back*, pressing it being
the confirmation. A dry run naming a script or FX definition is refused for a caller remote scripts are
off for. Without it the selection is computed again inside the write's transaction and must answer the
token, else 409 `RESTORE_REVIEW_STALE` with `selection` in the body.

The target's records are the review's, read from its import rolled back, so they are in today's
format. They go back through undo's upsert (`RecordRestorer.bringBack` over `ProjectImporter.restore`),
with **fresh row ids** — an image read from git has no row of its own (`keepRowIds = false`) — under
the request's write origin, named *Brought back from {shortSha}*, so the journal makes them one show
entry that ⌘Z takes back, and `KindEffects` runs what their writes would. It is refused as an undo is
(but for a cue row's place, which only an undo or redo checks: a row can come back beside one standing there),
409 `HISTORY_UNDO_BLOCKED` with nothing written: a name taken since, a key the venue holds on a show on
one, a record that would not land exactly — a stack's entries are checked with it, so a renumber that
would move one refuses. A script or FX definition is held to remote scripts. Once written, the
snapshot's prompt-book PDFs and scene images are copied into the stores, as a restore copies them, so a
painted cloth whose image was pruned comes back painted. No commit, no reload, no clear point: the next
snapshot or sync carries it. The review dialog ticks
records and asks *Bring back n…*, lists the selection with what is also needed, and writes it.

## Remote sync (Phase 4)

Phase 4 turns the local-only working tree into a sharing surface: one project,
one cloud repo, push and pull via [JGit][jgit]. The user clicks **Sync now**
on `/projects/{id}/sync` and a single REST endpoint —
`POST /api/rest/projects/{id}/sync/run` — owns the entire pipeline.

### `sync/run` pipeline

Implemented by
[`RemoteSyncEngine`](../src/main/kotlin/uk/me/cormack/lighting7/sync/RemoteSyncEngine.kt).
Inside `Dispatchers.IO`, holding a per-project mutex so concurrent clicks
serialise:

1. **Validate config**: `sync_configs.repoUrl` non-blank, `enabled = true`. Else
   400 with `REPO_URL_MISSING` / `SYNC_DISABLED`.
2. **Resolve credentials** via [`AuthResolver`](#auth--credential-storage) — the cloud's token. Else
   409 `CLOUD_NOT_ADOPTED`, `GITHUB_RETIRED` for a GitHub repo, or `NOT_A_CLOUD_REPO` for any other repo
   that is not the cloud's.
3. **Snapshot** local DB → working tree → commit (reuses the phase 3
   `SnapshotEngine` verbatim — every sync starts by capturing whatever changes
   the user has made since the last snapshot).
4. **Configure remote** (`origin` → `repoUrl`). Idempotent and rewrites the URL
   if a typo was corrected.
5. **Fetch** `origin/{branch}` with auth. JGit treats "remote exists but branch
   doesn't" as a transport error; we sniff the message and treat it as
   `RemoteAbsent` so the first sync into a fresh repo works.
6. **Pre-pull format check**: read `formatVersion.json` *from the fetched ref*
   (without checking out) via `JGitClient.readBlob`. If the remote's
   `formatVersion > SUPPORTED_FORMAT_VERSION`, abort with `FORMAT_TOO_NEW`. The
   working tree and DB are untouched.
7. **Classify** the relationship between local HEAD and `origin/{branch}` via
   `JGitClient.classify`, which returns one of `Equal`, `RemoteAbsent`,
   `LocalAhead(n)`, `RemoteAhead(n)`, `Diverged(ahead, behind)`.
8. **Reconcile** based on classification (table below).
   While a show is on, only what leaves this desk happens: §"Changes that wait".
9. **Update `sync_configs`**: `lastSyncedSha = HEAD-after-sync`,
   `lastSyncedAt = now`.
10. **Bring the running show up to date**, if the project is the active one. A pull or merge puts in only the
    records it changes (§"Pull → DB"), and the show takes them up as it does an undo's, once git and the prompt-book
    and scene files are in place and before the push: nothing is rebuilt but the fixtures, for a rig record whose own
    edit would rebuild them. A live cue the pull changed is marked edited since its GO. One it deleted leaves the
    stage as after a delete by hand, its stack playing on from where the cue stood.
    Only a pull that had to be **imported whole** reloads the show, at the end of the run:
    `ProjectManager.switchProject(currentId, reload = true)`. What was running comes back and what changed crossfades
    in: `docs/dmx-engineering.md` §"Handing the rig from one show to the next". It is found by row id, which the
    import gives back to every record (§"Importer modes"). The playhead stays on its stack, unless the pull deleted
    that stack or took it out of the running order; a stack held for the playhead's next GO then fades out.

#### What holds the write connection

A GO waits behind whatever holds the one writer connection, so a run reads the show elsewhere: the snapshot's export
(one transaction, so the commit is of one moment), the `sync_state` keys its tombstones come from, and the diff's
base all go through `DbLane.syncRead`, a read-only connection of sync's own (`docs/database-engineering.md`). A
venue version's export goes the same way, as do a venue pull's reads of the draft to see whether it has changes of
its own. What still holds the writer:

| Phase | When | What it does there |
|---|---|---|
| `other` | every run | reads its config, writes its log rows and `sync_configs` |
| `snapshot` | a run by hand, or a commit | writes its log row |
| `sync_state` | after a push, pull or merge | writes the rows that changed; a project's first sync writes them all |
| `import` | a pull, a merge, an applied conflict | the records that changed, or the whole import, in one transaction; for a venue, each version pulled, then the replacing of a clean draft, which exports the version and checks the draft again |
| `reload` | after an import | what the running show reads to take the changes up, or its rebuild |

A run with nothing new does the same few statements on the writer however big the show (`SyncWriterUseTest`). The
`sync.run` trace gives each phase's longest hold (`docs/observability-engineering.md`).

#### An edit saved during a sync

The import writes what was worked out from the step-3 snapshot, so an edit saved after that
snapshot to a record it writes must stop it. [`EditGuard`](../src/main/kotlin/uk/me/cormack/lighting7/sync/EditGuard.kt) does, on every
path that imports: a fast-forward, a merge, a merge retried after a rejected push, and an applied conflict.

* **The check** runs first inside the import's own transaction, on the one writer connection, so nothing can be
  written between it and the import. `history/TableWrites.kt` counts which tables each commit wrote, fed by the
  `JournalInterceptor`. The run takes the count before its snapshot, and the check asks which tables have been
  written since. The snapshot reads on another connection, so a write can commit while it does: that write is counted
  after the mark, whether or not the snapshot saw it. With none that sync, which is nearly always, it reads nothing more. Otherwise it exports only those
  tables' folders and compares them with the snapshot's commit, so a write to another project, the playhead, or a
  value set back to what it was is no edit. The desk's own writes to synced records, such as the debounced tempo,
  are edits.
* **Only the records the pull touches count**, when it goes in record by record. An edit to one of them stops it,
  unless it left the record as the pull would. So does a record saved since that names one the pull takes away. An edit
  anywhere else stays in the database and goes out with the next sync. A whole import checks every record.
* **The run starts again** from step 3 when it meets one, having changed nothing. The edit is then in the new
  snapshot as this desk's own change: it merges, or it is a conflict if the other desk changed that record too.
* **After three tries** (`EditGuard.MAX_TRIES`) that each met an edit, the run stops with `SHOW_BEING_EDITED`. The
  database is as the operator left it. HEAD holds this run's snapshots and never the other desk's commit, so the
  next run finds the same changes waiting. Auto-sync tries again at its usual interval without backing off, and the
  heartbeat does not count the run as failing.
* **A run record is not an edit.** GOs in a recorded show write `showRuns/` as they go, so a run written since the
  snapshot is laid over a tree about to be imported whole, and comes through it as it stands here. It is not in that
  sync's commit, and goes out with the next. A run the pull changes too does start the sync again.

A venue has the same guard on its draft (§"Venue repos").

### Pull-only installs

`sync.push = false` in `local.conf` (default `true`) makes an install
pull-only. It is read once at startup (`State.syncPushEnabled`) and is
deliberately in neither the UI nor `example.local.conf`: it exists for
throwaway installs — a cloud dev container that imports a real project — that
must never write to the project's repo. Don't rely on read-only repo access for
that instead: the cloud session's git proxy was seen letting a push through
on a repo attached read-only.

A pull-only sync runs the whole pipeline — snapshot, fetch, classify,
fast-forward, three-way merge, conflict sessions — and skips only the push:

| Relation | Pull-only outcome |
|---|---|
| `RemoteAbsent` / `LocalAhead(n)` | `NO_OP`, `pushed = 0`; the commits stay local |
| `Diverged` (auto-merge, or applying a conflict session) | `MERGED`, `pushed = 0`; the merge commit stays local |
| `Equal` / `RemoteAhead` | unchanged — nothing to push |

While a show is on, `Diverged` without a conflict and `RemoteAhead` are both `NO_OP` and import nothing
(§"Changes that wait").

The result's `message` starts with `RemoteSyncEngine.PUSH_DISABLED_PREFIX`.
No new `SyncOutcome` was added, so the client needed no change; its
`NO_OP` toast ("Already in sync") is the one place the UI undersells a
skipped push, which is acceptable for a setting the UI never offers.

**The bookkeeping records the remote tip, not the local commit.** A skipped
push leaves `sync_state` where it was, and a local merge bootstraps it at the
remote tip that was merged — the last point both sides actually agree on —
with `lastSyncedSha` naming the same commit. While the remote is empty nothing is agreed, so
`lastSyncedSha` stays null and `sync_state` gets no rows. Recording the local merge
commit instead would make this install's own unpushed edits read as
"unchanged locally" in the next three-way diff, so the remote's older value
would win and the edit would be lost. `PullOnlySyncTest` pins that with a
rename that must survive two remote advances.

### History classification → action

| Relation | Action | Outcome |
|---|---|---|
| `Equal` | nothing | `NO_OP` |
| `RemoteAbsent` | regular push (creates the remote branch) | `PUSHED` |
| `LocalAhead(n)` | regular push | `PUSHED`, `pushed = n` |
| `RemoteAhead(n)` | import the remote's tree, then `resetHard` to it | `FAST_FORWARDED`, `pulled = n` |
| `Diverged(a, b)` | **force push** | `FORCE_PUSHED`, `pushed = a`, `replaced = b` |

### Diverged history → three-way diff (Phase 5)

Phase 4 force-pushed on divergence and silently dropped peer commits. **Phase 5
replaces that branch** with a record-level three-way diff and (where
necessary) a user-driven conflict-resolution flow. Force-push is gone from
the engine; the only ways to advance HEAD are now no-op, regular push,
fast-forward, auto-merge, or post-resolution merge — all linear or two-parent
merges, never history-rewriting.

See [Three-way diff](#three-way-diff-phase-5) and [Sync session lifecycle
(Phase 5)](#sync-session-lifecycle-phase-5) below for the contract.

### Pull → DB

A fast-forward or a merge imports from a scratch copy of its tree, and moves git's HEAD only once the
import has committed. A desk that stops between the two has a database ahead of git: the next run
snapshots the pulled records as they are, finds the same content on both sides, and reverts nothing.
The other order would leave the old show on top of the other desk's commit, and send it back as this
desk's work.

**Only what changed goes in.** [`PulledChanges`](../src/main/kotlin/uk/me/cormack/lighting7/sync/PulledChanges.kt)
compares the tree, off the writer, with this desk's own snapshot commit. `RecordRestorer.putIn` writes the records
that differ, adds and deletes included, through undo's restore, in one transaction. Rows keep their ids and
`project.json` counts as a record. A tree that holds only this desk's own work writes nothing.

* An entry whose cue number another entry of its stack also has comes in with it, so the clash is settled as a whole
  import settles it.
* Every record written is read back and compared with the tree before the commit.
* The undo history stays (`docs/undo-engineering.md` §"Untracked writes").
* Any failure rolls the transaction back, with nothing let go on stage, and the whole tree is imported instead.
* **A live entry the pull deletes or moves to another stack** is detached: its stack keeps the cue and plays on from
  where the entry stood. A standby on it is dropped.
* **A changed tempo retunes the running clock only if no stack is running.** While one runs the clock keeps its
  tempo, and the pulled one applies at the next load. This was the operator's choice: a tap is saved as the tempo, so
  a pull would otherwise bring another desk's tap into a running show. A tempo held in the programmer keeps running
  either way.
* **New scripts and FX definitions**: definitions register before the Looks and palettes that use them are
  republished, and cue triggers' scripts compile in the background, so the first GO does not wait for the compiler.
* **A project switch meanwhile**: the other project's show takes nothing. A show of this project loaded while the
  pull went in is reloaded.

**The whole tree is imported**, and the show reloaded, when the changes cannot go in that way:

* the other desk's commit is in another format than this desk's;
* the project is not a show, or its venue, pin or origin changed;
* a record the tree keeps names one it takes away;
* the import's own passes over a show would change or refuse a row (triggers and commands, surface bindings, cycle
  units, legacy colours, a missing palette);
* a record would not be left as the tree has it.

A venue's version, a snapshot restore and a clone always import whole.

The whole import is [`ProjectImporter.replaceFromWorkingTree`](../src/main/kotlin/uk/me/cormack/lighting7/sync/ProjectImporter.kt)
inside one transaction:

* Validate `project.json`'s UUID matches the existing `DaoProject.uuid` —
  refuse to clobber a different project by accident.
* Cascade-delete every child row (cues + their preset/attribute/FX/trigger
  children, cue stacks, fxPresets, fxDefinitions, scripts, fixture patches,
  groups, universe configs, etc.) using the same FK-safe order as the
  project-delete flow in `routes/projects.kt`.
* Re-run the per-table import loops binding everything to the existing
  project row, preserving its int `id` so non-synced FKs (`machine_overrides`,
  `sync_configs`) survive.
* Update the project's `name` + `description` from JSON; `isCurrent`, `uuid`,
  `activeEntryId` are left alone.

`machine_overrides` survive because they're keyed by `(projectId,
recordUuid, fieldName)` and `recordUuid` is preserved across re-import. The
user's per-rig ArtNet IPs stay put when remote changes land.

[jgit]: https://www.eclipse.org/jgit/

### Changes that wait

While a show is on, another desk's changes do not come into this one: a run sends this desk's and leaves the
rest, for every project on the desk. The server decides, not the screen: *Sync now*, a cloud move's syncs and a
publish all wait. `POST …/sync/run?take=true` takes them by name. Applying a resolved conflict during a show
needs the same: `POST …/sync/apply` without `take=true` is 409 `WAITING_UNCONFIRMED`, which the conflict panel answers
with the review below, and `expect` holds it to that review as it does a take. The syncs a snapshot restore makes take. A restore's first sync takes what waits, and then its review is worked out
again, so that it covers every desk's changes. If that no longer matches the review the admin accepted, the restore is
refused and the changes it took stay in the running show.

A cloud move whose first sync leaves changes waiting is refused (`MOVE_HISTORY_MISMATCH`) and nothing moves, since
this desk's history is not then the old remote's. It works once the show ends.

**Whether a show is on** is `state.showOn.isOn()` (`state/ShowOn.kt`) and nothing else. It is on from the first
cue stack that starts, until someone presses Stop on the show or 30 minutes pass with no stack running. Stop ends
it even if a stack started outside the show still runs, and the re-GO of a reload does not start it again. It
is saved in `installs.show_on`, so a restart keeps it and the 30 minutes start again.

A run asks (`EditGuard.waits`) once it has fetched, and again inside the import's transaction: a show that has started
since is met as an edit is, and the next try waits. What it then does:

| Relation | While a show is on | Outcome |
|---|---|---|
| `Equal`, `RemoteAbsent`, `LocalAhead` | as ever: nothing comes in | as ever |
| `RemoteAhead` | nothing | `NO_OP` |
| `Diverged`, a conflict | opens its session, and sending stops until it is resolved | `CONFLICTS_PENDING` |
| `Diverged`, no conflict | merges aside and pushes (`sendAside`) | `PUSHED` |

`SyncRunResult.waiting` counts what was left, one per record and one for `project.json`, and `message` says it.
Run records (`showRuns`) come in with the rest but are not counted.

**Merging aside.** The merged tree is built in a scratch directory from the remote's, binaries included, with this
desk's records laid over it as for any merge. It is then:

1. **rehearsed**: `ProjectImporter.rehearse` runs the real import in a copy of the database (`VACUUM INTO` on a connection of
   its own, so the writer stays free) and throws the copy away. The copy is made in `<appDataDir>/rehearsal`, which the
   desk deletes at start, so one it was stopped with does not stay. A merge that would not import, such as a layer another
   desk added on a Look deleted here, fails the run as it does today, with nothing pushed;
2. given the prompt-book PDF and scene images its own records name, read from that copy. This desk's database has not got
   the other desk's yet, and going by it would drop their files from the push;
3. written to git's objects as a commit on the remote's tip and this desk's, and pushed by its sha.

HEAD, the working tree and the database do not move, so the next run finds the branch behind that merge, or diverged from
it, and works out what waits again: nothing about it is stored. HEAD must not move to the merge, or the next snapshot would
write the old show over it and push the other desk's work away. A push another desk beat fetches and merges again.

**`sync_state` after a send** is brought to this desk's own commit, not the merge. Every record there is either on the
remote now, or one that waits and is still what the two last agreed. So the same record edited and sent
again is no conflict. `lastSyncedSha` names that commit too: the merge's sha would make a crash between a later take's
import and its bookkeeping look finished. A send whose answer was lost leaves both behind; the next diverged run, whether
or not the show is still on, finds the merge base past `lastSyncedSha`, brings both up to it, and takes its snapshot again
before it compares, since a deletion's marker comes from those rows. It never brings them back: a run that finds both
sides alike agrees on this desk's commit without a merge, so the merge base stays older (`SyncStateBookkeeping.catchUpTo`).

**A time set here during a show stands.** The curtain time, the interval length, *In production* and the venue pin each
go out as this desk has them wherever it changed them, even if another desk changed them too: that desk's value waits
unseen, so nobody here chose it. In any other merge the remote's stands when both moved (`mergeProjectPin`). The base is
the commit last agreed on (`agreedBase`), so a value another desk changed after this desk's went out is not undone.

**What waits is read from git alone** (`sync/WaitingChanges.kt`). A record waits when the remote changed it since the
merge base of HEAD and the remote's tip, and HEAD does not already hold it as the remote does; `project.json` counts as
one and `showRuns/` not at all. A venue's waiting versions are its remote tags newer than any it has
(`VenueRepoSync.waitingVersions`). Nothing about it is stored: it is worked out again whenever the project's sync lock is
let go (a run, an apply, a restore, a bring-back, whatever their outcome), once after a restart and once when the show
ends, cached by the two shas, and is nothing while no show is on unless the show's end still owes it (below). One
project's counts run one at a time, so a later count lands last. A stack entry is not counted on its own: it is its
cue's place when its cue changed too, and otherwise a change to its stack. A change of count goes
out as `cloudSyncWaiting` `{projectId, count, from}`, `from` naming the desks whose commits made it, this desk left out.

- `GET …/sync/waiting` answers `{count, from, showOn}`.
- `GET …/sync/waiting/review` answers each waiting record by kind with its label and whether it is new, changed or
  deleted, and what taking them would do on stage: `moves` from `RecordRestorer.movesFor` over the records as they would
  land, with a running stack the pull deletes and a held cue it takes away named first; `fixtures`, the patches that
  would reload; `reloadsShow` when the import would be the whole show's (`PulledChanges.between` answers null); and
  `mayHoldGo` when that or more than `SLOW_ABOVE` (10) records could hold a GO. `reloadsShow` compares this desk's
  HEAD with the merge a take would make (HEAD's tree with every file the remote changed since the merge base as the
  remote has it), so this desk's unsent commits do not read as a whole-show import. Under an open conflict session the
  records are those its choices would land. `token` is a hash of the records and their remote hashes (for a venue, of its
  waiting versions' numbers and dates).
- `POST …/sync/run?take=true&expect={token}` takes only if what waits still has that token, else 409 `WAITING_CHANGED`
  with nothing taken, so the screen reads the review again and asks again. Without `expect` a take takes whatever waits.

**At the end of the show** (`sync/ShowEndSync.kt`), `ShowOn.turnOff` (Stop, or the 30 quiet minutes) runs every project
with changes waiting as an ordinary sync, trigger `SHOW_ENDED`, whether auto-sync is on or not: venues first, so a show
re-pinned by another desk finds its version, then shows. A stack that starts first puts the rest off to the next end.
A project whose run fails is still owed (`ShowEndSync.owes`): its count stands though the show is off, and it is run
again every two minutes until a run succeeds or a show starts.
Between two stacks the show is still on, and a restart restores `show_on` without running it, so neither takes anything.

**A venue version can wait and hold a show back.** A show another desk re-pins to a version this desk has left
waiting is refused `VENUE_MISSING`, as for any version it lacks, and its changes go out once the version is in.

### Pre-pull `formatVersion.json` check

The check has to happen **before** the working tree is moved. If we
fast-forwarded first, a too-new repo would corrupt the working tree before we
could refuse — and the working tree is what the next snapshot+import cycle
reads. So `JGitClient.readBlob(repo, "refs/remotes/origin/{branch}",
"formatVersion.json")` reads the version straight from the fetched git
object, no checkout required. If too new, abort and the working tree is left
as-is.

## Auth / credential storage

`AuthResolver.resolveFor(repoUrl)` answers JGit's credentials per sync run, and has one source: a repo
of the configured Lighting7 Cloud is `CloudCredentialSource`'s (§"The cloud"). A GitHub repo — one on
`github.com`, told by its host (`AuthResolver.isGitHubRepo`) — is one the desk does not sync with
(cloud-p2 plan D8): `GITHUB_RETIRED` (409), on a sync run, an import, a restore's first sync, a venue's
repo, and on attaching or reconnecting one through `PUT /sync/config` or `POST /sync/reconnect`
(`AuthResolver.canSyncWith`). Such a project keeps its `repoUrl` and its working tree, and its Sync tab
(`SyncConfigDto.github`) offers *Move to the cloud*, which is §"Moving a project off GitHub" run for that
one project from its working tree. Any other repo that is not the cloud's — another cloud's, or this
cloud's under a mistyped `cloud.baseUrl` — is `NOT_A_CLOUD_REPO` (409) from the same doors, naming
`cloud.baseUrl`; it is never a move candidate, and its Sync tab says only that. Before session 6 a GitHub repo resolved through an install-wide GitHub OAuth
identity or a per-repo Personal Access Token; database step 18 dropped the identity's table and the
credentials (`state/GitHubRetirementMigration.kt`). The tests stand a `file:` bare repo in for a
remote, which a resolver built with `localRepos` reaches with no credentials; the desk's own never is.

### The cloud

A cloud repo's URL is `<cloud.baseUrl origin>/git/<orgId>/<repoId>.git`, by ids (cloud-p2 plan D2):
`cloud/CloudRepoUrls.kt` decides whether a URL is one — the same scheme, host and port as
`cloud.baseUrl` and that path, with no credentials, query or fragment. For a cloud URL,
`sync/auth/CloudCredentialSource.kt` answers (D3):

- **An adopted desk** mints a git token per run: `InstallGitTokens.mint` over the install key
  (`CloudService.installSigner()`, while adopted through the configured, enabled cloud), sent as Basic
  auth, user `x-install-token`. It lives 10 minutes, and a run longer than that is still one token's:
  the engine resolves once per run, and a conflict apply is its own run.
- **An unadopted desk** uses `LIGHTING7_CLOUD_TOKEN`, a developer token from the portal read from the
  environment once, when `State` is built, and never stored; sent as Basic auth, user `x-dev-token`.
  This is how a Claude Code cloud session reaches the cloud; where the session's proxy injects the
  token for the cloud's host, `scripts/cloud-session.sh` starts the desk with a placeholder the proxy
  replaces.
- **Neither**: `CLOUD_NOT_ADOPTED` (409), naming the Cloud tab.

Neither path needs the control channel, so a desk whose channel is down but whose HTTPS reaches the
cloud syncs. A 401 from the cloud is `AUTH_FAILED` in the cloud's words.

**The cloud's refusals** (D4). A pushed ref the cloud refuses carries `CODE: words`
(`PushRefusals.codeOf`): `JGitClient` reads `SYNC_NON_FAST_FORWARD` as the non-fast-forward the engine
already pulls, merges and retries; `SYNC_QUOTA_EXCEEDED`, `SYNC_STORAGE_UNAVAILABLE`,
`SYNC_FORMAT_INVALID` and `SYNC_REF_PROTECTED` throw `GitPushRefusedException`, which no retry gets
past; `SYNC_TAG_IMMUTABLE` on a venue's publish is `VENUE_VERSION_TAKEN`, as any refused tag is. A
cloud repo's git answering 404 or 403 (which JGit reports by words alone, so `GitTransportException`
carries the status it read) is put in the cloud's words by asking the repo API for the repo:
`REPO_NOT_FOUND` or `SYNC_OFF` with its message, else a 404 is `REPO_NOT_FOUND` and a 403
`AUTH_FAILED`. `RemoteSyncEngine.withProjectLock` turns both into `SyncException`s
(`sync/CloudSyncCodes.kt`), each message ending with what to do, so the activity log and auto-sync's
backoff see them as every other failure. The Sync tab and the app header's refusal banner
(`CloudSyncRefusalBanner`) read the code back from the failure or the
activity log's `CODE: words` line and say what to do.

**Where a repo comes from** (D6, `sync/CloudRepos.kt`). *Sync to the cloud* (`POST
/projects/{id}/sync/cloud`) asks the cloud to make the project's repo (`POST /v1/repos` with its uuid,
kind and name), attaches it with auto-sync on and its name in `repo_name`, and runs the first sync,
answering `{config, existed, sync, syncError}`; the repo stays attached whatever that sync does. A
project whose uuid the cloud already has a repo for (another desk made it) attaches that one
(`existed`), and its first sync pulls and, where both sides have history, merges three ways. Only an
adopted desk may make one: a developer token reads the list but cannot create. *Import from the cloud*,
*Add remote project* and onboarding list `GET /cloud-sync/repos` — the org's repos, each marked
`syncedHere` when a project here has it as its `repoUrl`, whose names the list refreshes in `repo_name`
— and import through `POST /cloud-sync/import` as any URL, which caches the name too. Refusals:
`CLOUD_NOT_ADOPTED`, `SYNC_OFF`, `REPO_URL_IMMUTABLE` for a project already synced, `AUTH_FAILED`,
`REPO_NOT_FOUND`, 409 `CLOUD_SYNC_PULL_ONLY` on a `sync.push = false` desk (which never makes a repo it
could not push to), 502 `CLOUD_REFUSED` for any other refusal, in the cloud's words, and 503
`CLOUD_UNREACHABLE` only when the cloud does not answer. `repo_name` is cleared whenever `repoUrl` is
cleared or set to another repo, and a name lookup after an import or a reconnect is bounded and never
fails the write. Every place the desk names a cloud repo shows its name, never its URL; a show's
`venueRepo` hint for a venue on a cloud repo is that name (`VenuePins.repoHintOf`), so `VENUE_MISSING`
names the repo to import first, and a GitHub `owner/repo` hint already in a show is read as it is.
`SyncConfigDto` and each `LinkedRepoDto` carry `cloud`, and only a cloud repo is offered to reconnect.

**Moving a project off GitHub** (D7, `sync/CloudMove.kt`). The Cloud tab's *Move GitHub-synced projects
to the cloud* reads `GET /cloud-sync/move` — every project whose `repoUrl` is a GitHub repo, venues
first, each with `cloudHasRepo` when another desk moved it already — and runs `POST /cloud-sync/move
{projectIds}`, one project at a time under the locks its sync takes (`RemoteSyncEngine.withSyncLocks`,
a venue's lock too). For each: a sync with its old remote first, so the working tree holds the latest —
which since session 6 is `GITHUB_RETIRED` for every GitHub repo, so the move goes on from the working
tree (`MOVE_FROM_WORKING_TREE` in the activity log), a show snapshotted first under the same locks (the
refusal comes before the run's own snapshot, so a show that never synced still moves), as it does when the remote cannot be reached or
refuses the credentials, and fails the project on any other refusal (a conflict, a format too new); the
cloud repo made, or found by `REPO_EXISTS`; then the branch, onto the
cloud's `main` whatever GitHub's branch was called, and every tag a venue holds — its own and those it
pulled, which sit in `refs/remotes/origin/tags/` — pushed from the working tree to that URL without
configuring a remote, never forced, so every SHA and tag object is GitHub's. Tags compare by the commit
they name. The cloud repo's refs are fetched first into `refs/lighting7-move/`
(deleted after): where the cloud's branch holds history this desk's does not contain, or a tag of the
same name names another version, nothing is pushed and the project re-points anyway, its next sync
merging the two (`MOVED_DIVERGED`); a push refused as a non-fast-forward (another desk pushed between
the fetch and the push) reads the same. After a push the cloud's branch must be the working tree's head,
which is the old remote's when the first sync ran, and every tag the desk's (`MOVE_HISTORY_MISMATCH` otherwise).
Then `repoUrl` is the cloud repo, its name in `repo_name`, `branch` and the working tree's branch
`main`, the GitHub URL remembered in `sync_linked_repos`, and a verifying sync runs, announced on the
cloud-sync stream as any sync is, whose result is the row's `verify` (or `verifyError`; the project stays
moved). A project that fails before the re-point keeps its GitHub URL and nothing else
changes for it; its row is `FAILED` with the code. Both routes are admin and 403 `CLOUD_MOVE_LOCAL_ONLY`
on the public listener; the run is 409 `CLOUD_SYNC_PULL_ONLY` on a pull-only desk (the plan's
`pushEnabled` false, so the tab offers no move), refused as making a repo is (`CLOUD_NOT_ADOPTED`,
`SYNC_OFF`, `CLOUD_UNREACHABLE`) before anything syncs, and a project not on GitHub is a
`MOVE_NOT_ON_GITHUB` row. A show whose venue on this desk still syncs with GitHub — not asked for, or its
move in the same run failed — is a `VENUE_NOT_MOVED` row, nothing synced for it. The move needed GitHub
only for its first sync, so it works from the working tree now that GitHub's code is deleted: what a desk
loses is only the GitHub commits it never pulled, and those reached the cloud from the desk that made
them.

### Credential store

The
[`CredentialStore`](../src/main/kotlin/uk/me/cormack/lighting7/sync/auth/CredentialStore.kt)
interface holds the desk's secrets, each a string under a key: the cloud install key
(`cloud:install-key:<install uuid>`, `cloud/InstallKeyStore.kt`). It held GitHub's OAuth tokens and
PATs until database step 18 deleted them.

| Backend | Used when | Notes |
|---|---|---|
| `KeyringCredentialStore` | `sync.credentialStore = "keychain"` (default) | macOS Security framework, libsecret on Linux, Windows Credential Manager — wrapped by [java-keyring][jk] (which uses JNA under the hood). Service name `lighting7`, account = the blob key. |
| `FileCredentialStore` | `sync.credentialStore = "file"` *or* keychain init failed | AES-GCM-encrypted JSON at `<appDataDir>/credentials.enc`. Key derived from the install UUID + the machine hostname (single SHA-256 round). Defeats casual file-copy leaks; not a real secret store. |

The factory ([`CredentialStoreFactory`](../src/main/kotlin/uk/me/cormack/lighting7/sync/auth/CredentialStoreFactory.kt))
falls back from keychain to file silently if the native backend isn't
available (typical on a headless Linux box). The fallback is logged at WARN.

### JGit transport

A cloud repo's token is sent as HTTP Basic: the user `x-install-token` for an install-signed git token,
`x-dev-token` for a developer token, the password the token (`GitCredentials`).

**Fetch and push give up after 30 seconds without a byte** (`JGitClient.TRANSPORT_TIMEOUT_SECONDS`,
JGit's `setTimeout`), so a hung remote never holds a project's sync lock indefinitely. A transport
failure that is not about credentials is a `GitTransportException`; one that is stays a
`GitAuthException`. Both are `RuntimeException`s, as the auto-sync scheduler's catch-all expects.

**Engine commits are never signed.** JGit reads the machine user's
`~/.gitconfig`, so a desk whose owner signs their own commits
(`commit.gpgsign = true`) would otherwise sign snapshots and merges too — and
with `gpg.format = ssh` JGit has no signer, so every snapshot failed with
"No signer for ssh signatures". `JGitClient.commit` and `commitWithParents`
call `setSign(false)`: these commits are authored as the install, not as a
person.

### Error codes

| Code | Mapped HTTP | Cause |
|---|---|---|
| `AUTH_FAILED` | 401 | The cloud refused this desk's credentials on a push or fetch. |
| `GITHUB_RETIRED` | 409 | The project's repo is a GitHub repo, which the desk does not sync with: the project moves to the cloud. |
| `NOT_A_CLOUD_REPO` | 409 | The project's repo is neither GitHub's nor one of this desk's cloud (`cloud.baseUrl`): the desk does not sync with it. |
| `CLOUD_NOT_ADOPTED` | 409 | A cloud repo, on a desk neither adopted nor started with `LIGHTING7_CLOUD_TOKEN`. |
| `SYNC_OFF` | 409 | The cloud's org does not have cloud sync. |
| `REPO_NOT_FOUND` | 409 | The cloud repo was deleted in the portal, or is another org's. |
| `SYNC_QUOTA_EXCEEDED` | 409 | The cloud refused a push that would take the org past its storage. |
| `SYNC_STORAGE_UNAVAILABLE` | 503 | The cloud could not store a push just now. |
| `CLOUD_UNREACHABLE` | 503 | The cloud's repo API did not answer making or listing repos. |
| `CLOUD_REFUSED` | 502 | The cloud's repo API refused for a reason no other code names; the message is the cloud's. |
| `CLOUD_SYNC_PULL_ONLY` | 409 | *Sync to the cloud* on a pull-only desk (`sync.push = false`): it could never push to the repo. |
| `SHOW_BEING_EDITED` | 409 | The show was edited during each of a sync's three tries. The edits are kept, and the changes wait for the next sync (§"An edit saved during a sync"). |
| `RESTORE_COMMIT_UNKNOWN` | 404 | The snapshot to restore isn't HEAD or an ancestor of it, or the show has no history. |
| `RESTORE_REVIEW_STALE` | 409 | The restore would now do something else, or a write landed during it; the body carries `review`. A bring-back's would now bring back something else; its body carries `selection`. |
| `RESTORE_NO_CHANGES` | 409 | The snapshot is the show as it is. |
| `RESTORE_INVALID` | 400 | A note over 200 characters or holding a line break; a blank sha or token. A bring-back with no records, a malformed uuid, a record that is `GONE`, as the snapshot has it, `project.json` or outside `RESTORABLE_FOLDERS`, or no token on a write. |
| `RESTORE_TOO_OLD` | 422 | The snapshot's archive is older than `MIN_SUPPORTED_FORMAT_VERSION`. |
| `RESTORE_UNREADABLE` | 422 | Any other failure to import the snapshot's tree (or the first sync's pulled one). |

[jk]: https://github.com/javakeyring/java-keyring

## Three-way diff (Phase 5)

Implemented by [`ThreeWayDiff`](../src/main/kotlin/uk/me/cormack/lighting7/sync/ThreeWayDiff.kt)
and the surrounding [`RecordHasher`](../src/main/kotlin/uk/me/cormack/lighting7/sync/RecordHasher.kt).

For every record on either side, the engine computes a SHA-256 hash of its
canonical JSON (or, for scripts, the canonical concatenation of meta + body)
and consults the per-record `sync_state` row to determine the relationship
between local, remote, and the last-known shared base.

### `RecordKey` & hashing

* `RecordKey(tableName, uuid)` — `tableName` is the export folder name
  (`"cues"`, `"cueStacks"`, `"scripts"`, …) and matches the string used by
  the `machine_overrides` row.
* For most tables, the JSON file at `{tableName}/{uuid}.json` is one record.
  For **scripts**, `RecordKey("scripts", uuid)` covers both `scripts/{uuid}.kts`
  and `scripts/{uuid}.meta.json`; the hash is over their deterministic
  concatenation so a body-only edit bumps the hash.
* Top-level metadata (`formatVersion.json`, `project.json`, `installs.json`,
  `.gitignore`, `.gitattributes`) isn't a record and isn't part of the diff.

### Outcome matrix

Phase 7 added a per-snapshot `isDeleted` bit (the snapshot is either a live
record or a tombstone). The matrix now branches on that bit so a deletion can
be distinguished from "we never had this." Each side's input is `(hash,
isDeleted)`; same-hash + same-isDeleted is `local == remote` for the matrix's
`NoOp` row.

| Local | Remote | sync_state | Hash relations | Outcome |
|---|---|---|---|---|
| any | any | any | `local == remote` (kind+hash both equal) | `NoOp` (covers concurrent identical edits AND concurrent identical deletes) |
| live | live | yes | `local == base, remote ≠ base` | `TakeRemote` |
| live | live | yes | `remote == base, local ≠ base` | `TakeLocal` |
| live | live | none | `local ≠ remote` | `Conflict (EDIT_EDIT)` (Phase 4 → 5 upgrade) |
| live | live | yes | both moved, different values | `Conflict (EDIT_EDIT)` |
| **tombstone** | **live** | yes, both moved | — | `Conflict (DELETE_EDIT)` |
| **live** | **tombstone** | yes, both moved | — | `Conflict (EDIT_DELETE)` |
| **tombstone** | **live** | yes, remote unchanged from base | — | `TakeLocal` (push the tombstone, deletion wins) |
| **live** | **tombstone** | yes, local unchanged from base | — | `TakeRemote` (accept the deletion) |
| live | absent | yes (live base) | — | `TakeLocal` with `WARN` (history rewrite or pre-Phase-7 peer dropped a record without a tombstone) |
| live | absent | none | — | `TakeLocal` (new local record, no tombstone awareness needed) |
| absent | live | any | — | `TakeRemote` (new remote record) |
| tombstone | absent | any | — | `NoOp` (deletion already not on the remote side) |
| absent | tombstone | any | — | `NoOp` (we never had it, nothing to delete) |
| absent | absent | yes | — | `NoOp` (orphan; bootstrap GCs it) |

The "no shared base" rows cover the **first sync after upgrading from
Phase 4**: until `bootstrapSyncStateAtHead` populates `sync_state` for the
first time, every disagreement is conservatively a conflict, surfacing in
the UI rather than silently picking a side.

### Auto-merge (no conflicts)

When `Diverged` produces zero conflicts, the engine merges automatically:

1. Write the remote tip's tree to a scratch directory, and for each
   `TakeLocal` outcome the local snapshot's bytes (one or two files) over it.
2. The local DB is updated from the scratch copy (§"Pull → DB"), unless an edit has landed (§"An edit saved during a sync").
3. `resetHard` to the remote tip, and make the same merge in the working tree.
4. `git add -A`, then commit using `Repository.writeMergeHeads(localSha)` so
   JGit's `CommitCommand` produces a real two-parent merge commit
   (`origin tip` × `local snapshot tip`).
5. Regular `push` — we're now strictly ahead of remote.
6. `bootstrapSyncStateAtHead` walks the new HEAD and writes the
   `sync_state` rows that changed.

If step 3 produces no tree-level diff (everything was `TakeRemote`), step 4
is skipped and HEAD remains at remote tip — equivalent to a fast-forward.

### Sync-state bootstrap

`bootstrapSyncStateAtHead(projectId, sha)` runs at the end of every terminal
outcome that advances HEAD: `NO_OP`, `PUSHED`, `FAST_FORWARDED`, and the
post-merge / post-apply paths. Afterwards the diff reads the project's `sync_state` rows
as one per record in the tree at `sha`, and only the rows that read otherwise are written:
a record whose hash or tombstone moved, one that is new, and one that is gone. An `Equal` run skips it
when `sync_configs.lastSyncedSha` is HEAD already and there are rows
(`SyncStateBookkeeping.isRecordedAt`); a push, pull or merge always compares every row. This is also the
**bootstrap** path: the very first Phase-5 sync on a Phase-4 working tree
finds zero rows and seeds them all. Two other writers exist, both below: the
import of a remote project seeds the rows at the clone, and a snapshot of a
project with none seeds them at its last-synced commit.

**A row left alone keeps the commit it was last written at**, so a project's rows name many commits. The
diff goes back to that commit for a row from an older format, whose stored hash may be of the record's old
words (`SyncStateBookkeeping.readMeta`), and finds the record there as it still is. So a row is left alone only if
it also reads the same that way, and only while the repo still has its commit: in a repo that was made again, the next
bootstrap writes such rows at its own.

The deliberate corollary: **the first sync after upgrade can't tell prior
local edits from remote ones**, so any disagreement at that moment surfaces
as a conflict. The engineering trade-off is one extra round of operator
attention immediately after upgrade in exchange for never silently dropping
peer work.

That corollary must never reach a project added **from its remote repo**: its
DB is exactly the cloned tree, so that tree is already agreed. `CloudSyncImporter`
therefore seeds `sync_state` at the clone's HEAD (`SyncStateBookkeeping.bootstrapAt`,
the same body as `bootstrapSyncStateAtHead`). Before it did, an imported desk had no
rows until a sync ended in a terminal bootstrap, and a pull-only desk whose every run
ended local-ahead never got any. The first sync that diverged — any local commit, even
one the operator didn't knowingly make — then conflicted on **every record the remote
had changed**, ones never touched locally included (local equal to the merge base, yet
`base == null`), and a deletion made meanwhile shipped with no tombstone, so a peer with
a commit of its own kept the record and pushed it back.

Desks imported before the fix are repaired by `SyncStateBookkeeping.seedIfMissing`,
which `SnapshotEngine.snapshot` runs before deriving tombstones: a project with no rows
whose `sync_configs.lastSyncedSha` is in the working tree is bootstrapped there. It inserts
only while the rows are still empty, in the transaction that checks, because the manual
snapshot route does not hold the engine's project lock and a sync may have bootstrapped at a
newer commit meanwhile. The import's own seed is past the import's commit, so a failure there
only logs: the watermark is the same commit, and the first snapshot seeds from it. That
watermark names the last agreed tree on every path that sets it (the import's clone, the
remote tip a pull-only run keeps, the HEAD a push or merge leaves, and the commit a send during a show leaves). `ImportedProjectSyncTest`
covers both, push-enabled and pull-only.

## Sync session lifecycle (Phase 5)

Phase 5 ships the persistent half of the design's session state machine —
`CONFLICTS_PENDING → APPLYING → DONE/FAILED/ABORTED` — backed by
`sync_session` and `sync_session_conflict` rows. `APPLYING` goes back to
`CONFLICTS_PENDING` when the apply has to ask again, or fails before its import. The
`FETCHING` state and crash-resume on startup are deliberately deferred to
Phase 6: they require recovery UX that's not yet built.

```
runSync                ┌──── no conflicts ───────► auto-merge → push
   │                   │                              │
   │  Diverged ────► three-way diff                  ▼
   │                   │                          DONE (no session)
   │                   │
   │                   └─── conflicts ──► sync_session(CONFLICTS_PENDING) ◄──┐
   │                                            │       │                    │
   │                                       resolve   abort                   │
   │                                            ▼       ▼                    │
   │                                          apply   sync_session(ABORTED)  │
   │                                            ▼                            │
   │                                  sync_session(APPLYING) ── asks again, ─┘
   │                                            │               or fails before
   │                                            ▼               its import
   │                                       autoMerge
   │                                            ▼
   │                                  sync_session(DONE)
```

Tables (machine-local, never serialised):

| Table | What it carries |
|---|---|
| `sync_state` | One row per `(project, table, uuid)`: `last_synced_sha` / `last_synced_hash`. Brought up to date by `bootstrapSyncStateAtHead` after every advance, changed rows only, so rows name different commits; seeded at the clone by `CloudSyncImporter`, and at `lastSyncedSha` by `SyncStateBookkeeping.seedIfMissing` when a snapshot finds none. |
| `sync_session` | One row per session: `state`, `local_sha`, `remote_sha`, `base_sha`, `error_message`. The three SHAs are the commits its conflicts were last worked out between: at open, then at each re-ask. Historical `DONE`/`FAILED`/`ABORTED` rows accumulate as audit trail. |
| `sync_session_conflict` | One row per conflicting record in the session: `conflict_kind` (`EDIT_EDIT` only in Phase 5), `resolution` (`LOCAL`/`REMOTE`/`MANUAL`/null), `manual_value_json` (Phase 6, populated when `resolution = MANUAL`), and the canonical-JSON snapshots (`local_json` / `remote_json` / `base_json`) captured at the session's three SHAs so resolution remains stable across stale fetches. A re-ask replaces the rows. |

Only one **active** session per project is allowed — defined as
`state IN (CONFLICTS_PENDING, APPLYING)`. While a session is active:

* `runSync` returns 409 `SESSION_PENDING` — apply or abort first.
* `snapshot` returns 409 `SESSION_PENDING` — a snapshot would race the
  `local_json` data the resolution UI is showing.
* `apply` is allowed once every conflict has a `LOCAL` or `REMOTE`
  resolution; otherwise 422 `UNRESOLVED_CONFLICTS`. If local HEAD no longer
  descends from the session's `local_sha`, 409 `SESSION_STALE` and the
  user must abort and re-run.
* `abort` deletes the conflict rows, marks the session `ABORTED`, and
  hard-resets the working tree to HEAD, which is ahead of `local_sha` if an
  apply has snapshotted later edits. Local DB is untouched.

The **apply** path snapshots the show again, fetches, and diffs the show as it
stands with the remote's current tip, so edits made on either desk since the
session opened are in the merge. It then runs the same auto-merge code as the
no-conflicts branch, with the user's resolutions overriding each conflicting
record's outcome.

A resolution stands while its record is, on both desks, what it was when the
conflicts were last worked out. A record edited since is asked about again, whichever side was
chosen, unless the two desks now agree on it. So is any new conflict. The
session then goes back to `CONFLICTS_PENDING` at the new commits, with the
choices that still stand kept, and `apply` answers `CONFLICTS_PENDING` having
imported nothing. An edit that lands while the apply runs starts it again, up
to three tries.

An apply that fails before its import leaves the session `CONFLICTS_PENDING`
with its choices. One stopped by `SHOW_BEING_EDITED` in the retry of a rejected
push has imported them, so its session is `DONE` and the next sync sends them.

The
resulting commit's message is `Resolve …` instead of `Merge …` so it's
distinguishable in `git log`.

### Tombstones and deletion propagation (Phase 7)

Phase 7 closed the resurrection gap with three pieces: snapshot-time
tombstone derivation, `(hash, isDeleted)` plumbing through the diff, and a
push-rejected retry that absorbs peer races. See [Tombstones](#tombstones-phase-7)
below for the full contract.

## MANUAL resolution (Phase 6)

Phase 5 only let the user pick whole-record `LOCAL` or `REMOTE`. Phase 6 adds a
third option: **MANUAL** — supply the replacement payload directly. Useful when
neither side is right but the user can hand-merge the JSON.

* **Storage.** A new `manual_value_json` column on `sync_session_conflict`
  carries the user's edit. It's populated only when `resolution = MANUAL`;
  switching the resolution back to `LOCAL` / `REMOTE` clears the column so a
  stale draft can never sneak through `apply`.
* **Apply.** During `applyMergeFromSession`, MANUAL outcomes are surfaced as a
  new [`DiffOutcome.TakeManual(content)`](../src/main/kotlin/uk/me/cormack/lighting7/sync/ThreeWayDiff.kt)
  variant. `autoMerge` overlays `content` verbatim onto the working-tree path
  the record would normally occupy, then runs the same
  `replaceFromWorkingTree` + commit + push pipeline as `LOCAL` / `REMOTE`.
* **Single-file restriction.** Phase 6 only allows MANUAL on records that
  serialise to a single file — i.e. everything except `scripts`, which is split
  into `scripts/{uuid}.kts` + `scripts/{uuid}.meta.json`. The route layer
  rejects MANUAL for `scripts` with HTTP 400 and the conflict DTO carries a
  `manualEditAllowed: Boolean` flag so the UI can hide the option for those
  rows. A richer per-table editor for scripts is on the Phase 7+ list.
* **Validation.** `POST /sync/resolve` rejects MANUAL with a missing
  `manualValueJson` (400). `POST /sync/apply` re-checks at apply time and
  raises `UNRESOLVED_CONFLICTS` if a row has somehow ended up MANUAL with
  null content.

The resolution choice + saved manual content round-trip through
`GET /sync/conflicts` so the UI can re-render a half-typed draft if the user
navigates away and back.

## Crash recovery (Phase 6)

The `applyMergeFromSession` pipeline isn't a single atomic transaction — the
DB importer commits before git's HEAD moves and before the push. A crash mid-apply can
therefore leave the local DB partly merged without a corresponding remote
push, so a naive resume would either re-do work that already landed in the
DB or push something the remote already has.

Phase 6's policy: on every [`State`](../src/main/kotlin/uk/me/cormack/lighting7/state/State.kt)
construction (i.e. process startup), [`ConflictSession.recoverFromCrash`](../src/main/kotlin/uk/me/cormack/lighting7/sync/ConflictSession.kt)
demotes any `APPLYING` session to `FAILED` with an explanatory error message.
The user's recovery path is the existing `POST /sync/abort` (which resets the
working tree to HEAD and clears the conflict rows) followed by another
`POST /sync/run` — the three-way diff naturally reconciles whatever shape the
partial apply produced.

`CONFLICTS_PENDING` sessions are deliberately **not** demoted: at that point
the DB and working tree are still consistent and the user can pick up where
they left off via the same `/conflicts` and `/apply` endpoints they'd have
used before the crash.

The `FETCHING` enum value is reserved on `SessionState` against a future
phase that opens a session row at the start of `runSync` (so a crash mid-fetch
is observable), but Phase 6 doesn't write `FETCHING` rows — `runSync` is
mutex-locked and a crash mid-fetch leaves no row at all. Reserving the value
now means Phase 7+ can adopt it without a schema migration.

## Tombstones (Phase 7)

Phase 7 introduces deletion markers in the repo so the diff can distinguish
"local has X, remote deleted X" from "local has X, remote never had X." The
former propagates the deletion; the latter pushes the new record. Without
this, a record deleted on install A could be resurrected on the next sync
from install B that still had it.

### File format

Path: `tombstones/{tableName}/{uuid}.json`. Body:

```json
{
  "tombstone": true
}
```

Hash-stable: the body never carries a timestamp or attribution, so re-running
a snapshot doesn't churn the file. Forensics (when, by whom) come from `git
log` on the tombstone path. The DTO is
[`TombstoneJson`](../src/main/kotlin/uk/me/cormack/lighting7/sync/dto/SyncDtos.kt).

### Snapshot-time derivation (and carry-forward)

`SnapshotEngine.snapshot` writes tombstones for every `sync_state` row not
matched by a live record in the freshly-exported tree. The set is the union of:

1. **Locally deleted between snapshots** — `sync_state` row had a live record
   last time but the live DB no longer has that UUID.
2. **Carry-forward** — `sync_state` row already has `lastSyncedIsDeleted = true`
   (the install previously pulled a tombstone). The wipe-then-export step
   nuked the on-disk tombstone before re-export; the carry-forward step writes
   it back. **Without this, the install would silently drop tombstones on its
   next push and a peer who never saw the deletion would resurrect the record.**
   The three-install propagation regression test in
   `RemoteSyncEngineTombstonePropagationTest` enforces this rule.

The deletion set is derived purely by walking
[`RecordHasher.scanRecordKeys(workingTreePath)`](../src/main/kotlin/uk/me/cormack/lighting7/sync/RecordHasher.kt)
and computing `sync_state \ on-disk` — no per-DAO delete hooks. The cost is
one DB read per snapshot, on sync's read lane.

### `sync_state.lastSyncedIsDeleted`

Phase 7 adds one column on `sync_state`:

```kotlin
val lastSyncedIsDeleted = bool("last_synced_is_deleted").default(false)
```

`bootstrapSyncStateAtHead` writes the bit from each snapshot's `isDeleted`
field, so a tombstone-at-HEAD seeds a `sync_state` row with `isDeleted = true`.
The diff reads this back so a record that's tombstoned on both sides reads as
`NoOp` rather than ambiguous-deletion.

### Defensive invariants

* If a snapshot ever sees both a live record AND a tombstone for the same
  `(tableName, uuid)`, the live record wins and `RecordHasher` logs a `WARN`.
  The wipe-and-export pipeline can't normally produce this state.
* If remote is absent and `sync_state` says the base was a live record (i.e.
  remote dropped a record without a tombstone — history rewrite, manual `rm`,
  pre-Phase-7 peer), the diff falls back to `TakeLocal` with a `WARN`. Same
  semantics as Phase 5/6, so the user-visible behaviour doesn't regress.

### Pre-Phase-7 deletion forensics

Deletions that happened before this upgrade can't retroactively get
tombstones — they were silently dropped from `sync_state`. The first
post-upgrade sync that finds a record on local but absent remotely with no
matching `sync_state` row treats it as a brand-new local record (push it).
Operators who care about pre-upgrade deletions need to apply them on every
install manually before re-syncing.

### Conflict kinds

Phase 7 produces two new conflict kinds in addition to `EDIT_EDIT`:

* **`DELETE_EDIT`** — local deleted, remote edited. The user picks LOCAL
  (keep the deletion) or REMOTE (restore the remote edit). MANUAL is
  disabled — there's no live local-side content to hand-edit; the route
  layer rejects MANUAL with HTTP 400.
* **`EDIT_DELETE`** — local edited, remote deleted. The user picks LOCAL
  (keep the edit), REMOTE (accept the deletion), or MANUAL (rescue the
  record with hand-edited content). MANUAL on `EDIT_DELETE` is fully
  supported.

The route layer's MANUAL gate is in
[`isManualEditAllowed(tableName, conflictKind)`](../src/main/kotlin/uk/me/cormack/lighting7/routes/cloudSync.kt) —
multi-file records (scripts) and `DELETE_EDIT` conflicts both return false.

### Auto-merge with path removal

When the merge winner's set of files differs from the loser's (a
record-↔-tombstone flip), the engine deletes paths that exist only on the
remote side before writing the local snapshot's files. Without that step the
remote-side stale file would linger in the merged tree.

```kotlin
val remotePaths = remoteSnapshots[key]?.files?.keys ?: emptySet()
val localPaths = localSnap.files.keys
for (path in remotePaths - localPaths) Files.deleteIfExists(workingTree.resolve(path))
for ((p, c) in localSnap.files) writeWorkingTreeFile(workingTree, p, c)
```

`replaceFromWorkingTree` only walks the named record subdirs (`cues/`,
`cueStacks/`, …) and ignores `tombstones/`, so a tombstone on disk naturally
suppresses DB import for that UUID — no importer changes needed.

### Tombstone GC (deferred)

Tombstone files are tiny (~25 bytes) but accumulate forever in `sync_state`
and on disk. GC is deliberately not in Phase 7 — it's a tree-size
optimisation, not a correctness issue.

A naïve age-based sweep (e.g. "prune `tombstones/{path}` whose `git log -1
--format=%ct` is older than 90 days") **is not safe in this multi-master
model**. An install that's been offline longer than the cutoff would, on
catch-up, see `live record locally / no remote file / no sync_state row`
and treat the record as a brand-new local insert, resurrecting the
deletion. That's the exact scenario `RemoteSyncEngineTombstonePropagationTest`
prevents. Any GC needs a peer-aware low-water mark — for example, an
extension to `installs.json` recording each install's last-synced
timestamp, with GC bounded by the *oldest* peer's view of history.

The design sketch (safe shape, where the maintenance loop lives, ordering
of `git rm` vs. `sync_state` row drop) lives in
[`docs/plans/followups.md` → `FU-SYNC-TOMBSTONE-GC`](plans/followups.md).

## Push-rejected retry (Phase 7)

When push is rejected by the remote (a peer pushed in the window between our
fetch and our push), the engine retries up to
[`RemoteSyncEngine.MAX_PUSH_RETRIES`](../src/main/kotlin/uk/me/cormack/lighting7/sync/RemoteSyncEngine.kt)
= 3 times before surfacing `PUSH_REJECTED` to the caller.

The retry wrapper is around the IO sub-step (the contents of `withContext(Dispatchers.IO)`),
not the whole orchestrator — so DB-side post-success bookkeeping
(`lastSyncedSha` update, `cloudSyncDone` event, session→DONE) runs exactly
once after the IO step succeeds. Two distinct retry paths:

* **`LocalAhead` / `RemoteAbsent`** — `pushAheadOrRedispatch`. On rejection,
  re-fetch and recurse into `configureAndExchange` with
  `attemptsRemaining - 1`. The new history relation may turn out to be
  `Diverged` (peer's commit means we now need to merge), in which case the
  recursive call dispatches to `handleDiverged` for full merge handling.
* **`Diverged` auto-merge** — `retryAfterPushReject`. The merge is in the
  database already, so `sync_state` moves to the remote tip it took in, and the
  show is snapshotted again on top of the merge commit, to catch any edit made
  since the import. Then re-fetch, re-classify, and
  rebuild the diff against the new remote tip. If zero new conflicts, redo
  `autoMerge` with that snapshot as the local side. If new
  conflicts emerge: open a fresh conflict session (or, on the
  apply-from-session retry path, throw `SESSION_STALE` — the user must abort
  and re-run because their stored resolutions may now be wrong against the
  newer remote).

The DB churn is real: `replaceFromWorkingTree` rewrites the project's row set
on every retry. For the small project sizes this engine targets that's
acceptable, but a future optimiser could budget here if it ever bites.

### Coverage

`RemoteSyncEngine` has three test seams: `beforeImport`, `afterImport` (before git moves) and `beforePush`.
`EditDuringSyncTest` uses them to push from a peer between the fetch and the push, to land edits on each path, and
to stop the desk between the import and git's move. `RemoteSyncEnginePushRetryTest` races two engines against one
bare repo and asserts that they converge.

## Auto-sync (Phase 8)

Periodic syncs are driven by [`AutoSyncScheduler`](../src/main/kotlin/uk/me/cormack/lighting7/sync/AutoSyncScheduler.kt).
Lifecycle:

* Started from `Application.module()` once `State` is fully constructed; stopped from
  [`State.shutdown`](../src/main/kotlin/uk/me/cormack/lighting7/state/State.kt) so the
  pollers don't outlive the DB.
* Owns one coroutine per project where `sync_configs.autoSyncEnabled = true`. The loop
  delays `autoSyncIntervalMs` (clamped to [`MIN_INTERVAL_MS`](../src/main/kotlin/uk/me/cormack/lighting7/sync/AutoSyncScheduler.kt)
  = 60s) before its first tick — a freshly-enabled auto-sync doesn't fire mid-form-submit. A
  cloud's nudge (below) may end that first wait, since it is no form.
* `PUT /sync/config` calls `scheduler.reschedule(projectId)` after committing. That cancels
  any existing loop and (re-)launches one if the new config still has auto-sync enabled,
  so toggling the flag or changing the interval takes effect immediately without a
  restart.
* Each tick re-reads the config, refuses to run when `enabled = false` or
  `autoSyncEnabled = false`, and **skips when a conflict session is pending** —
  auto-syncing under an active conflict would either bounce a 409 off the engine or
  silently re-enter the diff against stale resolutions. The skip is logged as
  `AUTO_SYNC_SKIPPED` once, on entry, not once per tick.
* **Loops tick while a show is on too**, nudged or not. A tick is an ordinary run, so it sends this desk's changes and
  leaves other desks' waiting (§"Changes that wait"); the first run after the show takes them. A GO does not wait
  for it: a run that takes nothing holds the writer for a few milliseconds at a time, and never while it waits
  for the cloud. The soak harness's sync scenarios measure this (`docs/testing-engineering.md` §"The soak harness").
* `SyncException` from `engine.runSync` is caught (the engine has already written
  `RUN_FAILED`); unexpected `Throwable`s write a fresh `RUN_FAILED` and keep the loop
  alive. A single tick failure must never kill the project's auto-sync.
* Runs go through the engine with `SyncTrigger.AUTO`, which keeps a tick that changed
  nothing [out of the activity log entirely](#activity-log-phase-8).
* **A cloud's `sync.changed` brings a tick forward** (cloud-p2 plan D5). The control channel's
  thread offers the message's repo URL to `SyncNudges` (`State.syncNudges`) and returns: a set of
  waiting URLs, conflated per URL and bounded at 64, behind a conflated wake-up; a URL that is not a
  repo of `cloud.baseUrl` (`CloudRepoUrls`) is dropped there, and again by the scheduler. The
  scheduler's own coroutine takes them and wakes the loop of each project whose `repoUrl` names the
  same cloud org and repo ids, whatever its spelling, and whose auto-sync is on, at most once in 10 s
  per project (`NUDGE_SPACING_NANOS`); the loop then ticks as it would have at the end of its wait. A
  loop backing off (below) waits its backoff out, nudged or not, and a nudge that lands during a tick
  is not spent by it: the wake is drained only at the top of each iteration, so one more tick runs
  straight after it (the cloud never nudges the install that pushed, so a mid-tick nudge is another
  desk's push the running tick may have fetched past; still at most once in 10 s per project). Nothing is written and nothing waits on the channel's thread, and with the cloud
  down the interval is what finds a change, as before.

The scheduler shares the engine's per-project mutex with manual `Sync now` clicks, so a
human-driven sync and an auto-sync tick can never run concurrently against the same
project.

### Backoff

Any failing tick — refused credentials, a project still on GitHub, an offline network, a
pending conflict session — puts the project's loop into
[`nextDelayMs`](../src/main/kotlin/uk/me/cormack/lighting7/sync/AutoSyncScheduler.kt)
backoff: the base interval doubled per consecutive failure, capped at
`BACKOFF_CEILING_MS` = 1 h. From the 60s floor the waits run 2m, 4m, 8m, 16m, 32m, then
hourly. The cap is never allowed below the configured interval, so a 6-hourly sync is
never *shortened* into an hourly retry.

A tick refused with `SHOW_BEING_EDITED` is the exception: it does not back off, and the
next tick comes at the usual interval.

Two properties worth preserving:

* **Transition-only logging.** Entering the failing state logs one WARN naming the reason
  and the new interval; subsequent attempts log at DEBUG. Recovery logs one INFO plus an
  `AUTO_SYNC_RECOVERED` row — needed because the recovering tick is usually a quiet
  `NO_OP` that writes nothing, which would otherwise leave the activity feed ending on an
  ERROR with no way to tell "fixed" from "still broken".
* **Failure rows are *not* suppressed.** The engine's per-attempt `RUN_FAILED` is the
  "still broken as of an hour ago" signal whose absence caused the incident below; the
  backoff is what makes its volume reasonable (~24/day rather than ~1,440).

Counted per loop, in coroutine-local state, so `reschedule(projectId)` resets it for free.
That is why a config change (`PUT /sync/config`) and a move to the cloud both call `reschedule` — the
backoff self-heals regardless, but without them the reward for fixing the cause could be up to an hour
of apparent silence.
A successful manual `Sync now` deliberately does *not* reset it: cancelling and relaunching
the loop on every manual sync would shift its phase for no real gain, and the next backed-off
tick recovers on its own.

> **Why this exists.** With a dead credential and the 60s floor, two projects generated
> ~2,880 failed runs and ~8,600 log rows a day, indefinitely — which also meant the 500-row
> activity log held nothing but that one failure. Note the flood was never credential-specific: a
> network failure reaches the scheduler as a bare `RuntimeException` (only 401/403 become
> `GitAuthException` in `JGitClient`), so an offline desk produced the same storm by a
> different route. That is why backoff covers *every* failure rather than the auth codes.

## Activity log (Phase 8)

`sync_log_entry` (machine-local) carries the operator-visible activity feed: one row per
noteworthy event, written by [`SyncLogger`](../src/main/kotlin/uk/me/cormack/lighting7/sync/SyncLogger.kt).
Capped per project at [`MAX_ENTRIES_PER_PROJECT`](../src/main/kotlin/uk/me/cormack/lighting7/sync/SyncLogger.kt)
= 2000; older rows are pruned on every write so the table never accumulates without
bound. (Injectable via the `SyncLogger` constructor, so a test can exercise the prune
boundary without writing 2000 rows in that many transactions.)

**A tick that changed nothing writes no rows at all.** `SyncTrigger.AUTO` suppresses the
three rows that only say "a run happened and found nothing" — `RUN_STARTED`,
`SNAPSHOT_NOOP`, and `RUN_DONE` when the outcome is `NO_OP`. Everything else still lands:
`SNAPSHOT_TAKEN`, a non-`NO_OP` `RUN_DONE`, `CONFLICTS_PENDING`, `RUN_FAILED`. `MANUAL` (the
default, so a new call site is loud until it opts out) logs exactly as it always has.

Without this the feature didn't work: at the 60s auto-sync floor a *healthy* project wrote
four rows a minute, so the cap held ~2 hours and every manual run or failure worth reading
had already scrolled out. The corollary is that a healthy desk's feed now sits still — "is
auto-sync alive?" is answered by `sync_configs.lastSyncedAt`, which is updated on every
non-conflict outcome including `NO_OP`, not by the presence of recent rows.

```
sync_log_entry
  id PK
  project_id FK -> projects (indexed)
  ts TEXT (indexed)               -- UTC instant
  level VARCHAR             -- INFO | WARN | ERROR
  event VARCHAR             -- stable code, see SyncLogEvent
  message TEXT
```

Stable event codes (see [`SyncLogEvent`](../src/main/kotlin/uk/me/cormack/lighting7/sync/SyncLogger.kt)):

| Event | Emitted by | Notes |
|---|---|---|
| `RUN_STARTED` | `RemoteSyncEngine.runSync` (start) | Manual runs only — suppressed for `AUTO`. |
| `RUN_DONE` | `RemoteSyncEngine.runSync` (success) | Outcome + summary in the message. Suppressed for an `AUTO` run whose outcome is `NO_OP`. |
| `RUN_FAILED` | `RemoteSyncEngine.runSync` (catch) | `{code}: {message}` shape; an unexpected error is `SYNC_FAILED: {message}`. |
| `CONFLICTS_PENDING` | `RemoteSyncEngine.runSync` | Conflict count + session id. |
| `APPLY_DONE` | `RemoteSyncEngine.applySession` (success) | Post-resolve commit pushed. |
| `APPLY_FAILED` | `RemoteSyncEngine.applySession` (catch) | Same shape as `RUN_FAILED`. |
| `SESSION_ABORTED` | `RemoteSyncEngine.abortSession` | Working tree reset. |
| `SNAPSHOT_TAKEN` | `SnapshotEngine.snapshot` | Carries short SHA + summary. |
| `SNAPSHOT_NOOP` | `SnapshotEngine.snapshot` | Nothing to commit. Suppressed for an `AUTO` run. |
| `AUTO_SYNC_SKIPPED` | `AutoSyncScheduler` | Conflict session pending. Written once on entry, not per tick. |
| `AUTO_SYNC_RECOVERED` | `AutoSyncScheduler` | Ticks succeeding again after one or more failures. |
| `RESTORED` | `SnapshotRestore.restore` | *Restored {shortSha} from {when} UTC: n back, n gone, n changed*. |
| `RESTORE_FAILED` | `RemoteSyncEngine.restore` (catch) | A refused or failed restore, `{code}: {message}`. |
| `REPO_DISCONNECTED` | `/sync/disconnect` | The repo detached; ends the project's failure in the heartbeat. |

`SyncLogger` hands every row it writes to `SyncHealth`, the heartbeat's sync summary, which startup
seeds from the same rows (`docs/cloud-engineering.md` §"Health").

`AUTO_SYNC_TICK` was retired — it was written immediately before `RUN_STARTED` and carried
nothing extra. The frontend renders `event` as an opaque string, so rows written before the
retirement still display.

Each write fans out a `cloudSyncLogAppended` WebSocket message
(see [`Sockets.kt`](../src/main/kotlin/uk/me/cormack/lighting7/plugins/Sockets.kt))
so the frontend's activity feed updates live. Consumers don't need to re-fetch
`/sync/activity` while the WS is connected — but a fresh page-load reads from the
endpoint, so the persisted ring is the source of truth.

`GET /api/rest/projects/{id}/sync/activity?limit=…&beforeId=…` paginates newest-first.
`beforeId` is the smallest id from the previous page; `limit` is clamped to
[`MAX_LIST_LIMIT`](../src/main/kotlin/uk/me/cormack/lighting7/sync/SyncLogger.kt) = 500.

## Attribution rendering (Phase 8)

Every snapshot / merge / resolve commit has a stable `[install:{shortUuid}]` marker in
its message (see "Snapshot commit format" above). The `installs.json` registry tracks
the friendly names that have ever pushed to the repo:

* On every snapshot, [`SnapshotEngine`](../src/main/kotlin/uk/me/cormack/lighting7/sync/SnapshotEngine.kt)
  reads the current `installs.json` from the working tree **before** the wipe step,
  passes the entries to [`ProjectExporter.export`](../src/main/kotlin/uk/me/cormack/lighting7/sync/ProjectExporter.kt)
  as `knownInstalls`, and the exporter writes back the union of `knownInstalls` and
  the local install row. Local install always wins on key clash so a renamed install
  propagates its new `friendlyName`.
* `git log` walks back through prior commits and the history is the long-term record;
  `installs.json` at HEAD is the union the diff-and-merge layer cares about.

`GET /sync/log` enriches each [`CommitInfo`](../src/main/kotlin/uk/me/cormack/lighting7/sync/JGitClient.kt)
with `installShortUuid` and `installFriendlyName` parsed via
[`CommitInfo.withAttribution`](../src/main/kotlin/uk/me/cormack/lighting7/sync/JGitClient.kt).
Commits without the marker (e.g. ones authored outside the engine) keep both fields
null. Unknown `shortUuid`s — peers who never showed up in `installs.json` at HEAD —
keep `installFriendlyName = null` so the UI can fall back to "(unknown @ short)".

## History pagination (Phase 8)

`GET /sync/log?limit=…&before={fullSha}` walks history backwards from `HEAD` (default)
or from `{fullSha}`'s **first parent** when the cursor is supplied. The first-parent
hop is what makes `before = lastSha-of-prev-page` advance the page without overlapping
the boundary commit. Limit is clamped to `MAX_LOG_LIMIT` = 500. The response is the
same `CommitInfo[]` shape as before, with the added attribution fields described above.

## Operational notes

* **Default export path**: `appDataDir().resolve("exports").resolve(projectUuid)`
  (`~/Library/Application Support/lighting7/exports/{projectUuid}/` on macOS).
  Caller-supplied paths are honoured verbatim.
* **Default sync working-tree path**: `appDataDir().resolve("sync")`,
  per-project at `<root>/{projectUuid}/repo/`. Override via
  `sync.workingTreeRoot = "/some/path"` in `local.conf`. Tests pass an
  explicit value to keep snapshots out of the user's real `appDataDir`.
* **JGit version**: pinned to `org.eclipse.jgit:org.eclipse.jgit:6.10.0.202406032230-r`
  in `build.gradle.kts`. The 7.x line bumps to JDK 17+ which we already meet,
  but 6.10 has a smaller transitive footprint on the jlink runtime used by
  the Windows distribution.
* **java-keyring version**: pinned to
  `com.github.javakeyring:java-keyring:1.0.4`. Brings JNA in transitively;
  no separate JNA dep is declared. Used by the cloud-sync phase 4
  credential store.
* **Credential file path**: when `sync.credentialStore = "file"` (or the
  keychain backend isn't available), the desk's secrets (the cloud install
  key) are stored at `<appDataDir>/credentials.enc`. The file is created with permissions
  `0600` on POSIX filesystems.
* **DB**: SQLite on the lighting7 install path.
* **Sync-cycle memory**: peak heap during `runSync` is roughly bounded by
  2× the working tree's blob size — `JGitClient.walkTree` materialises
  every blob into a `Map<String, String>` on both the local and remote
  sides for the three-way diff. At ~5 KB per record this comfortably
  stays under 50 MB up to ~5000 records, which is well above any expected
  project size. Stress-test before acting on this number — the
  benchmark harness shape is sketched in
  [`docs/plans/followups.md` → `FU-SYNC-JGIT-STRESS-BENCH`](plans/followups.md);
  the trigger to run it is a real project crossing ~1000 records or a
  perceptible (>5s) `runSync` wall-clock.
* **Tests**: `src/test/kotlin/uk/me/cormack/lighting7/sync/` covers
  canonical-JSON determinism, round-trip byte-identity, UUID-collision /
  name-collision refusal, FK-resolution failure rollback, machine-local
  field stripping, `isCurrent` reset, JGit init/commit/log smoke tests,
  working-tree clean preserving metadata files, and snapshot end-to-end
  (commit on first run, no-op on second, deletion surfaces in the next
  commit).

## How to add a new synced field

1. Add the column to the relevant DAO file.
2. Decide portable vs. machine-local using the CLAUDE.md decision tree.
3. **Portable**: add the field to the matching DTO in `sync/dto/SyncDtos.kt`,
   pass it through `ProjectExporter` and `ProjectImporter`, and give it a
   non-default value in `testsupport/RichProjectFixture.kt` so the round-trip
   and clone tests actually exercise it. Project cloning needs no change — see
   "Project cloning".
4. **Machine-local**: don't put it in the sync DTO at all. Read and write it
   through the `Overrides` helper (`sync/Overrides.kt`); add a typed
   convenience accessor there if more than one call site needs it. The
   field never appears in exported JSON.
5. If the change isn't covered by `explicitNulls = false` /
   `encodeDefaults = false` (i.e. it's a required field with no default),
   that's a `formatVersion` bump — see "Format versioning".

## Venue repos

A venue (`projects.kind = VENUE`, venue plan sessions 2–3) syncs **as its own repo of published
versions** (D8, P7; `sync/VenueRepoSync.kt`). Its draft — the venue project's own rows — never
syncs (`FU-VENUE-DRAFT-SYNC`); a version is a frozen `VENUE_VERSION` project, and on the repo it is
a tagged commit.

**The layout.** The branch holds the latest published version in the usual export layout — with the
venue's own `project.json` (its uuid, name and description, `kind: VENUE`, the version's stage size)
— plus `venueVersion.json` (`VenueVersionJson`: `number`, `note`, `publishedAt`, `publishedBy`). Each
version is one commit, message `vN: note`, tagged `vN` (an annotated tag). Its tree is exactly the
version's export, scene images and prompt PDFs included.

**How a repo is attached.** The same `sync_configs` row as a show's, through the same Sync tab and
routes (`PUT …/sync/config`, credentials, disconnect, reconnect, auto-sync): one way to attach a
repo, whatever the project. What differs is what the routes do with it:

* `POST …/sync/run` (*Sync now*, and every auto-sync tick) on a venue runs `VenueRepoSync.exchange`
  instead of the snapshot pipeline: fetch the branch and the tags (into
  `refs/remotes/origin/tags/`, beside the local tags, never over them), refuse a remote that is not
  this venue's (`PROJECT_MISMATCH`) or too new (`FORMAT_TOO_NEW`), **materialise** every tag this
  desk lacks, reset the local branch onto the remote's, and **push** every version this desk holds
  that the remote lacks, oldest first, each as a commit on top tagged with its number. The result is
  the ordinary `SyncRunResult` — `FAST_FORWARDED` with `pulled` versions, `PUSHED` with `pushed`
  versions, `NO_OP` — its `message` naming them (`Fetched v3; the draft follows v3`).
  While a show is on it still pushes but materialises nothing and leaves the draft alone: `waiting` counts the
  versions left, and `message` names them (`v3 waits until the show ends`).
* `POST …/sync/snapshot` on a venue is refused, 409 `VENUE_DRAFT_NOT_SYNCED`: the draft is never
  committed to the repo. Conflict sessions never open on a venue.
* A venue **version** has no repo of its own: the whole sync subtree answers it 409
  `VENUE_VERSION_READ_ONLY` (`refuseVersionSync`, reads included, since `GET …/sync/config` creates
  the row it answers with), and `AutoSyncScheduler` skips one.

**Materialising a tag** (`materialise`): the tag's tree is written out byte for byte
(`JGitClient.extractTree`), checked — `venueVersion.json` present and naming the tag's number, the
`project.json` this venue's — and imported through `KeptUuidCopy.fromArchive` as a `VENUE_VERSION`
project with a fresh uuid and every record uuid kept, its `venue_versions` row (number, note,
`publishedAt`, `publishedBy` from `venueVersion.json`) written in the same transaction. So History
reads the same on every desk, and **`venue_versions` is rebuilt from the tags** — it stays the
machine-local index (`MachineLocal` in `SyncCoverageTest`). **A rebuild only ever adds rows**: a
local version the remote lacks is pushed (or, on a pull-only desk, kept on this desk), never
deleted. A number both sides hold must be one publish — the same `note` and `publishedAt` — and a
pair that differs (two desks published it apart, before sharing a repo) is refused as
`VENUE_VERSION_TAKEN`, never overwritten: one venue's history has to be chosen by a person
(`FU-VENUE-DRAFT-SYNC`). Materialising never moves which project is current.

**What a pull does to the draft.** A draft with **no changes** against the installed version before
the pull follows the newest version in — `VenueVersions.replaceDraftWithInstalled`, a discard's work —
and a live venue reloads. A draft with changes of its own is kept as it is, and the result says so;
it is now based on an older version, and publishing it as the next would overwrite the newer one's
changes, which is the two-admins case the plan leaves to `FU-VENUE-DRAFT-SYNC`.
An edit made while the pull runs counts as one: the draft's records are read before it is judged clean, and
the replace goes ahead only if it still holds exactly those records. Its speed masters are never compared
(`VenueDiff`), so a tempo saved during a pull that replaces the draft goes with it, as one saved before it does.

**Publish** (`POST /venues/{id}/publish`, P7). Without a repo attached it is session 2's local
publish (`KeptUuidCopy` of the draft). With one, under the venue lock and the venue's sync lock
(`RemoteSyncEngine.publishVenue`):

1. The number the draft was going to take is read **before** the pull: installed + 1.
2. **Pull first** — the whole exchange above. If that brought the number in (another desk published
   it while this draft was open), the publish is refused, 409 **`VENUE_VERSION_TAKEN`**, naming the
   other desk's note and publisher; the version is in History now, and the draft wants checking
   against it before publishing again (as the next number). While a show is on the version is not brought in:
   the refusal reads the number from the repo's tags and says it waits until the show ends.
3. The draft is exported into the working tree with `venueVersion.json`, committed `vN: note` and
   tagged `vN`.
4. The branch and the tag are pushed together. A refusal of either — the tag taken in the race, or
   the branch moved on, which only another publish does — drops the local tag, puts the branch back
   on the remote's and refuses `VENUE_VERSION_TAKEN`. Nothing is left behind but the fetch.
5. Only then is the version made on this desk — **materialised from the tagged tree**, exactly as
   every other desk will read it.

**A pull-only install** (`sync.push = false`, §"Pull-only installs") exchanges without pushing —
`NO_OP` with the `PUSH_DISABLED_PREFIX` message when it holds versions the remote lacks — and
**refuses to publish a venue with a repo attached**, 409 `VENUE_PUBLISH_PULL_ONLY`: a `vN` made here
could never reach the repo, and would clash with the real `vN` the moment another desk published one.
A pull-only desk can still publish a venue with no repo, locally.

**Adding a venue's repo as a remote project** (`POST /cloud-sync/import`): the clone becomes a venue
whose draft is the branch's tip — the latest version — and every tag is materialised beside it
(`VenueRepoSync.materialiseAll`). A failure there leaves the venue and its repo attached; *Sync now*
finishes the job. A manual folder import of a venue's tree makes a venue with that draft and no
versions (a folder holds one version).

**The import order a fresh desk needs:** the venue's repo first, then each show on it — a show's
import (and its sync) is refused with `VENUE_MISSING` until its pinned version is here, naming the
venue and the repo it syncs from. `scripts/cloud-session.sh` reads each repo's kind from the cloud's
repo list and imports venues first.

`JGitClient` gained `tag` / `deleteTag` / `listTags`, `fetchTags` / `listRemoteTags`,
`pushWithTag`, `extractTree` and `hasPath` for it. `VenueRepoSyncTest` runs two desks on one bare
remote: publish and its tags, `VENUE_VERSION_TAKEN` on publish and on a clash, the clean and dirty
draft, a pull-only desk, and a show's pull refused until its venue is synced.

## How to add a new table

1. Add the `IntIdTable` / DAO pair in `models/`, with a `uuid` column if it's
   portable.
2. Add it to `ALL_TABLES` in `models/Schema.kt`. `SyncCoverageTest` now fails
   until step 3 is done — that's the forcing function.
3. Record its disposition in `SyncDispositions.byTable` (`sync/SyncDispositions.kt`):
   `Portable` (with its record folder, and the parent's field name if the rows are
   embedded), `MachineLocal`, or `Excluded`. The last two need a stated reason. The
   map is main code, not the test's, because it is also the table → folder map
   anything that reads records by folder goes through (the undo journal).
4. **Portable only**: add a DTO to `sync/dto/SyncDtos.kt`, write it in
   `ProjectExporter` — a new folder is a new `RecordKind` in `ProjectExporter.KINDS`,
   which `RecordKindsTest` holds to the dispositions' folders; a table embedded in
   an existing folder's documents goes in that folder's kind — read it in `ProjectImporter`, seed rows in
   `testsupport/RichProjectFixture.kt` **with a non-default value on every
   optional field** (canonical JSON omits defaults, so a field left at its
   default is invisible to the round-trip and clone tests), and add the
   project-delete cascade in `routes/projects.kt` plus
   `ProjectImporter.replaceFromWorkingTree`. Cloning is automatic. Renaming or
   removing a JSON field later is a `formatVersion` change; removing a required
   one is a `minReader` bump — and see v8 under "Format versioning" for when a
   merely *added* optional field needs a bump too.
5. **Machine-local**: prefer a `machine_overrides` row via `sync/Overrides.kt`
   for per-record fields. Give it its own local-only table only when the data
   is wholly machine-local rather than a per-record override (e.g.
   `sync_configs`). Either way it stays out of `ProjectExporter` /
   `ProjectImporter`. Decide explicitly whether `ProjectCloner` should carry it
   — it copies `machine_overrides` because a clone is same-machine, but that is
   a judgement per table, not a rule.
