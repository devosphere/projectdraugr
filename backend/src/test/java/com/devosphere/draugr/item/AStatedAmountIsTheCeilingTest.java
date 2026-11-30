package com.devosphere.draugr.item;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * #1056 — A STATED AMOUNT IS THE TARGET AND THE CEILING, NOT A FLOOR.
 *
 * <p>"Gather one loose field stone" for a bearing block brought back two, because the gatherers took
 * {@code max(usual, asked)}. Asking for fewer than the ground usually gives was ignored, and the extra stone
 * was spent from the ground and carried on the back. The same rule ran for branches and plant fibre.
 */
class AStatedAmountIsTheCeilingTest {

    @Test void askingForOneTakesOne() {
        assertEquals(1, PhysicalItemService.wanted(2, 1));
        assertEquals(1, PhysicalItemService.wanted(3, 1), "a mountain's usual three does not override a said one");
    }

    @Test void askingForMoreThanUsualStillReachesForIt() {
        assertEquals(6, PhysicalItemService.wanted(2, 6));
    }

    /** With nothing said, the usual yield (including a skill or tool bonus) is kept. */
    @Test void sayingNothingTakesWhatTheGroundUsuallyGives() {
        assertEquals(2, PhysicalItemService.wanted(2, 0));
        assertEquals(5, PhysicalItemService.wanted(5, 0));
    }

    /** A bonus is not a licence to take more than was said. */
    @Test void aSkillBonusDoesNotOverrideASaidAmount() {
        assertEquals(3, PhysicalItemService.wanted(2 + 3, 3));
    }
}
