package org.pale.gemininpc.waypoints;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/// The in-game edits file, `waypoint-edits.json`, and how its edits are dropped and applied, by the rules
/// in the mapper's `INTERFACES.md`.
public class WaypointEditsTest {
    private static final Instant T1 = Instant.parse("2026-12-23T14:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-23T15:00:00Z");
    private static final Instant T3 = Instant.parse("2026-12-23T16:00:00Z");

    /// Two nodes joined by an edge along x, a region waypoint placed automatically, an ordinary waypoint
    /// edited by hand at T2, and one deleted at T2.
    private static NavGraph graph() throws NavGraph.FormatException {
        return NavGraph.parse(new StringReader("""
                {"version": 1, "world": "world",
                 "nodes": [{"id": "1:1", "pos": [0, 64, 0], "part": 1},
                           {"id": "1:2", "pos": [20, 64, 0], "part": 1}],
                 "edges": [{"a": 0, "b": 1, "length": 20, "via": [[10, 64, 0]], "doors": [], "ironDoors": []}],
                 "waypoints": [
                   {"id": "aaaaaaaa", "name": "Hall", "region": 4, "regionWaypoint": true, "pos": [5, 64, 0],
                    "auto": true, "desc": "Where the lords dine.", "modified": null,
                    "edge": 0, "along": 5.0, "off": 0.0},
                   {"id": "bbbbbbbb", "name": "Well", "region": null, "regionWaypoint": false, "pos": [15, 64, 0],
                    "auto": false, "desc": "", "modified": "2026-12-23T15:00:00.250Z",
                    "edge": 0, "along": 15.0, "off": 0.0}],
                 "deleted": [{"id": "dddddddd", "modified": "2026-12-23T15:00:00Z"}]}
                """));
    }

    @Test
    public void navgraphReadsDescModifiedAndDeleted() throws Exception {
        NavGraph g = graph();
        assertEquals("Where the lords dine.", g.byId("aaaaaaaa").desc());
        assertNull(g.byId("aaaaaaaa").modified());
        assertEquals(Instant.parse("2026-12-23T15:00:00.250Z"), g.byId("bbbbbbbb").modified());
        assertEquals(T2, g.deleted.get("dddddddd"));
    }

    @Test
    public void linkFindsTheNearestPointOnAnEdge() throws Exception {
        NavGraph.Link l = graph().link(new NavGraph.Pos(12, 64, 3));
        assertEquals(0, l.edge());
        assertEquals(12.0, l.along());
        assertEquals(3.0, l.off());
        assertNull(NavGraph.empty().link(new NavGraph.Pos(0, 0, 0)));
    }

    @Test
    public void savesAndLoadsAgain(@TempDir Path dir) throws Exception {
        WaypointEdits e = new WaypointEdits("world");
        e.add("11111111", "Old Well", new NavGraph.Pos(1, 2, 3), "A dry well.", T1);
        e.change("aaaaaaaa", null, new NavGraph.Pos(4, 5, 6), null, T2);
        e.delete("bbbbbbbb", T3);
        Path p = dir.resolve("sub/waypoint-edits.json");
        e.save(p);
        e.save(p);  // over the old one
        try (var files = Files.list(p.getParent())) {
            assertEquals(1, files.count(), "no temporary file left behind");
        }

        WaypointEdits back = WaypointEdits.load(p, "world");
        assertEquals(3, back.size());
        assertEquals(new WaypointEdits.Edit("11111111", T1, "Old Well", new NavGraph.Pos(1, 2, 3), "A dry well.", false),
                back.get("11111111"));
        assertEquals(new WaypointEdits.Edit("aaaaaaaa", T2, null, new NavGraph.Pos(4, 5, 6), null, false),
                back.get("aaaaaaaa"));
        assertTrue(back.get("bbbbbbbb").deleted());
        assertTrue(Files.readString(p).contains("\"modified\":\"2026-12-23T14:00:00Z\""));
    }

    @Test
    public void aMissingFileIsNoEdits(@TempDir Path dir) throws Exception {
        assertEquals(0, WaypointEdits.load(dir.resolve("none.json"), "world").size());
    }

    @Test
    public void refusesAnotherWorldOrVersion() {
        String w = assertThrows(NavGraph.FormatException.class, () -> WaypointEdits.parse(
                new StringReader("{\"version\": 1, \"world\": \"nether\", \"edits\": []}"), "world")).getMessage();
        assertTrue(w.contains("nether"), w);
        String v = assertThrows(NavGraph.FormatException.class, () -> WaypointEdits.parse(
                new StringReader("{\"version\": 2, \"world\": \"world\", \"edits\": []}"), "world")).getMessage();
        assertTrue(v.contains("version 2"), v);
    }

    @Test
    public void changesMergeIntoThePendingEdit() {
        WaypointEdits e = new WaypointEdits("world");
        e.change("aaaaaaaa", null, new NavGraph.Pos(1, 1, 1), null, T1);
        e.change("aaaaaaaa", null, null, "desc", T2);
        assertEquals(new WaypointEdits.Edit("aaaaaaaa", T2, null, new NavGraph.Pos(1, 1, 1), "desc", false),
                e.get("aaaaaaaa"));
    }

    @Test
    public void pruneDropsWhatTheNavgraphHasCaughtUpWith() throws Exception {
        NavGraph g = graph();
        WaypointEdits e = new WaypointEdits("world");
        e.change("bbbbbbbb", null, null, "merged", T2);         // rule 1: Well's modified is (just) later
        e.change("aaaaaaaa", null, null, "pending", T1);        // Hall was never edited by a person: kept
        e.change("dddddddd", "Back", new NavGraph.Pos(0, 0, 0), null, T1);  // rule 2: deleted after this
        e.delete("eeeeeeee", T3);                               // rule 3: no such waypoint
        e.change("ffffffff", null, null, "orphan", T3);         // rule 3: not a complete new waypoint
        e.add("12345678", "New", new NavGraph.Pos(1, 64, 0), null, T3);   // kept: a new waypoint
        assertEquals(4, e.prune(g));
        assertTrue(e.has("aaaaaaaa"));
        assertTrue(e.has("12345678"));
        assertEquals(2, e.size());
    }

    @Test
    public void pruneKeepsEditsLaterThanTheNavgraph() throws Exception {
        WaypointEdits e = new WaypointEdits("world");
        e.change("bbbbbbbb", null, null, "later", T3);
        e.add("dddddddd", "Back again", new NavGraph.Pos(0, 64, 0), null, T3);  // later than its deletion
        assertEquals(0, e.prune(graph()));
    }

    @Test
    public void applyMovesPinsRegionWaypointsAndKeepsTheirNames() throws Exception {
        WaypointEdits e = new WaypointEdits("world");
        e.change("aaaaaaaa", "Not Allowed", new NavGraph.Pos(18, 64, 2), "New desc", T3);
        NavGraph a = e.applyTo(graph());
        NavGraph.GlobalWaypoint hall = a.byId("aaaaaaaa");
        assertEquals("Hall", hall.name());
        assertEquals(new NavGraph.Pos(18, 64, 2), hall.pos());
        assertFalse(hall.auto());
        assertEquals("New desc", hall.desc());
        assertEquals(T3, hall.modified());
        assertEquals(18.0, hall.along());
        assertEquals(2.0, hall.off());
    }

    @Test
    public void applyDeletesAddsAndRenames() throws Exception {
        WaypointEdits e = new WaypointEdits("world");
        e.delete("aaaaaaaa", T3);   // a region waypoint: ignored
        e.delete("bbbbbbbb", T3);
        e.add("12345678", "Hall", new NavGraph.Pos(2, 64, 0), null, T3);     // name taken by the region waypoint
        NavGraph a = e.applyTo(graph());
        assertNotNull(a.byId("aaaaaaaa"));
        assertNull(a.byId("bbbbbbbb"));
        assertEquals(T3, a.deleted.get("bbbbbbbb"));
        NavGraph.GlobalWaypoint n = a.byId("12345678");
        assertEquals("Hall (2)", n.name());
        assertFalse(n.regionWaypoint());
        assertNull(n.region());
        assertEquals("", n.desc());
        assertEquals(0, n.edge());
        assertSame(n, a.byName("hall (2)"));
    }

    @Test
    public void aWaypointCanTakeTheNameOfOneRenamedAway() throws Exception {
        WaypointEdits e = new WaypointEdits("world");
        e.change("bbbbbbbb", "Spring", null, null, T3);
        e.add("12345678", "Well", new NavGraph.Pos(2, 64, 0), null, T3);
        NavGraph a = e.applyTo(graph());
        assertEquals("Spring", a.byId("bbbbbbbb").name());
        assertEquals("Well", a.byId("12345678").name());
    }

    @Test
    public void aDeletedIdComesBackAsANewWaypoint() throws Exception {
        WaypointEdits e = new WaypointEdits("world");
        e.add("dddddddd", "Back", new NavGraph.Pos(0, 64, 0), null, T3);
        NavGraph a = e.applyTo(graph());
        assertNotNull(a.byId("dddddddd"));
        assertFalse(a.deleted.containsKey("dddddddd"));
    }

    @Test
    public void newIdsAvoidThoseInUse() throws Exception {
        NavGraph g = graph();
        WaypointEdits e = new WaypointEdits("world");
        e.add("cccccccc", "X", new NavGraph.Pos(0, 0, 0), null, T1);
        // a Random that offers the ids in use first
        int[] offers = {0xaaaaaaaa, 0xdddddddd, 0xcccccccc, 0x00000042};
        Random rnd = new Random() {
            int i = 0;

            @Override
            public int nextInt() {
                return offers[i++];
            }
        };
        assertEquals("00000042", e.newId(g, rnd));
    }
}
