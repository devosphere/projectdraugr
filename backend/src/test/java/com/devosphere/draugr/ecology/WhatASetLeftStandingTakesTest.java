package com.devosphere.draugr.ecology;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1026 — BAIT IN A SET WAS BEING SPENT FOR NOTHING.
 *
 * <p>{@code setTrap} consumes a real item out of the pack — {@code items.consumeOne}, a worm or a scrap of
 * meat — writes it to {@code placed_trap.baited_with}, and tells the player "you build the snare and set it
 * across the run, <b>baited</b>". {@code checkTrap} then selected {@code baited_with} and never read it: the
 * row mapper took columns 1, 2, 3, 5 and 6 and stepped straight over 4. So the bait improved nothing at all,
 * and a trapper had paid an item for a word in a sentence.
 *
 * <p>And {@code bait_profile.potency} prices every bait the catalogue lists — game meat 25, fish 20, fowl 18,
 * berries 15 — while the only thing any code did with that column was {@code ORDER BY} it to pick the
 * strongest. A number catalogued and never used as a number is the same defect from the other side.
 *
 * <p>Pure arithmetic, no database: the live path is a hash against this figure, so the figure is the part
 * worth holding to account.
 */
class WhatASetLeftStandingTakesTest {

    @Test void aSetLeftLongerIsLikelierToHaveTakenSomething() {
        assertEquals(15, WildlifeEncounterService.chanceOfACatch(0, 0), "freshly set, and the ground owes nothing");
        assertEquals(21, WildlifeEncounterService.chanceOfACatch(1, 0));
        assertEquals(45, WildlifeEncounterService.chanceOfACatch(5, 0));
        // Standing longer helps up to a point, and that point is the whole of the old model.
        assertEquals(WildlifeEncounterService.UNBAITED_CEILING, WildlifeEncounterService.chanceOfACatch(20, 0));
        assertEquals(WildlifeEncounterService.UNBAITED_CEILING, WildlifeEncounterService.chanceOfACatch(500, 0),
            "a snare left out for three weeks is not a certainty");
    }

    @Test void baitTellsAndTellsByWhatTheCatalogueSaysItIsWorth() {
        // The catalogued potencies, as bait_profile prices them.
        int gameMeat = 25, fish = 20, berries = 15;

        assertEquals(15 + gameMeat, WildlifeEncounterService.chanceOfACatch(0, gameMeat),
            "meat in a fresh set is the whole reason a trapper carries any");
        assertTrue(WildlifeEncounterService.chanceOfACatch(5, gameMeat) > WildlifeEncounterService.chanceOfACatch(5, berries),
            "and a stronger bait must beat a weaker one, which is what potency is FOR");
        assertTrue(WildlifeEncounterService.chanceOfACatch(5, fish) > WildlifeEncounterService.chanceOfACatch(5, 0),
            "any bait must beat none; this is the assertion that fails against the old code");

        // IT LIFTS THE CEILING TOO. A baited set standing a day is genuinely surer than a bare one standing a
        // week, and a bonus that stopped at the bare ceiling would have said otherwise.
        assertEquals(WildlifeEncounterService.BAITED_CEILING, WildlifeEncounterService.chanceOfACatch(20, gameMeat));
        assertTrue(WildlifeEncounterService.BAITED_CEILING > WildlifeEncounterService.UNBAITED_CEILING);
        assertTrue(WildlifeEncounterService.chanceOfACatch(500, gameMeat) < 100,
            "and nothing in this world is certain");
    }

    /** A bare set is priced exactly as it always was, which is the half that must not move. */
    @Test void aBareSetIsPricedExactlyAsItWas() {
        for (long hours : new long[]{0, 1, 2, 5, 9, 10, 20, 100})
            assertEquals((int) Math.min(70, 15 + hours * 6), WildlifeEncounterService.chanceOfACatch(hours, 0),
                "unbaited, at " + hours + " hours");
        // A potency of zero is no bait, not a bait worth nothing: the same answer either way.
        assertEquals(WildlifeEncounterService.chanceOfACatch(5, 0), WildlifeEncounterService.chanceOfACatch(5, -3),
            "a missing catalogue row must not become a penalty");
    }
}
