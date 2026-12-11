package com.devosphere.draugr.action;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The parser behind #38: a written procedure must mean what it says, and a wrong split must never happen.
 *
 * <p>The composer takes 2,500 characters and the resolver matched exactly one process to the whole of it, so a
 * Chronicle who wrote out four steps got one and lost three without being told. But a wrong split is worse than
 * no split — it would route half a phrase and act on it — so these tests are as much about what must NOT be cut
 * as about what must. Pure function; runs everywhere.
 */
class ActionPlanTest {

    @Test
    void anOrdinaryActionIsOneStepAndUntouched() {
        assertEquals(List.of("gather mushrooms from the forest floor"),
            ActionPlan.steps("gather mushrooms from the forest floor"));
        assertEquals(List.of("strike flint against pyrite"),
            ActionPlan.steps("  strike flint against pyrite  "), "surrounding space is trimmed, nothing else");
    }

    /** The heart of it: a bare "and" joins the parts of one thing far more often than it sequences two. */
    @Test
    void aBareAndIsNeverASeparator() {
        for (String oneThing : new String[]{
                "build a wattle and daub hut",
                "strike flint and pyrite together",
                "twist grass and willow fibre into cordage",
                "gather bow and arrow stock",
                "butcher the carcass for bone and hide"}) {
            assertEquals(List.of(oneThing), ActionPlan.steps(oneThing),
                "\"" + oneThing + "\" is one thing, and cutting it in half would route a fragment");
        }
    }

    @Test
    void explicitSequencingWordsDeclareSteps() {
        assertEquals(List.of("carve a spindle", "form a tinder nest", "spin the bow drill until it catches"),
            ActionPlan.steps("carve a spindle, then form a tinder nest, and then spin the bow drill until it catches"));
        assertEquals(List.of("split the log", "shave the arrow shafts"),
            ActionPlan.steps("split the log. shave the arrow shafts."));
        assertEquals(List.of("gut the fish", "salt the fish for winter"),
            ActionPlan.steps("gut the fish; salt the fish for winter"));
        assertEquals(List.of("till the ground", "sow the wild grain"),
            ActionPlan.steps("till the ground\nsow the wild grain"));
    }

    /** A sequencing word at the head of a sentence is scaffolding for the reader, not part of the instruction. */
    @Test
    void aLeadingSequencingWordIsNotPartOfTheStep() {
        assertEquals(List.of("look around at the ground here", "listen for a while", "take a short rest"),
            ActionPlan.steps("look around at the ground here. Then listen for a while. Finally take a short rest."));
        assertEquals(List.of("cut the withies", "weave the panel"),
            ActionPlan.steps("cut the withies. After that, weave the panel."));
    }

    @Test
    void numberedAndBulletedProceduresAreRead() {
        assertEquals(List.of("till the ground", "sow the wild grain", "weed the stand"),
            ActionPlan.steps("1. till the ground\n2. sow the wild grain\n3. weed the stand"));
        assertEquals(List.of("cut the withies", "weave the panel"),
            ActionPlan.steps("- cut the withies\n- weave the panel"));
    }

    /** A sentence end only splits when it really ends a sentence. */
    @Test
    void punctuationNoiseIsNotAStep() {
        assertEquals(List.of("gather berries"), ActionPlan.steps("gather berries."));
        assertEquals(List.of("gather berries"), ActionPlan.steps("gather berries. ."));
        assertEquals(List.of(), ActionPlan.steps("   "));
        assertEquals(List.of(), ActionPlan.steps(null));
    }

    @Test
    void aVeryLongProcedureIsRecognisedAsLongerThanOneStretchOfEffort() {
        StringBuilder plan = new StringBuilder("gather fibre");
        for (int i = 0; i < ActionPlan.MAX_STEPS + 2; i++) plan.append(". twist more cordage");
        List<String> steps = ActionPlan.steps(plan.toString());
        assertTrue(steps.size() > ActionPlan.MAX_STEPS, "the parser reads every step the player wrote");
        assertTrue(ActionPlan.exceedsLimit(plan.toString()),
            "and says plainly that it is more than one stretch of effort, rather than dropping the tail in silence");
    }

    /**
     * #38 resume: only a bare request to go on counts, matched against the whole submission. Each negative here is a
     * phrase that already means something else in the world, and a substring match would take it.
     */
    @Test
    void onlyABareRequestToGoOnTakesUpWhatWasSetAside() {
        for (String yes : List.of("carry on", "Carry on.", "I carry on", "ok, carry on then", "continue", "resume the plan",
                                  "pick up where I left off", "now go on with the rest", "finish what I started"))
            assertTrue(ActionPlan.isResumeRequest(yes), "should take up what was set aside: " + yes);
        for (String no : List.of("carry on my back the bundle of wood", "continue building the wall", "resume the lean-to",
                                 "continue working on the lean-to", "go on north", "carry on to the river", "finish the basket",
                                 "look around", ""))
            assertFalse(ActionPlan.isResumeRequest(no), "means something else and must not be taken: " + no);
        assertFalse(ActionPlan.isResumeRequest(null));
    }

    /**
     * A sequencing word needs a step in front of it (#37).
     *
     * <p>Found live while measuring V442, and the routing unit test for the very same sentence had already
     * passed — because the unit test calls the classifier and this splitter runs before it. {@code what next for
     * the hide} was cut into "what" and "for the hide", two fragments that name nothing, so the question came
     * back "you spend the effort and come back with only the effort" while a reading that answers it exactly sat
     * one call further on.
     *
     * <p>"next" means "and after that" when an instruction stands in front of it and nothing of the kind when a
     * question word does. Three words is the shortest thing that can be an instruction with an object.
     */
    @Test
    void aSequencingWordNeedsAStepInFrontOfIt() {
        for (String oneQuestion : new String[]{
                "what next for the hide",
                "whats next for the fence",
                "what next",
                "how is the work going, then"}) {
            assertEquals(List.of(oneQuestion), ActionPlan.steps(oneQuestion),
                "\"" + oneQuestion + "\" is one question, and cutting it leaves fragments that name nothing");
        }

        // AND THE SPLITTING THAT MATTERS IS UNTOUCHED: a real instruction before the word still ends a step.
        assertEquals(List.of("cut the withies", "weave the panel"),
            ActionPlan.steps("cut the withies, next weave the panel"));
        assertEquals(List.of("gather dry grass", "strike the flint"),
            ActionPlan.steps("gather dry grass then strike the flint"));
        // ...and punctuation is never second-guessed, whatever words surround it: a person who writes a full
        // stop or a line break has ended a step.
        assertEquals(List.of("what next", "weave the panel"),
            ActionPlan.steps("what next. weave the panel"));
        assertEquals(List.of("what next", "weave the panel"),
            ActionPlan.steps("what next\nweave the panel"));
    }

    /**
     * A stopped plan never counts steps that are not there (#872).
     *
     * <p>When the step that failed was the LAST one, the report counted the remainder — none — and said so in
     * the plainest possible self-contradiction: <i>"the 0 steps after it went undone, and until this part
     * comes right there is no going on to them."</i> It named a quantity it had just counted as none, then
     * promised to withhold something that does not exist.
     *
     * <p>Reported twice from live play: on {@code check the fire; bank the fire for the night} over a cold
     * pit, and on a bow-drill ignition at the end of a longer procedure.
     */
    @Test
    void aStoppedPlanNeverCountsStepsThatAreNotThere() {
        // The failed step was the last: nothing follows it, so nothing may be claimed to follow it.
        String lastFailed = ChronicleActionService.stoppedReport(1, 0);
        assertFalse(lastFailed.contains("0 step"), () -> "a count of none must never be spoken: " + lastFailed);
        assertFalse(lastFailed.contains("went undone"), () -> "nothing went undone after the last step: " + lastFailed);
        assertTrue(lastFailed.contains("take it up again"),
            () -> "the failed step is set aside, so say it can be retried: " + lastFailed);

        // Steps really did go undone: the count is spoken, and it agrees in number.
        assertTrue(ChronicleActionService.stoppedReport(1, 1).contains("1 step after it went undone"));
        assertTrue(ChronicleActionService.stoppedReport(2, 3).contains("3 steps after it went undone"));

        // Nothing ran at all: the whole procedure is still ahead, and no count is invented for it.
        String nothingRan = ChronicleActionService.stoppedReport(0, 2);
        assertTrue(nothingRan.contains("still ahead of you"), () -> nothingRan);
        assertFalse(nothingRan.contains("stands"), () -> "nothing was done, so nothing stands: " + nothingRan);

        // Whatever the shape, the report never contradicts itself by counting none.
        for (int done = 0; done <= 3; done++)
            for (int remaining = 0; remaining <= 3; remaining++) {
                String said = ChronicleActionService.stoppedReport(done, remaining);
                final int d = done, r = remaining;
                assertFalse(said.contains("0 step"),
                    () -> "done=" + d + " remaining=" + r + " spoke a count of none: " + said);
            }
    }

    /**
     * A SHORT instruction before a comma-and-sequencing-word is still a step (#869).
     *
     * <p>The three-word rule exists to keep "what next for the hide" whole, and it also caught real
     * instructions that happen to be short. Worse, it did not merely decline to split them: the short piece was
     * skipped WITHOUT advancing past the separator, so it was absorbed into the next step and the resolver
     * matched that step alone.
     *
     * <p>Reported from a live playthrough: a Chronicle with an urgent bladder wrote
     * {@code urinate, then dry off, then sleep for 2 hours}, was told about the drying and the sleeping, and
     * went from Urgent to Critical. The relief did not fail — it ceased to exist. A step that is silently
     * dropped is worse than one that is refused, because nothing in the report says it is gone.
     */
    @Test
    void aShortInstructionBeforeACommaIsStillItsOwnStep() {
        assertEquals(List.of("urinate", "dry off", "sleep for 2 hours"),
            ActionPlan.steps("urinate, then dry off, then sleep for 2 hours"),
            "the relief is the step that disappeared");
        assertEquals(List.of("dry off", "rest 30 minutes"),
            ActionPlan.steps("dry off, then rest 30 minutes"));

        // One word is enough when the comma is there — the comma is the player saying "and after that".
        assertEquals(List.of("urinate", "sleep for 2 hours"),
            ActionPlan.steps("urinate, then sleep for 2 hours"));
        assertEquals(List.of("eat", "drink", "rest a while"),
            ActionPlan.steps("eat, then drink, then rest a while"));

        // AND THE QUESTION THE RULE WAS WRITTEN FOR IS UNTOUCHED, because it carries no comma. This is the
        // assertion that keeps the fix from becoming the defect it replaced.
        assertEquals(List.of("what next for the hide"),
            ActionPlan.steps("what next for the hide"));
        assertEquals(List.of("what next for the fibre"),
            ActionPlan.steps("what next for the fibre"));

        // A bare short piece with no comma still joins what follows, exactly as before.
        assertEquals(List.of("what next for the hide"),
            ActionPlan.steps("what next for the hide"));
    }

    /**
     * A COORDINATED LIST OF QUANTIFIED THINGS IS A LIST OF STEPS (#1052).
     *
     * <p>Chronicle 58 asked for three things in one sentence and got one of them. The branches and the stones
     * did not fail — they ceased to exist, and nothing in the report said so. The same player then wrote the
     * same three things with semicolons between them and got all three, which is the whole of the evidence:
     * the ground had them, the pack would carry them, and the only thing in the way was the punctuation.
     *
     * <p>So the test that matters is the EQUIVALENCE. A list written with commas must come out as the same
     * steps as the same list written with semicolons, because a player should not have to know which
     * punctuation this parser happens to respect.
     */
    @Test
    void aCoordinatedListOfQuantifiedThingsIsAListOfSteps() {
        assertEquals(
            List.of("Gather four fallen dry branches",
                    "Gather three loose field stones",
                    "Gather three bundles of usable plant fibre from the immediate surroundings"),
            ActionPlan.steps("Gather four fallen dry branches, three loose field stones, and three bundles of "
                           + "usable plant fibre from the immediate surroundings."),
            "the sentence Chronicle 58 wrote: three things asked for, so three steps, and the verb on each");

        // THE EQUIVALENCE, stated as a comparison rather than asserted twice: the comma list and the semicolon
        // list name the same three things, so they must ask the world for the same three things.
        List<String> withSemicolons = ActionPlan.steps(
            "gather four branches; gather three stones; gather two bundles of fibre");
        List<String> withCommas = ActionPlan.steps(
            "gather four branches, three stones, and two bundles of fibre");
        assertEquals(withSemicolons, withCommas,
            "a list is a list however it is punctuated: " + withSemicolons + " against " + withCommas);

        // A bare "and" between two quantified things is a list too — there need not be a comma anywhere.
        assertEquals(List.of("gather four branches", "gather three stones"),
            ActionPlan.steps("gather four branches and three stones"));
        // Digits and spelled-out numbers are the same thing said two ways.
        assertEquals(List.of("collect 4 branches", "collect 3 stones"),
            ActionPlan.steps("collect 4 branches, 3 stones"));
        // The verb carries its own inflection onto each step, and an article of its own does not double up.
        assertEquals(List.of("cutting four withies", "cutting three staves"),
            ActionPlan.steps("cutting four withies and three staves"));
        assertEquals(List.of("gather a single stone", "gather a single branch"),
            ActionPlan.steps("gather a single stone and a single branch"));
        // What each element says about itself stays with that element.
        assertEquals(List.of("gather four branches for the fire", "gather three stones for the hearth"),
            ActionPlan.steps("gather four branches for the fire and three stones for the hearth"));
    }

    /**
     * EVERY ELEMENT HAS TO NAME AN AMOUNT, and that is what keeps #1052 clear of the bare "and" (#38).
     *
     * <p>"Flint and pyrite", "a wattle and daub hut", "grass and willow fibre", "bow and arrow stock" are one
     * thing each, and not one of them counts its parts. That is the difference the rule reads, so these must
     * come through whole — a wrong split is still worse than no split, and it would route a fragment.
     */
    @Test
    void aListIsOnlyCutWhenEveryElementNamesAnAmount() {
        for (String oneThing : new String[]{
                "build a wattle and daub hut",
                "strike flint and pyrite together",
                "twist grass and willow fibre into cordage",
                "gather bow and arrow stock",
                "butcher the carcass for bone and hide",
                "gather mushrooms from the forest floor",
                // One amount is not a list of amounts, however many things are named.
                "gather four branches and some fibre",
                "gather four fallen dry branches, three loose field stones and some plant fibre",
                // And an amount that says how long rather than how many is not an element at all.
                "take four stones, 2 hours of rest",
                "dig a pit two paces across, three paces deep"}) {
            assertEquals(List.of(oneThing), ActionPlan.steps(oneThing),
                "not a list of quantified things, so it must arrive whole: " + oneThing);
        }

        // The number in front of a thing that is not being counted is still not a count (#1056's rule, shared).
        assertEquals(List.of("gather stones for one fire pit"),
            ActionPlan.steps("gather stones for one fire pit"));
    }

    /**
     * ONLY A LIST OF THINGS TO COME BACK WITH IS CUT, and the reason is the trailing phrase (#1052).
     *
     * <p>"Gather two branches and three stones from the river bank" loses nothing by being cut: a gather works
     * the ground the Chronicle stands on, so the place named is scenery. "Add two branches and three faggots to
     * the fire" is the opposite — the fire is the TARGET, it is written once at the end of the list, and a cut
     * would hand the first half to whatever claims "add two branches" on its own. Until a reading can tell a
     * target from scenery, a list is only cut for the verbs where there is nothing to get wrong.
     */
    @Test
    void onlyAListOfThingsToComeBackWithIsCut() {
        for (String theTargetIsAtTheEnd : new String[]{
                "add two branches and three faggots to the fire",
                "lash the frame with three withies and two cords",
                "cook two fish and three eggs",
                "put four stones and three branches in the pit"}) {
            assertEquals(List.of(theTargetIsAtTheEnd), ActionPlan.steps(theTargetIsAtTheEnd),
                "the end of this names what the whole list is for, so cutting it would strand the first half: "
                    + theTargetIsAtTheEnd);
        }
    }

    /**
     * The list rule runs after the separators, not instead of them, so a procedure that uses both reads as both.
     */
    @Test
    void aSequencedProcedureMayAlsoCarryAList() {
        assertEquals(List.of("gather four branches", "gather three stones", "lay the fire"),
            ActionPlan.steps("gather four branches and three stones, then lay the fire"));
        assertEquals(List.of("look around at the ground here", "collect two hides", "collect three sinews"),
            ActionPlan.steps("look around at the ground here. Then collect two hides and three sinews."));
    }
}
