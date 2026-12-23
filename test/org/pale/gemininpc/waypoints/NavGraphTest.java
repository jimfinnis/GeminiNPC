package org.pale.gemininpc.waypoints;

import org.junit.jupiter.api.Test;

import java.io.StringReader;

import static org.junit.jupiter.api.Assertions.*;

/// Loading the mapper's `navgraph.json` (format version 1, see the mapper's `INTERFACES.md`).
public class NavGraphTest {
    private static final String NODES = """
            "nodes": [{"id": "1:204", "pos": [0, 64, 0], "part": 1},
                      {"id": "1:205", "pos": [10, 64, 0], "part": 1}],
            """;
    private static final String EDGES = """
            "edges": [{"a": 0, "b": 1, "length": 10.5, "via": [[5, 64, 0]],
                       "doors": [[5, 64, 0]], "ironDoors": []}],
            """;
    private static final String WAYPOINTS = """
            "waypoints": [
              {"id": "941c58fb", "name": "The Great Hall", "region": 4, "regionWaypoint": true,
               "pos": [19, 77, -6], "auto": true, "edge": 0, "along": 4.7, "off": 0.0},
              {"id": "aa000001", "name": "Well", "region": null, "regionWaypoint": false,
               "pos": null, "auto": false, "edge": null, "along": null, "off": null}]
            """;

    private static NavGraph parse(String json) throws NavGraph.FormatException {
        return NavGraph.parse(new StringReader(json));
    }

    private static NavGraph good() throws NavGraph.FormatException {
        return parse("{\"version\": 1, " + NODES + EDGES + WAYPOINTS + "}");
    }

    /// The message of the exception parsing this throws.
    private static String error(String json) {
        return assertThrows(NavGraph.FormatException.class, () -> parse(json)).getMessage();
    }

    @Test
    public void readsTheWholeGraph() throws Exception {
        NavGraph g = good();
        assertEquals(2, g.nodes.size());
        assertEquals(new NavGraph.Pos(10, 64, 0), g.nodes.get(1).pos());
        assertEquals(1, g.edges.size());
        NavGraph.Edge e = g.edges.get(0);
        assertEquals(0, e.a());
        assertEquals(1, e.b());
        assertEquals(10.5, e.length());
        assertEquals(1, e.via().size());
        assertEquals(1, e.doors().size());
        assertTrue(e.ironDoors().isEmpty());
        assertEquals(2, g.waypoints.size());
    }

    @Test
    public void readsWaypoints() throws Exception {
        NavGraph g = good();
        NavGraph.GlobalWaypoint w = g.byId("941c58fb");
        assertEquals("The Great Hall", w.name());
        assertEquals(4, w.region());
        assertTrue(w.regionWaypoint());
        assertEquals(new NavGraph.Pos(19, 77, -6), w.pos());
        assertEquals(0, w.edge());
        assertEquals(4.7, w.along());

        NavGraph.GlobalWaypoint well = g.byId("aa000001");
        assertNull(well.pos());
        assertNull(well.region());
        assertNull(well.edge());
    }

    @Test
    public void findsByNameIgnoringCaseOrById() throws Exception {
        NavGraph g = good();
        assertEquals("941c58fb", g.byName("the great hall").id());
        assertEquals("941c58fb", g.find("  THE GREAT HALL ").wp().id());
        assertEquals("941c58fb", g.find("941c58fb").wp().id());
        assertTrue(g.find("Does Not Exist").hasError());
        assertSame(g.byName("The Great Hall"), g.byName(" the GREAT hall "));
    }

    @Test
    public void findsByPartOfAName() throws Exception {
        NavGraph g = good();
        assertEquals("941c58fb", g.find("great").wp().id());     // any case
        assertEquals("aa000001", g.find("WEL").wp().id());
    }

    @Test
    public void refusesAPartMatchingSeveralOrNothingGiven() throws Exception {
        NavGraph g = good();
        NavGraph.FindResult r = g.find("l");    // in "The Great Hall" and "Well"
        assertTrue(r.hasError());
        assertNull(r.wp());
        assertTrue(r.error().contains("The Great Hall") && r.error().contains("Well"), r.error());
        assertTrue(g.find("   ").hasError());
        assertTrue(g.find("   ").error().startsWith("Which"), g.find("   ").error());
    }

    @Test
    public void findsByListIndex() throws Exception {
        NavGraph g = good();
        assertEquals("941c58fb", g.find("#0").wp().id());
        assertEquals("aa000001", g.find(" # 1 ").wp().id());
        String e = g.find("#2").error();
        assertTrue(e.contains("#0 to #1"), e);
        assertTrue(g.find("#-1").hasError());
        assertEquals("There are no global waypoints", NavGraph.empty().find("#0").error());
    }

    @Test
    public void aHashNotFollowedByANumberIsAName() throws Exception {
        NavGraph g = parse("""
                {"version": 1, "nodes": [], "edges": [], "waypoints": [
                  {"id": "1", "name": "#1 Pub", "regionWaypoint": false}]}
                """);
        assertEquals("1", g.find("#1 pub").wp().id());
    }

    @Test
    public void anExactNameWinsOverPartsOfOthers() throws Exception {
        NavGraph g = parse("""
                {"version": 1, "nodes": [], "edges": [], "waypoints": [
                  {"id": "1", "name": "Well", "regionWaypoint": false},
                  {"id": "2", "name": "Old Well", "regionWaypoint": false}]}
                """);
        assertEquals("1", g.find("well").wp().id());
        assertTrue(g.find("wel").hasError());
    }

    @Test
    public void readsTheWorld() throws Exception {
        NavGraph g = parse("{\"version\": 1, \"world\": \"world_nether\", " + NODES + EDGES + WAYPOINTS + "}");
        assertEquals("world_nether", g.world);
    }

    @Test
    public void aFileWithNoWorldIsForTheDefaultWorld() throws Exception {
        assertEquals("world", good().world);
        assertEquals(NavGraph.DEFAULT_WORLD, parse("{\"version\": 1, \"world\": null, " + NODES + EDGES
                + WAYPOINTS + "}").world);
    }

    @Test
    public void refusesABadWorld() {
        assertTrue(error("{\"version\": 1, \"world\": 3, " + NODES + EDGES + WAYPOINTS + "}")
                .contains("\"world\" is not a string"));
        assertTrue(error("{\"version\": 1, \"world\": \" \", " + NODES + EDGES + WAYPOINTS + "}")
                .contains("\"world\" is empty"));
    }

    @Test
    public void emptyGraphHasNothing() {
        NavGraph g = NavGraph.empty();
        assertTrue(g.waypoints.isEmpty());
        assertTrue(g.find("anything").hasError());
    }

    @Test
    public void refusesOtherVersions() {
        assertTrue(error("{\"version\": 2, " + NODES + EDGES + WAYPOINTS + "}").contains("version 2"));
        assertTrue(error("{" + NODES + EDGES + WAYPOINTS + "}").contains("\"version\""));
    }

    @Test
    public void refusesBadJson() {
        assertTrue(error("{\"version\": 1, ").contains("not valid JSON"));
        assertTrue(error("[1, 2]").contains("not a JSON object"));
    }

    @Test
    public void refusesDuplicateIdsAndNames() {
        String w = "{\"id\": \"%s\", \"name\": \"%s\", \"region\": null, \"regionWaypoint\": false, "
                + "\"pos\": [1, 2, 3], \"auto\": false, \"edge\": null, \"along\": null, \"off\": null}";
        String base = "{\"version\": 1, \"nodes\": [], \"edges\": [], \"waypoints\": [%s, %s]}";
        assertTrue(error(base.formatted(w.formatted("a", "One"), w.formatted("a", "Two")))
                .contains("id is used"));
        assertTrue(error(base.formatted(w.formatted("a", "One"), w.formatted("b", "ONE")))
                .contains("name \"ONE\" is used"));
    }

    @Test
    public void refusesIndicesOutsideTheGraph() {
        assertTrue(error("{\"version\": 1, " + NODES
                + "\"edges\": [{\"a\": 0, \"b\": 7, \"length\": 1, \"via\": []}], \"waypoints\": []}")
                .contains("edge 0: node 7"));
        assertTrue(error("{\"version\": 1, " + NODES + EDGES
                + "\"waypoints\": [{\"id\": \"x\", \"name\": \"X\", \"regionWaypoint\": false, "
                + "\"pos\": [1, 2, 3], \"edge\": 3}]}")
                .contains("edge 3 is not in the graph"));
    }

    @Test
    public void refusesBadPositions() {
        assertTrue(error("{\"version\": 1, \"nodes\": [{\"id\": \"n\", \"pos\": [1, 2], \"part\": 1}], "
                + "\"edges\": [], \"waypoints\": []}")
                .contains("node 0: \"pos\" is not three whole numbers"));
    }
}
