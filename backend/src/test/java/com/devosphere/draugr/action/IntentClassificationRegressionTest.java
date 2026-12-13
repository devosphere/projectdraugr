package com.devosphere.draugr.action;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Regression cover for intent classification, driven by defects found in live E2E.
 *
 * <p>Classification is a pure text function, so it is reachable by reflection without
 * a database or a Spring context. Every case here failed once against a running
 * stack; each is kept so it cannot fail silently again.
 */
class IntentClassificationRegressionTest {

    /**
     * A TRAP THAT COULD BE SET IS NOT A TRAP THAT IS SET (#1160). A look that speaks of a trap only as one that could
     * be set is a reading of the water (or of the ground, on dry land), and an inspection of water for fish is that
     * reading too, never fishing. The trap that stands, the #37 question, the weir looks and the owner's bare
     * "look for fish" are all left where they were.
     */
    /**
     * #1169: a sleeping place is a place, not an order to sleep. Chronicle 60 asked to line its sleeping place with
     * hides and slept eight hours instead, and the fire ran out under it. Work on the bed is making the bed; a
     * sentence that opens with sleep or rest is still that.
     */
    @Test
    void workOnASleepingPlaceIsNotASleep() throws Exception {
        for (String s : new String[]{
                "Use the fox pelts and animal hide to line my sleeping place inside the debris hut, keeping the fur between my body and the cold ground.",
                "insulate my sleeping place with hides",
                "prepare my sleeping place",
                "pad the sleeping spot with grass",
                "line my bed with the fox pelts",
                "mend my bedroll"})
            assertEquals("MAKE_BED", classify(s), s);
        for (String s : new String[]{"sleep in my sleeping place", "go to sleep", "sleep for 2 hours",
                "lie down in my sleeping place", "bed down for the night"})
            assertEquals("SLEEP", classify(s), s);
        assertEquals("REST", classify("rest in my sleeping place"));
        assertEquals("TEND_ANIMAL", classify("lay fresh bedding for the goats"), "animal litter is not my bed");
        assertEquals("TILL_GROUND", classify("prepare the bed"), "a garden bed is still tillage");
    }

    @Test
    void aTrapThatCouldBeSetIsNotATrapThatIsSet() throws Exception {
        for (String p : new String[]{
                "inspect the spring outflow for fish and a shallow flowing channel where a fish trap could be set",
                "inspect the spring outflow for fish",
                "examine the stream for a good place to set a fish trap",
                "look at the channel to see if a fish trap would work here",
                "is this a good place for a fish trap",
                "survey the stream for a fish trap site"})
            assertEquals("JUDGE_FISHING_WATER", classify(p), p);
        assertEquals("OBSERVE", classify("search the bank for a spot where a snare could go"), "dry ground, a snare: the ground is read");
        assertEquals("OBSERVE", classify("find a good spot to set a snare"));
        for (String[] kept : new String[][]{
                {"check the fish trap", "CHECK_TRAP"}, {"check my crayfish trap", "CHECK_TRAP"}, {"inspect my snare", "CHECK_TRAP"},
                {"look at the deadfall I set", "CHECK_TRAP"}, {"is the snare still set", "CHECK_TRAP"},
                {"where should I set a snare", "CHECK_TRAP"}, {"how many traps have I set", "CHECK_TRAP"},
                {"look for fish in the weir", "CHECK_TRAP"}, {"set a fish trap in the channel", "SET_TRAP"},
                {"look for fish", "FISH"}, {"fish the river", "FISH"}, {"examine the stream", "EXAMINE"}, {"examine the fish", "EXAMINE"}})
            assertEquals(kept[1], classify(kept[0]), kept[0]);
    }

    /** No material process matches — the ordinary case for the intent phrases below. */
    private String classify(String text) throws Exception { return classify(text, false); }

    /**
     * classify(String) is private and pure over text plus two collaborator answers, both stubbed here.
     *
     * <p>It asks {@link com.devosphere.draugr.item.PhysicalItemService#actionMatchesProcess} whether the text is
     * really a material process, so it can yield ambiguous noun-driven intents (FISH, MARK-by-carving) to the
     * two-axis matcher; the routing itself is covered by ProcessRoutingTest and live E2E.
     *
     * <p>And since V305 it asks {@code namesADugMineral} whether the text names a mineral that must be broken out
     * of the rock, which replaced the hand-written literal list the GATHER_MINERAL rule used to carry. That one is
     * answered here from a two-entry fake catalogue rather than from a database, which is enough to assert both
     * directions of the rule: the classifier's job is to act on the answer, not to produce it.
     */
    private String classify(String text, boolean processMatches) throws Exception {
        Method m = ChronicleActionService.class.getDeclaredMethod("classify", String.class);
        m.setAccessible(true);
        com.devosphere.draugr.item.PhysicalItemService items =
            new com.devosphere.draugr.item.PhysicalItemService(null, null, null) {
                @Override public boolean actionMatchesProcess(String t) { return processMatches; }
                // THE CATALOGUE RESOLVER, faked the same way and for the same reason (V442). The work-in-hand
                // rule borrows "how long until" only when the sentence names a thing, which is what tells a
                // hide becoming leather from the sun going down. Four names are enough to assert both ways.
                @Override public String[] itemNamedIn(String t) {
                    String v = t == null ? "" : " " + t.toLowerCase(java.util.Locale.ROOT) + " ";
                    for (String name : new String[]{"hide", "leather", "basket", "meat"})
                        if (v.contains(" " + name + " ")) return new String[]{name, name};
                    return null;
                }
                @Override public boolean namesADugMineral(String t) {
                    String v = t == null ? "" : t.toLowerCase(java.util.Locale.ROOT);
                    return v.contains("fire clay") || v.contains("limestone");
                }
                /**
                 * WHAT IS IN THE PACK, faked the same way, so the real reading runs (#37/#99). Only the
                 * carried list is stubbed here — anAttackNaming itself is the production matcher, verb-strip
                 * and all, which is the point: these cases hold the shipped reader to account rather than a
                 * copy of its reasoning.
                 *
                 * <p>A HUNTER'S KIT, and deliberately NO AXE. The catalogue marks every axe as a working tool
                 * as well as a weapon, so an axe is excluded from this list by the real query for the same
                 * reason — `swing the axe at the tree` must stay felling.
                 */
                @Override protected java.util.List<String[]> weaponsCarriedForNaming() {
                    return java.util.List.of(
                        new String[]{"Hunting bow", "hunting_bow"}, new String[]{"Hunting arrow", "hunting_arrow"},
                        new String[]{"Primitive spear", "primitive_spear"}, new String[]{"Javelin", "javelin"},
                        new String[]{"Stone club", "stone_club"}, new String[]{"Sling", "sling"},
                        new String[]{"Sling stone", "sling_stone"});
                }
                @Override public boolean namesAKeptAnimal(String t) {
                    String v = t == null ? "" : t.toLowerCase(java.util.Locale.ROOT);
                    // The fake catalogue now carries the HEAD NOUNS too (#106). Tending, grooming and feeding
                    // used to hold three separate literal species lists in the classifier; they share one
                    // vocabulary now, and the species half of it is the catalogue's. So a fake that knows only
                    // yak, musk ox and llama would make "tend the sick goat" unclassifiable here while it works
                    // perfectly in play — the species are mountain_goat and bighorn_sheep, and the real method
                    // matches their last word. These are those words.
                    for (String beast : new String[]{"yak", "musk ox", "llama", "goat", "sheep", "horse",
                                                     "buffalo", "fowl", "deer", "duck", "goose", "reindeer",
                                                     "donkey", "elk", "aurochs", "turkey", "pigeon"})
                        if (com.devosphere.draugr.narration.Words.word(v, beast) || v.contains(beast)) return true;
                    return com.devosphere.draugr.narration.Words.word(v, "ox")
                        || com.devosphere.draugr.narration.Words.word(v, "oxen");
                }
                /**
                 * ONE OX IS KEPT (#37/#99). This stub returned false flat, on the grounds that a test with no
                 * world keeps nothing - which was true until a keeper could kill their own beast, and now makes
                 * every slaughter sentence unroutable here while it works in play.
                 *
                 * <p>An ox and nothing else, so both directions are asserted: the sentences a keeper says about
                 * their own animal reach the act, and {@code kill the wolf} - which the hunt's gate names - does
                 * not. The real method asks the same question of {@code wildlife_bond}.
                 */
                @Override public boolean keepsSuchABeast(String t) {
                    String v = t == null ? "" : t.toLowerCase(java.util.Locale.ROOT);
                    return com.devosphere.draugr.narration.Words.word(v, "ox")
                        || com.devosphere.draugr.narration.Words.word(v, "oxen");
                }
                /** And so there is a flock for the sentences that name no species, like `cull the herd`. */
                @Override public boolean keepsAnyStock() { return true; }
                /**
                 * What the Chronicle is carrying, as a fake pack rather than a database (#37). The real method
                 * asks the recursive containment walk for every item in reach and matches its key and head noun;
                 * this stands in for it with the arrival kit plus a knife, which is enough to assert both
                 * directions of the gear-condition rule — a shoe IS carried, a millstone is not.
                 */
                @Override public boolean namesSomethingYouCarry(String t) {
                    String v = t == null ? "" : t.toLowerCase(java.util.Locale.ROOT);
                    // These are the head nouns of what a Chronicle ACTUALLY arrives with plus a knife, read off
                    // a live world: arrival_left_shoe, arrival_right_shoe, arrival_shirt, arrival_trousers,
                    // chert_knife. Deliberately NOT a generous list — a stub more forgiving than the world makes
                    // the test pass on phrasings that fail in play, which is how "check my boots" nearly shipped
                    // as covered when the game has no boots to check.
                    for (String carried : new String[]{"shoe", "shirt", "trousers", "knife"})
                        if (com.devosphere.draugr.narration.Words.word(v, carried)
                            || com.devosphere.draugr.narration.Words.word(v, carried + "s")) return true;
                    return false;
                }
                /**
                 * THE CATALOGUE'S ADVERTISED PHRASES, faked the same way and for the same reason (#37).
                 *
                 * <p>Without this the real method reaches a null {@code jdbc}, catches the NPE and answers
                 * false for everything — so the guard at the top of {@code classify} would be inert here and
                 * these cases would assert nothing while the rule worked in play. That silence is the whole
                 * hazard: a stub more forgiving OR more ignorant than the world makes a test meaningless.
                 *
                 * <p>Already normalised, because the real query normalises in SQL. Ten phrases taken off a live
                 * catalogue, each one a keyword of the recipe it belongs to, and deliberately including the
                 * four BARE VERBS — they really are catalogue keywords, and the only thing that keeps them on
                 * their Java intents is the second half of the guard, which this list cannot fake away.
                 */
                @Override protected java.util.List<String> everyRecipeName() {
                    return java.util.List.of(
                        "slake the quicklime", "drop spindle", "ox yoke", "water dipper", "fix a meal",
                        "make a tracking marker bundle", "covered basket", "recover the iron", "hone stone",
                        "take the flesh off", "fix", "dress", "carve", "reinforce");
                }
            };
        // THE SPECIES REGISTRY, faked the same way and for the same reason as the item catalogue above (#99).
        // The hunting gate used to carry eleven animal literals — deer, boar, wolf, hare, rabbit, fox, elk,
        // aurochs, bear, goat, bird — against a catalogue of about a hundred and ninety species. It asks the
        // registry now, so a collaborator that knew nothing would leave every hunting sentence here
        // unclassifiable while it works perfectly in play.
        //
        // These names are enough to assert BOTH directions, which is the only reason to fake it rather than
        // stub it true: a handful of ordinary animals the gate must now admit, and nothing else — so a
        // MONSTRUM head noun like "pack", "cluster" or "swarm" still fails, which is what keeps "throw the
        // pack down" from being read as a hunt.
        com.devosphere.draugr.ecology.WildlifeEncounterService wildlife =
            new com.devosphere.draugr.ecology.WildlifeEncounterService(null, null, null, null) {
                // The butchering gate asks a narrower question than the hunt does, so the fake answers it
                // separately: same animals, minus the trout. A fish is not butchered - it is gutted and
                // filleted, and fillet_fish owns those verbs - so AQUATIC is excluded in play by the
                // registry's own movement_class. Keeping trout in one list and out of the other is what
                // lets `butcher the trout` be asserted as NOT a butchering.
                @Override public boolean namesButcherableQuarry(String t) {
                    String v = t == null ? "" : " " + t.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim() + " ";
                    for (String beast : new String[]{"badger lizard", "lizard", "hedgehog", "pheasant", "partridge",
                                                     "squirrel", "lynx", "beaver", "otter", "duck", "ox"})
                        if (v.contains(" " + beast + " ") || v.contains(" " + beast + "s ")
                            || v.contains(" " + com.devosphere.draugr.item.PhysicalItemService.pluralOf(beast) + " ")) return true;
                    return false;
                }
                @Override public boolean namesWildQuarry(String t) {
                    String v = t == null ? "" : " " + t.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim() + " ";
                    for (String beast : new String[]{"badger lizard", "lizard", "hedgehog", "pheasant", "partridge",
                                                     "squirrel", "lynx", "beaver", "otter", "duck", "trout"})
                        if (v.contains(" " + beast + " ") || v.contains(" " + beast + "s ")) return true;
                    return false;
                }
            };
        ChronicleActionService svc = new ChronicleActionService(null, null, null, null, items, null, null, null, null, wildlife, null, null, null, new com.devosphere.draugr.narration.ActionInputClassifier(), null, null, null, new com.devosphere.draugr.narration.NarrationEngine(), (com.devosphere.draugr.ai.RuntimeAuthoringService) null, (ExaminationService) null, (com.devosphere.draugr.chronicle.ToxinService) null, (com.devosphere.draugr.people.ContactService) null, (com.devosphere.draugr.people.TradeService) null, (com.devosphere.draugr.people.ConductService) null, (com.devosphere.draugr.people.AgreementService) null, (com.devosphere.draugr.people.CompanionService) null, (com.devosphere.draugr.people.AudienceService) null, (com.devosphere.draugr.people.MembershipService) null, (com.devosphere.draugr.people.ClaimService) null, (com.devosphere.draugr.ai.IntentReader) null);
        return ((Enum<?>) m.invoke(svc, text)).name();
    }

    /**
     * #77 V329: the three water structures are built through the assembly matcher, which only runs when no Java
     * intent claims the phrase first. "water" would be taken by FILTER_WATER/COLLECT_WATER, "a bed" by MAKE_BED.
     */
    @Test void waterStructureBuildPhrasesReachTheAssemblyMatcher() throws Exception {
        for (String phrase : new String[]{
                "build a settling basin", "dig a settling basin", "work on the settling basin",
                "build a sand filter bed", "dig a sand filter bed", "lay a sand filter bed", "work on the sand filter bed",
                "build a spring box", "wall the spring head", "protect the spring head", "cover the spring head", "work on the spring box"}) {
            assertEquals("UNKNOWN", classify(phrase), phrase);
        }
    }

    // --- V57 alignment: a large batch of material processes exposed the intent
    // --- classifier's naive substring matching. "salt the fish" is not fishing,
    // --- "carve a spoon" is not marking, "meat" is not "eat", "knap" is not "nap".
    /**
     * #106/#108 tending a sick beast. "tend" already belonged to WEED_CROP and "treat" to TREAT_WOUND, so this
     * rule needs BOTH a tending verb and an animal — and the danger is not that it fails to match, it is that it
     * quietly steals the two phrases that were already spoken for. Both directions asserted.
     */
    /**
     * #37/#165 watering a crop and driving birds off it. Both were UNKNOWN in act nine — a camp in its second
     * week, where a farmer spends most of the season on exactly these two things.
     *
     * <p>The danger is not that they fail to match. FEED_ANIMAL has claimed "water the" since #100, and it claims
     * it together with an animal noun; the crop rule claims it together with a crop noun. Both directions are
     * asserted, because a rule widened to catch one phrase reliably steals another.
     */
    @Test void wateringACropDoesNotStealWateringTheStock() throws Exception {
        assertEquals("WATER_CROP", classify("water the seedlings"));
        assertEquals("WATER_CROP", classify("water the crop"));
        assertEquals("WATER_CROP", classify("water the plot"));
        assertEquals("WATER_CROP", classify("water the rows"));
        assertEquals("WATER_CROP", classify("irrigate the field"));
        assertEquals("WATER_CROP", classify("carry water to the barley"));
        // The ones it must not take. Watering stock went to FEED_ANIMAL from #100 until #106 — and FEED_ANIMAL
        // shakes out a bundle of dry grass and reports on HUNGER, so "water the animals" was answered "none of
        // your draft beasts is hungry": appetite, in reply to thirst. It could not water anything. draft_thirst
        // is simulated, falls on wet ground and at a watering station, and nothing could ask after it, so these
        // are CHECK_STOCK now, which reports the thirst and names what relieves it. The point of the test is
        // unchanged: the crop rule must not take a sentence about animals, and it does not.
        assertEquals("CHECK_STOCK", classify("water the animals"));
        assertEquals("CHECK_STOCK", classify("water the beasts"));
        assertEquals("CHECK_STOCK", classify("water the stock"));
        assertEquals("CHECK_STOCK", classify("water the herd"));
        // And feeding is still feeding, which is the half CHECK_STOCK must not take.
        assertEquals("FEED_ANIMAL", classify("feed the animals"));
        assertEquals("FEED_ANIMAL", classify("feed the beasts"));
        // Nor the water a person handles for themselves.
        assertEquals("COLLECT_WATER", classify("collect water"));
        assertEquals("BOIL_WATER", classify("boil some water"));
        assertEquals("WEED_CROP", classify("tend the crop"));
    }

    /** #37/#165 the birds. The harvest prose has always blamed them for a stand cut late; this is the answer to
     *  it, and it must not take the wildlife a Chronicle drives off for other reasons. */
    @Test void drivingBirdsOffACropIsNotDrivingOffWildlife() throws Exception {
        assertEquals("SCARE_BIRDS", classify("scare the birds off the crop"));
        assertEquals("SCARE_BIRDS", classify("chase the crows off the field"));
        assertEquals("SCARE_BIRDS", classify("keep the rooks off the grain"));
        assertEquals("SCARE_BIRDS", classify("shoo the sparrows off the seedlings"));
        // Not a crop, so not this: a bird driven off elsewhere is somebody else's rule or nobody's.
        assertNotEquals("SCARE_BIRDS", classify("scare the wolf off"));
        assertNotEquals("SCARE_BIRDS", classify("hunt the birds"));
    }
    @Test void tendingAnAnimalDoesNotStealTendingACropOrTreatingAWound() throws Exception {
        assertEquals("TEND_ANIMAL", classify("tend the sick goat"));
        assertEquals("TEND_ANIMAL", classify("treat the sick animal"));
        assertEquals("TEND_ANIMAL", classify("dose the horse"));
        assertEquals("TEND_ANIMAL", classify("nurse the beast through it"));
        // The two it must not take.
        assertEquals("WEED_CROP", classify("tend the crop"));
        assertEquals("WEED_CROP", classify("tend the row"));
        // Wound care is routed only from classifyLegacy. Its verbs were bind/bandage/dress, so "treat the wound"
        // and "clean the wound" reached nothing at all — recorded here as UNKNOWN until #37 act four found a
        // Chronicle bleeding and unable to say so in the plainest words for it. The verbs now include
        // clean/tend/treat/see to/wash, and the assertion that matters is unchanged: TEND_ANIMAL must still not
        // swallow any of them, because a wound is not a beast.
        assertEquals("TREAT_WOUND", classify("bind the wound"));
        assertEquals("TREAT_WOUND", classify("treat the wound"));
        assertEquals("TREAT_WOUND", classify("clean the wound"));
        assertEquals("TREAT_WOUND", classify("tend my wound"));
        assertEquals("TREAT_WOUND", classify("see to the gash"));
        // And a tending verb with nothing to tend is not an animal action.
        assertEquals("MAINTAIN_CAMP", classify("tidy the camp"));
    }

    /**
     * #108 V331: an offal pit is dug through the assembly matcher. HARVEST_CARCASS takes a butchering verb with
     * "carcass", and BUILD_LATRINE takes "refuse pit"/"waste pit" — the pit's phrases carry neither, and butchering
     * a carcass must stay butchering.
     */
    @Test void anOffalPitIsDugNotButchered() throws Exception {
        for (String phrase : new String[]{"dig an offal pit", "dig a carcass pit", "carcass disposal site", "work on the offal pit"})
            assertEquals("UNKNOWN", classify(phrase), phrase);
        assertEquals("HARVEST_CARCASS", classify("butcher the carcass"));
        assertEquals("BUILD_LATRINE", classify("dig a refuse pit"));
    }

    /**
     * #108 V330: a salt lick is built through the assembly matcher. "salt" with a gathering verb is GATHER_MINERAL's,
     * so none of its build phrases may carry one — and the other half, gathering rock salt, must stay a gather.
     */
    @Test void aSaltLickIsBuiltNotGathered() throws Exception {
        for (String phrase : new String[]{"set out a salt lick", "build a salt lick", "raise a salt lick", "work on the salt lick"})
            assertEquals("UNKNOWN", classify(phrase), phrase);
        assertEquals("GATHER_MINERAL", classify("gather rock salt"));
    }

    /**
     * #77 V332: #77's compost_pit reaches the existing compost bay through the assembly matcher, so its phrases must
     * not be taken by TILL_GROUND ("work the ground") or BUILD_LATRINE ("refuse pit") on the way.
     */
    @Test void aCompostPitReachesTheCompostBay() throws Exception {
        for (String phrase : new String[]{"dig a compost pit", "build a compost pit", "build a compost bay", "dig a manure pit"})
            assertEquals("UNKNOWN", classify(phrase), phrase);
    }

    /**
     * #77 V333: a fen causeway is built through the assembly matcher. The word this structure most naturally wants
     * — "trackway" — is unusable, because TRACK takes any phrase containing "track" and would send a builder off
     * reading the ground for spoor; "trail" goes the same way to MARK. The phrases that survive that must also stay
     * clear of TRAVEL's "walk to" and of REPAIR_STRUCTURE, which takes a repair verb with "bridge". And the other
     * halves must be unharmed: tracking is still tracking, and repairing a bridge is still a repair.
     */
    @Test void aCausewayIsBuiltNotTracked() throws Exception {
        // Every keyword the assembly declares, replayed bare as well as in a sentence: the integration guard
        // (noJavaIntentShadowsAnAssemblysOwnKeywords) replays all of them, and it needs Docker and fifty minutes.
        for (String phrase : new String[]{"build a causeway", "lay a causeway", "raise a causeway", "fen causeway",
                                          "marsh causeway", "bog causeway", "causeway", "plank way", "plank road",
                                          "log road", "corduroy road", "corduroy way", "boardwalk",
                                          "work on the causeway", "build a fen causeway", "build a boardwalk"})
            assertEquals("UNKNOWN", classify(phrase), phrase);
        assertEquals("TRACK", classify("follow the trail"));
    }

    /**
     * #77 V336: a laid path is built through the assembly matcher. Every keyword it declares is replayed here, bare
     * and in a sentence, because the integration guard that replays all of them needs Docker and fifty minutes. The
     * words this structure cannot have are the same ones the causeway could not: "track" is TRACK's and "trail" is
     * MARK's. The intents whose vocabulary it brushes against must be unharmed.
     */
    @Test void aLaidPathIsBuiltNotTracked() throws Exception {
        for (String phrase : new String[]{"lay a path", "build a path", "make a path", "stone path", "gravel path",
                                          "paved way", "paved path", "flagged path", "lay a road", "build a road",
                                          "stone road", "work on the path", "build a stone path"})
            assertEquals("UNKNOWN", classify(phrase), phrase);
        assertEquals("TRACK", classify("read the ground for tracks"));
        assertEquals("MARK", classify("leave a marker"));
    }

    /**
     * #77 V338: a bee skep is raised through the assembly matcher. RAID_HIVE takes a taking verb — raid, rob,
     * harvest, smoke, take, collect, gather — beside hive/nest/honey/beeswax, so none of the skep's phrases may
     * carry one, and "weave" is avoided so CRAFT_BASKET cannot reach for a thing made of coiled straw. Robbing a
     * hive must stay robbing a hive.
     */
    @Test void aBeeSkepIsRaisedNotRobbed() throws Exception {
        for (String phrase : new String[]{"build a bee skep", "make a bee skep", "raise a bee skep", "set up a bee skep",
                                          "build a skep", "make a skep", "raise a skep", "bee skep", "skep",
                                          "straw hive", "work on the skep"})
            assertEquals("UNKNOWN", classify(phrase), phrase);
        assertEquals("RAID_HIVE", classify("raid the hive"));
        assertEquals("RAID_HIVE", classify("take the honey"));
    }

    /**
     * #77 V340: a hide frame is built through the assembly matcher. "rack" would go to CRAFT_SHELF; the natural
     * name — a fleshing frame — carries a word the fleshing process answers to; and the other natural name, a
     * stretching frame, went to STRETCH, which this test caught when it was written. Every keyword is replayed here,
     * and a stretch must stay a stretch.
     */
    @Test void aHideFrameIsBuiltNotWorkedOrStretched() throws Exception {
        for (String phrase : new String[]{"build a hide frame", "make a hide frame", "raise a hide frame",
                                          "set up a hide frame", "hide frame", "lash a hide frame",
                                          "work on the hide frame"})
            assertEquals("UNKNOWN", classify(phrase), phrase);
        assertEquals("STRETCH", classify("stretch my back"));
    }

    @Test void processActionsAreNotStolenByGreedyIntents() throws Exception {
        // When the two-axis matcher claims the text, the ambiguous intent must yield,
        // so the dispatch falls through to PROCESS_MATERIAL (classify returns UNKNOWN).
        assertEquals("UNKNOWN", classify("salt the fish for winter", true));
        assertEquals("UNKNOWN", classify("gut the fish", true));
        assertEquals("UNKNOWN", classify("weave a fish trap", true));
        assertEquals("UNKNOWN", classify("carve a wooden spoon", true));
        // Genuine fishing and marking still classify when no process matches.
        assertEquals("FISH", classify("fish the stream with a spear", false));
        assertEquals("MARK", classify("carve a blaze into the tree", false));
    }

    /**
     * #160/V305: the GATHER_MINERAL rule asks the catalogue instead of a hand-written list of mineral names.
     *
     * <p>The list was a copy of part of mineral_definition, and a copy goes stale the moment a mineral is added:
     * fire clay would have been catalogued, placed in the ground, and dug by nobody, and limestone — never in the
     * list at all — has been undiggable by name for as long as it has existed. What matters more than either fix
     * is the direction it must NOT go: the catalogue also holds Field stone and Surface clay, and if the rule
     * asked about every mineral it would take "gather field stone" from GATHER_STONE and "dig clay" from
     * GATHER_CLAY. It asks only about minerals with a tool_required, which those two do not have. Both
     * directions asserted, because only one of them is the regression.
     */
    @Test void aMineralNamedInTheCatalogueIsDugWithoutStealingStoneOrClay() throws Exception {
        assertEquals("GATHER_MINERAL", classify("dig for fire clay"));
        assertEquals("GATHER_MINERAL", classify("prospect for limestone"));
        assertEquals("GATHER_MINERAL", classify("gather fire clay from the bank"));
        // The two the narrowing protects: both are minerals in the same table, and both must keep their intents.
        assertEquals("GATHER_CLAY", classify("gather clay"));
        assertEquals("GATHER_CLAY", classify("dig clay from the bank"));
        assertEquals("GATHER_STONE", classify("gather field stone"));
        // A gather verb is still required. Calcining limestone is material work, not prospecting.
        assertEquals("UNKNOWN", classify("burn the limestone into lime", true));
    }

    /**
     * "look around" is a survey and "read the ground" is tracking, and a test that wants the first must not ask
     * for the second. MineralProvinceIntegrationTest asked for "look around and read the ground" and got back
     * droppings and a reindeer — it was asserting against tracking prose while believing it was reading a survey,
     * and it PASSED the negative half for entirely the wrong reason. Both phrasings pinned here so the mistake
     * is visible at the cheapest level rather than after a fifty-minute suite.
     */
    @Test void lookingAroundSurveysAndReadingTheGroundTracks() throws Exception {
        assertEquals("OBSERVE", classify("look around"));
        assertEquals("OBSERVE", classify("look around and take in the place"));
        assertEquals("TRACK", classify("read the ground for sign"));
    }

    /** #133 ground scavenge: a pointed forest-floor search yields material (FORAGE_GROUND); a bare look-around
     *  still just perceives (SEARCH); attached-bark stripping stays the tool path (STRIP_BARK), loose bark forages. */
    @Test void groundScavengeClassifies() throws Exception {
        assertEquals("FORAGE_GROUND", classify("search the forest floor for twigs"));
        assertEquals("FORAGE_GROUND", classify("look for tinder"));
        assertEquals("FORAGE_GROUND", classify("collect loose feathers from the ground"));
        assertEquals("FORAGE_GROUND", classify("gather driftwood from the shore"));
        assertEquals("FORAGE_GROUND", classify("comb under a log for kindling"));
        assertEquals("FORAGE_GROUND", classify("collect loose bark"));
        // Scavenged bone/antler without a kill (#133).
        assertEquals("FORAGE_GROUND", classify("search the ground for a shed antler"));
        assertEquals("FORAGE_GROUND", classify("collect gnawed bone from under the bushes"));
        // attached bark still needs a tool; a bare search of a place still just looks; butchering a kill is not foraging.
        assertEquals("STRIP_BARK", classify("strip bark from the birch"));
        assertEquals("SEARCH", classify("search the ruins for anything useful"));
        assertEquals("HARVEST_CARCASS", classify("butcher the carcass for bone and hide"));
    }

    /** Substring accidents that pre-date V57 but its vocabulary made reachable. */
    @Test void wholeWordIntentsIgnoreSubstrings() throws Exception {
        // "meat" contains "eat"; "feathers" contains "eat"; "knap" contains "nap".
        assertEquals("UNKNOWN", classify("salt the meat down", false));
        assertEquals("UNKNOWN", classify("fletch the arrows with feathers", false));
        assertEquals("UNKNOWN", classify("knap stone arrowheads", false));
        // The real words still classify.
        assertEquals("EAT", classify("eat the ripe berries", false));
        assertEquals("SLEEP", classify("take a nap by the fire", false));
    }

    /**
     * The #61 staged shelters route through the assembly engine, which is reached only when
     * classify() yields UNKNOWN. Two natural build phrases used to be stolen by greedy intents —
     * "fishing landing" by FISH and "sleeping platform" by SLEEP — so those are now guarded, while
     * genuine fishing and sleeping still classify.
     */
    @Test void stagedShelterPhrasesReachTheAssemblyEngine() throws Exception {
        assertEquals("UNKNOWN", classify("build a fishing landing", false));
        assertEquals("UNKNOWN", classify("build a landing stage", false));
        assertEquals("UNKNOWN", classify("build a raised sleeping platform", false));
        assertEquals("UNKNOWN", classify("build a wattle and daub hut", false));
        assertEquals("UNKNOWN", classify("build an earth sheltered hut", false));
        assertEquals("UNKNOWN", classify("build a wood store", false));
        assertEquals("UNKNOWN", classify("build a footbridge", false));
        assertEquals("UNKNOWN", classify("build a clay lined hearth", false));
        // The real verbs still classify.
        assertEquals("FISH", classify("fish the river with a line", false));
        assertEquals("SLEEP", classify("sleep for a few hours", false));
    }

    /**
     * #108's shade shelter, and the keyword it is not allowed to claim.
     *
     * <p>V303 first gave the assembly "build a sun shade", and a Java intent runs before the assembly matcher:
     * {@code coverKindOf} has answered to sunshade / sun shade / sun awning / awning / shade overhead since #195,
     * so the phrase went to PLACE_COVER and a keeper asking for a shade shelter would have got a cloth propped
     * over themselves. That is the BUILD_PEN trap of V284 wearing another face, and the integration guard caught
     * it in CI.
     *
     * <p>The two are genuinely different and both are kept: the #195 cover is a person's own shade, thrown up by
     * hand and gone again; the assembly is a posted, thatched structure that stock stand under. So the phrasing
     * was taken off the assembly rather than taken off the cover — and it is asserted here, at the cheapest level
     * that can see it, because this test needs no database and runs in a tenth of a second.
     */
    @Test void theShadeShelterReachesTheAssemblyEngineWithoutTakingTheBareHandSunshade() throws Exception {
        assertEquals("UNKNOWN", classify("build a shade shelter", false));
        assertEquals("UNKNOWN", classify("raise a shade shelter", false));
        assertEquals("UNKNOWN", classify("build a shade screen", false));
        assertEquals("UNKNOWN", classify("build a shade roof", false));
        // And the cover #195 already had keeps every word it answered to.
        assertEquals("PLACE_COVER", classify("rig a sun shade", false));
        assertEquals("PLACE_COVER", classify("put up a sunshade", false));
        assertEquals("PLACE_COVER", classify("set up an awning", false));
    }

    /**
     * #71 camp upkeep: make_bed and maintain_camp classify, without stealing "bed down" (sleep) or the
     * raised-platform assembly phrase; and the cooking-verb aliases reach COOK_MEAT when flesh is named.
     */
    @Test void campUpkeepAndCookingAliasesClassify() throws Exception {
        assertEquals("MAKE_BED", classify("make a bed of dry grass", false));
        assertEquals("MAKE_BED", classify("prepare bedding for the night", false));
        assertEquals("MAKE_BED", classify("lay a bed of reeds", false));
        assertEquals("MAINTAIN_CAMP", classify("tidy the camp", false));
        assertEquals("MAINTAIN_CAMP", classify("arrange the campsite", false));
        assertEquals("MAINTAIN_CAMP", classify("protect the camp supplies", false));
        // #195 bare-hand cover: a windbreak is placed, distinct from camp upkeep and bedding.
        assertEquals("PLACE_WINDBREAK", classify("make a windbreak", false));
        assertEquals("PLACE_WINDBREAK", classify("raise a brush screen against the wind", false));
        // "bed down for the night" is sleeping, and the raised platform is an assembly, not a bed.
        assertEquals("SLEEP", classify("bed down for the night", false));
        assertEquals("UNKNOWN", classify("build a raised sleeping platform", false));
        // Cooking verbs reach COOK_MEAT when flesh is named.
        assertEquals("COOK_MEAT", classify("grill the meat over the fire", false));
        assertEquals("COOK_MEAT", classify("stew the game in a pot", false));
        assertEquals("COOK_MEAT", classify("bake the meat in the coals", false));
    }

    /**
     * #70 structure repair/maintain routes on structure nouns (a construction, not a carried tool), while item
     * repair (#69) and the lean-to's own repair path keep what is theirs.
     */
    @Test void structureRepairClassifiesApartFromItemRepair() throws Exception {
        assertEquals("REPAIR_STRUCTURE", classify("mend the fence", false));
        assertEquals("REPAIR_STRUCTURE", classify("weatherproof the hut", false));
        assertEquals("REPAIR_STRUCTURE", classify("patch the roof thatch", false));
        assertEquals("REPAIR_STRUCTURE", classify("shore up the bridge", false));
        // Carried gear still goes to item repair; the lean-to keeps its own repair path.
        assertEquals("REPAIR_ITEM", classify("repair my stone knife", false));
        assertEquals("REPAIR_ITEM", classify("mend the fishing net", false));
        assertEquals("REPAIR_LEAN_TO", classify("repair the lean-to", false));
    }

    /** A named specific basket yields to its process; the generic basket does not. */
    @Test void specificBasketsYieldToTheProcess() throws Exception {
        assertEquals("UNKNOWN", classify("weave a burden basket", false));
        assertEquals("CRAFT_BASKET", classify("weave a basket", false));
    }

    /** Inspect/rework (M3b) claim their patterns before the generic OBSERVE catch. */
    @Test void inspectAndReworkClassify() throws Exception {
        assertEquals("INSPECT", classify("inspect the quality of my materials", false));
        assertEquals("INSPECT", classify("check the bow for flaws", false));
        assertEquals("REWORK", classify("rework the bow", false));
        assertEquals("REWORK", classify("redo the flawed step", false));
        // "inspect" with no quality/assembly context is still plain looking.
        assertEquals("OBSERVE", classify("inspect the clearing", false));
    }

    /**
     * The examination verbs (#25): ANALYZE and INVESTIGATE own their words and carry the two new
     * masteries (insight, knowledge); EXAMINE claims a focused inspect of one pointed-at object.
     */
    @Test void examinationVerbsClassify() throws Exception {
        assertEquals("ANALYZE", classify("analyze the strange stone"));
        assertEquals("ANALYZE", classify("analyse my knife"));
        assertEquals("INVESTIGATE", classify("investigate the ruined wall"));
        // A pointed determiner marks a specific object to examine.
        assertEquals("EXAMINE", classify("examine my knife"));
        assertEquals("EXAMINE", classify("inspect this branch"));
        assertEquals("EXAMINE", classify("examine that carcass"));
        // Bare/scenery looking stays the whole-surroundings survey, not a focused examination.
        assertEquals("OBSERVE", classify("examine the area"));
        assertEquals("OBSERVE", classify("look around the clearing"));
    }

    /**
     * #33: "inspect/examine the <subject>" scopes to that subject (routes to the subject-resolving EXAMINE),
     * not the broad OBSERVE survey — while genuine scenery ("the area/clearing/around") stays OBSERVE.
     */
    @Test void inspectingASubjectScopesToIt() throws Exception {
        assertEquals("EXAMINE", classify("inspect the branch"));
        assertEquals("EXAMINE", classify("inspect the woven basket"));
        assertEquals("EXAMINE", classify("examine the carcass"));
        assertEquals("EXAMINE", classify("inspect the fire pit"));
        assertEquals("EXAMINE", classify("examine a strange stone"));
        // Scenery-scoped looks remain the whole-scene survey.
        assertEquals("OBSERVE", classify("inspect the clearing"));
        assertEquals("OBSERVE", classify("inspect the area around me"));
        assertEquals("OBSERVE", classify("examine the surroundings"));
        // Quality/assembly inspection still claims its context first (M3b).
        assertEquals("INSPECT", classify("inspect the quality of my materials"));
    }

    /** #32: bathing/taking a bath is washing; #36/#43/#44: making a net is an explicit craft, not fishing. */
    @Test void bathIsWashingAndMakingANetIsNotFishing() throws Exception {
        assertEquals("WASH", classify("take a bath in the stream"));
        assertEquals("WASH", classify("bathe in the river"));
        assertEquals("WASH", classify("wash myself"));
        // "fishing net" / "weave a fish net" contain "fish" but are CRAFTING a net — the explicit CRAFT_NET
        // route (#36/#43/#44), never angling. It holds even when a process matcher would claim it.
        assertEquals("CRAFT_NET", classify("weave a fishing net", true));
        assertEquals("CRAFT_NET", classify("knot a fish net from cordage"));
        assertEquals("CRAFT_NET", classify("make a landing net"));
        assertEquals("CRAFT_NET", classify("braid a net from the cordage"));
        // Using a net to fish is still fishing, not net-making.
        assertEquals("FISH", classify("cast the net across the pool"));
        assertEquals("FISH", classify("haul the net in"));
        // Genuine fishing still classifies.
        assertEquals("FISH", classify("fish the stream with a spear"));
    }

    /** #35: the primitive utility belt is an explicit craft; wearing one is not making one. */
    @Test void makingAUtilityBeltClassifies() throws Exception {
        assertEquals("CRAFT_BELT", classify("make a primitive utility belt"));
        assertEquals("CRAFT_BELT", classify("craft a tool belt from cordage"));
        assertEquals("CRAFT_BELT", classify("weave a utility belt"));
        assertEquals("CRAFT_BELT", classify("fashion a belt with tool loops"));
        // Wearing/putting on a belt carries no craft verb — it equips, it does not build.
        assertEquals("EQUIP", classify("put on my utility belt"));
        assertEquals("EQUIP", classify("wear the belt"));
    }

    /**
     * Physical logistics (#29/#40/#41): storing into a container, picking a dropped/stored object back up,
     * and the boundary against DROP and the gather verbs.
     */
    @Test void storeAndPickUpClassify() throws Exception {
        // Storing INTO a container is containment, not dropping and not gathering.
        assertEquals("STORE", classify("put the stones in the basket"));
        assertEquals("STORE", classify("place the knife into the pouch"));
        assertEquals("STORE", classify("stow the cordage inside the pack basket"));
        // Plain dropping and setting-down stay DROP (no container / no "in").
        assertEquals("DROP", classify("put down the basket"));
        assertEquals("DROP", classify("drop the stone axe"));
        // Taking something back up — from the ground or out of a store.
        assertEquals("PICK_UP", classify("pick up the woven basket"));
        assertEquals("PICK_UP", classify("grab the stone knife"));
        assertEquals("PICK_UP", classify("retrieve the basket i left here"));
        assertEquals("PICK_UP", classify("take the cordage out of the basket"));
        assertEquals("PICK_UP", classify("pick it back up off the ground"));
    }

    /**
     * M1 #67 action-catalogue aliases: the exact take/place/store/retrieve synonyms must resolve to their
     * canonical manipulation intent, never a generic validation handler.
     */
    @Test void manipulationCatalogueAliasesResolve() throws Exception {
        // take / retrieve family -> PICK_UP
        assertEquals("PICK_UP", classify("lift the log"));
        assertEquals("PICK_UP", classify("fetch the basket"));
        assertEquals("PICK_UP", classify("unpack the cordage from the pack basket"));
        assertEquals("PICK_UP", classify("take the knife from storage"));
        assertEquals("PICK_UP", classify("recover my spear"));
        // place / drop family -> DROP
        assertEquals("DROP", classify("lay down the bundle"));
        assertEquals("DROP", classify("place the stone on the ground"));
        assertEquals("DROP", classify("set the log down here"));
        assertEquals("DROP", classify("put the axe aside"));
        // store / cache family -> STORE
        assertEquals("STORE", classify("put the meat away"));
        assertEquals("STORE", classify("cache the dried meat"));
        assertEquals("STORE", classify("stockpile the firewood"));
        assertEquals("STORE", classify("stow the tools in the chest"));
        // Boundary: bathing, gathering raw growth, and setting traps are NOT manipulation-catalogue verbs.
        assertEquals("WASH", classify("take a bath in the stream"));
        assertEquals("GATHER_FIBER", classify("collect plant fiber from the undergrowth", false));
        assertEquals("SET_TRAP", classify("place a fish trap in the shallows"));
    }

    /** M1 #67 open/close/seal: container access verbs, scoped to a container noun. */
    @Test void containerAccessVerbsClassify() throws Exception {
        assertEquals("OPEN_CONTAINER", classify("open the basket"));
        assertEquals("OPEN_CONTAINER", classify("unstopper the clay pot"));
        assertEquals("OPEN_CONTAINER", classify("take the lid off the chest"));
        assertEquals("CLOSE_CONTAINER", classify("close the basket"));
        assertEquals("CLOSE_CONTAINER", classify("put the lid on the pot"));
        assertEquals("CLOSE_CONTAINER", classify("seal the pouch"));
        // Storing into a container is still STORE, not an access change.
        assertEquals("STORE", classify("put the stone in the basket"));
    }

    /** M1 #65 non-visual senses: listen / smell / feel / search resolve to their canonical perception intents. */
    @Test void sensoryPerceptionVerbsClassify() throws Exception {
        assertEquals("LISTEN", classify("listen closely for anything moving"));
        assertEquals("SMELL", classify("smell the air"));
        assertEquals("SMELL", classify("sniff the water"));
        assertEquals("FEEL", classify("feel the ground for damp"));
        assertEquals("FEEL", classify("touch the bark"));
        assertEquals("SEARCH", classify("search the ground here", false));
        assertEquals("SEARCH", classify("check beneath the fallen leaves", false));
        assertEquals("SEARCH", classify("rummage through the leaf litter", false));
        // Boundaries: specific prospecting and tracking still claim their own searches.
        assertEquals("GATHER_MINERAL", classify("search the rocks for flint"));
        assertEquals("TRACK", classify("look for tracks on the ground"));
        // A bare look-around is still the whole-scene survey, not a sense.
        assertEquals("OBSERVE", classify("look around carefully"));
    }

    /** M1 #65 read / measure / identify: the remaining perception verbs, with their substring boundaries. */
    /**
     * Examining a lean-to must not build one (#37).
     *
     * <p>The guard for this was written once already and covered question SHAPES — {@code is the lean-to still
     * good} answered <em>"You mark out a low shelter frame against the weather"</em>, which STARTED BUILDING ONE.
     * It left the imperative perception verbs to fall through, so a year later {@code examine the lean-to} still
     * did it. Measured live before this fix.
     *
     * <p>A wrong answer that changes the world is the worst kind this project finds: a missing answer costs a
     * turn, and this cost a turn and left a frame standing that nobody asked for.
     */
    @Test void examiningALeanToMustNotBuildOne() throws Exception {
        for (String p : new String[]{"examine the lean-to", "inspect the lean-to", "look at the lean-to",
                                     "look over the lean-to", "study the lean-to", "have a look at the lean-to"})
            assertEquals("TAKE_STOCK_OF_CAMP", classify(p), p + " must not raise a frame");

        // The question forms the first fix covered must keep working.
        assertEquals("TAKE_STOCK_OF_CAMP", classify("is the lean-to still good"), "which the first fix covered");
        assertEquals("TAKE_STOCK_OF_CAMP", classify("how is the lean-to"));

        // ...AND BUILDING ONE MUST STILL BUILD ONE, which is the whole hazard of widening a rule that owns a
        // construction verb. A guard that swallowed the act would be a worse bug than the one it fixed.
        assertEquals("START_LEAN_TO", classify("make a lean-to"), "building is still building");
        assertEquals("WORK_LEAN_TO", classify("work on the lean-to"));
        assertEquals("WORK_LEAN_TO", classify("continue the lean-to"));
        assertEquals("REPAIR_LEAN_TO", classify("repair the lean-to"));
        assertEquals("ABANDON_LEAN_TO", classify("abandon the lean-to"));
    }

    @Test void readMeasureIdentifyClassify() throws Exception {
        // read / review_record -> READ
        assertEquals("READ", classify("read my journal"));
        assertEquals("READ", classify("reread the stone tablet"));
        assertEquals("READ", classify("consult the record"));
        assertEquals("READ", classify("study the writing on the slab"));
        // "read the ground/tracks" is tracking, not reading a page; "bread" must not match "read".
        assertEquals("TRACK", classify("read the ground for tracks"));
        assertEquals("EAT", classify("eat the bread"));
        // measure -> MEASURE
        assertEquals("MEASURE", classify("weigh the stone in my hand"));
        assertEquals("MEASURE", classify("count how many branches I have"));
        assertEquals("MEASURE", classify("pace out the distance to the treeline"));
        assertEquals("MEASURE", classify("test the depth of the water"));
        // "account"/"discount" must not match "count".
        assertEquals("UNKNOWN", classify("give an account of the day", false));
        // identify -> folds into the subject-scoped EXAMINE
        assertEquals("EXAMINE", classify("identify the mushroom"));
        assertEquals("EXAMINE", classify("what kind of tree is this"));
    }

    /**
     * M1 #68 gathering aliases + WASH scoping: forage/harvest/take-all/gather-up reach the specific gathers,
     * and "wash/rinse the material" is no longer stolen by the body-washing WASH intent.
     */
    @Test void gatheringAliasesAndWashScoping() throws Exception {
        // The specific gathers now accept the full gather-verb set, not just gather/collect.
        assertEquals("GATHER_FIBER", classify("forage for plant fiber", false));
        assertEquals("GATHER_BRANCHES", classify("harvest firewood from the forest floor", false));
        assertEquals("GATHER_BRANCHES", classify("gather up the dry branches", false));
        assertEquals("GATHER_STONE", classify("take all the loose stones", false));
        // (Berries route to GATHER_PLANT's flora path, which handles them — that rule wins earlier.)
        assertEquals("GATHER_PLANT", classify("collect wild berries", false));
        // #55 building stock: saplings and straw route to GATHER_PLANT (their flora sources).
        assertEquals("GATHER_PLANT", classify("gather a straight sapling", false));
        assertEquals("GATHER_PLANT", classify("harvest straw from the meadow", false));
        // #75 fibre materials: milkweed / flax / hemp / root fibre reach their flora via GATHER_PLANT.
        assertEquals("GATHER_PLANT", classify("gather milkweed from the meadow", false));
        assertEquals("GATHER_PLANT", classify("harvest flax", false));
        assertEquals("GATHER_PLANT", classify("collect hemp stalks", false));
        assertEquals("GATHER_PLANT", classify("gather root fibre from the wet ground", false));
        // #75 nut foods: acorns and tree nuts reach GATHER_PLANT (their flora sources).
        assertEquals("GATHER_PLANT", classify("gather acorns under the oak", false));
        assertEquals("GATHER_PLANT", classify("collect hazelnuts", false));
        assertEquals("GATHER_PLANT", classify("forage for chestnuts", false));
        // #75 wild foods: onions, rhizomes, grain heads reach GATHER_PLANT.
        assertEquals("GATHER_PLANT", classify("gather wild onions", false));
        assertEquals("GATHER_PLANT", classify("gather cattail rhizomes from the marsh", false));
        assertEquals("GATHER_PLANT", classify("collect wild grain heads", false));
        // WASH is body-washing only; material washing/panning falls through to the process catalogue.
        assertEquals("WASH", classify("wash myself in the stream"));
        assertEquals("WASH", classify("take a bath in the river"));
        assertEquals("WASH", classify("rinse my hands"));
        assertEquals("UNKNOWN", classify("wash the sediment from the gravel", false));
        assertEquals("UNKNOWN", classify("rinse the fleece", false));
        assertEquals("UNKNOWN", classify("pan the gravel for gold", false));
    }

    /** M1 #69 crafting/transformation: repair/mend an item (distinct from lean-to repair and from REFINE). */
    @Test void repairAndCraftVerbsClassify() throws Exception {
        assertEquals("REPAIR_ITEM", classify("repair my knife"));
        assertEquals("REPAIR_ITEM", classify("mend the woven basket"));
        assertEquals("REPAIR_ITEM", classify("reinforce the spear"));
        assertEquals("REPAIR_ITEM", classify("sharpen the stone axe"));
        assertEquals("REPAIR_ITEM", classify("fix the fishing net"));
        // Repairing a shelter is still the lean-to path, not item repair.
        assertEquals("REPAIR_LEAN_TO", classify("repair the lean-to"));
        // Improving an already-sound thing is REFINE, not repair.
        assertEquals("REFINE", classify("improve my knife"));
        // Making a named tool still routes to its explicit craft.
        assertEquals("CRAFT_KNIFE", classify("make a stone knife"));
        // A process verb yields to the two-axis matcher when it claims the text.
        assertEquals("UNKNOWN", classify("carve a wooden spoon", true));
    }

    /** M1 #66 body care against the environment: warm/dry/cool/shelter/stretch, distinct from material processing. */
    @Test void bodyCareAgainstEnvironmentClassify() throws Exception {
        assertEquals("WARM_BODY", classify("warm myself by the fire"));
        assertEquals("WARM_BODY", classify("warm up my hands"));
        assertEquals("DRY_BODY", classify("dry off by the fire"));
        assertEquals("DRY_BODY", classify("dry my clothes"));
        assertEquals("COOL_BODY", classify("cool off in the shade"));
        assertEquals("COOL_BODY", classify("get out of the sun"));
        assertEquals("SHELTER_BODY", classify("take shelter from the rain"));
        assertEquals("SHELTER_BODY", classify("get under cover"));
        assertEquals("STRETCH", classify("stretch and loosen my limbs"));
        // Boundary: drying a MATERIAL is processing, not body-drying; washing stays body care.
        assertEquals("UNKNOWN", classify("dry the herbs on the rack", false));
        assertEquals("WASH", classify("wash my hands"));
        // Rest and sleep still classify (not swallowed by the new body-care rules).
        assertEquals("REST", classify("rest for a while"));
        assertEquals("SLEEP", classify("bed down for the night"));
    }

    /** M1 #70 dismantle/salvage: taking a construction apart, even a lean-to (before the lean-to build check). */
    @Test void dismantleAndSalvageClassify() throws Exception {
        assertEquals("DISMANTLE", classify("dismantle the lean-to"));
        assertEquals("DISMANTLE", classify("take apart the fire pit"));
        assertEquals("DISMANTLE", classify("pull down the shelter"));
        assertEquals("DISMANTLE", classify("salvage the timber from the wall"));
        assertEquals("DISMANTLE", classify("tear down the fence"));
        // Building/working a lean-to still routes to the lean-to path (not stolen by DISMANTLE).
        assertEquals("WORK_LEAN_TO", classify("build a lean-to"));
        assertEquals("WORK_LEAN_TO", classify("work on the lean-to"));
    }

    /** M1 #71 fire management: extinguish/bank/tend, checked before the ignition rules. */
    @Test void fireManagementClassify() throws Exception {
        assertEquals("EXTINGUISH_FIRE", classify("put out the fire"));
        assertEquals("EXTINGUISH_FIRE", classify("extinguish the fire"));
        assertEquals("EXTINGUISH_FIRE", classify("douse the fire with water"));
        assertEquals("BANK_FIRE", classify("bank the fire for the night"));
        assertEquals("BANK_FIRE", classify("cover the coals to keep the embers"));
        assertEquals("FEED_FIRE", classify("tend the fire"));
        assertEquals("FEED_FIRE", classify("keep the fire going"));
        // Lighting a fire is still LIGHT_FIRE, not extinguishing.
        assertEquals("LIGHT_FIRE", classify("light a fire with the bow drill"));
    }

    /** M1 #72 terrain crossing + disengage: wade/ford/swim/climb toward a direction is movement; retreat/flee/hide break off. */
    @Test void terrainCrossingAndDisengageClassify() throws Exception {
        assertEquals("MOVE", classify("wade across the stream to the north"));
        assertEquals("MOVE", classify("swim north across the river"));
        assertEquals("MOVE", classify("climb up the slope to the east"));
        assertEquals("MOVE", classify("ford the river heading west"));
        assertEquals("DISENGAGE", classify("back away from the bear"));
        assertEquals("DISENGAGE", classify("flee the wolves"));
        assertEquals("DISENGAGE", classify("retreat to safer ground"));
        assertEquals("DISENGAGE", classify("hide from the boar"));
        assertEquals("DISENGAGE", classify("run away"));
        // "hide" as a noun (working leather) is untouched — needs a process/harvest verb, routed elsewhere.
        assertEquals("UNKNOWN", classify("tan the animal hide", true));
    }

    /** M1 #71 water handling: collect / boil / filter water route distinctly; drinking still classifies. */
    @Test void waterHandlingClassify() throws Exception {
        assertEquals("COLLECT_WATER", classify("collect water from the stream"));
        assertEquals("COLLECT_WATER", classify("fill my waterskin"));
        assertEquals("COLLECT_WATER", classify("fetch water"));
        assertEquals("BOIL_WATER", classify("boil the water to make it safe"));
        assertEquals("FILTER_WATER", classify("filter the water through the clay filter"));
        // Drinking is still DRINK; collecting is not gathering.
        assertEquals("DRINK", classify("drink from the stream"));
        // The bare request, where there may be no stream to name (#30: the failure now says why there is none).
        assertEquals("DRINK", classify("drink water"));
        assertEquals("DRINK", classify("take a drink of water"));
        // #931: every source the drink branch now honours by name must reach the drink branch at all.
        for (String named : new String[]{"drink from the spring", "drink from the river", "drink at the well",
                "drink from the catchment", "drink from the walled spring head", "drink from the pool"})
            assertEquals("DRINK", classify(named), named);

        // #889: MAKING A THING TO PUT A DRINK ON IS NOT DRINKING. The DRINK rule has always yielded to a
        // sentence that is plainly about making something — but only for the making words it happened to
        // know, and "fashion" was not among them. So a player describing a coaster in their own words was
        // answered "there is no water here fit to drink", about a sentence that asked for no water at all.
        for (String making : new String[]{
                "Fashion a triangular drinking-vessel cradle from three forked twigs, using the forks as "
                    + "interlocks to keep the vessel level on soft ground",
                "whittle a drinking cup from a block of birch",
                "shape a drinking horn from the aurochs horn",
                "fasten a drinking vessel cradle together with cord"})
            assertNotEquals("DRINK", classify(making), making);
        // And the plain request is untouched by that: a sentence with no making in it is still a drink.
        assertEquals("DRINK", classify("drink from the cup"));
    }

    /** Workstations (V69) claim their words before the generic desk/table rule; a plain table is still a desk. */
    @Test void workstationsClassifyBeforePlainFurniture() throws Exception {
        assertEquals("CRAFT_WORKSTATION", classify("build a woodworking bench"));
        assertEquals("CRAFT_WORKSTATION", classify("set up a loom"));
        assertEquals("CRAFT_WORKSTATION", classify("make a stoneworking table"));
        assertEquals("CRAFT_DESK", classify("build a table"));
    }

    /** A drying rack is a staged structure (V58), not a shelf — it must reach the fallback. */
    @Test void dryingRackIsNotAShelf() throws Exception {
        assertEquals("UNKNOWN", classify("build a drying rack", false));   // falls through to the assembly engine
        assertEquals("CRAFT_SHELF", classify("build a storage shelf", false));
        assertEquals("CRAFT_SHELF", classify("make a shelf", false));
    }

    /**
     * #77 V427: pit, frame and rack are FAMILY words — seven pits, six frames, four racks — so the plain phrase
     * must reach the assembly matcher, which names the family and asks which. A bare rack used to be a stone
     * shelf, one specific thing answering for four that are not shelves. Each phrase is replayed here, and the
     * shelf is still a shelf when it is asked for as one.
     */
    @Test void aFamilyWordReachesTheQuestionNotAPick() throws Exception {
        for (String phrase : new String[]{"build a pit", "dig a pit", "work on the pit",
                                          "build a frame", "raise a frame", "put up a frame",
                                          "build a rack", "raise a rack", "make a rack", "put up a rack",
                                          "work on the rack"})
            assertEquals("UNKNOWN", classify(phrase, false), phrase);
        for (String phrase : new String[]{"build a shelf", "make a shelf", "build some shelves", "build an archive"})
            assertEquals("CRAFT_SHELF", classify(phrase, false), phrase);
        assertEquals("BUILD_FUEL_RACK", classify("build a fuel rack", false));
        assertEquals("BUILD_FIRE_PIT", classify("build a fire pit", false));
    }

    /** "plant " contains the insect token "ant " — gathering fibre is not collecting ants. */
    @Test void plantIsNotAnInsect() throws Exception {
        assertEquals("GATHER_FIBER", classify("gather plant fiber from the undergrowth", false));
        assertEquals("GATHER_PLANT", classify("gather herbs and plants", false));
        // The real insects still classify.
        assertEquals("COLLECT_INSECTS", classify("collect ants from the colony", false));
        assertEquals("COLLECT_INSECTS", classify("dig for earthworms", false));
        // Vines are gatherable growth, not fibre-stripping.
        assertEquals("GATHER_PLANT", classify("gather loose vines from the tree", false));
    }

    // --- Found in E2E: "set a snare across the run" resolved to SNARE, so the
    // --- placed-trap path (V46) was unreachable through its most natural phrasing.
    @Test void settingASnareLeavesAPlacedTrap() throws Exception {
        assertEquals("SET_TRAP", classify("set a snare across the run"));
        assertEquals("SET_TRAP", classify("build a deadfall trap"));
        assertEquals("SET_TRAP", classify("place a fish trap in the shallows"));
    }

    /** A bare snaring attempt with no setting verb stays the immediate hand-worked action. */
    @Test void snaringByHandIsStillImmediate() throws Exception {
        assertEquals("SNARE", classify("snare a rabbit"));
    }

    @Test void checkingATrapIsNotSettingOne() throws Exception {
        assertEquals("CHECK_TRAP", classify("check my trap"));
        assertEquals("CHECK_TRAP", classify("inspect the snare"));
    }

    /** #1026: emptying a set is its own act — and it is read by position and whole word, not by substring. */
    @Test void emptyingATrapIsItsOwnActAndClaimsNothingElse() throws Exception {
        assertEquals("EMPTY_TRAP", classify("empty the snare"));
        assertEquals("EMPTY_TRAP", classify("empty my fish trap"));
        assertEquals("EMPTY_TRAP", classify("clear the traps"));
        assertEquals("EMPTY_TRAP", classify("take the catch out of the snare"));
        assertEquals("EMPTY_TRAP", classify("collect from the deadfall"));
        assertEquals("EMPTY_TRAP", classify("harvest the net"));
        // The first cut read these by substring: nettles hold "net", a clearing holds "clear", and
        // `retrieve the snare` is a LIFT phrase (#37) and is not an emptying.
        assertNotEquals("EMPTY_TRAP", classify("harvest the nettles"));
        assertEquals("SET_TRAP", classify("set a snare in the clearing"));
        assertNotEquals("EMPTY_TRAP", classify("retrieve the snare"));
        assertNotEquals("EMPTY_TRAP", classify("clear the brush and set a snare"));
    }

    /** "split the oak log into planks" is log processing, not felling another tree (#17). */
    @Test void splittingALogIsNotFellingATree() throws Exception {
        // When the two-axis matcher claims the text (split_planks / timber_from_log),
        // FELL_TREE must yield so the log is processed, not another tree dropped.
        assertEquals("UNKNOWN", classify("split the oak log into planks with my hatchet", true));
        assertEquals("UNKNOWN", classify("saw the log into planks", true));
        assertEquals("UNKNOWN", classify("square the pine log into a baulk", true));
        // Bare "log" no longer triggers felling on its own — it needs a felling verb.
        assertEquals("UNKNOWN", classify("haul the oak log back to camp", false));
        // A genuine felling still classifies when no process matches.
        assertEquals("FELL_TREE", classify("fell the oak tree with my stone axe", false));
        assertEquals("FELL_TREE", classify("chop down the pine", false));
    }

    @Test void sprintTwoIntentsClassify() throws Exception {
        assertEquals("GATHER_PLANT", classify("gather mushrooms from the forest floor"));
        assertEquals("FELL_TREE",    classify("fell the oak tree with my stone axe"));
        assertEquals("RAID_HIVE",    classify("raid the honeybee hive using smoke"));
        assertEquals("COLLECT_INSECTS", classify("dig for earthworms"));
        assertEquals("FISH",         classify("fish the stream with a spear"));
        assertEquals("TRACK",        classify("look for tracks on the ground"));
        assertEquals("TAME",         classify("approach the goat calmly and offer food"));
        assertEquals("LURE",         classify("leave bait to draw them in"));
    }

    @Test void interceptedInputsStillClassify() throws Exception {
        assertEquals("OBSERVE", classify("look around carefully"));
    }

    // --- Garment work must not be swallowed by the furniture or tool craft branches,
    // --- which both match "craft"/"make" and appear earlier in the chain.
    @Test void garmentCraftingIsReachable() throws Exception {
        assertEquals("CRAFT_GARMENT", classify("sew a hide coat"));
        assertEquals("CRAFT_GARMENT", classify("make a fur cloak"));
        assertEquals("CRAFT_GARMENT", classify("stitch hide leggings"));
        assertEquals("CRAFT_GARMENT", classify("weave a tunic"));
        assertEquals("CRAFT_GARMENT", classify("craft hide boots"));
    }

    /** The older craft intents must keep working — garment matching is additive. */
    @Test void existingCraftIntentsAreUnaffected() throws Exception {
        assertEquals("CRAFT_SPEAR", classify("craft a spear"));
        assertEquals("CRAFT_KNIFE", classify("make a knife"));
        assertEquals("CRAFT_HATCHET", classify("craft a stone hatchet")); // the felling tool
        assertEquals("CRAFT_BASKET", classify("weave a basket"));
        assertEquals("CRAFT_DESK", classify("build a desk"));
    }

    @Test void lightingAFireStillClassifies() throws Exception {
        assertEquals("LIGHT_FIRE", classify("light a fire with the bow drill"));
        assertEquals("LIGHT_FIRE", classify("ignite a fire by striking flint against pyrite"));
    }

    // --- The reachability invariant caught that five of the nine V49 fire methods
    // --- had kit nobody could make. These guard the crafting path that fixed it.
    @Test void ignitionKitCanBeMade() throws Exception {
        assertEquals("CRAFT_FIRE_TOOL", classify("carve a fire bow"));
        assertEquals("CRAFT_FIRE_TOOL", classify("make a bearing block"));
        assertEquals("CRAFT_FIRE_TOOL", classify("cut a fire plough board"));
        assertEquals("CRAFT_FIRE_TOOL", classify("prepare an ember bundle"));
        assertEquals("CRAFT_FIRE_TOOL", classify("make charred tinder"));
    }

    /** Making the kit must not be mistaken for trying to light something with it. */
    @Test void makingKitIsNotLightingAFire() throws Exception {
        assertEquals("LIGHT_FIRE", classify("spin the bow drill"));
        assertEquals("CRAFT_FIRE_TOOL", classify("carve a fire bow"));
    }

    // --- V49 added flint, pyrite and crystal as fire kit with no way to obtain them.
    // --- V50 makes them findable; these guard that the search is actually reachable
    // --- and is not mistaken for an attempt to strike a light.
    @Test void mineralsCanBeSearchedFor() throws Exception {
        assertEquals("GATHER_MINERAL", classify("search the rocks for pyrite"));
        assertEquals("GATHER_MINERAL", classify("look for flint in the chalk"));
        assertEquals("GATHER_MINERAL", classify("prospect for quartz crystal"));
        assertEquals("GATHER_MINERAL", classify("gather tool stone"));
        assertEquals("GATHER_MINERAL", classify("dig for ore in the hillside"));
        // #75 knappable stone: chert and obsidian reach the mineral gather.
        assertEquals("GATHER_MINERAL", classify("gather chert from the rock"));
        assertEquals("GATHER_MINERAL", classify("collect obsidian in the mountains"));
        // Salt is a mineral you gather (sea salt at the shore, rock salt in a deposit) — #salt chain.
        assertEquals("GATHER_MINERAL", classify("gather sea salt at the shore"));
        assertEquals("GATHER_MINERAL", classify("dig for rock salt in the flat"));
        // But "salt the …" as preservation carries no gathering verb and is not mineral-gathering.
        assertEquals("UNKNOWN", classify("salt the meat down for winter"));
    }

    /**
     * #897: "split" and "break" are working verbs. They mean prospecting only when they govern the mineral.
     * The live report: the first verb "Split" was about the branch, the precision tool stone was already in
     * hand, and the game answered that no tool-stone exposure was nearby.
     */
    @Test void splittingABranchToSeatAStoneIsNotProspecting() throws Exception {
        String haft = "split the end of my dry branch and seat the keen edge of the precision tool stone in it, "
            + "leaving its edge exposed. lash the split shut with the bark fibre bundle so the stone cannot rock, "
            + "forming a small handheld cutting blade.";
        // UNKNOWN hands it to the material matcher and the custom-action path. Before, "cutting blade" was also
        // read as cutting the fibre and the branch the sentence already held (GATHER_FIBER, then GATHER_BRANCHES).
        assertEquals("UNKNOWN", classify(haft));
        assertEquals("GATHER_FIBER", classify("cut some plant fiber"));
        assertEquals("GATHER_BRANCHES", classify("cut a few dry branches"));
        assertNotEquals("GATHER_MINERAL", classify("break the stick and wedge the flint into the gap"));
        assertNotEquals("GATHER_MINERAL", classify("split a branch to haft my limestone scraper"));
        // ...and where the verb does govern the mineral, it is still prospecting, by the literal list or the catalogue.
        assertEquals("GATHER_MINERAL", classify("split flint from the outcrop"));
        assertEquals("GATHER_MINERAL", classify("break off a flake of chert"));
        assertEquals("GATHER_MINERAL", classify("break some obsidian loose"));
        assertEquals("GATHER_MINERAL", classify("split the precision tool stone out of the face"));
        assertEquals("GATHER_MINERAL", classify("break out a lump of limestone"));
        // A searching verb keeps its whole-sentence reach, with a phrase between it and the mineral.
        assertEquals("GATHER_MINERAL", classify("search the cliff face for flint"));
    }

    /** "forest" contains "ore" — a word-boundary bug that stole plant gathering. */
    @Test void oreDoesNotMatchInsideForest() throws Exception {
        assertEquals("GATHER_PLANT", classify("gather mushrooms from the forest floor"));
        assertEquals("GATHER_PLANT", classify("collect herbs in the forest"));
    }

    // --- Found in E2E: naming a real technique without the word "fire" fell through
    // --- to UNKNOWN, so most of the V49 method vocabulary was unreachable in play.
    @Test void namingATechniqueIsAskingForFire() throws Exception {
        assertEquals("LIGHT_FIRE", classify("strike flint against pyrite"));
        assertEquals("LIGHT_FIRE", classify("spin the bow drill"));
        assertEquals("LIGHT_FIRE", classify("work the hand drill between my palms"));
        assertEquals("LIGHT_FIRE", classify("use the fire plough"));
        assertEquals("LIGHT_FIRE", classify("focus the sun onto the tinder with a lens"));
        assertEquals("LIGHT_FIRE", classify("carry an ember from the old hearth"));
    }

    /**
     * A wattle WALL and a wattle FENCE are different builds — the wall is a shelter, the fence is not — and the
     * wall has its own staged assembly. BUILD_FENCE claimed "wattle wall" outright, from before that assembly
     * existed, so every one of the assembly's four keywords was shadowed and asking for a wall gave a fence.
     */
    @Test
    void aWattleWallIsNotAWattleFence() throws Exception {
        assertEquals("UNKNOWN", classify("build a wattle wall"));
        assertEquals("UNKNOWN", classify("weave a wattle wall"));
        assertEquals("UNKNOWN", classify("raise a wattle wall"));
        // Fences of every other description still reach the Java intent.
        assertEquals("BUILD_FENCE", classify("build a wattle fence"));
        assertEquals("BUILD_FENCE", classify("raise a palisade"));
        assertEquals("BUILD_FENCE", classify("put up a stockade"));
        assertEquals("BUILD_FENCE", classify("build a fence around the plot"));
    }

    /**
     * The phrase the cave-darkness test leans on (#158). It must be MEASURE — which is sight-work — or that test
     * would be asserting something about an intent it did not mean to exercise. Pinned here so it cannot drift
     * onto another rule and quietly change what that test proves.
     */
    @Test
    void measuringADistanceIsSightWorkAndClassifiesAsMeasure() throws Exception {
        assertEquals("MEASURE", classify("measure how far it is to the far wall"));
        assertEquals("MEASURE", classify("pace out the distance"));
    }

    /**
     * Marking a trail must reach MARK (#75). The rule wanted "leave a marker" contiguously, or "mark" beside a
     * tree, stone, stake or post — so "leave a trail marker", the most natural way to say it and the exact thing
     * the tracking_marker_bundle is for, classified as nothing at all and the bundle stayed unreachable.
     */
    @Test
    void markingATrailReachesTheMarkIntent() throws Exception {
        assertEquals("MARK", classify("leave a trail marker here"));
        assertEquals("MARK", classify("mark the trail behind me"));
        assertEquals("MARK", classify("tag the trail so I can find my way back"));
        // The sentence that exposed it: TRACK's trail branch fires on "trail" beside "find", so the most natural
        // way to say this was read as following a trail rather than laying one.
        assertEquals("MARK", classify("mark the trail so I can find my way back"));
        // Following a trail is still tracking — the marking verb is what separates them, not the noun.
        assertEquals("TRACK", classify("follow the trail"));
        assertEquals("TRACK", classify("find the trail and read the ground"));
        // The older phrasings still work.
        assertEquals("MARK", classify("leave a marker"));
        assertEquals("MARK", classify("build a cairn"));
        assertEquals("MARK", classify("drive a stake"));
        // "Trail" alone is not marking — a trail cake is food, and baking one must not leave a marker.
        assertEquals("UNKNOWN", classify("bake a trail cake"));
    }

    /**
     * The wattle wall was one of six assemblies a hard intent had quietly claimed. In each case the player asked
     * for a structure and the classifier handed them something else entirely — a plank bench became a desk, a
     * smoke rack became a stone shelf, a clay-lined hearth became a friction fire kit, and both "work on the
     * clay hearth" and "work on the earth sheltered hut" became tilling a seedbed, the first of those because
     * "hearth" contains "earth" as a substring. Each phrase must now fall through to the assembly matcher, and
     * the ordinary reading of each intent must survive.
     */
    @Test
    void fiveMoreAssembliesAreNoLongerClaimedByAHardIntent() throws Exception {
        assertEquals("UNKNOWN", classify("build a sleeping bench"));
        assertEquals("UNKNOWN", classify("raise a sleeping bench"));
        assertEquals("UNKNOWN", classify("sleeping bench"));
        assertEquals("CRAFT_DESK", classify("build a desk"));
        assertEquals("SLEEP", classify("bed down for the night"));

        assertEquals("UNKNOWN", classify("build a smoke rack"));
        assertEquals("UNKNOWN", classify("make a smoke rack"));
        assertEquals("CRAFT_SHELF", classify("build a shelf"));

        assertEquals("UNKNOWN", classify("make a clay hearth"));
        assertEquals("CRAFT_FIRE_KIT", classify("carve a fire drill"));

        assertEquals("UNKNOWN", classify("work on the clay hearth"));
        assertEquals("UNKNOWN", classify("work on the earth sheltered hut"));
        assertEquals("TILL_GROUND", classify("break the ground"));
        assertEquals("TILL_GROUND", classify("turn the earth"));
        assertEquals("TILL_GROUND", classify("work the soil"));

        assertEquals("UNKNOWN", classify("build a split rail fence"));
        assertEquals("UNKNOWN", classify("raise a split rail fence"));
        assertEquals("UNKNOWN", classify("build a rail fence"));
    }

    /**
     * V275: the pack basket is woven by the two-axis matcher, so CRAFT_BASKET must yield to it — a plain basket
     * is the Java intent's job, anything worn or carried in bulk is a recipe's. "backpack" contains "pack", which
     * is already one of the words that makes the intent stand aside.
     */
    @Test
    void aBackpackBasketReachesTheRecipeAndAPlainBasketDoesNot() throws Exception {
        assertEquals("UNKNOWN", classify("weave a backpack basket"));
        assertEquals("UNKNOWN", classify("weave a back basket"));
        assertEquals("UNKNOWN", classify("weave a burden basket"));
        // A plain basket is still the Java intent.
        assertEquals("CRAFT_BASKET", classify("weave a basket"));
        assertEquals("CRAFT_BASKET", classify("make a small basket from vines"));
    }

    /**
     * V272: the sewing table was defined, given an item_source, and then left out of the workstation list, so
     * there was no way in the world to have one — while fifty-three sewing and leatherwork recipes asked for no
     * station at all. It must reach the workstation path without disturbing the benches already there.
     */
    @Test
    void aSewingTableIsAWorkstation() throws Exception {
        assertEquals("CRAFT_WORKSTATION", classify("build a sewing table"));
        assertEquals("CRAFT_WORKSTATION", classify("make a sewing bench"));
        assertEquals("CRAFT_WORKSTATION", classify("set up a leatherwork table"));
        // The benches that already worked still do.
        assertEquals("CRAFT_WORKSTATION", classify("build a woodworking bench"));
        assertEquals("CRAFT_WORKSTATION", classify("craft an upright loom"));
        assertEquals("CRAFT_WORKSTATION", classify("build a stoneworking table"));
    }

    /** V270 water's-edge foraging: "shellfish" contains "fish", so gathering it was classified as angling and
     *  never reached the harvest registry that actually holds mussels and snails. */
    @Test void shellfishIsForagedNotAngledFor() throws Exception {
        assertEquals("COLLECT_INSECTS", classify("collect mussels from the mussel bed"));
        assertEquals("COLLECT_INSECTS", classify("gather shellfish along the shallows"));
        assertEquals("COLLECT_INSECTS", classify("pick river snails off the stones"));
        assertEquals("COLLECT_INSECTS", classify("dig caddis grubs out of the shallows"));
        assertEquals("COLLECT_INSECTS", classify("collect clams"));
        // Actual fishing is untouched.
        assertEquals("FISH", classify("fish the stream with a spear"));
        assertEquals("FISH", classify("catch trout in the pool"));
    }

    /**
     * V290's earth oven, and the reason its keywords are checked here rather than only by the shadow invariant.
     *
     * <p>An assembly is only reachable by a phrase the classifier lets fall through as UNKNOWN — a hard intent
     * runs first and takes the phrase entirely. {@code ConstructionRegistryCompleteIntegrationTest} enforces that
     * over every assembly in the catalogue, which is the right net, but it needs Docker: on a machine where
     * Testcontainers cannot reach the daemon it silently does not run, and the collision surfaces 45 minutes into
     * CI instead.
     *
     * <p>It surfaced exactly that way. I probed two of the five keywords I shipped, and the one I did not probe —
     * "work on the earth oven" — was taken by TILL_GROUND, because "earth" is a whole word in it. That is the same
     * collision that made "hearth" match "earth" before word boundaries were introduced, wearing a different coat.
     * These run without Docker, so the next one is caught before it is pushed.
     */
    @Test void theEarthOvensOwnWordsReachTheAssemblyMatcher() throws Exception {
        assertEquals("UNKNOWN", classify("build an earth oven"));
        assertEquals("UNKNOWN", classify("dig an earth oven"));
        assertEquals("UNKNOWN", classify("earth oven"));
        assertEquals("UNKNOWN", classify("work on the oven"));
        assertEquals("UNKNOWN", classify("line the oven pit"));
        // The phrase that was actually stolen, kept as the record of why the wording changed.
        assertEquals("TILL_GROUND", classify("work on the earth oven"));
        // And tilling itself still classifies, so the fix above was a wording change and not a loosening.
        assertEquals("TILL_GROUND", classify("break the earth for a seedbed"));
    }

    /**
     * #77 V341: a twisting post is built through the assembly matcher, so every keyword must reach it unclaimed by a
     * Java intent. None of them is a way of asking to make cord, and making cord must still be making cord.
     */
    @Test void aTwistingPostIsBuiltNotTwisted() throws Exception {
        for (String phrase : new String[]{"build a twisting post", "set a twisting post", "set up a twisting post",
                                          "raise a twisting post", "make a twisting post", "twisting post", "rope post",
                                          "build a rope post", "set a rope post", "work on the twisting post"})
            assertEquals("UNKNOWN", classify(phrase), phrase);
    }

    /**
     * #37 act three: the garment nouns had drifted from what {@code craftGarment} actually makes. The maker
     * already dispatched on "shoe" and "trouser" — a Chronicle asking for either was told they could not think
     * how, about a thing the code knew how to make. The asymmetry matters as much as the routes: a build verb
     * on a garment noun is still a build, so the widening cannot have swallowed one.
     */
    @Test void theGarmentWordsMatchWhatTheMakerCanActuallyMake() throws Exception {
        for (String phrase : new String[]{"sew a pair of shoes", "make a shoe", "stitch hide boots", "make a boot",
                                          "sew trousers", "make a trouser", "make a tunic", "sew a hide coat",
                                          "make a fur cloak", "craft leggings"})
            assertEquals("CRAFT_GARMENT", classify(phrase), phrase);
        // A snowshoe is not a shoe (#37). "shoe" was added here so "sew a pair of shoes" would reach the maker,
        // and it also caught "snowshoes", which contains it -- so asking for snowshoes made hide boots, silently
        // and successfully. They are their own two processes and belong to the material matcher.
        for (String phrase : new String[]{"make snowshoes", "lash snowshoes", "lash a left snowshoe"})
            assertEquals("UNKNOWN", classify(phrase), phrase);
    }

    /**
     * #37 act three: "store the food" — the plainest way anybody says it — reached nothing, because STORE wanted
     * either a container noun with "in"/"into" or the word "away". Raising a store is not filling one, so the
     * build phrasings must still build.
     */
    @Test void aBareStorageVerbStoresAndABuildVerbStillBuilds() throws Exception {
        for (String phrase : new String[]{"store the food", "store the meat", "stow the tools", "stash the berries",
                                          "store the dried fish", "put the meat away", "cache the meat"})
            assertEquals("STORE", classify(phrase), phrase);
        // The other half of the rule. Without these, a widening that ate BUILD_STORAGE_AREA would pass.
        for (String phrase : new String[]{"build a store house", "build a storehouse", "make a storage area",
                                          "raise a store house", "set up a storage platform"})
            assertEquals("BUILD_STORAGE_AREA", classify(phrase), phrase);
        // And the half a first cut of this rule actually broke, which cost a 68-minute CI round: as a NOUN the
        // same word is a BUILDING. These are assembly keywords and a DESIGNATE, and every one of them was taken
        // by STORE until the rule was anchored on the bare verb.
        for (String phrase : new String[]{"wood store", "log store", "fodder store", "hay store",
                                          "work on the wood store", "build a fodder store", "raise a wood store"})
            assertEquals("UNKNOWN", classify(phrase), phrase);
        assertEquals("DESIGNATE", classify("designate this the store ground"));
    }

    /**
     * #37 act three: a question about the season or the cold fell through to UNKNOWN and came back with a
     * crafting miss — prose about failing to make something, in answer to a question about the sky. The world
     * computes the felt temperature of the exact ground the Chronicle stands on and shows it on the Body HUD;
     * it simply never said it. FEEL takes the reading.
     */
    @Test void theSkyCanBeAskedAbout() throws Exception {
        for (String phrase : new String[]{"what season is it", "which season is it", "what time of year is it",
                                          "how cold is it", "how warm is it", "how hot is it",
                                          "what is the temperature", "what is the weather", "what's the weather",
                                          "how is the weather", "feel the air"})
            assertEquals("FEEL", classify(phrase), phrase);
        // Warming the body is an act, not a question, and must not have been swallowed by "how warm".
        assertEquals("WARM_BODY", classify("warm myself by the fire"));
        assertEquals("MEASURE", classify("weigh the stone"));
    }

    /**
     * #37 act four. Both of these sit in classifyLegacy, which runs after the whole classify chain, so they can
     * only catch what would otherwise have reached UNKNOWN. Asking where you are is answered by the survey that
     * OBSERVE already writes; a write verb with nothing to set down is a failure to WRITE, not a failure to make
     * something, and writeOrDraw already refuses it in its own words.
     */
    @Test void askingWhereYouAreAndWritingWithoutWordsBothReachSomething() throws Exception {
        for (String phrase : new String[]{"where am i", "where do i stand"})
            assertEquals("OBSERVE", classify(phrase), phrase);
        // "what is this place" was already claimed by EXAMINE earlier in the chain, which answers it properly —
        // classifyLegacy never sees it. Asserted as it behaves, so the rule above is not credited with it.
        assertEquals("EXAMINE", classify("what is this place"));
        for (String phrase : new String[]{"write down what happened today", "write in my journal", "inscribe it on the stone"})
            assertEquals("WRITE", classify(phrase), phrase);
        // Sketching a map is its own act and must not have been taken by the bare write rule.
        assertEquals("SKETCH_MAP", classify("make a map of this place"));
        // And writing WITH content keeps the colon route it always had.
        assertEquals("WRITE", classify("write: the river runs east"));
    }

    /**
     * #37 act five. Reaping answered to "reap", "the crop" and "the field", and to nothing a person would call
     * the thing standing in the field. The article does the work: "the wild grain" does not contain "the grain",
     * so foraging keeps its phrase. Taking it would have broken foraging in order to fix farming.
     */
    @Test void youCanReapWhatYouSowedWithoutBreakingForaging() throws Exception {
        for (String phrase : new String[]{"harvest the grain", "harvest my grain", "bring in the grain", "reap the grain", "harvest the crop"})
            assertEquals("HARVEST_CROP", classify(phrase), phrase);
        // The half that must not move: foraging wild grain off the ground is not reaping a sown stand.
        assertEquals("GATHER_PLANT", classify("harvest the wild grain"));
        assertEquals("GATHER_PLANT", classify("gather wild grain"));
    }

    /**
     * #37 act five: the tree nouns had "a tree" and "trees" but nothing for "an apple tree", which contains
     * neither. plantTree grows oak and pine only, and says so -- a better answer than a crafting miss, because
     * it names what can actually be put in the ground. Felling must still be felling.
     */
    @Test void aTreeNamedInTheSingularIsStillATree() throws Exception {
        for (String phrase : new String[]{"plant an apple tree", "plant a tree", "plant an oak", "replant the tree"})
            assertEquals("PLANT_TREE", classify(phrase), phrase);
        assertEquals("FELL_TREE", classify("fell the tree"));
    }

    /**
     * #37 act seven, played in the words somebody would type without having read anything.
     *
     * <p>"go to sleep" was the worst of them: TRAVEL claims any "go to", and SLEEP declares that exact phrase in
     * classifyLegacy, which runs after the whole chain and so never got a look. Asking to lie down was answered
     * with "you cannot call the way to mind" — a travel failure, in reply to sleep.
     */
    @Test void theWordsForOrdinaryActsReachThem() throws Exception {
        // The wrong answer, and the phrase SLEEP always declared.
        assertEquals("SLEEP", classify("go to sleep"));
        assertEquals("SLEEP", classify("go to bed"));
        // Travelling must still travel — that is the half this could have broken.
        assertEquals("TRAVEL", classify("go to the river"));
        assertEquals("TRAVEL", classify("go to the high ground"));
        assertEquals("TRAVEL", classify("head back to camp"));

        // Asking after the weather in the other plain phrasing. #708 routed "what is the weather".
        assertEquals("FEEL", classify("check the weather"));
        assertEquals("FEEL", classify("check the sky"));

        // Getting out of the weather, said the shortest way.
        for (String phrase : new String[]{"go inside", "get inside", "go indoors", "get under a roof"})
            assertEquals("SHELTER_BODY", classify(phrase), phrase);
        assertEquals("SHELTER_BODY", classify("take shelter from the rain"));

        // Breathing a banked fire back up, which is how a fire is kept overnight.
        for (String phrase : new String[]{"blow on the embers", "fan the embers", "coax the embers back"})
            assertEquals("LIGHT_FIRE", classify(phrase), phrase);
        assertEquals("BANK_FIRE", classify("bank the fire for the night"), "banking is still banking");

        // Looking for water and drawing it are one act once there is water to draw.
        for (String phrase : new String[]{"find water", "find some water", "find a stream"})
            assertEquals("COLLECT_WATER", classify(phrase), phrase);
        // "look for water" belongs to SEARCH, which answers about what it finds, and must keep it.
        assertEquals("SEARCH", classify("look for water"));
    }

    /**
     * #37 act eight — hunting, trapping and the monsters, in the words a hunter would use.
     *
     * <p>Butchering answered only to the word "carcass". A Chronicle standing over what they had just killed and
     * naming it — "gut the deer" — reached nothing, the same way naming the crop missed HARVEST_CROP. The risk
     * in widening it is the fish: {@code gut_fish} carries a bare "gut" keyword, so fish must keep their own
     * process, and the animal nouns here are deliberately mammals only.
     */
    @Test void aHunterCanNameWhatTheyKilled() throws Exception {
        for (String phrase : new String[]{"gut the deer", "dress the boar", "quarter the elk", "skin the hare",
                                          "butcher the carcass", "harvest the animal"})
            assertEquals("HARVEST_CARCASS", classify(phrase), phrase);
        // Stalking is hunting, and reached nothing before.
        assertEquals("CONFRONT_WILDLIFE", classify("stalk the deer"));
        assertEquals("CONFRONT_WILDLIFE", classify("hunt the boar"));
    }

    /**
     * #37 act eight — keeping away from a monster's lair is the choice a sensible Chronicle makes about it, and
     * DISENGAGE knew retreat, flee and hide but none of the words for it. Watching one from cover is scouting,
     * which is the act that exists for exactly that.
     */
    @Test void aLairCanBeAvoidedAndWatched() throws Exception {
        for (String phrase : new String[]{"avoid the lair", "steer clear of the lair", "keep away from the den",
                                          "give it a wide berth"})
            assertEquals("DISENGAGE", classify(phrase), phrase);
        for (String phrase : new String[]{"watch the lair from cover", "observe the den", "study the lair from cover"})
            assertEquals("SCOUT", classify(phrase), phrase);
        // The halves that must not move: retreating is still retreating, and scouting a boundary is still that.
        assertEquals("DISENGAGE", classify("back away slowly"));
        assertEquals("SCOUT", classify("scout the escape route"));
    }

    /**
     * #37 act eight — bait is worms, and digging for it is what COLLECT_INSECTS does. "bait the trap" must not
     * be a dig, which it is not, because none of the gathering verbs appear in it.
     *
     * <p><b>Updated by #1026 (V502), and the behaviour it protected is unchanged.</b> This asserted LURE,
     * because when #37 was written there was no such thing as putting bait into a set — a lure on the ground
     * was the only thing "bait the trap" could usefully mean, and routing it there was right for that world.
     * There is a rebaiting act now, so the phrase reaches the set the player actually named; and when no set
     * of theirs stands on that ground, {@code resetTrap} declines and the act falls back to the lure exactly
     * as before. The old answer is kept for the case it was made about, rather than overruled.
     */
    @Test void diggingForBaitIsDiggingForWorms() throws Exception {
        assertEquals("COLLECT_INSECTS", classify("dig for bait"));
        assertEquals("COLLECT_INSECTS", classify("dig for worms"));
        assertEquals("RESET_TRAP", classify("bait the trap"),
            "baiting a trap is not a dig, and since #1026 it is the set's own bait rather than a lure");
        // The claim that has not moved: bait with no set named is a lure, and never a dig.
        assertEquals("LURE", classify("leave bait out to draw them"));
    }

    /**
     * #37 — a Java intent must not steal a material process's own keyword by matching a SUBSTRING of it.
     *
     * <p>There is a guard for Java-shadows-assembly and now one for a process being reachable inside the
     * matcher, but nothing guarded this. An audit of all 2,080 substantial process keywords found 66 claimed by
     * a Java intent before the matcher ever saw them, and the worst were pure substring accidents:
     *
     * <ul>
     *   <li>{@code "pee"} inside <b>peel</b> — "peel the rushes" made the Chronicle urinate. Eight keywords.</li>
     *   <li>a bare {@code "lid"} inside the NAME of the lidded basket — making one closed a container.</li>
     *   <li>{@code "sleep"} inside <b>sleeping mat</b> — weaving one went to sleep.</li>
     *   <li>{@code "stretch"} — stretching a HIDE is leatherwork, not a body loosening its limbs.</li>
     *   <li>{@code "wound"} inside <b>woundwort</b> — making the poultice bound a wound instead.</li>
     *   <li>and the costliest: "build a bloomery furnace" went to CRAFT_WORKSTATION, which answered with a
     *       workbench's branches and fibre when a furnace wants clay. Both smelt_copper and alloy_bronze name
     *       that station, so nothing metal was reachable by the phrase the furnace itself declares.</li>
     * </ul>
     *
     * <p>Nineteen recovered, 66 down to 47. The remainder is mostly EQUIP claiming an item's bare name, which is
     * defensible, and is left for a follow-up rather than swept in here.
     */
    @Test void aJavaIntentDoesNotStealAProcessBySubstring() throws Exception {
        // Every one of these is a keyword some process declares, and must now fall through to the matcher.
        // UNKNOWN from classify() IS that fall-through: PROCESS_MATERIAL is assigned later, in the dispatch,
        // once the matcher has actually resolved the phrase. A Java intent name here would mean it was stolen.
        for (String phrase : new String[]{"peel the rushes", "sleeping mat", "stretch the hide",
                                          "woundwort dressing", "build a bloomery furnace", "basket with a lid",
                                          "make a lidded basket"})
            assertEquals("UNKNOWN", classify(phrase, true), phrase);

        // And the acts those intents exist for must still be those acts. This is the half that matters.
        assertEquals("URINATE", classify("urinate"));
        assertEquals("URINATE", classify("go and pee"));
        assertEquals("SLEEP", classify("go to sleep"));
        assertEquals("STRETCH", classify("stretch my legs"));
        assertEquals("TREAT_WOUND", classify("bind the wound"));
        assertEquals("CRAFT_WORKSTATION", classify("build a workbench"));
        assertEquals("CRAFT_BASKET", classify("weave a basket"));
        assertEquals("CLOSE_CONTAINER", classify("put the lid on the pot"));
    }

    /**
     * Going somewhere, which is the thing a player does most often, and the axis nobody had swept (#37).
     *
     * <p>Forty-two sentences about movement and place: <b>26 reached nothing</b>. Two of them are fixed here.
     *
     * <p><b>"head east" reached NOTHING</b> while "go north", "walk south" and "go west" all worked. The move
     * rule knows walk/travel/go/move; "head" was only ever read as part of "head to" and "head for", which are
     * TRAVEL's and want a PLACE rather than a bearing — so one of the commonest ways of saying the commonest
     * thing a player does fell between the two rules and out of the bottom.
     *
     * <p><b>And a KIND of ground could be asked for and never found.</b> {@code planTravel} only knows places the
     * Chronicle has NAMED and can locate, so "which way is the water" had nothing to answer it, though the
     * neighbouring biomes, their elevations and the grid offsets were all sitting in {@code world_chunk}.
     */
    @Test void goingSomewhereAndAskingTheWay() throws Exception {
        // A bearing with any of the verbs for setting off.
        assertEquals("MOVE", classify("head east"));
        assertEquals("MOVE", classify("head north"));
        assertEquals("MOVE", classify("heading south"));
        assertEquals("MOVE", classify("set out west"));
        assertEquals("MOVE", classify("strike out north"));
        // The ones that already worked, which the new rule must not disturb.
        assertEquals("MOVE", classify("go north"));
        assertEquals("MOVE", classify("walk south"));
        assertEquals("MOVE", classify("go west"));
        assertEquals("MOVE", classify("wade north"));

        // A PLACE is still a journey, not a step. This is the distinction the new rule is gated on.
        assertEquals("TRAVEL", classify("head for the high ground"));
        assertEquals("TRAVEL", classify("head back to camp"));
        assertEquals("TRAVEL", classify("go to the old oak"));

        // Asking the way to a kind of ground.
        assertEquals("WHICH_WAY", classify("which way is the water"));
        assertEquals("WHICH_WAY", classify("which way to the woods"));
        assertEquals("WHICH_WAY", classify("where is the nearest high ground"));
        assertEquals("WHICH_WAY", classify("what direction is the sea"));
        assertEquals("WHICH_WAY", classify("how far is the river"));
        assertEquals("WHICH_WAY", classify("is there open ground near here"));
        assertEquals("WHICH_WAY", classify("any marsh nearby"));

        // A bearing on the SUN is not a bearing on the country, and the sky keeps its own questions. This is
        // what gating on a named kind of ground buys: the two rules cannot reach each other's sentences.
        assertEquals("READ_THE_SKY", classify("which way is north"));
        assertEquals("READ_THE_SKY", classify("take a bearing"));
        assertEquals("READ_THE_SKY", classify("what time is it"));
        // And measuring a THING is still measuring. "how far is" only asks the way when it asks about ground.
        assertEquals("MEASURE", classify("how far is the hut"));
        assertEquals("MEASURE", classify("how long is this plank"));
    }

    /**
     * The game could JUDGE a crossing and not make one (#37).
     *
     * <p>{@code can I get across here} answered in detail — the load you carry, a ford in the bottom, a laid way
     * pegged out over the fen — and <b>every verb for actually doing it reached nothing</b>: wade across, swim
     * across, cross to the other side, ford the stream. A crossing names the WATER rather than a bearing, and
     * the move rule wanted a bearing, so the one sentence the judgement invites was the one nobody could say.
     *
     * <p>The act now finds the water with the same query the judgement uses, so the two can never disagree about
     * what is there: one side and it crosses, more than one and it asks which, none and it says so.
     */
    @Test void aCrossingNamesTheWaterRatherThanABearing() throws Exception {
        assertEquals("MOVE", classify("wade across"));
        assertEquals("MOVE", classify("swim across"));
        assertEquals("MOVE", classify("cross to the other side"));
        assertEquals("MOVE", classify("cross the fen"));
        assertEquals("MOVE", classify("ford the stream"));
        assertEquals("MOVE", classify("wade over"));
        // With a bearing it was already a move, and still is.
        assertEquals("MOVE", classify("wade north"));
        assertEquals("MOVE", classify("swim east"));
        // Judging whether you COULD is a different question and keeps its own rule.
        assertEquals("JUDGE_CROSSING", classify("can I get across here"));
        assertEquals("JUDGE_CROSSING", classify("is it safe to cross"));

        // "cross" sits inside crossbar, crossing and crosswise, and this project has shipped the substring
        // defect four times. None of these is a sentence about wading a fen.
        assertNotEquals("MOVE", classify("make a crossbar"));
        assertNotEquals("MOVE", classify("cross my arms"));
        assertEquals("UNKNOWN", classify("peel the rushes", true), "and a process keyword is still the matcher's");
    }

    /**
     * Your own tracks are not quarry (#37).
     *
     * <p>{@code object_transition} has recorded the direction, the from and the to of every move since the table
     * existed, and nothing had ever read it for this: "retrace my steps" and "go back the way I came" reached
     * nothing, and <b>"follow my own tracks back" answered TRACK</b> — which hunts animal sign, so a player
     * asking to go back the way they came was shown <i>"feathers caught in the low growth"</i>.
     */
    @Test void yourOwnTracksAreNotQuarry() throws Exception {
        assertEquals("MOVE", classify("retrace my steps"));
        assertEquals("MOVE", classify("go back the way I came"));
        assertEquals("MOVE", classify("follow my own tracks back"));
        assertEquals("MOVE", classify("back the way we came"));
        // Hunting keeps every sentence that is about an animal's sign, which is all of its own.
        assertEquals("TRACK", classify("look for tracks"));
        assertEquals("TRACK", classify("follow the trail"));
        assertEquals("TRACK", classify("read the ground"));
        assertEquals("TRACK", classify("find the spoor"));
        // And a journey to a place is still a journey. "back to camp" is TRAVEL's and always worked.
        assertEquals("TRAVEL", classify("head back to camp"));
    }

    /**
     * The fire, which a Chronicle tends more often than anything but walking (#37, V406).
     *
     * <p>Forty-four sentences about getting one going, keeping it, killing it and asking after it:
     * <b>30 reached nothing</b>. The shape was the same every time — a rule that wanted the word "fire" beside
     * the verb, while a person standing over one says "it", or talks about the wood.
     *
     * <pre>
     *   light a fire      WORKED      start a fire / make a fire / kindle a fire   NOTHING
     *   stoke the fire    WORKED      put more wood on                            NOTHING
     *   put the fire out  WORKED      smother it / kick it out                    NOTHING
     *   bank the fire     WORKED      bank it for the night / damp it down        NOTHING
     * </pre>
     *
     * <p>And nothing could ask after it at all, over {@code fire_state.fuel_minutes} — the burning time
     * remaining to the minute, which the tick counts down every turn and the body reads for warmth.
     */
    @Test void theFireAnswersToTheWordsPeopleUseAboutIt() throws Exception {
        // Getting one going.
        assertEquals("LIGHT_FIRE", classify("light a fire"), "which always worked");
        assertEquals("LIGHT_FIRE", classify("start a fire"));
        assertEquals("LIGHT_FIRE", classify("make a fire"));
        assertEquals("LIGHT_FIRE", classify("kindle a fire"));
        assertEquals("LIGHT_FIRE", classify("get a fire going"));
        assertEquals("LIGHT_FIRE", classify("strike a spark"));
        assertEquals("LIGHT_FIRE", classify("light the tinder"));

        // Keeping it, including the phrasings that name the WOOD instead of the fire.
        assertEquals("FEED_FIRE", classify("feed the fire"), "which always worked");
        assertEquals("FEED_FIRE", classify("stoke the fire"));
        assertEquals("FEED_FIRE", classify("put more wood on"));
        assertEquals("FEED_FIRE", classify("build the fire up"));
        assertEquals("FEED_FIRE", classify("throw another branch on"));

        // Banking it and killing it, including the ones that say "it".
        assertEquals("BANK_FIRE", classify("bank the fire"), "which always worked");
        assertEquals("BANK_FIRE", classify("bank it for the night"));
        assertEquals("BANK_FIRE", classify("damp it down"));
        assertEquals("EXTINGUISH_FIRE", classify("put the fire out"), "which always worked");
        assertEquals("EXTINGUISH_FIRE", classify("smother it"));
        assertEquals("EXTINGUISH_FIRE", classify("kick it out"));

        // Asking after it.
        assertEquals("CHECK_FIRE", classify("is the fire still going"));
        assertEquals("CHECK_FIRE", classify("how long will it burn"));
        assertEquals("CHECK_FIRE", classify("will it last the night"));
        assertEquals("CHECK_FIRE", classify("is there enough wood"));
        assertEquals("CHECK_FIRE", classify("how much firewood have I got"));
        assertEquals("CHECK_FIRE", classify("is it safe to leave it burning"));

        // Warming yourself AT it is not asking after it, and getting nearer is the same act as sitting by it.
        assertEquals("WARM_BODY", classify("sit by the fire"), "which always worked");
        assertEquals("WARM_BODY", classify("move closer to the fire"));

        // THE RULES THESE MUST NOT TAKE. The fire-tool crafts run earlier and keep their own sentences; the pit
        // is claimed later and is excluded by name; and a hearth described rather than named is still the pit.
        assertEquals("CRAFT_FIRE_KIT", classify("make a fire kit"));
        assertEquals("CRAFT_FIRE_TOOL", classify("carve a fire bow"));
        assertEquals("CRAFT_TINDER", classify("prepare a tinder bundle"));
        assertEquals("BUILD_FIRE_PIT", classify("build a fire pit"));
        assertEquals("BUILD_FIRE_PIT", classify("ring the fire with stones"));
        // And gathering fuel is gathering, not feeding — "enough" and "how much" are questions about the wood.
        assertEquals("GATHER_BRANCHES", classify("gather more wood"));
        assertEquals("GATHER_BRANCHES", classify("gather wood"));
        assertEquals("GATHER_BRANCHES", classify("gather fuel"));
        assertEquals("GATHER_BRANCHES", classify("get some firewood"));
        // "wood" sits inside "wooden" and "woodland": making a wooden thing is the matcher's, not a gather.
        assertEquals("UNKNOWN", classify("make a wooden bowl", true), "a wooden thing is made, not gathered");
    }

    /**
     * Tool care, mending, and a question that built a hut (#37).
     *
     * <p>35 sentences about keeping an edge, mending, and whether what you built is still standing: <b>16
     * reached nothing</b>, and two of the nineteen that answered answered wrongly.
     *
     * <p><b>The worst wrong answer this project has found, because it is the only one that left something
     * behind:</b> {@code is the lean-to still good} → START_LEAN_TO, <i>"You mark out a low shelter frame
     * against the weather."</i> Asked whether their shelter was sound, the player had a new frame marked out for
     * them. {@code classifyLeanTo} ends in a default branch and a question with no building verb fell into it.
     *
     * <p>And {@code hone the blade} / {@code whet the blade} reached the material matcher, which offered to
     * <b>forge a bronze knife</b> — asked to put an edge back on what they hold, the player was offered a new one.
     */
    @Test void askingAboutAThingIsNotBuildingOrForgingIt() throws Exception {
        // THE QUESTION MUST NOT BUILD. Every one of these is a question about a lean-to.
        for (String asked : new String[]{"is the lean-to still good", "is the lean-to sound",
                                         "how is the lean-to", "will the lean-to hold",
                                         "does the lean-to still stand", "what state is the lean-to in"})
            assertNotEquals("START_LEAN_TO", classify(asked),
                "\"" + asked + "\" is a question, and must not put a frame on the ground");
        assertEquals("TAKE_STOCK_OF_CAMP", classify("is the lean-to still good"));
        assertEquals("TAKE_STOCK_OF_CAMP", classify("is the shelter sound"));
        assertEquals("TAKE_STOCK_OF_CAMP", classify("how is the shelter"));

        // ...and the ACTS on a lean-to all keep their own, which is the half that must not break.
        assertEquals("WORK_LEAN_TO", classify("build a lean-to"));
        assertEquals("WORK_LEAN_TO", classify("work on the lean-to"));
        assertEquals("REPAIR_LEAN_TO", classify("repair the lean-to"));
        assertEquals("ABANDON_LEAN_TO", classify("abandon the lean-to"));
        assertEquals("RESUME_LEAN_TO", classify("resume the lean-to"));

        // Putting an edge back on, by every word for it.
        assertEquals("REPAIR_ITEM", classify("sharpen the knife"), "which always worked");
        assertEquals("REPAIR_ITEM", classify("hone the blade"));
        assertEquals("REPAIR_ITEM", classify("whet the blade"));
        assertEquals("REPAIR_ITEM", classify("strop the knife"));
        assertEquals("REPAIR_ITEM", classify("grind the axe"));
        assertEquals("REPAIR_ITEM", classify("put an edge on the blade"));
        // Rehafting is mending: the head is sound and the handle has split.
        assertEquals("REPAIR_ITEM", classify("rehaft the axe"));
        assertEquals("REPAIR_ITEM", classify("replace the handle"));

        // HELD AS WORDS, and this is where it pays: "hone" sits inside HONEY and "whet" inside WHETHER. A
        // contains() would have made gathering honey a sharpening and a question about rain a sharpening too.
        assertNotEquals("REPAIR_ITEM", classify("gather honey"), "honey is not a hone");
        assertNotEquals("REPAIR_ITEM", classify("whether it will rain"), "whether is not a whet");
        assertNotEquals("REPAIR_ITEM", classify("eat the honeycomb"));

        // How a tool is standing up: use_count and condition_state are on every item.
        assertEquals("TAKE_STOCK_OF_GEAR", classify("how worn is the knife"), "which always worked");
        assertEquals("TAKE_STOCK_OF_GEAR", classify("is the knife blunt"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("how sharp is the axe"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("how much use is left in it"));

        // Whether the night is survivable is the body's own question.
        assertEquals("SENSE_BODY", classify("will I be warm enough tonight"));
        assertEquals("SENSE_BODY", classify("am I dry"));
        // And lying down is sleeping, which "lie down to sleep" always was.
        assertEquals("SLEEP", classify("lie down"));
        assertEquals("SLEEP", classify("lie down to sleep"));
    }

    /**
     * #108 V410: the stall, the stable, the tack room and the harness rack are raised through the assembly
     * matcher. Every keyword each one declares is replayed here, bare and in a sentence, because the integration
     * guard that replays all 500-odd of them needs Docker and fifty minutes.
     *
     * <p>Three words were already owned and had to be worked around rather than discovered in CI:
     *
     * <ul>
     *   <li><b>"pen"</b> belongs to BUILD_PEN, so none of these may contain it — the #513 trap, which already
     *       cost six structures once;</li>
     *   <li><b>"rack"</b> belongs to CRAFT_SHELF, whose exclusion list already names the drying, fuel, wood,
     *       firewood, log, kindling, hay, fodder and smoke racks. The harness, yoke and tack racks are the tenth,
     *       eleventh and twelfth, added in the same place for the same reason;</li>
     *   <li><b>"harness"</b> and <b>"yoke"</b> belong to JUDGE_HAULAGE, but only beside a vehicle or a team — so
     *       a rack to hang one on is free, while harnessing an actual beast to an actual cart must stay exactly
     *       what it was. Both halves are asserted.</li>
     * </ul>
     */
    @Test void theWorkingAnimalsStallAndItsGearAreRaisedNotCrafted() throws Exception {
        for (String phrase : new String[]{
                // the stall — the structure that carries holds_an_animal_still for a draft beast
                "build a draft animal stall", "raise a draft animal stall", "build a draft stall",
                "raise a draft stall", "build a handling stall", "build a handling bay",
                "draft animal stall", "draft stall", "handling stall", "handling bay",
                // the stable
                "build a stable", "raise a stable", "build a horse stable", "raise a horse stable",
                "build the stables", "horse stable", "stables",
                // the tack room
                "build a tack room", "raise a tack room", "build a tack store", "build a harness room",
                "tack room", "tack store", "harness room",
                // and the rack, which had to be named in CRAFT_SHELF's exclusion list to get here at all
                "build a harness rack", "raise a harness rack", "build a yoke rack", "raise a yoke rack",
                "build a tack rack", "harness rack", "yoke rack", "tack rack",
                "work on the stable", "work on the harness rack"})
            assertEquals("UNKNOWN", classify(phrase), phrase);

        // The vocabulary these brush against must be unharmed. A shelf is still a shelf and a pen still a pen.
        assertEquals("CRAFT_SHELF", classify("build a shelf"));
        assertEquals("CRAFT_SHELF", classify("make some shelves"));
        assertEquals("BUILD_PEN", classify("build a pen"));
        assertEquals("BUILD_PEN", classify("build a paddock"));

        // And harnessing a beast to a cart is still that — the half of JUDGE_HAULAGE's vocabulary that a rack
        // must not take. If the exclusion above were written as a bare "!contains(harness)" this would break.
        assertEquals("JUDGE_HAULAGE", classify("harness the oxen to the cart"));
        assertEquals("JUDGE_HAULAGE", classify("yoke the beasts to the sledge"));
    }

    /**
     * #108 V428: a pen that names its own job steps aside from BUILD_PEN so the matcher can reach the structure
     * that does that job — the sick-animal shelter for a quarantine pen, the bull isolation yard for a boar or
     * bull pen. A generic pen is still a generic pen, and a pig pen, a paddock and a calving pen still get one.
     */
    @Test void aPenThatNamesItsJobReachesTheStructureForIt() throws Exception {
        for (String phrase : new String[]{"build a quarantine pen", "quarantine pen", "build a boar pen",
                "build a boar isolation pen", "build a bull pen", "boar pen", "bull pen"})
            assertEquals("UNKNOWN", classify(phrase), phrase);
        for (String phrase : new String[]{"build a pen", "build a pig pen", "build a paddock",
                "build an exercise paddock", "build a calving pen", "make a goat pen"})
            assertEquals("BUILD_PEN", classify(phrase), phrase);
        // The boar outside a pen is still a beast to face, not a thing to build.
        assertEquals("CONFRONT_WILDLIFE", classify("hunt the boar"));
    }

    /**
     * A word is not a substring (#37, found while building #108's stall).
     *
     * <p>CRAFT_DESK matched a bare {@code contains("table")} and CRAFT_SHELF a bare {@code contains("rack")}.
     * "table" sits inside <b>stable, portable, comfortable, suitable, notable</b>; "rack" sits inside <b>track</b>
     * and <b>racket</b>. So an ordinary family of sentences got a confidently wrong answer:
     *
     * <pre>
     *   make a comfortable bed          -> CRAFT_DESK
     *   construct a portable windbreak  -> CRAFT_DESK
     *   build a notable marker          -> CRAFT_DESK
     *   build a portable shelter        -> CRAFT_DESK
     *   build a stable                  -> CRAFT_DESK   (how it was found)
     *   build a track                   -> CRAFT_SHELF  (a laid track is a real staged structure here)
     * </pre>
     *
     * <p>This is the same lesson as "hone" inside <i>honey</i> and "whet" inside <i>whether</i>, and it is the
     * reason the fix is held both ways: every real craft phrase must still reach its own intent, or the cure is
     * worse than the disease.
     */
    /**
     * A bed is three things (#37): somewhere to sleep, ground for a crop, and litter for an animal.
     *
     * <p>Two of the three had rules. The animal's had none, so the whole phrase fell through to
     * {@code classifyLegacy}'s SLEEP rule and <b>the keeper who settled their animals for the night went to
     * sleep themselves</b> — hours of game time gone and the stock still unbedded. And the sleeping sense was
     * gated on the literals {@code "a bed"} / {@code "the bed"}, which an adjective defeats outright.
     *
     * <p>Swept 27 sentences across the three senses: 3 answered wrongly, 6 reached nothing. Now 0 and 0.
     *
     * <p>The order is what makes it safe, and it is asserted here rather than assumed: the animal's litter is
     * settled first, then the crop's ground by TILL_GROUND, and only what survives both reaches MAKE_BED. So the
     * same four words mean three different jobs depending on the noun beside them.
     */
    /**
     * Three features that worked and could not be asked for in the words a person uses (#37).
     *
     * <p>Found by sweeping the classifier for short {@code contains("…")} nouns that sit inside longer English
     * words — the audit that turned up `build a stable` → CRAFT_DESK. That sweep found <b>no further substring
     * collisions</b>, which is the negative result worth having; what it did turn up was this, three times over:
     * <b>the canonical phrasing worked, refused correctly, and the natural phrasing reached nothing.</b>
     *
     * <pre>
     *   boil water             -> "There is no fire burning here to boil water over."   heat the water  -> nothing
     *   coppice the hazel      -> "There is no wood here to coppice."                   prune the branches -> nothing
     *   how worn is the knife  -> "The chert knife is sound..."                          my shoe is worn -> nothing
     * </pre>
     *
     * <p>In every case the work and its refusal were already right; only the words were missing. The third was
     * the worst of them, because it was not a phrasing gap but a <b>vocabulary of four</b>: the rule asked for
     * "worn" beside `the axe`, `the knife`, `the blade` or `my tool`, so every garment, vessel and cord in the
     * game was outside it. That one is fixed by asking the catalogue what the Chronicle actually carries, as
     * minerals and stock already do, rather than by adding a fifth noun.
     */
    @Test void theWorkWasThereAndTheWordsWereNot() throws Exception {
        // I. Heating water IS boiling it, to a person with a pot and a fire.
        assertEquals("BOIL_WATER", classify("boil water"), "which always worked");
        assertEquals("BOIL_WATER", classify("heat the water"));
        assertEquals("BOIL_WATER", classify("warm the water"));
        assertEquals("BOIL_WATER", classify("heat some water"));
        // ...but heating is not always about water. Stones for a pit oven are their own work.
        assertEquals("UNKNOWN", classify("heat some stones"), "a process, not a kettle");

        // II. Pruning and trimming are coppicing. "pollard" is a term of art and was already in; the two words
        // anyone would actually reach for were not.
        assertEquals("COPPICE", classify("coppice the hazel"), "which always worked");
        assertEquals("COPPICE", classify("prune the branches"));
        assertEquals("COPPICE", classify("trim the branches"));
        assertEquals("COPPICE", classify("cut back the willow"));
        // Gated on the wood, so trimming anything else stays with its own work.
        assertEquals("UNKNOWN", classify("trim the wick"), "a lamp, not a tree");

        // III. The gear-condition question, for anything carried rather than for four nouns.
        assertEquals("TAKE_STOCK_OF_GEAR", classify("how worn is the knife"), "which always worked");
        assertEquals("TAKE_STOCK_OF_GEAR", classify("my shoe is worn"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("check my shoes"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("is my shirt still in good order"));
        // And the neighbours it must not take: mending one is repair, taking it off is unequipping.
        assertEquals("REPAIR_ITEM", classify("mend my shoe"));
        assertEquals("UNEQUIP", classify("take off my shoes"));
        // A thing not carried is not something whose condition can be asked after.
        assertEquals("UNKNOWN", classify("is the millstone worn"), "nothing of yours");
        // AND THE LIMIT OF THE FIX, asserted so nobody mistakes it for covered: this asks the catalogue what the
        // Chronicle holds, so it answers to the game's OWN word for a thing and not to a synonym. The arrival kit
        // holds shoes; a player who says "boots" still reaches nothing. That is a vocabulary question for the
        // catalogue to answer, and adding a synonym list here would rebuild the hand-kept list this replaced.
        assertEquals("UNKNOWN", classify("check my boots"), "the game has shoes, not boots — recorded on #37");
    }

    /**
     * The water chain, end to end (#37) — a Chronicle drinks every day and dies without it.
     *
     * <p>Swept 40 sentences across the whole chain: finding water, judging it, drawing it, making it safe,
     * drinking it, carrying it, emptying it. <b>16 reached nothing or answered wrongly. Now 4</b>, and those four
     * want catalogue content rather than routing (catching rain, letting silt settle).
     *
     * <p>The sharpest was the fourth appearance of a shape this project keeps finding:
     *
     * <pre>
     *   is my waterskin full  ->  "Make a waterskin turns on a cutting edge, and there is none within reach."
     * </pre>
     *
     * <b>Asking about a thing is not making it</b> — after the lean-to question that built a hut, the trap
     * question that set a trap, and the snare question that worked a snare. The process matcher took the noun and
     * offered to make the very thing being asked after.
     *
     * <p>And a root cause worth more than the phrasings: {@code containerNoun} listed every dry container in the
     * game — basket, pouch, sack, crate, chest, quiver — and <b>not one thing you carry liquid in</b>. So a
     * waterskin was not a container, and `empty the waterskin` reached nothing while the same sentence about a
     * basket worked.
     */
    /**
     * One phrase, three subjects, and a precedence fault that gave the wrong one (#37).
     *
     * <p>The camp stocktake was written as
     *
     * <pre>
     *   if( GROUP_A || GROUP_B &amp;&amp; !animal &amp;&amp; !beast &amp;&amp; !herd &amp;&amp; !flock &amp;&amp; !namesAKeptAnimal )
     * </pre>
     *
     * and <b>{@code &&} binds tighter than {@code ||}</b>, so every one of those exclusions applied to GROUP_B
     * alone. They were written for the whole rule. The half they never reached is the stocktaking half:
     *
     * <pre>
     *   take stock of the animals  ->  TAKE_STOCK_OF_CAMP, an account of your lean-to
     *   take stock of the herd     ->  the same
     *   is the animal sound        ->  correctly declined — which is what proved the split
     * </pre>
     *
     * <p>A keeper asking after their animals was told about their shelter, by a guard that was already there and
     * silently governed only one branch. The rule is named locals now, which is how the two earlier paren faults
     * in this method were settled. Fixing it left the sentence reaching nothing, so the herd reading was given
     * the phrase as well — demanding a <b>real</b> animal word, because the subject gate counts the bare word
     * "stock", which every one of these sentences contains whether it means the camp or the herd.
     */
    @Test void takingStockOfWhat() throws Exception {
        assertEquals("CHECK_STOCK", classify("take stock of the animals"));
        assertEquals("CHECK_STOCK", classify("take stock of the herd"));
        assertEquals("CHECK_STOCK", classify("take stock of the flock"));
        assertEquals("CHECK_STOCK", classify("taking stock of the animals"));
        assertEquals("CHECK_STOCK", classify("take stock of the goats"));
        assertEquals("SENSE_BODY", classify("take stock of myself"));
        // The two that must keep working, and the one whose correct refusal exposed the fault.
        assertEquals("TAKE_STOCK_OF_CAMP", classify("take stock of the camp"), "which always worked");
        assertEquals("TAKE_STOCK_OF_CAMP", classify("is the shelter sound"), "and so did this");
        assertEquals("UNKNOWN", classify("is the animal sound"), "the exclusion that did reach its branch");
    }

    /**
     * The body, asked after in the words a person uses (#37).
     *
     * <p>Swept 41 sentences: how you are, the wound, cold and wet, rest and illness. The body chain was in far
     * better shape than the water chain — WARM/DRY/COOL/SHELTER_BODY and most of TREAT_WOUND already worked — and
     * 12 still reached nothing or the wrong thing.
     *
     * <p>The gaps all had the same shape: <b>a literal phrasing was in and its obvious twin was not.</b>
     * "how tired" was in and "am I tired" was not; "am I cold" was in and "am I hungry" was not; "staunch" was in
     * and "stop the bleeding" was not. <b>hours_without_food</b> drives starvation exactly as
     * <b>hours_without_water</b> drives thirst, and fixing thirst without hunger would have been the same defect
     * with a different column.
     */
    @Test void theBodyAnsweredInPlainWords() throws Exception {
        // Hunger and thirst, the two columns that kill a Chronicle.
        assertEquals("SENSE_BODY", classify("am i hungry"));
        assertEquals("SENSE_BODY", classify("how hungry am i"));
        assertEquals("SENSE_BODY", classify("am i thirsty"));
        // Tiredness, shivering, sickness, and the general question.
        assertEquals("SENSE_BODY", classify("am i tired"));
        assertEquals("SENSE_BODY", classify("i am shivering"));
        assertEquals("SENSE_BODY", classify("i feel sick"));
        assertEquals("SENSE_BODY", classify("what is wrong with me"));
        // The wound AS A QUESTION rather than as work — asking is not dressing, the same shape as the lean-to.
        assertEquals("SENSE_BODY", classify("check the wound"));
        assertEquals("SENSE_BODY", classify("is the wound healing"));
        // ...and the wound as work, which must stay work.
        assertEquals("TREAT_WOUND", classify("bind the wound"), "which always worked");
        assertEquals("TREAT_WOUND", classify("stop the bleeding"));
        assertEquals("TREAT_WOUND", classify("put a poultice on it"));
        assertEquals("TREAT_WOUND", classify("bandage my arm"));
        // The neighbours, unchanged.
        assertEquals("WARM_BODY", classify("warm myself"));
        assertEquals("DRY_BODY", classify("dry off"));
        assertEquals("SHELTER_BODY", classify("get out of the wind"));
        assertEquals("REST", classify("rest"));
        // A poultice ON A BEAST is husbandry, and the noun is the whole of the difference.
        assertEquals("TEND_ANIMAL", classify("put a poultice on the ewe"));
    }

    /**
     * The food chain, and a complete subsystem nobody could ask about (#37).
     *
     * <p>Swept 36 sentences: finding food, cooking it, eating it, keeping it, counting it. The cooking and
     * preserving half is in good order — `smoke the meat`, `dry the meat`, `salt the meat` and `bake bread` all
     * reach their material process and refuse by naming exactly what is missing, and `cook supper` even asks
     * which dish is meant. <b>The keeping half could not be asked at all.</b>
     *
     * <p>{@code foodStocktake} already answers every one of these precisely: per lot it reports the tier the food
     * keeps on and the span left in it — <i>"(cooked) with two days left in it"</i> — says <i>"gone over and not
     * safe"</i> for what is past, and warns <i>"they will sicken you if you try"</i>. The whole preservation
     * subsystem is wired, RAW through SALTED. The rule reaching it listed literals that covered "the food", "the
     * meat" and "it", and nothing else:
     *
     * <pre>
     *   will it keep            -> answered     will this keep          -> nothing
     *   is the meat still good  -> answered     is this still good      -> nothing
     *   anything gone off       -> answered     has this gone off       -> nothing
     *                                           is the meat spoiled     -> nothing; "spoil" appeared
     *                                                                      nowhere in the rule
     *   how long will the food  -> answered     how long will this keep -> MEASURE, which answered about
     *                                                                      THE DARK: "it is too dark to see
     *                                                                      the fine of it" — a wrong answer
     * </pre>
     */
    /**
     * The clothing and warmth chain (#37) — a Chronicle freezes without it.
     *
     * <p>Swept 37 sentences: making garments, wearing them, asking after their state, being cold, drying them.
     * <b>15 reached nothing or the wrong thing. Now 2</b>, and those two are a data gap recorded on the issue.
     *
     * <p>The worst was a question answered by doing the thing — the fifth time this project has found that shape:
     *
     * <pre>
     *   what am I wearing  ->  EQUIP
     * </pre>
     *
     * <b>"wearing" contains "wear"</b>, so the equip rule claimed it by substring — and EQUIP puts on the FIRST
     * wearable it finds. With everything already worn it answered *"you have nothing unequipped that can be worn
     * or wielded"*; with a spare garment to hand it would have put it on. Asking what you are dressed in is a
     * reading, and the gear reading already walks the kit and reports its condition.
     *
     * <p>The rest were the familiar shape — a literal phrasing in, its plain twin out: `am I cold` reached the
     * body and `I am cold` reached nothing; `am I wet` reached it and `is my cloak wet` did not; `dry my clothes`
     * worked and `dry the cloak by the fire` did not; `put on everything I have` worked and `get dressed` did not.
     */
    /**
     * Taking the stock to water or to grass (#106) — the player-side half of a model that already worked.
     *
     * <p>Thirst and hunger both fall by <b>where the keeper stands</b>: both ticks read the bond's
     * {@code chronicle_id}'s chunk, not the animal's, so a kept herd already goes where its keeper goes. Nothing
     * about the following was missing. What reached nothing was the <b>saying</b> of it — six of nine phrasings,
     * including the three plainest.
     *
     * <p>So it is a MOVE, and the ground names the bearing exactly as it does for a crossing or a climb.
     *
     * <p><b>Placed ahead of the welfare and feeding rules, which is what makes it work.</b> On the first cut it
     * sat after them, and `put the animals out to graze` was still answered by FEED_ANIMAL ("none of your animals
     * is hungry") while `lead the stock to water` got the welfare reading — a reading in answer to a request to
     * ACT. Measured, not assumed: the live replay showed both, which is why the rule moved.
     */
    @Test void takingTheStockToWaterOrGrass() throws Exception {
        for (String p : new String[]{"take the stock to water", "drive the herd to the stream",
                                     "move the animals to fresh grass", "take the goats to grass",
                                     "lead the stock to water", "put the animals out to graze",
                                     "walk the cattle to the pool", "turn the sheep out to pasture"})
            assertEquals("MOVE", classify(p), p);

        // THE NEIGHBOURS, which must keep their own answers. A drive names a DESTINATION; these do not, and
        // `tie up the goat` in particular is the restraint reading — once the worst wrong answer in this project,
        // so it is held here too.
        assertEquals("CHECK_STOCK", classify("water the stock"), "the welfare reading, not a drive");
        assertEquals("CHECK_STOCK", classify("check on the goats"));
        assertEquals("CHECK_STOCK", classify("tie up the goat"), "the restraint answer");
        assertEquals("FEED_ANIMAL", classify("feed the stock"), "hand-feeding is not grazing");

        // And a crossing is still a crossing: the keeper getting OVER water, not bringing stock TO it.
        assertEquals("MOVE", classify("wade across"));
        assertEquals("JUDGE_CROSSING", classify("can i get across here"));
    }

    /**
     * The feet under the beast (#106, V414) — the last model gap on that ticket.
     *
     * <p>The asking already worked: `is he lame` and `is she limping` have always reached CHECK_STOCK, which
     * reports four real, maintained states and had nothing whatever to say about a foot. The ticket warned for
     * four comments that routing this to grooming would claim the COAT improved, which is a lie — so the verb
     * splits are asserted in both directions here.
     */
    /**
     * Fitting gear to a beast is a question about gear you own, not a recipe (#106).
     *
     * <p>Measured across 14 phrasings, nine reached nothing or something wrong — and the two worst were
     * answered by the recipe to MAKE a pack-saddle. The seventh "asking is not doing/making" on this project.
     *
     * <p>The answer already existed: {@code judgeHaulage} reports, per beast and by body size, whether the gear
     * you keep fits it. The ticket called this a missing fitted-to-this-beast STATE; it is a missing word.
     */
    @Test void theGearQuestionIsNotARecipe() throws Exception {
        for (String p : new String[]{"fit the pack saddle", "fit the pack saddle to the goat",
                                     "put the panniers on", "put the pack saddle on the ox",
                                     "does the harness fit", "fit the panniers",
                                     "is the harness the right size", "how much can the ox carry",
                                     "try the yoke on the ox"})
            assertEquals("JUDGE_HAULAGE", classify(p), p);

        // MAKING IS STILL MAKING, which is the whole hazard of a rule keyed on gear nouns. UNKNOWN is the
        // CORRECT answer here and not a miss: it is what reaches the material matcher, which then resolves the
        // recipe. Verified live on a booted backend, where all three come back PROCESS_MATERIAL.
        assertEquals("UNKNOWN", classify("make a pack saddle", true), "a craft must reach the material matcher");
        assertEquals("UNKNOWN", classify("make an ox-yoke", true));
        assertEquals("UNKNOWN", classify("make a leather harness", true));

        // AND PUTTING GEAR AWAY IS STORING IT. "put the" is broad, and the gear noun alone would have taken
        // this off the container rules that own it.
        assertEquals("STORE", classify("put the harness in the basket"));
        assertEquals("STORE", classify("store the harness"));

        // THE WELFARE QUESTION KEEPS THE BEAST, and the gear rule must not take it. "is the ox fit" asks after
        // the animal and reached nothing before this — the welfare words knew "how is" and "what state" and not
        // the plainest one a keeper says. The two rules share ONE gear vocabulary so they cannot drift apart on
        // which sentence is which.
        assertEquals("CHECK_STOCK", classify("is the ox fit"), "a beast's condition, not a strap's size");
        assertEquals("CHECK_STOCK", classify("is the ox in condition"));
        assertEquals("CHECK_STOCK", classify("how is the ox"), "which always worked");
        // ...and the hoof work from the same ticket is untouched by any of it.
        assertEquals("PARE_HOOVES", classify("pare the hooves"));
    }

    /**
     * Asking about the night, and the night itself (#37).
     *
     * <p>These live HERE, and not in the integration test that owns this behaviour, for a reason worth writing
     * down. Every one of the sleeping phrases does not merely route — it SLEEPS, eight hours a time. Asserting
     * five of them through the composer drained the shared world: forty hours of simulated time with nothing
     * drunk, Chronicles dying of thirst one after another, and eventually a sibling test in the same class
     * failing with "No living Chronicle exists" before it had asserted anything of its own.
     *
     * <p>A routing claim is pure over the text. It belongs where it can be made without a world to spend, which
     * is this reflective seam. The integration test keeps ONE real sleep, because that the act still performs is
     * a different claim and worth paying for once.
     */
    @Test void askingAboutTheNightIsNotSleeping() throws Exception {
        // The question forms, which used to reach SLEEP and sleep eight hours in answer to a question.
        assertEquals("SENSE_BODY", classify("did I sleep well"));
        assertEquals("SENSE_BODY", classify("how did I sleep"));
        assertEquals("SENSE_BODY", classify("I slept badly"));
        assertEquals("SENSE_BODY", classify("I slept well"));
        assertEquals("SENSE_BODY", classify("did I rest"));
        assertEquals("SENSE_BODY", classify("wake up"));

        // And the act itself, all five phrasings, at no cost at all. A Chronicle who cannot sleep dies of it,
        // so this is the half that must never quietly break.
        assertEquals("SLEEP", classify("sleep"));
        assertEquals("SLEEP", classify("go to sleep"));
        assertEquals("SLEEP", classify("bed down for the night"));
        assertEquals("SLEEP", classify("take a nap"));
        assertEquals("SLEEP", classify("sleep through the night here"));
        assertEquals("REST", classify("rest a while"));
    }

    @Test void theFeetUnderTheBeast() throws Exception {
        for (String p : new String[]{"pare the hooves", "trim the hooves", "pare the goat's hooves",
                                     "trim his hooves", "see to the goat's feet", "rasp the hooves",
                                     "clip the goat's hooves", "do the hooves"})
            assertEquals("PARE_HOOVES", classify(p), p);

        // NOT THE COAT, which is the exact lie the ticket named. Combing and paring want different things in the
        // hand and report different states, and a grooming answer to a foot question would say the coat came up
        // clean when the keeper asked about a hoof.
        assertEquals("GROOM_ANIMAL", classify("groom the goat"), "which always worked");
        assertEquals("GROOM_ANIMAL", classify("comb the goat's coat"));
        assertEquals("GROOM_ANIMAL", classify("brush the mane"));

        // NOT THE PLAYER'S OWN FEET. What matters here is that this rule does not CLAIM them — a keeper asking
        // after their own feet must not be handed a blade and an animal.
        //
        // THIS ASSERTION USED TO READ `UNKNOWN`, AND THE GAP IT RECORDED IS NOW CLOSED. Its words were: "the
        // body model keeps no foot state, so there is no honest answer to route it to and inventing one would
        // be the opposite of this ticket's whole point." That was true, and it was the right thing to assert
        // for as long as it held — recording the gap where the next cycle would see it is exactly how it came
        // to be fixed.
        //
        // Every injury now records WHERE it landed, read from the catalogue's own size tier for an animal or
        // from the prose the branch itself writes for a thrown stone, so the body reading has something true to
        // say about a foot: it names the part the hurt sits in, says the part is sound when it is, and says it
        // cannot tell where when no place was recorded. So the question goes to the body — and what this test
        // still guards is that it does NOT go to the hooves.
        assertEquals("SENSE_BODY", classify("how are my feet", false),
            "the player's own feet are the body's business, and the body can now say how they are");
        assertNotEquals("PARE_HOOVES", classify("how are my feet", false),
            "and they are still not an animal's feet — a blade and a goat is the answer this test exists to forbid");
        assertEquals("WARM_BODY", classify("warm my feet by the fire"), "but warming them works, and must keep working");

        // AND "TRIM" STILL BELONGS TO THE WOOD. The coppice rule's own comment says it is gated on the wood "so
        // that trimming a wick, a hoof or a hide stays with its own work" — this is the other side of that
        // bargain, asserted rather than assumed.
        assertEquals("COPPICE", classify("trim the hazel stool"), "trimming wood is still coppicing");

        // THE WELFARE QUESTION, which is where the foot is now REPORTED. `is the goat lame` always routed;
        // `is he limping` reached nothing, because the gate wanted a beast NAMED and a keeper standing beside
        // their goat says "he". In this world nothing limps and nothing goes lame but a kept animal, so those
        // two words now carry the subject themselves.
        assertEquals("CHECK_STOCK", classify("is the goat lame"), "which always worked");
        assertEquals("CHECK_STOCK", classify("is he limping"), "the pronoun half of the same sentence");
        assertEquals("CHECK_STOCK", classify("is the goat limping"));

        // ...AND NOT THE PLAYER'S OWN LEG, which is the one thing that widening could wrongly claim. Answering
        // "my leg is lame" with a stock report would be face 6 exactly — a confidently wrong answer in the same
        // even voice as every true one. None of these may reach the herd.
        for (String mine : new String[]{"my leg is lame", "am i lame", "is my leg lame", "i am limping"})
            assertNotEquals("CHECK_STOCK", classify(mine, false), mine + " is the body's business, not the herd's");

        // THE QUESTION HALF IS NOW ANSWERED. This loop used to assert all four reached UNKNOWN, with the note
        // that it was "a real gap in the body reading, recorded on #37 rather than papered over here". The part
        // of that gap which was a QUESTION about a part is closed: injuries record where they landed, so the
        // body can say how a leg is.
        assertEquals("SENSE_BODY", classify("is my leg lame", false),
            "a question about the Chronicle's own leg is the body's to answer, and it now can");

        // AND THE STATEMENT HALF IS NOW ROUTED. This loop used to assert UNKNOWN for "my leg is lame" and
        // "i am limping", recorded on #37 as belonging with the TREATING of a hurt. They go where `my leg hurts`
        // always went, and TREAT_WOUND answers honestly when there is no wound behind the statement.
        assertEquals("TREAT_WOUND", classify("my leg hurts", false), "the sibling that always worked");
        for (String stated : new String[]{"my leg is lame", "i am limping", "i am lame", "my ankle is sprained",
                "my ankle is twisted", "my knee is swollen", "my back is strained", "my wrist is sprained"})
            assertEquals("TREAT_WOUND", classify(stated, false), stated + " states a hurt; it is treated like one");
        // "am i lame" is a QUESTION, and the body reading answers it as it answers "am i hurt".
        for (String asked : new String[]{"am i lame", "am i limping"})
            assertEquals("SENSE_BODY", classify(asked, false), asked + " asks after the body");
        // The end-anchor holds: a sentence that goes on is not a statement of a hurt, and a beast's limp is
        // still the keeper's question.
        assertNotEquals("TREAT_WOUND", classify("i am limping back to camp", false));
        assertEquals("CHECK_STOCK", classify("is the goat lame"));
    }

    @Test void whatDoIHaveIsAnInventoryQuestion() throws Exception {
        // All of these reached nothing (#37/#99), and the two `look` forms reached OBSERVE and described the land.
        for (String asked : new String[]{"what do i have", "What do I have?", "what have i got", "what's in my bag",
                "whats in my pack", "what is in my pouch", "check my inventory", "inventory", "look in my pack",
                "look through my bag", "what am i holding", "what do i have with me", "what's in my hands",
                "what do i have in my pack", "go through my satchel", "check my bag"})
            assertEquals("TAKE_STOCK_OF_GEAR", classify(asked), asked);
        // ...and the one that always worked still does.
        assertEquals("TAKE_STOCK_OF_GEAR", classify("what is in my pack"));

        // THE STEMS ARE THE FRONT OF OTHER QUESTIONS, which is why these are whole sentences.
        assertEquals("JUDGE_FOOD", classify("what do i have to eat"), "the food reading's, as before");
        assertEquals("UNKNOWN", classify("what do i have to do"), "no question about a pack at all");
        assertNotEquals("TAKE_STOCK_OF_GEAR", classify("put the knife in my pack"), "putting a thing away is not asking");
    }

    @Test void theClothingChain() throws Exception {
        // ASKING IS NOT DRESSING. The headline fix.
        assertEquals("TAKE_STOCK_OF_GEAR", classify("what am i wearing"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("what have i got on"));
        // ...and the act it was stealing from must still work.
        assertEquals("EQUIP", classify("wear the cloak"), "which always worked");
        assertEquals("EQUIP", classify("put on my cloak"));
        assertEquals("UNEQUIP", classify("take off my cloak"));

        // "DRESS" IS THREE THINGS, and the object decides. My first cut took all three and the standing routing
        // test caught it: `dress the boar` became EQUIP. The clothing sense is the one with NO object.
        assertEquals("EQUIP", classify("get dressed"));
        assertEquals("EQUIP", classify("dress"));
        assertEquals("HARVEST_CARCASS", classify("dress the boar"), "dressing a boar is butchering it");
        assertEquals("TREAT_WOUND", classify("dress the wound"), "and dressing a wound is medicine");

        // Covering up is putting on what you have.
        assertEquals("EQUIP", classify("layer up"));
        assertEquals("EQUIP", classify("wrap up warm"));
        assertEquals("EQUIP", classify("cover my hands"));
        assertEquals("EQUIP", classify("put my hood up"));
        // ...AND IT MUST OUTRANK THE PROCESS MATCHER, which was quietly eating two of the six. Measured live:
        // `wrap myself` and `hood up` answered "those words fit more than one piece of work" and offered bark
        // wraps and fur hoods to a player who only wanted to cover up with what they had. The six are a closed
        // list and none of them makes anything, so the making guard belongs to the bare verb alone — "dress" is
        // also what a tanner does to a hide.
        assertEquals("EQUIP", classify("wrap myself", true));
        assertEquals("EQUIP", classify("hood up", true));
        assertEquals("EQUIP", classify("layer up", true));
        assertEquals("EQUIP", classify("cover my head", true));
        assertNotEquals("EQUIP", classify("dress hides", true), "the tanner keeps the bare verb");

        // Stating the condition, not asking after it.
        assertEquals("WARM_BODY", classify("i am cold"));
        assertEquals("WARM_BODY", classify("i am freezing"));
        assertEquals("WARM_BODY", classify("huddle down"));
        assertEquals("SENSE_BODY", classify("am i cold"), "the question still reaches the reading");

        // The garment's wetness is the body's question: a soaked cloak is how a body gets wet, and wetness is
        // what decides how fast it loses heat.
        assertEquals("SENSE_BODY", classify("is my cloak wet"));
        assertEquals("SENSE_BODY", classify("are my clothes wet"));
        assertEquals("SENSE_BODY", classify("am i wet"), "which always worked");

        // Drying it, said about the garment rather than about yourself.
        assertEquals("DRY_BODY", classify("dry my clothes"), "which always worked");
        assertEquals("DRY_BODY", classify("dry the cloak by the fire"));
        assertEquals("DRY_BODY", classify("hang my clothes to dry"));

        // And the neighbours, unchanged.
        assertEquals("CRAFT_GARMENT", classify("make a cloak"));
        assertEquals("REPAIR_ITEM", classify("mend my cloak"));
        assertEquals("LINE_GARMENT", classify("line the cloak with fur"));

        // A NEAR MISS THE REPLAY CAUGHT, held here because only ORDER resolves it. The new drying clause matches
        // a drying word beside a named garment, and "stuff my boots with DRY grass" carries both "dry" and "my
        // boots" — so it would be DRY_BODY if LINE_GARMENT did not claim it first. It does, and these assert
        // that it keeps doing so; an ordering nobody tests is an ordering that will be changed.
        assertEquals("LINE_GARMENT", classify("stuff my boots with dry grass"));
        assertEquals("LINE_GARMENT", classify("stuff my clothes with moss"));
        assertEquals("DRY_BODY", classify("get under cover and dry off"), "and real drying still dries");
    }

    /**
     * USING A WEAPON IS NOT MAKING ONE (#37/#99).
     *
     * <p>The hunt gate wants an attack verb AND a named animal. #827 taught the animal side the whole
     * 215-species catalogue; nothing read the weapon side at all, so with a bow, arrows, a javelin, a sling and
     * a spear all in the pack and an ox herd standing in the chunk, {@code throw the spear at the ox} killed it
     * and {@code throw the spear} reached nothing — while {@code shoot the bow} was answered with an offer to
     * assemble a bow and {@code sling a stone} answered SUCCEEDED and put the stone in the hand.
     *
     * <p>The kit these read against is the stubbed {@code weaponsCarriedForNaming} above; the reading itself is
     * the shipped one. {@link com.devosphere.draugr.item.WeaponNamedAloudTest} holds that matcher to account
     * directly, and these assert the ROUTING — which is the half that can be taken away by a rule above it.
     */
    @Test
    void theWeaponInHandReachesTheFight() throws Exception {
        assertEquals("CONFRONT_WILDLIFE", classify("shoot the bow"));
        assertEquals("CONFRONT_WILDLIFE", classify("loose an arrow"));
        assertEquals("CONFRONT_WILDLIFE", classify("throw the spear"));
        assertEquals("CONFRONT_WILDLIFE", classify("hurl the javelin"));
        assertEquals("CONFRONT_WILDLIFE", classify("swing the club"));
        // The sling, whose word was claimed for EQUIP before anything could be cast with it.
        assertEquals("CONFRONT_WILDLIFE", classify("sling a stone"));
        // AND THE OTHER HALF, which is what makes a widened reading safe rather than merely wider. An axe is
        // catalogued as a working tool as well as a weapon, so it is absent from the carried list by the real
        // query's own rule — and felling keeps every phrase it had.
        assertNotEquals("CONFRONT_WILDLIFE", classify("swing the axe at the tree"), "an axe needs the animal named");
        assertEquals("FELL_TREE", classify("chop down the tree"));
        assertEquals("LIGHT_FIRE", classify("strike the flint"));
        assertEquals("FISH", classify("cast a line"));
        assertEquals("FISH", classify("cast the net"));
        assertEquals("BUILD_FENCE", classify("throw up a fence"));
        assertNotEquals("CONFRONT_WILDLIFE", classify("spin the fire bow"), "the fire drill is not a weapon");
        // THE ONE CI CAUGHT AND THIS SUITE COULD NOT. "sling" also means equip, and the rule that says so
        // stood aside for actionMatchesProcess — which says yes to any sentence naming something a recipe can
        // produce. So this sentence stopped being an equip and answered about dry branches for a burden frame
        // the Chronicle had just lashed. It lived in a DB-backed integration test, and those skip locally;
        // asserted here, where it costs nothing, because the defect is in the ROUTING and needs no database.
        assertEquals("EQUIP", classify("i sling the burden frame on my back"));
        assertEquals("EQUIP", classify("sling the pack on my back"));
        // A thing being MADE is not a thing being used, even when its name carries one of these words. The
        // guard is the catalogue's own making verbs; with no database here it stands aside, so this case is
        // carried live and by the process stub rather than asserted as a category match.
        assertNotEquals("CONFRONT_WILDLIFE", classify("sling the pack over my shoulder"));
    }

    /**
     * Making the tackle is not fishing with it (#37).
     *
     * <p>Measured: {@code make a fishing line} and {@code make a fish hook} both answered <em>"You watch the
     * ground a while. There is no water here that holds anything worth taking"</em> — the request to MAKE a thing
     * performed the activity its noun names. The recipes exist and declare plain keywords ("fish hook", "fish
     * trap", "bast fishing line"), so they were reachable all along by any verb the FISH rule does not claim:
     * {@code carve a fish hook} worked the whole time.
     *
     * <p>The inverse of the asking-is-not-doing family, with the same cause — a sentence carries the noun of the
     * thing it is about, and whatever owns that noun runs before the matcher.
     */
    @Test void makingTheTackleIsNotFishingWithIt() throws Exception {
        // UNKNOWN is the correct answer in this DB-free test: it is what reaches the material matcher, which
        // then resolves the recipe. Verified live, where `make a fish hook` comes back PROCESS_MATERIAL with
        // "Carve a fish hook turns on a cutting edge".
        assertEquals("UNKNOWN", classify("make a fish hook", false), "a craft must reach the material matcher");
        assertEquals("UNKNOWN", classify("make a fishing line", false));
        assertEquals("UNKNOWN", classify("craft a fish hook", false));

        // AND FISHING ITSELF MUST STILL FISH, which is the whole hazard of excluding a verb from a noun-gated
        // rule. All four of these were measured live as FISH after the change.
        assertEquals("FISH", classify("go fishing"), "which always worked");
        assertEquals("FISH", classify("catch a fish"));
        assertEquals("FISH", classify("cast the net"));
        assertEquals("FISH", classify("fish"));
        assertEquals("FISH", classify("spear a pike"));

        // AND THE PAIR V417's "hook" KEYWORD BROKE. Declaring "hook" for the four fish hooks made
        // `hook an eel` an offer to carve tackle, because the FISH rule defers to the material matcher whenever
        // the matcher claims the phrase. AFishYouAlreadyCaughtIntegrationTest caught it — that sentence has been
        // asserted as FISH all along — so a sentence naming a fish by SPECIES no longer defers.
        //
        // Both directions, because this is the exact conflict: the species fishes, the family word crafts.
        assertEquals("FISH", classify("hook an eel", true), "a named species is fishing, matcher or no matcher");
        assertEquals("FISH", classify("land a trout", true));
        assertEquals("FISH", classify("net some perch", true));
        // ...and the family word still reaches its recipes. Stubbed as MATCHING, because that is the real case:
        // V417 declares "hook" as both keyword and subject, so the live matcher does claim these phrases.
        // (With the matcher stubbed ABSENT, `carve a hook` falls to MARK — "carve" is a marking verb, and
        // `carve a spoon` reaching MARK is a defect this project has already fixed once. Asserting the absent
        // case here would be asserting a world that does not exist now that the keyword is declared.)
        assertEquals("UNKNOWN", classify("make a hook", true), "and the family word still reaches its recipes");
        assertEquals("UNKNOWN", classify("carve a hook", true));

        // ...and the SPECIES list is word-bounded, because "eel" sits inside STEEL, WHEEL and PEELED, and
        // "perch" inside PERCHED. A raw contains() here would have made a steel axe into a fishing trip.
        assertEquals("UNKNOWN", classify("make a steel axe", true), "steel is not an eel");
        assertEquals("UNKNOWN", classify("make a cart wheel", true), "nor is a wheel");
    }

    @Test void theFoodChainAndTheKeepingQuestion() throws Exception {
        // Spoiling words need no subject: nothing else in this world goes off, spoils or turns rancid.
        assertEquals("TAKE_STOCK_OF_FOOD", classify("has this gone off"));
        assertEquals("TAKE_STOCK_OF_FOOD", classify("is the meat spoiled"));
        assertEquals("TAKE_STOCK_OF_FOOD", classify("has the fish turned bad"));
        // The keeping and "still good" forms carry their demonstrative IN FULL, never a bare "still good",
        // because the camp reading owns "is the shelter still good" and the gear reading owns "is my knife
        // still good" — and this rule runs before both of them. Asserted in all three directions.
        assertEquals("TAKE_STOCK_OF_FOOD", classify("will this keep"));
        assertEquals("TAKE_STOCK_OF_FOOD", classify("how long will this keep"));
        assertEquals("TAKE_STOCK_OF_FOOD", classify("is this still good"));
        assertEquals("TAKE_STOCK_OF_CAMP", classify("is the shelter still good"), "the camp keeps its question");
        assertEquals("TAKE_STOCK_OF_GEAR", classify("is my knife still good"), "and so does the gear");
        // Counting the days of it.
        assertEquals("TAKE_STOCK_OF_FOOD", classify("how many days of food"));
        assertEquals("TAKE_STOCK_OF_FOOD", classify("am i going to run out of food"));
        assertEquals("TAKE_STOCK_OF_FOOD", classify("will it keep"), "which always worked");

        // The verb FORAGE_GROUND is named for. Its rule wants a verb AND one of a dozen named objects, so the
        // bare act reached nothing. Held as a word, because "cook foraged greens" is a real process.
        assertEquals("FORAGE_GROUND", classify("forage"));
        assertEquals("FORAGE_GROUND", classify("scavenge"));
        assertEquals("FORAGE_GROUND", classify("search the forest floor"), "which always worked");

        // Breaking a fast is eating, and "eat" is all the eating rule looks for.
        assertEquals("EAT", classify("break my fast"));
        assertEquals("EAT", classify("eat the meat"), "which always worked");
        // "eat the cooked fish" must not cook ANOTHER fish — the past-participle rule, still holding.
        assertEquals("EAT", classify("eat the cooked fish"));

        // TWO OF MY OWN CHANGES MEET HERE, so the meeting is asserted: the drink rule claims "quench" and the
        // fire rule claimed it first for "quench the fire". Order decides, and both must keep working.
        assertEquals("DRINK", classify("quench my thirst"));
        assertEquals("EXTINGUISH_FIRE", classify("quench the fire"));
        assertEquals("EXTINGUISH_FIRE", classify("quench it"), "beside a fire, that is the fire");
    }

    @Test void theWaterChain() throws Exception {
        // I. Judging it. The question forms worked; the verb the intent is NAMED for did not.
        assertEquals("JUDGE_WATER", classify("is this water safe"), "which always worked");
        assertEquals("JUDGE_WATER", classify("judge the water"));
        assertEquals("JUDGE_WATER", classify("taste the water"));
        // But a perception verb that already has an intent is not available to borrow. Both of these are
        // deliberate and were broken by my first, greedier cut of the rule above.
        assertEquals("SMELL", classify("sniff the water"), "smelling is its own act");
        assertEquals("MEASURE", classify("test the depth of the water"), "and measuring is its own act");

        // II. Drawing it. Six verbs were listed and not the plainest two.
        assertEquals("COLLECT_WATER", classify("collect water"), "which always worked");
        assertEquals("COLLECT_WATER", classify("get some water"));
        assertEquals("COLLECT_WATER", classify("scoop up water"));
        assertEquals("COLLECT_WATER", classify("fill the skin"), "what somebody holding one calls it");

        // III. Making it safe. "make the water safe" answered by offering to MAKE A WATERSKIN.
        assertEquals("BOIL_WATER", classify("boil water"), "which always worked");
        assertEquals("BOIL_WATER", classify("make the water safe"));
        assertEquals("FILTER_WATER", classify("filter the water"), "unchanged");

        // IV. Drinking it. Neither "slake" nor "quench" contains "drink", which is all the drink rule looks for.
        assertEquals("DRINK", classify("drink water"), "which always worked");
        assertEquals("DRINK", classify("slake my thirst"));
        assertEquals("DRINK", classify("quench my thirst"));

        // V. Thirst is the BODY's question. hours_without_water is the only water state in the schema and it
        // drives the thirst that kills a Chronicle; "am I dry" reached the body reading and "am I thirsty" did not.
        assertEquals("SENSE_BODY", classify("am i thirsty"));
        assertEquals("SENSE_BODY", classify("how thirsty am i"));
        assertEquals("SENSE_BODY", classify("am i dry"), "which always worked");

        // VI. Carrying and emptying it — and the waterskin question that offered to make one.
        assertEquals("TAKE_STOCK_OF_GEAR", classify("is my waterskin full"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("how much water do i have"));
        assertEquals("EMPTY_CONTAINER", classify("empty the waterskin"));
        assertEquals("EMPTY_CONTAINER", classify("pour the water out"));
        // A waterskin is a container now, so storing into one works as it always did for a basket.
        assertEquals("STORE", classify("put the water in the gourd"));
        assertEquals("STORE", classify("put the berries in the basket"), "unchanged");
    }

    /**
     * Asking whether a thing is poison is a question, not a meal (#37) — the food half of the water rule above.
     *
     * <p>The poison model is finished and was unreachable: {@code is_poisonous} sickens whoever eats the death
     * cap, {@code toxic} leaves the flesh on a salamander, and the eating rule's own comment states the design —
     * "the player had to know which mushroom before they ate it". Measured live, nine ways of asking reached
     * nothing, and <b>five were answered by eating it</b>, which is the one outcome the asker was avoiding.
     */
    @Test void theWorldKnewItWasPoison() throws Exception {
        // I. Asking outright. All of these reached nothing at all.
        for (String p : new String[]{"is this poisonous", "is that plant poisonous", "is this mushroom poisonous",
                                     "are these mushrooms safe", "is this toadstool safe", "is this berry safe",
                                     "is the meat safe", "is it edible", "what here is edible",
                                     "is this food still good", "is this still fresh", "has the meat turned"})
            assertEquals("JUDGE_FOOD", classify(p), p);

        // II. The five that were answered by EATING, because the late fallback matches the bare word "eat" and
        // the whole doubt in these sentences is carried by the shape around it.
        for (String p : new String[]{"is this safe to eat", "is the fish safe to eat", "can i eat this",
                                     "which of these mushrooms can i eat", "what can i eat here"})
            assertEquals("JUDGE_FOOD", classify(p), p + " — asked WHETHER, and was answered by eating");

        // III. The verb the intent is named for, which is the trap JUDGE_WATER fell into.
        assertEquals("JUDGE_FOOD", classify("judge the food"));
        // But IDENTIFY is not available to borrow: it is a deliberate EXAMINE assertion with its own comment
        // ("folds into the subject-scoped EXAMINE"), and my first cut took it and broke that test. The same
        // lesson sniff and test taught the water rule. (EXAMINE answering about the GROUND rather than the named
        // mushroom is a real defect and a different one — recorded, not fixed by taking the verb.)
        assertEquals("EXAMINE", classify("identify the mushroom"), "identifying is EXAMINE's, by design");

        // IV. "will this make me sick" went UNKNOWN because MAKING_SOMETHING matches the bare word "make". Held
        // apart from that guard rather than widening it for every rule that shares it.
        assertEquals("JUDGE_FOOD", classify("will this make me sick"));
        assertEquals("JUDGE_FOOD", classify("will this make me ill"));

        // V. WHAT MUST KEEP ITS OWN ANSWER. The water half is untouched, poisoning a weapon is still a craft,
        // and plain eating is still eating — a question rule that swallowed the act would be a worse bug than
        // the one it fixed.
        assertEquals("JUDGE_WATER", classify("is this water safe"), "the water half is its own rule");
        assertEquals("JUDGE_WATER", classify("is the water safe to drink"), "and still is");
        assertEquals("EAT", classify("eat the berries"), "plain eating is still eating");
        assertEquals("EAT", classify("eat something"));
        assertEquals("EAT", classify("break my fast"));
        // Spoilage already had an honest answer with real spans, and two voices on one question is how two
        // answers start to disagree. These stay where they were.
        assertEquals("TAKE_STOCK_OF_FOOD", classify("has this gone off"), "already answered, with spans");
        assertEquals("TAKE_STOCK_OF_FOOD", classify("is the meat spoiled"), "likewise");
        assertEquals("TAKE_STOCK_OF_FOOD", classify("check the food"), "likewise");
        // AND THE SKY. "weather" contains EAT, so a bare contains() on that word routed "what is the weather" to
        // JUDGE_FOOD. word() boundaries it. Asserted here because this rule is the reason it could break.
        assertEquals("FEEL", classify("what is the weather"), "w-eat-her is not a question about food");
        assertEquals("FEEL", classify("what is the temperature"));
    }

    @Test void aBedIsThreeThings() throws Exception {
        // I. Somewhere to sleep. The first four always worked; the rest did not.
        for (String p : new String[]{"make a bed", "make the bed", "build a bed", "lay a bed",
                                     "make a bed of grass", "gather bedding", "lay out my bedding",
                                     "make a sleeping mat", "make a pallet", "arrange a bed",
                                     "lay dry grass for a bed",
                                     "make a comfortable bed", "soften the bed", "freshen the bedding",
                                     "put down a bed of bracken"})
            assertEquals("MAKE_BED", classify(p), p);

        // II. Ground for a crop. Every one of these was already right and must stay right — TILL_GROUND runs
        // before MAKE_BED, which is the only reason widening MAKE_BED to the bare word was safe.
        for (String p : new String[]{"dig the bed over", "make a seedbed", "prepare the bed", "turn the bed",
                                     "work the bed", "hoe the bed", "prepare a seed bed",
                                     "dig a bed for the crop"})
            assertEquals("TILL_GROUND", classify(p), p);

        // III. Litter for an animal — the sense that had no rule at all.
        for (String p : new String[]{"bed down the stock", "bed down the animals", "bed the stall",
                                     "put fresh bedding in the byre"})
            assertEquals("TEND_ANIMAL", classify(p), p);

        // AND THE COUNTER-CASE THAT MUST NOT BREAK. "bed down" with no animal and no byre is a person turning
        // in, and always was. The noun is the whole of the difference, so the rule has to be tested from both
        // sides or it is only half a rule.
        assertEquals("SLEEP", classify("bed down"), "a person turning in");
        assertEquals("SLEEP", classify("bed down here for the night"));
        assertEquals("SLEEP", classify("go to bed"), "which carries no making verb");
        assertEquals("SLEEP", classify("lie down to sleep"));

        // "pen" sits inside OPEN and HAPPEN and "fold" inside FOLDABLE, so the stock-house words are whole
        // words. Without that, these would have been bedding down an animal.
        assertEquals("SLEEP", classify("bed down in the open"), "\"open\" is not a pen");

        // AND THE CATALOGUE CALLS THINGS BEDS TOO. Audited, not guessed: these are every keyword in
        // assembly_definition and material_process holding the whole word bed/beds/bedding. Each must reach its
        // own matcher, not this rule. The standing water-structure test caught the filter bed the moment the
        // widening landed; the mortar one would not have been caught by anything, which is why it was audited.
        assertEquals("UNKNOWN", classify("build a sand filter bed"), "a staged water structure");
        assertEquals("UNKNOWN", classify("dig a sand filter bed"));
        assertEquals("UNKNOWN", classify("build a raised bed platform"), "excluded by \"platform\" all along");
        assertEquals("UNKNOWN", classify("prepare bedding mortar"), "a material process, not a place to sleep");
        assertEquals("UNKNOWN", classify("bed the stone"), "which carries no making verb");
    }

    @Test void aWordIsNotASubstring() throws Exception {
        // The six wrong answers, gone. UNKNOWN here means the assembly/process matchers get their turn.
        assertEquals("UNKNOWN", classify("build a stable"));
        assertEquals("UNKNOWN", classify("build a portable shelter"));
        assertEquals("UNKNOWN", classify("build a suitable shelter"));
        assertEquals("UNKNOWN", classify("make a racket"));
        // "build a notable marker" has moved on, and this test's point is kept rather than its letter. What it
        // guards is that "notable" must not be read as a TABLE; UNKNOWN was only the state of things when it was
        // written, and #37 recorded the phrase as a defect to fix. Putting a marker up is MARK's own act.
        assertEquals("MARK", classify("build a notable marker"),
            "a notable marker is a marker, and still not a table");
        // "make a comfortable bed" was the sixth, and it no longer stops at UNKNOWN: MAKE_BED is held as the
        // word "bed" rather than the literal "a bed", so the adjective no longer defeats it. See
        // {@link #aBedIsThreeThings}.
        assertEquals("MAKE_BED", classify("make a comfortable bed"));

        // And two that now reach the RIGHT intent rather than merely a different wrong one.
        assertEquals("TRACK", classify("build a track"), "a track is read, not shelved");
        assertEquals("PLACE_WINDBREAK", classify("construct a portable windbreak"));
        assertEquals("PLACE_WINDBREAK", classify("place a windbreak"), "the verb in the intent's own name");

        // THE OTHER HALF. Every genuine craft phrase must be untouched, including the plurals, which word() does
        // not match for free — "tables" is not "table".
        assertEquals("CRAFT_DESK", classify("make a table"));
        assertEquals("CRAFT_DESK", classify("make tables"));
        assertEquals("CRAFT_DESK", classify("assemble a desk"));
        assertEquals("CRAFT_DESK", classify("build a bench"));
        assertEquals("CRAFT_WORKSTATION", classify("build a workbench"));
        assertEquals("CRAFT_SHELF", classify("build a shelf"));
        assertEquals("CRAFT_SHELF", classify("make some shelves"));
        assertEquals("CRAFT_SHELF", classify("build an archive"));
        assertEquals("CRAFT_CHAIR", classify("make a stool"));
        assertEquals("CRAFT_CHAIR", classify("build a seat"));
        assertEquals("MAKE_BED", classify("make a bed"), "which always worked and must keep working");
        assertEquals("MAKE_BED", classify("build a bed"));

        // The named "X rack" exclusions are a different mechanism and all still needed: these are genuine uses of
        // the whole word that belong elsewhere, and word boundaries cannot settle a real collision. Note the two
        // destinations — a fuel rack has its own Java intent, while the hay and harness racks are staged
        // structures and must reach the assembly matcher. Both are right; only "a shelf" would be wrong.
        assertEquals("BUILD_FUEL_RACK", classify("build a fuel rack"), "which owns its own intent");
        assertEquals("UNKNOWN", classify("build a hay rack"));
        assertEquals("UNKNOWN", classify("build a harness rack"));
        assertEquals("UNKNOWN", classify("build a drying rack"));
        assertEquals("UNKNOWN", classify("build a sleeping bench"));

        // EVERY keyword of every rack-and-bench assembly, replayed. Auditing the exclusion list against the
        // catalogue — rather than trusting it — is what turned up "smoking rack": the smoke rack declares that
        // word and the exclusion named only "smoke rack", so one of its five keywords was shadowed and the other
        // four were not. A list of literal exceptions is only as good as its last audit.
        assertEquals("UNKNOWN", classify("build a smoke rack"));
        assertEquals("UNKNOWN", classify("make a smoking rack"), "the keyword that was shadowed");
        assertEquals("UNKNOWN", classify("fodder rack"));
        assertEquals("CRAFT_WORKSTATION", classify("build a sewing table"), "a workstation, not a desk");
    }

    /**
     * fo-REST (#37). The REST rule asked {@code value.contains("rest")}, and eight sentences about something
     * else each cost the Chronicle an hour of simulated time — measured on a booted world, not guessed:
     *
     * <pre>
     *   walk into the forest            -> "You remain still for an hour"
     *   the forest floor is damp        -> an hour
     *   restore the fence               -> an hour, and never reached the repair
     *   wrestle the boar / arrest the thief / make restitution / restring my bow
     *   the rest of the herd is fine    -> an hour
     * </pre>
     *
     * <p>The worst is {@code walk into the forest}: a plain instruction to go somewhere, answered by sitting
     * down, because the name of the ground contains the word. Same family as w-EAT-her, ca-BIN and o-PEN ground.
     */
    @Test
    void theForestIsNotARest() throws Exception {
        // NONE of these is a rest, and every one of them was.
        assertNotEquals("REST", classify("walk into the forest"), "fo-REST");
        assertNotEquals("REST", classify("the forest floor is damp"));
        assertNotEquals("REST", classify("wrestle the boar"), "w-REST-le");
        assertNotEquals("REST", classify("arrest the thief"), "ar-REST");
        assertNotEquals("REST", classify("make restitution"), "REST-itution");
        assertNotEquals("REST", classify("restring my bow"), "REST-ring");
        assertNotEquals("REST", classify("the crest of the ridge"), "c-REST");
        // "the rest of" is the whole word and still not a rest: it is a quantity.
        assertNotEquals("REST", classify("the rest of the herd is fine"));
        assertNotEquals("REST", classify("put the rest of the wood on the fire"));

        // AND IT IS A JOURNEY, which is where this file already puts going to a named thing: `go to the river`
        // and `head for the high ground` are asserted as TRAVEL two tests above, so a second path for walking
        // to a kind of ground would have contradicted a decision this suite already holds. The first cut of
        // this fix did exactly that and broke both of those assertions — the gap was never a missing rule but a
        // missing FORM: every way of going TO a thing was listed and no way of going INTO one.
        assertEquals("TRAVEL", classify("walk into the forest"));
        assertEquals("TRAVEL", classify("go into the woods"));
        assertEquals("TRAVEL", classify("head into the marsh"));
        assertEquals("TRAVEL", classify("walk toward the shore"));
        assertEquals("TRAVEL", classify("set off for the hills"));
        assertEquals("TRAVEL", classify("go to the river"), "which this suite already asserted");
        assertEquals("TRAVEL", classify("head for the high ground"), "and this");

        // A BEARING IS STILL A STEP, not a journey: the TRAVEL rule is gated on there being no direction, and
        // widening its verbs must not take the walking rule's own sentences.
        assertEquals("MOVE", classify("walk north"));
        assertEquals("MOVE", classify("head east"));
        assertEquals("MOVE", classify("go into the north"));

        // THE WORK VERBS KEEP THEIRS. "the wood", "the trees" and "timber" are all kinds of ground in this
        // game's vocabulary and all objects of a day's work, so the gather rules must be untouched.
        assertEquals("GATHER_BRANCHES", classify("go and gather wood"));
        assertEquals("GATHER_BRANCHES", classify("go to the wood and cut timber"));

        // AND RESTING STILL RESTS, which is the control: a word-boundary fix that broke the rule it guards
        // would pass every assertion above.
        assertEquals("REST", classify("rest for a while"));
        assertEquals("REST", classify("take a rest"));
        assertEquals("REST", classify("I need to rest"));
        assertEquals("REST", classify("let me rest my legs"));
        assertEquals("REST", classify("sit down for a while"));
        assertEquals("REST", classify("resting here a moment"));
        assertEquals("REST", classify("wait here"));

        // Asking whether you have rested is not resting — the family #788 closed for sleep.
        assertEquals("SENSE_BODY", classify("have I rested"));
        assertEquals("SENSE_BODY", classify("am I rested"));

        // And one that now reaches the RIGHT intent rather than a different wrong one: a fence is a standing
        // thing and "restore" is the word a player reaches for.
        assertEquals("REPAIR_STRUCTURE", classify("restore the fence"));
        assertEquals("REPAIR_STRUCTURE", classify("repair the fence"), "which always worked");
    }

    /**
     * What the keeper says about their stock (#37). #783 built the statement frame for the player's own body —
     * "I am hungry", "I am tired" — and this ticket recorded the keeper's half as still open, leaving it to
     * #106, which has since closed without it.
     *
     * <p>Measured on a booted world: {@code the goats are thirsty} and {@code the goat is sick} reached the
     * stock reading, while {@code the goat is hungry}, {@code my goat is starving}, {@code the ox is tired} and
     * {@code the animals need water} reached <b>nothing at all</b> — every one of them a real, maintained
     * number that reading already reports.
     */
    @Test
    void theKeeperSaysWhatTheirStockWants() throws Exception {
        assertEquals("CHECK_STOCK", classify("the goat is hungry"));
        assertEquals("CHECK_STOCK", classify("my goat is starving"));
        assertEquals("CHECK_STOCK", classify("the ox is tired"));
        assertEquals("CHECK_STOCK", classify("the animals need water"));
        assertEquals("CHECK_STOCK", classify("the goats are thirsty"), "which already worked");
        assertEquals("CHECK_STOCK", classify("the goat is sick"), "and so did this");

        // THE PLAYER'S OWN BODY KEEPS ITS OWN, which is the one thing this could wrongly claim. "I am hungry"
        // naming no beast must never reach a stock report — that would be face 6 exactly.
        assertNotEquals("CHECK_STOCK", classify("I am hungry"));
        assertNotEquals("CHECK_STOCK", classify("I am tired"));
        assertNotEquals("CHECK_STOCK", classify("I need water"));

        // And the acts keep their verbs: asking after a beast is not feeding one. (In this harness nothing is
        // kept — `keepsSuchABeast` is stubbed false — so feeding a goat reaches the TAMING rule's feeding
        // branch rather than FEED_ANIMAL. Which of the two it is depends on the world; that it is neither a
        // stock report nor a rest is what this asserts.)
        assertNotEquals("CHECK_STOCK", classify("feed the goat"));
        assertNotEquals("REST", classify("feed the goat"));
    }

    /**
     * Asking about the light is not striking one (#37, V437).
     *
     * <p>Four finished rules decided whether a Chronicle could see to work — the hour, the rock, the order
     * carried lights are spent in, and whether weather would gut a bare flame — and not one of them could be
     * asked about. Measured on a booted world: {@code is there enough light to work}, {@code it is too dark to
     * see} and {@code what have I got to burn} reached nothing or spent an act on nothing.
     */
    @Test
    void askingAboutTheLightIsNotStrikingOne() throws Exception {
        assertEquals("JUDGE_LIGHT", classify("is there enough light to work"));
        assertEquals("JUDGE_LIGHT", classify("it is too dark to see"));
        assertEquals("JUDGE_LIGHT", classify("what have I got to burn"));
        assertEquals("JUDGE_LIGHT", classify("can I see well enough to write"));
        assertEquals("JUDGE_LIGHT", classify("is it dark in here"));
        // AND THE SKY KEEPS THE SKY. "is it dark" with no place in it is the hour, and READ_THE_SKY answers it
        // with the sun, the light left and the season — which is right outdoors and was being given inside a
        // cave at noon to a question about the cave.
        assertEquals("READ_THE_SKY", classify("is it dark"));
        assertEquals("READ_THE_SKY", classify("is it getting dark"));
        assertEquals("JUDGE_LIGHT", classify("have I got a light"));

        // THE ACTS KEEP THEIRS, which is the half this could have broken: a question about the light must not
        // take the lighting of a fire, and lighting one must not be answered with a reading.
        assertEquals("LIGHT_FIRE", classify("light a fire"));
        assertEquals("LIGHT_FIRE", classify("light the fire"));
        assertNotEquals("JUDGE_LIGHT", classify("put out the fire"));
        // And the body's own darkness words stay the body's: "I cannot see" is sight, not inventory.
        assertNotEquals("JUDGE_LIGHT", classify("make a torch"));
    }

    /**
     * The plainest weather questions of all (#37).
     *
     * <p>The sky rule knew the FORECAST — "is it going to rain", "will it rain", "will it freeze" — and not one
     * way of asking what the weather is DOING. Measured on a booted world, six of eight reached nothing at all
     * while {@code weather_kind}, {@code wind_speed_kph} and {@code ambient_temperature_c} sat on the row
     * behind them: "your hands find no purchase on it", to `is it raining`.
     */
    @Test
    void thePlainestWeatherQuestions() throws Exception {
        assertEquals("READ_THE_SKY", classify("is it raining"));
        assertEquals("READ_THE_SKY", classify("is it snowing"));
        assertEquals("READ_THE_SKY", classify("is it windy"));
        assertEquals("READ_THE_SKY", classify("is it cold out"));
        assertEquals("READ_THE_SKY", classify("what is it doing outside"));
        assertEquals("READ_THE_SKY", classify("is the weather turning"));
        assertEquals("READ_THE_SKY", classify("has it stopped raining"));

        // THE BODY KEEPS ITS OWN, which is why no bare "cold" or "freezing" went into that list: this rule runs
        // long before the body block, so a bare word would have taken "I am freezing" off WARM_BODY.
        assertEquals("WARM_BODY", classify("I am cold"));
        assertEquals("WARM_BODY", classify("I am freezing"));
        assertEquals("DRY_BODY", classify("I am soaked"));

        // And the place question stays the light reading's, not the sky's.
        assertEquals("JUDGE_LIGHT", classify("is it dark in here"));
    }

    /**
     * Asking what a thing takes (#37, V438).
     *
     * <p>Every bill of materials in this game is data, in two tables, and a Chronicle could not ask. Measured
     * on a booted world, the worst answer of that sweep:
     *
     * <pre>
     *   what do I need for a basket  ->  SENSE_BODY: "There is a hard pressure low in you…"
     * </pre>
     *
     * <p>A question about materials answered with the state of the player's bowels, in the same even voice as
     * every true answer. "what do i need" sits inside the body block's frame, so the making rule goes above it
     * — and the body must keep the sentences that really are about the body, which is the other half here.
     */
    @Test
    void askingWhatAThingTakes() throws Exception {
        assertEquals("JUDGE_MAKING", classify("what do I need for a basket"));
        assertEquals("JUDGE_MAKING", classify("what do I need to make cordage"));
        assertEquals("JUDGE_MAKING", classify("what does tanning a hide take"));
        assertEquals("JUDGE_MAKING", classify("what goes into a leather pouch"));
        assertEquals("JUDGE_MAKING", classify("what is clay good for"));
        assertEquals("JUDGE_MAKING", classify("what can I do with the oak bark"));

        // THE BODY KEEPS ITS OWN. "I need water" and "I need to rest" are the body's business and were never
        // the catalogue's; the making rule is held to the "what do I need FOR" frame for exactly this reason.
        assertNotEquals("JUDGE_MAKING", classify("I need water"));
        assertNotEquals("JUDGE_MAKING", classify("I need to rest"));
        assertNotEquals("JUDGE_MAKING", classify("I am hungry"));

        // And the ACTS keep theirs: asking what a basket takes is not weaving one.
        assertNotEquals("JUDGE_MAKING", classify("weave a basket"));
        assertNotEquals("JUDGE_MAKING", classify("tan the hide"));
    }

    /**
     * Asking whether you are dressed for it (#37, V440).
     *
     * <p>153 items carry insulation and 131 shed water; the body is charged against both every turn, with a cap
     * on each and a 1.6x penalty for wearing them wet. None of it could be asked about. Measured on a booted
     * world: {@code will these clothes keep me warm} and {@code is my cloak keeping the rain off} reached
     * nothing, and {@code am I dressed for this weather} reached EQUIP — "You have nothing unequipped that can
     * be worn or wielded", a question answered by an act that found nothing to do.
     */
    @Test
    void askingWhetherYouAreDressedForIt() throws Exception {
        assertEquals("JUDGE_CLOTHING", classify("will these clothes keep me warm"));
        assertEquals("JUDGE_CLOTHING", classify("am I dressed for this weather"));
        assertEquals("JUDGE_CLOTHING", classify("is my cloak keeping the rain off"));
        assertEquals("JUDGE_CLOTHING", classify("what should I wear"));
        assertEquals("JUDGE_CLOTHING", classify("will this cloak keep me warm"));

        // AND THE BODY KEEPS WARMTH-AS-FELT AND WETNESS, which this suite had already decided twice — whether
        // the night is survivable is the body's question, and a soaked cloak is how a body gets wet. My first
        // cut of this rule took both, and these two assertions are what caught it.
        assertEquals("SENSE_BODY", classify("will I be warm enough tonight"));
        assertEquals("SENSE_BODY", classify("are my clothes wet"));
        assertEquals("SENSE_BODY", classify("is my cloak wet"));

        // THE ACTS AND THE OTHER READINGS KEEP THEIRS. "warm my hands" is the body's, a fire's warmth is the
        // fire's, and putting a thing on is still an act — this rule sits above the light reading and must not
        // take either of their sentences.
        assertEquals("WARM_BODY", classify("warm my hands"));
        assertEquals("WARM_BODY", classify("I am cold"));
        assertNotEquals("JUDGE_CLOTHING", classify("warm the water"));
        assertNotEquals("JUDGE_CLOTHING", classify("put on my boots"));
        assertNotEquals("JUDGE_CLOTHING", classify("take off my shoes"));
        assertNotEquals("JUDGE_CLOTHING", classify("is there enough light to work"));
    }

    /**
     * Naming a place is not mapping it, and a note is a writing (#37).
     *
     * <p>Swept the records chain on a booted world. The naming rule wanted a naming verb and "this place", and
     * {@code mark this place on my map} has both — so it took the sentence and read the rest as the NAME:
     *
     * <pre>
     *   mark this place on my map  ->  "You fix a name to this place: on my map."
     * </pre>
     *
     * <p>Nobody calls a place "on my map". Two more forms of the same intention reached nothing at all
     * ({@code add this place to my map}, {@code note this place on the map}), and so did the plainest way of
     * saying you want something written down ({@code make a note of this place}, {@code note down what I
     * found}) — while {@code write this down} had always worked.
     */
    @Test
    void namingAPlaceIsNotMappingIt() throws Exception {
        // Putting a place ON the map is mapping.
        assertEquals("SKETCH_MAP", classify("mark this place on my map"));
        assertEquals("SKETCH_MAP", classify("add this place to my map"));
        assertEquals("SKETCH_MAP", classify("note this place on the map"));
        assertEquals("SKETCH_MAP", classify("draw a map"), "which always worked");

        // Giving it a name is naming.
        assertEquals("DESIGNATE", classify("call this place Stonefield"));
        assertEquals("DESIGNATE", classify("name this place Stonefield"));

        // AND THE MARKER VERBS KEEP THEIRS. The map noun is what the widened rule is gated on, so a trail
        // marker — which has no map in it — is still MARK's.
        assertEquals("MARK", classify("mark the trail"));
        assertEquals("MARK", classify("leave a marker here"));

        // A note is a writing...
        assertEquals("WRITE", classify("make a note of this place"));
        assertEquals("WRITE", classify("note down what I found"));
        assertEquals("WRITE", classify("keep a record of the herd"));
        assertEquals("WRITE", classify("write this down"), "which always worked");

        // ...but the bare word "note" is also how a person says they have observed something, and that belongs
        // to the tracking and the looking. This is why the rule is held to the noting PHRASES.
        assertEquals("TRACK", classify("note the tracks"));
        assertNotEquals("WRITE", classify("observe the tracks"));
    }

    /**
     * Asking what you know of this ground (#37, V441).
     *
     * <p>planTravel decides whether a place can be found again — on a map you carry, or marked and memorised,
     * or walked often enough to be routine, or memorised and visited recently — and chronicle_chunk_visit has
     * counted every arrival since the table existed. None of it could be asked: {@code what do I know about
     * this place} reached nothing, so the only way to learn that a name had faded was to try to travel to it
     * and be told "you cannot call the way to mind", a day's walk later.
     */
    @Test
    void askingWhatYouKnowOfThisGround() throws Exception {
        assertEquals("JUDGE_PLACE", classify("what do I know about this place"));
        assertEquals("JUDGE_PLACE", classify("have I been here before"));
        assertEquals("JUDGE_PLACE", classify("could I find my way back here"));
        assertEquals("JUDGE_PLACE", classify("do I remember this place"));
        assertEquals("JUDGE_PLACE", classify("is this place on my map"));

        // THE NAMING QUESTION KEEPS ITS OWN. "what did I call this place" answers with the NAME and has done
        // since #37's earlier act; this rule sits above it and must not take it.
        assertEquals("OBSERVE", classify("what did I call this place"));
        // And one of the forms it claims was never reaching it: "what is this" is a substring of
        // "what is this place called", and the identify rule holds that substring and sits higher — so a
        // question about the name of the ground was answered as though an object had been held up to the
        // light. The clause that was meant to own it had been dead since it was written.
        assertEquals("OBSERVE", classify("what is this place called"));
        assertEquals("OBSERVE", classify("whats this place called"));
        // ...and the identify rule keeps everything else it had.
        assertEquals("EXAMINE", classify("what is this"));
        assertEquals("EXAMINE", classify("what is this plant"));
        assertEquals("EXAMINE", classify("identify this mushroom"));

        // And the acts are untouched: naming is naming, mapping is mapping, and looking round is looking round.
        assertEquals("DESIGNATE", classify("call this place Stonefield"));
        assertEquals("SKETCH_MAP", classify("mark this place on my map"));
        assertEquals("OBSERVE", classify("where am I"));
    }

    /**
     * What is waiting on you (#37, V442).
     *
     * <p>The stage records have held every unfinished piece since V58 — which stages are set in, what the next
     * one wants, the span it must cure, the weather it cannot be worked in — and construction_project has held
     * a raising at its percentage. Swept on a booted world, none of it could be asked, and three sentences got
     * a confident answer about something else:
     *
     * <pre>
     *   what am I working on / what is unfinished / what jobs are half done -&gt; nothing at all
     *   how far along is the lean-to  -&gt; TAKE_STOCK_OF_CAMP, a list of what already stands
     *   how far along is the hide     -&gt; MEASURE, "you pace it out and reckon by eye"
     *   how is my shelter holding up  -&gt; TAKE_STOCK_OF_GEAR, the clothes on your back
     * </pre>
     */
    @Test
    void askingWhatIsWaitingOnYou() throws Exception {
        assertEquals("JUDGE_WORK_IN_HAND", classify("what am I working on"));
        assertEquals("JUDGE_WORK_IN_HAND", classify("what is unfinished"));
        assertEquals("JUDGE_WORK_IN_HAND", classify("what jobs are half done"));
        assertEquals("JUDGE_WORK_IN_HAND", classify("how is the work going"));
        assertEquals("JUDGE_WORK_IN_HAND", classify("what is left to do on the shelter"));
        assertEquals("JUDGE_WORK_IN_HAND", classify("how far along is the lean-to"));
        assertEquals("JUDGE_WORK_IN_HAND", classify("how much more does the fence need"));
        assertEquals("JUDGE_WORK_IN_HAND", classify("is the shelter finished"));
        assertEquals("JUDGE_WORK_IN_HAND", classify("is the hide ready"));
        assertEquals("JUDGE_WORK_IN_HAND", classify("what next for the hide"));

        // THE READINGS THAT ALREADY OWN THEIR SUBJECTS KEEP THEM. This rule sits below every one of these on
        // purpose, and the boundary is the whole reason it is placed where it is rather than earlier.
        assertEquals("CHECK_FIRE", classify("is the fire ready"));
        assertEquals("CHECK_CROP", classify("how is the crop"));
        assertEquals("TAKE_STOCK_OF_CAMP", classify("take stock of the camp"));
        assertEquals("INSPECT", classify("check my work"));
        assertEquals("JUDGE_WATER", classify("is this water safe to drink"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("how is my shirt"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("what am I carrying"));

        // AND THE CROPS IN THE PLURAL, which was the only form of that question that failed: "how is the crop"
        // was matched as a literal string, so the singular answered and the way a person with a field says it
        // reached nothing at all.
        assertEquals("CHECK_CROP", classify("how are the crops"));
        assertEquals("CHECK_CROP", classify("how are my crops doing"));

        // THE HOURS STAY WITH THE HOURS. "how long until" is the elapsed-time reading's own question; it is
        // borrowed here only when the sentence names a thing out of the catalogue, which is what tells a hide
        // becoming leather from the sun going down.
        assertEquals("JUDGE_WORK_IN_HAND", classify("how long until the hide is leather"));
        // ...while the hours to dark stay with the sky reading, which has always answered them.
        assertEquals("READ_THE_SKY", classify("how long until dark"));
        assertEquals("READ_THE_SKY", classify("how long until nightfall"), "the sky reading holds every name for dark");
    }

    /**
     * The hours to dark, by whatever name (#37).
     *
     * <p>The sky rule held the exact words "until dark" and the length rule takes any other "how long", so
     * eight ways of asking one question were answered "you pace it out and reckon by eye" — a question about
     * the light answered by pacing out the ground. Measured live, all eight at once.
     *
     * <p>One of them was mine: {@code how long until first light} reached the work-in-hand reading, because
     * that rule borrows "how long until" when the sentence names a catalogue thing and this catalogue holds a
     * rush LIGHT. The sky rule runs before it and now holds the words, which settles it in the right order.
     */
    @Test
    void theHoursToDarkByWhateverName() throws Exception {
        for (String askedInItsOwnWords : new String[]{
                "how long until dark", "how long until nightfall", "how long until dusk",
                "how long until sundown", "how long until sunset", "how long until dawn",
                "how long until first light", "how long until daylight", "how long until it gets dark"}) {
            assertEquals("READ_THE_SKY", classify(askedInItsOwnWords), askedInItsOwnWords);
        }

        // AND THE MEASUREMENTS KEEP THEIRS: a length is still a length, and the days since waking are still
        // reckoned, which is what the length rule's own comment says it is left with.
        assertEquals("MEASURE", classify("how long is this plank"));
        assertEquals("MEASURE", classify("how long have I been here"));
        // ...and a distance to a thing in the country is the bearing reading's, which answers both at once.
        assertEquals("WHICH_WAY", classify("how far is the river"));
    }

    /**
     * The words a player reaches for first (#37/#99).
     *
     * <p>#99's release gate asks that every supported action resolve or fail with a specific observed fact and
     * that nothing fall through to the generic handler. Swept 97 ordinary sentences across fifteen families on
     * a booted world: 76 were answered and <b>15 reached nothing</b> — and for five of those the reading they
     * wanted was already there, reachable only by a different form of words:
     *
     * <pre>
     *   what tracks are here   -&gt; TRACK          |  what has been through here  -&gt; nothing
     *   how heavy is my pack   -&gt; gear reading   |  how much can I carry         -&gt; nothing
     *   scout the ridge        -&gt; SCOUT          |  what is over that ridge      -&gt; nothing
     *   forage around here     -&gt; FORAGE_GROUND  |  gather what is useful        -&gt; nothing
     *   build a shelter        -&gt; the assembly   |  start a shelter              -&gt; nothing
     * </pre>
     *
     * <p>Each of these is the same reading reached by the words people actually use. The last is a verb rather
     * than a phrase: every assembly's keywords are written with "build", "make" or "raise", so one rewrite in
     * the matcher serves all hundred builds instead of a hundred keywords in a migration.
     */
    @Test
    void theWordsAPlayerReachesForFirst() throws Exception {
        // What came through — the question form of reading the ground.
        assertEquals("TRACK", classify("what has been through here"));
        assertEquals("TRACK", classify("what came through here"));
        assertEquals("TRACK", classify("what tracks are here"), "which already worked");

        // What you can still carry, which the gear reading reports on every answer.
        assertEquals("TAKE_STOCK_OF_GEAR", classify("how much can I carry"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("can I carry all this"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("am I overloaded"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("how heavy is my pack"), "which already worked");

        // What lies beyond the ridge, asked as a question — and the looking keeps its own.
        assertEquals("SCOUT", classify("what is over that ridge"));
        assertEquals("SCOUT", classify("what lies beyond the treeline"));
        assertEquals("SCOUT", classify("scout the ridge"), "which already worked");
        assertNotEquals("SCOUT", classify("climb the ridge"), "climbing is not scouting");

        // A forage said without naming what to pick up.
        assertEquals("FORAGE_GROUND", classify("gather what is useful"));
        assertEquals("FORAGE_GROUND", classify("see what is lying about"));
        assertEquals("FORAGE_GROUND", classify("forage around here"), "which already worked");

        // Cooking what you happen to have, which is the sentence of somebody with a pack at a fire.
        assertEquals("COOK_MEAT", classify("cook what I have"));
        assertEquals("COOK_MEAT", classify("cook something"));
        assertEquals("COOK_MEAT", classify("roast the meat"), "which already worked");

        // And what is waiting on you, asked of yourself rather than of the work.
        assertEquals("JUDGE_WORK_IN_HAND", classify("what should I do next"));
        assertEquals("JUDGE_WORK_IN_HAND", classify("what is there to do"));

        // THE ACTS THESE SIT BESIDE ARE UNTOUCHED: a drink is a drink, a fire is lit and not built, and
        // gathering a named thing still gathers that thing.
        assertEquals("DRINK", classify("drink some water"));
        assertEquals("LIGHT_FIRE", classify("start a fire"), "a fire is lit, not raised");
        assertEquals("GATHER_PLANT", classify("pick the berries"), "the plant gather owns the berry picking");
        assertEquals("GATHER_BRANCHES", classify("gather branches"));
    }

    /**
     * Asking what you have worked out for yourself (#37/#99, V444).
     *
     * <p>{@code chronicle_discovery} was written in two places out of five hundred processes, so the question
     * had almost nothing to answer from AND no words to reach it by. Measured live: {@code what have I
     * discovered}, {@code what do I know how to make} and {@code what can I make} were all misses.
     */
    @Test
    void askingWhatYouHaveWorkedOut() throws Exception {
        assertEquals("JUDGE_LEARNING", classify("what have I learned"));
        assertEquals("JUDGE_LEARNING", classify("what have I discovered"));
        assertEquals("JUDGE_LEARNING", classify("what do I know how to make"));
        assertEquals("JUDGE_LEARNING", classify("what can I make"));
        assertEquals("JUDGE_LEARNING", classify("what have I worked out"));

        // AND THE MAKING ITSELF IS UNTOUCHED, which is the boundary that matters: asking what you know how to
        // make is not asking to make something, and MAKING IS NOT DOING cuts both ways (#37).
        assertEquals("CRAFT_BASKET", classify("make a basket"));
        assertEquals("CRAFT_KNIFE", classify("make a knife"));
        assertEquals("JUDGE_WORK_IN_HAND", classify("what am I working on"));
    }

    /**
     * Asking what grows here (#37/#99, V445).
     *
     * <p>chunk_flora carries 1,440 rows and flora_definition 102 kinds with their tools, their poisons and
     * their regrowth; every gathering act reads all of it and the question reached nothing. A keeper could
     * strip a patch of plantain and never be told what was growing under their feet.
     */
    @Test
    void askingWhatGrowsHere() throws Exception {
        assertEquals("JUDGE_FLORA", classify("what grows here"));
        assertEquals("JUDGE_FLORA", classify("what plants are here"));
        assertEquals("JUDGE_FLORA", classify("what plants grow here"));
        assertEquals("JUDGE_FLORA", classify("what is growing here"));
        assertEquals("JUDGE_FLORA", classify("what can I pick here"));

        // AND THE PICKING IS STILL THE PICKING. Nothing is gathered by asking, and asking is not gathering:
        // both directions, because this rule sits among the gathering verbs.
        assertEquals("GATHER_PLANT", classify("pick the plantain"));
        assertEquals("GATHER_PLANT", classify("gather berries"), "the plant gather owns the berries");
        assertEquals("FORAGE_GROUND", classify("forage around here"));
        // #1005 CHANGED THIS ANSWER, and the player found out the hard way. This asserted GATHER_PLANT,
        // and in a real playthrough "Gather plant fibre" FAILED with "you look for fibre here, but none grows
        // within reach" on ground where "Gather plant fiber" succeeded four times. One request, two spellings,
        // two different actions — and the British one was the one that did not work. The generic phrase now
        // reaches the fibre gatherer whichever way it is spelled; a QUALIFIED fibre ("root fibre", "bark
        // fibre") is still the plant, which the case above this one holds.
        assertEquals("GATHER_FIBER", classify("gather plant fibre"), "either spelling, the same action (#1005)");
        assertEquals("GATHER_FIBER", classify("gather plant fiber"), "and the American spelling it always was");
    }

    /**
     * Asking what could be raised here (#37/#99, V446).
     *
     * <p>110 verified builds, each with a first stage that declares what it wants, eight of them gated to
     * particular ground — all read when a keeper NAMES a thing to build, and nothing could ask the question
     * the other way round. The only way to learn what this ground would take was to guess a name and be
     * refused, one guess at a time.
     */
    @Test
    void askingWhatCouldBeRaisedHere() throws Exception {
        assertEquals("JUDGE_RAISING", classify("what can I build here"));
        assertEquals("JUDGE_RAISING", classify("what could I build here"));
        assertEquals("JUDGE_RAISING", classify("what can be built here"));
        assertEquals("JUDGE_RAISING", classify("what could I put up here"));

        // AND EVERY BUILDING VERB STILL BUILDS, which is the boundary: nothing is raised by asking, and asking
        // is not raising. The rule is held to the question forms for exactly this reason.
        assertEquals("BUILD_FIRE_PIT", classify("build a fire pit"));
        assertEquals("WORK_LEAN_TO", classify("build a lean-to"), "the lean-to branch reads \"build\" as working on it");
        assertEquals("BUILD_FENCE", classify("build a fence"));
        assertEquals("JUDGE_WORK_IN_HAND", classify("what am I working on"));
        assertEquals("JUDGE_FLORA", classify("what grows here"));
    }

    /**
     * Asking whether this ground is worth stopping on (#37/#99, V447).
     *
     * <p>Water, fuel, a roof, the bed and whose country it is — five records, every one of them already read by
     * some act, and the question reached nothing. The only way to learn whether ground was worth camping on was
     * to spend the night on it and find out.
     */
    @Test
    void askingWhetherThisGroundIsWorthStoppingOn() throws Exception {
        assertEquals("JUDGE_CAMP_GROUND", classify("is this a good place to camp"));
        assertEquals("JUDGE_CAMP_GROUND", classify("is this a good camp"));
        assertEquals("JUDGE_CAMP_GROUND", classify("is this a good place to sleep"));
        assertEquals("JUDGE_CAMP_GROUND", classify("should I camp here"));
        assertEquals("JUDGE_CAMP_GROUND", classify("is this ground good enough to camp on"));

        // AND THE ACTS OF STOPPING KEEP THEIRS. Asking where to lie down is not lying down, and the sleeping,
        // the resting and the bed-making all still answer their own sentences.
        assertEquals("SLEEP", classify("sleep until morning"));
        assertEquals("REST", classify("rest a while"));
        assertEquals("MAKE_BED", classify("make a bed"));
        assertEquals("JUDGE_PLACE", classify("what do I know about this place"));
        assertEquals("JUDGE_FLORA", classify("what grows here"));
    }

    /**
     * Asking what tools you still want (#37/#99, V448).
     *
     * <p>Three tool classes gate two hundred works and tool_profile says which items satisfy each. The gear
     * reading answers what a keeper HAS; nothing answered what they LACK, and `what tools do I need` reached
     * nothing — so the way to find out was one refusal at a time, each costing the walk to the work.
     */
    @Test
    void askingWhatToolsYouStillWant() throws Exception {
        assertEquals("JUDGE_TOOLS", classify("what tools do I need"));
        assertEquals("JUDGE_TOOLS", classify("what tools am I missing"));
        assertEquals("JUDGE_TOOLS", classify("what tool do I need"));
        assertEquals("JUDGE_TOOLS", classify("what tools should I make"));

        // AND THE GEAR READING KEEPS WHAT IT HAS ALWAYS ANSWERED, which is the boundary this rule is gated for:
        // what you HAVE is the gear reading's, what you LACK is this one's.
        assertEquals("TAKE_STOCK_OF_GEAR", classify("what tools do I have"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("check my tools"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("what am I carrying"));

        // ...and making a tool is still making it.
        assertEquals("CRAFT_KNIFE", classify("make a knife"));
        assertEquals("CRAFT_HATCHET", classify("make a hatchet"));
    }

    /**
     * Asking how unseen you are (#37/#93, V449).
     *
     * <p>The ambush odds have read a camouflage cloak, a hide screen and a scent-mask bundle since #93, and a
     * brushed-out trail keeps four hours in {@code chronicle.trail_hidden_at}. None of it could be asked, so
     * gear made expressly for not being seen was invisible in both senses.
     */
    @Test
    void askingHowUnseenYouAre() throws Exception {
        assertEquals("JUDGE_UNSEEN", classify("am I hidden"));
        assertEquals("JUDGE_UNSEEN", classify("how close can I get"));
        assertEquals("JUDGE_UNSEEN", classify("will they see me"));
        assertEquals("JUDGE_UNSEEN", classify("can I get close"));

        // AND THE ACTS OF HIDING KEEP THEIRS. Asking whether you are hidden is not hiding, and the three acts
        // that actually hide a Chronicle — going to ground, covering a trail, scouting for danger — are
        // untouched.
        assertEquals("SCOUT", classify("look for danger"));
        assertEquals("HIDE_TRAIL", classify("cover my trail"));
        assertEquals("DISENGAGE", classify("back away slowly"));
        assertEquals("TRACK", classify("follow the tracks"));
    }

    /**
     * Turning stock out, and bringing them in (#37/V450).
     *
     * <p>Everything about keeping stock read ONE thing — whether a pen stood on the keeper's ground — so the
     * trade-off a stock-keeper makes twice a day was not the player's to make. `let the animals out` reached
     * nothing at all, which is how the gap was found.
     */
    @Test
    void turningStockOutAndBringingThemIn() throws Exception {
        assertEquals("TURN_OUT_STOCK", classify("let the animals out"));
        assertEquals("TURN_OUT_STOCK", classify("turn the stock out"));
        // ...but a drive that names where they are going is a DRIVE, and has been since #106: the keeper walks
        // them there. These two rules take the sentence with no destination in it, which is the state change.
        assertEquals("MOVE", classify("drive the herd out to grass"));
        assertEquals("MOVE", classify("put the animals out to graze"));

        assertEquals("BRING_IN_STOCK", classify("bring the animals in"));
        assertEquals("BRING_IN_STOCK", classify("get the stock in"));
        assertEquals("BRING_IN_STOCK", classify("shut the beasts in"));
        assertEquals("BRING_IN_STOCK", classify("bring them in for the night"));

        // AND THE VERBS THESE SIT AMONG KEEP THEIRS. "let" and "put" and "get" belong to half the game, and the
        // rule is gated on the stock words for exactly that reason: a rope is not a herd.
        assertEquals("DROP", classify("put the basket down"));
        // The rule yields the feeding branch once a beast of that kind is kept: the data decides it, which
        // is #106's own settlement. The stub keeps an OX now (V453), and "the stock" names no species, so
        // this one reaches FEED_ANIMAL through namesAKeptAnimal rather than through the keeper's own flock.
        assertEquals("FEED_ANIMAL", classify("feed the stock"));
        assertEquals("CHECK_STOCK", classify("how are the animals"));
        assertEquals("TEND_ANIMAL", classify("tend the sick goat"));

        // THE GATE STANDS FOR THE ANIMALS BEHIND IT (#37). Both rules above ask the sentence to name the
        // KEEPER'S OWN -- a species they keep, or "them", "the herd", "the flock" -- and a keeper who says
        // "open the pen" has named the structure instead. Measured with twelve goats standing in it, every
        // one of these reached nothing.
        //
        // The act's own prose is what settles it: `let them out` answers "You OPEN THE WAY and drive them
        // out", so opening is already what it does, and the sentence that says open could not reach it.
        assertEquals("TURN_OUT_STOCK", classify("open the pen"));
        assertEquals("TURN_OUT_STOCK", classify("open the gate"));
        assertEquals("TURN_OUT_STOCK", classify("open the pen gate"));
        assertEquals("TURN_OUT_STOCK", classify("open the fold"));
        assertEquals("TURN_OUT_STOCK", classify("unlatch the pen"));
        assertEquals("BRING_IN_STOCK", classify("close the pen"));
        assertEquals("BRING_IN_STOCK", classify("shut the gate"));
        assertEquals("BRING_IN_STOCK", classify("close the paddock"));
        assertEquals("BRING_IN_STOCK", classify("bar the gate"));
        // `latch the gate` and `bar the gate` hold none of the verbs the inward list knows -- bring, gather,
        // get, shut, drive, pen -- so the enclosure question has to be asked BEFORE that list refuses them.
        // Both reached nothing until it moved up, which is why they are asserted separately.
        assertEquals("BRING_IN_STOCK", classify("latch the gate"));
        // AND UNLATCH IS THE OPENING, not a latching, though it contains the word.
        assertNotEquals("BRING_IN_STOCK", classify("unlatch the gate"));

        // NOT A THING A KEEPER BUILDS. A pen is also a construction, and these reach BUILD_PEN and the
        // assembly matcher a few hundred lines above either rule -- held a second time by the making guard,
        // because a rule that is only safe where it happens to stand is one edit away from not being safe.
        assertEquals("BUILD_PEN", classify("build a pen"));
        assertEquals("BUILD_PEN", classify("make a goat pen"));
        assertNotEquals("TURN_OUT_STOCK", classify("raise a gate"));
        assertNotEquals("BRING_IN_STOCK", classify("put up a gate"));
        assertNotEquals("TURN_OUT_STOCK", classify("hang the gate"));

        // AND A DOOR IS NOT AN ENCLOSURE. Six assemblies own door phrases and a dwelling's door has nothing
        // to do with the stock, so a bare "door" is deliberately absent from the enclosure words.
        assertNotEquals("TURN_OUT_STOCK", classify("open the door"));
        assertNotEquals("BRING_IN_STOCK", classify("close the door"));
        assertEquals("OPEN_CONTAINER", classify("open the container"), "nor is a container");
    }

    /**
     * KILLING A BEAST YOU KEEP (#37/#99, V453) - the one thing a keeper of this world could never do.
     *
     * <p>Measured live on a keeper standing beside three oxen of their own, before this existed: NINE of
     * thirteen ordinary sentences reached nothing at all.
     *
     * <pre>
     *   kill the ox           -&gt; UNKNOWN   "You spend the effort and come back with only the effort."
     *   slaughter the ox      -&gt; UNKNOWN   "It does not come to anything."
     *   cull the herd         -&gt; UNKNOWN   "You try, and the effort goes into the air."
     *   kill one of my oxen   -&gt; UNKNOWN
     *   take the ox for meat  -&gt; UNKNOWN
     *   put the ox down       -&gt; DROP      "You are not carrying anything by that name."
     *   kill the goat         -&gt; HUNT      "the animal breaks away through the cover"
     * </pre>
     *
     * <p>That last one is the worst of them: on a species the hunt's gate happens to name, a keeper's own tamed
     * goat was hunted, and fled from them across their own pen.
     */
    @Test
    void killingABeastYouKeep() throws Exception {
        assertEquals("SLAUGHTER_STOCK", classify("kill the ox"));
        assertEquals("SLAUGHTER_STOCK", classify("slaughter the ox"));
        assertEquals("SLAUGHTER_STOCK", classify("kill one of my oxen"));
        assertEquals("SLAUGHTER_STOCK", classify("take the ox for meat"));
        // "put down" is DROP's, and stays DROP's for everything that is not a beast of the keeper's own.
        assertEquals("SLAUGHTER_STOCK", classify("put the ox down"));
        assertEquals("DROP", classify("put the basket down"));
        // AND THE FAMILY WORDS, which name no species. A keeper culling says this and nothing more.
        assertEquals("SLAUGHTER_STOCK", classify("cull the herd"));
        assertEquals("SLAUGHTER_STOCK", classify("cull one of the flock"));
        // AND THE PLURAL, which the key+"s" rule could never hear: 15 of the 215 species in the registry do not
        // take an s, and the keeper who says "oxen" is by definition the keeper with more than one to cull.
        assertEquals("SLAUGHTER_STOCK", classify("cull one of the oxen"));
        assertEquals("SLAUGHTER_STOCK", classify("slaughter the oxen"));
    }

    /**
     * AND WHAT THE ACT MUST NOT TAKE, which is the half that makes a new rule safe rather than merely new.
     *
     * <p>The verbs are shared with the hunt and always will be; what tells the two apart is whether the animal
     * is YOURS, which is the data's answer and not the sentence's. The butchering verbs are deliberately left
     * alone: {@code kill the ox} leaves a carcass and {@code butcher it} then works it, which is the real order
     * of the work, and claiming both for one act would collapse two steps and break butchering a wild kill.
     */
    @Test
    void whatTheSlaughterMustNotTake() throws Exception {
        // Not yours: still a hunt. The eleven literals in the hunt's own gate cover this one.
        assertEquals("CONFRONT_WILDLIFE", classify("kill the wolf"));
        // Butchering stays with the carcass.
        assertNotEquals("SLAUGHTER_STOCK", classify("butcher the deer"));
        assertNotEquals("SLAUGHTER_STOCK", classify("skin the carcass"));
        // THE SUBSTRING, which this project has been bitten by four times: "the stock" is inside "the stockade".
        assertEquals("BUILD_FENCE", classify("put up a stockade"));
        // And the readings and the other stock acts keep every word of theirs.
        assertEquals("TURN_OUT_STOCK", classify("turn the stock out"));
        assertEquals("BRING_IN_STOCK", classify("get the stock in"));
        assertEquals("CHECK_STOCK", classify("how are the animals"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("take stock of my gear"));
        assertEquals("FEED_ANIMAL", classify("feed the stock"));
    }

    /**
     * THE HUNT READS ITS OWN CATALOGUE (#99). The gate named eleven animals as literals against a registry of
     * about a hundred and ninety, while {@code confront} has read the whole registry by name since V408 — so
     * the service stood ready and the gate was what never let the sentence through. Measured on a booted world
     * before the fix, every one of these answered with the generic witness line: <i>"Whatever you meant by
     * that, your hands find no purchase on it."</i>
     */
    @Test
    void anyAnimalTheWorldHoldsCanBeHunted() throws Exception {
        assertEquals("CONFRONT_WILDLIFE", classify("hunt the hedgehog"));
        assertEquals("CONFRONT_WILDLIFE", classify("hunt the pheasant"));
        assertEquals("CONFRONT_WILDLIFE", classify("hunt the partridge"));
        assertEquals("CONFRONT_WILDLIFE", classify("hunt the squirrel"));
        assertEquals("CONFRONT_WILDLIFE", classify("hunt the badger lizard"));
        // And the other verbs a hunter uses, which were in the gate all along and had nothing to pair with.
        assertEquals("CONFRONT_WILDLIFE", classify("stalk the lynx"));
        assertEquals("CONFRONT_WILDLIFE", classify("shoot the duck"));
        assertEquals("CONFRONT_WILDLIFE", classify("spear the beaver"));
        assertEquals("CONFRONT_WILDLIFE", classify("hunt the otter"));
    }

    /**
     * The generic word for it, which failed too. {@code confrontWhateverIsHere} has existed all along to answer
     * exactly this — carnivores first, because the dangerous thing is what notices you when you go looking for
     * "something to hunt" — and no sentence could reach it.
     */
    @Test
    void theGenericWordForAHuntReachesTheHunt() throws Exception {
        assertEquals("CONFRONT_WILDLIFE", classify("hunt something"));
        assertEquals("CONFRONT_WILDLIFE", classify("hunt anything"));
        // A hunter who says this is going hunting, not rummaging through their own pack, which is what EAT did.
        assertEquals("CONFRONT_WILDLIFE", classify("kill something to eat"));
    }

    /**
     * AND THE BOUNDARIES, which is the half that makes widening a gate safe rather than merely wider.
     *
     * <p>Each of these shares a verb with the hunt, and several share a WORD with the catalogue: the monster keys
     * are where the dangerous head nouns live, and {@code cinder_jackal_pack} would have made "throw the pack
     * down" a hunt if MONSTRUM were not excluded. Measured live, all of these keep the intent they had.
     */
    @Test
    void sentencesThatShareTheHuntsVerbsAreNotHunts() throws Exception {
        assertNotEquals("CONFRONT_WILDLIFE", classify("throw the pack down"));
        assertNotEquals("CONFRONT_WILDLIFE", classify("throw something on the fire"));
        assertEquals("LIGHT_FIRE", classify("strike the flint"));
        assertNotEquals("CONFRONT_WILDLIFE", classify("hunt for firewood"));
        assertNotEquals("CONFRONT_WILDLIFE", classify("kill the weeds"));
        assertNotEquals("CONFRONT_WILDLIFE", classify("attack the stump"));
        assertEquals("HARVEST_CARCASS", classify("butcher the deer"));
        // Making is not doing: the verbs that MAKE a bow still make one.
        assertNotEquals("CONFRONT_WILDLIFE", classify("carve a bow"));
        assertNotEquals("CONFRONT_WILDLIFE", classify("string the bow"));
        // The eleven literals are kept, so none of them can regress while the registry answer grows.
        assertEquals("CONFRONT_WILDLIFE", classify("hunt the deer"));
        assertEquals("CONFRONT_WILDLIFE", classify("hunt the boar"));
        assertEquals("CONFRONT_WILDLIFE", classify("hunt the rabbit"));
    }

    /**
     * The knife reads the same catalogue the hunt does (#37/#99).
     *
     * <p>#827 made the hunting gate ask the registry instead of guessing from eleven literals. The butchering
     * gate one method away kept guessing from ten - deer, boar, elk, aurochs, hare, rabbit, goat, wolf, bear,
     * fox - so measured live: {@code butcher the ox} and {@code quarter the ox} reached NOTHING while
     * {@code skin the ox} and {@code gut the ox} worked, because a second butchering rule in {@code classify}
     * matches those two by phrase and asks for no species at all. Two rules for one act, disagreeing.
     */
    @Test
    void anyBodyTheWorldHoldsCanBeButchered() throws Exception {
        // The ten literals the gate knew are kept, so none of them can regress.
        assertEquals("HARVEST_CARCASS", classify("butcher the deer"));
        assertEquals("HARVEST_CARCASS", classify("skin the boar"));
        // And the ones it had never heard of, over bodies it would have skinned without complaint.
        assertEquals("HARVEST_CARCASS", classify("butcher the ox"));
        assertEquals("HARVEST_CARCASS", classify("quarter the ox"));
        assertEquals("HARVEST_CARCASS", classify("butcher the hedgehog"));
        assertEquals("HARVEST_CARCASS", classify("butcher the lynx"));
        assertEquals("HARVEST_CARCASS", classify("butcher the beaver"));
        // Said in the plural, because a keeper with one ox does not say oxen (V453 gave pluralOf; the hunt's
        // and the knife's shared matcher was still appending a bare s after it).
        assertEquals("HARVEST_CARCASS", classify("butcher the oxen"));
        // The phrase-matched rule in classify() still answers with no species named at all.
        assertEquals("HARVEST_CARCASS", classify("skin the ox"));
        assertEquals("HARVEST_CARCASS", classify("gut the ox"));
        assertEquals("HARVEST_CARCASS", classify("butcher the carcass"));
    }

    /**
     * What the widened knife must NOT take. The half that makes a new rule safe rather than merely new.
     */
    @Test
    void whatTheKnifeMustNotTake() throws Exception {
        // A FISH IS NOT BUTCHERED. fillet_fish, dry_fish and brine_fish are keyed on the word "fish" and own
        // these verbs; AQUATIC is excluded in play by the registry's own movement_class, which draws the line
        // itself - beaver, river otter and muskrat are AMPHIBIOUS and are very much skinned.
        assertNotEquals("HARVEST_CARCASS", classify("butcher the trout"));
        assertNotEquals("HARVEST_CARCASS", classify("fillet the fish"));
        // MONSTRUM stays out, for the reason namesWildQuarry gives: its head nouns are pack/swarm/cluster.
        assertNotEquals("HARVEST_CARCASS", classify("butcher the troll"));
        // Verbs this gate shares with other work, each of which must keep its own phrase.
        assertEquals("TREAT_WOUND", classify("dress the wound"));
        assertEquals("HARVEST_CROP", classify("harvest the crop"));
        assertEquals("RAID_HIVE", classify("harvest the hive"));
        assertEquals("RAID_HIVE", classify("harvest the honey"));
        // THE SUBSTRING, for the fifth time in this project: "ox" is inside "oxbow".
        assertNotEquals("HARVEST_CARCASS", classify("cross at the oxbow"));
    }

    /**
     * Asking where there is to go (#37/#99, V451).
     *
     * <p>The last miss on the release-gate sweep. Three records hold the answer — the visit count, the grid and
     * the places a keeper named — and every one is read by something else already. A keeper could ask the
     * bearing TO a named place, and could not ask what there was.
     */
    @Test
    void askingWhereThereIsToGo() throws Exception {
        assertEquals("JUDGE_WHERE_TO_GO", classify("where should I go"));
        assertEquals("JUDGE_WHERE_TO_GO", classify("where could I go"));
        assertEquals("JUDGE_WHERE_TO_GO", classify("where have I not been"));
        assertEquals("JUDGE_WHERE_TO_GO", classify("which way should I go"));

        // AND THE GOING ITSELF IS UNTOUCHED, which is the boundary: asking where there is to go is not going,
        // and the bearing reading keeps the question about a NAMED kind of ground.
        assertEquals("WHICH_WAY", classify("which way is the marsh"));
        assertEquals("MOVE", classify("go north"));
        assertEquals("TRAVEL", classify("travel to Stonefield"));
        assertEquals("JUDGE_PLACE", classify("what do I know about this place"));
        assertEquals("SCOUT", classify("what is over that ridge"));
    }

    /**
     * THE PLAYER'S WORD FOR A BELT (#37/#99, V456).
     *
     * <p>Eight processes produce an item whose own {@code display_name} ends in "belt" — bark, cordage, cordage
     * tool, fibre, leather, leather pouch, leather utility, rawhide — and not one of them answered to that
     * word, because seven advertise GIRDLE phrases and the eighth advertises STRAP ones. Every material-named
     * belt sentence therefore fell to the single generic {@code CRAFT_BELT} rule here. Measured live:
     *
     * <pre>
     * make a leather belt    CRAFT_BELT        "You lay out the FIBRE to make a belt…"
     * make a leather girdle  PROCESS_MATERIAL  "Fit a leather girdle…"            correct, same garment
     * make a cordage belt    CRAFT_BELT        fibre                              wrong
     * belt bag               PROCESS_MATERIAL  sew_leather_pouch                  correct
     * make a belt bag        CRAFT_BELT        fibre                              wrong
     * </pre>
     *
     * <p>That last pair is the sharpest reading: <b>adding the making verb is what broke it.</b> The cause was
     * an {@code ||} arm with no gate of its own — the girdle half deferred to the catalogue and the belt half
     * did not, and the comment explaining that only ever asked whether claiming "girdle" would steal a
     * recipe's phrases, never whether the ungated "belt" arm already did.
     *
     * <p>Asserted in both directions, because the bare word must NOT move: no recipe claims a plain "belt" or
     * "girdle", so those still reach this rule, which is the right answer to a sentence naming no material.
     */
    @Test
    void theMaterialNamedBeltsGoToTheirOwnRecipeAndTheBareWordDoesNot() throws Exception {
        // processMatches=true stands for "the catalogue answers this", which after V456 it does for every
        // material-named belt phrase and for "make a belt bag" (sew_leather_pouch's own "belt bag").
        for (String said : new String[]{
                "make a fibre belt", "make a bark belt", "make a cordage belt", "make a rawhide belt",
                "make a leather belt", "make a leather tool belt", "make a leather pouch belt",
                "make a cordage tool belt", "make a belt bag",
                // The girdle side, which has deferred since #37 and must keep doing so.
                "make a leather girdle", "make a cordage girdle"})
            assertNotEquals("CRAFT_BELT", classify(said, true),
                () -> "\"" + said + "\" names a material the catalogue has a belt recipe for");

        // THE BARE WORD STAYS. Nothing in the catalogue claims a plain "belt" or "girdle", so the matcher
        // answers nothing and this rule is the honest destination.
        assertEquals("CRAFT_BELT", classify("make a belt", false));
        assertEquals("CRAFT_BELT", classify("make a girdle", false));
        assertEquals("CRAFT_BELT", classify("craft a belt", false));
        assertEquals("CRAFT_BELT", classify("weave a girdle", false));

        // And the neighbours this rule has always had to leave alone.
        assertNotEquals("CRAFT_BELT", classify("belt out a song"));
        assertNotEquals("CRAFT_BELT", classify("put on my belt"));
        assertNotEquals("CRAFT_BELT", classify("take off the belt"));
    }

    /**
     * A RECIPE'S OWN NAME, SAID WHOLE, IS A REQUEST FOR THAT RECIPE (#37/#99).
     *
     * <p>This chain is consulted before the two-axis matcher ever sees the sentence, and it matches on raw
     * substrings with no word boundaries — so it had first claim on every phrase the catalogue advertises.
     * Swept all 2,337 distinct {@code material_process} keywords through a running stack, 0 no-reply: 66 were
     * taken by an intent here before the catalogue was asked. The intent beside each phrase below is the one
     * that was measured taking it.
     *
     * <p>Both halves of the guard are asserted, because either alone is wrong: the phrase must be one the
     * catalogue advertises AND one it can actually answer.
     */
    @Test
    void aRecipesOwnNameSaidWholeReachesTheRecipe() throws Exception {
        for (String[] c : new String[][]{
                {"slake the quicklime", "DRINK"},
                {"drop spindle", "DROP"},
                {"ox yoke", "JUDGE_HAULAGE"},
                {"water dipper", "COLLECT_WATER"},
                {"fix a meal", "REPAIR_ITEM"},
                {"make a tracking marker bundle", "TRACK"},
                {"covered basket", "CLOSE_CONTAINER"},
                {"recover the iron", "PICK_UP"},
                {"hone stone", "REPAIR_ITEM"},
                {"take the flesh off", "UNEQUIP"}})
            assertEquals("UNKNOWN", classify(c[0], true),
                () -> "\"" + c[0] + "\" is a recipe's own name and this chain took it as " + c[1]);

        // THE HALF THAT MAKES IT SAFE. The same phrases with the catalogue unable to answer them: the Java
        // intent keeps them, because standing aside there would trade a wrong answer for no answer at all.
        // Eight of the sixty-six are exactly this case — a missing subject term, which is data work.
        assertEquals("DRINK", classify("slake the quicklime", false));
        assertEquals("DROP", classify("drop spindle", false));
        assertEquals("JUDGE_HAULAGE", classify("ox yoke", false));

        // THE BARE VERBS, and why neither a word count nor a list of exceptions is needed. All four are real
        // catalogue keywords and all four are in the fake catalogue above, so the first half of the guard says
        // yes to them. A bare verb names no material, so no process's subject gate passes, the second half is
        // false in play, and they keep the intents a Chronicle saying one word actually means.
        assertEquals("REPAIR_ITEM", classify("fix", false));
        assertEquals("EQUIP", classify("dress", false));
        assertEquals("MARK", classify("carve", false));
        assertEquals("REPAIR_ITEM", classify("reinforce", false));

        // AND A SENTENCE THE CATALOGUE CAN ANSWER BUT DOES NOT ADVERTISE WORD FOR WORD is untouched. This is
        // the direction that would make the guard a free-for-all if the whole-sentence half were dropped: each
        // of these contains a phrase from the fake catalogue and is not one.
        assertEquals("DRINK", classify("drink the water", true));
        assertEquals("DROP", classify("drop the spindle", true));
    }

    /**
     * A WORD INSIDE ANOTHER WORD (#37). The stock-welfare rule took the ailment words by raw {@code contains},
     * and "lame" sits inside FLAME, LAMELLA and LAMELLAR. So a Chronicle tending their fire — `fan the flame`,
     * `blow on the flame`, `the flame is low`, `how is the flame` — was answered "You keep no tamed animals,
     * and there is nothing of yours to look over."
     *
     * <p>It was found from the other end: `lamellar armour` and `lace the lamellae` are the OWN advertised
     * keywords of assemble_lamellar_armor and cut_lamellae, and both recipes were unreachable by their own
     * names because this rule claimed the phrase first. One substring, two families, and the line directly
     * below the defect already used word() because "fit" sits inside PROFIT and OUTFIT.
     */
    @Test void theFlameWasNeverLame() throws Exception {
        for (String phrase : new String[]{"fan the flame", "blow on the flame", "the flame is low",
                                          "how is the flame", "lamellar armour", "lace the lamellae"})
            assertNotEquals("CHECK_STOCK", classify(phrase), phrase);

        // AND THE AILMENT ITSELF IS UNTOUCHED, which is the boundary: the rule exists because in this world
        // nothing goes lame except a kept animal, and a keeper says "is he limping" without naming the species.
        assertEquals("CHECK_STOCK", classify("is the goat lame"));
        assertEquals("CHECK_STOCK", classify("is he limping"));
        assertEquals("CHECK_STOCK", classify("is the ewe lame"));
    }

    /**
     * THE VERBS KNEW ONE NOUN (#37). Breathing a banked fire back up hung off the word "ember" alone, so
     * `fan the embers` was answered and `fan the fire`, `blow on the fire`, `coax the fire` and `fan the flame`
     * reached nothing at all — the same act, said the way most people say it.
     *
     * <p>And blowing a flame OUT is the opposite act, which this rule could easily have swallowed. The killing
     * sense was itself unreachable: EXTINGUISH_FIRE knew extinguish, put out, douse, smother, stamp and quench,
     * and not the plainest one of all. Both directions are asserted here because each is the other's guard.
     */
    @Test void theFireIsFannedByWhateverItIsCalled() throws Exception {
        for (String phrase : new String[]{"fan the fire", "blow on the fire", "fan the flame", "blow on the flame",
                                          "coax the fire", "breathe on the coals", "fan the embers"})
            assertEquals("LIGHT_FIRE", classify(phrase), phrase);

        for (String phrase : new String[]{"blow out the fire", "blow the fire out", "blow out the flame",
                                          "blow it out", "snuff the flame", "snuff it", "snuff out the embers"})
            assertEquals("EXTINGUISH_FIRE", classify(phrase), phrase);

        // Blowing is the one killing word that is not unambiguous, so it only counts as killing beside "out" —
        // and these two must stay nobody's, or the guard is just a wider hole.
        assertEquals("UNKNOWN", classify("blow the dust off the stone"));
        assertEquals("UNKNOWN", classify("blow my nose"));

        // The neighbouring fire acts keep their own verbs.
        assertEquals("FEED_FIRE", classify("feed the fire"));
        assertEquals("BANK_FIRE", classify("bank the fire"));
        assertEquals("LIGHT_FIRE", classify("light the fire"));
        assertEquals("CHECK_FIRE", classify("how is the fire"));
        assertEquals("EXTINGUISH_FIRE", classify("douse the fire"));
        assertEquals("EXTINGUISH_FIRE", classify("smother it"));
    }

    /**
     * THE GARMENT IS CALLED WHAT IT IS (#37/#99, V457).
     *
     * <p>Nine processes make an item called a tunic, leggings, trousers or a sling, and advertised only the
     * other word for it — jerkin, chaps, breeches, strap, carrier. The item's own name could pass neither of
     * the matcher's gates, so this rule, which names "tunic", "legging" and "trouser" outright and had no gate
     * at all, answered with one generic garment.
     *
     * <p><b>And it was worse than a generic answer, which is why the data had to come first.</b> Measured
     * through the shipped matcher over a dump of the catalogue, before V457 these phrases resolved to a
     * stranger: {@code make a leather tunic} and {@code make leather leggings} both reached
     * {@code make_waterskin}, {@code make a bark tunic} reached {@code make_bark_container}, and
     * {@code fur leggings} reached {@code line_with_fur}. Gating this rule alone would have traded a generic
     * garment for a water bottle.
     *
     * <p>Asserted in both directions, because the bare words must NOT move: no recipe claims a plain "tunic",
     * "leggings" or "trousers", so those still reach this rule — the honest answer to a sentence naming no
     * material, exactly as {@code make a belt} and {@code make a girdle} do above.
     */
    @Test
    void theGarmentNamedByItsOwnWordGoesToItsOwnRecipe() throws Exception {
        for (String said : new String[]{
                "make a leather tunic", "make a hide tunic", "make a bark tunic", "make a reed tunic",
                "make fur leggings", "make leather leggings", "make hide trousers",
                "make a fibre carry sling", "make a leather bottle sling",
                // The catalogue's own words, which have always reached their recipes and must keep doing so.
                "make a leather jerkin", "make a hide jerkin", "make fur chaps", "make leather chaps",
                "make hide breeches", "make a fibre carry strap", "make a leather bottle carrier"})
            assertNotEquals("CRAFT_GARMENT", classify(said, true),
                () -> "\"" + said + "\" names a garment the catalogue has a recipe for");

        // THE BARE WORDS STAY. Nothing claims a plain tunic, leggings or trousers, so the matcher answers
        // nothing and this rule is the honest destination.
        assertEquals("CRAFT_GARMENT", classify("make a tunic", false));
        assertEquals("CRAFT_GARMENT", classify("make leggings", false));
        assertEquals("CRAFT_GARMENT", classify("make trousers", false));
        assertEquals("CRAFT_GARMENT", classify("sew a coat", false));
        assertEquals("CRAFT_GARMENT", classify("make a cloak", false));

        // AND THE SNOWSHOE CARVE-OUT THIS RULE HAS CARRIED SINCE #708 is untouched by the new gate: a snowshoe
        // is not a shoe, and asking for one must stay with its own two processes.
        assertNotEquals("CRAFT_GARMENT", classify("make snowshoes", false));
        assertNotEquals("CRAFT_GARMENT", classify("make a pair of snowshoes", true));

        // Neighbours.
        assertNotEquals("CRAFT_GARMENT", classify("wear the tunic"));
        assertNotEquals("CRAFT_GARMENT", classify("take off the leggings"));
    }

    /**
     * THE URN INSIDE "T-URN" (#37/#99).
     *
     * <p>The container-noun list read half its nouns as substrings and only {@code jar} and {@code vessel} as
     * words, so all five rules that consult it — STORE, EMPTY_CONTAINER, PICK_UP, OPEN_CONTAINER,
     * CLOSE_CONTAINER — saw a container in any sentence carrying "turn". The worst case is the plainest:
     * {@code turn out} is ITSELF one of the emptying verbs, so it satisfied both halves of the condition by
     * itself, and every {@code turn out …} sentence became a request to empty a container:
     *
     * <pre>
     * turn out the goats  ->  "There is no container within reach to empty."
     * turn out the stock  ->  the same
     * </pre>
     *
     * <p>A keeper putting their animals out to graze was offered an empty urn. Whole words in either number
     * now, so nothing that worked is lost and the words it should never have had are gone.
     */
    @Test
    void aContainerIsAWordAndNotASubstring() throws Exception {
        // Still heard, singular and plural — going whole-word must lose nothing.
        assertEquals("EMPTY_CONTAINER", classify("empty the urn"));
        assertEquals("EMPTY_CONTAINER", classify("empty the basket"));
        assertEquals("EMPTY_CONTAINER", classify("empty the baskets"));
        assertEquals("EMPTY_CONTAINER", classify("empty the pot"));
        assertEquals("EMPTY_CONTAINER", classify("empty the pots"));
        assertEquals("EMPTY_CONTAINER", classify("tip out the box"));
        assertEquals("OPEN_CONTAINER", classify("open the pouch"));
        assertEquals("CLOSE_CONTAINER", classify("close the chest"));
        assertEquals("STORE", classify("put the stones in the basket"));

        // AND NOT INSIDE ANOTHER WORD. None of these names a container.
        assertNotEquals("EMPTY_CONTAINER", classify("turn around"));
        assertNotEquals("EMPTY_CONTAINER", classify("turn the log over"));
        assertNotEquals("EMPTY_CONTAINER", classify("return to camp"));
        assertNotEquals("EMPTY_CONTAINER", classify("eat the chestnut"));
        assertNotEquals("EMPTY_CONTAINER", classify("empty the chestnuts"));
    }

    /**
     * THE KEEPER SAYS WHAT THEY KEEP (#37/#99).
     *
     * <p>Turning the flock out and shutting it in both wanted a COLLECTIVE noun in a fixed order — {@code
     * animals out}, {@code stock out}, {@code them out} — so a keeper naming the animals they actually have
     * reached the act in neither direction, and each miss landed on a different wrong act. Measured live with
     * geese, goats and oxen kept:
     *
     * <pre>
     * turn the goats out                 UNKNOWN
     * let the goats out                  UNKNOWN
     * turn out the goats                 EMPTY_CONTAINER   the urn, above
     * turn out the stock                 EMPTY_CONTAINER   "stock" is a word it wants, not in that order
     * bring the geese in                 UNKNOWN
     * shut the geese in                  CHECK_STOCK       a health report in place of the act
     * gather the goats in for the night  UNKNOWN
     * </pre>
     *
     * <p>The stub keeps an ox and nothing else, which is what lets both directions be asserted here.
     */
    @Test
    void theKeeperCanMoveTheirOwnAnimalsByName() throws Exception {
        // Named, in either order, and in the plural.
        assertEquals("TURN_OUT_STOCK", classify("turn the oxen out"));
        assertEquals("TURN_OUT_STOCK", classify("turn out the oxen"));
        assertEquals("TURN_OUT_STOCK", classify("let the ox out"));
        assertEquals("BRING_IN_STOCK", classify("bring the oxen in"));
        assertEquals("BRING_IN_STOCK", classify("shut the oxen in"));
        assertEquals("BRING_IN_STOCK", classify("gather the oxen in for the night"));

        // The collective words that always worked must keep working, in either order.
        assertEquals("TURN_OUT_STOCK", classify("turn the animals out"));
        assertEquals("TURN_OUT_STOCK", classify("turn out the stock"));
        assertEquals("TURN_OUT_STOCK", classify("drive the herd out"));
        assertEquals("BRING_IN_STOCK", classify("bring the animals in"));
        assertEquals("BRING_IN_STOCK", classify("get the flock in"));

        // A beast the keeper does NOT keep is not their flock to move. The stub keeps only an ox.
        assertNotEquals("TURN_OUT_STOCK", classify("turn the wolves out"));
        assertNotEquals("BRING_IN_STOCK", classify("bring the wolves in"));

        // And a direction word inside another word is not a direction: "about" carries "out".
        assertNotEquals("TURN_OUT_STOCK", classify("turn the ox about"));

        // THE INWARD HALF OF THAT PAIR WAS A BADLY CHOSEN EXAMPLE AND IS CORRECTED HERE. It asserted that
        // `bring the ox inside the pen` was NOT a bringing-in, to show that "inside" does not count as the word
        // "in" — but that sentence plainly IS bringing the ox in, and it only passed because at the time
        // neither "inside" nor "pen" counted as a direction. Once penning carried its own direction the
        // assertion failed, and it was right to: the sentence, not the rule, was wrong.
        //
        // There is no honest counter-example to write in its place. Any sentence carrying a stock verb, the
        // keeper's own beast and the word "inside" really is a bringing-in, so the "out"/"about" case above is
        // where that boundary is tested.
        assertEquals("BRING_IN_STOCK", classify("bring the ox inside the pen"));
    }

    /**
     * TO PEN THEM IS NOT TO BUILD A PEN (#37/#99).
     *
     * <p>{@code "pen the"} sat in BUILD_PEN's verb list beside build, raise and erect, so the plainest thing a
     * keeper says about a pen they already have was read as raising another one:
     *
     * <pre>
     * pen the goats in  ->  BUILD_PEN, "A pen wants a ring of stout posts — eight sound branches…"
     * </pre>
     *
     * <p>Nobody says "pen the goats" meaning "construct a pen"; they say "build a pen". And it was unsafe on
     * its own terms: {@code "pen the"} is a substring of <i>o-pen the</i> and <i>shar-pen the</i>, so
     * {@code open the pen} — the gate, not a construction — carried both halves of the rule.
     *
     * <p>Every BUILD_PEN phrase the suite holds carries a real build verb, so none of them needed it. Asserted
     * both ways here, because a rule that stopped building pens would be a different bug wearing this fix's
     * clothes.
     */
    @Test
    void penningTheFlockIsNotRaisingAPen() throws Exception {
        // Penning your own animals is moving them, and "pen" carries its own direction.
        assertEquals("BRING_IN_STOCK", classify("pen the oxen in"));
        assertEquals("BRING_IN_STOCK", classify("pen the oxen"));
        assertEquals("BRING_IN_STOCK", classify("pen the herd"));

        // Building one is still building one — every phrase the suite already held.
        assertEquals("BUILD_PEN", classify("build a pen"));
        assertEquals("BUILD_PEN", classify("build a pig pen"));
        assertEquals("BUILD_PEN", classify("build a paddock"));
        assertEquals("BUILD_PEN", classify("build an exercise paddock"));
        assertEquals("BUILD_PEN", classify("build a calving pen"));
        assertEquals("BUILD_PEN", classify("make a goat pen"));
        assertEquals("BUILD_PEN", classify("put up a corral"));

        // A pen that names its own job still steps aside for the structure that does it (#108/V428).
        assertEquals("UNKNOWN", classify("build a quarantine pen"));
        assertEquals("UNKNOWN", classify("build a boar pen"));

        // And the gate is not a construction. "pen the" is inside "o-pen the".
        assertNotEquals("BUILD_PEN", classify("open the pen"));
        assertNotEquals("BUILD_PEN", classify("sharpen the stake"));
    }

    /**
     * WHAT A KEEPER KEEPS (#37/#99).
     *
     * <p>The welfare rule answers "how are they", and its answer already names every kind and what each wants —
     * but it is reached only by a sentence that NAMES a beast or an ailment, so the plainest inventory question
     * a keeper has reached nothing:
     *
     * <pre>
     * what do I keep            ->  UNKNOWN
     * how many geese do I keep  ->  MEASURE, "You look over what you carry, but nothing by that name is here"
     * </pre>
     *
     * <p>The second is the worse of the two — a question about the flock answered by counting carried items.
     *
     * <p>Asserted against the storeroom too, because "keep" is the one word here that could wrongly claim it:
     * {@code what do I keep in the basket} is a question about storage.
     */
    @Test
    void aKeeperCanAskWhatTheyKeep() throws Exception {
        assertEquals("CHECK_STOCK", classify("what do i keep", false));
        assertEquals("CHECK_STOCK", classify("what am i keeping", false));
        assertEquals("CHECK_STOCK", classify("what animals do i keep", false));
        assertEquals("CHECK_STOCK", classify("what stock do i have", false));
        assertEquals("CHECK_STOCK", classify("what livestock do i have", false));
        assertEquals("CHECK_STOCK", classify("what beasts do i have", false));
        assertEquals("CHECK_STOCK", classify("how many oxen do i keep", false));
        assertEquals("CHECK_STOCK", classify("how many animals do i have", false));

        // The welfare question it joins, which must keep working.
        assertEquals("CHECK_STOCK", classify("how is the stock", false));
        assertEquals("CHECK_STOCK", classify("how are the oxen", false));

        // NOT THE STOREROOM. "keep" in a container sentence is storage, not husbandry.
        assertNotEquals("CHECK_STOCK", classify("what do i keep in the basket", false));
        assertNotEquals("CHECK_STOCK", classify("what do i keep inside the pouch", false));

        // And "how many" of a thing that is not a beast is not a flock question.
        assertNotEquals("CHECK_STOCK", classify("how many arrows do i have", false));
        assertNotEquals("CHECK_STOCK", classify("how many berries do i have", false));
    }

    /**
     * ASKING WHETHER YOU NEED TO IS NOT DOING IT (#37/#99).
     *
     * <p>This file already names the family — <i>"the most expensive member of this project's
     * asking-is-not-doing family by a wide margin"</i> — but it had only the PAST tense. The forward-looking
     * half went straight to the act, and for sleep that is a night of simulated time spent on a question:
     *
     * <pre>
     * do i need to sleep / should i sleep / is it time to sleep / can i sleep here  ->  SLEEP, and it slept
     * do i need to rest / should i rest                                            ->  REST, an hour gone
     * should i eat                                                                 ->  EAT
     * should i drink                                                               ->  DRINK
     * </pre>
     *
     * <p><b>And the codebase already disagreed with itself about it</b>, which is what settles it:
     * {@code do i need to eat} and {@code do i need a drink} both answered with the body reading while
     * {@code should i eat} and {@code should i drink} acted. The intent was decided; the coverage was partial.
     */
    @Test
    void askingWhetherTheBodyNeedsSomethingIsNotDoingIt() throws Exception {
        for (String asked : new String[]{
                "do i need to sleep", "should i sleep", "is it time to sleep", "can i sleep here",
                "do i need to rest", "should i rest", "should i eat", "should i drink",
                "do i need to eat", "do i need a drink", "do i need to wash", "should i wash",
                "do i need to warm up", "should i lie down", "is it time i had a rest", "may i sit down now"})
            assertEquals("SENSE_BODY", classify(asked), asked);

        // THE ACTS KEEP THEIR OWN VERBS. An instruction is not a question, and these must not move.
        assertEquals("SLEEP", classify("go to sleep"));
        assertEquals("SLEEP", classify("lie down and sleep"));
        assertEquals("REST", classify("rest a while"));
        assertEquals("REST", classify("sit down and rest"));
        assertEquals("EAT", classify("eat something"));
        assertEquals("DRINK", classify("drink some water"));
        assertEquals("WASH", classify("wash my hands"));

        // AND A QUESTION THAT NAMES SOMETHING ELSE belongs to whatever owns that thing, not to the body.
        // `should i eat the death cap` is about a mushroom, which is why these are whole sentences.
        assertNotEquals("SENSE_BODY", classify("should i eat the death cap"));
        assertNotEquals("SENSE_BODY", classify("should i drink from the river"));
    }

    /**
     * YOUR LEG IS NOT YOUR GEAR (#37/#99).
     *
     * <p>The gear question reads a bare {@code how is my}, so {@code how is my leg} was answered
     * <i>"Sound and to hand: everyday shirt, everyday trousers…"</i> — a question about the Chronicle's own
     * body answered with a list of their clothes. {@code my leg hurts} already reached TREAT_WOUND, so the
     * statement worked and the question did not.
     *
     * <p><b>It stands aside rather than routing to the body reading, and that is the existing decision rather
     * than a new one.</b> {@code theFeetUnderTheBeast} already asserts {@code how are my feet} reaches NOTHING,
     * because the body model keeps no foot state and inventing an answer out of whole-body condition is exactly
     * what that comment warns against. So these reach nothing too, consistently — the defect was the gear rule
     * claiming them, and the missing per-part reading is a separate gap recorded in both places.
     *
     * <p>Whole words, because this project has paid for the substring six times: {@code arm} is inside
     * <i>warm</i>, <i>harm</i> and <i>armour</i>.
     */
    @Test
    void aQuestionAboutYourOwnBodyIsNotAQuestionAboutYourGear() throws Exception {
        for (String asked : new String[]{"how is my leg", "how is my arm", "how is my foot", "how is my hand",
                "how are my feet", "how are my hands", "how is my back", "how is my head",
                "is my ankle swollen", "check my hands", "look at my shoulder"})
            assertNotEquals("TAKE_STOCK_OF_GEAR", classify(asked), asked);

        // THE GEAR QUESTIONS KEEP THEIRS. A pack is not a body part.
        assertEquals("TAKE_STOCK_OF_GEAR", classify("how is my knife"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("how heavy is my pack"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("what am i carrying"));

        // AND THE AMBIGUOUS WORDS ARE LEFT TO THE READINGS THAT OWN THEM. A calf is a young cow, and bone,
        // skin and gut are all materials in this catalogue, so none of them is in the body list.
        assertNotEquals("SENSE_BODY", classify("how is my calf", true));
        // An act on a body part is still an act.
        assertNotEquals("SENSE_BODY", classify("bind my hand"));
    }

    /**
     * REINFORCING IS ALSO A RECIPE (#37).
     *
     * <p>Found by arming every declared input of all 332 input-bearing processes -- material_process_input plus
     * one member of each either/or group -- giving the Chronicle every tool in tool_profile, and saying each
     * process's own first keyword. <b>327 of 332 ran.</b> So #37's first complaint, that the game "excessively
     * hit a lot of crafting restrictions even if the procedure is rationally possible given the tools and
     * materials", largely does not reproduce once the materials really are in reach.
     *
     * <p>Three could not run at all, each broken differently, and this is the Java one. {@code reinforce_timber}
     * lashes planks face to face out of fiber cordage and declares {@code reinforce} and {@code beam} among its
     * keywords; {@code mendsSomething} held a bare "reinforce" and took them both, answering "You have nothing
     * by that name within reach to mend" to a Chronicle holding the cordage and the planks.
     */
    @Test void reinforcingIsAlsoARecipe() throws Exception {
        assertNotEquals("REPAIR_ITEM", classify("reinforce the beam", true));
        assertNotEquals("REPAIR_ITEM", classify("reinforce the planks", true));

        // ONE ARM, NOT THE WHOLE RULE. This rule's own comment records what happened the last time a shared
        // predicate was reused here without reading what it meant: `repair my stone knife` and `mend the woven
        // basket` reached nothing at all. They are asserted with the matcher answering YES, because that is the
        // case a careless guard would have taken.
        assertEquals("REPAIR_ITEM", classify("repair my stone knife", true));
        assertEquals("REPAIR_ITEM", classify("mend the woven basket", true));
        assertEquals("REPAIR_ITEM", classify("patch my cloak", true));
        assertEquals("REPAIR_ITEM", classify("sharpen the axe", true));
        assertEquals("REPAIR_ITEM", classify("hone the blade", true));

        // AND A BARE "reinforce" NAMES NO MATERIAL, so it keeps the mending answer. Measured: with the stub
        // saying no process matches, which is what the live matcher says of a sentence carrying no subject.
        assertEquals("REPAIR_ITEM", classify("reinforce"));
    }

    /**
     * ASKING WHAT LIVES HERE REACHES THE READING THAT ANSWERS IT (#37).
     *
     * <p>{@code look for birds} has answered about its named kind since the nine-wordings work, through
     * ExaminationService.lifeOfKind, and that reading covers all five kingdoms kindNamed knows. The QUESTION
     * form reached nothing: sixteen phrasings measured on a river bank, every one of them UNKNOWN, while the
     * imperative beside them answered "Looking for birds, you make out stork and grey heron".
     */
    @Test void askingWhatLivesHere() throws Exception {
        for (String p : new String[]{
                "are there fish here", "are there any fish", "what fish are here",
                "what fish are in this river", "what fish live here",
                "are there birds here", "what birds are here", "what birds are around",
                "are there insects here", "what insects are here",
                "are there snakes here", "are there frogs here",
                "what wildlife is around", "what wildlife is here",
                "are there animals nearby", "are there any animals"})
            assertEquals("SEARCH", classify(p), p);

        // AND WITH A MATERIAL PROCESS ANSWERING TOO, because the question is decided by its shape and not by
        // whether some recipe happens to mention a fish.
        assertEquals("SEARCH", classify("are there fish here", true));
        assertEquals("SEARCH", classify("what birds are here", true));

        // THE IMPERATIVES THAT ALREADY WORKED, unmoved. These are the reason the gap was visible at all.
        assertEquals("SEARCH", classify("look for birds"), "which always worked");
        assertEquals("SEARCH", classify("look for insects"));
        assertEquals("SEARCH", classify("what animals are here"));
        assertEquals("SEARCH", classify("what lives here"));
        assertEquals("SEARCH", classify("is there game"));

        // `look for fish` IS LEFT WITH FISH ON PURPOSE, and this is the third time this cycle that an easy win
        // turned out to be a documented decision. ChronicleNineWordingsIntegrationTest says in its own words
        // that it "never reaches SEARCH: the classifier routes it to FISH, which answers about the water --
        // 'there is no water here that holds anything worth taking' -- and that is the right answer to it."
        //
        // That reasoning is sound where there is no water, which is the ground that test stands on. On a RIVER
        // BANK it does not hold: `look for fish` fishes, and in one measured run it CAUGHT A CRAYFISH -- an
        // animal taken in answer to a question. That is recorded on the ticket for whoever owns the decision
        // rather than reversed here, because the decision is explicit and the question forms above are the
        // defect this slice is about.
        assertEquals("FISH", classify("look for fish"),
            "left with its owner's documented decision; see the ticket for what a water chunk does to it");
        assertEquals("FISH", classify("catch a fish"), "and the act itself is untouched");
        assertEquals("FISH", classify("fish the river"));
        assertEquals("FISH", classify("go fishing"));

        // NOT THE NEIGHBOURS. Every one of these was measured before the rule was written, and every one of
        // them names a kind inside a sentence that is somebody else's question.
        assertEquals("JUDGE_LEARNING", classify("what can i make from bird bone"));
        assertEquals("JUDGE_LEARNING", classify("what can i make with fish skin"));
        assertEquals("JUDGE_WORK_IN_HAND", classify("what should i do with the fish"));
        assertEquals("JUDGE_FOOD", classify("which of these fish can i eat"));
        assertEquals("SCARE_BIRDS", classify("what birds can i scare off the crop"));

        // NOT WHAT YOU ARE CARRYING. Answering these about the ground would be #845's defect over again:
        // asked what is IN a thing, answered about something else entirely.
        assertNotEquals("SEARCH", classify("are there fish bones in my pack"));
        assertNotEquals("SEARCH", classify("is there a frog in my pack"));
    }

    /**
     * ASKING WHAT THE WATER IS, which judgeWater answers in its own first two lines (#37).
     *
     * <p>The gate wanted a word for SAFETY as well as a word for water, so the plainest phrasings of the
     * question the intent is named for fell past it. {@code what kind of water is this} was worse than silent:
     * it reached EXAMINE and answered "Plain ground, unremarkable at a glance".
     */
    @Test void askingWhatTheWaterIs() throws Exception {
        for (String p : new String[]{
                "is there water here", "is there any water here", "what kind of water is this",
                "what sort of water is this", "how is the water", "what water is near",
                "is this a river or a lake", "is this a lake", "is this a stream"})
            assertEquals("JUDGE_WATER", classify(p), p);

        assertEquals("JUDGE_WATER", classify("is this water safe"), "which always worked");
        assertEquals("JUDGE_WATER", classify("judge the water"));

        // THE SIX FINISHED READINGS THIS WATER SITS AMONG. A stem instead of a whole sentence would have taken
        // several of them, and two of them -- sniff and test -- are recorded in the rule above as a widening
        // that was tried once and broke standing assertions.
        assertEquals("MEASURE", classify("how deep is the water"));
        assertEquals("MEASURE", classify("test the depth of the water"));
        assertEquals("SMELL", classify("sniff the water"));
        assertEquals("SMELL", classify("smell the water"));
        assertEquals("JUDGE_CROSSING", classify("is the river crossable"));
        assertEquals("COLLECT_WATER", classify("collect water"));
        assertEquals("BOIL_WATER", classify("boil the water"));
        assertEquals("DRINK", classify("drink from the river"));
    }

    /**
     * ASKED WHAT IS VISIBLE, TOLD HOW BRIGHT IT IS (#37).
     *
     * <p>{@code what can i see} reached JUDGE_LIGHT and was answered "There is light enough here for close
     * work" -- a report on the illumination, to a question about the view. The light rule was written for
     * "can i see TO WORK", which is why "can i work" sits beside it in the same list.
     */
    @Test void askedWhatIsVisible() throws Exception {
        assertEquals("OBSERVE", classify("what can i see"));
        assertEquals("OBSERVE", classify("what can i see here"));
        assertEquals("OBSERVE", classify("look around"), "which always answered it");

        // AND THE LIGHT QUESTION KEEPS ITS OWN WORDS.
        assertEquals("JUDGE_LIGHT", classify("can i see to work"));
        assertEquals("JUDGE_LIGHT", classify("is there enough light to work"));
        assertEquals("JUDGE_LIGHT", classify("can i see in here"));
        assertEquals("JUDGE_LIGHT", classify("it is too dark to see"));
    }

    /**
     * WHAT IS HUNG UP TO DRY IS NOT ALWAYS THE PLAYER (#37).
     *
     * <p>The DRY_BODY rule carried a bare {@code contains("to dry")}, added for "hang my clothes to dry" --
     * which the two clauses in front of it already answer -- and it claimed every sentence holding those two
     * words. Measured live, and this pair is the whole defect:
     *
     * <pre>
     *   dry the herbs          PROCESS_MATERIAL  "You tie the stems in small bunches and hang them heads-down…"
     *   hang the herbs to dry  DRY_BODY          "You try to dry off, but with no fire and no cover here…"
     * </pre>
     *
     * <p>The succeeding process says HANG in its own prose, and the sentence that says hang reached the body
     * act. Same for the hide, the meat and the fish, every one of which {@code dry the X} already worked on.
     */
    @Test void whatIsHungUpToDryIsNotAlwaysThePlayer() throws Exception {
        // A MATERIAL THE CATALOGUE CAN DRY: the body act stands aside and the two-axis matcher answers.
        assertNotEquals("DRY_BODY", classify("hang the hide to dry", true));
        assertNotEquals("DRY_BODY", classify("hang the meat to dry", true));
        assertNotEquals("DRY_BODY", classify("hang the fish up to dry", true));
        assertNotEquals("DRY_BODY", classify("hang the herbs to dry", true));

        // NAMING NO MATERIAL IS STILL A PERSON DRYING OFF, which is the right answer to it and why the clause
        // is gated rather than deleted.
        assertEquals("DRY_BODY", classify("hang it to dry"));
        assertEquals("DRY_BODY", classify("leave it to dry"));

        // AND THE GARMENT CLAUSES IN FRONT OF IT ARE UNTOUCHED -- asserted with the matcher answering YES,
        // because that is the case where a careless guard would have taken them too.
        assertEquals("DRY_BODY", classify("hang my clothes to dry", true));
        assertEquals("DRY_BODY", classify("hang the clothes to dry", true));
        assertEquals("DRY_BODY", classify("dry my clothes", true));
        assertEquals("DRY_BODY", classify("dry the cloak by the fire", true));
        assertEquals("DRY_BODY", classify("dry my boots", true));
        assertEquals("DRY_BODY", classify("wring out my shirt", true));
        assertEquals("DRY_BODY", classify("i am soaked", true));
    }

    /**
     * The plainest check a keeper makes on what they keep (#37).
     *
     * <p>Measured against a real keeper beside nine tamed bighorn sheep, which is the only way this family can
     * be measured at all — these rules consult {@code keepsAnyStock()}, so a sweep over a Chronicle with no
     * animals proves nothing and produced three false findings in #855 before that was understood.
     *
     * <pre>
     *   check on the stock   ->  "The bighorn sheep, 9 of them, are in good order"
     *   look over the stock  ->  the same
     *   see to the stock     ->  the same
     *   check the stock      ->  NOTHING AT ALL
     *   check the herd       ->  NOTHING AT ALL
     *   check the flock      ->  NOTHING AT ALL
     *   count the stock      ->  MEASURE, "nothing by that name is here to count"
     * </pre>
     *
     * <p><b>The subject half was never the problem.</b> {@code herd}, {@code flock} and {@code stock} are all in
     * KEPT_STOCK_WORDS, so {@code namesABeast} already said yes to every one of those sentences. It was the VERB
     * list, which held {@code check on}, {@code check over} and {@code look over} but no plain {@code check the}
     * — the same shape as #854's herbs and #856's pen gate, where one phrasing in a family reached the act and
     * its neighbours did not.
     *
     * <p>{@code count the stock} is the worst of them because it was ANSWERED: a keeper with nine sheep was told
     * nothing by that name was there to count, which is a true sentence about the wrong thing.
     */
    @Test
    void thePlainestCheckAKeeperMakesReachesTheirStock() throws Exception {
        assertEquals("CHECK_STOCK", classify("check the stock"));
        assertEquals("CHECK_STOCK", classify("check the herd"));
        assertEquals("CHECK_STOCK", classify("check the flock"));
        assertEquals("CHECK_STOCK", classify("count the stock"));
        assertEquals("CHECK_STOCK", classify("count the herd"));
        assertEquals("CHECK_STOCK", classify("look to the herd"));
        // The phrasings that already worked, held so the widening cannot be mistaken for the whole rule.
        assertEquals("CHECK_STOCK", classify("check on the stock"));
        assertEquals("CHECK_STOCK", classify("look over the stock"));
        assertEquals("CHECK_STOCK", classify("see to the stock"));

        // NOT THE CAMP STORES. "Take stock of the camp" is the stocktake and must stay it -- the two readings
        // share the word "stock", which is the whole reason the herd reading is gated on keeping something.
        assertNotEquals("CHECK_STOCK", classify("take stock of the camp"));

        // AND NOT ANY OTHER "CHECK THE ...", because a bare `check the` in the verb list is only safe while the
        // subject half still demands an animal. Each of these names something else a Chronicle checks.
        assertNotEquals("CHECK_STOCK", classify("check the fire"));
        assertNotEquals("CHECK_STOCK", classify("check the traps"));
        assertNotEquals("CHECK_STOCK", classify("check the weather"));
        assertNotEquals("CHECK_STOCK", classify("check the snare"));

        // NOT THE DRIVE, which is an act of its own (#858) and says "the herd" just as loudly. `walk the` was in
        // the first cut of this verb list and taking it would have shadowed the drive -- the same defect in a
        // new place, three merges after it was fixed.
        assertNotEquals("CHECK_STOCK", classify("drive the herd to grass"));
        assertNotEquals("CHECK_STOCK", classify("walk the herd to water"));

        // NOT A THING A KEEPER BUILDS, and not the stockade that merely CONTAINS the word "stock" -- the trap
        // this file already records against a bare contains("the stock").
        assertNotEquals("CHECK_STOCK", classify("build a sick animal shelter"));
        assertNotEquals("CHECK_STOCK", classify("put up a stockade"));
    }

    /**
     * A question about a part of the Chronicle's own body reaches the BODY (#37/#99).
     *
     * <p>{@code asksAboutABodyPart} has existed since the gear rule was caught answering "how is my leg" with a
     * list of clothes, and it was used in exactly ONE place — as a negative guard. So the words were
     * recognised, the question was kept away from the wrong reading, and then <b>nothing answered it</b>. Its
     * own comment gave the reason: there was no honest answer to route it to, because nothing recorded WHERE a
     * wound was.
     *
     * <p>Injuries now record their part, so there is one.
     */
    @Test
    void aQuestionAboutYourOwnBodyReachesTheBody() throws Exception {
        assertEquals("SENSE_BODY", classify("how is my leg"));
        assertEquals("SENSE_BODY", classify("how are my feet"));
        assertEquals("SENSE_BODY", classify("how is my arm"));
        assertEquals("SENSE_BODY", classify("is my ankle swollen"));
        assertEquals("SENSE_BODY", classify("what is wrong with my shoulder"));
        assertEquals("SENSE_BODY", classify("check my hands"));
        assertEquals("SENSE_BODY", classify("look at my back"));

        // NOT A BEAST'S LEG, which is the hazard routing this predicate creates. `asksAboutABodyPart` accepts a
        // bare "how is the" prefix, so "how is the ox's leg" matches it word for word — and while it was only
        // ever a negative guard that cost nothing. The keeper's reading claims those sentences first, and the
        // new arm is gated on namesABeast as well, because a rule that is only safe where it happens to stand
        // is one edit away from not being safe.
        assertEquals("CHECK_STOCK", classify("how is the ox's leg"));
        assertEquals("CHECK_STOCK", classify("is the ox lame"));

        // NOT THE GEAR, which is the reading that used to answer these with a list of clothes. The question is
        // about a leg; a waterskin is still a waterskin.
        assertEquals("TAKE_STOCK_OF_GEAR", classify("how is my waterskin"));
        assertEquals("TAKE_STOCK_OF_GEAR", classify("take stock of my gear"));

        // AND NOT THE ACTS, which own the statement and the verb. Asking after a hand is not binding one, and
        // warming your feet is not a question about them.
        assertEquals("WARM_BODY", classify("warm my feet by the fire"));
        assertNotEquals("SENSE_BODY", classify("bind my hand"));
        assertEquals("PARE_HOOVES", classify("pare the hooves"));
    }

    /**
     * #902 — A VERB THAT BELONGS TO SOMETHING ELSE IS NOT A REQUEST.
     *
     * <p>The tinder rule asked two unrelated questions — is a making word anywhere in the sentence, is
     * "tinder" anywhere in the sentence — and a long, carefully written ignition answers yes to both by
     * accident. The sentence below is the one from the live report, word for word. It opens by naming the act
     * ("Light the fire with the bow drill"), and it was answered with the refusal for MAKING tinder, to a
     * player who was holding the nest they had already made.
     */
    @Test
    void anEmberThatFormsIsNotARequestToFormTinder() throws Exception {
        assertEquals("LIGHT_FIRE", classify(
            "Light the fire with the bow drill, pressing steadily downward on the spindle in the hearth board "
          + "until a glowing ember forms, easing the ember into the dry tinder nest and shielding the kindling "
          + "from rain."));
        // The shorter form that DID reach ignition, kept so the fix cannot move the defect the other way.
        assertEquals("LIGHT_FIRE", classify(
            "Light the fire with my bow drill, pressing the spindle steadily downward until a glowing ember "
          + "catches in the dry tinder."));

        // AND MAKING TINDER IS STILL MAKING TINDER. The positive case of any refusal — a guard that fixes a
        // collision by making the right sentence unreachable has only moved the defect.
        assertEquals("CRAFT_TINDER", classify("make tinder"));
        assertEquals("CRAFT_TINDER", classify("prepare a tinder nest"));
        assertEquals("CRAFT_TINDER", classify("form a tinder bundle"));
        // "craft" governs too: the tool-belt bench tests craft a tinder bundle, and lost it when the rule was made strict.
        assertEquals("CRAFT_TINDER", classify("craft a tinder bundle"));
        assertEquals("CRAFT_TINDER", classify("gather more tinder"));
        assertEquals("CRAFT_TINDER", classify("make a loose dry tinder nest"));
    }

    /**
     * #895 — A NUMBER IS NOT A DIFFERENT ACT FROM "ANOTHER".
     *
     * <p>Feeding the fire knew "more wood", "another branch", "more branches" and "more sticks". Said four
     * times at a lit pit in one live Chronicle, {@code add one dry branch to the fire} reached none of them,
     * fell out of the fire rules entirely, and left the player carrying four "Burning branch" items that
     * outlived the fire and two days of travel while the narration said each branch had settled on the coals.
     */
    @Test
    void countingTheBranchIsStillFeedingTheFire() throws Exception {
        assertEquals("FEED_FIRE", classify("add one dry branch to the fire"));
        assertEquals("FEED_FIRE", classify("put a log on the fire"));
        assertEquals("FEED_FIRE", classify("lay two sticks across the coals"));
        assertEquals("FEED_FIRE", classify("throw some kindling on the embers"));
        assertEquals("FEED_FIRE", classify("settle a branch into the hearth"));

        // The ones it already knew, kept.
        assertEquals("FEED_FIRE", classify("put more wood on the fire"));
        assertEquals("FEED_FIRE", classify("another branch on the fire"));

        // NOT THE OPPOSITE ACTS. Gathering fuel is not burning it, and taking a stick back off the fire is
        // not feeding it — both are sentences this rule's words could otherwise claim.
        assertNotEquals("FEED_FIRE", classify("gather branches for the fire"));
        assertNotEquals("FEED_FIRE", classify("take the stick off the fire"));
        assertNotEquals("FEED_FIRE", classify("how much wood does the fire need"));
    }

    /**
     * #876 — "CARRY ON" IS NEVER A MAKING.
     *
     * <p>Written as a step of a procedure, the phrase fell through this whole chain to the material matcher,
     * which answered it with a recipe: live, {@code urinate; gather plant fiber; prepare a tinder nest; carry
     * on} wound the player's FIRE SPINDLE into a fibre-wound spindle, and the ignition they had spent the
     * morning assembling then failed for want of the spindle their own procedure had eaten.
     *
     * <p>{@code processMatches} is true here, which is the state that produced the defect: the catalogue CAN
     * answer the phrase, and the point is that it is never asked.
     */
    @Test
    void aBareCarryOnReachesNoRecipe() throws Exception {
        for (String said : new String[]{"carry on", "continue", "resume", "carry on with the rest",
                                        "i'll carry on now", "resume where i left off"})
            assertEquals("TAKE_UP_AGAIN", classify(said, true), said);

        // A SUBSTRING IS NOT THE PHRASE. These are the sentences the guard must not claim, and they are why
        // ActionPlan.isResumeRequest matches a whole submission rather than looking for "carry on" inside one.
        assertNotEquals("TAKE_UP_AGAIN", classify("carry the basket on my back"));
        assertNotEquals("TAKE_UP_AGAIN", classify("continue building the wall"));
        assertNotEquals("TAKE_UP_AGAIN", classify("resume the lean-to"));
    }

    /**
     * #897 / #889 — A GATHERING OR PROSPECTING VERB MUST BE ABOUT THE MATERIAL IT IS NEAR.
     *
     * <p>These rules asked two questions at once — is there a taking word anywhere in the sentence, and is
     * the material named anywhere — and a long, well-written command answers yes to both by accident:
     *
     * <ul>
     *   <li>"I lash three short pieces CUT from a single dry branch with one bundle of plant FIBER into a low
     *       triangular cup stand" went off and gathered fibre, because "cut" is a gathering verb;</li>
     *   <li>"SPLIT the end of my dry branch and seat the keen edge of the precision tool STONE in it" was
     *       answered "you work over the ground looking for precision tool stone", about a stone the sentence
     *       says is already in the hand;</li>
     *   <li>and once those were fixed, the same sentence's "bark fibre bundle" made it a request to go and
     *       strip bark off a tree.</li>
     * </ul>
     *
     * <p>Each is a player describing what they are MAKING out of what they already carry. The verb has to
     * stand before the material with nothing between them but the words that decorate a noun.
     */
    @Test void aTakingVerbMustBeAboutTheMaterialItIsNear() throws Exception {
        // The three sentences from the reports. Each falls through to the process catalogue now, which is
        // the honest destination for a making — it either holds a recipe or says it does not.
        for (String making : new String[]{
                "I lash three short pieces cut from a single dry branch with one bundle of plant fiber into a "
                    + "low triangular cup stand that keeps a cup upright on the soft marsh ground",
                "Split the end of my dry branch and seat the keen edge of the precision tool stone in it, "
                    + "leaving its edge exposed. Lash the split shut with the bark fibre bundle so the stone "
                    + "cannot rock, forming a small handheld cutting blade."}) {
            String got = classify(making, false);
            assertNotEquals("GATHER_FIBER", got, making);
            assertNotEquals("GATHER_MINERAL", got, making);
            assertNotEquals("STRIP_BARK", got, making);
        }

        // AND THE ORDINARY SENTENCES KEEP WORKING, which is the half that makes this safe to do at all.
        assertEquals("GATHER_FIBER", classify("gather plant fiber", false));
        assertEquals("GATHER_FIBER", classify("forage for plant fiber", false));
        assertEquals("GATHER_BRANCHES", classify("gather up the dry branches", false));
        assertEquals("GATHER_STONE", classify("take all the loose stones", false));
        assertEquals("STRIP_BARK", classify("strip bark from a tree", false));
        assertEquals("STRIP_BARK", classify("peel the bark off the birch", false));
        assertEquals("STRIP_BARK", classify("gather bark", false));
        assertEquals("STRIP_BARK", classify("take bark from the willow", false));
    }

    /**
     * A making word in a PURPOSE clause is not a making (#897). "dig for flint to make an axe" says why the
     * flint is wanted, and it is still a request to dig for flint — the mistake a blanket
     * "does the sentence contain a making word" guard would have made.
     */
    @Test void aPurposeClauseDoesNotStopAGather() throws Exception {
        assertEquals("GATHER_MINERAL", classify("dig for flint", false));
        assertEquals("GATHER_MINERAL", classify("dig for flint to make an axe", false));
        assertEquals("GATHER_MINERAL", classify("search the rocks for quartz", false));
        assertEquals("GATHER_MINERAL", classify("split a quartz", false));
    }

    /**
     * EVERY WAY A PERSON NAMES BARK, held here where it costs a second rather than an hour.
     *
     * <p>The first cut of #897 put the governing test on the bark rule along with the gathers, and CI came
     * back with two failures — `gather willow bark` and `take off the bark` — from integration suites that
     * SKIP on a machine without Docker. The local run was green and wrong for eighty-five minutes.
     *
     * <p>Bark is named in more ways than a rule about word order can hold: a compound ("willow bark"), one
     * word ("birchbark"), and a verb with its particle either side of it ("take the bark OFF this birch").
     * So the rule guards on MAKING instead — and these are the sentences that say what that has to mean.
     * They are classifier phrases, so they belong in this file, where they run without a database.
     */
    @Test void everyWayAPersonNamesBark() throws Exception {
        for (String stripping : new String[]{
                "gather bark", "gather willow bark", "harvest bark", "strip bark", "strip the bark",
                "strip bark from a tree", "strip bark from the birch", "strip the birchbark",
                "peel the bark", "peel the bark off the birch", "take off the bark", "take the bark off",
                "take the bark off this birch", "cut the bark off this birch", "take bark from the birch",
                "take bark from the willow"})
            assertEquals("STRIP_BARK", classify(stripping, false), stripping);

        // And the sentences that name bark as a MATERIAL must not send anyone off to a tree for more.
        for (String notStripping : new String[]{
                "make a bark container", "make a bark comb", "tan the deer hide with oak bark",
                "ret the willow bark", "leach a tannin mordant from the bark", "collect loose bark",
                "Split the end of my dry branch and seat the keen edge of the precision tool stone in it, "
                  + "leaving its edge exposed. Lash the split shut with the bark fibre bundle so the stone "
                  + "cannot rock, forming a small handheld cutting blade."})
            assertNotEquals("STRIP_BARK", classify(notStripping, false), notStripping);

        // A purpose clause is not a making: this is still a request to strip bark.
        assertEquals("STRIP_BARK", classify("strip bark from a tree to make a container", false));
    }

    /**
     * #897's second sentence. "Abrade" is a sharpening word, and nothing in the mend rule knew that SHAPING A
     * hearth board is making one — so the player was told they had nothing by that name within reach to mend.
     * The edge, point and bevel stay with the mend: shaping a new edge on a knife is putting it back.
     */
    @Test void shapingANewThingIsNotAMend() throws Exception {
        for (String making : new String[]{
                "Abrade a shallow socket and a dust notch into a dry stick with the keen stone I carry, "
                  + "shaping a hearth board for a friction drill.",
                "abrade a dry stick, shaping a spindle",
                "sharpen a twig and whittle a peg from it",
                "abrade a groove into the stone, fashioning a sinker"})
            assertNotEquals("REPAIR_ITEM", classify(making, false), making);

        for (String mending : new String[]{
                "sharpen my knife", "abrade the blade", "hone the blade",
                "abrade the knife, shaping a new edge on it", "sharpen the spear, shaping a point",
                "repair my stone knife", "mend the woven basket"})
            assertEquals("REPAIR_ITEM", classify(mending, false), mending);
    }

    /**
     * #891 — WHAT A JOURNAL ENTRY SAYS IS NOT WHAT THE PLAYER DOES. "east ... across grassland" is exactly how a
     * player asks to cross country, so the travel rule is right in itself; what was wrong is that it beat an
     * explicit write. The ticket's control sentence was just as fragile: "the felled oak" made it FELL_TREE.
     */
    @Test void whatAJournalEntrySaysIsNotWhatThePlayerDoes() throws Exception {
        for (String writing : new String[]{
                "Write a field journal: The oak stand is two tiles east of camp across grassland, and two planks "
                  + "remain at the stand with one plank stored at camp",
                "Write a field journal: One plank at camp and two beside the felled oak",
                "Write a field journal about the oak stand two tiles east of camp across grassland",
                "write a note: two tiles east of camp across forest",
                "jot down a note: walk north across the wetland to the reeds",
                "I write in my journal that the river can be forded east across the marsh",
                "write an entry in my journal: gather reeds, then fell the willow"})
            assertEquals("WRITE", classify(writing, false), writing);

        // The entry mentioning travel must not steal travel itself, nor a write named later in a sentence that
        // opens with another act.
        for (String travelling : new String[]{
                "walk two tiles east of camp across grassland",
                "head east across the grassland and write a note there"})
            assertNotEquals("WRITE", classify(travelling, false), travelling);
        assertEquals("FELL_TREE", classify("fell the oak tree", false));
        assertEquals("READ", classify("read my journal", false));
    }

    /** #891: a write with no colon still has a body — what follows "about" or "that" is what is set down. */
    @Test void anEntryWithoutAColonStillHasABody() {
        assertEquals("the oak stand two tiles east of camp across grassland",
            ChronicleActionService.entryBody("Write a field journal about the oak stand two tiles east of camp across grassland"));
        assertEquals("the river can be forded east",
            ChronicleActionService.entryBody("I write in my journal that the river can be forded east"));
        assertEquals("One plank at camp",
            ChronicleActionService.entryBody("Write a field journal: One plank at camp"));
        assertEquals(null, ChronicleActionService.entryBody("write a note"));
    }

    /**
     * #901 — THE CHRONICLE WEARS A SHIRT AND THE GATE HAD NEVER HEARD OF ONE.
     *
     * <p>The lining gate kept thirteen literal garment words. The catalogue holds a hundred and forty-four
     * insulating wearables, and the Chronicle starts the game in an everyday shirt, everyday trousers and
     * everyday shoes — of which the gate knew only the shoes. So the reported sentence fell through to the
     * process catalogue, matched the separate "Line a garment with fur" recipe and was refused for want of a
     * blade, while the player's own workaround did the same job successfully because it happened to contain
     * the word "garment".
     *
     * <p>{@code lineGarment} had answered this correctly all along, reading what the Chronicle actually has
     * on. The method knew and the gate never asked it.
     */
    @Test void aLiningReachesTheClothesAPersonActuallyWears() throws Exception {
        // The sentence from the report, and the workaround that already worked. Both must now be the same act.
        assertEquals("LINE_GARMENT", classify("line my shirt with shed fur", false));
        assertEquals("LINE_GARMENT",
            classify("Pack the soft tuft into the everyday shirt garment I am wearing.", false));

        // Every garment the Chronicle starts in, and the ones the catalogue lets them make.
        for (String garment : new String[]{
                "stuff my shirt with dry grass", "line my tunic with moss", "pack my trousers with wool",
                "stuff my boots with shed fur", "line my shift with fur", "pack my kilt with grass",
                "stuff my skirt with moss", "line my shawl with wool", "pack my cape with fur",
                "stuff my hat with moss", "line my cap with wool", "pack my hood with grass",
                "stuff my gaiters with moss", "line my bracers with fur", "pack my sandals with grass",
                "insulate my leggings with moss", "wad my socks with wool", "stuff my mittens with fur"})
            assertEquals("LINE_GARMENT", classify(garment, false), garment);

        // AND MAKING ONE IS STILL MAKING ONE. The gate must not steal the recipe it sits next to.
        for (String making : new String[]{
                "make a fur cloak", "sew a lining into my coat", "craft a fur-lined hood"})
            assertNotEquals("LINE_GARMENT", classify(making, false), making);
    }

    /**
     * #901 — AND THE GARMENT WORD IS A WHOLE WORD.
     *
     * <p>{@code classify()} matches with raw {@code contains}, which is where every collision this project has
     * found came from. "hat" is inside "what" and "that"; "cap" inside "escape"; "vest" inside "harvest";
     * "coat" inside "overcoat" harmlessly but "sock" inside nothing useful. Adding those words to the gate
     * without a word boundary would have been the same defect in a new place, so this fails if it ever is.
     */
    @Test void aGarmentWordMustBeAWholeWord() throws Exception {
        for (String innocent : new String[]{
                "what is in my pack", "stuff that in the basket", "pack up what is on the ground",
                "harvest the wheat and pack it", "escape the wolf", "stuff the fish with herbs"})
            assertNotEquals("LINE_GARMENT", classify(innocent, false), innocent);
        // The guard itself, directly: these contain the letters and not the word.
        for (String letters : new String[]{"what", "that", "escape", "harvest", "overcapped"})
            assertFalse(ChronicleActionService.namesSomethingWorn(letters), letters);
        for (String word : new String[]{"my shirt", "the boots", "a hat", "those leggings"})
            assertTrue(ChronicleActionService.namesSomethingWorn(word), word);
    }

    /**
     * #965 — DRILLING IS NOT FIGHTING, AND NOT MAKING EITHER.
     *
     * <p>A practice sword with no way to practise is a token: V472 credits a discipline only on a SUCCEEDED
     * act, and the only act that exercised a sword was the hunt. Measured live, a fresh Chronicle holding
     * the stone-edged sword on ground carrying twenty-four red deer, body reset between attempts: ten hunts,
     * ten PARTIAL, SWORD_FIGHTING never recorded. You could not win without practice and could not practise
     * without winning.
     */
    @Test void drillingWithAWeaponIsItsOwnAct() throws Exception {
        for (String drilling : new String[]{
                "practise with my sword", "practice with my sword", "practise with the spear",
                "practise my swordplay", "practice my guards", "practise the cuts",
                "drill with the sword", "drill with my axe", "shadow drill", "sword drill",
                "train with the sword", "training with my spear", "spar with the practice sword",
                "sparring with a wooden sword", "work the guards", "swing at a post", "swing at the post"})
            assertEquals("PRACTISE_WEAPON", classify(drilling, false), drilling);
    }

    /**
     * #965 — AND EVERY TRIGGER IS A PAIR, NOT A BARE WORD.
     *
     * <p>The first cut of the rule used {@code contains("spar")} and {@code contains("drill ")}. The suite
     * caught both inside a minute: <b>"shoo the SPARrows off the seedlings"</b> became weapon practice, and
     * so did <b>"work the hand DRILL between my palms"</b> — which is how you light a fire. This classifier
     * matches with raw {@code contains}, and a four-letter token sits inside a dozen innocent words.
     */
    @Test void aDrillTriggerNeverStealsAnInnocentSentence() throws Exception {
        assertEquals("SCARE_BIRDS", classify("shoo the sparrows off the seedlings", false));
        assertEquals("LIGHT_FIRE", classify("work the hand drill between my palms", false));
        assertEquals("LIGHT_FIRE", classify("spin the bow drill", false));
        assertEquals("LIGHT_FIRE", classify("light a fire with the bow drill", false));
        assertEquals("CRAFT_FIRE_KIT", classify("carve a fire drill", false));
        for (String innocent : new String[]{
                "shoo the sparrows off the seedlings", "work the hand drill between my palms",
                "spin the bow drill", "light a fire with the bow drill", "carve a fire drill",
                "scare the birds off the crop", "hunt the sparrowhawk"})
            assertNotEquals("PRACTISE_WEAPON", classify(innocent, false), innocent);
    }

    /**
     * #965 — MAKING A PRACTICE SWORD IS MAKING, NOT PRACTISING. The item is called a "practice sword", so
     * its own name contains the trigger word; the rule stands aside for make, craft and carve.
     */
    @Test void makingAPracticeSwordIsNotPractisingWithOne() throws Exception {
        for (String making : new String[]{
                "carve a wooden practice sword", "make a practice sword", "craft a practice sword",
                "carve a practice sword"})
            assertNotEquals("PRACTISE_WEAPON", classify(making, false), making);
    }

    /**
     * #879: a willow's branches are cut from the living tree. "gather willow branches" went to the plant gatherer,
     * which excludes trees, and answered "the wrong ground for it" standing in a willow stand. Coppicing is the act
     * that cuts withies from a named willow; bark stays with bark-stripping, and a process keeps its process.
     */
    @Test void gatheringWillowBranchesCutsThemFromTheStand() throws Exception {
        for (String cut : new String[]{"gather willow branches", "gather some willow branches", "cut willow branches",
                "collect willow withies", "cut some willow rods", "get some willow branches", "harvest willow poles"})
            assertEquals("COPPICE", classify(cut), cut);
        assertEquals("STRIP_BARK", classify("strip bark from a tree"), "bark is still bark");
        assertNotEquals("COPPICE", classify("gather willow bark"), "willow bark is bark-stripping, not withies");
        assertNotEquals("COPPICE", classify("cut willow branches", true), "a sentence that is a process keeps it");
        assertEquals("FELL_TREE", classify("fell a willow tree"), "felling is still felling");
    }

    /**
     * #966 — EVERY STEP OF THE BRONZE SWORD REACHES THE PROCESS MATCHER. The four recipes (mould, cast, edges, hilt)
     * live in V477, and a Java intent that claims one of their sentences first leaves that step unreachable. The
     * traps are real: "cast" is fishing ("cast a line", or with a net), "hammer" beside "make" is CRAFT_HAMMER, and
     * "sharpen" or "grind" beside "blade" is mending. None of the sword's own keywords uses those, and this holds it.
     */
    @Test void everyStepOfTheBronzeSwordReachesTheProcessMatcher() throws Exception {
        for (String step : new String[]{
                "make a sword mould", "carve a sword mould", "make a clay sword mold",
                "cast a bronze sword", "cast the sword blade", "pour the sword",
                "forge the edges", "forge the sword edges", "hammer out the edges", "finish the sword casting",
                "hilt the sword", "fit a hilt to the blade", "haft the sword blade",
                "forge a bronze sword", "make a bronze short sword"})
            assertEquals("UNKNOWN", classify(step, true), step);
        // And the mending words keep their meaning: putting an edge back on a sword you own is still a repair.
        assertEquals("REPAIR_ITEM", classify("sharpen my bronze sword"));
    }

    /**
     * #967 — EVERY STEP OF THE IRON AND STEEL SWORDS REACHES THE PROCESS MATCHER (V478). The hazards are the bronze
     * sword's, plus two of the steel road's own: "quench" anywhere in a sentence is DRINK, so no keyword uses it, and
     * "draw the ..." is hauling, so the blade is forged, never drawn. "harden", "temper" and "carburise" must reach
     * the matcher, and "quench my thirst" must still be drinking.
     */
    @Test void everyStepOfTheIronAndSteelSwordsReachesTheProcessMatcher() throws Exception {
        for (String step : new String[]{
                "forge the bloom into a bar", "forge an iron billet", "forge the iron bloom",
                "forge an iron sword blade", "forge the iron blade", "forge an iron sword",
                "hilt the iron sword", "fit a hilt to the iron blade",
                "carburise the sword blade", "carburize the iron blade", "case-harden the sword blade",
                "harden the steel blade", "temper the sword blade", "harden and temper the blade",
                "hilt the steel sword", "make a steel sword"})
            assertEquals("UNKNOWN", classify(step, true), step);
        assertEquals("DRINK", classify("quench my thirst"));
        assertEquals("REPAIR_ITEM", classify("sharpen my iron sword"));
    }

    /**
     * #988 — "NEARBY" IS NOT A QUESTION.
     *
     * <p>Chronicle 53 submitted an eight-paragraph plan with AI enabled. The first paragraph was:
     *
     * <blockquote>Remain still briefly and listen carefully to the surrounding environment for animal
     * movement, running water, unusual sounds, or signs of nearby threats.</blockquote>
     *
     * <p>It became WHICH_WAY and came back with a bearing on the country. Every shorter form of the same
     * request reached LISTEN correctly — it was the describing tail that stole it, because "nearby" sat in
     * WHICH_WAY's trigger list beside "which way" and "what direction", and met "water".
     *
     * <p>Bisected to the word: adding "of nearby" to a sentence that classified as LISTEN flipped it. The same
     * shape as the nine sentences in #990-#1011 — a word in a descriptive clause claiming the sentence before
     * the verb the player actually used was read. And it is why the step was then refused for darkness:
     * LISTEN is not sight work, EXAMINE is.
     */
    @Test void theParagraphThatAskedToListenAndWasGivenABearing() throws Exception {
        assertEquals("LISTEN", classify("Remain still briefly and listen carefully to the surrounding "
            + "environment for animal movement, running water, unusual sounds, or signs of nearby threats."),
            "the first paragraph of the plan, verbatim");

        // The bisection, kept so the boundary is visible: these differ by the two words that stole it.
        assertEquals("LISTEN", classify("listen carefully to the surrounding environment for animal movement, running water, unusual sounds, or signs"));
        assertEquals("LISTEN", classify("listen carefully to the surrounding environment for animal movement, running water, unusual sounds, or signs of nearby threats"));

        // Describing something near you is not asking the way to it.
        assertEquals("LISTEN", classify("listen for signs of nearby water"));
        assertNotEquals("WHICH_WAY", classify("set a snare on the nearby game trail"), "that is a snare, not a bearing");

        // AND THE QUESTION ITSELF STILL ASKS. Both forms the suite already held carry an asking word, which
        // is what this rule now requires of the weak locators.
        assertEquals("WHICH_WAY", classify("is there open ground near here"));
        assertEquals("WHICH_WAY", classify("any marsh nearby"));
        assertEquals("WHICH_WAY", classify("what water is nearby"));
        assertEquals("WHICH_WAY", classify("which way is the water"), "and the strong interrogatives are untouched");
        assertEquals("WHICH_WAY", classify("how far is the river"));
    }

    /**
     * #988 — AND THE THIRD PARAGRAPH IS ALREADY RIGHT, which is worth asserting so it stays that way.
     *
     * <p>"Inspect my body, clothing, and any belongings currently in my possession" became EXAMINE and was
     * refused for darkness. #1011 moved self-inspection to SENSE_BODY, and SENSE_BODY is not sight work — so
     * feeling over your own body in the dark is no longer forbidden, which is the darkness half of this ticket.
     */
    @Test void inspectingYourOwnBodyIsNotSightWork() throws Exception {
        assertEquals("SENSE_BODY", classify("Inspect my body, clothing, and any belongings currently in my possession."),
            "the third paragraph of the plan, verbatim");
        assertEquals("SENSE_BODY", classify("inspect my body"));
        assertEquals("SENSE_BODY", classify("inspect my body and clothing"));
    }

    /**
     * #1012 — THE PLAINEST FISHING REQUEST IN THE LANGUAGE.
     *
     * <p>Chronicle 57 built a weir across the shallows, and then:
     * <pre>
     *   "Fish at the weir."  -&gt; UNKNOWN          "It does not come to anything."
     *   "Fish."              -&gt; PROCESS_MATERIAL "You have not got enough bark strips ce830be15..."
     * </pre>
     *
     * <p>Three separate faults, each sufficient on its own:
     * <ol>
     *   <li>the FULL STOP. {@code classify} lowercased and nothing else, and the bare-verb rule is the file's one
     *       whole-string equality, so {@code fish.} was not {@code fish};</li>
     *   <li>the PLACE. "fish with" and "fish the" were listed and "fish at" was not, so naming the trap the
     *       Chronicle had just built reached nothing;</li>
     *   <li>the DEFERRAL. An unqualified fishing verb yielded to the material matcher, and a runtime-authored
     *       recipe scoped to that very Chronicle had a keyword that claimed it.</li>
     * </ol>
     *
     * <p>{@code true} is passed for {@code processMatches} throughout, because that is the condition the player
     * was actually in — a process DID match — and fault 3 is invisible with it false.
     */
    @Test void theFishingRequestsThatReachedARecipe() throws Exception {
        // The two sentences from the report, under the conditions of the report.
        assertEquals("FISH", classify("Fish at the weir.", true), "the sentence that answered with nothing");
        assertEquals("FISH", classify("Fish.", true), "the sentence that answered with bark strips");

        // The punctuation, on its own and in every form a person types.
        assertEquals("FISH", classify("fish", true));
        assertEquals("FISH", classify("fish.", true));
        assertEquals("FISH", classify("Fish!", true));
        assertEquals("FISH", classify("fish ", true));

        // The places a person fishes from.
        for (String said : new String[]{"fish at the weir", "fish from the bank", "fish in the shallows",
                                        "fish off the rocks", "fish by the reeds", "fish along the bank",
                                        "go fish at the weir", "then fish from the bank"})
            assertEquals("FISH", classify(said, true), said);

        // Already working, and must stay so.
        assertEquals("FISH", classify("fish with the spear from the bank", true));
        assertEquals("FISH", classify("go fishing", true));
    }

    /**
     * AND THE FISH YOU ALREADY HAVE STAYS CAUGHT (#1012). The four prepositions that mean the water are the same
     * four that mean a fish in hand, which is why the new rule requires the word to OPEN A CLAUSE. A plain
     * {@code contains("fish in")} would have sent a cooked supper back into the river.
     */
    @Test void aFishInThePotIsNotAFishInTheRiver() throws Exception {
        for (String said : new String[]{"put the fish in the pot", "take the fish from the basket",
                                        "store the fish in the cellar", "set the fish in the smoke",
                                        "move the dried fish from the rack"})
            assertNotEquals("FISH", classify(said), said + " is handling a fish, not going after one");

        // The guards above this rule are untouched: making tackle is still making, and asking is still asking.
        assertEquals("UNKNOWN", classify("make a fish hook", true), "making tackle still reaches the matcher");
        assertEquals("UNKNOWN", classify("carve a fish hook", true));
    }

    /**
     * THE PLAYTHROUGH OF 2026-11-28, where nine sentences reached the wrong action (#990-#1011).
     *
     * <p>Every one is the same shape: a word INSIDE the object's name, or inside a clause about something
     * already done, claimed the sentence before the verb the player actually used was read. Measured against
     * the shipped classifier before the fix, all nine answered as the right-hand column:
     *
     * <pre>
     *   Quietly withdraw ... without approaching it   -> TAME          a request to back away from a BEAR
     *   Remove the shell fragments and eat the kernels-> UNEQUIP       "you are not wearing anything by that name"
     *   Inspect my body                               -> EXAMINE       described the vegetation and the wildlife
     *   Sleep on the raised bed platform for 2 hours  -> UNKNOWN       the platform they had just built
     *   drop woven fishing net                        -> FISH          the net stayed in the pack
     *   set the woven fishing net down                -> FISH
     *   Set the fire bow down                         -> LIGHT_FIRE
     *   Eat the blackberries I just gathered          -> GATHER_PLANT  picked ten more instead of eating
     *   Collect water in the clay pot                 -> GATHER_CLAY   dug clay because the POT is clay
     * </pre>
     */
    @Test
    void theSentencesThatReachedTheWrongActionInPlay() throws Exception {
        // #990 — the dangerous one: a refusal to approach became an approach.
        assertEquals("DISENGAGE", classify("Quietly withdraw from the brown bear without approaching it or "
            + "making sudden movements, keeping a safe distance and avoiding its path."));
        assertEquals("DISENGAGE", classify("back away quietly without approaching the bear"));
        assertEquals("TAME", classify("approach the deer quietly"), "an affirmative approach is still taming");

        // #993 — "remove the" is not always gear.
        assertNotEquals("UNEQUIP", classify("Remove the shell fragments and eat the sound kernels"));
        assertEquals("UNEQUIP", classify("remove my boots"), "and real gear still comes off");

        // #994 — a body is not a surrounding.
        assertEquals("SENSE_BODY", classify("Inspect my body"));
        assertEquals("SENSE_BODY", classify("Examine myself"));
        assertEquals("SENSE_BODY", classify("check my condition"));

        // #995 — using bedding is not building it.
        assertEquals("SLEEP", classify("Sleep on the raised bed platform for 2 hours."));
        assertEquals("SLEEP", classify("sleep on the sleeping bench"));
        assertEquals("UNKNOWN", classify("raise a sleeping bench"), "and building one is still the assembly");

        // #1002 / #1011 — an inventory verb governs, whatever the object is called.
        assertEquals("DROP", classify("drop woven fishing net"));
        assertEquals("DROP", classify("set the woven fishing net down"));
        assertEquals("DROP", classify("Set the fire bow down"));
        assertEquals("SLAUGHTER_STOCK", classify("put the ox down"), "but putting a beast down is not a drop");

        // #1003 — a clause about an earlier gathering is not a request to gather again.
        assertEquals("EAT", classify("Eat the blackberries I just gathered"));
        // Blackberries are a named plant, so the plant gatherer owns them — which is what the playthrough
        // shows working ("You gather 10 blackberry from the blackberry growing here").
        assertEquals("GATHER_PLANT", classify("gather blackberries"), "and gathering is still gathering");

        // #1010 — a clay pot is a vessel, not a clay bank.
        assertEquals("COLLECT_WATER", classify("Collect water in the clay pot"));
        assertEquals("GATHER_CLAY", classify("gather clay"), "and clay is still dug");
    }

    /** #991: unbanking contains the word "bank", and uncovering contains "cover the coals". */
    @Test void unbankingIsNotBankingAgain() throws Exception {
        for (String phrase : new String[]{"Unbank the fire.", "unbank the fire", "un-bank the coals",
                "uncover the coals", "uncover the embers", "uncover the fire", "rake the ash off the coals",
                "rake back the ash from the embers", "open up the fire", "open the fire up", "wake the coals",
                "rouse the embers"})
            assertEquals("UNBANK_FIRE", classify(phrase), phrase);
        // The act it is the opposite of keeps every one of its words.
        assertEquals("BANK_FIRE", classify("bank the fire for the night"));
        assertEquals("BANK_FIRE", classify("cover the coals to keep the embers"));
        assertEquals("BANK_FIRE", classify("rake the coals together and bank them"));
        assertEquals("BANK_FIRE", classify("bank it for the night"));
        assertEquals("BANK_FIRE", classify("damp it down"));
        // And the neighbours: breathing on embers, killing the fire, feeding it.
        assertEquals("LIGHT_FIRE", classify("blow on the embers"));
        assertEquals("EXTINGUISH_FIRE", classify("put out the fire"));
        assertEquals("FEED_FIRE", classify("feed the fire"));
    }

    /**
     * #1053 — A TOOL YOU WORK WITH IS NOT THE THING YOU ARE MAKING.
     *
     * <p>`craft a fire kit from dry wood using my stone knife` answered CRAFT_KNIFE: the tool-craft rules
     * test for their noun anywhere in the sentence and CRAFT_KNIFE sits above CRAFT_FIRE_KIT. Live, the
     * Chronicle already had a knife, the duplicate ate the stone and the binding, and the stone fire pit in
     * the next step failed with one stone against four — which blocked the rest of the plan.
     */
    @Test void aToolNamedAsTheInstrumentDoesNotBecomeTheProduct() throws Exception {
        assertEquals("CRAFT_FIRE_KIT", classify("craft a fire kit from dry wood using my stone knife"));
        assertEquals("CRAFT_FIRE_KIT", classify("craft a fire kit with the stone knife"));
        assertEquals("CRAFT_FIRE_KIT", classify("make a fire kit by use of my knife"));
        // The other tool nouns the ticket asks to cover, each as an instrument.
        assertEquals("CRAFT_FIRE_KIT", classify("craft a fire kit using the hammer stone"));
        assertEquals("CRAFT_TINDER", classify("make a tinder bundle with my hatchet"));
        assertEquals("CRAFT_BASKET", classify("craft a basket using the knife and the hatchet"));
    }

    /** And the product is still the product, whichever side of the sentence it is said on. */
    @Test void aToolAskedForOnItsOwnTermsIsStillMade() throws Exception {
        assertEquals("CRAFT_KNIFE", classify("craft a knife"));
        assertEquals("CRAFT_KNIFE", classify("craft a stone knife from flint"));
        assertEquals("CRAFT_KNIFE", classify("make a knife with a flint flake"));   // the flake is the material
        assertEquals("CRAFT_HATCHET", classify("knap a hatchet head"));
        assertEquals("CRAFT_HAMMER", classify("craft a hammer"));
        assertEquals("CRAFT_SPEAR", classify("craft a spear"));
        // Said the other way round, the product after the instrument still wins: the guard holds the TOOL
        // nouns only, so "fire kit" is free to claim the sentence.
        assertEquals("CRAFT_FIRE_KIT", classify("using my knife, craft a fire kit"));
        // And two clauses stay two clauses: a knife asked for in the first is not an instrument of the second.
        assertEquals("CRAFT_KNIFE", classify("craft a knife, then split the wood with the hatchet"));
    }

    /**
     * #1054 — PUTTING SOMETHING ON IS NOT MAKING IT.
     *
     * <p>`wrap the fibre blanket around my body`, said of a blanket just finished, fell to the process
     * matcher — which owns the word "wrap" for bark wraps — and answered "you lay out what you have: 1 plant
     * fiber bundle, and it is not enough: this takes 4". It asked for raw fibre to make a thing already in
     * the pack, and the sleep step behind it was lost with it, while the Chronicle was hypothermic.
     *
     * <p>Classified with the process matcher saying YES, which is the live condition: the covering reading
     * has to win over it, exactly as the six older phrases do.
     */
    @Test void coveringMyOwnBodyIsEquippingWhateverItNames() throws Exception {
        assertEquals("EQUIP", classify("wrap the fibre blanket around my body", true));
        assertEquals("EQUIP", classify("wrap the blanket round me", true));
        assertEquals("EQUIP", classify("pull the cloak over my shoulders", true));
        assertEquals("EQUIP", classify("drape the hide across my back", true));
        assertEquals("EQUIP", classify("throw the fur over me", true));
        assertEquals("EQUIP", classify("tuck the blanket around myself", true));
        assertEquals("EQUIP", classify("settle the cape on my shoulders", true));
        // The six phrases this grew out of keep working.
        assertEquals("EQUIP", classify("wrap up warm", true));
        assertEquals("EQUIP", classify("wrap myself", true));
        assertEquals("EQUIP", classify("hood up", true));
    }

    /**
     * AND MAKING A COVERING IS STILL MAKING ONE. The covering verb has to be the act the clause opens with,
     * so a sentence that names a wrap as the thing being made keeps its process — which is the whole reason
     * the reading is positional rather than another list of phrases.
     */
    @Test void makingACoveringIsNotPuttingOneOn() throws Exception {
        assertNotEquals("EQUIP", classify("craft a bark wrap to go around my shoulders", true));
        assertNotEquals("EQUIP", classify("make a fibre wrap for my hands", true));
        assertNotEquals("EQUIP", classify("weave a reed cover for my head", true));
    }

    /**
     * #1055 — THE EIGHT WAYS OFF A TILE. {@code \bnorth\b} cannot match inside "northwest", so
     * `travel northwest` matched no direction at all and resolved UNKNOWN: five minutes spent, the step
     * behind it blocked, during an urgent return to heat. The spaced form was worse — "north west" matched
     * {@code \bnorth\b} and would have walked the Chronicle due north instead.
     */
    @Test void everyDiagonalIsADirection() throws Exception {
        for (String phrase : new String[]{
                "travel northwest", "travel north west", "travel north-west", "travel nw",
                "travel northeast", "travel north east", "travel north-east", "travel ne",
                "travel southeast", "travel south east", "travel south-east", "travel se",
                "travel southwest", "travel south west", "travel south-west", "travel sw",
                "walk northwest", "go northeast", "move southwest", "head southeast"})
            assertEquals("MOVE", classify(phrase), phrase);
        // And the four that always worked still do.
        for (String phrase : new String[]{"travel north", "travel south", "travel east", "travel west"})
            assertEquals("MOVE", classify(phrase), phrase);
    }

    /**
     * #1065 — THE OBJECT OF A BOIL CAN BE QUALIFIED.
     *
     * <p>The rule held literal forms — "boil water", "boil the water", "boil some water" — so an ordinary
     * adjective between the verb and the noun broke all of them. `boil the collected water` resolved UNKNOWN
     * ("You turn it over and try it two or three ways. Each one stops at the same place") and the drink step
     * behind it was lost, while the plain `boil water` reached the handler and refused honestly for want of a
     * fireproof vessel. The game had just narrated filling a bark cup from the river.
     */
    @Test void boilingWaterReadsThroughItsQualifiers() throws Exception {
        for (String phrase : new String[]{
                "boil water", "boil the water", "boil some water",
                "boil the collected water", "boil the raw water", "boil the river water",
                "boil the stored water", "boil the raw water in my cup", "boil the water in my cup",
                "boil the water i collected", "boil it after collection", "boil it in the cup"})
            assertEquals("BOIL_WATER", classify(phrase), phrase);
    }

    /** And a boil that is plainly about something else is left alone. */
    @Test void boilingSomethingElseIsNotBoilingWater() throws Exception {
        assertNotEquals("BOIL_WATER", classify("boil the hide to make glue", true));
        assertNotEquals("BOIL_WATER", classify("boil it", true));
    }

    /**
     * #1063 — "fire-heated" IS NOT A REQUEST FOR FIRE.
     *
     * <p>`make a fire-heated stone by placing a field stone among the hot coals` resolved LIGHT_FIRE and was
     * answered with an ember fading for want of dry fuel — to a Chronicle standing at a fire that was already
     * burning, asking for a stone to be heated in it. The ignition rule reads `make` plus the word "fire",
     * and {@code word()} treats the hyphen as a boundary, so "fire-heated" satisfied it.
     *
     * <p>These assert only that ignition does not claim the sentence; which process DOES claim it is a
     * question for the catalogue, and is asserted against a live one in
     * {@code HeatingAStoneIntegrationTest}.
     */
    @Test void aFireHyphenCompoundIsNotAnIgnitionRequest() throws Exception {
        for (String phrase : new String[]{
                "make a fire-heated stone by placing a field stone among the hot coals",
                "make a fire-heated stone", "make a fire-hardened spear point",
                "make a fire-dried fillet"})
            assertNotEquals("LIGHT_FIRE", classify(phrase), phrase);
    }

    /** And a sentence that really does ask for a fire still gets one, compound or no compound. */
    @Test void askingForAFireStillLightsOne() throws Exception {
        assertEquals("LIGHT_FIRE", classify("make a fire"));
        assertEquals("LIGHT_FIRE", classify("start a fire with the bow drill"));
        assertEquals("LIGHT_FIRE", classify("kindle a fire"));
        assertEquals("LIGHT_FIRE", classify("get a fire going"));
        // Both acts in one sentence: the ignition half is real and must survive the guard.
        assertEquals("LIGHT_FIRE", classify("light a fire and make a fire-hardened point"));
    }

    /**
     * #1052 — A QUANTITY BELONGS TO THE NOUN IT STANDS IN FRONT OF.
     *
     * <p>`Gather four fallen dry branches, three loose field stones, and three bundles of usable plant fibre`
     * resolved as one GATHER_FIBER and came back with FOUR bundles of fibre: the fibre handler read the first
     * number in the sentence, which belonged to the branches. {@code statedCountOf} (#1056) binds a number only
     * to the noun it counts, which settles this half of #1052; these pin it against the ticket's own sentence.
     */
    @Test void eachResourceReadsItsOwnNumber() {
        String said = "gather four fallen dry branches, three loose field stones, "
                    + "and three bundles of usable plant fibre from the immediate surroundings";
        assertEquals(4, ChronicleActionService.statedCountOf(said, 12, ChronicleActionService.WOOD_WORDS),
            "the branches asked for four");
        assertEquals(3, ChronicleActionService.statedCountOf(said, 12, ChronicleActionService.STONE_WORDS),
            "the stones asked for three, not the branches' four");
        assertEquals(3, ChronicleActionService.statedCountOf(said, 12, ChronicleActionService.FIBRE_WORDS),
            "and the fibre asked for three — this is the one that came back with four");
    }

    /** The ticket's positive control, which already worked, must keep working. */
    @Test void semicolonSeparatedObjectsStillReadTheirOwn() {
        String said = "gather four dry branches; gather three loose field stones";
        assertEquals(4, ChronicleActionService.statedCountOf(said, 12, ChronicleActionService.WOOD_WORDS));
        assertEquals(3, ChronicleActionService.statedCountOf(said, 12, ChronicleActionService.STONE_WORDS));
    }

    /** An object named with no count of its own does not borrow its neighbour's: its amount is unsaid. */
    @Test void anObjectNamedWithoutACountDoesNotBorrowOne() {
        assertEquals(0, ChronicleActionService.statedCountOf(
            "gather six dry branches and some plant fibre", 12, ChronicleActionService.FIBRE_WORDS),
            "the fibre has no number of its own — not the branches' six");
        assertEquals(6, ChronicleActionService.statedCountOf(
            "gather six dry branches and some plant fibre", 12, ChronicleActionService.WOOD_WORDS));
    }

    /** Spelled-out and numeric forms are the same question. */
    @Test void spelledOutAndNumericAgree() {
        String words = "gather three branches, two field stones and four bundles of plant fibre";
        String digits = "gather 3 branches, 2 field stones and 4 bundles of plant fibre";
        for (String stems : new String[]{ChronicleActionService.WOOD_WORDS, ChronicleActionService.STONE_WORDS,
                                          ChronicleActionService.FIBRE_WORDS})
            assertEquals(ChronicleActionService.statedCountOf(words, 12, stems),
                         ChronicleActionService.statedCountOf(digits, 12, stems), stems);
    }

    /**
     * #1064 — GREEN WOOD IS NOT DEAD WOOD.
     *
     * <p>`Gather a green branch from the low growth` was answered "You gather dry branches from beneath the
     * trees. 2 branches in all." — dead wood handed over for fresh, reported as a success, and the hot-stone
     * recipe behind it still refused because a dry branch is not a green one. The gather rules read the word
     * "branch" and the word "wood" and had nothing to say about the STATE of the wood, which is the whole of
     * what the request was about.
     *
     * <p>Four rules return GATHER_BRANCHES and the guard has to be on all four. Three took it readily; the
     * fourth is a legacy rule of the form {@code if ((A) || ((B) && (C)))}, where putting the guard before
     * the closing paren of the LAST disjunct left the first one — plain gather + branch — wide open. It is on
     * the head of the condition now, where it covers both.
     */
    @Test void freshWoodIsNotTheDryWoodGather() throws Exception {
        for (String phrase : new String[]{
                "gather a green branch from the low growth", "gather a green branch", "gather fresh branches",
                "collect some green wood", "gather living branches", "cut some sappy branches",
                "gather fresh wood", "lay in green wood", "bring in some fresh sticks"})
            assertNotEquals("GATHER_BRANCHES", classify(phrase), phrase);
    }

    /** And the firewood gather keeps every sentence it had, which is the half that must not change. */
    @Test void theFirewoodGatherKeepsItsOwnSentences() throws Exception {
        for (String phrase : new String[]{
                "gather dry branches", "collect firewood", "gather wood for the fire", "gather kindling",
                "gather more wood", "lay in firewood", "stock up on wood", "gather fallen branches",
                "collect deadwood", "gather sticks"})
            assertEquals("GATHER_BRANCHES", classify(phrase), phrase);
    }

    /**
     * EVERY STEP CUT OUT OF A COORDINATED LIST REACHES ITS OWN GATHER (#1052).
     *
     * <p>Chronicle 58 asked for branches, stones and fibre in one sentence and got fibre alone — the other two
     * did not fail, they were never asked for. {@link com.devosphere.draugr.action.ActionPlan} now cuts such a
     * list into a step for each thing and gives each one the verb, and this is the half that says those steps
     * are worth cutting: each of them routes somewhere, and to a DIFFERENT somewhere.
     *
     * <p>Pure text, no database, so the three readings are held to account for the price of the unit lane
     * rather than a shard.
     */
    @Test void eachThingInACoordinatedListRoutesToItsOwnGather() throws Exception {
        java.util.List<String> steps = ActionPlan.steps(
            "Gather four fallen dry branches, three loose field stones, and three bundles of usable plant "
          + "fibre from the immediate surroundings.");
        assertEquals(3, steps.size(), "three things asked for, so three steps: " + steps);
        assertEquals("GATHER_BRANCHES", classify(steps.get(0)), steps.get(0));
        assertEquals("GATHER_STONE", classify(steps.get(1)), steps.get(1));
        assertEquals("GATHER_FIBER", classify(steps.get(2)), steps.get(2));

        // AND THE WHOLE SENTENCE STILL ROUTES TO ONE OF THEM, which is why cutting it was the only answer:
        // nothing about the classifier can tell three things from one, and it was never asked to.
        assertEquals("GATHER_FIBER",
            classify("Gather four fallen dry branches, three loose field stones, and three bundles of usable "
                   + "plant fibre from the immediate surroundings"),
            "uncut, one process claims the lot and the branches and stones cease to exist");
    }

    /**
     * LOOKING INTO A WEIR IS NOT FISHING IT (#1026, V501).
     *
     * <p>The ticket asks for this in item 7 — "inspection requests must not become active fishing" — and the
     * weir reached no inspection rule at all, so every one of these became an active FISH with its 45 minutes
     * and six energy. The one structure in the world built expressly to hold a catch was the one thing the
     * catch-taking vocabulary did not name.
     *
     * <p><b>The verb decides, and that is why it cannot be a phrase list.</b> "Fish" is both the verb of
     * fishing and the name of the thing in the weir: {@code look for fish in the weir} carries the fishing
     * word while asking for nothing of the kind, and {@code fish at the weir} carries the looking preposition
     * while asking for exactly it.
     */
    @Test void lookingIntoAWeirIsNotFishingIt() throws Exception {
        for (String aLook : new String[]{
                "check the weir", "check my weir", "inspect the weir", "look in the weir",
                "look at the weir", "look for fish in the weir", "checking the weir now",
                "peer into the weir", "go and see the weir"})
            assertEquals("CHECK_TRAP", classify(aLook), aLook);

        for (String anEmptying : new String[]{
                "empty the weir", "empty out the weir", "clear the weir", "harvest the weir",
                "collect the catch from the weir", "take the catch out of the weir"})
            assertEquals("EMPTY_TRAP", classify(anEmptying), anEmptying);

        // AND DELIBERATE ACTIVE FISHING SURVIVES, which #1026 item 6 requires as a distinct choice. These
        // are the assertions that keep the fix from becoming the defect it replaced.
        for (String stillFishing : new String[]{
                "fish at the weir", "fish in the weir", "fish from the weir", "fish with my spear"})
            assertEquals("FISH", classify(stillFishing), stillFishing);

        // THE WORD GAP IS BOUNDED, and this is what that buys. "see if i can fish at the weir" puts six words
        // between the looking verb and the weir, so the look does not claim it — it reaches whatever it always
        // reached, which is nothing in particular. Asserted as "not a look" rather than as FISH, because this
        // phrasing never routed to fishing either and pinning it to FISH would be inventing a fix for a
        // sentence nobody has complained about.
        assertNotEquals("CHECK_TRAP", classify("see if i can fish at the weir"),
            "a looking verb six words from the weir is not a look at the weir");
    }

    /** And the sets that are not weirs keep every sentence they had, which is the half that must not change. */
    @Test void theOtherSetsKeepTheirOwnSentences() throws Exception {
        assertEquals("CHECK_TRAP", classify("check my crayfish trap"));
        assertEquals("CHECK_TRAP", classify("check the snare"));
        assertEquals("EMPTY_TRAP", classify("empty the trap"));
        assertEquals("EMPTY_TRAP", classify("collect the catch from the snare"));
        // The substring traps this rule had to step over: a weir is named as a WORD, and these name no set.
        assertNotEquals("CHECK_TRAP", classify("harvest the nettles"));
        assertNotEquals("EMPTY_TRAP", classify("harvest the nettles"));
    }

    /**
     * RESETTING A SET IS NOT BUILDING ONE (#1026 item 5, V502).
     *
     * <p>Two misroutes, both from {@code contains}. The setting rule asks contains("set") and "set" sits
     * inside RESET, so `reset the snare` was read as building a new one and charged the full 35 minutes, six
     * energy and a fresh set of materials — the one thing the ticket names: "do not charge full construction
     * again to reuse an existing trap". And the rule after it claims contains("bait the"), so `bait the trap`
     * placed a LURE on the open ground instead of putting bait in the set standing on it.
     */
    @Test void resettingASetIsNotBuildingOneNorPlacingALure() throws Exception {
        for (String aReset : new String[]{
                "reset the snare", "re-set the snare", "resetting the trap", "reset my deadfall",
                "rebait the trap", "re-bait the pit", "rebaiting the snare",
                "re-arm the deadfall", "rearm the trap",
                "set the snare again", "bait the pit again", "arm the trap again",
                "bait the trap", "bait the snare"})
            assertEquals("RESET_TRAP", classify(aReset), aReset);

        // AND BUILDING A NEW SET SURVIVES, which is the half that must not change.
        for (String stillBuilding : new String[]{
                "set a snare", "build a deadfall", "set a snare in the run", "make a pit trap",
                "lay a snare across the run"})
            assertEquals("SET_TRAP", classify(stillBuilding), stillBuilding);

        // And a lure is still a lure: bait left out to draw animals toward a place names no set at all.
        assertEquals("LURE", classify("leave bait out to draw them"));
        // `put bait down here` reaches DROP, which it did before this change and still does. Recorded rather
        // than asserted as LURE: the reset rule only ever RETURNS RESET_TRAP, so anything that comes back as
        // something else is untouched by it, and pinning a phrase this change does not affect would be
        // inventing a fix for a sentence nobody has complained about.
        assertNotEquals("RESET_TRAP", classify("put bait down here"), "bait with no set named is not a reset");
    }

    /**
     * #988 — WHAT YOU HAVE ABOUT YOU, IN THE PLAINEST WORD FOR IT.
     *
     * <p>The umbrella report records this exact step as UNKNOWN/FAILED against a running stack, answered with
     * a crafting miss: "You work at it for a while, but nothing here answers to the attempt." Measured again
     * on the shipped classifier before this fix, EVERY form of the garment word reached nothing, while
     * {@code check my belongings} one synonym over worked perfectly. That is the literal-phrasing trap this
     * file names twice in its own comments, so the fix is a frame and this is the frame held to account.
     */
    @Test void theGarmentWordReachesTheStocktake() throws Exception {
        assertEquals("TAKE_STOCK_OF_GEAR", classify("Check what clothing and belongings I have"),
            "#988's own reported step, recorded as UNKNOWN/FAILED in the trace");
        for (String said : new String[]{
                "check my clothing", "check my clothes", "what clothes do i have", "what clothing do i have",
                "check my possessions", "check my effects", "check what i am carrying", "look over my kit",
                "go over my gear", "take stock of my possessions", "list my equipment", "show me my clothes"})
            assertEquals("TAKE_STOCK_OF_GEAR", classify(said), said);
        // And the synonyms that always worked still do, so the frame was added beside the literals and not
        // over them.
        assertEquals("TAKE_STOCK_OF_GEAR", classify("check my belongings"), "unchanged");
        assertEquals("TAKE_STOCK_OF_GEAR", classify("what am i wearing"), "unchanged");
        assertEquals("TAKE_STOCK_OF_GEAR", classify("what is in my pack"), "unchanged");
    }

    /**
     * #988 — AND THE OPENING WORD IS THE WHOLE GUARD. A stocktake wants an asking word at the head of the
     * sentence. Every act that does something TO the cloth opens with its own verb instead, so none of them
     * can reach the stocktake, with nothing held back in a list of exceptions.
     *
     * <p>WHAT ACTUALLY HOLDS WHICH, measured by breaking each guard in turn rather than assumed. The acts
     * below are held by PLACEMENT — their rules all sit above the stocktake, so dropping the head anchor does
     * not move any of them. The anchor is held instead by three cases already in this file:
     * {@code theClothingChain}, {@code askingWhetherYouAreDressedForIt} and
     * {@code inspectingYourOwnBodyIsNotSightWork} all go red without it. Both are worth asserting: placement
     * is the guard that is one edit away from not being there, which is why these are written down even though
     * they survive the anchor's removal today.
     *
     * <p>The making guard is this test's own: without it {@code what clothing should i make} becomes a
     * stocktake, because it opens with an asking word and names the garment word.
     */
    @Test void askingForYourClothesIsNotDoingAnythingToThem() throws Exception {
        assertEquals("WASH", classify("wash my clothes"));
        assertEquals("DRY_BODY", classify("dry my clothes"));
        assertEquals("DRY_BODY", classify("dry my clothing"));
        assertEquals("REPAIR_ITEM", classify("mend my clothes"));
        assertEquals("REPAIR_ITEM", classify("repair my clothing"));
        assertEquals("LINE_GARMENT", classify("line my clothing with fur"));
        assertEquals("EQUIP", classify("wear my cloak"));
        assertEquals("EQUIP", classify("put on my cloak"));
        assertEquals("UNEQUIP", classify("take off my shoes"));
        // A QUESTION ABOUT MAKING is not a stocktake either, though it opens with an asking word and names
        // the garment word — which is why the frame carries a making guard as well as the head anchor.
        assertEquals("CRAFT_GARMENT", classify("what clothing should i make"));
        // And a question whose answer is a STATE rather than a list keeps its own reading, because the drying
        // rule sits above this one.
        assertEquals("DRY_BODY", classify("check my clothes are dry"));
    }

    /**
     * #988 — THE ACTS A READING MAY NAME. The reader is handed the game's own vocabulary minus the acts that
     * are not a player's plain sentence, and the list is DERIVED from the vocabulary so a new act is readable
     * the day it exists. This holds both halves of that: nothing excluded is on offer, and nothing else is
     * missing — so the list cannot quietly shrink, and a thirteenth exclusion cannot be added without a
     * reason being written next to it here.
     */
    @Test void theReaderIsOfferedEveryActThatIsAPlayersSentence() {
        java.util.List<String> offered = ChronicleActionService.ACTS_A_READER_MAY_NAME;
        for (String never : new String[]{"UNKNOWN", "PERSONAL_ACT", "AGGRESSION_WILDLIFE", "AGGRESSION_INANIMATE",
                "PROCESS_MATERIAL", "ADVANCE_ASSEMBLY", "TAKE_UP_AGAIN", "CONTACT_PEOPLE", "TRADE_WITH_PEOPLE",
                "CONDUCT_TOWARD_PEOPLE", "AGREE_WITH_PEOPLE", "WORK_FOR_PEOPLE", "COMPANION_PEOPLE",
                "ADDRESS_PEOPLE", "JOIN_PEOPLE", "SETTLE_CLAIM"})
            assertFalse(offered.contains(never), never + " must never be a reading");
        // The acts #988 names by hand, each one a paragraph of its report.
        for (String must : new String[]{"LISTEN", "OBSERVE", "SENSE_BODY", "TAKE_STOCK_OF_GEAR", "EXAMINE",
                "SEARCH", "SMELL", "JUDGE_CAMP_GROUND", "SCOUT", "TAKE_STOCK_OF_FOOD", "JUDGE_FLORA"})
            assertTrue(offered.contains(must), must + " is an act #988 asks for by name");
        assertTrue(offered.size() > 150, "the offer is the vocabulary, not a shortlist: " + offered.size());
        assertEquals(offered.size(), new java.util.HashSet<>(offered).size(), "no act offered twice");
    }

    /**
     * #916 — GIVING A STONE AN EDGE IS NOT PUTTING ONE BACK.
     *
     * <p>REPAIR_ITEM owns "sharpen" and "put an edge on" because they mean a tool gone blunt. A raw field
     * stone is not a tool gone blunt; it is a blank that never had an edge. Measured on the shipped
     * classifier: {@code sharpen the stone} and {@code put an edge on the stone} both reached REPAIR_ITEM and
     * were answered "You have nothing by that name within reach to mend" — while the stone in the player's
     * hand was exactly the thing the sentence meant.
     *
     * <p>UNKNOWN is the right answer here, not an intent: these fall through to the material matcher, where
     * {@code PhysicalItemService.shapeStone} (V512) works the stone the recipes read.
     */
    @Test void aRawStoneIsGivenAnEdgeRatherThanHavingOnePutBack() throws Exception {
        for (String said : new String[]{"put an edge on the stone", "sharpen the stone", "sharpen the cobble",
                                        "work an edge on the stone", "edge the stone",
                                        "work the stone to an edge", "sharpen the stones"})
            assertEquals("UNKNOWN", classify(said),
                said + " must fall through to the material matcher, where the stone can be worked");
    }

    /**
     * #916 — AND EVERY MENDING IS UNTOUCHED, which is the half that would catch the guard reaching too far.
     *
     * <p><b>The first cut of the guard failed exactly here, and quietly.</b> Its list of other-things was
     * matched with {@code value.contains} — the substring defect this file's comments name four times over —
     * so "pen" matched <i>shar-PEN</i> and {@code sharpen the stone} was still refused as a mending while
     * {@code put an edge on the stone} worked. Two sentences a player would call identical, behaving
     * differently, for a reason nothing visible explained. "line" inside "outline" and "saw" inside "sawdust"
     * were queued up behind it. The list is whole-word now, and these are what hold it so.
     */
    @Test void mendingWhatYouCarryIsStillMending() throws Exception {
        for (String said : new String[]{"sharpen my knife", "sharpen my knife on the stone", "hone the blade",
                                        "put an edge on the axe", "repair my stone knife", "mend the woven basket",
                                        "repair my boots", "sharpen the adze", "whet the blade", "strop the knife",
                                        "grind the axe", "rehaft the hammer", "take the burr off the chisel",
                                        "repair my stone axe", "mend my cloak", "sharpen the stone chisel"})
            assertEquals("REPAIR_ITEM", classify(said), said);
        // And a built thing stays a built thing: the structure rule sits above both of these.
        assertEquals("REPAIR_STRUCTURE", classify("fix the stone wall"));
        assertEquals("REPAIR_STRUCTURE", classify("repair the hearth"));
        assertEquals("REPAIR_STRUCTURE", classify("repair the stone pen"),
            "the word that broke the first cut of the guard, and it was never this rule's to take");
    }

    /**
     * A PURPOSE CLAUSE DOES NOT CHOOSE THE ACT (#1127).
     *
     * <p>Live, Chronicle 60, in winter with a fire going and no drinkable water on several nearby tiles:
     * {@code Melt clean snow beside the fire for drinking water} was recorded as DRINK and answered "there is
     * no water here fit to drink -- no stream, no spring, only dry ground that gives nothing back". The player
     * had named the method, the material and the heat. Only the PURPOSE said drinking, and
     * {@code classifyLegacy} looks for the bare substring "drink", which "drinking" contains.
     *
     * <p>The third time this family has been caught: #889 was {@code fashion a triangular drinking-vessel
     * cradle} answered the same way, and #1053 was a noun inside an instrumental clause being taken for the
     * product. Each time the fix is the same one -- ask where the word sits, not whether it is present.
     */
    @Test void meltingSnowIsNotDrinking() throws Exception {
        for (String said : new String[]{"melt clean snow beside the fire for drinking water",
                                        "melt snow for drinking water", "melt the snow for water",
                                        "melt ice to obtain water", "melt some ice for water",
                                        "thaw snow over the fire", "thawing ice for drinking water",
                                        "boil snow for water", "heat snow in the pot for drinking water",
                                        "melt the snowdrift for water", "melt hail for water",
                                        "melt the rime off the stones for water"})
            assertEquals("MELT_SNOW", classify(said), said);
    }

    /**
     * And the melting rule takes only what is actually frozen water (#1127).
     *
     * <p>A bare {@code melt} belongs to the catalogue: render_pitch answers to it, and melting metal down is a
     * recipe of its own. The rule is bounded by a frozen material for that reason, and word-bounded so that
     * "slice" is not ice and "frostbite" is not frost -- the substring defect this file names five times over.
     */
    @Test void meltingMetalIsStillTheCataloguesWork() throws Exception {
        assertNotEquals("MELT_SNOW", classify("melt down the copper axe", true));
        assertNotEquals("MELT_SNOW", classify("melt the bronze", true));
        assertNotEquals("MELT_SNOW", classify("render the pine resin", true));
        assertNotEquals("MELT_SNOW", classify("melt resin for glue", true));
        // Not frozen water, however much of the word is there.
        assertNotEquals("MELT_SNOW", classify("slice the meat thin and dry it"));
        assertNotEquals("MELT_SNOW", classify("warm my hands, the frostbite is biting"));
        // And thawing a body is still warming it, even with frozen water in the same breath -- which is the
        // escape the WARM_BODY rule keeps for exactly this.
        assertEquals("WARM_BODY", classify("thaw my hands, there is frost on everything"));
        assertEquals("WARM_BODY", classify("thaw my feet by the fire"));
        assertEquals("WARM_BODY", classify("thaw out, I am freezing"));
        // And the ordinary water acts keep their own ground.
        assertEquals("DRINK", classify("drink from the stream"));
        assertEquals("DRINK", classify("take a drink of water"));
        assertEquals("BOIL_WATER", classify("boil water"));
        assertEquals("BOIL_WATER", classify("boil the water to make it safe"));
        assertEquals("COLLECT_WATER", classify("fill my waterskin at the stream"));
    }

    /**
     * A HUNT TOLD IN DETAIL IS STILL A HUNT (#1151). The reporter's three sentences, with the deer standing in
     * for the ibex (this harness's fake catalogue does not hold one; the deer is also the animal the taming rule
     * recognises, which makes the second case the sharper test). Before the fix the first answered EQUIP and the
     * second TAME.
     */
    @Test void aHuntToldInDetailIsStillAHunt() throws Exception {
        assertEquals("CONFRONT_WILDLIFE", classify(
            "hunt a deer with my equipped spear, approaching from downwind and using its reach to stay clear of the antlers"),
            "\"equipped\" describes the spear; it is not a request to equip anything");
        assertEquals("CONFRONT_WILDLIFE", classify(
            "Hunt a deer with the spear, approaching quietly from downwind and keeping clear of its antlers"),
            "a quiet approach is how the hunt is done, not a taming");
        assertEquals("CONFRONT_WILDLIFE", classify("Hunt a deer with my spear."), "the positive control");
        assertEquals("CONFRONT_WILDLIFE", classify("stalk the lynx slowly through the reeds, holding my spear low"));
        assertEquals("CONFRONT_WILDLIFE", classify("go hunt a hedgehog, quietly"));
        assertEquals("CONFRONT_WILDLIFE", classify("I hunt the boar, wielding my club"));

        // THE ASYMMETRY. Each rule the hunt now stands in front of must still own its own sentences.
        assertEquals("TAME", classify("approach the deer quietly"), "a quiet approach that is not a hunt is taming");
        assertEquals("TAME", classify("stalk the deer quietly so I can tame it"), "saying tame keeps it a taming");
        assertEquals("EQUIP", classify("equip my spear"));
        assertEquals("EQUIP", classify("wield the club"));
        assertNotEquals("CONFRONT_WILDLIFE", classify("hunt for firewood"), "no animal, no fight");
        assertNotEquals("CONFRONT_WILDLIFE", classify("hunt the ox"), "a kept beast is never hunted as game");
        // NOT asserted here, and recorded on #1151 as remaining: `how do I hunt a deer` is a hunt today. The rule
        // added for this ticket does not claim it (see aHuntOpensTheSentence below); the legacy hunt rule's
        // raw contains("hunt") + "deer" always has. A question answered by doing it is its own defect.
    }

    /** The opening-verb reading itself, and the naming reading the act depends on. Pure. */
    @Test void theOpeningVerbAndTheEquippedSpear() {
        assertTrue(ChronicleActionService.aHuntOpensTheSentence("hunt an ibex with my equipped spear"));
        assertTrue(ChronicleActionService.aHuntOpensTheSentence("Hunt an ibex, approaching quietly"));
        assertTrue(ChronicleActionService.aHuntOpensTheSentence("let me stalk the elk"));
        assertTrue(ChronicleActionService.aHuntOpensTheSentence("try to hunt a hare"));
        assertFalse(ChronicleActionService.aHuntOpensTheSentence("approach the ibex quietly"));
        assertFalse(ChronicleActionService.aHuntOpensTheSentence("how do I hunt an ibex"));
        assertFalse(ChronicleActionService.aHuntOpensTheSentence("skin what I hunted"));
        assertFalse(ChronicleActionService.aHuntOpensTheSentence(null));
        // The act then has to find the spear the sentence named. "equipped" is where it is, not which it is.
        assertEquals(1, com.devosphere.draugr.item.PhysicalItemService.howWellNamed(
            "my equipped spear", "Primitive spear", "primitive_spear"),
            "the spear in the hand answers to \"my equipped spear\"");
        assertEquals(0, com.devosphere.draugr.item.PhysicalItemService.howWellNamed(
            "my bronze spear", "Primitive spear", "primitive_spear"), "and the qualifier guard still holds");
        // And a refusal echoes the thing, not where it was said to be: "a bronze spear", not "an equipped bronze spear".
        assertEquals("bronze spear", ChronicleActionService.whatWasAskedFor("my equipped bronze spear", "spear"));
    }

    /**
     * ASKING WHAT A PIECE OF WORK TAKES IS NOT DOING IT (#1152). The two live sentences built, or tried to,
     * and charged 35 and 40 minutes for a question. Every requirement shape, about a trap, a camp structure or a
     * catalogue work, is a reading now.
     */
    @Test void askingWhatAPieceOfWorkTakesIsNotDoingIt() throws Exception {
        assertEquals("JUDGE_MAKING", classify("What materials am I missing to set a small-game snare?"));
        assertEquals("JUDGE_MAKING", classify("What materials do I need for a latrine screen?"));
        assertEquals("JUDGE_MAKING", classify("what do I need to set a deadfall"));
        assertEquals("JUDGE_MAKING", classify("what am I missing for a snare"));
        assertEquals("JUDGE_MAKING", classify("what are the requirements for a fuel rack"));
        assertEquals("JUDGE_MAKING", classify("what does a pit trap need"));
        assertEquals("JUDGE_MAKING", classify("what tools do I need to build a lookout"));
        assertEquals("JUDGE_MAKING", classify("what do I need to dig a latrine"));
        assertEquals("JUDGE_MAKING", classify("how can I set a snare"));
        assertEquals("JUDGE_MAKING", classify("how do I build a latrine"));
        assertEquals("JUDGE_MAKING", classify("what do I need for a basket"), "the catalogue's own question is unchanged");

        // THE ASYMMETRY: the orders are still orders, and the neighbours keep their questions.
        assertEquals("SET_TRAP", classify("set a snare"));
        assertEquals("SET_TRAP", classify("set a small-game snare on the run"));
        assertEquals("BUILD_LATRINE", classify("dig a latrine"));
        assertEquals("BUILD_LATRINE", classify("screen the latrine"));
        assertEquals("CHECK_TRAP", classify("is the snare still set"));
        assertEquals("JUDGE_TOOLS", classify("what tools do I need"));
        assertEquals("SENSE_BODY", classify("what do i need"), "the bare question is the body's");
        assertNotEquals("JUDGE_MAKING", classify("how can I make my way north"), "a how-to names no work");
        assertNotEquals("JUDGE_MAKING", classify("how do I dig for water"));
    }

    @Test void theShapeOfARequirementQuestion() {
        assertTrue(ChronicleActionService.askingWhatAWorkTakes("what materials am i missing to set a small-game snare"));
        assertTrue(ChronicleActionService.askingWhatAWorkTakes("what materials do i need for a latrine screen"));
        assertTrue(ChronicleActionService.askingWhatAWorkTakes("how can i build a tool shed"));
        assertFalse(ChronicleActionService.askingWhatAWorkTakes("set a snare with what fibre i have"));
        assertFalse(ChronicleActionService.askingWhatAWorkTakes("what materials do i need"), "no work named");
        assertFalse(ChronicleActionService.askingWhatAWorkTakes("how do i make my way to the river"));
        assertFalse(ChronicleActionService.askingWhatAWorkTakes(null));
        assertEquals("LATRINE", com.devosphere.draugr.construction.ConstructionService.structureNamedIn("a latrine screen"));
        assertEquals("FUEL_RACK", com.devosphere.draugr.construction.ConstructionService.structureNamedIn("raise a fuel rack"));
        assertEquals("PEN", com.devosphere.draugr.construction.ConstructionService.structureNamedIn("what does a pen take"));
        assertNull(com.devosphere.draugr.construction.ConstructionService.structureNamedIn("open the pack"), "whole words: no pen in open");
    }

    /** SHED BARK IS PICKED UP, NOT STRIPPED (#1153). Shed birch bark comes off a birch now (V521), and the bark rule
     *  claimed every sentence with "bark" in it, so it could not be asked for by its own name. */
    @Test void shedBarkIsGatheredAndLiveBarkIsStripped() throws Exception {
        assertEquals("GATHER_PLANT", classify("gather shed birch bark"));
        assertEquals("GATHER_PLANT", classify("collect the shed birch bark"));
        assertEquals("STRIP_BARK", classify("gather birch bark"), "bark off the tree is still stripped");
        assertEquals("STRIP_BARK", classify("gather willow bark"));
        assertEquals("STRIP_BARK", classify("strip the bark"));
    }

    /**
     * A REST TOLD IN DETAIL IS STILL A REST (#1154). The live middle step, "rest for two hours inside the hut beside
     * the banked fire", banked the fire for two hours. The surroundings are where the act happens, not the act.
     */
    @Test void aRestBesideABankedFireIsARest() throws Exception {
        assertEquals("REST", classify("rest for two hours inside the hut beside the banked fire"));
        assertEquals("REST", classify("Rest for two hours inside the debris hut."), "the control");
        assertEquals("REST", classify("rest beside the fire until the coals are banked"));
        assertEquals("REST", classify("rest by the unbanked fire"), "an unbanked fire described is not unbanked");
        assertEquals("REST", classify("I rest on the riverbank"));
        assertNotEquals("BANK_FIRE", classify("I rest on the riverbank by the fire"), "a riverbank is not banking");
        assertEquals("SLEEP", classify("sleep beside the banked fire"));
        assertEquals("SLEEP", classify("lie down beside the banked coals"));

        assertEquals("WARM_BODY", classify("rest by the fire"), "act ten's settlement, kept");
        // "banked" said of the fire with no rest at all: only the verb-only banking rule decides these.
        assertNotEquals("BANK_FIRE", classify("warm my hands at the banked fire"));
        assertNotEquals("BANK_FIRE", classify("sit by the banked embers"));
        assertNotEquals("BANK_FIRE", classify("cook the fish on the riverbank fire"));
        // The orders are still orders.
        assertEquals("BANK_FIRE", classify("bank the fire"));
        assertEquals("BANK_FIRE", classify("bank the fire for the night"));
        assertEquals("BANK_FIRE", classify("bank it"));
        assertEquals("BANK_FIRE", classify("cover the coals with ash"));
        assertEquals("UNBANK_FIRE", classify("unbank the fire"));
        assertEquals("UNBANK_FIRE", classify("wake the embers"));
    }

    @Test void theOpeningRestVerb() {
        assertEquals("REST", ChronicleActionService.aRestOpensTheSentence("rest for two hours beside the banked fire"));
        assertEquals("REST", ChronicleActionService.aRestOpensTheSentence("let me rest"));
        assertEquals("REST", ChronicleActionService.aRestOpensTheSentence("I will rest here"));
        assertEquals("SLEEP", ChronicleActionService.aRestOpensTheSentence("go sleep in the hut"));
        assertEquals("SLEEP", ChronicleActionService.aRestOpensTheSentence("lie down by the fire"));
        assertNull(ChronicleActionService.aRestOpensTheSentence("rest the pot on the coals"));
        assertNull(ChronicleActionService.aRestOpensTheSentence("bank the fire and rest"));
        assertNull(ChronicleActionService.aRestOpensTheSentence("bed down the stock"), "tending the animals");
        assertNull(ChronicleActionService.aRestOpensTheSentence("lay down the spear"), "putting it down");
        assertNull(ChronicleActionService.aRestOpensTheSentence(null));
    }

    // #1171: a fever is not a wound. The live sentence reached nothing and the AI reader, offered no act for a
    // sickness, named TREAT_WOUND; it is claimed deterministically now, so AI on or off gives the same act.
    @Test void aFeverIsNotAWound() throws Exception {
        assertEquals("TREAT_ILLNESS", classify("treat my fever using any suitable medicinal supplies available in camp"));
        for (String s : new String[]{"treat my fever", "treat my illness", "ease my fever", "bring my fever down",
                                     "tend my sickness", "treat the fever with willow bark", "nurse myself through the fever",
                                     "break the fever", "soothe my chills"})
            assertEquals("TREAT_ILLNESS", classify(s), s);
        // A wound is still the dressing's, even beside a fever, and the bare wound requests are unchanged.
        assertEquals("TREAT_WOUND", classify("treat my wound"));
        assertEquals("TREAT_WOUND", classify("treat my cut"));
        assertEquals("TREAT_WOUND", classify("treat my fever and bind my wound"));
        // A beast's sickness is the keeper's, a question about a fever is a reading, and drinking is drinking.
        assertEquals("TEND_ANIMAL", classify("treat the sick goat"));
        assertNotEquals("TREAT_ILLNESS", classify("do i have a fever"));
        assertEquals("DRINK", classify("drink the herbal infusion for my fever"));
    }

    // #1173: reclaimed clay is clay. The adjective claimed the sentence as a DISMANTLE and the hut came down.
    @Test void reclaimedClayIsClay() throws Exception {
        assertEquals("BUILD_SMOKE_VENT", classify("build a roof smoke vent in the debris hut, daubing the rim with the reclaimed clay to protect the opening from sparks."));
        assertEquals("BUILD_SMOKE_VENT", classify("build a roof smoke vent in the debris hut, daubing the rim with the clay to protect the opening from sparks."));
        assertEquals("BUILD_SMOKE_VENT", classify("build a smoke vent with reclaimed clay"));
        assertNotEquals("DISMANTLE", classify("build a fire pit from salvaged stone"));
        assertNotEquals("DISMANTLE", classify("pull the branch down"), "a branch pulled down is not a demolition");
        // The verbs still ask for a taking-apart.
        for (String s : new String[]{"dismantle the debris hut", "take apart the hut", "reclaim the materials from the hut", "salvage the hut", "tear it down", "take this apart"})
            assertEquals("DISMANTLE", classify(s), s);
    }

    // #1125: a thing made FOR the fire is not the fire. `make a poker for the fire` was answered by crouching to light one.
    @Test void aPokerForTheFireIsNotAFire() throws Exception {
        assertNotEquals("LIGHT_FIRE", classify("make a poker for the fire"));
        assertNotEquals("LIGHT_FIRE", classify("carve a poker for the fire"));
        assertEquals("LIGHT_FIRE", classify("make a fire for the night"));
        assertEquals("LIGHT_FIRE", classify("make a fire"));
        assertEquals("LIGHT_FIRE", classify("start a fire to cook"));
    }

    // #1176: "boiled" in "drink the boiled water" says what the water is, not that it is to be boiled again.
    @Test void boiledWaterIsWaterToDrink() throws Exception {
        for (String s : new String[]{"drink the boiled water", "drink some boiled water", "drink boiled water",
                                     "have a drink of the boiled water", "sip the boiled water from the cup", "gulp the water", "sip water"})
            assertEquals("DRINK", classify(s), s);
        for (String s : new String[]{"boil water", "boil the collected water", "boil water to drink", "boil the water and drink it", "i boiled water"})
            assertEquals("BOIL_WATER", classify(s), s);
        assertNotEquals("BOIL_WATER", classify("pour out the boiled water"));
    }

    // #1175: "windbreak" is not breaking and "the bedding" is not a bed. The live sleep was tillage, and so was sitting.
    @Test void aWindbreakIsNotBreakingGround() throws Exception {
        assertEquals("SLEEP", classify("sleep for two hours on the bedding in the sun behind the windbreak."));
        assertEquals("SLEEP", classify("sleep for 2 hours on the bedding behind the windbreak"));
        assertEquals("SLEEP", classify("sleep on the bedding"));
        assertEquals("SLEEP", classify("sleep behind the windbreak"));
        for (String s : new String[]{"spread fresh grass on the bedding behind the windbreak", "work more brush into the windbreak by the bedding",
                                     "turn the bedding behind the windbreak", "prepare the bedding behind the windbreak for the night",
                                     "stack wood in the background of the camp and prepare a fire", "sit on the bedding behind the windbreak"})
            assertNotEquals("TILL_GROUND", classify(s), s);
        // Real tillage, behind a windbreak or not, is still tillage.
        for (String s : new String[]{"break the ground", "turn the soil", "work the field", "prepare the plot", "hoe the bed",
                                     "break up the ground behind the windbreak", "till the bed", "break the ground for a garden bed"})
            assertEquals("TILL_GROUND", classify(s), s);
    }

    // #1205: washing from a carried vessel is a wash, not a drink and not a fill.
    @Test void washingFromTheCupIsAWash() throws Exception {
        for (String s : new String[]{"Wash my hands with water from the cup", "wash my face with my water",
                                     "wash my hands with water from the waterskin", "wash my hands"})
            assertEquals("WASH", classify(s), s);
    }

    // #1125 slice 2: each sentence was answered about something it did not name.
    @Test void whatWasNamedIsWhatIsAnswered() throws Exception {
        // A hut's floor is this ground; a pot is a container, and the pot inside a hut is the pot set down there.
        assertEquals("DROP", classify("Leave my primitive spear inside the hut"));
        assertEquals("DROP", classify("put the spear in the debris hut"));
        assertEquals("DROP", classify("leave the clay pot inside the shelter"));
        assertEquals("DROP", classify("store the furs in my lean-to"));
        assertEquals("STORE", classify("put the meat in the pot"));
        for (String s : new String[]{"set a snare inside the shelter", "keep warm inside the hut",
                                     "rest for two hours inside the hut beside the banked fire", "sleep in the lean-to"})
            assertNotEquals("DROP", classify(s), s);
        // A drinking vessel is a noun; drinking from one is still drinking.
        assertNotEquals("DRINK", classify("Bake the pot I am carrying in the hot coals, heating it gradually until the clay is hardened into a watertight drinking vessel."));
        assertNotEquals("DRINK", classify("fire the clay into a drinking cup"));
        assertEquals("DRINK", classify("drink from my drinking cup"));
        assertEquals("DRINK", classify("drink the water"));
        // My wounds are my body; my knife is a thing.
        for (String s : new String[]{"examine my wounds", "inspect my wound", "look at my cuts", "examine my leg wound"})
            assertEquals("SENSE_BODY", classify(s), s);
        assertEquals("EXAMINE", classify("examine my stone knife"));
        // A worm is cooked when it is named.
        assertEquals("COOK_MEAT", classify("roast the earthworms over the fire"));
        assertEquals("COOK_MEAT", classify("cook the worms on the fire"));
    }
}
