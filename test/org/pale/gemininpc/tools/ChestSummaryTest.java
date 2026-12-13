package org.pale.gemininpc.tools;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/// What the `nearby_chests` and `search_chests` tools tell the model about the containers they find.
public class ChestSummaryTest {
    static ChestSummary.Item item(String name, int amount) {
        return new ChestSummary.Item(name, amount);
    }

    static ChestSummary.Container chest(Object key, String where, double distance, ChestSummary.Item... items) {
        return new ChestSummary.Container(key, "chest", where, distance, List.of(), List.of(items));
    }

    @Test
    void nothingNearby() {
        assertEquals("There are no chests, barrels or other containers near you.", ChestSummary.summarise(List.of()));
    }

    @Test
    void stacksAreAddedUpMostFirst() {
        String s = ChestSummary.summarise(List.of(chest("a", "at the storeroom", 3,
                item("bread", 10), item("iron ingot", 64), item("bread", 64))));
        assertEquals("chest at the storeroom: 74 bread, 64 iron ingot", s);
    }

    @Test
    void emptyContainer() {
        assertEquals("chest right beside you: empty", ChestSummary.summarise(List.of(chest("a", "right beside you", 1))));
    }

    @Test
    void nearestFirst() {
        String s = ChestSummary.summarise(List.of(
                chest("far", "10 blocks east", 10, item("coal", 1)),
                chest("near", "2 blocks west", 2, item("bread", 1))));
        assertEquals("chest 2 blocks west: 1 bread\nchest 10 blocks east: 1 coal", s);
    }

    @Test
    void doubleChestCountedOnce() {
        // both halves give the same inventory and key; the nearer half's description is used
        var items = new ChestSummary.Item[]{item("arrow", 128)};
        String s = ChestSummary.summarise(List.of(
                new ChestSummary.Container("dc", "double chest", "4 blocks north", 4, List.of(), List.of(items)),
                new ChestSummary.Container("dc", "double chest", "3 blocks north", 3, List.of(), List.of(items))));
        assertEquals("double chest 3 blocks north: 128 arrow", s);
    }

    @Test
    void labelsAreMentioned() {
        String s = ChestSummary.summarise(List.of(new ChestSummary.Container("a", "barrel", "2 blocks east", 2,
                List.of("Food"), List.of(item("bread", 5)))));
        assertEquals("barrel 2 blocks east, labelled \"Food\": 5 bread", s);
    }

    @Test
    void doubleChestHasBothHalvesLabels() {
        // a sign on each half, and one sign that both halves found (e.g. one above the middle)
        String s = ChestSummary.summarise(List.of(
                new ChestSummary.Container("dc", "double chest", "3 blocks north", 3, List.of("Arrows", "Armoury"),
                        List.of(item("arrow", 64))),
                new ChestSummary.Container("dc", "double chest", "4 blocks north", 4, List.of("Armoury", "Bows"),
                        List.of(item("arrow", 64)))));
        assertEquals("double chest 3 blocks north, labelled \"Arrows\" and \"Armoury\" and \"Bows\": 64 arrow", s);
    }

    @Test
    void cappedNearestFirst() {
        List<ChestSummary.Container> many = new ArrayList<>();
        for(int i = 25; i >= 1; i--)
            many.add(chest(i, i + " blocks south", i, item("stick", i)));
        String[] lines = ChestSummary.summarise(many).split("\n");
        assertEquals(ChestSummary.MAX_CONTAINERS + 2, lines.length);
        assertEquals("chest 1 blocks south: 1 stick", lines[0]);
        assertEquals("(and 5 more further away)", lines[lines.length - 2]);
        assertTrue(lines[lines.length - 1].contains("use search_chests"));
    }

    /// A store like a real quartermaster's: more kinds of item than the overview names.
    static final List<ChestSummary.Container> STORES = List.of(
            new ChestSummary.Container("v", "double chest", "4 blocks west", 4, List.of("Valuables"),
                    List.of(item("gold ingot", 99), item("diamond", 75), item("emerald", 50), item("iron ingot", 3))),
            new ChestSummary.Container("w", "double chest", "6 blocks north", 6, List.of("Wood and furniture"),
                    List.of(item("oak slab", 101), item("oak stairs", 13), item("jungle door", 4), item("birch door", 4))),
            new ChestSummary.Container("b", "barrel", "2 blocks east", 2, List.of(),
                    List.of(item("iron ingot", 64), item("bread", 5))));

    @Test
    void overviewNamesOnlyTheMostCommonItems() {
        assertEquals("""
                barrel 2 blocks east: 64 iron ingot, 5 bread
                double chest 4 blocks west, labelled "Valuables": 99 gold ingot, 75 diamond, 50 emerald and 1 other kind of item
                double chest 6 blocks north, labelled "Wood and furniture": 101 oak slab, 13 oak stairs, 4 jungle door and 1 other kind of item
                To see everything in a container, or find where something is kept, use search_chests.""",
                ChestSummary.summarise(STORES));
    }

    @Test
    void noSearchHintWhenNothingIsLeftOut() {
        assertFalse(ChestSummary.summarise(List.of(chest("a", "here", 1, item("bread", 1)))).contains("search_chests"));
    }

    @Test
    void searchByLabelGivesEverything() {
        assertEquals("double chest 4 blocks west, labelled \"Valuables\": 99 gold ingot, 75 diamond, 50 emerald, 3 iron ingot",
                ChestSummary.search(STORES, "valuables"));
        // every word must appear, in any order
        assertTrue(ChestSummary.search(STORES, "furniture").startsWith("double chest 6 blocks north"));
    }

    @Test
    void searchByContainerType() {
        assertEquals("barrel 2 blocks east: 64 iron ingot, 5 bread", ChestSummary.search(STORES, "barrels"));
    }

    @Test
    void searchByItemGivesJustThoseItemsNearestFirst() {
        assertEquals("""
                barrel 2 blocks east: 64 iron ingot
                double chest 4 blocks west, labelled "Valuables": 3 iron ingot""",
                ChestSummary.search(STORES, "Iron Ingots"));
        assertEquals("double chest 6 blocks north, labelled \"Wood and furniture\": 4 jungle door, 4 birch door",
                ChestSummary.search(STORES, "doors"));
    }

    @Test
    void namedItemsCanBeFoundByNameOrMaterial() {
        assertEquals("Silky (diamond axe)", ChestSummary.itemName("Silky", "diamond axe"));
        assertEquals("diamond axe", ChestSummary.itemName(null, "diamond axe"));
        assertEquals("diamond axe", ChestSummary.itemName("Diamond Axe", "diamond axe"));
        List<ChestSummary.Container> tools = List.of(new ChestSummary.Container("t", "chest", "here", 1,
                List.of("Tools etc."), List.of(item("Silky (diamond axe)", 1), item("iron pickaxe", 2))));
        assertEquals("chest here, labelled \"Tools etc.\": 1 Silky (diamond axe)", ChestSummary.search(tools, "silky"));
        assertEquals("chest here, labelled \"Tools etc.\": 1 Silky (diamond axe)", ChestSummary.search(tools, "diamond axe"));
    }

    @Test
    void searchFallsBackToTheClosestMatches() {
        // Silky is an axe, so nothing matches both words; both partial matches are given
        List<ChestSummary.Container> tools = List.of(
                new ChestSummary.Container("t", "chest", "here", 1, List.of("Tools etc."),
                        List.of(item("Silky (diamond axe)", 1), item("bread", 3))),
                chest("p", "2 blocks north", 2, item("iron pickaxe", 2)));
        assertEquals("""
                Nothing matches all of "my Silky pickaxe"; these match part of it:
                chest here, labelled "Tools etc.": 1 Silky (diamond axe)
                chest 2 blocks north: 2 iron pickaxe""", ChestSummary.search(tools, "my Silky pickaxe"));
    }

    @Test
    void littleWordsAreIgnored() {
        // otherwise "some of the bread" would only partly match "bread"
        assertEquals("barrel 2 blocks east: 5 bread", ChestSummary.search(STORES, "some of the bread"));
    }

    @Test
    void searchFindsNothing() {
        assertEquals("Nothing in the containers near you matches \"saddle\".", ChestSummary.search(STORES, " saddle "));
        assertEquals("Say what you're looking for: a sign's label, or a kind of item.", ChestSummary.search(STORES, "  "));
        assertEquals(ChestSummary.NOTHING, ChestSummary.search(List.of(), "bread"));
    }

    @Test
    void materialNames() {
        assertEquals("iron ingot", ChestSummary.materialName("IRON_INGOT"));
    }
}
