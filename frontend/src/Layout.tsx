import { useState, useEffect, useCallback, lazy, Suspense } from "react"
import { Outlet, useLocation } from "react-router"
import { ChevronLeft, Menu, Loader2 } from "lucide-react"

import { Button } from "@/components/ui/button"
import { Card } from "@/components/ui/card"
import { FeatureErrorBoundary } from "./components/FeatureErrorBoundary"
import { TooltipProvider } from "@/components/ui/tooltip"
import { cn } from "@/lib/utils"
import { MD_BREAKPOINT, useMediaQuery } from "@/hooks/useMediaQuery"
import { useSidebarOpen } from "@/hooks/useSidebarOpen"
import { useImmersive } from "@/lib/immersive"
import { isLiveViewPath } from "@/lib/liveViews"
import { usePhone } from "@/hooks/usePhone"
import { isPhoneLivePath, isPhoneViewPath, phoneHomePathOf } from "@/lib/phoneViews"
import { PhoneChromeContext } from "./components/phone/phoneChromeContext"
import { pathHasSegment } from "@/lib/navMatch"
import { setRunningPanelDrawable, useBuskShowsRunningBank, useRunningRevealRequest } from "@/lib/runningPanel"
import { MobileDrawerContext } from "./components/mobileDrawerContext"

import { ConnectionStatus } from "./connection"
import { ProgrammerIndicator } from './components/ProgrammerIndicator'
import ProjectSwitcher, { useViewedProject } from "./ProjectSwitcher"
import { VenueBand } from "./components/venue/VenueBand"
import { VenueBehindBanner } from "./components/venue/VenueBehindBanner"
import { RigSafetyBanner } from "./components/rigSafety/RigSafetyBanner"
import { UserMenu } from "./components/auth/UserMenu"
import { FixtureOverviewPanel } from "./components/FixtureOverviewPanel"
import { PositionsPanel } from "./components/positions/PositionsPanel"
import { FixtureDetailModal } from "./components/groups/FixtureDetailModal"
import { OverviewToggle, useOverviewPanels } from "./components/overviewPanels"
import { CueSlotOverviewPanel } from "./components/CueSlotOverviewPanel"
import { SpeedMasterOverviewPanel } from "./components/SpeedMasterOverviewPanel"
import { DeskDndProvider } from "./components/dnd/DeskDndProvider"
import { CueActionDialogsProvider } from "./components/runner/cueActionDialogs"
import CommandPalette from "./components/CommandPalette"
import { ApplyPicker } from "./components/press/ApplyPicker"
import type { PressPair } from "./hooks/usePress"
import { useCurrentProjectQuery } from "./store/projects"
// Joins the window's save queue to the desk.
import "./store/saves"
import { ChannelValueDialog } from "./components/ChannelValueDialog"
import { SyncNotifications } from "./components/cloudSync/SyncNotifications"
import { CloudSyncRefusalBanner } from "./components/cloudSync/CloudSyncRefusalBanner"
import { WindowSaveBanner } from "./components/saves/SaveBanner"
import { ReturnToFullscreenBanner } from "./components/screens/ReturnToFullscreenBanner"
import { HandChip } from "./components/hand/HandChip"
import { ArmedChip } from "./components/effects/ArmedChip"
import { CheckChip } from "./components/check/CheckChip"
import { GrandMasterOverviewPanel } from "./components/GrandMasterOverviewPanel"
import { RunningOverviewPanel } from "./components/RunningOverviewPanel"
import { PyroOverviewPanel } from "./components/effects/PyroPanel"
import { EffectsAnnouncer } from "./components/effects/EffectsAnnouncer"
import { OscAddressAnnouncer } from "./components/osc/OscAddressAnnouncer"
import { RemoteSessionApprovals } from "./components/cloud/RemoteSessionApprovals"
import { ScreensSheet, type WindowViewControls } from "./components/screens/ScreensSheet"
import { HistoryButton, HistorySheet } from "./components/history/HistorySheet"
import { HeaderUndoRedo } from "./components/history/HeaderUndoRedo"
import { HistoryDialogs, HistoryHost } from "./components/history/HistoryMove"
import { VIEW_OPTION_VIEWPOINT } from "./lib/stageViewpoint"
import { VIEW_OPTION_PROMPT_BOOK_ZOOM } from "./lib/promptBook/zoom"
import { useWindowsBridge } from "./components/screens/useWindowsBridge"
import { StageRenderHost } from "./components/stageRender/StageRenderHost"
import { AssignToSurfaceHost } from "./components/surfaces/AssignToSurface"
import { AppBarSwitcher } from "./components/appBar/AppBarSwitcher"
import { DeskName, useDocumentTitle } from "./components/appBar/DeskName"

const DRAWER_WIDTH = 240
const DRAWER_COLLAPSED_WIDTH = 64


/**
 * The controls the Screens sheet draws for a view's `picker` options, by option key (stage-view
 * plan session 2). The shell hands them in so the sheet never imports a view: the Stage row's
 * viewpoint picker reads the scene queries, and is loaded only when a Stage row first draws it.
 */
const SCREENS_CONTROLS: WindowViewControls = {
  [VIEW_OPTION_VIEWPOINT]: lazy(() => import("./components/stage3d/StageViewpointRowPicker")),
  [VIEW_OPTION_PROMPT_BOOK_ZOOM]: lazy(() => import("./components/promptbook/PromptBookZoomRowPicker")),
}

/**
 * Reserves the page area while a lazily-imported route chunk loads. Everything outside `<main>` —
 * the drawer, the ShowBar, the overview panels — is already mounted and stays put, so this only
 * has to fill the scroll container, matching what those routes show while their own queries load.
 */
function RouteFallback() {
  return (
    <Card className="m-4 p-4 flex items-center justify-center">
      <Loader2 className="size-6 animate-spin" />
    </Card>
  )
}

export default function Layout() {
  // One persisted preference for every route (venue-visit plan D4; `hooks/useSidebarOpen.ts`).
  // Immersive below hides the sidebar without touching it, so it comes back as it was.
  const { open, toggle: toggleDrawer } = useSidebarOpen()
  const [mobileDrawerOpen, setMobileDrawerOpen] = useState(false)
  const [selectedFixture, setSelectedFixture] = useState<string | null>(null)
  const [applyFxPair, setApplyFxPair] = useState<PressPair | null>(null)
  const [channelDialogMode, setChannelDialogMode] = useState<"park" | "set" | null>(null)
  const { panels, byId } = useOverviewPanels()
  const location = useLocation()
  const isDesktop = useMediaQuery(MD_BREAKPOINT)

  const buskShowsRunningBank = useBuskShowsRunningBank() && pathHasSegment(location.pathname, '/busk')
  const runningReveal = useRunningRevealRequest()
  const showRunning = byId.running.show
  const togglePanels = panels.map((panel) =>
    panel.id === 'running' && buskShowsRunningBank
      ? { ...panel, heldShut: 'This page shows a Running bank' }
      : panel,
  )
  useEffect(() => {
    if (runningReveal != null) showRunning()
  }, [runningReveal, showRunning])

  // **Immersive** (busk-chrome plan D7; `Immersive.dc.html`): one boolean, the window's fact
  // *and* a live view. While it holds, the desktop sidebar, the app header, the seven overview
  // panels and the sidebar's margin are not drawn — hidden, not collapsed, and the panels'
  // visibility is untouched so they come back on exit. On every other route the app is drawn
  // whatever the fact says: the fixtures list is navigated *from* the sidebar, and a window that
  // leaves a live view for it gets the app back and finds immersive waiting when it returns.
  // Banners, `HandChip` and `DeskDndProvider` are untouched. The `ShowHeader` is
  // the row that stays and carries the way back (D11); below `md` it also draws the mobile
  // drawer's button (D10), through the opener provided below — the drawer itself is still here.
  const immersive = useImmersive() && isLiveViewPath(location.pathname)
  // A phone route on any screen, and Show and Busk on a phone, draw chromeless whatever the immersive fact.
  const phone = usePhone()
  const phoneRoute = isPhoneViewPath(location.pathname)
  const phoneHome =
    phoneRoute || (phone && isPhoneLivePath(location.pathname))
      ? phoneHomePathOf(location.pathname)
      : null
  const chromeless = immersive || phoneHome != null
  useEffect(() => setRunningPanelDrawable(!chromeless), [chromeless])
  const viewedProject = useViewedProject()
  const openMobileDrawer = useCallback(() => setMobileDrawerOpen(true), [])

  // This window's announce to the desk's windows registry, and the handler for the commands
  // another window sends it. Here and not in a store, because it needs the router (see the hook).
  useWindowsBridge()
  // *Show · Desk name* on every route, the app bar's switcher's name in the tab (navigation plan §4.1).
  useDocumentTitle()
  useDeskShell()

  // Close mobile drawer on route change
  useEffect(() => {
    setMobileDrawerOpen(false)
  }, [location.pathname])

  const sidebarWidth = open ? DRAWER_WIDTH : DRAWER_COLLAPSED_WIDTH

  // Sidebar content (shared between desktop and mobile)
  const renderSidebarContent = (collapsed: boolean) => (
    <div className="flex-1 overflow-y-auto py-2">
      <ProjectSwitcher collapsed={collapsed} />
    </div>
  )

  return (
    <TooltipProvider delayDuration={0}>
      <MobileDrawerContext.Provider value={openMobileDrawer}>
      <PhoneChromeContext.Provider value={phoneHome}>
      <SyncNotifications />
      <div className="flex h-dvh">
        {/* Desktop Sidebar — not drawn while immersive (D7). */}
        {isDesktop && !chromeless && (
          <aside
            className={cn(
              "flex flex-col border-r bg-background transition-all duration-200",
              "fixed inset-y-0 left-0 z-50"
            )}
            style={{ width: sidebarWidth }}
          >
            {/* Sidebar Header */}
            <div className="flex h-14 items-center justify-end border-b px-2">
              <Button variant="ghost" size="icon" onClick={toggleDrawer}>
                {open ? (
                  <ChevronLeft className="size-5" />
                ) : (
                  <Menu className="size-5" />
                )}
              </Button>
            </div>

            {renderSidebarContent(!open)}
          </aside>
        )}

        {/* Mobile Drawer Overlay */}
        {(!isDesktop || phoneHome != null) && (
          <>
            {/* Backdrop */}
            <div
              className={cn(
                "fixed inset-0 z-50 bg-black/50 transition-opacity duration-200",
                mobileDrawerOpen ? "opacity-100" : "opacity-0 pointer-events-none"
              )}
              onClick={() => setMobileDrawerOpen(false)}
            />
            {/* Drawer */}
            <aside
              className={cn(
                "fixed inset-y-0 left-0 z-50 flex flex-col border-r bg-background transition-transform duration-200",
              )}
              style={{
                width: DRAWER_WIDTH,
                transform: mobileDrawerOpen ? 'translateX(0)' : 'translateX(-100%)',
              }}
            >
              {/* Drawer Header */}
              <div className="flex h-14 items-center justify-between border-b px-3">
                <span className="font-semibold text-sm">Menu</span>
                <Button variant="ghost" size="icon" onClick={() => setMobileDrawerOpen(false)}>
                  <ChevronLeft className="size-5" />
                </Button>
              </div>

              {renderSidebarContent(false)}
            </aside>
          </>
        )}

        {/* Main Content Area */}
        <div
          className="flex flex-1 flex-col transition-all duration-200 min-w-0"
          style={{ marginLeft: isDesktop && !chromeless ? sidebarWidth : 0 }}
        >
          {/* Header. The tool row must stay on ONE line: it is chrome, and a wrapped chrome
              bar eats a third of an iPhone's viewport before any content renders.

              Breakpoints here are CONTAINER queries, not viewport ones, for the same reason
              ShowBar uses them — the desktop sidebar insets this region by 64–240px, so at a
              768px viewport the header really has ~528px to work with. Viewport breakpoints
              expand the status/programmer chips into space that isn't there, which then
              squeezes the switcher down to a stub.

              The left of the row is the desk's name and the switcher (navigation plan §4.1): the
              name hides below 640px of header, the switcher button names the show on the rig and
              truncates first, and the pin chip after it gives way before it does. The chips on the
              right never shrink. Measured at 375px in the app; see the switcher's docs in
              frontend/CLAUDE.md §"The app bar and the switcher".

              **It stops being sticky under 500px of viewport HEIGHT** (space plan D8). On a
              landscape phone this bar is 53 of 393px, and it is the one band on the page that
              says nothing about the show — the project, the view and the transport are all in
              the two headers below it. So on a page that scrolls it goes with the page there,
              instead of holding a seventh of the screen for a title and a theme toggle. A media
              query, not a container query: height is the one thing a container query cannot ask.
              `ProgrammerPage` and `ShowHeader` fold at the same 500.

              **It buys nothing on the four live views, and that is not a bug in this line.** They
              are `h-full` and own their own scrollers, so `<main>` never overflows and there is
              no scroll for the header to leave in — measured at 852×393, the header is 53px
              whether it is `sticky` or `static`. The routes that do scroll (the Fixtures and
              Groups cards, Scripts, Project Settings) get the whole 53 back — the six list views
              are full-height columns on the list shell and never do. Making it *disappear* on a short screen would
              be a different decision, and a worse one below 768px of width, where the hamburger
              inside it is the only navigation there is.

              **Not drawn while immersive** (busk-chrome plan D7). What it carried comes back where
              it is read (D10): the connection state as an *Offline* chip on the `ShowHeader`, only
              while offline; the hamburger on that header's left edge below `md`; theme (a ⌘K
              command of its own since this, `window-theme`), full screen and Screens… through ⌘K.
              The overview panels' toggles go with it — here and in the palette below — and their
              stored visibility is untouched. */}
          {!chromeless && (
          <header className="@container sticky top-0 z-40 border-b bg-primary px-2 py-2 text-primary-foreground sm:px-4 [@media(max-height:500px)]:static">
            <div className="flex items-center gap-x-2 sm:gap-x-4">
              {/* Mobile hamburger button */}
              {!isDesktop && (
                <Button
                  variant="ghost"
                  size="icon"
                  className="text-primary-foreground hover:bg-primary-foreground/10 -ml-1 shrink-0"
                  onClick={() => setMobileDrawerOpen(true)}
                >
                  <Menu className="size-5" />
                </Button>
              )}
              <div className="flex min-w-0 flex-1 items-center gap-1.5">
                <DeskName />
                <AppBarSwitcher />
              </div>
              <div className="flex shrink-0 items-center gap-1 overflow-x-auto sm:gap-2">
                {/* The desk's arm, first: red, counting down, a tap disarms (stage-view session 9). */}
                <ArmedChip />
                {/* The check, which outlives the phone that started it (phone-views plan D17). */}
                <CheckChip />
                <ConnectionStatus />
                {/* Every chip on this row is 28px (`h-7`, the ARMED chip's), the icon toggles 36. */}
                <ProgrammerIndicator className="h-7" />
                {/* Undo, Redo and History fold into the user menu on a phone, where this row has no width to spare. */}
                <HeaderUndoRedo className="hidden sm:inline-flex" />
                <HistoryButton className="hidden sm:inline-flex" />
                {/* A panel whose toggle is a chip (the grand master's) sits with the chips. */}
                {togglePanels.filter((panel) => panel.toggleChip).map((panel) => (
                  <OverviewToggle key={panel.id} panel={panel} />
                ))}
                {togglePanels.filter((panel) => !panel.toggleChip).map((panel) => (
                  <OverviewToggle key={panel.id} panel={panel} />
                ))}
                {/* The theme control is inside this menu, not beside it — see `ThemeMenuItem`.
                    This row is `shrink-0` around an `overflow-x-auto` that therefore cannot
                    engage, so anything added here pushes the header wider than the screen rather
                    than scrolling; at 375px the avatar was the part pushed off. */}
                <UserMenu />
              </div>
            </div>
          </header>
          )}

          {/* The seven overview panels, stacked in `DESCRIPTORS`' order so the toolbar reads left
              to right as these read top to bottom. Each is always rendered — but only its animated
              wrapper is: every one of them puts its live body behind `CollapsiblePanel`, which
              unmounts it once the collapse has finished. Adding a panel here means doing the same,
              or the rig pays for it on every route the operator is on. The one standing cost is
              Pyro's `available`, which holds the visible-patch and fixture-type lists on every
              route so its toggle can wait for a cannon: two cached lists, refetched only when the
              patch or the types change. None of the seven is drawn
              while immersive (D7): their toggles — on the header above and in the palette's View
              group — are withheld with them, and their stored visibility is left alone so they
              return on exit. */}
          {!chromeless && (
            <>
              <PositionsPanel isVisible={byId.stage.isVisible} />

              <FixtureOverviewPanel
                onFixtureClick={setSelectedFixture}
                isVisible={byId.fixtures.isVisible}
              />

              {/* The speed-master bank, summoned (`PD-SPEED-OVERLAY`). Outside `DeskDndProvider`,
                  unlike the cue-slot panel: that one is inside because its slots are droppables a
                  busk-page drag must reach, and this panel has no drag at all — nothing in it is
                  draggable and nothing may be dropped on it. */}
              <SpeedMasterOverviewPanel isVisible={byId.speedMasters.isVisible} />

              {/* The grand master, summoned rather than resident (venue-visit plan S5). */}
              <GrandMasterOverviewPanel isVisible={byId.grandMaster.isVisible} />

              <RunningOverviewPanel isVisible={byId.running.isVisible && !buskShowsRunningBank} />

              {/* Only while the rig has a cannon: its toggle goes with it. */}
              <PyroOverviewPanel isVisible={byId.pyro.isVisible && byId.pyro.available} />
            </>
          )}

          {/* The app's one DndContext, wrapping the cue-slot overlay and the routed page together:
              a drag started in either must be able to land in the other. See DeskDndProvider. */}
          <DeskDndProvider>
            {!chromeless && <CueSlotOverviewPanel isVisible={byId.cueSlots.isVisible} />}

            {/* Venue mode's band (venue plan session 2): on every view of a venue, outside `<main>`
                so a full-height live view shrinks to fit rather than scrolling by the band's height.
                Not while immersive, with the rest of the chrome (D7). */}
            {!chromeless && <VenueBand projectId={viewedProject?.id} />}
            {/* A show behind its venue (venue plan session 6): held, running against, or a drawing-only
                banner. The same slot and the same reason as the band above; immersive, the live view's
                header carries *Blind · venue* instead. */}
            {!chromeless && <VenueBehindBanner projectId={viewedProject?.id} />}
            {/* The end of the night (venue-visit plan S6): a run's progress, *Ready to switch off*, or a
                blackout that is not ready — on every window, in the band's slot, for its reason. */}
            {!chromeless && <RigSafetyBanner />}

            {/* Page Content. The banners sit inside the scroll container's flex column rather
                than above it so they don't shift the ShowBar or the panels. */}
            {/* On a phone route a column, so `PhoneShell` fills what the banners leave and never scrolls. */}
            <main
              className={cn("flex-1 overflow-auto bg-muted/40 min-w-0", phoneRoute && "flex flex-col")}
            >
              <CloudSyncRefusalBanner />
              <ReturnToFullscreenBanner />
              <WindowSaveBanner />
              {/* Outside the Suspense, so a route chunk that never arrives is caught here rather
                  than unmounting the desk. Keyed by pathname so navigating away from a failed
                  route clears the boundary instead of pinning the error over every later page. */}
              {/* The cue action set's dialogs, above every host of the set — a card a GO collapses
                  must not take an open Record sheet with it — and above the boundary keyed on the
                  path, which a GO into the next stack changes (the Show view follows the playhead). */}
              <CueActionDialogsProvider>
                <FeatureErrorBoundary key={location.pathname} feature="This page">
                  <Suspense fallback={<RouteFallback />}>
                    <Outlet />
                  </Suspense>
                </FeatureErrorBoundary>
              </CueActionDialogsProvider>
              {/* What the desk is holding (multi-screen plan §3.5). Fixed at the bottom of
                  `<main>`, below every bar and **not** in the header row — D14, which the header
                  comment above already argues. Inside `<main>` so it sits under the same error
                  boundary's sibling and inside `DeskDndProvider`; `position: fixed` takes it out
                  of the scroller regardless, so it does not move with the page. */}
              <HandChip />
              {/* A fire that did not happen is said on every window (stage-view plan session 9). */}
              <EffectsAnnouncer />
              <OscAddressAnnouncer />
              <RemoteSessionApprovals />
            </main>
          </DeskDndProvider>

          {/* The fixture sheet's pop-up, opened from the overview panel. */}
          <FixtureDetailModal fixtureKey={selectedFixture} onClose={() => setSelectedFixture(null)} />
        </div>

        {/* The Screens sheet, mounted once: opened from the user menu and from ⌘K through
            `screensSheetState`, neither of which is an ancestor of the other. */}
        <ScreensSheet controls={SCREENS_CONTROLS} />

        {/* The History sheet, mounted once: opened from the header's icon and the user menu. */}
        <HistorySheet />
        {/* Undo's confirms, ⌘Z / ⇧⌘Z and the toasts' Undo, mounted once for every door. */}
        <HistoryDialogs />
        <HistoryHost />

        {/* `render_view`'s renders (stage-view plan session 4): any window, on any route, can be
            asked to draw a Stage viewpoint offscreen. Draws nothing of its own; the render itself
            is a lazy chunk loaded on the first request, so three.js stays out of this shell. */}
        <StageRenderHost />
        <AssignToSurfaceHost />

        {/* Command Palette */}
        <CommandPalette
          onApplyFx={setApplyFxPair}
          onParkChannelAtValue={() => setChannelDialogMode("park")}
          onSetChannelValue={() => setChannelDialogMode("set")}
          toggles={[
            // The same panels the toolbar renders, from the same array — the palette used to
            // declare its own copy, which is how the Stage entry drifted onto a second icon. None
            // of them while immersive: the panels are not mounted then, and a row reading "On"
            // for a panel that is not on screen, whose press draws nothing, is a control
            // reporting a state it is not in.
            ...(chromeless
              ? []
              : togglePanels.filter((panel) => panel.heldShut == null).map((panel) => ({
                  label: panel.label,
                  icon: panel.icon,
                  isVisible: panel.isVisible,
                  onToggle: panel.toggle,
                }))),
          ]}
        />

        {/* Channel Value Dialog (Park / Set) */}
        <ChannelValueDialog
          open={channelDialogMode !== null}
          onOpenChange={(open) => { if (!open) setChannelDialogMode(null) }}
          mode={channelDialogMode ?? "set"}
        />

        {/* Apply FX (⌘K): the one picker's effects arm, a bare effect pressed onto the pair — Local
            on the current project, which the press route addresses (apply-model plan §3.4). */}
        {applyFxPair && <ApplyFxPicker pair={applyFxPair} onClose={() => setApplyFxPair(null)} />}
      </div>
      </PhoneChromeContext.Provider>
      </MobileDrawerContext.Provider>
    </TooltipProvider>
  )
}

/** The class `index.css` makes the desk one fixed screen with, on `html` while the shell is drawn. */
const DESK_SHELL_CLASS = 'desk-shell'

/**
 * **The desk's shell is one fixed screen** (venue-rig-fixes plan D13): the document never scrolls
 * or rubber-bands under it, only its own scrollers do. On `html` for the shell's life alone, so
 * the pages drawn outside it (onboarding, a reset link, a device login) still scroll the document.
 */
function useDeskShell() {
  useEffect(() => {
    const root = document.documentElement
    root.classList.add(DESK_SHELL_CLASS)
    return () => root.classList.remove(DESK_SHELL_CLASS)
  }, [])
}

/** ⌘K *Apply FX*'s picker, mounted only while open: it reads the current project and the fixture list. */
function ApplyFxPicker({ pair, onClose }: { pair: PressPair; onClose: () => void }) {
  const { data: current } = useCurrentProjectQuery()
  if (current == null) return null
  return (
    <ApplyPicker
      projectId={current.id}
      open
      onOpenChange={(next) => { if (!next) onClose() }}
      library="fx"
      pair={pair}
      fit={EVERY_FIT}
      offerNew={false}
    />
  )
}

const EVERY_FIT = { families: null, emitters: null } as const
