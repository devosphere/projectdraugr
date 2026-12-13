package com.devosphere.draugr.ecology;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** #1161: which of the sets standing on this ground a sentence means. Pure: no database. */
class WhichSetsAreMeantTest {

    private static Map<String, Object> set(String id, String checked, String held, String heldSince) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", id);
        m.put("checked_at", checked == null ? null : Instant.parse(checked));
        m.put("held", held);
        m.put("held_since", heldSince == null ? null : Instant.parse(heldSince));
        return m;
    }

    private static final Map<String, Object> OLD = set("old", "2031-06-10T10:00:00Z", null, null);
    private static final Map<String, Object> MID = set("mid", null, "hare", "2031-06-10T11:00:00Z");
    private static final Map<String, Object> NEW = set("new", null, null, null);
    private static final List<Map<String, Object>> LINE = List.of(OLD, MID, NEW);

    private static String one(String said) {
        List<Map<String, Object>> chosen = WildlifeEncounterService.whichSets(said, LINE);
        assertEquals(1, chosen.size(), said);
        return (String) chosen.get(0).get("id");
    }

    @Test
    void allEveryEachAndAPluralMeanTheWholeLine() {
        for (String s : new String[]{"check all the snares", "check every snare", "check each trap", "check the snares", "look at both sets"})
            assertEquals(3, WildlifeEncounterService.whichSets(s, LINE).size(), s);
    }

    @Test
    void theNewestTheOldestAndTheOther() {
        assertEquals("new", one("check the newest snare"));
        assertEquals("old", one("check the oldest snare"));
        // "the other one" is any but the one last looked at, which is OLD.
        assertEquals("mid", one("check the other snare"));
    }

    @Test
    void aPlainCheckTakesACatchNotYetSeenThenTheSetSeenLeastLately() {
        assertEquals("mid", one("check the snare"), "a catch nobody has seen is news");
        Map<String, Object> seenMid = set("mid", "2031-06-10T11:30:00Z", "hare", "2031-06-10T11:00:00Z");
        List<Map<String, Object>> after = List.of(OLD, seenMid, NEW);
        assertEquals("new", WildlifeEncounterService.whichSets("check the snare", after).get(0).get("id"),
            "once seen, the catch no longer stands in front of a set never looked at");
    }

    @Test
    void theKindASentenceNames() {
        assertEquals("SNARE", WildlifeEncounterService.kindNamedIn("check the snares"));
        assertEquals("FISH_TRAP", WildlifeEncounterService.kindNamedIn("check my crayfish trap"));
        assertEquals("BIRD_NET", WildlifeEncounterService.kindNamedIn("check the bird net"));
        assertEquals("NET", WildlifeEncounterService.kindNamedIn("check the net"));
        assertEquals("DEADFALL", WildlifeEncounterService.kindNamedIn("check the deadfall"));
        assertEquals("PIT", WildlifeEncounterService.kindNamedIn("check the pit trap"));
        assertNull(WildlifeEncounterService.kindNamedIn("check the trap"), "a trap of no kind is any kind");
    }
}
