# Capacitor Plugin Uplift

Two-tier tooling for migrating a Capacitor plugin to the next Capacitor major.

**Tier 1 is free and uses no AI.** Most plugins should never need Tier 2.

| Tier | Workflow | AI | Cost |
| --- | --- | --- | --- |
| 1 | `Capacitor Plugin Migrate (no AI)` | none | free |
| 2 | `Capacitor Plugin Uplift Agent` | yes | billed to *your* account |

Both share [`.github/actions/capacitor-migrate`](../actions/capacitor-migrate/action.yml), so the
deterministic half can never drift between them.

---

## Tier 1 — deterministic (start here)

Actions → **Capacitor Plugin Migrate (no AI)** → Run workflow.

It runs the two official migrators, validates, and either opens a draft PR or tells you to escalate:

```
plugin migrator  →  npx cap migrate  →  build + test  →  draft PR
                                                      ↘  fail → run Tier 2
```

No API key, no secret, no entitlement. Actions minutes are free on public repos.

### What the tools do

**Plugin** — [`ionic-team/migrate-capacitor-plugin`](https://github.com/ionic-team/migrate-capacitor-plugin):
`package.json` deps, `android/build.gradle` (AGP, compileSdk, minSdk), Gradle wrapper,
`Package.swift`, podspec.

**Example app** — `npx cap migrate`: deps, iOS deployment target, `Podfile`, `AppDelegate.swift`,
`AndroidManifest.xml` `configChanges`, Gradle wrapper, `build.gradle`, `variables.gradle`.

Neither tool touches the other's territory, which is why both are needed.

### Why plugin-first

The example app consumes the plugin via `file:../`, and its target values come *from* the migrated
plugin. App-first has nothing to align to. Also: `cap migrate` runs `cap sync` internally, which
fails without `dist/` — hence the build before the migrate.

---

## Tier 2 — the agent (only when Tier 1 fails)

Actions → **Capacitor Plugin Uplift Agent** → Run workflow.

Same deterministic migration, then an AI agent diagnoses build failures, fixes them, and reports
what the tools missed. Ends in a draft PR.

Use it when Tier 1 reports that the migrated plugin doesn't build — dead code that no longer
compiles, moved APIs, conditionals that need adding, dependencies that no longer resolve.

### Who pays

Inference bills the **repository owner**, never the workflow's author:

| Your repo | Who pays |
| --- | --- |
| Personal repo | Your own Copilot seat — **free** for OSS maintainers |
| Org repo | The org, and only if an owner enables "Allow use of Copilot CLI billed to the organization" |

**If you're in an org and don't want it billed there: run Tier 2 on your personal fork, then PR
upstream.** Personal fork → personal seat → the org pays nothing.

### Using Anthropic instead

Replace `engine: copilot` in
[`capacitor-plugin-uplift.md`](../workflows/capacitor-plugin-uplift.md) with:

```yaml
engine:
  id: claude
  env:
    ANTHROPIC_API_KEY: ${{ secrets.ANTHROPIC_API_KEY }}
```

That moves **all** inference to your key — including the threat-detection job — and consumes zero
Copilot credits. `max-ai-credits` applies either way. Then `gh aw compile`.

### Cost controls

| Control | Value | Effect |
| --- | --- | --- |
| `max-ai-credits` | 150 | Agent hard cap (1 AIC = $0.01) |
| `threat-detection.max-ai-credits` | 40 | Separate cap for detection |
| `max-turns` | 50 | Iteration limit |
| `timeout-minutes` | 60 | Wall-clock limit |

Hard ceiling **190 AIC (~$1.90) per run**.

Permissions are split so no job can both think and write — the agent gets `contents: read` and
cannot open PRs; safe-outputs gets write and has no inference. PRs are forced to draft, which is
the guardrail: a human must review before anything merges.

> gh-aw's `protected-files: request_review` policy is deliberately **not** used. It hard-refuses the
> push when protected files change, and a Capacitor major migration always changes `build.gradle`
> and `package.json` — so it would block every successful run. `signed-commits` is also off, because
> gh-aw's signed-commit path uses a GraphQL API that cannot represent mode `100755` and silently
> drops the executable bit on `android/gradlew`.

```sh
gh aw logs capacitor-plugin-uplift   # AIC per run
gh aw audit <run-id>                 # single-run deep dive
```

---

## Editing

Tier 1 is a normal workflow — edit and commit.

Tier 2 is compiled by [gh-aw](https://github.github.com/gh-aw/):

```sh
gh extension install github/gh-aw     # once
gh aw compile capacitor-plugin-uplift # after every edit to the .md
```

Commit **both** the `.md` and the `.lock.yml`.

> Keep docs like this one **out of `.github/workflows/`** — `gh aw compile` treats every `.md`
> there as a workflow source.

---

## Constraints

- **Linux only.** gh-aw refuses macOS runners. It's also the safer platform for `cap migrate`: on
  Linux the CLI skips `pod install` and continues, while on macOS a CocoaPods failure aborts the
  migration before any Android step runs.
- **iOS is never validated.** Capacitor 9 needs Xcode 27, not on hosted runners. Every iOS change
  from either tool needs manual review. Both tiers say so in their PR body.
- **Pre-release dependencies.** While the target major is in alpha, the migrators point at `next`.
  Check before merging.
- **CI won't run on generated PRs.** PRs created with `GITHUB_TOKEN` don't trigger `pull_request`
  workflows. The workflow's own build is the validation.

---

## Adapting to another plugin

The composite action takes `example-app-dir` and skips the app migration when it's empty, so
plugins without an example app work unchanged. Everything else is repo-agnostic except the
validation commands in Tier 1, which assume `npm run verify:android` and an `example-app/`.

If the agent applies the same fix across several plugins, that's a bug report for
`migrate-capacitor-plugin` or the Capacitor CLI — not something to encode here. Every gap closed
upstream is one every plugin gets for free, without adopting any of this.
