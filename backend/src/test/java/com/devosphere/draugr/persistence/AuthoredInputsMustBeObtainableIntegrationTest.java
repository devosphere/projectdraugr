package com.devosphere.draugr.persistence;

import com.devosphere.draugr.ai.ProcessDraft;
import com.devosphere.draugr.ai.RuntimeAuthoringService;
import com.devosphere.draugr.chronicle.ChronicleService;
import com.devosphere.draugr.world.genesis.WorldEcologyGenesisService;
import com.devosphere.draugr.world.genesis.WorldGenesisService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1062 — AN AUTHORED RECIPE MAY SOURCE ONLY WHAT IT PRODUCES.
 *
 * <p>Every invented item used to be created and then given an {@code item_source} row of kind TECHNIQUE
 * pointing at the process that invented it — including items the process only CONSUMES. So
 * {@code green_branch_ca9e42cbf} was recorded as "obtained by running
 * {@code heat_stones_in_fire_ca9e42cbf}", the very process that eats it. The Auditor's rule is that each
 * {@code item_definition} declares a source, and that row satisfied it while describing a circle: to get the
 * branch, run the recipe that needs the branch.
 *
 * <p>Chronicle 59 had fire, field stone and a knife. It asked for stones to be heated and was told it wanted
 * a green branch — which gathering answered with dry branches and cutting a sapling answered with a sapling
 * (#1064). There was no path, and nothing in the world said so. The recipe stayed VERIFIED and went on being
 * matched, so every attempt afterwards failed the same way.
 *
 * <p>Reached by reflection, like {@code classify}: {@code writeScopedProcess} is private and is the seam
 * where a draft becomes rows.
 *
 * <p>Skips without Docker.
 */
@SpringBootTest
class AuthoredInputsMustBeObtainableIntegrationTest {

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
    /**
     * BUILT HERE RATHER THAN AUTOWIRED, because the bean is a CGLIB proxy and a reflective call lands on
     * the proxy's own unset fields rather than the target's — every jdbc use inside came back null. The two
     * methods under test read nothing but the database, so the real JdbcTemplate is the whole of what they
     * need, and building it here keeps the test on the seam instead of on Spring.
     */
    private RuntimeAuthoringService authoring;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void buildTheService() {
        authoring = new RuntimeAuthoringService(null, null, null, null, null, null, jdbc);
    }

    private UUID awaken() {
        if (worldGenesis.current() == null) {
            worldGenesis.generate(WorldGenesisService.GenesisRequest.mvpDefault());
            ecology.seed();
        }
        ChronicleService.ChronicleSummary summary = chronicles.awaken();
        assertNotNull(summary, "awakening must produce a living Chronicle");
        return summary.id();
    }

    @SuppressWarnings("unchecked")
    private Optional<String> write(UUID chronicle, ProcessDraft draft) throws Exception {
        Method m = RuntimeAuthoringService.class.getDeclaredMethod(
            "writeScopedProcess", UUID.class, ProcessDraft.class);
        m.setAccessible(true);
        return (Optional<String>) m.invoke(authoring, chronicle, draft);
    }

    private String canonicalFor(String invented) throws Exception {
        Method m = RuntimeAuthoringService.class.getDeclaredMethod(
            "somethingThatAlreadyExistsAndCanBeGot", String.class);
        m.setAccessible(true);
        return (String) m.invoke(authoring, invented);
    }

    /**
     * A recipe that invents an input nobody can get writes NOTHING at all.
     *
     * <p>This used the ticket's own green branch until #1064 (V499) made a green branch something the
     * world has — cut from a sapling with a blade. The two fixes merged side by side, and this test then
     * asserted the very gap #1064 closed. The refusal is exercised here with an input the catalogue
     * genuinely lacks; the ticket's own draft is followed through to its now-honest end below.
     */
    @Test void aDraftThatInventsAnUnobtainableInputIsRefused() throws Exception {
        UUID me = awaken();
        ProcessDraft draft = new ProcessDraft(
            "lift_hot_stones", "PROCESS", "lift hot stones", "lift hot stones", null,
            List.of(new ProcessDraft.Ingredient("field_stone", 2),
                    new ProcessDraft.Ingredient("bone_tongs", 1)),
            "lifted_stone", 1,
            "You lift the glowing stones from the coals with a pair of bone tongs.",
            List.of(new ProcessDraft.NewItem("bone_tongs", "Bone tongs", "TOOL", 300, 200),
                    new ProcessDraft.NewItem("lifted_stone", "Lifted stone", "MATERIAL", 750, 300)));

        assertEquals(Optional.empty(), write(me, draft),
            "tongs nobody can get are not an ingredient, and the draft goes no further");

        // And nothing was left behind — not the process, not the items, not a source row.
        assertEquals(0, (int) jdbc.queryForObject(
            "SELECT count(*) FROM material_process WHERE process_key LIKE 'lift_hot_stones%'", Integer.class),
            "no process row");
        assertEquals(0, (int) jdbc.queryForObject(
            "SELECT count(*) FROM item_definition WHERE item_key LIKE 'bone_tongs%'", Integer.class),
            "no item that cannot be got");
        assertEquals(0, (int) jdbc.queryForObject(
            "SELECT count(*) FROM item_definition WHERE item_key LIKE 'lifted_stone%'", Integer.class),
            "and not its output either: a recipe that cannot run leaves no catalogue behind");
    }

    /**
     * THE TICKET'S OWN DRAFT, NOW THAT #1064 HAS MADE ITS INPUT REAL. The Architect's invented
     * {@code green_branch} resolves to the catalogue's own green branch (V499, cut from a sapling), so the
     * recipe is written against it — and no second, unobtainable green branch is invented beside it.
     */
    @Test void theTicketsDraftNowUsesTheCataloguesGreenBranch() throws Exception {
        UUID me = awaken();
        ProcessDraft draft = new ProcessDraft(
            "heat_stones_in_fire", "PROCESS", "heat stones in fire", "heat stones in fire", null,
            List.of(new ProcessDraft.Ingredient("field_stone", 2),
                    new ProcessDraft.Ingredient("green_branch", 2)),
            "hot_stone", 1,
            "You lift the glowing stones from the coals with a pair of green branches.",
            List.of(new ProcessDraft.NewItem("green_branch", "Green branch", "MATERIAL", 600, 400),
                    new ProcessDraft.NewItem("hot_stone", "Hot stone", "MATERIAL", 750, 300)));

        String pk = write(me, draft).orElseThrow(
            () -> new AssertionError("a green branch can be cut now (#1064), so this recipe has a path"));
        List<String> inputs = jdbc.queryForList(
            "SELECT item_key FROM material_process_input WHERE process_key=? ORDER BY item_key", String.class, pk);
        assertEquals(List.of("field_stone", "green_branch"), inputs,
            () -> "the inputs are the catalogue's own field stone and green branch: " + inputs);
        assertEquals(0, (int) jdbc.queryForObject(
            "SELECT count(*) FROM item_definition WHERE item_key LIKE 'green_branch_c%'", Integer.class),
            "and no chronicle-scoped green branch was invented beside the real one");
    }

    /**
     * AND WHERE THE CATALOGUE ALREADY HAS THE THING, it is reused rather than invented again — the ticket's
     * "reuse canonical existing ingredients where equivalent". {@code earthworms} is the catalogue's own
     * {@code earthworm} said in the plural, which is what {@code pluralOf} is for.
     */
    @Test void anInventedInputTheWorldAlreadyHasIsReused() throws Exception {
        UUID me = awaken();
        assertEquals("earthworm", canonicalFor("earthworms"),
            "the catalogue holds earthworm, and earthworms is that said in the plural");

        ProcessDraft draft = new ProcessDraft(
            "roast_worms_on_stone", "PROCESS", "roast worms", "roast worms", null,
            List.of(new ProcessDraft.Ingredient("earthworms", 2)),
            "roasted_worm", 1,
            "You lay the worms on the hot stone and let them shrivel and brown.",
            List.of(new ProcessDraft.NewItem("earthworms", "Earthworms", "FOOD", 10, 8),
                    new ProcessDraft.NewItem("roasted_worm", "Roasted worm", "FOOD", 8, 6)));

        Optional<String> written = write(me, draft);
        assertTrue(written.isPresent(), "this one has an obtainable input and must be written");
        String pk = written.get();

        List<String> inputs = jdbc.queryForList(
            "SELECT item_key FROM material_process_input WHERE process_key=? ORDER BY item_key", String.class, pk);
        assertEquals(List.of("earthworm"), inputs,
            () -> "the input is the catalogue's own earthworm, not a second one invented beside it: " + inputs);
        assertEquals(0, (int) jdbc.queryForObject(
            "SELECT count(*) FROM item_definition WHERE item_key LIKE 'earthworms_c%'", Integer.class),
            "and no duplicate definition was created");
    }

    /** The output IS sourced from the process, because the process genuinely produces it. */
    @Test void onlyTheOutputIsSourcedFromTheProcess() throws Exception {
        UUID me = awaken();
        ProcessDraft draft = new ProcessDraft(
            "roast_worms_over_fire", "PROCESS", "roast worms over fire", "roast worms over fire", null,
            List.of(new ProcessDraft.Ingredient("earthworm", 2)),
            "fire_roasted_worm", 1,
            "You thread the worms onto a green twig and hold them over the flame until they crisp.",
            List.of(new ProcessDraft.NewItem("fire_roasted_worm", "Fire-roasted worm", "FOOD", 8, 6)));

        String pk = write(me, draft).orElseThrow();
        List<String> sourced = jdbc.queryForList(
            "SELECT item_key FROM item_source WHERE source_kind='TECHNIQUE' AND detail=? ORDER BY item_key",
            String.class, pk);
        assertEquals(1, sourced.size(), () -> "exactly one item is obtained by running this process: " + sourced);
        assertTrue(sourced.get(0).startsWith("fire_roasted_worm"),
            () -> "and it is the output: " + sourced);

        // Nothing it CONSUMES claims to come from it, which is the circle #1062 is about.
        assertEquals(0, (int) jdbc.queryForObject(
            "SELECT count(*) FROM item_source s JOIN material_process_input i " +
            "    ON i.process_key = s.detail AND i.item_key = s.item_key " +
            " WHERE s.source_kind='TECHNIQUE' AND s.detail=?", Integer.class, pk),
            "no input may be sourced from the recipe that eats it");
    }

    /** AND THE WORK'S OWN NEEDS ARE WRITTEN DOWN, where they used to be a hardcoded false. */
    @Test void anAuthoredRoastWantsAFire() throws Exception {
        UUID me = awaken();
        ProcessDraft draft = new ProcessDraft(
            "scorch_the_husks", "PROCESS", "scorch husks", "scorch husks", null,
            List.of(new ProcessDraft.Ingredient("earthworm", 1)),
            "scorched_husk", 1,
            "You hold them over the embers until the husks blacken and flake away.",
            List.of(new ProcessDraft.NewItem("scorched_husk", "Scorched husk", "MATERIAL", 5, 4)));

        String pk = write(me, draft).orElseThrow();
        assertEquals(Boolean.TRUE, jdbc.queryForObject(
            "SELECT requires_fire FROM material_process WHERE process_key=?", Boolean.class, pk),
            "a recipe held over the embers wants a fire, and PhysicalItemService only gates when it says so");
    }

    /** A recipe that eats its own output is the other shape of the same circle, and is refused. */
    @Test void aRecipeThatEatsItsOwnOutputIsRefused() throws Exception {
        UUID me = awaken();
        ProcessDraft draft = new ProcessDraft(
            "double_the_worms", "PROCESS", "double worms", "double worms", null,
            List.of(new ProcessDraft.Ingredient("doubled_worm", 1)),
            "doubled_worm", 2,
            "You work it into shape.",
            List.of(new ProcessDraft.NewItem("doubled_worm", "Doubled worm", "FOOD", 8, 6)));

        assertEquals(Optional.empty(), write(me, draft),
            "a recipe whose only input is its own output can never be started");
        assertEquals(0, (int) jdbc.queryForObject(
            "SELECT count(*) FROM material_process WHERE process_key LIKE 'double_the_worms%'", Integer.class),
            "and it leaves nothing behind");
    }

    /** A thing the world simply does not have stays unresolvable, which is what makes the refusal honest. */
    @Test void theWorldDoesNotPretendToHaveWhatItHasNot() throws Exception {
        awaken();
        assertNull(canonicalFor("bone_tongs"), "there are no bone tongs in this catalogue");
        assertNull(canonicalFor("dragon_scale"), "nor anything like this");
        assertEquals("green_branch", canonicalFor("green_branch"),
            "but a green branch it has had since #1064 (V499), and it can be cut");
        assertEquals("field_stone", canonicalFor("field_stones"), "but a plural it does have, it finds");
    }
}
