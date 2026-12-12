package org.pale.gemininpc.tools;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/// Compass directions and offsets as tools describe them.
public class DirectionsTest {
    @Test
    void compass() {
        // Minecraft: north is -z, east is +x
        assertEquals("north", Directions.compass(0, -5));
        assertEquals("south", Directions.compass(0, 5));
        assertEquals("east", Directions.compass(5, 0));
        assertEquals("west", Directions.compass(-5, 0));
        assertEquals("north-east", Directions.compass(5, -5));
        assertEquals("south-west", Directions.compass(-5, 5));
    }

    @Test
    void describe() {
        assertEquals("40 blocks north", Directions.describe(0, 1, -40));
        assertEquals("30 blocks east, 12 blocks below you", Directions.describe(30, -12, 0));
        assertEquals("10 blocks directly above you", Directions.describe(0, 10, 1));
        assertEquals("right here", Directions.describe(1, 1, 0));
    }
}
