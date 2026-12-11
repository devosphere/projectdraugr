package com.devosphere.draugr.fixtures;

import com.devosphere.draugr.chronicle.ChronicleService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import com.devosphere.draugr.world.genesis.CanonicalWorldBootstrap;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * SEEDS THE TEST DATA A DEVELOPMENT OR STAGING ENVIRONMENT NEEDS, AND REFUSES TO RUN ANYWHERE ELSE (#1116).
 *
 * <h2>What this does NOT do, and why</h2>
 *
 * <p>It does not generate the world. {@code CanonicalWorldBootstrap} already does that on every startup, in
 * every environment, from the pinned MVP seed, and it has done since before this issue was filed — so "seed a
 * world into development" was never missing. That bootstrap is also not a fixture: the canonical world is the
 * product, identical for every player, and the right place for it is exactly where it already runs.
 *
 * <p>What a test environment actually lacks after genesis is <b>a body</b>. The world comes up complete and
 * empty, and every API that matters answers "No living Chronicle exists." until somebody awakens one by hand.
 * That is the gap this fills, and it is deliberately the whole of it: awakening is a decision the game already
 * knows how to make, with no taste in it.
 *
 * <h2>Idempotent by leaning on what already is</h2>
 *
 * <p>{@link ChronicleService#awaken()} returns the living Chronicle when one exists and creates one only when
 * none does — it was written that way because the UI retries the first crossing. So a restart against an
 * already-seeded database changes nothing, and this class needs no guard of its own to promise that.
 *
 * <h2>Where it may run</h2>
 *
 * <p>{@link FixtureGuard} decides, and refuses by throwing rather than by skipping. See its documentation for
 * why a quiet skip would be the wrong failure.
 *
 * <h2>After the world, and that is declared, not hoped for</h2>
 *
 * <p>A Chronicle cannot awaken before Genesis exists, so this runs after {@code CanonicalWorldBootstrap}. The
 * order is declared because Spring sorts runners only by what they declare, and with nothing declared it falls
 * back to bean-definition order — which held locally and reversed in CI, failing with
 * "World Genesis must exist before a Chronicle can awaken." An ordering that happens to work is not an
 * ordering, and in a real deployment the same reversal would have refused to start.
 */
@Order(CanonicalWorldBootstrap.ORDER + 100)
@Component
@Configuration
@EnableConfigurationProperties(FixtureProperties.class)
public class FixtureSeeding implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(FixtureSeeding.class);

    private final FixtureProperties properties;
    private final ChronicleService chronicles;
    private final String datasourceUrl;

    public FixtureSeeding(FixtureProperties properties, ChronicleService chronicles,
                          @Value("${spring.datasource.url:}") String datasourceUrl) {
        this.properties = properties;
        this.chronicles = chronicles;
        this.datasourceUrl = datasourceUrl;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.isEnabled()) {
            log.debug("Fixture seeding OFF (draugr.fixtures.enabled=false). Nothing seeded.");
            return;
        }
        FixtureGuard.refuseUnlessSeedable(properties.getEnvironment(), datasourceUrl);

        boolean existed = chronicles.active() != null;
        ChronicleService.ChronicleSummary chronicle = chronicles.awaken();
        if (existed) {
            log.info("Fixture seeding ON in '{}': a living Chronicle already exists ({}). Left untouched.",
                properties.getEnvironment(), chronicle.id());
        } else {
            log.info("Fixture seeding ON in '{}': awakened a Chronicle ({}) so the environment is playable.",
                properties.getEnvironment(), chronicle.id());
        }
    }
}
