import { Navigate, useParams } from 'react-router'
import { Loader2 } from 'lucide-react'
import { useDeskName } from '@/components/appBar/DeskName'
import { PhoneShell } from '@/components/phone/PhoneShell'
import { PhoneHomeFoot, PhoneTiles, RigCard } from '@/components/phone/PhoneHomeParts'
import { phoneHomePath } from '@/lib/phoneViews'
import { useCurrentProjectQuery, useProjectListQuery } from '@/store/projects'

/**
 * `/projects/:id/phone`, Phone home: where a phone lands. The desk's
 * name and the connection, the show on the rig with its status, then a tile per view and *Full
 * desk*. It keeps the drawer, and it does not need the project on the rig: off it, the tiles of the
 * views that do are muted.
 */
export function PhoneHome() {
  const { projectId } = useParams<{ projectId: string }>()
  const id = Number(projectId)
  const deskName = useDeskName()
  const { data: projects, isError } = useProjectListQuery()
  const project = projects?.find((p) => p.id === id)
  const current = projects?.find((p) => p.isCurrent) ?? null

  return (
    <PhoneShell title={deskName} leading="menu" connectionLabel>
      <div className="flex min-h-full flex-col gap-3 p-3" data-phone-home="">
        {projects == null ? (
          isError ? (
            <p className="py-8 text-center text-sm text-destructive">Couldn&rsquo;t load the projects</p>
          ) : (
            <div className="flex justify-center py-8">
              <Loader2 className="size-6 animate-spin text-muted-foreground" />
            </div>
          )
        ) : project == null ? (
          <p className="py-8 text-center text-sm text-destructive">Project not found</p>
        ) : (
          <>
            <RigCard current={current} />
            {!project.isCurrent && (
              <p className="text-sm text-muted-foreground" data-phone-off-rig="">
                {project.name} isn&rsquo;t on the rig.
              </p>
            )}
            <PhoneTiles project={project} />
          </>
        )}
        <PhoneHomeFoot />
      </div>
    </PhoneShell>
  )
}

/** Bare `/phone`: the Phone home of the project on the rig, else the projects list. */
export function PhoneRedirect() {
  const { data: current, isLoading } = useCurrentProjectQuery()
  if (isLoading) {
    return (
      <div className="flex h-64 items-center justify-center">
        <Loader2 className="size-8 animate-spin text-muted-foreground" />
      </div>
    )
  }
  return <Navigate to={current ? phoneHomePath(current.id) : '/projects'} replace />
}
