package com.devosphere.draugr.construction;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** #1173: the one structure standing is taken unnamed only when the words name nothing else. No database. */
class NamingWhatToTakeApartTest {

    @Test void aBareTakingApartNamesNothingElse() {
        for (String s : new String[]{"dismantle it", "dismantle", "tear it down", "take this apart", "pull that down.", "salvage it", "please dismantle it"})
            assertTrue(ConstructionService.namesNoOtherThing(s), s);
    }

    @Test void anythingNamedIsNotTheLoneStructureByDefault() {
        for (String s : new String[]{"reclaim the clay", "salvage the rope", "build a smoke vent with reclaimed clay",
                                     "dismantle the drying rack", "take apart the old trap"})
            assertFalse(ConstructionService.namesNoOtherThing(s), s);
    }
}
