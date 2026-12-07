package com.devosphere.draugr.action;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Splits a submitted procedure into the ordered steps it actually declares (#38).
 *
 * <p>The action composer takes 2,500 characters, and the resolver matched exactly one process to the whole of it:
 * a Chronicle who wrote out four steps of fire-making got one of them and lost the other three without being told.
 * As #38 puts it, the player typed a lot of stuff for nothing. This is the parser that makes a written procedure
 * mean what it says.
 *
 * <p>The splitting is deliberately conservative, because a wrong split is worse than no split — it would route
 * half a phrase and act on it. Only separators a person uses to mean "and after that" count: a line break, a
 * semicolon, the end of a sentence, an explicit sequencing word, or a numbered list. In particular <b>a bare
 * "and" is never a separator</b>: "flint and pyrite", "a wattle and daub hut", "grass and willow fibre" are one
 * thing each, and splitting them would break routing that works today.
 *
 * <p>A text with no separators comes back as one step, so ordinary single actions behave exactly as before.
 */
public final class ActionPlan {

    private ActionPlan() { }

    /** How many steps of one submitted plan the world will actually work through. */
    public static final int MAX_STEPS = 8;

    /**
     * Separators that genuinely mean "next step", in their two kinds, because only one kind can be mistaken.
     *
     * <p>A line break, a semicolon and a full stop are unambiguous: a person who writes one has ended a step
     * whatever the words were. A sequencing WORD is a word, and a word can belong to what is being said — which
     * is why these are applied in two passes, punctuation first.
     */
    private static final Pattern PUNCTUATION_SEPARATOR = Pattern.compile(
        "\\R+|\\s*;\\s*|(?<=[\\p{Alnum}\\)\\]\"'])\\.(?:\\s+|$)");
    /**
     * The leading comma is CAPTURED, because it is what settles the ambiguity the word-count rule exists for
     * (#869). "what next for the hide" is a question; "urinate, then dry off" is two instructions. Nobody writes
     * a comma in front of a sequencing word unless they mean "and after that".
     */
    private static final Pattern WORD_SEPARATOR = Pattern.compile(
        "(?:\\s*(,)\\s*|\\s+)(?i:and\\s+then|then|after\\s+that|afterwards?|next|finally|lastly"
      + "|once\\s+that\\s+is\\s+done|once\\s+that's\\s+done|when\\s+that\\s+is\\s+done)\\s*,?\\s+");

    /** A list marker opening a step: "1.", "2)", "-", "*", "•". */
    private static final Pattern ENUMERATOR = Pattern.compile("^\\s*(?:\\d{1,2}\\s*[.):]|[-*•])\\s*");

    /**
     * A sequencing word left at the head of a step by a split on the sentence before it — "Then listen for a
     * while". It is scaffolding for the reader, not part of the instruction, and leaving it on would put a word
     * in front of the verb for every matcher downstream to step over.
     */
    private static final Pattern LEADER = Pattern.compile(
        "^(?i:and\\s+then|then|after\\s+that|afterwards?|next|finally|lastly)\\s*,?\\s+");

    /**
     * The ordered steps this text declares. A text that declares only one returns a single-element list holding
     * the text as written, so nothing about an ordinary action changes.
     */
    public static List<String> steps(String text) {
        if (text == null) return List.of();
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return List.of();

        List<String> steps = new ArrayList<>();
        for (String raw : pieces(trimmed)) {
            String step = LEADER.matcher(ENUMERATOR.matcher(raw).replaceFirst("").trim()).replaceFirst("").trim();
            // Strip a trailing comma or sentence punctuation left by the split.
            while (!step.isEmpty() && ",;.".indexOf(step.charAt(step.length() - 1)) >= 0)
                step = step.substring(0, step.length() - 1).trim();
            // A fragment too short to name anything is punctuation noise, not a step.
            if (step.length() >= 3) steps.addAll(sharedVerbOverAList(step));
        }
        // Nothing survived the tidy — hand back what was written, so gibberish still reaches the pre-pass filter
        // that is meant to answer it.
        if (steps.isEmpty()) return List.of(trimmed);
        return List.copyOf(steps);
    }

    /**
     * The text cut at its separators, except where a sequencing word is plainly part of what is being said.
     *
     * <p><b>A sequencing word needs a step in front of it.</b> "next" means "and after that" when it follows an
     * instruction — "gather reeds, next lash the frame" — and means nothing of the kind when it follows a
     * question word. {@code what next for the hide} was cut into "what" and "for the hide", two fragments that
     * name nothing, so a reading that answers that question perfectly was never reached: the sentence came back
     * "you spend the effort and come back with only the effort" (#37, found while measuring V442 live, after the
     * routing test for the same sentence had passed — the unit test calls the classifier, and the splitter runs
     * before it).
     *
     * <p>So a BARE word separator is only honoured when at least three words stand before it, which is the
     * shortest thing that can be an instruction with an object. Line breaks, semicolons and sentence ends are
     * untouched: those are unambiguous, and a person who writes a full stop has ended a step whatever the words
     * were.
     *
     * <p><b>A COMMA IN FRONT OF THE SEQUENCING WORD IS UNAMBIGUOUS TOO, and the word count must not override it
     * (#869).</b> The rule was written to protect "what next for the hide", where "next" belongs to the
     * question. It also caught real instructions that happen to be short:
     *
     * <pre>
     *   urinate, then dry off, then sleep for 2 hours   ->  the relief was never a step
     *   dry off, then rest 30 minutes                   ->  the rest was never a step
     * </pre>
     *
     * <p>And it did not merely decline to split them. The old loop skipped the short piece WITHOUT advancing
     * past the separator, so the next piece began before it: "urinate" and its "then" were absorbed into
     * "urinate, then dry off", which the resolver matched as the drying alone. A Chronicle with an urgent
     * bladder wrote the step, was told about drying and sleeping, and went from Urgent to Critical — the step
     * did not fail, it ceased to exist. <b>A step that is silently dropped is worse than one that is refused</b>,
     * because nothing in the report says it is gone.
     *
     * <p>Nobody writes a comma before "next" in a question, so the comma settles it: with one, the split stands
     * however short the instruction is. Without one, the three-word rule is unchanged and "what next for the
     * hide" still arrives whole.
     */
    private static List<String> pieces(String trimmed) {
        List<String> out = new ArrayList<>();
        for (String part : PUNCTUATION_SEPARATOR.split(trimmed)) {
            java.util.regex.Matcher m = WORD_SEPARATOR.matcher(part);
            int from = 0;
            while (m.find()) {
                String piece = part.substring(from, m.start());
                boolean punctuated = m.group(1) != null;   // a comma stood before the sequencing word
                if (!punctuated && wordsIn(piece) < 3) continue;   // the word belongs to what is being said
                out.add(piece);
                from = m.end();
            }
            out.add(part.substring(from));
        }
        return out;
    }

    /** How many words stand in a piece — three is the shortest thing that can be an instruction with an object. */
    private static int wordsIn(String piece) {
        String v = piece.trim();
        if (v.isEmpty()) return 0;
        return v.split("\\s+").length;
    }

    /** The numbers a person counts things in — the same vocabulary a gatherer reads a stated amount with. */
    private static final String QUANTITY = "\\d{1,3}|one|two|three|four|five|six|seven|eight|nine|ten|single";

    /** What a number can qualify while still saying how long or how far rather than how many. */
    private static final String A_MEASUREMENT = "hours?|minutes?|days?|metres?|meters?|paces?|steps?|times?";

    /**
     * Verbs that take a list of things to come back with. The rule below is held to these on purpose, and the
     * reason is the TRAILING PHRASE. "Gather two branches and three stones from the river bank" loses nothing
     * by being cut, because a gather works the ground the Chronicle is standing on and the place named is
     * scenery. "Add two branches and three faggots to the fire" is not like that at all: the fire is the
     * TARGET, it is written once at the end of the list, and cutting would hand the first half to whatever
     * claims "add two branches" on its own. Acquisition only, until a reading exists that can tell a target
     * from scenery.
     */
    private static final Pattern AN_ACQUISITION = Pattern.compile(
        "(?i)\\b(?:gathers?|gathering|collects?|collecting|picks?|picking|forages?|foraging"
      + "|harvests?|harvesting|fetch(?:es)?|fetching|scavenges?|scavenging|salvages?|salvaging"
      + "|cuts?|cutting|digs?|digging|takes?|taking|gets?|getting|grabs?|grabbing"
      + "|brings?|bringing)\\b");

    /** Where the verb phrase ends in the first element of a list: at that element's own number. */
    private static final Pattern OWN_NUMBER = Pattern.compile(
        "(?i)\\b(?:" + QUANTITY + ")\\s+(?!(?:" + A_MEASUREMENT + ")\\b)");

    /** A later element: an optional "and", then an amount of something, with nothing else in front of it. */
    private static final Pattern QUANTIFIED_ELEMENT = Pattern.compile(
        "(?i)^(?:and\\s+)?((?:(?:a|an|the)\\s+)?(?:" + QUANTITY + ")\\s+(?!(?:" + A_MEASUREMENT + ")\\b)\\S.*)$");

    /** An article left at the end of the verb phrase by the number that followed it: "gather a" -> "gather". */
    private static final Pattern TRAILING_ARTICLE = Pattern.compile("(?i)\\s+(?:a|an|the)$");

    /** Commas and bare "and"s — the elements of a list, and in this method nothing else. */
    private static final Pattern LIST_SEPARATOR = Pattern.compile("\\s*,\\s*|\\s+and\\s+");

    /**
     * A COORDINATED LIST OF QUANTIFIED THINGS IS A LIST OF STEPS, AND THEY SHARE THE VERB (#1052).
     *
     * <p>Chronicle 58 wrote <em>gather four fallen dry branches, three loose field stones, and three bundles of
     * usable plant fibre from the immediate surroundings</em>. A bare comma and a bare "and" are not separators,
     * for the good reasons above, so the whole sentence arrived as one step, one process claimed it, and THE
     * BRANCHES AND THE STONES CEASED TO EXIST — with nothing in the report to say they were gone. The same
     * player then wrote the same three things separated by semicolons and got all three. So the ground had
     * them, the pack would carry them, and the only thing standing between the request and the world was the
     * punctuation it happened to be written in.
     *
     * <p>That is what this answers: a list written with commas must mean what the same list written with
     * semicolons already means.
     *
     * <p><b>The discriminator is that every element carries its own number.</b> That is what keeps the rule
     * clear of everything a bare "and" protects: "flint and pyrite", "a wattle and daub hut", "grass and willow
     * fibre", "bow and arrow stock" name one thing each, and not one of them counts its parts. "Four branches,
     * three stones and three bundles" counts every one of them. So the list is cut only when EVERY element
     * names an amount — one element that does not, and the sentence stands exactly as written, because a wrong
     * split is still worse than no split.
     *
     * <p>The verb is distributed rather than left behind. The later elements are bare noun phrases, and while
     * the resolver does route those on their own, a step that says what it is doing cannot be read as anything
     * else: "cut four withies, three staves" is two cuts, and "three staves" by itself is not obviously one.
     * The verb phrase is whatever stands in front of the first element's own number.
     *
     * <p>Known and accepted: a verb phrase that itself holds a measurement — "spend 2 hours gathering four
     * branches, three stones" — is repeated onto each step. The measurement is never read as the count, by the
     * same rule the gatherers use, and three things gathered with the span said three times is a far better
     * answer than two of them silently dropped.
     */
    private static List<String> sharedVerbOverAList(String step) {
        String[] elements = LIST_SEPARATOR.split(step);
        if (elements.length < 2) return List.of(step);
        java.util.regex.Matcher number = OWN_NUMBER.matcher(elements[0]);
        if (!number.find()) return List.of(step);
        String verb = TRAILING_ARTICLE.matcher(elements[0].substring(0, number.start()).trim()).replaceFirst("").trim();
        // Nothing in front of the first number is nothing to give the rest of the list.
        if (verb.isEmpty()) return List.of(step);
        // Only a list of things to come back with; see AN_ACQUISITION for why the verb has to be read at all.
        if (!AN_ACQUISITION.matcher(verb).find()) return List.of(step);
        List<String> out = new ArrayList<>();
        out.add(elements[0].trim());
        for (int i = 1; i < elements.length; i++) {
            java.util.regex.Matcher element = QUANTIFIED_ELEMENT.matcher(elements[i].trim());
            // One element that names no amount, and this was never a list of quantified things.
            if (!element.matches()) return List.of(step);
            out.add(verb + " " + element.group(1).trim());
        }
        return out;
    }

    /**
     * The whole of what a player says to take up a procedure that stopped (#38). Matched against the ENTIRE
     * submission, never as a substring: "carry on my back" is equipping, "continue building the wall" is an
     * assembly, and "resume the lean-to" belongs to the lean-to. Only a bare request to go on with what was set
     * aside counts, and even then only when something was — otherwise the words reach the world exactly as before.
     */
    private static final java.util.Set<String> RESUME_PHRASES = java.util.Set.of(
        "carry on", "carry on with it", "carry on with the rest", "carry on where i left off",
        "carry on with what i was doing", "continue", "continue with it", "continue with the rest",
        "continue where i left off", "continue the plan", "continue with the plan", "continue what i was doing",
        "resume", "resume the plan", "resume what i was doing", "resume where i left off",
        "pick up where i left off", "take up where i left off", "go on", "go on with it", "go on with the rest",
        "finish what i started", "finish the rest");

    /** Filler a person puts either side of "carry on" that changes nothing about what they mean. */
    private static final Pattern RESUME_LEAD = Pattern.compile("^(?:(?:i|i'll|i will|now|then|so|ok|okay|right|and|let me)\\s+)+");
    private static final Pattern RESUME_TAIL = Pattern.compile("(?:\\s+(?:now|then|please))+$");

    /** Whether the whole submission is a request to take up what was set aside. */
    public static boolean isResumeRequest(String text) {
        if (text == null) return false;
        String v = text.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z' ]+", " ").replaceAll("\\s+", " ").trim();
        v = RESUME_TAIL.matcher(RESUME_LEAD.matcher(v).replaceFirst("")).replaceFirst("").trim();
        return RESUME_PHRASES.contains(v);
    }

    /** Whether this text declares more steps than the world will work through in one submission. */
    public static boolean exceedsLimit(String text) {
        return steps(text).size() > MAX_STEPS;
    }
}
