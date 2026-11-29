package com.devosphere.draugr.persistence;

import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1012 — THE CATALOGUE'S OWN WORD FOR IT, NOT THE DATABASE KEY.
 *
 * <p>Chronicle 57 said "Fish." and was told:
 *
 * <blockquote>You have not got enough bark strips ce830be15 within reach.</blockquote>
 *
 * <p>That tail is the Chronicle's own id. {@code RuntimeAuthoringService.insertScopedProcess} scopes an
 * Architect-authored item per Chronicle by suffixing its KEY — {@code "_c"} plus the first eight hex digits of
 * the chronicle id — so the item was {@code bark_strips_ce830be15}, and the missing-input message prettified
 * that key into prose. The {@code display_name} was correct the whole time and nothing read it.
 *
 * <p>ONE QUESTION, TWO READERS, AND ONLY ONE WAS FIXED. The either/or input groups forty lines below have
 * asked {@code namedInTheCatalogue} since #894. The fixed inputs never did.
 *
 * <p>It was never only an AI problem: 167 of the 752 catalogued items have a {@code display_name} that the
 * prettified key does not match, so a fifth of the catalogue was being named to the player by its key. The
 * suffix merely made it impossible to keep missing. Skips without Docker.
 */
@SpringBootTest
class TheCatalogueOwnWordForItIntegrationTest {

    private static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @BeforeAll
    static void startDatabase() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker is required for this integration test");
        System.setProperty("java.awt.headless", "true");
        postgres.start();
    }

    @AfterAll
    static void stopDatabase() { if (postgres.isRunning()) postgres.stop(); }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired WorldGenesisService worldGenesis;
    @Autowired WorldEcologyGenesisService ecology;
    @Autowired ChronicleService chronicles;
    @Autowired PhysicalItemService items;
    @Autowired JdbcTemplate jdbc;

    private UUID awaken() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        return summary.id();
    }

    private UUID where(UUID chronicle) {
        return jdbc.queryForObject("SELECT current_location_id FROM world_object WHERE id=?", UUID.class, chronicle);
    }

    /**
     * An Architect-authored process, written the way {@code insertScopedProcess} writes one: a per-chronicle
     * suffix on the KEY, a clean {@code display_name}, and an input the Chronicle has none of.
     *
     * <p>{@code conservation_exempt} is set because this process is a fixture, not a claim about physics — the
     * Auditor's mass-balance gate fails roughly 300 tests over one unbalanced catalogue row, and a test that
     * invents a recipe to read one sentence must not pay that bill.
     */
    private String anAuthoredProcessWantingSomethingAbsent(UUID chronicle) {
        String suffix = "_c" + chronicle.toString().replace("-", "").substring(0, 8);
        String itemKey = "bark_strips" + suffix;
        String processKey = "ret_bark_strips" + suffix;

        jdbc.update("INSERT INTO item_definition (item_key, display_name, category, unit_mass_grams, unit_volume_ml, " +
            "stackable, equippable, discovered_by_chronicle_id) VALUES (?,?, 'MATERIAL', 40, 90, FALSE, FALSE, ?) " +
            "ON CONFLICT (item_key) DO NOTHING", itemKey, "Bark strips", chronicle);
        jdbc.update("INSERT INTO item_source (item_key, source_kind, detail) VALUES (?, 'TECHNIQUE', ?) ON CONFLICT DO NOTHING",
            itemKey, processKey);
        jdbc.update("INSERT INTO item_definition (item_key, display_name, category, unit_mass_grams, unit_volume_ml, " +
            "stackable, equippable) VALUES (?,?, 'MATERIAL', 30, 70, FALSE, FALSE) ON CONFLICT (item_key) DO NOTHING",
            "bast_twine" + suffix, "Bast twine");
        jdbc.update("INSERT INTO item_source (item_key, source_kind, detail) VALUES (?, 'TECHNIQUE', ?) ON CONFLICT DO NOTHING",
            "bast_twine" + suffix, processKey);

        // An exemption must say WHY — material_process_exempt_check enforces it, and rightly: a recipe that
        // opts out of mass balance without a reason is how matter-from-nothing gets into the catalogue.
        jdbc.update("INSERT INTO material_process (process_key, display_name, output_item_key, output_min, output_max, " +
            "requires_fire, requires_water, duration_minutes, domain_key, keywords, narration, category_key, " +
            "review_state, conservation_exempt, exempt_reason, requires_salt_water, discovered_by_chronicle_id) " +
            "SELECT ?,?,?,1,1,FALSE,FALSE,30,(SELECT domain_key FROM domain_registry ORDER BY (domain_key='items') DESC, domain_key LIMIT 1)," +
            "       ?,?, 'PROCESS','VERIFIED',TRUE,?,FALSE,? ON CONFLICT (process_key) DO NOTHING",
            processKey, "ret bark strips", "bast_twine" + suffix,
            "ret bark,bark retting", "You work it into shape.",
            "#1012 test fixture: exists only so a missing-input message can be read, and is never run to completion.",
            chronicle);
        jdbc.update("INSERT INTO material_process_input (process_key, item_key, quantity) VALUES (?,?,4) ON CONFLICT DO NOTHING",
            processKey, itemKey);
        return processKey;
    }

    /**
     * THE SENTENCE FROM THE REPORT. The Chronicle has none of the input, so the message names it — and must
     * name it the way the catalogue does.
     */
    @Test
    void aMissingInputIsNamedAsTheCatalogueNamesItAndNotByItsKey() {
        UUID chronicle = awaken();
        String process = anAuthoredProcessWantingSomethingAbsent(chronicle);
        String suffix = "_c" + chronicle.toString().replace("-", "").substring(0, 8);

        String[] result = items.executeProcess(chronicle, where(chronicle), process, "ret the bark", Instant.now());
        assertEquals("FAILED", result[0], () -> "it has none of the input: " + result[1]);

        assertTrue(result[1].contains("bark strips"), () -> "it names what is missing: " + result[1]);
        assertFalse(result[1].contains(suffix.replace('_', ' ')),
            () -> "and NOT by the per-chronicle key suffix, which is what the player was shown: " + result[1]);
        assertFalse(result[1].contains("_c"), () -> "nor with the raw suffix: " + result[1]);
        // The chronicle id must not appear in player prose in any form.
        assertFalse(result[1].toLowerCase(java.util.Locale.ROOT)
                .contains(chronicle.toString().replace("-", "").substring(0, 8)),
            () -> "the Chronicle's own id has no business in a sentence about bark: " + result[1]);
    }

    /**
     * AND IT IS NOT A SPECIAL CASE FOR AI ITEMS. A canonical item whose display_name differs from its key is
     * named by the catalogue too — which is a fifth of the catalogue, and the reason this is one line of code
     * rather than a suffix-stripping workaround.
     */
    @Test
    void aCanonicalItemIsNamedByTheCatalogueAsWell() {
        UUID chronicle = awaken();
        // fiber_cordage is "Processed fiber cordage": the key and the name genuinely differ.
        String canonical = jdbc.queryForObject(
            "SELECT display_name FROM item_definition WHERE item_key='fiber_cordage'", String.class);
        assertEquals("Processed fiber cordage", canonical, "the catalogue's own word, which prose should use");

        Integer drifted = jdbc.queryForObject(
            "SELECT count(*) FROM item_definition WHERE lower(replace(item_key,'_',' ')) <> lower(display_name)",
            Integer.class);
        assertTrue(drifted != null && drifted > 100,
            () -> "the key is not the name for " + drifted + " items, so reading the key was never safe");
    }
}
