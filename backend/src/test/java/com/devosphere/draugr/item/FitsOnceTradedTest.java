package com.devosphere.draugr.item;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A FULL PACK IS JUDGED AFTER THE TRADE (#1156). Pure: whether making one thing out of another still fits.
 *
 * <p>Chronicle 60 was refused a tinder nest for weight while carrying the fibre it is made from; a nest from fibre
 * (80 g, 250 ml in; 40 g, 220 ml out) makes the pack LIGHTER.
 */
class FitsOnceTradedTest {

    private static final int[] FIBRE = {80, 250}, NEST = {40, 220}, CATTAIL = {20, 200}, FATWOOD = {60, 90};

    /** A pack at its limit: 2 g of mass and 5 ml of bulk to spare. */
    private static PhysicalItemService.LoadState full() {
        return new PhysicalItemService.LoadState(19_998, 39_995, 750, 20_000, 40_000, 25_000);
    }

    @Test void fibreIntoANestFitsInAFullPackBecauseItLightensIt() {
        assertTrue(PhysicalItemService.fitsOnceTraded(full(), FIBRE, NEST));
    }

    @Test void aTradeThatAddsMoreThanTheRoomLeftDoesNot() {
        assertFalse(PhysicalItemService.fitsOnceTraded(full(), CATTAIL, NEST), "+20 g against 2 g spare");
        assertFalse(PhysicalItemService.fitsOnceTraded(full(), FATWOOD, NEST), "+130 ml against 5 ml spare");
    }

    @Test void anEmptyPackTakesAnything() {
        PhysicalItemService.LoadState empty = new PhysicalItemService.LoadState(0, 0, 0, 20_000, 40_000, 25_000);
        assertTrue(PhysicalItemService.fitsOnceTraded(empty, CATTAIL, NEST));
        assertTrue(PhysicalItemService.fitsOnceTraded(empty, FATWOOD, NEST));
    }
}
