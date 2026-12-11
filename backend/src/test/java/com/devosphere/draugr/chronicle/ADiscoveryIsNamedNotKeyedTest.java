package com.devosphere.draugr.chronicle;

import com.devosphere.draugr.chronicle.ChronicleDiscoveryService.Discovery;
import org.junit.jupiter.api.Test;

import static com.devosphere.draugr.chronicle.ChronicleDiscoveryService.asTheChronicleKnowsIt;
import static com.devosphere.draugr.chronicle.ChronicleDiscoveryService.readableDiscoveryName;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A DISCOVERY IS NAMED, NOT KEYED (#1129).
 *
 * <p>The Knowledge pane showed Chronicle 60 three entries: {@code ASSEMBLY:debris_hut}, {@code Stone fire pit}
 * and {@code PROCESS:twist_cordage}. The middle one was right because the pane carried a literal exception for
 * it; everything learned after those two exceptions were written arrived on screen as a storage identifier,
 * prefix and underscores and all.
 *
 * <p>No database: these are pure statics, so this runs in the unit lane and cannot be skipped for want of
 * Docker. Every assertion here is about what a player reads.
 */
class ADiscoveryIsNamedNotKeyedTest {

    /** Nothing a player is shown may carry a storage prefix, an underscore, or a shouted key. */
    private void readsLikeWords(String shown) {
        assertFalse(shown.contains(":"), () -> "a storage prefix reached the screen: " + shown);
        assertFalse(shown.contains("_"), () -> "an identifier's underscore reached the screen: " + shown);
        assertFalse(shown.equals(shown.toUpperCase(java.util.Locale.ROOT)) && shown.length() > 3,
            () -> "this is a key, not a name: " + shown);
        assertTrue(Character.isUpperCase(shown.charAt(0)),
            () -> "an entry on a sheet starts like a sentence: " + shown);
    }

    @Test
    void theCataloguesOwnWordIsUsedWhereverThereIsOne() {
        Discovery hut = asTheChronicleKnowsIt("ASSEMBLY:debris_hut", "Debris hut", null, "VERIFIED");
        assertEquals("Debris hut", hut.name());
        assertEquals("ASSEMBLY", hut.kind());
        assertEquals("Established through practice", hut.note());
        readsLikeWords(hut.name());

        Discovery cordage = asTheChronicleKnowsIt("PROCESS:twist_cordage", null, "Twist fiber cordage", "VERIFIED");
        assertEquals("Twist fiber cordage", cordage.name(), "the catalogue's name, not a key and not a guess");
        assertEquals("PROCESS", cordage.kind());
        readsLikeWords(cordage.name());

        // THE KEY IS KEPT, because storage and React both need a stable identity. It is simply not what is shown.
        assertEquals("ASSEMBLY:debris_hut", hut.key());
    }

    @Test
    void theTwoThatPredateTheCatalogueReadExactlyAsTheirExceptionsDid() {
        // These are the entries the pane special-cased. The general rule has to give the same words, or this
        // change would fix the new entries by breaking the old ones.
        assertEquals("Stone fire pit", asTheChronicleKnowsIt("STONE_FIRE_PIT", null, null, null).name());
        assertEquals("Woven basket",   asTheChronicleKnowsIt("WOVEN_BASKET",   null, null, null).name());
        assertEquals("PRACTICE",       asTheChronicleKnowsIt("WOVEN_BASKET",   null, null, null).kind());
        assertEquals("Established through practice",
                     asTheChronicleKnowsIt("STONE_FIRE_PIT", null, null, null).note(),
            "a plain practice is not a retired technique");
    }

    @Test
    void aKeyTheCatalogueNoLongerKnowsIsStillGivenWordsAndTold() {
        // The ticket asked for an explicit friendly label rather than a blank or a key. A technique the world
        // has since dropped is still something this Chronicle learned.
        Discovery gone = asTheChronicleKnowsIt("PROCESS:boil_the_moon", null, null, null);
        assertEquals("Boil the moon", gone.name());
        assertEquals("Learned, but no longer in the catalogue", gone.note());
        readsLikeWords(gone.name());

        Discovery rejected = asTheChronicleKnowsIt("PROCESS:roast_earthworms_on_stone", null,
                                                   "Roast earthworms on a hot stone", "REJECTED");
        assertEquals("Roast earthworms on a hot stone", rejected.name(),
            "a rejected technique keeps its name; it is the subtitle that must stop promising");
        assertEquals("Learned, but no longer practised", rejected.note());
    }

    @Test
    void everyShapeOfStoredKeyCanBeRead() {
        // Runtime-authored keys carry a Chronicle-scoped suffix; dashes and mixed case both occur.
        readsLikeWords(readableDiscoveryName("PROCESS:roast_earthworms_on_stone_ca9e42cbf"));
        readsLikeWords(readableDiscoveryName("ASSEMBLY:lean-to_shelter"));
        readsLikeWords(readableDiscoveryName("PROCESS:Fire_Vessel"));
        readsLikeWords(readableDiscoveryName("knapping"));

        // And nothing the pane can be handed may produce an empty title or an exception.
        assertEquals("Something learned", readableDiscoveryName(null));
        assertEquals("Something learned", readableDiscoveryName(""));
        assertEquals("Something learned", readableDiscoveryName("PROCESS:"));
        assertEquals("Something learned", readableDiscoveryName("  "));
    }
}
