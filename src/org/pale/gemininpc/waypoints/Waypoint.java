package org.pale.gemininpc.waypoints;

import org.bukkit.Location;

import static org.bukkit.Bukkit.getServer;

public class Waypoint {
    final int x, y, z;      // the block the feet are in
    final String world;
    final public String name;
    /// The id of the global waypoint (from `navgraph.json`) this was imported from, or null if it's one
    /// of the NPC's own. Global waypoints are saved as just their ids and can't be changed here.
    final public String globalId;

    public String desc;    // description for use by the NPC
    Location loc;   // used to store more detailed positions; generated automatically if not present

    public Waypoint(String world, String name, String desc, int x, int y, int z) {
        this(world, name, desc, x, y, z, null);
    }

    public Waypoint(String world, String name, String desc, int x, int y, int z, String globalId) {
        this.world = world;
        this.name = name;
        this.desc = desc;
        this.x = x;
        this.y = y;
        this.z = z;
        this.globalId = globalId;
        loc = new Location(getServer().getWorld(world), x + 0.5, y, z + 0.5);
    }

    public boolean isGlobal() {
        return globalId != null;
    }

    @Override
    public String toString() {
        String s = "(" + x + "," + y + "," + z + ") ";
        return isGlobal() ? s + "[global " + globalId + "] " + desc : s + desc;
    }

    public void setLocation(Location location) {
        loc = location;
    }
}
