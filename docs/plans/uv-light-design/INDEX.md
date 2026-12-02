# UV light: design record

Source: a design session on 2026-12-02, following a question about UV fixtures in the Stage view. A
UV-only unit drew warm white (tier 1 now draws it a fixed violet); this
record is tier 2, rendering UV as UV: a faint beam in haze, a dim violet pool on ordinary surfaces,
and a glow from fluorescent finishes.

The page is [`uv-light.html`](uv-light.html). The engineering half is
[`../uv-light-plan.md`](../uv-light-plan.md). Where the plan and the page disagree, the plan wins on
behaviour and the page on layout and copy.

## Asked and answered

| Question | Answer |
| --- | --- |
| Where is the glow stored? | **A fourth finish column, `finish_uv_glow`, at `formatVersion` 61.** A params key on every kind, with no bump, was declined. |
| One colour, or a colour and a strength? | **One `#rrggbb`, darker for a weaker glow.** `{colour, strength}` was declined. |
| How does a painted cloth glow? | **The glow times the paint at each pixel.** A flat glow over the cloth, and a glow image per side, were declined. |
| Do 2D surfaces change? | **No; they keep the violet tint as an indicator.** Showing the beam's visible colour was declined. |
| Does the Hex's lens keep the folded tint? | **Yes; the lens matches the 2D swatch, the beam shows the RGB.** The lens showing the beam's colour was declined. |
| Do white finishes glow by default? | **No; only a finish that sets a glow glows.** A faint blue glow on white cloths was declined. |
| One visible share for every UV source? | **One constant, tuned to the rig's 395 nm units.** A wavelength per type was declined. |
| What is it called? | **UV glow (`uvGlow`), and the emissive check becomes *Lit from within*.** Keeping *Glows (emissive)*, and *Fluorescent*, were declined. |

The page proposed `minReader` staying at 60; the plan moves it to 61, as §"Version 60" of
`docs/sync-engineering.md` moved it for the same reason (an older desk would push the field away).

## Found while reading the code

- The near-off cull reads the **pool** opacity (`colorState.poolOpacity`, `cells.pool[c]` against
  `LIGHT_OFF_OPACITY`), not the cone's; `applyColour`'s comment says both stay linear for it.
- Surfaces are lit by one light-array shader (`scene/surfaceShader.ts`) over a float data texture
  (`scene/lightTable.ts`), six texels a light, all full. The haze reads per-beam `volumeColor`, never
  the table.
- A finish is stored as three columns on `stage_elements` plus params keys; `PartFinish` and its
  lobes are frontend-only and derived.
- `docs/sync-engineering.md` §"Format versioning" says the writer emits 59; `SyncDtos.kt` writes 60.
