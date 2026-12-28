// What the harness presses on the pretend X-Touch, read from the show's own bindings: for each stack the
// control that GOes it on each layer, and a fader and a flash on the layer the first stack's GO is on.

const MAIN = 'MAIN'

/**
 * The binding a control answers with on `bank` (null: no layer chosen yet). A binding on the layer
 * wins over one on no layer, as `ControlSurfaceBindingService` resolves them.
 */
export function effective(bindings, controlId, bank) {
  const mine = bindings.filter((b) => b.controlId === controlId && (b.part ?? MAIN) === MAIN)
  return (bank != null && mine.find((b) => b.bank === bank)) || mine.find((b) => b.bank == null) || null
}

/** Each layer the surface can be on: none chosen, then every bank its type has. */
const layers = (type) => [null, ...type.controls.filter((c) => c.bankId).map((c) => c.bankId)]

/**
 * `{layer → controlId}` for the controls that GO `stack`, one per layer: its own GO, or for a stack in
 * the running order the show's GO, which GOes the stack the playhead is on (the harness keeps it there).
 */
export function goControls(bindings, type, stack) {
  const out = new Map()
  const buttons = type.controls.filter((c) => c.note != null && !c.bankId).map((c) => c.controlId)
  const goes = (b) =>
    (b?.does?.type === 'go' && b?.on?.type === 'record' && b.on.kind === 'STACK' && b.on.uuid === stack.uuid) ||
    (stack.inRunningOrder && b?.does?.type === 'showGo')
  for (const bank of layers(type)) {
    const control = buttons.find((id) => goes(effective(bindings, id, bank)?.binding))
    if (control) out.set(bank, control)
  }
  return out
}

/**
 * The channel a fader bound to a level on one fixture's dimmer moves, as a capture key, when that
 * fixture is a one-channel dimmer; otherwise null, and the fader is timed only by the desk's figures.
 */
function faderKey(binding, patches) {
  if (binding.does?.attribute !== 'dimmer' || binding.on?.type !== 'fixture') return null
  const patch = patches.find((p) => p.key === binding.on.key)
  return patch && patch.channelCount === 1 ? `${patch.subnet}.${patch.universe}:${patch.startChannel}` : null
}

/**
 * A fader and a flash on `bank`: a level fader, one on a plain dimmer preferred, and a flash button, or
 * failing one a pad, whose LED answers a press only when the press changes what it shows.
 */
export function rolesOn(bindings, type, bank, patches) {
  const faders = type.controls.filter((c) => 'hasMotor' in c)
  let fader = null
  for (const c of faders) {
    const b = effective(bindings, c.controlId, bank)?.binding
    if (b?.does?.type !== 'level') continue
    const candidate = { control: c.controlId, key: faderKey(b, patches) }
    if (!fader || (!fader.key && candidate.key)) fader = candidate
  }
  const buttons = type.controls.filter((c) => c.note != null && !c.bankId)
  const doing = (kind) => buttons.find((c) => effective(bindings, c.controlId, bank)?.binding?.does?.type === kind)
  const flashButton = doing('flash') ?? doing('pad')
  const flash = flashButton ? { control: flashButton.controlId, note: flashButton.note, channel: flashButton.channel } : null
  return { bank, fader, flash }
}

const rolesScore = (roles) => 1 + (roles.fader ? 1 : 0) + (roles.fader?.key ? 1 : 0) + (roles.flash ? 1 : 0)

/**
 * The stacks the surface can GO, best first: one whose GO shares a layer with a fader and a flash, so
 * the press-behind scenario can use the surface for all three, and of those the longest, so it is
 * started again least often. `roles` are on the best such layer.
 */
export function rankStacks(bindings, type, stacks, patches) {
  return stacks
    .map((stack) => {
      const controls = goControls(bindings, type, stack)
      let roles = null
      for (const bank of controls.keys()) {
        const here = rolesOn(bindings, type, bank, patches)
        if (!roles || rolesScore(here) > rolesScore(roles)) roles = here
      }
      return { stack, controls, roles, score: roles ? rolesScore(roles) : 0 }
    })
    .filter((s) => s.score > 0)
    .sort((a, b) => b.score - a.score || cueCount(b.stack) - cueCount(a.stack))
}

const cueCount = (stack) => stack.cues.filter((e) => e.cueType !== 'MARKER').length
