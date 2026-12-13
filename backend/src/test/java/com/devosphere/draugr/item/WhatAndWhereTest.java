package com.devosphere.draugr.item;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** #1159: a sentence is taken apart into the thing, the place it comes from, and the place it goes. Pure. */
class WhatAndWhereTest {

    @Test
    void theLiveSentence() {
        PhysicalItemService.Said s = PhysicalItemService.whatAndWhere("take the dry branch from the woven basket");
        assertEquals("take the dry branch ", s.what());
        assertEquals("the woven basket", s.from());
        assertNull(s.into());
    }

    @Test
    void outOfIsFromAndDigitsStayWithTheThing() {
        PhysicalItemService.Said s = PhysicalItemService.whatAndWhere("take 2 dry branches out of the woven basket");
        assertEquals("take 2 dry branches ", s.what());
        assertEquals("the woven basket", s.from());
    }

    @Test
    void bothPlacesInEitherOrder() {
        PhysicalItemService.Said a = PhysicalItemService.whatAndWhere("put the flint from the pouch into the woven basket");
        assertEquals("put the flint ", a.what());
        assertEquals("the pouch", a.from());
        assertEquals("the woven basket", a.into());
        PhysicalItemService.Said b = PhysicalItemService.whatAndWhere("store the flint in the woven basket from the pouch");
        assertEquals("the woven basket", b.into());
        assertEquals("the pouch", b.from());
    }

    @Test
    void noPlaceAtAllIsTheWholeSentence() {
        PhysicalItemService.Said s = PhysicalItemService.whatAndWhere("pick up the woven basket");
        assertEquals("pick up the woven basket", s.what());
        assertNull(s.from());
        assertNull(s.into());
    }

    @Test
    void inInsideAWordIsNotAPlace() {
        // "kindling" and "tinder" hold "in"; only the whole word marks a place.
        PhysicalItemService.Said s = PhysicalItemService.whatAndWhere("pick up the kindling bundle");
        assertNull(s.into());
        assertEquals("pick up the kindling bundle", s.what());
    }
}
