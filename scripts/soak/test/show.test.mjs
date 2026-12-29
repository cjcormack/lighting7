import assert from 'node:assert/strict'
import { test } from 'node:test'
import { applyProbes, cueEntries, planProbes, towards } from '../lib/probe.mjs'
import { goControls, rankStacks, rolesOn } from '../lib/roles.mjs'

const entry = (entryId, id, sortOrder, extra = {}) => ({ entryId, id, sortOrder, cueType: 'STANDARD', ...extra })

const act1 = {
  id: 1,
  uuid: 'act-1',
  name: 'Act 1',
  inRunningOrder: true,
  cues: [entry(10, 100, 0), entry(11, null, 1, { cueType: 'MARKER' }), entry(12, 101, 2), entry(13, 102, 3)],
}
const busk = { id: 2, uuid: 'busk', name: 'Busk', inRunningOrder: false, cues: [entry(20, 200, 0), entry(21, 201, 1)] }
const act2 = { id: 3, uuid: 'act-2', name: 'Act 2', inRunningOrder: true, cues: [entry(30, 300, 0)] }

const patch = (key, universe, startChannel, channelCount) => ({ key, subnet: 0, universe, startChannel, channelCount })
const patches = [patch('wash', 0, 1, 512), patch('house-1', 1, 1, 1), patch('house-2', 1, 2, 1), patch('spot', 1, 3, null)]

test('probes go at the top of the universe with most room, and every cue of a stack sets its probe full and zero by turns', () => {
  const plan = planProbes([act1, busk], patches)
  assert.deepEqual(
    plan.probes.map((p) => [p.stackId, p.key, p.subnet, p.universe, p.channel]),
    [
      [1, 'soak-probe-1', 0, 1, 512],
      [2, 'soak-probe-2', 0, 1, 511],
    ],
  )
  assert.deepEqual(
    plan.rows.map((r) => [r.cueId, r.probe, r.value]),
    [
      [100, 'soak-probe-1', 255],
      [101, 'soak-probe-1', 0],
      [102, 'soak-probe-1', 255],
      [200, 'soak-probe-2', 255],
      [201, 'soak-probe-2', 0],
    ],
  )
  assert.throws(() => planProbes([act1], [patch('full-0', 0, 1, 512), patch('full-1', 1, 1, 512)]), /free channels/)
  assert.equal(planProbes([act1], [...patches, { ...patch('soak-probe-1', 1, 400, 1) }]).probes[0].key, 'soak-probe-2')
})

test('probes go only on subnet 0, where the patch route puts every new patch', () => {
  const roomier = { key: 'far', subnet: 1, universe: 2, startChannel: 1, channelCount: 1 }
  const plan = planProbes([act1], [...patches, roomier])
  assert.deepEqual([plan.probes[0].subnet, plan.probes[0].universe], [0, 1])
  assert.throws(() => planProbes([act1], [roomier]), /subnet 0/)
})

test('applying probes patches them and adds a probe row to each cue, keeping its own rows', async () => {
  const calls = []
  const cues = { 100: [{ id: 9, targetType: 'fixture', targetKey: 'wash', attribute: 'dimmer', value: '128', fadeDurationMs: null, sortOrder: 3, extra: 1 }] }
  const desk = {
    api: async (method, path, body) => {
      calls.push([method, path, body])
      if (method === 'GET') return { attributeAssignments: cues[path.split('/').at(-1)] ?? [] }
      return {}
    },
  }
  const plan = planProbes([{ ...act1, cues: [act1.cues[0]] }], patches)
  await applyProbes(desk, 16, plan)
  assert.deepEqual(calls[0], ['POST', '/projects/16/patches', { universe: 1, fixtureTypeKey: 'generic-dimmer', startChannel: 512, key: 'soak-probe-1', name: 'Soak probe 1' }])
  assert.deepEqual(calls.at(-1), [
    'PATCH',
    '/projects/16/cues/100',
    {
      attributeAssignments: [
        { targetType: 'fixture', targetKey: 'wash', attribute: 'dimmer', value: '128', sortOrder: 3 },
        { targetType: 'fixture', targetKey: 'soak-probe-1', attribute: 'dimmer', value: '255', sortOrder: 4 },
      ],
    },
  ])
})

test("a GO's light is its probe moving towards the next cue's value, not the fade it interrupts", () => {
  const [first, second] = cueEntries(act1)
  const toFirst = towards(act1, first.entryId)
  const toSecond = towards(act1, second.entryId)
  assert.deepEqual([toFirst(130, 128), toFirst(126, 128)], [true, false])
  assert.deepEqual([toSecond(130, 128), toSecond(126, 128)], [false, true])
})

const xtouch = {
  controls: [
    { controlId: 'btn-1', note: 16, channel: 0 },
    { controlId: 'btn-16', note: 31, channel: 0 },
    { controlId: 'btn-39', note: 54, channel: 0 },
    { controlId: 'fader-1', cc: 1, hasMotor: true, channel: 0 },
    { controlId: 'fader-2', cc: 2, hasMotor: true, channel: 0 },
    { controlId: 'layer-a', note: 84, bankId: 'layer-a' },
    { controlId: 'layer-b', note: 85, bankId: 'layer-b' },
  ],
}
const bind = (controlId, bank, binding) => ({ controlId, part: 'MAIN', bank, binding })
const bindings = [
  bind('btn-39', null, { does: { type: 'showGo' } }),
  bind('btn-16', 'layer-a', { does: { type: 'go' }, on: { type: 'record', kind: 'STACK', uuid: 'busk' } }),
  bind('btn-1', 'layer-a', { does: { type: 'pad' }, on: { type: 'record', kind: 'PAD', uuid: 'p' } }),
  bind('fader-1', null, { does: { type: 'level', attribute: 'dimmer' }, on: { type: 'group', key: 'House' } }),
  bind('fader-1', 'layer-a', { does: { type: 'playbackLevel' }, on: { type: 'record', kind: 'STACK', uuid: 'busk' } }),
  bind('fader-2', null, { does: { type: 'level', attribute: 'dimmer' }, on: { type: 'fixture', key: 'house-2' } }),
]

test("a stack's GO on the surface is its own GO, or the show's GO for a stack in the running order, layer by layer", () => {
  assert.deepEqual([...goControls(bindings, xtouch, act1)], [
    [null, 'btn-39'],
    ['layer-a', 'btn-39'],
    ['layer-b', 'btn-39'],
  ])
  assert.deepEqual([...goControls(bindings, xtouch, busk)], [['layer-a', 'btn-16']])
  assert.deepEqual([...goControls(bindings, xtouch, { ...act1, inRunningOrder: false })], [])
})

test('the fader behind a GO is a level on a one-channel fixture, so its channel can be watched, and the flash a layer may override', () => {
  assert.deepEqual(rolesOn(bindings, xtouch, null, patches), { bank: null, fader: { control: 'fader-2', key: '0.1:2' }, flash: null })
  assert.deepEqual(rolesOn(bindings, xtouch, 'layer-a', patches), {
    bank: 'layer-a',
    fader: { control: 'fader-2', key: '0.1:2' },
    flash: { control: 'btn-1', note: 16, channel: 0 },
  })
})

test('stacks rank by what shares their GO\'s best layer, then by length', () => {
  const ranked = rankStacks(bindings, xtouch, [busk, act2, act1], patches)
  assert.deepEqual(ranked.map((r) => [r.stack.name, r.roles.bank, r.score]), [
    ['Act 1', 'layer-a', 4],
    ['Busk', 'layer-a', 4],
    ['Act 2', 'layer-a', 4],
  ])
})
