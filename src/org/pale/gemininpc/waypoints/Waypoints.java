package org.pale.gemininpc.waypoints;

import net.citizensnpcs.api.ai.Navigator;
import net.citizensnpcs.api.util.DataKey;
import org.bukkit.Location;
import org.pale.gemininpc.GeminiNPCTrait;
import org.pale.gemininpc.Plugin;

import java.util.*;

import static org.bukkit.Bukkit.getServer;

public class Waypoints {

    public static class Exception extends java.lang.Exception {
        public Exception(String msg){
            super(msg);
        }
    }

    /// All the NPC's waypoints, its own and the global ones it has imported, keyed by lower-cased name.
    final Map<String, Waypoint> waypoints = new HashMap<>();

    /// The ids of the global waypoints the NPC has imported, in the order imported. This is what's saved;
    /// `resolveGlobals` turns them into entries in `waypoints`. An id that can't be resolved (say the
    /// waypoint has gone from `navgraph.json`) stays here, so it comes back if the waypoint does.
    private final List<String> globalIds = new ArrayList<>();

    /// How far, in blocks, Citizens is asked to path in one go (see `pathTo`). Until routing over the
    /// navgraph is written, a global waypoint further away than this can't be gone to.
    public static final double DIRECT_RANGE = 100;

    private static String key(String name) {
        return name.trim().toLowerCase();
    }

    public void add(String name, String world, String desc, int x, int y, int z) {
        Waypoint w = new Waypoint(world, name, desc, x, y, z);
        waypoints.put(key(name), w);
    }

    public void add(String name, String desc, Location loc) {
        if(loc.getWorld()==null)
            return;
        add(name, loc.getWorld().getName(), desc, loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }

    /// Delete a waypoint. For a global one, this un-imports it.
    public void delete(String name) throws Exception {
        Waypoint w = waypoints.remove(key(name));
        if(w==null)
            throw new Exception("Waypoint not found: " + name);
        if(w.isGlobal())
            globalIds.remove(w.globalId);
    }

    public Waypoint getWaypoint(String name) throws Exception {
        Waypoint w = waypoints.get(key(name));
        if(w==null)throw new Exception("No such waypoint " + name);
        return w;
    }

    public Set<String> getWaypointNames(){
        return waypoints.keySet();
    }

    public Collection<Waypoint> getAll(){
        return waypoints.values();
    }

    public int getNumberOfWaypoints(){
        return waypoints.size();
    }

    /// The ids of the imported global waypoints, including any that can't currently be resolved.
    public List<String> getGlobalIds(){
        return Collections.unmodifiableList(globalIds);
    }

    /// Import a global waypoint, found by name or id, and resolve it at once. Refused if the NPC is in
    /// another world from the navgraph's, since the navgraph mustn't be used for it.
    /// @param npcWorld the name of the NPC's world, or null if it isn't known
    /// @return the waypoint imported
    public NavGraph.GlobalWaypoint importGlobal(NavGraph graph, String nameOrId, String npcWorld) throws Exception {
        if(npcWorld!=null && !npcWorld.equals(graph.world))
            throw new Exception("The NPC is in world " + npcWorld + ", but the global waypoints are in "
                    + graph.world);
        NavGraph.FindResult r = graph.find(nameOrId);

        if(r.hasError()){
            throw new Exception(r.error());
        }

        var g = r.wp();

        if(g==null)
            throw new Exception("No global waypoint called " + nameOrId.trim());
        if(globalIds.contains(g.id()))
            throw new Exception("This NPC already has global waypoint " + g.name());
        if(g.pos()==null)
            throw new Exception("Global waypoint " + g.name() + " has no position yet");
        Waypoint clash = waypoints.get(key(g.name()));
        if(clash!=null)
            throw new Exception("This NPC already has a waypoint called " + clash.name
                    + "; delete it first to import the global one");
        globalIds.add(g.id());
        put(g, graph.world);
        return g;
    }

    /// Make a waypoint from a global one. The navgraph's positions are the block stood on, ours the block
    /// the feet are in, hence the `+ 1`.
    private void put(NavGraph.GlobalWaypoint g, String world) {
        NavGraph.Pos p = g.pos();
        waypoints.put(key(g.name()), new Waypoint(world, g.name(), g.desc(), p.x(), p.y() + 1, p.z(), g.id()));
    }

    /// Turn the imported ids into waypoints from the graph, replacing any resolved before (so a reload
    /// picks up renames and moves). An NPC's own waypoint wins over a global one with the same name.
    /// @return what went wrong, if anything, one line for each id that couldn't be resolved
    public List<String> resolveGlobals(NavGraph graph) {
        waypoints.values().removeIf(Waypoint::isGlobal);
        List<String> problems = new ArrayList<>();
        for(String id: globalIds){
            NavGraph.GlobalWaypoint g = graph.byId(id);
            if(g==null)
                problems.add("global waypoint " + id + " is not in the navgraph");
            else if(g.pos()==null)
                problems.add("global waypoint " + g.name() + " (" + id + ") has no position");
            else if(waypoints.containsKey(key(g.name())))
                problems.add("global waypoint " + g.name() + " (" + id + ") has the same name as one of the "
                        + "NPC's own waypoints, which is used instead");
            else
                put(g, graph.world);
        }
        return problems;
    }

    public void save(DataKey root){
        root.removeKey("waypoints");
        root.removeKey("globalwaypoints");
        int i =0;
        for(String s: waypoints.keySet()){
            Waypoint w = waypoints.get(s);
            if(w.isGlobal())
                continue;   // saved as just an id, below
            root.setString("waypoints."+i+".name", s);
            root.setInt("waypoints."+i+".x", w.x);
            root.setInt("waypoints."+i+".y", w.y);
            root.setInt("waypoints."+i+".z", w.z);
            root.setString("waypoints."+i+".desc", w.desc);
            root.setString("waypoints."+i+".world", w.world);
            i++;
        }
        for(i=0; i<globalIds.size(); i++)
            root.setString("globalwaypoints."+i+".id", globalIds.get(i));
    }

    /// Load the NPC's own waypoints and the ids of its global ones; the caller then resolves the ids with
    /// `resolveGlobals`.
    public void load(DataKey root){
        waypoints.clear();
        globalIds.clear();
        if(root.keyExists("globalwaypoints")) {
            for (DataKey key : root.getRelative("globalwaypoints").getIntegerSubKeys()) {
                String id = key.getString("id");
                if (id != null && !id.isEmpty() && !globalIds.contains(id))
                    globalIds.add(id);
            }
        }
        if(!root.keyExists("waypoints")) return;
        for(DataKey key: root.getRelative("waypoints").getIntegerSubKeys()){
            String name = key.getString("name");
            int x = key.getInt("x");
            int y = key.getInt("y");
            int z = key.getInt("z");
            String desc = key.getString("desc");
            String world;
            if(key.keyExists("world")){
                world = key.getString("world");
            } else {
                world = getServer().getWorlds().get(0).getName();
            }
            add(name, world, desc, x, y, z);
        }
    }

    public Location pathTo(GeminiNPCTrait t, String name) throws Exception {
        Waypoint w = waypoints.get(key(name));
        // wonder what this does in a different world???
        if(w==null)throw new Exception("No such waypoint " + name);
        Navigator navigator = t.getNPC().getNavigator();
        final Location loc = new Location(t.getNPC().getEntity().getWorld(), w.x+0.5, w.y, w.z+0.5);
        if(w.isGlobal()){
            // a global waypoint is in the navgraph's world, and mustn't be used for an NPC in another
            if(!w.world.equals(loc.getWorld().getName()))
                throw new Exception("Waypoint " + w.name + " is in world " + w.world + ", but the NPC is in "
                        + loc.getWorld().getName());
            // Until routing over the navgraph is written, a far global waypoint would just fail, so refuse it.
            double d = loc.distance(t.getNPC().getEntity().getLocation());
            if(d > DIRECT_RANGE)
                throw new Exception("Waypoint " + w.name + " is " + (int)d + " blocks away, too far to walk "
                        + "to without routing (at most " + (int)DIRECT_RANGE + ")");
        }
        var p = navigator.getLocalParameters();
        // p.range((float)loc.distance(t.getNPC().getEntity().getLocation())+5.0f);
        p.range((float)DIRECT_RANGE);

        if(!navigator.canNavigateTo(loc)){
            Plugin.log("Cannot navigate to waypoint "+name+" at "+loc+" from "+t.getNPC().getEntity().getLocation());
        }

        navigator.setTarget(loc);
        Plugin.log("Target set - "+t.getNPC().getFullName()+" to waypoint "+name+" at "+loc);
        /*
        p.stuckAction( (npc1, navigator) -> {
            Plugin.log("STUCK. Teleporting "+npc1.getFullName()+" to waypoint "+name+" at "+loc);
            navigator.cancelNavigation();
            // if we are stuck, we should just teleport to the waypoint
            t.getNPC().teleport(loc.add(0,1,0), PlayerTeleportEvent.TeleportCause.PLUGIN);
            return true;
        });

         */
        return loc;
    }

    public record NearWaypointResult(String name, double distanceSquared, Waypoint waypoint) {
    }

    public NearWaypointResult getNearWaypoint(Location loc,double thresholdSquared) {
        double min = 1000000;
        Waypoint near = null;
        for(String s: waypoints.keySet()) {
            Waypoint w = waypoints.get(s);
            if(w.loc.getWorld() == loc.getWorld()) { // only consider waypoints in the same world
                double d = loc.distanceSquared(w.loc);
                if (d < min && d < thresholdSquared) {
                    min = d;
                    near = w;
                }
            }
        }
        if(near!=null){
            return new NearWaypointResult(near.name, min, near);
        } else {
            return null;
        }
    }

}
