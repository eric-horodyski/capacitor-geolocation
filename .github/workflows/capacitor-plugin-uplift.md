---
# Manually-triggered Capacitor plugin uplift agent.
#
# Two official tools do the mechanical work with zero AI credits:
#   1. the plugin migrator  -> migrates the plugin itself
#   2. `npx cap migrate`    -> migrates the example app
# The agent starts after both: build, fix what broke, flag what the tools missed.

on:
  workflow_dispatch:
    inputs:
      migration_package:
        # `@capacitor/plugin-migration-v8-to-v9` is not on npm yet, so the default
        # builds the migrator from source. Switch to the npm spec once published.
        description: 'Plugin migrator: npm spec (@capacitor/plugin-migration-v8-to-v9@latest) or github:owner/repo[#ref]'
        required: true
        type: string
        default: 'github:ionic-team/migrate-capacitor-plugin'
      capacitor_cli_tag:
        description: 'Capacitor CLI dist-tag used to run `cap migrate` on the example app'
        required: true
        type: string
        default: 'next'
      additional_instructions:
        description: 'Optional extra guidance for the agent'
        required: false
        type: string

engine: copilot

# Linux is required, not merely preferred:
#   1. gh-aw refuses to compile macOS runners — the agent runs in Linux containers.
#   2. It is also the safer platform for `cap migrate`. Every Android step in that
#      command runs after its internal `cap sync`, and on macOS a CocoaPods
#      resolution failure aborts the whole migration before Android is touched.
#      On Linux the CLI logs "Skipping pod install because CocoaPods is not
#      installed" and continues (ios/update.js), so the Android steps always run.
# The cost is that iOS cannot be built here. Capacitor 9 needs Xcode 27, which is
# not on hosted runners yet, so iOS validation is a follow-up either way.
runs-on: ubuntu-latest

# The agent job can read the repo and buy inference, and nothing else. Every
# write goes through the separate safe-outputs job, which gets contents/PR write
# but no inference. `copilot-requests: write` bills inference to this repository
# owner's Copilot seat via the built-in GITHUB_TOKEN, so no PAT is needed.
permissions:
  contents: read
  copilot-requests: write

# Hard ceilings. 1 AI Credit = $0.01, so this caps the agent at $1.50 per run.
# Threat detection is budgeted separately below.
max-ai-credits: 150
max-turns: 50
timeout-minutes: 60

network:
  allowed:
    - defaults
    - java # Maven Central, Gradle, Adoptium, and Google's Android repos
    - node

tools:
  edit:
  bash: [':*']

safe-outputs:
  threat-detection:
    max-ai-credits: 40
  create-pull-request:
    draft: true
    title-prefix: '[uplift] '
    labels: [uplift, automated]
    # Fail loudly rather than opening an empty PR that implies work happened.
    if-no-changes: error
    # gh-aw protects dependency manifests by default, and both tools edit
    # `package.json` and `build.gradle` by design. Every PR will therefore carry
    # an automatic REQUEST_CHANGES review listing them. That is a feature here:
    # it forces a human to look at the build and dependency changes.
    protected-files:
      policy: request_review

# `steps` (not `pre-steps`) — injected after gh-aw's checkout and before the
# agent runs. `pre-steps` would execute against an empty workspace.
steps:
  - name: Set up JDK 21
    uses: actions/setup-java@v5
    with:
      java-version: '21'
      distribution: 'zulu'
  # gh-aw hoists and dedupes this against its own Node setup, so it lands
  # immediately after checkout — before anything below runs.
  - name: Set up Node.js
    uses: actions/setup-node@v7
    with:
      node-version: 24

  # ---- Deterministic step 1: migrate the plugin -----------------------------
  - name: Build plugin
    run: |
      npm i
      npm run build

  - name: Migrate plugin
    env:
      MIGRATION_PACKAGE: ${{ inputs.migration_package }}
    run: |
      # The migrator shells out to ./gradlew to update the wrapper.
      chmod +x android/gradlew || true
      case "$MIGRATION_PACKAGE" in
        github:*)
          # The migrator's bin requires ./dist, which is only produced by its
          # `prepublishOnly` script — so a bare `npx github:...` would fail.
          # Clone and build it explicitly instead.
          spec="${MIGRATION_PACKAGE#github:}"
          repo="${spec%%#*}"
          ref=""
          case "$spec" in *#*) ref="${spec#*#}" ;; esac
          set --
          if [ -n "$ref" ]; then set -- --branch "$ref"; fi
          git clone --depth 1 "$@" "https://github.com/$repo" "$RUNNER_TEMP/migrator"
          ( cd "$RUNNER_TEMP/migrator" && npm i && npm run build )
          # Run from the repo root: the migrator operates on process.cwd().
          node "$RUNNER_TEMP/migrator/bin/migrate-capacitor-plugin"
          ;;
        *)
          # Passed as an argv element, never evaluated by the shell.
          npx -y "$MIGRATION_PACKAGE"
          ;;
      esac
      # The example app consumes the plugin via `file:../`, so rebuild it with
      # the migrated sources before the app migration resolves it.
      npm run build

  # ---- Deterministic step 2: migrate the example app -----------------------
  - name: Migrate example app
    working-directory: ./example-app
    env:
      CAPACITOR_CLI_TAG: ${{ inputs.capacitor_cli_tag }}
    run: |
      chmod +x android/gradlew || true
      npm i --legacy-peer-deps
      # `cap migrate` runs whichever CLI is installed, so the target-major CLI
      # has to be in place first.
      npm i -D "@capacitor/cli@${CAPACITOR_CLI_TAG}" --legacy-peer-deps
      # `cap migrate` runs `cap sync` internally, which fails without `dist/`.
      npm run build
      npx cap migrate --noprompt --packagemanager npm

  # `cap migrate` sequences every Android step *after* its internal `cap sync`,
  # so a sync failure skips the whole Android migration. It exits non-zero when
  # that happens, but this asserts the outcome rather than trusting the exit
  # code — a silently unmigrated example app must never reach the agent.
  - name: Verify example app was actually migrated
    run: |
      if git diff --quiet -- example-app/android/variables.gradle; then
        echo "::error::cap migrate left example-app/android/variables.gradle unchanged."
        echo "::error::Its Android steps run after 'cap sync'; a sync failure skips them all."
        exit 1
      fi
      echo "example-app/android/variables.gradle updated — Android migration ran."

  - name: Summarise deterministic migration
    if: always()
    env:
      MIGRATION_PACKAGE: ${{ inputs.migration_package }}
      CAPACITOR_CLI_TAG: ${{ inputs.capacitor_cli_tag }}
    run: |
      {
        echo '### Deterministic migration'
        echo
        echo "- plugin: \`$MIGRATION_PACKAGE\`"
        echo "- example app: \`npx cap migrate\` via \`@capacitor/cli@$CAPACITOR_CLI_TAG\`"
        echo
        echo '```'
        git --no-pager diff --stat
        echo '```'
      } >> "$GITHUB_STEP_SUMMARY"
---

# Capacitor Plugin Uplift Agent

Two official migration tools have **already run** against this repository:

1. `${{ inputs.migration_package }}` — migrated the **plugin**.
2. `npx cap migrate` (`@capacitor/cli@${{ inputs.capacitor_cli_tag }}`) — migrated the **example app**.

Start with `git diff` and `git status`. Everything mechanical is done.

Your job is what the tools cannot do: **make it build, fix what broke, and flag what the tools got
wrong or skipped.** You are the expert brought in for the residue — dead code that no longer
compiles, APIs that moved, conditionals that need adding, dependencies that no longer resolve.

## Scope rules

Strict. A PR that violates them is worse than no PR.

- **Do not revert the tools' changes** because something fails to compile. Fix the downstream
  breakage instead. Only revert a specific change if you can explain concretely why it is wrong for
  this plugin, and say so prominently in the PR.
- **Do not bump versions the tools did not touch** unless a build failure forces it. A concrete
  error message is a reason; "newer is available" is not.
- **Preserve the public plugin API** — `src/definitions.ts`, the `@PluginMethod` surface on Android,
  and the plugin's public Swift API are a contract with consumers.
- **No unrelated cleanup.** No reformatting or refactors in files you did not otherwise touch.
- **Never suppress a failure to get a green build.** No `@Suppress`, no `abortOnError false`, no
  deleting or `@Ignore`-ing tests, no downgrading errors to warnings. If something cannot be fixed
  in scope, leave it broken and report it honestly.

## Validate

Run these. Fix what fails, re-running the failing command after each fix to confirm it helped.

```
npm run build            # TypeScript + docgen (regenerating README is expected)
npm run verify:android   # ./gradlew clean build test in android/
cd example-app && npx cap sync && cd android && ./gradlew clean assembleDebug
npm run lint             # only if cheap; ignore failures in untouched files
```

Do not create a pull request unless all of these pass.

## Check these specifically

The tools are known to leave these behind. Investigate each and report your finding either way —
"checked, nothing wrong" is a useful answer.

- **Skipped tool steps.** The plugin migrator logs `Unable to find <path>` warnings when this
  plugin's layout differs from what it assumed. Those steps silently did not happen.
- **Version skew between the two tools.** They pin Capacitor versions independently and can
  disagree. Compare what the plugin's `package.json` requires against what the example app
  installed.
- **Pre-release dependencies.** If either tool pointed at a `next`/alpha/beta tag, say so plainly —
  it decides whether this is mergeable at all.
- **Settings removed rather than updated.** If a property vanished from the diff, confirm the
  removal is intentional for the new toolchain. Note that a *library* and an *app* legitimately
  differ here — do not assume a setting dropped from the plugin should also be dropped from the
  example app.
- **Dependencies that are now unused**, or still declared but no longer resolvable.

## iOS

This runner is Linux. **You cannot build or test iOS.** List every iOS change the tools made —
`Package.swift`, podspec, `Podfile`, deployment targets, Swift sources — under manual verification
and state clearly that they are **unvalidated**. Never claim an iOS build passed.

## Pull request

Only when the TypeScript build, the Android plugin build and tests, and the example app build all
pass. Create it as a **draft**. Write for a maintainer deciding whether to trust this. Include:

- **Tools run** — both, with exact versions/specs.
- **What the tools changed** — grouped by area (dependencies, Android/Gradle, iOS, tooling), not a
  raw file dump.
- **What you fixed on top** — each with the real error message that motivated it. If you fixed
  nothing, say so; that is a good result.
- **Validation performed** — exact commands and results. Never claim a command you did not run.
- **Findings from the checklist above** — including the ones that came back clean.
- **Manual verification needed** — all iOS changes, plus runtime location permissions and real
  device behaviour, which no build here covers.
- **Anything unresolved**, stated plainly.

Do not overstate confidence. This is a starting point for review, not a finished change.

${{ inputs.additional_instructions }}
