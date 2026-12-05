package uk.me.cormack.lighting7.midi.devices

import uk.me.cormack.lighting7.midi.ControlPart
import uk.me.cormack.lighting7.midi.ControlSurfaceDevice
import uk.me.cormack.lighting7.midi.ControlSurfaceType
import uk.me.cormack.lighting7.midi.LedFeedback

/**
 * Behringer X-Touch Compact profile in **Standard** operating mode (not MC / Mackie mode),
 * Preset **Layer A** (factory "Mixer Control" defaults). All traffic is on MIDI channel 1
 * (0-indexed `0`).
 *
 * Layer A MIDI map (source: Behringer X-Touch Compact Quick Start Guide, pages 19–21):
 *   - **Faders** — 9 motorised 100 mm faders (8 channel + master). Move values on CC 1..9,
 *     touch on CC 101..109 (velocity >0 = touch, 0 = release). Motor feedback echoes CC 1..9.
 *   - **Encoders (top row, 1..8)** — Turn value on CC 10..17, push switch on notes 0..7.
 *     LED ring remote-value echoes the turn CC (10..17) — Layer A uses symmetric TX/RX CCs
 *     per encoder; the Quick Start Guide pages 19–21 list CC 26..33 against the ring label,
 *     but hardware testing shows the firmware's ring RX is the turn CC. Matches the Behringer
 *     XTouch Compact factory-defaults chart published on the gear4music download page.
 *   - **Encoders (right-side block, 9..16)** — Turn value on CC 18..25, push switch on notes
 *     8..15. LED ring RX is likewise the turn CC (18..25).
 *   - **Buttons** — 39 illuminated buttons laid out as upper/mid/lower rows above the faders,
 *     select row beneath the faders, and a right-side transport/function area. Layer A TX
 *     notes are 16..54 (8 + 8 + 8 + 9 + 6). The Quick Start Guide's page-22 "RX MIDI DATA"
 *     table lists a different, layer-independent LED-remote-control range (notes 0..38), but
 *     hardware testing shows the firmware also accepts Layer A TX notes for LED feedback
 *     (sending NoteOn note=16 lights btn-1 in Layer A), so a single [note] field suffices
 *     for both input routing and LED output in this profile. Note: the factory Layer A preset
 *     configures button LEDs as Momentary (LED follows physical press), so the publisher has
 *     to re-assert LED state on button release — see [SurfaceFeedbackPublisher.onButtonRelease].
 *   - **Layer A / B** — the device-side layer switch emits **Program Change** (value 0 = A,
 *     1 = B) — *not* a NoteOn.
 *   - **Power-on quirk (firmware, not ours)** — from power-on until a layer button is pressed
 *     *on the device*, every fader sends only `00` and `7F` as it is moved, and echoes a motor
 *     move back inverted, so a bound fader under the desk chases itself at tick rate. Proven
 *     2026-09-07 with `receivemidi` and no host connected at all; a host-side resync, a motor
 *     CC and an attach-settle hold were each tried and none cleared it. Press Layer A after
 *     powering the surface on. If a host-sent Program Change ever proves to switch the layer,
 *     send it on attach here and delete this note.
 */
@ControlSurfaceType(
    typeKey = "x-touch-compact-standard",
    vendor = "Behringer",
    product = "X-Touch Compact",
    portPattern = "(?i)x[ _-]?touch[ _-]?compact",
)
class XTouchCompactStandard : ControlSurfaceDevice() {
    init {
        repeat(9) { i ->
            motorFader(
                id = "fader-${i + 1}",
                cc = 1 + i,
                touchCc = 101 + i,
                label = if (i == 8) "Master" else "Fader ${i + 1}",
            )
        }
        // Encoders 1–8: top horizontal row above the button block.
        repeat(8) { i ->
            val turnCc = 10 + i
            encoder(
                id = "enc-${i + 1}",
                cc = turnCc,
                ringCc = turnCc,
                pushNote = 0 + i,
                pushLed = LedFeedback.ON_OFF,
                label = "Encoder ${i + 1}",
            )
        }
        // Encoders 9–16: right-side 2×4 block above the master fader.
        repeat(8) { i ->
            val turnCc = 18 + i
            encoder(
                id = "enc-${i + 9}",
                cc = turnCc,
                ringCc = turnCc,
                pushNote = 8 + i,
                pushLed = LedFeedback.ON_OFF,
                label = "Encoder ${i + 9}",
            )
        }
        // 39 buttons: upper top (16–23), upper mid (24–31), upper bottom (32–39),
        // select/MC row (40–48), right-area transport/function (49–54).
        repeat(39) { i ->
            button(
                id = "btn-${i + 1}",
                note = 16 + i,
                ledFeedback = LedFeedback.ON_OFF,
                label = "Button ${i + 1}",
            )
        }
        bank(id = "layer-a", name = "A", inputProgramChange = 0)
        bank(id = "layer-b", name = "B", inputProgramChange = 1)

        // The regions a job fills (surface-setup plan D11). The device physically *is* eight channel
        // strips plus a master, which is how MagicQ and Eos users map it: encoder above, flash button
        // on the upper top row, fader, select button beneath.
        jobRegion("strips", "Strips 1–8") {
            repeat(8) { i ->
                slot(fader = "fader-${i + 1}", select = "btn-${25 + i}", encoder = "enc-${i + 1}", flash = "btn-${i + 1}", push = "enc-${i + 1}")
            }
        }
        jobRegion("encoders", "Encoders 9–16") {
            repeat(8) { i -> slot(encoder = "enc-${9 + i}", push = "enc-${9 + i}") }
        }
        jobRegion("row-2", "Buttons 9–16") {
            repeat(8) { i -> slot(button = "btn-${9 + i}") }
        }
        jobRegion("row-3", "Buttons 17–24") {
            repeat(8) { i -> slot(button = "btn-${17 + i}") }
        }
        jobRegion("keys", "Buttons 34–39") {
            repeat(6) { i -> slot(button = "btn-${34 + i}") }
        }
        jobRegion("master", "Master strip") {
            slot(fader = "fader-9", select = "btn-33")
        }

        // Where each part sits (busk-surface-mcp plan D8): button rows 1–3 above the faders, row 4 the
        // select row beneath them, each strip counted from the left.
        repeat(8) { i -> position("fader ${i + 1}", "fader-${i + 1}") }
        position("main fader", "fader-9")
        repeat(16) { i ->
            position("encoder ${i + 1}", "enc-${i + 1}")
            position("encoder ${i + 1} push", "enc-${i + 1}", ControlPart.PUSH)
        }
        for (row in 1..4) repeat(8) { i -> position("row $row strip ${i + 1}", "btn-${(row - 1) * 8 + i + 1}") }
        position("main button", "btn-33")
        listOf("rew", "ff", "loop", "rec", "stop", "play").forEachIndexed { i, key -> position("transport $key", "btn-${34 + i}") }

        layout {
            // Eight strip columns, top to bottom exactly as the panel reads.
            region("strips", columns = 8) {
                repeat(8) { i ->
                    column(i) {
                        cell("enc-${i + 1}")
                        cell("btn-${i + 1}")
                        cell("btn-${9 + i}")
                        cell("btn-${17 + i}")
                        cell("fader-${i + 1}")
                        cell("btn-${25 + i}")
                    }
                }
            }
            // The right-hand block: encoders 9–16 fill a 2x4 grid row by row (rows 0..3), the
            // six function buttons the three rows beneath them (rows 4..6).
            region("right", columns = 2) {
                repeat(8) { i -> cell("enc-${9 + i}", col = i % 2, row = i / 2) }
                repeat(6) { i -> cell("btn-${34 + i}", col = i % 2, row = 4 + i / 2) }
            }
            // The master column: the A/B layer button pair, the master fader, its select button.
            region("master", columns = 1) {
                column(0) {
                    cell("bank-layer-a")
                    cell("bank-layer-b")
                    cell("fader-9")
                    cell("btn-33")
                }
            }
        }
    }
}
