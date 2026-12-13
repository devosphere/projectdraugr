package com.devosphere.draugr.ecology;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** #1168: the flesh a trapped catch gives is read from what the catch is. Pure. */
class WhatACatchGivesTest {

    @Test
    void anInsectOrASpiderIsNoPortionOfMeat() {
        assertNull(WildlifeEncounterService.portionFor("INSECTA", "TINY", false, false), "a cricket");
        assertNull(WildlifeEncounterService.portionFor("ARACHNIDA", "TINY", false, false), "an orb weaver");
        assertNull(WildlifeEncounterService.portionFor("GASTROPODA", "TINY", false, true), "a snail in a fish trap");
    }

    @Test
    void anythingTinyIsAMouthfulNotAMeal() {
        assertNull(WildlifeEncounterService.portionFor("MAMMALIA", "TINY", false, false), "a vole");
        assertNull(WildlifeEncounterService.portionFor("PISCES", "TINY", false, true), "a minnow");
    }

    @Test
    void aBirdIsFowlAFishIsFishAndTheRestIsGame() {
        assertEquals("raw_fowl_meat", WildlifeEncounterService.portionFor("AVES", "SMALL", false, false));
        assertEquals("raw_fish", WildlifeEncounterService.portionFor("PISCES", "SMALL", false, true));
        assertEquals("raw_game_meat", WildlifeEncounterService.portionFor("MAMMALIA", "SMALL", false, false), "a hare");
        assertEquals("raw_game_meat", WildlifeEncounterService.portionFor("MAMMALIA", "LARGE", false, false));
    }

    @Test
    void aCatchWhoseOwnDropsFeedIsNotFedTwice() {
        assertNull(WildlifeEncounterService.portionFor("AVES", "SMALL", true, false), "a wood pigeon gives its fowl through its drops");
        assertNull(WildlifeEncounterService.portionFor("PISCES", "SMALL", true, true), "a trout gives its fish through its drops");
    }
}
