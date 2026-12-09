package com.devosphere.draugr.item;

import java.util.List;
import java.util.Locale;

/**
 * WORKING A STONE TO A PURPOSE (#916, last part) — the arithmetic, pure.
 *
 * <p>V504 gave every field stone its own mass, bulk, shape, edge and surface. V510 then made eighteen
 * processes read them, so a knife wants an edge and a bowl blank wants heft, and a refusal names the one
 * property most wrong. What neither did is let a player <b>change</b> a stone. The ground's offer was final:
 * a Chronicle holding a good heavy cobble with no edge on it could be told "too blunt" forever and had no
 * answer but to walk uphill and look for another.
 *
 * <p>So: five operations that move the properties the recipes already read.
 *
 * <ul>
 *   <li><b>An edge</b> — strike flakes off. Sharpness up, smoothness DOWN, and the flakes come away as real
 *       {@code stone_flake}s, which is where a flake knife comes from.</li>
 *   <li><b>A point</b> — the same work with a different intent: the stone becomes ELONGATED as well.</li>
 *   <li><b>Pecking</b> — batter the stone down to a blunt block. Shape BLOCKY, the edge goes.</li>
 *   <li><b>Flattening</b> — abrade one face. Shape FLAT, smoothness up, the edge goes.</li>
 *   <li><b>Smoothing</b> — rub it down. Smoothness up hard, sharpness down hard, almost no mass lost.</li>
 * </ul>
 *
 * <p>WHY A PURE STATIC. Three readers ask this question — the gate that refuses, the prose that explains, and
 * the update that writes the new stone — and this project keeps paying for readers of one question that
 * disagree. Same reason {@code Exertion}, {@code StoneSuitability} and {@code WorkAssistance} are statics:
 * the arithmetic can be held to account across every stone the ground can make, with no database and no world,
 * which is the only way to know that an operation cannot produce a stone the V504 CHECKs would refuse.
 *
 * <p>NOT HOLLOWING, deliberately. Hollowing removes mass and keeps the bulk, so a hollowed stone's density
 * falls below the {@code stone_density_is_stone} floor of 1.5 g/mL — a hollow object is not a solid one, and
 * pretending otherwise would put a lie in the table. The game already hollows a stone properly:
 * {@code peck_field_stone_bowl} consumes a blank of {@value PhysicalItemService#WORTH_HOLLOWING_GRAMS} g or
 * more and yields a {@code field_stone_bowl}, which is a vessel with a capacity rather than a stone with a
 * dent. #917 is that bowl, and it wants a blank — which is exactly what these operations can now produce.
 */
public final class StoneShaping {

    private StoneShaping() { }

    /** Stone is stone: V504 derives bulk from mass at this density, and its CHECK holds the result to 1.5–4.0. */
    static final double GRAMS_PER_ML = 2.5;

    /** What one struck flake weighs — {@code stone_flake}'s own catalogued mass, not a number invented here. */
    public static final int FLAKE_GRAMS = 90;

    /**
     * One operation, as {@code stone_shaping} records it.
     *
     * @param becomesShape    the shape it leaves the stone in, or null when the work does not change the shape
     * @param maxSmoothnessIn the most polished a stone may be and still take this work, or null when it does not
     *                        matter. Edge work has one: a water-rolled cobble has no fresh surface to strike a
     *                        flake from, which is why a beach is a bad place to make a knife.
     * @param minMassAfter    below this the stone is too far gone to work again — the limit that stops a player
     *                        knapping one cobble into a thousand flakes
     */
    public record Op(String key, String displayName, String keywords, String becomesShape, int sharpnessDelta,
                     int smoothnessDelta, int massRemovedPct, int minMassAfter, Integer maxSmoothnessIn,
                     List<String> toolItems, String toolAsks, int minutes, String yieldsItem, String narration) {
        /** The phrases this operation answers to, trimmed and with the empties dropped. */
        public List<String> keywordList() {
            if (keywords == null) return List.of();
            List<String> out = new java.util.ArrayList<>();
            for (String k : keywords.split(",")) if (!k.isBlank()) out.add(k.trim());
            return List.copyOf(out);
        }
    }

    /**
     * What the stone becomes. Mass and bulk fall together, so the density V504 insists on never moves; the
     * grades are clamped to 0..100, which is the other thing its CHECKs require.
     */
    public static PhysicalItemService.Stoneness after(PhysicalItemService.Stoneness before, Op op) {
        int grams = (int) Math.round(before.grams() * (100 - op.massRemovedPct()) / 100.0);
        return new PhysicalItemService.Stoneness(
            grams,
            Math.max(20, (int) Math.round(grams / GRAMS_PER_ML)),
            op.becomesShape() == null ? before.shape() : op.becomesShape(),
            clamp(before.sharpness() + op.sharpnessDelta()),
            clamp(before.smoothness() + op.smoothnessDelta()));
    }

    private static int clamp(int grade) { return Math.max(0, Math.min(100, grade)); }

    /**
     * Why this stone cannot take this work, in a person's words — or null when it can.
     *
     * <p>ONE REASON, the way {@link StoneSuitability} gives one. A player told everything that is wrong
     * learns nothing; a player told "there is not enough of it left" knows to find a bigger stone.
     */
    public static String whyItCannotBeWorked(PhysicalItemService.Stoneness stone, Op op) {
        if (stone == null) return null;
        if (op.maxSmoothnessIn() != null && stone.smoothness() > op.maxSmoothnessIn())
            return "the water has rolled this one too smooth to strike. There is no fresh face on it to take "
                 + "a flake from, and it only skates under the blow. A stone broken off high ground is what "
                 + "takes an edge";
        if (after(stone, op).grams() < op.minMassAfter())
            return "there would be too little of it left to be any use. Working it down any further would "
                 + "leave chips and no stone. Something heavier is wanted for this";
        return null;
    }

    /**
     * How many whole flakes come off, given what the work removes.
     *
     * <p>Zero is an honest answer and not a failure: pecking and grinding make dust, not flakes, and dust is
     * not a thing a Chronicle carries. The rows that make nothing say so by yielding no item at all.
     */
    public static int flakesFrom(PhysicalItemService.Stoneness before, Op op) {
        if (op.yieldsItem() == null) return 0;
        int removed = before.grams() - after(before, op).grams();
        return Math.max(0, removed / FLAKE_GRAMS);
    }

    /**
     * Whether the words asked for this operation.
     *
     * <p>WHOLE-WORD AND SPACE-PADDED, which is the rule the process keyword matcher already keeps and the one
     * {@code classify()} famously does not — "cape" inside "escape" is this project's standing example. Longest
     * phrase wins, decided by the caller over all the operations.
     */
    public static boolean saidAs(String text, String keyword) {
        if (text == null || keyword == null || keyword.isBlank()) return false;
        String said = " " + text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").replaceAll("\\s+", " ").trim() + " ";
        String want = " " + keyword.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").replaceAll("\\s+", " ").trim() + " ";
        return said.contains(want);
    }

    /**
     * What the stone is NOW, in a person's words and never in figures.
     *
     * <p>Here rather than in the narration column because it depends on the OUTCOME, not on the operation: the
     * same pecking leaves a 3 kg cobble solid and a 700 g one barely worth keeping, and a player who has just
     * spent forty minutes on a stone should be told which they are holding. Figures are kept out for the same
     * reason {@code ExaminationService} keeps them out — the Chronicle has hands, not scales.
     */
    public static String asItIsNow(PhysicalItemService.Stoneness now) {
        String shape = switch (now.shape()) {
            case "FLAT"      -> "a flat slab of a thing";
            case "ELONGATED" -> "long in the hand";
            case "BLOCKY"    -> "square and solid";
            case "ROUNDED"   -> "round as an egg";
            default          -> "awkward-shaped";
        };
        String edge = now.sharpness() >= 60 ? ", with an edge on it you would not run a thumb along"
                    : now.sharpness() >= 35 ? ", and there is a workable edge down one side"
                    : now.sharpness() >= 15 ? ", the edge of it blunt but not useless" : ", and blunt all round";
        String face = now.smoothness() >= 70 ? " The surface has come up smooth enough to slide a palm over."
                    : now.smoothness() >= 40 ? " The face of it is even to the hand."
                    : " The broken faces are raw and bite at the skin.";
        return "It is " + shape + edge + "." + face;
    }

    /**
     * Whether the sentence is about a STONE at all.
     *
     * <p>The second half of the gate, and the half that keeps these operations out of everybody else's work.
     * Every keyword below names a property rather than a verb — "put an edge on", "flatten", "smooth" — because
     * the verbs were measured against the live catalogue first and the bare ones are taken: {@code knap} belongs
     * to {@code knap_tool_stone} and {@code knap_arrowheads}, {@code grind} to three grindings, {@code dress} to
     * four dressings, {@code shape} to six. Naming the property is what makes "put an edge on the stone" a
     * different request from "knap a tool stone", and requiring the stone word is what stops "sharpen the knife"
     * from reaching any of it.
     */
    public static boolean namesAStone(String text) {
        for (String word : new String[]{"stone", "stones", "cobble", "cobbles", "rock", "rocks", "pebble", "pebbles"})
            if (saidAs(text, word)) return true;
        return false;
    }
}
