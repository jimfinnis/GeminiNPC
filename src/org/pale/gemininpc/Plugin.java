
package org.pale.gemininpc;

import com.destroystokyo.paper.ParticleBuilder;
import com.google.gson.JsonObject;
import net.citizensnpcs.api.CitizensAPI;

import java.io.IOException;
import java.util.*;
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.stream.Stream;
import java.util.logging.Level;

import net.citizensnpcs.api.npc.NPC;
import org.bukkit.Bukkit;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.util.Vector;
import org.bukkit.Location;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;

import org.jetbrains.annotations.NotNull;
import org.pale.gemininpc.actions.ActionRegistry;
import org.pale.gemininpc.actions.Actions;
import org.pale.gemininpc.ai.Model;
import org.pale.gemininpc.ai.Persona;
import org.pale.gemininpc.ai.TokenCounter;
import org.pale.gemininpc.commands.*;
import org.pale.gemininpc.plugininterfaces.Sentinel;
import org.pale.gemininpc.quests.Quest;
import org.pale.gemininpc.quests.QuestException;
import org.pale.gemininpc.quests.QuestNPCs;
import org.pale.gemininpc.quests.QuestRegistry;
import org.pale.gemininpc.quests.QuestStates;
import org.pale.gemininpc.quests.triggers.TriggerEvent;
import org.pale.gemininpc.waypoints.NavGraph;
import org.pale.gemininpc.waypoints.Waypoint;
import org.pale.gemininpc.waypoints.WaypointEdits;
import org.pale.gemininpc.waypoints.Waypoints;


public class Plugin extends JavaPlugin implements Listener {
    /**
     * Make the plugin a weird singleton.
     */
    static Plugin instance = null;
    static final String ROOTCMDNAME = "gemini";
    final EventRateTracker eventRateTracker = new EventRateTracker();
    /// Tokens used since the server started; kept across reloads, which rebuild the model.
    final TokenCounter tokens = new TokenCounter();
    int sched = -1;  // scheduler handle
    int debug_sched = -1; // debugging scheduler, rather more frequent
    int request_count = 0;   // AI request ctr
    boolean showSystemInstructions; // config option
    public int attackNotificationDuration; // config option - how many seconds does the "you have been attacked by.." last
    boolean callsEnabled = true;    // use to disable calls to Gemini LLM model

    public Model model; // the LLM interface

    // how long we wait after a purchase before saying "no more purchases incoming, let's group
    // them and process them."
    long purchaseTimeout = 3000; // milliseconds

    // true to remove newlines from the persona string (typically for JSON prompts)
    public boolean removeNewlinesFromPersona = false;

    // the default probability that one of our NPCs will respond to something said by another NPC,
    // as opposed to a player
    double defaultNPCRespondProb = 0;

    /// How far, in blocks, the `nearby_chests` tool looks for containers (`tools.chest-radius` in config).
    public int chestRadius = 16;

    private final CommandRegistry commandRegistry = new CommandRegistry(ROOTCMDNAME);
    public final ActionRegistry actionRegistry = new ActionRegistry();

    static final int TICK_RATE = 20;
    public String defaultGender = "non-binary";
    // interfaces to other plugins
    public Sentinel sentinelPlugin;

    /**
     * Use this to get plugin instances - don't play silly buggers creating new
     * ones all over the place!
     */
    public static Plugin getInstance() {
        return instance;
    }

    public static void log(String msg) {
        logger().info(msg);
    }

    public static void warn(String msg) {
        logger().warning(msg);
    }

    /// The plugin's logger, or a plain one when the plugin isn't running (in tests, or tools such as
    /// TestPrompt), so that code which logs can still be used there.
    private static java.util.logging.Logger logger() {
        Plugin p = instance;
        return p != null ? p.getLogger() : java.util.logging.Logger.getLogger("GeminiNPC");
    }

    @Override
    public void onDisable() {
        saveQuestStates();
        getLogger().info("GeminiNPC has been disabled");
    }

    /// Where quest progress is saved.
    private Path questStateFile() {
        return getDataFolder().toPath().resolve("queststate.yml");
    }

    /// Set if loading the quest state failed, so that we don't save over the file and lose what's in it.
    private boolean questStateLoadFailed = false;

    /// Load quest progress at startup. If the file can't be read, it's renamed aside, so that saving
    /// doesn't overwrite it, and everyone starts with no progress.
    private void loadQuestStates() {
        Path file = questStateFile();
        try {
            for(String w: questStates.load(file))
                warn("Quest state file: " + w);
            log("Loaded quest state from " + file);
        } catch (IOException | InvalidConfigurationException e) {
            Path aside = file.resolveSibling(file.getFileName() + ".broken-" + System.currentTimeMillis());
            try {
                Files.move(file, aside);
                getLogger().log(Level.SEVERE, "Can't read quest state from " + file
                        + "; it has been renamed to " + aside + " and quest progress starts empty", e);
            } catch (IOException e2) {
                // we couldn't move it either, so make sure we never save over it
                questStateLoadFailed = true;
                getLogger().log(Level.SEVERE, "Can't read quest state from " + file + ", or rename it; "
                        + "quest progress won't be saved until this is fixed", e);
            }
        }
    }

    /// Save quest progress. Call this after anything changes it.
    public void saveQuestStates() {
        if(questStateLoadFailed)
            return;
        try {
            questStates.save(questStateFile());
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "Can't save quest state to " + questStateFile(), e);
        }
    }

    public Plugin() {
        super();
        if (instance != null)
            throw new RuntimeException("oi! only one instance!");
    }

    private void loadConfigAndCreateModel(){
        // load configuration data - this part of the config CAN'T be reloaded. Sorry.
        FileConfiguration c = this.getConfig();
        final ConfigurationSection deflt = c.getConfigurationSection("main");
        if(deflt==null)
            throw new RuntimeException("No main section in config");
        // get the api key and model for Gemini AI from the config
        // create the LLM interface
        final ConfigurationSection modelSection = c.getConfigurationSection("model");
        if(modelSection==null){
            throw new RuntimeException("Model section in config.yml is null");
        }
        model = new Model(modelSection, tokens);

        // loads all the config data, including personae
        loadConfig(c);
    }


    @Override
    public void onEnable() {
        instance = this;
        //check if Citizens is present and enabled.

        if (getServer().getPluginManager().getPlugin("Citizens") == null
                || !Objects.requireNonNull(getServer()
                        .getPluginManager()
                        .getPlugin("Citizens"))
                .isEnabled()) {
            getLogger().severe("Citizens 2.0 not found or not enabled");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        // construct interfaces to other plugins
        sentinelPlugin = new Sentinel();

        //Register.
        net.citizensnpcs.api.CitizensAPI
                .getTraitFactory()
                .registerTrait(net.citizensnpcs.api.trait.TraitInfo.create(GeminiNPCTrait.class));

        // if there isn't a config file, create one from the default that gets compiled into the jar (it's in
        // the project as config.yml)
        saveDefaultConfig();

        // quest progress; this isn't reloaded by /gemini reload, which keeps what's in memory
        loadQuestStates();

        // register the commands automatically - these are tagged with @Cmd.
        commandRegistry.register(this); // register commands
        commandRegistry.register(new QuestCommands(this));  // the /gemini quest commands

        // register the Actions similarly
        actionRegistry.register(new Actions(this));

        // let quests find NPCs by name or persona
        QuestNPCs.setDirectory(Plugin::questNPCInfo);

        loadConfigAndCreateModel();

        // this is the listener for pretty much ALL events EXCEPT NPC events, not just chat.
        new ChatEventListener(this);

        // let's start an update for the entire plugin. This will periodically run a special update
        // on each trait that lets it do AI stuff without user input. Dangerous.
        if(!Bukkit.getScheduler().isCurrentlyRunning(sched)){
            sched = Bukkit.getScheduler().scheduleSyncRepeatingTask(this, () -> {
                // pick a random "chatter"
                if(!chatters.isEmpty()) {
                    NPC npc = chatters.stream()
                            .skip(new Random().nextInt(chatters.size()))
                            .findFirst().orElse(null);
                    if (npc != null) {
                        GeminiNPCTrait t = getTraitFor(npc);
                        if (t != null)
                            t.updateInfrequent();
                    }
                }
            }, TICK_RATE*60, TICK_RATE*30); // every 30 seconds we update one AI. Delay of 1 min before we start
            // If an AI has been updated recently, this won't happen because the trait will rate-limit
            // on a per-NPC basis. That way we don't get single-NPC worlds constantly updating 1 AI.
        }

        // and another scheduler for the entire plugin, this time for debugging.
        if(!Bukkit.getScheduler().isCurrentlyRunning(debug_sched)){
            debug_sched = Bukkit.getScheduler().scheduleSyncRepeatingTask(this,
                    this::showWaypointDebugParticles, 0, 4);
        }

        getLogger().info("GeminiNPC has been enabled");
    }

    // This is a map of persona name onto the persona string loaded from each file.
    public final Map<String, Persona> personae = new HashMap<>();

    /// Everyone's quest progress. This is kept for the life of the plugin, and handed to each new registry,
    /// so that a reload doesn't lose it.
    final QuestStates questStates = new QuestStates();

    /// All the loaded quests. Replaced with a new registry each time the config is loaded.
    QuestRegistry quests = new QuestRegistry(questStates);

    /// The global waypoints NPCs can import, and the graph they're on: the mapper's navgraph as loaded
    /// (`loadedNavGraph`), with the edits made in game that it doesn't show yet (`waypointEdits`) applied
    /// over it. Use this one, not `loadedNavGraph`, for everything else.
    public NavGraph navGraph = NavGraph.empty();

    /// The mapper's navgraph as loaded from the file. Empty if there's no file; if a reload can't read
    /// it, the one loaded before is kept.
    private NavGraph loadedNavGraph = NavGraph.empty();

    /// The edits to global waypoints made in game, kept in `waypoint-edits.json` in the plugin folder for
    /// the mapper to merge. Null if that file couldn't be loaded, and then `waypointEditsProblem` says why
    /// and no edits can be made, so the file is left as it is.
    WaypointEdits waypointEdits = null;
    private String waypointEditsProblem = null;

    /// The name of the world the navgraph's positions are in, which the navgraph itself says.
    public String getNavGraphWorld() {
        return navGraph.world;
    }

    private Path waypointEditsPath() {
        return getDataFolder().toPath().resolve("waypoint-edits.json");
    }

    /// Load the navgraph named in the config, if any, and the in-game edits to put over it.
    private void loadNavGraph(FileConfiguration c) {
        if (c.contains("navgraph.world"))
            warn("Config navgraph.world is no longer used: the navgraph file says which world it's for");
        String file = c.getString("navgraph.file", null);
        if (file == null) {
            log("No navgraph.file in the config, so only global waypoints made in game can be used");
            loadedNavGraph = NavGraph.empty();
        } else {
            Path p = Paths.get(file);
            if (!p.isAbsolute())
                p = Paths.get(getServer().getWorldContainer().getAbsolutePath(), file);
            try {
                loadedNavGraph = NavGraph.load(p);
                log("Loaded navgraph " + p + " for world " + loadedNavGraph.world + ": "
                        + loadedNavGraph.waypoints.size() + " global waypoints, " + loadedNavGraph.nodes.size()
                        + " nodes, " + loadedNavGraph.edges.size() + " edges");
                if (getServer().getWorld(loadedNavGraph.world) == null)
                    warn("Navgraph " + p + " is for world " + loadedNavGraph.world + ", which this server doesn't have");
            } catch (NavGraph.FormatException e) {
                warn("Navgraph " + p + " not loaded: " + e.getMessage()
                        + (loadedNavGraph.waypoints.isEmpty() ? "" : "; keeping the one loaded before"));
            }
        }
        loadWaypointEdits();
    }

    /// Load `waypoint-edits.json`, drop the edits the loaded navgraph has caught up with, and apply the
    /// rest over it to make `navGraph`.
    private void loadWaypointEdits() {
        Path p = waypointEditsPath();
        try {
            waypointEdits = WaypointEdits.load(p, loadedNavGraph.world);
            waypointEditsProblem = null;
            int dropped = waypointEdits.prune(loadedNavGraph);
            if (dropped > 0) {
                log("Dropped " + dropped + " in-game waypoint edits that the navgraph now has");
                saveWaypointEdits();
            }
            if (waypointEdits.size() > 0)
                log(waypointEdits.size() + " in-game waypoint edits are not in the navgraph yet");
        } catch (NavGraph.FormatException e) {
            waypointEdits = null;
            waypointEditsProblem = p + " can't be used (" + e.getMessage() + "), so global waypoints can't be "
                    + "edited in game";
            warn(waypointEditsProblem);
        }
        navGraph = waypointEdits == null ? loadedNavGraph : waypointEdits.applyTo(loadedNavGraph);
    }

    /// Save `waypoint-edits.json`. Returns null, or a message saying why it couldn't be saved.
    private String saveWaypointEdits() {
        try {
            waypointEdits.save(waypointEditsPath());
            return null;
        } catch (IOException e) {
            String msg = "Couldn't save " + waypointEditsPath() + ": " + e.getMessage();
            warn(msg);
            return msg;
        }
    }

    public QuestRegistry getQuests() {
        return quests;
    }

    /// The `npc-groups:` section of config.yml: group name to the names of the NPCs or personae in it. NPCs
    /// can also join groups through their persona's `groups:`. See `QuestNPCs`.
    Map<String, List<String>> npcGroups = Map.of();

    /// Warn about NPC names in quests which don't match any NPC. This has to wait until Citizens has loaded
    /// its NPCs, so it's called when Citizens says it's ready (see `ChatEventListener`) and after a reload,
    /// rather than when the quests are loaded.
    /// Tell the quests that something has happened (e.g. a player gave an NPC an item), firing any triggers
    /// that match in the quests active for the player. Errors are logged rather than thrown, so that a bad
    /// quest can't break the event handler which called this.
    public void fireQuestEvent(Player p, TriggerEvent e) {
        // e.g. "jfinnis read "Helga's Diary""
        String what = p.getName() + " " + e.describe();
        try {
            log("Attempting to fire quest event: " + what);
            List<String> fired = quests.fire(p, e);
            if(!fired.isEmpty()) {
                log("Quest event: " + what + " - fired " + String.join(", ", fired));
                saveQuestStates();
            }
        } catch (RuntimeException ex) {
            getLogger().log(Level.WARNING, "Error handling quest event: " + what, ex);
        }
    }

    /// Run a quest action the LLM chose, for the player the NPC was talking to. Returns false if the action
    /// isn't one of this NPC's quest actions, so the caller should try the built-in actions; true if it was
    /// dealt with here, whether it ran or was ignored because it isn't offered now. Errors are logged.
    public boolean runQuestAction(NPC npc, UUID player, String action) {
        List<String> log = new ArrayList<>();
        try {
            QuestRegistry.ActionOutcome o = quests.runNPCAction(npc.getId(), npc, player,
                    getServer().getPlayer(player), action, log);
            if(o == QuestRegistry.ActionOutcome.RAN)
                saveQuestStates();
            if(!log.isEmpty())
                log("Quest action from " + npc.getName() + ": " + String.join(", ", log));
            return o != QuestRegistry.ActionOutcome.NOT_QUEST_ACTION;
        } catch (RuntimeException ex) {
            getLogger().log(Level.WARNING, "Error running quest action " + action + " from " + npc.getName(), ex);
            return true;    // it was a quest action that failed; don't try it as a built-in one
        }
    }

    public void checkQuestNPCs() {
        var npcs = QuestNPCs.getDirectory().all();
        for(String w: QuestNPCs.checkConfigGroups(npcGroups, npcs))
            warn("Config " + w);
        for(String w: quests.checkNPCs(npcs))
            warn("Quest file " + w);
    }

    /// What quests can see of every NPC Citizens knows about, spawned or not. This is how quests find the
    /// NPCs they name; see `QuestNPCs`.
    private static List<QuestNPCs.NPCInfo> questNPCInfo() {
        Plugin plugin = getInstance();
        List<QuestNPCs.NPCInfo> list = new ArrayList<>();
        for(NPC npc: CitizensAPI.getNPCRegistry()){
            GeminiNPCTrait t = getTraitFor(npc);
            String persona = t==null ? null : t.personaName;
            Persona p = persona==null ? null : plugin.personae.get(persona);
            Set<String> groups = QuestNPCs.groupsFor(npc.getName(), persona,
                    p==null ? List.of() : p.groups, plugin.npcGroups);
            list.add(new QuestNPCs.NPCInfo(npc.getId(), npc.getName(), persona, groups));
        }
        return list;
    }
    // This is a map of common texts used in the plugin - not common templates; these are just variables
    // and can't contain templates themselves.
    private final Map<String, String> texts = new HashMap<>();
    /**
     * These are the variables in the template system which can be replaced, and their
     * replacement values - often strings but sometimes not (e.g. lists of strings are permitted).
     * They are applied to persona files when the persona is set on the NPC.
     */
    public final Map<String, Object> templateValues = new HashMap<>();

    /**
     * Used to read the contents of a file and warn if it fails, returning a string
     * @param f the file path
     * @param defaultString the string to use if we failed to load
     * @return either the file contents or the default string
     */
    public String readFile(Path f, String defaultString){
        String s = defaultString;
        try {
            s = Files.readString(f);
        } catch (Exception e) {
            getLogger().severe("CANNOT READ " + f);
        }
        return s;
    }

    public interface FileProcessor {
        void run(String nameOfFile, Path path);
    }
    /**
     * Given a config parameter "dirlist_name", if it exists in the configuration section,
     * open the directory of that name and process the texts of all the files therein with
     * a function.
     * @param cs     configuration section
     * @param dirListName  name of directory list element in config section
     * @param function  function to process files through
     */
    public void processFilesInConfigDirectory(ConfigurationSection cs, String dirListName,
                                              FileProcessor function){
        List<String> dirlist = cs.getStringList(dirListName);
        for(String s: dirlist){
            Path p = Paths.get(s);
            if(!p.isAbsolute()){
                p = Paths.get(getServer().getWorldContainer().getAbsolutePath(),s);
            }
            // a missing directory shouldn't stop the rest of the config loading
            if(!Files.isDirectory(p)){
                warn(dirListName+" directory "+p+(Files.exists(p) ? " is not a directory" : " does not exist"));
                continue;
            }
            log(dirListName+" directory: "+p);
            try(Stream<Path> entries = Files.list(p)) {
                // for each file in the directory, run the function. Sort them so that the load order
                // (and so which file wins if two define the same thing) doesn't depend on the filesystem.
                entries.filter(Files::isRegularFile)
                        .filter(f -> !f.getFileName().toString().endsWith("~"))  // skip MicroEmacs backup files!
                        .sorted()
                        .forEach(f -> function.run(f.getFileName().toString(), f));
            } catch (IOException e) {
                warn("cannot read "+dirListName+" directory "+p+": "+e.getMessage());
            }
        }
    }


    public void loadConfig(FileConfiguration c) {
        // load all of the personae - these are name:filename pairs, paths relative
        // to the Minecraft server directory. Each file contains a set of system
        // instructions for the AI.

        ConfigurationSection ps = c.getConfigurationSection("main");
        if (ps == null) {
            throw new RuntimeException("No main section in config");
        }

        defaultGender = ps.getString("default-gender","non-binary");
        showSystemInstructions = ps.getBoolean("show-system-instructions", false);
        attackNotificationDuration = ps.getInt("attack-notification-duration", 20);
        purchaseTimeout = ps.getLong("purchase-timeout", 3000L); // default 3 seconds

        removeNewlinesFromPersona = ps.getBoolean("remove-newlines-from-persona", false);

        defaultNPCRespondProb = ps.getDouble("default-npc-respond-prob", 0.1);

        // settings for the tools NPCs can use to ask about the world (see NPCTools)
        chestRadius = c.getInt("tools.chest-radius", 16);

        // load the common templates - these can contain template variables themselves {{like}} {{this}}, and
        // can be included in all persona templates with {{include "common_template_name"}}.

        Map<String, String> commonTemplates = new HashMap<>();
        processFilesInConfigDirectory(c, "common-template-directories",
                (name, file) -> {
                    String template = readFile(file, "");
                    if (template != null) {
                        // add the template to the template values
                        commonTemplates.put(name, template);
                        log("Adding template from file: "+name);
                    }
                });
        ConfigurationSection common_section = c.getConfigurationSection("common-templates");
        if (common_section != null) {
            for (String key : common_section.getKeys(false)) {
                String value = common_section.getString(key);
                if (value != null) {
                    commonTemplates.put(key, value);
                    log("Adding template from text: "+key);
                }
            }
        }
        // then tell the persona system that the template loader should contain those templates
        Persona.initialiseTemplateLoader(commonTemplates);

        // now load the special template values - these are texts that used as variables in the persona data

        // First, for each file in the directories listed, add the contents of that file as a template value.
        processFilesInConfigDirectory(c, "template-value-directories",
                (name, file)->{
                    String template = readFile(file, "");
                    if(template!=null)templateValues.put(name, template);
                });

        // Then add some other template values from the main
        ConfigurationSection template_values = c.getConfigurationSection("template-values");
        if (template_values != null) {
            for (String key : template_values.getKeys(false)) {
                templateValues.put(key, template_values.get(key));
            }
        }

        // and load the personae, not using the template values just yet!
        //
        processFilesInConfigDirectory(c, "persona-directories",
                (name, path) -> {
                    Persona p = new Persona(name, path);
                    personae.put(p.name, p);
                });

        // groups of NPCs, used by quests. Members are checked against the NPCs with the quests' NPC names,
        // in checkQuestNPCs().
        Map<String, List<String>> groups = new LinkedHashMap<>();
        ConfigurationSection gs = c.getConfigurationSection("npc-groups");
        if (gs != null) {
            for (String key : gs.getKeys(false)) {
                if (gs.isList(key))
                    groups.put(key, gs.getStringList(key));
                else
                    warn("Config npc-groups." + key + " should be a list of NPC or persona names");
            }
        }
        npcGroups = groups;

        // the global waypoints, which NPCs import with /gemini wpimport
        loadNavGraph(c);

        // pull in the quests. These go into a new registry, which replaces the old one once they're all
        // loaded, so a reload starts afresh.
        Plugin.log("Loading quests!");
        QuestRegistry newQuests = new QuestRegistry(questStates);
        processFilesInConfigDirectory(c, "quest-directories",
                (name, path) -> {
                    // skip editor backups (e.g. "quest.yml~") and anything else that isn't YAML
                    if(!name.endsWith(".yml") && !name.endsWith(".yaml"))
                        return;
                    // a bad quest file is skipped with a warning, rather than stopping the plugin loading
                    log("Loading quest " + path);
                    List<String> warnings = new ArrayList<>();
                    try {
                        Quest q = new Quest(path, warnings);
                        newQuests.add(q, name);     // throws if the ID is already used
                        log("Loaded quest " + q.id + " from " + name);
                    } catch (QuestException e) {
                        warn("Quest file " + name + " not loaded: " + e.getMessage());
                        if(!e.isExpected())   // probably a bug in the loader rather than in the file
                            getLogger().log(Level.WARNING, "Unexpected error loading quest " + name, e);
                    } catch (RuntimeException e) {
                        getLogger().log(Level.WARNING, "Unexpected error loading quest " + name, e);
                    } finally {
                        // log the warnings even if loading failed, since an unknown key may explain the error
                        for(String w: warnings)
                            warn("Quest file " + name + ": " + w);
                    }
                });
        // checks that need all the quests loaded
        for(String w: newQuests.checkRequires())
            warn("Quest file " + w);
        for(String w: newQuests.checkActionNames(actionRegistry.names()))
            warn("Quest file " + w);
        quests = newQuests;
        log("Loaded " + quests.size() + " quests");
        // The quests' NPC names aren't checked here, because when the plugin is first enabled Citizens
        // hasn't loaded its NPCs yet. See checkQuestNPCs().

        // finally pull in the common texts, which are in the "texts" section.
        ConfigurationSection cs = c.getConfigurationSection("texts");
        if (cs != null) {
            for (String key : cs.getKeys(false)) {
                String value = cs.getString(key);
                if (value != null) {
                    texts.put(key, value);
                }
            }
        }
    }

    /**
     * Return one of the standard texts, or "text-.." if it's not found
     * @param name name of text
     */
    public String getText(String name){
        if (texts.containsKey(name)) {
            return texts.get(name);
        } else {
            getLogger().severe("Cannot find text: "+name);
            return "TEXT-" + name;
        }
    }

    // Handy function to send a message to the command sender.
    public static void sendCmdMessage(CommandSender s, String msg) {
        s.sendMessage(ChatColor.AQUA + "[GeminiNPC] " + ChatColor.YELLOW + msg);
    }

    /**
     * Called when a "gemini" command is given. This is the main command for the
     * plugin.
     *
     * @param sender the sender of the command
     * @param command the command
     * @param label the command label
     * @param args the arguments
     * @return true if the command was handled, false otherwise
     */
    @Override
    public boolean onCommand(@NotNull CommandSender sender,
                             @NotNull Command command,
                             @NotNull String label,
                             @NotNull String[] args) {
        String cn = command.getName();
        if (cn.equals(ROOTCMDNAME)) {
            commandRegistry.handleCommand(sender, args);
            return true;
        }
        return false;
    }

    // this is a list of all the NPCs which have the trait
    final Set<NPC> chatters = new HashSet<>();

    public void addChatter(NPC npc) {
        chatters.add(npc);
    }

    public void removeChatter(NPC npc) {
        chatters.remove(npc);
    }

    // get the trait for the selected NPC for a player - each player can select an NPC
    // with the "npc select" command.
    public static GeminiNPCTrait getTraitFor(CommandSender sender) {
        return getTraitFor(CitizensAPI.getDefaultNPCSelector().getSelected(sender));
    }

    public static GeminiNPCTrait getTraitFor(Entity e){
        if(e instanceof Player){
            NPC npc = CitizensAPI.getNPCRegistry().getNPC(e);
            if(npc!=null){
                return getTraitFor(npc);
            }
        }
        return null;
    }

    // given an NPC, get the GeminiNPCTrait for it.
    public static GeminiNPCTrait getTraitFor(NPC npc) {
        if (npc == null) {
            return null;
        }
        if (npc.hasTrait(GeminiNPCTrait.class)) {
            return npc.getOrAddTrait(GeminiNPCTrait.class);
        }
        return null;
    }

    /**
     * Ugly method for getting an NPC by name; will just return the first one that matches.
     * @param name
     * @return first NPC with that name or null
     */
    public NPC getChatNPCByName(String name) {
        for(var npc: chatters){
            if(npc.getName().equalsIgnoreCase(name))
                return npc;
        }
        return null;
    }



    public static boolean isNear(Location a, Location b, double dist, double ydist) {
        if(a.getWorld() != b.getWorld()){
            // different worlds, can't be near
            return false;
        }
        return (a.distance(b) < dist && Math.abs(a.getY() - b.getY()) < ydist);
    }

    /**
     * This is the main message handler - it gets called when a player sends a chat
     * message. We check to see if we are roughly facing an NPC which has the trait,
     * and if so, we call that NPC's respondTo method. That's the only place where
     * the AI is called.
     *
     * @param player the player who sent the message
     * @param msg  the message they sent
     */
    public void handleMessage(Player player, String msg) {
        Location playerloc = player.getLocation();
        Vector playerpos = playerloc.toVector();
        Vector playerdir = playerloc.getDirection().normalize();
        for (NPC npc : chatters) {
            Location npc_location = npc.getEntity().getLocation();
            Vector npcpos = npc_location.toVector();
            if (npc.hasTrait(GeminiNPCTrait.class)) {
                if (isNear(playerloc, npc_location, 5, 3)) { // chatters assume <5m and you're talking to them.
                    Vector tonpc = npcpos.subtract(playerpos).normalize();
                    // dot prod of facing vector and vector to player
                    double dot = tonpc.dot(playerdir);
                    //log("Dot to "+npc.getName()+ " is "+Double.toString(dot));
                    // make sure we're roughly facing the NPC
                    if (dot > 0.2) {
                        // this is where the magic happens. As it were.
                        GeminiNPCTrait ct = npc.getOrAddTrait(GeminiNPCTrait.class);
                        ct.respondTo(player, msg);
                    }
                }
            }
        }
    }

    /**
     * Get a location from a global waypoint
     * @param wp the global waypoint
     * @return a location object
     */
    private Location GWPToLocation(NavGraph.GlobalWaypoint wp, double yoffset){
        NavGraph.Pos p = wp.pos();
        return new Location(getServer().getWorld(getNavGraphWorld()),p.x()+0.5, p.y()+yoffset, p.z()+0.5);
    }

    private ParticleBuilder debugParticleBuilder = null;

    private void makeParticleBuilder(Location loc){
        if(loc!=null) {
            debugParticleBuilder = Particle.CRIT.builder()
                    .location(loc)
                    .offset(0, 0.01, 0)
                    .count(0)
                    .receivers(32, true);
        } else
            debugParticleBuilder = null;
    }

    private void showWaypointDebugParticles(){
        if(debugParticleBuilder!=null){
            debugParticleBuilder.spawn();
        }
    }

    /**
     * Commands
     */

    @Cmd(desc = "get info on model", cz=false)
    public void modelinfo(CallInfo c){
        String info = model.toString();
        Plugin.log(info);
        c.msg(info);
    }

    @SuppressWarnings("unused")
    @Cmd(desc = "set the persona for an NPC", argc = 1, cz = true)
    public void persona(CallInfo c) {
        String persona = c.getArgs()[0];
        GeminiNPCTrait t = c.getCitizen();
        if (personae.containsKey(persona)) {
            t.setPersona(persona);
        } else {
            Plugin.warn("No persona " + persona + " exists");
            c.msg("org.pale.gemininpc.ai.Persona " + ChatColor.RED + persona + ChatColor.YELLOW
                    + " does not exist");
        }
        c.msg("Set persona to " + ChatColor.AQUA + persona);
    }


    @SuppressWarnings("unused")
    @Cmd(desc = "show help for a command or list commands", usage = "[<command name>]")
    public void help(CallInfo c) {
        if (c.getArgs().length == 0) {
            commandRegistry.listCommands(c);
        } else {
            commandRegistry.showHelp(c, c.getArgs()[0]);
        }
    }

    @SuppressWarnings("unused")
    @Cmd(desc = "reload all config data and personae (will reinitialise all chats)", argc = 0)
    public void reload(CallInfo c) {
        reloadConfig();
        FileConfiguration cc = this.getConfig();
        loadConfigAndCreateModel();
        for (String name : personae.keySet()) {
            c.msg("Loaded " + ChatColor.AQUA + " " + name);
        }
        c.msg("Loaded " + ChatColor.AQUA + quests.size() + ChatColor.RESET + " quests (see the server log for any problems)");
        checkQuestNPCs();   // Citizens has loaded its NPCs by now
        c.msg("Loaded " + ChatColor.AQUA + navGraph.waypoints.size() + ChatColor.RESET + " global waypoints");

        // reinit
        for(NPC npc: chatters){
            GeminiNPCTrait t = getTraitFor(npc);
            t.resolveGlobalWaypoints();     // the navgraph may have changed
            t.reset();
        }
    }

    @SuppressWarnings("unused")
    @Cmd(desc = "list all available personae", argc = 0)
    public void list(CallInfo c) {
        c.msg("Available personae:");
        for (String name : personae.keySet()) {
            c.msg(ChatColor.AQUA + name);
        }
    }

    @SuppressWarnings("unused")
    @Cmd(desc="list all NPCs with a persona", argc=0)
    public void npcs(CallInfo c) {
        c.msg("NPCs with a persona:");
        for (NPC npc : chatters) {
            GeminiNPCTrait t = getTraitFor(npc);
            c.msg(ChatColor.AQUA + npc.getName()+" : "+t.personaName +" ("+t.gender+")");
        }
    }

    @SuppressWarnings("unused")
    @Cmd(desc="Get general resource usage info", argc=0)
    public void usage(CallInfo c) {
        c.msg("GeminiNPC usage:");
        c.msg("  Events in last minute: "+eventRateTracker.getEventsInLastMinute());
        c.msg("  Active chatters: "+chatters.size());
        c.msg("  Personae: "+personae.size());
        c.msg("  NPCs with personae: "+chatters.size());
        c.msg("  Tokens in the last hour: "+TokenCounter.describe(tokens.lastHour()));
        c.msg("  Tokens since the server started: "+TokenCounter.describe(tokens.total()));
    }

    @SuppressWarnings("unused")
    @Cmd(desc="Get info on an NPC", argc=0, cz=true)
    public void info(CallInfo c){
        c.getCitizen().showInfo(c);
    }

    /**
     * assuming the description starts with the second argument, concatenate remaining arguments into
     * a single string
     * @param c the call info
     * @return a single string
     */
    private static String getdesc(CallInfo c){
        StringBuilder sb = new StringBuilder();
        int len = c.getArgs().length;
        for(int i=1;i<len;i++){
            sb.append(c.getArgs()[i]);
            if(i<len-1)
                sb.append(" ");
        }
        return sb.toString();
    }

    @SuppressWarnings("unused")
    @Cmd(desc="Set a waypoint for the current NPC at your current location", usage="[name] [desc..]", cz=true)
    public void wp(CallInfo c){
        String name = c.getArgs()[0];
        GeminiNPCTrait t = c.getCitizen();
        try {
            if(t.waypoints.getWaypoint(name).isGlobal()) {
                c.msg(ChatColor.RED+"This NPC has a global waypoint called "+name+"; delete it with wpdel first");
                return;
            }
        } catch (Waypoints.Exception e) {
            // no waypoint of that name, so fine to add it
        }
        t.waypoints.add(name, getdesc(c), c.getPlayer().getLocation());
        t.reset();  // the waypoints are in the system instruction, so start the chat afresh
        c.msg(ChatColor.AQUA+"Waypoint "+name+" added at "+
                c.getPlayer().getLocation().getBlockX()+","+
                c.getPlayer().getLocation().getBlockY()+","+
                c.getPlayer().getLocation().getBlockZ());
    }

    @SuppressWarnings("unused")
    @Cmd(desc="Delete a named waypoint; for a global waypoint, the NPC forgets it", usage="[name...]", cz=true)
    public void wpdel(CallInfo c){
        String name = String.join(" ", c.getArgs());
        GeminiNPCTrait t = c.getCitizen();
        try {
            boolean global = t.waypoints.getWaypoint(name).isGlobal();
            t.waypoints.delete(name);
            t.reset();  // as in wp
            c.msg(ChatColor.AQUA+(global ? "Global waypoint " : "Waypoint ")+name+" deleted");
        } catch (Waypoints.Exception e) {
            c.msg(ChatColor.RED+"Waypoint path error: "+e.getMessage());
        }
    }

    /// Global waypoints are shared by every NPC that has them, so they're changed with the gwp commands
    /// (gwpmove, gwpdesc...), not the NPC ones.
    private static boolean refuseGlobal(CallInfo c, Waypoint wp){
        if(wp.isGlobal())
            c.msg(ChatColor.RED+"Waypoint "+wp.name+" is a global waypoint, shared by every NPC that has it: "
                    +"change it with gwpmove or gwpdesc");
        return wp.isGlobal();
    }

    @SuppressWarnings("unused")
    @Cmd(desc="Change an NPC waypoint to the player's location", argc=1, usage="[name]", cz=true)
    public void wploc(CallInfo c){
        String name = c.getArgs()[0];
        GeminiNPCTrait t = c.getCitizen();
        try {
            Waypoint wp = t.waypoints.getWaypoint(name);
            if(refuseGlobal(c, wp))
                return;
            wp.setLocation(c.getPlayer().getLocation());
            c.msg(ChatColor.AQUA+"Waypoint "+name+" moved to "+
                    c.getPlayer().getLocation().getBlockX()+","+
                    c.getPlayer().getLocation().getBlockY()+","+
                    c.getPlayer().getLocation().getBlockZ());
        } catch (Waypoints.Exception e) {
            c.msg(ChatColor.RED+"Waypoint error: "+e.getMessage());
        }
    }

    @SuppressWarnings("unused")
    @Cmd(desc="Change an NPC waypoint description", usage="[name] [desc...]", cz=true)
    public void wpdesc(CallInfo c){
        String name = c.getArgs()[0];
        GeminiNPCTrait t = c.getCitizen();
        try {
            Waypoint wp = t.waypoints.getWaypoint(name);
            if(refuseGlobal(c, wp))
                return;
            wp.desc = getdesc(c);
            t.reset();  // as in wp
            c.msg(ChatColor.AQUA+"Waypoint "+wp.name+" described");
        } catch (Waypoints.Exception e) {
            c.msg(ChatColor.RED+"Waypoint error: "+e.getMessage());
        }
    }

    /// The name of the world an NPC is in (or was last in, if it isn't spawned), or null if that's not known.
    private static String npcWorldName(GeminiNPCTrait t){
        Location loc = t.getNPC().getStoredLocation();
        return loc==null || loc.getWorld()==null ? null : loc.getWorld().getName();
    }

    @SuppressWarnings("unused")
    @Cmd(desc="Give the current NPC a global waypoint from the navgraph, by name or id", usage="[name...]", cz=true)
    public void wpimport(CallInfo c){
        if(c.getArgs().length==0){
            c.msg(ChatColor.RED+"Which global waypoint? See gwps for the list");
            return;
        }
        String name = String.join(" ", c.getArgs());
        GeminiNPCTrait t = c.getCitizen();
        try {
            NavGraph.GlobalWaypoint g = t.waypoints.importGlobal(navGraph, name, npcWorldName(t));
            t.reset();  // the waypoints are in the system instruction, so start the chat afresh
            c.msg(ChatColor.AQUA+"Imported global waypoint "+g.name()+" ("+g.id()+") at "+g.pos());
        } catch (Waypoints.Exception e) {
            c.msg(ChatColor.RED+"Can't import: "+e.getMessage());
        }
    }

    /// Get a global waypoint with a position, by name or ID, from a CallInfo's args (joined with spaces;
    /// case and surrounding spaces are ignored). If there's no such waypoint, or it has no position, tells
    /// the sender why and returns null.
    private NavGraph.GlobalWaypoint findGWPWithPos(CallInfo c){
        String wpn = String.join(" ", c.getArgs()).trim();
        NavGraph.FindResult r = navGraph.find(wpn);
        if(r.hasError()){
            c.msg(ChatColor.RED+r.error());
            return null;
        }
        if(r.wp().pos()==null) {
            c.msg(ChatColor.RED+"Global waypoint "+r.wp().name()+" has no position");
            return null;
        }
        return r.wp();
    }

    @SuppressWarnings("unused")
    @Cmd(desc = "show debugging particles for a global waypoint by ID or name. Use 'off' (or any unknown wp) to disable", cz=false, argc=-1)
    public void gwpdebug(CallInfo c){
       boolean off = String.join(" ", c.getArgs()).trim().equalsIgnoreCase("off");
       NavGraph.GlobalWaypoint wp = off ? null : findGWPWithPos(c);
       Location loc = (wp==null) ? null : GWPToLocation(wp, 2.0);
       Plugin.log("Making particle builder at "+loc);
       makeParticleBuilder(loc);
       c.msg(wp==null ? "Waypoint particles off" : "Showing particles at "+wp.name());
    }

    @SuppressWarnings("unused")
    @Cmd(desc = "TP to a global waypoint", cz=false, argc=-1, player = true)
    public void gwptp(CallInfo c){
        NavGraph.GlobalWaypoint wp = findGWPWithPos(c);
        if(wp!=null){
            c.msg("Teleporting to "+wp.name());
            c.getPlayer().teleport(GWPToLocation(wp,1.5));
        }
    }


    @SuppressWarnings("unused")
    @Cmd(desc="List the global waypoints with their #numbers, or those whose names contain the text given; "
            + "* marks those the current NPC has", usage="[text...]")
    public void gwps(CallInfo c){
        String text = String.join(" ", c.getArgs()).trim().toLowerCase();
        GeminiNPCTrait t = c.getCitizen();  // null if no NPC is selected
        List<String> has = t==null ? List.of() : t.waypoints.getGlobalIds();
        int n=0;
        for(int i=0; i<navGraph.waypoints.size(); i++){
            NavGraph.GlobalWaypoint g = navGraph.waypoints.get(i);
            if(!g.name().toLowerCase().contains(text))
                continue;
            boolean edited = waypointEdits!=null && waypointEdits.has(g.id());
            c.msg(ChatColor.GRAY+"#"+i+" "+(has.contains(g.id()) ? ChatColor.GREEN+"* " : ChatColor.AQUA+"  ")+g.name()
                    +ChatColor.RESET+" ("+g.id()+") "+(g.pos()==null ? "no position" : g.pos().toString())
                    +(g.regionWaypoint() ? " [region]" : "")
                    +(edited ? ChatColor.YELLOW+" [edited in game]" : ""));
            n++;
        }
        c.msg(n+" of "+navGraph.waypoints.size()+" global waypoints");
        if(waypointEdits!=null && waypointEdits.size()>0)
            c.msg(ChatColor.YELLOW+""+waypointEdits.size()+" in-game edits are waiting for the mapper to merge them");
    }

    // --- Editing global waypoints in game (see WaypointEdits and the mapper's INTERFACES.md) ---

    private static final String GWP_EDIT = "gemininpc.gwpedit";

    /// The args joined with spaces and split at the first `=`, each side trimmed: `[before, after]`, with
    /// `after` null if there's no `=`. Names can have spaces, so `=` separates a name from what follows.
    private static String[] splitAtEquals(CallInfo c){
        String s = String.join(" ", c.getArgs());
        int i = s.indexOf('=');
        return i<0 ? new String[]{s.trim(), null} : new String[]{s.substring(0,i).trim(), s.substring(i+1).trim()};
    }

    /// The edits, or null (having told the sender why) if global waypoints can't be edited.
    private WaypointEdits editsOrRefuse(CallInfo c){
        if(waypointEdits==null)
            c.msg(ChatColor.RED+waypointEditsProblem);
        return waypointEdits;
    }

    /// The global waypoint with this name or id, with or without a position, or null (having told the
    /// sender) if there isn't one.
    private NavGraph.GlobalWaypoint findGWP(CallInfo c, String nameOrId){
        NavGraph.FindResult r = navGraph.find(nameOrId);
        if(r.hasError())
            c.msg(ChatColor.RED+r.error());
        return r.wp();  // wp will be null in error
    }

    /// Whether `name` will do as a new name for a global waypoint (`self` being renamed, or null for a new
    /// one); if not, tells the sender why.
    private boolean checkGWPName(CallInfo c, String name, NavGraph.GlobalWaypoint self){
        if(name.isEmpty()){
            c.msg(ChatColor.RED+"The waypoint needs a name");
            return false;
        }
        if(name.matches("#\\s*\\d+")){
            c.msg(ChatColor.RED+"A name like "+name+" would be taken as a number in the gwps list");
            return false;
        }
        NavGraph.GlobalWaypoint other = navGraph.byName(name);
        if(other!=null && other!=self){
            c.msg(ChatColor.RED+"There's already a global waypoint called "+other.name());
            return false;
        }
        return true;
    }

    /// The block the player is standing on, as the navgraph gives positions, or null (having told them)
    /// if they're not in the navgraph's world or not standing on anything. That's usually the block below
    /// the feet, but on a block less than a full block high (a dirt path, farmland, a slab, a carpet...)
    /// the feet are inside the block stood on.
    private NavGraph.Pos playerGWPPos(CallInfo c){
        Location loc = c.getPlayer().getLocation();
        String world = loc.getWorld()==null ? null : loc.getWorld().getName();
        if(!getNavGraphWorld().equals(world)){
            c.msg(ChatColor.RED+"The global waypoints are in world "+getNavGraphWorld()+", and you're not");
            return null;
        }
        Block floor = loc.getBlock();
        if(floor.isPassable())
            floor = floor.getRelative(BlockFace.DOWN);
        if(floor.isPassable()){
            c.msg(ChatColor.RED+"Stand on the ground first");
            return null;
        }
        return new NavGraph.Pos(floor.getX(), floor.getY(), floor.getZ());
    }

    /// Save the edits and put them over the navgraph, then update the NPCs that have imported waypoint
    /// `id`: their waypoints, and their chats, since the waypoints are in the system instruction.
    /// Tells the sender `done`, or that the edit couldn't be saved.
    private void gwpEdited(CallInfo c, String id, String done){
        String problem = saveWaypointEdits();
        navGraph = waypointEdits.applyTo(loadedNavGraph);
        int npcs = 0;
        for(NPC npc: chatters){
            GeminiNPCTrait t = getTraitFor(npc);
            if(t.waypoints.getGlobalIds().contains(id)){
                t.resolveGlobalWaypoints();
                t.reset();
                npcs++;
            }
        }
        c.msg(ChatColor.AQUA+done+(npcs>0 ? " ("+npcs+" NPCs have it)" : ""));
        if(problem!=null)
            c.msg(ChatColor.RED+problem+"; the edit will be lost on a reload or restart");
    }

    @SuppressWarnings("unused")
    @Cmd(desc="Make a global waypoint where you're standing", usage="<name> [= <description>]",
            permission=GWP_EDIT, player=true)
    public void gwpadd(CallInfo c){
        WaypointEdits edits = editsOrRefuse(c);
        if(edits==null)
            return;
        String[] a = splitAtEquals(c);
        NavGraph.Pos pos = playerGWPPos(c);
        if(pos==null || !checkGWPName(c, a[0], null))
            return;
        String id = edits.newId(navGraph, new Random());
        edits.add(id, a[0], pos, a[1]==null || a[1].isEmpty() ? null : a[1], WaypointEdits.now());
        gwpEdited(c, id, "Made global waypoint "+a[0]+" ("+id+") at "+pos);
    }

    @SuppressWarnings("unused")
    @Cmd(desc="Move a global waypoint to where you're standing", usage="<name>", permission=GWP_EDIT, player=true)
    public void gwpmove(CallInfo c){
        WaypointEdits edits = editsOrRefuse(c);
        if(edits==null)
            return;
        NavGraph.GlobalWaypoint g = findGWP(c, String.join(" ", c.getArgs()).trim());
        NavGraph.Pos pos = g==null ? null : playerGWPPos(c);
        if(pos==null)
            return;
        edits.change(g.id(), null, pos, null, WaypointEdits.now());
        gwpEdited(c, g.id(), "Moved global waypoint "+g.name()+" to "+pos
                +(g.regionWaypoint() && g.auto() ? "; it's no longer placed automatically" : ""));
    }

    @SuppressWarnings("unused")
    @Cmd(desc="Rename a global waypoint (not a region's)", usage="<name> = <new name>", permission=GWP_EDIT)
    public void gwprename(CallInfo c){
        WaypointEdits edits = editsOrRefuse(c);
        if(edits==null)
            return;
        String[] a = splitAtEquals(c);
        if(a[1]==null){
            c.msg(ChatColor.RED+"Use gwprename <name> = <new name>");
            return;
        }
        NavGraph.GlobalWaypoint g = findGWP(c, a[0]);
        if(g==null)
            return;
        if(g.regionWaypoint()){
            c.msg(ChatColor.RED+g.name()+" is a region's waypoint, so it's named after the region");
            return;
        }
        if(!checkGWPName(c, a[1], g))
            return;
        edits.change(g.id(), a[1], null, null, WaypointEdits.now());
        gwpEdited(c, g.id(), "Renamed global waypoint "+g.name()+" to "+a[1]);
    }

    @SuppressWarnings("unused")
    @Cmd(desc="Show a global waypoint's description, or with = set it (nothing after = clears it)",
            usage="<name> [= <description>]", permission=GWP_EDIT)
    public void gwpdesc(CallInfo c){
        String[] a = splitAtEquals(c);
        NavGraph.GlobalWaypoint g = findGWP(c, a[0]);
        if(g==null)
            return;
        if(a[1]==null){
            c.msg(ChatColor.AQUA+g.name()+": "+ChatColor.RESET+(g.desc().isEmpty() ? "(no description)" : g.desc()));
            return;
        }
        WaypointEdits edits = editsOrRefuse(c);
        if(edits==null)
            return;
        edits.change(g.id(), null, null, a[1], WaypointEdits.now());
        gwpEdited(c, g.id(), (a[1].isEmpty() ? "Cleared the description of " : "Set the description of ")+g.name());
    }

    @SuppressWarnings("unused")
    @Cmd(desc="Delete a global waypoint (not a region's); NPCs that have it lose it", usage="<name>",
            permission=GWP_EDIT)
    public void gwpdel(CallInfo c){
        WaypointEdits edits = editsOrRefuse(c);
        if(edits==null)
            return;
        NavGraph.GlobalWaypoint g = findGWP(c, String.join(" ", c.getArgs()).trim());
        if(g==null)
            return;
        if(g.regionWaypoint()){
            c.msg(ChatColor.RED+g.name()+" is a region's waypoint, so it can't be deleted while the region exists");
            return;
        }
        edits.delete(g.id(), WaypointEdits.now());
        gwpEdited(c, g.id(), "Deleted global waypoint "+g.name()+" ("+g.id()+")");
    }

    @SuppressWarnings("unused")
    @Cmd(desc="Make an NPC path to the named waypoint", usage="[name...]", cz=true)
    public void go(CallInfo c){
        String name = String.join(" ", c.getArgs());
        GeminiNPCTrait t = c.getCitizen();
        try {
            t.pathTo(name);
            t.navCompletionHandler = (code, dist) ->
                        c.msg(ChatColor.AQUA+"path to "+name+" completed: "+code.label+", dist="+dist);
            c.msg("Navigating to "+name+": "+t.waypoints.getWaypoint(name).toString());
        } catch (Waypoints.Exception e) {
            c.msg(ChatColor.RED+"Waypoint path error: "+e.getMessage());
        }
    }

    @SuppressWarnings("unused")
    @Cmd(desc="show number of API requests made",argc=0)
    public void reqs(CallInfo c){
        c.msg(ChatColor.AQUA+"Requests total since boot: "+request_count);
        c.msg(ChatColor.AQUA+"Requests in last minute: "+eventRateTracker.getEventsInLastMinute());
    }

    @SuppressWarnings("unused")
    @Cmd(desc="toggle debugging for NPC (mainly paths)", cz=true, argc=0)
    public void debug(CallInfo c){
        GeminiNPCTrait t = c.getCitizen();
        if(t!=null){
            t.debug = !t.debug;
            c.msg(ChatColor.AQUA+"Debugging "+t.debug+" for "+t.getNPC().getName());
        }
    }

    @SuppressWarnings("unused")
    @Cmd(desc="temporarily disable calls to the AI model",argc=0)
    public void disable(CallInfo c){
        c.msg(ChatColor.AQUA+"Disabling AI model calls");
        callsEnabled = false;
    }

    @SuppressWarnings("unused")
    @Cmd(desc="enable calls to the AI model",argc=0)
    public void enable(CallInfo c){
        c.msg(ChatColor.AQUA+"Enable AI model calls");
        callsEnabled = true;
    }

    @SuppressWarnings("unused")
    @Cmd(desc="set the gender", cz=true,argc=1)
    public void gender(CallInfo c){
        String gender = c.getArgs()[0];
        c.msg(ChatColor.AQUA+"Setting gender to "+gender);
        c.getCitizen().setGender(gender);
    }

    @SuppressWarnings("unused")
    @Cmd(desc="set the chance (0-1) that this NPC will respond to another NPC's message", cz=true, argc=1)
    public void setrespond(CallInfo c) {
        String arg = c.getArgs()[0];
        try {
            double prob = Double.parseDouble(arg);
            if(prob<0 || prob>1){
                c.msg(ChatColor.RED+"Probability must be between 0 and 1");
                return;
            }
            GeminiNPCTrait t = c.getCitizen();
            t.npcRespondProb = prob;
            c.msg(ChatColor.AQUA+"Set NPC respond probability to "+prob);
        } catch (NumberFormatException e) {
            c.msg(ChatColor.RED+"Invalid probability: "+arg);
        }
    }

    @Cmd(desc="dump memory to console", cz=true,argc=0)
    public void dumpmem(CallInfo c){
        GeminiNPCTrait t = c.getCitizen();
        if(t.chat==null)
            c.msg("That NPC hasn't talked to anyone yet");
        else
            t.chat.dumpMem();   // every conversation, one per player
    }

    @Cmd(desc="show system prompt on console", cz=true, argc=0)
    public void prompt(CallInfo c){
        GeminiNPCTrait t = c.getCitizen();
        t.plugin.getLogger().info(t.getSystemInstructions());
    }

    @Cmd(desc="show NPC's context object on console, as if talking to you or the player named",
            usage="[PLAYER]", cz=true)
    public void context(CallInfo c){
        GeminiNPCTrait t = c.getCitizen();
        // the quest guidance depends on who the NPC is talking to; from the console with no player named,
        // there's no player, so only world quests count
        UUID partner;
        try {
            if(c.getArgs().length>1)
                throw new QuestException("usage: /gemini context [PLAYER]");
            Player p = c.getPlayer();
            partner = c.getArgs().length==1 ? QuestCommands.findPlayer(c.getArgs()[0])
                    : p==null ? null : p.getUniqueId();
        } catch (QuestException e) {
            c.msg(ChatColor.RED + e.getMessage());
            return;
        }
        if(partner==null)
            c.msg("No player given, so only world quests are included; try /gemini context PLAYER");
        JsonObject o = t.getContextBuilder().getContext(partner);
        t.plugin.getLogger().info(o.toString());
    }

    @Cmd(desc="show private NPC map object on console", cz=true, argc=0)
    public void map(CallInfo c){
        GeminiNPCTrait t = c.getCitizen();
        for(Map.Entry<String, Object> e: t.getTemplateFunctions().npcMap.entrySet()){
            t.plugin.getLogger().info(e.getKey()+" = "+e.getValue().toString());
        }
    }

    @SuppressWarnings("unused")
    @Cmd(desc="quick set of persona and/or gender, e.g. qs Boris g=male p=soldier1. If name is 's', selected npc is used")
    public void qs(CallInfo c){
        String[] args = c.getArgs();
        if(args.length<1){
            c.msg(ChatColor.RED+"need at least an NPC name");
            return;
        }
        String name = args[0];
        GeminiNPCTrait t;
        if(name.equals("s")) {
            t = c.getCitizen();
            if(t == null){
                c.msg(ChatColor.RED+"No NPC selected");
                return;
            }
        } else {
            t = chatters.stream()
                    .filter(npc -> npc.getName().equals(name))
                    .findFirst()
                    .map(Plugin::getTraitFor)
                    .orElse(null);
        }
        if(t==null){
            c.msg(ChatColor.RED+"No such NPC "+name);
            return;
        }
        t.update(); // force an update, handy in debugging

        for(int i=1;i<args.length;i++){
            String arg = args[i];
            switch (arg.substring(0, 2)) {
                case "p=" -> {
                    String persona = arg.substring(2);
                    if (personae.containsKey(persona)) {
                        t.setPersona(persona);
                    } else {
                        Plugin.warn("No persona " + persona + " exists");
                        c.msg("org.pale.gemininpc.ai.Persona " + ChatColor.RED + persona + ChatColor.YELLOW
                                + " does not exist");
                    }
                }
                case "g=" -> {
                    String gender = arg.substring(2);
                    t.setGender(gender);
                }
                default -> c.msg(ChatColor.RED + "Unknown argument " + arg);
            }
        }
    }
}