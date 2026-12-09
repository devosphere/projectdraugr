package com.devosphere.draugr.action;

import com.devosphere.draugr.chronicle.WhoseWork;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1013 — WHOSE HANDS MADE THIS.
 *
 * <p>A Chronicle who walked into a dead predecessor's camp on its first morning was congratulated on a
 * debris hut it had never touched. #1044 settled that for structures; what remained was that the question
 * gets asked in several places and each of them was deciding for itself, and that a thing in the hand had
 * no maker recorded at all.
 *
 * <p>The whole of the judgement is arithmetic over two values and a set, so it is held here without a
 * world — including the claim that is easiest to break later and hardest to notice: that the sets covering
 * where a thing came from still cover everything the game actually writes.
 */
class WhoseWorkIsThisTest {

    private static final UUID ME = UUID.randomUUID(), SOMEONE_ELSE = UUID.randomUUID();

    /**
     * THE RULE THE TICKET WRITES OUT IN FULL: "an unknown maker should be described as unknown or simply as
     * something standing here, never asserted to be someone else's work." Sixty-two of the ninety-five
     * structures standing in the live world record no maker, so this is the common case, not the edge.
     */
    @Test void aMakerNobodyRecordedIsUnknownAndNeverSomebodyElse() {
        assertEquals(WhoseWork.Hand.UNKNOWN, WhoseWork.of(null, ME),
            "missing provenance must claim nothing; calling it a predecessor's is the reverse of the "
          + "original bug and just as wrong");
        assertEquals(WhoseWork.Hand.MINE, WhoseWork.of(ME, ME));
        assertEquals(WhoseWork.Hand.ANOTHERS, WhoseWork.of(SOMEONE_ELSE, ME));
    }

    /**
     * AND NOBODY MADE A BERRY. This is the distinction the item prose could not draw: a stone picked up off
     * a hillside and a knife with no recorded maker are not the same silence. The first has no maker to
     * name; the second was knapped by somebody.
     */
    @Test void aThingNobodyMadeIsNotAThingWhoseMakerIsUnknown() {
        assertEquals(WhoseWork.Hand.NOBODYS, WhoseWork.of("FORAGED_FROM_GROUND", null, ME),
            "a foraged thing has no maker, so there is nothing to be unknown about");
        assertEquals(WhoseWork.Hand.UNKNOWN, WhoseWork.of("CRAFTED", null, ME),
            "a crafted thing with no record was made by SOMEBODY, and that is worth saying");
        assertEquals(WhoseWork.Hand.MINE, WhoseWork.of("CRAFTED", ME, ME));
        assertEquals(WhoseWork.Hand.ANOTHERS, WhoseWork.of("CRAFTED", SOMEONE_ELSE, ME));
        // AND WHO HOLDS IT NOW IS NOT WHO MADE IT, which the ticket names as a thing to keep apart. A
        // predecessor's knife in your pack is yours to carry and never yours to have made: nothing about
        // this answer can be reached from possession, because possession is not an argument to it.
        assertEquals(WhoseWork.Hand.ANOTHERS, WhoseWork.of("PROCESSED", SOMEONE_ELSE, ME),
            "carrying it changes nothing about who worked it");
    }

    /** A people's own work (#109) is somebody's, always, and the Chronicle knows it: they were handed it. */
    @Test void aPeoplesOwnWorkIsTheirsWhateverTheMakerColumnSays() {
        for (String theirs : new String[]{"MADE_BY_COMMUNITY", "MADE_BY_THEIR_OWN_HANDS", "SHARED_LABOUR"}) {
            assertTrue(WhoseWork.anotherPeopleShapedIt(theirs), theirs + " is a people's own making");
            assertEquals(WhoseWork.Hand.ANOTHERS, WhoseWork.of(theirs, null, ME),
                theirs + " must not fall to UNKNOWN for want of a chronicle row that could never exist");
            assertFalse(WhoseWork.aChronicleShapedIt(theirs),
                theirs + " must never be attributed to a Chronicle; made_by has a foreign key and they "
              + "are not in it");
        }
    }

    /**
     * THREE OF THESE TOOK DECIDING, and the decision is the interesting part of the ticket rather than the
     * listing. Stripping a rack for its planks recovers what was already there — the planks were made by
     * whoever made the rack, so crediting the one who pulled it apart would be the original bug in a new
     * hat. A people's gathered stock and their stores were gathered and kept, not made.
     */
    @Test void recoveringMaterialIsNotMakingIt() {
        for (String notMaking : new String[]{"SALVAGED", "GATHERED_BY_COMMUNITY", "PUT_BY_COMMUNITY"}) {
            assertFalse(WhoseWork.somebodyShapedIt(notMaking), notMaking + " is not a making");
            assertEquals(WhoseWork.Hand.NOBODYS, WhoseWork.of(notMaking, SOMEONE_ELSE, ME),
                notMaking + " must attribute nothing even when a maker is somehow recorded");
        }
    }

    /** An origin nothing ever wrote claims nothing, which is what makes the fallback safe. */
    @Test void anOriginNobodyRecognisesAttributesNothing() {
        assertEquals(WhoseWork.Hand.NOBODYS, WhoseWork.of(null, ME, ME));
        assertEquals(WhoseWork.Hand.NOBODYS, WhoseWork.of("SOMETHING_NOBODY_WRITES", ME, ME));
        assertEquals(WhoseWork.Hand.UNKNOWN, WhoseWork.of(ME, null),
            "and nobody to ask on behalf of is also an unknown rather than a match");
    }

    // =============================================================================================
    // THE CATALOGUE KEEPS ITS WORD
    // =============================================================================================

    /**
     * EVERY ORIGIN THE GAME WRITES IS AN ORIGIN THE PROSE CAN READ.
     *
     * <p>This is the test that would have caught the defect being fixed. {@code originLine} knew three
     * origins — one of which was in the right set and two of which were — and the game writes twenty-one,
     * so an assembled basket, a cooked dish, a fish out of a weir, an egg from a nest, milk off a kept goat
     * and a hide off a carcass were every one of them told "its beginning is not written plainly on it"
     * about an origin written down exactly.
     *
     * <p>Asserted against the SOURCE rather than against a list I typed, because a list I typed is the
     * thing that went stale. Every transition type reaching item creation is a literal at its call site,
     * which is what makes this answerable at all.
     */
    @Test void everyOriginTheGameWritesIsAnOriginTheProseCanRead() throws IOException {
        Path main = Paths.get("src/main/java");
        Assumptions.assumeTrue(Files.isDirectory(main), "run from the backend module for the source audit");

        // TEST_FIXTURE is the one origin deliberately left unclassified: it is written by tests setting a
        // world up, never by the game, and it falls to "nobody made it" so a fixture claims nothing.
        Set<String> written = new TreeSet<>();
        Pattern creation = Pattern.compile(
            "create(?:Carried|Held|Crafted)Item\\s*\\(([^;]*?)\\)\\s*[;,)]", Pattern.DOTALL);
        Pattern literal = Pattern.compile("\"([A-Z][A-Z_]{2,})\"");
        try (Stream<Path> files = Files.walk(main)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                Matcher m = creation.matcher(Files.readString(f));
                while (m.find()) {
                    Matcher lit = literal.matcher(m.group(1));
                    while (lit.find()) written.add(lit.group(1));
                }
            }
        }
        written.remove("TEST_FIXTURE");
        assertTrue(written.size() >= 15,
            () -> "the audit must actually find the creation sites, or it proves nothing; found " + written);

        Set<String> classified = WhoseWork.everyOriginWeWrite();
        Set<String> unclassified = new TreeSet<>(written);
        unclassified.removeAll(classified);
        assertTrue(unclassified.isEmpty(),
            () -> "these origins are written by the game and WhoseWork does not know them, so an object "
                + "with one attributes nothing and reads as having no beginning: " + unclassified);

        for (String origin : classified) {
            String said = ExaminationService.originLine(origin);
            assertFalse(said.equals("Its beginning is not written plainly on it."),
                () -> origin + " is written down exactly and must not be narrated as unwritten");
            assertFalse(said.isBlank(), () -> origin + " must say something");
        }
        assertEquals("Its beginning is not written plainly on it.", ExaminationService.originLine(null),
            "and the fallback must still be the answer for a thing whose record really says nothing");
        assertEquals("Its beginning is not written plainly on it.",
            ExaminationService.originLine("NOTHING_WRITES_THIS"));
    }

    /** A thing can only be in one of the three groups, or two readers of it will disagree. */
    @Test void anOriginIsEitherAMakingOrItIsNot() {
        for (String origin : WhoseWork.everyOriginWeWrite()) {
            boolean chronicle = WhoseWork.aChronicleShapedIt(origin);
            boolean people = WhoseWork.anotherPeopleShapedIt(origin);
            assertFalse(chronicle && people,
                () -> origin + " cannot have been made both by a Chronicle and by somebody who is not one");
            assertEquals(chronicle || people, WhoseWork.somebodyShapedIt(origin),
                () -> origin + ": somebodyShapedIt must agree with the two halves it is made of");
        }
    }
}
