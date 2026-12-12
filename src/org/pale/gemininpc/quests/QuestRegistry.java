package org.pale.gemininpc.quests;

import net.citizensnpcs.api.npc.NPC;
import org.bukkit.entity.Player;
import org.pale.gemininpc.quests.actions.ActionContext;
import org.pale.gemininpc.quests.actions.ActionList;
import org.pale.gemininpc.quests.expr.Value;
import org.pale.gemininpc.quests.triggers.TriggerEvent;

import java.util.*;

/// All the loaded quests, by ID, with the checks which need more than one quest file (such as `requires`)
/// or need to know which NPCs exist, and the rules for which quests are active for a player. It doesn't
/// use the plugin, so it can be tested; `Plugin` builds a new one each time the config is loaded, passing
/// in the same `QuestStates` each time so that progress survives a reload.
///
/// A quest is active for a player once every quest it requires is complete for them, and stays active
/// until its own `complete-when` is true. So a quest with no `requires` is active from the start. There's
/// no separate step to start a quest.
public class QuestRegistry {
    private final Map<String, Quest> quests = new LinkedHashMap<>();
    // the file each quest came from, by quest ID, for messages
    private final Map<String, String> files = new HashMap<>();
    private final QuestStates states;

    public QuestRegistry(QuestStates states){
        this.states = states;
    }

    public QuestStates getStates(){
        return states;
    }

    /// Add a quest which has just been loaded. Throws a `QuestException` if another quest has the same ID,
    /// in which case the first one is kept.
    public void add(Quest q, String fileName){
        String other = files.get(q.id);
        if(other!=null)
            throw new QuestException("quest id \"" + q.id + "\" is already used by " + other);
        quests.put(q.id, q);
        files.put(q.id, fileName);
    }

    public Quest get(String id){
        return quests.get(id);
    }

    public Collection<Quest> all(){
        return Collections.unmodifiableCollection(quests.values());
    }

    public int size(){
        return quests.size();
    }

    // ---- quest state ----

    /// True if the quest is complete for the player (or for the world, if it's a world quest).
    public boolean isComplete(Quest q, UUID player){
        Instance inst = states.get(q, player);
        return inst!=null && inst.completed;
    }

    /// True if the quest is active for the player: everything it requires is complete for them, and it
    /// isn't complete itself. A required quest which doesn't exist is never complete (and gives a warning
    /// when the quests load), so a quest requiring it is never active.
    public boolean isActive(Quest q, UUID player){
        if(isComplete(q, player))
            return false;
        for(String r: q.requires){
            Quest rq = quests.get(r);
            if(rq==null || !isComplete(rq, player))
                return false;
        }
        return true;
    }

    /// The player's state for a quest if the quest is active for them, creating it the first time; null if
    /// the quest isn't active.
    public Instance activeInstance(Quest q, UUID player){
        return isActive(q, player) ? states.getOrCreate(q, player) : null;
    }

    /// The quests active for a player, in the order they were loaded.
    public List<Quest> activeQuests(UUID player){
        return quests.values().stream().filter(q -> isActive(q, player)).toList();
    }

    /// The quest prompts for an NPC talking to a player: the `prompt` of every condition whose `when` is
    /// true, for the participant entries that are this NPC (names matched with `QuestNPCs`), in the order
    /// the quests were loaded and the conditions are in their files. Each quest's prompts are followed by the
    /// `text` of its rumours which spread to this NPC (in `spreads-to` and not in `except`, names matched the
    /// same way) and whose
    /// fact is true in the state used for this player.
    ///
    /// Quests which are active or complete for the player both count; only quests which haven't started
    /// give nothing. Complete quests count so that a stage reached by the very fact that completes the
    /// quest (e.g. Angren once he admits he is Lofgar, in the example) still gets its prompt, and so that
    /// NPCs go on knowing how a quest ended.
    /// @param npcId the Citizens ID of the NPC
    /// @param player who the NPC is talking to; world quests use the world's state whoever it is. If null
    ///               (no player, e.g. from the console), only world quests give prompts.
    public List<String> promptsFor(int npcId, UUID player){
        List<String> prompts = new ArrayList<>();
        for(Quest q: quests.values()){
            if(player==null && q.player_only)
                continue;   // a player quest's state needs a player; null is where world state is kept
            if(!isActive(q, player) && !isComplete(q, player))
                continue;
            for(var e: q.npcData.entrySet()){
                if(!QuestNPCs.matches(npcId, e.getKey()))
                    continue;
                Instance inst = states.getOrCreate(q, player);
                for(NPCQuestCondition c: e.getValue().conditions){
                    if(c.prompt!=null && inst.test(c.when))
                        prompts.add(c.prompt);
                }
            }
            // then the rumours this NPC has heard: those of facts which are true in this state, so only for
            // the player who made them true (or everyone, in a world quest). With no state yet, every fact is
            // false, so there are none.
            Instance inst = states.get(q, player);
            if(inst==null)
                continue;
            for(var f: q.facts.entrySet()){
                if(f.getValue().rumours.isEmpty() || !inst.get(f.getKey()).equals(Value.TRUE))
                    continue;
                for(Fact.Rumour r: f.getValue().rumours){
                    if(r.reaches(npcId))
                        prompts.add(r.text());
                }
            }
        }
        return prompts;
    }

    /// A quest action an NPC can do now.
    public record OfferedAction(Quest quest, String name, String desc, ActionList actions) {}

    /// The quest actions an NPC can do now, talking to a player: those of every condition whose `when` is
    /// true, for the participant entries that are this NPC, in quests active for the player. Unlike prompts,
    /// complete quests don't count, since their state is finished with.
    /// @param player who the NPC is talking to; if null, only world quests count
    public List<OfferedAction> actionsFor(int npcId, UUID player){
        List<OfferedAction> offered = new ArrayList<>();
        for(Quest q: quests.values()){
            if((player==null && q.player_only) || !isActive(q, player))
                continue;
            for(var e: q.npcData.entrySet()){
                if(!QuestNPCs.matches(npcId, e.getKey()))
                    continue;
                Instance inst = states.getOrCreate(q, player);
                for(NPCQuestCondition c: e.getValue().conditions){
                    if(!c.actions.isEmpty() && inst.test(c.when)){
                        for(NPCQuestCondition.Action a: c.actions.values())
                            offered.add(new OfferedAction(q, a.name(), a.desc(), a.actions()));
                    }
                }
            }
        }
        return offered;
    }

    /// What happened when the LLM named an action.
    public enum ActionOutcome {
        RAN,                // a quest action offered now, which has been run
        NOT_OFFERED,        // one of this NPC's quest actions, but not offered now, so ignored
        NOT_QUEST_ACTION    // not a quest action for this NPC; it may be a built-in action
    }

    /// Run a quest action the LLM has chosen, if it's offered now; it's checked again here because the reply
    /// can arrive some time after the request that offered it. The actions run on the player's state, then
    /// the quest is checked for completion. `log` gets a description of what happened.
    /// @param npc the NPC, for actions that need it; may be null
    /// @param playerObj the player, for actions that need it; may be null (e.g. if they've logged out)
    public ActionOutcome runNPCAction(int npcId, NPC npc, UUID player, Player playerObj, String name,
                                      List<String> log){
        for(OfferedAction a: actionsFor(npcId, player)){
            if(a.name().equals(name)){
                Instance inst = states.getOrCreate(a.quest(), player);
                a.actions().run(new ActionContext(inst, playerObj, npc, null));
                log.add(a.quest().id + " action " + name);
                if(checkCompletion(a.quest(), inst))
                    log.add(a.quest().id + " completed");
                return ActionOutcome.RAN;
            }
        }
        // is it one of this NPC's quest actions at all?
        for(Quest q: quests.values()){
            for(var e: q.npcData.entrySet()){
                if(!QuestNPCs.matches(npcId, e.getKey()))
                    continue;
                for(NPCQuestCondition c: e.getValue().conditions){
                    if(c.actions.containsKey(name)){
                        log.add(q.id + " action " + name + " isn't offered now, so it was ignored");
                        return ActionOutcome.NOT_OFFERED;
                    }
                }
            }
        }
        return ActionOutcome.NOT_QUEST_ACTION;
    }

    /// Warn about quest actions with the same name as a built-in action. While the quest action is offered
    /// it's the one used, but the LLM sees both, which is confusing. Returns warnings, each starting with the
    /// quest file's name.
    public List<String> checkActionNames(Collection<String> builtIn){
        List<String> warnings = new ArrayList<>();
        for(Quest q: quests.values()){
            for(var e: q.npcData.entrySet()){
                for(NPCQuestCondition c: e.getValue().conditions){
                    for(String name: c.actions.keySet()){
                        if(builtIn.contains(name))
                            warnings.add(files.get(q.id) + ": participants." + e.getKey() + ": action \"" + name
                                    + "\" has the same name as a built-in action; rename it");
                    }
                }
            }
        }
        return warnings;
    }

    /// Check whether a quest has just been completed, after its facts have changed, and mark it complete if
    /// so. Returns true if it has. Quests which require it become active as a result.
    /// Later, this is where `on-complete` will run.
    public boolean checkCompletion(Quest q, Instance inst){
        if(inst.completed || q.completeWhen==null || !inst.test(q.completeWhen))
            return false;
        inst.completed = true;
        return true;
    }

    /// Run an event through the triggers of every quest active for the player, running the actions of any
    /// that match, then check those quests for completion. Returns what happened, for the log, e.g.
    /// `["banner triggers #1", "banner completed"]`; empty if no trigger fired.
    ///
    /// The active quests are found before any triggers run, so a quest which only becomes active because
    /// this event completed another one doesn't also see the event.
    public List<String> fire(Player p, TriggerEvent e){
        UUID player = p.getUniqueId();  // each player has a unique UUID
        // create a new hashmap which maps quests to active instances
        // of that quest for this player.
        Map<Quest, Instance> active = new LinkedHashMap<>();
        for(Quest q: quests.values()){
            // get any active instance for the player, and add to the map.
            // There's probably a clever way to do this.
            Instance inst = activeInstance(q, player);
            if(inst!=null)
                active.put(q, inst);
        }
        // Now go over all the active instances for the player, and check all the
        // quest triggers. Keep a list of those which have fired for debugging purposes,
        // which we return.
        List<String> fired = new ArrayList<>();
        for(var entry: active.entrySet()){
            Quest q = entry.getKey();
            Instance inst = entry.getValue();
            boolean changed = false;
            // check all the quest's triggers; use a for-loop rather than a foreach
            // so we can add the index to the output.
            for(int i=0; i<q.triggers.size(); i++){
                // this will test and run the trigger if its conditions hold.
                if(q.triggers.get(i).check(inst, p, e)){
                    fired.add(q.id + " triggers #" + (i+1));
                    changed = true;
                }
            }
            // if a quest fired, we check to see if the quest has completed.
            if(changed && checkCompletion(q, inst))
                fired.add(q.id + " completed"); // and record if so.
        }
        return fired;   // return the list.
    }

    /// Check that every quest's `requires` names a quest which exists. Call this once all the quests are
    /// loaded. Returns warnings, each starting with the quest file's name.
    public List<String> checkRequires(){
        List<String> warnings = new ArrayList<>();
        for(Quest q: quests.values()){
            for(String r: q.requires){
                if(r.equals(q.id))
                    warnings.add(files.get(q.id) + ": requires: the quest requires itself, so it can never start");
                else if(!quests.containsKey(r))
                    warnings.add(files.get(q.id) + ": requires: there is no quest \"" + r
                            + "\", so this quest can never start");
            }
        }
        return warnings;
    }

    /// Check that the NPC names used in quests each find exactly one NPC, or a group (see
    /// `QuestNPCs.resolve`). Returns warnings, each starting with the quest file's name.
    public List<String> checkNPCs(Collection<QuestNPCs.NPCInfo> npcs){
        List<String> warnings = new ArrayList<>();
        for(Quest q: quests.values()){
            String file = files.get(q.id);
            // participants are given prompts, so they need the trait, and each single NPC must be a
            // different one (a group may overlap them, giving its members the group's prompts as well)
            Map<Integer, String> participantIds = new HashMap<>();
            for(String npc: q.npcData.keySet()){
                String where = file + ": participants." + npc + ": ";
                QuestNPCs.Resolution r = resolveChecked(npc, where, npcs, warnings);
                for(QuestNPCs.NPCInfo i: r.npcs()){
                    if(i.persona()==null)
                        warnings.add(where + "NPC \"" + i.name() + "\"" + (r.isGroup() ? ", in the group," : "")
                                + " doesn't have the GeminiNPC trait, so it can't be given quest prompts");
                }
                if(r.npc()!=null){
                    String other = participantIds.put(r.npc().id(), npc);
                    if(other!=null)
                        warnings.add(where + "this is the same NPC (\"" + r.npc().name() + "\") as participants."
                                + other + "; put them together");
                }
            }
            // other references (e.g. who an item is given to) can be any NPC
            for(int i=0; i<q.triggers.size(); i++){
                for(String npc: q.triggers.get(i).npcNames())
                    resolveChecked(npc, file + ": triggers #" + (i+1) + ": ", npcs, warnings);
            }
            // rumours go into prompts, but a group may include NPCs without the trait, who just don't hear them
            for(var f: q.facts.entrySet()){
                for(Fact.Rumour rumour: f.getValue().rumours){
                    for(String npc: rumour.npcNames())
                        resolveChecked(npc, file + ": facts." + f.getKey() + ": spreads-to: ", npcs, warnings);
                    for(String npc: rumour.except())
                        resolveChecked(npc, file + ": facts." + f.getKey() + ": except: ", npcs, warnings);
                }
            }
        }
        return warnings;
    }

    /// Resolve a name for `checkNPCs`, adding a warning if it finds nothing, or if it's a group that hides
    /// an NPC or persona of the same name.
    private static QuestNPCs.Resolution resolveChecked(String name, String where,
                                                      Collection<QuestNPCs.NPCInfo> npcs, List<String> warnings){
        QuestNPCs.Resolution r = QuestNPCs.resolve(name, npcs);
        if(r.problem()!=null)
            warnings.add(where + r.problem());
        else if(r.isGroup() && QuestNPCs.namesAnNPC(name, npcs))
            warnings.add(where + "\"" + name + "\" is a group, and also the name or persona of an NPC; "
                    + "it means the group");
        return r;
    }
}
