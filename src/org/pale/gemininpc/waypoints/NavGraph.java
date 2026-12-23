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
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

/// The mapper's `navgraph.json`: the path network NPCs will route on, and the global waypoints linked to
/// it. The format is owned by the mapper project and documented in its `INTERFACES.md`; don't change it
/// from here.
///
/// So far only the waypoints are used (see `Waypoints.resolveGlobals`), but the whole file is read and
/// checked, ready for routing. Positions are as in the file, the block stood on, so the feet are at `y + 1`.
///
/// `Plugin.navGraph` is the file as loaded with the edits made in game applied over it: see
/// `WaypointEdits.applyTo`, which makes that copy.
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
    /// to the graph. `desc` is the description for NPCs, `""` for none. `modified` is when a person last
    /// edited it, in the mapper's viewer or in game, or null if no one has.
    public record GlobalWaypoint(String id, String name, Integer region, boolean regionWaypoint, Pos pos,
                                 boolean auto, String desc, Instant modified,
                                 Integer edge, Double along, Double off) {}

    /// Where a position is on the graph: the nearest edge (an index into `edges`), how far along it from
    /// node `a`, and how far the position is from it, all in blocks.
    public record Link(int edge, double along, double off) {}

    /// The Bukkit world (as `World.getName()` gives it) the graph is of. Don't use the graph, or its
    /// waypoints, for an NPC in any other world.
    public final String world;
    public final List<Node> nodes;
    public final List<Edge> edges;
    public final List<GlobalWaypoint> waypoints;
    /// The ids of waypoints that have been deleted, each with the time it was. `WaypointEdits` uses this to
    /// tell when an edit made in game has been merged, or beaten by a later one.
    public final Map<String, Instant> deleted;
    private final Map<String, GlobalWaypoint> byId = new HashMap<>();
    private final Map<String, GlobalWaypoint> byName = new HashMap<>();   // lower-cased names

    /// The waypoints' ids and names (ignoring case) must be unique.
    NavGraph(String world, List<Node> nodes, List<Edge> edges, List<GlobalWaypoint> waypoints,
             Map<String, Instant> deleted) {
        this.world = world;
        this.nodes = List.copyOf(nodes);
        this.edges = List.copyOf(edges);
        this.waypoints = List.copyOf(waypoints);
        this.deleted = Collections.unmodifiableMap(new HashMap<>(deleted));
        for (GlobalWaypoint w : waypoints) {
            byId.put(w.id(), w);
            byName.put(w.name().toLowerCase(), w);
        }
    }

    /// A graph with nothing in it, used when there's no file.
    public static NavGraph empty() {
        return new NavGraph(DEFAULT_WORLD, List.of(), List.of(), List.of(), Map.of());
    }

    public static NavGraph load(Path path) throws FormatException {
        try (Reader r = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            return parse(r);
        } catch (IOException e) {
            throw new FormatException("can't read " + path + ": " + e.getMessage());
        }
    }

    public static NavGraph parse(Reader r) throws FormatException {
        JsonObject root = parseObject(r);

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
                    isNull(o, "desc") ? "" : getString(o, "desc", where),
                    isNull(o, "modified") ? null : getTime(o, "modified", where),
                    edge,
                    isNull(o, "along") ? null : getDouble(o, "along", where),
                    isNull(o, "off") ? null : getDouble(o, "off", where)));
        }

        // a file written before "deleted" was added has none
        Map<String, Instant> deleted = new HashMap<>();
        if (!isNull(root, "deleted")) {
            JsonArray da = getArray(root, "deleted", "the file");
            for (int i = 0; i < da.size(); i++) {
                String where = "deleted item " + i;
                JsonObject o = asObject(da.get(i), where);
                deleted.put(getString(o, "id", where), getTime(o, "modified", where));
            }
        }

        return new NavGraph(world, nodes, edges, waypoints, deleted);
    }

    /// The waypoint with this id, or null.
    public GlobalWaypoint byId(String id) {
        return byId.get(id);
    }

    /// The waypoint with this exact name, ignoring case and surrounding spaces, or null.
    public GlobalWaypoint byName(String name) {
        return byName.get(name.trim().toLowerCase());
    }

    /// Return a List containing the waypoints whose name contains this name (lowercased),
    /// or matches this ID. In the latter case the list is either empty or has one item.
    private List<GlobalWaypoint> findList(String nameOrId) {
        String s = nameOrId.trim().toLowerCase();

        GlobalWaypoint w = byName(s);    // check exact match
        if(w!=null)
            return List.of(w);

        w = byId(nameOrId.trim());      // ids are any string, so case matters
        if(w!=null)
            return List.of(w);

        return waypoints.stream().filter(wp -> wp.name().toLowerCase().contains(s)).toList();
    }

    /// At most this many of the names that match are listed when more than one does.
    private static final int MAX_LISTED = 10;

    public record FindResult(String error, GlobalWaypoint wp){
        public boolean hasError(){
            return error != null;
        }
    }
    /// Find a single waypoint containing a name element or matching an ID, or by its index in `waypoints`
    /// written as `#12` (as `gwps` shows it). Returns a FindResult, whose error field is either null or an
    /// error string which can be printed. An index is only good until the list changes: a deletion, a
    /// reload or a new navgraph can renumber the waypoints, so never store one.
    public FindResult find(String nameOrId){
        nameOrId = nameOrId.trim();
        if(nameOrId.isEmpty())
            return new FindResult("Which global waypoint did you want (see gwps)", null);

        if(nameOrId.startsWith("#")) {
            try {
                int i = Integer.parseInt(nameOrId.substring(1).trim());
                if(i<0 || i>=waypoints.size())
                    return new FindResult(waypoints.isEmpty() ? "There are no global waypoints"
                            : "There's no global waypoint #"+i+": they go from #0 to #"+(waypoints.size()-1), null);
                return new FindResult(null, waypoints.get(i));
            } catch (NumberFormatException e) {
                // not a number, so try it as a name
            }
        }

        List<NavGraph.GlobalWaypoint> wps = findList(nameOrId);
        if(wps.isEmpty()) {
            return new FindResult("No global waypoint has ID or has name containing '"+nameOrId+"' (see gwps)", null);
        }
        if(wps.size()>1){
            String wplst=String.join(", ",wps.stream().limit(MAX_LISTED).map(NavGraph.GlobalWaypoint::name).toList());
            if(wps.size()>MAX_LISTED)
                wplst += " and " + (wps.size()-MAX_LISTED) + " more";
            return new FindResult(wps.size()+" waypoints contain that name: "+wplst, null);
        }

        return new FindResult(null, wps.getFirst());
    }

    /// Where a position is on the graph: the nearest point on any edge (the straight lines from node `a`
    /// through the `via` points to node `b`), or null if there are no edges. The mapper measures against
    /// the edge's full path, not just its `via` points, so its figures can differ a little; it works them
    /// out again whenever it writes the file.
    public Link link(Pos p) {
        Link best = null;
        for (int k = 0; k < edges.size(); k++) {
            Edge e = edges.get(k);
            List<Pos> pts = new ArrayList<>(e.via().size() + 2);
            pts.add(nodes.get(e.a()).pos());
            pts.addAll(e.via());
            pts.add(nodes.get(e.b()).pos());
            double along = 0;
            for (int i = 0; i + 1 < pts.size(); i++) {
                Pos s = pts.get(i), t = pts.get(i + 1);
                double dx = t.x() - s.x(), dy = t.y() - s.y(), dz = t.z() - s.z();
                double len2 = dx * dx + dy * dy + dz * dz;
                // how far along this segment the nearest point is, 0 to 1
                double f = len2 == 0 ? 0 : Math.max(0, Math.min(1,
                        ((p.x() - s.x()) * dx + (p.y() - s.y()) * dy + (p.z() - s.z()) * dz) / len2));
                double ox = s.x() + f * dx - p.x(), oy = s.y() + f * dy - p.y(), oz = s.z() + f * dz - p.z();
                double off = Math.sqrt(ox * ox + oy * oy + oz * oz);
                double len = Math.sqrt(len2);
                if (best == null || off < best.off())
                    best = new Link(k, along + f * len, off);
                along += len;
            }
        }
        return best == null ? null
                : new Link(best.edge(), round1(best.along()), round1(best.off()));
    }

    private static double round1(double d) {
        return Math.round(d * 10) / 10.0;
    }

    /// Parse a time as the shared files write them: UTC, ISO 8601, e.g. `2026-12-23T14:02:11Z`. Fractions
    /// of a second, and offsets other than `Z`, are accepted too.
    public static Instant parseTime(String s) throws FormatException {
        try {
            return OffsetDateTime.parse(s, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant();
        } catch (DateTimeParseException e) {
            throw new FormatException("\"" + s + "\" is not a time like 2026-12-23T14:02:11Z");
        }
    }

    // --- JSON helpers, which say where in the file a problem is; WaypointEdits uses them too ---

    static JsonObject parseObject(Reader r) throws FormatException {
        try {
            JsonElement e = JsonParser.parseReader(r);
            if (!e.isJsonObject())
                throw new FormatException("not a JSON object");
            return e.getAsJsonObject();
        } catch (JsonParseException e) {
            throw new FormatException("not valid JSON: " + e.getMessage());
        }
    }

    static boolean isNull(JsonObject o, String key) {
        return !o.has(key) || o.get(key).isJsonNull();
    }

    private static JsonElement get(JsonObject o, String key, String where) throws FormatException {
        if (isNull(o, key))
            throw new FormatException(where + ": no \"" + key + "\"");
        return o.get(key);
    }

    static JsonObject asObject(JsonElement e, String where) throws FormatException {
        if (!e.isJsonObject())
            throw new FormatException(where + ": not a JSON object");
        return e.getAsJsonObject();
    }

    static JsonArray getArray(JsonObject o, String key, String where) throws FormatException {
        JsonElement e = get(o, key, where);
        if (!e.isJsonArray())
            throw new FormatException(where + ": \"" + key + "\" is not a list");
        return e.getAsJsonArray();
    }

    static String getString(JsonObject o, String key, String where) throws FormatException {
        JsonElement e = get(o, key, where);
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString())
            throw new FormatException(where + ": \"" + key + "\" is not a string");
        return e.getAsString();
    }

    static Instant getTime(JsonObject o, String key, String where) throws FormatException {
        String s = getString(o, key, where);
        try {
            return parseTime(s);
        } catch (FormatException e) {
            throw new FormatException(where + ": \"" + key + "\": " + e.getMessage());
        }
    }

    static boolean getBoolean(JsonObject o, String key, String where) throws FormatException {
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

    static int getInt(JsonObject o, String key, String where) throws FormatException {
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

    static Pos getPos(JsonObject o, String key, String where) throws FormatException {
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
