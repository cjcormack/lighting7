import { useEffect, useRef } from 'react'
import { CollapsiblePanel } from './CollapsiblePanel'
import { RunningStrip, revealRunningCard } from './busking/RunningStrip'
import { spendRunningReveal, useRunningRevealRequest } from '@/lib/runningPanel'
import { useCurrentProjectQuery } from '@/store/projects'

/**
 * The **Running** strip as an overview panel, on every view. `Layout` keeps it shut while the busk
 * view draws a Running bank, which shows the same cards, and opens it when a cue pad's *in Chase A*
 * line has nowhere on its page to show the stack: this body then scrolls to the card once it is
 * drawn.
 */
export function RunningOverviewPanel({ isVisible }: { isVisible: boolean }) {
  return (
    <CollapsiblePanel isVisible={isVisible}>
      <RunningOverviewPanelBody />
    </CollapsiblePanel>
  )
}

/** Below the collapse boundary, so a shut panel holds no stack-list subscription or fade loops. */
function RunningOverviewPanelBody() {
  const { data: project } = useCurrentProjectQuery()
  const rootRef = useRef<HTMLDivElement>(null)
  const reveal = useRunningRevealRequest()
  useEffect(() => {
    const root = rootRef.current
    if (reveal == null || root == null) return
    const answer = () => {
      if (!revealRunningCard(root, reveal.stackId)) return false
      spendRunningReveal(reveal)
      return true
    }
    if (answer()) return
    // The cards may not be drawn yet: the stack list loading, or the panel still opening.
    const observer = new MutationObserver(() => {
      if (answer()) observer.disconnect()
    })
    observer.observe(root, { childList: true, subtree: true })
    return () => observer.disconnect()
  }, [reveal])
  return (
    <div ref={rootRef} className="border-b bg-background px-4 py-3">
      {project != null && (
        <RunningStrip
          projectId={project.id}
          whenEmpty={<p className="text-xs text-muted-foreground">Nothing running.</p>}
        />
      )}
    </div>
  )
}
