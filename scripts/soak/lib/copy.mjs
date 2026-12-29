// Copies of a data folder for the harness's desks (go-latency plan P10). The source is only ever read:
// its database through SQLite's backup from a read-only connection, nothing else of it at all. Every
// change below is made to the copy.

import { existsSync, mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
// `node:sqlite` with `backup`: run the harness on Node 24, the repo's `.nvmrc`.
import { DatabaseSync, backup } from 'node:sqlite'

/** The password every copy's first admin is given; the copies are throwaway. */
export const SOAK_PASSWORD = 'soak-harness'
// bcrypt of SOAK_PASSWORD at cost 10 (`htpasswd -bnBC 10 "" soak-harness`).
const SOAK_PASSWORD_HASH = '$2y$10$GUje8V3WjPNj.0pmsJKfD.du9Gg2WC2YErd.lQ/r6bMWDPrCWz67a'

/**
 * Backs `sourceDb` up into a new data folder `dir` and makes it safe to run: every universe unicast to
 * loopback (one with no address broadcasts to the LAN), no sync remote and no auto-sync, OSC off until
 * the harness turns it on on loopback, and `project` the current project. Returns the admin's username.
 */
export async function copyDatabase(sourceDb, dir, { project }) {
  if (existsSync(dir)) throw new Error(`${dir} already exists`)
  mkdirSync(dir, { recursive: true })
  const source = new DatabaseSync(sourceDb, { readOnly: true })
  try {
    await backup(source, join(dir, 'lighting7.db'))
  } finally {
    source.close()
  }
  const db = new DatabaseSync(join(dir, 'lighting7.db'))
  try {
    const row = db.prepare("SELECT id FROM projects WHERE name = ? AND kind = 'SHOW'").get(project)
    if (!row) throw new Error(`No show named "${project}" in ${sourceDb}`)
    db.exec('BEGIN')
    db.prepare('UPDATE projects SET is_current = (id = ?)').run(row.id)
    // A venue version's universes take their address from the venue's id (RigScope.overrideProjectId).
    const universes = db.prepare(`
      SELECT uc.uuid AS uuid, COALESCE(vv.venue_project_id, uc.project_id) AS project
      FROM universe_configs uc LEFT JOIN venue_versions vv ON vv.snapshot_project_id = uc.project_id
    `).all()
    const upsert = db.prepare(`
      INSERT INTO machine_overrides (project_id, table_name, record_uuid, field_name, value_json)
      VALUES (?, 'universeConfigs', ?, 'address', '"127.0.0.1"')
      ON CONFLICT (project_id, table_name, record_uuid, field_name) DO UPDATE SET value_json = excluded.value_json
    `)
    for (const u of universes) upsert.run(u.project, u.uuid)
    db.exec("UPDATE universe_configs SET address = '127.0.0.1'")
    db.exec("UPDATE osc_settings SET enabled = 0, bind_address = '127.0.0.1'")
    db.exec('DELETE FROM osc_senders')
    db.exec('UPDATE sync_configs SET repo_url = NULL, repo_name = NULL, auto_sync_enabled = 0, last_synced_sha = NULL')
    const admin = db.prepare("SELECT id, username FROM users WHERE role = 'ADMIN' AND disabled = 0 ORDER BY id LIMIT 1").get()
    if (!admin) throw new Error(`${sourceDb} has no admin to sign in as`)
    db.prepare('UPDATE users SET password_hash = ? WHERE id = ?').run(SOAK_PASSWORD_HASH, admin.id)
    db.exec('DELETE FROM user_sessions')
    db.exec('COMMIT')
    return admin.username
  } finally {
    db.close()
  }
}

/** The ports and switches a copy's desk runs with, as its `local.conf`. */
export function writeLocalConf(dir, { httpPort, surfacePort, scriptCache }) {
  writeFileSync(join(dir, 'local.conf'), `# Written by scripts/soak: a throwaway copy for the soak harness.
ktor { deployment { host = "127.0.0.1", port = ${httpPort} } }
database { path = "" }
dmx { mock = false }
mcp { enabled = false }
cloud { enabled = false, baseUrl = "" }
sentry { enabled = false }
update { enabled = "false" }
sync { credentialStore = "file" }
scriptCache { path = "${scriptCache}" }
soak { surfacePort = ${surfacePort}, localSyncRepos = true }
`)
}

/** A fresh copy of a prepared folder's database at `to`, through the backup API, so a WAL the desk left is included. */
export async function copyPrepared(from, to) {
  if (existsSync(to)) rmSync(to, { recursive: true })
  mkdirSync(to, { recursive: true })
  const source = new DatabaseSync(join(from, 'lighting7.db'), { readOnly: true })
  try {
    await backup(source, join(to, 'lighting7.db'))
  } finally {
    source.close()
  }
}
