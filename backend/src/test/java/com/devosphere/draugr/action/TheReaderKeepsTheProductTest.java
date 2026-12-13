package com.devosphere.draugr.action;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A READING MUST MAKE WHAT WAS NAMED (#1125). The pure half of the rule ChronicleActionService puts between the AI
 * reader and the dispatch chain, held against every live reading Chronicle 60's receipts recorded.
 */
class TheReaderKeepsTheProductTest {

    /** The fire's table as V396 seeds it, read as words. */
    private static final List<String> FIRE_COOKS = List.of("meat", "game", "venison", "gutted fish", "dressed fish", "fish",
        "whole fish", "fowl", "bird", "poultry");

    private static boolean fits(String act, String said) {
        return ChronicleActionService.aReadingMakesWhatWasNamed(act, said.toLowerCase(java.util.Locale.ROOT), FIRE_COOKS);
    }

    @Test void theLiveReadingsMadeSomethingElse() {
        assertFalse(fits("COOK_MEAT", "roast the earthworms over the fire"));
        assertFalse(fits("CRAFT_GARMENT", "craft a fibre blanket"));
        assertFalse(fits("CRAFT_NET", "Knot plant fibre into a coarse blanket for warmth"));
        assertFalse(fits("CRAFT_FIRE_TOOL", "Craft a fire poker"));
        assertFalse(fits("CRAFT_FIRE_TOOL", "Carve a fire poker"));
        assertFalse(fits("CRAFT_BASKET", "fold a bark cup"));
        assertFalse(fits("CRAFT_BASKET", "fold a bark container"));
        assertFalse(fits("CRAFT_BASKET", "Use my bark sheet to make a small drinking cup by folding up its sides, tucking the corners together, and securing them with plant fibre."));
        assertFalse(fits("CRAFT_NET", "twist plant fibre into cordage"));
        assertFalse(fits("CRAFT_NET", "twist plant fiber into cordage"));
        assertFalse(fits("CRAFT_GARMENT", "craft a bark shoulder cape"));
    }

    @Test void aMakerStillTakesWhatItMakes() {
        assertTrue(fits("CRAFT_GARMENT", "stitch myself something warm, a coat from these skins"));
        assertTrue(fits("CRAFT_FIRE_TOOL", "whittle a bow drill"));
        assertTrue(fits("CRAFT_BASKET", "plait a creel for the fish"));
        assertTrue(fits("CRAFT_NET", "tie a mesh of netting"));
        assertTrue(fits("COOK_MEAT", "roast the venison haunch"));
        assertTrue(fits("COOK_MEAT", "put the birds over the coals"));
        assertTrue(fits("COOK_MEAT", "cook the fish"));
        assertTrue(fits("COOK_MEAT", "cook what i have"));
    }

    @Test void anActThatMakesNothingIsNotSecondGuessed() {
        assertTrue(fits("LISTEN", "hark at the hush"));
        assertTrue(fits("SENSE_BODY", "how do i feel"));
    }
}
