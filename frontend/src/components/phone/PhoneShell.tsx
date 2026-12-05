import type { ReactNode } from 'react'
import { ChevronLeft, Menu } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { KeepAwakeContext, useKeepAwake } from '@/hooks/useKeepAwake'
import { isRemoteMode } from '@/lib/remoteMode'
import { cn } from '@/lib/utils'
import { useIsDeskConnected, useReconnectMutation } from '@/store/status'
import { useViewedProject } from '@/ProjectSwitcher'
import { RigSafetyImmersiveChip } from '../rigSafety/RigSafetyBanner'
import { VenueHeldChip } from '../venue/VenueHeldChip'
import { CheckChip } from '../check/CheckChip'
import { useOpenMobileDrawer } from '../mobileDrawerContext'
import { usePhoneHomeLink } from './phoneChromeContext'
import { PhoneHomeButton } from './PhoneHomeButton'

/**
 * The frame every phone view mounts in. `Layout` draws no chrome
 * around a phone route, so this is the whole screen: the lost-desk strip while the socket is not
 * open, a header with *‹ Home* (the drawer's button on Phone home itself), a body that is the one
 * scroller, and a view's own footer under it. The header carries *Blind · venue* and the
 * end-of-night chip, since the banners that say so are not drawn. The safe areas pad all four sides, so nothing sits
 * under the notch or the home bar. On a desk monitor it is a centred column.
 *
 * It holds the screen awake while mounted and hands the outcome down through `KeepAwakeContext`.
 */
export function PhoneShell({
  title,
  leading = 'home',
  back,
  action,
  connectionLabel = false,
  footer,
  lostLine,
  checkChip = true,
  children,
}: {
  title: ReactNode
  /** `menu` on Phone home, which keeps the drawer; `home` on every view it opens. */
  leading?: 'home' | 'menu'
  /** A view within a view (Check's list): *‹ label* in place of *‹ Home*, going back to the view. */
  back?: { label: string; onClick: () => void }
  /** A view's own action at the header's right, before the chips. */
  action?: ReactNode
  /** The connection's word beside its dot, as Phone home draws it. */
  connectionLabel?: boolean
  footer?: ReactNode
  /** What the lost-desk strip adds about what is still up: Check's fixture. */
  lostLine?: string | null
  /** The Check chip, which every view but Check draws. */
  checkChip?: boolean
  children: ReactNode
}) {
  const keepAwake = useKeepAwake()
  const connected = useIsDeskConnected()
  const home = usePhoneHomeLink()
  const openDrawer = useOpenMobileDrawer()
  const viewedProject = useViewedProject()

  return (
    <KeepAwakeContext.Provider value={keepAwake}>
      <div
        data-phone-shell=""
        data-desk-lost={connected ? undefined : ''}
        className={cn(
          'mx-auto flex min-h-0 w-full max-w-md flex-1 flex-col bg-background',
          'pt-[env(safe-area-inset-top)] pr-[env(safe-area-inset-right)] pb-[env(safe-area-inset-bottom)] pl-[env(safe-area-inset-left)]',
        )}
      >
        {!connected && <LostStrip line={lostLine} />}
        <header className="flex h-12 shrink-0 items-center gap-2 border-b px-3">
          {back != null ? (
            <Button variant="ghost" size="sm" className="-ml-2 shrink-0 gap-0.5 px-2" onClick={back.onClick}>
              <ChevronLeft className="size-4" />
              {back.label}
            </Button>
          ) : leading === 'menu' ? (
            openDrawer != null && (
              <Button variant="ghost" size="icon-sm" className="-ml-1 shrink-0" onClick={openDrawer} aria-label="Open navigation">
                <Menu className="size-5" />
              </Button>
            )
          ) : (
            home != null && <PhoneHomeButton to={home} />
          )}
          <div className="min-w-0 flex-1 truncate text-sm font-semibold">{title}</div>
          {action}
          {checkChip && <CheckChip className="h-6" />}
          {viewedProject != null && <VenueHeldChip projectId={viewedProject.id} />}
          <RigSafetyImmersiveChip />
          <ConnectionDot connected={connected} label={connectionLabel} />
        </header>
        <div className="min-h-0 flex-1 overflow-y-auto overscroll-contain">{children}</div>
        {footer != null && <div className="shrink-0 border-t">{footer}</div>}
      </div>
    </KeepAwakeContext.Provider>
  )
}

/** The connection is a strip, not a chip. The socket retries by itself; *Retry now* skips the wait. */
function LostStrip({ line }: { line?: string | null }) {
  const [reconnect] = useReconnectMutation()
  return (
    <div
      role="alert"
      data-lost-strip=""
      className="flex shrink-0 items-center gap-2 bg-destructive px-3 py-1.5 text-sm font-semibold text-white"
    >
      <span className="min-w-0 flex-1">
        Lost the desk.{line != null && ` ${line}`} Retrying…
      </span>
      <Button
        variant="outline"
        size="sm"
        className="h-7 border-white/60 bg-transparent text-white hover:bg-white/15 hover:text-white"
        onClick={() => reconnect()}
      >
        Retry now
      </Button>
    </div>
  )
}

function ConnectionDot({ connected, label }: { connected: boolean; label: boolean }) {
  const remote = isRemoteMode()
  const word = !connected ? 'Lost' : remote ? 'Remote' : 'Connected'
  return (
    <span className="flex shrink-0 items-center gap-1.5 text-xs text-muted-foreground" data-connection={connected ? 'open' : 'lost'}>
      <span aria-hidden className={cn('size-2 rounded-full', connected ? 'bg-green-500' : 'bg-destructive')} />
      {label ? <span>{word}</span> : <span className="sr-only">{word}</span>}
    </span>
  )
}
