package com.devosphere.draugr.world.genesis;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Ensures the approved canonical world exists on startup.
 *
 * World generation is deterministic from the pinned MVP seed, so this reproduces
 * the exact geography and ecology that were approved — identical terrain, biomes,
 * and the same ecological sites in the same chunks. It runs only when no world is
 * present, so it never overwrites an existing world and never touches a Chronicle.
 *
 * Because the immutable-history design forbids deleting a Chronicle's influence in
 * place, a pristine "reset to genesis" is achieved by rebuilding the database and
 * letting this bootstrap re-establish the identical canonical world. After a reset,
 * relaunching lands the player in the original world, untouched by any prior life.
 */
// FIRST OF THE STARTUP RUNNERS, AND SAID SO RATHER THAN HOPED FOR. Anything that needs a world needs this to
// have finished: a Chronicle cannot awaken without Genesis, and Spring sorts runners only by the order they
// declare — with none declared it falls back to bean-definition order, which is stable until the day it is not.
// #1116 found this the hard way: a second runner passed locally and failed in CI purely on that ordering.
@Order(CanonicalWorldBootstrap.ORDER)
@Component
public class CanonicalWorldBootstrap implements ApplicationRunner {
    /** Runs before every other startup runner. Nothing should claim a lower order than the world itself. */
    public static final int ORDER = 0;

    private static final Logger log = LoggerFactory.getLogger(CanonicalWorldBootstrap.class);
    private final WorldGenesisService world;
    private final WorldEcologyGenesisService ecology;
    private final boolean enabled;

    public CanonicalWorldBootstrap(WorldGenesisService world, WorldEcologyGenesisService ecology,
                                   @Value("${draugr.world.auto-bootstrap:true}") boolean enabled) {
        this.world = world;
        this.ecology = ecology;
        this.enabled = enabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) return;
        if (world.current() != null) {
            // The world stands as it is — but the approved Atlas can gain markers after it was generated, and a
            // site that only ever appears at genesis would then exist in no world anybody is playing. #160's
            // geological provinces are the case in point: without their sites, the minerals bound to them are in
            // the ground nowhere. Reconciling places only what is missing, at the position genesis itself would
            // have chosen, and touches nothing else.
            WorldEcologyGenesisService.EcologySummary added = ecology.reconcile();
            if (added.siteCount() > 0)
                log.info("Canonical world already present; added {} ecology site(s) the approved Atlas has gained since it was generated.", added.siteCount());
            else
                log.info("Canonical world already present and complete; leaving it untouched.");
            return;
        }
        WorldGenesisService.GenesisSummary summary = world.generate(WorldGenesisService.GenesisRequest.mvpDefault());
        WorldEcologyGenesisService.EcologySummary seeded = ecology.seed();
        log.info("Canonical world bootstrapped from pinned seed {}: {}x{} chunks, {} ecology sites. No Chronicle exists yet.",
                summary.seed(), summary.widthChunks(), summary.heightChunks(), seeded.siteCount());
    }
}
