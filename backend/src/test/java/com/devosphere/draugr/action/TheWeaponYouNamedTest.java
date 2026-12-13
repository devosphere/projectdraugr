package com.devosphere.draugr.action;

import com.devosphere.draugr.item.PhysicalItemService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE WEAPON YOU NAMED (#1128), the readings that need no database.
 *
 * <p>{@code Hunt a weasel with my stone spear}, twice, with a Primitive spear in the pack and a Stone knife in the
 * hand: both hunts were fought with the knife and recorded KNIFE_COMBAT. Two things were missing, and both are
 * held here. Nothing read the instrument the sentence named. And the naming reader could not have matched the
 * spear anyway, because "stone" is not a word of "Primitive spear" and the #37 qualifier guard (rightly) refuses
 * a family word qualified by something else. The spear's point IS a shaped stone; V520 records that, and the
 * reader is handed it as another name the thing answers to.
 */
class TheWeaponYouNamedTest {

    @Test
    void theInstrumentIsWhatFollowsWithOrUsing() {
        assertEquals("my stone spear", ChronicleActionService.theInstrumentalClause("Hunt a weasel with my stone spear"));
        assertEquals("the axe", ChronicleActionService.theInstrumentalClause("kill the boar using the axe"));
        assertEquals("a club", ChronicleActionService.theInstrumentalClause("Hunt the hare wielding a club"));
        // The FIRST marker, so a later "with" inside the instrument's own description stays part of it.
        assertEquals("my spear with care", ChronicleActionService.theInstrumentalClause("hunt the deer with my spear with care"));
        assertNull(ChronicleActionService.theInstrumentalClause("hunt the weasel"), "no instrument named");
        assertNull(ChronicleActionService.theInstrumentalClause("spear the beaver"), "a verb is not a request for a thing");
        assertNull(ChronicleActionService.theInstrumentalClause("hunt the weasel with"));
        assertNull(ChronicleActionService.theInstrumentalClause(null));
    }

    @Test
    void aStoneSpearIsASpearAndTheHeadNounDecides() {
        // "stone" is itself a weapon kind (a thrown stone), and "spear" is the thing. The last kind wins.
        List<String> kinds = List.of("stone", "knife", "spear", "arrow");
        assertEquals("spear", ChronicleActionService.aWeaponKindIn("my stone spear", kinds));
        assertEquals("knife", ChronicleActionService.aWeaponKindIn("knives", kinds));
        assertEquals("stone", ChronicleActionService.aWeaponKindIn("a few stones", kinds));
        assertNull(ChronicleActionService.aWeaponKindIn("care", kinds), "\"with care\" names no weapon");
        assertNull(ChronicleActionService.aWeaponKindIn("the wind behind me", kinds));
        assertEquals("bronze spear", ChronicleActionService.whatWasAskedFor("my bronze spear before it bolts", "spear"));
        assertEquals("long bronze spear", ChronicleActionService.whatWasAskedFor("the long bronze spear", "spear"));
        assertEquals("stones", ChronicleActionService.whatWasAskedFor("some stones", "stone"));
    }

    /**
     * The naming reader itself, with and without the name V520 records. The guard against "bone spear" is the
     * asymmetry that must survive: teaching the reader what the spear is made of must not let it answer to
     * any material at all.
     */
    @Test
    void aStonePointedSpearAnswersToStoneSpearAndToNothingElseItIsNot() {
        List<String> alsoCalled = List.of("stone spear", "stone tipped spear", "stone pointed spear", "stone headed spear");
        assertEquals(0, PhysicalItemService.howWellNamed("my stone spear", "Primitive spear", "primitive_spear"),
            "without the catalogue's word for it, the qualifier guard refuses: this is the reading #1128 hit");
        assertEquals(1, PhysicalItemService.howWellNamed("my stone spear", "Primitive spear", "primitive_spear", alsoCalled),
            "a spear with a shaped stone point is a stone spear");
        assertEquals(1, PhysicalItemService.howWellNamed("my stone-tipped spear", "Primitive spear", "primitive_spear", alsoCalled));
        assertEquals(0, PhysicalItemService.howWellNamed("my bronze spear", "Primitive spear", "primitive_spear", alsoCalled),
            "and it is not a bronze spear");
        assertEquals(0, PhysicalItemService.howWellNamed("my bone spear", "Primitive spear", "primitive_spear", alsoCalled),
            "nor a bone one");
        assertEquals(3, PhysicalItemService.howWellNamed("my primitive spear", "Primitive spear", "primitive_spear", alsoCalled),
            "its own name still reads strongest");
    }

    @Test
    void aRefusalSaysWhatWasFeltForAndWhatIsThere() {
        assertEquals("You feel through your pack for a bronze spear, and there is no such thing."
                + " The only spear you carry is a Primitive spear.",
            ChronicleActionService.noSuchWeapon("bronze spear", "spear", List.of("Primitive spear"),
                List.of("Primitive spear", "Stone knife")));
        assertEquals("You feel through your pack for a spear, and there is no such thing."
                + " What you carry to fight with is a Stone knife.",
            ChronicleActionService.noSuchWeapon("spear", "spear", List.of(), List.of("Stone knife")));
        assertEquals("You feel through your pack for an obsidian knife, and there is no such thing."
                + " The knives you carry are a Stone knife and a Flint knife.",
            ChronicleActionService.noSuchWeapon("obsidian knife", "knife", List.of("Stone knife", "Flint knife"),
                List.of("Stone knife", "Flint knife")));
        assertEquals("You feel through your pack for stones, and there is none. You carry nothing to fight with.",
            ChronicleActionService.noSuchWeapon("stones", "stone", List.of(), List.of()));
    }

    @Test
    void takingTheWeaponUpIsToldOnlyWhenTheHandsChanged() {
        assertEquals("You put away the Stone knife and take up the Primitive spear in both hands.",
            ChronicleActionService.takingUpSaid("Primitive spear", List.of("Stone knife"), false, true));
        assertEquals("You take up the Bronze knife.",
            ChronicleActionService.takingUpSaid("Bronze knife", List.of(), false, false));
        assertEquals("You put away the Flint knife and keep the Primitive spear in hand.",
            ChronicleActionService.takingUpSaid("Primitive spear", List.of("Flint knife"), true, true));
        assertNull(ChronicleActionService.takingUpSaid("Primitive spear", List.of(), true, true),
            "already in hand and nothing put away: there is nothing to tell");
        assertTrue(ChronicleActionService.takingUpSaid("Primitive spear", List.of(), false, true).endsWith("in both hands."));
    }
}
