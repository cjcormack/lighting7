# Desk accounts

Who can sign in to this desk, what the two roles may do, and how to get back in when
nobody can. Users belong to the **machine**, not to a project: they are never exported,
imported, cloned, or cloud-synced. Two desks mean two user lists, by requirement.

Implementation lives in `auth/` (`AuthService`, `AuthGate`, `Passwords`, `SessionTokens`,
`ResetUrls`, `BreakGlass`), `routes/auth.kt`, `routes/users.kt`, and the three
machine-local tables `users`, `user_sessions`, `password_reset_tokens`. Device-login codes
(see "QR sign-in on a phone") are the one credential here with no table — they live in
`AuthService`'s memory, because their lifetime is shorter than a restart. The design
rationale — and the decisions not to re-litigate — is in
[`docs/plans/completed/multi-user-auth-plan.md`](plans/completed/multi-user-auth-plan.md).

## Roles

| | ADMIN | OPERATOR |
| --- | --- | --- |
| All lighting control, all project content | yes | yes |
| User accounts, password resets | yes | no |
| Install settings (`PUT /api/rest/install`), cloud sync | yes | no |
| A venue: editing it, its History, diff, publish and discard | yes | no — it may open one, read-only |
| Extracting a venue from a show | yes | no |
| Updating a show to a newer venue version, and running it against an older one | yes | yes |
| Detaching a show from its venue, and replacing its stalls from a venue preset | yes | yes |

There are no per-project or per-fixture permissions — with the one exception of a **venue**, below. Enforcement is **compositional**: an
admin-only subtree is wrapped in `adminOnly {}` (`auth/AuthGate.kt`) at its mount point, so
the requirement is declared by where a route sits in the tree and the router does the
matching. Where only some methods are admin-only (`PUT /install`), the handler calls
`call.requireAdmin()` itself. The frontend hides what an operator can't use (the Users tab,
the Sync nav entries), but that is a courtesy — the gate is the enforcement.

This replaced a list of path-string prefixes the gate compared against every request. Two
things went with it: a second place to keep in step with the route tree, and the need to
normalise the request path the way the resolver does before comparing (an encoded or
double-slashed spelling that satisfied routing but not a `startsWith` was a real hole,
and `AuthGateTest` still pins it shut).

**Scripts are deliberately not admin territory.** Compiling and running a script is arbitrary
code execution on the desk, and an operator can do it: they are trusted local crew standing in
front of the machine, and physical access already grants everything the desk process has.
Locking scripts to admins would only stop the person holding the desk from fixing a cue
mid-show. Project **export and import** are the exception — they take a caller-supplied
absolute filesystem path and read or write it verbatim, which is the one authenticated surface
reaching outside the app's own data directory, so both are `adminOnly {}`.

**Arming and firing are not admin territory either, and not operator-only** (stage-view plan
session 9, D16). The design record's D16 said arming was "operator-only"; the plan overrides it, and
the plan wins: **both roles may arm the desk, fire a tube and switch its cartridge on the desk's own
listener** — `POST /projects/{id}/effects/arm`, `…/patches/{id}/fire`, `…/effects/fire-loaded`, `…/effects/release`, `PUT …/patches/{id}/cartridges` sit
in no `adminOnly {}` subtree and call no `requireAdmin()`. The reasoning is the scripts paragraph's:
whoever is standing at the desk running the show is who fires the confetti, and an arm that only an
admin could give would make the operator fetch one mid-show. What gates the cannons is not a role
but **where the caller is**: on the public listener all five are refused (403
`REMOTE_EFFECTS_DISABLED`, `requireEffectsAccess`) unless an admin has turned on *Allow arming and
firing over remote access* in Install settings → Cloud → Remote access — off by default, because a cannon
spends something physical in a room a remote caller cannot see. They are REST rather than socket
commands for the next paragraph's reason: the socket gains no operation. **The arm itself is the
consent to a cue's events, wherever the GO comes from** (a decision made in session 9's review): a
GO from a remote session or Claude into a cue with events fires them while the desk is armed, as a
GO at the desk would; what a remote caller cannot do is arm, fire a tube outright or switch its cartridge.

**Fixture commands follow the cannons exactly** (fixture optics plan session 7, D13): **both roles
may run a reset, a lamp strike or a lamp off on the desk's own listener** — `POST
/projects/{id}/patches/{id}/commands/{command}` sits in no `adminOnly {}` subtree and calls no
`requireAdmin()`, because whoever is at the desk is who re-homes a head that lost its position
mid-show. The fixture panel asks first, naming the unit and the command. On the public listener the
route — and MCP's `run_fixture_command` — is refused (403
`REMOTE_COMMANDS_DISABLED`, `requireCommandsAccess`) unless an admin has turned on *Allow fixture
commands over remote access*, off by default. REST, so the socket gains no operation.

**Venue editing is admin territory** (venue plan D3, session 2). A venue is a project of kind
`VENUE`, the hall's rig every show on it will share, so changing it is an admin's job, as publishing
a version of it is. Two gates carry it:

- **`/api/rest/venues/…`** — History, diff, publish and discard — is mounted inside `adminOnly {}`.
- **A venue's own project routes** are guarded by role at the head of the `/projects/{id}/…` subtree
  (`routes/projectWriteGuard.kt`): an operator's write is 403 `VENUE_ADMIN_ONLY`, unless it stores
  nothing — `set-current` (opening the venue), the programmer's Fan, aim and focus, arming and
  firing, and fixture commands, which act on the rig as it stands. Reads are open to both roles, so
  an operator can look at a venue. *Add venue* (`POST /projects` with `kind: VENUE`) calls
  `requireAdmin()`. A **copy** into another project (`…/{looks|palettes|scripts}/{id}/copy`)
  names its target in the body, so the target is judged too (`refusedCopyTarget`), and the FX
  definitions, stored in the live project under a path that names none, are refused an operator on a
  live venue (`refusedLiveVenueWrite`). The frontend withholds the draft, History and Publish from an
  operator, makes the Patch list, the Stage view's Edit, Rigging, Regions and Project Settings
  read-only, and says the venue is read-only; that is presentation, the routes are the gate.
- **Extract a venue** (`POST /projects/{id}/venue/extract`, venue plan session 3) is an admin's: it
  makes a venue and publishes its v1, so the route calls `requireAdmin()` (403 for an operator, a
  dry run included). The show that results is still a show: its own rows stay editable by both roles,
  and a write to one of the venue's rows through it is 409 `VENUE_OWNED` for both — a role does not
  make a venue's row a show's. Hiding a venue record in a show (`PUT …/hidden`) is a show write, open
  to both roles.
- **Update and *Run against*** (venue plan session 6) are **both roles'**. An Update
  (`POST /projects/{id}/venue/update`) is a stored write to a show — its pin and its own rows' links —
  of the same weight as hiding a venue fixture or overriding a facet, which operators make; *Run
  against* (`POST …/venue/run-against`) is a runtime gesture, like arming, and whoever is at the desk
  tonight is who decides to run the old patch. The venue itself stays an admin's.
- **Detach and *Replace from preset*** (venue plan session 7) are **both roles'** too. A detach
  (`POST /projects/{id}/detach`) writes the venue's rig into the show's own rows and clears its pin; a
  replace (`POST /projects/{id}/seating/from-preset`) swaps the show's stalls for a fresh copy of a
  preset. Each changes only the show — the venue and its versions are untouched — which is an
  operator's write as an Update is, and an operator may already delete a show outright. On a venue the
  write guard refuses an operator (`VENUE_ADMIN_ONLY`) and the route an admin (`NOT_A_VENUE_SHOW`,
  `NOT_A_VENUE`). Reading a venue's presets (`GET …/seating/presets`) is open to both, because an
  operator creates shows on it. On the Projects page an operator sees *Update venue* and *Detach* on a
  show's menu, and neither *Add venue* nor *Extract a venue…*.
- **MCP** (`mcp/McpProtocol.kt`) holds an operator's tools to the same line on a live venue: the
  tools that store something are refused, `aim_fixtures` with `saveAsPalette` among them. Record and
  Update are off in a venue for both roles (D11), and the Programmer's Update and *New palette* are
  withheld there.

The socket stays role-blind (below) and needs nothing new for this: no rig row — a patch, a universe,
a rigging, an element — is written over it. Its writes are the programmer's, park and the like,
which act on the live show whatever its kind. A **venue version** refuses every write to everyone
(409 `VENUE_VERSION_READ_ONLY`): it is what was published.

WebSocket messages are **not** role-scoped in v1: any authenticated user can send any
socket message. Deliberate, not an oversight — see `FU-AUTH-WS-PER-MESSAGE` in
`docs/plans/followups.md`. The socket shares the `/api` routing node with the HTTP API, so the
gates hang off a transparent child of it rather than the node itself (`routes/router.kt`) —
installed directly, they would 503 the socket during boot and answer an unauthenticated upgrade
with a 401 instead of the 4401 close the client is written against.

That is about **inbound** messages. Outbound, one family *is* filtered per recipient: the
`ownAccountChanged` frame goes only to sockets belonging to the account that changed (see
"Account edits reach other clients"). That is a fan-out decision, not an authorisation one — the
frames carry nothing an operator may not know.

## A desk with no accounts is unauthenticated

While zero users exist the API gate passes everything and `GET /api/rest/auth/status`
reports `setupRequired: true`. That is what makes a fresh install usable, and the SPA
forces the setup screen so the window is short. The server logs a warning at boot:

```
no users configured — the API is unauthenticated until an admin is created
```

If you see that on a desk you thought was locked, it isn't: check the `users` table.

## Sessions

Login mints a 32-byte random token, returns it in the httpOnly `lighting7_session`
cookie, and stores only its SHA-256 hex. Sessions last 30 days and slide forward on
activity; they never expire mid-show. `AuthService` keeps them in memory and writes the
refresh through at most hourly, because the SQLite pool has exactly one connection.

Revocation is immediate on both transports. A revoked token hash goes out on
`AuthService.revocations`, which every open WebSocket collects — so disabling a user, or
resetting their password, closes their socket with close code **4401** rather than waiting
for their next REST call. The frontend treats 4401 as "your session is gone" and drops to
the login screen instead of reconnecting.

Sessions die when: the user logs out, they change their own password (all *other*
sessions), an admin sets their password or disables or deletes them (all sessions), or a
QR reset is redeemed (all sessions).

**After a restore the accounts are the old desk's** (cloud-p3 plan D10, `docs/cloud-engineering.md`
§"Restore"). Restoring a backup onto a desk replaces its `users` with the backup's, so the fresh desk's
own accounts are gone and the old desk's passwords and roles come back with it; every session is
emptied, so everyone signs in again. The adopting admin is not carried over (`adopted_by_user_id` is
cleared). A restore that replaced the old install keeps its cloud links, which now name this desk; a
backup restored alone clears them, and each user links again.

## Account edits reach other clients

`revocations` has a sibling. **`AuthService.userChanges`** carries the userId of any account row
that was written — created, renamed, re-roled, enabled, disabled, deleted, re-passworded — and of
any whose Lighting7 Cloud link or invite changed (`announceUserChanged`, `cloud/CloudLinks.kt`) — and
`plugins/MachineSocket.kt` collects it per connection and turns it into two frames:

- **`userListChanged`** to every socket, which the frontend bridges to the `UserList` / `User`
  tags. Without it a rename reaches only the browser that made it, and a phone signed in by QR or
  a second desk keeps the old name until it happens to refetch.
- **`ownAccountChanged`** to the affected user's own sockets *only*, which invalidates `Auth`. This
  is what makes an admin's rename or re-role land on the device it was about — including
  re-filtering that user's sidebar. Disabling and deleting need no such frame: they revoke
  sessions, so `revocations` closes those sockets 4401 instead.

The install row (`PUT /api/rest/install`) rides the same band via `State.machineEventsFlow` and
`installChanged`. Both flows are collected **before** the boot warm-up gate in `plugins/Sockets.kt`,
alongside `revocations` and for the same reason: none of it reads `state.show`, a change during
warm-up would be lost rather than delayed, and a desk whose show failed to start is exactly when
you still want account administration working.

Two invariants there, both load-bearing and neither enforced by the type system:

- **The frames carry no user data.** They are payload-free `data object`s. Sockets are open to
  operators while `/api/rest/users` is admin-only, so a payload would leak precisely what that
  gate exists to withhold.
- **`Auth` is never invalidated by a broadcast.** Only the targeted frame may do it. A broadcast
  would have every connected client re-read `auth/status` on every admin edit.

Emission is from the funnels inside `AuthService`, not from the route handlers, which is what
covers `BreakGlass` and the startup admin reset for free. The rule is *every administrative write
to a users row emits* — not every write to the table. `mintSession` is the one exception: it
writes `lastLoginAt` and stays silent, because `login` and the device-login redemption are
unauthenticated endpoints and wiring one to a fan-out across every connected client would make it
an amplification surface. So `lastLoginAt` in the users list is allowed to be stale, and the
Devices panel misses a *new* sign-in for the same reason (`FU-AUTH-SESSION-LIST-STALENESS`).

The reset-token history is stale for an unrelated reason worth keeping straight: minting or
cancelling a token is not a users-row write at all, so `userChanges` never fires for it. Half of
that gap looks fixable from this flow and isn't — see `FU-AUTH-RESET-TOKEN-STALENESS` before
touching it.

Each session records **how it was created** — `user_sessions.created_via`, `PASSWORD` or `QR`
— and `GET /auth/sessions` reports it, so the devices list in the user menu's Profile sheet
can name a QR sign-in. A QR sign-in is the one entry there that nobody typed a password for, which makes
it the one worth recognising if you don't recognise the device.

## QR password reset

For a user who can't sign in. An admin opens **Install Settings → Users → (the user) →
Reset with a QR code…**; the backend mints a single-use token with a **15 minute** TTL and
returns a LAN-reachable `http://<host>:<port>/reset/<token>` URL, which the sheet renders
as a QR code. The user scans it on their phone, sets a password themselves — the admin
never sees it — and every session that account had is revoked. The admin's sheet flips to
a success state within ~2 s of the redemption.

Only one token is live per account: minting a new one cancels the outstanding one. Redemption
also **re-enables** a disabled account, since resetting someone's password means handing the
account back.

**Closing the sheet does not cancel the link.** It used to, on the reasoning that a QR on
screen for ten seconds shouldn't stay redeemable for fifteen minutes — but that made the flow
brittle exactly where it is needed: the admin couldn't close the sheet to go and do something
else, and an operator slow to reach their phone lost the link for no reason. Visibility
replaced cancellation. The user's detail sheet lists **every** reset link that account has had
— minted at, by whom, and its status (PENDING / USED / EXPIRED / CANCELLED) — with a Cancel
button on the live one. So "there is a redeemable link right now" is a thing you can see and
revoke deliberately, rather than a thing you had to trust a sheet to clean up.

That history is durable: `AuthService` ages reset-token rows out after **30 days** rather than
sweeping spent ones at startup, so "was a link ever minted for this account?" survives a
restart. Contrast the device-login QR below, which made the opposite call for the opposite
risk profile.

The URL is built from the request's own `Host` header — an address the admin's browser
just proved reachable. If that host is loopback (browsing the desk's own screen, or
through the Vite dev proxy) it falls back to the desk's site-local IPv4
addresses, because a QR encoding `localhost` would resolve to the *phone*. The QR encodes the
address of the interface holding the default route, the network most likely shared with the
phone; with no default route (an offline show LAN) it takes the first. Every other LAN
address is listed under the code as selectable text for a phone that can't reach the first
one, and a loopback `Host` never is. Both devices must be on the same network; there is no cloud round-trip.

`GET`/`POST /api/rest/auth/reset/{token}` are the only auth-exempt *reset* endpoints (the
device-login pair below is the other exemption). The admin-side minting and polling endpoints
live under `/api/rest/users`, which is admin-only.

## QR sign-in on a phone

For signing **your own** phone or tablet in without typing a password on a touch keyboard.
Any role: this is not an administrative act, which is why its endpoints live under
`/api/rest/auth/` rather than the admin-only `/api/rest/users`. **User menu → Profile… →
Sign-in tab** shows a QR — arriving on that tab is what mints the code, and leaving cancels it,
so there is no button either way. The phone opens a LAN URL, sees whose account it is, taps
*Sign in as X*, and gets a normal 30-day session. The desk's tab flips to a success state
within ~2 s and offers to jump to Devices, where the phone is now a row.

Reuses the reset flow's delivery mechanism wholesale — `auth/ResetUrls.kt` picks the address,
`buildDeviceLoginUrls` only swaps the path — and the decisions **not** to re-litigate:

- **The QR never carries a session token.** A photographed QR would then be a photographed
  30-day cookie. It carries a single-use device-login code that the phone exchanges for a real
  session, and the exchange burns it.
- **Two-minute TTL, and cancelled the moment the code leaves the screen** — leaving the Sign-in
  tab, closing the Profile sheet, or the desk being signed out, which are one mechanism
  front-end side. The opposite of the reset link's behaviour, deliberately, because the risk is
  opposite: a reset token can only ever set a password, whereas this one *is* a way in.
  Cancel-on-leave is the control that matters; the TTL is the backstop. It follows that nothing
  is minted merely by opening Profile — that lands on the Profile tab, and the code exists only
  once somebody has navigated to the tab that is *for* it. Two minutes rather than one because
  the phone has to cold-start a browser and pull the SPA bundle over venue Wi-Fi before it can
  even ask whose code this is.
- **The codes are in memory, not in a table.** Their lifetime is shorter than any restart, so a
  row would buy nothing and cost a write on the single shared connection from a public path —
  plus a hand-rolled delete in `deleteUser`, since `PRAGMA foreign_keys` is OFF and an orphan
  row would fault a public endpoint. Losing them on restart is correct, not a compromise. It
  also means no query exists that could redeem a reset token as a login: different type,
  different store, no shared index.
- **No confirmation step.** Same-LAN plus a physically present crew was judged enough, and the
  peer check enforces the LAN half — loopback, site-local or link-local, refused as 404 so a
  probe from outside learns nothing. (Link-local is in there because a 169.254.x peer is a
  device on this segment whose DHCP lease failed, not an outsider.) The check reads
  `origin.remoteAddress` rather than `remoteHost`, because the latter can be a resolved
  *hostname* and resolving one would mean a DNS lookup on a public endpoint — and a phone
  refused because that lookup failed. **Installing Ktor's `ForwardedHeaders` would silently
  defeat both that check and the IP throttle beside it**, since a client would then choose its
  own apparent address. What replaces confirmation is *detect and undo*: the desk names the device
  that took the code and offers "that wasn't me — sign out every other device".
- **Redemption needs a tap, and the lookup `GET` does not consume the code.** A QR scanner that
  prefetches, a link preview, or a StrictMode double-render would otherwise burn a single-use
  code before anyone saw the screen — and the person holding the phone should get to see whose
  account they are about to be holding.
- **A disabled account is refused, not re-enabled** — the opposite of a reset redemption. The
  guard lives in `AuthService.mintSession`, so every present and future caller inherits it.

Six interlocks retire a live code, and they are the point of the feature's tests: disabling the
account, deleting it, an admin setting its password, the user changing their own password,
plain **logout**, and **"sign out everywhere else"** — that last being the button someone
presses when they think they have been compromised, so a QR surviving it would defeat the one
action taken to shut an intruder out. Logout is a weaker signal than revoke-all but gets the
same treatment, because a QR left on a screen you have walked away from is a fresh session for
whoever photographs it. Reset links are deliberately *not* cancelled on logout: one can only
ever set a password, and whoever holds it is by definition already locked out.

`GET`/`POST /api/rest/auth/device/{token}` are the public pair. The trailing slash in that
exemption is load-bearing: without it the prefix would also match `/api/rest/auth/device-logins`,
which mints codes, and `AuthGateTest` pins that.

## Break-glass: nobody can sign in

Physical access to the desk is the credential — it already implies access to the SQLite
file. Two equivalent triggers:

1. Drop an empty file named **`RESET-ADMIN`** in the app data directory and restart.
2. Start the server with **`-Dlighting7.resetAdmin=true`**.

On the next boot the server creates — or re-enables and re-passwords — the user `admin`
with a fresh 16-character random password, logs it at WARN, and writes it to
**`RESET-ADMIN-PASSWORD.txt`** next to the trigger, which it then deletes. Sign in as
`admin`, fix the account situation, and change that password from the user menu's Profile sheet.

Notes:

- The password file is written **before** the account is touched. An installed desk
  launched by double-click has no console, so that file is the only durable copy; a failed
  write leaves the account untouched and the trigger armed for a retry.
- The **JVM flag repeats on every boot** it is present for. Remove it after recovering —
  a WARN says so.
- A failed break-glass logs at ERROR and lets the server boot rather than boot-looping the
  recovery mechanism.
- The app data directory is the same one holding `lighting7.db` (see `State.appDataDir`).

## Guards worth knowing about

The routes refuse to create a desk that only break-glass can repair:

- The **last enabled admin** cannot be demoted, disabled, or deleted (409 `LAST_ADMIN`).

The self guards are a different kind of thing — not about recoverability, but about footguns
with no legitimate use. All answer 409 `SELF_TARGET`. On **your own** account you cannot:

- **disable or delete it** — you'd lock yourself out of the desk you're standing at;
- **change its role** — a self-demotion costs you your own administration surfaces mid-session
  and needs the *other* admin to undo. It used to succeed whenever a second admin existed;
- **mint a password-reset QR for it** — that would put a link which re-passwords an admin
  account on the desk's own screen, for anyone passing to photograph.

Changing your own display name or password is fine — that's what the user menu's Profile sheet
is for. Both routes it uses, `PUT /api/rest/auth/profile` and `PUT /api/rest/auth/password`, are
authenticated but **any role**: they sit under `/auth`, outside every `adminOnly {}` subtree and
outside the exempt list, so an operator can maintain their own account without an admin. The
rename deliberately lives here rather than as a self-exception inside admin-only
`PUT /users/{id}` — `adminOnly {}` means *the whole subtree*, and a carve-out inside one would
mean the wrapper no longer describes what it wraps.

The two differ in consequence, which is why they are separate controls in the sheet: a rename
revokes nothing, while a password change revokes every *other* session and retires any live
device-login code. A rename also needs no current password, so the sheet must never gate one
behind the other.

Note the self guards are checked **before** the last-admin one, so a last admin demoting
themselves sees `SELF_TARGET` rather than `LAST_ADMIN`. Over HTTP that makes every arm of the
last-admin guard unreachable — a caller is always an enabled admin, so a *different* user can
never be the last one — which is why `UsersRoutesTest` exercises it against the service
directly. Same outcome either way: the desk keeps an admin who can sign in.

Other guards:

- Usernames are stored lowercase and unique; the unique index is the race guard, and a
  duplicate answers 409.
- Passwords must be at least 8 characters and at most 72 UTF-8 **bytes** — bcrypt silently
  truncates beyond that, so a longer password would validate against any input sharing its
  first 72 bytes.

## Connected apps (MCP)

Claude reaches the desk through Lighting7 Cloud (`docs/mcp-engineering.md`): the person signs in to the
cloud and consents to a connector there, and each relayed call runs as the desk user their cloud account
is linked to, with that user's role. The connectors an account has granted are listed and revoked in the
Lighting7 Cloud portal; the desk keeps no grants and has no list of its own. Everything that ends the
link, or disables or deletes the user, refuses the next call. (The desk once had its own OAuth server,
its grants listed under Profile → Devices; database step 13 dropped them.)

**The public listener signs no one in by password.** A remote caller is a remote session through the
cloud or no one: `POST /auth/login` there is 403 `REMOTE_PASSWORD_SIGN_IN` and a session cookie is not
read. The one password it takes is an unlinked session's prove-once, under a lockout of its own
(`AuthService.remoteSignInLockedOut`: ten failures in fifteen minutes, then 429 `SIGN_IN_LOCKED`) on top
of the login throttle. The LAN login keeps the throttle only, so a stranger on the internet cannot lock
the crew out at the desk. The QR reset and device-login flows are 404 on the public listener whatever
the peer address — the sidecar's requests arrive from loopback, which the peer check would otherwise
take as the LAN. See `docs/mcp-engineering.md` §"Remote hardening".

## Lighting7 Cloud

Adopting the desk into a Lighting7 Cloud organisation (Install settings → Cloud,
`docs/cloud-engineering.md`) needs a desk account, and links the admin who started it to the cloud
account that approved it: one `cloud_identity_links` row, the cloud account's id and email, deleted
with the desk account. Adoption only starts from the desk's own listener, never over remote access.

**Links come three ways and go one way** (cloud-p1 plan D12; `docs/cloud-engineering.md` §"Links"). One
cloud account links to one desk user, and the reverse.

- *Adoption* links the admin who adopted the desk.
- *Invite*: an admin, on either listener, opens a user's sheet in Users and chooses *Invite a cloud
  account…* with that person's cloud email. Nothing is mailed until an owner or admin of the desk's
  organisation approves the invite in the portal; the person then accepts it signed in with that email,
  and the desk links them. *Cancel invite* withdraws it; it lapses after seven days.
- *Prove once*: someone whose cloud account is not linked, opening the desk from the portal, signs in
  once with a desk username and password. The check is the sign-in form's, under the public listener's
  lockout.

*Unlink* on the user's sheet, the user's own *Unlink* on their Profile, and deleting the user each end
that account's remote sessions at once. Unadopting removes every link.

**What each audits.** Every link and invite change is a `cloud_link_events` row, kept a year: a link
written (and how), a link removed (and why: an admin, the user, the user's deletion, unadoption), an
invite sent, cancelled, declined in the portal or expired, and an acceptance the desk refused (another
email, an invite no longer live, an account or user already linked). Each names the user and the cloud
account, by name as well as id so the row outlives the user, and the desk user who made the change.

**What a link authorises** (cloud-p1 plan D4, D5). A remote session through the cloud acts as the local
user its cloud account is linked to, and only that way: no desk role ever follows from a role in the
cloud. The link and the user are fixed when the session opens; the user's role, and whether they are
disabled, are read on every request, so a demotion counts at once. A session whose account has no link
is *unlinked*: it can see its own status and link itself by proving once, and nothing else
(`CLOUD_ACCOUNT_NOT_LINKED`); once it proves, the same session carries on as the user.
Everything that ends a cookie session ends a remote one too: disabling or deleting the user, a password
set or reset, *sign out everywhere*. So does removing the link, unadopting, or *Remote sessions* turned
off. The session's requests get the public listener's whole hardening, and every switch that limits what
comes through the cloud — *Remote sessions*, *Claude (MCP)* and the scripts, effects and commands
switches — is changed only on the desk itself (`CLOUD_SETTINGS_LOCAL_ONLY`), since a compromised cloud
could mint a token for a linked admin. Each remote session leaves a `cloud_remote_sessions` row: who,
as which user, when, and why it ended (`docs/cloud-engineering.md` §"Remote sessions").

## Cloud sync and support copies

All three tables — and the cloud's link, invite and audit tables — are `MachineLocal` in `SyncCoverageTest`: nothing here reaches a git
remote, an export, or a clone. Session and reset tokens are stored hashed, so a SQLite
file copied for diagnostics — or sitting next to a sync working tree — contains no
redeemable credential. Device-login codes aren't in the database at all.

## Not in v1

HTTPS and `Secure` cookies on the LAN (desks run plain LAN HTTP; the QR URL scheme would need
revisiting — a remote session is end-to-end encrypted and carries no cookie), CSRF tokens (the public
listener has an Origin check), account lockout on the LAN login (prove-once on the public listener has
one), 2FA, password complexity
beyond the length floor, per-user attribution of edits, an audit log, and per-message
WebSocket authorisation.

The CSRF answer is `SameSite=Lax` **plus every state-changing endpoint requiring a JSON body**,
and the second half is load-bearing rather than incidental: a cross-origin auto-submitting form
POST needs no preflight, so a public POST that accepted a form encoding would let any page
drive a victim's browser through it. That is why `POST /auth/device/{token}` takes a body it
barely reads, and why `plugins/ErrorHandling.kt` maps `ContentTransformationException` to 400 —
so refusing a form post reads as "no" rather than as a server fault.
