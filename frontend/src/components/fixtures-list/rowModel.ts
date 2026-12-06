import type { PaletteTarget } from '../../api/palettesApi'
import { resolveCell } from './columns'
import { filterTerms, fixtureMatchesTerms } from '../../lib/fixtureSearch'
import type { CellResolution, ColumnKey } from './columns'
import type { ElementDescriptor, Fixture, AttributeDescriptor } from '../../store/fixtures'
import type { GroupSummary } from '../../api/groupsApi'
import type { LocateTarget } from '../../store/locate'
import { targetKey } from '../../lib/targetKey'
import { ATTRIBUTE_FAMILIES, familyForCategory, type AttributeFamily } from '../../lib/attributeFamily'
import { EMITTER_ATTRIBUTES, paletteAttributeFor, type PaletteAttribute } from '../../lib/paletteIntent'
import { spreadAttributesFor } from '../../lib/spreadIntent'
import { centreToDmx } from '../../lib/positionScale'
import { readColour, splitColourTerms, type FixtureColour } from '../../lib/fixtureColours'

/**
 * Stable row identity: `group:` and `fixture:` rows are top-level; `member:`
 * rows are a fixture rendered *inside* an expanded group, prefixed with the
 * group name so a fixture in two groups yields two distinct row ids.
 */
export type RowId = string

export function groupRowId(name: string): RowId {
  return `group:${name}`
}
export function fixtureRowId(key: string): RowId {
  return `fixture:${key}`
}
export function memberRowId(group: string, key: string): RowId {
  return `member:${group}:${key}`
}
/** Element sub-row id, scoped by the PARENT ROW id (not just the fixture key)
 *  so a fixture expanded under two groups yields distinct element row ids.
 *  Ids are only ever compared, never parsed, so the embedded colons are fine. */
export function elementRowId(parentRowId: RowId, elementKey: string): RowId {
  return `element:${parentRowId}:${elementKey}`
}

export type GroupRow = {
  kind: 'group'
  id: RowId
  name: string
  /** Member fixtures that survive the active filters, in the group's order (`memberKeys`).
   *  Deliberately NOT the full membership: everything driven from a group row
   *  (aggregate cells, batch edits, the count badge) must only touch fixtures
   *  the operator can see — editing a group row while a filter is active must
   *  not write DMX to hidden fixtures. */
  members: Fixture[]
  isExpanded: boolean
  /** Every member of the group is listed and survives the filters (venue-visit plan S7): the row
   *  then stands for the group itself, which [wholeGroupOf] reads. False where the desk sent no
   *  `memberKeys`, a filter hides a member, or the list leaves one out (an infrastructure head). */
  whole?: boolean
  /** The group's own colour (tables-colours plan D9: never its members'). */
  colour?: FixtureColour | null
}

export type FixtureRow = {
  kind: 'fixture'
  id: RowId
  fixture: Fixture
  /** Set on member rows (rendered indented under their group). */
  parentGroup?: string
  /** A member row's place in its group's order, 1-based (venue-visit plan S7) — counted over the
   *  whole membership, so a filter or a hidden head leaves its number unchanged. */
  memberPosition?: number
  /** True when this fixture's element sub-rows are rendered beneath it.
   *  Always false for fixtures without elements. */
  isExpanded: boolean
}

export type ElementRow = {
  kind: 'element'
  id: RowId
  /** The owning multi-head fixture — carried explicitly; element keys are
   *  NEVER parsed (`.pixel-N` vs `.element-N` formats vary by fixture type). */
  fixture: Fixture
  element: ElementDescriptor
  /** Copied from the parent fixture row (set when rendered inside a group). */
  parentGroup?: string
}

export type DividerRow = {
  kind: 'divider'
  id: RowId
  label: string
}

export type Row = GroupRow | FixtureRow | ElementRow | DividerRow

/** Rows that can open a detail sheet (everything except dividers). */
export type InfoRow = GroupRow | FixtureRow | ElementRow

export interface BuildRowsOptions {
  fixtures: Fixture[]
  groups: GroupSummary[]
  expandedGroups: ReadonlySet<string>
  /** Fixture KEYS whose element sub-rows are expanded. Keyed by key, not row
   *  id: expanding a fixture expands every instance across groups, matching
   *  the group-name keying of `expandedGroups`. Omitted = none expanded. */
  expandedFixtures?: ReadonlySet<string>
  textFilter: string
  /** Fixture keys currently lit (dimmer > 0). `undefined` = filter off. */
  litFixtureKeys?: ReadonlySet<string>
  /** When false, emit a flat fixture list in fixture-list order — no group or
   *  member rows, no Ungrouped divider. Multi-head element expansion still
   *  applies. Default true. */
  groupByGroups?: boolean
  /**
   * Each fixture's colour by key, read by a `colour:` term in [textFilter] alone. Pass it only while
   * the filter has one (`hasColourTerm`), so a recolour rebuilds the rows only when it can change
   * which are shown.
   */
  fixtureColours?: ReadonlyMap<string, FixtureColour>
}

/**
 * A row's colour: a group's own, else its fixture's — an element row is a head of its fixture and
 * wears that fixture's. Read per row by the tables from one index (`useFixtureColourIndex`), so a
 * recolour re-renders only the rows whose colour moved.
 */
export function rowColour(row: Row, fixtureColours: ReadonlyMap<string, FixtureColour>): FixtureColour | null {
  if (row.kind === 'divider') return null
  if (row.kind === 'group') return row.colour ?? null
  return fixtureColours.get(row.fixture.key) ?? null
}

/**
 * Flatten fixtures + groups into the visible row list.
 *
 * Order: groups in backend list order (each followed by its member rows, in
 * the group's own order, when expanded), then an "Ungrouped" divider and every fixture that belongs to no
 * group. Membership comes from `fixture.groups` — no per-group properties
 * fetch. A group survives the filters if any member does; when expanded, only
 * surviving members are shown. A `colour:` term also keeps a group of that colour (its own, D9), its
 * members then filtered by the other terms alone.
 */
export function buildRows(opts: BuildRowsOptions): Row[] {
  const { fixtures, groups, expandedGroups, expandedFixtures, textFilter, litFixtureKeys } = opts
  const terms = filterTerms(textFilter)

  const visible = (fixture: Fixture): boolean => {
    if (!fixtureMatchesTerms(fixture, terms, opts.fixtureColours?.get(fixture.key))) return false
    if (litFixtureKeys && !litFixtureKeys.has(fixture.key)) return false
    return true
  }
  const { colours: colourTerms, rest: textTerms } = splitColourTerms(terms)
  const visibleByText = (fixture: Fixture): boolean =>
    fixtureMatchesTerms(fixture, textTerms) && (litFixtureKeys == null || litFixtureKeys.has(fixture.key))

  const rows: Row[] = []

  // Fixture rows and (when expanded) their element sub-rows share one shape
  // whether the fixture renders top-level or as a group member. Element rows
  // are not individually filtered — they render only under a visible,
  // expanded parent.
  const pushFixtureRows = (fixture: Fixture, id: RowId, parentGroup?: string, memberPosition?: number) => {
    const elements = fixture.elements ?? []
    const isExpanded = elements.length > 0 && (expandedFixtures?.has(fixture.key) ?? false)
    rows.push({ kind: 'fixture', id, fixture, parentGroup, memberPosition, isExpanded })
    if (isExpanded) {
      for (const element of elements) {
        rows.push({
          kind: 'element',
          id: elementRowId(id, element.key),
          fixture,
          element,
          parentGroup,
        })
      }
    }
  }

  if (opts.groupByGroups === false) {
    for (const fixture of fixtures) {
      if (visible(fixture)) pushFixtureRows(fixture, fixtureRowId(fixture.key))
    }
    return rows
  }

  const membersByGroup = new Map<string, Fixture[]>()
  for (const fixture of fixtures) {
    for (const groupName of fixture.groups) {
      const list = membersByGroup.get(groupName)
      if (list) list.push(fixture)
      else membersByGroup.set(groupName, [fixture])
    }
  }

  for (const group of groups) {
    // The group's own order (venue-visit plan S7) — the order its effects and a spread over it run
    // in — where the desk sends it; fixture-list order otherwise, and for a key it does not name.
    const position = new Map((group.memberKeys ?? []).map((key, i) => [key, i]))
    const members = (membersByGroup.get(group.name) ?? [])
      .map((fixture, i) => ({ fixture, at: position.get(fixture.key) ?? position.size + i }))
      .sort((a, b) => a.at - b.at)
      .map(({ fixture }) => fixture)
    const colour = readColour(group.colour)
    const colourMatch = colourTerms != null && colour != null && colourTerms.includes(colour)
    const visibleMembers = members.filter(colourMatch ? visibleByText : visible)
    // A group is hidden only when filters excluded all its members; a group
    // that is genuinely empty still gets a row (it exists, and deep-links can
    // point at it).
    if (members.length > 0 && visibleMembers.length === 0 && !colourMatch) continue
    const isExpanded = expandedGroups.has(group.name)
    rows.push({
      kind: 'group',
      id: groupRowId(group.name),
      name: group.name,
      members: visibleMembers,
      isExpanded,
      whole: group.memberKeys != null && group.memberKeys.length > 0 && visibleMembers.length === group.memberKeys.length,
      colour: colour ?? undefined,
    })
    if (isExpanded) {
      for (const member of visibleMembers) {
        const at = position.get(member.key)
        pushFixtureRows(member, memberRowId(group.name, member.key), group.name, at === undefined ? undefined : at + 1)
      }
    }
  }

  // "Ungrouped" means no *rendered* group claims the fixture — not
  // `fixture.groups.length === 0`. If the groups query fails (or membership
  // names a group missing from the list), the fixture must still appear here
  // rather than vanish from the table entirely.
  const knownGroups = new Set(groups.map((g) => g.name))
  const ungrouped = fixtures.filter(
    (f) => !f.groups.some((name) => knownGroups.has(name)) && visible(f),
  )
  if (ungrouped.length > 0) {
    if (rows.length > 0) {
      rows.push({ kind: 'divider', id: 'divider:ungrouped', label: 'Ungrouped' })
    }
    for (const fixture of ungrouped) {
      pushFixtureRows(fixture, fixtureRowId(fixture.key))
    }
  }

  return rows
}

// === Batch apply ===

export type CellCommit =
  | { kind: 'slider'; value: number }
  | { kind: 'colour'; r: number; g: number; b: number; w?: number; a?: number; uv?: number }
  /** Position commits are per-axis: an omitted axis is left untouched, so a
   *  pan nudge on a batch selection doesn't overwrite every target's tilt
   *  with one row's aggregate.
   *
   *  An axis is said **either** as a byte (`pan`) **or** centre-relative
   *  (`panCentre`, venue-visit plan D3), never both. Centre-relative is the
   *  position editor's unit — `-128..127`, 0 the centre of travel — and it is
   *  resolved to each target's own byte in `clampCommitToResolution`, the one
   *  place with the target descriptor in hand: the same fraction of that
   *  head's travel (`lib/positionScale.ts`), exactly `128 + value` on the
   *  0–255 axis every head in this rig has. */
  | { kind: 'position'; pan?: number; tilt?: number; panCentre?: number; tiltCentre?: number }
  | { kind: 'setting'; level: number }
  /** One control of a Controls cell, by its property name, as a byte — a slider's level or a setting's step. */
  | { kind: 'control'; attribute: string; level: number }

/**
 * What tells two commits to one cell apart for the commit throttle, which keeps only the latest
 * commit per key: a Controls cell's commits to two different controls are both kept.
 */
export function commitKeySuffix(commit: CellCommit): string {
  return commit.kind === 'control' ? `\u0000${commit.attribute}` : ''
}

/**
 * Anything a batch write can address: a whole fixture, or one element of a
 * multi-head fixture. `Fixture` and `ElementDescriptor` are both structurally
 * assignable — no adapters at call sites. `key` is what cue-mode writes use
 * as their `targetKey` (element keys are valid there).
 */
export interface WriteTarget {
  key: string
  attributes: AttributeDescriptor[]
  /** Present on fixture targets. When a column resolves to nothing against
   *  `attributes`, planBatchWrites falls through to one write per element. */
  elements?: ElementDescriptor[]
  /**
   * Present on **element** targets: the owning fixture's key. Element keys are never parsed
   * (`.pixel-N` vs `.element-N` varies by fixture type), so this is the one way a reader that has
   * only the target — the colour editor, mounting one appearance leaf per parent for Pick — gets
   * back to the head it belongs to. Absent on a fixture target, whose `key` is its own.
   */
  fixtureKey?: string
  /**
   * With [fixtureKey]: the element's **position** in its parent's element list, which is the index
   * the parent's appearance `segments` are read by (the rig tile's rule). Position rather than
   * `ElementDescriptor.index` so a reader and the segment list cannot disagree on a fixture whose
   * indices are not dense.
   */
  cellIndex?: number
}

/** The write targets a single row stands for: a group row its members, a
 *  fixture row its fixture, an element row its element. The one place row
 *  kind is mapped to targets — single-row edits, selection expansion, and
 *  cell display all go through it. */
export function rowWriteTargets(row: Row): WriteTarget[] {
  switch (row.kind) {
    case 'group':
      return row.members
    case 'fixture':
      return [row.fixture]
    case 'element': {
      // Stamped here, the one place a row becomes targets, so every consumer of an element target
      // — the batch, the marquee's expansion, the colour editor's heads — sees the same parent.
      const cellIndex = (row.fixture.elements ?? []).findIndex((element) => element.key === row.element.key)
      return [{ ...row.element, fixtureKey: row.fixture.key, cellIndex: cellIndex < 0 ? undefined : cellIndex }]
    }
    case 'divider':
      return []
  }
}

/** The locate target a row stands for (element rows locate their own element
 *  key — the backend resolves those). Shared by the toolbar's locate list and
 *  the per-row hover button so the two can never disagree. */
export function rowLocateTarget(row: Row): LocateTarget | null {
  switch (row.kind) {
    case 'group':
      return { type: 'group', key: row.name }
    case 'fixture':
      return { type: 'fixture', key: row.fixture.key }
    case 'element':
      return { type: 'fixture', key: row.element.key }
    case 'divider':
      return null
  }
}

/**
 * Fixture keys already covered at whole-fixture level by the selection: a
 * selected fixture/member row, or membership of a selected group row.
 * Element rows under a covered parent must be dropped by every selection-wide
 * action (writes, locate) regardless of row order — ⌘A selects parent and
 * children together, and acting on both double-writes or double-toggles.
 */
export function coveredFixtureKeys(
  rows: readonly Row[],
  selectedIds: ReadonlySet<RowId>,
): Set<string> {
  const covered = new Set<string>()
  for (const row of rows) {
    if (!selectedIds.has(row.id)) continue
    if (row.kind === 'group') for (const member of row.members) covered.add(member.key)
    else if (row.kind === 'fixture') covered.add(row.fixture.key)
  }
  return covered
}

/**
 * How many distinct **fixtures** the rows in front of the operator stand for.
 *
 * Deduped by fixture key, and that is the whole point of it being a function rather than a
 * `rows.filter(r => r.kind === 'fixture').length` at the call site. `buildRows` calls
 * `pushFixtureRows` once per group membership, so a head patched into two expanded groups is two
 * `fixture` rows; counting rows would report 26 heads on a rig of 25. It sits beside
 * [selectedRowTargets], which dedupes by the same key for the same reason ("a fixture selected
 * through two group memberships is one head") — and the two are rendered *side by side* in the
 * programmer's legend footer as `N fixtures · M selected`, so one deduping and the other not is
 * how that footer comes to read "26 fixtures · 25 selected" with everything on screen selected.
 *
 * Group and element rows are not fixtures and do not count: a group is a way of naming heads, and
 * an element is one head's sub-row. Dividers are not rows of anything.
 */
export function countFixtureRows(rows: readonly Row[]): number {
  const seen = new Set<string>()
  for (const row of rows) {
    if (row.kind === 'fixture') seen.add(row.fixture.key)
  }
  return seen.size
}

/**
 * What the selected rows *are*, as targets — a group row one `group` entry, never its members.
 *
 * Three callers, and the third is why this is a function rather than a memo in one of them: the
 * locate toolbar, the per-row locate button, and the desk-selection bridge
 * (`useDeskSelectionBridge`). §3.2 of `midi-surface-plan.md` names the mistake it exists to
 * prevent — publishing the `programmer` scope's `targetKeys` instead, which
 * `expandSelectionToTargets` has already flattened to member keys carrying no group entry and no
 * discriminator. A marquee over *Front wash* would then arrive at the desk as eight loose
 * fixtures, the strip's group select LED would stay dark, and nothing would light the group row
 * again on the way back.
 *
 * Element rows under a covered parent are dropped and the result is deduped by `(type, key)`, both
 * for locate's reason: a fixture selected through two group memberships must toggle once, and
 * locating a parent already resolves its elements.
 */
export function selectedRowTargets(
  rows: readonly Row[],
  selectedIds: ReadonlySet<RowId>,
): LocateTarget[] {
  const seen = new Set<string>()
  const targets: LocateTarget[] = []
  for (const row of selectedContributingRows(rows, selectedIds)) {
    const target = rowLocateTarget(row)
    if (!target) continue
    const key = targetKey(target)
    if (seen.has(key)) continue
    seen.add(key)
    targets.push(target)
  }
  return targets
}

/**
 * Where a **template** press lands for these rows: the heads they stand for, as
 * `{type: 'fixture', key}` — the shape `POST /palettes/{id}/apply` and `/toggle` take.
 *
 * [selectedRowTargets] does not answer this: it keeps a group row *as a group*, which the desk
 * then expands to every member — including the ones an active filter hides, and "editing a group
 * row while a filter is active must not write to hidden fixtures" is the rule every other
 * group-row action here keeps (`GroupRow.members`). So a group row lands on its visible members, a
 * fixture row on its fixture, and an element row **on its cell** — `{type: 'fixture', key:
 * element.key}`, the cells contract the desk resolves — with an element row under a selected
 * parent dropped, the parent covering it. Deduped by key: a fixture selected through two group
 * memberships is one head.
 *
 * That is exactly [spreadTargetsFor]'s answer, so it is that walk. They were two until venue-visit
 * plan S1: this one folded an element row onto its fixture, on the belief that the template route
 * would drop an element key. It never did, and the fold put a colour pressed on one zone of a Shehds
 * onto a parent with no colour. A whole fixture whose property lives only on its cells is fanned to
 * them by the desk, so a fixture row still reaches every cell. Two names for one walk because the
 * two presses are different questions that happen to share an answer.
 */
export function paletteTargetsFor(
  rows: readonly Row[],
  selectedIds: ReadonlySet<RowId>,
): LocateTarget[] {
  return spreadTargetsFor(rows, selectedIds)
}

/**
 * Where a **spread** lands for these rows: the marquee's heads as the desk takes them
 * (editor-kit plan D4) — a group row expanded to its **visible** members (the filter rule every
 * group-row action keeps), a fixture row as itself, and an element row **as a cell**,
 * `{type: 'fixture', key: element.key}`, the cells contract the desk already takes
 * (`rowLocateTarget` publishes it and `BuskRigOrder` sorts it).
 *
 * It is [expandSelectionToTargets]'s walk — the same dedupe, the same drop of an element row under
 * a covered parent — read as cue targets, through [spreadTargetsOf], so the container's per-column
 * targets and this answer cannot name different heads for one marquee. [paletteTargetsFor] is this
 * walk too since venue-visit plan S1, when it stopped folding a cell onto its fixture.
 */
export function spreadTargetsFor(
  rows: readonly Row[],
  selectedIds: ReadonlySet<RowId>,
): LocateTarget[] {
  return spreadTargetsOf(expandSelectionToTargets(rows, selectedIds))
}

/**
 * The group these rows stand for **whole**, or undefined: the selection is exactly one group row and
 * every member of the group is listed and visible ([GroupRow.whole]). A spread over it then names the
 * group itself, so the desk runs it in the group's member order — the order the list's numbers show
 * (venue-visit plan S7: a spread whose one target is a group). Anything else — a filtered group, two
 * rows, a group and a fixture — spreads over its heads, in rig order.
 */
export function wholeGroupOf(rows: readonly Row[], selectedIds: ReadonlySet<RowId>): string | undefined {
  const contributing = selectedContributingRows(rows, selectedIds)
  if (contributing.length !== 1) return undefined
  const row = contributing[0]
  return row.kind === 'group' && row.whole === true ? row.name : undefined
}

/** [spreadTargetsFor] over write targets already expanded: every target by its own key, a cell by its element key. */
export function spreadTargetsOf(targets: readonly WriteTarget[]): LocateTarget[] {
  const seen = new Set<string>()
  const out: LocateTarget[] = []
  for (const target of targets) {
    if (seen.has(target.key)) continue
    seen.add(target.key)
    out.push({ type: 'fixture', key: target.key })
  }
  return out
}

/**
 * The template property a grid column spreads as — the column → `PaletteAttribute` map of
 * editor-kit plan D4. Null for a column outside the vocabulary: Speed spreads as **raw** bytes
 * (D15), and Gobo, Prism and Controls do not spread at all (a wheel slot is per-model; a prism is a
 * switch; a Controls cell is several properties).
 */
export function spreadAttributeForColumn(col: ColumnKey): PaletteAttribute | null {
  switch (col) {
    case 'dimmer':
      return paletteAttributeFor('dimmer')
    case 'strobe':
      return paletteAttributeFor('strobe')
    case 'colour':
      return paletteAttributeFor('rgbColour')
    case 'position':
      return paletteAttributeFor('position')
    case 'zoom':
      return paletteAttributeFor('zoom')
    case 'focus':
      return paletteAttributeFor('focus')
    case 'iris':
      return paletteAttributeFor('iris')
    case 'gobo':
    case 'prism':
    case 'speed':
    case 'controls':
      return null
  }
}

/** Whether one head — a fixture or an element — has something this template property resolves against. */
function headTakesAttribute(attributes: readonly AttributeDescriptor[], attribute: PaletteAttribute): boolean {
  switch (attribute.attribute) {
    case 'rgbColour':
      return attributes.some((p) => p.type === 'colour' || p.type === 'whiteMix')
    // The bundled emitters are omitted from the flat descriptor list, so read the colour
    // descriptor's channels (`targetEmitters`'s rule).
    case 'white':
      return attributes.some((p) => (p.type === 'colour' && p.whiteChannel != null) || p.category === 'white')
    case 'amber':
      return attributes.some((p) => (p.type === 'colour' && p.amberChannel != null) || p.category === 'amber')
    case 'uv':
      return attributes.some((p) => (p.type === 'colour' && p.uvChannel != null) || p.category === 'uv')
    case 'position':
      return resolveCell([...attributes], 'position') != null
    case 'prism':
      return attributes.some((p) => p.category === 'prism')
    default:
      // dimmer, strobe, zoom, focus, iris, frost: a property in that category.
      return attributes.some((p) => p.category === attribute.attribute)
  }
}

/**
 * The properties of [family] a spread over these targets can carry — the Property row's items
 * (D4): the template vocabulary for the family, minus the switch, kept to what **some** head in
 * the selection has. A Colour marquee over RGBW heads offers Colour · White, over RGB heads Colour
 * alone; a Dimmer marquee over heads with a strobe offers Level · Strobe. An element's properties
 * count for its fixture, as [targetFamilies] counts them.
 */
export function spreadAttributesOffered(targets: readonly WriteTarget[], family: AttributeFamily): PaletteAttribute[] {
  return spreadAttributesFor(family).filter((attribute) =>
    targets.some(
      (target) =>
        headTakesAttribute(target.attributes, attribute) ||
        (target.elements ?? []).some((element) => headTakesAttribute(element.attributes, attribute)),
    ),
  )
}

/**
 * How many steps a spread **over Cells** has for these targets, and 0 where the switch has nothing
 * to split (D5): a fixture target's cells count, and a cell selected on its own is one — the busk
 * tab's `selectedCells` reading, so *Over: Cells* counts the same way from either surface. Zero
 * unless some fixture target has cells, since a selection of lone cells is already over cells.
 */
export function spreadCellCount(targets: readonly WriteTarget[]): number {
  if (!targets.some((target) => (target.elements?.length ?? 0) > 0)) return 0
  let count = 0
  for (const target of targets) {
    const cells = target.elements?.length ?? 0
    count += cells > 0 ? cells : 1
  }
  return count
}

/**
 * The attribute families these targets can take at all — what a head *has*, never what it is
 * currently showing. An element's properties count for its fixture, so a pixel bar whose colour
 * lives on its elements is a colour target.
 *
 * This is the capability half of template compatibility (fx-templates D6): a template is in exactly
 * one family, so "does the selection have anything in that family" is the whole question, and it is
 * answered from descriptors rather than from `Fixture.capabilities` because BEAM has no capability
 * string — `fixturesSupportingFamily` counts every head for it, where a descriptor set can say
 * whether a head has a wheel, a zoom, an iris.
 */
export function targetFamilies(
  targets: readonly { attributes: readonly AttributeDescriptor[]; elements?: readonly { attributes: readonly AttributeDescriptor[] }[] }[],
): AttributeFamily[] {
  const out = new Set<AttributeFamily>()
  // A trigger or a command is no attribute a head can take: neither can be held by a template or a
  // layer, so a head whose only beam-ish descriptor is a reset must not offer Beam.
  const add = (attribute: AttributeDescriptor) => {
    if (attribute.type !== 'trigger' && attribute.type !== 'command') out.add(familyForCategory(attribute.category))
  }
  for (const target of targets) {
    for (const attribute of target.attributes) add(attribute)
    for (const element of target.elements ?? []) {
      for (const attribute of element.attributes) add(attribute)
    }
  }
  return ATTRIBUTE_FAMILIES.filter((family) => out.has(family))
}

/**
 * Which bundled colour emitters these targets have — the other half of template compatibility.
 *
 * A **union**, exactly like [targetFamilies] beside it: offer the template if *any* selected head
 * can serve it, and let the per-head refusal report the rest as skips. An intersection would make a
 * mixed selection offer almost nothing, which is the state an operator busks in most of the time.
 *
 * Answered from descriptors, and it has to be: `bundleWithColour` sliders are **omitted** from the
 * flat descriptor list and folded into the colour descriptor's `whiteChannel` / `amberChannel` /
 * `uvChannel` (see `hooks/useTargetAttributes`), so scanning categories the way [targetFamilies]
 * does would find no emitter on any head. The `slider`-with-that-category arm is the belt to that
 * braces — it costs one comparison and catches a head that publishes an emitter as a plain slider
 * rather than folding it in.
 */
export function targetEmitters(targets: readonly WriteTarget[]): string[] {
  const out = new Set<string>()
  // Narrowed on `type`, never cast. `AttributeDescriptor`'s colour arm declares the three channel
  // fields, so this type-checks for free — and an earlier version that reached them through an
  // `as Record<string, unknown>` also read a `memberColourChannels` that is not on this union at
  // all (it belongs to `GroupColourAttributeDescriptor`, which never reaches a `WriteTarget`: group
  // rows are expanded to member fixtures before they get here). The cast is what let that dead
  // branch compile.
  const scan = (attributes: readonly AttributeDescriptor[]) => {
    for (const attribute of attributes) {
      if (attribute.type === 'colour') {
        if (attribute.whiteChannel != null) out.add('white')
        if (attribute.amberChannel != null) out.add('amber')
        if (attribute.uvChannel != null) out.add('uv')
      } else if (attribute.type === 'slider' && EMITTER_ATTRIBUTES.includes(attribute.category)) {
        out.add(attribute.category)
      }
    }
  }
  for (const target of targets) {
    scan(target.attributes)
    for (const element of target.elements ?? []) scan(element.attributes)
  }
  return EMITTER_ATTRIBUTES.filter((emitter) => out.has(emitter))
}

/**
 * The selected rows that stand for something, in visible order — the subtle half of every
 * selection-wide action, factored out so it is written once.
 *
 * A row contributes when it is selected **and** is not an element row whose parent fixture is
 * already covered. That second clause is the one worth having in one place: ⌘A selects a parent and
 * its children together, so acting on both double-writes a value or cancels a locate toggle
 * outright. [selectedRowTargets] and [expandSelectionToTargets] differ only in what they extract
 * per row and how they dedupe; they used to differ in this too, by copy.
 */
function selectedContributingRows(
  rows: readonly Row[],
  selectedIds: ReadonlySet<RowId>,
): Row[] {
  const covered = coveredFixtureKeys(rows, selectedIds)
  return rows.filter(
    (row) =>
      selectedIds.has(row.id) && !(row.kind === 'element' && covered.has(row.fixture.key)),
  )
}

/**
 * [selectedRowTargets] read backwards: which rows stand for these targets.
 *
 * Every row that answers a target, not the first — a fixture in two expanded groups is two rows and
 * both are the same head, so lighting one and not the other would look like a bug. A target with no
 * row (filtered out, or a group this list is not showing) contributes nothing, which is what keeps
 * the desk's list wider than the view rather than the view narrowing the desk's.
 */
export function rowIdsForTargets(
  rows: readonly Row[],
  targets: readonly LocateTarget[],
): RowId[] {
  if (targets.length === 0) return []
  const wanted = new Set(targets.map(targetKey))
  const ids: RowId[] = []
  for (const row of rows) {
    const target = rowLocateTarget(row)
    if (target && wanted.has(targetKey(target))) ids.push(row.id)
  }
  return ids
}

/**
 * Expand a selection to the distinct write targets it covers, in visible row
 * order: group rows contribute their members (in the group's own order),
 * fixture/member rows contribute their fixture, element rows contribute their
 * element. Deduped by key, and element rows whose parent fixture is already
 * covered are dropped (see coveredFixtureKeys).
 */
export function expandSelectionToTargets(
  rows: readonly Row[],
  selectedIds: ReadonlySet<RowId>,
): WriteTarget[] {
  const seen = new Set<string>()
  const out: WriteTarget[] = []
  for (const row of selectedContributingRows(rows, selectedIds)) {
    for (const target of rowWriteTargets(row)) {
      if (seen.has(target.key)) continue
      seen.add(target.key)
      out.push(target)
    }
  }
  return out
}

/** Does this commit make sense against this resolution? A colour commit can't
 *  drive a colour *wheel* (option levels, not RGB), and vice versa; it can drive a white mix,
 *  which the desk lands as the nearest mix. */
export function commitMatchesResolution(
  commit: CellCommit,
  res: CellResolution,
): boolean {
  if (!res) return false
  switch (commit.kind) {
    case 'slider':
      return res.kind === 'slider'
    case 'colour':
      return res.kind === 'colour' || res.kind === 'white-mix'
    case 'position':
      return res.kind === 'position'
    case 'setting':
      return res.kind === 'setting' || res.kind === 'colour-setting'
    case 'control':
      return res.kind === 'controls' && res.attributes.some((attribute) => attribute.name === commit.attribute)
  }
}

export interface PlannedWrite {
  target: WriteTarget
  resolution: NonNullable<CellResolution>
  /** The commit clamped to THIS target's descriptor ranges. */
  commit: CellCommit
}

function clamp(value: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, Math.round(value)))
}

/**
 * Clamp a commit's values to one fixture's descriptor ranges. A batch commit
 * carries a single value picked against the edited row's ranges; each target
 * fixture may have a narrower (or wider) channel range — e.g. a 540° pan next
 * to a 255-step one — so the clamp has to happen per resolution, at the one
 * place that has the target descriptor in hand.
 */
export function clampCommitToResolution(
  commit: CellCommit,
  resolution: NonNullable<CellResolution>,
): CellCommit {
  if (commit.kind === 'slider' && resolution.kind === 'slider') {
    const { min, max } = resolution.attribute
    return { kind: 'slider', value: clamp(commit.value, min, max) }
  }
  if (commit.kind === 'position' && resolution.kind === 'position') {
    // A centre-relative value resolves through the target's own axis range, so a batch over
    // heads of different ranges lands each at the same fraction of its own travel.
    const panFromCentre =
      commit.panCentre === undefined
        ? undefined
        : centreToDmx(commit.panCentre, { min: resolution.panMin, max: resolution.panMax })
    const tiltFromCentre =
      commit.tiltCentre === undefined
        ? undefined
        : centreToDmx(commit.tiltCentre, { min: resolution.tiltMin, max: resolution.tiltMax })
    const pan = commit.pan ?? panFromCentre
    const tilt = commit.tilt ?? tiltFromCentre
    return {
      kind: 'position',
      pan: pan === undefined ? undefined : clamp(pan, resolution.panMin, resolution.panMax),
      tilt: tilt === undefined ? undefined : clamp(tilt, resolution.tiltMin, resolution.tiltMax),
    }
  }
  if (commit.kind === 'control' && resolution.kind === 'controls') {
    const attribute = resolution.attributes.find((a) => a.name === commit.attribute)
    if (attribute?.type === 'slider') return { ...commit, level: clamp(commit.level, attribute.min, attribute.max) }
    return { ...commit, level: clamp(commit.level, 0, 255) }
  }
  return commit
}

/**
 * What one cell editor's commit will land on — the marquee's heads for a cell inside it, the row's
 * own targets otherwise — as the editor needs to read it (editor-kit plan D8, D13, D14).
 *
 * [count] is resolutions, not rows: a collapsed 12-head bar's colour cell lands on twelve, which is
 * what `planBatchWrites` expands the commit into. [skipped] is the targets that resolve nothing for
 * the column — a marquee is geometric and sweeps the par's empty Gobo cell along with the spot's —
 * and is what the read-out says (*2 heads have no gobo · skipped*). [resolutions] is what the
 * editor reads its ranges and annotations off: whether every head's dimmer is 0–255, whether every
 * head's position axes share a range.
 */
export interface CellBatch {
  count: number
  skipped: number
  resolutions: readonly NonNullable<CellResolution>[]
  /**
   * The targets themselves, in visible row order — the marquee's heads for this column. The colour
   * editor reads them for its emitter counts, its hidden appearance leaves and the template
   * targets its Save and its Palettes band land on (editor-kit plan D10, D12); a count and a resolution list
   * cannot name a head. Optional only because a cell mounted with no batch (`CueValueGrid`, a
   * read-only row) builds a one-row stand-in from its own resolutions, which name no head;
   * [batchForTargets] always fills it.
   */
  targets?: readonly WriteTarget[]
}

/** One column's [CellBatch] over its targets — the container keeps one per marquee column. */
export function batchForTargets(targets: readonly WriteTarget[], col: ColumnKey): CellBatch {
  const resolutions: NonNullable<CellResolution>[] = []
  let skipped = 0
  for (const target of targets) {
    const cells = resolveTargetCells(target, col)
    if (cells.length === 0) skipped += 1
    for (const cell of cells) resolutions.push(cell.resolution)
  }
  return { count: resolutions.length, skipped, resolutions, targets }
}

/**
 * Two position commits inside one throttle window, as one: the later commit's axis wins where it
 * says one, the earlier one's is kept where it does not — so a pan tick does not discard a pending
 * tilt tick (or vice versa). **Per axis, one unit**: an axis said centre-relative clears the byte
 * the pending commit carried for it, and a byte clears the centre value, because
 * `clampCommitToResolution` reads the byte first and a stale byte beside a fresh centre value
 * would win. Before this existed the container's merge copied `pan` / `tilt` alone and the
 * editor's third commit in a window became an empty write (editor-kit session 1 review, finding 1).
 */
export function mergePositionCommits(
  prev: Extract<CellCommit, { kind: 'position' }>,
  next: Extract<CellCommit, { kind: 'position' }>,
): Extract<CellCommit, { kind: 'position' }> {
  const out: Extract<CellCommit, { kind: 'position' }> = { kind: 'position' }
  if (next.pan !== undefined) out.pan = next.pan
  else if (next.panCentre !== undefined) out.panCentre = next.panCentre
  else if (prev.pan !== undefined) out.pan = prev.pan
  else if (prev.panCentre !== undefined) out.panCentre = prev.panCentre
  if (next.tilt !== undefined) out.tilt = next.tilt
  else if (next.tiltCentre !== undefined) out.tiltCentre = next.tiltCentre
  else if (prev.tilt !== undefined) out.tilt = prev.tilt
  else if (prev.tiltCentre !== undefined) out.tiltCentre = prev.tiltCentre
  return out
}

export interface TargetResolution {
  target: WriteTarget
  resolution: NonNullable<CellResolution>
}

/**
 * THE parent-first precedence rule, in one place: a target's own properties
 * claim the column outright when they resolve it (the backend's canonical
 * multi-head shape is a master dimmer/strobe on the parent with
 * colour/position on the heads); only when they resolve nothing do elements
 * contribute one resolution each, in element order. Cell display
 * (buildRowCells), batch writes (planBatchWrites), and Highlight's dimmer
 * lookup all go through this, so what a row shows is always what an edit
 * writes. Precedence keys on resolution nullness, never on commit shape — a
 * parent colour wheel claims the colour column even though a colour commit
 * against it is later skipped.
 */
export function resolveTargetCells(target: WriteTarget, col: ColumnKey): TargetResolution[] {
  const own = resolveCell(target.attributes, col)
  if (own) return [{ target, resolution: own }]
  const out: TargetResolution[] = []
  for (const element of target.elements ?? []) {
    const resolution = resolveCell(element.attributes, col)
    if (resolution) out.push({ target: element, resolution })
  }
  return out
}

/**
 * The single code path behind group-row edit, multi-select batch apply, and
 * single-row edit (n = 1): which targets actually take this commit on this
 * column, with their resolved descriptors and the commit clamped to each
 * target's own ranges. Targets without the property, or whose property can't
 * take the commit's shape, are skipped. Multi-head expansion and parent
 * precedence come from resolveTargetCells; element writes land inline at the
 * parent's position (the ordering the raw spread depends on).
 */
export function planBatchWrites(
  targets: readonly WriteTarget[],
  col: ColumnKey,
  commit: CellCommit,
): PlannedWrite[] {
  const out: PlannedWrite[] = []
  for (const outer of targets) {
    for (const { target, resolution } of resolveTargetCells(outer, col)) {
      if (!commitMatchesResolution(commit, resolution)) continue
      out.push({
        target,
        resolution,
        commit: clampCommitToResolution(commit, resolution),
      })
    }
  }
  return out
}

// === Deep-link select params ===
//
// The `?select=` search-param vocabulary is authored by the command palette
// and parsed by the Fixtures List route; both sides go through these helpers
// so the format lives in exactly one place.

/** What ← or → does to the anchor row. See [treeKeyAction]. */
export type TreeKeyAction =
  | { kind: 'expand'; row: GroupRow | FixtureRow }
  | { kind: 'collapse'; row: GroupRow | FixtureRow }
  | { kind: 'select-parent'; rowId: RowId }

/**
 * The tree half of the list's keyboard: → opens the anchor row, ← closes it or climbs to its parent.
 *
 * The ARIA tree convention, applied to the two kinds of row that open — a group row over its
 * members, and a multi-head fixture over its elements. → on a closed one opens it and does nothing
 * on anything else; ← on an open one closes it, and on a row that is *inside* something — a member
 * of a group, an element of a fixture — moves the selection up to the parent instead, so a second
 * ← then closes it. Null where the key means nothing here, so the caller leaves the event alone.
 *
 * A member's parent is its group row; an element's is the fixture row it was rendered under, which
 * is the member row when that fixture sits in a group (`elementRowId` scopes by the parent row for
 * the same reason). Ids are built by the same helpers `buildRows` uses, so the two cannot drift.
 */
export function treeKeyAction(row: Row, key: 'ArrowLeft' | 'ArrowRight'): TreeKeyAction | null {
  if (row.kind === 'divider') return null
  const expandable =
    row.kind === 'group' || (row.kind === 'fixture' && (row.fixture.elements?.length ?? 0) > 0)
  if (key === 'ArrowRight') {
    return expandable && !row.isExpanded ? { kind: 'expand', row } : null
  }
  if (expandable && row.isExpanded) return { kind: 'collapse', row }
  if (row.kind === 'element') {
    const parent = row.parentGroup
      ? memberRowId(row.parentGroup, row.fixture.key)
      : fixtureRowId(row.fixture.key)
    return { kind: 'select-parent', rowId: parent }
  }
  if (row.kind === 'fixture' && row.parentGroup !== undefined) {
    return { kind: 'select-parent', rowId: groupRowId(row.parentGroup) }
  }
  return null
}

export type SelectParam = { kind: 'fixture' | 'group'; key: string }

export function fixtureSelectParam(key: string): string {
  return `fixture:${key}`
}

export function groupSelectParam(name: string): string {
  return `group:${name}`
}

export function parseSelectParam(raw: string): SelectParam | null {
  const separator = raw.indexOf(':')
  if (separator === -1) return null
  const kind = raw.slice(0, separator)
  const key = raw.slice(separator + 1)
  if ((kind !== 'fixture' && kind !== 'group') || key === '') return null
  return { kind, key }
}

/**
 * Where a template press or record lands for these targets: each target by its own key — a whole
 * fixture as itself, a **cell as its element key** (`{type: 'fixture', key: element.key}`, the
 * cells contract the desk resolves) — deduped, and a cell dropped where its parent is in the batch
 * too, since the parent covers it (`paletteTargetsFor`'s rule, over the batch's targets rather than
 * the rows, which a cell never sees).
 *
 * A cell used to be folded onto its parent, on the belief that the template route would drop an
 * element key. It never did, and the fold was the bug (venue-visit plan S1): pressing a colour onto
 * one zone of a Shehds landed it on the parent, which has no colour. The desk now fans a parent
 * whose colour lives on its cells out to those cells itself, so a whole-fixture target still means
 * every cell.
 */
export function paletteTargetsOf(targets: readonly WriteTarget[]): PaletteTarget[] {
  const parents = new Set(targets.filter((target) => target.fixtureKey == null).map((target) => target.key))
  const seen = new Set<string>()
  const out: PaletteTarget[] = []
  for (const target of targets) {
    if (target.fixtureKey != null && parents.has(target.fixtureKey)) continue
    if (seen.has(target.key)) continue
    seen.add(target.key)
    out.push({ type: 'fixture', key: target.key })
  }
  return out
}
