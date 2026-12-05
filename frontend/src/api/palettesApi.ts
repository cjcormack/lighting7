import type { FxStart } from '@/lib/fxStart'
import type { SpreadUnit } from '@/lib/spreadShape'
import type { CycleUnit } from '@/lib/fxSpeed'
import type { AttributeFamily } from '@/lib/attributeFamily'
import type { FxDirection, Timing } from './fxApi'

/**
 * A **Template**: a named value for one attribute family, applied to a selection.
 *
 * The other half of the split `looksApi` used to serve alone. A Look *composes cues* — any families,
 * its own fixtures, its own effects, added to a stack as a layer. A Template composes **one named
 * thing** of exactly one family, with no targets of its own, applied to whatever you have selected.
 *
 * Backend contract in `lighting7/models/palettes.kt` and
 * `docs/lighting-composition-model.md` §"A template holds a value *or* an effect".
 *
 * That "one named thing" is a **value or an effect, never both** (fx-templates D1) — a colour *and*
 * a chase is a Look, which already holds rows plus deferred effects. Which one a template holds is
 * its identity, like its family: the write boundary refuses a PUT that would flip it. Two rules keep
 * the effect half narrow: **one effect** (D2 — several together is, again, a Look), and **always
 * generic** (D3 — an effect template carries no target of any kind and fans over whatever the layer
 * names, so `isGeneric` is true for every one of them).
 *
 * Two absences remain the design rather than omissions: no fixture type (the values are **intents**,
 * resolved per head at cook), and no stored family — it is derived from the rows, or for an effect
 * template from its effect's library `category`, and validated to be exactly one at the write
 * boundary.
 */

/** The `targetType` marking a row as **generic** — it takes its targets from whatever applies it. */
export const DEFERRED_TARGET_TYPE = 'deferred' as const

/**
 * One stored template row.
 *
 * `targetType` is `deferred` for a **generic** template (one value, any head) or `fixture` for a
 * **per-fixture** one (a focus position: eight heads aimed at one spot hold eight different
 * pan/tilts). Never `group` — a template names no targets of its own, so the only reason a row names
 * a head is that its value is specific to that head, which a group cannot be.
 */
export interface PaletteRow {
  targetType: typeof DEFERRED_TARGET_TYPE | 'fixture'
  targetKey: string
  /** One of `PALETTE_ATTRIBUTES` — the closed vocabulary; see `paletteIntent.ts`. */
  attribute: string
  /** A serialised intent: `#FF9D4A;policy=extract`, `pct:75`, `pos:-12,30` (or a stored `deg:45,12.5`), `on`. */
  value: string
  sortOrder?: number
  /** Resolved server-side on read; ignored on write. */
  health?: string
}

/**
 * The one effect an **effect template** holds.
 *
 * Mirrors `PaletteFxDto` in `lighting7/models/palettes.kt` field for field.
 *
 * Deliberately **not** a reuse of `looksApi`'s `LookFx`, which is otherwise the same shape: that
 * one carries `targetType`, `targetKey` and `sortOrder`, and a template effect has none of the three
 * (D3 — always generic, so no target; D2 — one effect, so no order). Sharing the type would put
 * three fields within reach of a `...spread` that the write boundary would then have to refuse.
 *
 */
export interface PaletteFx {
  /** `FxRegistry` id — matches `FxLibraryEntry.name`. */
  fxType: string
  /**
   * The effect's library category, and what the template's **family** is derived from (D4):
   * `intensity` → Intensity, `colour` → Colour, `position` → Position. It is a denormalisation of the
   * library's own answer, and the write boundary checks the two agree.
   */
  family: string
  /** Null for a template effect — it names no target, so it names no property on one. */
  attribute?: string | null
  /** Beats for a `BEAT` effect, seconds for a `WALL_CLOCK` one — see {@link timingSource}. */
  cycle: number
  blendMode: string
  order: string
  phaseOffset?: number
  elementMode?: string | null
  elementFilter?: string | null
  timing?: Timing | null
  /** May hold a `pal:{uuid}` colour reference — but never to this template's own uuid (D12). */
  parameters: Record<string, string>
  /** Stamped at authoring time from the family's master (D8); null still means master 1. */
  speedMasterUuid?: string | null
  rateSpeedMasterUuid?: string | null
  /**
   * A beat effect's own tempo, 20–300 BPM, in place of a master (both masters then null); `cycle`
   * stays beats. Never on a wall-clock effect, whose *Natural* is a null rate master. Absent = none.
   */
  ownBpm?: number | null
  /** Amount (effects plan D2), 0–1; absent at 1. */
  amount?: number
  /** Direction (D5); absent when forward. */
  direction?: FxDirection
  /** Runs (D9); absent or null runs forever. */
  runs?: number | null
  /** The spread's shape (effects plan D4) — `lib/spreadShape.ts`; each absent at its default. */
  spread?: number
  wings?: number
  segments?: number
  parts?: number
  /** What `spread` counts (fx-settings plan D6): `STEP`, the FX's own steps; absent is `CYCLE`. */
  spreadUnit?: SpreadUnit
  /** What `cycle` counts on a step FX (beat-timing plan D8): `STEP`, one of its steps; `CYCLE` or absent, the whole cycle. */
  cycleUnit?: CycleUnit | null
  start?: FxStart
  /**
   * `BEAT` or `WALL_CLOCK` — **resolved server-side on read and ignored on write**, the same
   * contract `PaletteRow.health` has.
   *
   * It is what makes {@link cycle} readable: `2` is two beats or two seconds depending on
   * this, and the two readings are a tempo apart. Sending a value is harmless and pointless — the
   * registry is the authority and the server answers with the real one.
   *
   * Null where the stored `fxType` no longer resolves in the registry (an import from a desk
   * with extra script-registered effects). Say nothing about the speed then rather than guess.
   *
   * **A draft has none**, because a draft has not been near the server. The editor reads its
   * `FxLibraryEntry` directly instead — it has one in hand to render the parameters at all —
   * so the rule is: *a draft asks the library, a saved template carries the answer*.
   */
  timingSource?: string | null
}

/**
 * A template, **rows included** — unlike `LookSummary`, which carries derived counts and a preview
 * instead.
 *
 * One shape for the list and the editor, because a template is small (one row generic, one per head
 * for a focus position) and has no derived counts that could go stale beside its contents. The
 * library row can therefore preview the real value without a second fetch.
 */
export interface PaletteSummary {
  id: number
  uuid: string
  name: string
  notes: string | null
  /** Fade for every row this template writes; null = the caller's default. */
  fadeDurationMs: number | null
  /**
   * The one family this template is in, **derived** from its rows — or, for an effect template,
   * from its effect's library category. Null only for a template whose contents have all gone,
   * which the write boundary does not allow.
   */
  family: AttributeFamily | null
  /** True when every row is generic; false for the per-fixture case. Always true for an effect. */
  isGeneric: boolean
  /**
   * Which of the two a palette holds (D1) — orthogonal to `family`, which says *which* attribute.
   *
   * `value` means `rows` is populated and `fx` is null; `fx` means the reverse. Never both,
   * never neither.
   */
  kind: 'value' | 'fx'
  /**
   * The bundled colour emitters this template names outright — a subset of `white`, `amber`, `uv`,
   * **derived** from its rows the way `family` is, and in that order.
   *
   * The offer filter's other half. A template that names an emitter cannot be served by a head
   * without it — the *whole* template refuses on that head, not just the row — so a surface offering
   * templates has to check this as well as the family, which cannot say: white, amber, UV and the
   * hex are all `COLOUR`. Pair it with `targetEmitters` from `fixtures-list/rowModel`.
   */
  requiredEmitters: string[]
  /**
   * When this template was last **pressed** on this desk, as an ISO-8601 instant; null until it has
   * been.
   *
   * What the programmer's row of recent chips is ordered by. It is a **desk** fact rather than a
   * tab's — the server stamps it, on a chip's tap and its *Apply as values*, on a busk pad press and
   * on a MIDI `pressPalette` — so every client and every surface agrees on what was reached for, and
   * a press made from the desk's own hardware counts. Toggling a layer **off** is not a press and
   * leaves it where it was.
   *
   * **Order these by parsing, never by comparing the text.** Java's `Instant.toString()` omits the
   * fractional part on an exact second, so `…:34Z` sorts *after* `…:34.500Z` lexicographically.
   * `lib/paletteRecents.ts` is the one place that sorts them.
   *
   * **Optional, and that is the wire's doing rather than a convenience.** lighting7 hot-swaps changed
   * handler bodies but not new response fields, so a desk mid-upgrade serves rows without it — which
   * arrives here as `undefined`, not `null`. The type says so: declaring it `string | null` while
   * the comment described `undefined` left the one case the comment exists to warn about outside
   * what `strict` could see, and a future `template.lastPressedAt.length` would have compiled.
   * Every reader treats absent as "never pressed", which is what every template predating the
   * column actually is.
   */
  lastPressedAt?: string | null
  /**
   * **Optional, and that is the wire's doing too.** `encodeDefaults = false` drops a defaulted empty
   * collection from the frame entirely rather than sending `[]` — an *effect* template holds no rows
   * by construction, so it arrives with no `rows` field at all. Declaring this required hid unguarded
   * reads from `strict` (a `.length`, a `for…of`) behind the same lie `lastPressedAt`'s doc comment
   * above already warns against; `rows == null` is "no rows", the same answer `paletteRowsSwatch`
   * gives it.
   */
  rows?: PaletteRow[]
  fx: PaletteFx | null
  /**
   * How many **stored cue layers** apply this template. Gates delete.
   *
   * Never counts live programmer usage — that is the delete guard's `runningCount`, which is
   * deliberately not on this shape because it is in-memory only and would go stale in a list cache.
   */
  layerCount: number
  /**
   * How many busk pages hold a pad for this record — the row's "on *n* pages" hint, and the line
   * the delete confirm shows before those pads go with it.
   *
   * A hint, never a guard: it does not gate delete, `layerCount` alone does. Pages, not pads, so
   * two pads on one page count once — the question the operator is really asking is how many
   * places they would have to go and look.
   */
  buskPageCount: number
}

/**
 * Create / update payload.
 *
 * `notes` and `fadeDurationMs` carry an explicit `*Present` flag, because null is a *value* for both
 * (clear the notes; use the caller's default fade) and a PUT has to tell that from "leave it alone".
 *
 * **`rows` and `fx` carry no such flag, and could not use one.** Omitting either means "leave
 * that half alone"; sending one replaces it. Neither half can be *cleared*, because a palette with
 * no contents is not a state the write boundary allows — so there is no third meaning for a flag to
 * express. Send **at most one of the two**: which half a palette holds is fixed at creation, and a
 * PUT sending the wrong one for the stored kind is a 400 rather than a no-op.
 */
export interface PaletteInput {
  name?: string
  notes?: string | null
  notesPresent?: boolean
  fadeDurationMs?: number | null
  fadeDurationMsPresent?: boolean
  rows?: PaletteRow[]
  fx?: PaletteFx
}

/**
 * What a template is pressed on. `type: 'fixture'` names a whole fixture by its key **or one cell
 * of a multi-head fixture by its element key** (`shehds-1.zone-2`) — the cells contract every press
 * door resolves, never parsed client-side; `type: 'group'` names a group. A whole fixture whose
 * property lives only on its cells (the Shehds' colour) lands on those cells, the desk's fan-out.
 */
export interface PaletteTarget {
  type: 'fixture' | 'group'
  /** A fixture key, an element key (`type: 'fixture'`), or a group name. */
  key: string
}

/** `POST …/palettes/{id}/copy` — `CopyLookRequest`'s shape (library-sheets plan D10). */
export interface CopyPaletteRequest {
  targetProjectId: number
  /** Blank or absent keeps the source's name. */
  newName?: string
}

export interface CopyPaletteResponse {
  paletteId: number
  paletteName: string
  targetProjectId: number
  targetProjectName: string
  message: string
}

/** 409 body when a template is still applied by a layer. Rendered inline; offers "delete anyway". */
export interface PaletteInUseError {
  error: string
  code: 'PALETTE_IN_USE'
  layerCount: number
  cueIds: number[]
  cueNames: string[]
  /**
   * Effect parameters holding a `pal:{uuid}` reference to this template.
   *
   * A second kind of usage, and it fails differently from a layer: `force` deletes the *layers* but
   * cannot rewrite a parameter, so a forced delete leaves those effects naming nothing — and an
   * unresolvable reference reads as **white**. The guard has to say so.
   */
  fxReferenceCount?: number
  /**
   * Programmer layers tracking this template **right now** — a third kind of usage, and the only
   * one that is not stored anywhere.
   *
   * Distinct from `layerCount`, which counts saved cue layers. A forced delete stops it everywhere,
   * so this is a consequence to state rather than a reference to repoint.
   */
  runningCount?: number
  /**
   * Cue rows, Look rows and programmer values whose value references this palette
   * (palette-references plan D8). A forced delete keeps each as the value it resolves to now.
   */
  cueReferenceCount?: number
  lookReferenceCount?: number
  programmerReferenceCount?: number
}

/**
 * What *Apply as values* reports.
 *
 * The two arms report in different fields, because they do different things. A **value** template
 * writes literals: `written` counts them and `skipped` names the heads it could not reach. An
 * **effect** template mints detached programmer-band copies instead, so `written` stays 0 and
 * `fxIds` carries the instances — one per **target ref as named**, not one per head, because a
 * group selection stays one group-targeted effect with its distribution intact.
 */
export interface ApplyPaletteResponse {
  written: number
  skipped: { fixtureKey: string; attribute: string; reason: string }[]
  fxIds?: number[]
  /**
   * Each head's literal for a **value** palette, in the Look row grammar, on the property it landed
   * on — a cell by its element key, Spread's `write: false` shape. With `write: false` this is all
   * the desk did, and `written` counts what it would have written. Absent from a desk that predates
   * the field.
   */
  values?: { target: PaletteTarget; attribute: string; value: string }[]
}

/**
 * *Apply as values* (⌥click): literal values into Local. `families` is the selection's attribute mask (multi-screen
 * plan D4) — a template is one family, so under a mask it lands whole or is refused by name, 400
 * `PALETTE_OUTSIDE_MASK`, on both the value and the effect arm. Absent is every attribute.
 */
export interface ApplyPaletteRequest {
  targets: PaletteTarget[]
  fadeMs?: number
  families?: AttributeFamily[]
  /**
   * `false` resolves and answers `values` without writing anything or logging a press — the
   * focused-Look-layer arm (apply-model plan D7). Sent only when false: the desk's Json refuses an
   * unknown key, so a desk that predates it would 400 every *Apply as values* that carried `true`.
   */
  write?: false
}

/**
 * The press (a tap): a layer that tracks the template. `attributeMask` is what this client believes
 * the layer's mask is; the desk derives the real one and reports it back. `families` is the
 * selection's mask, refused as on [ApplyPaletteRequest] — on the **on** arm only, since a press
 * that takes the layer off comes off under any mask.
 */
export interface TogglePaletteRequest {
  targets: PaletteTarget[]
  attributeMask?: string
  families?: AttributeFamily[]
}

export interface TogglePaletteResponse {
  action: 'applied' | 'removed'
  /**
   * Effects the added layer spawned — non-zero for an effect template, 0 for a value one.
   *
   * It was always 0 while a template held no effects, and the field existed only because the toggle
   * shape is shared with a Look's. It now means what it says.
   */
  fxCount: number
  /**
   * The mask the layer actually carries — the template's own family, **derived server-side** from
   * its rows (or its effect's category) rather than echoed from the request. Null only for a
   * template whose contents name no known family. It can therefore disagree with the `attributeMask`
   * sent, which is the point: the send states what this client believed, and a disagreement
   * surfaces here rather than on the rig.
   */
  attributeMask: string | null
  /**
   * How many other palettes this press took heads off: the palettes of its family and kind it
   * replaced on the pressed heads (apply-model plan D2, D6). 0 on a `removed`. Optional on the wire:
   * a desk that predates the field sends nothing here.
   */
  released?: number
  /**
   * A per-fixture palette's heads the press did not name, and the pressed heads it lands nothing on
   * (lighting7 palette-references plan D14). Optional: an older desk sends neither.
   */
  omitted?: string[]
  notCovered?: string[]
}

/**
 * The editor's live panel, asked against a **draft**: these rows, optionally narrowed to these
 * heads. Empty `targets` means the whole patch an operator is offered — every head but an
 * infrastructure one; a target that names one still resolves it.
 *
 * A draft rather than a saved id because the panel's whole job is to answer "what will this do to my
 * rig?" *before* anything is written.
 */
export interface PaletteResolveRequest {
  rows: PaletteRow[]
  targets?: PaletteTarget[]
}

/** What one head will actually receive. */
export interface PaletteResolution {
  fixtureKey: string
  fixtureName: string
  typeKey: string
  attribute: string
  /** The property the value landed on — differs from `attribute` on a colour wheel. */
  resolvedAttributeName: string
  outcome: 'EXACT' | 'CLAMPED' | 'SNAPPED' | 'DEGRADED' | 'UNSUPPORTED'
  /**
   * The clamp, the slot name or a warm/cold white mix's temperature (`3400 K`), or the reason.
   * Null when nothing was lost.
   */
  detail: string | null
  /** ΔE against the requested colour, on a snap only — a wheel's slot or a white mix. */
  deltaE: number | null
  /** The resolved value in the canonical assignment grammar — for a swatch or a number. */
  value: string | null
}

export interface PaletteResolveResponse {
  entries: PaletteResolution[]
}
