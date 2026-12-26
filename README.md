# LahLah OPC for Android

<p><a href="https://play.google.com/store/apps/details?id=com.tertiaryinfotech.tertiaryplannerapp"><img alt="Get it on Google Play" src="https://play.google.com/intl/en_us/badges/static/images/badges/en_badge_web_generic.png" height="80"></a></p>

LahLah OPC (OPC = One Person Company) is a planner plus a **workforce**: you define a team of
AI agents and people, an org chart, and how the agents work together, and then you give them
work. It was called LahLah Plan up to version 3.2; the planner is still here, as the Tasks,
Schedule and Projects tabs.

![Target SDK](https://img.shields.io/badge/target%20SDK-36-3DDC84?logo=android&logoColor=white)
![Min SDK](https://img.shields.io/badge/min%20SDK-24-3DDC84?logo=android&logoColor=white)

Package `com.tertiaryinfotech.tertiaryplannerapp` · version 4.0 (versionCode 5)

The same app on other platforms:

| Platform | Repository |
|---|---|
| iPhone, iPad and Mac | <https://github.com/alfredang/lahlahopc> ([download for Mac](https://github.com/alfredang/lahlahopc/releases/latest/download/LahLah-OPC.dmg)) |
| Android (this one) | <https://github.com/alfredang/lahlahopc_android> |
| Windows | <https://github.com/alfredang/lahlahopc_windows> ([download the installer](https://github.com/alfredang/lahlahopc_windows/releases/latest/download/LahLah-OPC-Setup.exe)) |

All of them follow one spec, [`docs/WORKFORCE-SPEC.md`](docs/WORKFORCE-SPEC.md), so a team
file exported from one imports into any other.

<p align="center">
  <img src="store/screenshots/1-home.png" alt="Home: key numbers and the organisation chart" width="16%">
  <img src="store/screenshots/2-reminders-opportunities.png" alt="Home: key reminders and key opportunities" width="16%">
  <img src="store/screenshots/3-projects.png" alt="Projects" width="16%">
  <img src="store/screenshots/4-tasks.png" alt="Tasks" width="16%">
  <img src="store/screenshots/5-board.png" alt="Kanban board" width="16%">
  <img src="store/screenshots/6-run.png" alt="A run with its hand-offs" width="16%">
</p>

## Navigation

Four bottom tabs, in this order: **Workforce** (the start tab), **Projects**, **Tasks** and
**Schedule**. The Workforce tab has seven areas: Home, Work, Team, Runs, Connectors, Skills
and Settings. The three-dot menu in its top bar opens Assistant, Archive, Feedback and About
(Privacy and Terms are on About).

## Features

### Home

The first thing the app shows, top to bottom:

- **Three numbers**: AI agents (agent members that are switched on), Projects, and Pending
  tasks (to-dos that are not done and not archived). Tap one to open Team, the Projects tab
  or the Tasks tab.
- **Organisation chart**: the team as a tree by manager. Tap a member to edit it.
- **Key reminders**: at most five lines, worked out on the phone with no model call: one
  line for everything overdue, then today's appointments with their times, then the next
  dated items in the coming seven days.
- **Key opportunities**: the answer of the latest opportunity scan. "Ask <coordinator> to
  scan" sends the coordinator a fixed task that starts with `Opportunity scan:` as a normal
  run, with the same consent and the same errors as any other task.

### Workforce

- **Team**: agents and people, each with a name, role and manager. Add, edit, duplicate,
  delete, and switch a member off without removing it.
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

### Tasks, Schedule and Projects

- **Tasks**: to-dos first, then appointments, in one list; tap to edit.
- **Schedule**: a month view with a dot on busy days and the day's appointments.
- **Projects**: a project has a name, and a to-do or appointment belongs to at most one
  project. The list shows each project's pending tasks and next date; open a project to add
  and check off its items. Deleting a project keeps its items and takes them out of it.
- **Assistant chat** and **voice capture**: say or type "Lunch with Sam tomorrow at 1pm" and
  it becomes an appointment; "Buy groceries" becomes a to-do. Dates and titles are worked
  out on the device.
- **Archive**: checked items move here; uncheck to restore.
- Agents with the planner tool can read these items, with the project each belongs to, and
  add new ones, into a project when they name one.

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

- **UI**: Jetpack Compose and Material 3, four bottom tabs (Workforce, Projects, Tasks,
  Schedule).
- **Planner data**: Room (SQLite), database version 2. Migration 1 to 2 adds the `projects`
  table and `planner_items.projectId`, and keeps every existing item.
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
├── data/       PlannerItem (with Project), PlannerDatabase   the planner (Room)
├── logic/      SmartParser, IntentAssistant              on-device date and intent parsing
│               HomeSummary                               key reminders, the opportunity scan, project rows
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
└── ui/         RootScreen (the four tabs), ProjectsScreen, PlannerScreen (Tasks),
                CalendarScreen (Schedule), AssistantScreen, ArchiveScreen, FeedbackScreen,
                AboutScreen, theme/
                workforce/  WorkforceScreen, HomeScreen, TeamScreen (team and org chart),
                            MemberEditor, WorkScreen (modes and board), RunsScreen,
                            ConnectorsSkills, SettingsScreen, WorkforceViewModel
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
