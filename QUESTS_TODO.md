# Quests: still to do

What remains on `feature/quests`. The example quest ("The Ominous Banner") is
`exampleconfig/quests/banner.yml`. Edit it there: `copy.bat` copies it to the test
server's `quests` folder under the same name.

## Done

- An expression language for conditions in `quests/expr`, covering the lexer, Pratt parser,
  values and evaluator, with tests in `test/org/pale/gemininpc/quests/expr`.
- At load time, `when:`, `done:` and `complete-when` are parsed and each identifier is checked
  against the quest's `facts`, as are the facts named in `set:`.
- Loading of `id`, `title`, `scope`, `requires`, `facts`, `triggers`, `participants` (including
  their actions), `objectives` and `complete-when`, with tests in `QuestLoadTest`.
- A trigger framework (`Trigger`, `ITriggerCondition`, `TriggerEvent`) with two conditions,
  `give` and `read-book`. A trigger has a condition (`on:`) and a list of actions (`do:`).
- Reusable action lists in `quests/actions`. `ActionList` parses a list of one-key maps
  (`- set: f`) and runs them in order. Each action is an `IQuestAction` and gets an
  `ActionContext` holding the instance, the player and the triggering event (null when no
  trigger is involved). The only action so far is `set`, which sets one or more facts. Add new
  action types in `ActionList.parseAction`.

## The loader doesn't match the example file

Fix these first. As things stand they make the loader silently ignore parts of the quest, or
throw.

- [x] **Triggers are ignored.** `triggers:` is a YAML list, but `Quest.loadTriggers` reads it
      with `getConfigurationSection`, which returns null for a list. Use `getMapList` instead,
      as `loadNPCData` does.
- [x] **Rumours are ignored.** The example file now uses the format `Fact` expects:
      `rumours: { name: { spreads-to, text } }`.
- [x] **`scope: player` is ignored.** `Quest` reads a boolean `player_only` instead. Read
      `scope` as `player` or `world`, and reject any other value.
- [x] **`give "ominous banner" to ladychanter` will throw.** An ominous banner isn't a
      `Material`; it's a white banner with a particular pattern. Either match on the item's
      display name, lore or other item data, or document that `give` takes only a plain
      material name.
  - [x] Tested in game: a banner with its display name set to "Ominous Banner" matches.
        The vanilla name is a translatable component (`block.minecraft.ominous_banner`), so
        the display name is needed. Matching the banner pattern instead isn't worth the effort,
        but it does mean any item renamed in an anvil will match.
  - [x] Colour codes in the display name (`/jcf dname &6Ominous Banner`) no longer stop it
        matching: `GiveCondition` and `ReadBookCondition` strip them from both names.
- [x] **`read-book` trigger condition.** `ReadBookCondition` (`read-book NAME`) matches a
      `TriggerEvent.ReadBook` on the book's display name or title, ignoring case. `ChatEventListener`
      detects reading through `PlayerInteractEvent` (right-clicking a written book or book and
      quill in hand) and `InventoryOpenEvent` (opening a lectern), both of which call
      `bookRead`. Still to do:
  - [x] Join them up: `bookRead` fires a `TriggerEvent.ReadBook` (see "Firing triggers"
        below).
  - [x] `ReadBookCondition.check` calls `name.equalsIgnoreCase(...)` on the event's name, so a
        book with no display name will throw if `bookRead` passes null. Swap the comparison
        round or pass `""`.
  - [x] Colour codes are stripped from both names before comparing.
  - [x] A written book's title also matches: `TriggerEvent.ReadBook` carries both the display
        name and the title (null for a book and quill), and either can match. `bookRead` will
        need to pass both when it's joined up.
  - [x] Remove the debug code: the `snark` helper (unused), the logging in `bookRead`, and the
        unused imports (`Material`, `InventoryEvent`, `PlayerTakeLecternBookEvent`).
  - [x] The `read-book` parse error doesn't include the condition text; the `give` one does.
  - [ ] Test in game: books in either hand, sneak-clicking a block while holding a book, and
        lecterns. `PlayerInteractEvent` fires once per hand, so one click may fire twice; that's
        harmless while the only action is `set`.
- [x] **Facts named in `set:` are checked**, for both triggers and NPC actions, by
      `Quest.factNames`. `set:` can be a single fact or a list in both places.
- [x] **Validate the rest of the file at load time:**
  - [x] every `objectives[].done` and `complete-when` parses as an expression against the
    facts (`Quest.parseExpression`, which `when:` also uses);
  - [x] `requires` names quests that exist, and not the quest itself (a warning, from
    `QuestRegistry.checkRequires` once all quests are loaded);
  - [x] participant names are NPCs with the GeminiNPC trait, each a different NPC, and
    `give ... to NPC` names any NPC (warnings, from `QuestRegistry.checkNPCs`).
  - [x] How a quest name finds an NPC (`QuestNPCs.resolve`): the NPC with that name, ignoring
    case and colour codes; failing that, the NPC with that persona, if exactly one NPC has
    it. So `prune` finds "Prunesquallor". Names are resolved each time, not cached, so they
    follow renames and persona changes. `GiveCondition` uses this, and so must anything
    that later looks up participants (e.g. adding prompts).
  - [ ] Cycles in `requires` (a needs b, b needs a) aren't detected; neither quest could ever
    start.
- [x] `objectives` and `complete-when` are loaded into `Quest.objectives` and
      `Quest.completeWhen`. `complete-when` is optional; without it a quest is open-ended.
- [ ] Load `on-complete` as an `ActionList` (it's already written in that format in
      `banner.yml`); it's read nowhere yet. It needs the `give` action type, which needs the
      plugin (`start` probably isn't needed; see "Quest state" below). `ActionList` is constructed from a section and a key, so it can load
      the top-level `on-complete` directly.

## Wiring quests into the plugin

- [x] **Keep the loaded quests.** `Plugin.quests` is a `QuestRegistry` of quests by ID. It's
      rebuilt each time the config loads, including on `/gemini reload`.
  - The NPC check (`Plugin.checkQuestNPCs`) can't run when the quests load at startup,
    because Citizens hasn't loaded its NPCs yet. It runs on `CitizensEnableEvent` (in
    `ChatEventListener`) and after `/gemini reload`.
  - [ ] Test in game: check the warnings appear at startup and after `/gemini reload`, and
        not before Citizens has loaded. `/citizens reload` doesn't re-run the check.
- [x] **Decide what happens when a quest file is bad.** A bad file is now skipped with a
      warning such as `Quest file test.yml not loaded: participants.helga #2: when: expected a
      value but the expression ended, in "not"`, and the plugin carries on. As a
      `QuestException` passes up through the loader, `QuestException.in` adds where the problem
      is to its message. Also:
  - YAML syntax errors are reported with their line number. `loadConfiguration` used to
    swallow them, and the result was a misleading "no id".
  - `section` and `mapList` in `Quest` check the shape of values, which Bukkit used to drop
    silently. For example, `- give x` instead of `- on: give x` was ignored.
  - Unknown keys produce a warning, but the quest still loads.
  - Triggers with no action, and NPC conditions with neither `prompt:` nor `actions:`, are
    reported.
  - Unexpected exceptions, which are probably loader bugs, are logged with a stack trace.
  - Only `.yml` and `.yaml` files are loaded, so editor backups are skipped.
  - [x] Tests for broken files, in `test/org/pale/gemininpc/quests/QuestLoadTest.java`. It also
        checks that the example quest, `banner.yml`, loads with no warnings.
  - [x] A quest whose `id` is already used by another file isn't loaded; the first one is kept.
  - [x] `Plugin.processFilesInConfigDirectory`, which personae and templates also use: a missing
        directory no longer stops the whole config loading, and the `~` backup check now tests
        each file rather than the directory name.
- [x] **Quest state.** A quest is active for a player once every quest it `requires` is
      complete for them, and until its own `complete-when` is true. A quest with no
      `requires` is active from the start, and there's no separate start step
      (`QuestRegistry.isActive`, `activeQuests`, `activeInstance`).
  - State lives in `QuestStates` (`Plugin.questStates`), not in `Quest`, so it survives
    `/gemini reload`. It's keyed by quest ID and player UUID, or null for a world quest. An
    `Instance` is created the first time an active quest needs one, and brought up to date
    if the quest is reloaded with different facts: kept facts keep their values, new ones
    start false, and removed ones are dropped.
  - A player quest can require a world quest, and becomes active for everyone once the
    world quest is complete.
  - [ ] `on-complete: start: reunion` in `banner.yml` is now redundant: `reunion` would just
        `require` `banner`. Remove `start:` from the planned action types, unless a quest
        that only starts explicitly turns out to be needed (e.g. a `start: manual` setting).
- [x] **Persistence.** Quest state is saved in `plugins/GeminiNPC/queststate.yml`, keyed by
      quest ID, then player UUID (or `world`), with `completed` and the facts
      (`QuestStates.save`/`load`). `Plugin` loads it on enable (not on `/gemini reload`, which
      keeps what's in memory) and saves it on disable and after anything changes it: a trigger
      firing, or `/gemini quest set`/`reset`.
  - The file is written to a temporary file that then replaces it, so a crash can't leave
    it half-written.
  - State for a quest that isn't loaded (its file is missing or broken) is kept and saved as
    it is, so fixing the quest file doesn't find everyone's progress gone.
  - A file that can't be read is renamed to `queststate.yml.broken-<time>` rather than
    overwritten, and progress starts empty. If it can't even be renamed, nothing is saved
    until it's fixed.
  - [x] Anything else that changes quest state must call `Plugin.saveQuestStates()` too; NPC
        quest actions do, in `Plugin.runQuestAction`.
  - [x] Tested in game: quest progress survives a server restart.
- [x] **Evaluating conditions.** `Instance.test(expr)` evaluates an expression against the
      instance's facts; it's true if the result is a nonzero integer.
  - [ ] An expression that type-checks badly at runtime (e.g. `"x" and f`) throws. Nothing
        catches this yet; the plugin should catch it where it calls `fire` and log it.
- [ ] **Conversations, memory and quest prompts.** Agreed design (2026-10-13):
  - **Each conversation has one partner:** the player who spoke, gave the item and so on.
    If there's no player (idle turns, events, another NPC speaking), the partner is the
    nearest real player within earshot. Quest state, memory and quest actions all use the
    partner's.
  - **Memory per partner, shared with anyone in earshot.** Each NPC keeps a separate chat
    memory for each player, each starting with the same system message. After each
    exchange, the same lines (the speaker's words and the NPC's reply, without the context
    or any action) are added to the memory of every other real player within earshot. So a
    player's memory of an NPC holds what they actually heard, and a secret told to Alice
    can't later reach Bob unless he was there. Memories are dropped after 30 minutes without
    talking to that NPC, with at most 20 per NPC (least recently used dropped first).
  - **Context per partner, built on the main thread.** The context diff is tracked per
    memory. The context is built on the main thread before the request's thread starts, so
    it doesn't race with quest state changing on the main thread.
  - **Quest prompts under one key in the context**, e.g. `"quest": ["...", "..."]`: the
    `prompt` of every `when` that's true for this NPC (matched with `QuestNPCs`), from the
    partner's active player quests and the active world quests, in file order. It's always
    present, as one value, with an empty array for "no guidance now", because the context
    diff never reports a key being removed: replacing the whole value is how the model learns
    that earlier guidance no longer applies. The `common` template gets a line explaining
    it. The work goes in a plugin-free method, e.g. `QuestRegistry.promptsFor`.
  - **Replies remember who they were for:** the reply queue records the partner, and quest
    actions apply to that partner's state, not to the name the LLM puts in `player`.
  - Stages:
    - [ ] 1. Partners, per-partner memory and context, earshot sharing, and building the
          context on the main thread. No quest content. Done in `Chat` (with `ChatTest`, using
          a fake model) and `GeminiNPCTrait.respondTo`; `/gemini dumpmem` shows every
          conversation. Tested in game with one player. Still to do: test with two players
          together (needs a second account or an offline-mode client on a local test
          server, or a `/gemini sayas NAME MESSAGE` debug command, not written).
  - Left for later (2026-10-13):
    - [ ] **NPCs don't hear each other.** An NPC's reply goes only to nearby players (with
          `sendMessage`, which fires no chat event) and its own memory, so other NPCs never
          hear it. This was already so before stage 1. Possible fix: when an NPC speaks, give
          each other GeminiNPC in earshot a note of what was said, in its conversation with each
          real player who was also in earshot, held back and added to the front of the next
          message in that conversation (`(you overheard: ...)`), so it costs no extra LLM call
          and the memory keeps alternating between player and NPC turns.
    - [ ] **A player's message goes to every NPC in range.** `Plugin.handleMessage` sends it
          to each NPC within 5 blocks that the player is roughly facing, so a message meant for
          one NPC gets replies from several. Possible fix: decide who it's addressed to (the
          closest NPC being faced, or one named in the message); the others only overhear it.
    - [x] 2. The `quest` prompt block, its template line, and tests. Done:
          `QuestRegistry.promptsFor(npcId, player)` (tested in `QuestPromptsTest`),
          `ContextBuilder.getContext(partner)` adds it as `"quest": [...]`, and a rule in the
          `common` template explains it. Prompts come from quests that are active or complete
          for the player (only quests not yet started give nothing), so that a stage reached
          by the fact that completes a quest (Angren admitting he is Lofgar, in
          `banner.yml`) still gets its prompt. Tested in game: after the banner is given, the Lady Chanter's guidance
          changes and Prunesquallor tells what he saw. `/gemini context` shows the context as
          if the NPC were talking to you.
    - [ ] 3. Offering quest actions and dispatching them to the partner's state, then saving.
          Done (see "NPC quest actions" below). Tested in game: Prunesquallor did
          `tell_about_helga` when told about the banner, and Helga did `confess` when accused.
- [ ] **Rumours.** When a fact with rumours becomes true, add each rumour's text to the context
      of the NPCs in `spreads-to`. The names there can be single NPCs or groups such as `[nuns]`.
  - [x] **NPC groups.** An NPC is in a group if its YAML persona lists it under `groups:`, or
        `npc-groups:` in config.yml names the NPC or its persona (for plain text personae and
        one-offs). `QuestNPCs.resolve` tries a group first, then an NPC name, then a persona, so
        a group works anywhere a quest names an NPC: `participants:` (each member gets the
        group's prompts and actions, as well as any of its own), `give ... to`, and
        `spreads-to`, all checked by `checkNPCs`, which also warns about a group hiding an NPC
        of the same name. Config members that match no NPC are warned about too. `nun.yml`,
        `helga.yml` and `ladychanter.yml` are in `nuns`. `/gemini quest groups` lists them,
        and `/gemini info` shows an NPC's groups. The `nuns` group works in game (the rumour
        reaches Frieda), and so do `/gemini quest groups` and `/gemini info`.
  - [x] **`group(name)` template function**, giving the members' names (sorted, colour
        stripped). The three nun personae use `exclude(group("nuns"),name)` instead of the
        `nuns:` list, which is gone from `special/nuns.yml`. Tested in game: each nun's
        persona lists the other five.
  - [x] Whose state a rumour comes from: decided (2026-10-17) on the state used for the
        conversation, so in a player quest only the player who made the fact true hears it,
        and in a world quest everyone does. A per-rumour `scope: world`, letting one player's
        progress spread to everyone, can be added if a quest needs it.
  - [x] Spreading the rumour text: `QuestRegistry.promptsFor` adds the `text` of each rumour
        whose fact is true and whose `spreads-to` matches the NPC, after that quest's prompts,
        so it goes into the context's `"quest"` list. It reads the state without creating it,
        so NPCs who only hear rumours don't make empty state for every player.
        Tested in game: with `helga_exposed` set, Frieda has the whisper in her context, seen
        with `/gemini context PLAYER` (which now takes a player, so it works from the console).
  - [x] **`except:`** on a rumour leaves out NPCs or groups, matched like `spreads-to` and
        checked by `checkNPCs`. The banner quest's rumour goes to `nuns` except Helga (who
        knows already) and the Lady Chanter (whose stage prompt has her shocked when the
        player tells her). The same idea might suit group participants later.
- [x] **Firing triggers.** `QuestRegistry.fire(player, event)` runs an event through the
      triggers of every quest active for the player, then checks those quests for
      completion. Quests that become active because the event completed another one don't
      see the same event. The plugin calls it through `Plugin.fireQuestEvent`, which logs
      triggers that fire and catches errors:
  - `give`: from `GeminiNPCTrait.give`, after the NPC has taken the item and before it's
    asked to respond, so its reply can reflect the change. A give the NPC couldn't take
    (no room, item returned) doesn't fire.
  - `read-book`: from `ChatEventListener.bookRead`, with the book's display name and title.
  - [x] Tested in game: giving the banner to the Lady Chanter fires its trigger.
  - [x] Tested in game: reading "Helga's Diary" fires its trigger.
    - Watch out for names set with `/jcf dname "Some Name"`: the quotes become part of the
      name, and it then won't match `read-book "Some Name"`. Use `/jcf dname Some Name`, or
      make JCFUtils strip the quotes.
  - [ ] Check that both ways of reading a book fire the trigger: holding it, and opening it
        on a lectern.
  - [x] Shorter log lines: `TriggerEvent.describe()` gives e.g. `gave "Ominous Banner" to
        "Lady Chanter"`, with names quoted so stray characters show, and `fire` returns what
        fired, e.g. `banner triggers #1` and `banner completed`. Every event is also logged
        as it's attempted, which may be too noisy once things work.
  - [ ] Gives only happen for NPCs with the GeminiNPC trait (the right-click handler ignores
        others), but `QuestRegistry.checkNPCs` allows `give ... to` any NPC. Make the check
        require the trait, or make gives to other NPCs work.
- [x] **Commands for debugging**: `/gemini quest list`, `state [PLAYER]`,
      `set PLAYER QUEST FACT true|false` and `reset PLAYER [QUEST]` (documented in the README).
      The logic is in `QuestDebug`, which is tested; `commands/QuestCommands` finds the player,
      online or offline, and prints the result.
  - [x] Tested in game.
  - [x] Changes made with these commands are saved (see "Persistence").

## NPC quest actions (`participants.<npc>[].actions`)

These are things the LLM can choose to do, such as Helga's `confess`. They're the hardest
part, because they connect quest data to the existing `@Action` system, which is static and
built by reflection.

- [x] **Loading.** `NPCQuestCondition.actions` maps each action name to an `Action` record of
      the description and an `ActionList` loaded from `do:`, the same kind of list a trigger
      has. Both `desc:` and `do:` are required. When the action runs, its `ActionContext`
      should have the NPC whose LLM chose it, and the player from the reply.
  - The NPC's `prompt` decides whether and when the NPC does something (Prune reveals
    Angren's identity "only if the player shows they know his name"). The `desc` says what
    event the action records, so that the LLM includes the action in the reply in which that
    event happens. Write it as one visible event, e.g. "You tell the player that Angren the
    tomb-keeper is Lofgar", not as a condition or a vague state. The plan is for the template
    to supply the "use this when..." instruction, so authors don't have to; it doesn't yet
    (see "Offering actions to the LLM" below).
- [x] **Offering actions to the LLM.** `QuestRegistry.actionsFor(npcId, player)` gives the
      actions whose `when` is true for this NPC, in quests active for the player (not complete
      ones, whose state is finished with). `ContextBuilder` sends them each turn as
      `"quest-actions": [{"action": NAME, "description": DESC}]`, always present, as an array
      so that a changed list is always sent whole. The `common` template has the standing
      instruction: if your reply does what an action describes, you MUST name it in the same
      reply, and never one without the other. The likely failure is still the NPC revealing
      something in its text but leaving `action` empty (see "Recovering from a missed action").
- [x] **Angren admits it himself.** `lofgar_revealed` only means Prunesquallor told the
      player, which Angren didn't see, so it no longer gives him his story. From then on his
      prompt says he's secretly Lofgar and to deny it until the player shows they know; his
      `admit_lofgar` action sets `lofgar_confessed`, which brings his story and completes the
      quest. `complete-when` moved to `lofgar_confessed`, since a complete quest offers no
      actions. Prunesquallor gets a stage for having told, so he isn't offered
      `reveal_angren` again.
  - [ ] Test in game: Prunesquallor's `reveal_angren`, Angren denying it until called out,
        then `admit_lofgar` and the quest completing.
- [x] **What NPCs learn is kept as facts.** A trigger fact records what the player did, which
      no NPC saw; only the LLM knows what was said, and a conversation is forgotten after 30
      minutes unused. So each time an NPC learns or owns up to something there's an action
      setting a fact, and a stage after it saying what the NPC knows:
      - Helga's `tell_about_father` sets `helga_opened_up` (and `helga_confessed`, since it
        owns up to the banner too). Her first stage no longer says she'll never tell her
        reason, which contradicted her `knows_lofgar` stage when both applied.
      - The Lady Chanter's `knows_lofgar` stage no longer says what the diary says; her
        `learn_about_father` sets `chanter_knows_father`, and the stage after it has the
        details.
  - [ ] Test in game.
- [ ] **Only one action per reply.** `Chat.Response.action` is a single string, so a reply
      that needs a quest action and a built-in one (e.g. Helga confesses and hands over an
      item) loses one of them. Since quest actions are what move the story on, make `action`
      a list, or give quest actions their own field, before wiring quest actions in. This
      affects the JSON shape in the `common` template, `Chat.Response`, `processResponse` and
      the README.
  - A quest action's `do:` list already covers combinations the author can foresee: Helga's
    `confess` could set facts and give an item in one action. This item is for the
    combinations they can't.
- [ ] **Recovering from a missed action.** The NPC's `when` stays true after it reveals
      something in text without the action, so it will probably reveal it again when asked,
      which gives the LLM another chance; that's not guaranteed, though. The admin escape hatch
      is `/gemini quest set` (see "Commands for debugging"). If testing shows actions being
      missed often, consider a cheap second check, such as a small LLM call asking "did this
      reply reveal X?".
- [x] **Dispatch.** `GeminiNPCTrait.processResponse` takes the first word of the action and
      tries `Plugin.runQuestAction` first, then the built-in actions. `QuestRegistry.runNPCAction`
      runs it if it's offered now, on the partner's state, checks for completion, and the plugin
      saves. Tested in `QuestActionsTest`.
  - Name clashes with built-in actions get a warning at load (`checkActionNames`); while
    offered, the quest action wins. Action names must be one word.
  - [ ] Two quests offering the same action name to the same NPC at once: the first, in load
        order, runs. Not checked at load, since participant names only resolve to NPCs later.
- [x] **Checking the action is valid.** It's checked again when the reply arrives. A quest
      action of this NPC's that isn't offered at that moment is ignored (and logged), rather
      than falling through to the built-in actions.
- [x] **Which player?** The partner the request was made for (recorded in the reply queue), not
      the `player` field the LLM fills in.
- [ ] **What actions can do.** Only `set:` exists now. Possible additions: `clear:`, giving
      items, starting another quest, or running a built-in action such as `give`.
  - [x] NPC quest actions have a `do:` list too, so they get every action type.
  - [ ] If an action type turns out to be unsafe for the LLM to fire, since an LLM may choose
        an action by mistake, let `ActionList` take a set of allowed types.
- [ ] **Trigger action that tells nearby NPCs** (e.g. `tell-nearby: TEXT`): add text to the
      context of LLM NPCs that can see the triggering event, so that they can react to it. It
      would use `ActionContext.event` and `player` to find where the event happened, and needs
      the plugin.

## Later / low priority

- [ ] **Persisting conversations (open question, 2026-11-15).** Conversations are forgotten
      after 30 minutes unused and on restart, so anything a quest depends on must be a fact
      (see "What NPCs learn is kept as facts"); this is only about NPCs remembering chat.
      No approach is clearly right yet. The options considered:
  - Save each conversation's messages. Problems: the memory is a 30-message window anyway;
    the system prompt is stored as its first message, so save only the user/AI messages and
    put the current one back on load, or persona edits won't apply; the NPC won't know time
    has passed, so add a note on resuming (ties in with the repeated greeting); `prevContext`
    must start empty so the full context is sent; old contexts and `"quest"` lists stay in
    the history; `/gemini quest reset` would leave NPCs remembering what the facts undo, so
    it should clear the player's conversations; saving must take each conversation's lock,
    with a temp file and a corrupt file kept aside as for `queststate.yml`; and it still
    needs an expiry, in days.
  - Summarise a conversation when it's dropped, with one extra LLM call, and keep the note
    per NPC and player for its system prompt. Smaller, and unaffected by persona changes or
    old contexts, but it costs a call and the summary can be wrong.

- [ ] Objectives: show the player their current objectives, through a command, a book or the
      scoreboard.
- [ ] Completion: `QuestRegistry.checkCompletion` marks a quest complete when its
      `complete-when` becomes true; `fire` calls it after triggers. Still to do: call it after
      NPC quest actions too, and run `on-complete` there (e.g. `give ITEM`).
- [ ] Counters or other non-boolean facts. The expression language already handles integers
      and strings, so most of the work is in the state and in the actions, e.g. `add:`.
- [x] The `x` placeholder for facts with no data. The example now uses `fact: {}` instead.
- [ ] YAML quoting: a condition that starts with a quote, `[`, `{`, `*`, `&`, `!` or `#`, or
      contains `: `, must have the whole value quoted. Document this in the README.
      A comment near the top of `banner.yml` now explains when quotes are needed (and that
      the quotes in `on:` lines belong to the trigger); its `desc:` values lost their
      needless quotes. The README section on quests should say the same.
- [ ] README section on quests: file format, the expression language, triggers and actions.
      Include how to write NPCs for a quest: the persona holds only the NPC's public face and
      cover stories, and each secret goes in the stage prompt where the NPC may use it,
      because an NPC can't reliably keep a secret that's in its prompt. And a fact records what the
      player did, often out of the NPC's sight, so a prompt should say what the NPC knows and
      how to react if the player shows they know it ("If the player tells you..."), not what
      the player did, or the NPC magically knows. The comment above
      `participants:` in `banner.yml` explains this with examples.
- [x] Get Maven to run the tests in `./test`, by setting `<testSourceDirectory>`. Note that
      `mvn` (`clean install`) now fails if a test fails.
