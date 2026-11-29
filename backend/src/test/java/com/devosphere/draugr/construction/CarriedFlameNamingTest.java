package com.devosphere.draugr.construction;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1007: a burning branch offered to light a fire is the carried brand, not a hand drill.
 *
 * <p>Live, {@code use the burning branch to light the wood in the stone fire pit} named no method that
 * {@link FireService#detectMethod} could hear ("branch" has no "brand" in it), so the kit fallback chose the
 * hand drill and refused for want of a spindle and a hearth board. The reader is a pure static, so this test
 * needs no database and runs locally.
 */
class CarriedFlameNamingTest {

    private static boolean offers(String said) {
        return FireService.offersACarriedFlame(said.toLowerCase(Locale.ROOT));
    }

    @Test
    void theSentenceFromTheTicketOffersAFlame() {
        assertTrue(offers("use the burning branch to light the wood in the stone fire pit"));
    }

    @Test
    void theOtherWaysOfSayingIt() {
        for (String said : new String[]{
                "light the pit with a lit stick",
                "set the flaming branch into the kindling",
                "touch a blazing log to the tinder",
                "use the smouldering brand to start the fire",
                "use the smoldering twig to light the fire",
                "light the fire with the branch still alight",
                "push the stick ablaze into the wood"})
            assertTrue(offers(said), said);
    }

    /** The adjective must be on the wood. Without that, ordinary fire sentences would become a brand. */
    @Test
    void ordinaryFireSentencesAreNotAFlameOffered() {
        for (String said : new String[]{
                "light the dry branches in the fire pit",
                "light a fire with the bow drill",
                "keep the branch burning",
                "gather dry branches and light a fire",
                "light the fire",
                "start a fire with flint and pyrite",
                "carry an ember in a bundle"})
            assertFalse(offers(said), said);
    }

    /**
     * A torch is left out on purpose. The carried brand turns on a firebrand alone, so routing a torch here
     * would tell someone holding a lit torch that they have no firebrand.
     */
    @Test
    void aTorchIsNotSentToTheBrand() {
        assertFalse(offers("light the fire with the burning torch"));
    }
}
