# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

LahLah OPC (One Person Company) for Android is a planner (Tasks, Schedule, Projects) plus a workforce: a team of AI agents and people with an org chart, run in Hub & Spoke, Kanban or A2A mode. Kotlin 2.0, Jetpack Compose, Material 3, Room, WorkManager. There is no backend of ours: agents call the model provider the user chooses (Claude, OpenAI, DeepSeek, GLM, Kimi, OpenRouter) with the user's own API key, plus the MCP connectors and webhooks the user sets up. The iOS and Mac twin is `../../iOS/lahlahopc`; a Windows version also exists. The app was Tertiary Planner (1.0) and LahLah Plan (3.2) before 4.0.

## Identity (never change)

- applicationId `com.tertiaryinfotech.tertiaryplannerapp`.
- namespace and Kotlin package `com.tertiaryinfotech.plannerapp` (differs from the applicationId). `rootProject.name` is `LahLahOPC`.
- Published on the corporate Google Play account only. The shared service account gets 403 on the personal one.
- Always write "LahLah OPC" (two capital Ls).

## Commands

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"
./gradlew :app:assembleDebug
./gradlew :app:assembleDebug -PqaMinify   # debug variant shrunk exactly like release
./gradlew :app:testDebugUnitTest
./gradlew :app:testDebugUnitTest --tests "com.tertiaryinfotech.plannerapp.workforce.SchedulesTest.dailyBeforeAndAtTheTime"
./gradlew :app:lintDebug
./gradlew :app:bundleRelease              # needs keystore.properties
python3 scripts/play_release.py --track production --dry-run   # then without --dry-run
python3 scripts/play_release.py --status
```

- Unit tests are JVM only (`app/src/test`): the workforce engine, team file, schedules, MCP, webhooks, the Anthropic gateway and `logic/HomeSummary`. They use MockWebServer stubs, make no real API calls and need no key. There are no instrumented tests.
- `play_release.py` flags: `--track`, `--aab`, `--dry-run`, `--status`, `--skip-listing`, `--skip-bundle`, `--release-status` (`draft` for a never-published app). It uses `~/.config/tertiary/play-publisher.json` (override with `SUPPLY_JSON_KEY`) and uploads `store/listing.json`, `store/play-icon-512.png`, `store/feature-graphic.png` and everything in `store/screenshots/`.

## Architecture

- `docs/WORKFORCE-SPEC.md` is the shared spec for all platforms: the `workforce.json` team file, coordinator rules, schedules, MCP, webhooks and the UI. Where the spec and this app disagree, the spec wins. Its section 10 test vectors must pass in the unit tests. A team file exported here must import on the other platforms, so every model type keeps unknown fields.
- `workforce/` has no Android UI in it and is what the JVM tests cover:
  - `model/`: `Team.kt` (team file as a JSON tree), `TeamOps.kt` (validation, org chart and board rules, starter team), `Schedules.kt` (cron and next-run maths).
  - `provider/`: `AnthropicGateway` (official `com.anthropic:anthropic-java` SDK, manual tool loop on the Messages API) and `OpenAiGateway` (OpenAI-compatible chat completions over OkHttp) behind `Providers.kt`.
  - `mcp/McpClient`: Streamable HTTP, JSON-RPC, JSON or SSE answers.
  - `engine/`: `Engine` (agent loop and tools), `Dispatcher` (Kanban board and schedules), `PlannerTools`, `Webhooks`, `Prompts`, and `Ports.kt` (the store interfaces the engine depends on).
  - `store/`: `AndroidStores.kt` implements the ports (secrets with AES-256-GCM under an Android Keystore key, settings, the Room port); `Workforce.kt` wires the device's workforce and the WorkManager job.
- Planner: `data/` is Room, database version 2 with `MIGRATION_1_2` (adds `projects` and `planner_items.projectId`). `logic/SmartParser` and `IntentAssistant` parse dates and intent on the device. `PlannerViewModel` holds planner state.
- UI: `MainActivity` hosts `ui/RootScreen` with four tabs (Workforce first, then Projects, Tasks, Schedule). `ui/workforce/WorkforceViewModel` holds workforce state, including the consent asked before the first model call.
- Background: with "Run agents on this device" on, due schedules and the dispatcher run every 15 seconds while the app is open and in a 15-minute WorkManager job when it is closed. The setting is off by default on phones. Incoming webhooks never run on Android.
- Config: no BuildConfig fields beyond the version, and nothing read from `local.properties`. API keys are entered by the user in Settings. Release signing reads the gitignored `keystore.properties` (keys `storeFile`, `storePassword`, `keyAlias`, `keyPassword`); the keystore is in the gitignored `keystore/` folder.

## Gotchas

- The release build is R8-minified with resource shrinking. `-PqaMinify` exists so the shrunk app can be tested against local stubs: only the debug build allows plain HTTP, and only to `10.0.2.2`, `localhost` and `127.0.0.1` (`app/src/debug/res/xml/network_security_config_debug.xml`). Release is HTTPS only.
- `proguard-rules.pro` carries a `-dontwarn` for the Anthropic SDK's AutoValue annotation, and `packaging` excludes `META-INF/native-image/**`. Keep both when bumping the SDK.
- Core library desugaring is on for `java.time` on API 24 and 25 (minSdk 24).
- Room has `exportSchema = false`. A schema change needs a new migration that keeps every existing item.
- The copy of `docs/WORKFORCE-SPEC.md` here currently differs from the one in `../../iOS/lahlahopc/docs/`. Compare the two before changing behaviour that the spec covers.
- Release notes are the bullets of the top `CHANGELOG.md` entry up to its `### Play submission` heading, cut at 495 characters. Record each submission under that heading.
- Any screen that shows AI output needs the "Report a problem with this answer" action (the spec notes Google Play requires it for AI apps).
- `.claude/skills/` in this repo is tracked in git (project copies of the Android release and design skills).
