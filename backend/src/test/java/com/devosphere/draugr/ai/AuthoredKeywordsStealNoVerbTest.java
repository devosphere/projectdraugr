package com.devosphere.draugr.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * #988 — AN AUTHORED KEYWORD MAY NOT CLAIM A VERB THE GAME ALREADY OWNS.
 *
 * <p>Found through #1012. {@code insertScopedProcess} scopes everything it writes per Chronicle so it cannot
 * collide with canonical data — item keys and the process key all take a {@code _c<8 hex>} suffix. The
 * KEYWORDS were not scoped, and they are the one field the matcher reads against the player's own words.
 *
 * <p>Live: a recipe authored for Chronicle 57 declared a keyword that took the bare request {@code Fish.} and
 * answered it by demanding "bark strips ce830be15". #1012 made the fishing verb safe by name; this makes the
 * next verb safe by rule.
 *
 * <p>The standing suite could never have caught it. {@code noJavaIntentShadowsAnAssemblysOwnKeywords} holds
 * Java intents against ASSEMBLY keywords, and the routing-reachability audit holds the 2,157 CATALOGUED
 * keywords to account — and a row written at runtime by definition did not exist when either ran.
 */
class AuthoredKeywordsStealNoVerbTest {

    private static String kept(String keywords) {
        return RuntimeAuthoringService.keywordsThatStealNoVerb(keywords);
    }

    /** The one that actually happened. */
    @Test void aKeywordMayNotBeTheBareWordFish() {
        assertEquals("ret bark,bark retting", kept("ret bark,fish,bark retting"),
            "the word that took `Fish.` is dropped and the rest of the mechanic stays reachable");
        assertEquals("", kept("fish"), "a draft whose only keyword is a core verb keeps none of it");
    }

    /**
     * DROPPED, NOT REFUSED. The mechanic passed physics and plausibility; the other keywords still reach it.
     * Losing one word is a narrower loss than losing the discovery — and a keyword that would have stolen
     * "eat" was never going to reach this process anyway, only away from another.
     */
    @Test void theRestOfTheMechanicSurvives() {
        assertEquals("knap a scraper,scrape the hide", kept("knap a scraper,cut,scrape the hide,make"),
            "two core verbs out, two real keywords in");
    }

    /** The verbs a person says when they mean the act and nothing else. */
    @Test void everyWholeSentenceVerbIsHeld() {
        for (String verb : new String[]{"fish", "hunt", "eat", "drink", "sleep", "rest", "listen",
                                        "build", "make", "craft", "gather", "dig", "cook", "boil",
                                        "drop", "wear", "store", "travel", "read", "mend"})
            assertEquals("", kept(verb), () -> "\"" + verb + "\" is the game's own verb");
    }

    /**
     * AND A REAL KEYWORD IS NOT TOUCHED. Multi-word phrases are how an authored mechanic should name itself,
     * and a word that merely CONTAINS a verb is not that verb — this matches whole keywords only.
     */
    @Test void genuineKeywordsPassThrough() {
        assertEquals("ret bark,bark retting,strip the inner bark",
            kept("ret bark,bark retting,strip the inner bark"));
        assertEquals("fishing line", kept("fishing line"), "\"fishing line\" is a thing, not the verb");
        assertEquals("eating knife", kept("eating knife"), "and an eating knife is a knife");
        assertEquals("makeshift awl", kept("makeshift awl"), "\"make\" inside \"makeshift\" is not the verb");
    }

    /** Spacing and case are the Architect's, not the player's, so neither may decide the outcome. */
    @Test void spacingAndCaseDoNotSmuggleAVerbThrough() {
        assertEquals("", kept("  FISH  "));
        assertEquals("ret bark", kept("ret bark, Eat ,  "));
    }

    /**
     * Nothing in, nothing out — a draft may legitimately carry no keywords at all, and a blank one is handed
     * back exactly as it came rather than normalised. There is nothing to filter, so the gate does not touch
     * it; the column is nullable and the matcher reads an empty keyword list as no keywords either way.
     */
    @Test void nothingIsNotAProblem() {
        assertNull(kept(null));
        assertEquals("   ", kept("   "), "blank in, blank out: the gate filters, it does not tidy");
    }
}
