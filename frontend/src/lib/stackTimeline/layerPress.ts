import type { CueTarget } from '@/api/cuesApi'
import type { TimelineLayer, TimelineSourceRef } from '@/api/stackTimelineApi'
import { type Coverage, distinctTargets, targetKeyOf } from './coverage'

/** A palette as a press reads it. */
export interface PressPalette {
  id: number
  uuid: string
  name: string
  family: string | null
  isGeneric: boolean
  kind: 'value' | 'fx'
  rows: readonly { targetType: string; targetKey: string }[]
}

export interface PressLook {
  id: number
  uuid: string
  name: string
  families: readonly string[]
  /** The fixtures it lands on, or null where nothing drawn says. */
  heads: readonly string[] | null
}

/** The records a press reads, or undefined for one this window has not read. */
export interface PressRecords {
  palette: (id: number) => PressPalette | undefined
  look: (id: number) => PressLook | undefined
}

/** A cue's layers after a press, or null where the press is one the desk refuses or this window cannot work out. */
export interface PressResult {
  layers: TimelineLayer[]
  applied: boolean
  /** The other palettes it took off the pressed heads. */
  released: TimelineLayer[]
}

/** The settings a press lends an arriving layer. */
export type LayerSettings = Pick<
  TimelineLayer,
  'enabled' | 'amount' | 'blendMode' | 'attributeMask' | 'stomp' | 'delayMs' | 'intervalMs' | 'randomWindowMs' | 'speedMasterUuid' | 'rateSpeedMasterUuid'
>

export function layerSettingsOf(layer: TimelineLayer): LayerSettings {
  return {
    enabled: layer.enabled,
    amount: layer.amount,
    blendMode: layer.blendMode,
    attributeMask: layer.attributeMask,
    stomp: layer.stomp,
    delayMs: layer.delayMs ?? null,
    intervalMs: layer.intervalMs ?? null,
    randomWindowMs: layer.randomWindowMs ?? null,
    speedMasterUuid: layer.speedMasterUuid,
    rateSpeedMasterUuid: layer.rateSpeedMasterUuid,
  }
}

export function withLayerSettings(layer: TimelineLayer, settings: Partial<LayerSettings>): TimelineLayer {
  const next = { ...layer, ...settings }
  return { ...next, timed: next.delayMs != null || next.intervalMs != null || next.randomWindowMs != null }
}

/** A layer not yet the desk's: its id is given when the cue's layers are put together. */
export const NEW_LAYER_ID = 0

export function isLayerOf(layer: TimelineLayer, source: TimelineSourceRef): boolean {
  return layer.source.kind === source.kind && layer.source.id === source.id
}

/** A layer or reference row's place in its cue: whole for a Look, any of its targets for a palette. */
export function layerFills(layer: TimelineLayer, source: TimelineSourceRef, target: CueTarget | null): boolean {
  if (!isLayerOf(layer, source)) return false
  if (source.kind === 'LOOK') return true
  if (target == null) return layer.targets.length === 0
  return layer.targets.some((t) => targetKeyOf(t) === targetKeyOf(target))
}

function sameLayerSettings(a: TimelineLayer, b: TimelineLayer): boolean {
  return JSON.stringify(layerSettingsOf(a)) === JSON.stringify(layerSettingsOf(b))
}

/**
 * A Look's or a palette's press into a stored cue, by the desk's rules (`fx/LayerPress.kt`,
 * `routes/cueReferencePress.kt`): the two are held to one list of cases,
 * `src/test/resources/stackTimeline/edits.fixture.json`.
 */
export class LayerPresser {
  constructor(
    private readonly coverage: Coverage,
    private readonly records: PressRecords,
  ) {}

  /** The press of [source] on [targets] over [layers], reference rows among them last. */
  press(
    layers: readonly TimelineLayer[],
    source: TimelineSourceRef,
    targets: readonly CueTarget[],
    settings: LayerSettings | null = null,
  ): { result: PressResult; arriving: TimelineLayer | null } | null {
    if (source.kind === 'LOOK') return this.pressLook(layers, source.id, settings)
    const palette = this.records.palette(source.id)
    if (palette == null || (targets.length === 0 && palette.isGeneric)) return null
    if (palette.kind === 'value') return { result: this.pressRows(layers, palette, targets), arriving: null }
    return this.pressFxPalette(layers, palette, targets, settings)
  }

  private arriving(source: TimelineLayer['source'], targets: CueTarget[], heads: string[], settings: Partial<LayerSettings> | null): TimelineLayer {
    const fresh: TimelineLayer = {
      id: NEW_LAYER_ID,
      source,
      targets,
      heads,
      sortOrder: 0,
      enabled: true,
      amount: 1,
      blendMode: 'OVERRIDE',
      attributeMask: null,
      stomp: false,
      timed: false,
      delayMs: null,
      intervalMs: null,
      randomWindowMs: null,
      speedMasterUuid: null,
      rateSpeedMasterUuid: null,
    }
    return settings == null ? fresh : withLayerSettings(fresh, settings)
  }

  private pressLook(layers: readonly TimelineLayer[], id: number, settings: LayerSettings | null) {
    const look = this.records.look(id)
    if (look == null) return null
    const source = { kind: 'LOOK' as const, id }
    if (layers.some((l) => isLayerOf(l, source))) {
      return { result: { layers: layers.filter((l) => !isLayerOf(l, source)), applied: false, released: [] }, arriving: null }
    }
    const arriving = this.arriving({ ...source, uuid: look.uuid, name: look.name, families: [...look.families] }, [], [...(look.heads ?? [])], settings)
    return { result: { layers: onTop(layers, arriving), applied: true, released: [] }, arriving }
  }

  /** The targets a layer holds: a palette's naming none holds its own fixtures. */
  private held(layer: TimelineLayer): readonly CueTarget[] {
    if (layer.source.kind === 'LOOK' || layer.targets.length > 0) return layer.targets
    return this.ownTargets(layer.source.id) ?? []
  }

  /** A per-fixture value palette's own fixtures. */
  private ownTargets(paletteId: number): CueTarget[] | null {
    const palette = this.records.palette(paletteId)
    if (palette == null || palette.isGeneric || palette.kind === 'fx') return null
    return distinctTargets(palette.rows.map((r) => ({ type: r.targetType as CueTarget['type'], key: r.targetKey })))
  }

  private without(layer: TimelineLayer, pressed: ReadonlySet<string>): TimelineLayer | null {
    const held = this.held(layer)
    const remaining = this.coverage.narrow(held, pressed)
    if (remaining === held) return layer
    return remaining.length === 0 ? null : this.withTargets(layer, remaining)
  }

  private withTargets(layer: TimelineLayer, targets: readonly CueTarget[]): TimelineLayer {
    return { ...layer, targets: [...targets], heads: this.coverage.keysOf(targets) }
  }

  /** The other palettes of [palette]'s family that hold what it holds, values or an FX. */
  private replaces(palette: PressPalette, layer: TimelineLayer): boolean {
    if (layer.source.kind !== 'PALETTE' || layer.source.id === palette.id || palette.family == null) return false
    const other = this.records.palette(layer.source.id)
    return other != null && other.family === palette.family && other.kind === palette.kind
  }

  private pressFxPalette(layers: readonly TimelineLayer[], palette: PressPalette, targets: readonly CueTarget[], settings: LayerSettings | null) {
    const source = { kind: 'PALETTE' as const, id: palette.id }
    const pressed = this.coverage.headSet(targets)
    const own = layers.filter((l) => isLayerOf(l, source))
    const covered = new Set(own.flatMap((l) => [...this.coverage.headSet(this.held(l))]))
    if (this.coverage.expand(targets).every((head) => this.coverage.covers(covered, head))) {
      const kept = layers.flatMap((l) => (isLayerOf(l, source) ? (this.without(l, pressed) ?? []) : l))
      return { result: { layers: kept, applied: false, released: [] }, arriving: null }
    }
    const arriving = this.arriving(
      { ...source, uuid: palette.uuid, name: palette.name, families: palette.family == null ? [] : [palette.family] },
      [...targets],
      this.coverage.keysOf(targets),
      settings ?? { attributeMask: palette.family },
    )
    const released: TimelineLayer[] = []
    const rewritten = layers.map((layer) => {
      if (isLayerOf(layer, source)) return this.without(layer, pressed)
      if (!this.replaces(palette, layer)) return layer
      const next = this.without(layer, pressed)
      if (next !== layer) released.push(layer)
      return next
    })
    const newest = layers.findLastIndex((l) => isLayerOf(l, source))
    const top = layers[newest]
    const isTop = top != null && layers.every((l, i) => i <= newest || l.reference === true || rewritten[i] == null)
    if (isTop && this.held(top).length > 0 && sameLayerSettings(top, arriving)) {
      const left = rewritten[newest]
      const widened = this.withTargets(top, distinctTargets([...(left == null ? [] : this.held(left)), ...targets]))
      const next = rewritten.flatMap((l, i) => (i === newest ? widened : (l ?? [])))
      return { result: { layers: next, applied: true, released }, arriving: widened }
    }
    return { result: { layers: onTop(rewritten.filter((l) => l != null), arriving), applied: true, released }, arriving }
  }

  /**
   * A value palette's press: its reference rows, and any layer of it or its family stored before rows
   * were. A row written over another on the same target takes its place, as the desk's rows do.
   */
  private pressRows(layers: readonly TimelineLayer[], palette: PressPalette, requested: readonly CueTarget[]): PressResult {
    const source = { kind: 'PALETTE' as const, id: palette.id }
    const own = this.ownTargets(palette.id)
    const pressTargets = requested.length > 0 ? requested : (own ?? [])
    const landed = own == null ? distinctTargets(pressTargets) : this.ownHeads(own, pressTargets)
    const landedHeads = this.coverage.headSet(landed)
    const pressed = new Set([...this.coverage.headSet(pressTargets), ...landedHeads])

    const rows = layers.filter((l) => l.reference === true).flatMap((layer) => this.rowsOf(layer).map((target) => ({ layer, target })))
    const mine = new Set(rows.filter((r) => isLayerOf(r.layer, source)).map((r) => targetKeyOf(r.target)))
    const stored = layers.filter((l) => l.reference !== true)
    const storedHeads = new Set(stored.filter((l) => isLayerOf(l, source)).flatMap((l) => [...this.coverage.headSet(this.held(l))]))
    const storedCovers = storedHeads.size > 0 && this.coverage.expand(pressTargets).every((head) => this.coverage.covers(storedHeads, head))
    const off = storedCovers || (landed.length > 0 && landed.every((t) => mine.has(targetKeyOf(t))))

    const released = new Set<TimelineLayer>()
    const keptLayers = stored.flatMap((layer) => {
      const narrows = isLayerOf(layer, source) || (!off && this.replaces(palette, layer))
      return (narrows ? this.without(layer, pressed) : layer) ?? []
    })

    const template: TimelineLayer = {
      ...this.arriving({ ...source, uuid: palette.uuid, name: palette.name, families: palette.family == null ? [] : [palette.family] }, [], [], {
        attributeMask: palette.family,
      }),
      id: -palette.id,
      reference: true,
      sortOrder: REFERENCE_ORDER,
    }
    const toWrite = new Map(off ? [] : landed.map((t) => [targetKeyOf(t), t]))
    const next: { layer: TimelineLayer; target: CueTarget }[] = []
    for (const row of rows) {
      const own = isLayerOf(row.layer, source)
      if (!own && (off || !this.replaces(palette, row.layer))) next.push(row)
      else if (!this.coverage.within(row.target, off ? pressed : landedHeads)) next.push(row)
      else {
        if (!own) released.add(row.layer)
        const over = toWrite.get(targetKeyOf(row.target))
        if (over != null) next.push({ layer: template, target: over })
        toWrite.delete(targetKeyOf(row.target))
      }
    }
    for (const target of toWrite.values()) next.push({ layer: template, target })
    const byPalette = new Map<number, CueTarget[]>()
    for (const { layer, target } of next) byPalette.set(layer.source.id, [...(byPalette.get(layer.source.id) ?? []), target])
    const references = [...byPalette].map(([id, targets]) => {
      const was = layers.find((l) => l.reference === true && l.source.id === id)
      const perFixture = id === palette.id ? own != null : was!.targets.length === 0
      return this.withRows(was ?? template, targets, perFixture)
    })
    return { layers: [...keptLayers, ...references], applied: !off, released: [...released] }
  }

  /** The heads of [pressed] a per-fixture palette has rows for. */
  private ownHeads(own: readonly CueTarget[], pressed: readonly CueTarget[]): CueTarget[] {
    const heads = this.coverage.headSet(own)
    return distinctTargets(
      this.coverage
        .expand(pressed)
        .flatMap((head) => (this.coverage.covers(heads, head) ? [head] : this.coverage.cells(head).filter((cell) => heads.has(targetKeyOf(cell))))),
    )
  }

  /** A reference row's targets: a per-fixture palette's are drawn as none, and are its heads. */
  private rowsOf(layer: TimelineLayer): readonly CueTarget[] {
    return layer.targets.length > 0 ? layer.targets : layer.heads.map((key) => ({ type: 'fixture' as const, key }))
  }

  private withRows(layer: TimelineLayer, targets: readonly CueTarget[], perFixture: boolean): TimelineLayer {
    const next = this.withTargets(layer, distinctTargets(targets))
    return perFixture ? { ...next, targets: [] } : next
  }
}

/** Where the desk sorts a reference row: above every stored layer. */
const REFERENCE_ORDER = 2147483647

/** [layer] above every stored layer and below the reference rows. */
function onTop(layers: readonly TimelineLayer[], layer: TimelineLayer): TimelineLayer[] {
  return [...layers.filter((l) => l.reference !== true), layer, ...layers.filter((l) => l.reference === true)]
}
