# CLAUDE.md — deposplit.com

Guidance for Claude Code working in this repository. This file is **operating
instructions**, not design rationale — the rationale lives in `docs/`, and this file's job
is to tell you which of those to read before touching what.

Deposplit splits a secret into *n* shares and reconstructs it from any *k*. This repository
holds the relay service, the landing page, and the documentation for all three repositories
(`deposplit.com/`, `Android/`, `iOS/`).

## Read before you change

| If you are touching | Read first |
|---|---|
| Anything at all, first time in this repo | [docs/architecture.md](docs/architecture.md) |
| An endpoint, a table, a request type, `openapi.yaml` | [docs/protocol.md](docs/protocol.md) |
| Keys, signatures, encryption, cipher suites | [docs/security.md](docs/security.md) |
| Verification, rotation, revocation, recovery, heartbeats | [docs/trust-model.md](docs/trust-model.md) |
| A state, a transition, or when a record is created or removed | [docs/lifecycles.md](docs/lifecycles.md) |
| Logging, metrics, tracing, crash reporting, a new dependency | [docs/privacy.md](docs/privacy.md) |
| A screen, a label, an empty state, an affordance | [docs/interaction.md](docs/interaction.md) |
| Anything you want to verify by hand on real devices | [docs/testing.md](docs/testing.md) |

Prefer these docs over anything you remember. They are the source of truth for how
Deposplit works. If a memory from an earlier session contradicts them, the docs are right
and the memory is stale — verify it against the repo before acting on it, and prune it.

Do not add design rationale to this file. If a decision needs explaining, it belongs in the
relevant `docs/` page, in present tense, where the next reader will actually look for it.

## Rules that are easy to break by accident

**The hexagon boundary is real.** `hexagons/relay` and `hexagons/phon` must never import
Play or any infrastructure library. The root project depends on them; they never depend on
the root, nor on each other. If you find yourself wanting Play inside a hexagon, the logic
belongs in an adapter instead.

**Everything is synchronous.** No `Future`s, no reactive plumbing, in the hexagons or the
Play app. Stack traces stay readable and virtual threads make blocking cheap.

**`PayloadCanonical` is append-only.** New fields go at the **tail** of a signed byte
sequence, never inserted. Inserting one silently breaks interoperability with every already
released client and invalidates the cross-platform vector tests. Any change here must land
on **all four** implementations — relay, phon, Android, iOS — together, with the fixed-seed
vector tests updated in lockstep.

**Never index a public key, index its hash.** PostgreSQL refuses an index entry over 2,704 bytes and
H2 does not, so an index or a `UNIQUE` on ML-DSA-65 keys passes every test and fails in production.
`KeyHash` in the persistence adapter computes the hash.

**Pre-launch means no migrations.** Edit `conf/evolutions/default/1.sql` **in place**; do
not add `2.sql`. Test relays and devices are reset to a clean slate instead.

**A push to `main` is a deployment.** Once its tests pass, the relay goes into production, even if
only a document changed; `[skip ci]` in the commit message prevents that. Stop after staging, and
commit or push only when asked to for the change at hand.

**Production is not a test relay.** Both apps use `https://api.deposplit.com` until they are told
otherwise, so point a test device at a local relay before it does anything else. Send production
nothing without asking first.

**H2 runs the dev and test databases, so the evolutions script must stay portable:**
- `TIMESTAMP WITH TIME ZONE`, not `TIMESTAMPTZ`
- `DEFAULT <expr>` comes *before* `PRIMARY KEY` in a column definition
- semicolons inside `--` comments still split statements, so they are safe only
  *between* statements, never inside one
- **no enum types.** H2 turns a bound string into an enum silently, PostgreSQL refuses to, so
  the tests pass and production fails. Use `TEXT` with a `CHECK` instead
- **no partial indexes.** The one-pending-request-per-type constraint is therefore enforced
  in `ShareRequestsService`, not by the schema, and must be added manually to production
  PostgreSQL. There is a comment in `1.sql` saying so.

**The relay must stay blind.** It may verify signatures and route opaque bytes. It must
never decrypt, never perform key agreement, and never gain a table that maps keys to people.
A change that would let the relay answer "who is this?" is a change to the product, not an
implementation detail.

## Cross-platform parity

The relay, Android, iOS and phon share one design vocabulary: same port names, same service
names, same value objects. A change to shared concepts should land everywhere.

**phon is the exception, and is deliberately second-class.** It is a browser-based phone
emulator for teaching and manual testing — not a product surface. Changes are ported to it
for *consistency*, not full *parity*. What it skips it skips for a reason it can state:

- **no camera**, so a contact is added by pasting the payload a phone would have scanned, or
  by typing the two keys — the same two entries the apps offer, minus the lens
- **no export**, so a reconstructed secret is shown on screen and cannot be saved to a file
- **no purchases port**, so there is no paywall, no free-tier cap and no Premium gate on the
  relay fields
- **no keys-lost screen**, because `IdentityIntegrity` cannot reach `KeysLost` here: phon
  keeps its keys and its state in the same files, so the two cannot come apart
- **a Danger Zone with no mobile counterpart**, because resetting a test phone to a clean
  slate is the point of having one

Everything else the apps show, phon now shows: the three tabs, the health badges and
freshness labels, the conflict list, rename and relink, and the repair wizard. Skipping UI in
phon is still normal and needs no justification; skipping domain logic does.

## Build and test

```bash
sbt run                                     # dev server, auto-reloads
sbt run -Dconfig.file=conf/localhost.conf   # dev server against local H2 (needed for phon)
sbt test                                    # all tests (515: relay 127, phon 220, root 168)
sbt relay/test                              # relay hexagon only
sbt compile
sbt dist
sbt scalafmtAll scalafmtSbt                 # reformat; CI fails the build if anything is unformatted
```

Tests run against in-memory H2 via `conf/test.conf` — no external services needed.

The sibling repositories, for reference:

```bash
# from Android/
./gradlew test                    # JVM unit tests, no device needed (226 :hexagon, 33 :app)
./gradlew :app:lintDebug          # the four gated lint checks
./gradlew :hexagon:test           # hexagon only
./gradlew assembleDebug

# from iOS/hexagon/
swift test                        # 235 tests
swift build
```

> Swift on Windows writes to the Windows Console API, so its output is not captured by Git
> Bash. Run `swift test` from PowerShell, Windows Terminal or VS Code instead — and check
> whether a Swift toolchain is installed at all before assuming iOS changes can be verified
> here. When it is unavailable, iOS changes can still be written correctly by mirroring the
> verified Kotlin or Scala implementation, but must be **flagged as unverified** and handed
> off for a real `swift build` / `swift test` on a Mac.

## Layout

| Path | What |
|---|---|
| `hexagons/relay/` | The domain: value objects, driving ports, services, driven ports. No Play. |
| `hexagons/phon/` | The phone emulator's own hexagon, mirroring the mobile apps'. No Play. |
| `app/controllers/api/` | REST controllers and `AuthHelper` |
| `app/controllers/gui/` | Landing page and Markdown rendering |
| `app/controllers/phon/` | The emulator's controllers, its forms, and the view models its templates are handed |
| `app/driven_adapters/persistence/` | Anorm repositories — the only code that knows SQL |
| `app/jobs/` | Work driven by a clock rather than a request: the retention sweep |
| `app/views/` | Twirl templates; `Phon/` is the emulator's own, with its own document layout |
| `conf/` | `routes` (production), `dev.routes` (mounts phon) and `phon.routes` (one route per phon screen), `openapi.yaml`, `evolutions/`, `messages` + `messages.de` |
| `public/markdowns/` | Landing page copy, English and German |
| `deploy-tools/` | The locked Clever Tools that `cleverCloud.yml` deploys the relay with. Not part of the app |

Landing page copy is Markdown loaded over HTMX, not inline in the Twirl templates. Both
locales must be kept in sync.

## House style

- Match the surrounding code: this codebase uses explicit types at public boundaries and
  keeps value objects small and total.
- Scala formatting is `scalafmt` (`.scalafmt.conf`), enforced by CI ahead of the tests. Run
  `sbt scalafmtAll scalafmtSbt` before pushing rather than formatting by hand — and never mix
  a reformat into a behavioural commit, which buries the change.
- Line endings are CRLF on Windows; `core.autocrlf` handles the conversion, so do not
  hand-convert files.
- Every source file we create or change carries the MIT licence header, worded as in
  `app/views/main.scala.html`, with the line `Copyright (c) 2026-2027 Squeng AG`. Add the header
  where it is missing, and move an older line's end year to the current one. Do it to the files
  being changed anyway, not as a sweep. Build scripts, configuration and files that come from
  elsewhere, such as htmx and Bootstrap, go without.
- Do not reference work items by number in code comments or documentation. Say what the
  code does and why, so the comment survives the tracker.
- German addresses the reader formally, with *Sie*, everywhere it addresses them at all —
  `conf/messages.de`, Android's `values-de`, the `de` half of `Localizable.xcstrings`, and the
  `_de` markdowns. Wording that avoids addressing the reader is better still, because it needs
  no register at all. Watch the capital: `Ihr` is *your*, so a string meaning *their* has to
  say so another way. The German is Swiss: `ss` always, never `ß`.
