# UV light: UV in the Stage view as UV, and finishes that glow under it

> **Document status: DONE, 2026-12-22 — sessions 1–4 merged.** Planned 2026-12-02. Written from the
> design page Chris and Claude went through that day, with his answers to its eight questions (all as
> recommended).
> Four sessions, each one PR, each stacked on the one before while that one is unmerged, each run by
> `/next-session` (§5). The page and the record are in
> [`uv-light-design/INDEX.md`](uv-light-design/INDEX.md).
>
> This document is the engineering half. Where it and the page disagree, this plan wins on
> behaviour and the page on layout and copy.

## 1. Context

Chris's question, 2026-12-02: what would it take to support UV fixtures in the Stage view. Two
tiers came out of it.

**Tier 1 is done and is not a session here.** It lands in the PR that brings this plan to `main`. A
UV-only unit (the `uv` type, the Equinox UV Power Flood: `uv` in its capabilities and no `colour`)
drew the warm white `DEFAULT_FIXTURE_COLOUR`. It now draws `UV_FIXTURE_COLOUR` (`#8b00ff`, UV alone
through `foldChannels`) through `fixedFixtureColour` (`F/components/fixtures/fixtureAppearance.tsx`)
on both colour dispatches and as the cells' fallback, held equal by `colourDispatchParity.test.tsx`.

**Tier 2, this plan**, draws UV as it looks in a theatre: a beam barely visible in haze, a dim
violet pool on ordinary surfaces, and a strong glow from what is painted or dyed to fluoresce.

What the code says, read at `e4f5a3a`. `F/` is `frontend/src`, `S/` is `F/components/stage3d`, `K/`
is `src/main/kotlin/uk/me/cormack/lighting7`.

- **One colour, two strengths.** Each arm of `ColourSync` (`S/FixtureModel.tsx`) calls
  `applyColour(hex, intensity, refs)`, which paints the lens and writes `ColorState`: `color`,
  `coneOpacity = CONE_SCALE × intensity`, `poolOpacity = POOL_SCALE × intensity`. An RGB head's hue
  and level come from `F/lib/colourMath.ts`, whose `foldChannels` folds UV in as a strong violet:
  blue + full UV folds to the same `#8b00ff` as UV alone.
- **The cull reads the pool.** A fixture is dark when `colorState.poolOpacity < LIGHT_OFF_OPACITY`
  (`0.009 × POOL_SCALE`), or for cells when every `cells.pool[c]` is.
- **Haze** draws each lobe's `volumeColor` instance attribute (colour and cone opacity) in
  `S/beamShaders.ts`. It never reads the light table.
- **Surfaces are lit by one shader**, `S/scene/surfaceShader.ts`, looping over the rows of a float
  data texture, `S/scene/lightTable.ts`, written per lobe or run of cells by `writeLightRow`.
  `LIGHT_TEXELS = 6`, all six full (`FU-STAGE-SPLIT-POOL` hit the same wall). `LightTable.pack`
  keeps the brightest rows by `max(r, g, b)`. `litByFill` is the shader's JS twin.
- **Cells.** `CellColourSync` fills `CellState` through `resolveCellColour`; a dimmer-only cell
  takes the fixture's fallback. `GroupColourBeamSync` mixes members through
  `computeGroupColourValues` (`F/hooks/useGroupAttributeValues.ts`).
- **A finish, stored,** is three columns on `stage_elements` (`finish_colour`, `finish_pattern`,
  `emissive`; `K/models/stageElements.kt`), carried by `StageElementJson` in
  `K/sync/dto/SyncDtos.kt`, plus params keys: `SurfaceFinish` (a room's `floor` and `ceiling`,
  `K/models/stageScene.kt`) and `ModelPart`'s `colour`, `pattern`, `emissive`, `texture`
  (`K/models/sceneModel.kt`). **Drawn**, it is the frontend's `PartFinish` (`S/scene/sceneParts.ts`,
  from `elementFinish` and `paramsFinish`), its lobes derived by `finishLobes`; `useSurfaceMaterial`
  compiles a material per finish with a define per feature.
- **Sync** writes `formatVersion = 67`, `minReader = 67` (60 when this plan was written); the real
  gate is the importer's `SUPPORTED_FORMAT_VERSION` (`K/sync/ProjectImporter.kt`).
- **`render_view`** mounts the Stage view's own `Stage3D` offscreen in a desk window, so it draws
  whatever the Stage view draws.

## 2. Decisions

| # | Decision |
|---|---|
| D1 | **A light carries UV as its own level.** `splitUv(r, g, b, w, a, uv)` in `F/lib/colourMath.ts` answers a visible hue and level (UV folded at `UV_VISIBLE_SHARE`) and a UV level (`uv / 255`). `ColorState` gains `uv`; its `color` and opacities become the visible light only. A UV-only unit's visible light is `UV_FIXTURE_COLOUR` at `level × UV_VISIBLE_SHARE`, its UV the level. |
| D2 | **One visible share for every UV source** (Q7): `UV_VISIBLE_SHARE`, 0.06 since session 1, tuned for the rig's 395 nm units. No wavelength per type. |
| D3 | **The lens and the 2D surfaces keep today's fold** (Q4, Q5). They are indicators of what a unit is set to; a Hex at blue with UV up shows violet there. Only the beam, haze and pool split. |
| D4 | **A Hex's beam shows its RGB.** Blue + UV throws a blue beam with a UV level of 1; the UV shows only on what glows. |
| D5 | **Nothing is culled that is lit today.** The cull is `max(poolOpacity, POOL_SCALE × uv) ≥ LIGHT_OFF_OPACITY`, per cell likewise. |
| D6 | **UV reaches surfaces through a side texture.** `uLightExtra`, one RGBA float texel per row, packed in the same pass and order as the main rows: `.x` is UV, `.yzw` free. The budget weight is `max(r, g, b, uv)`. Only a material compiled with `GLOW` fetches it. |
| D7 | **A glowing finish adds UV times its glow.** With `GLOW` and a linear `uUvGlow`, the light loop sums each light's UV through the same mask, gobo, occlusion and falloff factor as its pool, with no lobes, sheen or specular. After the loop it adds `uUvGlow × glowBase × accUv × UV_GLOW_GAIN` before `rollOff`. Emissive finishes and work lights ignore it. |
| D8 | **A painted face glows in its paint's colours** (Q3): `glowBase` is the paint's colour at the pixel, else 1. No glow image. |
| D9 | **The glow is one `#rrggbb`** (Q2), darker for weaker. Absent or `#000000` is none. **No finish glows unless set** (Q6). |
| D10 | **Stored as a column** (Q1): `stage_elements.finish_uv_glow` beside `finish_colour`, and a `uvGlow` params key on `ModelPart` and `SurfaceFinish`, each absent meaning the element's, as `colour` does. Portable. |
| D11 | **Named *UV glow*, `uvGlow`** (Q8). The element form's *Glows (emissive)* becomes *Lit from within*. A glossary row for *UV glow*. |
| D12 | **MCP takes it.** `set_scene`'s `finish`, a part and a room's `floor` and `ceiling` take `uvGlow`; `get_scene` reports it; `modelFrom` copies it; the instructions gain one sentence. `render_view` is unchanged. |

The plan adds three of its own:

- **P1 — No UV, no change.** `splitUv` with `uv` absent or 0 returns today's hue and level exactly;
  `litByGlow` with no glow is an exact 0; a material without a glow compiles without `GLOW`. Every
  scene with no UV up and no glow set draws what it drew, and the tests say so.
- **P2 — The picture before the data.** Sessions 1 and 2 are frontend only and store nothing; the
  glow is exercised in the profile harness until session 3 stores it.
- **P3 — Tuned in one place.** `UV_GLOW_GAIN` lives in `S/washConfig.ts` and `UV_VISIBLE_SHARE` in
  `F/lib/colourMath.ts` (`washConfig.ts` imports the gobo atlas, which would load three.js into the 2D
  surfaces). Both are tuned in `?profileHarness=uv`: black velour tabs, a white cyc, a cloth painted with three UV
  shapes, a model part with a glow, a UV flood, a Hex at blue + UV, light haze. A full UV flood on a
  `#ffffff` glow reads about as bright as an open white wash on white. Session 2 set `UV_GLOW_GAIN` to 0.3
  and kept `UV_VISIBLE_SHARE` at 0.06: a white glow then reads at 92% of the wash's encoded level, and
  from a gain of 0.4 up the roll-off bleached orange and pink paint. The multiply (Q3) read right, so no
  follow-up is filed for a glow image.

## 3. The model

### Where the UV level goes (D1, D5, D6)

| Stage | Visible light | UV |
|---|---|---|
| `ColourSync` arm | `splitUv`'s hue and level | `splitUv`'s UV × dimmer × strobe |
| Lens | today's folded colour and level | — |
| `ColorState` / `CellState` | `color`, `coneOpacity`, `poolOpacity` | `uv` (a `uv` array on cells) |
| Haze (`volumeColor`) | as today, now visible only | — |
| Light row, texels 0–5 | as today, now visible only | — |
| `uLightExtra` texel | — | `.x`, scaled by `POOL_SCALE` |

`applyColour(lensHex, lensLevel, refs, beam?)`: an arm with no UV passes no `beam`, and `ColorState`
takes the lens's numbers as today. `ColourBeamSync` splits its RGB+UV; the fixed arm splits for a
UV-only unit; `GroupColourBeamSync` takes a 3D-only `beamUv` from `computeGroupColourValues`, leaving
its 2D numbers alone; lamp, gel, wheel and placeholder arms carry `uv = 0`. It is a whole split (hue,
level and UV), not a UV level: the visible mix cannot be recovered from the 2D fold. Its level and UV
are each blended over the members, so D5 has one exception: a lens over some members at colour and
others at UV, all within a step or two of off, can fall under the cull where the fold did not.
`resolveCellColour` answers a cell's UV beside its level, and a UV-only unit's fallback cell is UV. A
run's light sums its cells' UV as it sums their colour. A prism divides `uv` across its lobes as it
divides the pool; an LED macro's `intensityScale` scales it and its hue shift leaves it alone.

### The glow (D7, D8)

```glsl
// surfaceShader.ts, inside the light loop, after the pool's factor `k`:
#ifdef GLOW
  accUv += texelFetch(uLightExtra, ivec2(0, i), 0).x * k;
#endif
// after the loop:
#ifdef GLOW
  light += uUvGlow * glowBase * accUv * UV_GLOW_GAIN;
#endif
```

A pleat shades the glow with its folds. A scrim's threads glow from either side through
`scrimThreadLight`, under the same `cover`. A muslin glows from front light only. `litByGlow` beside
`litByFill` is the JS twin.

### Stored glow (D9, D10)

| Where | Field | Absent means |
|---|---|---|
| An element's finish | `stage_elements.finish_uv_glow` varchar(7) nullable; `StageElementJson.finishUvGlow` | no glow |
| A model part | params `ModelPart.uvGlow` | the element's |
| A room's floor, ceiling | params `SurfaceFinish.uvGlow` | the element's |

Validated by `normaliseFinishColour`'s rule. The column is additive (`createMissingTablesAndColumns`).
The UV harness scene (`S/profileHarness.ts`) sets its glows on its elements, as a stored scene does.

## 4. UX

On the page (`uv-light-design/uv-light.html`, §"The look" and §"Stored glow"):

- The Stage view and `render_view`: a UV flood barely shows in haze, lands a dark violet patch, and
  lights glowing finishes in their glow colours. The lens stays vivid violet.
- The element form (`F/components/stage/EditSceneElementForm.tsx`): a *UV glow* field beside Colour
  and Pattern, *None* and six swatches (optical white, UV yellow, green, pink, orange, blue) with a
  strength slider that darkens the stored colour. A room's floor and ceiling rows get the same; a model
  part's glow is a key in its parts box. *Glows (emissive)* reads *Lit from within*.
- Rig tiles, the head strip and the colour editor are unchanged (D3).

## 5. Implementation — four sessions

Each session is one PR. Each is run by `/next-session`, which cuts the branch, stacks it on the
previous session's branch while that PR is open (on `main` once merged), records the previous
session's PR and head SHA in the table below, and hands the session to `/verified-ship`. A session
ends with its checks green (§"Pre-commit checks" in the root `CLAUDE.md`), the docs it names written,
and its row marked *in review* with its branch. A session's PR is titled *UV light: session N —
title*. Never merge a later session's PR before an earlier one.

## Sessions

| Session | Title | Status | Branch | PR | Head SHA |
|---|---|---|---|---|---|
| 1 | UV in the light | merged | `claude/clever-shannon-b9wbku` | [#591](https://github.com/cjcormack/lighting7/pull/591) | 6899d1b |
| 2 | Glow in the surface shader | merged | `claude/optimistic-cori-laqz75` | [#596](https://github.com/cjcormack/lighting7/pull/596) | 5c234d9 |
| 3 | Stored glow | merged | `claude/ecstatic-hawking-a2844p` | [#598](https://github.com/cjcormack/lighting7/pull/598) | 2c3d7c1 |
| 4 | Glow over MCP | merged | `claude/nifty-turing-gcjm3t` | [#599](https://github.com/cjcormack/lighting7/pull/599) | 945ac57 |

*Status* is `planned`, `in progress`, `in review` (its PR is open) or `merged`. `/next-session`
fills *Branch* when it starts a session, and *PR* and *Head SHA* for the previous one when it starts
the next; whoever merges the last fills its own.

### Session 1 — UV in the light

Tier 1 (`fixedFixtureColour`, `UV_FIXTURE_COLOUR`) reaches `main` in the same PR as this plan, so it
is there whenever this session can run; the session builds on it.

- **The split (D1, D2, P1):** `splitUv` and `UV_VISIBLE_SHARE`, both in `F/lib/colourMath.ts` (P3).
- **The state (D3, §3):** `ColorState.uv`, `applyColour`'s `beam`, the four arms, `CellState.uv`,
  `resolveCellColour`, `GroupColourBeamSync`'s `beamUv`.
- **The director (D5):** the cull, prisms, LED macros, runs.
- **The light table (D6):** `LightRow.uv`, `uLightExtra` packed with the rows and disposed with
  `uLights` (`makeSurfaceUniforms`, `SurfaceLighting.tsx`), the weight `max(r, g, b, uv)`. Nothing
  reads the texel yet.
- **The harness (P3):** `?profileHarness=uv` with its fixtures and haze; scenery comes in session 2.
- **Tests:** `colourMath.test.ts` (`splitUv` equals today's hue and level for every emitter mix with
  no UV; the Hex rows from the page; a UV-only unit); `colourDispatchParity.test.tsx` compares 2D with
  the lens painter's colour and level for every arm, and asserts `ColorState` equals the lens when no
  UV is up; `FixtureModel.test.tsx` (a UV unit at a low level is not culled; a run of UV cells lands
  its share); `scene/scene.test.ts` (the side texel packs in row order under a budget; a UV light ranks
  by its UV).
- **Docs:** `frontend/docs/stage-vis-engineering.md` §"UV light" (new): the split, the lens rule,
  the cull, the side texture.
- **Checks:** `npm run check:quick` in `frontend/`, plus `npx vitest run src/components/stage3d
  src/lib/colourMath.test.ts`. No backend change.

### Session 2 — Glow in the surface shader

- **The finish (D7, D8):** `PartFinish.uvGlow` (unset everywhere but the harness), the `GLOW` define
  and `uUvGlow` in `useSurfaceMaterial` and its memo keys, the fetch and the sum in
  `surfaceShader.ts`, painted faces, pleats, scrims and muslin as §3 says, emissive and work lights
  left out.
- **The twin:** `litByGlow` beside `litByFill`.
- **Tuning (P3):** the harness gains the painted cloth and the glowing part; `UV_GLOW_GAIN` and
  `UV_VISIBLE_SHARE` tuned together, their values and the reasoning beside each (P3). The frame cost
  of a `GLOW` material measured in the harness and recorded in `FU-STAGE-SURFACE-LOOP-COST`.
- **Tests:** `stageLook.test.ts` beside `litByFill`'s (`litByGlow` sums and rolls off; no glow is an
  exact 0); a material without a glow compiles without `GLOW`; a painted face's glow follows the paint.
- **Docs:** `frontend/docs/stage-vis-engineering.md` §"UV light" gains the glow; the measured cost in
  `docs/plans/followups.md` `FU-STAGE-SURFACE-LOOP-COST`.
- **Checks:** as session 1. No backend change.

### Session 3 — Stored glow

- **Backend (D9, D10):** the column and `DaoStageElements.finishUvGlow`; `StageElementJson.finishUvGlow`;
  `ModelPart.uvGlow` and `SurfaceFinish.uvGlow`; every place that carries `finishColour` today
  (`models/stageScene.kt`'s fields, the REST body and its check in `routes/projectStageScene.kt`,
  `venue/VenueExtract.kt`, `venue/SeatingPresets.kt`); `ProjectExporter` and `ProjectImporter`;
  `stage_elements` stays `Portable` in `sync/SyncDispositions.kt`.
- **Sync, v68:** `formatVersion` and `SUPPORTED_FORMAT_VERSION` to 68, and `minReader` to 68 as
  §"Version 67" moved it: a v67 desk would import each element without its glow and push it away for
  every peer. `MIN_SUPPORTED_FORMAT_VERSION` stays 5. The comment block above the constants gains v68.
- **Frontend:** `StageElementDto`, `elementFinish`, `paramsFinish`, the model builder's parts; the
  form's *UV glow* field and presets, the floor and ceiling rows, *Lit from within* (D11);
  `elementDraft.ts` and `elementProblems.ts` mirror the check.
- **Tests:** `RichProjectFixture.kt` sets a non-default glow on a drape, a model part and a room's
  floor; `ProjectRoundTripTest` and the clone test carry them; the format guard at 68; the REST check
  refuses a malformed colour and accepts `uvGlow` on parts and room surfaces; `elementProblems.test.ts`
  and the form's test.
- **Docs:** `docs/sync-engineering.md` §"Version 68 — UV glow", and §"Format versioning"'s
  current writer to 68; `docs/api-reference.md` for the element body; a `docs/glossary.md` row
  for *UV glow*.
- **Checks:** the full `./gradlew test` locally, since `formatVersion` moves; `npm run check:quick`
  in `frontend/`.

### Session 4 — Glow over MCP

- **Tools (D12):** `set_scene`'s `finish` and the part and room-surface fields take `uvGlow`
  (`ai/SceneSetupTools.kt`'s `unknownFields` list for `finish`, `ai/SetupToolSchemas.kt`'s schemas and
  strings; `ELEMENT_FIELDS` names row-level keys only, so it is unchanged); `get_scene` reports it;
  `modelFrom` copies it; `ai/VenueSetupTools.kt`'s `copy_to_project`, which copied an element without its
  glow. The part and room-surface keys were already read and reported as `params`, since session 3's
  validation is shared, so they needed only the schema's text.
- **Instructions:** one sentence in `mcp/McpProtocol.kt`'s `instructions()`: a UV-painted cloth, prop
  or costume trim is a finish with `uvGlow`, its colour the colour it glows. `render_view`'s
  description notes that UV glow shows best with the work lights off.
- **Tests:** `ai.*` and `mcp.*` for `set_scene` accepting and refusing `uvGlow`, `get_scene`
  reporting it, `modelFrom` copying it and `copy_to_project` carrying it. No test pins the setup guide's text.
- **Docs:** `docs/mcp-engineering.md` where it lists `set_scene`'s finish; a
  `docs/plans/manual-validation.md` row comparing `render_view` with a photo of the Hall's UV scene
  from the same seat.
- **Checks:** `./gradlew compileTestKotlin`, then `./gradlew test --tests` for `ai.*` and `mcp.*`. No
  frontend change.

## 6. Migration

One additive column, created by `createMissingTablesAndColumns`; no data step and no
`SCHEMA_USER_VERSION` move. A v67 archive reads with no glow anywhere, which is a valid scene.

## 7. Explicitly out of scope

- A glow image per side of a painted cloth (Q3's alternative), for paint that glows in some places
  only; a follow-up if the multiply reads wrong.
- A wavelength per fixture type (Q7).
- A default glow on white finishes (Q6).
- A colour wheel's UV filter slot, which keeps its preview colour.
- Haze that fluoresces, and glow from visible blue light.
- Changing the 2D surfaces or the lens (Q4, Q5).

## 8. Follow-ups

None of these sessions touches the FX tick, ArtNet output or a WS command. Session 2 records a cost
in `FU-STAGE-SURFACE-LOOP-COST`. Session 1's side texture leaves `.yzw` free, which is where
`FU-STAGE-SPLIT-POOL`'s second colour would go if it fires; say so in that item's body. A follow-up
for the glow image is filed only if session 2's harness shows the multiply reading wrong.

## 9. Verification

- **Session 1:** a scene with no UV up looks the same after the upgrade. The Hall's UV Power Flood in
  haze shows a faint beam and a dark violet pool; a Hex at blue + UV throws a blue beam.
- **Session 2:** the harness's painted cloth glows in its paint's colours under the flood and not
  under the white wash; the frame rate on the Hall model with one glowing cloth is within the budget.
- **Session 3:** Chris sets a UV glow on the pantomime's backcloth in the element form, pushes, and a
  second desk pulls it glowing; a v67 desk refuses the repo.
- **Session 4:** Claude sets a glow through `set_scene`, and `render_view` from the desk's seat matches
  a photo of the Hall's UV scene.
