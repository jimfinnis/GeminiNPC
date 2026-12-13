package org.pale.gemininpc.tools;

import org.bukkit.Bukkit;
import org.pale.gemininpc.GeminiNPCTrait;
import org.pale.gemininpc.Plugin;

import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

/// Tools are functions the LLM can call in the middle of its turn to ask the server about the world, such
/// as what's in nearby chests, before it writes its reply. langchain4j's `AiServices` runs the loop: the
/// model asks for a tool, the tool's `@Tool` method runs, and the result goes back to the model.
///
/// An NPC gets the tool groups its YAML persona lists under `tools:`. Each group is an object with `@Tool`
/// methods, made for each NPC by a factory registered here.
///
/// Tool methods run on the request's background thread, but the world must only be read on the main
/// thread, so they read it through `onMainThread`.
public class NPCTools {
    private static final Map<String, Function<GeminiNPCTrait, Object>> GROUPS = new LinkedHashMap<>();
    static {
        GROUPS.put("chests", ChestTools::new);
        GROUPS.put("regions", RegionTools::new);
    }

    /// The names of the tool groups.
    public static Set<String> names() {
        return GROUPS.keySet();
    }

    /// The tool objects for an NPC, for the groups named. Unknown names are skipped; `Persona` warns about
    /// them when it loads.
    public static List<Object> create(GeminiNPCTrait trait, Collection<String> groups) {
        List<Object> tools = new ArrayList<>();
        for(String g: groups){
            var f = GROUPS.get(g);
            if(f!=null)
                tools.add(f.apply(trait));
        }
        return tools;
    }

    /// How long a tool waits for the main thread before giving up.
    static final long MAIN_THREAD_TIMEOUT_S = 5;

    /// What a tool returns if it's called again with the same arguments in the same turn.
    static final String REPEATED = "You have just done that, and the result is above. Don't do it again; "
            + "reply now using what you found.";

    /// The calls (tool and arguments) made in the current turn, for the request thread running the turn.
    /// langchain4j runs tools on the thread that made the request, so each turn has its own set. Null
    /// outside a turn (e.g. in tests).
    private static final ThreadLocal<Set<String>> turnCalls = new ThreadLocal<>();

    /// Called by `Chat` around each turn, so that repeated calls can be spotted.
    public static void startTurn() {
        turnCalls.set(new HashSet<>());
    }

    public static void endTurn() {
        turnCalls.remove();
    }

    /// Whether this call, e.g. "directions_to_place(Barracks)", has already been made in this turn, noting
    /// it if not. Models sometimes call a tool over and over with the same arguments, and since each call
    /// resends the whole conversation, including every earlier result, that gets expensive quickly.
    static boolean repeated(String call) {
        Set<String> calls = turnCalls.get();
        return calls!=null && !calls.add(call);
    }

    /// Run a tool call's work on the main thread and return its result, waiting for it. Safe from a
    /// request's thread, because the main thread never waits for those (their replies come back through a
    /// queue). If it fails or takes too long, returns a message for the model instead of throwing, so the
    /// NPC can still reply. If the same call (`tool`, with its arguments) was already made this turn,
    /// returns a message telling the model to stop instead.
    static String onMainThread(String tool, Callable<String> c) {
        if(repeated(tool)) {
            Plugin.log("Tool call repeated, not run again: " + tool);
            return REPEATED;
        }
        try {
            if(Bukkit.isPrimaryThread())
                return c.call();
            return Bukkit.getScheduler().callSyncMethod(Plugin.getInstance(), c)
                    .get(MAIN_THREAD_TIMEOUT_S, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            Plugin.warn("Tool " + tool + " timed out waiting for the server");
            return "You couldn't check just now.";
        } catch (Exception e) {
            Plugin.warn("Tool " + tool + " failed: " + e);
            return "You couldn't check just now.";
        }
    }
}
