package org.pale.gemininpc.waypoints;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/// The mapper's `navgraph.json`: the path network NPCs will route on, and the global waypoints linked to
/// it. The format is owned by the mapper project and documented in its `INTERFACES.md`; don't change it
/// from here.
///
/// So far only the waypoints are used (see `Waypoints.resolveGlobals`), but the whole file is read and
/// checked, ready for routing. Positions are as in the file, the block stood on, so the feet are at `y + 1`.
///
/// Bukkit-free, so it can be unit tested.
public class NavGraph {
    /// The only format version this code understands.
    public static final int VERSION = 1;

    /// The world of a file with no `world` field: one written before the field was added (see `INTERFACES.md`).
    public static final String DEFAULT_WORLD = "world";

    /// The file couldn't be read, or isn't a version-1 navgraph. The message says where the problem is.
    public static class FormatException extends Exception {
        public FormatException(String msg) {
            super(msg);
        }
    }

    /// A block position, the block stood on.
    public record Pos(int x, int y, int z) {
        @Override
        public String toString() {
            return x + "," + y + "," + z;
        }
    }

    /// A node of the graph. `id` is for debugging only: it changes whenever the graph is rebuilt. `part` is
    /// the connected piece of the graph it's in.
    public record Node(String id, Pos pos, int part) {}

    /// An undirected edge from node `a` to node `b` (indices into `nodes`) through `via`.
    public record Edge(int a, int b, double length, List<Pos> via, List<Pos> doors, List<Pos> ironDoors) {}

    /// A global waypoint. `id` is permanent, so it's what to store; `name` is unique but can change. `pos`
    /// is null if the waypoint has no position, and then so are `edge`, `along` and `off`, which link it
    /// to the graph.
    public record GlobalWaypoint(String id, String name, Integer region, boolean regionWaypoint, Pos pos,
                                 boolean auto, Integer edge, Double along, Double off) {}

    /// The Bukkit world (as `World.getName()` gives it) the graph is of. Don't use the graph, or its
    /// waypoints, for an NPC in any other world.
    public final String world;
    public final List<Node> nodes;
    public final List<Edge> edges;
    public final List<GlobalWaypoint> waypoints;
    private final Map<String, GlobalWaypoint> byId = new HashMap<>();
    private final Map<String, GlobalWaypoint> byName = new HashMap<>();   // lower-cased names

    private NavGraph(String world, List<Node> nodes, List<Edge> edges, List<GlobalWaypoint> waypoints) {
        this.world = world;
        this.nodes = List.copyOf(nodes);
        this.edges = List.copyOf(edges);
        this.waypoints = List.copyOf(waypoints);
        for (GlobalWaypoint w : waypoints) {
            byId.put(w.id(), w);
            byName.put(w.name().toLowerCase(), w);
        }
    }

    /// A graph with nothing in it, used when there's no file.
    public static NavGraph empty() {
        return new NavGraph(DEFAULT_WORLD, List.of(), List.of(), List.of());
    }

    public static NavGraph load(Path path) throws FormatException {
        try (Reader r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            return parse(r);
        } catch (IOException e) {
            throw new FormatException("can't read " + path + ": " + e.getMessage());
        }
    }

    public static NavGraph parse(Reader r) throws FormatException {
        JsonObject root;
        try {
            JsonElement e = JsonParser.parseReader(r);
            if (!e.isJsonObject())
                throw new FormatException("not a JSON object");
            root = e.getAsJsonObject();
        } catch (JsonParseException e) {
            throw new FormatException("not valid JSON: " + e.getMessage());
        }

        int version = getInt(root, "version", "the file");
        if (version != VERSION)
            throw new FormatException("format version " + version + ", but only version " + VERSION
                    + " is understood");

        String world = isNull(root, "world") ? DEFAULT_WORLD : getString(root, "world", "the file");
        if (world.isBlank())
            throw new FormatException("the file: \"world\" is empty");

        List<Node> nodes = new ArrayList<>();
        JsonArray na = getArray(root, "nodes", "the file");
        for (int i = 0; i < na.size(); i++) {
            String where = "node " + i;
            JsonObject o = asObject(na.get(i), where);
            nodes.add(new Node(getString(o, "id", where), getPos(o, "pos", where), getInt(o, "part", where)));
        }

        List<Edge> edges = new ArrayList<>();
        JsonArray ea = getArray(root, "edges", "the file");
        for (int i = 0; i < ea.size(); i++) {
            String where = "edge " + i;
            JsonObject o = asObject(ea.get(i), where);
            int a = getNodeIndex(o, "a", nodes.size(), where);
            int b = getNodeIndex(o, "b", nodes.size(), where);
            edges.add(new Edge(a, b, getDouble(o, "length", where), getPosList(o, "via", where),
                    getPosList(o, "doors", where), getPosList(o, "ironDoors", where)));
        }

        List<GlobalWaypoint> waypoints = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        JsonArray wa = getArray(root, "waypoints", "the file");
        for (int i = 0; i < wa.size(); i++) {
            JsonObject o = asObject(wa.get(i), "waypoint " + i);
            String id = getString(o, "id", "waypoint " + i);
            String where = "waypoint " + i + " (id " + id + ")";
            String name = getString(o, "name", where);
            if (!ids.add(id))
                throw new FormatException(where + ": the id is used by an earlier waypoint");
            if (!names.add(name.toLowerCase()))
                throw new FormatException(where + ": the name \"" + name + "\" is used by an earlier waypoint");
            Integer edge = isNull(o, "edge") ? null : getInt(o, "edge", where);
            if (edge != null && (edge < 0 || edge >= edges.size()))
                throw new FormatException(where + ": edge " + edge + " is not in the graph");
            waypoints.add(new GlobalWaypoint(id, name,
                    isNull(o, "region") ? null : getInt(o, "region", where),
                    getBoolean(o, "regionWaypoint", where),
                    isNull(o, "pos") ? null : getPos(o, "pos", where),
                    o.has("auto") && getBoolean(o, "auto", where),
                    edge,
                    isNull(o, "along") ? null : getDouble(o, "along", where),
                    isNull(o, "off") ? null : getDouble(o, "off", where)));
        }

        return new NavGraph(world, nodes, edges, waypoints);
    }

    /// The waypoint with this id, or null.
    public GlobalWaypoint byId(String id) {
        return byId.get(id);
    }

    /// The waypoint with this name, ignoring case and surrounding spaces, or null.
    public GlobalWaypoint byName(String name) {
        return byName.get(name.trim().toLowerCase());
    }

    /// The waypoint with this name (as `byName`) or else this id, or null.
    public GlobalWaypoint find(String nameOrId) {
        GlobalWaypoint w = byName(nameOrId);
        return w != null ? w : byId(nameOrId.trim());
    }

    // --- JSON helpers, which say where in the file a problem is ---

    private static boolean isNull(JsonObject o, String key) {
        return !o.has(key) || o.get(key).isJsonNull();
    }

    private static JsonElement get(JsonObject o, String key, String where) throws FormatException {
        if (isNull(o, key))
            throw new FormatException(where + ": no \"" + key + "\"");
        return o.get(key);
    }

    private static JsonObject asObject(JsonElement e, String where) throws FormatException {
        if (!e.isJsonObject())
            throw new FormatException(where + ": not a JSON object");
        return e.getAsJsonObject();
    }

    private static JsonArray getArray(JsonObject o, String key, String where) throws FormatException {
        JsonElement e = get(o, key, where);
        if (!e.isJsonArray())
            throw new FormatException(where + ": \"" + key + "\" is not a list");
        return e.getAsJsonArray();
    }

    private static String getString(JsonObject o, String key, String where) throws FormatException {
        JsonElement e = get(o, key, where);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString())
            throw new FormatException(where + ": \"" + key + "\" is not a string");
        return e.getAsString();
    }

    private static boolean getBoolean(JsonObject o, String key, String where) throws FormatException {
        JsonElement e = get(o, key, where);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean())
            throw new FormatException(where + ": \"" + key + "\" is not true or false");
        return e.getAsBoolean();
    }

    private static double getDouble(JsonObject o, String key, String where) throws FormatException {
        JsonElement e = get(o, key, where);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber())
            throw new FormatException(where + ": \"" + key + "\" is not a number");
        return e.getAsDouble();
    }

    private static int getInt(JsonObject o, String key, String where) throws FormatException {
        double d = getDouble(o, key, where);
        if (d != Math.rint(d))
            throw new FormatException(where + ": \"" + key + "\" is not a whole number");
        return (int) d;
    }

    private static int getNodeIndex(JsonObject o, String key, int nodeCount, String where) throws FormatException {
        int i = getInt(o, key, where);
        if (i < 0 || i >= nodeCount)
            throw new FormatException(where + ": node " + i + " (\"" + key + "\") is not in the graph");
        return i;
    }

    private static Pos toPos(JsonElement e, String what) throws FormatException {
        if (e.isJsonArray() && e.getAsJsonArray().size() == 3) {
            JsonArray a = e.getAsJsonArray();
            int[] v = new int[3];
            for (int i = 0; i < 3; i++) {
                JsonElement c = a.get(i);
                if (!c.isJsonPrimitive() || !c.getAsJsonPrimitive().isNumber()
                        || c.getAsDouble() != Math.rint(c.getAsDouble()))
                    throw new FormatException(what + " is not three whole numbers [x, y, z]");
                v[i] = c.getAsInt();
            }
            return new Pos(v[0], v[1], v[2]);
        }
        throw new FormatException(what + " is not three whole numbers [x, y, z]");
    }

    private static Pos getPos(JsonObject o, String key, String where) throws FormatException {
        return toPos(get(o, key, where), where + ": \"" + key + "\"");
    }

    /// A list of positions; a missing list counts as empty.
    private static List<Pos> getPosList(JsonObject o, String key, String where) throws FormatException {
        if (isNull(o, key))
            return List.of();
        JsonArray a = getArray(o, key, where);
        List<Pos> out = new ArrayList<>(a.size());
        for (int i = 0; i < a.size(); i++)
            out.add(toPos(a.get(i), where + ": \"" + key + "\" item " + i));
        return out;
    }
}
