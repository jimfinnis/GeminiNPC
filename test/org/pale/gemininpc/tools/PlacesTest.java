package org.pale.gemininpc.tools;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/// What the `list_places` and `directions_to_place` tools tell the model. The NPC stands at the origin, at
/// height 64; north is -z, east is +x.
public class PlacesTest {
    static Places.Box box(double minX, double minZ, double maxX, double maxZ) {
        return new Places.Box(minX, 60, minZ, maxX, 80, maxZ);
    }

    static final Places.Place BARRACKS = new Places.Place("Barracks", "Where the soldiers sleep.",
            List.of(box(-10, -60, 10, -40)));                           // north, 40 to 60 away
    static final Places.Place CONVENT = new Places.Place("The Convent", "",
            List.of(box(100, -10, 120, 10)));                           // east, 100 to 120 away
    static final Places.Place COURTYARD = new Places.Place("Courtyard", "The middle of the castle.",
            List.of(box(-5, -5, 5, 5)));                                // around the NPC
    static final List<Places.Place> PLACES = List.of(CONVENT, BARRACKS, COURTYARD);

    @Test
    void listNearestFirst() {
        assertEquals("""
                Places you know, nearest first:
                Courtyard: you are in it
                Barracks: 40 blocks north
                The Convent: 100 blocks east""", Places.list(PLACES, 0, 64, 0));
    }

    @Test
    void listNothing() {
        assertEquals("You don't know of any named places.", Places.list(List.of(), 0, 64, 0));
    }

    @Test
    void listIsCapped() {
        List<Places.Place> many = new ArrayList<>();
        for(int i = 1; i <= Places.MAX_LISTED + 3; i++)
            many.add(new Places.Place("P" + i, "", List.of(box(i * 10, 0, i * 10 + 5, 5))));
        String[] lines = Places.list(many, 0, 64, 0).split("\n");
        assertEquals("(and 3 more further away)", lines[lines.length - 1]);
    }

    @Test
    void directions() {
        assertEquals("""
                Barracks: Where the soldiers sleep.
                Its nearest edge is 40 blocks north.
                Its middle is 50 blocks north, 6 blocks above you.""",
                Places.directions(PLACES, "barracks", 0, 64, 0));
    }

    @Test
    void directionsWithoutADescription() {
        // so the model doesn't make one up
        assertEquals("""
                The Convent
                You know nothing more about it than its name and where it is.
                Its nearest edge is 100 blocks east.
                Its middle is 110 blocks east, 6 blocks above you.""",
                Places.directions(PLACES, "The Convent", 0, 64, 0));
    }

    @Test
    void directionsWhenInside() {
        assertEquals("Courtyard: The middle of the castle.\nYou are in it now.",
                Places.directions(PLACES, "Courtyard", 0, 64, 0));
    }

    @Test
    void nameMatching() {
        // ignoring case and "the", then by part of the name
        assertTrue(Places.directions(PLACES, "the convent", 0, 64, 0).startsWith("The Convent\n"));
        assertTrue(Places.directions(PLACES, "convent", 0, 64, 0).startsWith("The Convent"));
        assertTrue(Places.directions(PLACES, "barr", 0, 64, 0).startsWith("Barracks"));
    }

    @Test
    void unknownOrAmbiguous() {
        assertEquals("There's no place called \"Mines\" that you know of. Use list_places to see the places you know.",
                Places.directions(PLACES, "Mines", 0, 64, 0));
        // "c" is in "Barracks", "The Convent" and "Courtyard"
        assertEquals("\"c\" could be any of: The Convent, Barracks, Courtyard. Ask again with one of those names.",
                Places.directions(PLACES, "c", 0, 64, 0));
    }

    @Test
    void placeOfSeveralBoxesUsesTheNearest() {
        // an L-shaped place: one box far east, one just south
        Places.Place yard = new Places.Place("Yard", "", List.of(box(200, 0, 220, 20), box(-5, 30, 5, 40)));
        assertTrue(Places.directions(List.of(yard), "Yard", 0, 64, 0).contains("Its nearest edge is 30 blocks south."));
    }
}
