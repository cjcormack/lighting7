package uk.me.cormack.lighting7.fixture

import uk.me.cormack.lighting7.dmx.Universe
import uk.me.cormack.lighting7.fixture.dmx.DmxSlider
import uk.me.cormack.lighting7.fixture.group.MultiElementFixture
import kotlin.test.Test
import kotlin.test.assertEquals

/** Every slider in the library is placed here by how a fade treats it, so a new type has to say ([SliderStep]). */
class SliderKindsTest {

    @Test
    fun `every slider in the library is named with its kind`() {
        val actual = sortedMapOf<String, String>()
        for (type in FixtureTypeRegistry.allTypes) {
            val fixture = FixtureTypeRegistry.instantiateByTypeKey(type.typeKey, Universe(0, 0), "probe", "Probe", 1)
            place(fixture)?.let { actual[type.typeKey] = it }
            if (fixture is MultiElementFixture<*>) {
                val heads = fixture.elements.mapNotNull(::place).distinct()
                if (heads.isNotEmpty()) actual["${type.typeKey} head"] = heads.joinToString(" | ")
            }
        }
        assertEquals(KINDS, actual.entries.joinToString("\n") { "${it.key}: ${it.value}" })
    }

    private fun place(owner: Any): String? {
        val kinds = FixtureAttributeCatalogue.of(owner::class).all
            .filter { it.classProperty.getter.call(owner) is DmxSlider }
            .groupBy({ kindOf(it) }, { it.name })
        return kinds.toSortedMap().entries.joinToString("; ") { (kind, names) -> "$kind ${names.sorted().joinToString(" ")}" }.ifEmpty { null }
    }

    private fun kindOf(attribute: Fixture.Attribute): String = when (val step = attribute.step) {
        null -> "fades"
        is SliderStep.InRange -> "in ${step.range.first}-${step.range.last}"
        is SliderStep.Bands -> "strobe"
        SliderStep.Choices -> "list"
    }

    private companion object {
        /** A type's own sliders, then its heads'. A strobe's kind is its bands ([StrobeBandsTest]). */
        val KINDS = """
            adj-fog-fury-jett-7ch: fades amber dimmer fog; strobe strobe
            china-2-cell-led-blinder-8ch: fades dimmer progSpeed; strobe strobe
            china-2-cell-led-blinder-8ch head: fades coldWhite warmWhite
            equinox-uv-power-flood-8ch: fades dimmer speed; strobe strobe
            equinox-uv-power-flood-8ch head: fades dimmer
            etc-source4-revolution-base-frame: fades beamTime colTime dimmer fanSpeed fbWheelRot fbWheelRotFine focus frame1Pos frame1Rot frame2Pos frame2Rot frame3Pos frame3Rot frame4Pos frame4Rot iris pan panFine tilt tiltFine zoom; in 0-254 focusTime
            fusion-100-spot-mkii-15ch: fades dimmer focus pan panFine panTiltSpeed tilt tiltFine; strobe strobe
            fusion-100-spot-mkii-5ch: fades pan tilt
            fusion-100-spot-mkii-8ch: fades dimmer focus pan tilt
            gear4music-orbit-70-13ch: fades dimmer pan panFine rotationSpeed tilt tiltFine white; list staticColour; strobe strobe
            gear4music-sol-party-12b-8ch: fades colourSpeed dimmer; list fx intMode
            generic-dimmer: fades dimmer
            hazer: fades fanSpeed pumpControl
            hex: fades amber dimmer programSpeed uv white; strobe strobe
            imgstageline-wash-42led-13ch: fades colourChangeSpeed dimmer movementSpeed pan panFine tilt tiltFine white; strobe strobe
            kam-liteobar-252-11ch: strobe strobe
            laserworld-cs1000rgb-mk3: fades colourSpeed offsetX offsetY rotationX rotationY rotationZ scanSpeed sizeX sizeY; list drawingEffect pattern
            led-lightbar-12-pixel-10ch: fades dimmer; strobe strobe
            led-lightbar-12-pixel-10ch head: fades white
            led-lightbar-12-pixel-12ch: fades dimmer speed white; strobe randomStrobe strobe
            led-lightbar-12-pixel-18ch: fades dimmer; strobe strobe
            led-lightbar-12-pixel-18ch head: fades white
            led-lightbar-12-pixel-48ch head: fades white
            led-lightbar-12-pixel-4ch-program: fades speed; strobe strobe
            led-lightbar-12-pixel-4ch-rgbw: fades white
            led-lightbar-12-pixel-6ch: fades dimmer white; strobe strobe
            lightstrip: fades white
            martin-mac-250-mode-4: fades dimmer focus goboRotation pan panFine tilt tiltFine; in 3-245 effectSpeed panTiltSpeed; strobe strobe
            robe-color-spot-575-mode-2: fades dimmer focus goboRotation pan panFine panTiltSpeed prismRotation tilt tiltFine; in 0-179 frost iris; strobe strobe
            scantastic-4-12ch head: fades pan tilt; list colourPattern
            scantastic-4-17ch: fades autoScrollSpeed scanningSpeed; list autoScroll colourPattern1 colourPattern2 movementMacros; strobe strobe
            scantastic-4-17ch head: fades pan tilt
            scantastic-4-8ch: fades autoScrollSpeed scanningSpeed; list autoScroll colourPattern1 colourPattern2 movementMacros; strobe strobe
            shehds-led19-rgbw-16ch: fades dimmer pan panFine panTiltSpeed programSpeed tilt tiltFine white zoom; list controlMode; strobe strobe
            shehds-led19-rgbw-24ch: fades dimmer pan panFine panTiltSpeed programSpeed tilt tiltFine zoom; list controlMode; strobe strobe
            shehds-led19-rgbw-24ch head: fades white
            show-sound-ledbeamring-14ch: fades dimmer pan panFine panTiltSpeed ringSpeed tilt tiltFine; strobe strobe
            slender-beam-bar-quad-12ch head: fades pan tilt
            slender-beam-bar-quad-14ch: fades dimmer; strobe strobe
            slender-beam-bar-quad-14ch head: fades pan tilt
            slender-beam-bar-quad-27ch: fades dimmer; strobe strobe
            slender-beam-bar-quad-27ch head: fades pan panFine speed tilt tiltFine
            slender-beam-bar-quad-6ch: fades colourChaseSpeed dimmer movementSpeed; strobe strobe
            uv: fades dimmer
            varytec-easymove-xl-60-spot-11ch: fades dimmer goboSpin pan panFine panTiltSpeed tilt tiltFine; strobe strobe
            whex: fades amber dimmer programSpeed uv white; strobe strobe
        """.trimIndent()
    }
}
