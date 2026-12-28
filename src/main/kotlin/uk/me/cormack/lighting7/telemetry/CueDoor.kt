package uk.me.cormack.lighting7.telemetry

import uk.me.cormack.lighting7.history.HistorySource
import uk.me.cormack.lighting7.history.WriteOrigin

/**
 * Which door a GO came through, as its `cue.go` span's [TAG]: `surface`, `osc`, `mcp` (a Claude grant
 * through the cloud), `web` (a REST call, signed in or not, or a local MCP call on an account's session),
 * or `desk` for one nobody pressed (a follow, a reload's re-GO). Read from the
 * write origin the door set, so a `cue.go` standing alone, its press or message sampled out, still says.
 */
object CueDoor {
    const val TAG = "cue.door"

    fun of(origin: WriteOrigin?): String {
        if (origin == null || origin.kind != WriteOrigin.Kind.TRACKED) return "desk"
        return when (origin.source.kind) {
            HistorySource.Kind.SURFACE -> "surface"
            HistorySource.Kind.OSC -> "osc"
            HistorySource.Kind.MCP -> "mcp"
            HistorySource.Kind.ACCOUNT, HistorySource.Kind.DESK -> "web"
        }
    }
}
