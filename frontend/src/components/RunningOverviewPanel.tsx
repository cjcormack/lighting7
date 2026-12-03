import { CollapsiblePanel } from './CollapsiblePanel'
import { RunningStrip } from './busking/RunningStrip'
import { useCurrentProjectQuery } from '@/store/projects'

/**
 * The busk view's **Running** strip as an overview panel, for the views with no pads. `Layout` keeps
 * it shut on the busk view, which draws the strip itself.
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
  return (
    <div className="border-b bg-background px-4 py-3">
      {project != null && (
        <RunningStrip
          projectId={project.id}
          whenEmpty={<p className="text-xs text-muted-foreground">Nothing running.</p>}
        />
      )}
    </div>
  )
}
