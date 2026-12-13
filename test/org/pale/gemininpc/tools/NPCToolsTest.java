package org.pale.gemininpc.tools;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/// Spotting a tool called again with the same arguments in one turn.
public class NPCToolsTest {
    @AfterEach
    void end() {
        NPCTools.endTurn();
    }

    @Test
    void repeatsInATurnAreSpotted() {
        NPCTools.startTurn();
        assertFalse(NPCTools.repeated("nearby_chests"));
        assertTrue(NPCTools.repeated("nearby_chests"));
        // different arguments are a different call
        assertFalse(NPCTools.repeated("search_chests(bread)"));
        assertFalse(NPCTools.repeated("search_chests(doors)"));
        assertTrue(NPCTools.repeated("search_chests(bread)"));
    }

    @Test
    void eachTurnStartsAfresh() {
        NPCTools.startTurn();
        NPCTools.repeated("nearby_chests");
        NPCTools.endTurn();
        NPCTools.startTurn();
        assertFalse(NPCTools.repeated("nearby_chests"));
    }

    @Test
    void callsAreCountedPerTurn() {
        NPCTools.startTurn();
        for(int i = 0; i < NPCTools.CALLS_PER_TURN; i++)
            assertFalse(NPCTools.overBudget());
        assertTrue(NPCTools.overBudget());
        NPCTools.endTurn();
        NPCTools.startTurn();
        assertFalse(NPCTools.overBudget());
    }

    @Test
    void outsideATurnNothingIsARepeat() {
        assertFalse(NPCTools.repeated("nearby_chests"));
        assertFalse(NPCTools.repeated("nearby_chests"));
    }
}
