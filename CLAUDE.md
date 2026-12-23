# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

A Bukkit Minecraft plugin (`org.pale.gemininpc.Plugin`), built against `paper-api` 1.21.5 for a Paper server (Paper-only API may be used, so it needn't run on plain Spigot; it's still an ordinary `plugin.yml` plugin, not a `paper-plugin.yml` one), that adds a Citizens2 NPC trait giving NPCs LLM-driven conversation (Gemini via Google's API, or a local Ollama/Gemma model). It optionally interoperates with the Sentinel trait (guard/follow) and the JCFUtils plugin (region lookup). See README.md for full end-user/admin documentation (commands, persona file format, templating system, actions, waypoints) — it's kept up to date and is the primary reference for behavior, not just setup.

## Build

- `mvn clean install` (this is the Maven `defaultGoal`, so plain `mvn` also works) — produces a shaded jar at `target/gemininpc-0.0.2.jar`.
- `copy.bat` copies the built jar, and everything in `exampleconfig/` except `config.yml`, to a specific developer's local test server (`d:\mc\plugins\` and `d:\mc\plugins\GeminiNPC\`) — not portable, ignore unless asked about it. `exampleconfig/` mirrors the plugin's data folder and is the master copy of the personae, quests and templates: edit them in the repo, not on the server. `config.yml` is skipped because the server's copy holds the real API key; the repo's has a placeholder, so never copy the server's `apikey` into the repo.
- Source layout is non-standard: `<sourceDirectory>` is `src` directly (i.e. `src/org/pale/...`, not `src/main/java/org/pale/...`).
- Compiles against Java 21.

### Local system-scoped dependencies

Three plugin jars are consumed via Maven `system` scope with `systemPath` pointing at the project root, and must be present there to build: `Citizens-2.0.38-b3814.jar`, `Sentinel-2.9.2-SNAPSHOT-b527.jar`, `jcfutils-1.1.2.jar`. These are third-party/companion-plugin jars, not build artifacts — don't delete them, and don't expect them to resolve from Maven Central.

The shade plugin explicitly excludes these (and Paper/Spigot/Bukkit) from the final jar, since the target server already provides them — only GeminiNPC's own code and the langchain4j/basis-template/gson etc. dependencies get shaded in.

## Tests

JUnit 5 tests live in `./test` (e.g. `test/StringSplitTest.java`, `test/org/pale/gemininpc/quests/QuestLoadTest.java`), **not** `src/test/java`. The pom sets `<testSourceDirectory>test</testSourceDirectory>`, so `mvn test` runs them, and so does the default `clean install` (a failing test fails the build). Tests that read fixture files use paths relative to the project root, e.g. `exampleconfig/quests/banner.yml`.

Quest loading (`Quest`) doesn't need the plugin running: warnings go into a list passed to the constructor rather than through `Plugin.log`, which would fail outside a server.

## Architecture

### Plugin lifecycle and singletons

`Plugin` (extends `JavaPlugin`) is a hard singleton (constructor throws if instantiated twice) reachable via `Plugin.getInstance()`. On `onEnable()` it: verifies Citizens2 is present, registers `GeminiNPCTrait` with Citizens' trait factory, builds the `Model` (LLM client) from config, loads personae/templates, and installs `ChatEventListener`. It also schedules an infrequent repeating task that nudges one random "chatter" NPC via `updateInfrequent()` so idle NPCs occasionally emit unprompted behavior (rate-limited per-NPC).

Two independent reflection-based registries provide the plugin's two extension points, both scanning methods alphabetically via `CommandRegistry.sortedMethods`:
- **`@Cmd`** (`commands/`) — methods on `Plugin` (and any other registered handler) become `/gemini <subcommand>` commands. `CommandRegistry` handles arg-count/permission/"needs a selected NPC" checks before invoking; `CallInfo` wraps the sender/args/selected-NPC for the handler.
- **`@Action`** (`actions/`) — methods on `Actions` become actions the *LLM itself* can trigger by naming them in its structured response (grouped by `group=`, e.g. `default`, `waypoints`, `sentinel`, `writer`). `ActionRegistry.handleAction` parses `"actionname args..."` out of the model's response and invokes the matching method with an `ActionInfo`. Which groups are even offered to a given NPC is decided by the `{{actions("groupname")}}` template calls inside the `common` template (see Templating below) — e.g. gated behind `{{if isSentinel}}`/`{{if hasWaypoints}}`.

### Per-NPC state: GeminiNPCTrait

Each NPC with the trait gets its own `GeminiNPCTrait` instance holding, lazily created on first use and torn down by `reset()` (called on `/gemini reload` or a persona change):
- `Chat` — the NPC's link to the LLM (`ai/Chat.java`). It keeps a separate **conversation per player** (the "partner" of each exchange), each an `AiServices` responder over a `ChatModel` with its own `MessageWindowChatMemory`, seeded with the NPC's fully-rendered system instruction. After each exchange, the input and reply text (not the context or action) are also added to the memory of other real players within earshot, so each player's memory holds what they actually heard and nothing said to others in their absence. Conversations are dropped after 30 minutes unused, at most 20 per NPC. The model is expected to return structured JSON matching `Chat.Response` (`player`, `text`, `action` fields) — this is what lets one LLM turn both "say something" and "perform an action" at once.
- `ContextBuilder` (`ai/ContextBuilder.java`) — builds the JSON "context" object sent with every turn (time/weather, JCFUtils region, waypoint proximity, nearby real players, light levels, combat/Sentinel health+guard state, inventory, and the persona's `current-state` template). It's built on the main thread; `Chat` sends only the **diff** since that conversation's last turn (via `utils/Json.getDifferences`) to save tokens. The diff never reports a removed key, so anything that must be able to disappear (e.g. quest guidance) has to be kept as a single always-present value.
- `TemplateFunctions` (`utils/TemplateFunctions.java`) — per-NPC template function bindings (`choose`, `pick`, `exclude`, `random`, `get`/`set` on a private NPC map, `getother`/`setother` on another NPC's map, `map`/`mapset`/`list`/`listadd` on plugin-global collections, `has`, `at`, `actions`). Holds a PRNG seeded from the NPC's name (or an explicit seed) so randomized persona choices are stable across restarts.
- Tools (`tools/`) — `@Tool` objects (langchain4j) the model can call mid-turn to ask about the world, e.g. `ChestTools` (`nearby_chests`, `search_chests`), and `RegionTools` (`list_places`, `directions_to_place`) for JCFUtils regions; the text they return is built by Bukkit-free classes (`ChestSummary`, `Places`, `Directions`) so it can be unit tested. `NPCTools` makes them (each an `ITool`, whose `getInstructions()` go into the persona template as `tool_instructions`) for the groups a YAML persona lists under `tools:`, when `GeminiNPCTrait.getSystemInstructions` renders the persona; and `Chat` gives them to each conversation's `AiServices`, which runs the call → result → reply loop. They run on the request's background thread, so they read the world through `NPCTools.onMainThread` (Bukkit `callSyncMethod` with a timeout). Gemini only (`Model.supportsTools`). Tool results are resent with every later request, so keep them short; `NPCTools` answers a repeated call in the same turn with a "stop" message instead of rerunning it, and `Chat.respond` restores a conversation's memory if a turn fails, so a failed tool loop leaves nothing behind.
- `Waypoints` (`waypoints/`) — named locations + descriptions, used both for context ("you are near X") and for LLM-driven navigation (the `go` action / `/gemini go`).

`respondTo(player, utterance)` is the single entry point that talks to the LLM: it's invoked from chat proximity+facing checks (`Plugin.handleMessage`), NPC-right-click gives, shop purchases (batched via a short timer, `checkPurchaseTimer`), damage/kill events, arrival greets (`processGreet`), and the infrequent idle nudge. On the main thread it picks the partner (the player behind the call, or for idle turns, events and NPC speakers the nearest real player), the other players in earshot, and builds the context. It then runs the actual model call on a background `Thread` and pushes the parsed `Chat.Response`, with the partner, onto a `ConcurrentLinkedQueue`; the per-tick `update()` (called from `run()`, throttled to ~0.5 Hz via `MAXTICKINT`) drains that queue back on the main thread and calls `processResponse` to speak the text and dispatch any `action` through `ActionRegistry`. This queue hop is what keeps the blocking LLM call off the server's main thread.

`ChatEventListener` (not `GeminiNPCTrait`) owns all Bukkit event hooks that aren't NPC-trait callbacks — chat, right-click, damage/death tracking (including re-attributing arrow damage to the shooter), navigation complete/cancel, and shop purchases.


### Global waypoints and pathfinding

The mapper project (`D:\mc\mapper`, `/media/sf_d/mc/mapper` from the Linux VM) builds a graph of walkable paths from the world and writes `navgraph.json` for this plugin to route NPCs on. **The shared file formats are defined in `D:\mc\mapper\INTERFACES.md`. Read it before writing code that loads `navgraph.json` or touches the mapper's waypoints, and don't change those formats from here:** the mapper owns them, and a change starts there and is recorded in `INTERFACES.md`. `waypoints/NavGraph` (Bukkit-free, unit tested) loads the whole file, from config `navgraph.file`, into `Plugin.navGraph`; so far only its waypoints are used (stage 1), and routing over the graph is still to come. `TODO.md` in the mapper tracks the work. In outline:

- `navgraph.json` (format version 1; check `version` and refuse one you don't know) holds nodes, edges with `via` points and door positions, and global named waypoints linked to edges. All parts of the graph are kept, tagged with `part`; nodes in different parts aren't connected.
- `navgraph.json` covers one world, named in its top-level `world` (Bukkit's `World.getName()`, e.g. `world`). Don't route an NPC in any other world on it. `NavGraph.world` holds it (`world` for an older file without it); `Waypoints` refuses to import a global waypoint into, or `go` to one with, an NPC in another world.
- Intended routing: walk to the nearest point on the graph with Citizens' own pathfinding, run A* over the nodes and edges (an edge's `length` is never less than the straight distance, so straight-line distance is an admissible heuristic), then walk the route hop by hop through the `via` points, none more than 20 blocks apart. Citizens' pathfinding range on this server is 75 blocks (`default-range-blocks`), and its config advises short segments, which is why hops are short. `Navigator.setTarget(Iterable<Vector>)` can take a whole precomputed path.
- **Doors:** about a third of the edges go through a door, and the network falls apart without them, so NPCs following routes must open doors. The server's Citizens config has `open-doors: false`. Edges list their `doors` and `ironDoors` (iron doors need redstone).
- **Positions differ:** the mapper's positions are the block stood on, so the feet are at `y + 1`. This plugin's own `Waypoint` stores the feet block (`loc.getBlockY()`), so convert when mixing them.
- **Global waypoints:** every JCFUtils region has a region waypoint, named after the region, and other waypoints can be added in the mapper's viewer. Each has a permanent `id`; store that, not the name, which can change. An NPC knows only those imported into it (`/gemini wpimport`): `Waypoints` saves just their ids (`globalwaypoints` in the Citizens saves file) and `resolveGlobals` turns them into `Waypoint`s (with `globalId` set) on NPC load and `/gemini reload`, so renames and moves in the mapper reach every NPC. They have no `desc` yet (region descriptions come from JCFUtils), can't be edited here, and `go` refuses one beyond `Waypoints.DIRECT_RANGE` until routing exists.
- **Editing waypoints in game:** the design was settled on 2026-12-23. It's in `INTERFACES.md` under `waypoint-edits.json`, and the mapper side is done. In outline: GeminiNPC writes only `plugins/GeminiNPC/waypoint-edits.json`, atomically, through a temporary file and a rename. It holds one entry per waypoint `id`, with the changed fields and a UTC `modified`. The mapper merges entries into `waypoints.json`, latest `modified` winning. GeminiNPC drops an entry once its loaded `navgraph.json` shows it merged or beaten, by the three rules in `INTERFACES.md`, which use the waypoints' `modified` and the top-level `deleted` list. Until then GeminiNPC applies the entry over `navgraph.json` itself. In game, region waypoints can only be moved or described. Global waypoints now have `desc`.
- Users of this plugin may not have JCFUtils, so `navgraph.json` is self-contained; don't make routing depend on JCFUtils.




### Personae and templating

Persona system instructions are rendered **once**, when a `Chat` is first created for an NPC (or after a persona/gender change resets it) — not per-turn. The `current-state` template (optional, YAML personae only) is the one exception: it's re-rendered on every turn as part of the context, for personality aspects that should drift.

Templating is the `io.marioslab.basis.template` engine (`ai/Persona.java`). A single static `TemplateLoader.MapTemplateLoader` (`Persona.tl`) is preloaded at config-load time with every file from `common-template-directories` plus `common-templates` config entries, so persona strings can `{{include "name"}}` them. Persona files are plain text or YAML, decided by the file name: only a `.yml` file is YAML (`string`, `default-gender`, `template-values`, `npc-map` initial values, `current-state`, `yaml-files` for extra data pulled from the plugin data folder, `groups`, `tools`, and `speaks-first: false` to stop greetings and idle remarks); anything else, e.g. `personae/prune`, is used as the persona string as it stands, so it mustn't contain YAML syntax. After rendering the persona string itself, it's re-injected as the `persona` variable and rendered again through the `common` template — that's where the JSON envelope (including the `actions` map, built from whichever `{{actions("group")}}` calls fire) gets assembled around it. See README.md's "Templating" and "What is sent" sections for the exact variable/function list and JSON shape — don't reverse-engineer it from code when the README already documents it.

### Quests (in progress on `feature/quests`)

`QUESTS_TODO.md` tracks what's done and what's left; it's the place to look before working on quests. The example quest is `exampleconfig/quests/banner.yml`. In outline:
- `quests/Quest.java` loads one quest file (facts, triggers, participants with their `when:`/`prompt:`/`actions:`, objectives, `complete-when`). Errors are `QuestException`s whose message says where in the file the problem is; warnings go into a list passed in, so loading doesn't need the plugin.
- `quests/expr/` is the expression language used by `when:`, `done:` and `complete-when`.
- `quests/triggers/` holds triggers (an `on:` condition plus a `do:` list) and the `TriggerEvent`s they respond to. `quests/actions/` holds `ActionList`, the reusable `do:` list (one-key maps such as `- set: f`) used by triggers and NPC quest actions, and later `on-complete`.
- `QuestRegistry` holds the loaded quests by ID (`Plugin.quests`, rebuilt on each config load) and does the checks that need several quests or the NPC list. `QuestNPCs` resolves a name used in a quest to NPCs: a group (from a persona's `groups:` or config's `npc-groups:`), else the NPC with that name, else the one NPC using that persona.
- Persona/quest split: personae hold only an NPC's public face and cover stories; each secret goes in the quest's stage prompt where the NPC may use it, because an LLM can't reliably keep a secret that's in its prompt. See the comment above `participants:` in `banner.yml`.

### Config

`config.yml` (loaded into `exampleconfig/config.yml` as a documented example) drives model selection (`model.model` — presence of `"gemini"` vs `"gemma"` in the name picks `GoogleAiGeminiChatModel` vs `OllamaChatModel` in `ai/Model.java`), persona/template/common-template/quest directory lists, default gender/respond-probability, and the `texts` map used for user-facing strings (`Plugin.getText`). Only some of config is reloadable via `/gemini reload` (model + personae + templates + quests); see the comment in `Plugin.loadConfigAndCreateModel`/`loadConfig` for the split.