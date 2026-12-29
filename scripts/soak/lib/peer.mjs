// Another desk, as the sync scenarios need one: a clone of a synced project's repo that commits a change
// as a desk writes it and pushes. git runs in its own process and is never waited on synchronously, so
// what the harness times beside it is not held up.

import { execFile } from 'node:child_process'
import { existsSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { promisify } from 'node:util'

const run = promisify(execFile)

/** The harness's own git, which none of the user's configuration (signing, hooks) reaches. */
export const git = (...args) => run('git', args, { env: { ...process.env, GIT_CONFIG_GLOBAL: '/dev/null', GIT_CONFIG_NOSYSTEM: '1' }, maxBuffer: 2 ** 26 })

const PUSH_TRIES = 5

/**
 * A record's canonical JSON with its top-level `notes` set. The rest keeps its bytes, since the desk
 * compares what it stored with them: a number parsed and written again could change (`1.0`).
 */
export function withNotes(json, notes) {
  const line = `  "notes": ${JSON.stringify(notes)}`
  if (/^ {2}"notes": /m.test(json)) return json.replace(/^ {2}"notes": "(?:[^"\\]|\\.)*"/m, () => line)
  // Keys are sorted, so it goes before the first top-level key that sorts after it.
  const after = [...json.matchAll(/^ {2}"([^"]+)": /gm)].find((m) => m[1] > 'notes')
  if (after) return `${json.slice(0, after.index)}${line},\n${json.slice(after.index)}`
  return json.replace(/\n\}\s*$/, () => `,\n${line}\n}\n`)
}

export class Peer {
  static async clone(bare, dir) {
    await git('clone', '-q', bare, dir)
    return new Peer(dir)
  }

  constructor(dir) {
    this.dir = dir
  }

  /** Commits what `edit` does to the remote's tip and pushes it, again from the new tip if the desk pushed first. */
  async #push(message, edit, refs = async () => ['main']) {
    for (let tries = 1; ; tries++) {
      await git('-C', this.dir, 'fetch', '-q', '--tags', '--force', 'origin')
      await git('-C', this.dir, 'reset', '-q', '--hard', 'origin/main')
      const edited = await edit()
      await git('-C', this.dir, 'add', '-A')
      await git('-C', this.dir, '-c', 'user.name=Soak harness', '-c', 'user.email=soak@localhost', 'commit', '-q', '-m', message)
      try {
        await git('-C', this.dir, 'push', '-q', '--atomic', 'origin', ...(await refs(edited)))
        return edited
      } catch (e) {
        if (tries === PUSH_TRIES) throw e
      }
    }
  }

  /** New notes on each cue of `uuids`. */
  async changeCues(uuids) {
    await this.#push('Soak harness change', () => {
      for (const uuid of uuids) {
        const file = join(this.dir, 'cues', `${uuid}.json`)
        if (!existsSync(file)) throw new Error(`The synced tree has no cue ${uuid}`)
        writeFileSync(file, withNotes(readFileSync(file, 'utf8'), `soak ${Date.now()}`))
      }
    })
  }

  /** A venue's next version, with nothing changed in it but its number and note; the number. */
  async publishVersion() {
    return this.#push(
      'Soak harness version',
      () => {
        const file = join(this.dir, 'venueVersion.json')
        const { number } = JSON.parse(readFileSync(file, 'utf8'))
        const next = { note: 'Soak harness version', number: number + 1, publishedAt: new Date().toISOString() }
        writeFileSync(file, `${JSON.stringify(next, null, 2)}\n`)
        return next.number
      },
      async (number) => {
        await git('-C', this.dir, '-c', 'user.name=Soak harness', '-c', 'user.email=soak@localhost', 'tag', '-f', '-a', `v${number}`, '-m', `v${number}`)
        return ['main', `refs/tags/v${number}`]
      },
    )
  }
}
