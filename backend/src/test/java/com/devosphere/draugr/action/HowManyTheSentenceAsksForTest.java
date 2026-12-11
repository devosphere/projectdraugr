package com.devosphere.draugr.action;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * #992 / #989 — HOW MANY THE SENTENCE ASKED FOR.
 *
 * <p>Nothing read this before. "Add 2 lengths of wood to the fire" put ONE branch on and said so in the
 * singular, and the fire check afterwards reported the fuel of one. A player who states a number and is
 * silently given one has been overruled without being told.
 */
class HowManyTheSentenceAsksForTest {

    private static int asked(String text) { return ChronicleActionService.howManyAsked(text, 8); }

    @Test void readsADigit() {
        assertEquals(2, asked("Add 2 lengths of wood to the fire"));
        assertEquals(4, asked("Gather 4 fallen dry branches from the immediate surroundings"));
        assertEquals(3, asked("gather 3 loose field stones from the ground"));
    }

    @Test void readsANumberWrittenOut() {
        assertEquals(2, asked("add two lengths of wood to the fire"));
        assertEquals(6, asked("Gather six dry branches"));
    }

    @Test void oneWhenTheSentenceSaysNoNumber() {
        assertEquals(1, asked("feed the fire"));
        assertEquals(1, asked("gather dry branches"));
        assertEquals(1, asked(null));
    }

    /**
     * A MEASUREMENT IS NOT A COUNT. "Sleep for 2 hours" says how long, not how many, and reading it as a
     * quantity is how a duration becomes a shopping list.
     */
    @Test void aDurationIsNotAQuantity() {
        assertEquals(1, asked("Sleep on the raised bed platform for 2 hours."));
        assertEquals(1, asked("rest for 30 minutes"));
        assertEquals(1, asked("walk 3 paces north"));
    }

    /**
     * #1056 — SAYING ONE IS NOT SAYING NOTHING. howManyAsked answers 1 for both, so a gather could not
     * tell "gather one loose field stone" from "gather field stones" and gave the asker of one two.
     */
    @Test void aStatedOneIsNotAnUnsaidAmount() {
        assertEquals(1, ChronicleActionService.statedCount("gather one loose field stone", 12));
        assertEquals(1, ChronicleActionService.statedCount("gather 1 field stone", 12));
        assertEquals(1, ChronicleActionService.statedCount("pick up a single stone", 12));
        assertEquals(0, ChronicleActionService.statedCount("gather loose field stones", 12));
        assertEquals(0, ChronicleActionService.statedCount("gather dry branches for 2 hours", 12));
        assertEquals(0, ChronicleActionService.statedCount(null, 12));
        assertEquals(4, ChronicleActionService.statedCount("gather four dry branches", 12));
    }

    /**
     * #1056 — ONLY A NUMBER THAT COUNTS THE GATHERED THING IS ITS AMOUNT. With the amount now a ceiling,
     * "gather stones for one fire pit" must not yield a single stone.
     */
    @Test void aGatherCountsOnlyItsOwnNoun() {
        String stone = ChronicleActionService.STONE_WORDS, wood = ChronicleActionService.WOOD_WORDS;
        assertEquals(1, ChronicleActionService.statedCountOf("gather one loose field stone", 12, stone));
        assertEquals(3, ChronicleActionService.statedCountOf("gather 3 loose field stones from the ground", 12, stone));
        assertEquals(4, ChronicleActionService.statedCountOf("Gather four dry branches; travel northwest", 12, wood));
        assertEquals(1, ChronicleActionService.statedCountOf("gather a single dry stick", 12, wood));
        assertEquals(0, ChronicleActionService.statedCountOf("gather stones for one fire pit", 12, stone));
        assertEquals(0, ChronicleActionService.statedCountOf("gather dry wood to last one night", 12, wood));
        assertEquals(0, ChronicleActionService.statedCountOf("gather field stones", 12, stone));
    }

    /** A request is not a licence: the cap is what the act can actually do. */
    @Test void theCapHolds() {
        assertEquals(8, asked("add 40 lengths of wood to the fire"));
        assertEquals(2, ChronicleActionService.howManyAsked("gather 9 stones", 2));
    }

    /**
     * THE SPLITTER AND THE COUNTER, PUT TOGETHER (#1052).
     *
     * <p>#1056 made each gather read a number that counts its own noun, which is why the fibre in Chronicle
     * 58's sentence would no longer take the branches' four. But the branches and the stones were never asked
     * for at all: the sentence arrived as one step and one process claimed it. Binding a quantity to its noun
     * and asking for every noun in the list are two halves of one answer, and only together do they make the
     * sentence mean what it says.
     *
     * <p>So this holds the two of them to it at once: the list becomes three steps, each step carries its own
     * amount, and NO step carries an amount belonging to another thing. That last one is the part no reading of
     * the whole sentence can give — {@code IntentClassificationRegressionTest.eachResourceReadsItsOwnNumber}
     * pins the binding on the sentence as written, and this pins it on the sentence as it is worked.
     */
    @Test void everyThingInACoordinatedListKeepsItsOwnAmount() {
        String stone = ChronicleActionService.STONE_WORDS;
        String wood = ChronicleActionService.WOOD_WORDS;
        String fibre = ChronicleActionService.FIBRE_WORDS;

        java.util.List<String> steps = ActionPlan.steps(
            "Gather four fallen dry branches, three loose field stones, and three bundles of usable plant "
          + "fibre from the immediate surroundings.");
        assertEquals(3, steps.size(), "three things were asked for, so three things are asked for: " + steps);

        assertEquals(4, ChronicleActionService.statedCountOf(steps.get(0), 12, wood), "four branches");
        assertEquals(3, ChronicleActionService.statedCountOf(steps.get(1), 12, stone), "three stones");
        assertEquals(3, ChronicleActionService.statedCountOf(steps.get(2), 12, fibre), "three bundles of fibre");

        // The defect as it was reported: the fibre came back FOUR, which was the branches' number.
        assertEquals(0, ChronicleActionService.statedCountOf(steps.get(0), 12, fibre),
            "the branches' step says nothing about fibre");
        assertEquals(0, ChronicleActionService.statedCountOf(steps.get(2), 12, wood),
            "and the fibre's step says nothing about wood, so no number can wander between them");
    }
}
