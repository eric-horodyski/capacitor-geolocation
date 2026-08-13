# Capacitor Plugin Uplift Agent (prototype)

A manually-triggered agent that runs the **official Capacitor plugin migrator**, then builds, tests,
fixes, and reports on the result — ending in a **draft** PR.

This is an experiment on a fork before considering it for the wider plugin fleet.

## Design

```
workflow_dispatch  →  official migrator  →  agent build/test/fix loop  →  draft PR
                      (no AI credits)       (AI credits)                  (no AI credits)
```

The deterministic half is [`ionic-team/migrate-capacitor-plugin`](https://github.com/ionic-team/migrate-capacitor-plugin),
not something we maintain. That is the whole point: the migrator is the reusable, fleet-wide tool,
and the agent exists only to catch what a generic migrator cannot know about a specific plugin.

| File | Role |
| --- | --- |
| [`../workflows/capacitor-plugin-uplift.md`](../workflows/capacitor-plugin-uplift.md) | Agent workflow source — **edit this** |
| `../workflows/capacitor-plugin-uplift.lock.yml` | Compiled Actions workflow — **generated, do not edit** |

Built with [GitHub Agentic Workflows](https://github.github.com/gh-aw/) (`gh-aw`).

> Keep docs like this one **out of `.github/workflows/`** — `gh aw compile` treats every `.md` in
> that directory as a workflow source.

## Editing

```sh
gh extension install github/gh-aw     # once
gh aw compile capacitor-plugin-uplift # after every edit to the .md
```

Commit **both** the `.md` and the `.lock.yml`. Actions runs the lock file.

## Running it

Actions → **Capacitor Plugin Uplift Agent** → *Run workflow*:

- **migration_package** — either an npm spec (`@capacitor/plugin-migration-v8-to-v9@latest`) or a
  GitHub spec (`github:owner/repo#ref`).
- **additional_instructions** — optional free-text guidance.

`workflow_dispatch` only appears in the UI once the workflow is on the default branch.

### Why the default is a GitHub spec

`@capacitor/plugin-migration-v8-to-v9` **is not published to npm yet** — only
`@capacitor/plugin-migration-v7-to-v8@0.0.1` exists. The migrator repo's `main` already targets
Capacitor 9, so the workflow defaults to building it from source.

A bare `npx github:ionic-team/migrate-capacitor-plugin` does **not** work: its `bin` requires
`./dist`, which is only produced by `prepublishOnly`. The workflow therefore clones, runs
`npm i && npm run build`, and invokes `bin/` directly. Switch to the npm spec once it ships.

## What the migrator does (verified locally against this plugin)

Exit 0, 8 files changed:

| Area | Change |
| --- | --- |
| `package.json` | Capacitor deps → `next` (currently **9.0.0-alpha.5**), peer → `>=9.0.0-alpha.5` |
| `android/build.gradle` | AGP → 9.2.1, `compileSdk` → 37, `minSdk` → 26, drops the Kotlin plugin + `kotlin_version` |
| Gradle wrapper | → 9.5.1 |
| `Package.swift` | iOS 16, capacitor-swift-pm → 9.0.0-alpha.5, **removes the Cordova product** |
| podspec | deployment target → 16.0 |

Android built and tested clean afterwards (`./gradlew build test` → `BUILD SUCCESSFUL`), with
API 37 auto-downloaded by AGP. Dropping the Kotlin plugin is correct: AGP 9 has built-in Kotlin
support, and this repo's `if (project.extensions.findByName('kotlin') == null)` guard handles it.

## What the migrator misses — the agent's actual job

Confirmed on this plugin:

1. **The example app is not migrated at all.** The migrator only touches the plugin. `example-app/`
   stays on `minSdk 24` / `compileSdk 36` / AGP 8.13.0 / Gradle 8.14.3 while the plugin moves to
   26/37/9.2.1/9.5.1 — a guaranteed `minSdk` conflict on `assembleDebug`.
2. **Silent `Unable to find` warnings** for paths this plugin does not have
   (`ios/Plugin.xcodeproj/project.pbxproj`, `ios/Podfile`, `.prettierignore`). Easy to miss, and they
   mean those migration steps simply did not happen.
3. **`targetSdkVersion` is removed, not updated** — plausible for AGP 9 libraries, but worth a human
   confirming rather than assuming.
4. **Alpha dependencies.** `next` resolves to a pre-release; that materially affects mergeability.

The workflow prompt names all four categories explicitly.

## iOS

The agent runs on Linux and **cannot build iOS**. It is instructed to list every iOS change as
explicitly unvalidated and never claim an iOS build passed. Capacitor 9 requires Xcode 27, which is
not yet on GitHub-hosted runners, so iOS validation is a follow-up rather than an oversight.

## Cost and safety controls

Inference bills the **repository owner's** Copilot seat via `copilot-requests: write` on the built-in
`GITHUB_TOKEN` — no PAT, no secret to configure. In an *organization*-owned repo the same setup bills
the organization instead; re-check this before promoting beyond a personal fork.

| Control | Value | Effect |
| --- | --- | --- |
| `max-ai-credits` | 150 | Agent job hard cap (1 AIC = $0.01, so $1.50) |
| `threat-detection.max-ai-credits` | 40 | Separate cap for the detection job ($0.40) |
| `max-turns` | 50 | Agent iteration limit |
| `timeout-minutes` | 60 | Wall-clock limit |

Hard ceiling: **190 AIC (~$1.90) per run**. Actions minutes are free on public repos.

Permissions are split so no single job can both think and write:

- **agent** — `contents: read` + `copilot-requests: write`. Cannot push or open PRs.
- **safe_outputs** — `contents: write` + `pull-requests: write`. No inference.

All changes flow through gh-aw's safe-outputs job as a validated patch. PRs are forced to
`draft: true`. Because the migrator edits `package.json` and `build.gradle` — both on gh-aw's
protected manifest list — every PR also gets an automatic `REQUEST_CHANGES` review naming them.

## Measuring usage

```sh
gh aw logs capacitor-plugin-uplift   # per-run duration, tokens, AIC
gh aw audit <run-id>                 # single-run deep dive
```

AIC figures are best-effort estimates; confirm real spend in GitHub's Copilot billing dashboard.
