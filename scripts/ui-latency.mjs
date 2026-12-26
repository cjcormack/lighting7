#!/usr/bin/env node
// Measures how long the frontend takes to show an edit, and what it makes the desk send, against a
// running desk (docs/testing-engineering.md §"Measuring the UI").
//
//   node scripts/ui-latency.mjs [--url http://localhost:8413] [--user admin] [--password lighting7-dev]
//                               [--project <name>] [--stack <name>] [--dist <dir>] [--json]
//
// `--dist` draws a build from disk over that desk's API, so two builds are compared on one desk; without
// it the desk's own is used. `--project` and `--stack` default to the live project and its longest stack.
//
// It edits the show and fires cues, so never point it at a desk that drives a rig: it toggles one
// Timeline cell and renames one cue, one palette and one fixture an even number of times, then runs the show for two GOs, which
// its run log may keep. It refuses while the show is running, and leaves the cues as it found them.
// Needs `playwright`.

import { existsSync, readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { extname, join, resolve } from 'node:path'
import { parseArgs } from 'node:util'

const { chromium } = createRequire(import.meta.url)('playwright')

const { values: args } = parseArgs({
  options: {
    url: { type: 'string', default: 'http://localhost:8413' },
    user: { type: 'string', default: 'admin' },
    password: { type: 'string', default: 'lighting7-dev' },
    project: { type: 'string' },
    stack: { type: 'string' },
    dist: { type: 'string' },
    json: { type: 'boolean', default: false },
  },
})

const TOGGLES = 8
const RENAMES = 6
const SELECTIONS = 8
const EDITS = 20
/** Long enough for everything an edit sets off to have been asked for and answered. */
const SETTLE_MS = 2500

const TYPES = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.json': 'application/json', '.woff2': 'font/woff2', '.png': 'image/png', '.webmanifest': 'application/manifest+json' }

const pause = (ms) => new Promise((done) => setTimeout(done, ms))
const sorted = (xs) => [...xs].sort((a, b) => a - b)
const median = (xs) => {
  const s = sorted(xs)
  const mid = s.length >> 1
  return Math.round(s.length % 2 ? s[mid] : (s[mid - 1] + s[mid]) / 2)
}
const range = (xs) => `${median(xs)} ms (${Math.round(Math.min(...xs))} to ${Math.round(Math.max(...xs))})`

const browser = await chromium.launch()
const results = []
const report = (measure, value) => {
  results.push({ measure, value })
  if (!args.json) console.log(`${measure}: ${value}`)
}

try {
  const context = await browser.newContext({ viewport: { width: 1600, height: 1000 } })
  if (args.dist) await serveFrom(context, resolve(args.dist))

  const api = async (method, path, data) => {
    const answer = await context.request.fetch(`${args.url}/api/rest${path}`, { method, data })
    if (!answer.ok()) throw new Error(`${method} ${path}: ${answer.status()} ${await answer.text()}`)
    const text = await answer.text()
    return text ? JSON.parse(text) : null
  }
  await api('POST', '/auth/login', { username: args.user, password: args.password })

  const projects = await api('GET', '/projects')
  const project = args.project ? projects.find((p) => p.name === args.project) : projects.find((p) => p.isCurrent)
  if (!project?.isCurrent) throw new Error('No such project, or it is not the live one')
  const at = `/projects/${project.id}`
  if ((await api('GET', `${at}/show`)).activeStackId != null) throw new Error('The show is running: stop it first')
  const stacks = (await api('GET', `${at}/cue-stacks`)).filter((s) => s.type === 'STACK')
  const stack = args.stack ? stacks.find((s) => s.name === args.stack) : stacks.reduce((a, b) => (b.cues.length > a.cues.length ? b : a))
  if (!stack) throw new Error('No such stack')
  const show = `${args.url}/projects/${project.id}/show/stacks/${stack.id}`
  if (!args.json) console.log(`${project.name}, ${stack.name}, ${stack.cues.length} entries${args.dist ? `, ${args.dist}` : ''}\n`)

  // The Show view: what it loads.
  const page = await context.newPage()
  const traffic = await trafficOf(page)
  await page.goto(show)
  await pause(SETTLE_MS * 2)
  if (!traffic.connected()) throw new Error('The page never heard from the desk over its WebSocket')
  report('Opening the Show view reads the full cue list', traffic.requests().some((r) => r.endsWith(`${at}/cues`)) ? 'yes' : 'no')

  // The Timeline: selecting a cell, and toggling it.
  await page.goto(`${show}/timeline`)
  await page.waitForSelector('[data-timeline-cell]')
  await pause(SETTLE_MS)
  const cell = await emptyCell(page)
  await cell.click()
  await pause(SETTLE_MS)
  const toggle = () =>
    timed(page, cell, (el) => el.querySelector('[data-timeline-cell]')?.getAttribute('data-timeline-cell') ?? null)

  traffic.clear()
  await toggle()
  await pause(SETTLE_MS)
  const perToggle = traffic.requests()
  await toggle()
  await pause(SETTLE_MS)
  report('Timeline click to drawn, median', range(await repeat(TOGGLES, toggle)))
  const cdp = await context.newCDPSession(page)
  await cdp.send('Emulation.setCPUThrottlingRate', { rate: 4 })
  report('The same, browser slowed four times', range(await repeat(TOGGLES, toggle)))
  await cdp.send('Emulation.setCPUThrottlingRate', { rate: 1 })
  report('Requests per toggle', `${perToggle.length}: ${perToggle.join(', ')}`)

  report('A hung save to a warning', await hungSave(context, page, cell, stack))
  await pause(SETTLE_MS)
  await toggle()
  await pause(SETTLE_MS)

  await cdp.send('Performance.enable')
  const scriptMs = async () => (await cdp.send('Performance.getMetrics')).metrics.find((m) => m.name === 'ScriptDuration').value * 1000
  const others = await emptyCells(page, SELECTIONS)
  const selecting = []
  for (const other of others) {
    const before = await scriptMs()
    await other.click()
    await pause(400)
    selecting.push((await scriptMs()) - before)
  }
  report(`Script to select one Timeline cell, ${await page.locator('[data-timeline-cell]').count()} mounted`, range(selecting))

  // The desk: one batch as a dry run and for real, on and off again.
  const column = await cell.getAttribute('data-cell')
  const cue = await cueOfRow(cell, stack)
  const [, source, target] = /^palette:(\d+):(.+)$/.exec(column)
  const on = { op: 'layerOn', cueId: cue.id, source: { kind: 'PALETTE', id: Number(source) }, target: targetOf(target) }
  const off = { ...on, op: 'layerOff' }
  const editMs = async (ops, dryRun) => {
    const started = performance.now()
    await api('POST', `${at}/cue-stacks/${stack.id}/timeline/edit`, dryRun ? { ops, dryRun } : { ops })
    return performance.now() - started
  }
  // No page open, whose re-reads would queue with the edits.
  await page.goto('about:blank')
  const dry = []
  const real = []
  for (let i = 0; i < EDITS; i++) dry.push(await editMs([on], true))
  for (let i = 0; i < EDITS; i++) real.push(await editMs([i % 2 ? off : on], false))
  report('One edit as a dry run, and for real (p50)', `${median(dry)} ms, ${median(real)} ms`)

  // The cue table: a rename here, and what it makes another Show window read.
  await page.goto(`${show}/table`)
  const name = page.locator(`[data-row-id="entry:${cue.entryId}"] [data-cell="name"]`)
  await name.waitFor()
  const other = await context.newPage()
  const otherTraffic = await trafficOf(other)
  await other.goto(show)
  await pause(SETTLE_MS * 2)
  const names = ['Timed rename', cue.name]
  const renames = []
  let perRename = null
  let reloaded = null
  try {
    for (let i = 0; i < RENAMES; i++) {
      const counting = () => {
        traffic.clear()
        otherTraffic.clear()
      }
      renames.push(await rename(page, name, names[i % 2], counting))
      await pause(SETTLE_MS)
      perRename ??= traffic.requests()
      reloaded ??= { bytes: otherTraffic.bytes(), requests: otherTraffic.requests() }
    }
  } finally {
    await api('PATCH', `${at}/cues/${cue.id}`, { name: cue.name })
  }
  report('Cue table: Enter to the new name drawn', range(renames))
  report('Requests per cue-table edit', `${perRename.length}: ${perRename.join(', ')}`)
  report('Another Show window reloads, per cue edit', `${(reloaded.bytes / 1e6).toFixed(2)} MB: ${reloaded.requests.join(', ')}`)
  await other.close()

  // The library and the patch: a rename in each sheet.
  for (const [title, path, row, name] of [
    ['Palette sheet', 'palettes', 'pal', 'name'],
    ['Patch sheet', 'patches', 'patch', 'displayName'],
  ]) {
    await page.goto(`${args.url}/projects/${project.id}/${path}`)
    await page.locator(`[data-row-id^="${row}:"]`).first().waitFor()
    await pause(SETTLE_MS)
    // The first row that is the show's own, scrolled to: a venue fixture's name put back would stay the show's.
    const own = new Map((await api('GET', `${at}/${path}`)).filter((r) => r.owner !== 'VENUE').map((r) => [`${row}:${r.id}`, r[name]]))
    const drawn = () => page.locator(`[data-row-id^="${row}:"]`).evaluateAll((els) => els.map((el) => el.getAttribute('data-row-id')))
    let id
    for (let i = 0; i < 40 && id == null; i++) {
      id = (await drawn()).find((each) => own.has(each))
      if (id != null) break
      await page.mouse.move(800, 600)
      await page.mouse.wheel(0, 500)
      await pause(200)
    }
    if (id == null) {
      report(title, "none of the show's own")
      continue
    }
    const was = own.get(id)
    const cell = page.locator(`[data-row-id="${id}"] [data-first-column]`)
    const times = []
    let requests = null
    try {
      for (let i = 0; i < RENAMES; i++) {
        const opening = () => cell.getByText(i % 2 ? 'Timed rename' : was, { exact: true }).dblclick()
        times.push(await rename(page, cell, ['Timed rename', was][i % 2], () => traffic.clear(), opening))
        await pause(SETTLE_MS)
        requests ??= traffic.requests()
      }
    } finally {
      await api('PUT', `${at}/${path}/${id.split(':')[1]}`, { [name]: was })
    }
    report(`${title}: Enter to the new name drawn`, range(times))
    report(`Requests per ${title.toLowerCase()} edit`, `${requests.length}: ${requests.join(', ')}`)
  }

  // A GO, pressed on the running show: within the stack, and off its end into the next one.
  await page.goto(show)
  await pause(SETTLE_MS * 2)
  try {
    const go = async (entry) => {
      await api('POST', `${at}/show/go-to`, { stackId: stack.id, entryId: entry.entryId })
      await pause(SETTLE_MS)
      traffic.clear()
      await page.getByRole('button', { name: 'GO', exact: true }).click()
      await pause(SETTLE_MS)
      return `${traffic.requests().length}: ${traffic.requests().join(', ')}`
    }
    const cues = stack.cues.filter((c) => c.cueType !== 'MARKER')
    report('Requests per GO', await go(cues[0]))
    report('Requests per GO into the next stack', await go(cues.at(-1)))
  } finally {
    await api('POST', `${at}/show/deactivate`)
  }
  if (args.json) console.log(JSON.stringify(results, null, 2))
} finally {
  await browser.close()
}

/** Serves everything but the API from [dist], as the desk does its own build: an unknown path is the app. */
async function serveFrom(context, dist) {
  // The desk's WebSocket is on the local network, which a page not loaded from it must be allowed.
  await context.grantPermissions(['local-network-access'])
  await context.route(
    (url) => url.origin === new URL(args.url).origin && !url.pathname.startsWith('/api'),
    (route) => {
      const path = join(dist, new URL(route.request().url()).pathname)
      const file = extname(path) && existsSync(path) ? path : join(dist, 'index.html')
      return route.fulfill({ body: readFileSync(file), contentType: TYPES[extname(file)] ?? 'application/octet-stream' })
    },
  )
}

/** The REST requests a page makes, as `METHOD path`, and the bytes of their bodies once decoded. */
async function trafficOf(page) {
  let requests = []
  let bytes = 0
  const rest = (url) => (url.includes('/api/rest/') ? new URL(url).pathname.slice('/api/rest'.length) : null)
  const client = await page.context().newCDPSession(page)
  await client.send('Network.enable')
  const ours = new Set()
  let connected = false
  client.on('Network.webSocketFrameReceived', () => {
    connected = true
  })
  client.on('Network.requestWillBeSent', ({ requestId, request }) => {
    const path = rest(request.url)
    if (path == null) return
    ours.add(requestId)
    requests.push(`${request.method} ${path}`)
  })
  client.on('Network.dataReceived', ({ requestId, dataLength }) => {
    if (ours.has(requestId)) bytes += dataLength
  })
  return {
    connected: () => connected,
    requests: () => [...requests],
    bytes: () => bytes,
    clear: () => {
      requests = []
      bytes = 0
    },
  }
}

async function repeat(times, run) {
  const out = []
  for (let i = 0; i < times; i++) {
    out.push(await run())
    await pause(SETTLE_MS / 2)
  }
  return out
}

/** Empty palette cells on screen, one a row. */
async function emptyCells(page, count) {
  const cells = await page.evaluate((count) => {
    const found = []
    const middle = window.innerHeight / 2
    const rows = [...document.querySelectorAll('[data-row-id^="entry:"]')]
      .map((row) => ({ row, y: row.getBoundingClientRect().y }))
      .sort((a, b) => Math.abs(a.y - middle) - Math.abs(b.y - middle))
    for (const { row } of rows) {
      const cell = [...row.querySelectorAll('[data-cell^="palette:"]')].find((el) => {
        if (el.querySelector('[data-timeline-cell="empty"]') == null) return false
        const box = el.getBoundingClientRect()
        const at = document.elementFromPoint(box.x + box.width / 2, box.y + box.height / 2)
        return at != null && el.contains(at)
      })
      if (cell) found.push([row.getAttribute('data-row-id'), cell.getAttribute('data-cell')])
      if (found.length === count) break
    }
    return found
  }, count)
  if (cells.length === 0) throw new Error('No empty palette cell on screen in the Timeline')
  return cells.map(([row, col]) => page.locator(`[data-row-id="${row}"] [data-cell="${col}"]`))
}

async function emptyCell(page) {
  return (await emptyCells(page, 1))[0]
}

/** Clicks [cell] and answers the ms from the click's own time to the paint after [read] answers something else. */
async function timed(page, cell, read) {
  const element = await cell.elementHandle()
  await page.evaluate(
    ([el, source]) => {
      const read = new Function(`return (${source})`)()
      const was = read(el)
      window.__drawn = new Promise((done, fail) => {
        const limit = setTimeout(() => fail(new Error('The cell never changed')), 15_000)
        window.addEventListener(
          'click',
          (e) => {
            const look = () => {
              if (read(el) === was) return requestAnimationFrame(look)
              setTimeout(() => {
                clearTimeout(limit)
                done(performance.now() - e.timeStamp)
              }, 0)
            }
            requestAnimationFrame(look)
          },
          { capture: true, once: true },
        )
      })
    },
    [element, read.toString()],
  )
  await cell.click()
  return page.evaluate(() => window.__drawn)
}

/** Holds one toggle's save back and answers the ms from the click to the view saying so, then lets it go. */
async function hungSave(context, page, cell, stack) {
  const saves = (url) => url.pathname.endsWith(`/cue-stacks/${stack.id}/timeline/edit`)
  let release
  const held = new Promise((done) => (release = done))
  await context.route(saves, async (route) => {
    await held
    await route.continue()
  })
  try {
    return await timed(page, cell, () => document.querySelector('[data-save-state]') != null).then(
      (ms) => `${Math.round(ms)} ms`,
      () => 'never',
    )
  } finally {
    release()
    await pause(SETTLE_MS)
    await context.unroute(saves)
  }
}

/** Types [value] over a name cell and answers the ms from Enter to the paint that shows it; [ready] runs just before Enter. */
async function rename(page, cell, value, ready, open = selectAndOpen) {
  const field = page.locator('[data-slot="popover-content"] input')
  await open(page, cell, field)
  await field.fill(value)
  const element = await cell.elementHandle()
  await page.evaluate(
    ([el, value]) => {
      window.__drawn = new Promise((done, fail) => {
        const limit = setTimeout(() => fail(new Error('The new name was never drawn')), 15_000)
        window.addEventListener(
          'keydown',
          (e) => {
            const look = () => {
              if (!el.textContent.includes(value)) return requestAnimationFrame(look)
              setTimeout(() => {
                clearTimeout(limit)
                done(performance.now() - e.timeStamp)
              }, 0)
            }
            requestAnimationFrame(look)
          },
          { capture: true, once: true },
        )
      })
    },
    [element, value],
  )
  ready()
  await page.keyboard.press('Enter')
  return page.evaluate(() => window.__drawn)
}

/** Opens a value cell's editor: the first click only selects it. */
async function selectAndOpen(page, cell, field) {
  await cell.click({ position: { x: 4, y: 4 } })
  await pause(500)
  if (!(await field.isVisible())) await page.keyboard.press('Enter')
}

async function cueOfRow(cell, stack) {
  const row = await cell.evaluate((el) => el.closest('[data-row-id]').getAttribute('data-row-id'))
  return stack.cues.find((c) => `entry:${c.entryId}` === row)
}

/** The target a palette column's id carries after its record: `fixture:hex-1`, or `*` for the record's own fixtures. */
function targetOf(text) {
  if (text === '*') return null
  const [type, ...key] = text.split(':')
  return { type, key: key.join(':') }
}
