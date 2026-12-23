# Google Gemini AI client trait for Citizens2 in Minecraft

Have conversations with NPCs using the Gemini AI model. This plugin
uses the Gemini API to provide a conversational interface for NPCs
in Minecraft. It is designed to be used with the Citizens2 plugin.

Each NPC can have a different persona, and the plugin will send
context information to the model to help it generate appropriate
responses. The plugin is designed to be used with the JCFUtils
plugin, which provides a way to get information about regions in the world.

It can also interface with the Sentinel trait, so you can tell the NPC 
to guard particular players and follow them.

## Not yet documented

* interaction with the shop trait
* the response/command system, which allows the NPC to respond to specific commands - and what those commands are


## Setup

First, you'll need to set the model you want to use and the API key
in the config file. See the Gemini docs for more info.

You'll need to create some persona files - these are relative to the
server directory and consist of some basic "system instructions." A 
basic description of the NPC will do. Add these to a subdirectory
of the plugins directory, e.g. `plugins/GeminiNPC/personae`

Then add this directory to the config file's `personae-directories` section.
You can add multiple directories, and the plugin will search them all.


```
personae-directories:
    - plugins/GeminiNPC/personae
    - plugins/GeminiNPC/otherpersonae
```

## Adding the trait to an NPC

Once you've set stuff up you can select an NPC (this is a Citizens2 plugin, so see their
documentation for that) and add the trait and a persona with 

```
trait gemininpc
gemini persona dave
```
assuming there's a persona file called `dave` in one of the directories. Here's an example:
```
You are a friendly NPC in a fantasy world. You are a wizard, and have a fondness for the good things
in life.
```

If you talk to the bot after assigning the trait but before setting its persona, you'll get the rather
bland default persona.

## Commands

* `/gemini help [<command>]` - list commands or get help for a command

### Persona and NPC management

* `/gemini persona <persona>` - set the persona for the currently selected NPC
* `/gemini gender <gender>` - set the NPC's gender
* `/gemini setrespond <float>` - set the probability (0-1) that this NPC will respond to another NPC (to avoid chat loops)
* `/gemini setseed <string>` - set the NPC's PRNG seed for templating - by default it is generated from the character's name. Useful when `choose` or `pick` gives you results you don't like for a name that you do.
* `/gemini list` - list all available personae
* `/gemini npcs` - list all NPCs with this trait
* `/gemini info` - get info on the selected NPC
* `/gemini qs <npcname> p=<persona> g=<gender>` - quick set of gender and persona on named NPC (perhaps more later)

### Admin and debugging

* `/gemini usage` - show usage stats, including the tokens used in the last hour and since the server started: "in" is everything sent (prompt, conversation, tool results), "out" the replies, and "thinking" the model's thinking, which Gemini bills as output. Every request to the model counts, including the extra ones made when an NPC uses a tool.
* `/gemini reload` - reload all config data and reset all AIs
* `/gemini modelinfo` - get data on the LLM model being used
* `/gemini reqs` - show number of API requests made
* `/gemini debug` - toggle debugging (mainly paths, not much use)
* `/gemini disable` - disable API requests
* `/gemini enable` - enable API requests
* `/gemini dumpmem` - dump NPC's memory to console
* `/gemini prompt` - show system prompt on console
* `/gemini context [<player>]` - show the selected NPC's context object on console, as if it were talking to you or to the player named (online or not). From the console with no player named, only world quests' guidance is included

### Quests (for testing)

* `/gemini quest list` - list the loaded quests, with their scope and what they require
* `/gemini quest groups` - list the groups of NPCs (see "YAML persona files") and who is in each
* `/gemini quest state [<player>]` - show each quest's status for a player (yourself if no player is given): complete, active, or waiting for the quests it requires, with the values of its facts
* `/gemini quest set <player> <quest> <fact> true|false` - set a fact, which may complete the quest. It works on quests that aren't active yet, to set up a test, but setting a fact back to false doesn't undo completion
* `/gemini quest reset <player> [<quest>]` - start a quest again for a player. Naming a world quest resets it for everyone; with no quest named, all the player's own quests are reset but world quests are left alone

### Waypoint management

* `/gemini wp <name> <description>..` - set a waypoint for the selected NPC at your current location
* `/gemini wpdel <name>` - delete a named waypoint in the currently selected NPC
* `/gemini wploc <name>` - change a named waypoint's location to the player's location
* `/gemini wpdesc <name> <desc>...` - change a named waypoint's description
* `/gemini go <name>` - force the NPC to path to one of its waypoints


### YAML persona files
Persona files can be plain text as above, but they can also be YAML files. The structure of such a file
is:
```
string: |
    This is my persona string. It can be multiple lines.

# This sets the {{gender}} for an NPC if none is specified with the "/gemini gender" command.
# It is optional - if omitted, a value given in the main config.yml is used. If that's not present "non-binary" is used.

default-gender: non-binary

# This is a list of template values that can be used in the persona string. These don't have to be strings, they
# can be lists or other YAML structures. They can be used in the persona string with the templating system;
# there is an example below of this.

template-values:
    key: value
    key2: value2

# Groups of NPCs which every NPC with this persona is in. Quests can name a group instead of a
# single NPC, e.g. to give all the nuns a prompt, or to spread a rumour to them. Optional.

groups: [nuns]

# Tools the NPC can use to ask about the world before it replies (see "Tools"). Optional.

tools: [chests]

# Whether the NPC starts conversations: greeting a player who comes within 8 blocks and hasn't
# been near for a minute, and the occasional unprompted remark when a player is near. Set it to
# false for NPCs that should only answer (when spoken to, given things, attacked and so on),
# such as a quartermaster players visit often; each greeting is a call to the model. Optional;
# the default is true, as it is for plain text personae.

speaks-first: true
```

A plain text persona can't list groups, so they can also be set in `config.yml`, where each member is an NPC's
name or a persona (meaning every NPC with that persona):
```
npc-groups:
    doctors: [prune]
    castle-staff: [Prunesquallor, lofgar]
```
An NPC is in a group if either says so. When a quest uses a name, a group of that name comes first, then an NPC
with that name, then the one NPC with that persona. `/gemini quest groups` lists the groups and their members.

## Templating

Personae are passed through the [basis-template](https://github.com/badlogic/basis-template) templating engine. See that
page for more details. The transformation takes place only once, however - when the AI is to be called for the first time.
The following template values are available:
* `name` - the name of the NPC
* `gender` - the gender of the NPC (settable with `/gemini gender` and defaulted from the `default-gender` setting in the main section
of the config file)
* `isSentinel` is true if the NPC has the Sentinel trait
* `isShop` is true if the NPC has the Shop trait
* `tool_instructions` - how to use the NPC's tools: a paragraph from each tool group its persona lists under `tools:`
(see "Tools"), or nothing if it has none or the model can't use tools. Put `{{tool_instructions}}` in the persona string.

More templates values can be set in two ways:
* add a string to the `template-values` section of the config file
* add a file to a directory listed in the `template-value-directories` key of the main section of the config.

The following template functions are available:
* `choose(list)` - randomly choose one of the items in the list. Sublists are permitted - see below.
* `exclude(list,string)` returns a new list with any strings containing `s` removed (ignoring colour codes). Useful in constructions like `choose(exclude(somelist,name))` to remove the NPC itself from lists.
* `group(name)` - the names of the NPCs in a group (see "YAML persona files"), sorted, e.g. `choose(exclude(group("nuns"),name))` for another nun. The persona is only rendered when the NPC's conversation is created, so NPCs added to the group later aren't known to it until a `/gemini reload` or persona change.
* `pick(list, n, delimiter)` - randomly choose `n` items from the list and join them with the delimiter. The same item
cannot be chosen multiple times. Sublists are permitted - see below.
* `random(lower, upper)` - randomly choose an integer between lower (inclusive) and upper (exclusive)
* `listadd(listname, value)` - add a value to a list, creating the list if not found
* `list(listname)` - return a list as a Java List object
* `actions(group)` - adds the given actions group to the "actions" map (see Actions)
* `drop(value)` - calculates the value but returns an empty string; occasionally useful because Basis will otherwise always render any returned value

* `set(value,key)` - add a value to the NPC's private map of values
* `get(key)` - get a value from the NPC's private map of values
* `setother(npcname,key,value)` - set a value inside another NPC's private map
* `getother(npcname,key)` - get a value from  another NPC's private map
* `mapset(mapname, key, value)` - set a value inside a global map, creating the map if not found
* `map(mapname)` - return the global map given the name, creating the map if not found; the map can then have the standard Java map methods called and can be iterated in a for-loop (see the Basis docs)
* `has(name)` - return true if has the given Minecraft material or an item with this display or item name
* `at(name)` - return true if we are very near the given NPC waypoint or within the given JCFUtils region

Remember that this code only runs once, so if you want to change the template values, you'll need to reload the NPCs
with `/gemini reload` or restart the server.

### Sublists in pick and choose
If an item chosen by `pick` or `choose` it itself a list, then an item will be chosen randomly from the nested list
while (in the case of `pick`) the list itself will be removed from the list of items to choose from. This means that
you can create mutually exclusive items by having a list of lists. See the next section for an example.


### Template inclusion for common data
Often, a persona will have a lot of common text that is shared between many personae and
you don't want to repeat it in every persona file. You can use the `include` function to include a file from any
directory in the `common-template-directories` list. The file will be included at the point where the `include` function
is called. For example, you could have this entry in your config file:
```common-template-directories:
    - plugins/GeminiNPC/common-templates
```
and then a file called `intro` in that directory with the following contents:
```
The setting is a fantasy world, where magic exists and people live in small villages. You are a friendly NPC,
who is {{gender}}.
```
See below for more on the `gender` template value.

and then in your persona file you could have:
```string: |
    {{include "intro"}}
    You are a wizard, and have a fondness for the good things in life.
```
This would include the contents of the `common-templates/intro` file at the start of the persona string.

## Gender
The "gender" of an NPC can be set in three ways:
1. By setting the gender in the NPC trait using the `/gemini gender` command. This will override the following two methods.
2. By setting the `default-gender` in the persona file. This will be used if the first method is not used.
3. By setting the `default-gender` in the main config file. This will be used if the first two methods are not used.
4. Using the `/gemini qs` command (q.v.)

Setting the gender does only one thing - it sets the `gender` template value, which can then be used in the persona
through the templating system. The value is just a string and can be anything you like, but the default is
"non-binary".

## Current state

The main persona template is run once only, but some aspects of the NPCs personality
(such as current thoughts, etc.) may change over time. This is expressed using the optional 
"current-state" template string. It works exactly like a normal template string,
but is transmitted with the AI request whenever it changes.

### The private map
Each NPC has a private map of data that the current state can select values from with
`get` and `set`. The map starts empty by default, but can be initialised 
from an `npc-map` object in a NPC YAML file.

   

## A templated YAML persona example

Here's an example of a YAML persona file that uses the templating engine. It uses the `pick` function to randomly
choose an item from a list of personality traits. Note the two sublists in the `random_personality_features` list,
used for mutually exclusive traits. The `pick` function will choose one of the sublists and then choose one of the items
within that sublist.

Note that the `template-values` here could also be in the main `config.yml` file, which would make them available
to all NPCs, but this is just an example of how to use the templating system in a persona file.

```
string: |
        {{include "intro"}}
        You are a soldier, patrolling for monsters.
        {{pick(random_personality_features,2,"\n")}}

template-values:
    random_personality_features:
        - You really like tea.
        - You tend to ramble in your speech.
        -
            - You dislike daylight and prefer the dark.
            - You are scared of the dark.
        -
            - You are scared of monsters.
            - You quite like monsters and wish you could talk to them rather than kill.
        - You are plain-spoken.
        - You like working in the forge.
        - You don't like being outside, because of the dirt.
        - You have a tendency to shout.
        - You tend to ramble in your speech.
        - You are rather fed up with this place.
        - You are an agent of Chaos.
        - You love the bees.
        - You are a little too fond of bad puns.
        - You are a little too fond of swearing.
```

### Extra data

You can also supply some extra data to certain personae by specifying some `yaml-files` in that personae's YAML config.
For example, a YAML persona could be:
```yaml
string: |
    You are the Lady Chanter of the Convent.
    {{choose(relationships)}} {{choose(exclude(group("nuns"),name))}}.
    {{choose(relationships)}} {{choose(exclude(group("nuns"),name))}}.

yaml-files: 
    - special/nuns.yml

groups: [nuns]
```
and then in the `special/nuns.yml` file in the plugin's data directory you could have:
```yaml
relationships:
 - You like
 - You dislike
 - You cordially loathe
 - You are in love with
 - You are in a rivalry with
```
The nuns themselves come from the `nuns` group, so they're the NPCs whose personae say `groups: [nuns]`. A list
of names in the extra data file would work too, and is the way to include characters who aren't NPCs.

You might think it a good idea to have the
```yaml
{{choose(relationships)}} {{choose(exclude(group("nuns"),name))}}
```
block inside a template variable, but that won't work - templates inside template variables aren't currently processed. So
we just repeat it.


## What is sent

A lot of the details here may change!

Each turn, the plugin sends JSON block consisting of two elements - context and input. The latter is the actual
string the model should respond to, the former is a JSON-like string that looks like this:
```
{
  "context": {
    "time": "19:31",
    "weather": "clear",
    "region": {
      "name": "The Herald House"
    },
    "location": "indoors",
    "location description": "A quiet living room",
    "nearbyPlayers": [
      "jfinnis"
    ],
    "light": "11/15",
    "skylight": "10/15",
    "lamplight": "11/15",
    "inventory": [
      "STICK",
      "POPPY"
    ]
  },
  "input": "jfinnis: (enters)"       # NOTE - this is a message sent automatically when a player arrives nearby
  "current-state" : "normal" # or could be changed
}
```
It's worth noting that only parts of the context that have changed since the last turn are sent. So quite often
the context will be empty or just contain the time. Each NPC keeps a separate conversation for each player it
talks to, and the changes are worked out for each conversation, so a player's first exchange with an NPC gets
the whole context.

Most of what the context contains is obvious, but here are some notes:

* `location` is a nearby waypoint name - GeminiNPC has its own waypoint system. NPCs are informed of their waypoints in the initial system instruction.
* `location description` is a description of the waypoint.
* `region` is information from the JCFUtils plugin's region mechanism - it gives the region name and description (if there is one).
* `current-state` is set from the current state template as described above. It is calculated immediately before any request is sent to the AI.
* `quest` is a list of guidance from the quests the NPC is part of, for the player it's talking to: the `prompt` of every quest condition that's currently true for this NPC, followed by the `text` of any rumours that have spread to it (a fact's `rumours`, whose `spreads-to` names this NPC or a group it's in, and whose `except` doesn't, once the fact is true for that player, or for everyone in a world quest). It's always present (an empty list when there's no guidance), and a new value replaces the old one entirely, which the `common` template tells the model.
* `quest-actions` lists the quest actions the NPC can take now, for that player, each with its name and description; likewise always present. When the model puts one of these names in its reply's action field, the action is checked again (the reply may arrive a while later) and run on that player's quest state. A quest action that isn't offered at that moment is ignored rather than treated as a built-in action.


## Waypoints

See [WAYPOINTS.md](WAYPOINTS.md) for how to work with waypoints, an NPC's own and global ones, from start to finish;
this section is the reference.

Each NPC has a set of waypoints. Each has a name and a description. The name is used to identify the waypoint, while the
description is used to provide context to the AI model. The system instruction for the NPC will contain a list of waypoints
and their descriptions, so the AI model can use them to generate appropriate responses. As noted above, the model will
also receive the name and description of any nearby waypoint in the context.

### Waypoint navigation

If the NPC has waypoints, it will also be given text like this in the system instruction:
```To go to a location, use the 'go locationname' command.```

If the received response contains a command like this, the NPC will try to go to the waypoint with that name. This means
that you can usually suggest that the NPC goes to a waypoint by saying something like "go to the tavern" or "go to the blacksmith". The NPC will
then try to navigate to that waypoint.

### Waypoint commands
The following commands are available for waypoints:
* `/gemini wp <name> <description>` - adds a new waypoint with the given name and description at the player's current location.
* `/gemini wpdel <name>` - removes the waypoint with the given name. For a global waypoint (see below), the NPC just
forgets it.
* `/gemini wpdesc <name> <description>` - changes the description of the waypoint with the given name.
* `/gemini wploc <name>` - shows the location of the waypoint with the given name to the player's current location.
* `/gemini go <name>` - makes the NPC walk to the waypoint with the given name.

Waypoint names are matched ignoring case.

### Global waypoints

Global waypoints are shared places, made by the mapper and read from its `navgraph.json` (set `navgraph.file` in the
config; the format is described in the mapper's `INTERFACES.md`). Every JCFUtils region has one, named after the region,
and more can be added in the mapper's viewer. The navgraph covers one world, which it names (`world` if it doesn't), and
its waypoints can only be given to, and gone to by, NPCs in that world. An NPC doesn't know any of them until it's given
them:
* `/gemini gwps [text]` - lists the global waypoints, or those whose names contain the text, each with its number in the
list, e.g. `#12`. Those the selected NPC has are marked with `*`.
* `/gemini wpimport <name or id>` - gives the selected NPC a global waypoint, e.g. `/gemini wpimport The Great Hall`.
Its chat starts afresh, since its waypoints are in its system instruction.

Here and in the other global waypoint commands, part of a name will do if only one name contains it, e.g.
`/gemini wpimport great hall`. An exact name always wins. A waypoint's number from `gwps` will do too, e.g.
`/gemini gwptp #12`, which makes it easy to go through them all; the numbers can change after `gwpdel`, a reload or
a new navgraph, so check `gwps` again after those.

Once imported, a global waypoint works like the NPC's own ones (context, `go`, the `waypoints` template value), but:
* The NPC's saved data holds only its id, and its name and position come from the navgraph each time it's loaded and on
`/gemini reload`, so changes made in the mapper reach every NPC that has it. If it's no longer in the navgraph, a warning
is logged and the NPC keeps the id, so it comes back if the waypoint does.
* It's shared, so it can't be moved or described with `wploc` and `wpdesc`: use the commands below, which change it for
every NPC.
* It can't have the same name as one of the NPC's own waypoints.
* Until NPCs can route over the navgraph, `go` refuses one more than 100 blocks away, since the NPC couldn't find its way
there.

#### Editing global waypoints in game

Players with the `gemininpc.gwpedit` permission (ops by default) can change the global waypoints in game. Names can
have spaces, so `=` separates a name from what follows it:
* `/gemini gwpadd <name> [= <description>]` - makes a new global waypoint where you're standing.
* `/gemini gwpmove <name>` - moves a global waypoint to where you're standing. A region's waypoint moved this way is no
longer placed automatically.
* `/gemini gwprename <name> = <new name>` - renames a global waypoint. A region's waypoint is always named after its
region, so it can't be renamed.
* `/gemini gwpdesc <name> [= <description>]` - shows a global waypoint's description, or sets it; nothing after the `=`
clears it.
* `/gemini gwpdel <name>` - deletes a global waypoint. A region's waypoint can't be deleted. NPCs that had it log a
warning and keep its id, as above.

An edit takes effect at once, for every NPC that has the waypoint (their chats start afresh). Edits are kept in
`plugins/GeminiNPC/waypoint-edits.json` until the mapper has merged them into its own files: the mapper reads that file
each time `waypoints.py` runs, and once a reload or restart loads a `navgraph.json` that has an edit (or a later edit
made in the mapper's viewer), the edit is dropped from the file. `gwps` marks waypoints with edits still waiting. If
an edit and one made in the viewer touch the same waypoint, the later one wins. Without the mapper, waypoints made in
game still work: they just stay in the edits file.

## Responding to other NPCs
It can be confusing - and can cause you to run out of LLM usage - if NPCs are free to respond to each other.
Each NPC has a probability of responding to other NPCs. This is set in the config file to a default value of 0.1,
which means that there is a 10% chance that an NPC will respond to another NPC's message.

This can be changed to each NPC with the '/gemini setrespond <probability>' command, where the probability is a
number between 0 and 1.

## Tools

Actions (below) are things an NPC does *with* its reply. Tools are the other way round: the model can call one
in the middle of its turn to ask the server about the world, gets the answer back, and only then writes its
reply. So an NPC can look before it speaks, rather than being limited to what's in its context.

An NPC gets the tool groups its YAML persona lists under `tools:`. There are two so far:

* `chests` gives two tools for the chests, barrels and other containers within `tools.chest-radius` blocks of
  the NPC (default 16):
  * `nearby_chests` gives an overview: for each container, its type, where it is (at a waypoint the NPC knows
    if one is within 4 blocks, else a direction and distance), the text of any signs labelling it, and the 3
    kinds of item it has most of, with stacks added up and a count of the other kinds.
  * `search_chests` takes a search: a sign's label or a kind of container (e.g. "Valuables", "barrel") gives
    everything in those containers, and a kind of item (e.g. "iron ingot", "doors") gives which containers
    hold it and how many. Items given a name are listed with their material too, e.g. "Silky (diamond axe)",
    so they can be found either way. Words such as "the" and "my" are ignored, and so are case and a plural
    "s". If nothing matches every word, it gives the closest matches (those matching the most words) and says
    so, e.g. "Silky pickaxe" finds an axe called Silky, and the pickaxes.

  A label is a sign directly above the container, one above it and one block out from its front (for
  containers that face a way, such as chests and barrels), or a wall sign fixed to any side of it; both sides
  of a sign are read. Double chests count once, with the labels of both halves; at most the nearest 20 are
  listed. The overview is kept short because tool results are costly (see below). See
  `personae/quartermaster.yml`.
* `regions` gives two tools for the named places (JCFUtils regions) in the NPC's world, so it can give
  directions:
  * `list_places` lists them, nearest first, each with roughly which way and how far it is from the NPC (or
    that the NPC is in it). At most the nearest 40 are listed.
  * `directions_to_place` takes a place's name and gives its description (or, if the region has none, tells
    the NPC it knows nothing more about the place, so it doesn't make something up), and the direction and distance to
    its nearest edge and to its middle, including whether it's well above or below. Case and a leading "the"
    are ignored, and part of a name will do if it matches only one place.

  Regions linked together in JCFUtils count as one place, with the name of the region they're linked to, and
  regions with the same name are taken to be one place. Unnamed regions are left out. Directions are from
  where the NPC stands, which is near enough where the player asking is. See `personae/guide.yml`.

Each tool call is logged ("NPC Quartermaster used nearby_chests: 4 containers"), and the call and its result
stay in the conversation's memory, so `/gemini dumpmem` shows them.

Tools cost tokens. Each call is another request to the model, which resends the whole conversation with every
earlier tool result, and the results stay in memory to be resent with later turns until they age out. So:
* The model may make at most 4 tool calls in a turn. After that, a tool isn't run; instead the model is told
  it has looked enough and should reply with what it found. If it still keeps calling (6 in all), the turn
  fails, the NPC doesn't reply, and the conversation's memory is put back as it was before the turn, so the
  calls and results aren't resent.
* If the model calls a tool again with the same arguments in the same turn, the tool isn't run again; the model
  is told it already has the result and should reply. Models sometimes go round in circles like this.
* A reply that uses a tool takes longer.

Tools need a Gemini model: with Gemma under Ollama, an NPC whose persona has tools gets none, and a warning is
logged when its conversation starts.

Each tool group comes with instructions saying when to use its tools, e.g. "When anyone asks what's in the
stores, look in the chests around you before answering; never guess." Put `{{tool_instructions}}` in the
persona string to include them, as `personae/quartermaster.yml` and `personae/guide.yml` do; a persona can add
its own on top. Without it, the model has only each tool's short description to go on.

## Actions

As well as responding with text, the LLM can respond with an "action" to perform. These are given in the `Actions` class
and fall into groups. Currently:

* `default` handles giving items
* `waypoints` contains actions for moving to waypoints
* `sentinel` handles actions for guarding/unguarding a player
* `writer` allows NPCs to write books and give them to the player

The `actions` template function adds a group to the "actions" map. It's used like this in the `common` template:

```
{{actions("default")}}


{{if isSentinel}}
 {{actions("sentinel")}}
{{end}}
{{if hasWaypoints}}
 {{actions("waypoints")}}
{{end}}

  "actions": {
{{for k,v in map("actions")}}
    "{{k}}" : "{{v}}",
{{end}}
  },
```
You can see that the first section adds various groups to the map, then the last section renders the map
to the JSON. The "writer" group is added by the various personae who can write books; the persona is templated
before this point.



## Other random notes
These are a bit disorganised! 

* You can get help on commands by typing `/gemini help`.
* If an NPC has the Shop trait, right clicking is disabled.
* Right clicking on an NPC will otherwise give the item in the player's hand to the NPC, which will then
  be added to the NPC's inventory. This is useful for giving items to NPCs. They will get a notification and respond.
