package com.devosphere.draugr.ecology;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE CATCH IS DRESSED AT THE SET, AND SAID SO (#1155). Pure: what a trap's catch gave, in the words a player reads.
 *
 * <p>Chronicle 60 emptied a snare and was told only that the wolverine came out of it, while its meat and pelt went
 * silently into the pack, so it went looking for the animal to butcher.
 */
class TheCatchIsDressedAtTheSetTest {

    private static Map<String, Integer> took(Object... pairs) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], (Integer) pairs[i + 1]);
        return m;
    }

    @Test
    void aLandCatchSaysItWasDressedAndWhatItGave() {
        String said = WildlifeEncounterService.whatTheCatchGave(false, false,
            took("raw game meat", 1, "fox pelt", 1, "predator claw", 3));
        assertTrue(said.contains("dress it out"), said);
        assertTrue(said.contains("raw game meat, fox pelt and 3 predator claws"), said);
        assertTrue(said.contains("no carcass left to butcher"), said);
        assertTrue(said.contains("wants cooking"), said);
    }

    @Test
    void aFishIsStowedAndWantsCooking() {
        String said = WildlifeEncounterService.whatTheCatchGave(true, false, took("raw fish", 1));
        assertTrue(said.contains("raw fish goes into your pack"), said);
        assertTrue(said.contains("cooking"), said);
        assertFalse(said.contains("dress it out"), "a fish is not dressed like a hare: " + said);
    }

    @Test
    void aToxicCatchIsNotFood() {
        String bare = WildlifeEncounterService.whatTheCatchGave(false, true, took());
        assertTrue(bare.contains("toxic") && bare.contains("Nothing of this one is food"), bare);
        String kept = WildlifeEncounterService.whatTheCatchGave(false, true, took("toad skin", 1));
        assertTrue(kept.contains("keep only what is not flesh: toad skin"), kept);
        assertFalse(kept.contains("meat"), kept);
    }
}
