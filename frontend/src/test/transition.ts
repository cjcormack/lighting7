import type { TransitionKind, TransitionLane } from '@/api/cuesApi'
import type { CueTransition, TransitionFrames, TransitionRow, TransitionTimes } from '@/api/transitionApi'

export const times = (startMs: number, timeMs: number, over: Partial<TransitionTimes> = {}): TransitionTimes => ({ startMs, timeMs, curve: 'LINEAR', settingsAt: 'HALF', perHeadMs: 0, order: 'NORMAL', colourPath: 'STRAIGHT', ...over })

/** The lanes [transitionRead]'s cue stores. */
export const TRANSITION_LANES: TransitionLane[] = [
  { kind: 'UP', target: { type: 'group', key: 'front' }, startMs: 2_000 },
  { kind: 'POSITION', startMs: 1_000 },
]

/** [transitionRead] with a wave and a strobe coming on, the group's on its own lane, a chase going and a pulse in both cues. */
export function transitionReadWithFx(): CueTransition {
  const read = transitionRead()
  const wash = { type: 'group', key: 'wash' } as const
  const spot = { type: 'fixture', key: 'spot' } as const
  const rows: Partial<Record<TransitionKind, TransitionRow[]>> = {
    FX_IN: [
      { target: wash, name: 'Wash', own: true, times: times(3_000, 5_000, { startFrom: { target: wash } }), fx: [{ name: 'Wave', on: 'Wash' }, { name: 'Strobe', on: 'Spot, Wash' }] },
      { target: spot, name: 'Spot', times: times(0, 5_000), fx: [{ name: 'Wave', on: 'Spot' }] },
    ],
    FX_OUT: [{ target: spot, name: 'Spot', times: times(0, 5_000), fx: [{ name: 'Chase', on: 'Spot' }] }],
  }
  return { ...read, lengthMs: 8_000, kinds: read.kinds.map((k) => ({ ...k, rows: rows[k.kind] ?? k.rows })), runsOn: [{ name: 'Pulse', on: 'Hex 1' }] }
}

/** The lanes [transitionReadWithFx]'s cue stores. */
export const TRANSITION_FX_LANES: TransitionLane[] = [...TRANSITION_LANES, { kind: 'FX_IN', target: { type: 'group', key: 'wash' }, startMs: 3_000 }]

/**
 * The transition into entry 102 from 101 on a 5s fade: the front up on its own lane with one head apart,
 * a colour, a position lane that moves nothing, the tabs, and a spot set in the dark for a later cue.
 */
export function transitionRead(over: Partial<CueTransition> = {}): CueTransition {
  const front = { type: 'group', key: 'front' } as const
  const lane = { target: front }
  return {
    stackId: 7,
    entryId: 102,
    cueId: 2,
    fromEntryId: 101,
    rigLoaded: true,
    fadeMs: 5_000,
    curve: 'LINEAR',
    lengthMs: 7_000,
    followMs: null,
    kinds: [
      {
        kind: 'UP',
        own: false,
        times: times(0, 5_000),
        rows: [
          {
            target: front,
            name: 'Front',
            own: true,
            times: times(2_000, 5_000, { startFrom: lane, timeFrom: null }),
            heads: 3,
            of: 4,
            changes: [{ attribute: 'dimmer', name: 'Intensity', how: 'FADE', from: { text: '20%', level: 51 }, to: { text: '80%', level: 204 } }],
            rows: [
              {
                target: { type: 'fixture', key: 'hex-4' },
                name: 'Hex 4',
                times: times(2_000, 5_000, { startFrom: lane }),
                changes: [{ attribute: 'dimmer', name: 'Intensity', how: 'AT_GO', atMs: 0, from: null, to: { text: '50%', level: 128 } }],
              },
            ],
          },
        ],
      },
      { kind: 'DOWN', own: false, times: times(0, 5_000) },
      {
        kind: 'COLOUR',
        own: false,
        times: times(0, 5_000),
        rows: [
          {
            target: { type: 'fixture', key: 'hex-1' },
            name: 'Hex 1',
            times: times(0, 5_000),
            changes: [
              {
                attribute: 'rgbColour',
                name: 'Colour',
                how: 'FADE',
                from: { text: 'Red', colour: '#ff0000' },
                to: { text: 'Blue', colour: '#0000ff' },
                paths: [['#ff0000', '#800080', '#0000ff']],
              },
            ],
          },
        ],
      },
      { kind: 'POSITION', own: true, times: times(1_000, 5_000, { startFrom: { target: null } }) },
      { kind: 'BEAM', own: false, times: times(0, 5_000) },
      { kind: 'FX_IN', own: false, times: times(0, 5_000) },
      { kind: 'FX_OUT', own: false, times: times(0, 5_000) },
    ],
    scenery: [{ elementUuid: 'tabs', name: 'House tabs', from: { open: 0 }, to: { open: 1 }, timeMs: 4_000 }],
    dark: [{ heads: ['Spot 1'], families: ['POSITION'], startMs: 8_000, timeMs: 3_000, forEntryId: 103, forLabel: 'Q3' }],
    ...over,
  }
}

/** Three frames of [transitionRead]: channel 9 holds, channel 1 comes up and channel 2 goes. */
export function transitionFrames(over: Partial<TransitionFrames> = {}): TransitionFrames {
  return {
    stackId: 7,
    entryId: 102,
    fromEntryId: 101,
    lengthMs: 7_000,
    frameCount: 3,
    still: [{ universe: 0, channel: 9, value: 77 }],
    moving: [{ universe: 0, channel: 1 }, { universe: 0, channel: 2 }],
    levels: btoa(String.fromCharCode(51, 255, 128, 127, 204, 0)),
    scenery: [],
    ...over,
  }
}
