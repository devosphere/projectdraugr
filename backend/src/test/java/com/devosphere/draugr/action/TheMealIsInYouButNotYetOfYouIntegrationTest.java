package com.devosphere.draugr.action;

import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.chronicle.ChroniclePhysiologyService;
import com.devosphere.draugr.chronicle.ChroniclePhysiologyService.RestUnspent;
import com.devosphere.draugr.chronicle.ChroniclePhysiologyService.Slept;
import com.devosphere.draugr.testsupport.DraugrDatabase;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE MEAL IS IN YOU BUT NOT YET OF YOU (#1126), through the real physiology.
 *
 * <p>Chronicle 60 hunted twice, cooked and ate both, read Full, slept six hours under cover and woke
 * measurably less tired — and was told "There is nothing in the body to mend with: sleep cannot stand in
 * for a meal, and no bed will make it." The numbers read off that save immediately after: energy_level 46,
 * energy_reserves 33, stomach_kcal 751, starvation_severity 0. The ceiling that bound the night was
 * 20 + round(33 × 0.8) = 46 — exactly what it woke at — and the stores were low only because dinner had
 * not finished becoming stores.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class TheMealIsInYouButNotYetOfYouIntegrationTest {

    @BeforeAll
    static void startDatabase() { DraugrDatabase.start(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) { DraugrDatabase.register(registry); }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired ChroniclePhysiologyService physiology;
    @Autowired JdbcTemplate jdbc;

    private UUID aBodyThatIs(int energy, double reserves, double stomachKcal, int starvation) {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary);
        UUID me = summary.id();
        jdbc.update("UPDATE chronicle_physiology SET energy_level=?, energy_reserves=?, stomach_kcal=?," +
                    " starvation_severity=?, sleep_debt_hours=12, illness_severity=0, core_temperature_c=36.8" +
                    " WHERE chronicle_id=?", energy, reserves, stomachKcal, starvation, me);
        return me;
    }

    @Test
    void aFedBodyMidDigestionIsNotToldToGoAndEat() {
        UUID me = aBodyThatIs(30, 33, 751, 0);

        Slept slept = physiology.sleep(me, 360);

        assertEquals(RestUnspent.STILL_DIGESTING, slept.whyShort(),
            "the stores bound this night, and the stores were low because the meal had not landed yet");
        assertTrue(slept.someRestTook(), "the reporter's own run gained energy: Exhausted to Fatigued");
        assertTrue(slept.energyGained() > 0, () -> "gained " + slept.energyGained());

        int woke = jdbc.queryForObject("SELECT energy_level FROM chronicle_physiology WHERE chronicle_id=?",
            Integer.class, me);
        assertEquals(46, woke, "20 + round(33 * 0.8) — the save's own number, reproduced");

        String told = ChronicleActionService.sleepNarration(true, true, false, "6 hours",
            slept.whyShort(), slept.someRestTook(), slept.warmth());
        assertFalse(told.contains("nothing in the body to mend with"),
            () -> "this body had 751 kcal in it: " + told);
        assertFalse(told.contains("stand in for a meal"),
            () -> "and had already eaten twice: " + told);
        assertTrue(told.contains("some of the tiredness lifted"),
            () -> "the recovery was real and must be said: " + told);
        assertTrue(told.contains("not yet of you"), () -> told);
    }

    @Test
    void anEmptyBodyKeepsTheSentenceThatWasWrittenForIt() {
        UUID me = aBodyThatIs(18, 0, 0, 0);

        Slept slept = physiology.sleep(me, 360);

        assertEquals(RestUnspent.STORES_EMPTY, slept.whyShort());
        assertTrue(slept.heldBackByHunger(), "#999's question must still answer true here");

        String told = ChronicleActionService.sleepNarration(true, true, true, "6 hours",
            slept.whyShort(), slept.someRestTook(), slept.warmth());
        assertTrue(told.contains("nothing in the body to mend with"),
            () -> "where it is true it stays, word for word: " + told);
    }

    @Test
    void aSoundStoreStillWakesFullyRestedAndSaysSo() {
        UUID me = aBodyThatIs(20, 95, 0, 0);

        Slept slept = physiology.sleep(me, 360);

        assertEquals(RestUnspent.NOTHING_HELD_IT_BACK, slept.whyShort(),
            "a body with stores to spend takes the whole of what the night offered");
        assertFalse(slept.heldBackByHunger());

        String told = ChronicleActionService.sleepNarration(true, true, true, "6 hours",
            slept.whyShort(), slept.someRestTook(), slept.warmth());
        assertTrue(told.contains("deep tiredness gone out of your limbs"), () -> told);
    }

    @Test
    void starvationSpeaksForItselfEvenWithFoodInTheStomach() {
        UUID me = aBodyThatIs(20, 90, 400, 75);

        Slept slept = physiology.sleep(me, 360);

        assertEquals(RestUnspent.STARVING, slept.whyShort(),
            "past 60 the starvation ceiling is the one that bites, whatever the stores hold");

        String told = ChronicleActionService.sleepNarration(true, false, false, "6 hours",
            slept.whyShort(), slept.someRestTook(), slept.warmth());
        assertTrue(told.contains("starvation"), () -> told);
        assertFalse(told.contains("nothing in the body to mend with"), () -> told);
    }
}
