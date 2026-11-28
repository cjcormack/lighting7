import { useCallback } from 'react'
import { useLocation, useNavigate } from 'react-router'
import { toast } from 'sonner'
import type { CueTarget } from '@/api/cuesApi'
import { VIEW_OPTION_FX_PICKED, VIEW_OPTION_FX_VIEW, setFxTabView, setPickedFx } from '@/lib/fxEditorView'
import { VIEW_OPTION_PROGRAMMER_TABLE } from '@/lib/programmerTables'
import { replaceDeskSelectionTargets } from '@/store/selection'
import { programmerElsewhereNow, setWindowViewOptions } from '@/store/windows'

/** Sonner id for the stay-put toast, so a second press replaces it rather than stacking one. */
export const FX_EDITOR_ELSEWHERE_TOAST_ID = 'fx-editor-elsewhere'

/**
 * **Open in FX editor** ⤢ (FX editor plan §4.6; programmer-toolbar plan D9): the programmer's FX
 * tab on *Selection*, with [fxId] picked when one is named. Who selects the heads is the caller's —
 * the fixture sheet's tray selects its target first; row C's FX picker has the selection already.
 * From the programmer itself the address is replaced, as a tab press replaces it.
 *
 * With another window of this user on this project's programmer (timeline-rig plan D1), this window
 * stays put: [targets] go to the desk selection (D3), that window is asked to show its FX table on
 * *Selection* with [fxId] picked, and a toast names it with *Open here*.
 */
export function useOpenInFxEditor(): (projectId: number, fxId?: number | null, targets?: readonly CueTarget[]) => void {
  const navigate = useNavigate()
  const { pathname } = useLocation()
  return useCallback(
    (projectId: number, fxId: number | null = null, targets: readonly CueTarget[] = []) => {
      if (fxId != null) setPickedFx(fxId)
      setFxTabView('selection')
      const programmer = `/projects/${projectId}/programmer`
      const open = () => navigate(`${programmer}?table=fx`, { replace: pathname === programmer })
      const elsewhere = programmerElsewhereNow(projectId)
      if (elsewhere == null) {
        open()
        return
      }
      if (targets.length > 0) replaceDeskSelectionTargets(targets)
      setWindowViewOptions(elsewhere.id, elsewhere.view, {
        [VIEW_OPTION_PROGRAMMER_TABLE]: 'fx',
        [VIEW_OPTION_FX_VIEW]: 'selection',
        ...(fxId == null ? {} : { [VIEW_OPTION_FX_PICKED]: String(fxId) }),
      })
      toast(`FX editor open on ${elsewhere.name}`, {
        id: FX_EDITOR_ELSEWHERE_TOAST_ID,
        action: { label: 'Open here', onClick: open },
      })
    },
    [navigate, pathname],
  )
}
