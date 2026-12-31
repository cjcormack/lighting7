# Lighting7 Follow-ups

Dormant engineering work left behind by the completed plans in [`completed/`](completed/).
Each item is self-contained so a cold session can pick one up. Operational rig checks live
next door in [`manual-validation.md`](manual-validation.md).
Work held back during the pantomime run is planned in
[`after-panto-plan.md`](after-panto-plan.md).

**Don't poll this file.** Read the index below when your change might fire a listed gate, or
when you want a Ready item to pick up.

## Index

Status meanings: **Ready** — pick up and go. **Trigger** — the named signal must fire first.
**Blocked** — the named prerequisite must land first. **Rejected** — a decision record; there
is nothing to pick up, and the reasoning is there so the idea isn't re-litigated.

| Slug | Status | Area | Gate |
|---|---|---|---|
| [`FU-AUTH-STALE-ANON-SOCKET`](#fu-auth-stale-anon-socket) | Ready | Auth | — |
| [`FU-DIST-ICONS`](#fu-dist-icons) | Ready | Dist | — |
| [`FU-SYNC-FORMAT-MIGRATIONS`](#fu-sync-format-migrations) | Blocked | Sync | a real breaking `formatVersion` bump |
| [`FU-DIST-NO-BUNDLED-JRE`](#fu-dist-no-bundled-jre) | Rejected | Dist | decision record — do not re-propose |
| [`FU-TMPL-REWARM-BOUND`](#fu-tmpl-rewarm-bound) | Trigger | Perf | a palette list change visibly stalls a palette-heavy show |
| [`FU-FX-TICKFLOW-UNUSED`](#fu-fx-tickflow-unused) | Ready | Perf | — |
| [`FU-PERF-FXSCRIPT-CACHE-BOUND`](#fu-perf-fxscript-cache-bound) | Trigger | Perf | metaspace/classloader growth that tracks FX editing, not project size |
| [`FU-FE-REBIND-INPLACE`](#fu-fe-rebind-inplace) | Rejected | FE | decision record — no surface hosts it |
| [`FU-FE-HEALTH-BADGE`](#fu-fe-health-badge) | Trigger | FE | a 2nd surface renders `AssignmentHealth` |
| [`FU-FE-REVISION-REFETCH-DEDUP`](#fu-fe-revision-refetch-dedup) | Trigger | FE | a 4th broadcast needs revision-gated refetch coalescing |
| [`FU-FE-REVISION-NAME-CLASH`](#fu-fe-revision-name-clash) | Ready | FE | — |
| [`FU-FE-SHARED-LOOK-EDIT-GUARD`](#fu-fe-shared-look-edit-guard) | Ready | FE | — |
| [`FU-FE-FAN-NAMES`](#fu-fe-fan-names) | Ready | FE | — |
| [`FU-MIDI-RING-STYLE-MIXED`](#fu-midi-ring-style-mixed) | Trigger | MIDI | a second profile declares a `FAN` or `PAN` encoder ring |
| [`FU-OSC-LEARN`](#fu-osc-learn) | Trigger | OSC | a sender whose addresses can't be set (TouchOSC or similar) is in use |
| [`FU-AI-SET-SELECTION`](#fu-ai-set-selection) | Trigger | AI | a conversation asks the AI to select fixtures rather than act on them |
| [`FU-SPEED-SURFACE-TAP-LED`](#fu-speed-surface-tap-led) | Trigger | Speed | operator wants tap confirmation on the surface |
| [`FU-SPEED-CUSTOM-RATIO`](#fu-speed-custom-ratio) | Trigger | Speed | an operator asks for a ratio beyond the five chips |
| [`FU-SPEED-SCRIPT-RAW-CLOCK`](#fu-speed-script-raw-clock) | Trigger | Speed | a script retunes a clock and surfaces show stale tempo |
| [`FU-SPEED-LINK-PUT-STALE-BPM`](#fu-speed-link-put-stale-bpm) | Trigger | Speed | a client renders a link PUT's response without the WS state |
| [`FU-SPEED-RATEMASTER-STATEFUL`](#fu-speed-ratemaster-stateful) | Trigger | Speed | a stateful wall-clock FX wants a rate master |
| [`FU-SPEED-PER-ATTRIBUTE`](#fu-speed-per-attribute) | Trigger | Speed | an operator wants one FX to drive two attributes |
| [`FU-FX-WIDTH-SOFTNESS`](#fu-fx-width-softness) | Trigger | FX | an operator looks for one Width or Softness across FX |
| [`FU-FX-AMPLITUDE`](#fu-fx-amplitude) | Trigger | FX | an operator wants an FX bigger than it was written (absorbs `FU-FX-SIZE-OVER-100`) |
| [`FU-FX-COUNT-BY-ONE-FIELD`](#fu-fx-count-by-one-field) | Trigger | FX | a third thing to count an FX's cycle by is wanted |
| [`FU-FX-PREVIEW-SHARED-CHANNELS`](#fu-fx-preview-shared-channels) | Trigger | FX | an FX graph disagrees with the rig where two attributes share a channel |
| [`FU-PROG-SHARED-CHANNEL-RELEASE`](#fu-prog-shared-channel-release) | Trigger | Prog | a Clear, Release or Blind toggle drops a mover's pan or tilt under a cue's `position` |
| [`FU-FX-STAGE-SCRUB`](#fu-fx-stage-scrub) | Trigger | FX | an operator scrubs the FX graph and looks at the stage |
| [`FU-FX-PREVIEW-FADES`](#fu-fx-preview-fades) | Trigger | FX | an operator reads the FX graph across a GO |
| [`FU-FX-LINKED-TIMING`](#fu-fx-linked-timing) | Trigger | FX | an operator matches the same pair again after changing one |
| [`FU-FX-STEP-WIDTH`](#fu-fx-step-width) | Trigger | FX | an operator asks for an uneven step |
| [`FU-FX-LIBRARY-GAPS`](#fu-fx-library-gaps) | Trigger | FX | an operator reaches for a square, diamond or TiltDim |
| [`FU-FX-FLICKER-REPEATS`](#fu-fx-flicker-repeats) | Trigger | FX | someone sees a flicker repeat on a long cycle |
| [`FU-FX-KEYSTACK-STACK-SIZE`](#fu-fx-keystack-stack-size) | Trigger | FX | an operator misreads an attribute's stack under a stack below full |
| [`FU-FX-PRESS-FADE-CLIENT`](#fu-fx-press-fade-client) | Ready | FX | — |
| [`FU-FX-VALUE-FADE-UNDER-EFFECT`](#fu-fx-value-fade-under-effect) | Trigger | FX | an operator wants a value and the FX over it to fade together on a programmer gesture |
| [`FU-FX-BEAM-ANY-SLIDER`](#fu-fx-beam-any-slider) | Trigger | FX | an operator wants to breathe prism or a fixture's own speed channel |
| [`FU-FX-RAINBOW-WHEEL-SCROLL`](#fu-fx-rainbow-wheel-scroll) | Trigger | FX | an operator wants Rainbow Cycle, or another colour FX that does not step, on a colour-wheel head |
| [`FU-STAGE-SPLIT-POOL`](#fu-stage-split-pool) | Trigger | Stage | an operator finds a split wheel's pool, drawn as the two slots' mix, misreads the beam |
| [`FU-BUSK-MOMENTARY`](#fu-busk-momentary) | Trigger | Busk | an operator asks to flash a pad rather than latch it |
| [`FU-BUSK-PAD-FACE`](#fu-busk-pad-face) | Trigger | Busk | an operator asks to label or colour a pad apart from its record |
| [`FU-SURFACE-VENUE-BINDINGS`](#fu-surface-venue-bindings) | Trigger | MIDI | a show on a venue should inherit the venue's surface map |
| [`FU-BUSK-PAD-SIZE`](#fu-busk-pad-size) | Trigger | Busk | a page needs more density than width and flow give |
| [`FU-BUSK-EDIT-CONCURRENCY`](#fu-busk-edit-concurrency) | Trigger | Busk | two desks edit one busk page at once |
| [`FU-STATE-PROJECT-SCOPED`](#fu-state-project-scoped) | Ready | State | fired 2026-10-01: the desk's arm is a fourth (stage-view session 9); rig safety a fifth (venue-visit S6) |
| [`FU-DTO-RECORD-SUMMARY`](#fu-dto-record-summary) | Trigger | State | a second `state/` class needs a record summary, or a library-only field reaches a frame that should not carry it |
| [`FU-SLOT-DROP-OVERLAY-HIDDEN`](#fu-slot-drop-overlay-hidden) | Trigger | Busk | a palette row dropped at a collapsed cue-slot overlay lands on nothing |
| [`FU-PROG-PER-USER`](#fu-prog-per-user) | Rejected | Prog | decision record — do not re-propose |
| [`FU-PROG-STALE-SOURCE-NAME`](#fu-prog-stale-source-name) | Trigger | Prog | a renamed Look or palette shows its old name on a live programmer layer |
| [`FU-PROG-STAGED-CLEAR`](#fu-prog-staged-clear) | Trigger | Prog | the simple Clear bites |
| [`FU-PROG-HIGHLIGHT-PERSONALITY`](#fu-prog-highlight-personality) | Trigger | Prog | a rig big enough to lose a head in |
| [`FU-BLIND-FX-DRAWN`](#fu-blind-fx-drawn) | Trigger | Stage | an operator previews a Blind busk or Blind edit with an FX on the Stage view and expects to see it move |
| [`FU-PROG-LAYER-ROW-STACK`](#fu-prog-layer-row-stack) | Trigger | Prog | an operator asks what sits under a focused Look layer's own row |
| [`FU-API-FORCE-FIELDS`](#fu-api-force-fields) | Ready | Prog | — |
| [`FU-LOOK-PERPROP-BLEND`](#fu-look-perprop-blend) | Trigger | Look | an operator wants one attribute of a layer to mix while the rest override |
| [`FU-LOOK-NESTED`](#fu-look-nested) | Trigger | Look | a Look kept hand-synced to another (absorbs `FU-PAL-LINKED`) |
| [`FU-PRESS-REPLACE-LOOKS`](#fu-press-replace-looks) | Trigger | Look | an operator expects a Look to take another off the same heads outside a solo bank |
| [`FU-PRESS-LAYER-MASTER`](#fu-press-layer-master) | Trigger | Look | an operator wants a programmer layer's FX on another speed or rate master |
| [`FU-LOOK-STOMP-GRANULAR`](#fu-look-stomp-granular) | Trigger | Look | per-layer stomp proves too coarse |
| [`FU-TMPL-VIRTUAL-DIMMER`](#fu-tmpl-virtual-dimmer) | Ready | Palette | — |
| [`FU-TMPL-MULTI-EFFECT`](#fu-tmpl-multi-effect) | Trigger | Palette | The same pair of same-family FX palettes pressed together, again and again |
| [`FU-TMPL-USAGE-RETAG`](#fu-tmpl-usage-retag) | Trigger | Palette | retagging a master's family and expecting stamped palettes to follow |
| [`FU-TMPL-FX-EDIT-NO-RETIME`](#fu-tmpl-fx-edit-no-retime) | Trigger | Palette | an operator retunes an FX palette and the live FX keeps its old timing |
| [`FU-TMPL-CLICK-GROUP-PARTIAL`](#fu-tmpl-click-group-partial) | Trigger | Palette | an FX palette on a mixed group (hexes plus a hazer, or plus a 24-channel Shehds) runs on none of its heads |
| [`FU-TMPL-STROBE-HZ`](#fu-tmpl-strobe-hz) | Trigger | Palette | two heads whose strobe rates need to match |
| [`FU-TMPL-WHEEL-PREVIEWS`](#fu-tmpl-wheel-previews) | Trigger | Palette | a colour palette snaps visibly wrong on a wheel |
| [`FU-TMPL-SECOND-COLOUR-WHEEL`](#fu-tmpl-second-colour-wheel) | Trigger | Palette | a palette is asked to address a two-wheel head's second wheel |
| [`FU-TMPL-KELVIN`](#fu-tmpl-kelvin) | Ready | Palette | — |
| [`FU-FE-CUEGRID-PER-CELL-LAYER`](#fu-fe-cuegrid-per-cell-layer) | Trigger | FE | a cue read against two layers reads as against none |
| [`FU-FE-FILTER-FLEX-SPLIT`](#fu-fe-filter-flex-split) | Ready | FE | — |
| [`FU-AUTH-RESET-TOKEN-STALENESS`](#fu-auth-reset-token-staleness) | Trigger | Auth | two admins routinely administering one desk |
| [`FU-AUTH-SESSION-LIST-STALENESS`](#fu-auth-session-list-staleness) | Trigger | Auth | "why isn't my phone in the list?" |
| [`FU-AUTH-ATTRIBUTION`](#fu-auth-attribution) | Trigger | Auth | two accounts co-author, or any `formatVersion` bump |
| [`FU-AUTH-AUDIT-LOG`](#fu-auth-audit-log) | Trigger | Auth | a security question nobody can answer (remote slice done: `cloud_remote_sessions`; the LAN slice remains) |
| [`FU-AUTH-WS-PER-MESSAGE`](#fu-auth-ws-per-message) | Trigger | Auth | an admin-only operation gains a WS command |
| [`FU-AUTH-OPERATOR-LOCKDOWN`](#fu-auth-operator-lockdown) | Trigger | Auth | an operator changes something they shouldn't have |
| [`FU-AUTH-TLS-COOKIES`](#fu-auth-tls-cookies) | Trigger | Auth | the desk leaves a trusted LAN |
| [`FU-DIST-JLINK-MODULES`](#fu-dist-jlink-modules) | Trigger | Dist | the runtime needs to shrink (1 MB on offer) |
| [`FU-DIST-NATIVE-ARCH`](#fu-dist-native-arch) | Trigger | Dist | the MSI needs a final ~3 MB, or a 2nd arch ships |
| [`FU-SYNC-TOMBSTONE-GC`](#fu-sync-tombstone-gc) | Trigger | Sync | ~1000 tombstone files on a real working tree |
| [`FU-SYNC-JGIT-STRESS-BENCH`](#fu-sync-jgit-stress-bench) | Trigger | Sync | ~1000 synced records, `runSync` >5 s, or an OOM |
| [`FU-SYNC-STREAMING-PROGRESS`](#fu-sync-streaming-progress) | Trigger | Sync | sync feels unresponsive, or a cycle exceeds 5 s |
| [`FU-SYNC-ORDINAL-DOUBLE`](#fu-sync-ordinal-double) | Trigger | Sync | surprising stack or cue-child order after a merge, or a bump (cue stack entries done, v32) |
| [`FU-SYNC-FETCHING-STATE`](#fu-sync-fetching-state) | Trigger | Sync | a sync "just stopped" with no log trail |
| [`FU-SYNC-FIELD-LEVEL-MERGE`](#fu-sync-field-level-merge) | Trigger | Sync | frequent conflicts on disjoint fields |
| [`FU-SYNC-MANUAL-MULTIFILE`](#fu-sync-manual-multifile) | Trigger | Sync | an operator wants to hand-merge a script conflict |
| [`FU-SYNC-CHILD-UUID-CHURN`](#fu-sync-child-uuid-churn) | Ready | Sync | — |
| [`FU-SYNC-AUTOSYNC-RUN-FAILED-ROWS`](#fu-sync-autosync-run-failed-rows) | Ready | Sync | — |
| [`FU-SYNC-BINDING-PAYLOAD-UUIDS`](#fu-sync-binding-payload-uuids) | Trigger | Sync | second half only — `CueStackManager` lookups are still project-blind |
| [`FU-TEST-FX-BENCH-CI-GATE`](#fu-test-fx-bench-ci-gate) | Trigger | Test | a week of baseline numbers to judge variance |
| [`FU-WINDOWS-SHOW-OFFLINE`](#fu-windows-show-offline) | Trigger | Screens | a `windows.show` lost to a disconnected target matters |
| [`FU-WINDOWS-RETIRE-SOURCENAME`](#fu-windows-retire-sourcename) | Ready | Screens | — |
| [`FU-SCREENS-LAN-URL`](#fu-screens-lan-url) | Trigger | Screens | *Copy link for another device* on a desk tab open at `localhost` |
| [`FU-WINDOWS-OWN-ROW-ID`](#fu-windows-own-row-id) | Trigger | Screens | a duplicated desk tab makes the chip attribute its twin's write to itself |
| [`FU-LAUNCHER-SCREEN-POSITION`](#fu-launcher-screen-position) | Trigger | Screens | the two desk windows should remember which display each opens on |
| [`FU-SCREENS-LAYOUTS`](#fu-screens-layouts) | Trigger | Screens | an operator asks to save and recall a whole arrangement of windows |
| [`FU-WINDOWS-NAME-ADDRESSED-BINDING`](#fu-windows-name-addressed-binding) | Trigger | Screens | two windows of one name and a MIDI focus button that should reach only one |
| [`FU-SURFACE-SUBSELECT-LED`](#fu-surface-subselect-led) | Trigger | MIDI | an operator asks which sub-selection is standing |
| [`FU-BUSK-RIG-PLOT`](#fu-busk-rig-plot) | Trigger | Busk | a rig big enough that rows stop reading as the stage |
| [`FU-BUSK-TARGET-PAD`](#fu-busk-target-pad) | Trigger | Busk | an operator wants a selection on a pad among the palettes |
| [`FU-BUSK-SPECIAL-PAD`](#fu-busk-special-pad) | Trigger | Busk | an operator asks for Clear, Locate or Blind on the page |
| [`FU-BUSK-TILE-LEVEL-DRAG`](#fu-busk-tile-level-drag) | Trigger | Busk | an operator reaches for a tile to set a level |
| [`FU-BUSK-SAVE-AS-GROUP`](#fu-busk-save-as-group) | Trigger | Busk | a selection is rebuilt by hand a third time |
| [`FU-BUSK-RIG-GROUP-ID`](#fu-busk-rig-group-id) | Ready | Busk | — |
| [`FU-HAND-GROUP-KIND`](#fu-hand-group-kind) | Ready | Busk | — |
| [`FU-SURFACE-IMMERSIVE-SET`](#fu-surface-immersive-set) | Trigger | MIDI | a desk button should expand a named window over the app |
| [`FU-BUSK-SUMMARY-SPLIT`](#fu-busk-summary-split) | Trigger | Busk | the selection summary is missed in Split with the rows scrolled out of view |
| [`FU-SELECTION-NAMED`](#fu-selection-named) | Trigger | Desk | a second operator works the desk from their own screen |
| [`FU-SURFACE-SELECTION-FOLLOW-SET`](#fu-surface-selection-follow-set) | Trigger | MIDI | a desk button should take a named window off the desk selection, or put it back |
| [`FU-SURFACE-SCRIBBLE-COLOUR`](#fu-surface-scribble-colour) | Trigger | MIDI | a surface with colour scribble strips is attached |
| [`FU-SCRIPT-USED-BY`](#fu-script-used-by) | Trigger | FE | an operator needs to know which cues hook a script before editing or deleting it |
| [`FU-STAGE-HAZE-FOLLOWS-HAZER`](#fu-stage-haze-follows-hazer) | Trigger | Stage | a rig can say which fixture is its hazer |
| [`FU-LANTERN-LIBRARY-HALL`](#fu-lantern-library-hall) | Trigger | Stage | Chris answers which lanterns the Commemoration Hall owns (stage-view plan §11 Q4) |
| [`FU-STAGE-FOCUS-ON-POOL`](#fu-stage-focus-on-pool) | Trigger | Stage | an operator focuses a rig from the Stage view rather than the card |
| [`FU-STAGE-SURFACE-LOOP-COST`](#fu-stage-surface-loop-cost) | Trigger | Stage | the Safari / iPad pass (`FU-MANUAL-STAGE-LIGHT-BUDGET`) finds the light budget short |
| [`FU-STAGE-QUALITY-TIER`](#fu-stage-quality-tier) | Trigger | Stage | an operator needs to see a mesh's shadow land — a body, a seat, an imported model — or a round one; boxes cast theirs already |
| [`FU-STAGE-BOUNCE-FILL`](#fu-stage-bounce-fill) | Trigger | Stage | a plot reads wrong because a bright cyc or floor pool lights nothing round it |
| [`FU-SCENE-IMAGE-WEBP`](#fu-scene-image-webp) | Trigger | Stage | a designer's cloth images arrive as WebP |
| [`FU-STAGE-PAINT-ALL-SURFACES`](#fu-stage-paint-all-surfaces) | Trigger | Stage | a set the painted drapes and flats cannot dress |
| [`FU-STAGE-CUT-NET`](#fu-stage-cut-net) | Trigger | Stage | a show hangs a gauze painted with cut-outs whose holes must let light through more than the net does |
| [`FU-STAGE-PROJECTION`](#fu-stage-projection) | Trigger | Stage | a show with projection: a projector's image must land on a cloth in the Stage view |
| [`FU-STAGE-FOCUS-FRINGE`](#fu-stage-focus-fringe) | Trigger | Stage | an operator focusing a profile by eye in the Stage view cannot tell short of focus from past it |
| [`FU-STAGE-GLB-IMPORT`](#fu-stage-glb-import) | Trigger | Stage | a venue or a fixture the parametric kinds cannot draw |
| [`FU-VENUE-TOURING`](#fu-venue-touring) | Trigger | Venue | a show plays a second venue |
| [`FU-VENUE-VERSION-PRUNE`](#fu-venue-version-prune) | Trigger | Venue | about fifty versions of one venue |
| [`FU-VENUE-DRAFT-SYNC`](#fu-venue-draft-sync) | Trigger | Venue | two admins edit one venue on two desks |
| [`FU-VENUE-ELEMENT-OVERRIDES`](#fu-venue-element-overrides) | Trigger | Venue | a show needs to change a venue rigging or element rather than hide it |
| [`FU-VENUE-GROUP-OWN`](#fu-venue-group-own) | Trigger | Venue | a show needs a venue group's membership changed |
| [`FU-STAGE-INDEPENDENT-HEADS`](#fu-stage-independent-heads) | Trigger | Stage | a show runs a multi-head mover's heads apart and the Stage view draws them together |
| [`FU-LANTERNS-CUSTOM`](#fu-lanterns-custom) | Trigger | Stage | a show hangs a lantern the shipped library lacks |
| [`FU-GOBO-CUSTOM-IMAGES`](#fu-gobo-custom-images) | Trigger | Stage | a venue fits a gobo the 16-pattern library cannot stand in for |
| [`FU-S4REV-PERSONALITIES`](#fu-s4rev-personalities) | Trigger | Fixtures | a rig patches a Revolution in its 14, 15 or 23-channel mode |
| [`FU-MEDIA-LIVE-RESNAP`](#fu-media-live-resnap) | Trigger | Fixtures | an operator re-gels a scroller mid-show and expects the live cue to follow |
| [`FU-MEDIA-CONTROL-SWATCHES`](#fu-media-control-swatches) | Trigger | Frontend | an operator sets a scroller frame from a stock swatch that is not what the unit holds |
| [`FU-STAGE-PROGRAM-MACROS`](#fu-stage-program-macros) | Trigger | Stage | an operator needs to see a head's built-in LED or movement program in the Stage view |
| [`FU-STAGE-SETTING-SHUTTER`](#fu-stage-setting-shutter) | Trigger | Stage | a Scantastic blacked out on its shutter draws lit at a desk check |
| [`FU-STAGE-VECTOR-SPEED`](#fu-stage-vector-speed) | Trigger | Stage | `FU-MANUAL-S8-TRAVEL` times a mover's speed channel, or a slowed head drawn arriving early misleads at a desk check |
| [`FU-FX-STAGE-PATH-EDITOR`](#fu-fx-stage-path-editor) | Trigger | Stage | an operator wants to draw a Stage Path's points on the stage rather than type them |
| [`FU-FX-START-PER-PAD`](#fu-fx-start-per-pad) | Trigger | FX | an operator wants one pad or Look to start its FX differently from how they are stored |
| [`FU-SCENERY-MIDI-TARGET`](#fu-scenery-midi-target) | Trigger | Stage | an operator wants a fader or encoder to ride a tab or a flown piece |
| [`FU-SCENERY-DRIVEN-BY`](#fu-scenery-driven-by) | Trigger | Stage | a venue's tabs or flys run on a DMX-controlled track the desk patches |
| [`FU-SCENERY-STAGE-HANDLES`](#fu-scenery-stage-handles) | Trigger | Stage | the Stage popover feels indirect on the rig |
| [`FU-SCENERY-FLY-DEPT`](#fu-scenery-fly-dept) | Trigger | Show | fly cues are called separately from LX |
| [`FU-SENTRY-LAUNCHER-REPORT`](#fu-sentry-launcher-report) | Trigger | Dist | a desk fails before `module()` and nobody can say why |
| [`FU-SENTRY-PROFILING`](#fu-sentry-profiling) | Trigger | Perf | a Stage view or FX compile slowdown that traces and metrics cannot place |
| [`FU-AI-RIG-SAFE`](#fu-ai-rig-safe) | Trigger | AI | an operator asks Claude to make the rig safe, or to strike or douse every lamp |
| [`FU-RESTRIKE-ACROSS-RESTART`](#fu-restrike-across-restart) | Trigger | Rig | a desk restarted inside a lamp's restrike time strikes it too soon |
| [`FU-CUE-BINDING-SWEEP`](#fu-cue-binding-sweep) | Trigger | Cues | an operator finds a dead `FireCue` binding, left by a forced cue delete, confusing |
| [`FU-MOVE-IN-DARK-LOOSE`](#fu-move-in-dark-loose) | Trigger | Cues | an operator needs a loose cue fire to land its dark heads in place |
| [`AP-EDIT-HOLDS-WRITER`](#ap-edit-holds-writer) | Trigger | Cues, database | the soak's show load run again |
| [`AP-SNAP-WRITE-DIRECT`](#ap-snap-write-direct) | Ready | DMX | investigation only: log what the desk was doing when a snap write waits over 20 ms; not a go-ahead to skip the changer pool |
| [`FU-CUE-ROW-TIMING`](#fu-cue-row-timing) | Trigger | Cues | an operator needs one row of a snap cue to fade, set from the Show view |
| [`FU-TRANSITION-OWN-CURVE`](#fu-transition-own-curve) | Trigger | Cues | an operator wants a fade no named curve gives |
| [`FU-TRANSITION-SAVED-SHAPES`](#fu-transition-saved-shapes) | Trigger | Cues | the same lanes are copied into new cues again and again |
| [`FU-TRANSITION-LOOSE-PRESS`](#fu-transition-loose-press) | Trigger | Cues | an operator presses a loose cue and expects its lanes to play |
| [`FU-UPDATE-STAGE-TIMED`](#fu-update-stage-timed) | Trigger | Cues | an operator edits a live cue's timed FX or timed layer and expects *Update stage* to send it |
| [`FU-UPDATE-STAGE-EFFECT-RAMP`](#fu-update-stage-effect-ramp) | Trigger | Cues | an operator sees the base under a running FX jump on *Update stage* rather than fade |
| [`FU-SCALER-FLUSH-ON-STOP`](#fu-scaler-flush-on-stop) | Trigger | State | a grand-master level or blackout moved just before a stop without shutdown hooks (the Windows tray *Quit*, an update, a backend killed after 5 s) comes back as it was before |
| [`FU-TIMELINE-MCP`](#fu-timeline-mcp) | Trigger | AI | an operator asks Claude to make an FX continue across cues |
| [`FU-TIMELINE-BAND-COLLAPSE`](#fu-timeline-band-collapse) | Trigger | FE | a stack whose Timeline is wider than two screens |
| [`FU-TIMELINE-STATE-CROSS-TYPE`](#fu-timeline-state-cross-type) | Trigger | FE | an operator asks to copy a colour from a par to a spot in the Timeline |
| [`FU-LICENCE-TEXTS`](#fu-licence-texts) | Ready | Dist | — |
| [`FU-LICENCE-POM-DRIFT`](#fu-licence-pom-drift) | Ready | Dist | — |
| [`FU-CLOUD-PROTOCOL-PUBLISH`](#fu-cloud-protocol-publish) | Trigger | Dist | a third party builds against the cloud protocol |
| [`FU-CLOUD-DS-PRIMITIVES-ENTRY`](#fu-cloud-ds-primitives-entry) | Trigger | FE | the cloud's portal needs a desk primitive its alias cannot reach, or the alias breaks on a `desk.ref` move |
| [`FU-CLOUD-LINK-SIGNING`](#fu-cloud-link-signing) | Blocked | Dist | the installers are code-signed |
| [`FU-CLOUD-MCP-CHUNKING`](#fu-cloud-mcp-chunking) | Trigger | AI | Claude through the cloud needs an image over about 5 MB, or a result over 8 MiB |
| [`FU-EDIT-ANSWER-DARK-PLAN`](#fu-edit-answer-dark-plan) | Trigger | Perf | an operator sees *Saving … changes* on a healthy desk while editing the Timeline, or a stack passes about 150 cues |
| [`FU-HISTORY-ONE-GESTURE-ONE-UNDO`](#fu-history-one-gesture-one-undo) | Ready | History | — |
| [`FU-HISTORY-EMBEDDED-CHILD-IDS`](#fu-history-embedded-child-ids) | Trigger | History | something names an embedded child (a busk pad, a rig tile, a scenery row) by its integer id across an undo |
| [`FU-HISTORY-MACHINE-LOCAL`](#fu-history-machine-local) | Trigger | History | a desk night asks for an undo of a machine-local setting (a universe's address) |
| [`FU-PROMPT-BOOK-OCR`](#fu-prompt-book-ocr) | Trigger | Prompt Book | a show arrives with a scanned script that needs searching |
| [`FU-SHOW-TIME-PER-CUE`](#fu-show-time-per-cue) | Trigger | Show time | Chris asks for each cue's GO timed against its average |

**Conventions.** Slugs are stable IDs — cite them, don't renumber. When an item lands, replace
its section with a one-line row in [Completed](#completed); the narrative belongs in the commit
message and, if it's durable, in the relevant `docs/*-engineering.md`. New follow-ups go here
rather than in a new doc, but for work held back until after the pantomime run.

---

## Performance

### `FU-EDIT-ANSWER-DARK-PLAN`

**Plan Move in dark for only what a cue edit reaches** · Trigger · found in [`ui-latency-plan.md`](completed/ui-latency-plan.md) sessions 4 and 5, left by session 8, 2026-12-26

A Timeline edit's answer, and another window's read after a cue edit, carry the stack's whole Move in dark plan
(`readStackCues`, `routes/cueStackTimelineCues.kt`). It is the slowest of their reads, now that they run side by side: about 20 ms for
*Sleeping Beauty* Act 1's 63 entries, since `stackMoveInDarkPlan` loads and cooks every cue of the stack. With it a real
save is 1.8 to 2.1× its dry run, against the plan's 1.5×. The edit is already on screen by then, so nobody waits for it; what it
delays is the next change in the queue.

**Then**: keep each cue's cooked content between answers and cook only the cues an edit changed. It has to be dropped
whenever a Look, a palette, a group or the rig changes, since each can move what any cue lights, and a stale plan would name the
wrong heads: a test must hold the kept plan equal to a fresh one after each of those.

### `FU-TMPL-REWARM-BOUND`

**Bound `PaletteRegistry.invalidateAll`'s re-warm** · Trigger: a palette list change visibly
stalls a palette-heavy show · found in sweep item C4's review, 2026-08-26

C4 made `invalidateAll` re-read every requested palette on the calling thread before it publishes
the version bump, so the 50 Hz FX pass never takes that transaction. The reads are unbounded and
synchronous, and HikariCP runs `maximumPoolSize = 1` (SQLite has one writer), so a create / rename
/ delete on a show with many palettes serialises N round trips against the single connection —
ahead of the cook, the tick pass and any concurrent route.

Deliberately left alone at the time: real shows have tens of palettes, the reads are a primary-key
lookup each, and the obvious alternative (hand the re-warm to a background dispatcher) puts the
bump back ahead of the warm cache, which is the ordering bug the review caught in the first place.
If it does bite, the shape that keeps the ordering is a cap plus a log of what was dropped — the
dropped tail then misses on the tick, so the cap is a trade rather than a fix.

Palette groups (2026-09-03) widened the trigger's surface without changing its shape: every
drop on `/palettes` — a reorder, a move into or out of a group — and every group create, rename
and ungroup fires `Fixtures.paletteListChanged()`, which is this re-warm. A drag-heavy tidy-up of a large
library is now the likeliest way to make it visible. The reorder itself is metadata (no recook),
so the cost is only ever the re-warm.

The operator-visible symptom to watch for is in `FU-MANUAL-FX-TEMPLATE-COLOUR` step 4.

---

### `FU-FX-TICKFLOW-UNUSED`

**`MasterClock.tickFlow` emits to nobody** · Ready · backend post-refactor sweep C9, 2026-08-24

`MasterClock` publishes every tick twice: `currentTick` (a `@Volatile` field the `SpeedMasterBank`
samples once per engine pass, so that one pass sees one coherent frame) and `_tickFlow.tryEmit(tick)`
at `MasterClock.kt:204`. Production drives off `onTick` / the wake channel and reads `currentTick`;
the only collectors of `tickFlow` anywhere are in `SpeedMasterBankTest`. A `beatFlow` alongside it
was already removed when the `beatSync` push was retired.

It costs almost nothing — `tryEmit` to zero subscribers returns immediately — so this is hygiene,
not performance. The reason to close it is that a public `SharedFlow` on the clock invites a future
consumer to collect it and silently inherit its drop semantics: `extraBufferCapacity = 1`, so the
stream is strictly increasing but *not* gap-free, which `SpeedMasterBankTest` pins and a new caller
would not expect.

**Fix**: delete it and rewrite those two tests against `currentTick` plus `onTick`, or keep it and
gate the emit on `subscriptionCount`. C9's documentation half is already done —
`docs/fx-engineering.md`'s MasterClock table states the truth today — so whichever way this goes,
that row changes with it.

### `FU-PERF-FXSCRIPT-CACHE-BOUND`

**`FxScriptCompiler`'s process-wide cache is never evicted** · Trigger · backend post-refactor
sweep C10, 2026-08-24

`FxScriptCompiler.cache` is a `ConcurrentHashMap<String, CompiledFxScript>` keyed on FX mode +
script body, deliberately shared for the **process** rather than per `Show`. That sharing is
load-bearing and its KDoc explains why: a `Show` is built per project switch (and, in the test
suite, per test), and a per-instance cache made every one of those re-evaluate all 28 built-in
`.fx.kts` FX — 28 jar loads, 28 classloaders and ~70 ms to arrive at lambdas byte-identical to
the previous `Show`'s.

Nothing evicts from it. Each entry carries a compiled script and its classloader, and *failures* are
cached too — also deliberately, because the common case for a failing compile is a user hitting
"Test" on a broken FX definition repeatedly, and each miss runs the whole Kotlin compiler inside
`runBlocking` on a request thread. So a long FX-authoring session accumulates one entry, with a
classloader, per distinct edit, on a process that is meant to stay up for a show. In normal
operation the key set is small and fixed, which is why this was never scheduled into a sweep wave.

**Fix**: an LRU bound. A plain size cap is not quite enough — evicting the built-ins would undo the
sharing argument above — so either pin the `FxFileLoader` entries or set the bound well above the
built-in count.

**Trigger**: metaspace or classloader count that tracks FX-*editing* activity rather than project size.
Metaspace is the one to watch, not heap.

## Frontend polish

### `FU-FE-FAN-NAMES`

**The client's Fan still says Spread** · Ready · terminology plan session 5, 2026-10-24

The desk's Fan is `FanPlan`, `FanRequest` / `FanResponse`, `FanCurve`, `FanOver` and
`routes/programmerFan.kt`, on `POST /programmer/fan`. The client kept the old word for it: the wire
mirrors in `store/programmerOps.ts` (`SpreadCurve`, `SpreadOver`, `SpreadRequest`, `SpreadBase`,
`SpreadWrite`, `SpreadSkip`, `SpreadResponse`, the `spread` mutation, `useSpreadMutation`),
`lib/spreadFan.ts`'s `SpreadMode` and `SpreadFanPrefs`, `SpreadPanel`'s `SpreadSeed`,
`FanSpreadSeed`, `SpreadRequestBody` and `spreadRequestOf`, and the components and files
`SpreadPanel`, `SpreadPopover`, `SpreadSheet`, `PositionSpreadTool`,
`spreadIntent.ts`, `spreadPlans.ts` and `spreadOver.ts`. Session 5 renamed the wire and left these,
by Chris's call. Rename them to Fan in one change; the glossary's Fan row names
`src:components/editor/SpreadPanel.tsx` and `src:lib/spreadIntent.ts` as its keys, so those move
with the files. The FX spread's shape (*Across the heads*: Each head later by, Segments, Parts,
Wings) is a different thing and keeps its name.

### `FU-FE-REBIND-INPLACE`

**In-place "Rebind" for dead assignments** · Rejected · Cue-authoring Phase 6, deferred
2026-04-22; closed 2026-08-29

The item asked for a Rebind quick-action beside each dead row, opening a picker pre-populated with
the dead assignment's attribute + value, in place of the Remove-and-re-author we shipped. It named
`DeadAssignmentsBanner` / `DeadPresetAssignmentsBanner` as the hosts. Neither exists: the second
never did, and the first rendered nowhere and was deleted with `FS-DEAD-ORPHAN-FILES`
(lighting-react `a23b16c`). Cue and Look authoring have no dead-assignment surface at all today —
the only thing that renders health is `BindingMatrix`, over surface bindings, where "rebind" is
already the whole point of the grid.

Closed rather than restated because there is no host to restate it against. If a dead-row surface
is ever built for cues or Looks, decide Rebind-vs-Remove as part of designing it rather than
inheriting this note.

### `FU-FE-HEALTH-BADGE`

**Shared `<HealthBadge>` for `AssignmentHealth`** · Trigger · a second `AssignmentHealth` renderer,
2026-04-25 (restated by move-in-dark plan session 3: it was filed against a `moveInDark` row-list
editor, which will never exist now the row flag is retired)

`AssignmentHealth` used to render in three places. Two of the three named here never survived:
`DeadPresetAssignmentsBanner.tsx` did not exist, and `DeadAssignmentsBanner.tsx` rendered nowhere
and went with `FS-DEAD-ORPHAN-FILES` (lighting-react `a23b16c`). One live renderer is left —
`BindingMatrix.tsx`, which calls `describeHealth()` from `lib/healthDescriptor.ts` and wraps it in
its own markup.

**Trigger**: a second surface needs it. A shared `<HealthBadge>` over a single call site is pure
indirection; `describeHealth()` is already the shared part.

### `FU-FE-REVISION-REFETCH-DEDUP`

**Shared primitive for "coalesce a high-frequency broadcast, refetch only on real change"** ·
Trigger · frontend sweep `FS-PERF-PROMPTBOOK-FADE-DRILL` review, 2026-08-30

`programmerWsApi.ts`'s `applyProvenance` gates a state refetch on `message.programmerRevision`
moving since the last frame (landed with `FS-PERF-PROVENANCE-REFETCH`) — the third independent
hand-rolled implementation of this problem class. `channelSource.ts` already notes it uses "the
same reasoning as `changedKeys` in `programmerWsApi.ts`" rather than sharing code, and
`debounceMapUpdates` in `channelsApi.ts` is a third, structurally different coalescing scheme for
the same problem. `wsSubscriptionFactory.ts` has generic subscription primitives but nothing for
revision-gated refetch specifically.

**Trigger**: a fourth high-frequency broadcast needs this treatment (a candidate: `cueRunStateChanged`'s
`fadeElapsedMs`, if it ever needs a value refetch rather than just an animation input). The three
existing implementations differ enough in shape (map-diff signatures vs. a monotonic counter vs. a
per-key debounce) that unifying them now, with no fourth caller driving the design, risks losing a
subtlety one of them depends on for no present benefit.

### `FU-FE-REVISION-NAME-CLASH`

**Two same-named "revision" counters in `programmerWsApi.ts` mean different things** · Ready ·
frontend sweep `FS-PERF-PROMPTBOOK-FADE-DRILL` review, 2026-08-30

The wire field `programmerRevision` (server-driven refetch gate, added by
`FS-PERF-PROVENANCE-REFETCH`) and the pre-existing client-side `revision`/`useProgrammerRevision()`
render-notification counter share the word "revision" in the same module but have unrelated
semantics — the client counter increments only when `touched.length > 0`, decoupling it further
from the wire field's meaning. A future maintainer debugging "why didn't the refetch fire" versus
"why didn't this re-render" is likely to conflate the two given the identical name.

Rename one to make the distinction explicit — e.g. `programmerRenderTick` or
`programmerNotifyRevision` for the client-side render counter, leaving `programmerRevision` for
the wire field it mirrors. Pure rename, no behaviour change; pick it up whenever this file is next
touched.

### `FU-SPEED-SURFACE-TAP-LED`

**LED feedback for tempo tap buttons** · Trigger · Speed-master follow-ups (2026-08-14), v1 cut

`BindingTarget.SpeedMasterTap` deliberately gets no LED. Everything `SurfaceFeedbackPublisher`
indexes for LEDs (`Flash`, `Blackout`, `GrandMasterToggle`) reflects a **steady boolean it can
read back**; a tap is momentary with no "on" state, so blink-on-tap needs timer/debounce
machinery that exists nowhere else in that class. The nearest existing shape,
`FlashStateTracker`'s press/release pair, has a release half a tap doesn't.
`SurfaceFeedbackPublisherTest` pins the cut — update that test rather than deleting it.

**Trigger**: an operator taps from hardware and asks why the button doesn't acknowledge, or a
second momentary-with-no-steady-state target appears and the two can share the machinery.

The MIDI surface plan (§8, retired 2026-09-07) notes that its session 4 gave the publisher a
subscription to the programmer's layer state for the record LEDs, which makes a one-beat tap LED a
smaller addition than it was when this was cut. The trigger stands.

### `FU-SPEED-CUSTOM-RATIO`

**Backend accepts any positive follow ratio; the UI offers five** · Trigger · Busking-view plan
session 1 (2026-08-31), D3/§7

`validateSpeedMasterSettings` accepts any positive `followNum`/`followDen` pair, so 3/4 or 2/3
polyrhythms are a UI affordance away — the schema, wire and sweep all already handle them. The
sheet's vocabulary is deliberately the five chips (2× · 1× · ½ · ⅓ · ¼) until someone asks.

**Trigger**: an operator asks for a ratio the chips don't offer.

### `FU-SPEED-SCRIPT-RAW-CLOCK`

**The script API hands out raw `MasterClock`s, bypassing the bank** · Trigger · Busking-view plan
session 1 review, 2026-09-01

`scriptDef.kt`'s `speedMaster(index)` (and the `masterClock` property behind `bpm`) return the
`MasterClock` itself, so a script can call `setBpm` on it directly. That bypasses everything the
bank's write-through provides: no follower sweep (a script retuning master 1 this way leaves
followers at their old derived tempo until the next bank-routed write), no `SPEED_MASTER_FOLLOWER`
refusal (a script can retune a follower and the value silently sticks until master 1 next moves),
and no `Change` emission — neither the persister nor `speedMasters.changed` sees the move, so
every surface shows a stale tempo. A pre-existing seam (the accessor predates follow) that the
follow feature re-exposes; the top-level `setBpm()`/`tapTempo()` are already bank-routed. The fix
shape is `speedMaster(index)` returning a bank-routed facade rather than the clock — a script-API
semantics change that wants its own decision, which is why it was not folded into the session 1
review fixes.

**Trigger**: a script retunes a master by index and an operator reports surfaces showing the wrong
tempo, or a follower failing to track.

### `FU-SPEED-LINK-PUT-STALE-BPM`

**A link PUT's response DTO carries the pre-link stored bpm** · Trigger · Busking-view plan
session 1 review, 2026-09-01

A `PUT /speed-masters/{mid}` that links a follower (sets `followNum`/`followDen`) responds with a
DTO whose `bpm` is still the stored pre-link value next to the ratio it just accepted — internally
contradictory until the bank's sweep derives m1 × num/den and the persister's debounced flush
writes it through. `speedMasters.state` / `speedMasters.changed` correct it immediately, so a
client consuming the WS stream (as ours does) never shows the contradiction. Left alone in the
session 1 review because a route-side fix means the route re-deriving the tempo the bank already
owns — duplication for a transient the socket already repairs.

**Trigger**: a client renders the link response body without also consuming `speedMasters.state`,
and the contradiction is visible for long enough to matter.

### `FU-SPEED-RATEMASTER-STATEFUL`

**Rate masters are inert for STATEFUL wall-clock FX** · Trigger · Speed-master follow-ups,
2026-08-14

The rate master scales `accumulatedScaledMs`, which reaches an FX as its *phase*. STATEFUL
FX are driven by `deltaMs` and mostly ignore phase — both shipped wall-clock FX
(`CandleFlicker`, `FluorescentFlicker`) do — so assigning them a rate master is legal, persisted,
and silent.

The UI deliberately does **not** gate the picker on `fxMode`: `calculateWallClockPhase` runs
for every wall-clock FX, so a user `.fx.kts` that is STATEFUL *and* reads `phase` scales
correctly, and gating would hide a working control. Making it apply to `deltaMs` too would change
what `deltaMs` means for every stateful FX — a bigger decision than it looks.

**Trigger**: someone writes a stateful wall-clock FX and expects a rate master to speed it up.

### `FU-SPEED-PER-ATTRIBUTE`

**One FX driving several attributes, each on its own master** · Trigger · Programmer redesign §3.6,
promoted 2026-08-14; widened by terminology plan session 3 (§9), 2026-10-23

`FxInstance.speedMasterUuid` is per *instance*, which already gives per-attribute speeds — a
position wave on master 2 and a dimmer chase on master 1 are simply two instances. An instance
drives one attribute: one `FxTarget`, one output. MagicQ's waveform FX drives every attribute it
holds, and MA3 assigns masters per attribute *inside* one phaser.

The composite mode was the only gesture at this, and it never got there: a composite computed
several outputs from one phase and applied the one its `outputType` named (sweep item A4), so
Lightning Strike's colour half was computed and discarded. The terminology plan removed the mode
(D27); Lightning Strike is an Intensity FX with the same output.

The shape, if it is wanted: an FX that outputs a map again, secondary targets on `FxInstance` and an
authoring surface that can name each attribute; then, for tempos, a phase per attribute rather than
one for the instance.

**Trigger**: an operator wants one FX to drive two attributes and can't express it as two FX.

---

## FX

### `FU-FX-WIDTH-SOFTNESS`

**One Width and one Softness across FX** · Trigger · effects plan session 1 (§10), 2026-10-15

Every desk surveyed (`completed/effects-design/survey.md`) has a *width* (how much of the cycle is on) and a
*softness* (how hard the edges are) that read the same on every waveform. Ours are each FX's own
parameter under its own name — Wave's `width` (Square) and `attack` / `hold` (Pulse), which since the
fx-settings plan's session 2 stand for Square Wave's `dutyCycle`, Dimmer Strobe's `onRatio` and Pulse's
`attackRatio` / `holdRatio`, Colour Strobe's `width` (its `onRatio` until session 3) and Colour Cycle's
`fade` (its `fadeRatio`) — and the editor labels them as such (*Width*, *Attack*, *Hold*, *Fade*). Amount (D2) and direction (D5) became fields of every FX in session 1; width and softness
did not, because each built-in means something slightly different by them and a common field would
change what a stored FX plays (P6).

The shape if it is wanted: a declared parameter role in the `.fx.kts` frontmatter (`role: width`,
`role: softness`) that the editor reads to put one *Width* and one *Softness* control on every FX
that declares it, still writing the FX's own parameter — no new stored field, no `formatVersion`.

**Trigger**: an operator looks for one Width or Softness control across FX and finds a
differently named parameter on each.

---

### `FU-FX-AMPLITUDE`

**An FX's swing, scaled about its centre** · Trigger · terminology plan session 2 (§9), 2026-10-23

Amount (terminology plan D2, the old Size) is a mix, not an amplitude: the weight
`out = before + (blended − before) × w` is clamped to `[0, 1]` (`FxInstance.weight`), and every write
boundary refuses an amount above 1 (`FxSpecCoercion.Strict.amountProblem`). MagicQ's Size goes to
800 % and Eos's to 2000 % per instance, which makes an FX bigger than it was written — a wider circle,
a deeper sine — rather than weighing it over what is underneath.

Letting Amount pass 1 would extrapolate past the FX (`before + 2 × (blended − before)`): a Replace
dimmer at 200 % overshoots its own high and clamps at 255. The honest version is a second control
beside Amount that scales the FX's swing about its own centre, per FX kind (a circle's radius, a
sine's depth, a sweep's range), stored as its own field. It absorbs `FU-FX-SIZE-OVER-100`.

**Trigger**: an operator wants an FX bigger than it was written, and its own parameters (a radius, a
range) are not how they want to reach it.

---

### `FU-FX-COUNT-BY-ONE-FIELD`

**One stored field for *Count by*** · Trigger · beats-everywhere plan session 2, 2026-12-05

*Count by* is one control over two stored fields: `cycleUnit` (`STEP` / `CYCLE`) on a step FX and
`timing` (`HEAD` / `CYCLE`) on an FX over heads, with `STEP` beside `HEAD` refused at every write
boundary (`docs/fx-engineering.md` §"Timing"). Two fields kept the session free of a format bump. The
other shape is one field, `cycleUnit` with `STEP` / `HEAD` / `CYCLE`, which `timing` folds into: a sync
`formatVersion` bump and a migration of every stored `timing: HEAD`.

**Trigger**: a third thing to count an FX's cycle by is wanted, and a second pair of fields with a
refusal between them would be the price.

---

### `FU-FX-PREVIEW-SHARED-CHANNELS`

**The FX sampler folds each attribute alone** · Trigger · FX editor plan session 1a, 2026-10-23

`fx/FxSampler.kt` folds a head's FX per attribute name. Some attributes share channels: a colour FX
writes a head's bundled W, A and UV, which a `white`, `amber` or `uv` FX also writes, and a `pan` or
`tilt` FX writes a channel of `position`. The compose pass resets both keys and applies every FX in
one apply order, so on stage the later FX decides the shared channel; the sampler shows each
attribute as if the other did not exist. No built-in pairing does this by default, and
`FxSamplerParityTest` covers no such case.

The shape: fold the attributes that share a channel together — a colour row's W, A and UV planes
with the slider rows of those emitters, `position` with `pan` and `tilt` — in one apply order, and
add a parity case for each pairing.

**Trigger**: an FX graph disagrees with the rig where two attributes share a channel.

---

### `FU-PROG-SHARED-CHANNEL-RELEASE`

**A pan or tilt key's fallback never reads `position`** · Trigger · reload tilt fix, 2026-10-31

A mover's pan channel is driven by two keys, `pan` and `position` (tilt likewise), and
`CascadePublisher.publishCascadeForKeys` repaints each key on its own from
`LayerResolver.fallbackFor`. A `pan` key's fallback reads only a cue's or the programmer's `pan`
(`SliderTarget.composeProgrammerOver`), never their `position`, and `PositionTarget`'s reads only
`position` and the sideband; the two bases differ too (`SliderTarget` 0, `PositionTarget` 128/128).
So a publish that includes the slider key without its `position` partner writes the base over what
`position` composes. `ProgrammerWriter.clearAll`, `releaseFixtures`, `clearEntries` and `setBlind` all
do: a cue holding `position` with a raw pan write in the sideband, then Clear All, publishes `pan`
(the sideband's covering key) alone and sends pan to 0. Within the programmer, a newer `pan` entry
loses to an older `position` one wherever both are published, whatever their recency.

`Show.resume` works round it for a reload (tiers, then each channel nothing holds through its
covering key alone). The shape for the rest: make a position-axis slider's fallback read the cue's
and the programmer's `position` (recency deciding within the programmer), in `fallbackFor` or the
targets' `composeProgrammerOver`, which is on the FX tick's path, so with a perf check.

**Trigger**: a Clear, Release or Blind toggle drops a mover's pan or tilt under a cue's `position`.

---

### `FU-FX-STAGE-SCRUB`

**The Stage view draws the FX graph's moment** · Trigger · FX editor plan session 5, 2026-10-25

The FX editor's graph (`frontend/src/components/fxEditor/FxGraph.tsx`) draws what each head will do
over a window and runs a playhead across it, but the Stage view draws only what the desk sends, so
nothing shows the rig at a moment the operator points at. Hovering or pausing the graph changes
nothing on stage (plan §8).

The shape: a per-window vis source that lays the preview's samples at the hovered or paused moment
over the Stage view's channel source, drawn and never sent, the way Next GO is a preview source
(`frontend/docs/stage-vis-engineering.md` §"The vis source"). The samples are per attribute, so the source maps them
onto channels through the rig's own descriptors.

**Trigger**: an operator scrubs the FX graph and looks at the stage.

---

### `FU-FX-PREVIEW-FADES`

**Draw a cue's fade under the FX graph** · Trigger · FX editor plan session 5, 2026-10-25

`fx/FxSampler.kt` reads what is underneath once per head and attribute and holds it across the
window, and it draws every FX's envelope as 1, so a cue's crossfade, a press's grow and Blind's
release are not in the graph (plan §8; `docs/fx-engineering.md` §"Previewing an FX"). Across a GO
the graph shows the stage before the GO until the next re-ask.

The shape: sample `LayerResolver.fallbackFor` along the running fade, and the envelope's ramp
(`fx/FxEnvelope.kt`) per FX, both pure in the clock; the answer's `underneath` becomes a series
rather than one sample, and the graph draws it as a line.

**Trigger**: an operator reads the FX graph across a GO.

---

### `FU-FX-LINKED-TIMING`

**Match as a stored link** · Trigger · FX editor plan session 6, 2026-10-25

The FX editor's *Same as…* menus (FX editor plan D13; `frontend/src/components/fx/FxFields.tsx`'s
`SameAs`) copy another FX's cycle, or its Order, Spread, Wings, Segments and Parts, once through
`updateFx`. Nothing records that the two were matched, so changing the source afterwards leaves the
copy where it was, and lining them up again is a second Match (plan §8, Q12).

The shape: a link stored on the FX homes that carry timing and spread — the copy naming its source by
uuid and which fields it follows — applied by the desk on every write to the source, so a cue's FX,
a Look's and a Local FX follow the same way; a sync `formatVersion` for the new field, and a mark on
the inspector's fields saying what follows what.

**Trigger**: an operator matches the same pair again after changing one.

---

### `FU-FX-STEP-WIDTH`

**A Width for each step of Palette Steps and Colour Cycle** · Trigger · terminology plan session 3 (§9),
2026-10-23

Palette Steps and Colour Cycle give every entry an equal share of the cycle (`stepsAt` in
`fx/StepList.kt`, Colour Cycle through `stepIndex`), with one `fadeRatio` across them. MagicQ's Width
on its 2col, 3col and 4col FX lets one step hold longer than the rest.

The shape: a per-entry weight in the step list's grammar (`pal:{uuid}*2`, `#ff0000*2`), read by both
FX as the share of the cycle that entry holds.

**Trigger**: an operator asks for an uneven step — one colour or palette held longer than the others.

---

### `FU-FX-LIBRARY-GAPS`

**MagicQ's square, diamond and TiltDim** · Trigger · terminology plan session 3 (§9), 2026-10-23

The terminology survey matched MagicQ's waveform library against lighting7's built-ins. Three of its
shapes have no FX here: *square* (a position square), *diamond* (a position diamond) and *TiltDim*
(tilt and dimmer moving together, a two-attribute FX — see `FU-SPEED-PER-ATTRIBUTE`).

The shape: square and diamond are two more of Path's shapes beside Circle and Figure 8 (fx-settings plan D2); TiltDim needs one FX to
drive two attributes first.

**Trigger**: an operator reaches for one of the three.

---

### `FU-FX-FLICKER-REPEATS`

**Flicker, Colour Flicker and Random Position repeat every cycle** · Trigger · terminology plan
session 3 (§9), 2026-10-23

The three are phase-based: their randomness is a function of the phase, so each cycle is the same as
the last. On a short cycle that reads as random; on a long one an operator can see it repeat. Candle
Flicker and Fluorescent Flicker are stateful and do not.

The shape: say so in the three descriptions, or make them stateful as Candle Flicker is.

**Trigger**: someone sees the repeat on a long cycle.

---

### `FU-FX-KEYSTACK-STACK-SIZE`

**The stack's FX amount in `programmer.keyStack`** · Trigger · effects plan session 5 (D10), 2026-10-17

A cue FX's weight is `amount × envelope × stackAmount` (`FxEngine.weightOf`), and the tick and
provenance read all three. `programmer.keyStack`'s FX layers (`ProvenanceService`) still report
the instance's own amount and name `FxInstance.cueStackId`, the stack of the cue's **first** hold — so
under a stack at 50 %, or a cue held by two stacks, the layer stack reads a weight and a stack that
are not the ones on stage. What reaches the stage is right; only the reading is off.

The fix is two fields on a keyStack FX layer: the weighing stack (`weighingStackOf`) and its
amount, drawn beside the FX's own amount by `LayerStack`.

**Trigger**: an operator reads an attribute's stack while a stack is below full, or a shared cue is
live, and is misled by it.

---

### `FU-FX-PRESS-FADE-CLIENT`

**The press doors' programmer fade, from the client** · Ready · effects plan session 4 (D13), 2026-10-16

Session 4 taught the desk to grow a press's FX from nothing and shrink a release's over the
programmer fade: `/palettes/{id}/toggle` and `/looks/{id}/toggle` take an optional `fadeMs`, which
`ProgrammerLayerStack.toggle` hands its recook (values and FX alike). The client does not send it yet —
`togglePalette` and `toggleLook` in `frontend/src/store/` send no fade, so a press still lands as it
always has: each row's own fade on, a snap off, FX at once. Release, Clear and Blind already fade FX,
since the client sends their fade. A busk pad's press took `fadeMs` too until hall-notes session 6 made
it a pad hold, which snaps as a cue pad's loose hold does.

To pick up: send `getProgrammerFadeMs()` (`lib/programmerFade.ts`) on the two mutations, as
`useRelease` does. Decide first whether a non-zero programmer fade should also override a Look row's
own fade on the way on — the desk's rule today when `fadeMs > 0` (`recook`'s "a caller-supplied fade
covers every key") — or whether the client should send it only for FX records.

---

### `FU-FX-VALUE-FADE-UNDER-EFFECT`

**A programmer value fading under a fading FX** · Trigger · effects plan session 4 (D13), 2026-10-16

A key an FX covers never fades: the tick's reset pass writes the layer below there every pass
with no fade (`FxEngine.resetOne` → `LayerResolver.fallbackFor`), and the programmer's values fade
only as a controller ramp, which that write overrides. A cue's rows escape this because their fade is
a weight inside `fallbackFor`. So when one programmer gesture both moves a value and fades the FX
over it — a Release, Clear, a press or leaving Blind at a fade — one half would snap. Chris chose to
split by what is under the FX (`FxEngine.releaseFx`): an FX over a value the gesture
moves lands or goes at once and the value ramps; the rest fade.

To do both, the programmer's own release and arrival would need a weight inside `fallbackFor`, as the
cue layer has, so the reset pass reads a value part-way through its fade.

**Trigger**: an operator wants a busked FX and the value under it to fade out (or in) together on
one gesture.

---

### `FU-STAGE-SPLIT-POOL`

**A split wheel's pool in two halves** · Trigger · wheel-colour-chase plan session 3 (D9), 2026-11-24

The wheel-colour-chase plan's D9 asked the 3D view to draw a split wheel's pool in two halves. Session 3
draws the beam, the lens and the pool as the two slots' mix by share (`lib/colourBands.ts`'s
`settingSplitAt`), and the 2D chip in two halves. Two halves on a surface need a second colour and a
split axis per light in the light table (`stage3d/scene/lightTable.ts`), whose six texels are full (its
side texture, `uLightExtra`, has `.yzw` free for the colour), and
the surface shader and its JS twin changed together — work out of proportion to the session. The split
axis is the wheel's rotation in the head's frame; the gobo frame already carries a basis to put it in.

**Trigger**: an operator finds a split wheel's pool, drawn as the two slots' mix, misreads the beam.

---

### `FU-FX-RAINBOW-WHEEL-SCROLL`

**A non-stepping colour FX on a colour wheel** · Trigger · wheel-colour-chase plan D10, 2026-11-24

A colour chase reaches a colour-wheel head only when it steps (Colour Cycle, Palette Steps;
`ColourTarget.wheels`), landing each step on a slot. Rainbow Cycle, Colour Flicker and Colour Strobe
answer a colour each frame, which a wheel can only take by snapping at the frame rate, so they leave a
wheel alone. What a wheel can do instead is run its own scroll band (the MAC 250's `SCROLL_CW`, the
Beam Ring's rotation), which wants a mapping from an FX's speed to the band's.

**Trigger**: an operator wants Rainbow Cycle, or another colour FX that does not step, on a
colour-wheel head.

---

### `FU-FX-BEAM-ANY-SLIDER`

**A level FX on any beam slider** · Trigger · effects plan session 6 (§9, §10), 2026-10-16

The picker offers an FX where a head has an attribute the FX declares (`compatibleFxFor`),
every level built-in declares `[dimmer, uv]`, and each beam built-in declares one beam attribute
(`fx-engineering.md` §"Beam FX"). So zoom, iris, frost and focus each have an FX of their own,
and every other slider — prism, a fixture's own speed channel — has none on offer, though the engine
drives any slider name (`FxTargetFactory.resolve`) and REST, a cue and the AI can already put Sine Wave
on one. Offering the level FX on beam sliders was declined (effects plan D6) for named beam
built-ins.

The shape, if it fires: either another built-in for the attribute asked for, the D6 way, or the level
built-ins declaring the `slider` sentinel (`fxTargetAttributes.ts`), which offers them on every extra
slider and puts the *On* row in the picker.

**Trigger**: an operator wants to breathe prism or a fixture's own speed channel.

---

## Busk

### `FU-BUSK-MOMENTARY`

**Every busk pad is a toggle; there is no flash gesture** · Trigger · Busking-view plan
session 3 (2026-09-01), §7

A press latches: a palette pad applies or releases, a Look pad adds or removes a layer, a cue pad
applies or stops its cue, a target pad selects or deselects. Real desks also have *momentary* pads — the value holds while the button
is held and drops on release — which is how a busking operator punches a blinder on a downbeat
without a second press to find. Doing it means a press/release pair rather than a click.

Smaller than it was written. The FX and attribute pads it also named were removed when the busk
view was cut back to the library pads its design draws (see the busking-view plan's §4 note), so
"what does release mean for an FX *instance* as opposed to a programmer value" is no longer part
of the question — every pad left is a toggle of *something*, a layer for a palette or Look and the
cue itself, through `CueStackManager`, for a cue. And the three duplicated long-press
implementations it wanted unifying first are now one shared hook,
`frontend/src/hooks/useLongPress.ts`, which is where a `onPressStart`/`onPressEnd` pair would
be added.

**Trigger**: an operator asks to flash a pad rather than latch it, or a second surface wants the
same gesture and the press-handling can be shared.

---

### `FU-BUSK-PAD-FACE`

**A pad has no label or colour of its own** · Trigger · Busk-surface MCP plan (2026-12-05), D5

A pad's face is its record's: `BuskPadDto` embeds the record's DTO and the busk view draws that. A label
or colour per pad is a schema change (a portable column on `busk_pads`, its sync DTO and the round trip),
a busk-view change, and `set_busk_pads` fields.

**Trigger**: an operator asks to label or colour a pad apart from its record.

---

### `FU-SURFACE-VENUE-BINDINGS`

**A show on a venue does not inherit the venue's surface map** · Trigger · Busk-surface MCP plan (2026-12-05), D7

Bindings are per project and name records by uuid. A venue may hold its own, for its own records, but a
show on it reads only its own rows. Inheriting would need `resolve` to read the pinned version's rows
beneath the show's, and the Surfaces view to say which a binding is.

**Trigger**: a show on a venue should inherit the venue's surface map.

---

### `FU-BUSK-PAD-SIZE`

**A pad is one size, and a bank's height is whatever its pads make it** · Trigger · Busk-layout
plan (2026-09-04), §7

A column carries a width share in twelfths and a bank carries a flow (wrap or one-per-line); there
is nothing else. No pad size, no bank height, no per-pad emphasis. That is deliberate — the design
took MagicQ's fixed grid over QLC+'s free canvas precisely because free positioning is fiddly on a
touch surface and never survives a narrower screen, and every extra dimension is one more thing that
does not survive it either.

If a page genuinely needs more density, the cheap move is a per-bank pad scale (one enum, applied to
the bank's grid) rather than a per-pad size, because a bank is already the unit that owns layout.

**Trigger**: a page needs more density than width and flow give.

---

### `FU-STATE-PROJECT-SCOPED`

**Three transient states each hand-wire their own clear-on-project-switch** · Trigger · Multi-screen
S3 (2026-09-16), review finding 19

`deskSelection.clear()`, `buskPageState.clear()` and `handState.drop()` are three separate lines in
`State`'s `projectChangedFlow` collector. Forgetting one means a record id from the previous project
stays addressable — the cross-project leak the `buskPageState.clear()` comment already warns about.
A one-method `ProjectScopedState { fun clearForProjectSwitch() }` that the collector iterates would
make the omission impossible.

Leave the `reconcile` / `prune` half hand-wired: those fire on genuinely different signals (a patch
reload, a layout change, three record lists), and a registry pretending they are one would be worse
than the repetition.

**Not done when the hand landed**: it would change `DeskSelection` and `BuskPageState`, two classes
that session did not otherwise touch, to buy nothing for the three that exist today.

**Trigger**: a fourth project-scoped transient state, or the first time one is added without its
clear. **Fired 2026-10-01** (stage-view plan session 9): the desk's **arm** drops on a project switch
too. It is the scenery service's shape rather than a clear — `effectsService.attach(show)` in the same
collector re-binds to the new show, which disarms and cancels what the old show scheduled — so it did
not add a fifth bare clear line, but it is a fourth thing that collector must remember. Promoted to
Ready rather than built in that session, which touched none of the three classes the interface would
change; a `ProjectScopedState` should take the two `attach` services as well as the three clears.
Venue-visit S6 (2026-10-15) added a third, `rigSafety.attach(show)` — a bulk run and *Ready to switch
off* go with the show, *Undo*'s memory is kept per project — again in the collector beside the other
two, for the same reason.

### `FU-DTO-RECORD-SUMMARY`

**`state/` imports three `routes/` DTOs, and the hand freezes their library-only fields** · Trigger ·
Multi-screen S3 (2026-09-16), review finding 20

`HandState.Held` embeds `PaletteDto` / `LookDto` / `BuskCueDto` from `routes/`, where
`DeskSelection` takes its wire type from `models/` (`CueTargetDto`) precisely so both layers can
have it. The embedding itself is settled — the plan requires the frame to carry the record's own
summary so every window draws the ghost without a lookup — but the *package* is not, and the
inversion has a nameable cost: those DTOs carry `family` and `buskPageCount`, computed at pick-up and
then held frozen in every window's chip for up to five minutes, and anything added to them for the
library view is silently added to what the hand retains and rebroadcasts.

The freeze is intended (a pad's face is frozen between reads too, and `padFace.ts` says why), so this
is about the boundary, not the behaviour: moving those DTOs — or a narrower `RecordSummaryDto` — into
`models/` would make "what may a `state/` class hold" enforceable by package rather than by whoever
reviews the next one.

**Trigger**: a second `state/` class needs a record summary, or a field added for the library view
turns up somewhere it should not.

### `FU-BUSK-EDIT-CONCURRENCY`

**Every edit gesture writes the whole page immediately, so a half-built page is live for a second
operator** · Trigger · Busk-layout plan (2026-09-04), §8

Editing saves per gesture (D8), with *Done* only leaving the mode — the same posture as every other
editor on the desk, and the reason there is no Save button to forget. The cost is that a second desk
watching `busk.layoutChanged` sees each intermediate state: a bank dragged out of one column and not
yet dropped in another is a page with a missing bank, briefly, on someone else's screen.

Accepted because the alternative is worse for one operator: holding edits until *Done* means a
Discard button, an unsaved-changes prompt, and a client-side document that can diverge from the
server's. Nothing here corrupts — the whole-page write is last-writer-wins on a page, and the route
refuses an inconsistent document outright — so the failure mode is confusion, not loss.

**Placement from outside the busk view does not widen this** (session 4): *Add to busk page* goes
through `POST /busk/banks/{bankId}/pads`, which appends server-side against a bank id, rather than
re-`PUT`ing a whole page document a cue properties pane was holding. That was the deciding argument
for the route — a read-modify-write from four surfaces that never show the page would have made a
stale document the *normal* case rather than the racing one.

**Trigger**: two desks edit one busk page at once.

---

### `FU-SURFACE-SUBSELECT-LED`

**No LED for `SelectionCells`** · Trigger · Busk-further plan §3.6, 2026-09-17

A sub-selection is a *rewrite* of the selection's targets, not a state the desk keeps: after *Odd*
the desk holds the odd elements and nothing that says they were arrived at by *Odd*. So a
`SelectionCells(ODD)` button has no fact to light from, and none of the five window and
sub-selection targets carries an LED. Lighting one would need the desk to remember the last mode
applied and clear it on every other write, which is a second fact about the selection for a
button's sake.

**Trigger**: an operator asks which sub-selection is standing.

### `FU-OSC-LEARN`

**Learnable OSC addresses, and feedback to a learned sender** · Trigger · OSC plan session 3
(2026-11-08), split off by Chris: no such sender is in use yet

The fixed `/lighting7/` set (OSC plan D1) needs the sender to type the desk's address. A sender whose
addresses are its own (TouchOSC, a lighting app's layout) needs the desk to learn them instead, and
then to send its faders and LEDs back. What it takes, as the plan scoped it:

- **Learn (D1):** an `osc` device type whose controls are its bindings' addresses, outside
  `/lighting7/`. Every profile in `midi/devices/` declares its controls statically, so this is the
  first whose controls are dynamic, which `ControlSurfaceDevice` and `ControlSurfaceRegistry` must
  allow. An address with a float argument is continuous and one without a button, a float at 0 a
  release. OSC hands the router a resolved input through a public entry, skipping `matchEvent`.
  `MidiLearnSessionManager` captures the next address from an allowed sender. A binding on an
  address under `/lighting7/`, one longer than `control_id`'s 100 characters, or to a target D6
  excludes is refused at bind time. Learned bindings are ordinary `control_surface_bindings` rows,
  `Portable` as today.
- **Feedback (D14):** `osc/OscController.kt` sends fader positions and LEDs to a bound sender's
  address and port, fed by `SurfaceFeedbackPublisher`, through the reply queues session 3 built
  (`osc/OscReplies.kt`), so a sender that stops reading still holds up nobody.
- **Tests:** Learn over OSC, the bind-time refusals, feedback against a loopback receiver.
- **Operator check:** a TouchOSC fader learned onto a group dimmer moves the rig and follows it back.

**Trigger**: a sender whose addresses can't be set is in use.

### `FU-MIDI-RING-STYLE-MIXED`

**`FAN` and `PAN` encoder rings have no mixed-state rendering of their own** · Trigger · MIDI
surface plan (2026-09-07), §8

D10 drives an encoder's ring to its **off** state on a mixed selection, and
`SurfaceFeedbackPublisher.ringOffValue(style)` answers `0` for every `EncoderRingStyle` that has a
ring — `SINGLE_DOT`, `FAN` and `PAN` alike. The X-Touch Compact is `SINGLE_DOT`, so that is the only
style ever confirmed on hardware (the plan's §9 check 3) and the only one the surfaces panel draws:
its encoder cell is a 13-dot single-dot ring. Whether the same byte reads as "off" on a `FAN` or
`PAN` ring, or as a definite position, is a question only that hardware can answer, and the client
has no drawing for either style. The `surfaceControls` stream's `ring: off` is the truth the view
reads either way, so the screen cannot be wrong about it — only the hardware can.

**Trigger**: a second profile declares an encoder with a `FAN` or `PAN` ring. Then: a per-style off
value in `ringOffValue`, an encoder cell that draws that style, and check 3 repeated on the new
hardware.

---

### `FU-AI-SET-SELECTION`

**The AI can read the desk selection but has no tool to move it** · Trigger · MIDI surface plan
(2026-09-07), §8

`get_current_state` reports `selection` (the desk's shared selection, what a selection-relative
surface control acts on), but there is no `set_selection` tool: the model passes explicit targets
to every press and apply tool, which is correct and stays so. A tool would only matter for a
conversation that talks about the selection as a thing — "select the movers, then …" — and none
has yet. When one does, it is one tool over `DeskSelection.set` with the `selection.*` family's
existing semantics: a group and its members are two spellings of one selection, and a target that
no longer resolves is dropped.

**Trigger**: a conversation asks the AI to select fixtures by name rather than to act on them.

---

### `FU-BUSK-RIG-PLOT`

**Arrange the rig by stage position** · Trigger · Busk-further plan §8, 2026-09-17

The rig is rows of tiles (busk-further plan D2), and *Arrange: Plot* is the design's second
arrangement: tiles placed from each patch's `stageX` / `stageY` so the band reads as the stage
does. Declined for the plan because a coordinate system nothing else reads is a second model (the
busk layout's D2, verbatim), and — *session 8 amendment* — **the segment itself is not drawn**
either: a disabled segment reads as a control that is merely off, so nothing in the rig's edit
mode hints at Plot. If it lands, it is a *view* of the rig — a render mode over the same rows, the
way the Stage view renders the same patches — never a stored position on a tile.

**Trigger**: a rig big enough that rows stop reading as the stage.

### `FU-BUSK-TARGET-PAD`

**A selection on a busk pad** · Trigger · Busk-further plan §8, D17, 2026-09-17

A fourth pad kind beside palette, Look and cue: a saved target set, pressed to select. On the
Ideas board, out of scope by D17. It would need a fourth arm on `busk_pads`' exactly-one CHECK, a
`selection.set` on press instead of a `toggle` on the layer stack, and a face with no swatch. Note
the rig's group tiles already cover most of the want; this is for a set that is not a group.

**Trigger**: an operator wants a selection on a pad among the palettes.

### `FU-BUSK-SPECIAL-PAD`

**Clear, Locate and Blind as pads** · Trigger · Busk-further plan §8, D17, 2026-09-17

Desk verbs on the page: a pad that clears the programmer, locates the selection or flips Blind.
On the Ideas board, out of scope by D17. Each has a MIDI target already (`ClearSelection`,
`LocateSelection`; Blind through `programmer.setBlind`), so the pad is the screen door onto the
same action — a `kind = SPECIAL` with a verb, no record and nothing to sweep.

**Trigger**: an operator asks for Clear, Locate or Blind on the page.

### `FU-BUSK-RIG-GROUP-ID`

**The rig read embeds no group id** · Ready · Busk-further plan §3.2 session 3 amendment, 2026-09-17

`GET /busk/rig` embeds `GroupSummaryDto` on a group tile, and that DTO carries no `id`; the PUT
names every group tile by `groupId`, a kept tile as much as a new one. The client resolves the id
through `FixturePatchDto.groups[].id` — the one place the desk publishes one — so a group with no
patched member cannot be placed on the rig, and the Rig tab offers it as an unplaceable row saying
so (`lighting-react` `e7b540a8`, `rigIdsFromPatches` / `RigRequestError`). The fix is one field:
`id` on `GroupSummaryDto` (every list that embeds it gains it for free), or `groupId` on
`BuskRigTileDto`; the client's `toRigRequest` then reads it ahead of the patch-list map and the
refusal arm goes.

### `FU-HAND-GROUP-KIND`

**The hand cannot hold a group or fixture** · Ready · Busk-further plan §5 session 3 amendment, 2026-09-17

`hand.pickUp {kind, id}` takes a `BuskPadKind` and `HandState.Held` requires a palette, Look or
cue summary, so a rig row — which is made of groups, fixtures and elements — is a hand target
(`lib/handTargets.ts`'s `rig-row`, `e7b540a8`) that nothing held can land on. The strip is
mounted on every row in edit mode and wired to the rig PUT and `hand.drop`; it never lights. To
land it: a `GROUP` / `FIXTURE` kind on the hand with `GroupSummaryDto` / the rig's patch DTO as
the embedded summary, `resolves` and `reconcile` arms for the two lists, a pick-up door on the
Rig tab's rows and the `/groups` and `/fixtures` rows, then `canHandLand(…, 'rig-row')` and
`RigBand.rigRecordOf` on the client. The frame shape does not otherwise change.

### `FU-BUSK-TILE-LEVEL-DRAG`

**Hold a rig tile to drag its level** · Trigger · Busk-further plan §8, D17, 2026-09-17

A press-and-hold on a rig tile that turns into a vertical drag setting the tile's dimmer — the
gesture every touch desk has for a quick level without leaving the page. Out of scope by D17. It
is a client gesture over `programmer.set` and needs the hold/drag disambiguation the pads'
`FU-BUSK-MOMENTARY` also needs, so the two should land on one gesture recogniser.

**Trigger**: an operator reaches for a tile to set a level.

### `FU-BUSK-SAVE-AS-GROUP`

**Save the selection as a group from the band** · Trigger · Busk-further plan §8, D17, 2026-09-17

*Save as group…* on the rig band: the desk selection, in rig order, as a new `fixture_groups` row.
Out of scope by D17. The route exists (`POST /patch-groups`); the work is the sheet, and a rule for
a selection holding elements (a group holds patches, so elements would have to widen to their parents —
`SubselectMode.ALL`'s rule).

**Trigger**: a selection is rebuilt by hand a third time.

### `FU-SURFACE-IMMERSIVE-SET`

**No MIDI target for a window's immersive fact** · Trigger · Busk-chrome plan §8, 2026-09-21

`desk.immersive` (busk-chrome plan D7) is per window and client-side: the `ShowHeader` glyph, ⌘K,
the Screens sheet's Chrome segment and `?immersive=on` at boot all set it without lighting7. An
`ImmersiveSet(windowName, on)` target would be `BuskFocusSet`'s twin — addressed by registry name,
judged by window health, delivered as `windows.viewOptions {immersive}` under whichever live view
the window is on (D9: nothing new on the wire). Not built; the Screens sheet and ⌘K reach it.

**Trigger**: a desk button should expand a named window over the app.

### `FU-BUSK-SUMMARY-SPLIT`

**The selection summary is drawn only in Pads** · Trigger · Busk-chrome plan §8, D13, 2026-09-21

D13 dropped the summary from Split and Rig on the reasoning that the lit tiles say it; with the
rows scrolled out of view in Split they do not. If it turns out to be missed, the fold strip's head
count is the first place to look and the pad row's gap the second — not a third row on the band.

**Trigger**: the selection summary is missed in Split with the rows scrolled out of view.

### `FU-SELECTION-NAMED`

**Named selections for a second operator** · Trigger · Desk-follow plan D10, 2026-09-23

Today a window follows the one desk selection or holds its own (`lib/deskFollow.ts`). Every surveyed
console separates selections by *identity* — Eos User ID, grandMA3 user profile, Titan user — so
two devices on one identity share a selection. Here that would be a selection map on the desk keyed
by name (*Desk | B | This window*), `windows.follow` becoming "join selection X", and a MIDI device
choosing one too. Nothing in the desk-follow plan blocks it.

**Trigger**: a second operator works the desk from their own screen.

### `FU-SURFACE-SELECTION-FOLLOW-SET`

**No MIDI target for a window's selection follow** · Trigger · Desk-follow plan D10, 2026-09-23

`SelectionFollowSet(windowName, on)` would be `BuskFocusSet`'s twin: addressed by registry name,
judged by window health, delivered as `windows.follow` to every row of that name — and refused by a
window whose focus forces following (plan D2). Not built: the Screens sheet on another window covers
the touch-only case.

**Trigger**: a desk button should take a named window off the desk selection, or put it back.

### `FU-SURFACE-SCRIBBLE-COLOUR`

**A real scribble strip does not take its target's colour** · Trigger · Tables-colours plan §5,
2026-10-19

The Surfaces view draws a band in the bound fixture's or group's colour across the label under each
control (`TargetLabel`, `components/surfaces/targetColour.ts`). The hardware shows nothing: no profile
declares a scribble strip, `ControlStateTracker` has no colour in its state and the feedback publisher
sends none. Driving one means a profile field for the strip and its palette (the X-Touch's is eight
colours, so the ten keys need a mapping), a colour in the control state resolved from the binding's
target the way the view does, and a SysEx writer.

**Trigger**: a surface with colour scribble strips is attached.

### `FU-SCRIPT-USED-BY`

**Scripts have no server-side "used by"** · Trigger · Library-sheets plan §8, 2026-09-23

`ScriptDetails.usedByAttributes` is always an empty list (`toScriptDetails`, `projectScripts.kt`),
so the Scripts sheet's *Used by* column can say only what the client can derive: the FX an
`FX_DEFINITION` script registers (from the FX library's `sourceDefinitionId`). An `FX_APPLICATION`
script's cue hooks exist only on full cue details (`CueTriggerDetail.scriptId`), and no list query
carries them. The fix is a server-computed list — the cues whose triggers name the script, and the
FX it registers — on the script summary, which the column then reads for every type.

**Trigger**: an operator needs to know which cues hook a script before editing or deleting it.

### `FU-SLOT-DROP-OVERLAY-HIDDEN`

**A palette row dropped at a collapsed cue-slot overlay lands on nothing** · Trigger · Busk-layout
plan session 3 (2026-09-04)

The slot droppables live inside `CollapsiblePanel`, which unmounts its body when the FX cue-slots
overlay is hidden. Since session 3 the slots are filled by dragging a row from the busk view's
library palette while busk edit mode is on — but if the overlay is shut, there is nothing to drop
onto and the drag simply ends with no feedback at all.

Not fixed because the two obvious answers both have a cost: opening the overlay on entering busk
edit mode takes header space from an operator who was not editing slots, and a hint on *Edit layout*
is a sentence that only matters occasionally. The third option — keeping the droppables mounted with
the body hidden — reintroduces exactly the zero-height-rect problem `FU-MANUAL-COLLAPSED-PANELS`
already has an open question about.

**Trigger**: an operator tries to fill a slot with the overlay shut.

---

## Programmer

### `FU-PROG-PER-USER`

**Per-user programmers** · **Rejected — decision record, do not re-propose** · promoted from the
programmer redesign 2026-08-14, decided 2026-08-23 while scoping the desk-simplification Session 2

`ProgrammerStore` is a **single shared programmer**, and after review that is the *intended*
design rather than a solo-operator compromise. **One state, shared by every client: a second
device is a second window onto one desk, not a second seat.** Someone signing in elsewhere should
see exactly what the desk sees and be able to edit it. MA3 gives each user their own; this desk
deliberately does not.

That was decided with the desk-simplification plan's D2 (the programmer becomes the only cue
editor) and D11 (Run and Show merge) already in hand, which are the two changes that raise the
stakes — so the decision was taken against the *higher* stakes, not the old ones.

**Two corrections to the original entry, recorded so the economics are not re-derived wrongly:**

1. **"Mechanical rather than structural" was false.** `ProgrammerOwner` is not a spare user
   dimension — it is a subsystem identity with a *release contract* ("owners with a release path
   must clear with the same owner they put with — that is the whole contract"), and nine
   `owner ==` identity comparisons in `src/main` depend on its current shape. Keying by
   `web:{userId}` would give per-user slots inside one shared stack, not per-user programmers.
2. **The expensive half was misidentified.** It is not the singleton *reads* — most of those are
   cold paths with an obvious caller, and `SocketScope.user` already carries the identity on every
   frame. It is `LayerResolver.fallbackFor`, the single 50 Hz read, which returns **one** value per
   (fixture, attribute) because DMX is one byte per channel. The rig cannot show the union, so
   somebody must win, and nothing expresses that: HTP would reverse the locked "programmer wins HTP
   categories too" decision, and `Slot.seq` bands are the only extensible axis — one whose own doc
   warns that ties resolve *inconsistently* across the four `composeProgrammerOver` overrides.

Also unanswered, and unanswerable without inventing policy: which user owns a write from a **MIDI
fader, a flash button, Locate, the unpark hand-down, the AI tools or the `updateChannel` shim** —
none of which has a session. And `ProgrammerLayerStack` (625 lines) has no per-user story at all;
`putLayerSlots` is a full-map set-difference over one shared attribute map.

**If this is ever re-opened**, the cheap 80% is not per-user stores. It is per-user **blind** plus
per-user slots: at most one user is live, so the merge rule never has to exist. The per-recipient
fan-out that would need is already demonstrated in eight lines by `ownAccountChanged`
(`plugins/MachineSocket.kt`). The house precedent for the other direction is `cueEdit`, which
chose **exclusion over merging** — one session per project, everyone else gets a 409.

### `FU-PROG-STALE-SOURCE-NAME`

**A programmer layer caches its source's name, so a rename goes stale** · Trigger: an operator
renames a Look or palette that is live on the programmer and sees the old name · found fixing the
`toggle` identity bug, 2026-09-02

`ProgrammerLayer.source` and `FxInstance.source` both hold a whole `LayerSource`, captured when the
layer was added. Two of its three fields are immutable identity (`id`, `uuid`); `name` is not. So
renaming a record leaves every already-added layer and already-spawned FX reporting the *old*
name — visible in the layer stack (`ProgrammerLayerDto.source`) and in `FX running`
(`FxDto.sourceName`). Nothing refreshes it: a rename-only PUT is not a contents change, so it
takes the `Fixtures.paletteListChanged()` / `lookListChanged()` branch and never reaches the layer stack.

This is display-only now. The *functional* half of the same root cause — `toggle` comparing whole
`LayerSource` values, so a rename stopped a pad turning its own layer off — is fixed: it matches on
`source.uuid`. Cue layers are unaffected, because `DaoCueLayer.source` reads the row fresh.

Two shapes, and the reason neither was done inline:

- **Refresh the stored sources on rename.** Correct, but it needs a new `ProgrammerStore` mutation
  and a hook in a path that currently and deliberately does nothing to the programmer on a rename.
  That is a real change to the store's mutation surface for a stale label.
- **Re-derive the name at serialisation time**, the way `IncludedTargetDto` already does with
  `DaoLook.findById(lookId)?.name`. Cheap for the layer stack; **not** cheap for `toFxDto`,
  which is the only producer of `FxDto` and is called from the FX state flow — a transaction
  per FX per publish is exactly what this codebase keeps off that path.

If it fires, prefer the first shape, and note that fixing it also removes the last reason
`LayerSource` equality is dangerous — at which point `toggle`'s uuid match becomes belt-and-braces
rather than load-bearing.

---

### `FU-PROG-STAGED-CLEAR`

**MA-style staged three-press Clear** · Trigger · Programmer redesign §5 decision 6, promoted
2026-08-14

Clear ships as one action with a fade time, plus clear-selected and the FX-vs-values split
(`ProgrammerToolbar` disables it only when both are empty). MA stages it: first press clears
selection, second values, third the whole programmer — muscle memory built for a hardware key,
which is why it was cut for a web UI where the three are separate controls anyway.

**Trigger**, as decision §5.6 named it: an operator reports clearing more than they meant to, or
reaches for Clear repeatedly to get a partial release.

### `FU-PROG-HIGHLIGHT-PERSONALITY`

**Highlight/lowlight personality values** · Trigger · Programmer redesign §6, promoted 2026-08-14

`useHighlight` (`frontend/src/components/fixtures-list/useHighlight.ts`) takes every
selected target's dimmer to full while held and restores on release. Consoles do more: a
per-fixture-type *highlight personality* — open the shutter, drop the gobo, open white, sometimes
centre the head — so a highlighted moving head is findable; plus **lowlight**, which dims
everything *not* selected.

Scope: a highlight-value set on the fixture type (natural home is the trait /
`FixtureTypeRegistry` layer that already knows a fixture has a shutter or colour wheel), with
`useHighlight` writing the whole set rather than one attribute. Its capture/restore machinery is
already per-attribute and per-target, so it widens rather than changes shape. Lowlight is the
cheaper half and needs no personality data — invert the target set and scale.

**Trigger**: an operator can't pick their highlighted head out of a wash, or asks for lowlight.

---

### `FU-BLIND-FX-DRAWN`

**The Stage view's programmer sources do not draw an FX Blind holds** · Trigger ·
show-cue-editing plan §9, recorded at session 1 (venue-visit R2.1), 2026-10-15

Blind holds the programmer's FX (D7, `fx/BlindHold.kt`): a busk, Include's children and a
programmer layer's FX keep running, phase kept, and paint nothing until Blind goes off. The
Stage view's *Output + Programmer* and *Programmer* sources preview Blind for **values** — they read
the programmer's entries (`frontend/docs/stage-vis-engineering.md`) — but an FX exists only as
output: nothing on the wire says what a held instance would paint, so those sources draw the key as
the rig has it, without the FX. A Blind edit of a cue with a Pulse previews the cue's values and
not the Pulse.

If it fires, the desk is the one that can answer: the tick already computes a held instance's output
every pass (it skips only the apply), so a held instance's would-be values per key could ride a
programmer-only frame the two sources read, at a capped rate. Not a client-side re-run of the
FX — the client has no tick, no master phase and no registry.

**Trigger**: an operator previews a Blind busk or a Blind edit with an FX on the Stage view and
expects to see it move.

---

### `FU-PROG-LAYER-ROW-STACK`

**A focused Look layer's own row has no stack** · Trigger · fixture-fx-sheets plan §8, recorded at
session 6, 2026-10-08

`programmer.keyStack` (W1) answers what sits under an attribute **on the rig**: park, the programmer
band, each owner's slot, FX held back, the cue contributor, the base. The source chip that
opens it (`LayerStack`, D5 / D19) is drawn where ownership is — Local scope on the programmer's grid.
With a Look or palette layer **focused**, the grid edits the layer's **draft**, which is not on the
desk's stack at all, so the cell's editor draws no chip (`FixturesTable`'s `sourceKeys` is undefined
there). An operator editing a layer cannot ask "what would this row sit over".

If it fires, the answer is a client-side stack, not a new frame: the layer's own row on top, then
`keyStack`'s answer for the key with the focused layer's own slot taken out (it is the draft's
previous self). Don't send the draft to the desk to resolve.

**Trigger**: an operator asks what sits under a focused Look layer's own row.

---

### `FU-API-FORCE-FIELDS`

**`force` survives inert on the Record and Update request bodies** · Ready · frontend sweep §14
`FS-BE-FORCE-FIELDS`, 2026-08-29

`ProgrammerRecordRequest.force` (`routes/programmerRoutes.kt:85`) and
`ProgrammerUpdateRequest.force` (`:297`) are read by nothing. Backend sweep item D1 retired the
`cueEdit.*` family, so there is no session to record underneath and no conflict for a force to
override. They were kept only because `RecordSheet` and `UpdateDialog` sent the field on *every*
submit rather than only on a conflict retry, and the route's `Json` is strict about unknown keys —
so deleting it server-side would have 400'd every Record until the frontend caught up.

**That ordering constraint is spent.** `FS-COORD-CUEEDIT-RETIRE` landed as lighting-react
`62b64eb`, and no client sends `force` on either body today. Both fields and both KDoc blocks
explaining their survival can go whenever wanted; nothing 400s either way now.

This is only the two *programmer* fields. The `force` on the palette, Look and speed-master DELETE
routes is the live `?force=true` guard-override convention from
[`../api-conventions.md`](../api-conventions.md) and must stay.

### `FU-LOOK-PERPROP-BLEND`

**Per-attribute blend override within a layer** · Trigger · Looks-and-layers §3.4, cut as
UI-multiplying

A layer's `blendMode` and `amount` apply to every attribute it asserts. An operator might want one
attribute of a layer to mix while the rest override — "take Warm's colour at 50% but its dimmer
outright".

Cheap in the composer: `CueComposer.blend` is already per-(fixture, attribute), so the override just
needs to reach it. The cost is entirely in the UI, which would go from two controls per layer to two
per attribute per layer. Recorded rather than silently cut.

**Trigger**: an operator asks for one attribute of a layer to behave differently from the rest.

### `FU-PRESS-REPLACE-LOOKS`

**A Look pressed over a Look stacks** · Trigger · apply-model plan D6 (venue-visit R3.1)

A palette press takes its heads off every other palette of its family and kind
(`ProgrammerLayerStack.toggle`'s family replacement), but a Look replaces nothing and is replaced by
nothing: a Look spans families, so there is no one family to replace within. Two Looks on one head
stack, the higher winning where they overlap and the lower still lit underneath, as two palettes did
before D2. A solo bank is the way to make two Looks exclusive today.

**Trigger**: an operator expects pressing one Look to take another off the same heads outside a solo
bank.

### `FU-PRESS-LAYER-MASTER`

**A programmer layer has no speed or rate master override** · Trigger · apply-model plan session 5
(venue-visit R3.5)

The Stack table's *+ Look or palette* presses through the one picker (`ApplyPicker`), which puts a layer
on through `/looks/{id}/toggle` and `/palettes/{id}/toggle`. Neither takes `speedMasterUuid` or
`rateSpeedMasterUuid`, so a programmer layer's FX follow their own masters, and the add-layer
sheet's two *Override … for this layer* controls, its last step on the programmer, went with it. Nothing
else sets them on a programmer layer (`programmer.patchLayer` carries neither); a cue layer keeps them,
set in the cue Looks tab's layer settings popover since apply-model plan session 8 (`LayerTimingFields`,
through `LayerHandlers.onSetTiming`). The fix is the two fields on the toggle routes and on
`patchLayer`, and the Stack table's layer settings popover passing `onSetTiming` for the masters alone (a
programmer layer has no playback to delay against).

**Trigger**: an operator wants a programmer layer's FX on another speed or rate master.

### `FU-LOOK-NESTED`

**Nested Looks — a Look row referencing another Look** · Trigger · absorbs `FU-PAL-LINKED`
(Programmer redesign §2, promoted 2026-08-14; re-homed 2026-08-21)

A Look row holds a literal. Consoles also let one palette *reference* another, so "Warm Wash" can be
defined as "House Amber" and follow it — the same touring leverage a layer gives, one level up.

Closer than it looks: `resolveAssignmentValueForFixture` is the single door for `ref:{uuid}` and
already runs before `parseAssignmentValue`, so a row whose stored value is a `ref:` resolves through
the same path. Genuinely new: **cycle detection** (A → B → A refused at write time, not discovered at
50 Hz), depth-bounded resolution inside `LookRegistry`'s version-counter cache, `republishForLookEdit`
walking the reference graph rather than one hop, and a `LOOK_IN_USE` delete guard that counts
look-to-look references as well as layers.

Note the write boundary currently *rejects* a `ref:` in a look row (`validateLookRows`), and that
rejection is what guarantees resolution never recurses — so this item is precisely the work of
replacing that guarantee with a bounded one. The cook step is where it would land.

**Trigger**: a show keeps one Look hand-synced to another. This used to say "do
`FU-PAL-POSITIONAL-CONVERSION` first, it decides how many Looks exist" — that entry is closed
(done differently: the positional form was deleted, not converted), so there is no longer anything
to sequence this behind.

`ProgrammerRecordLookResponse.refsFlattened` — a permanently-0 wire field kept alive on the theory
that this item would want the same count again — was removed in `1788d7d` (lighting-react
`addb53b`) rather than carried speculatively. If this item lands, it needs a fresh field for "how
many `ref:` rows did this record flatten", not a resurrection of the old one; the removal commits
show the shape it had.

### `FU-LOOK-STOMP-GRANULAR`

**Finer-grained within-cue stomp** · Trigger · Looks-and-layers §8

Per-layer `stomp` suppresses lower layers' *FX* on every attribute the layer asserts. That is
the coarse version: an operator might want to stomp a layer's colour FX while leaving its dimmer
FX running.

The column landed with the layer model and the coarse behaviour with `FU-LOOK-STOMP-WITHIN-CUE`.
Judge granularity only after that has been used on a rig — the Tier 3/4 boundary it exists to work
around may turn out to bite in one specific place rather than generally.

**Trigger**: per-layer stomp proves too coarse in practice.

### `FU-TMPL-VIRTUAL-DIMMER`

**An intensity palette on a head with no dimmer** · Ready · desk-simplification §Session 3, 2026-08-23

`BeamColour.dc.html` promises that "a head with no dimmer takes it as a virtual dimmer over its
colour emitters — the existing virtual-dimmer path". **There is no such path on the backend.** The
only virtual dimmer is a *group* gesture the client fans out to members (see
`plugins/ProgrammerSocket`'s doc comment), and `hooks/useVirtualDimmer.ts` is a front-end scaling of
RGB. So `PaletteResolver` reports `Unsupported("no dimmer")` and the editor's resolves-to panel shows
it, which is honest but leaves a real gap: a colour-only PAR takes no part in "Half Up".

The work is a `Percent` arm for a `WithColour`-but-not-`WithDimmer` head that scales the emitters the
way `useVirtualDimmer` does, server-side so the panel and the cook agree. The awkward part is
*composition*: a virtual dimmer writes the colour channels, so an intensity palette and a colour
palette on the same head would fight over the same bytes — which is a real question about what the
mask means, not an implementation detail.

**Ready**: no gate, and the resolver is the one place it lands.

### `FU-TMPL-MULTI-EFFECT`

**More than one FX per palette** · Trigger: an operator keeps pressing the same pair of
same-family FX palettes together · fx-templates session 1, 2026-09-02

D2 caps an FX palette at one FX. It was made when several FX together on a selection
were a Look with deferred FX; absolute-looks plan D2 removed those (a Look FX names its own
target), so two FX on one selection are now two FX palettes pressed together. The cap is
enforced twice: `uniqueIndex(palette)` on `palette_fx`, and by name at the write boundary so
it surfaces as a 400 rather than a constraint violation.

The trigger to watch for is an operator who keeps pressing the same pair of same-family FX
palettes onto one selection: that is the shape the cap gets in the way of. If it fires, the storage change is small (drop the unique index, add `sort_order`) but three things
follow it: `PaletteSnapshot.effect` becomes a list, `PaletteDto.kind` needs to stay a string
because a third arm becomes plausible, and the *Runs on* preview has to say which FX it is
previewing.

---

### `FU-TMPL-USAGE-RETAG`

**Retagging a speed master's family does not move stamped palettes** · Trigger: someone retags a
master's family and expects existing FX palettes to follow it · fx-templates session 1,
2026-09-02

D8 stamps `speed_master_uuid` at *authoring* time from the project master whose `family` matches the
family. Following the family is how the default is chosen, not a stored mode — deliberately,
because the alternative is a second meaning for `null`, and the `null → slot 0` invariant is what
the bank and the whole `speedMasters.*` wire protocol are built on.

The accepted cost is that retagging a master's family later leaves palettes already stamped
pointing at the old master. That is defensible (the stamp is what an operator saw at the moment of
authoring) right up until someone reorganises their masters and expects the library to follow.

If it fires, resist adding a stored "by family" mode. The cheaper shape is a *migration on retag*:
the family PUT already knows the old and new holders, so it can offer to re-stamp the FX
palettes of that family — visible, one-time, and leaving the invariant alone.

---

### `FU-TMPL-FX-EDIT-NO-RETIME`

**An FX edit does not tour to what is already on stage** · Trigger: an operator retunes an
FX palette's cycle and the running FX keeps its old timing · fx-templates session
1, 2026-09-02

Editing an FX palette *is* a contents change: the PUT takes the republish branch, the registry
snapshot refreshes, and the next application runs the new FX. But
`ProgrammerLayerStack.recookIfReferences` cooks `withFx = false` on purpose — an edit touring
to an already-applied layer "is not the layer arriving", and re-spawning would restart the FX
mid-show on every nudge of a parameter. So the live instance keeps its timing until the layer is
re-applied — or, as `completed/fixture-fx-sheets-plan.md` session 1 found, until the stack next recooks for
any reason (a patch, a move, an unrelated add), which reads the edited palette, finds the
instance's spawn key stale and respawns it from the palette with its phase restarted.
`POST /fx/{id}/reset` is the per-instance answer (it re-keys the instance); `FxLiveEditRoutesTest`
pins both.

**Since fixture-fx-sheets session 5 the busk FX tab makes it visible both ways.** A pad's running
instance is edited as that instance only, and reads ***edited*** while it differs from its palette.
*Update palette* writes the instance's settings to the palette and resets that one instance
(re-keying it); **every other running instance of the same palette then reads *edited*** — it holds
the old settings — and *Reset to palette* tours them one by hand. It stays a Trigger: the automatic
tour is still not built.

This is **inherited from Looks unchanged**, not new: a Look's FX behaves identically, and
has since the layer stack was written. It is recorded here because an FX palette makes it much
more visible — the whole *point* of an FX palette is the one thing the operator retunes, so
"nothing happened" is a likelier reaction than it was for a Look. `PaletteRoutesTest`'s
`an effect-only edit refreshes the snapshot without restarting what is on stage` pins both halves so
the asymmetry stays deliberate.

Note the plan's desk check 3 ("edit the template's beat division → every layer tracking it
retimes") states the *opposite*, and is wrong as written; it should read "re-press the pad and it
runs at the new cycle".

If it fires, the shape is not "always re-spawn": it is to distinguish a *timing* edit (cycle,
speed master) from a parameter edit, and tour only the former — which needs `FxEngine.updateFx`
to retime in place rather than retract and respawn, or the cure is the disease.

---

### `FU-TMPL-CLICK-GROUP-PARTIAL`

**An FX palette applied as values is all-or-nothing on a mixed group; a tapped one is not** ·
Trigger: an operator ⌥clicks (*Apply as values*) an FX chip with a mixed group selected, gets
nothing, and taps it to find the capable heads light · fx-templates session 2 review, 2026-09-02

`applyFxPaletteToProgrammer` gates each target on `fixturesSupportAttribute`, which requires
**every** member to have the attribute — the same all-members rule `POST /groups/{name}/fx` has
always applied. The layer path (`ProgrammerLayerStack.build`) has no capability check at all: it
resolves a `ColourTarget` for the group and lets `FxInstance` warn per head. So on a group of hexes
plus a hazer, ⌥click (*Apply as values*) reports the whole group skipped and a tap runs the FX
on the hexes. The
docs' parity claim is qualified for exactly this case.

Three smaller things sit behind the same gate and are worth doing together if it fires:

- **The skip's `fixtureKey` holds a group key** on this arm, where every value-arm skip holds a real
  fixture key. The panel that renders these notes resolves the field against the patch, so a group
  skip renders as an unknown head. Expanding a group skip to its unsupported members fixes the
  report and the granularity in one move.
- **Overlapping targets duplicate.** The value arm collapses through `expandTargetsToFixtureKeys`;
  this arm iterates refs, so a selection naming both `front-wash` and its member `hex-1` puts two
  band FX on `hex-1`. `fxForLayer` behaves the same way, which is why it was left.
- **Two capability models meet in series here.** `FxSpawner.resolveTargetForCue` picks a
  attribute from `detectCapabilities()` (a reflective element-group-descriptor scan needing ≥2
  elements); `fixturesSupportAttribute`'s multi-element fallback tests `elements.first() is
  WithColour`. They disagree on a 1-element `MultiElementFixture`, and on a head exposing an
  `@FixtureAttribute` colour without the trait. Pre-existing divergence, newly composed.

Relaxing the gate to "any member supports it" is the obvious shape, but it changes the group FX
route's contract too if the helper stays shared — which it should, since two copies disagreeing
about one fixture is what sharing it prevented.

**Read again by venue-visit plan S1 (2026-10-14), and left open on purpose.** S1 made *value*
palettes reach a multi-head fixture's elements on every arm (`fx/PaletteFanOut.kt`); it tried the
obvious fix here too — ask `fixturesSupportAttribute` of one member at a time and run the group
FX when any member can take it — and backed it out in review, because it is not the apply
arm's gap alone. Two things sit underneath, and both are the FX engine's:

- **A group FX with no `attribute` is decided by `detectCapabilities()`'s all-members
  rule** (`FxSpawner.resolveTargetForCue`). Every FX palette the UI authors names no
  attribute (`PaletteEditor`, `NewPaletteFromFxSheet`), so on a group of hexes plus a hazer
  — or hexes plus a 24-channel Shehds, whose colour is on its elements — the tap *and* the ⌥click
  resolve no target and spawn nothing. The "a tap lights the capable heads" in the paragraph above
  holds only for a spec that names its attribute.
- **`FxEngine.buildExpansion` lets the first member stand for the whole group's shape**: a first
  member with the attribute directly makes every member a direct target, one whose attribute is on
  its elements (`GROUP_ELEMENTS`) contributes no keys for the plain members after it, and a first
  member with neither is `NONE`. So even a group-targeted FX that does spawn on a mixed group
  does not drive every capable head, and the per-member skip report would claim it had.

The fix is therefore an engine one — expand a group per member by that member's own shape, and
resolve an attribute-less group spec by "any member" — and it moves the group FX route's contract
with it, which is why it waits for its trigger rather than riding S1. The apply arm's skip still
names the group's key (the first bullet below).

---

### `FU-TMPL-STROBE-HZ`

**Strobe as a rate rather than a percentage** · Trigger · desk-simplification §Session 3, 2026-08-23

`BeamColour.dc.html` calls Hz "the only unit two fixtures agree on", and it is right. When this was
written nothing in the fixture definitions declared a Hz range for a strobe channel, so a `hz:` intent
would have had nothing to resolve against; strobe is a percentage of each head's own channel
(`PaletteIntent` records this).

The work was annotation before code — `hzMin`/`hzMax` per strobe band, which has landed (below) —
then a `Hertz` arm in the grammar and the resolver, with heads lacking the annotation reported as
degraded rather than guessed at.

**Trigger**: two heads on one rig whose strobes need to visibly match. Until then the percentage is
no worse than what a per-fixture value gave.

**Annotation half done** (fixture optics plan session 6): every STROBE channel declares its bands and
each flashing band's `hzMin`/`hzMax` (`@FixtureAttribute(strobe = […])`, `docs/fixtures-engineering.md`
§"Beam vocabulary"), so a `hz:` intent now has something to resolve against. What stays here is the
`Hertz` arm in the grammar and the resolver: solve each head's DMX for the rate within its strobe band
(the inverse of `strobeRateAt` in `frontend/src/lib/strobeBands.ts`), report a head whose band cannot
reach the rate as degraded rather than guessed at — and note that most declared rates are estimates
until `FU-MANUAL-S6-STROBE` has run.

### `FU-TMPL-WHEEL-PREVIEWS`

**A wheel snap is only as good as its `colourPreview`** · Trigger · desk-simplification §Session 3, 2026-08-23

`PaletteResolver.nearestColourSlot` picks a wheel slot by ΔE76 against
`DmxFixtureColourSettingValue.colourPreview`, and those values are documented in the fixture
definitions themselves as "best-effort approximations for the UI" (`RobeColorSpot575Fixture`). The
number the editor shows is therefore "how close the desk *believes* it got", which is the right thing
to show — but a badly annotated wheel will snap confidently to the wrong slot.

The work is a measurement pass over the wheel fixtures, not code.

**Trigger**: a colour palette that snaps visibly wrong on a wheel head. The ΔE in the panel is how
you would notice.

### `FU-TMPL-SECOND-COLOUR-WHEEL`

**A palette cannot address a two-wheel head's second colour wheel** · Trigger · desk-simplification §Session 3, 2026-08-23

`resolveCell` shows the *first* wheel only (its own doc records the cut), and
`PaletteResolver.resolveColour` picks the first COLOUR-category setting for the same reason. The Robe
ColorSpot 575 has two, so its second wheel takes no part in a colour palette — nor in the grid.

**The view draws it now** (fixture-optics plan session 4): the Stage view and the 2D appearance leaf
multiply the second wheel's slot over the first's as a colour filter (`colourFilters`,
`frontend/docs/stage-vis-engineering.md` §"Fitted media"), so what a raw DMX write or a Look row puts on
it is seen. What is left is the palette's half: a palette still cannot ask for it.

Not obviously worth fixing: a colour palette asks "be this colour", and answering it on two wheels at
once is a mixing problem the fixture's own manual barely addresses.

**Trigger**: an operator asks a palette for the second wheel by name.

### `FU-TMPL-KELVIN`

**A palette cannot hold a colour temperature** · Ready · venue-visit plan S9, 2026-10-15

A warm/cold white head takes a colour as its nearest mix (D8, `fixture/attribute/WhiteMix.kt`), and its
Colour cell edits a warmth — but a palette still stores only a hex. "3200 K" saved from the blinder is
saved as the colour that mix makes, and lands on an RGB head as that RGB, not as a 3200 K white.

The fix is a kelvin colour intent: stored beside the hex form (a sync and `formatVersion` question,
`docs/sync-engineering.md`), resolved on a white-mix head straight to the mix at that temperature, and
on an RGB(W) head through the black body (`WhiteMix.kelvinToLinearRgb`, the Stage view's `lampLinearRgb`),
with the palette editor offering a warmth beside the picker. Chris chose to leave it out of S9.

---

## Desk accounts

Everything here originates in the multi-user-auth plan, closed out 2026-08-17
([`completed/multi-user-auth-plan.md`](completed/multi-user-auth-plan.md)); the durable reference
is [`docs/desk-accounts.md`](../desk-accounts.md). The five Trigger items from
`FU-AUTH-ATTRIBUTION` down are that plan's §"Deliberately out of scope" list, promoted on
close-out. The desk is **locked** — not bootstrap-open — so `RESET-ADMIN` is the way back in if
the admin password is lost.

### `FU-AUTH-STALE-ANON-SOCKET`

**A bootstrap-open socket outlives the bootstrap** · Ready (small, but it's a security boundary —
decide deliberately) · Noticed implementing `FU-WS-USER-INVALIDATION`, 2026-08-17

The socket auth gate runs at **upgrade time only** (`plugins/Sockets.kt`: resolve the cookie,
close 4401 if `hasAnyUser` and there's no session). On a desk with zero accounts it admits
everyone, which is what makes a fresh install usable — but a socket admitted that way keeps full
access after the desk gains its first admin. Nothing re-checks it, and `scope.user` stays null for
the life of the connection.

The frontend closes the window by accident: completing setup calls `reconnect(true)` and the new
socket is gated properly. Not covered: a second tab, or any client already connected that never
re-handshakes. `FU-WS-USER-INVALIDATION` mitigated the visible half — an anonymous socket now gets
`ownAccountChanged` when the first account appears — but that is cache coherence doing a gate's
job.

The fix is two lines in the `userChanges` collector in `plugins/MachineSocket.kt`:

```kotlin
if (scope.user == null && scope.state.authService.hasAnyUser) {
    close(CloseReason(4401, "setup completed"))
}
```

Deliberately not folded into that change: closing a live socket is a different decision from
invalidating a cache, and it wants its own thought about setup-race ordering — the tab that
*performed* setup must not be closed out from under itself before its own cookie lands.

### `FU-AUTH-RESET-TOKEN-STALENESS`

**Reset-link history goes stale between admins** · Trigger · Scoped out of
`FU-WS-USER-INVALIDATION`, 2026-08-17

`userChanges` fires on **account-row writes**, and minting a reset token isn't one. With
`UserDetailSheet` open on user X, two things go unnoticed:

1. **Another admin mints a link for X** — the history misses the new PENDING row *and* the row it
   superseded (minting retires the previous one).
2. **Anything calling `cancelOutstandingResetTokens`** — `rotatePassword`, or
   `updateUser(disabled = true)` — silently turns a PENDING row CANCELLED.

Display-only: `ResetToken` (the QR sheet's own poll) still self-heals, so nobody acts on a dead
link. **Do not "fix" this by adding `ResetTokenList` to the WS bridge in `store/users.ts`** — that
bridge fires only on account writes, so it covers case 2 and misses case 1, which is worse than
covering neither because it looks solved. The honest shapes are a second flow keyed on token
writes, or a poll on the history list while the sheet is open.

### `FU-AUTH-SESSION-LIST-STALENESS`

**A new sign-in doesn't appear in the Devices list** · Trigger · Scoped out of
`FU-WS-USER-INVALIDATION`, 2026-08-17

Sign in on your phone and Profile → Devices doesn't notice until it refetches. Every *other* path
that changes a session list either revokes the observer (4401, panel goes with it) or is the
observer's own mutation, which already invalidates `AuthSessions` locally. The uncovered case is a
**new** session appearing.

Coupled to a deliberate omission and stands or falls with it: the only place to emit from is
`mintSession`, reached from `POST /auth/login` (auth-exempt, throttled) and
`POST /auth/device/{token}` (auth-exempt, LAN-public). Emitting there wires an **unauthenticated
request path to a fan-out across every connected client** — a new amplification surface on the two
endpoints that already needed `awaitThrottle` and `requireLanPeer`. Same reasoning is why
`lastLoginAtMs` in the users list is allowed to be stale.

If it becomes worth doing, the shape that avoids amplification is a *targeted* frame like
`ownAccountChanged` — only the signing-in user's own sockets — plus whatever rate limiting the
login throttle doesn't already give.

### `FU-AUTH-ATTRIBUTION`

**Per-user attribution of edits** · Trigger · Multi-user-auth §out of scope, promoted 2026-08-17

Nothing records *who* made a change. `users.uuid` exists partly so it can be referenced later, and
the auth half is already there — every gated request has an `AuthenticatedUser` in
`call.attributes`. `created_by` / `modified_by` on cues, presets and patches is the obvious shape.

Why it isn't an auth ticket: those tables are **portable project content**, so a user reference means
deciding what an attribution means on an install where that user doesn't exist. Users are
machine-local by requirement, so either the column carries a uuid that dangles after import (and
the UI renders "unknown user" gracefully), or the exporter denormalises a display name at write
time. That's a `formatVersion` question for `docs/sync-engineering.md` — see
`FU-SYNC-FORMAT-MIGRATIONS` for the framework it wants.

**Trigger**: two accounts routinely edit one show and someone asks who changed a cue — or any
`formatVersion` bump is already planned, in which case fold the column in rather than paying for a
second migration.

**v18–v21 all passed without it** (stage-view plan §11 Q2, Chris, 2026-09-29; v21 on Chris's
instruction for session 9): none of the stage-view plan's four bumps carries attribution columns. The
design for machine-local users is still owed, and there is no further planned bump to fold it into;
the gate now waits for its own trigger or the next bump someone plans.

**v22–v24 passed without it too** (fixture optics plan session 3, the scrim plan's session 1, venue
plan session 4, 2026-10-11): v24 is the venue plan's one bump and carries the pin, the hides and the
venue repo's layout, none of which concerns who made an edit, and the design for machine-local users
is still owed. Flagged rather than folded in, as the gate asks.

**v25–v27 passed without it as well** (model textures, lamps, and venue parks, 2026-10-13): v27 makes
a show on a venue inherit its version's parks and adds `showParkReleases/`, keyed by universe and
channel, which records nothing about who released a park. The design for machine-local users is still
owed; flagged again rather than folded in.

**v28–v31 passed without it too** (centre-relative positions, Seconds, amount/direction/runs and
the stored locate, venue-visit plan S11, S15, R4.1 and S8, 2026-10-15): v31 adds
`FixturePatchJson.locate`, a unit's stored pan and tilt, which records nothing about who set it. The design for machine-local users is still owed;
flagged again rather than folded in.

### `FU-AUTH-AUDIT-LOG`

**A `user_audit` table for logins, resets and user changes** · Trigger · Multi-user-auth §out of
scope, promoted 2026-08-17

Logins, failed logins, reset-token mints and redemptions, and user create/update/delete happen
with no durable trace — INFO logs and nothing else. A machine-local `user_audit` table (same
disposition as the other three, so it never leaves the desk) would make "did someone else sign in
as me?" answerable.

Two things narrowed the gap on 2026-08-17 without closing it: reset tokens keep a 30-day history
with the minting admin's name, and sessions record `created_via` so a QR sign-in is
distinguishable from a password one. **Device-login codes went the other way** — they live in
memory, so a mint and a redemption leave nothing after a restart. The one auth event that hands
out a session is the one with no durable trace at all, which is a decent argument for this item.

**Its remote slice is done** (cloud-p1 plan D5, session 2): every remote session through Lighting7 Cloud
gets a `cloud_remote_sessions` row at its open and its end, with the cloud account, the local user, the
path and why it ended, kept a year. What is left is the LAN's: cookie sign-ins, resets and user changes.

The write sites already exist and are all inside `AuthService`, the only class touching the auth
tables — so this is a table, a `record(...)` call per mutation, and a read surface. Settle two
decisions first: **retention** (an append-only table on a desk that runs for years wants a cap or
age prune, alongside `pruneExpiredSessionRows` / `pruneOldResetTokenRows`) and **where it
surfaces** — a tab beside Users is cheap, the cloud-sync activity-log feed is better integrated.

**Trigger**: someone wants to know who did something and the answer is "we can't tell" — or
`FU-SYNC-FETCHING-STATE`'s activity-log extension lands and auth events can ride the same feed.

### `FU-AUTH-WS-PER-MESSAGE`

**Per-message WebSocket authorisation** · Trigger · Multi-user-auth Decision 10, promoted
2026-08-17

The socket is authenticated at handshake and revoked live (`AuthService.revocations` closes it
4401), but **every message is available to any signed-in user**. An explicit decision, not an
oversight: the REST gate's admin-only surfaces (users, install `PUT`, cloud sync, OAuth) have no
socket equivalent, so today the socket carries nothing an operator shouldn't have.

That stops being true the moment an admin-only capability grows a WS command. The hook is in place
— `SocketScope` carries the resolved `AuthenticatedUser` (nullable, for a bootstrap-open desk) —
so the work is a per-message role check at the dispatch site plus a decision about what an
unauthorised message *answers* (an error frame, not a close: the socket is shared by every
subscription).

Checked and not fired by `midi-surface-plan.md` session 1 (D12): `selection.set` / `.toggle` /
`.clear` are operator gestures of the same tier as `surfaceBank.set`, and binding writes stayed on
REST behind the gate they have today.
Nor by `stage-view-plan.md` session 4 (`render_view`): its `stageRender.request` is outbound-only
and unicast, and the window answers over REST (`POST /stage-renders/{id}`), so the socket gained no
inbound message.
Nor by `completed/fixture-fx-sheets-plan.md` session 1: `updateFx` is `pauseFx`'s tier (an operator gesture on
both roles, gated as `pauseFx` / `removeFx` are), `programmer.clearTarget` is `programmer.clearEntry`'s,
and `programmer.keyStack` is a read.
**Fired, narrowly, by venue parks** (2026-10-13): a park in a **venue** is the venue's rig, so
`handlePark` (`plugins/ParkSocket.kt`) checks the role per message while the current project is a
venue and answers an operator's `parkChannel`, `unparkChannel` or `restoreChannelPark` with a unicast
`parkError VENUE_ADMIN_ONLY` — an error frame, not a close, the shape this item asks for. It is that
one family's check, not the general gate: a show's park frames stay operator-tier, and no dispatch-site
role check exists for any other message.

**Trigger**: an admin-only operation gains a socket command, or `FU-AUTH-OPERATOR-LOCKDOWN` lands
and a locked-down control is also reachable over WS — otherwise the two are the same change made
twice.

### `FU-AUTH-OPERATOR-LOCKDOWN`

**Admin-only lockdown of specific controls** · Trigger · Multi-user-auth §out of scope, promoted
2026-08-17

`OPERATOR` can do everything to project content: patch fixtures, delete projects, edit scripts. The
role split is deliberately coarse — two roles, no per-project or per-fixture permissions — because
the crew is familiar and physically present.

If that changes, `adminOnly {}` in `auth/AuthGate.kt` is the whole mechanism (backend sweep F6
replaced the old path-prefix list with it), and the shape matters more than the list: it wraps a
**whole subtree**, so anything method-sensitive (as `PUT /api/rest/install` already is) needs a
per-handler `call.requireAdmin()` instead — patch editing is read-for-everyone, write-for-admin,
so it'd be the second instance of that pattern. Script editing is *not* a candidate: F6 settled
that operators keep scripts, because an operator is trusted local crew who can already do
anything the desk process can (`docs/desk-accounts.md` §Roles). Mirror any addition in
`frontend/src/navigation.ts` (`adminOnly` on the `NavItem`) so Cmd+K stops offering a page
that can only answer 403 — and remember that's presentation, never permission.

**Trigger**: an operator changes a patch or deletes a project and the desk owner asks for it to be
locked. Do it then, driven by the actual case — a speculative split risks locking out the person
who needs the control mid-show.

### `FU-AUTH-TLS-COOKIES`

**HTTPS, `Secure` cookies, and the CSRF answer** · Trigger · Multi-user-auth §out of scope,
promoted 2026-08-17

Sessions ride a cookie with `secure = false` over plain HTTP, deliberately: desks serve a LAN on
`:8413` and a `Secure` cookie would never be sent. Four things are load-bearing on that choice and
would move together:

- **The cookie flag** (`routes/auth.kt`), and whether `SameSite=Lax` stays the CSRF answer. It
  plus **every state-changing endpoint requiring a JSON body** is what stands in for a CSRF token,
  which holds because everything is same-origin. The second half is enforced, not incidental:
  `POST /auth/device/{token}` takes a body it barely reads for exactly this reason, and
  `plugins/ErrorHandling.kt` maps `CannotTransformContentToTypeException` to 400 so refusing a
  form post reads as a refusal. `DeviceLoginRoutesTest` pins it.
- **The QR URL scheme** (`auth/ResetUrls.kt`), which hardcodes the request's own scheme and falls
  back to `http://` for the site-local alternates. A phone hitting a self-signed cert gets a
  warning interstitial — on flows whose whole point is getting someone onto the desk who can't
  currently get on it. **Two** flows share `buildLanUrls` now (`/reset/` and `/device/`).
- **The device-login LAN check** (`requireLanPeer` in `routes/auth.kt`), which trusts the socket
  peer precisely because no proxy sits in front. Terminating TLS anywhere but in the JVM means
  installing `ForwardedHeaders`, which silently turns both this check and the IP throttle beside
  it into client-supplied values.
- **Certificate provisioning** for a name a phone will accept — the actual hard part on a machine
  with no stable name and a rotating DHCP address.

A fifth thing would follow it: **a phone's screen staying awake**. Phone home (phone-views plan
D7) holds a screen wake lock only in a secure context, so over the hall's http it falls back to a
looping muted video whose hold on an iPhone is still to be measured (`FU-MANUAL-PHONE-HOME`); https
on the hall's network would give the real lock.

**Trigger**: the desk is reachable from outside a trusted LAN (a venue network with guests counts),
or a browser starts refusing cookies on plain HTTP for this kind of origin. Not before — a
self-signed cert would degrade the reset flow while adding no real confidentiality against anyone
already on the LAN.

---

## Distribution

### `FU-LICENCE-POM-DRIFT`

**A dependency bump that changes a Java module's licence passes the licence gate** · Ready · cloud-p0 session 1, 2026-11-02

`licences/jvm.json` names each shipped module by `group:name` with the licence its POM named when it
was added, and `licenceCheck` compares names only (`docs/licensing.md` §"Not judged by the gate"). A
bump to a version under another licence keeps the name, so the gate stays green. Recording versions
would fail every weekly Dependabot `gradle-minor` PR and teach rubber-stamping.

**Fix**: have `writeRuntimeModules` also write each module's POM `<licenses>` (following `<parent>`
where the POM has none), resolved in a way the configuration cache accepts, and record that observed
licence beside the SPDX one in `jvm.json`, so the gate fails when the POM's licence changes rather
than when the version does.

### `FU-LICENCE-TEXTS`

**The shipped notices name each licence but do not reproduce it** · Ready · cloud-p0 session 1, 2026-11-02

`THIRD-PARTY-NOTICES.md` lists every shipped component with its SPDX id (`docs/licensing.md`). MIT,
BSD and Apache-2.0 also ask a binary distribution to carry the licence text and each library's
copyright notice, and Apache-2.0 the library's `NOTICE` file, whatever the desk's own licence: the
installers already built owe them. Neither the installers nor the fat jar
carry the notices file yet, and where several jars ship a `META-INF/LICENSE*` or `NOTICE*` of the same
name, `shadowJar` keeps only the first.

**Fix**: generate the texts and copyright lines from the jars, POMs and
`node_modules` into a notices file the installers carry, and extend the gate's drift check to it.

### `FU-CLOUD-PROTOCOL-PUBLISH`

**`cloud-protocol` is consumed from a pinned desk commit, not a registry** · Trigger · cloud-p0 session 3, 2026-11-02

The cloud builds `cloud-protocol/` from a sparse checkout of the desk at the commit its `desk.ref`
names (`docs/cloud-protocol.md` §"How the cloud consumes it"). That serves two repos with one owner. A
third party, such as a community tool speaking to the cloud or a desk-side plugin, could not depend on
it without checking out the desk.

**Trigger**: someone outside the two repos needs to build against the protocol.

**Fix**: publish the module, versioned by desk release, to Maven Central (or GitHub Packages), with its
golden fixtures as a test-fixtures artifact, and say in `docs/cloud-protocol.md` which version speaks
which `PROTOCOL_VERSION`.

### `FU-CLOUD-DS-PRIMITIVES-ENTRY`

**A design-system build of the UI primitives alone** · Trigger · cloud P0 (the cloud's session 3), 2026-11-04

The cloud's portal uses the desk's design system at its pinned `desk.ref`: the stylesheet from `npm run
build:ds`, but the UI primitives (`components/ui/*`, `AuthScreenLayout`) from `frontend/src` through a
Vite alias, because the build's JS barrel also carries the desk's store-bound components and opening it
connects the desk's WebSocket.

**Trigger**: the portal needs a primitive the alias cannot reach on its own, or a desk change breaks
the alias when the cloud moves its pin.

**Fix**: a second `build:ds` entry exporting only the primitives and their CSS, with nothing that
imports the store or the socket, so the portal can take the build whole.

### `FU-CLOUD-LINK-SIGNING`

**Sign the sidecar with the installers** · Blocked · cloud-p1 session 5, 2026-11-06

The installers carry `lighting7-link`, the remote-session sidecar, beside the jars (cloud-p1 plan D10).
Neither the MSI nor the Mac pkg is code-signed today (`windows-build.yml` says so of the MSI), so the
sidecar is not either: an unsigned executable is what SmartScreen and Gatekeeper already warn about for
the installer as a whole.

**Blocked on**: the installers being code-signed.

**Fix**: sign `lighting7-link-*` with the same identity before `jpackage` stages them (`signtool` on
Windows; `codesign` with the hardened runtime on the Mac, both architectures, then notarise the pkg),
and have `stageJpackageInput`'s verifier fail an unsigned one on a release build.

### `FU-CLOUD-MCP-CHUNKING`

**Relay an MCP call larger than one frame** · Trigger · cloud-p1 session 8, 2026-11-06

Lighting7 Cloud relays each MCP call and its result in one control-channel frame of at most 8 MiB
(cloud-p1 plan D15). The cloud refuses a request body over 7 MiB (`REQUEST_TOO_LARGE`), so
`upload_scene_image` through the cloud takes an image of about 5 MB rather than the 16 MB the tool allows,
and the desk answers a result over the frame limit with a JSON-RPC error (`cloud/McpRelay.kt`).

**Trigger**: an operator's Claude, through the cloud, needs a larger image than that, or a tool answers
more than 8 MiB.

**Fix**: a chunked pair in `cloud-protocol` (a call's or a result's body in numbered parts under one id,
reassembled within a byte cap and a timeout), announced as a capability so an older desk keeps the
single-frame limit.

### `FU-DIST-ICONS`

**Real macOS / Windows installer icons** · Ready · Windows-distribution Phase 3, 2026-04-28

`packageMac` / `packageWindows` pass `--icon` only when `assets/lighting7.icns` or
`assets/lighting7.ico` exists. Neither does, so jpackage falls back to the default Java cup icon
for dock / taskbar / installer.

Design or commission a 1024×1024 source PNG, then generate `assets/lighting7.icns` (`iconutil`
from an `iconset` directory) and `assets/lighting7.ico` (ImageMagick `convert`, multi-resolution:
16/32/48/64/128/256). Drop both at `assets/`; both package tasks pick them up with no Gradle
change. `launcher/src/main/resources/lighting7.png` is the tray-icon placeholder — too small and
not OS-icon-shaped; inspiration, not source.

### `FU-DIST-NO-BUNDLED-JRE`

**Download the JRE at install time instead of bundling it** · **Rejected — decision record, do not
re-propose** · MSI slimming, 2026-08-18

Recurring suggestion: drop the ~59 MB `runtime/` and fetch a JRE on first run. Four independent
reasons not to, any one sufficient:

1. **It inverts a stated product goal.**
   [`completed/windows-distribution-plan.md`](completed/windows-distribution-plan.md) line 19
   defines the deliverable as launching the whole stack with "no external dependencies — no
   Postgres, no Docker, no node, **no JDK on the target machine**".
2. **It's a launcher rewrite, not a jpackage flag.** `resolveJavaExecutable()` in
   `launcher/.../LauncherMain.kt` resolves only `System.getProperty("java.home")` + `/bin/java` —
   no system-JVM discovery, no version gate, no fallback. A download/verify/unpack/pin component
   would have to exist and be correct before the first launch.
3. **A venue desk may have no internet when it is installed.** "The lighting desk won't start" is
   the worst possible moment to discover a missing prerequisite, and unlike a slow download it is
   not recoverable in the room.
4. **The MSI is unsigned and already trips SmartScreen.** A first-run downloader that fetches and
   executes a JVM makes that story strictly worse.

The defensible half — *trimming* the bundled runtime rather than removing it — was done:
`--include-locales` took 10.5 MB off. What remains is 1 MB; see `FU-DIST-JLINK-MODULES`.

### `FU-DIST-JLINK-MODULES`

**Replace the `java.se` aggregate with an explicit module list** · Trigger · MSI slimming,
2026-08-18

**Trigger**: only if the runtime needs to shrink — 1 MB is not a reason on its own. (The
`FU-DIST-KCS-RETIRE` precondition is met; the old jdeps workaround for the fork's `BOOT-INF/lib/`
layout no longer applies.)

Measured at **1 MB** of image (51 → 50 MB on JDK 26). Everything the surgery removes is `java.se`'s
small transitive tail — `java.xml.crypto` 0.66, `java.security.jgss` 0.55, `java.rmi` 0.22,
`java.sql.rowset` 0.20, `java.management.rmi` 0.08 MB — and it's all-or-nothing, because `java.se`
`requires transitive` each of them.

Candidate list: `java.base, java.compiler, java.datatransfer, java.desktop, java.instrument,
java.logging, java.management, java.naming, java.net.http, java.prefs, java.scripting,
java.security.sasl, java.sql, java.transaction.xa, java.xml, jdk.crypto.ec, jdk.localedata,
jdk.management, jdk.unsupported, jdk.zipfs`.

Non-negotiable, with the API forcing each: **`java.desktop`** (AWT `SystemTray`,
`javax.sound.midi`; drags `java.datatransfer` + `java.prefs`), **`java.sql`** (JDBC; drags
`java.xml` + `java.logging`), **`java.management`** and **`java.naming`** (reached *reflectively*
by Spring Boot and logback), **`java.net.http`** (the launcher's readiness probe and the update
checker), **`jdk.crypto.ec`** (TLS to GitHub), **`jdk.management`** (GC notifications, for the
`jvm.gc.pause` metric — without it the GC beans emit none).

Derive with `jdeps --multi-release 24 --ignore-missing-deps --print-module-deps` over
`lighting7.jar` and `launcher.jar`, unioned with the baseline above. **jdeps output is a floor,
never an answer** — reflection, `Class.forName`, `ServiceLoader` and JNDI are invisible to it,
which is exactly how the four reflective modules get reached. One-off measurement, not build
machinery.

**Gate before committing**: temporarily add `jvmArgs("--limit-modules", <list>)` to `tasks.test`
and run the whole suite — it simulates the trimmed runtime on a full JDK and exercises far more
than a boot smoke test. Then exercise each native-payload feature on a real install — DB
connection, MIDI enumeration, coremidi4j on Mac, and a keychain write via JNA. The failure mode is
a `NoClassDefFoundError` at the first use of one feature, which for a lighting desk can be
mid-show.

Note `jdk.charsets` (1.63 MB) is **absent** — `java.se` never included it and the shipped desk
works. Don't add it speculatively. (`jdk.management` was absent too until `jvm.gc.pause` needed it,
for ~0.2 MB.) And `jdk.localedata` stays
in the list: the shipped 10.5 MB saving is `--include-locales=en-GB,en-US`, a locale **filter**, not
a module removal. `FormatData_en_GB` lives in `jdk.localedata` rather than `java.base`, so dropping
the module silently switches every server-side `en_GB` date, number and currency to US forms —
wrong output, no exception.

### `FU-DIST-NATIVE-ARCH`

**Key the native excludes by architecture as well as OS** · Trigger · MSI slimming, 2026-08-18

**Trigger**: the MSI needs a final couple of MB, or a second architecture ships.

~2.9 MB more on Windows. `nativePayloads` in `build.gradle.kts` is keyed by OS only, so the
Windows jar keeps all four sqlite arches (`x86_64`, `x86`, `aarch64`, `armv7` — 3.7 MB) and all
three `com/sun/jna/win32-*` arches, though the MSI is x64.

Watch the hyphen when writing patterns: `com/sun/jna/win32-x86-64/` is a native payload, while
`com/sun/jna/win32/` is a Java package of 12 `.class` files that must always ship. The trailing
hyphen in the JNA prefixes is the only thing drawing that line.

Deferred deliberately: a second axis on the table for a third of what the OS key gave, and it
would arch-lock the jar in a way the `-windows-x64` filename only implies. If done, keep
`win32-x86-64` **and** the x64 sqlite dll — `docs/windows-updates.md` notes x64-under-emulation on
Windows-on-ARM as supported, and the readiness timeout override exists for it.

---

## Desk screens

### `FU-SCREENS-LAYOUTS`

**Saved screen layouts** · Trigger · Multi-screen plan §8, 2026-09-16; entered 2026-09-17

Cited by CLAUDE.md and the multi-screen plan since session 2 of that plan, never entered here. The
Screens sheet shows every signed-in window with its view, follow flag and (since the busk-further
plan) its per-view options, and every one of those is settable remotely — but only one window at
a time. A *layout* would name a whole arrangement (Screen 1 on Busk in Rig focus, Screen 2 on
Position pads, the iPad following) and recall it in one gesture. It needs a table (portable, with
the sync decision made), a match rule between saved windows and connected ones (by name, the
same rule the MIDI targets use — see `FU-WINDOWS-NAME-ADDRESSED-BINDING`), and a decision about a
window the layout names that is not connected (`FU-WINDOWS-SHOW-OFFLINE`).

**Trigger**: an operator asks to save and recall a whole arrangement of windows.

### `FU-WINDOWS-NAME-ADDRESSED-BINDING`

**A MIDI target names a window by name** · Trigger · Busk-further plan §8, D14, 2026-09-17

`BuskFocusSet` and `BuskSheetToggle` name their window by registry name because a binding cannot
hold a socket-minted row id. Duplicate names are allowed (multi-screen plan D9) and the press
reaches every row of the name. That is right for a duplicated tab — the operator meant "that
screen" — and wrong for two screens that happen to share a name. If it ever matters, the fix is
a stable per-window identity a binding can carry (the client-minted `windowId`, which a
duplicated tab also shares) or a rename prompt when a second window announces a taken name.

**Trigger**: two windows of one name and a MIDI focus button that should reach only one.

### `FU-WINDOWS-SHOW-OFFLINE`

**A `windows.show` aimed at a disconnected window is lost** · Trigger · Multi-screen plan §8,
2026-09-16

`windows.show` / `.rename` / `.fullscreen` are broadcast verbatim to every socket and acted on by
the window whose row id they name (plan D11) — no session lookup, so no handler has to know
whether that window is connected. A command sent while its target is away therefore matches
nobody and is gone.

That is deliberate and it is *visible*: the target's `view` in `windows.state` does not move, so
the Screens sheet shows the gesture did not land. It only bites once someone expects to line a
screen up before waking it — "put Screen 2 on Busk" on a desk whose second screen is asleep.

The fix is a per-window `requestedView` in the registry: `windows.show` writes it for an id it
knows, whether or not that socket is live, and the target reads it on its next announce and
navigates once. It needs a rule for staleness (a `requestedView` an hour old is not an
instruction) and one for who clears it — most likely the target, in the same announce that acts
on it.

**Trigger**: a `windows.show` lost to a disconnected target actually matters to the operator.

### `FU-WINDOWS-RETIRE-SOURCENAME`

**Retire `selection.set`/`.toggle`'s `sourceName` and `SocketScope.windowName`** · Ready ·
Multi-screen S2, 2026-09-16

Session 1 shipped a name-only window identity so the desk chip could read *from Screen 1* before a
registry existed: `selection.set` and `selection.toggle` carry an optional `sourceName`, remembered
on `SocketScope.windowName`. Session 2's `windows.announce` supersedes it — `SocketScope.window`
wins wherever both exist, and only it carries an id.

The stub stays until lighting-react's session 2 announces, because between the two commits the
chip must keep working from the frontend that is deployed. When it lands: delete the two optional
fields, `SocketScope.windowName`, and the fallback arm of `SelectionSocket.selectionSource`, then
the `sourceName` assertions in `SelectionSocketTest`, `WindowsSocketTest` and
`SocketMessageWireFormatTest`. One clean removal, no compatibility window — there is one client,
in one adjacent repo (the WS doc's "normalize hard, no aliases").

**Unblocked 2026-09-16**: lighting-react's session 2 announces and sends no `sourceName` on any
write. Ready to delete; nothing on the client side reads or writes the field.

### `FU-SCREENS-LAN-URL`

**A GET route for the desk's LAN address, so *Copy link for another device* can mint it** · Trigger ·
Multi-screen S2 (lighting-react half), 2026-09-16

The Screens sheet's *Copy link for another device* mints `<origin>/?window=<name>` from the tab's
own `window.location.origin`. The desk's LAN-reachable addresses are computed server-side per call
(`auth/ResetUrls.kt`'s `buildLanUrls` — the request's `Host`, else a site-local
IPv4) and exposed only inside the device-login and password-reset responses, both of which mint a
token as a side effect, so the sheet cannot ask for the address alone. A desk screen opened at
`http://localhost:8413/` — which `docs/desk-screens.md` says it must be — therefore copies a link
that names the desk to itself; the sheet says so under the button rather than guessing.

Fix: a small authenticated `GET /auth/lan-urls` (or a field on `auth/status`) answering
`buildLanUrls("/")`'s primary and alternates with no token; the sheet then mints the LAN link and
lists the alternates under it, as `DeviceLoginSection` does. Needs a desk restart, which is why it
was not folded into the client session.

### `FU-WINDOWS-OWN-ROW-ID`

**A window infers its registry row instead of being told it** · Trigger · Multi-screen S2,
2026-09-16

`windows.state` lists every window by its socket-minted `id`, and `selection.state`'s `source.id`
names one of those rows — but a window is never told which row is *its own*. It infers it by
matching the client-minted `windowId` it holds in `sessionStorage` against the list.

That inference is exact only while `windowId` really is unique per window. Two cases break it, and
they are not equal. A `window.open`'d child **clones its parent's `sessionStorage`**, so *Open a
window on… Display 2* produced twins on first use — multi-screen session 2.5 fixes that at the
source by minting a fresh `windowId` whenever `?window=` is present at boot. What remains is
right-click *Duplicate Tab* on a URL whose `?window=` was already stripped: operator-initiated,
rare, and exactly what D9 says should happen — two rows, two windows.

The residual damage is cosmetic and confined to self-identification: the desk chip reads *Desk*
("I moved it") when the twin moved the selection, and the Screens sheet's *this window* marker
may land on either row. Nothing mis-targets — `windows.show` / `.rename` / `.fullscreen` all
address a specific row id and stay precise.

The fix is server-side and small: the `windows.announce` handler unicasts the minted row id back
to the announcing socket (a `windows.identity {id}` frame, or the same row echoed), and the client
stores it instead of matching. It retires the inference rather than patching it, and it is the
only way a twin can be distinguished at all — no client-side heuristic can separate two contexts
that agree on everything the client can see.

**Trigger**: an operator duplicates a desk tab and the chip attributes the twin's write to itself.

### `FU-LAUNCHER-SCREEN-POSITION`

**The two desk windows should remember which display each opens on** · Trigger · Multi-screen plan
§8, 2026-09-16

*Open Screen 1* / *Open Screen 2* spawn `msedge.exe --app=http://localhost:8413/?window=Screen%20N`
(`launcher/DeskScreens.kt`) and let the browser place the window, so the operator drags one across
after every cold start.

Windows: add `--window-position=<x>,<y>` (and `--window-size`) from a layout the tray remembers —
which needs somewhere to keep it (the launcher has no config file today) and a way to learn it,
most plausibly from the window's own `screenX`/`screenY` reported back through the registry rather
than from anything the launcher can see.

Mac: the tray has no screen items at all, because Safari has no `--app=` and *Add to Dock* is the
route. Desk check S2.7 answers the prerequisite — whether Safari will hold two Dock apps of one
origin with two `?window=` start URLs, and whether it keeps the query on launch. If it does, the
macOS tray can gain *Open Screen N* items that `open -b <bundle>` them; if not, the items stay
omitted rather than half-built.

**Trigger**: the drag-across after a cold start becomes an irritation, or S2.7 finds a stable
Safari bundle name.

---

## Cloud sync

### `FU-SYNC-CHILD-UUID-CHURN`

**Child rows keep their uuid across an edit** · Ready · Cloud sync; logged 2026-10-14

A Look's rows and FX (`writeLookChildren` in `routes/projectLooks.kt`) and a cue's layers,
ad-hoc FX, attribute assignments and script hooks (`writeCueChildren` in
`routes/projectCuesHelpers.kt`, venue-visit R2.2) are reconciled by natural key on every write,
`pairByKey`, so a one-value edit is one changed record in the sync diff. The same
delete-every-child-then-recreate pattern still mints a fresh uuid for every row of a palette (the
palette `PUT` in `routes/projectPalettes.kt`, `createPaletteRows`).

Not a conflict source — the three-way diff hashes whole records — but the git diff, the conflict
view and the history read every such edit as "all rows replaced". Give it the Look's treatment
with its own natural key (`docs/cues-engineering.md` §"Key Design Decisions" has the cue's).

### `FU-SYNC-AUTOSYNC-RUN-FAILED-ROWS`

**An auto-sync tick writes a false or doubled `RUN_FAILED` row** · Ready · Found by flaky-tests
session 8, 2026-11-30

Two ways the catch-all in `AutoSyncScheduler.classifyTick` puts a wrong row in the activity feed:

- **Doubled.** A failure that is not a `SyncException` writes `RUN_FAILED` twice: once in
  `RemoteSyncEngine.runSync`'s own catch (`UNKNOWN_CODE: …`) and again in the catch-all
  (`Unexpected error: …`). The catch-all's comment, that nothing else writes a row for this path,
  is stale.
- **False.** A tick whose blocking call (JDBC, JGit on `Dispatchers.IO`) fails after its loop was
  cancelled by `reschedule` or `stop` reaches the catch-all with an ordinary exception rather than
  a `CancellationException`, so it writes `RUN_FAILED` for a run nobody wanted to finish.

Fix: drop the catch-all's row where the engine already wrote one, and write none once the loop's
job is cancelled. `AutoSyncSchedulerShutdownTest` has the seams (an injected `scope` and `runSync`)
for both cases.

### `FU-SYNC-TOMBSTONE-GC`

**Tombstone garbage collection** · Trigger · Cloud-sync Phases 7–8, deferred 2026-05-01

`tombstones/{tableName}/{uuid}.json` files (~25 bytes each) plus their `sync_state` rows
accumulate forever. GC is tree-size optimisation, not correctness — but the *safety analysis* is
the load-bearing part.

**Why pure age-based GC is unsafe.** A naive 90-day cutoff resurrects records on installs offline
longer than the cutoff: an install catching up after 6 months sees `live record locally, no remote
file, no sync_state row` and treats it as brand new, pushing it. That's the exact resurrection the
tombstone prevented — see
[`RemoteSyncEngineTombstonePropagationTest`](../../src/test/kotlin/uk/me/cormack/lighting7/sync/RemoteSyncEngineTombstonePropagationTest.kt).

**Safe shape.** Extend `installs.json` so each install records the commit SHA and timestamp it
last synced to. GC only tombstones whose path's last touch
(`git log -1 --format=%ct -- tombstones/{table}/{uuid}.json`) predates the *oldest* install's
last-synced timestamp. That's a `formatVersion` bump (new required field on the install registry)
plus a migration for in-flight repos. Simpler escape hatch: drop installs from `installs.json`
after N months without a push, GC below every remaining install's low-water mark, and document
that reviving a long-dormant install needs a clean clone.

**Where it lives.** A `SyncMaintenance` coroutine in
[`sync/`](../../src/main/kotlin/uk/me/cormack/lighting7/sync/), started from
`Application.module()` parallel to `AutoSyncScheduler`, ticking daily over every
`sync_configs.enabled = true` project — not just auto-sync ones, since manual-sync projects
accumulate tombstones too. A manual
`POST /api/rest/projects/{id}/sync/maintenance/gc-tombstones` surfaces the same operation for
operators and tests.

**Ordering is an invariant.** Per project: (1) snapshot a commit that `git rm`s the tombstone,
(2) drop the matching [`sync_state`](../../src/main/kotlin/uk/me/cormack/lighting7/models/syncState.kt)
row. Reverse order leaves a snapshot with no `sync_state` row, re-arming carry-forward
(`SnapshotEngine.snapshot` only writes tombstones for records that *have* one), so a peer behind
would resurrect the deletion.

**Trigger** (any): `find tombstones -type f | wc -l` exceeds ~1000 on a real working tree; an
operator reports tree-size pain or `git gc` reclaiming nothing; or a delete-heavy migration is
planned and the operator wants a clean tree before pushing.

### `FU-SYNC-JGIT-STRESS-BENCH`

**JGit memory stress benchmark** · Trigger · Cloud-sync §Risks, revisited 2026-05-01

The design doc flagged "JGit memory on large projects with thousands of cues" as a Phase-5
stress-test item; Phases 5–8 landed without a fixture. The dominant cost during `runSync` is
[`JGitClient.walkTree`](../../src/main/kotlin/uk/me/cormack/lighting7/sync/JGitClient.kt)
materialising every blob into a `Map<String, String>` — bounded by ~2× the working tree's blob
size resident at peak. Invisible at real deployment scale (tens to low hundreds of cues); the risk
is the speculative "thousands" tier.

**Harness shape**: a new test under
[`src/test/kotlin/.../sync/`](../../src/test/kotlin/uk/me/cormack/lighting7/sync/) seeding
N cues × M stacks × K assignments at ~5 KB per cue JSON (N = 1000 / 5000 / 10000); a full
`RemoteSyncEngine.runSync` against a local bare repo (same pattern as `JGitRemoteTest`, no
network); peak heap via `totalMemory() - freeMemory()` at phase boundaries (post-fetch, -diff,
-apply, -push) or a JFR recording; one `[stress]` log line per size with peak heap, wall-clock and
allocations. Gate on `-Dsync.stress=true`, mirroring the `dmx.benchmark` / `fx.benchmark`
precedent in `build.gradle.kts`.

**Likely fixes if a threshold is hit**: stream blobs through `walkTree` instead of materialising
every body, or shallow-clone the working tree if push-history walking isn't needed. Both are real
engineering, hence not pre-empted.

**Trigger** (any): a real project hits ~1000 synced records; `runSync` exceeds 5 s; or sync OOMs
in the field. The speculative threshold sits in
[`sync-engineering.md`](../sync-engineering.md) §Operational notes.

### `FU-SYNC-STREAMING-PROGRESS`

**Streaming sync progress (fetch %, conflict count)** · Trigger · Cloud-sync §Risks, revisited
2026-05-01

`runSync` emits exactly one terminal WS message per cycle: `cloudSyncDone` / `cloudSyncFailed` /
`cloudSyncConflictsPending`. Intermediate progress was punted on the basis that data volumes don't
justify the ceremony, and for typical projects the whole `cloudSyncStarted → cloudSyncDone`
interval is sub-second.

**Trigger**: an operator reports the sync UX feels unresponsive, **or** a real project's cycle
consistently exceeds 5 s. Either means someone is staring at a non-progressing spinner. No design
sketch needed pre-emptively — the wire shape follows the actual unmet case.

### `FU-SYNC-ORDINAL-DOUBLE`

**Double-precision ordinals for concurrent inserts, beyond cue stack entries** · Trigger · Cloud-sync
§Ordering; re-logged 2026-07-23, narrowed 2026-10-16

The design (and `sync-engineering.md` §"Ordinal contract") specifies `ordinal: Double` in place of
`sortOrder: Int` on the ordered tables, so two installs inserting into the same position pick a
midpoint instead of colliding, tiebroken by UUID. **Cue stack entries have it** since `formatVersion`
32 (cue model plan session 3, P6): one `cueStackEntries/` file per entry, a midpoint on insert, a drag
rewriting one file, ties ordered by uuid (`ENTRY_ORDER`, `writeEntryOrder`). **Every other ordered
table still carries `sortOrder: Int`**: the stacks themselves (`cueStacks/`), a cue's children
(layers, attribute assignments, ad-hoc FX, triggers, scenery, events), Look and palette rows, the
busk layout and rig, riggings, regions, scene elements, viewpoints and patches. Exports sort those by
`(sortOrder, uuid)` for deterministic output.

Consequence: two installs each inserting a stack "between Act 1 and Act 2", or a layer into one cue,
isn't a conflict (distinct UUIDs) but both land on the same integer `sortOrder`, so merged ordering is
decided only by the UUID tiebreak, and an integer renumber rewrites every later record. Fine for
solo-multi-machine use; bites once two people routinely reorder the same list.

**Shape**: per table, an `ordinal: Double` column, the DTO field swap, a `formatVersion` bump (the next
number free) whose reader converts an older archive's `sortOrder` in place — as v32 reads a v5–v31
archive's cue places — and midpoint-pick insert logic in the routes creating ordered rows
(`planEntryOrdinals` is the pattern).

**Trigger**: two installs report stacks or cue children landing in a surprising order after a merge,
**or** a `formatVersion` bump is already planned for one of those tables — do it in the same bump.

### `FU-SYNC-FORMAT-MIGRATIONS`

**Repo-format migration framework** · Blocked (needs a real breaking bump) · Cloud-sync §Format
versioning; re-logged 2026-07-23, version numbers corrected 2026-10-16

Both the design and `sync-engineering.md` reference migrations at
`sync/migrations/V{n}_to_V{n+1}.kt`, run on pull before the three-way diff. **The directory does
not exist.** Today the importer takes any archive from `MIN_SUPPORTED_FORMAT_VERSION` (5) to
`SUPPORTED_FORMAT_VERSION` (32) and refuses the rest with 422 (`ProjectImporter.loadAndValidateArchive`;
a pull checks the remote's number first, `FORMAT_TOO_NEW`). Every bump since v5 has been additive or
read in place: an older field defaults, and where a shape moved the reader takes both — v32 builds a
v5–v31 archive's cue stack entries from its cue files (`CUE_ENTRIES_FORMAT_VERSION`). Only v5, which
collapsed presets into Looks, refused older archives outright (`minReader` 5), on the rationale that
the project hadn't shipped beyond the dev box.

That shortcut stops being acceptable once >1 install exists in the field and a breaking bump
ships: without a reader for the previous version, every peer must upgrade in lockstep or lose
access to the repo.

**Shape**: a `SyncMigrations` registry keyed by source version, a `migrate(sourceDir,
fromVersion)` step invoked from both import entry points before validation/diff, and per-version
transformers. The `formatVersion.json` `minReader` field already exists to gate truly-breaking
changes.

**Unblock when**: a bump is planned that cannot be read in place — one that moves `minReader` (e.g.
re-nesting cue children under their stack folder) — **or** a second install needs to read a repo
written by a newer one.

### `FU-SYNC-FETCHING-STATE`

**Observe crash-mid-fetch via a `FETCHING` session** · Trigger · Cloud-sync Phase 6 deferral;
re-logged 2026-07-23

`SessionState.FETCHING` is on the enum and documented as reserved, but nothing writes it. `runSync`
opens no session until conflicts are found, so a crash during fetch/classify/snapshot leaves no
row — the mutex releases and the next run starts clean. That's *safe* (the FF and auto-merge
reorder work covers the DB/git corners) but invisible: no audit breadcrumb, no "a previous sync was
interrupted" in the UI.

**Shape**: open a `FETCHING` session at the top of `runSync`, transition it through the existing
states, and extend `ConflictSession.recoverFromCrash` to reap stale `FETCHING` rows on startup
(log + drop, since nothing was applied).

**Trigger**: an operator reports a sync that "just stopped" with no log trail, **or** the
activity-log feed is being extended and a `SYNC_INTERRUPTED` breadcrumb would be cheap alongside.

### `FU-SYNC-FIELD-LEVEL-MERGE`

**Field-level conflict granularity** · Trigger · Cloud-sync three-way-diff design; re-logged
2026-07-23

Conflicts are detected and resolved at **whole-record** granularity — the diff hashes each
record's entire canonical JSON. Two installs editing *different fields* of the same cue (one the
name, one the fade time) is an `EDIT_EDIT` the operator must resolve by picking a whole side or
hand-merging via MANUAL, even though a field-level merge would be unambiguous.

Fine at current scale; friction if two people routinely co-edit the same records. A field-level
three-way merge (diff key-by-key, auto-merge disjoint edits, surface only same-field
disagreements) would cut the conflict rate but adds real complexity to `ThreeWayDiff`, the
resolution model and the conflict UI.

**Trigger**: operators report frequent conflicts on records where the two sides "obviously"
touched different fields.

### `FU-SYNC-MANUAL-MULTIFILE`

**MANUAL resolution for scripts + richer editors** · Trigger · Cloud-sync Phase 6/7; re-logged
2026-07-23

MANUAL resolution only works on records serialising to a single file. `isManualEditAllowed`
returns false for multi-file records — currently just `scripts` (`scripts/{uuid}.kts` +
`scripts/{uuid}.meta.json`) — and for `DELETE_EDIT` conflicts. So a script edited on both sides can
only be resolved whole-side; the user can't hand-merge the body. The conflict DTO carries
`manualEditAllowed` so the UI hides the option cleanly, but the capability gap remains.

**Shape**: a multi-file-aware MANUAL editor (body textarea + meta fields, or two panes) and a
resolve/apply path accepting a per-file payload map instead of a single `manualValueJson`. Worth
pairing with any broader "richer per-table conflict editors" work.

**Trigger**: an operator hits a same-script conflict and wants parts of both sides, **or**
conflict-resolution UX is being reworked anyway.

### `FU-SYNC-BINDING-PAYLOAD-UUIDS`

**Cue-stack lookups are project-blind** · Trigger (correctness, latent) · Code review of the
project-clone rewrite, 2026-07-27; **first half landed** in session 1 of
[`midi-surface-plan.md`](completed/midi-surface-plan.md) (sync `formatVersion` 11)

What landed: `FireCue` / `CueStackGo` / `Back` / `Pause` carry a `cueUuid` / `stackUuid` beside
the int, `ControlSurfaceBindingService` fills it on every create and update, `BindingHealthEvaluator`
and `DefaultSurfaceActions` resolve by the uuid alone when one is present (a uuid that resolves to
nothing **drops** the press rather than falling back to the int), and `ExportUuidRemapper`'s blind
substitution rewrites it on a clone. A clone or a cross-install import therefore keeps its cue
bindings; only a row written before v11 still carries a bare int and must be rebound or re-saved.
See `docs/sync-engineering.md` §"Version 11".

What remains — the second half, worth doing on its own merits: `CueStackManager.fireCue` does
`DaoCue.findById(id)` with **no project check**, and its stack equivalents likewise. The surface
no longer reaches them with a foreign int (the uuid gate is in front), but the REST callers still
can, and in the pre-init window (`buildBindingHealthContext` returns null, health defaults to
`Ok`) a pre-v11 row's press still dispatches a bare int. Project-scope the lookups so a stale id
can never reach another project's row.

**Trigger** (any): an operator reports a wrong cue firing after a clone or import; any work in
`CueStackManager`'s lookup paths; or the int is dropped from the payload at a later
`formatVersion`, which makes the runtime uuid-only and this the last int-addressed path.

---

## Testing

### `FU-TEST-FX-BENCH-CI-GATE`

**`FxEngineBenchmark` CI regression gate** · Trigger · Cue-authoring Phase 5, deferred 2026-04-22

The benchmark ships track-only; the plan called for a fail-on-regression gate at ±20% against a
committed baseline.

**Trigger**: collect a week of baseline numbers across dev and CI hardware first. 20% is a guess —
real tolerance depends on how jittery the allocation counter and `measureNanoTime` are on the
actual runner, and without that study a fixed threshold either flakes constantly or catches
nothing.

**Widened 2026-08-24** by the backend sweep's C0: the harness now has three scenarios
(`[beat]`/`[wall]`, `[chase-beat]`/`[chase-wall]`, `[crossfade]`), so the baseline to collect is
five summary lines, not two — and the two wall-clock windows are the jittery ones, since
`processWallClockTickSuspend` takes `deltaMs` from the real clock. First numbers are in
`docs/testing-engineering.md` §"Recorded baselines"; note `[beat]` already reads ~45% faster than
the 2026-04-22 capture on unchanged code, which is itself the argument for the variance study.

### `FU-FE-SHARED-LOOK-EDIT-GUARD`

**The shared-Look edit guard was never implemented** · Ready · Noticed during desk-simplification
session 2b, 2026-08-23

Session 2's §"Rules that must hold" says: *"Editing a shared Look edits it everywhere, and this must
be said at the moment of the first edit, not in a tooltip. **Duplicate for this cue** is the primary
action, not 'change all 9 layers': retuning one cue is the common intent, and the other reading is
the one an operator cannot undo across nine cues."*

Nothing implements it. `grep` for the affordance or for a usage count finds no call site, and no
sheet or dialog offers the choice — a layer-scope edit goes straight to `PUT /looks/{id}` and
republishes every cue layering that Look, silently.

This is **2a's rule, not 2b's** (it does not mention the lock, so it fell on the near side of the
split), which is presumably how it was missed: 2a shipped the live-write path that makes it
necessary. Recorded rather than absorbed because 2b was already the larger half.

**Needs first**: a usage count at the point of edit. §6 of the plan already flags that — *"if that is
not already cheap to ask for, log it rather than fetching a Look's full detail per keystroke"*.

**Taken by** session 2 of [`looks-in-cues-plan.md`](looks-in-cues-plan.md), with *Keep it in this cue* as the
first choice in place of *Duplicate for this cue*. The count is already on the Look's answer (`usedByCueIds`).

### `FU-FE-CUEGRID-PER-CELL-LAYER`

**A cue row fed by two layers shows no layer at all** · Trigger · desk-simplification session 2a,
2026-08-23

`CueValueGrid.layerFor` collapses a whole row to one name — `names.size === 1 ? name : null` — so a
head whose colour came from *Warm Wash* and whose dimmer came from *Half Up* renders **no** `Layers`
glyph, exactly like a head no layer touched. Zero and two are the same answer, and the more
interesting case is the one that disappears.

The programmer's own grid does not have this problem: it marks **per cell** and has a `mixed` state
for a cell more than one layer contributed to (`CellLayer.mixed`, drawn muted). The cue grid marks
per row because that is where there was space at `h-8` with the name column already truncating.

The fix is per-cell attribution — `buildStaticRows` already returns `layerByKey` keyed by
`(target, attribute)`, so the data is there; it is the row-level `layerFor` and the single glyph in
the name cell that throw it away. Either move the glyph into the cell (as the programmer does) or
give the row a "2 looks" marker.

**Not the paired-slider bug it was first reported as.** A review flagged this as "a position paired
from two axis sliders never picks up the glyph"; that is wrong. `resolutionAttributeNames` yields
`['pan','tilt']` for such a cell and the cook names those same two attributes, so they match. The
real loss is the multi-layer row.

**Trigger**: an operator reads a cue drawn from two looks and concludes neither is involved. On a
show whose cues each layer one look, this never fires.

---

### `FU-FE-FILTER-FLEX-SPLIT`

**Row B's filter is given half the width it asks for, because a decorative spacer competes with
it** · Ready · found by the review of `PD-SOURCE-TRUNCATION` / `PD-FILTER-PLACEHOLDER-CLIP`
(`7b33420`), 2026-09-10

`ProgrammerGrid`'s row B draws the filter field as `min-w-0 max-w-[340px] flex-1`, and a few
siblings later draws `<span className={cn('flex-1', leading && 'hidden')} />` — a spacer whose only
job is to push `Groups` and `Columns` to the right end of the row. Two `flex: 1 1 0%` siblings
**split** the row's free space rather than one of them taking it, so the field never reaches its own
`max-w-[340px]` intent at any width: measured at a row B of 664px it is ~122px wide where the row's
genuine leftover is closer to ~260px.

This is the same bug the kit's own comment already names **for the other arm** — the note on the
verbs in `sheet/SelectionBar.tsx` explains that `ml-auto` is used there precisely because "a spacer
here silently stole roughly half the scroller's width" (the scroller was the programmer's palette
strip, retired by the programmer-toolbar plan's session 1). The default arm of row B was never
given the same treatment, and nothing pointed at it because the field simply looked small rather
than broken.

It surfaced as the *cause* of `PD-FILTER-PLACEHOLDER-CLIP` being worse than it needed to be: the
placeholder needs 96px, and a field getting about half the slack runs out of room at roughly twice
the row width an unstarved one would. Don't take a second number from that sentence — the point is
the factor, and the crossover itself has to be measured (see below).

**Fix**: delete the spacer and give the right-hand group `ml-auto` — an auto margin is resolved
after flex growth, so it takes the whole slack when the field is absent and exactly nothing when it
is there. `ProgrammerSourceStrip`'s busking arm was converted this way in `7b33420` and is the
worked example.

**Then re-measure the filter's `@[800px]` threshold**, which is the reason this is worth doing
rather than leaving. That threshold is where the field gives way to the search icon over a popover,
and it was set against the *starved* field; an unstarved one fits its placeholder a good deal
narrower, so the field could stay on the row across a band where it is currently an icon. The two
numbers to re-take are the ones the comment there records: the placeholder needs 96px, and the field
had ~113px at a row B of 800. Do not move the threshold without re-measuring — the comment in that
file deliberately declines to quote a crossover figure, because two sweeps of it disagreed by ~30px
depending on how the width was forced.

---

### `FU-STAGE-HAZE-FOLLOWS-HAZER`

**The Stage view's haze is a constant, not the hazer's output** · Trigger · stage-view plan
session 3, 2026-09-30

Session 3 was to make the beams' haze follow the hazer's DMX instead of `washConfig.ts`'s
`HAZE_LEVEL`. Nothing in a rig says which fixture is the hazer: the Commemoration Hall's is a
`GenericDimmerFixture` (the class's docblock lists "1-channel hazers" beside PARs and house
lights), and no patch, group or fixture type carries
a hazer role. Picking one by key or name would be inventing an identity, so the session left the
level alone and gave each window a *Haze* toggle in the View menu instead
(`frontend/src/components/stage3d/scene/sceneView.ts`).

**Trigger**: a rig can name its hazer — a typed fixture (a hazer mode with an output and a fan
channel), or a role on a patch. **Then**: the volume shader's haze level reads that fixture's output
on the window's vis source (so Blind and Next GO preview it), with the constant as the fallback for
a rig that names none; the View menu's Haze extent stays as the window's override. The haze governor
(`scene/hazeGovernor.ts`) is unaffected — it scales march steps, not the level.

### `FU-LANTERN-LIBRARY-HALL`

**The lantern library is seeded from datasheets as remembered, and the hall's own list is unknown**
· Trigger · stage-view plan session 7, 2026-09-30

Session 7 shipped `src/main/resources/lanterns/library.json` — 26 lanterns, with the plan's defaults
(Source Four 19° for a `PROFILE`, Cantata F for a `FRESNEL`, Par 64 CP62 for a `PAR`) — because
§11 Q4, *which lanterns does the Commemoration Hall own?*, is still open. Each entry's beam, field,
zoom, oval, lens and dimensions were written from memory of the maker's datasheet, which the entry's
`source` names; none was checked against the sheet.

**Trigger**: Chris answers Q4. **Then**: add or correct the hall's lanterns, set `defaultFor` to
what the hall hangs most of each kind, and check every entry's numbers against its datasheet in the
same pass (`LanternLibraryTest` refuses a library that would draw wrong, not one that is merely
inaccurate). Patches that name a lantern keep it; the default move changes only units that name
none.

### `FU-STAGE-FOCUS-ON-POOL`

**Blades are dragged on the focus card, not on the pool** · Trigger · stage-view plan §8, recorded in
session 7, 2026-09-30

The Focus tab draws a cross-section of the gate beside the Stage (`GatePreview`) and its sliders move
the blades, with the Stage redrawing the cut live. The record's item 10 also imagined grabbing a
blade's edge on the pool itself. **Trigger**: an operator focuses a rig from the Stage view and
reaches for the pool. **Then**: a handle per blade on the landed pool, solved back into the head
frame — the inverse of `beamMask`'s blade line through the surface's plane.

### `FU-STAGE-SURFACE-LOOP-COST`

**Unmeasured costs in the surface-light loop: three, session 7's fourth, fixture-optics session 4's measured fifth, stage-light sessions 3's and 4's sixth and seventh, and UV light session 2's eighth** · Trigger ·
stage-view plan sessions 6–7, 2026-09-30

Session 6's review left three notes it could not measure in a container: dark elements still raycast
in the multi-element loop, fixture housings run the full surface-light loop (every light, every
fragment), and `LightTable.set` marks the texture dirty on every write. Session 7 adds a little to the
second: every light's edge and iris are unpacked from one float (`unpackEdgeIris`), and a light with
a blade in evaluates four half-plane cuts (skipped when every blade is out). Fixture-optics session 4
adds a fifth, measured this time on SwiftShader (not a GPU): the frame rebuilt from `(cos, sin)` in a
basis made from the axis and a `fwidth` per fragment (+2–3 % of a frame with no gobo landing, against
`main`), and a gobo light's atlas reads (+8 % with three gobo pools over most of the canvas) — not
material, so *Gobos on surfaces → Selected heads only* stays off by default. Stage-light session 3
adds a sixth: every lit fragment, housings included, now runs the box test over its light's collider
list, and every pack of the light table re-culls each light's list on the CPU (`cullLightColliders`)
and uploads it — every frame a head moves; measured per list entry on the occlusion bench, the iPad
pays six to seven times the Mac, and the View menu's *Box shadows* caps it per browser. Stage-light
session 4 adds a seventh: a finish's lobes (Oren–Nayar, a sheen, GGX), per light per lit pixel and
compiled in only where a finish carries them — on the desk Mac's GPU about one skipped box entry for
a two-lobe finish (`FU-MANUAL-STAGE-LIGHT-BUDGET` step 7 has the bench numbers and what the iPad
owes). UV light session 2 adds an eighth, only on a finish with a UV glow (`GLOW`): one more texel
fetch and a sum, per light per lit pixel. Measured on SwiftShader (not a GPU): on the occlusion bench
(`?only=lobes`, its `glow` row) about +8 ms on a 203 ms frame under 12 lights, the mean of three runs that
ranged from −7 to +17 ms, against about +37 ms for the sheen; in `?profileHarness=uv`, whose cloth and
six balls glow, no difference from the same scene with no glow (about 300 ms a frame, runs 20–30 ms
apart). Not measured on a real GPU, nor on the Hall model. **Trigger**:
the Safari and iPad pass finds the budget short. **Then**: measure the three first — a housing could take a
cheaper loop (it is lit, not a receiver of pools), a dark element could skip its reach, and `set` could
compare before dirtying — before cutting steps from the march.

### `FU-STAGE-QUALITY-TIER`

**Shadows of meshes** · Trigger · stage-view plan §8, 2026-10-01

The surface shader lands every light as a pool through one loop over the light table, and since the
stage-light plan's session 3 every scene **box** casts a shadow: each fragment tests the segment to
the lamp against the colliders in that light's cone (`frontend/docs/stage-vis-engineering.md`
§"Light lands through one surface shader"). Since the scrim plan's session 3 a box may also
**transmit**: the test multiplies by a net's `open(θ)` and passes a cut cloth's holes through its
mask, so a cloth's shadow is a share and follows its cut edge (§"Painted cloths") — a shadow map here
would have to carry that share too. What casts none is anything that is not a collider — a
fixture's body, a seat, a GLB mesh (`FU-STAGE-GLB-IMPORT`) — and a box's shadow is square however
round the thing it stands for. The haze still stops at the landing planes. The design record's
§"Lighting the room" sketched a quality tier: shadow maps for up to four selected heads, and gobos
projected by sampling the existing gobo atlas in light space — the gobo half landed on every surface
without a tier in [`fixture-optics-plan.md`](completed/fixture-optics-plan.md) session 4 (D10,
`frontend/docs/stage-vis-engineering.md` §"Gobos on surfaces"). **Trigger**: an operator needs to see a
mesh's shadow land — a body, a seat, an imported model — or a round one. **Then**: an opt-in tier per
window (the View menu), budgeted like the light table — a
shadowed `SpotLight` needs a shadow map each, so the four-head cap is the design, not a starting point.
The gobo pass's *Selected heads only* switch is the precedent for narrowing a cost to the selection.

### `FU-STAGE-BOUNCE-FILL`

**One-bounce fill from a landed pool** · Trigger · stage-light plan §8, 2026-10-06

Since stage-light session 2 a finish reflects its own albedo under an exposure, so a pool on a white
cyc or a pale deck is bright and everything round it stays as dark as the room: nothing a pool lands
on lights anything else. In a theatre a cyc wash fills the stage floor and the downstage faces in
front of it, and a pool on a pale floor lifts the legs beside it. Session 4 gave finishes lobes and
left this out: its cost is a light per pool, and the light budget is already the machine's limit.
**Trigger**: a plot reads wrong because a bright cyc or floor pool lights nothing round it — a cyc
state that looks like a lit cloth in a black void. **Then**: a virtual light per landed pool,
written by the director beside the beam's own row — at the landed point, facing out of the surface,
a wide cosine lobe coloured by the light × the hit finish's albedo — packed after the real lights so
the budget drops bounces first, and drawn by no beam. `landedPoints.ts` and the director's `SurfaceHit`
already know where a beam lands and on what; the finish would have to ride the collider.

### `FU-SCENE-IMAGE-WEBP`

**WebP uploads for painted cloths** · Trigger · scrim plan P3, 2026-10-09

The scene-image store takes PNG and JPEG only (`state/SceneImageStore.kt`), because the JVM's
`ImageIO` decodes both with no new dependency and no native payload, so the `nativePayloadOs`
verifier stays untouched. WebP is refused as `SCENE_IMAGE_INVALID` on the REST upload, the element
sheet and `upload_scene_image` alike. **Trigger**: a designer's files arrive as WebP and converting
them first is a real cost. **Then**: a pure-JVM WebP reader (no native code — check the jar's
`nativePayloadOs` verifier still passes on every OS) registered with `ImageIO`, `SceneImageFormat`
gaining `WEBP` (`.webp`, `image/webp`, its signature `RIFF….WEBP`), and the header-first size check
proved for it as `SceneImageStoreTest` proves it for PNG. The derived copies are PNG either way, so
nothing downstream changes; the repo folder takes the new extension, a `formatVersion` question.

### `FU-STAGE-PAINT-ALL-SURFACES`

**Paint beyond drapes and flats** · Trigger · scrim plan D14 / §8, 2026-10-09

Only a drape and a flat take `params.paint` (scrim plan D4): the backend refuses it on any other kind,
and the Stage view's builders paint only those two (`builders/drape.ts`, `builders/flat.ts`, the
`PAINT` define in `surfaceShader.ts`). A room, a proscenium, a platform and an object draw their
finish's colour and pattern. **Trigger**: a set the two cannot dress — a painted floor cloth that must
lie on a rostrum, a painted portal, a prop with a picture on it — and a flat or a drape standing in
for it reads wrong. **Then**: `paint` on the kind's params (its `parseElementParams` arm, the store's
reference scan and the exporter's image list, which collect by hash so need nothing new beyond the
kind), and a `uv` on the builder's parts. A pros's downstage face is a box's downstage face, which
`partGeometry` already paints from its `uv` rect as a flat's pieces are (`aPaintFace` 1 there);
anything else is new work in `partGeometry`'s `paintUvs`, which paints only a box's downstage and
upstage faces and reads `u, v` from the part's x and z — a platform's top needs its own face code and
its x and y, and a cylinder or a disc its own unwrap.

### `FU-STAGE-CUT-NET`

**A painted net's cut-outs passing light** · Trigger · scrim plan session 3, 2026-10-09

A sharkstooth or bobbinet drape is a `Transmit` of kind `angle` whether or not it is painted
(`builders/drape.ts`'s `drapeLight`): the plan's D7 makes a part's share by angle *or* by mask, never
both, and a net's holes are its weave. So a gauze painted with a PNG whose alpha cuts holes draws the
holes (the surface discards them, session 2) but lets light through the whole cloth at `open(θ)`,
holes included — not the full share a hole should pass (`frontend/docs/stage-vis-engineering.md`
§"Painted cloths"). Chris kept it so on 2026-10-09. **Trigger**: a show hangs a gauze painted with
cut-outs whose holes must read brighter than the net round them. **Then**: a combined kind — the
net's `open(θ)^gather` where the mask is cloth, 1 where it is a hole — which needs texel 2 to carry
`r`, `gather`, the atlas layer and the uv rect at once (one more texel, or `r` and `gather` packed in
one float), `segmentTransmit` and `boxTransmit` changed together, and beam reach skipping the net
everywhere as it does now.

### `FU-STAGE-PROJECTION`

**A projector's image landing on a cloth** · Trigger · scrim plan D14 / §8, session 4, 2026-10-09

Projection mapping is out of the scrim plan (D14, §7): a cloth shows its own `paint` (D4) and the
light that lands on it, and nothing projects a picture onto it. Since session 4 a gauze is seen
through (`SCRIM`, a blend by `open(θ_eye)`) and a muslin is lit from behind (`TRANSLUCENT`, τ through
both paints), which is the half of a projection surface that already exists — a back-projected muslin
would glow through its front as a back light does now. **Trigger**: a show with projection, where a
projector's image on a gauze, a cyc or a muslin is part of what the Stage view must show. **Then**: a
projector as a light whose cross-section carries an image rather than a gobo — a fixture type or a
patch naming a video or still source, its throw and lens as a profile's — packed into the light table
as a gobo light is (the image a layer of its own, sampled in the beam's frame by the surface shader
as `goboPair` samples the gobo atlas, and in the haze by the same function), so it lands on every
surface, passes a net at its share, lights a muslin's front from behind through `translucentTint`,
and is cut by a cut cloth's holes. The picture's source and how it reaches the browser (a still
through the scene-image store; a moving image is a larger question) is the plan to write first.

### `FU-STAGE-FOCUS-FRINGE`

**A chromatic fringe on a profile's penumbra** · Trigger · stage-light plan §8, 2026-10-06

A profile's lens images its gate with a little chromatic aberration: focusing through, the edge goes
from a blue fringe to a red one, and an electrician focusing by eye reads which side of focus the
lens is from the colour. The Stage view's focus blur is symmetric (stage-light plan D4) and colourless,
so short of focus and past it look the same; *Focus here* solves the distance, so nobody needs to
judge it by eye today. Cloth micro-detail, the plan's third §8 item, was not recorded: pleats and the
sheen (sessions 2 and 4) carry cloth at the view's distances, and a weave is below a pixel from the
house. **Trigger**: an operator focusing a profile by eye in the Stage view cannot tell short of
focus from past it. **Then**: `beamMask`'s penumbra offset per channel by the sign of `f − d`, one end
of the spectrum out and the other in, for imaging families only, with its twin — three mask
evaluations a light where there is one, so measure it on the occlusion bench first.

### `FU-STAGE-GLB-IMPORT`

**Every element and body is parametric; there is no mesh** · Trigger · stage-view plan §8 (D7, D10),
2026-10-01

Scene elements are seven parametric kinds and fixture bodies are archetypes. The design keeps two
slots open: a `mesh` element kind, and the GDTF-shaped `body` on a fixture type, which a GLB could
fill. **Trigger**: a venue or a fixture the parametric kinds cannot draw. **Then**: blob storage for
the GLB (the prompt-book PDF store is the precedent) and a sync story for it — a portable table can't
carry a binary in canonical JSON. Author meshes ourselves: GDTF-Share's cannot be redistributed.

### `FU-VENUE-TOURING`

**A show cannot move to another venue** · Trigger · venue plan §8 (session 7), 2026-10-11

A show sits on one venue at a pinned version (venue plan D2), and the only way off it is *Detach*
(D9; `docs/fixtures-engineering.md` §"Detach"), which flattens the venue's rig into the show's own
rows — the archive, and the rare show that leaves its hall with its rig. A show that **tours** — the
same production in a second hall with its own house patch — has no tool: its cues, Looks and
palettes name fixtures by key, and the second hall's keys are not the first's. **Trigger**: a show
plays a second venue. **Then**: *Move to venue…*, a re-pin onto another venue's installed version with
a **key mapping** (each fixture and group key the show's content names, mapped to one of the new
venue's or left dark) reviewed as Update's is — the rolled-back run, `deadReferences` for what maps to
nothing, P8's decisions for an overlap with the show's own patches — and the show's hides and
overrides of the old venue's records dropped, since they name records the new venue does not have.

### `FU-VENUE-VERSION-PRUNE`

**Every venue version is kept, forever** · Trigger · venue plan §8 (session 2), 2026-10-11

Publishing freezes the draft as a whole project of kind `VENUE_VERSION` (venue plan P2): every rig
row again, and its own copy of the scene images and prompt-book PDFs its cloths name, under its own
uuid (`docs/fixtures-engineering.md` §"Venue versions"). Nothing removes one but deleting the venue.
**Trigger**: about fifty versions of one venue, or a desk whose database or `scene-images/` grows by
versions nobody opens. **Then**: prune the snapshots no show pins and that are not the installed
version — never one a show is pinned to (the boards' callout 5), so this waits on session 3's pins —
through the project delete's own row walk and `deleteProjectFiles`, keeping the `venue_versions` row
(number, note, date) so History still lists what was published; a pruned version cannot be compared.
Session 4's venue repo keeps every tagged version anyway, so a pruned one can be pulled back.

### `FU-VENUE-DRAFT-SYNC`

**A venue's draft is one desk's** · Trigger · venue plan §8 (session 4), 2026-10-11

A venue syncs only its published versions (venue plan P7; `docs/sync-engineering.md` §"Venue
repos"): the draft never leaves the desk it is edited on. Two desks drafting one venue meet only at
a publish. The one that publishes second is refused `VENUE_VERSION_TAKEN` and sees the other's
version in History, but its draft is still based on the older version, and publishing it again (as
the next number) overwrites the other desk's changes. And a pull leaves a draft with changes of its
own where it is, rather than merging the newer version in. Two desks that published one number apart
before sharing a repo are refused outright and have to choose one history by hand. **Trigger**: two
admins edit one venue on two desks. **Then**: either a shared draft (the show's three-way merge over
the venue's rows, with its conflict sessions) or a draft *rebase* onto the newer version — the
draft's diff against its base re-applied to the newer one, a clash a decision as P8's are.

### `FU-VENUE-ELEMENT-OVERRIDES`

**A show can only hide a venue rigging or element** · Trigger · venue plan §8 (session 5), 2026-10-11

A show changes a venue **patch** through its four facet overrides (`show_overrides`, Address ·
Position · Focus · Media; `docs/fixtures-engineering.md` §"Facet overrides"), but a venue rigging,
scene element, region, group or viewpoint it can only hide (venue plan §7). A panto that wants the
house's LX2 a metre lower, or the house tabs re-coloured, has to hide the venue's and add its own —
losing every link a venue patch or a cue's scenery had to it. **Trigger**: a show needs to change a
venue rigging or element rather than hide it. **Then**: facets for those kinds through the same
`show_overrides` table (its `record_uuid` is already kind-agnostic; a `record_kind` column beside it,
additive), a rigging's Position (pose, length) and an element's Pose · Finish facets, `base` and drift
exactly as a patch's, applied by `RigScope` where it reads those rows — and the Stage editor's drag of
a venue rigging becoming one, which a patch's deliberately did not (§"Facet overrides", *Not a drag*).

### `FU-VENUE-GROUP-OWN`

**A show can reorder a venue group, but not change its members** · Trigger · group-order plan §7, 2026-10-27

A show may chase a venue group in its own order (`show_group_orders`, `docs/groups-engineering.md`
§"Member order"), but its membership, offsets and name stay the venue's (group-order plan D1). A show
that wants a fixture in or out of the house wash has to hide the group and build its own by hand,
re-pointing the busk rig tiles that named it by id. **Trigger**: a show needs a venue group's
membership changed. **Then**: *Make it the show's own* — one write that hides the venue group and adds
a show group of the same name, members, offsets, colour and effective order, re-pointing busk rig tiles
onto it (cues, Looks and palettes name a group by name, so they follow). `edit_groups`' refusal of a
different member set names it once it exists.

### `FU-STAGE-INDEPENDENT-HEADS`

**A multi-head mover's heads tilt together** · Trigger · stage-view plan §8, 2026-10-01

Session 6 gave every coloured element its own lens, beam and light, but one tilt node per fixture: the
Slender Beam Bar Quad's four heads are drawn at one angle whatever their elements' tilt channels say
(`frontend/docs/stage-vis-engineering.md` §"Fixture bodies"). **Trigger**: a show runs the heads apart and the
Stage view misleads. **Then**: a tilt node per head, driven by its element's tilt, under the
fixture's pan.

### `FU-LANTERNS-CUSTOM`

**The lantern library is the desk's only** · Trigger · stage-view plan §8 (D8), 2026-10-01

The library ships as a resource (`lanterns/library.json`), so a fix reaches every project at once, but a
show cannot add a lantern of its own. **Trigger**: a show hangs a lantern the library lacks.
**Then**: per-project lanterns in a portable table, resolved before the shipped library by key, with
the same `LanternLibraryTest` checks at the write boundary.

### `FU-GOBO-CUSTOM-IMAGES`

**A fitted gobo is one of sixteen patterns** · Trigger · fixture optics plan §8 (session 3),
2026-10-04

A unit's fitted media (`docs/fixtures-engineering.md` §"Fitted media") names a gobo by its
`GoboPattern` — the Stage view's sixteen procedural patterns — so a module wheel loaded with a
venue's own M-size gobos draws the nearest stand-in. **Trigger**: a venue fits a gobo none of the
sixteen can stand in for (a logo, a window gobo a designer needs to see land). **Then**: per-project
gobo artwork — an image asset uploaded once, a portable table keyed by uuid, a fitted slot naming it
(`{gobo: "img:<uuid>"}` beside the pattern names), and the atlas build taking an image layer, which
`goboPatterns.ts` already names as its image-swap seam.

### `FU-S4REV-PERSONALITIES`

**The Revolution's other personalities** · Trigger · fixture optics plan §7–§8 (session 0),
2026-10-02

`Source4RevolutionFixture` implements only Base Frame (31 channels) — the base with the framing
shutter module in the rear bay, which is how the hall's units are patched. ChamSys lists four more:
Base (14ch), Base Iris (15ch), 15ch (15ch) and Base Module (23ch), each a `// TODO` in the `Mode`
enum. **Trigger**: a rig patches a Revolution in one of them. **Then**: one `@FixtureType` per mode
in the sealed family, the channel order from the ChamSys capture checked against the manual's
p14 tables, the same estimates (`// Estimate:`) and loadable settings as Base Frame where the
channels are the same, and `ZoomAnglesTest`, `FocusRangeTest`, `ShutterBladesTest` and
`MediaSlotsTest` extended by the guard tests' own walk of the library.

### `FU-MEDIA-LIVE-RESNAP`

**A media write leaves live cues on the frame they snapped** · Trigger · fixture optics plan §3.3
(session 3), 2026-10-04

`media` is a metadata-only patch key (`docs/fixtures-engineering.md` §"Fitted media"): a write
refreshes `Fixtures.FixturePatchMetadata` and nothing is recomposed, so a live cue or programmer layer
whose colour palette snapped a scroller frame keeps it until its next GO or recook. Chris chose this
on 2026-10-04 over re-snapping, matching every other metadata edit. **Trigger**: an operator re-gels a
scroller mid-show and expects the live look to move to the frame that now holds the asked colour.
**Then**: the media write path republishes the live cues and programmer layers that compose a colour
palette onto that fixture, through `republishForSourceEdit`'s ordering (recook the programmer
unpublished, replace the cues' rows, publish), and fires `cuesRecomposed` for them.

### `FU-MEDIA-CONTROL-SWATCHES`

**The controls name a setting's stock string** · Trigger · fixture optics plan §4 (session 3),
2026-10-04

Fitted media is overlaid by the surfaces that *draw* a unit — the Stage view, the 2D appearance
leaf, the Media box and the Focus tab (`frontend/docs/stage-vis-engineering.md` §"Fitted media") —
and not by the ones that *set* a slot: the programmer's setting cell and its column, the attribute
visualisers, the fixture card and the FX editor's setting list (`FxFields`, once
`EffectParameterForm`) list a Revolution's scroller frames with the
type's stock swatches and names. They write a DMX slot, which is the type's, and on a fixture with
extra placements one cell drives several units with different strings, so there is no single fitted
colour to show. **Trigger**: an operator picks a frame by its stock swatch on a unit fitted with
something else and lands the wrong colour. **Then**: the cell and the visualisers overlay the
**patch's** media (`fittedAttributes` with `patch.media`), naming a frame by what unit 1 holds and
noting where a placement differs, as `SettingCell`'s option list already takes a display name.

### `FU-STAGE-PROGRAM-MACROS`

**Built-in programs are settings the Stage view never draws** · Trigger · fixture optics plan §7–§8
(session 5), 2026-10-04

Most heads carry built-in LED and movement programs — the Wash-42's eight automatic programs (ch 13),
the Whex's auto programs, the Orbit's built-in program, the Lightbar's pixel and colour-running
programs, the Slender bar's show presets — declared as `SETTING`, which the view never reads. The
view's `LED_MACRO` / `MOVEMENT_MACRO` categories draw *canned* animations (`evalLedMacro`,
`evalMovementMacro` in `frontend/src/components/stage3d/beamOptics.ts`), and the plan's §7 left the
programs as settings because drawing a guessed program is worse than drawing none: a head running
one on the rig is still drawn at its plain channels. **Trigger**: an operator needs to see that a
head is running its own program in the Stage view (a preview misleads at a desk check). **Then**:
recategorise each program setting as `LED_MACRO` or `MOVEMENT_MACRO`, from its manual band by band
(a program that mixes both is a movement macro whose colour is left to the LED path), with each
recategorised channel's composition unchanged (LTP), and add the categories to whichever guard test
then walks them.

### `FU-STAGE-SETTING-SHUTTER`

**A binary shutter that is a SETTING is never drawn** · Trigger · fixture optics plan session 6,
2026-10-04

The Equinox Scantastic 4's channel 1 (8- and 17-channel modes) is a binary shutter — 0–127 blackout,
128–255 full on — declared as a `SETTING` (`Scantastic4Fixture.Shutter`), which the Stage view never
reads; the type has no dimmer, so a Scantastic blacked out on its shutter draws lit. Session 6 drew
every STROBE channel's closed band dark and added the vocabulary for exactly this —
`DmxFixtureStrobeSettingValue` (a setting-backed STROBE channel's options declaring `strobeKind`),
which the client already decodes (`findStrobeAttributes`, `lib/strobeBands.ts`) and Locate already
opens — but left the Scantastic's channel where it was, because recategorising it is not only the
view's business: a STROBE attribute is HTP by default (it would need `composition = LTP` to keep its
composition), sits in the Intensity family rather than Beam (what a masked Record captures), is
scaled by the grand master and the global scalers (`GlobalScalerState.isIntensityLike` — 64 is
blackout), and becomes the programmer's strobe column ahead of the strobe slider (`findWheel` takes the
first). **Trigger**: a Scantastic blacked out on its shutter draws lit at a desk check. **Then**:
recategorise it as STROBE with `composition = LTP`, BLACKOUT `CLOSED` and FULL_ON `OPEN`, and decide the
mask, scaler and column questions above in the same change.

### `FU-STAGE-VECTOR-SPEED`

**Movers' speed channels are not drawn** · Trigger · fixture optics plan session 8, 2026-10-05

Session 8 eases the Stage view at each type's speed and stretches it by a fixture's own **timing
channels** (`docs/fixtures-engineering.md` §"Travel and timing channels"), but models only the
Revolution's, whose manual states a duration per step. Every other mover's pan/tilt or effects
*speed* channel stays a plain SPEED slider: the MAC 250's two (tracking, a vector band "fast → slow"
3–245 with no numbers, blackout-while-moving), the Robe's (a speed "from max. to min." in the menu's
Speed mode, or "0.1 s to 25.5 s" in its Time mode — a menu fact the desk cannot see), and the
Varytec's, Fusion's, Orbit's, Shehds', IMG's and Slender bar's "fast → slow". The view draws those
heads at the type's travel — its fastest — whatever the channel holds: early, never late.
**Trigger**: `FU-MANUAL-S8-TRAVEL` steps 4–5 time a speed channel at several values, or a head slowed
on its speed channel and drawn arriving early misleads at a desk check. **Then**: give
`@FixtureAttribute.timing` the *curve* form the plan's §3.1 named and session 8 did not build — a
rate factor (or a duration) per DMX value, piecewise from the measured points, with the tracking and
blackout bands as "the type's speed" — and annotate the measured channels with it; a Robe's Time mode
needs its menu mode declared per patch first (machine-local, like an address), since the desk cannot
read it.

### `FU-FX-STAGE-PATH-EDITOR`

**A Stage Path's points are typed** · Trigger · moving-head FX plan session 4, 2026-11-28

Stage Path (`R/fx/position/StagePath.fx.kts`, `docs/fx-engineering.md` §"Position FX") takes its points as
a `string` parameter, `"x y z; x y z; …"` in stage metres, edited as text in the FX editor and written by
Claude over MCP. Nothing draws them on the Stage view or lets an operator place them there.
**Trigger**: an operator wants to draw or drag a Stage Path's points on the stage rather than type them.
**Then**: a points editor over the Stage view's working plane for a `string` parameter the FX marks as
stage points (a parameter `unit`, say `stagePoints`), writing the same text, so a stored path and an older
desk are unchanged.

### `FU-FX-START-PER-PAD`

**A start is per FX, not per pad or Look** · Trigger · moving-head FX plan session 5, 2026-11-29

Where an FX starts on a press (`start`, `fx/FxStart.kt`, `docs/fx-engineering.md` §"Phase Calculation")
is a field of each stored FX (the plan's D14): a Look whose FX should start together sets it on each, and
a busk pad presses whatever its Look or palette stores. **Trigger**: an operator wants one pad, or one
cue's layer of a Look, to start its FX from the top while another press of the same Look runs free.
**Then**: an optional `start` on the pad (`busk_pads`) or the layer (`cue_layers`), passed into the
spawn as the layer's speed override is (`FxSpawner.createFxInstance`'s overrides), winning over each
FX's own; synced on its table, so a `formatVersion` bump.

### `FU-SCENERY-MIDI-TARGET`

**No surface control rides one element's scenery** · Trigger · scenery-programmer plan session 1, 2026-10-07

The programmer holds scenery since session 1 of the scenery-programmer plan (`state/ProgrammerScenery.kt`,
`programmer.setScenery`, `move_scenery`), but a control surface cannot write it: `BindingTarget` has no
arm for an element, and the plan's D3 keeps scenery out of the desk selection, so no strip, encoder bank
or `SelectionAttribute` reaches it either. The tabs are moved from the programmer's Scenery table,
the Stage view or the AI. **Trigger**: an operator wants a fader or encoder to ride a tab's `open` or a flown piece's
`trimM` (a fly cue busked by hand), or a button to toggle a piece's `visible`. **Then**: a
`BindingTarget.SceneryElement(elementUuid, key)` — by uuid, as `FireCue` carries one beside its id,
since a binding outlives a rename — whose fader writes `programmer.setScenery` through the same
overlay (a fader's 0–1 mapped onto `open`, or onto the piece's in → out for `trimM`), whose button
toggles `visible`, and whose feedback reads `scenery.state`. Refuse a key the element's kind cannot
take at bind time (`parseSceneryState`), as `FireTrigger` refuses a non-trigger; its health turns red
when the element is deleted. The selection stays out of it (D3).

### `FU-SCENERY-DRIVEN-BY`

**An element cannot follow a DMX tab track** · Trigger · scenery-programmer plan session 1, 2026-10-07

Stage-view D12 made scenery its own tracked record, not a virtual fixture, and said a *real* DMX tab
track (a motorised curtain or fly winch on a DMX channel) is a fixture an element follows
(`drivenBy: {fixture, attribute}`, `stage-view-design/INDEX.md` §"A real motorised tab track"). Nothing reads that yet: the
scene document has no `drivenBy`, so a venue whose tabs are on a DMX track patches the track as a
fixture and the Stage view draws the tabs from the scenery records instead of from the channel —
two truths that can disagree. The scenery-programmer plan kept it out of scope (§7). **Trigger**: a
venue's tabs or flys run on a DMX-controlled track that the desk patches. **Then**: an optional
`drivenBy: {fixtureUuid, attribute}` in a DRAW or FLY drape's (or a flown object's) params, checked at
the write boundary against a patched fixture with that slider; `SceneryService` resolves such an
element's `open` / `trimM` from the live composed value (0–255 mapped onto 0–1, or onto in → out) and
ignores scenery changes and programmer holds for that key — the channel is the truth, and the
programmer moves it by moving the fixture's attribute. `travelS` does not apply; the motor has its own
speed. An optional params key, so no `formatVersion` bump (`docs/sync-engineering.md` §"Version 18").

### `FU-SCENERY-STAGE-HANDLES`

**A piece on the Stage view is moved through a popover, not by its handles** · Trigger · scenery-programmer plan session 4, 2026-10-07

Since session 4 of the scenery-programmer plan a click on a drawn, flown or Set-layer piece in the
Stage view, with Edit off, opens its `SceneryControl` in a popover anchored at the piece
(`stage3d/SceneryPopover.tsx`, D11): presets, a range, *Shown · Hidden*, writing the programmer. Chris
chose the popover over drag handles on the piece itself (§10, *Stage handles?*), so nothing on the
canvas can be grabbed: a flown piece is not dragged up and down, a tab is not dragged open.
**Trigger**: the popover feels indirect on the rig — an operator reaches for the piece rather than
the slider, or a fly cue is busked with the eye on the stage rather than on a control. **Then**: with
the popover open, draw handles on its piece in the Stage view's own scene (never in a `render_view`
capture): a vertical grip at a flown piece's centre that drags `trimM` between its in and its out,
and a grip on each leading edge of a drawn tab that drags `open`, both writing `programmer.setScenery`
through `useLivePush` exactly as the popover's slider does (same 33 ms floor, same release). A drag
must stay a drag and not orbit — the handles take the pointer as `RegionEditHandles` do
(`onHandlePress` turning the camera's controls off) — and the hit order stays fixture, rigging, then
the piece. Orthographic sections (Front, Side) are where a trim drag reads best; a plan has no height.

### `FU-SCENERY-FLY-DEPT`

**The Prompt Book marks a cue that moves scenery, but has no fly department** · Trigger · scenery-programmer plan session 5, 2026-10-07

Since session 5 of the scenery-programmer plan the Prompt Book puts scenery on the page (D14): a
`Blinds` glyph beside the margin marker of a cue whose own changes move something
(`promptbook/AnchorOverlay.tsx`), its hover listing the changes and its tap opening the cue's card,
whose *Scenery…* edits them; the rail itself draws no scenery (prompt-book navigation plan D11).
Fly and LX cues stay one model — a cue moves scenery and lights alike, and a stack whose cues change
only scenery already *is* a fly stack — so the book draws one cue lane, one marker
colour language (live, next, standby, done) and one call per marker. Chris chose the glyph over a
department of its own (§10, *A fly department in the book?*). **Trigger**: fly cues are called
separately from LX — a show whose DSM gives *Fly 3 GO* apart from *LX 14 GO*, so one lane reads two
calls as one, or a fly stack's markers are lost among the LX markers. **Then**: let a stack say it
is a fly stack (a `department` on `cue_stacks`, portable, so a sync DTO field and a round-trip
fixture value), and have the book draw that stack's markers as **FQ** in a colour of their own, in a
lane of their own beside the LX one, with the rail's cards grouped or tagged to match. The glyph
stays for an LX cue that also moves something. The transport question — one GO for both, or a GO per department — is the larger half, and the
reason this waits for a show that needs it.

---

## Observability

### `FU-SENTRY-LAUNCHER-REPORT`

**The launcher reports nothing, so a backend that dies before `module()` is invisible** · Trigger · Sentry plan §7, 2026-10-13

Sentry starts in `Application.module()` (`docs/observability-engineering.md`), after `State` has
opened the database the telemetry switch lives in. A backend that never gets that far — a bad
`local.conf`, a locked data dir, a JVM that will not start — sends nothing, and the launcher, which
is pure JDK by design, sends nothing either. **Trigger**: a desk fails at startup and the operator
cannot say why from the launcher's log. **Then**: have the launcher post one minimal envelope (an
event with the child's exit code and the tail of its output, scrubbed by the same patterns as
`TokenScrubber`) with `java.net.http`, adding no dependency. Two things to settle first: the
launcher cannot read the `telemetry_settings` row without a SQLite driver, so consent has to reach
it some other way (a marker file the backend writes when the switch changes, as the update marker
crosses between the two); and it must honour `sentry.enabled = false` in `local.conf`.

### `FU-SENTRY-PROFILING`

**Continuous profiling for the JVM and the browser** · Trigger · Sentry plan §6, 2026-10-13

Traces say which span was slow and metrics say how often; neither says which code inside it.
JVM continuous profiling (`sentry-async-profiler`) is **macOS and Linux only**, so it would cover
the dev desk and never a Windows install, and it adds native binaries the per-OS payload table and
its `nativePayloadOs` verifier would have to learn. Browser profiling needs a
`Document-Policy: js-profiling` response header from the desk and is Chromium-only. **Trigger**: a
slowdown in the Stage view or the FX compile that `app.boot`'s spans, `stage.fps` and the
`fx.tick.duration` metric cannot place. **Then**: the browser half first (the header on the desk's
static responses, `browserProfilingIntegration` loaded through `lib/sentryLazy.ts`, sampled per
session), and the JVM half only for the dev desk, its binaries kept out of the Windows jar.

## End of the night

### `FU-AI-RIG-SAFE`

**No MCP tool for a bulk command or *Make rig safe*** · Trigger · Venue visit S6, 2026-10-15

MCP's `run_fixture_command` runs one command on one unit; the bulk run, *Make rig safe*, *Undo* and
*Quit desk* (`state/RigSafetyService.kt`) are REST and the UI only. A tool would be thin — the routes
already answer a run and refuse by code — but it would put "douse every lamp" one prompt away, so it
waits for someone to ask. **Trigger**: an operator asks Claude to make the rig safe, or to strike or
douse every lamp. **Then**: one `run_bulk_command` tool over the service (role, optional targets),
held to `requireCommandsAccess` as `run_fixture_command` is; *Quit desk* stays out of MCP for D13's
reason.

### `FU-RESTRIKE-ACROSS-RESTART`

**The restrike ledger is runtime only** · Trigger · Venue visit S6, 2026-10-15

`RigSafetyService` records when each lamp went off in memory, so a desk restarted inside a MAC 250's
8 minutes forgets it and a bulk strike goes at once. Rare — a restart is usually the end of the
night — and the lamp simply fails to strike. **Trigger**: a desk restarted inside a lamp's restrike
time strikes it too soon. **Then**: a machine-local table keyed by patch uuid (never synced: a lamp's
heat is this room's), read at show start like `effect_tube_state`.

### `FU-SCALER-FLUSH-ON-STOP`

**A stop without shutdown hooks loses the scaler writer's last 250 ms** · Trigger · Venue visit S6,
2026-10-15

Every stop that runs the JVM's shutdown hooks writes the pending grand-master level and blackout as it
closes the database (`State.closeDatabase`). The Windows launcher's tray *Quit* and its updates end the
backend without them, as does a backend the Mac launcher kills for taking over 5 s to stop, so a change
made in the last `LatestWinsWriter` interval is not written
([`database-engineering.md`](../database-engineering.md) §"The WAL and a quit"). **Trigger**: a level or
blackout moved just before such a stop comes back as it was before. **Then**: have the Windows launcher
ask the backend to quit and wait for it, before it ends the process.

## Cues

### `FU-CUE-BINDING-SWEEP`

**A forced cue delete leaves its `FireCue` bindings** · Trigger · Cue model plan session 4,
2026-10-16

`DELETE /cues/{id}?force=true` (and `POST /cues/delete`) takes the cue's entries, anchors, pads and
slots with it (`routes/cueDelete.kt`), but a surface binding that fires it is left in place and
reports `MissingCue`, as a binding to any deleted cue always has — the 409 lists it, so the operator
was told. **Trigger**: an operator finds a dead binding left this way confusing. **Then**: delete the
`FireCue` rows `cueUsesOf` already finds inside the forced delete's transaction, and reload the
binding service's project.

### `FU-MOVE-IN-DARK-LOOSE`

**Move in dark acts on stack GOs, never on a loose cue fire** · Trigger · Move-in-dark plan session 3,
2026-10-31

The retired per-row flag snapped a position in the resolver whatever fired its cue. Move in dark
(`fx/MoveInDarkService.kt`) runs on a stack's GO only: its catch-up is `beforeGo` / `afterGo`, which
only `CueStackManager.activate` calls. A loose hold (a busk cue pad, `apply_cue`, a cue slot, MIDI
`FireCue`, the hand) crossfades a dark head's position lit, as any value does. Chris accepted this at
session 3's review. **Trigger**: an operator needs a cue fired loose to land its dark heads in place.
**Then**: a catch-up on a loose hold's acquire (`CueHolds.acquire`'s loose arm) that reads the cue's
setting against no stack (*Stack* reading as off), snapping the dark heads it lights in their moving
families into a contributor of the hold's own, held to the end of its fade.

### `FU-CUE-ROW-TIMING`

**The cue editor's Values grid cannot set an own row's fade** · Trigger ·
Show-cue-editing plan session 5 (venue-visit R2.5), 2026-10-16

The Values grid (`components/cues/editor/CueValuesGrid.tsx`) writes a cue's own rows' **values**, and
its flush keeps every row's `fadeDurationMs` and `sortOrder` as they are (`applyCueRowEntries`); a row
it creates has none. Record and the MCP tools still set a fade. Deliberately out of the session (plan
§8). The row's move-in-dark flag this item also named is gone: Move in dark is a stack's and a cue's
setting now (move-in-dark plan D3, D13), set in the Cue tab. A lane
of the cue's transition now times one fixture's level, colour, position or beam (cue-transitions plan
session 5), a snap cue's included, so what is left is one row timed apart from the others of its kind on
the same fixture. **Trigger**: an operator needs one row of a snap cue to fade, set
from the Show view rather than by re-recording, where a lane for its kind would fade too much. **Then**: a fade in seconds in the cell
editor's read-out area for an own row, written through the same `CueRowStore` flush as a third kind of
draft entry.

### `FU-TRANSITION-OWN-CURVE`

**A lane's curve is one of the named ones** · Trigger · Cue transitions plan §7, 2026-12-31

A lane or a cue takes an `EasingCurve` by name. A curve the operator draws was left out of the plan.
**Trigger**: an operator wants a fade no named curve gives. **Then**: decide where a drawn curve is
stored before drawing the editor: every reader of a curve name (the lane, the cue's fade, sync, Claude's
tools) has to accept one.

### `FU-TRANSITION-SAVED-SHAPES`

**The Transition tab's shapes are fixed** · Trigger · Cue transitions plan §7, 2026-12-31

The four ready-made shapes are code, and *Copy timing to…* moves one cue's lanes to others. Naming and
saving a shape was left out, since it needs a synced table. **Trigger**: the same lanes are copied into new
cues again and again. **Then**: a table of named lane lists, with its sync wiring and a `formatVersion` bump
(`docs/sync-engineering.md` §"How to add a new table"), listed beside the ready-made ones.

### `FU-TRANSITION-LOOSE-PRESS`

**A loose press and *Update stage* ignore a cue's lanes** · Trigger · Cue transitions plan D8, 2026-12-31

Chris decided that lanes play on a GO only; a loose press and *Update stage* keep the cue's one fade.
**Trigger**: an operator presses a loose cue and expects its lanes to play. **Then**: ask Chris first, as it
reverses D8. A press has no cue it goes from, so say what its lanes compare against.

### `FU-UPDATE-STAGE-TIMED`

**Update stage leaves a cue's timed FX and timed layers to its next GO** · Trigger ·
Show-cue-editing plan session 7 (venue-visit R2.7), 2026-10-17

*Update stage* (`routes/cueUpdateStage.kt`) brings a live cue's rows and its untimed FX in line
with the stored cue, and leaves what `CueTriggerManager` fires on a delay or an interval as the cue's
last first hold armed it (Chris's call, 2026-10-17): the timers hold the cue data they were armed
with, so an edited or removed timed FX keeps firing as it was, a new one waits for the next GO,
and a recurring timed layer's next fire re-cooks the rows from `TimedFireCook`'s armed copy — which
undoes the Update stage's rows for that cue until its next GO. The last is not new: a Record or Update
republish of the same cue has the same result. An FX moved from timed to untimed is started by
Update stage beside the copy its timer already fired, untagged with its uuid, and the two run together
until the next GO. **Trigger**: an operator edits a live cue's timed
FX or timed layer and expects *Update stage* (or a Record) to send it. **Then**: let the timers
read the cue from a per-cue holder *Update stage* and `republishCueIfLive` replace — the fired set
kept for layers that survive, unfired delays keeping their start — rather than re-arming them, which
would fire a delay again after the press.

### `FU-UPDATE-STAGE-EFFECT-RAMP`

**Update stage's ramp skips a key a running FX covers** · Trigger · Show-cue-editing plan
session 7 (venue-visit R2.7), 2026-10-17

*Update stage* ramps the cue's rows at transmit (`TransmitFade` through
`publishCueLayerToControllers`), which leaves every key in `coveredByRunningFx()` to the FX.
The FX's tick resets such a key to its base with no fade each pass, so the base under a running
FX moves at once, and under an FX the same press starts the ramp is overwritten on that
FX's first tick. A row's own fade has the same limit. **Trigger**: an operator sees the base under
a running FX jump on *Update stage* where they expected it to fade. **Then**: a per-cue ramp in
the resolver — the base value interpolated where the tick reads it — rather than a transmit-time fade.

### `FU-TIMELINE-MCP`

**Claude cannot read a stack's Timeline or write an FX run** · Trigger · Stack-timeline plan
session 5, 2026-10-25

A run key (`cue_ad_hoc_fx.run_uuid`) is written only by the Timeline's `timeline/edit` route
(`fxOn`, `breakRun`, `joinRun` in `routes/cueStackTimelineEdit.kt`), the cue copier and the
importer (plan P2, §8). MCP's `create_cue`, `record_cue` and `build_cue_stack` make ad-hoc FX with no
key, so an FX Claude puts in neighbouring cues restarts at every GO, and Claude cannot see which
cues share a run. **Trigger**: an operator asks Claude to make an FX continue across cues. **Then**:
a `get_timeline` tool answering `GET …/cue-stacks/{sid}/timeline` (entries by cue number, each FX
with its `runUuid`), and an `edit_timeline` tool taking the same op batch as `timeline/edit` with
cues named by stack number (`ai/CueEntryRefs.kt`), a `dryRun` first, through `editTimeline` — not a
second writer of run keys.

### `FU-TIMELINE-BAND-COLLAPSE`

**Collapse a kind's band to one count column** · Trigger · Timeline-rig plan session 5, 2026-11-29

Each kind's band on the Timeline (`StackTimeline`'s `SheetColumn.group`) always draws every column of
its kind; the header menu hides one column at a time (`hiddenColumns`). **Trigger**: a stack whose
Timeline is wider than two screens. **Then**: a band header that folds its kind to one narrow column
counting what each cue holds of it, per window in `timeline.filters` beside `hiddenColumns`.

### `FU-TIMELINE-STATE-CROSS-TYPE`

**Paste a rig cell's state between fixture types, by family** · Trigger · Timeline-rig plan session 5,
2026-11-29

`stateCopy` refuses another fixture type by name (plan D13, §7): a state carries attributes and
channels one type's heads have. **Trigger**: an operator asks to copy a colour from a par to a spot in
the Timeline. **Then**: a family-masked copy between types that writes each family's value as the
destination type takes it — a colour as the destination's mix or nearest wheel slot, a level as a level
— refusing a family the destination lacks, in `StateCopyPlanner` (`routes/cueStackTimelineState.kt`).

### `AP-EDIT-HOLDS-WRITER`

**A cue edit still delays the next GO** · Trigger · the soak test of the WAL change, 2026-12-14

A GO sent 100–150 ms after a `PATCH …/cues/{id}` waited up to 247 ms with the WAL change (630 ms before
it). Over 20 minutes of show load, GOs within 600 ms of an edit answered at p95 141 ms against 24.5 ms for
the rest; GC pauses at those moments were under 7 ms (the report is the artifact
`https://claude.ai/artifact/DL8DrH2Zy6DVJA1ms9W1W2`).

**The history journal is not the cause.** [`ui-latency-plan.md`](completed/ui-latency-plan.md) session 4 cut it from
most of a save to under 2 ms, and a GO after an edit did not change: a median of 23 ms against 16 for a GO on its own,
p95 46 ms before and 39 to 42 after (100 GOs a run, no browser open, a cloud container, 2026-12-24). The soak's 141 ms did not
appear there on either build, so it still needs its load.

**What holds the writer** is the desk's own listeners to `cueListChanged` and `cueStackListChanged`. In a
trace of the SQL after an edit answered, these read on the writer's connection for about 200 ms, in
bursts of 5 to 50 ms, and a GO took turns with them:

- the edited cue read again, when it is live;
- `SceneryService.recompute`;
- the project's cues, Looks, palettes and busk pages, four times over for one edit, twice with the rig as
  well. These look like the surfaces' map and labels, which `State.refreshActiveProjectBindingHealth`
  has rebuilt; the trace names threads and SQL, not callers.

To reproduce: with Act 1 running, send `PATCH /api/rest/projects/24/cues/35 {"notes":"x"}`, then
100–150 ms later `POST …/cue-stacks/5/advance {"direction":"FORWARD"}`, and time the GO's response.

**Seen on 2026-12-24**, in the [GO latency design](completed/go-latency-design/INDEX.md): behind the edit's own commit, work that only reads
queues on the writer in front of the GO. It is move in dark's plan, scenery, the run recorder's check, the bindings' health, and the palette and Look snapshots. A GO
beside an edit took up to 142 ms to Art-Net. [`go-latency-plan.md`](completed/go-latency-plan.md) session 3 moves that work, and the GO's own
reads, to read-only connections.

**Measured on 2026-12-29**, in [`go-latency-plan.md`](completed/go-latency-plan.md) §"Session 3 results": that session moved it.
On the operator's Mac the harness's edit scenario (a GO 10 to 120 ms after each save) gave GO p95 45.6 ms before and
44.2 after, worst 51.3 and 49.2; each surface press took the writer 8 times before and none after, and the wait for the
writer fell from p99 16.8 ms to 1.0. The 142 ms stall did not appear on either build there, so the soak's 20 minutes of
show load is still what would show whether it is gone.

**Then**: once that session has landed, measure again under the soak's load. What it leaves is the edit's own commit, which
[`ui-latency-plan.md`](completed/ui-latency-plan.md) session 4 cut, and rebuilding the surfaces' map once for one edit rather than several times.

### `AP-SNAP-WRITE-DIRECT`

**A snap write that skips the changer pool** · **Ready**, as an investigation only · the MIDI latency
investigation, rejected 2026-12-24 in the [GO latency design](completed/go-latency-design/INDEX.md), reopened 2026-12-30

The idea: `ControllerTransaction.apply()` blocks until each channel's changer has taken the write, and in a big crossfade the
changers are busy with fade steps, so a write with no fade could go straight to `currentValues`.

Measured on *Sleeping Beauty*, in crossfades and fader sweeps, skipping the pool would gain nothing. Over 2,335 calls the 99th percentile
was 3.2 ms and the worst 8.9 ms. The FX pass's 4,116 were quicker, 6.5 ms at worst. It was to
be reopened only if the soak harness ([`go-latency-plan.md`](completed/go-latency-plan.md)) showed a wait inside `apply()` over 20 ms.

**It did, in go-latency session 5**, on that session's build and the one before it: six runs of 60 to 180 s had a worst wait of 21.3
to 43.2 ms, with p99 8.4 ms or less, and an hour's soak of session 5's build had one of 82.3 ms. The cause is unknown: it could be the desk, or the Mac pausing it.

1. Log what the desk was doing whenever a snap write waits over 20 ms.
2. See whether it happens on the hall PC. If it does not, close this again.

This is not a go-ahead for snap writes that skip the changer pool. That needs a cause that skipping it would cure, and Chris's decision.

## History

### `FU-HISTORY-ONE-GESTURE-ONE-UNDO`

**One undo for a change made to several records at once** · Ready · UI latency plan session 7, 2026-12-26

Chris wants setting several things at once to be one undo. It is one today only where one request carries the whole
change, as a mount, lantern, angle or gel over several fixtures does. These send a save a record, so once saved ⌘Z
takes them back one record at a time:

- an address, a key or a role set over several fixtures, and any other sheet cell set over several records whose
  edit goes out a record at a time, such as a palette's or a speed master's (`makeRecordEdit`);
- a cue field set over several cues, and several cues moved to another stack (`sendShowEdits`);
- several library records deleted or duplicated together, though the toast's *Undo* takes back all of a delete
  (`useBatchDelete`, `useDuplicateBatch`).

The cause is in `HistoryService.append`: a write that names the newest entry's gesture (`X-Change-Gesture`) joins that
entry only when it touches the same records. `makeRecordEdit` already sends one gesture id for the whole commit.
`sendShowEdits`, the deletes and the duplicates send none. This was read in the code, not run.

**Then**: let a write join the newest entry when it names the same gesture from the same source, whatever records it
touches, and keep the same-records rule for the 1.5 s merge, which has no gesture to go by. Send one gesture id from the
senders that have none. Check these on the way:

- a gesture's saves can have another source's entry land between them, and only the newest entry is looked at now;
- an undo made while some of the gesture's saves are still waiting must take back the saved ones too;
- one record refused must leave the rest as one undo;
- several key changes undone together must restore in an order that never leaves two fixtures with one key;
- two gestures made separately and sent together from a backlog stay two undos ([`ui-latency-plan.md`](completed/ui-latency-plan.md) P3).

Test each of the cases above through its route, undo and redo, and correct
[`docs/undo-engineering.md`](../undo-engineering.md) §"Entries" and `frontend/docs/ui-saving.md`, which both state today's
rule.

### `FU-HISTORY-EMBEDDED-CHILD-IDS`

**Keep an embedded child's row id across an undo** · Trigger: something names an embedded child (a
busk pad, a rig tile, a scenery row) by its integer id across an undo · undo plan session 4, 2026-11-02

An undo puts a record back with its own row id (`ProjectImporter.restore`, `docs/undo-engineering.md`
§"Restore"), and a Look's or palette's rows and FX with theirs, matched by uuid, since an included Look's
FX is named by its row id. Its other embedded children — a stack's, cue's or Look's scenery, a cue's
events, a busk page's columns, banks and pads, a rig row's tiles — are deleted and inserted again from
the image, uuids kept and ids new. The busk view reads a pad's id from the page it re-reads on
`busk.layoutChanged`, and every binding names a pad or bank by uuid. If a client or a binding ever
holds one across an undo, match that kind by uuid as the Look's rows are (`Run.children`), or export the
child ids into the image (outside the canonical JSON, as the record's own `rowId` is).
MCP's `set_busk_pads` names a pad by the id `get_busk_pads` answered, and its description says to read
the pads again after an undo; a model that holds one across an undo is the trigger.

### `FU-HISTORY-MACHINE-LOCAL`

**Undo for machine-local settings** · Trigger: a desk night asks for an undo of a machine-local setting
(a universe's address) · undo plan session 5, 2026-11-02

D4 keeps machine-local settings out of the show history: `machine_overrides` (a universe's address and
refresh interval, an element's *Full detail*), `project_scaler_states`, tube state and sync config are
written by no journaled folder, so no entry holds them. An undo that takes a universe away leaves its
override rows, which a redo finds again, but a changed address is not undone. If a night asks for it,
give machine-local writes an entry of their own: a second record cache over those tables, keyed by
project and record uuid, journaled by the same interceptor and restored by `Overrides`' setters rather
than the importer.

## Prompt Book

### `FU-PROMPT-BOOK-OCR`

**Search a scanned script** · Trigger: a show arrives with a scanned script that needs searching ·
prompt-book navigation plan session 1, 2026-11-28

The desk reads a script's text with PDFBox (`promptbook/ScriptTextExtractor.kt`), and a page with
fewer than five lines is `scanned` and named as unsearchable (plan D8); bookmarks, a click and Go to
page still work on one. OCR was left out because the scripts in hand are typed. If a scanned script needs searching, OCR its scanned
pages in the store's background build and write their lines into the same index, moving
`ScriptTextIndex.VERSION` so older indexes are rebuilt; the match rule and every reader stay as they
are. Weigh the engine's licence against `licences/allowed.json` first.

## Show time

### `FU-SHOW-TIME-PER-CUE`

**The run report times phases and scenes, not cues** · Trigger · show-time plan session 4, 2026-12-07

The run report (`components/showRuns/RunReport.tsx`, `frontend/docs/ui-show.md` §"Runs") sets each
phase and scene against the previews' and performances' average; the desk keeps no per-cue GO
times, only marks (`show_run_marks`), so a slow scene cannot be traced to the cue that dragged
(show-time plan §7). **Trigger**: Chris asks for each cue's GO timed against its average. **Then**:
the recorder writes a mark per operator GO (a new mark kind, portable, so a sync DTO field, a
`formatVersion` look and a round-trip fixture), and the report's scenes expand to their cues, each
matched across runs by the cue's uuid as scenes are by their bookmark's.

## Completed

One line each: slug, what shipped, commit. Full narratives live in the commit messages and in this
file's git history; durable mechanism notes belong in `docs/*-engineering.md`.

### 2026-12

- `FU-TIMELINE-INLINE-TIMING` — the Timeline draws the Table's own Cue #, Name, Fade and Follow cells, edited in place
  (`useCueFieldColumns`), found landed in cue-transitions plan session 4.
- `FU-CUE-RESTART-STALE-TICK` — a fade's tick reads its cues and writes their weights in one step, so a cue taken back on
  or put at full is never left part-lit (cue-transitions plan session 2).
- `AP-GO-HOLDS-SURFACE` — a GO returns once its cue is on stage, and the screens, the surface's lights and the scenery
  hear of it from one queue for the desk, in order (go-latency plan session 5).
- `AP-SURFACE-INPUT-THREAD` — a surface's presses and releases are never dropped and a fader's waiting moves merge into
  the latest, never across a press; a thread per device was declined (go-latency plan session 5).
- `AP-SYNC-SHOW-SAFE` — auto-sync runs during a show: a run holds the writer for a few milliseconds at a time, sends this desk's
  changes, and leaves other desks' until the show ends (sync beside a show plan, session 7).
- `AP-COLD-START-GO` — a start loads the undo history and rehearses what a GO reads for every cue before it says it is
  ready, for at most 2 s, and a press or GO never waits for the history to load (go-latency plan session 4).
- `AP-GO-FROM-MEMORY` — a GO reads its stack, next entry, cue and the playhead in one transaction on read-only
  connections of its own, and what follows a GO or an edit reads there too, so a GO within a stack never waits for
  the writer; answering from memory was declined (go-latency plan session 3).
- `AP-MIDI-TRACING` — a surface press or release is a sampled `surface.input` transaction, a `cue.go` says its door, and
  a press is timed to its cue and after it, with its writer connections counted (go-latency plan session 2).
- `AP-SOAK-HARNESS` — `scripts/soak/` runs a build, or two side by side, on copies of a data folder and times GOs
  through REST, OSC and a pretend X-Touch to the Art-Net frame their stack's probe moves in (go-latency plan session 1).
- `FU-SYNC-MERGE-ATOMICITY` — a merge, its retry and an applied conflict import before git's HEAD moves, so a desk
  stopped between the two sends no revert (sync beside a show plan session 2).
- `FU-SYNC-PUSHRETRY-TEST-SEAM` — `RemoteSyncEngine`'s test seams make the push-rejected retry and a stopped merge
  deterministic (sync beside a show plan session 2).
- `AP-STEPPED-CHANNELS` — a fade no longer runs a strobe, a list, or an iris, frost or speed outside its normal range
  through the settings between: a strobe goes by the lit side, the rest step half way, and a one-channel fade steps
  at once (stepped-channels plan sessions 1 and 2).
- `FU-TIMELINE-CLICK-SLOWED` — a toggle works out and draws only the cells it changes, and its request starts once it is
  painted, so a click slowed four times takes 79 to 99 ms (UI latency plan session 8).
- `AP-CONTROLS-GROUP-MIXED` — a group row lists every member's controls and names who takes the ones some
  lack, and a stored group row plays on the members that have its attribute (after-panto plan session 11).
- `AP-FOG-CATEGORY` — the Fog Fury Jett's `fog` is `ATMOSPHERE`, a control in the Beam family that Move in
  dark never carries (after-panto plan session 9).
- `AP-CONTROLS-TIMELINE` — a Timeline rig cell names each control it sets with its value, fog first, so a
  column on a fog machine reads its cues down the stack (after-panto plan session 9).
- `AP-CONTROLS-SPREAD` — Fan over a Controls marquee asks which control, then fans that one as raw bytes
  (after-panto plan session 7).
- `AP-CONTROLS-TYPED` — a character typed at Controls cells that share exactly one control starts that
  control's field (after-panto plan session 7).
- `AP-CONTROLS-FX` — a Controls cell's editor opens the FX picker on Controls, Slot Steps on the control
  last touched (after-panto plan session 7).
- `AP-WAL-ON-QUIT` — *Quit desk* and a SIGTERM write what is pending and close the database, so
  `lighting7.db` is left whole with no `-wal` beside it (after-panto plan session 5).
- `FU-HISTORY-RESTAGE-COST` — a commit exports only the records it touched, and each folder in a fixed number of
  queries (UI latency plan session 4).
- `AP-HTP-LOOSE-DIP` — a cue coming in crosses with each cue going out on its own, and every other hold on
  the head joins by highest-takes-precedence, so a playback level, a loose cue or a second stack no longer
  dips it (after-panto plan session 3).
- `AP-BACK-MOVE-IN-DARK` — a head a GO takes dark stays where it is until its planned move, or a cue that
  lights it without a position, on a stack using Move in dark (after-panto plan session 1).
- `AP-SHOW-GO-REFETCH` — a Start, a GO into the next stack and a go-to follow from the run state, with no
  reload of the stack list (ui-latency plan session 1).
- `FU-BUSK-AI-LAYOUT` — `set_busk_layout` lays pages, rows, columns and banks out over the whole-page write,
  and `set_busk_pads` inserts and moves pads (busk-surface-mcp plan).
- `FU-SURFACE-PLAYBACK-LEVEL` — `playbackLevel` holds a group's or fixture's attribute as a Layer 4
  contributor at the fader's share of each head's range, which Clear, Record and Update never see (busk-surface-mcp plan D14).
- `FU-SURFACE-ENCODER-FINE` — `fine` on an encoder's push moves that encoder a quarter step a detent
  from where it stood (busk-surface-mcp plan D15).
- `FU-SURFACE-PROGRAMMER-ENCODERS` — `highlight`, `fxSize`, `fadeTime` and `cueScroll`, and
  `tempoNudge` beside them (busk-surface-mcp plan D16–D18).
- `FU-FX-PER-STEP-TIMING` — per step is `cycleUnit: STEP` (beat-timing plan session 4) and per head
  `timing: HEAD`, asked as one *Count by* control, which Wave's *Chase* preset names (beats-everywhere
  plan session 2).

### 2026-11

- `FU-PROG-FX-HELDBACK-COUNT` — a programmer FX carries `heldBackHeads`, the heads a later value held it
  back on in the engine's last pass; the FX card reads *held back on N heads by a later value* and the FX
  table *held back · N* with a count in its footer, each with *Bring to front* (hall-notes plan session 5).
- `FU-HAND-PLACE-SHAPE` — `appendBuskPad` takes `(kind, recordId)`; the route derives the kind after `bankIn`,
  and MCP's `set_busk_pads` is its third caller (moving-head-fx plan session 7).
- `FU-TIMELINE-VALUES` — rig columns answer it per fixture and group: a column per target, each cue's
  cell the state it lands there, its source named and equal neighbours joined (timeline-rig plan
  session 2).
- `FU-FX-STEPS-COLOUR-WHEEL` — a colour chase that steps (Colour Cycle, Palette Steps) lands each step on a
  colour-wheel head's nearest slot, against its fitted media (wheel-colour-chase plan session 1).
- `FU-MIDI-SHOW-GUARD` — every surface input runs inside `SurfaceDispatch.guarded`, which turns a throw
  into a failed outcome and carries on; the OSC collector shares it (OSC plan session 1).
- `FU-CLOUD-DEFAULT-URL` — an absent `cloud.baseUrl` is `https://lighting7.net`, so a packaged desk can
  be adopted with no `local.conf`; an empty one is still no cloud, and the test suite sets it so, as
  `scripts/cloud-session.sh` does on a desk that imports no cloud repo (one that does names the cloud).

### 2026-10

- `FU-FE-FX-PARAM-RANGE` — an FX parameter declares its label, range, step and unit (and a choice's
  options, a fold, a `shownWhen` and a `pair`) in frontmatter, `GET /fx/library` carries them and the
  editor draws from them, guessing only for one that declares none (fx-settings plan session 1).
- `FU-FX-SPLIT-DUPLICATE` — `SPLIT` folded into `EDGES_IN` (*Centre in*): the parse no longer knows
  it, and database step 4 and `sync/LegacyNames.kt` rewrite a stored one (terminology plan session 3).
- `FU-PERF-FRAME-TXN-UNIFY` — one compose pass: a beat wake or the ticker runs one pass over every
  running FX, beat and wall-clock, in one transaction, so FX on one key blend across clocks (FX editor
  plan session 2; its done-marker cites the commit).
- `FU-FX-SIZE-OVER-100` — folded into `FU-FX-AMPLITUDE` (terminology plan session 2).
- `FU-SLOT-LOOK-ELIGIBILITY` — retired: a Look lands whole, so a cue slot takes any Look, and one
  none of whose fixtures is patched goes on, lands nothing and lights its tile, as a cue does;
  `CUE_SLOT_LOOK_NEEDS_SELECTION` and `LOOK_NO_TARGETS` are gone (absolute-looks plan session 2).
- `FU-LOOK-COMPAT-ROW-COVERAGE` — retired with its question: a Look cannot be put on one fixture
  (absolute-looks plan P7), so `compatibleIdsFor`, `compatibleLookIds` and the fixture sheet's Look
  picker are gone (sessions 2 and 3).
- `FU-BUSK-PAD-STALE-NUMBER` — a reorder, a sort-by-number, `POST /cues` and Record CREATE into a
  stack announce the stack's cue pads, through the one announce every placing handler ends in
  (`announceEntriesPlaced`), and a cue delete those of the cues left in its stacks (venue-visit plan
  S17; its done-marker cites the commit).
- `FU-VENUE-UPDATE-BINDINGS` — Update's and Attach's dead references read every place a key is stored
  through `RigKeyReferences` (bindings, cue layer targets, Look element keys and scripts too),
  `VenueRigChecks.deadReferences` (venue-attach plan session 2).
- `FU-CUE-COPY-ROUTE` — the REST `POST /cues/{id}/copy` is gone, with `getOrCreateUnsortedStack`; `POST
  /cues/copy-from` copies through the one cue copier `copy_to_project` and Duplicate share, mapping
  each layer's Look and palette by name and reporting every master it could not map (cue model plan
  session 6, venue-visit R1.6).
- `FU-FX-RATE-MASTER-CLEAR` — the wire can say *unscaled*: `seconds: true` on `PUT /fx/{id}` and
  `updateFx` puts an effect on *Seconds*, which for a wall-clock effect is no rate master, and the
  live editor's Revert sends it (venue-visit plan S15, D7; its done-marker cites the commit).
- `FU-FE-FX-SPEED-SPELLING` — one spelling, beats a cycle (`⅛ beat` … `1 bar` … `4 bars`, seconds as
  `4 s`), from one table (`SPEED_STEPS`) that the editor's segment and every chip read (venue-visit
  plan S15, Chris's pick).
- `FU-FE-DBO-INERT` — the inert DBO tile is gone from the ShowBar, the phone runner and the Prompt
  Book's drawer; a Grand Master overview panel summoned from the header replaced it (venue-visit plan
  S5, D5), with REST, WS and a MIDI `grandMasterFader` target. The MIDI `blackout` target is unchanged.
- `FU-STAGE-VENUE-SHARED` — a venue is a project of its own (`kind = VENUE`) with published versions,
  and a show sits on one at a pinned version: the rig scope, venue mode and Publish, shows on a venue
  with hides and Extract, the venue repo, facet overrides, the hold and Update, and the Projects page
  with Create's stalls preset, *Replace from preset* and Detach — venue plan sessions 1–7, whose
  done-markers in [`venue-plan.md`](completed/venue-plan.md) cite the commits.
- `FU-LOOK-COLOUR-WHEEL-ROW` — the six colour-wheel properties named `colour` (MAC 250, Easymove
  XL 60 Spot, both Fusion 100 Spot MkII modes, both Slender Beam Bar heads) are `colourWheel`, so
  the RGB alias no longer rewrites their rows away; `FixturePropertyNameAliasTest` forbids an alias
  as a property name, and Spread's `write = false` answers a wheel slot instead of skipping it.

### 2026-09

- `FU-LOOK-ELEMENT-ROWS` + `FU-FX-ELEMENT-BUNDLED-COLOUR` (`b263ca5`) — session 1 of the
  busk-further plan, the element arm: a cell is a target on every press door. A Look's element row
  composes onto its cell (`CueComposer.applyLayer`, `LookRegistry.expand` keyed by element key,
  `record-look` and Update-back writing `targetKey` the parent + `elementKey` the cell), and
  `ColourTarget`'s bundled W/A/UV helpers read the class catalogue for a fixture and an element
  alike, so a pixel's white emitter receives its component. The parent↔cell coverage rule lives
  once in `TargetCoverage.covers`.
- `FU-MIDI-SELECTION-COLOUR-RED-ONLY` + `FU-MIDI-ENCODER-HUE` (`4829fd9`) — settled together, as
  the two items said they must be: a colour on a continuous control is a **hue**.
  `PropertyChannelResolver` owns both directions — `toPropertyValue` writes the new hue at the
  head's current value and saturation, the saturation floored at a quarter so a turn on a white
  is visible; `describePropertyRead` + `readHead` read a colour's three channels as one hue, with
  black, grey and any tint under a tenth saturated reading as no value; and `commonValue` says
  when a set of reads is one setting — every pair within tolerance, the tolerance a hue's chroma
  quantisation (chroma, not value: a bright pastel is as coarse as a dim saturated head).
  `SurfaceFeedbackPublisher.findHeads` takes the whole read instead of the first channel, so a
  red-and-yellow selection darkens the ring and a PICKUP fader arms against the hue. The floor,
  the chroma tolerance and the all-pairs test were the review's three findings on the first cut. `resolveFixtureProperty`, the last statement of the
  fan-out with no production caller, is deleted. Rig check staged as `FU-MANUAL-MIDI-COLOUR-HUE`
- `FU-MIDI-HOTPLUG-UNDETECTED` (`e401871`) — `CoreMidiHotPlug`: a daemon thread that makes the process's first
  `MIDIClientCreate` and then pumps its `CFRunLoop`, because that is the loop CoreMIDI delivers on
  and a headless JVM never ran one — so the notification `State` registered for could not arrive,
  and every CoreMIDI-backed enumeration in the process (libremidi's observer, CoreMIDI4J's map,
  `javax.sound.midi`) was frozen at boot. Not a libremidi caching bug, and the native library did
  load. With it: the poll's `HotPlugFallback` (one rebuild per unannounced change, never per
  tick), a 250 ms coalesce on the notification burst, and the startup log line that says which
  path is live. Verified on the desk the same day: three unplug/replug cycles, the notification path
  answered every one within ~250 ms, and the fallback never fired — midi-surface plan session 5
- `FU-MIDI-RESYNC-DELTA-SUPPRESSED` (`3a1d87d`) — `MidiController.invalidateAllFeedback()`, called by
  `SurfaceFeedbackPublisher.sendFullResync` whenever it re-arms pickup. That flag already means
  "the physical position is stale", so it is exactly the condition under which `lastSentBytes` — a
  record of what we *sent*, read as what the hardware *holds* — must not be trusted. The
  device-wide form of the `invalidateFeedbackCache` that `onButtonRelease` already did for one LED;
  someone having fixed it locally there rather than at the resync was the shape of the bug. Delta
  suppression itself is untouched, since it is load-bearing on the DMX-driven path where a bound
  channel moves at frame rate. Pinned at both levels, because the missing coverage was as much the
  finding as the behaviour: the publisher test composes against a **real** `KtMidiController`
  (the recording double has no suppression to bypass) and asserts two motor writes across two
  resyncs at one value, plus that a non-re-arming resync leaves the cache alone — midi-surface plan
  session 5
- `FU-LOOK-MIDI-RECALL` — `BindingTarget.ApplyLook(lookUuid)`. The item asked which of three
  behaviours a button should have and answered its own question: the one that behaves identically
  every press. So it presses the Look **whole** — never the desk selection, and never a target set
  baked into the binding, which would have been a second place to keep in step with the Look; every
  Look can be bound (absolute-looks plan) — midi-surface plan session 4
- `FU-BUSK-PAGE-MIDI` — `BuskPageNext` / `BuskPagePrev` / `BuskPageSet(pageUuid)` over a
  project-scoped, transient `BuskPageState` (`busk.pageState` / `busk.setPage`), which the busk view
  now follows and `?page=` mirrors. The item's "keep the showing page where `?page=` keeps it today"
  turned out to be the one thing that could not stand: a hardware button and a tab click are one
  gesture, so a URL-only answer would have left the desk and the screen disagreeing the moment
  either was used. Its other half — a pad binding, and what a hardware press means for a pad whose
  record needs a selection — is `PressPad(padUuid)` through the extracted `BuskPressService`, with
  the **desk selection** supplying the targets — midi-surface plan session 4
- `FU-MIDI-BIND-CONTROL-KIND` — `ControlSurfaceBindingService.refuseWrongKind`, beside
  `refuseUnknown` and `refuseWrongSlot`, with `midi/BindingControlKind.kt` holding the two tables
  (`dispatchableKinds`, `targetControlKind`) that `lib/surfaceDrop.ts` now mirrors rather than
  owning alone. Strip slots are skipped — a strip id names no descriptor and its target reaches a
  control by derivation. The coded 400 arrives through a new `BindingRefused(message, code)`, an
  `IllegalArgumentException` every existing caller already maps to a 400: session 2 got a coded
  refusal by duplicating each strip rule into `validateRequestShape`, and four more rules would
  have meant four more copies — midi-surface plan session 4
- `FU-FE-USE-TARGET-PROPERTIES` — extracted to `hooks/useTargetAttributes.ts` when the MIDI
  surface library's per-target property chips became the next consumer. It says five call sites
  and meant **three**: `PropertyAssignmentsList`, `PresetEditor` and `PresetLivePreview` went with
  the presets and the busking target panel with the busk sidebar, leaving `FixtureContent`,
  `GroupCard` and `GroupDetailModal` — of which only the first two duplicated the categorisation
  at all, the third rendering `GroupCard`'s own `GroupPropertiesSection`. It also asked for one
  hook and landed as **two** exports: the surfaces that *render* properties need the descriptors
  (`min`/`max`, channel refs) so they take a pure generic `categoriseProperties`, while the ones
  that *bind* them need names plus "can a fader drive this" and take the flat
  `useTargetProperties` / `useRigProperties` — lighting-react, midi-surface plan session 3b
- `FU-BUSK-ON-PAGES-HINT` — `TemplateDto` and `LookDto` carry `buskPageCount`, batched into the
  `TemplateUsage` / `LookUsage` the library list already reads, so the "second query per list" the
  item was parked on costs one query rather than one per record. The row shows *on n pages* and the
  delete confirm says the pads go with it. Still a hint: absent from `describe()`, no 409, no
  `?force=true` — busk-layout plan session 4.
- `FU-TMPL-LAYOUT-SIGNAL` — retired by deletion: `POST /templates/reorder` is gone, so no reorder
  rides `templateListChanged` and there is nothing left to key a `templateLayoutChanged` frame off.
  The busk page owns order now, and its own `busk.layoutChanged` is already keyed — busk-layout
  plan session 3
- `FU-TMPL-GROUP-AI` — retired by deletion: template groups are gone, so there is no group CRUD for
  the AI surface to learn and no `TEMPLATE_GROUP_FAMILY` for a tool to report. `create_template`
  takes no position either, because a template no longer has one — busk-layout plan session 3
- `FU-TMPL-LAYOUT-FAMILY-SCOPE` — retired by deletion: `applyTemplateLayout` and the whole
  `routes/templateLayout.kt` went with template groups, taking the over-broad one-family check and
  the importer path that could reach it — busk-layout plan session 3
- `FU-TMPL-GROUP-MISSING-404` — retired by deletion: `TemplateInput` carries no `groupId`, so there
  is no stale group reference for a PUT to answer 400 to — busk-layout plan session 3
- `FU-SPEED-PHASE-LOCK` — a follower no longer runs a timer of its own: its leader's tick maps
  onto its counter (`1 + floor((leaderTick - 1) × num / den)`), so its beats land on the
  leader's rather than free-running inside them. Shipped together with follow *targets* — a
  master may follow any other master, chains allowed and cycles refused — which is what made
  the cascade worth building rather than a special case for master 1. See
  `docs/fx-engineering.md` §"Family routing and follow"
- `FU-BUSK-TARGET-CAP` — retired by deletion rather than by the batched query it asked for. The
  eight-slot fan-out existed to read effect presence off the FX list for the busk view's effect
  pads; those pads went when the view was cut back to the library pads its design draws, and both
  surviving pad kinds read the programmer's **layer stack**, which needs only the targets. No cap
  left to raise — lighting-react, busk-view design alignment

### 2026-08

- `FU-CUE-APPLYDATA-ONE-BUILDER` — landed inside sweep item C5, `ab8c791`. `CueStackManager.activateCueInStack` and `AiTools.applyCue` now call `buildCueApplyData`, which gained the four fade/auto-advance fields whose absence forced the second builder; guarded by `CueApplyDataBuilderTest`
- `FU-TEST-MULTI-CONN-CUEEDIT` — retired without implementation: sweep item D1 removed the
  `cueEdit.*` family, so there is no `beginEdit` for two connections to race on
- `FU-PROG-FOCUS-PREVIEW-LAYER` — retired without implementation: sweep item D4 removed the
  programmer's preview layer entirely (`installPreview`, the `isPreview` flag, and the
  `POST`/`DELETE /project/{id}/looks/preview` routes), so there is no unfiltered preview layer left
  for `focusLayer` to admit
- `FU-PAL-POSITIONAL-CONVERSION` — **closed done-differently.** The entry asked for a tool to convert
  positional `P1`/`P2` colour lists into named palettes, waiting on "a show maintaining the same
  colours in both forms". Templates (desk-simplification session 3) made that signal moot by making
  the *other* form strictly better, so the positional list was **deleted** rather than converted:
  gone are `PaletteCascade`, the `palette` column on `cues` / `cue_stacks` / `looks`,
  `Cue.updateGlobalPalette`, `FxEngine`'s global / per-cue / per-stack colour state and its flows,
  `PaletteSocket`, `cueEdit.setPalette`, the `set_palette` AI tool, the script API's
  `palette`/`setPalette`, `fx/effects/PaletteColourEffects.kt` (which was already dead), and the
  `P(\d+)` / `P*` grammar itself.

  In its place, an **effect colour parameter names a colour template**: `tmpl:{uuid}`, owned by
  `fx/TemplateColourSource.kt` and resolved through `TemplateResolver.resolveColourGeneric`. Four
  decisions are worth carrying forward. The seam is **`TypedParams`** — one place every colour
  parameter is read, already built around a supplier plus a version counter, so the swap was a
  rename of what it is given (`TemplateRegistry.version` steps into `paletteVersion`'s role).
  Resolution is **fixture-free but policy-honouring**, resolving as though the head were RGBW so a
  referenced template matches the same template applied as a layer on the common case. A reference is
  legal **only in a parameter**, never in a value — `parseAssignmentValue` returns null for one and
  `validateLookRows` rejects it beside `ref:` — which is what stops this becoming a second, weaker
  layer mechanism. And there is **no successor to `P*`**: a template holds one colour, so a colour
  list is an explicit ordered mix of literals and references.

  Two things fell out for free. `createInstanceFromPresetForCue` and `createInstanceFromPreset`
  collapsed into one: the fork existed because the cue-scoped palette supplier silently reached the
  global list when the cue was not live, and a `tmpl:` reference has one answer everywhere. And a
  **programmer layer's effects became live** — that path deliberately pinned its palette version to
  `0L`, because a Look's colour list was captured at include time; a template reference is a live
  dependency by design.

  Two things the removal needed beyond deleting code, both in `migratePositionalColourListsAway`.
  The columns had to be **dropped**, not merely un-modelled: `cues.palette` and `cue_stacks.palette`
  are `NOT NULL` with no default on every pre-removal database and `createMissingTablesAndColumns`
  only ever adds columns, so leaving them made every `DaoCue.new` / `DaoCueStack.new` fail — a break
  no test can see, because tests build the schema from the current model. And the stored `P1` / `P*`
  parameters had to be **inlined** into literals against the scope that used to resolve them
  (cue, else stack, else the historical red/green/blue), or a running chase would have come back as
  one static white with the list that held the answer already unreadable.

  One invariant to hold when adding a spawn site: `TemplateRegistry.snapshot` can fall back to a DB
  read, so every spawn path calls `prewarmTemplateColours` on the request thread. Positional lookups
  were pure memory reads; this is the only way the replacement is not like-for-like. Sync format
  version 7 (both constants); `MIN_SUPPORTED` stays at 5, since every removed field has a default.

- `FU-LOOK-STOMP-WITHIN-CUE` — per-layer `stomp` is read. `CueComposer.cook` now returns a
  `CookResult` rather than a bare row list, carrying `stompSuppression` (`layerId → targetKey →
  properties`) and `assertedKeys`; `FxInstance` gained `cueLayerId` alongside `programmerLayerId`,
  stamped at all three cue spawn sites; `FxEngine.isSuppressed` checks it per tick, **before** the
  programmer-band exemption, since a programmer-layer effect is in that band by construction and
  exempting it would have made programmer stomp a no-op. Suppression rather than removal, for the
  reason the entry gave: disabling the stomping layer only triggers a recook, so a removed instance
  would be unrecoverable — and keeping it alive means clearing a stomp restores it mid-phase.
  `LookStack`'s STOMP badge became a toggle in the same change, in both hosts, because a control
  writing a field the engine ignores is worse than none.

  Two things were decided rather than merely implemented. **Suppression is published with the
  rows**, as a parameter to `setCueAssignments` / `replaceCueAssignments`, so a republish cannot
  refresh values while leaving stale suppression behind; carrying it separately would have
  reintroduced the `CueApplyData`-two-builders shape the entry itself warns about. And the
  **programmer half is published from `materialise`, not `syncEffects`** — the latter deliberately
  does not rebuild on a mask, amount or order change, and all three move the suppression set.

  Also closed the pre-existing gap the entry named: `buildStompOverlapFromAssignments` read the
  cue's local rows alone, so a cue whose colour came entirely from a layer stomped nothing on
  colour. `buildStompOverlap` unions it with `CookResult.assertedKeys` — which records the group a
  row arrived *through* as well as the fixture, because `stompForCue` matches a group-targeted
  effect on the group's own name and cook's rows are per-fixture by construction.

- `FU-FE-LOOK-SAVE-GUARD-TEST` — covered by `LookEditor.test.tsx` (5 tests) and
  `lookSaveGuard.test.ts` (4) in looks-and-layers session 3b. The entry's "the first test here also
  establishes the harness" was the accurate part of it: the harness is mocked store hooks, per
  `LayersPane.test.tsx`, and once that was written the guard was cheap. Session 3b also found the
  *reason* the guard was needed was worse than recorded — RTK Query's `data` falls back to the
  previous argument's result while a new one is in flight, so editing Look A then opening Look B
  handed the editor A's rows under B's id, and Update would have written A's rows into B.
- `FU-FE-LOOK-WS-COMPAT-INVALIDATION` — `startLooksBridge` now invalidates `Fixture`/`GroupList`
  alongside `Look`/`LookList`, so a Look created, copied or deleted on another client is offered
  here immediately instead of being invisible to `LayerPicker` and `LookTogglePicker` until
  something unrelated refetched. **Recorded as a Trigger item on a mistaken premise and closed the
  same day.** The deferral rested on "widening the bridge makes every client refetch two lists on
  *any* library edit" — which is wrong: `lookListChanged` fires only on CRUD and metadata changes,
  because a *contents* edit goes through `republishForLookEdit` instead (`routes/projectLooks.kt`
  says so where it chooses between them). CRUD is exactly the set that moves `compatibleLookIds`
  membership and is far rarer than contents edits, so the cost that justified waiting was never
  there. The same review found the local half of the original fix was also wrong — `copyLook` gated
  on source-vs-target project, but those two lists belong to the *active* project and take no
  project argument, so the main "copy into this project" flow skipped the invalidation it existed
  to add.
- `FU-LOOK-HEALTH-ARM-CLEANUP` — `AssignmentHealth.PaletteTypeMismatch` deleted, with its
  `describeAssignmentHealth` case, the two stale KDoc references, and the frontend descriptor entry
  and both TS union members, in one change. `MissingPaletteEntry` is now the only diagnosis a failed
  reference gets, which is the honest one: a Look declares no attribute type, so "wrong type" was no
  longer a coherent complaint. Done in the looks-and-layers session-2 pass, which is what supplied
  the frontend half — and with `compileKotlin --rerun-tasks` first, per
  `sealed-subclass-delete-needs-rerun-tasks`
- `FU-PAL-PRESET-MAKE-HARD` — `POST /project/{id}/fx-presets/{presetId}/make-hard`, plus a
  reference banner in the preset editor and the referring presets named in the palette delete
  guard. The target-less problem is answered by never inventing a target set: a row hardens only
  where the palette gives one literal across every fixture of the preset's declared `fixtureType`,
  and a disagreement is reported with its variants. Found and fixed on the way: cue-level Make Hard
  reported every `position` reference as unresolvable, because it read the property catalogue
  directly instead of through `fixtureCategoryFor`'s pan/tilt alias. The cue half of the
  delete-guard loop retired with the palette-ref mechanics it concerned — see
  `docs/lighting-composition-model.md` §Hardening
- `FU-PROG-VIS-NEXTGO` — `Next GO` as a fourth stage vis source: a pushed `ChannelSource` over
  `POST /cue-stacks/{stackId}/preview`, overlaid on the wire so channels the cue doesn't assert
  keep their live values, keyed on the playhead stack's `nextCueId` from the WS-patched RTK
  cache — lighting-react `4872978`, see `lighting-react/docs/stage-vis-engineering.md`
- `FU-PROG-VIS-SOURCE` — Output / Output + Programmer / Programmer only across all three stage
  surfaces, via an injected `ChannelSource`; the item's premise that `ProgrammerState.channels`
  was the programmer's channel output was wrong (it is the sideband), so the programmer is
  resolved from its property entries instead. The 2D plot gained live values on the way. `Next GO`
  split out as `FU-PROG-VIS-NEXTGO` (landed, above) — lighting-react `c91294a`, see
  `docs/stage-vis-engineering.md`
- `FU-PROG-L3RESOLVER-RENAME` — `Layer3Resolver` → `CueAssignmentResolver`, the `*Layer3*`
  engine internals with it, and the layer numbers in the comments — `7d3711e`
- `FU-PERF-BLACKOUT-LATENCY` — latency accepted as expected behaviour: a blackout is no
  different to any other change in lighting state, so it gets no special transmit path. The
  dead `requestTransmit()` hook went with the decision — `cdd97c5`
- `FU-DIST-KCS-RETIRE` — compiler-server fork retired, editor served in-process at
  `/script-editor/*`; ~122 MB off the installer — `0199762`
- `FU-DIST-KCS-LIB-PRUNE` — moot: the staged playground jars went with the fork — `0199762`
- `FU-DIST-EDITOR-JAR-CLASSES-ONLY` — moot: `compilerServerLightingJar` no longer exists —
  `0199762`
- `FU-DIST-KCS-SKIP-KLIB-DOWNLOAD` — moot: no fork left to download klibs — `0199762`
- `FU-WS-USER-INVALIDATION` — account and install edits broadcast over a machine-scoped
  `SharedFlow`, not `FixturesChangeListener` — `0730295` + lighting-react `b3c4645`
- `FU-AUTH-PROFILE-SHEET` — four-tab profile sheet and `PUT /auth/profile`, any role — `bbb1a87`
  + lighting-react `3dfee11`
- `FU-AUTH-SELF-ROLE-GUARD` — a self role change answers 409 `SELF_TARGET` — `631a94f` +
  lighting-react `81b3fd9`
- `FU-AUTH-SELF-RESET-GUARD` — reset-token mint refuses your own account — same commits
- `FU-AUTH-RESET-TOKEN-HISTORY` — reset links survive sheet close, 30-day polled history — same
  commits
- `FU-AUTH-LOGIN-QR` — QR sign-in on a phone, in-memory codes, six revocation interlocks — same
  commits
- `FU-PROG-RECORD-SELECTION-SCOPE` — Record scoped to selected fixtures, list selection moved into
  the store — `6b40950` + lighting-react `f2c2a47`
- `FU-SPEED-RATEMASTER-UI` — rate-master picker on every FX authoring surface — `9541322`
- `FU-SPEED-MIDI-BINDING` — `SpeedMasterBpm` / `SpeedMasterTap` binding targets — `9541322`
- `FU-SPEED-BEATINDICATOR-PERMASTER` — `BeatIndicator` pulses from the keyed `speedMasters.beat`
  stream — `9541322`
- `FU-PROG-PROVENANCE-STACKID` — CUE provenance entries carry `cueStackId` — `714d742`
- `FU-PROG-EFFECTSREMOVED-FIELD` — dropped the always-zero `ToggleLocateResponse.effectsRemoved` —
  `d8fa43c`

### 2026-04

- `FU-BE-MOVE-IN-DARK` — Layer 3 position snap during an outgoing fade, authored per cue row —
  `0593d81`
- `FU-PERF-COALESCE-WRITES` — cancelled: profiled at p99 2.1 ms, well under the 5 ms bar
  (`CueEditProfileTest`)
- `FU-PERF-HEX-FORMAT-ALLOC` — cancelled with it: no measurable colour-vs-slider gap to chase
- `FU-TEST-DMX-FX-BENCH-HARNESS` — `AsyncTestDmxController` + `BenchmarkSetValues`, opt-in via
  `-Ddmx.benchmark=true` — `6e1222e`
- `FU-BE-PALETTE-CASCADE` — `PaletteCascade(preset, cue, global)` threaded through every Layer 3
  build site — `3181784`
- `FU-BE-PRESET-FIXTURE-TYPE-NOTNULL` — `fx_presets.fixture_type` made NOT NULL with a migration —
  `83ae4d3`
- `FU-BE-TIMED-PRESETS-LAYER3` — timed presets append and retract Layer 3 rows per fire — `ce5304c`
- `FU-FE-EXT-COLOUR-CHANNELS` — W/A/UV sliders in `ColourPickerPopover` — lighting-react `53a96a0`
- `FU-TEST-PROJECT-SWITCH-CUEEDIT` — test that a project switch clears the cue-edit session cache —
  `ef3cf29`
- `FU-BE-GROUP-LAYER3-ROUNDTRIP` — `captureCurrentState` preserves group-scoped Layer 3 shape —
  `ff578a9`
- `FU-PERF-REGISTRY-INDICES` — secondary indices on the cue-edit session and feedback registries —
  `672c139`
- `FU-FE-PRESET-LIVE-PREVIEW` — preset draft preview endpoints and panel — `bb24302` +
  lighting-react `9929274`
- `FU-QUAL-PUSHDOWN-SESSION-ROUTING` — cue-edit session routing pushed into
  `DefaultSurfaceActions` — `379a845`
- `FU-QUAL-TARGET-REF-SEALED` — `sealed class TargetRef` replaces stringly-typed target pairs —
  `8161820`
- `FU-FE-PICKER-UX-POLISH` — a preselected target skips the picker's first step — lighting-react
  `e97a664`
- `FU-BE-PRESET-PER-ELEMENT` — nullable `element_key` on preset assignments, resolved per element —
  `0106ab4`
- `FU-QUAL-KEY-CONVERGENCE` — `CueAssignmentResolver.Key` carries a `TargetRef`; `AssignmentKey` deleted —
  `30dd0fc`
- `FU-BE-SCALER-PERSISTENCE` — `project_scaler_states` persists Blackout / Grand Master per project
  — `7bcd109`
- `FU-PERF-FX-TICK-ALLOCS` — beat-tick p50 and per-tick allocation both ~45% down — `a0d5a8c`
- `FU-PERF-INSTRUMENT-ARTNET` — `PacketRateCounter` + `GET /perf/artnet-rates` — `0d19fad`
- `FU-TEST-HTTP-ROUNDTRIP` — `RouteIntegrationTest` harness on embedded Postgres — `4245a7d`
- `FU-PERF-INSTRUMENT-CUEEDIT` — `LatencyHistogram` + `GET /perf/cueedit-histogram` — `1607d91`
- `FU-PERF-INSTRUMENT-MIDI` — per-stage MIDI latency and CC rates + `GET /perf/midi-latency` —
  `b01d4b3`
- `FU-FE-PERF-DASHBOARD` — `/diagnostics` route over all three perf endpoints — lighting-react
  `73f11bb`
- `FU-TEST-COREMIDI-INIT-DEADLOCK` — `State.shutdown()` and a listener-before-start reorder —
  `19fa952`
- `FU-TEST-VITE-BUILD` — validated: `npm run build` clean on Node 24.12 LTS
