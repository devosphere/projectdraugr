package com.devosphere.draugr.ecology;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A well-placed set (#1134 slice 3, V538): the setter's share of the headroom, kept under the ceiling the set
 * already has. Pure; no database.
 */
class AWellPlacedSetTest {

    @Test
    void aNovicesSetTakesAtTheStandingChance() {
        for (int h = 0; h <= 20; h++) {
            int standing = WildlifeEncounterService.chanceOfACatch(h, 0);
            assertEquals(standing, WildlifeEncounterService.placedWell(standing, 0.0, false));
        }
    }

    @Test
    void aWellPlacedSetTakesMoreButNeverPastItsCeiling() {
        for (int h = 0; h <= 20; h++) {
            int bare = WildlifeEncounterService.chanceOfACatch(h, 0);
            int placed = WildlifeEncounterService.placedWell(bare, 0.25, false);
            assertTrue(placed >= bare, "never worse than the standing chance");
            assertTrue(placed <= 70, "a bare set is never lifted past a bare set's ceiling: " + placed);
            if (bare < 70) assertTrue(placed > bare, "while there is headroom, placement takes some of it: " + h + "h");
            int baited = WildlifeEncounterService.chanceOfACatch(h, 25);
            assertTrue(WildlifeEncounterService.placedWell(baited, 0.25, true) <= 85, "nor a baited set past its own");
        }
    }

    @Test
    void overTheSameSetsAndHoursAWellPlacedLineTakesMore() {
        int novice = 0, expert = 0;
        for (int i = 0; i < 2000; i++) {
            String id = new UUID(i * 7919L, i * 104729L).toString();
            long hours = 2 + i % 10;
            int standing = WildlifeEncounterService.chanceOfACatch(hours, 0);
            boolean took = TrapDraw.hasCaught(id, hours, standing);
            boolean tookPlaced = TrapDraw.hasCaught(id, hours, WildlifeEncounterService.placedWell(standing, 0.25, false));
            if (took) { novice++; assertTrue(tookPlaced, "a set that takes as a novice placed it takes when well placed"); }
            if (tookPlaced) expert++;
        }
        assertTrue(expert > novice, "novice " + novice + ", expert " + expert);
    }
}
