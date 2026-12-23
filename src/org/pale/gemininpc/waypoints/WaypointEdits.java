package org.pale.gemininpc.waypoints;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/// GeminiNPC's `waypoint-edits.json`: edits to the global waypoints made in game that the loaded
/// `navgraph.json` doesn't show merged yet. This plugin owns the format, which is documented (with the
/// rules used here) under `waypoint-edits.json` in the mapper's `INTERFACES.md`. In outline:
///
/// - There's one entry per waypoint id, holding only the fields changed in game and when (`modified`).
/// - The mapper reads the file and merges the entries into its `waypoints.json`; it never writes it.
/// - `prune` drops an entry once the loaded navgraph shows it merged or beaten, and `applyTo` puts the
///   rest over the navgraph, so NPCs see an edit at once.
///
/// Bukkit-free, so it can be unit tested.
public class WaypointEdits {
    /// The only format version this code writes or understands.
    public static final int VERSION = 1;

    /// One waypoint's edits. A null field wasn't changed in game.
    public record Edit(String id, Instant modified, String name, NavGraph.Pos pos, String desc, boolean deleted) {
        /// Whether this could make a new waypoint, having both a name and a position. Only such an edit
        /// can apply to an id the navgraph doesn't have.
        public boolean isComplete() {
            return !deleted && name != null && pos != null;
        }
    }

    /// The world the edits are for, which is the navgraph's.
    public final String world;
    private final Map<String, Edit> edits = new LinkedHashMap<>();

    public WaypointEdits(String world) {
        this.world = world;
    }

    /// The edits in a file, or none if there's no file. Refused if the file is for a world other than
    /// `world`, the navgraph's, since its positions would mean nothing there.
    public static WaypointEdits load(Path path, String world) throws NavGraph.FormatException {
        String text;
        try {
            text = Files.readString(path, StandardCharsets.UTF_8);
        } catch (NoSuchFileException e) {
            return new WaypointEdits(world);
        } catch (IOException e) {
            throw new NavGraph.FormatException("can't read " + path + ": " + e.getMessage());
        }
        return parse(new StringReader(text), world);
    }

    public static WaypointEdits parse(Reader r, String world) throws NavGraph.FormatException {
        JsonObject root = NavGraph.parseObject(r);
        int version = NavGraph.getInt(root, "version", "the file");
        if (version != VERSION)
            throw new NavGraph.FormatException("format version " + version + ", but only version " + VERSION
                    + " is understood");
        String fileWorld = NavGraph.getString(root, "world", "the file");
        if (!fileWorld.equals(world))
            throw new NavGraph.FormatException("the edits are for world " + fileWorld
                    + ", but the global waypoints are in " + world);
        WaypointEdits out = new WaypointEdits(world);
        JsonArray ea = NavGraph.getArray(root, "edits", "the file");
        for (int i = 0; i < ea.size(); i++) {
            JsonObject o = NavGraph.asObject(ea.get(i), "edit " + i);
            String id = NavGraph.getString(o, "id", "edit " + i);
            String where = "edit " + i + " (id " + id + ")";
            if (out.edits.containsKey(id))
                throw new NavGraph.FormatException(where + ": there's already an edit for this id");
            out.edits.put(id, new Edit(id, NavGraph.getTime(o, "modified", where),
                    NavGraph.isNull(o, "name") ? null : NavGraph.getString(o, "name", where),
                    NavGraph.isNull(o, "pos") ? null : NavGraph.getPos(o, "pos", where),
                    NavGraph.isNull(o, "desc") ? null : NavGraph.getString(o, "desc", where),
                    !NavGraph.isNull(o, "deleted") && NavGraph.getBoolean(o, "deleted", where)));
        }
        return out;
    }

    /// The file's text: one edit to a line, as the mapper writes its files.
    public String toJson() {
        Gson gson = new Gson();
        List<String> lines = new ArrayList<>();
        for (Edit e : edits.values()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", e.id());
            o.addProperty("modified", e.modified().truncatedTo(ChronoUnit.SECONDS).toString());
            if (e.deleted()) {
                o.addProperty("deleted", true);
            } else {
                if (e.name() != null)
                    o.addProperty("name", e.name());
                if (e.pos() != null) {
                    JsonArray p = new JsonArray();
                    p.add(e.pos().x());
                    p.add(e.pos().y());
                    p.add(e.pos().z());
                    o.add("pos", p);
                }
                if (e.desc() != null)
                    o.addProperty("desc", e.desc());
            }
            lines.add("  " + gson.toJson(o));
        }
        return "{\"version\": " + VERSION + ",\n\"world\": " + gson.toJson(world) + ",\n\"edits\": ["
                + (lines.isEmpty() ? "" : "\n" + String.join(",\n", lines) + "\n") + "]}\n";
    }

    /// Write the file atomically, through a temporary file renamed over the old one, so the mapper never
    /// reads half of it.
    public void save(Path path) throws IOException {
        Path dir = path.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, path.getFileName().toString(), ".tmp");
        try {
            Files.writeString(tmp, toJson(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public boolean has(String id) {
        return edits.containsKey(id);
    }

    public Edit get(String id) {
        return edits.get(id);
    }

    public Collection<Edit> all() {
        return Collections.unmodifiableCollection(edits.values());
    }

    public int size() {
        return edits.size();
    }

    /// The time to give an edit made now: UTC, to the second, as the file holds it.
    public static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.SECONDS);
    }

    /// A new waypoint id: 8 random hex digits, as the mapper makes them, used by no waypoint in the
    /// navgraph, none it lists as deleted, and no pending edit.
    public String newId(NavGraph graph, Random rnd) {
        while (true) {
            String id = String.format("%08x", rnd.nextInt());
            if (graph.byId(id) == null && !graph.deleted.containsKey(id) && !edits.containsKey(id))
                return id;
        }
    }

    /// Record a new waypoint.
    public void add(String id, String name, NavGraph.Pos pos, String desc, Instant when) {
        edits.put(id, new Edit(id, when, name, pos, desc, false));
    }

    /// Record a change to a waypoint: the non-null arguments are the fields changed. They're merged into
    /// any edit already pending for it, which keeps its other fields.
    public void change(String id, String name, NavGraph.Pos pos, String desc, Instant when) {
        Edit e = edits.get(id);
        if (e == null || e.deleted())
            edits.put(id, new Edit(id, when, name, pos, desc, false));
        else
            edits.put(id, new Edit(id, when, name != null ? name : e.name(), pos != null ? pos : e.pos(),
                    desc != null ? desc : e.desc(), false));
    }

    /// Record the deletion of a waypoint, replacing any edit pending for it. A deletion of a waypoint
    /// that only exists as a pending edit is dropped by the next `prune`, but not before: the mapper
    /// may already have merged the new waypoint into its file.
    public void delete(String id, Instant when) {
        edits.put(id, new Edit(id, when, null, null, null, true));
    }

    /// Drop the edits that the loaded navgraph shows merged or beaten, by the rules in `INTERFACES.md`:
    /// 1. the waypoint is in the navgraph with a `modified` at least as late as the edit's;
    /// 2. its id is in the navgraph's `deleted` with a time at least as late as the edit's;
    /// 3. its id isn't in the navgraph and the edit isn't a complete new waypoint, so it can never apply.
    /// @return the number of edits dropped
    public int prune(NavGraph graph) {
        int before = edits.size();
        edits.values().removeIf(e -> {
            NavGraph.GlobalWaypoint w = graph.byId(e.id());
            Instant gone = graph.deleted.get(e.id());
            return (w != null && w.modified() != null && !w.modified().isBefore(e.modified()))
                    || (gone != null && !gone.isBefore(e.modified()))
                    || (w == null && !e.isComplete());
        });
        return before - edits.size();
    }

    /// The navgraph with these edits applied over it, as the mapper would merge them. Call `prune` first,
    /// so that only edits not yet merged or beaten are left. As in the mapper, a region waypoint's name
    /// is never changed and it's never deleted, a moved one is pinned (no longer `auto`), and an edited
    /// waypoint whose name is taken gets a number added. A moved or new waypoint's link to the graph is
    /// worked out here (`NavGraph.link`); the mapper works it out again when it next writes the file.
    public NavGraph applyTo(NavGraph graph) {
        // names that stay as they are have first claim
        Set<String> taken = new HashSet<>();
        for (NavGraph.GlobalWaypoint w : graph.waypoints) {
            Edit e = edits.get(w.id());
            if (e == null || w.regionWaypoint() || (!e.deleted() && e.name() == null))
                taken.add(w.name().toLowerCase());
        }

        List<NavGraph.GlobalWaypoint> out = new ArrayList<>();
        Map<String, Instant> deleted = new HashMap<>(graph.deleted);
        for (NavGraph.GlobalWaypoint w : graph.waypoints) {
            Edit e = edits.get(w.id());
            if (e == null) {
                out.add(w);
            } else if (e.deleted()) {
                if (w.regionWaypoint())
                    out.add(w);
                else
                    deleted.put(w.id(), e.modified());
            } else {
                String name = w.regionWaypoint() || e.name() == null ? w.name() : freeName(e.name(), taken);
                out.add(make(graph, w.id(), name, w.region(), w.regionWaypoint(),
                        e.pos() != null ? e.pos() : w.pos(), e.pos() == null && w.auto(),
                        e.desc() != null ? e.desc() : w.desc(), e.modified(), e.pos() == null ? w : null));
            }
        }
        for (Edit e : edits.values()) {
            if (graph.byId(e.id()) == null && e.isComplete()) {
                out.add(make(graph, e.id(), freeName(e.name(), taken), null, false, e.pos(), false,
                        e.desc() != null ? e.desc() : "", e.modified(), null));
                deleted.remove(e.id());
            }
        }
        return new NavGraph(graph.world, graph.nodes, graph.edges, out, deleted);
    }

    /// A waypoint, with its graph link copied from `linkFrom` if given, else worked out from `pos`.
    private static NavGraph.GlobalWaypoint make(NavGraph graph, String id, String name, Integer region,
                                                boolean regionWaypoint, NavGraph.Pos pos, boolean auto,
                                                String desc, Instant modified, NavGraph.GlobalWaypoint linkFrom) {
        Integer edge = null;
        Double along = null, off = null;
        if (linkFrom != null) {
            edge = linkFrom.edge();
            along = linkFrom.along();
            off = linkFrom.off();
        } else if (pos != null) {
            NavGraph.Link l = graph.link(pos);
            if (l != null) {
                edge = l.edge();
                along = l.along();
                off = l.off();
            }
        }
        return new NavGraph.GlobalWaypoint(id, name, region, regionWaypoint, pos, auto, desc, modified,
                edge, along, off);
    }

    /// `name`, or if that's taken, it with " (2)", " (3)"... added, as the mapper does; the name used is
    /// added to `taken`.
    private static String freeName(String name, Set<String> taken) {
        String n = name;
        for (int k = 2; taken.contains(n.toLowerCase()); k++)
            n = name + " (" + k + ")";
        taken.add(n.toLowerCase());
        return n;
    }
}
