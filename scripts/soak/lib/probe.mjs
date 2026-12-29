// Probe channels: one spare dimmer per stack under test, patched into the
// copy, which every cue of its stack sets, full and zero by turns. The probe crossfades as its cue does, so
// a GO is timed to its next change towards the new cue's value: the fade a GO interrupts moves the other way.

export const PROBE_TYPE = 'generic-dimmer'
const DMX_CHANNELS = 512
/** What a patch whose type the desk could not size is taken to cover. */
const UNKNOWN_FOOTPRINT = 32

/** The cue entries of a stack, in order: markers and entries without a cue left out. */
export const cueEntries = (stack) =>
  stack.cues.filter((e) => e.cueType !== 'MARKER' && e.id != null).sort((a, b) => a.sortOrder - b.sortOrder)

/** The value a stack's probe holds while its `index`th cue entry is live. */
export const probeValue = (index) => (index % 2 === 0 ? 255 : 0)

/** Takes a change of the probe towards the value the entry `entryId` of `stack` sets it to. */
export const towards = (stack, entryId) => {
  const full = probeValue(cueEntries(stack).findIndex((e) => e.entryId === entryId)) > 0
  return (value, before) => (full ? value > before : value < before)
}

/**
 * Where each probe goes and what every cue sets it to. `stacks` are the stacks under test
 * (`CueStackDetails`), `patches` the show's rig (`FixturePatchDto`s). Probes take the highest free
 * channels of the subnet-0 universe with the most of them at its top, so they sit apart from the rig;
 * subnet 0 because the patch route puts every new patch there.
 */
export function planProbes(stacks, patches) {
  const used = new Map()
  for (const p of patches) {
    const key = `${p.subnet}.${p.universe}`
    if (!used.has(key)) used.set(key, new Set())
    const span = p.channelCount ?? UNKNOWN_FOOTPRINT
    for (let c = p.startChannel; c < p.startChannel + span && c <= DMX_CHANNELS; c++) used.get(key).add(c)
  }
  for (const key of used.keys()) if (!key.startsWith('0.')) used.delete(key)
  if (!used.size) throw new Error('The show patches no universe on subnet 0 to put a probe on')
  const freeAtTop = (key) => {
    let n = 0
    for (let c = DMX_CHANNELS; c >= 1 && !used.get(key).has(c); c--) n++
    return n
  }
  const universe = [...used.keys()].sort((a, b) => freeAtTop(b) - freeAtTop(a) || a.localeCompare(b))[0]
  if (freeAtTop(universe) < stacks.length) throw new Error(`No universe on subnet 0 has ${stacks.length} free channels at its top for probes`)
  const [subnet, uni] = universe.split('.').map(Number)
  const keys = new Set(patches.map((p) => p.key))
  const probes = stacks.map((stack, i) => {
    let n = i + 1
    while (keys.has(`soak-probe-${n}`)) n++
    keys.add(`soak-probe-${n}`)
    return { stackId: stack.id, key: `soak-probe-${n}`, displayName: `Soak probe ${n}`, subnet, universe: uni, channel: DMX_CHANNELS - i }
  })
  const rows = stacks.flatMap((stack, i) =>
    cueEntries(stack).map((entry, index) => ({ cueId: entry.id, stackId: stack.id, probe: probes[i].key, value: probeValue(index) })),
  )
  return { probes, rows }
}

/** The fields of a cue row the desk takes on a write. */
const writable = ({ targetType, targetKey, attribute, value, fadeDurationMs, sortOrder }) => ({
  targetType,
  targetKey,
  attribute,
  value,
  ...(fadeDurationMs != null ? { fadeDurationMs } : {}),
  sortOrder,
})

/** Patches the probes and writes each cue's probe row, through the desk's own API. */
export async function applyProbes(desk, projectId, plan) {
  for (const p of plan.probes) {
    await desk.api('POST', `/projects/${projectId}/patches`, {
      universe: p.universe,
      fixtureTypeKey: PROBE_TYPE,
      startChannel: p.channel,
      key: p.key,
      name: p.displayName,
    })
  }
  const byCue = new Map()
  for (const r of plan.rows) {
    if (!byCue.has(r.cueId)) byCue.set(r.cueId, [])
    byCue.get(r.cueId).push(r)
  }
  for (const [cueId, rows] of byCue) {
    const cue = await desk.api('GET', `/projects/${projectId}/cues/${cueId}`)
    const kept = cue.attributeAssignments.filter((a) => !rows.some((r) => r.probe === a.targetKey)).map(writable)
    const top = kept.reduce((m, a) => Math.max(m, a.sortOrder ?? 0), 0)
    const added = rows.map((r, i) => ({
      targetType: 'fixture',
      targetKey: r.probe,
      attribute: 'dimmer',
      value: String(r.value),
      sortOrder: top + 1 + i,
    }))
    await desk.api('PATCH', `/projects/${projectId}/cues/${cueId}`, { attributeAssignments: [...kept, ...added] })
  }
}
