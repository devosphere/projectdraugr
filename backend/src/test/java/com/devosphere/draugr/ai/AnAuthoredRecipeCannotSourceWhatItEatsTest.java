package com.devosphere.draugr.ai;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1062 — WHAT THE WORK NEEDS AROUND IT, read off the draft's own account of itself.
 *
 * <p>{@code RuntimeAuthoringService} wrote {@code requires_fire=FALSE} and {@code requires_water=FALSE}
 * into every authored process, and {@code PhysicalItemService} enforces fire only when
 * {@code requires_fire} is true — so the saved false disabled the environmental gate outright. A recipe
 * whose own narration lifts glowing stones out of the coals could be run on bare ground with no fire
 * anywhere.
 *
 * <p>The three drafts in the ticket are the cases here, by their real keys and their real narrations.
 * Pure over the draft, so no database and no Spring context.
 */
class AnAuthoredRecipeCannotSourceWhatItEatsTest {

    private ProcessDraft draft(String key, String keywords, String narration) {
        return new ProcessDraft(key, "PROCESS", keywords, keywords, null,
            List.of(new ProcessDraft.Ingredient("earthworm", 2)), "roasted_earthworm", 1, narration, List.of());
    }

    /** Chronicle 59's own three, each written requires_fire=false and each plainly about heat. */
    @Test void theTicketsOwnDraftsAllWantAFire() {
        assertTrue(RuntimeAuthoringService.theWorkNeedsFire(draft(
            "heat_stones_in_fire", "heat stones in fire",
            "You lift the glowing stones from the coals with a pair of green branches.")),
            "a recipe that lifts glowing stones out of the coals wants a fire");

        assertTrue(RuntimeAuthoringService.theWorkNeedsFire(draft(
            "roast_earthworms_over_fire", "roast earthworms over fire",
            "You thread the worms onto a green twig and hold them over the flame until they crisp.")),
            "roasting over a fire wants a fire");

        assertTrue(RuntimeAuthoringService.theWorkNeedsFire(draft(
            "roast_earthworms_on_stone", "roast earthworms on stone",
            "You lay the worms on the hot stone and let them shrivel and brown.")),
            "roasting on a hot stone wants the heat that made it hot");
    }

    /** And work that is not about heat is left alone, or every authored recipe would want a fire. */
    @Test void coldWorkDoesNotWantAFire() {
        assertFalse(RuntimeAuthoringService.theWorkNeedsFire(draft(
            "twist_nettle_cordage", "twist cordage",
            "You split the stems, scrape the fibre clear and twist it into a cord between your palms.")),
            "twisting cordage is cold work");
        assertFalse(RuntimeAuthoringService.theWorkNeedsFire(draft(
            "knap_flint_scraper", "knap a scraper",
            "You strike flakes from the core until an edge stands proud of the body.")),
            "knapping is cold work — the strike is not a spark");
    }

    /** Water is read the same way, and the words that mean both mean both. */
    @Test void waterIsReadTheSameWay() {
        assertTrue(RuntimeAuthoringService.theWorkNeedsWater(draft(
            "ret_nettle_stems", "ret the stems",
            "You weight the stems under the water and leave them to ret until the fibre lifts free.")),
            "retting is done in water");
        assertTrue(RuntimeAuthoringService.theWorkNeedsWater(draft(
            "boil_bone_glue", "boil glue",
            "You simmer the crushed bone until the liquor thickens.")),
            "a simmer wants water");
        assertTrue(RuntimeAuthoringService.theWorkNeedsFire(draft(
            "boil_bone_glue", "boil glue",
            "You simmer the crushed bone until the liquor thickens.")),
            "and a simmer wants a fire too — a word that means both means both");
        assertFalse(RuntimeAuthoringService.theWorkNeedsWater(draft(
            "knap_flint_scraper", "knap a scraper",
            "You strike flakes from the core until an edge stands proud of the body.")),
            "knapping is dry work");
    }

    /**
     * THE READING IS OF THE DRAFT'S WHOLE ACCOUNT OF ITSELF — key, keywords, subjects and narration — so a
     * recipe cannot slip the gate by keeping the telling word out of one of them.
     */
    @Test void everyPartOfTheDraftIsRead() {
        assertTrue(RuntimeAuthoringService.theWorkNeedsFire(new ProcessDraft(
            "treat_the_worms", "PROCESS", "treat worms", "treat worms", null,
            List.of(new ProcessDraft.Ingredient("earthworm", 2)), "roasted_earthworm", 1,
            "You set them by the embers and turn them once.", List.of())),
            "the narration alone is enough");
        assertTrue(RuntimeAuthoringService.theWorkNeedsFire(new ProcessDraft(
            "smelt_the_bloom", "PROCESS", "work it", "work it", null,
            List.of(new ProcessDraft.Ingredient("bog_iron_ore", 2)), "iron_bloom", 1,
            "You work at it steadily.", List.of())),
            "and so is the process key alone");
    }
}
