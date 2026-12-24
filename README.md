# LahLah OPC for Android

<p><a href="https://play.google.com/store/apps/details?id=com.tertiaryinfotech.tertiaryplannerapp"><img alt="Get it on Google Play" src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" height="80"></a></p>

LahLah OPC (OPC = One Person Company) is a planner plus a **workforce**: you define a team of
AI agents and people, an org chart, and how the agents work together, and then you give them
work. It was called LahLah Plan up to version 3.2; the planner is still here.

![Target SDK](https://img.shields.io/badge/target%20SDK-36-3DDC84?logo=android&logoColor=white)
![Min SDK](https://img.shields.io/badge/min%20SDK-24-3DDC84?logo=android&logoColor=white)

Package `com.tertiaryinfotech.tertiaryplannerapp` · version 4.0 (versionCode 4)

The same app on other platforms:

| Platform | Repository |
|---|---|
| iPhone, iPad and Mac | <https://github.com/alfredang/lahlahopc> |
| Android (this one) | <https://github.com/alfredang/lahlahopc_android> |
| Windows | <https://github.com/alfredang/lahlahopc_windows> ([download the installer](https://github.com/alfredang/lahlahopc_windows/releases/latest/download/LahLah-OPC-Setup.exe)) |

All of them follow one spec, [`docs/WORKFORCE-SPEC.md`](docs/WORKFORCE-SPEC.md), so a team
file exported from one imports into any other.

<p align="center">
  <img src="store/screenshots/1-team.png" alt="Team" width="16%">
  <img src="store/screenshots/2-org-chart.png" alt="Org chart" width="16%">
  <img src="store/screenshots/3-board.png" alt="Kanban board" width="16%">
  <img src="store/screenshots/4-run.png" alt="A run with its hand-offs" width="16%">
  <img src="store/screenshots/5-plan.png" alt="Planner" width="16%">
  <img src="store/screenshots/6-about.png" alt="About" width="16%">
</p>

## Features

### Workforce

- **Team**: agents and people, each with a name, role and manager. Add, edit, duplicate,
  delete, and switch a member off without removing it.
- **Org chart**: the team as a tree by manager. Tap a member to edit it.
- **Agent editor**: instructions, model provider and model (with "Load models"), effort for
  Claude, tools (planner, team board, MCP connectors), skills, schedules and webhooks.
- **Three ways to work**
  - *Hub & Spoke*: the coordinator takes the task, delegates to its direct reports and
    combines their answers.
  - *Kanban*: tasks become cards. The coordinator sorts new cards, agents work on the cards
    assigned to them, and finished cards wait in Review for a person.
  - *A2A*: you pick the agent, and every agent can message any other member.
- **Runs**: a history of every run with its tool steps and nested hand-offs, and a
  "Report a problem with this answer" action.
- **Connectors**: remote MCP servers over Streamable HTTP, with a Test button that lists
  the server's tools.
- **Skills**: reusable instructions you switch on per agent.
- **Schedules**: every N minutes, daily, weekly or a five-field cron line.
- **Webhooks**: outgoing, signed with `X-LahLah-Signature` when a secret is set. Incoming
  webhooks are shown but run on the desktop apps only.
- **Team file**: export and import `workforce.json`. Unknown fields are kept.

### Model providers

Agents call the provider you choose with **your own API key**: Claude, OpenAI, DeepSeek, GLM,
Kimi or OpenRouter. Each has a base URL you can change. Claude offers its four built-in model
ids; every other provider has no built-in list, so you type a model id or load the list from
the provider. Keys are encrypted with the Android Keystore and never leave the phone except
to that provider. The app asks for agreement before the first model call.

### Planner

- **Assistant chat** and **voice capture**: say or type "Lunch with Sam tomorrow at 1pm" and
  it becomes an appointment; "Buy groceries" becomes a to-do. Dates and titles are worked
  out on the device.
- **Plan**: to-dos and appointments in one list; tap to edit.
- **Calendar**: a month view with a dot on busy days and the day's appointments.
- **Archive**: checked items move here; uncheck to restore.
- Agents with the planner tool can read these items and add new ones.

## What runs in the background

| When | What runs |
|---|---|
| A task you start (Hub & Spoke, A2A) | Runs at once, whatever the settings. |
| App open, "Run agents on this device" on | Due schedules and the Kanban dispatcher, every 15 seconds. |
| App closed, "Run agents on this device" on | A WorkManager job, about every 15 minutes and only with a network connection, runs due schedules and the dispatcher. Android decides the exact time and can delay it (Doze, battery saver, app standby). A run that takes longer than the time Android gives the job is cut off and shows as failed. |
| "Run agents on this device" off (the default on phones) | No schedules and no dispatcher. Cards wait for a device that has it on. |

Incoming webhooks never run on Android.

## Tech stack

![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white)
![Room](https://img.shields.io/badge/Room-SQLite-3DDC84?logo=android&logoColor=white)
![Gradle](https://img.shields.io/badge/Gradle-8.11-02303A?logo=gradle&logoColor=white)

- **UI**: Jetpack Compose and Material 3, five bottom tabs (Assistant, Plan, Calendar,
  Workforce, More).
- **Planner data**: Room (SQLite).
- **Claude**: the official Anthropic Java SDK (`com.anthropic:anthropic-java`), with a
  manual tool loop on the Messages API.
- **Other providers**: OpenAI-compatible chat completions over OkHttp.
- **MCP**: a small Streamable HTTP client (JSON-RPC, JSON or SSE answers) over OkHttp.
- **Team file**: `kotlinx-serialization-json` as a JSON tree, so unknown fields survive.
- **Secrets**: AES-256-GCM with a key held in the Android Keystore.
- **Background**: WorkManager.
- **Build**: Gradle version catalog, KSP for Room, core library desugaring (`java.time` on
  API 24 and 25), R8-minified release, signed AAB.

## Architecture

```
app/src/main/java/com/tertiaryinfotech/plannerapp/
├── MainActivity.kt, PlannerViewModel.kt
├── data/       PlannerItem, PlannerDatabase              the planner (Room)
├── logic/      SmartParser, IntentAssistant              on-device date and intent parsing
├── speech/     SpeechRecognizerManager
├── workforce/                                            no Android UI in here
│   ├── model/     Team.kt       team file model, each type keeps unknown fields
│   │              TeamOps.kt    validation, org chart rules, board rules, starter team
│   │              Schedules.kt  cron and next-run maths
│   ├── provider/  Providers.kt, AnthropicGateway.kt (SDK), OpenAiGateway.kt
│   ├── mcp/       McpClient.kt
│   ├── engine/    Engine.kt (agent loop and tools), Dispatcher.kt (board and schedules),
│   │              Prompts.kt, PlannerTools.kt, Webhooks.kt, Ports.kt (stores)
│   └── store/     AndroidStores.kt (Keystore secrets, settings, Room port),
│                  Workforce.kt (the device's workforce and the WorkManager job)
└── ui/         RootScreen, AssistantScreen, PlannerScreen, CalendarScreen, ArchiveScreen,
                FeedbackScreen, AboutScreen, theme/
                workforce/  WorkforceScreen, TeamScreen (team and org chart), MemberEditor,
                            WorkScreen (modes and board), RunsScreen, ConnectorsSkills,
                            SettingsScreen, WorkforceViewModel
```

## Getting started

```bash
# Requirements: JDK 17, Android SDK (compileSdk 36)
./gradlew :app:testDebugUnitTest      # unit tests, including every test vector in the spec
./gradlew :app:assembleDebug          # debug APK
./gradlew :app:bundleRelease          # signed release AAB (needs keystore.properties)
```

Run on any device or emulator with API 24 or newer.

The tests use local stubs (MockWebServer) for the model providers and MCP. They make no
real API calls and need no API key.

`./gradlew :app:assembleDebug -PqaMinify` builds the debug variant shrunk exactly like
release. Only the debug build allows plain HTTP, and only to `10.0.2.2`, `localhost` and
`127.0.0.1`, so a model or MCP stub on the development machine can be reached from the
emulator. The release build is HTTPS only.

Release signing reads `keystore.properties` (git-ignored):

```properties
storeFile=../keystore/plannerapp-release.jks
storePassword=…
keyAlias=plannerapp
keyPassword=…
```

## Permissions

- `INTERNET`: agents call the model provider, connectors and webhooks you set up.
- `RECORD_AUDIO`: voice capture, asked for when you first dictate.
- WorkManager adds `ACCESS_NETWORK_STATE`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED` and
  `FOREGROUND_SERVICE` through its own manifest, for the background job.

No advertising ID, no analytics, no account.

## Store assets

`store/` holds the Play listing: `listing.json` (title and descriptions), the 512 x 512 icon,
the 1024 x 500 feature graphic and phone screenshots taken on the emulator.
`scripts/play_release.py` uploads them with the AAB.

## Developer

**Tertiary Infotech Academy Pte. Ltd.** · [tertiaryinfotech.com](https://www.tertiaryinfotech.com) ·
[Privacy](https://www.tertiaryinfotech.com/privacy) · [Terms](https://www.tertiaryinfotech.com/terms)

## Acknowledgements

- [Jetpack Compose](https://developer.android.com/jetpack/compose) and
  [Material Design 3](https://m3.material.io/)
- [Anthropic Java SDK](https://github.com/anthropics/anthropic-sdk-java)
- [Model Context Protocol](https://modelcontextprotocol.io/)
