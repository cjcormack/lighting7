// @vitest-environment jsdom
// jsdom provides `window`, which navigation.ts pulls in transitively via
// store/universes → api/lightingApi (it reads window.location at import time).
import { describe, it, expect, vi } from "vitest"
import { Box } from "lucide-react"
import {
  navItems,
  programmerTableNavItems,
  showRunsNavItems,
  paletteFamilyNavItems,
  filterNavItems,
  commandLabelOf,
  NAV_SECTIONS,
  type NavItem,
  type NavSection,
  buildWindowCommands,
  type WindowCommandInputs,
} from "./navigation"
import { ATTRIBUTE_FAMILIES, FAMILY_LABELS, familySlug } from "./lib/attributeFamily"
import { mostSpecificActiveId } from "./lib/navMatch"
import { WINDOW_VIEWS } from "./lib/windowViews"

/** Minimal NavItem factory for exercising filterNavItems in isolation. */
function makeItem(id: string, needsRig?: string): NavItem {
  return {
    id,
    label: id,
    icon: Box,
    path: (p) => `/projects/${p}/${id}`,
    needsRig,
    pathMatch: `/${id}`,
    section: "run",
  }
}

describe("filterNavItems", () => {
  const items = [makeItem("anywhere"), makeItem("rig", "Needs it")]

  it("offers every row whichever project is viewed (navigation plan D4)", () => {
    expect(filterNavItems(items, true).map((i) => i.id)).toEqual(["anywhere", "rig"])
    expect(filterNavItems(items, false).map((i) => i.id)).toEqual(["anywhere", "rig"])
  })

  it("marks a needsRig row off the rig only while the viewed project is not on it", () => {
    expect(filterNavItems(items, true).map((i) => i.offRig)).toEqual([false, false])
    expect(filterNavItems(items, false).map((i) => i.offRig)).toEqual([false, true])
  })

  it("does not mutate the input", () => {
    filterNavItems(items, false)
    expect(items.map((i) => "offRig" in i)).toEqual([false, false])
  })
})

/** The views D4 talks about — nine: each reads or drives the live show. */
const NEEDS_RIG = [
  "programmer",
  "program",
  "prompt-book",
  "fx",
  "stage-view",
  "fixtures",
  "groups",
  "channels",
  "surfaces",
]

describe("off the rig (navigation plan D4)", () => {
  it("is exactly the nine views, each with the sentence NotOnRig says", () => {
    const needsRig = navItems.filter((i) => i.needsRig != null)
    expect(needsRig.map((i) => i.id).sort()).toEqual([...NEEDS_RIG].sort())
    for (const item of needsRig) expect(item.needsRig).toMatch(/rig that's live/)
  })

  it("keeps every row on a project that is not current, and dots the nine", () => {
    const off = filterNavItems(navItems, false, true)
    expect(off.map((i) => i.id)).toEqual(filterNavItems(navItems, true, true).map((i) => i.id))
    expect(off.filter((i) => i.offRig).map((i) => i.id).sort()).toEqual([...NEEDS_RIG].sort())
  })

  it("dots nothing on the current project", () => {
    expect(filterNavItems(navItems, true, true).filter((i) => i.offRig)).toEqual([])
  })

  it("dots a venue's rail the same way, less the views a venue never has", () => {
    const off = filterNavItems(navItems, false, true, true).filter((i) => i.offRig).map((i) => i.id)
    expect(off.sort()).toEqual(["channels", "fixtures", "groups", "programmer", "stage-view", "surfaces"])
  })
})

describe("navItems registry", () => {
  it("has unique ids", () => {
    const ids = navItems.map((i) => i.id)
    expect(new Set(ids).size).toBe(ids.length)
  })

  it("only references parents that exist", () => {
    const ids = new Set(navItems.map((i) => i.id))
    for (const item of navItems) {
      if (item.parent) expect(ids).toContain(item.parent)
    }
  })

  it("resolves project-scoped paths against the given project id", () => {
    for (const item of navItems) {
      const path = item.path(42)
      if (item.section === "desk") {
        // Desk routes ignore the projectId arg: the projects list and the install pages.
        expect(path === "/projects" || path.startsWith("/install")).toBe(true)
      } else {
        expect(path).toContain("/projects/42")
      }
    }
  })

})

/**
 * Navigation plan D3: the sidebar is named sections by job. The registry declares rows in section
 * order, and the sidebar draws a heading wherever `section` changes — so the order of the array
 * *is* the sidebar, and each section's ids are pinned whole.
 */
describe("sections", () => {
  const idsIn = (section: NavSection) => navItems.filter((i) => i.section === section).map((i) => i.id)

  it("declares every row in section order", () => {
    const order = NAV_SECTIONS.map((s) => s.id)
    const sections = navItems.map((i) => order.indexOf(i.section))
    expect(sections.every((s) => s >= 0)).toBe(true)
    expect([...sections].sort((a, b) => a - b)).toEqual(sections)
  })

  it("names the five sections", () => {
    expect(NAV_SECTIONS.map((s) => s.label)).toEqual(["Run", "Rig", "Library", "Project", "Desk"])
  })

  // The sidebar's four show modes must read in the same order as the in-view switcher's pills
  // (`ShowView` / the JSX order in `components/ViewSwitcher.tsx`, which owns that order and says
  // why). A test cannot read JSX order, so this pins the registry half against the list written
  // out here. Stage follows them: a view used both building and running a show.
  it("starts Run with the four live views in ViewSwitcher order, then Stage", () => {
    // Historic ids: `program` is Show, `fx` is Busk. Both are deliberately stable handles. The
    // applied tables are the Programmer's tabs, not a row (tables-colours plan D1).
    expect(idsIn("run")).toEqual(["programmer", "program", "prompt-book", "fx", "stage-view"])
  })

  it("puts the rig in one section, Regions and Rigging included", () => {
    expect(idsIn("rig")).toEqual(["patches", "fixtures", "groups", "stage", "rigging", "channels"])
    // Top-level rows, though their pages are Project Settings tabs.
    for (const id of ["stage", "rigging"]) expect(navItems.find((i) => i.id === id)?.parent).toBeUndefined()
  })

  it("orders Library, with the FX Library called FX", () => {
    expect(idsIn("library")).toEqual(["looks", "cues", "palettes", "fx-library", "speed-masters", "scripts"])
    expect(navItems.find((i) => i.id === "fx-library")?.label).toBe("FX")
  })

  it("orders Project and Desk, with Projects first on the Desk", () => {
    expect(idsIn("project")).toEqual(["project-settings", "surfaces", "project-sync"])
    expect(idsIn("desk")).toEqual(["projects", "install-settings", "users", "sync", "osc", "cloud", "updates", "diagnostics"])
  })

  it("says Regions on the row Run's Stage would otherwise share a word with", () => {
    expect(navItems.find((i) => i.id === "stage")?.label).toBe("Regions")
    expect(navItems.find((i) => i.id === "stage-view")?.label).toBe("Stage")
  })

  it("lights the Projects row on the projects list and nowhere else", () => {
    const visible = filterNavItems(navItems, true, true)
    expect(mostSpecificActiveId(visible, "/projects")).toBe("projects")
    expect(mostSpecificActiveId(visible, "/projects/")).toBe("projects")
    // `/projects` begins every project's path, so it must not win there.
    expect(mostSpecificActiveId(visible, "/projects/7")).toBeNull()
    expect(mostSpecificActiveId(visible, "/projects/7/looks")).toBe("looks")
  })
})

describe("venue mode's rail", () => {
  it("hides exactly the show's views in a venue, and keeps the Programmer and Stage (venue plan §4)", () => {
    const shown = filterNavItems(navItems, true, true, true).map((i) => i.id)
    const all = filterNavItems(navItems, true, true).map((i) => i.id)
    // Show, Prompt Book and Busk, and the whole Library.
    expect(all.filter((id) => !shown.includes(id)).sort()).toEqual(
      ["cues", "fx", "fx-library", "looks", "palettes", "program", "prompt-book", "scripts", "speed-masters"],
    )
    for (const kept of ["patches", "fixtures", "groups", "programmer", "stage-view", "channels", "project-settings", "stage", "rigging"]) {
      expect(shown).toContain(kept)
    }
    // ⌘K's per-family palette links go with the Palettes row.
    expect(filterNavItems(paletteFamilyNavItems, true, true, true)).toEqual([])
  })

  it("leaves Library with no row, so its heading goes", () => {
    const sections = new Set(filterNavItems(navItems, true, true, true).map((i) => i.section))
    expect([...sections]).toEqual(["run", "rig", "project", "desk"])
    expect(filterNavItems(navItems, true, true, true).filter((i) => i.section === "run").map((i) => i.id)).toEqual([
      "programmer",
      "stage-view",
    ])
  })
})

/**
 * ⌘K lists every row with no section headings, and cmdk keys selection on the item's value — so
 * two rows with one name would be one item. `commandLabel` names the rows whose sidebar label
 * leans on its heading.
 */
describe("⌘K labels", () => {
  it("are unique across everything the Navigation group lists", () => {
    const all = [...navItems, ...paletteFamilyNavItems, ...[0, 1].map((u) => ({ label: `Universe ${u}` }) as NavItem)]
    const labels = all.map(commandLabelOf)
    expect(new Set(labels).size).toBe(labels.length)
  })

  it("tell the two Syncs apart and name Project's Settings", () => {
    const label = (id: string) => commandLabelOf(navItems.find((i) => i.id === id)!)
    expect(label("project-sync")).toBe("Project sync")
    expect(label("sync")).toBe("Desk sync")
    expect(label("project-settings")).toBe("Project Settings")
    expect(navItems.find((i) => i.id === "project-settings")?.label).toBe("Settings")
  })
})

describe("admin-only navigation", () => {
  // Every entry whose destination's API is admin only on the backend: `adminOnly {}` in
  // lighting7's auth/AuthGate.kt, or `requireAdmin()` on every handler.
  const adminOnlyIds = ["users", "sync", "project-sync", "cloud"]

  it("marks the entries whose APIs are admin-gated", () => {
    for (const id of adminOnlyIds) {
      expect(navItems.find((i) => i.id === id)?.adminOnly).toBe(true)
    }
  })

  it("hides them from operators and keeps everything else", () => {
    const ids = filterNavItems(navItems, true, false).map((i) => i.id)
    for (const id of adminOnlyIds) expect(ids).not.toContain(id)
    // The parent they hang off stays: an operator can still read install settings.
    expect(ids).toContain("install-settings")
    expect(ids).toContain("diagnostics")
    // Updates is readable by anyone — only its actions are admin-only, and the panel disables them.
    expect(ids).toContain("updates")
  })

  it("shows them to admins, and to callers that don't pass a role at all", () => {
    const asAdmin = filterNavItems(navItems, true, true).map((i) => i.id)
    const roleUnknown = filterNavItems(navItems, true).map((i) => i.id)
    for (const id of adminOnlyIds) {
      expect(asAdmin).toContain(id)
      expect(roleUnknown).toContain(id)
    }
  })
})

/**
 * Venue-visit plan S2: the install tabs join the install nav, mirroring `InstallSettings`. None is
 * its own route — `/install/:tab` serves them — so what the registry has to get right is the path,
 * the row it lights and the role rule.
 */
describe("install navigation", () => {
  const item = (id: string) => navItems.find((i) => i.id === id)!

  it("lists every install tab but General under Install Settings, in the tabs' order", () => {
    // `routes/InstallSettings.tsx`'s TABS: general, users, sync, osc, cloud, updates, diagnostics.
    // General is the parent row itself.
    expect(navItems.filter((i) => i.parent === "install-settings").map((i) => i.path(1))).toEqual([
      "/install/users",
      "/install/sync",
      "/install/osc",
      "/install/cloud",
      "/install/updates",
      "/install/diagnostics",
    ])
  })

  it("lights Cloud and Updates on their own tabs, and the parent on General", () => {
    const visible = filterNavItems(navItems, true, true)
    expect(mostSpecificActiveId(visible, "/install/cloud")).toBe("cloud")
    expect(mostSpecificActiveId(visible, "/install/updates")).toBe("updates")
    expect(mostSpecificActiveId(visible, "/install")).toBe("install-settings")
    expect(item("cloud").section).toBe("desk")
    expect(item("updates").section).toBe("desk")
  })

  it("keeps Cloud from operators and shows Updates to everyone", () => {
    expect(item("cloud").adminOnly).toBe(true)
    expect(item("updates").adminOnly).toBeFalsy()

    const operator = filterNavItems(navItems, true, false).map((i) => i.id)
    expect(operator).not.toContain("cloud")
    expect(operator).toContain("updates")
    // With the row gone, an operator who reaches `/install/cloud` by URL sees the parent lit.
    expect(mostSpecificActiveId(filterNavItems(navItems, true, false), "/install/cloud")).toBe("install-settings")

    const admin = filterNavItems(navItems, true, true).map((i) => i.id)
    expect(admin).toContain("cloud")
    expect(admin).toContain("updates")
  })

  it("shows OSC to both roles, lit on its own tab", () => {
    expect(item("osc").adminOnly).toBeFalsy()
    expect(filterNavItems(navItems, true, false).map((i) => i.id)).toContain("osc")
    expect(mostSpecificActiveId(filterNavItems(navItems, true, false), "/install/osc")).toBe("osc")
  })

  it("offers both whatever project is viewed, and in a venue", () => {
    for (const ids of [
      filterNavItems(navItems, false, true).map((i) => i.id),
      filterNavItems(navItems, true, true, true).map((i) => i.id),
    ]) {
      expect(ids).toContain("cloud")
      expect(ids).toContain("updates")
    }
  })
})

describe("look and palette navigation", () => {
  it("registers exactly one Looks entry, on the bare path", () => {
    const looks = navItems.filter((i) => i.pathMatch.startsWith("/looks"))
    expect(looks.map((i) => i.id)).toEqual(["looks"])
    expect(looks[0].pathMatch).toBe("/looks")
  })

  it("registers no per-family route in the sidebar registry", () => {
    // A Look's families are *derived* and one may span several, so a family cannot own a path at
    // all — the library takes one route with an in-page filter. Anything matching `/looks/`
    // here would be a sub-route that cannot exist.
    expect(navItems.filter((i) => i.pathMatch.includes("/looks/"))).toEqual([])
  })

  it("gives the Cmd+K per-family items ids that can't collide with the sidebar entry", () => {
    // Asserted against the real array, not against ids rebuilt here: an assertion that
    // reconstructs what it is checking passes just as happily when the source is wrong.
    const ids = paletteFamilyNavItems.map((i) => i.id)
    expect(ids).toEqual(ATTRIBUTE_FAMILIES.map((family) => `palettes-${familySlug(family)}`))
    expect(new Set(ids).size).toBe(ids.length)
    const staticIds = new Set(navItems.map((i) => i.id))
    for (const id of ids) expect(staticIds.has(id)).toBe(false)
  })

  it("keeps the family deep links on the one route, as query params", () => {
    // They are `?family=` on `/palettes`, not `/palettes/colour`. `pathMatch` therefore stays the
    // bare path so the sidebar highlights its single row whichever family you arrived in — which is
    // what the second half of this pins.
    //
    // The filter and these links moved here from `/looks` in session 3, following the argument that
    // justifies one: a palette is in exactly one family, so a family is an exact partition, while a
    // Look spans families and would be hidden from most filters.
    expect(paletteFamilyNavItems).toHaveLength(ATTRIBUTE_FAMILIES.length)
    for (const [index, family] of ATTRIBUTE_FAMILIES.entries()) {
      const item = paletteFamilyNavItems[index]
      expect(item.path(1)).toBe(`/projects/1/palettes?family=${familySlug(family)}`)
      expect(item.pathMatch).toBe("/palettes")
      expect(item.label).toBe(`${FAMILY_LABELS[family].singular} Palettes`)
    }
  })

  it("gives Looks and Palettes separate entries that can't shadow each other", () => {
    // The two libraries are two entities, and their paths are siblings — `/looks` must not match a
    // palette route or vice versa. `lib/navMatch.test.ts` pins the matcher itself.
    const looks = navItems.find((i) => i.id === "looks")
    const templates = navItems.find((i) => i.id === "palettes")
    expect(looks?.pathMatch).toBe("/looks")
    expect(templates?.pathMatch).toBe("/palettes")
    expect(templates?.label).toBe("Palettes")
    expect(looks?.path(1)).toBe("/projects/1/looks")
    expect(templates?.path(1)).toBe("/projects/1/palettes")
  })

  it("gives the programmer and Show separate entries that can't shadow each other", () => {
    // A `programmer` entry was left out of the sidebar once because `/program` and `/programmer`
    // would have collided. Renaming Program to Show removed the collision; these two assertions and
    // `lib/navMatch.test.ts` are what keep it removed.
    const programmer = navItems.find((i) => i.id === "programmer")
    const show = navItems.find((i) => i.id === "program")
    expect(programmer?.pathMatch).toBe("/programmer")
    expect(programmer?.path(7)).toBe("/projects/7/programmer")
    expect(show?.label).toBe("Show")
    expect(show?.pathMatch).toBe("/show")
    expect(show?.path(7)).toBe("/projects/7/show")
    // Neither pathMatch may be a whole-segment suffix of the other.
    expect(programmer!.pathMatch.endsWith(show!.pathMatch)).toBe(false)
  })
})

/**
 * The ⌘K window commands (multi-screen plan §4, `Screens.dc.html` §3), built from the registry
 * the way the template-family items are built from the family list — so their shapes are pinned
 * here without a store: one *Show <view> on <window>* per other window and view, the two
 * Chrome-only families absent rather than disabled, and the follow toggle naming its state.
 */
describe("window commands", () => {
  const actions = () => ({
    enterFullscreen: vi.fn(),
    exitFullscreen: vi.fn(),
    setImmersive: vi.fn(),
    toggleTheme: vi.fn(),
    openScreens: vi.fn(),
    show: vi.fn(),
    openOnDisplay: vi.fn(),
    follow: vi.fn(),
    unlink: vi.fn(),
    setFocus: vi.fn(),
    setViewOptions: vi.fn(),
    setFollow: vi.fn(),
  })
  const row = (id: string, name: string, view = "/projects/1/programmer") => ({
    id,
    windowId: `w-${id}`,
    name,
    view,
    fullscreen: false,
    follows: true,
    user: null,
    viewOptions: null,
  })
  const base = (over: Partial<WindowCommandInputs> = {}): WindowCommandInputs => ({
    windows: [row("s-1", "Screen 1"), row("s-2", "Screen 2", "/projects/1/busk"), row("s-3", "iPad", "/install")],
    thisRowId: "s-1",
    projectId: 1,
    fullscreen: false,
    canFullscreen: true,
    canOpenOnDisplay: false,
    following: true,
    buskFocus: null,
    immersive: null,
    theme: "light",
    actions: actions(),
    ...over,
  })

  it("lists Go full screen, Screens…, a Show per other window and view, and the follow toggle, in that order", () => {
    const commands = buildWindowCommands(base())
    const labels = commands.map((c) => c.label)
    expect(labels.slice(0, 2)).toEqual(["Go full screen", "Screens…"])
    expect(labels.at(-1)).toBe("Stop following the desk selection in this window")
    // Eight views × two other windows (the iPad on an install route takes the viewed project),
    // plus the focus arm on each Busk show and the immersive arm on each live-view show.
    const shows = commands.filter((c) => c.id.startsWith("window-show-") && !/-busk-(split|pads|rig)$/.test(c.id) && !/-immersive$/.test(c.id))
    expect(shows).toHaveLength(16)
    expect(shows.map((c) => c.label)).toContain("Show Programmer on Screen 2")
    expect(shows.map((c) => c.label)).toContain("Show Busk on Screen 2")
    // The Stage view (a hall screen on a viewpoint) is a view like any other, with no immersive arm.
    expect(shows.map((c) => c.label)).toContain("Show Stage on Screen 2")
    expect(commands.some((c) => c.id.endsWith("-stage-immersive"))).toBe(false)
    expect(shows.map((c) => c.label)).toContain("Show Prompt Book on iPad")
    // Never this window: the Navigation group already moves it.
    expect(labels.some((l) => l.endsWith("on Screen 1"))).toBe(false)
    expect(new Set(commands.map((c) => c.id)).size).toBe(commands.length)
  })

  it("shows a view on the target’s own project, falling back to the viewed one", () => {
    const inputs = base()
    const commands = buildWindowCommands(inputs)
    commands.find((c) => c.id === "window-show-s-2-busk")!.run()
    commands.find((c) => c.id === "window-show-s-3-looks")!.run()
    expect(inputs.actions.show).toHaveBeenNthCalledWith(1, "s-2", "/projects/1/busk")
    expect(inputs.actions.show).toHaveBeenNthCalledWith(2, "s-3", "/projects/1/looks")
  })

  it("puts a view that needs the rig on the project on the rig, whatever the target was on (D4)", () => {
    const inputs = base({
      windows: [row("s-1", "Screen 1"), row("s-2", "Screen 2", "/projects/4/busk")],
      currentProjectId: 9,
      canOpenOnDisplay: true,
    })
    const commands = buildWindowCommands(inputs)
    commands.find((c) => c.id === "window-show-s-2-busk")!.run()
    commands.find((c) => c.id === "window-show-s-2-stage")!.run()
    commands.find((c) => c.id === "window-show-s-2-looks")!.run()
    commands.find((c) => c.id === "window-show-s-2-programmer")!.run()
    commands.find((c) => c.id === "window-open-programmer")!.run()
    expect(inputs.actions.show).toHaveBeenNthCalledWith(1, "s-2", "/projects/9/busk")
    expect(inputs.actions.show).toHaveBeenNthCalledWith(2, "s-2", "/projects/9/stage")
    // A library is stored data: it stays on the window's own project.
    expect(inputs.actions.show).toHaveBeenNthCalledWith(3, "s-2", "/projects/4/looks")
    expect(inputs.actions.show).toHaveBeenNthCalledWith(4, "s-2", "/projects/9/programmer")
    expect(inputs.actions.openOnDisplay).toHaveBeenCalledWith("/projects/9/programmer")
  })

  it("offers ⌘K the Programmer's FX, Stack and Scenery tables as `?table=` on its route, each needing the rig (tables-colours plan D1)", () => {
    expect(programmerTableNavItems.map((i) => [i.label, i.path(42)])).toEqual([
      ["Programmer › FX", "/projects/42/programmer?table=fx"],
      ["Programmer › Stack", "/projects/42/programmer?table=stack"],
      ["Programmer › Scenery", "/projects/42/programmer?table=scenery"],
    ])
    for (const item of programmerTableNavItems) {
      expect(item.pathMatch).toBe("/programmer")
      expect(item.needsRig).toBe(navItems.find((i) => i.id === "programmer")!.needsRig)
    }
    // A venue keeps them, as it keeps the Programmer.
    expect(filterNavItems(programmerTableNavItems, true, true, true)).toHaveLength(3)
  })

  it("offers ⌘K the show's runs, off the rig too and never on a venue (show-time plan §4)", () => {
    expect(showRunsNavItems.map((i) => [i.label, i.path(42)])).toEqual([["Show runs", "/projects/42/show/runs"]])
    expect(filterNavItems(showRunsNavItems, false, true, false)).toHaveLength(1)
    expect(filterNavItems(showRunsNavItems, true, true, true)).toHaveLength(0)
  })

  it("marks exactly the window views whose nav row needs the rig", () => {
    for (const view of WINDOW_VIEWS) {
      const row = navItems.find((i) => i.pathMatch === view.segment)
      expect(row, view.id).toBeDefined()
      expect(view.needsRig === true, view.id).toBe(row!.needsRig != null)
    }
  })

  it("skips a window whose view names no project when there is no viewed project either", () => {
    const commands = buildWindowCommands(base({ projectId: null }))
    expect(commands.some((c) => c.label.endsWith("on iPad"))).toBe(false)
    expect(commands.some((c) => c.label.endsWith("on Screen 2"))).toBe(true)
  })

  it("flips to Exit full screen while full screen, and is absent without the API (D13)", () => {
    expect(buildWindowCommands(base({ fullscreen: true }))[0]!.label).toBe("Exit full screen")
    const without = buildWindowCommands(base({ canFullscreen: false }))
    expect(without[0]!.label).toBe("Screens…")
    expect(without.some((c) => /full screen/i.test(c.label))).toBe(false)
  })

  it("offers Open <view> on another display only with Window Management and a project", () => {
    expect(buildWindowCommands(base()).some((c) => c.id.startsWith("window-open-"))).toBe(false)
    const withIt = buildWindowCommands(base({ canOpenOnDisplay: true }))
    const opens = withIt.filter((c) => c.id.startsWith("window-open-"))
    expect(opens.map((c) => c.label)).toEqual([
      "Open Programmer on another display",
      "Open Show on another display",
      "Open Prompt Book on another display",
      "Open Busk on another display",
      "Open Stage on another display",
      "Open Looks on another display",
      "Open Cues on another display",
      "Open Palettes on another display",
    ])
    expect(buildWindowCommands(base({ canOpenOnDisplay: true, projectId: null })).some((c) => c.id.startsWith("window-open-"))).toBe(false)
  })

  it("names the follow state in its label and runs the opposite gesture", () => {
    const on = base()
    const follow = buildWindowCommands(on).at(-1)!
    expect(follow.label).toBe("Stop following the desk selection in this window")
    expect(follow.detail).toBe("on")
    follow.run()
    expect(on.actions.unlink).toHaveBeenCalledTimes(1)

    const off = base({ following: false })
    const relink = buildWindowCommands(off).at(-1)!
    expect(relink.label).toBe("Follow the desk selection in this window")
    expect(relink.detail).toBe("off")
    relink.run()
    expect(off.actions.follow).toHaveBeenCalledTimes(1)
    // Reachable from the same search as every sibling in the Screens group.
    expect(follow.keywords).toEqual(expect.arrayContaining(["screen", "window"]))
  })

  it("withholds Stop following in Rig and Pads, where the focus forces following, and keeps Follow (desk-follow D4)", () => {
    for (const focus of ["rig", "pads"] as const) {
      const commands = buildWindowCommands(base({ buskFocus: focus }))
      expect(commands.some((c) => c.id === "window-follow"), focus).toBe(false)
      // A window caught local there (the D3 relink not yet rendered) is still offered the way back.
      const local = buildWindowCommands(base({ buskFocus: focus, following: false }))
      expect(local.find((c) => c.id === "window-follow")?.label).toBe("Follow the desk selection in this window")
    }
    expect(buildWindowCommands(base({ buskFocus: "split" })).some((c) => c.id === "window-follow")).toBe(true)
  })

  it("gives every other Busk or Programmer window the follow arm that changes its flag (desk-follow D4)", () => {
    const withOptions = (r: ReturnType<typeof row>, over: Partial<WindowCommandInputs["windows"][number]>) => ({ ...r, ...over })
    const inputs = base({
      windows: [
        row("s-1", "Screen 1"),
        withOptions(row("s-2", "Screen 2", "/projects/1/busk"), { viewOptions: { focus: "split" } }),
        withOptions(row("s-4", "iPad"), { follows: false }),
        withOptions(row("s-5", "Screen 3", "/projects/1/busk"), { viewOptions: { focus: "pads" } }),
        row("s-6", "Stage", "/projects/1/show"),
      ],
    })
    const commands = buildWindowCommands(inputs)
    const arms = commands.filter((c) => c.id.startsWith("window-follow-"))
    expect(arms.map((c) => c.label)).toEqual(["Screen 2 · own selection", "iPad · follow the desk selection"])
    // Never this window (it has its own item), never a forced row, never a view with no selection.
    expect(arms.some((c) => /Screen 1|Screen 3|Stage/.test(c.label))).toBe(false)
    arms[0]!.run()
    arms[1]!.run()
    expect(inputs.actions.setFollow).toHaveBeenNthCalledWith(1, "s-2", false)
    expect(inputs.actions.setFollow).toHaveBeenNthCalledWith(2, "s-4", true)
    // Before this window's own follow item, which stays last.
    expect(commands.at(-1)!.id).toBe("window-follow")
  })

  it("gives every other busk window the page arm that changes its flag, as a viewOptions frame under its view (desk-follow D6)", () => {
    const withOptions = (r: ReturnType<typeof row>, over: Partial<WindowCommandInputs["windows"][number]>) => ({ ...r, ...over })
    const inputs = base({
      windows: [
        withOptions(row("s-1", "Screen 1", "/projects/1/busk"), { viewOptions: { pageFollows: "true" } }),
        withOptions(row("s-2", "Screen 2", "/projects/1/busk"), { viewOptions: { focus: "rig", pageFollows: "true" } }),
        withOptions(row("s-3", "Screen 3", "/projects/1/busk"), { viewOptions: { pageFollows: "false", page: "3" } }),
        // Not announced yet: paged with, as its own tab reads it.
        withOptions(row("s-4", "Screen 4", "/projects/1/busk"), { viewOptions: { focus: "split" } }),
        row("s-5", "iPad"),
      ],
    })
    const arms = buildWindowCommands(inputs).filter((c) => c.id.startsWith("window-page-"))
    expect(arms.map((c) => c.label)).toEqual(["Screen 2 · own page", "Screen 3 · page with the desk", "Screen 4 · own page"])
    arms[0]!.run()
    arms[1]!.run()
    expect(inputs.actions.setViewOptions).toHaveBeenNthCalledWith(1, "s-2", "/projects/1/busk", { pageFollows: "false" })
    expect(inputs.actions.setViewOptions).toHaveBeenNthCalledWith(2, "s-3", "/projects/1/busk", { pageFollows: "true" })
    expect(arms.map((c) => c.detail)).toEqual(["paged with the desk", "own page", "paged with the desk"])
  })

  it("offers Split · Focus pads · Focus rig for this window only while it is on the busk view", () => {
    expect(buildWindowCommands(base()).some((c) => c.id.startsWith("window-focus-"))).toBe(false)
    const inputs = base({ buskFocus: "pads" })
    const commands = buildWindowCommands(inputs)
    const focus = commands.filter((c) => c.id.startsWith("window-focus-"))
    expect(focus.map((c) => c.label)).toEqual(["Split", "Focus pads", "Focus rig"])
    // Right after Screens…, before the shows for other windows.
    // Right after the theme command, which follows Screens…
    expect(commands.findIndex((c) => c.id === "window-focus-split")).toBe(commands.findIndex((c) => c.id === "window-theme") + 1)
    expect(focus.map((c) => c.detail)).toEqual(["this window", "current", "this window"])
    focus[2]!.run()
    expect(inputs.actions.setFocus).toHaveBeenCalledWith("rig")
  })

  it("gives Show Busk on <window> a focus arm: the show, then that window's focus on the view it lands on", () => {
    const inputs = base()
    const commands = buildWindowCommands(inputs)
    const arms = commands.filter((c) => /^window-show-s-2-busk-(split|pads|rig)$/.test(c.id))
    expect(arms.map((c) => c.label)).toEqual([
      "Show Busk on Screen 2 · Split",
      "Show Busk on Screen 2 · Focus pads",
      "Show Busk on Screen 2 · Focus rig",
    ])
    // No focus arm on a view that contributes no focus (the immersive arm is every live view's).
    expect(commands.some((c) => /^window-show-s-2-show-(split|pads|rig)$/.test(c.id))).toBe(false)
    arms[1]!.run()
    expect(inputs.actions.show).toHaveBeenCalledWith("s-2", "/projects/1/busk")
    expect(inputs.actions.setViewOptions).toHaveBeenCalledWith("s-2", "/projects/1/busk", { focus: "pads" })
    expect(new Set(commands.map((c) => c.id)).size).toBe(commands.length)
  })

  it("gives Show <view> on <window> an immersive arm on every live view and none on a library (busk-chrome D9)", () => {
    const inputs = base()
    const commands = buildWindowCommands(inputs)
    const arms = commands.filter((c) => /^window-show-s-2-.*-immersive$/.test(c.id))
    expect(arms.map((c) => c.label)).toEqual([
      "Show Programmer on Screen 2 · Immersive",
      "Show Show on Screen 2 · Immersive",
      "Show Prompt Book on Screen 2 · Immersive",
      "Show Busk on Screen 2 · Immersive",
    ])
    // The focus arms come first on Busk, the immersive arm after them.
    const buskIds = commands.filter((c) => /^window-show-s-2-busk/.test(c.id)).map((c) => c.id)
    expect(buskIds).toEqual(["window-show-s-2-busk", "window-show-s-2-busk-split", "window-show-s-2-busk-pads", "window-show-s-2-busk-rig", "window-show-s-2-busk-immersive"])
    arms[1]!.run()
    expect(inputs.actions.show).toHaveBeenCalledWith("s-2", "/projects/1/show")
    expect(inputs.actions.setViewOptions).toHaveBeenCalledWith("s-2", "/projects/1/show", { immersive: "on" })
    expect(new Set(commands.map((c) => c.id)).size).toBe(commands.length)
  })

  it("offers Expand over the app / Show the app for this window only on a live view, flipping with the state (busk-chrome D7)", () => {
    // Off a live view (null): no item — setting it from a library would be a silent write.
    expect(buildWindowCommands(base()).some((c) => c.id.startsWith("window-immersive"))).toBe(false)

    const off = base({ immersive: false })
    const expand = buildWindowCommands(off).find((c) => c.id === "window-immersive")!
    expect(expand.label).toBe("Expand over the app")
    expect(expand.detail).toBe("this window")
    // Beside the full-screen pair — it is a second pair, not an arm of the first (D8).
    const labels = buildWindowCommands(off).map((c) => c.label)
    expect(labels.slice(0, 3)).toEqual(["Go full screen", "Expand over the app", "Screens…"])
    expand.run()
    expect(off.actions.setImmersive).toHaveBeenCalledWith(true)

    const on = base({ immersive: true })
    const back = buildWindowCommands(on).find((c) => c.id === "window-immersive-off")!
    expect(back.label).toBe("Show the app")
    expect(buildWindowCommands(on).some((c) => c.id === "window-immersive")).toBe(false)
    back.run()
    expect(on.actions.setImmersive).toHaveBeenCalledWith(false)
  })

  it("offers the theme as a command after Screens…, naming the theme it switches to (busk-chrome D10)", () => {
    const light = base()
    const commands = buildWindowCommands(light)
    const theme = commands.find((c) => c.id === "window-theme")!
    expect(theme.label).toBe("Switch to dark mode")
    expect(commands.findIndex((c) => c.id === "window-theme")).toBe(commands.findIndex((c) => c.id === "window-screens") + 1)
    theme.run()
    expect(light.actions.toggleTheme).toHaveBeenCalledTimes(1)
    expect(buildWindowCommands(base({ theme: "dark" })).find((c) => c.id === "window-theme")!.label).toBe("Switch to light mode")
  })

  it("keeps the Screens… count in step with the registry", () => {
    expect(buildWindowCommands(base()).find((c) => c.id === "window-screens")!.detail).toBe("3 windows")
    expect(buildWindowCommands(base({ windows: [row("s-1", "Screen 1")] })).find((c) => c.id === "window-screens")!.detail).toBe("1 window")
  })
})
