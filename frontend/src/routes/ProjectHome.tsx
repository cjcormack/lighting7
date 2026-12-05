import { Navigate, useNavigate, useParams } from 'react-router'
import { Loader2, XCircle } from 'lucide-react'
import { Alert, AlertDescription } from '@/components/ui/alert'
import { Button } from '@/components/ui/button'
import { Breadcrumbs } from '@/components/Breadcrumbs'
import { useProjectActions } from '@/components/projectActions/ProjectActions'
import { LiveRow, Sections, StatusRow, SyncRow } from '@/components/projectHome/HomeParts'
import { ProjectHomeHeader } from '@/components/projectHome/ProjectHomeHeader'
import { VenueShows, VenueStatus } from '@/components/projectHome/VenueHome'
import { BEHIND_ICON_CLASS, BEHIND_TONE_CLASS, VenueBehindActions } from '@/components/venue/VenueBehindBanner'
import type { ProjectDetail } from '@/api/projectApi'
import type { ProjectAction } from '@/lib/projectActions'
import { usePhone } from '@/hooks/usePhone'
import { phoneHomePath } from '@/lib/phoneViews'
import { venueLineOf } from '@/lib/projectHome'
import { cn } from '@/lib/utils'
import { useIsNavAdmin } from '@/navigation'
import { useCurrentProjectQuery, useProjectQuery } from '@/store/projects'
import { useVenueHold } from '@/store/venueHold'

/**
 * `/projects/:id`, a project's home (navigation plan D2, §5.1, §5.2), under one header and ⋮. A
 * show's leads with its status — on the rig or *Make current*, its venue, its sync, what is live; a
 * venue's with its version, its draft and its sync, then the shows on it. Both then draw the
 * registry's sections as cards.
 */
export default function ProjectHome() {
  const { projectId } = useParams<{ projectId: string }>()
  const navigate = useNavigate()
  const { data: project, isLoading, error } = useProjectQuery(Number(projectId), { skip: !projectId })
  const { actions, dialogs } = useProjectActions(project, 'home', { onDeleted: () => navigate('/projects') })

  if (!projectId) return <Navigate to="/projects" replace />

  if (isLoading) {
    return (
      <div className="flex h-64 items-center justify-center">
        <Loader2 className="size-8 animate-spin text-muted-foreground" />
      </div>
    )
  }

  if (error || !project) {
    return (
      <div className="p-4">
        <Alert variant="destructive">
          <XCircle className="size-4" />
          <AlertDescription>Failed to load project</AlertDescription>
        </Alert>
      </div>
    )
  }

  return (
    <div className="space-y-6 p-4" data-project-home={project.kind === 'VENUE' ? 'venue' : 'show'}>
      <Breadcrumbs projectName={project.name} />
      <ProjectHomeHeader project={project} actions={actions} />
      {project.kind === 'VENUE' ? (
        <>
          <VenueStatus project={project} actions={actions} />
          <VenueShows venueId={project.id} />
        </>
      ) : (
        <StatusBlock project={project} attach={actions.find((a) => a.id === 'attach' && a.visible)} />
      )}
      <Sections project={project} />
      {dialogs}
    </div>
  )
}

/** One line per fact: Venue, Sync (an admin's) and, on the rig, Live. */
function StatusBlock({ project, attach }: { project: ProjectDetail; attach?: ProjectAction }) {
  const isAdmin = useIsNavAdmin()
  return (
    <dl className="divide-y rounded-lg border bg-card text-sm" data-project-status="">
      <VenueRow project={project} attach={attach} />
      {isAdmin && <SyncRow projectId={project.id} />}
      {project.isCurrent && <LiveRow projectId={project.id} />}
    </dl>
  )
}

/** A standalone show's line runs *Attach to venue…*, the same action the ⋮ carries. */
function VenueRow({ project, attach }: { project: ProjectDetail; attach?: ProjectAction }) {
  const navigate = useNavigate()
  const hold = useVenueHold()
  const line = venueLineOf(project, hold)
  if (line == null) {
    return (
      <StatusRow
        label="Venue"
        fact="venue"
        actions={
          attach && (
            <>
              <Button variant="outline" size="sm" className="h-7" disabled={!attach.enabled} onClick={attach.run}>
                {attach.label}
              </Button>
              {!attach.enabled && attach.reason && <span className="text-xs text-muted-foreground">{attach.reason}</span>}
            </>
          )
        }
      >
        <span className="text-muted-foreground">No venue</span>
      </StatusRow>
    )
  }
  const venueId = project.venue?.id
  return (
    <StatusRow
      label="Venue"
      fact="venue"
      className={cn(line.tone !== 'neutral' && BEHIND_TONE_CLASS[line.tone])}
      actions={
        <>
          {line.banner && <VenueBehindActions projectId={project.id} showName={project.name} banner={line.banner} />}
          {venueId != null && (
            <Button variant="outline" size="sm" className="h-7" onClick={() => navigate(`/projects/${venueId}`)}>
              Open venue
            </Button>
          )}
        </>
      }
    >
      <span className={cn('font-medium', line.tone !== 'neutral' && BEHIND_ICON_CLASS[line.tone])} data-venue-line={line.tone}>
        {line.text}
      </span>
    </StatusRow>
  )
}

/** `/`: the project on the rig's home — its Phone home on a phone — else the projects list. */
export function ProjectHomeRedirect() {
  const { data: currentProject, isLoading } = useCurrentProjectQuery()
  const phone = usePhone()
  if (isLoading) {
    return (
      <div className="flex h-64 items-center justify-center">
        <Loader2 className="size-8 animate-spin text-muted-foreground" />
      </div>
    )
  }
  if (currentProject) {
    return <Navigate to={phone ? phoneHomePath(currentProject.id) : `/projects/${currentProject.id}`} replace />
  }
  return <Navigate to="/projects" replace />
}
