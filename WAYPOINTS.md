# Waypoint workflow

This is how to set up and look after the places NPCs know about. README.md's "Waypoints" section has the reference for each command. This document covers how the commands fit together.

All commands are `/gemini ...` subcommands. Commands for one NPC act on the NPC you've selected with Citizens' `/npc select`.

## Two kinds of waypoint

|                    | An NPC's own waypoints                           | Global waypoints                                                         |
|--------------------|--------------------------------------------------|--------------------------------------------------------------------------|
| Belongs to         | one NPC                                          | everyone; each NPC knows only those it's been given                      |
| Made by            | `wp`, in game                                    | the mapper (one per region, plus any added in its viewer), or `gwpadd` in game |
| Kept in            | the Citizens saves file, with the NPC            | the mapper's `navgraph.json`, plus `plugins/GeminiNPC/waypoint-edits.json` for edits made in game |
| Changed with       | `wploc`, `wpdesc`, `wpdel`                       | `gwpmove`, `gwpdesc`, `gwprename`, `gwpdel`; a change reaches every NPC that has the waypoint |
| Given to an NPC by | being made while the NPC is selected             | `wpimport`                                                               |
| Good for           | places that matter to one NPC: its bed, its stall, its secret stash | shared places: buildings, regions, landmarks              |

Once an NPC has a waypoint, of either kind, it is used the same way:
- **The system instruction** lists the NPC's waypoints with their descriptions.
- **The context** names any waypoint the NPC is near.
- **The `go` action** lets the model send the NPC to a waypoint, e.g. when a player says "go to the tavern".
- **`/gemini go <name>`** sends it there by hand.
- **`at(name)`** in templates tests whether the NPC is at one.

Waypoint names are matched ignoring case. For a global waypoint you can give its id, or part of its name, so long as only one name contains that part: `wpimport great` finds "The Great Hall". An exact name always wins, so "Well" still finds Well when there is an "Old Well" too. You can also give a waypoint's number from `gwps`, such as `gwptp #12`. That makes it easy to check them all in turn: `gwptp #0`, `gwptp #1` and so on. The numbers can change after `gwpdel`, a reload or a new navgraph, so list them again after any of those.

The description is what the model knows about a place, so make it count. "The tavern, where the miners drink after their shift" is far better than "tavern".

## An NPC's own waypoints

1. Select the NPC.
2. Stand where you want the waypoint and run `wp <name> <description>`. The name is one word here, and the rest is the description.
3. Change a waypoint with:
   - `wploc <name>`, which moves it to where you're standing;
   - `wpdesc <name> <description>`;
   - `wpdel <name>`, which deletes it.
4. Check with `info`, which lists the NPC's waypoints, and test with `go <name>`.

`wp`, `wpdesc` and `wpdel` restart the NPC's chat, because its waypoints are written into its system instruction when the chat starts. Without the restart the model wouldn't know about the change. `wploc` needs no restart: the system instruction holds the names and descriptions, not the positions.

## Global waypoints

### Where they come from

The mapper builds a graph of walkable paths from the world and writes `navgraph.json`. That file holds the graph, which NPCs will use to route long distances, and the global waypoints:
- **Region waypoints:** one for each JCFUtils region, named after the region. The mapper places each one on the path graph near the middle of its region, unless someone has moved it by hand.
- **Other waypoints:** added in the mapper's viewer, or in game with `gwpadd`.

Set `navgraph.file` in `config.yml` to where the server should read `navgraph.json`. Relative paths start from the server folder. Point it at the mapper's own file, or at a copy that you update after each mapper run.

Every global waypoint has a permanent id, such as `3f9a1c2e`, which stays the same through renames and moves. NPCs store the id, so renaming or moving a waypoint never breaks the NPCs that have it.

Without the mapper, waypoints made with `gwpadd` still work: they stay in the edits file. But there are no region waypoints, and no routing once that exists.

### Finding them

- `gwps [text]` lists the global waypoints, or those whose names contain the text. It shows each one's number in the list (`#12`), id and position, and marks:
  - with `*`, those the selected NPC has;
  - with `[region]`, region waypoints;
  - with `[edited in game]`, waypoints whose edits the mapper hasn't merged yet.
- `gwpdesc <name>` shows a waypoint's description.
- `gwptp <name>` teleports you to a waypoint.
- `gwpdebug <name>` shows particles above a waypoint, and `gwpdebug off` stops them.

### Giving them to NPCs

- `wpimport <name or id>` gives the selected NPC a global waypoint. Its chat starts afresh, so the model knows about it at once.
- `wpdel <name>` makes the NPC forget it. The waypoint itself isn't affected.

An NPC can't have one of its own waypoints and a global one with the same name. If both exist, its own waypoint wins and a warning is logged.

### Editing them in game

This needs the `gemininpc.gwpedit` permission, which ops have by default. Names can have spaces, so `=` separates a name from what follows it.

| Command | What it does |
|---|---|
| `gwpadd <name> [= <description>]` | Makes a new waypoint on the block you're standing on |
| `gwpmove <name>` | Moves a waypoint to the block you're standing on |
| `gwprename <name> = <new name>` | Renames a waypoint |
| `gwpdesc <name> = <description>` | Sets a waypoint's description; `gwpdesc <name> =` clears it |
| `gwpdel <name>` | Deletes a waypoint |

Notes:
- **Region waypoints** can only be moved and described. Their names always follow their regions, and they can't be deleted while their region exists. Moving one pins it: the mapper stops placing it automatically.
- **Stand on solid ground** when you add or move a waypoint. The waypoint is the block you're standing on, so the command refuses while you're in the air.
- **Edits take effect at once,** for every NPC that has the waypoint, and those NPCs' chats start afresh.
- **Deleting a waypoint** leaves the NPCs that had it with an id that no longer resolves. Each logs a warning when it's loaded, and gets the waypoint back if it ever returns. Use `wpdel` on those NPCs to stop the warnings.

### Getting edits made in game into the mapper

Edits made in game wait in `plugins/GeminiNPC/waypoint-edits.json` until the mapper merges them. Until then GeminiNPC applies them itself, so nothing has to be done in a hurry. To merge them:

1. **In the mapper folder, merge the edits and rebuild the navgraph:**
   ```
   uv run --active waypoints.py && uv run --active navgraph.py
   ```
   This doesn't rescan the world. A full `topomap.py` run does the same at the end.
2. **If `navgraph.file` points at a copy,** copy the mapper's new `navgraph.json` over it.
3. **Run `/gemini reload`,** or restart the server. GeminiNPC drops the edits the new navgraph contains, and the log says how many. The `[edited in game]` marks in `gwps` go.

If the same waypoint was edited both in game and in the mapper's viewer, the later edit wins. An in-game edit that lost is dropped too.

The file format and the merge rules are in the mapper's `INTERFACES.md`. Don't edit `waypoint-edits.json` by hand while the server is running: GeminiNPC rewrites it after every edit.

## Things to know

- **One world.** The navgraph covers one world, which it names. Global waypoints can only be given to, and walked to by, NPCs in that world. NPCs' own waypoints work in any world.
- **Distance.** Until NPCs can route over the navgraph, `go` refuses a global waypoint more than 100 blocks away. The NPC couldn't find its way there with Citizens' pathfinding alone.
- **Where they stand.** A global waypoint's position is the block stood on; an NPC's own waypoint is the block its feet are in. GeminiNPC converts between the two, so this only matters if you read the files yourself.

## Common jobs

- **Setting up an NPC with some places:** `gwps` to find the shared places it should know, then `wpimport` each one. Then `wp` for anything private to it.
- **Adding a shared place:** stand there, run `gwpadd The Old Well = A dry well, said to be cursed`, then `wpimport The Old Well` for each NPC that should know it.
- **A region waypoint in a bad spot**, such as on a roof or in a wall: stand somewhere better in the region and run `gwpmove <region name>`.
- **After rebuilding the map with `topomap.py`:** copy the navgraph if needed, then run `/gemini reload`. Region waypoints may have moved, and any new regions will have waypoints.

## Troubleshooting

- **"global waypoint ... is not in the navgraph" in the log:** an NPC has a waypoint that has been deleted. Use `wpdel` on that NPC, or leave it if the waypoint will come back.
- **"... can't be used ..., so global waypoints can't be edited in game":** the edits file can't be read, or is for another world. The file is left alone until you fix or remove it, so no edits are lost.
- **`gwptp` puts you in the ground:** the waypoint is a block too low. Stand on the right block and run `gwpmove` again.
- **Edits stay `[edited in game]` after a mapper run:** the server is probably still reading an old copy of `navgraph.json`. Check `navgraph.file`, and the "Loaded navgraph" line in the log.
