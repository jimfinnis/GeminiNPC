package org.pale.gemininpc.tools;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/// What the `nearby_chests` tool tells the model about the containers it finds.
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
        assertEquals(ChestSummary.MAX_CONTAINERS + 1, lines.length);
        assertEquals("chest 1 blocks south: 1 stick", lines[0]);
        assertEquals("(and 5 more further away)", lines[lines.length - 1]);
    }

    @Test
    void materialNames() {
        assertEquals("iron ingot", ChestSummary.materialName("IRON_INGOT"));
    }

    @Test
    void directions() {
        // Minecraft: north is -z, east is +x
        assertEquals("north", ChestSummary.direction(0, -5));
        assertEquals("south", ChestSummary.direction(0, 5));
        assertEquals("east", ChestSummary.direction(5, 0));
        assertEquals("west", ChestSummary.direction(-5, 0));
        assertEquals("north-east", ChestSummary.direction(5, -5));
        assertEquals("south-west", ChestSummary.direction(-5, 5));
    }
}
