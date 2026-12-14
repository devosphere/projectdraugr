package com.devosphere.draugr.ecology;

import com.devosphere.draugr.chronicle.ChroniclePhysiologyService;
import com.devosphere.draugr.item.PhysicalItemService;
import com.devosphere.draugr.survival.FoodPreservationService;
import static com.devosphere.draugr.construction.ConstructionService.stillSound;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.UUID;

/** Resolves local wildlife contact deterministically; creatures exist as aggregates until an encounter kills one. */
@Service
public class WildlifeEncounterService {
    private final JdbcTemplate jdbc; private final ChroniclePhysiologyService physiology; private final PhysicalItemService items; private final FoodPreservationService food;
    public WildlifeEncounterService(JdbcTemplate jdbc, ChroniclePhysiologyService physiology, PhysicalItemService items, FoodPreservationService food) { this.jdbc=jdbc; this.physiology=physiology; this.items=items; this.food=food; }

    @Transactional
    public EncounterResult confront(UUID chronicle, UUID chunk, UUID action, Instant at) {
        return confront(chronicle, chunk, action, at, 0);
    }

    /**
     * @param tacticBonus added to the chronicle's effective capability — the caller's
     * measure of how well the attempt was described (naming a target, a weapon, an
     * approach) and how practiced the chronicle is at the hunt. A bare "kill the boar"
     * carries a bonus of zero and rests on raw body state and whatever is in hand.
     */
    @Transactional
    public EncounterResult confront(UUID chronicle, UUID chunk, UUID action, Instant at, int tacticBonus) {
        return confront(chronicle, chunk, action, at, tacticBonus, null);
    }

    /**
     * The same, told WHAT THE HUNTER NAMED (#37).
     *
     * <p><b>The hunt did not read the words.</b> This method took no action text at all: it picked a quarry from
     * the ground by its own ordering — <i>carnivores first</i> — and fell back to the biggest thing the registry
     * says lives in the biome. So <b>"hunt the deer" in a wood that also holds a boar closed with the boar</b>,
     * and "stalk the deer" answered <i>"The wild boar moves with sudden force. The encounter leaves its mark
     * before the forest takes it back."</i>
     *
     * <p>That is the "right work, wrong subject" defect in the single most consequential action in the game —
     * this one can injure or kill a Chronicle — and it is worse than an ordinary wrong answer, because the player
     * named a herbivore and was given something that fights back.
     *
     * <p>So a named quarry is preferred: the population standing here if there is one, else the species the
     * registry says belongs to this ground, materialised as that ground's own herd exactly as the fallback
     * already does. And <b>naming something that is NOT here is refused by name</b> rather than silently
     * answered with whatever is: that is the difference between a hunt and an ambush the player walked into.
     *
     * <p>A sentence that names no species keeps the old behaviour entirely — carnivores first, because the
     * dangerous thing is what notices you when you go looking for "something to hunt".
     */
    @Transactional
    public EncounterResult confront(UUID chronicle, UUID chunk, UUID action, Instant at, int tacticBonus, String actionText) {
        String named = speciesNamedIn(actionText, chunk);
        if (named != null) {
            Encounter asked = namedQuarryHere(chunk, named, at);
            if (asked == null) {
                // AND IT SAYS WHICH KIND OF "NONE" THIS IS. Told only that the ground holds none, a hunter in
                // November walks the same wood again tomorrow for the same nothing. The season is the answer.
                String asleep = winteringOutOfSight(named);
                return new EncounterResult("FAILED", asleep != null ? asleep
                    : "You work this ground over for " + named.replace('_', ' ')
                    + " and find none of it here — not a track, not a smell, nothing moving. Whatever else is "
                    + "about, that is not.");
            }

            return closeWith(chronicle, chunk, action, at, tacticBonus, asked);
        }
        return confrontWhateverIsHere(chronicle, chunk, action, at, tacticBonus);
    }

    /**
     * The species the sentence names, or null for none — by the catalogue, and by the word a person uses.
     *
     * <p>Head nouns count, as they do everywhere else since V402: the keys are {@code red_deer} and
     * {@code wild_boar}, and a hunter says "deer" and "boar". Generic words are deliberately NOT names —
     * "hunt something", "kill the animal", "take whatever is here" mean exactly what the old behaviour did, and
     * must keep it.
     */
    /**
     * Every species of this world the sentence could be naming — the one said in full, else all those that
     * answer to its head noun (#37, #99).
     *
     * <p>Pulled out of {@link #speciesNamedIn} so that the CLASSIFIER can ask the same question the act asks.
     * The hunt's gate named eleven animals as literals — deer, boar, wolf, hare, rabbit, fox, elk, aurochs,
     * bear, goat, bird — against a registry of a hundred and ninety, while this method has read the whole
     * registry since V408. So the service was ready and the gate was what never let the sentence through:
     * `hunt the hedgehog`, `hunt the pheasant`, `stalk the lynx` and `spear the beaver` all reached nothing.
     * One matcher, two readers, is the only way those two cannot drift apart again.
     *
     * <p>Whole words only, with the plural. A prefix would make "water buffalo" answer to "water" and a
     * substring would find "ox" inside "oxbow"; this project has been bitten by the substring four times.
     */
    private java.util.List<String> registryNamesIn(String actionText) {
        if (actionText == null || actionText.isBlank()) return java.util.List.of();
        String v = " " + actionText.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim() + " ";
        String wholeName = null;
        java.util.List<String> byHeadNoun = new java.util.ArrayList<>();
        for (String key : jdbc.queryForList("SELECT species_key FROM wildlife_species", String.class)) {
            String spoken = key.replace('_', ' ');
            if (saidInEitherNumber(v, spoken)) {
                // Said in full. Longest wins, so "wild boar" beats a bare "boar" in the same sentence.
                if (wholeName == null || key.length() > wholeName.length()) wholeName = key;
                continue;
            }
            int cut = spoken.lastIndexOf(' ');
            if (cut > 0) {
                String head = spoken.substring(cut + 1);
                if (saidInEitherNumber(v, head)) byHeadNoun.add(key);
            }
        }
        // A NAME SAID IN FULL ALWAYS BEATS A HEAD NOUN, and that order is the whole of this. Preferring the
        // longest key outright made "hunt the boar" mean THORNHIDE BOAR — a monster — over the wild boar, because
        // both answer to "boar" and the monster's key is longer. A hunter who says "boar" means the pig.
        return wholeName != null ? java.util.List.of(wholeName) : byHeadNoun;
    }

    /**
     * Whether the sentence names an ordinary animal of this world — something a person could actually go after.
     *
     * <p>Read by the classifier's hunting gate, so that what the catalogue holds and what a hunting sentence can
     * reach are the same list. MONSTRUM is excluded deliberately, and not for squeamishness: the monster keys
     * are where the dangerous head nouns live — {@code cinder_jackal_pack}, {@code locust_swarm},
     * {@code mire_leech_cluster}, {@code storm_moth_cloud}, {@code giant_hornet_queen} — and letting them into
     * a gate whose verbs include "throw the" would make <i>"throw the pack down"</i> a hunt.
     */
    @Transactional(readOnly = true)
    public boolean namesWildQuarry(String actionText) {
        java.util.List<String> named = registryNamesIn(actionText);
        if (named.isEmpty()) return false;
        return Boolean.TRUE.equals(jdbc.query(
            "SELECT EXISTS(SELECT 1 FROM wildlife_species WHERE species_key = ANY(?) AND kingdom_class <> 'MONSTRUM')",
            rs -> rs.next() ? rs.getBoolean(1) : Boolean.FALSE, (Object) named.toArray(new String[0])));
    }


    /**
     * Whether {@code name} is said in the already-padded, already-lowercased {@code padded}, in either number.
     *
     * <p>The plural comes from {@link com.devosphere.draugr.item.PhysicalItemService#pluralOf}, which V453 wrote
     * for the keeper's side. This matcher was still appending a bare {@code s}, so it read 200 of the 215
     * species and silently none of the other 15: {@code hunt the oxen}, {@code hunt the wolves}, {@code hunt
     * the geese}, {@code hunt the mice} and {@code kill the wolves} all reached NOTHING while the singular of
     * every one of them worked. A hunter who says <i>wolves</i> is describing the thing that makes a wolf
     * worth fearing.
     *
     * <p>Whole words only, both numbers. A substring would find "ox" inside "oxbow".
     */
    private static boolean saidInEitherNumber(String padded, String name) {
        return padded.contains(" " + name + " ")
            || padded.contains(" " + com.devosphere.draugr.item.PhysicalItemService.pluralOf(name) + " ");
    }

    /**
     * Whether the sentence names an animal whose body a person would open with a knife (#37/#99).
     *
     * <p>The butchering gate knew ten species by name - deer, boar, elk, aurochs, hare, rabbit, goat, wolf,
     * bear, fox - which is the same shape of defect {@link #namesWildQuarry} was built to end for the hunt, one
     * gate away and still unfixed. Measured: {@code butcher the ox} and {@code quarter the ox} reached NOTHING
     * while {@code skin the ox} and {@code gut the ox} worked, because a second butchering rule matches those
     * two by phrase and needs no species at all. {@code butcher the hedgehog}, {@code butcher the lynx} and
     * {@code butcher the beaver} reached nothing either, over bodies this same rule would have skinned.
     *
     * <p>AQUATIC is excluded, and by the catalogue's own column rather than by a second list. A fish is not
     * butchered - it is gutted and filleted, and {@code fillet_fish}, {@code dry_fish} and {@code brine_fish}
     * are keyed on the word "fish" and own those verbs. The registry draws the line itself: beaver, river otter
     * and muskrat are AMPHIBIOUS and are very much skinned, while the 21 AQUATIC rows are the fish. MONSTRUM is
     * excluded for the reason given on {@link #namesWildQuarry}.
     */
    @Transactional(readOnly = true)
    public boolean namesButcherableQuarry(String actionText) {
        java.util.List<String> named = registryNamesIn(actionText);
        if (named.isEmpty()) return false;
        return Boolean.TRUE.equals(jdbc.query(
            "SELECT EXISTS(SELECT 1 FROM wildlife_species WHERE species_key = ANY(?) " +
            "AND kingdom_class <> 'MONSTRUM' AND movement_class <> 'AQUATIC')",
            rs -> rs.next() ? rs.getBoolean(1) : Boolean.FALSE, (Object) named.toArray(new String[0])));
    }
    private String speciesNamedIn(String actionText, UUID chunk) {
        java.util.List<String> byHeadNoun = registryNamesIn(actionText);
        if (byHeadNoun.isEmpty()) return null;
        if (byHeadNoun.size() == 1) return byHeadNoun.get(0);

        // Several answer to the same word. Settled by the world, as every other tie in this project is: the one
        // standing on this ground, else an ordinary animal over a monster, else the plainest name.
        String standing = jdbc.query(
            "SELECT wp.species_key FROM wildlife_population wp JOIN ecology_site es ON es.id=wp.site_id " +
            "WHERE es.chunk_id=? AND wp.population_count>0 AND wp.species_key = ANY(?) LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, chunk, byHeadNoun.toArray(new String[0]));
        if (standing != null) return standing;
        String ordinary = jdbc.query(
            "SELECT species_key FROM wildlife_species WHERE species_key = ANY(?) AND kingdom_class <> 'MONSTRUM' " +
            "ORDER BY length(species_key) LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, (Object) byHeadNoun.toArray(new String[0]));
        return ordinary != null ? ordinary : byHeadNoun.stream().min(java.util.Comparator.comparingInt(String::length)).orElse(null);
    }

    /**
     * The one sentence that says a named animal is out of season, or null when it is abroad (#161, V312).
     *
     * <p>Dormancy has been in the world since V312 and <b>nothing has ever said so out loud</b>. The rule is read
     * by every wild-facing query — perception, tracking, confronting, taming, traps, raids — and all any of them
     * could do with it was leave the animal out. So from November a keeper who went looking for an adder was told
     * the ground held none, in the same words it would use in June, and the one thing they needed to know — that
     * it is the <i>season</i>, not the ground — was the one thing the world would not say.
     *
     * <p>That is the fifth face of this project's standing defect in a place nobody looked: the world knew and
     * would not say. A player cannot get this anywhere else; no amount of walking or waiting out a day teaches
     * it, because the answer does not change until the month does.
     *
     * <p>Said for all of them, not just the snakes: a bear dens, a bat roosts, a dormouse buries, an adder
     * brumates under a stone, and "wintering out of sight" is true of every one.
     */
    private String winteringOutOfSight(String species) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT wildlife_abroad(?)", Boolean.class, species))) return null;
        return "No " + display(species) + " is about at this time of year. They are wintering out of sight — denned, "
             + "buried or gone to ground — and no working of this ground will turn one up before the season turns.";
    }

    /** The named species as a herd on this ground: the one standing here, or the registry's if it belongs here. */
    private Encounter namedQuarryHere(UUID chunk, String species, Instant at) {
        Encounter standing = jdbc.query(
            "SELECT wp.id,wp.species_key,wp.ecological_role,wp.behavior_state,wp.population_count," +
            "       ws.movement_class,ws.base_resistance,ws.ambush_hunter " +
            "FROM wildlife_population wp JOIN ecology_site es ON es.id=wp.site_id " +
            "LEFT JOIN wildlife_species ws ON ws.species_key=wp.species_key " +
            "WHERE es.chunk_id=? AND wp.species_key=? AND wp.population_count>0 AND wildlife_abroad(wp.species_key) " +
            "LIMIT 1 FOR UPDATE OF wp",
            rs -> rs.next() ? new Encounter(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getInt(5), rs.getString(6), (Integer) rs.getObject(7), rs.getBoolean(8)) : null,
            chunk, species);
        if (standing != null) return standing;
        // Not standing here yet — but if the registry says this species belongs on this ground, it is here to be
        // found, and the same materialising the unnamed fallback does applies. Abroad at this hour, as ever.
        return materialiseNamedQuarry(chunk, species, at);
    }

    @Transactional
    public EncounterResult confrontWhateverIsHere(UUID chronicle, UUID chunk, UUID action, Instant at, int tacticBonus) {
        // The species registry (V41) supplies movement class, intrinsic resistance,
        // and the ambush flag; it is LEFT JOINed so a population whose species is not
        // yet catalogued still resolves on its role alone.
        // FOR UPDATE OF wp, not a bare FOR UPDATE: the species registry is a LEFT JOIN so
        // uncatalogued populations still resolve, and Postgres refuses to lock the nullable
        // side of an outer join. Only the population row needs locking — the registry is
        // immutable reference data.
        Encounter candidate=jdbc.query("SELECT wp.id,wp.species_key,wp.ecological_role,wp.behavior_state,wp.population_count,ws.movement_class,ws.base_resistance,ws.ambush_hunter FROM wildlife_population wp JOIN ecology_site es ON es.id=wp.site_id LEFT JOIN wildlife_species ws ON ws.species_key=wp.species_key WHERE es.chunk_id=? AND wp.population_count>0 AND wildlife_abroad(wp.species_key) ORDER BY CASE wp.ecological_role WHEN 'CARNIVORE' THEN 0 WHEN 'OMNIVORE' THEN 1 ELSE 2 END LIMIT 1 FOR UPDATE OF wp",rs->rs.next()?new Encounter(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getString(4),rs.getInt(5),rs.getString(6),(Integer)rs.getObject(7),rs.getBoolean(8)):null,chunk);
        // Nothing seeded here to close with — which, before this, was almost the whole map. Confronting read only
        // the dozen or so populations placed at wildlife markers, so on 98% of the world "hunt the deer" answered
        // that the ground held nothing, standing in a wood full of deer. This is the last of the five places that
        // all made the same assumption: perception, tracking, taming and monster lairs each had to be given the
        // creatures the registry says live here, and so does the act of hunting them. It is the one #37 names
        // outright — "we have hunt action but that won't work if we can't monitor, track, analyze, and survey".
        //
        // Like taming and unlike looking, this leaves something behind: you cannot fight an abstraction. The
        // animal closed with is materialised as a real population on its own ground, so the kill takes it from a
        // real herd and what survives stays there to be found again.
        if(candidate==null) candidate = quarryOnThisGround(chunk, at);
        if(candidate==null)return new EncounterResult("FAILED","The ground answers only with rain and the small movements of the forest.");
        return closeWith(chronicle, chunk, action, at, tacticBonus, candidate);
    }

    /**
     * The encounter itself, once the quarry is settled (#37).
     *
     * <p>Split out from the selection so that a NAMED quarry and an unnamed one close by exactly the same rules:
     * the body's state, what is worn and carried, the animal's resistance and whether it ambushes. A second copy
     * of this would have drifted, and the point of naming the deer is that the hunt is otherwise identical.
     */
    @Transactional
    public EncounterResult closeWith(UUID chronicle, UUID chunk, UUID action, Instant at, int tacticBonus, Encounter candidate) {
        // One pass over what is worn and one over what is carried, aggregated conditionally — the combat-relevant
        // tally the encounter needs, replacing the dozen correlated COUNT subqueries this grew from. Column order
        // is the Combatant record's: energy, injury, pain, handWeapon, stones, poison, blunt, sling, javelin, bow,
        // arrows, hardened, bronze, iron, steel, protection, atlatl. Worn items count from equipment_attachment; thrown/
        // held stock (stones, sling, javelin, bow, arrows) counts from what the chronicle owns and carries.
        Combatant body=jdbc.query(
            "SELECT p.energy_level,p.injury_severity,p.pain_level,eq.hand_weapon,own.stones,eq.poison," +
            "eq.blunt,own.sling,own.javelin,own.bow,own.arrows,eq.hardened,eq.bronze,eq.iron,eq.steel,eq.protection,own.atlatl," +
            // columns 18 and 19 (#968/V480). Adding them to the eq subquery alone was not enough: the OUTER
            // list decides what the ResultSet holds, and a live fight answered 500 with
            // "The column index is out of range: 18, number of columns: 17".
            "eq.parry,eq.reach " +
            "FROM chronicle_physiology p " +
            "LEFT JOIN LATERAL (SELECT " +
            // Weapon capability is data-driven (#93): a HAND-position item with a weapon_profile of role HAND counts
            // as a hand weapon, and its edge_tier drives the extra bite; BLUNT likewise. Armour and shields are data too (#134):
            // protection below sums armour_protection over what is actually worn.
            "  COALESCE(SUM(CASE WHEN e.body_position IN ('HAND_LEFT','HAND_RIGHT') AND wp.combat_role='HAND' THEN 1 ELSE 0 END),0) hand_weapon," +
            "  COALESCE(SUM(CASE WHEN wp.envenomed THEN 1 ELSE 0 END),0) poison," +
            "  COALESCE(SUM(CASE WHEN e.body_position IN ('HAND_LEFT','HAND_RIGHT') AND wp.combat_role='BLUNT' THEN 1 ELSE 0 END),0) blunt," +
            "  COALESCE(SUM(CASE WHEN e.body_position IN ('HAND_LEFT','HAND_RIGHT') AND wp.combat_role='HAND' AND wp.edge_tier='HARDENED' THEN 1 ELSE 0 END),0) hardened," +
            "  COALESCE(SUM(CASE WHEN e.body_position IN ('HAND_LEFT','HAND_RIGHT') AND wp.combat_role='HAND' AND wp.edge_tier='BRONZE' THEN 1 ELSE 0 END),0) bronze," +
            "  COALESCE(SUM(CASE WHEN e.body_position IN ('HAND_LEFT','HAND_RIGHT') AND wp.combat_role='HAND' AND wp.edge_tier='IRON' THEN 1 ELSE 0 END),0) iron," +
            "  COALESCE(SUM(CASE WHEN e.body_position IN ('HAND_LEFT','HAND_RIGHT') AND wp.combat_role='HAND' AND wp.edge_tier='STEEL' THEN 1 ELSE 0 END),0) steel," +
            "  COALESCE(SUM(ap.blunting),0) protection," +
            // WHAT THE WEAPON ITSELF IS, not just how keen it is (#968/V480). MAX, not SUM: a Chronicle with a
            // sword and a knife guards with the sword, and holding two does not double the guard.
            "  COALESCE(MAX(CASE WHEN e.body_position IN ('HAND_LEFT','HAND_RIGHT') THEN wp.parry END),0) parry," +
            "  COALESCE(MAX(CASE WHEN e.body_position IN ('HAND_LEFT','HAND_RIGHT') THEN wp.reach_cm END),0) reach" +
            "  FROM equipment_attachment e JOIN item_instance i ON i.object_id=e.item_id LEFT JOIN weapon_profile wp ON wp.item_key=i.item_key LEFT JOIN armour_protection ap ON ap.item_key=i.item_key WHERE e.chronicle_id=p.chronicle_id) eq ON true " +
            "LEFT JOIN LATERAL (SELECT " +
            "  COALESCE(SUM(CASE WHEN wp.combat_role='THROWN_STONE' THEN 1 ELSE 0 END),0) stones," +
            "  COALESCE(SUM(CASE WHEN wp.combat_role='SLING' THEN 1 ELSE 0 END),0) sling," +
            "  COALESCE(SUM(CASE WHEN wp.combat_role='JAVELIN' THEN 1 ELSE 0 END),0) javelin," +
            "  COALESCE(SUM(CASE WHEN wp.combat_role='BOW' THEN 1 ELSE 0 END),0) bow," +
            "  COALESCE(SUM(CASE WHEN wp.combat_role='ARROW' THEN 1 ELSE 0 END),0) arrows," +
            // The thrower itself, which is not a weapon and so has no weapon_profile row of its own (#93).
            "  COALESCE(SUM(CASE WHEN i.item_key='atlatl' THEN 1 ELSE 0 END),0) atlatl" +
            "  FROM world_object w JOIN item_instance i ON i.object_id=w.id LEFT JOIN weapon_profile wp ON wp.item_key=i.item_key WHERE w.current_owner_id=p.chronicle_id AND w.lifecycle_state='ACTIVE') own ON true " +
            "WHERE p.chronicle_id=?",
            rs->rs.next()?new Combatant(rs.getInt(1),rs.getInt(2),rs.getInt(3),rs.getInt(4),rs.getInt(5),rs.getInt(6),rs.getInt(7),rs.getInt(8),rs.getInt(9),rs.getInt(10),rs.getInt(11),rs.getInt(12),rs.getInt(13),rs.getInt(14),rs.getInt(15),rs.getInt(16),rs.getInt(17),rs.getInt(18),rs.getInt(19)):new Combatant(0,100,100,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0),chronicle);
        // A creature on the wing cannot be reached by a hand weapon. Throwing stones
        // is the only contact a chronicle has with it. The narrator witnesses the
        // futility without naming what would be needed.
        boolean archery = body.bow()>0 && body.arrows()>0; // a bow is only a weapon with arrows to loose
        if("AERIAL".equals(candidate.movementClass()) && body.stones()==0 && body.javelin()==0 && !archery)
            return new EncounterResult("FAILED","It stays above you, well out of reach. Whatever you do with your hands, the air between you does not close.");
        // A venom-tipped spear does part of the killing itself: the animal is envenomed by the first wound and
        // fails faster, so a poisoned weapon reaches the kill where a plain one would only wound (#75).
        // A sling turns thrown stones from a lob into a real cast: the stone term climbs from up-to-10 to up-to-24.
        int thrownStones = body.sling()>0 ? Math.min(24,body.stones()*5) : Math.min(10,body.stones()*2);
        // A bow with arrows is the strongest reach a first-era Chronicle has — it strikes hard from a distance,
        // but only ever with an arrow nocked (no arrows, no shot).
        // Fire in the fight (#126): the same flame a predator will not ambush through tells in the close too.
        // A lit fire at hand, or a brand raised from the carried stock — a resin torch or a firebrand, the two
        // things in the catalogue that are an open flame you can hold — cows the animal — it presses less and
        // breaks off sooner, so the Chronicle's effort counts for more. A creature that breathes fire is, of
        // course, unmoved by it. Weaker than a real weapon; it never makes a bare-handed stand a sure thing.
        int fireEdge = 0;
        boolean fireBreather = Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM monster_profile WHERE species_key=? AND special_mechanic='FIRE_BREATH')", Boolean.class, candidate.species()));
        if (!fireBreather) {
            boolean fireAtHand = Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id JOIN fire_state fs ON fs.construction_id=cp.object_id WHERE w.current_location_id=? AND fs.active=true AND w.lifecycle_state='ACTIVE')", Boolean.class, chunk));
            boolean brandInHand = Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM world_object w JOIN item_instance i ON i.object_id=w.id WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND i.item_key IN ('resin_torch','firebrand'))", Boolean.class, chronicle));
            fireEdge = fireAtHand ? 15 : (brandInHand ? 10 : 0);
        }
        // A keen, edge-holding weapon bites deeper than a plain or knapped one (#75/#77/#180): a fire-hardened
        // spear point, or a forged copper axe. Each counts as a hand weapon (+35) and bites a little deeper on top
        // (+10), so a copper axe out-fights a stone one and a hardened spear a green one — the ordering runs
        // primitive < fire-hardened, and stone axe < copper axe < poisoned. Closes the fire_hardened_spear dead-read
        // (hardening once DISARMED the Chronicle) and gives the smelted copper axe its terminal edge in a fight.
        // The metal ladder in the fight (#180/#184-187): each harder metal keeps a keener edge and bites deeper on
        // The atlatl (#93): a spear-thrower is not a weapon and has no weapon_profile row, so nothing read it and
        // the whole point of it was missing — an atlatl_dart is catalogued as a JAVELIN and threw exactly as well
        // from a bare hand as from the thrower that exists to launch it. It adds its leverage only when there is
        // something to throw, because a thrower with no dart is a stick.
        //
        // top of the hand-weapon count — bronze +18 over copper, iron +25, steel +35. So the ordering runs
        // stone(+35) < copper(+45) < bronze(+53) < iron(+60) < steel(+70), the terminal payoff of the extraction chain.
        int capability = body.energy()/3 - body.injury()/2 - body.pain()/3 + body.handWeapon()*35 + (body.hardened()>0?10:0) + (body.bronze()>0?18:0) + (body.iron()>0?25:0) + (body.steel()>0?35:0) + (body.blunt()>0?22:0) + (body.javelin()>0?25:0) + (body.atlatl()>0&&body.javelin()>0?12:0) + (archery?40:0) + thrownStones + Math.min(20,body.poison()*20) + tacticBonus + fireEdge;
        // Registry resistance is authoritative when catalogued; the old role-based
        // bands remain the fallback. Registry values are species-scaled, so they are
        // lifted onto the same footing as the bands they replace.
        int resistance = candidate.baseResistance()!=null ? 30 + candidate.baseResistance()/2
            : "CARNIVORE".equals(candidate.role()) ? 85 : "OMNIVORE".equals(candidate.role()) ? 65 : 42;
        if("HUNTING".equals(candidate.behavior())||"PACK_HUNT".equals(candidate.behavior())) resistance += 10;
        if("SHELTERING".equals(candidate.behavior())) resistance -= 12;
        int roll = Math.floorMod(action.hashCode(), 100);
        // AND THE WEAPON TAKES SOMETHING FROM IT (#968/V480). Armour and shields have always taken part of
        // every blow, a restraint strains when an animal pulls against it, and a tool wears by use -- while
        // the thing you actually swing was the one piece of equipment a fight never touched. A steel sword and
        // a bone knife came out of a hundred fights in identical condition. Here, not inside a branch,
        // because the blow was struck whichever way the contest went.
        bluntTheWeapon(chronicle, at);
        if (capability + roll >= resistance + 40) {
            // The one that comes at you is the one that leads (#121). A social group that is hunting, standing its
            // ground or holding a territory is doing it behind somebody, and killing that animal is not the same as
            // killing one of the others: the group scatters, and a scattered group hunts nothing and raids nobody
            // until another comes to the front of it. Nothing spawns a replacement — the pack simply stops being a
            // pack for a while.
            boolean ledFromTheFront = candidate.population() >= 2
                && java.util.List.of("PACK_HUNT","HUNTING","TERRITORIAL","AGGRESSIVE","STALKING").contains(candidate.behavior())
                && Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM cognition_profile cp JOIN wildlife_species ws ON ws.species_key=cp.species_key " +
                    "WHERE cp.species_key=? AND (cp.cognition_class='SOCIAL' OR ws.pack_hunter))", Boolean.class, candidate.species()));
            // The matriarch (#121/#122). A herd does not hunt, so it is never in any of the states above; what it
            // does when a Chronicle comes at it is stand, and the animal it stands behind is the old female who
            // decides where it goes and when it runs. A herd of four or more, roused rather than grazing, loses her
            // the same way a pack loses its leader — and neither group breeds again until another comes forward.
            if (!ledFromTheFront && candidate.population() >= 4 && "ALERT".equals(candidate.behavior()))
                ledFromTheFront = Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM cognition_profile cp WHERE cp.species_key=? AND cp.kinship_model='HERD')",
                    Boolean.class, candidate.species()));
            if (ledFromTheFront)
                jdbc.update("UPDATE wildlife_population SET population_count=population_count-1, behavior_state='SCATTERED', leader_lost_at=? WHERE id=?",
                    Timestamp.from(at), candidate.populationId());
            else
                jdbc.update("UPDATE wildlife_population SET population_count=population_count-1,behavior_state='ALERT' WHERE id=?",candidate.populationId());
            aCarcassOnTheGround(chunk,candidate.populationId(),candidate.species(),action,at,"WILDLIFE_KILLED");
            return new EncounterResult("SUCCEEDED", ledFromTheFront
                ? "The struggle ends in the wet earth. The still form remains where it fell, and the others go — not far, and not together. "
                  + "Whatever held them in one shape a moment ago is lying at your feet."
                : "The struggle ends in the wet earth. The still form remains where it fell.");
        }
        if (capability + roll >= resistance) {
            jdbc.update("UPDATE wildlife_population SET behavior_state='FLEEING' WHERE id=?",candidate.populationId());
            return new EncounterResult("PARTIAL","The animal breaks away through the cover before either of you can close the distance again.");
        }
        // A worse mismatch means a worse wound. A defenceless rush at a hunting
        // predator can be mortal; a near-won struggle only draws blood. The deficit
        // between the chronicle's effort and the animal's resistance sets the gravity,
        // so a bare-handed charge at a bear is punished the way it would be in life.
        int deficit = Math.max(0, resistance - (capability + roll));
        // WHAT HITS YOU IS DECIDED BY HOW MUCH ANIMAL THERE IS (#37/#99). This read the diet and nothing else,
        // so the floor - what the animal brings when the contest was nearly even and the deficit adds nothing -
        // had a TINY hedgehog (base_resistance 15) wounding a person for 12 and a HUGE aurochs (90) for 4.
        // base_resistance is catalogued for every one of the 215 species, it is already authoritative for the
        // CONTEST fifty lines above, and the wound ignored it. Measured live: "The ox moves with sudden force",
        // said of a HUGE animal, in the mildest of the three wound lines there are.
        //
        // Diet stays, as intent rather than as mass: a carnivore means to hurt you, a herbivore is hurting you
        // on its way past. Calibrated to keep the old carnivore band where it was sensible - a gray wolf (55)
        // reads 13 + 10 = 23 against the old 22 - so what changes is the two ends the bands had backwards.
        int mass = candidate.baseResistance() != null ? candidate.baseResistance() / 4
            // Uncatalogued species keep the old reading, so nothing outside the registry regresses.
            : "CARNIVORE".equals(candidate.role()) ? 22 : "OMNIVORE".equals(candidate.role()) ? 12 : 4;
        int intent = candidate.baseResistance() == null ? 0
            : "CARNIVORE".equals(candidate.role()) ? 10 : "OMNIVORE".equals(candidate.role()) ? 5 : 2;
        int severity = mass + intent + deficit;
        if("RESTING".equals(candidate.behavior()) || "SHELTERING".equals(candidate.behavior())) severity=Math.max(2,severity-5);
        // An ambush hunter strikes from cover with no warning; the first blow lands
        // on a body that had no chance to set itself against it.
        if(candidate.ambushHunter()) severity += 8;
        // A monster's special mechanic shapes what losing to it means. These are
        // biological traits, not scripted set pieces: a wyvern breathes fire, a roc
        // carries what it catches, a harpy takes what it can lift, a wraith's wounds
        // go bad. The narrator witnesses the result and explains nothing.
        String mechanic = jdbc.query("SELECT special_mechanic FROM monster_profile WHERE species_key=?", rs->rs.next()?rs.getString(1):null, candidate.species());
        String monsterMark = null;
        if (mechanic != null) switch (mechanic) {
            case "FIRE_BREATH" -> { severity += 25; monsterMark = "Heat arrives before anything else does. The air itself turns against you, and what it leaves behind goes on burning after the shape above has wheeled away."; }
            case "GRAB_AND_CARRY" -> { severity += 20; monsterMark = "You are lifted. The ground drops away, tilts, and then returns all at once, and the returning is the part that breaks something."; }
            case "SWARM_WOUNDS" -> { severity += 10; monsterMark = "There is no single blow to brace against — only many, from every direction at once, until the air is nothing but wings and small teeth."; }
            case "DISEASE_WOUND" -> { physiology.applyIllness(chronicle, 15, action, at, "BOG_WRAITH_WOUND"); monsterMark = "The wound it opens is cold, and something in it does not stop at the skin."; }
            case "VENOM_WOUND" -> { physiology.applyIllness(chronicle, 12, action, at, "GIANT_HORNET_VENOM"); monsterMark = "The sting goes deep, and a slow heat spreads out from it that has nothing to do with the wound itself."; }
            case "ITEM_THEFT" -> { UUID stolen = jdbc.query("SELECT w.id FROM world_object w JOIN item_instance i ON i.object_id=w.id WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' ORDER BY random() LIMIT 1", rs->rs.next()?rs.getObject(1,UUID.class):null, chronicle);
                if (stolen != null) { String name = jdbc.queryForObject("SELECT display_name FROM world_object WHERE id=?", String.class, stolen);
                    jdbc.update("UPDATE world_object SET current_owner_id=NULL,current_location_id=? WHERE id=?", chunk, stolen);
                    jdbc.update("DELETE FROM equipment_attachment WHERE item_id=?", stolen);
                    jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'STOLEN',jsonb_build_object('by',?))", stolen, Timestamp.from(at), candidate.species());
                    monsterMark = "It comes in fast and close, and goes out again heavier. The " + name.toLowerCase() + " is no longer yours."; } }
            default -> { }
        }
        // Armour and shields take part of the blow, graded by what they are (#75, #126, #257): worn scale/shell/
        // war shield turn the most aside; a rawhide shield rather less; worn soft leather (armour, bracers, a helm
        // cap) and a bark or woven-reed shield least of all — leather was craftable but turned no blow at all
        // until now. An improvised guard is better than a bare arm, but no cover makes a body untouchable, so the
        // worst a mauling can do is only blunted, never erased.
        // Metal plate — a forged bronze or iron cuirass — turns a blow far better than knapped scale or boiled
        // leather: it is the defensive counterpart to the metal edge, so the metals a Chronicle smelts protect as
        // well as they kill (#180). The plate tier mirrors the edge ladder: a bronze cuirass turns +12, a harder iron
        // one +20, and a case-hardened steel one +28 — all above knapped scale/shell/war-shield (+7) and soft leather
        // (+4). The `plate` column already carries these blunting points (bronze 12 / iron 20 / steel 28), so it adds
        // in directly, not as a count.
        // Every worn piece now answers from armour_protection (#134, V313), with the old values preserved exactly:
        // cuirasses 12/20/28, scale, shell helm and war shield 7, rawhide shield 6, light shields and soft leather 4.
        // Before that table this line named eleven items, and a crafted leather cuirass, pauldrons and bracers turned
        // nothing — most of them could not even be put on, until V313 widened the attachment CHECKs.
        // AND THE WEAPON TURNS SOME OF IT TOO (#968/V480). Armour is passive and a parry is not, so the guard
        // is worth something only if the body still has the energy to make it -- a spent Chronicle holding a
        // steel sword is holding it, not fighting with it. Capped at the weapon's own parry, so a fresh body
        // with a knife still guards like a knife.
        int guard = body.energy() >= 25 ? body.parry() : body.parry() / 3;
        // AND LENGTH KEEPS IT OFF YOU (#968/V480). A spear at two metres means the animal is fighting the
        // point; a knife at eighteen centimetres means it is already on you.
        //
        // REACH WAS A BONUS TO THE BLOW IN THE FIRST CUT OF THIS, AND THAT WAS WRONG. Added to the contest
        // it inflated every melee weapon at once, and the suite said so: BronzeAxeIntegrationTest runs 120
        // fights with a copper axe and 120 with a bronze one and compares the kills, and with a flat bonus
        // on top BOTH won all 120 -- the battery stopped measuring the edge at all. Damage is the edge
        // tier's job and #968 says as much ("damage is already there and already data"); what length
        // actually buys you is not being reached, which is a defensive fact and lives here. Moving it back
        // also leaves the kill arithmetic identical to what it was before this branch, which is why no test
        // of the metal ladder needed touching.
        int standoff = Math.min(5, body.reach() / 45);
        int blunted = body.protection() + guard + standoff;
        if (blunted > 0) severity = Math.max(1, severity - blunted);
        // AND WHERE IT REACHED (#37), read from the catalogue's own size tier rather than invented — the same
        // move base_resistance already made for how badly it hurts.
        physiology.applyInjury(chronicle,severity,action,at,"WILDLIFE_CONTACT",
            ChroniclePhysiologyService.whereAnAnimalReaches(sizeTierOf(candidate.species()), false));
        // A venomous ordinary animal — the common adder among wildlife (#V174) — does more than wound: its bite
        // carries venom that works inward after the snake is gone. This is the ordinary-wildlife counterpart of a
        // monster's VENOM_WOUND, so a real viper envenoms the way the giant hornet's sting does — a sick, spreading
        // illness on top of the bite. Armour blunts the wound but not the venom, which reaches through any scratch it
        // opens. Only an actual strike reaches here (a fled or killed animal never does), so only a real bite envenoms.
        if (isVenomousSpecies(candidate.species())) {
            physiology.applyIllness(chronicle, 10, action, at, "VENOMOUS_BITE");
            if (monsterMark == null) monsterMark = "The bite itself is almost nothing — two small marks, quickly made. Then it is not nothing: a cold heat spreads out from them, climbing where no blow ever reached.";
        }
        jdbc.update("UPDATE wildlife_population SET behavior_state='FLEEING' WHERE id=?",candidate.populationId());
        String mark = monsterMark != null ? monsterMark
            : severity >= 70
            ? "The " + display(candidate.species()) + " closes with its whole weight, and for a moment there is only force and tearing before it wheels away into the trees."
            : severity >= 35
            ? "The " + display(candidate.species()) + " drives into you hard, raking deep before it breaks off through the cover."
            // AND THE WORDS READ THE ANIMAL, not only the number. This one sentence was said of a HUGE ox and
            // of a bank vole alike, because the three bands are keyed on severity and severity knew nothing
            // about size. A small animal that gets a part of you and a large one that simply leans through you
            // are not the same event, whatever the wound measures. Thresholds from the registry's own spread:
            // TINY averages 7 (2-20) and HUGE averages 101 (80-150), so 20 and 80 are the two edges.
            : candidate.baseResistance() != null && candidate.baseResistance() <= 20
            ? "The " + display(candidate.species()) + " twists where you hold it and gets a part of you before it is gone. Little enough to look at, and it bleeds anyway."
            : candidate.baseResistance() != null && candidate.baseResistance() >= 80
            ? "The " + display(candidate.species()) + " walks through where you were standing. Nothing about it is quick; all of it is weight, and the ground arrives before you can set yourself against it."
            : "The " + display(candidate.species()) + " moves with sudden force. The encounter leaves its mark before the forest takes it back.";
        return new EncounterResult("PARTIAL", mark);
    }

    @Transactional
    public HarvestResult harvest(UUID chronicle, UUID chunk, UUID action, Instant at) {
        Carcass carcass=jdbc.query("SELECT wc.object_id,wc.species_key,wc.remaining_meat_units,wc.hide_available FROM wildlife_carcass wc JOIN world_object w ON w.id=wc.object_id WHERE w.current_location_id=? AND w.lifecycle_state='ACTIVE' ORDER BY wc.died_at LIMIT 1 FOR UPDATE",rs->rs.next()?new Carcass(rs.getObject(1,UUID.class),rs.getString(2),rs.getInt(3),rs.getBoolean(4)):null,chunk);
        if(carcass==null)return new HarvestResult("FAILED", nothingToButcherHere(chronicle, chunk, at));
        // What a creature is decides what its body is (#110). A PEOPLE or SOVEREIGN being's remains are protected by
        // its cognition profile: not meat, not a hide, not a drop table. Nothing is taken and the body is left as it lies,
        // which is itself a thing the world will remember once #114 gives the living a memory of it.
        if (Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM cognition_profile WHERE species_key=? AND remains_protected)", Boolean.class, carcass.species())))
            return new HarvestResult("FAILED", "You kneel over the body and your hands stop. This was someone: there is a face, and work in the hands, and nothing here is yours to take.");
        boolean toxicFlesh=false;
        if(carcass.meat()>0) {
            // A toxic species (fire salamander, toad, newt — #V173) is stripped but its flesh is left: it is poison,
            // no food for anyone. The carcass still depletes — the meat is worked off, just discarded, not carried.
            if(isToxicSpecies(carcass.species())) { toxicFlesh=true; }
            else { UUID meat=items.createCarriedItem(chronicle,"raw_game_meat","Raw game meat",at,"HARVESTED_FROM_CARCASS"); food.registerRaw(meat,at); }
            jdbc.update("UPDATE wildlife_carcass SET remaining_meat_units=remaining_meat_units-1 WHERE object_id=?",carcass.id());
        }
        // The meat is off; what remains is the species' own yield — a wolf's pelt and
        // fangs, a deer's antler and sinew — drawn from wildlife_drop (V42). The legacy
        // generic hide stands in for species not yet catalogued.
        else if(carcass.hide()) { int taken=takeSpeciesDrops(chronicle,carcass.species(),at); if(taken==0) items.createCarriedItem(chronicle,"animal_hide","Animal hide",at,"HARVESTED_FROM_CARCASS"); jdbc.update("UPDATE wildlife_carcass SET hide_available=false WHERE object_id=?",carcass.id()); }
        else return new HarvestResult("FAILED","The remains offer nothing more that you can carry away.");
        Integer remaining=jdbc.queryForObject("SELECT remaining_meat_units FROM wildlife_carcass WHERE object_id=?",Integer.class,carcass.id()); Boolean hide=jdbc.queryForObject("SELECT hide_available FROM wildlife_carcass WHERE object_id=?",Boolean.class,carcass.id());
        if((remaining==null||remaining==0) && Boolean.FALSE.equals(hide)) { Timestamp ts=Timestamp.from(at); jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED',destroyed_at=?,destroyed_location_id=current_location_id,destroyed_cause='CARCASS_EXHAUSTED',current_location_id=NULL WHERE id=?",ts,carcass.id()); jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'CARCASS_EXHAUSTED','{}'::jsonb)",carcass.id(),ts); }
        return new HarvestResult("SUCCEEDED", toxicFlesh
            ? "You work over the " + display(carcass.species()) + ", but you know its flesh for what it is — toxic, no food for anyone — and leave it. You carry nothing edible away."
            : "You work carefully over the remains and take what you can carry.");
    }
    /** Whether a species' flesh is toxic to eat (#V173) — the fauna counterpart of a poisonous plant. */
    private boolean isToxicSpecies(String speciesKey) {
        return Boolean.TRUE.equals(jdbc.query("SELECT toxic FROM wildlife_species WHERE species_key=?",
            rs -> rs.next() ? rs.getBoolean(1) : Boolean.FALSE, speciesKey));
    }
    /** Whether a species' bite or sting is venomous (#V174) — envenoms the loser of a confront, distinct from toxic flesh. */
    private boolean isVenomousSpecies(String speciesKey) {
        return Boolean.TRUE.equals(jdbc.query("SELECT venomous FROM wildlife_species WHERE species_key=?",
            rs -> rs.next() ? rs.getBoolean(1) : Boolean.FALSE, speciesKey));
    }
    /**
     * The world's turn. A chronicle busy with a task in ground where something is
     * actively hunting may be reached before they ever choose to look up. This runs
     * after ordinary actions (travel, gathering) — it is the reason not looking
     * around is dangerous, and it never announces itself beforehand.
     *
     * @return a witness line if something happened, or null if the ground stayed quiet.
     */
    @Transactional
    public String passiveEncounter(UUID chronicle, UUID chunk, UUID action, Instant at, String attention) {
        return passiveEncounter(chronicle, chunk, action, at, attention, false, false);
    }

    /**
     * As above, but told whether the Chronicle is actively breaking contact this turn (#126 escape). A
     * deliberate disengage is the difference between usually getting clear and being run down: fleeing puts
     * ground between them, and going to ground breaks the predator's line entirely. It is never certain — the
     * roll still stands — so a bad break can still be caught, but escape is now a real, mechanical choice
     * rather than narration over an unchanged ambush chance.
     */
    @Transactional
    public String passiveEncounter(UUID chronicle, UUID chunk, UUID action, Instant at, String attention, boolean breakingContact, boolean concealed) {
        Threat threat = jdbc.query(
            "SELECT wp.id,wp.species_key,wp.behavior_state,ws.base_resistance,ws.ambush_hunter,ws.size_tier " +
            "FROM wildlife_population wp JOIN ecology_site es ON es.id=wp.site_id " +
            "LEFT JOIN wildlife_species ws ON ws.species_key=wp.species_key " +
            "WHERE es.chunk_id=? AND wp.population_count>0 AND wildlife_abroad(wp.species_key) AND wp.ecological_role IN ('CARNIVORE','OMNIVORE') " +
            "AND wp.behavior_state IN ('HUNTING','PACK_HUNT','STALKING','TERRITORIAL','ALERT') " +
            "ORDER BY CASE wp.behavior_state WHEN 'PACK_HUNT' THEN 0 WHEN 'HUNTING' THEN 1 WHEN 'STALKING' THEN 2 ELSE 3 END LIMIT 1",
            rs -> rs.next() ? new Threat(rs.getObject(1,UUID.class), rs.getString(2), rs.getString(3), (Integer)rs.getObject(4), rs.getBoolean(5), rs.getString(6)) : null, chunk);
        boolean pursued = false;
        if (threat == null) {
            // Pursuit (#210) — a monster roused to its utmost (PACK_HUNT) at its lair follows the intruder onto the
            // next ground rather than letting them walk away. A Chronicle who heavily provokes a lair and then
            // steps to a neighbouring chunk is still hunted — from a chunk away, with a beat to react (a capped
            // chance below), and every defensive lever still applies.
            threat = jdbc.query(
                "SELECT wp.id,wp.species_key,wp.behavior_state,ws.base_resistance,ws.ambush_hunter,ws.size_tier " +
                "FROM wildlife_population wp JOIN ecology_site es ON es.id=wp.site_id JOIN world_chunk ec ON ec.id=es.chunk_id " +
                "JOIN world_chunk here ON here.id=? LEFT JOIN wildlife_species ws ON ws.species_key=wp.species_key " +
                "WHERE es.site_category='MONSTER' AND wp.behavior_state='PACK_HUNT' AND wp.population_count>0 " +
                "AND ec.world_id=here.world_id AND abs(ec.grid_x-here.grid_x)+abs(ec.grid_y-here.grid_y)=1 LIMIT 1",
                rs -> rs.next() ? new Threat(rs.getObject(1,UUID.class), rs.getString(2), rs.getString(3), (Integer)rs.getObject(4), rs.getBoolean(5), rs.getString(6)) : null, chunk);
            pursued = (threat != null);
        }
        if (threat == null) return null;

        // How likely it is to reach the chronicle. A pack that is coordinating is the
        // worst case; a merely alert animal is the least. A chronicle who is paying
        // attention sees it coming and it does not close; one heads-down does not.
        int chance = switch (threat.behavior()) { case "PACK_HUNT" -> 35; case "HUNTING" -> 25; case "STALKING" -> 20; case "TERRITORIAL" -> 15; default -> 8; };
        if (threat.ambushHunter()) chance += 10;
        if (pursued) chance -= 13; // it is closing from the next ground, not already upon you — a beat to react.
        if ("HIGH".equals(attention)) chance -= 12;
        else if ("MODERATE".equals(attention)) chance -= 5;
        // Actively breaking contact this turn robs the hunt of its close: going to ground breaks the
        // predator's line of sight outright, a run puts distance in the way. This is what makes flee/hide a
        // real escape rather than words — but it is a reduction, not immunity; a bad break is still caught.
        if (concealed) chance -= 30;
        else if (breakingContact) chance -= 18;
        // Concealment gear (#93): a camouflage cloak or a set hide screen breaks the outline; a scent-mask bundle
        // hides the smell that a nose-led predator follows. Each lowers the odds of being caught in an ambush,
        // stacking with actively going to ground — carried/worn, so they help even when not deliberately hiding.
        chance -= unseenBonus(chronicle);
        // A whistle blown on the move defeats an ambush from the opposite direction to everything else here (#75).
        // A cloak and a scent mask work by hiding you; a whistle works by announcing you, and an ambush needs
        // surprise. Nothing stalks what already knows it is coming — it is the same reason people walking in bear
        // country wear a bell. The catalogue calls it "a whistle" and nothing read it at all.
        //
        // Weighted like the scent mask rather than the cloak, because announcing yourself is a weaker defence
        // than being unseen, and both are pure benefits here — the same shape those two already have.
        //
        // The realistic counterpart, that the same noise empties the ground ahead of you and so costs you the
        // hunt, is NOT implemented and is deliberately not claimed. quarryOnThisGround does not take the
        // Chronicle, so it cannot ask what they are carrying without changing its signature and every caller,
        // and a downside half-built would be worse than one honestly absent.
        if (items.hasAtLeast(chronicle,"whistle",1)) chance -= 8;
        // A camp alarm (#126) — a trip-line strung with anything that clatters — robs an ambush of its surprise:
        // nothing crosses the perimeter unheard, so even a heads-down Chronicle is not caught wholly unaware.
        boolean alarmed = Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id WHERE w.current_location_id=? AND cp.project_kind='CAMP_ALARM' AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE')", Boolean.class, chunk));
        if (alarmed) chance -= 15;
        // A perimeter fence (#127) is a barrier, not a warning: a predator must breach it to reach the camp, and
        // many turn aside rather than try. A woven wattle wall stands stronger than a piled brush one. This is
        // the barrier layer of the defence catalogue, layered with the alarm (warning) and escape (flight), not
        // folded into them.
        //
        // Which structures those are, and what each is worth, is data (V293). This scored two literals while
        // V281 had already made `is_barrier` the thing the NIGHT raid on a herd reads — so a dry stone wall, an
        // earth berm, a split-rail fence and the animal houses turned a wolf aside at midnight and were invisible
        // at noon. That was never a rule anyone chose; it was two lists written at different times. Both now ask
        // the same catalogue: the raid asks whether a thing is a barrier, this asks how much of one. The strongest
        // single barrier counts, not the sum — a camp is only as closed as its stoutest ring.
        // AND IT IS ONLY WORTH WHAT IT STILL STANDS AT (#108). This took MAX(barrier_strength) of anything with
        // integrity_percent > 0, so a fence rotted to one percent turned a predator aside exactly as far as a
        // new one. The camp stocktake was already telling the player that thing was "coming apart" while it
        // went on working perfectly — the world said one thing and did another.
        //
        // Scaled by what is left of it, so letting a fence go costs something and mending it buys something
        // back. The strongest single barrier still counts rather than the sum: a camp is only as closed as its
        // stoutest ring, and a stout ring half fallen is half a ring.
        Integer fence = jdbc.queryForObject(
            "SELECT MAX(FLOOR(ck.barrier_strength * cp.integrity_percent / 100.0))::int FROM construction_project cp " +
            "JOIN world_object w ON w.id=cp.object_id " +
            "JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "WHERE w.current_location_id=? AND ck.barrier_strength > 0 AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE'",
            Integer.class, chunk);
        if (fence != null) chance -= fence;
        // A fire-brand to hand (#126) — a resin torch or a firebrand the Chronicle can raise and wave — reads to
        // a predator
        // as the fire it fears: it presses a rush far less readily against someone carrying flame. Weaker than
        // a whole camp's fire (which the ecology's fire-fear cascade already answers), but real, and carried.
        boolean hasBrand = Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM world_object w JOIN item_instance i ON i.object_id=w.id WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND i.item_key IN ('resin_torch','firebrand'))", Boolean.class, chronicle));
        if (hasBrand) chance -= 12;
        // A fresh kill carried on the body (#123/#127) is blood and scent on the wind — it draws a hungry predator
        // in where it might otherwise have passed. Cook, store, or cache the meat and the draw is gone; carry a raw
        // carcass through predator ground and you are the bait. A built camp store on this ground (#207 heritage
        // STORAGE_AREA) is a larder to set the kill down in — home ground with a store is somewhere a carcass can
        // be brought back to without turning it into an ambush, so the draw does not follow you there.
        boolean freshKill = Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM world_object w JOIN item_instance i ON i.object_id=w.id WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' AND i.item_key IN (SELECT item_key FROM carcass_scent))", Boolean.class, chronicle));
        // Unless the trail behind you has been brushed out (#37, V393). A hunter carrying a carcass home is the
        // bait, and until now there was nothing to be done about it OUT in the country -- cooking, storing and
        // caching all need a camp, and the risk is on the walk back. Covering the trail takes most of the draw
        // off for a few hours; it never takes it all, because blood carries and a predator that has the scent
        // does not need the footprints.
        if (freshKill && !hasStorageArea(chunk)) chance += trailRecentlyHidden(chronicle, at) ? 3 : 10;
        // A camp choked with refuse (#218) carries the scent of rot on the wind and draws hungry animals in the
        // way a fresh kill does — scavengers and opportunists both, come to see what a filthy ground offers. A
        // latrine/refuse pit that keeps the camp clean takes the draw away with the filth (it drains the refuse in
        // the world tick). Zero on a clean ground, or one with no refuse row at all.
        Integer refuse = jdbc.queryForObject("SELECT COALESCE((SELECT refuse_level FROM chunk_refuse WHERE chunk_id=?),0)", Integer.class, chunk);
        if (refuse != null && refuse >= 50) chance += 8;
        if (Math.floorMod(action.hashCode() >>> 8, 100) >= Math.max(0, chance)) return null;

        int resistance = threat.baseResistance() != null ? threat.baseResistance() : 50;
        int severity = Math.max(4, resistance / 4 + (threat.ambushHunter() ? 8 : 0));
        physiology.applyInjury(chronicle, severity, action, at, "PASSIVE_WILDLIFE_ATTACK",
            ChroniclePhysiologyService.whereAnAnimalReaches(sizeTierOf(threat.species()), false));
        record(chronicle, threat.populationId(), chunk, "PASSIVE_ATTACK", at, action);
        jdbc.update("UPDATE wildlife_population SET behavior_state='ALERT' WHERE id=?", threat.populationId());
        String witness = threat.ambushHunter()
            ? "It is on you before there is anything to see — weight and teeth out of the cover, and the ground coming up to meet you."
            : "The " + display(threat.species()) + " does not wait to be found. It closes while your hands are busy, and the work you were doing is over.";
        // A venomous animal (#V174) envenoms however the bite lands — the ambush strike is no exception. This is the
        // passive-attack counterpart of the venom applied on a losing confront: an adder that reaches a heads-down
        // Chronicle leaves the same climbing sickness, not a plain scratch. Kept in step with confront so the venom
        // is a property of the animal, not of which code path met it.
        if (isVenomousSpecies(threat.species())) {
            physiology.applyIllness(chronicle, 10, action, at, "VENOMOUS_BITE");
            witness += " And the wound it leaves is small and wrong — a cold heat is already spreading out from it, climbing where no strike reached.";
        }
        return witness;
    }

    /** Whether a completed, standing resource store keeps this ground — the larder that ends the fresh-kill draw. */
    private boolean hasStorageArea(UUID chunk) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND cp.project_kind='STORAGE_AREA' AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE')",
            Boolean.class, chunk));
    }

    /**
     * Read the ground for what has passed over it. Tracking finds sign, not animals:
     * prints, scat, feathers, den marks. What the chronicle can read from them scales
     * with how carefully they looked and how practiced they are.
     */
    @Transactional
    public EncounterResult track(UUID chronicle, UUID chunk, UUID action, Instant at, String attention, double familiarity) {
        java.util.List<java.util.Map<String,Object>> sign = new java.util.ArrayList<>(jdbc.queryForList(
            "SELECT wp.id AS population_id, wp.species_key, wp.behavior_state, g.sign_kind, g.readable_hours " +
            "FROM wildlife_population wp JOIN ecology_site es ON es.id=wp.site_id " +
            "JOIN wildlife_sign g ON g.species_key=wp.species_key " +
            "WHERE es.chunk_id=? AND wp.population_count>0 AND wildlife_abroad(wp.species_key) ORDER BY g.readable_hours DESC", chunk));
        boolean residentHere = !sign.isEmpty();
        // Ambient sign (#37/#74). The query above reads only the seeded herds at wildlife markers — a dozen or so
        // populations across the whole map — so every other creature in the registry was untrackable everywhere,
        // however plainly it lives on this ground. That is the complaint in #37 exactly: "wildlife are not even
        // traceable on the actions we currently have. We have hunt action but that won't work if we can't
        // monitor, track, analyze, and survey." Looking was fixed by the ambient cast; reading the ground was not.
        //
        // A creature the registry says belongs to this biome leaves sign on it. A resident population still wins
        // outright: where a herd is actually seeded, that herd is what the ground says, and reading it must not
        // turn up a passing squirrel instead — a real herd marks ground far more than anything drifting through.
        // Ambient sign is therefore only consulted where nothing is seeded, which is nearly the whole map.
        // Monsters are left out on purpose: their sign is handled where the hint rule is enforced, and tracking is
        // not a way around it. Ambient sign records no wildlife event, because there is no population it belongs
        // to; the action's own history row carries what was read.
        String biome = jdbc.query("SELECT biome FROM world_chunk WHERE id=?", rs -> rs.next() ? rs.getString(1) : null, chunk);
        if (!residentHere && biome != null) {
            sign.addAll(jdbc.queryForList(
                "SELECT NULL::uuid AS population_id, ws.species_key, NULL AS behavior_state, g.sign_kind, g.readable_hours " +
                "FROM wildlife_species ws JOIN wildlife_sign g ON g.species_key=ws.species_key " +
                "WHERE ws.kingdom_class <> 'MONSTRUM' AND ws.movement_class <> 'AQUATIC' AND ws.biome_affinity ILIKE ? AND wildlife_abroad(ws.species_key) " +
                "  AND NOT EXISTS (SELECT 1 FROM wildlife_population wp JOIN ecology_site es ON es.id=wp.site_id " +
                "                  WHERE es.chunk_id=? AND wp.species_key=ws.species_key AND wp.population_count>0) " +
                "ORDER BY md5(ws.species_key || ?::text) LIMIT 6", "%" + biome + "%", chunk, chunk.toString()));
        }
        if (sign.isEmpty()) return new EncounterResult("FAILED","You go over the ground carefully, but it holds nothing that anything has left behind.");
        java.util.Map<String,Object> found = sign.get(Math.floorMod(action.hashCode(), sign.size()));
        String species = (String) found.get("species_key");
        String kind = (String) found.get("sign_kind");
        UUID population = (UUID) found.get("population_id");
        if (population != null) record(chronicle, population, chunk, "TRACKED", at, action);

        String what = switch (kind) {
            case "PRINTS" -> "a line of prints pressed into the softer ground";
            case "SCAT" -> "droppings, not old";
            case "FEATHERS" -> "feathers caught in the low growth";
            case "DISTURBED_GROUND" -> "ground turned over and rooted through";
            case "CARCASS_SCRAPS" -> "scraps and bone fragments pulled away from something larger";
            case "DEN_MARKS" -> "a worn track running to a gap under the roots";
            case "TERRITORIAL_SCRATCH" -> "deep scoring in the bark, higher than your shoulder";
            case "FEEDING_SIGN" -> "cones stripped to the core and husks gnawed open, where something small had been feeding";
            case "GRASS_RUNWAY" -> "a runway of bent, broken grass worn low through the sward";
            case "BURROW" -> "a fresh burrow mouth, loose spoil fanned out below it";
            default -> "sign";
        };
        StringBuilder s = new StringBuilder("You find ").append(what).append(". ");
        // A careful, practiced reading gets the animal and what it was doing. A
        // glance gets only that something was here.
        boolean reads = "HIGH".equals(attention) || familiarity > 0.15;
        if (reads) {
            s.append(com.devosphere.draugr.narration.Words.startingSentence(display(species))).append(", by the look of it");
            String behavior = (String) found.get("behavior_state");
            String doing = switch (behavior == null ? "" : behavior) {
                case "HUNTING", "PACK_HUNT", "STALKING" -> ", and moving with purpose";
                case "FEEDING", "FORAGING" -> ", and in no hurry";
                case "FLEEING" -> ", and going fast";
                case "TERRITORIAL" -> ", and not far off";
                default -> "";
            };
            s.append(doing).append(".");
        } else {
            s.append("Something was here. What it was, and how long ago, you cannot say.");
        }
        return new EncounterResult("SUCCEEDED", s.toString());
    }

    /**
     * Scan the boundary of the current ground toward each cardinal direction for the sign of a predator in the
     * next chunk — a scent riding the wind, boundary trees scored deep, prey gone silent — so a Chronicle can
     * choose a route away from danger before walking into it (#128/#123: the world gives grounded evidence
     * before forced contact, and at least one route leads away from hostile territory). It reads only what a
     * careful scan of the immediate surroundings would give: one tile out, directional, never a map, never a
     * count. A carnivore population next door is the danger; its behaviour sets how pressing the warning reads.
     *
     * <p>A raised lookout (#127) at this ground lifts the eye above the near treeline: from it the read is always
     * clear (no glance-versus-practised gap) and reaches a second chunk out along each way, so danger two tiles
     * off is seen while there is still room to plan around it.
     */
    @Transactional(readOnly = true)
    public EncounterResult scoutBoundary(UUID chronicle, UUID chunk, String attention, double familiarity) {
        java.util.Map<String,Object> here = jdbc.queryForMap("SELECT world_id, grid_x, grid_y FROM world_chunk WHERE id=?", chunk);
        UUID world = (UUID) here.get("world_id"); int gx = (int) here.get("grid_x"); int gy = (int) here.get("grid_y");
        boolean hasLookout = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND cp.project_kind='LOOKOUT' AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE')",
            Boolean.class, chunk));
        // North, east, south, west — the four ways a Chronicle could step off this ground.
        int[][] offs = {{0,-1},{1,0},{0,1},{-1,0}};
        String[] names = {"to the north","to the east","to the south","to the west"};
        boolean reads = hasLookout || "HIGH".equals(attention) || familiarity > 0.15;
        java.util.List<String> danger = new java.util.ArrayList<>();
        java.util.List<String> far = new java.util.ArrayList<>();
        java.util.List<String> clearWays = new java.util.ArrayList<>();
        for (int i = 0; i < offs.length; i++) {
            int nx = gx + offs[i][0], ny = gy + offs[i][1];
            if (!chunkAt(world, nx, ny)) continue; // the edge of the world — no ground that way to read
            boolean nearClear;
            java.util.Map<String,Object> pred = threatAt(world, nx, ny);
            if (pred == null) {
                nearClear = true;
            } else {
                nearClear = false;
                boolean monster = Boolean.TRUE.equals(pred.get("monster"));
                String sign = threatSign(chunk, nx, ny, monster);
                danger.add(reads
                    ? names[i] + ", " + sign + " — " + (monster ? "the lair of a " : "a ") + display((String) pred.get("species")) + urgencyOf((String) pred.get("behavior"))
                    : names[i] + ", " + sign + " — " + (monster ? "something keeps a lair that way" : "something large keeps that ground"));
            }
            // From a lookout the eye reaches a second chunk out along the same line — whether or not the near
            // ground carried danger, so a far threat is seen even when the way immediately ahead reads clear.
            boolean farThreat = false;
            if (hasLookout) {
                java.util.Map<String,Object> beyond = threatAt(world, gx + offs[i][0] * 2, gy + offs[i][1] * 2);
                if (beyond != null) { farThreat = true; boolean m = Boolean.TRUE.equals(beyond.get("monster"));
                    far.add("further " + names[i] + ", " + (m ? "the lair of a " : "a ") + display((String) beyond.get("species")) + urgencyOf((String) beyond.get("behavior"))); }
            }
            if (nearClear && !farThreat) clearWays.add(names[i]);
        }
        StringBuilder s = new StringBuilder();
        if (danger.isEmpty() && far.isEmpty()) {
            s.append(hasLookout
                ? "From the lookout you read the ground on every side, near and far — no scent on the wind, no scoring on the trees, no silence where there should be birdsong. The ways off look clear."
                : "You read the boundary on every side — no scent on the wind, no scoring on the trees, no silence where there should be birdsong. The ways off this ground look clear.");
        } else {
            s.append(hasLookout ? "From the lookout you read the ground far and near. " : "You read the boundary. ");
            for (String d : danger) s.append(Character.toUpperCase(d.charAt(0))).append(d.substring(1)).append(". ");
            for (String d : far) s.append(Character.toUpperCase(d.charAt(0))).append(d.substring(1)).append(". ");
            if (!clearWays.isEmpty()) s.append("The ground ").append(String.join(" and ", clearWays)).append(" reads clear.");
            else s.append("No way off reads clear.");
        }
        return new EncounterResult("SUCCEEDED", s.toString());
    }

    /** True when a chunk exists at these grid coordinates in the world. */
    private boolean chunkAt(UUID world, int x, int y) {
        return Boolean.TRUE.equals(jdbc.query("SELECT 1 FROM world_chunk WHERE world_id=? AND grid_x=? AND grid_y=?",
            java.sql.ResultSet::next, world, x, y));
    }

    /** The most pressing threat at a chunk — a hunting carnivore or a monster's lair (a MONSTER-category site,
     *  whatever its ecological role): species + behaviour + whether it is a lair. Null if the ground is clear.
     *  Lairs are reported ahead of ordinary predators; #123 names goblin caves and monster lairs among the
     *  dangers a Chronicle must be able to sense before forced contact. */
    private java.util.Map<String,Object> threatAt(UUID world, int x, int y) {
        return jdbc.query(
            "SELECT wp.species_key, wp.behavior_state, (es.site_category='MONSTER') AS monster FROM world_chunk c " +
            "JOIN ecology_site es ON es.chunk_id=c.id JOIN wildlife_population wp ON wp.site_id=es.id " +
            "WHERE c.world_id=? AND c.grid_x=? AND c.grid_y=? AND (wp.ecological_role='CARNIVORE' OR es.site_category='MONSTER') AND wp.population_count>0 AND wildlife_abroad(wp.species_key) " +
            "ORDER BY (es.site_category='MONSTER') DESC, CASE wp.behavior_state WHEN 'HUNTING' THEN 0 WHEN 'PACK_HUNT' THEN 0 WHEN 'STALKING' THEN 1 " +
            "WHEN 'AGGRESSIVE' THEN 1 WHEN 'ALERT' THEN 2 WHEN 'TERRITORIAL' THEN 2 ELSE 3 END LIMIT 1",
            rs -> rs.next() ? java.util.Map.of("species", rs.getString(1), "behavior", rs.getString(2) == null ? "" : rs.getString(2), "monster", rs.getBoolean(3)) : null,
            world, x, y);
    }

    /** A grounded sensory sign of a threat read from the boundary — fouler and stiller for a monster's lair. */
    private static String threatSign(UUID chunk, int nx, int ny, boolean monster) {
        int r = Math.floorMod(chunk.hashCode() + nx * 31 + ny, 3);
        return monster
            ? switch (r) {
                case 0 -> "the ground is fouled and the air hangs wrong";
                case 1 -> "bones lie cracked and scattered, more than any beast leaves";
                default -> "nothing living moves or makes a sound";
            }
            : switch (r) {
                case 0 -> "a rank animal smell rides the wind";
                case 1 -> "the boundary trees are scored deep, higher than a man reaches";
                default -> "the small birds have fallen silent";
            };
    }

    /** How pressing a predator's presence reads, from its behaviour — appended to a scout's report. */
    private static String urgencyOf(String behavior) {
        return switch (behavior == null ? "" : behavior) {
            case "HUNTING", "PACK_HUNT" -> ", and it is hunting";
            case "STALKING", "AGGRESSIVE" -> ", and it is roused";
            case "TERRITORIAL", "ALERT" -> ", and it is not far off";
            default -> ", at its ease for now";
        };
    }

    /**
     * Record local habitat disturbance from a physical act (#207/#208): a fight or kill, a felled tree, work that
     * marks the ground. It raises the chunk's disturbance level (capped) and logs an immutable event of what
     * caused it. WildlifeSimulationService reads the level and the wildlife that live there grow wary and quit
     * the ground while it stays disturbed; the level decays over time, so a place left alone grows quiet again.
     * This is measurement + accrual only — the response and decay live in the ecology tick.
     */
    @Transactional
    public void recordDisturbance(UUID chunk, String sourceKind, int amount, Instant at) {
        if (chunk == null || amount <= 0) return;
        Timestamp ts = Timestamp.from(at);
        jdbc.update("INSERT INTO chunk_disturbance (chunk_id, disturbance_level, last_updated_at) VALUES (?, LEAST(100,?), ?) " +
            "ON CONFLICT (chunk_id) DO UPDATE SET disturbance_level = LEAST(100, chunk_disturbance.disturbance_level + ?), last_updated_at = ?",
            chunk, amount, ts, amount, ts);
        jdbc.update("INSERT INTO chunk_disturbance_event (id, chunk_id, source_kind, amount, occurred_at) VALUES (?,?,?,?,?)",
            UUID.randomUUID(), chunk, sourceKind, amount, ts);
    }

    /**
     * A disturbance that emanates and carries — a plume of woodsmoke, but also the crash of a felled tree or the
     * commotion of a fight — does not stop at the ground that made it: it reaches the neighbouring country too
     * (#208 noise / #219 hazard footprints; the propagation the point-source {@link #recordDisturbance} lacks). This
     * records the full disturbance at the source AND a lesser one — it thins with distance — at each orthogonally-
     * adjacent chunk of the same world, so the wildlife of the ring around a loud or smoky working grow wary too, not
     * only those standing over it. Bounded to the immediate neighbours (it reaches only the connected reachable
     * places) and logged as its own {@code <kind>_DRIFT} provenance at each, distinct from the source.
     */
    @Transactional
    public void recordEmissionDrift(UUID chunk, String sourceKind, int amount, Instant at) {
        if (chunk == null || amount <= 0) return;
        recordDisturbance(chunk, sourceKind, amount, at);
        int drift = amount / 2;
        if (drift <= 0) return;
        for (UUID neighbour : jdbc.queryForList(
            "SELECT n.id FROM world_chunk here JOIN world_chunk n ON n.world_id=here.world_id " +
            "AND abs(n.grid_x-here.grid_x)+abs(n.grid_y-here.grid_y)=1 WHERE here.id=?", UUID.class, chunk)) {
            recordDisturbance(neighbour, sourceKind + "_DRIFT", drift, at);
        }
    }

    /**
     * Record refuse left on this ground (#218): the waste of work done at a camp — butchery offal now, more sources
     * later — that piles up and, left unclean, breeds illness ({@link com.devosphere.draugr.chronicle.ChroniclePhysiologyService}
     * reads it) and later draws pests. A built latrine/refuse pit disposes of it, and it breaks down slowly on its
     * own (both in {@link WildlifeSimulationService}'s tick). Mirrors {@link #recordDisturbance}; a no-op with no
     * chunk or no amount, so a camp only grows foul when it is actually fouled.
     */
    /** Refuse one butchering leaves on the ground (#218). The heaviest single source there is. */
    public static final int BUTCHERY_REFUSE = 15;
    /** What relieving your bowels on the camp ground leaves behind (#77/#218) — a day of an ox's fouling. */
    public static final int RELIEF_REFUSE_BOWEL = 4;
    /** And what passing water leaves: a quarter of it, which is about what the difference smells like. */
    public static final int RELIEF_REFUSE_BLADDER = 1;
    /** What still reaches the ground where an offal pit takes the rest (#108, V331): the blood and the trimmings. */
    public static final int BUTCHERY_REFUSE_INTO_A_PIT = 3;

    /**
     * How much refuse butchering here leaves (#108, V331). Where a sound offal pit stands the guts and scraps go
     * straight into it and are covered, so the camp ground takes a fifth of it. A latrine is not this: it drains
     * refuse already on the ground over hours, and does not stop butchery fouling the camp in the first place.
     */
    /**
     * How much refuse relieving yourself here leaves (#77/#218), or 0 where something stands that takes it.
     *
     * <p><b>The ox's dung fouled the camp and the keeper's did not.</b> Butchering fouls the ground, kept
     * livestock foul the ground, a monster's lair fouls the ground — and a Chronicle relieving themselves on the
     * same chunk twice a day for a season left it as clean as the day they arrived. All the act ever did was
     * create a WASTE {@code world_object} at their feet, and nothing in this build has ever read one of those.
     *
     * <p>It is also what made the latrine's own purpose hard to see. A latrine halves the passive hygiene loss and
     * drains refuse at four an hour, but nothing a person did without one ever put refuse on the ground to drain.
     * Now the pit takes what is left in it, which is what a pit is for.
     *
     * <p>Asked of {@code construction_kind.takes_relief} rather than the string 'LATRINE', which had been written
     * out in three separate readers — the same drift {@code shelters_stock} had before V293 made it data.
     */
    @Transactional(readOnly = true)
    public int reliefRefuse(UUID chunk, boolean bowel) {
        int left = bowel ? RELIEF_REFUSE_BOWEL : RELIEF_REFUSE_BLADDER;
        if (chunk == null) return left;
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "WHERE w.current_location_id=? AND ck.takes_relief AND cp.state='COMPLETED' AND cp.integrity_percent>0 " +
            "  AND w.lifecycle_state='ACTIVE')", Boolean.class, chunk))
            ? 0 : left;
    }

    /** Whether something stands here that takes a person's own waste (#77) — the latrine, and whatever else the
     *  data later says does. Public so the act of relief can say which of the two things just happened. */
    @Transactional(readOnly = true)
    public boolean somethingTakesReliefAt(UUID chunk) {
        return chunk != null && Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "WHERE w.current_location_id=? AND ck.takes_relief AND cp.state='COMPLETED' AND cp.integrity_percent>0 " +
            "  AND w.lifecycle_state='ACTIVE')", Boolean.class, chunk));
    }

    /** How long brushing out a trail keeps a carcass quiet on the walk home — long enough to get it there. */
    private static final int TRAIL_STAYS_HIDDEN_HOURS = 4;

    /** The same figure, for the reading that tells a keeper how long their trail stays covered (#37). */
    public static int trailStaysHiddenHours() { return TRAIL_STAYS_HIDDEN_HOURS; }

    /** Whether this Chronicle covered their trail recently enough for it still to be covered (#37, V393). */
    @Transactional(readOnly = true)
    public boolean trailRecentlyHidden(UUID chronicle, Instant at) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM chronicle c WHERE c.id=? AND c.trail_hidden_at IS NOT NULL " +
            "  AND c.trail_hidden_at > ?::timestamptz - make_interval(hours => ?))",
            Boolean.class, chronicle, Timestamp.from(at), TRAIL_STAYS_HIDDEN_HOURS));
    }

    /**
     * Brush out the trail behind you (#37, V393). "cover my tracks" reached TRACK and READ tracks instead —
     * reporting success at finding prints, when the whole point of the act is to leave fewer.
     *
     * <p>It is work, and it is only worth doing where there is something to hide: on open water there is no
     * ground to work, and with nothing on you worth following the effort goes nowhere a predator cares about.
     * Both are said rather than silently allowed, because a Chronicle who spends half an hour on this deserves to
     * know whether it bought them anything.
     */
    @Transactional
    public String[] hideTrail(UUID chronicle, UUID chunk, Instant at) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, chunk);
        if ("OCEAN".equals(biome))
            return new String[]{"FAILED", "There is no ground here to work over — only water, which keeps nothing "
                + "and tells nothing."};
        jdbc.update("UPDATE chronicle SET trail_hidden_at=? WHERE id=?", Timestamp.from(at), chronicle);
        boolean carryingBlood = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM world_object w JOIN item_instance i ON i.object_id=w.id " +
            "JOIN item_definition d ON d.item_key=i.item_key WHERE w.current_owner_id=? AND w.lifecycle_state='ACTIVE' " +
            "  AND d.category='FOOD' AND EXISTS (SELECT 1 FROM food_preservation_state f " +
            "      WHERE f.object_id=w.id AND f.preparation_kind='RAW'))", Boolean.class, chronicle));
        return new String[]{"SUCCEEDED", carryingBlood
            ? "You work back along your own line, brushing the prints out with a bough and scattering the turned "
              + "leaf litter over itself, and take to the harder ground where you can. What you are carrying still "
              + "smells of what it was, but nothing will read your road off the ground now."
            : "You work back along your own line, brushing the prints out with a bough and scattering the turned "
              + "leaf litter over itself. The ground gives up less of where you went than it did — though with "
              + "nothing on you worth following, it is a habit rather than a need."};
    }

    @Transactional(readOnly = true)
    public int butcheryRefuse(UUID chunk) {
        if (chunk == null) return BUTCHERY_REFUSE;
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "WHERE w.current_location_id=? AND ck.takes_offal AND cp.state='COMPLETED' AND cp.integrity_percent>0 " +
            "  AND w.lifecycle_state='ACTIVE')", Boolean.class, chunk))
            ? BUTCHERY_REFUSE_INTO_A_PIT : BUTCHERY_REFUSE;
    }

    @Transactional
    public void recordRefuse(UUID chunk, int amount, Instant at) {
        if (chunk == null || amount <= 0) return;
        Timestamp ts = Timestamp.from(at);
        jdbc.update("INSERT INTO chunk_refuse (chunk_id, refuse_level, last_updated_at) VALUES (?, LEAST(100,?), ?) " +
            "ON CONFLICT (chunk_id) DO UPDATE SET refuse_level = LEAST(100, chunk_refuse.refuse_level + ?), last_updated_at = ?",
            chunk, amount, ts, amount, ts);
    }

    /**
     * Restore disturbed ground (#207/#213): the Chronicle's counter-play to the disturbance they cause. Clearing
     * the churned earth, scattering seed, setting things back toward order lowers the chunk's disturbance level
     * now, so the land grows quiet — and the wildlife return to it — sooner than time and decay alone would
     * bring. It is honest work with a real, logged effect; it does not conjure back what has already gone, only
     * speeds the recovery of the ground. Fails grounded on ground that is already quiet.
     */
    @Transactional
    public String[] restoreHabitat(UUID chunk, int amount, Instant at) {
        Integer level = jdbc.query("SELECT disturbance_level FROM chunk_disturbance WHERE chunk_id=?",
            rs -> rs.next() ? rs.getInt(1) : null, chunk);
        if (level == null || level <= 0)
            return new String[]{"FAILED", "The ground here is already quiet — churned by nothing, there is nothing to mend."};
        Timestamp ts = Timestamp.from(at);
        jdbc.update("UPDATE chunk_disturbance SET disturbance_level = GREATEST(0, disturbance_level - ?), last_updated_at = ? WHERE chunk_id=?",
            Math.max(1, amount), ts, chunk);
        jdbc.update("INSERT INTO chunk_disturbance_event (id, chunk_id, source_kind, amount, occurred_at) VALUES (?,?,?,?,?)",
            UUID.randomUUID(), chunk, "RESTORATION", Math.max(1, amount), ts);
        return new String[]{"SUCCEEDED", "You clear the worst of the churned ground, scatter seed, and set what was disturbed back toward order. Given a little quiet now, the wild will find its way back the sooner."};
    }

    /** A raided herd is left alone for a while afterwards — stock are thinned occasionally, not stripped. */
    private static final int RAID_REST_HOURS = 48;

    /**
     * Predators take unprotected stock (#108). Once an animal was tamed it was safe forever — nothing reduced a
     * bonded animal's population — so a goat left on open ground beside a wolf range was in no danger, and every
     * secure structure in the catalogue had nothing to be secure against.
     *
     * <p>Deliberately conservative, because this is the one mechanic here that takes something from a Chronicle. A
     * loss needs ALL of: a real carnivore population on the keeper's ground, darkness, no protection standing, and no
     * loss from that herd inside the rest window. A completed animal pen — or any build the catalogue calls a
     * shelter — prevents it outright, which is exactly why stock are penned at night. One animal at a time.
     *
     * @return the species taken, or null if nothing was lost.
     */
    /** The months a wild bird on this ground has eggs in the nest. Outside them a nest is an old cup of grass. */
    private static final java.util.Set<Integer> LAYING_MONTHS = java.util.Set.of(4, 5, 6);
    /** Days before a nest robbed of its clutch is worth looking at again — and before the birds breed again. */
    public static final int CLUTCH_COSTS_DAYS = 30;

    /**
     * Rob a wild nest (#122). The catalogue has had a bird egg since the beginning and exactly one way to get one:
     * kill the bird and find eggs among its drops, which is backwards. This is the non-lethal way, and it carries
     * the non-lethal rules the ticket asks for — season, method and consequence.
     *
     * <p>A clutch is this year's young. Taking it does not reduce the count of birds standing on the ground today;
     * it takes what would have been added, and the daily breeding pass skips this population for a month
     * ({@link com.devosphere.draugr.ecology.WildlifeSimulationService}). The adults are roused and stay that way.
     * Rob the same ground twice in a season and there is nothing there: a bird that has lost a clutch does not lay
     * again for the asking.
     */
    @Transactional
    public EncounterResult robNest(UUID chronicle, UUID chunk, Instant at, UUID action) {
        int month = at.atZone(java.time.ZoneOffset.UTC).getMonthValue();
        java.util.Map<String,Object> nesting = jdbc.query(
            "SELECT wp.id, wp.species_key, wp.population_count, wp.clutch_taken_at FROM wildlife_population wp " +
            "JOIN ecology_site es ON es.id = wp.site_id JOIN wildlife_species ws ON ws.species_key = wp.species_key " +
            "WHERE es.chunk_id = ? AND ws.kingdom_class = 'AVES' AND wp.population_count >= 2 " +
            "ORDER BY wp.clutch_taken_at NULLS FIRST, wp.population_count DESC LIMIT 1 FOR UPDATE OF wp",
            rs -> rs.next() ? java.util.Map.of("id", rs.getObject(1, UUID.class), "species", rs.getString(2),
                "count", rs.getInt(3), "taken", rs.getTimestamp(4) == null ? "" : rs.getTimestamp(4).toInstant().toString()) : null, chunk);
        if (nesting == null)
            return new EncounterResult("FAILED", "You go over the ground for nests and find nothing in it: old cups of grass from other years, and no bird that will own one.");
        if (!LAYING_MONTHS.contains(month))
            return new EncounterResult("FAILED", "The nests you find are cold and empty. Whatever was laid in them was laid in the spring and flew months ago.");
        String taken = (String) nesting.get("taken");
        if (!taken.isEmpty() && java.time.Duration.between(Instant.parse(taken), at).toDays() < CLUTCH_COSTS_DAYS)
            return new EncounterResult("FAILED", "The nest is the one you emptied. It has not been sat on since, and nothing has been laid in it.");

        int eggs = 2 + Math.floorMod(action.hashCode(), 3);
        for (int i = 0; i < eggs; i++) items.createCarriedItem(chronicle, "bird_egg", "Bird Egg", at, "TAKEN_FROM_A_NEST");
        jdbc.update("UPDATE wildlife_population SET clutch_taken_at=?, behavior_state='ALERT' WHERE id=?", Timestamp.from(at), nesting.get("id"));
        String bird = display((String) nesting.get("species"));
        return new EncounterResult("SUCCEEDED", "You find the nest low in the cover and lift " + eggs + " warm eggs out of it one at a time. "
            + "The " + bird + " goes up off the water behind you and keeps calling, and goes on calling after you have walked away. "
            + "There will be no young off this nest this year.");
    }

    @Transactional
    public String raidUnprotectedStock(UUID chronicle, Instant at, boolean dark) {
        if (!dark) return null;
        java.util.Map<String,Object> herd = jdbc.query(
            "SELECT wb.id, wp.id AS pop, wp.species_key FROM wildlife_bond wb " +
            "JOIN wildlife_population wp ON wp.id = wb.population_id " +
            "JOIN world_object cw ON cw.id = wb.chronicle_id " +
            "WHERE wb.chronicle_id=? AND wb.bond_stage='TAMED' AND wp.population_count > 0 " +
            "  AND (wb.last_raid_at IS NULL OR wb.last_raid_at <= ?) " +
            // a predator actually present on the keeper's ground, hunting rather than merely existing
            "  AND EXISTS (SELECT 1 FROM wildlife_population pp JOIN ecology_site pes ON pes.id=pp.site_id " +
            "              WHERE pes.chunk_id = cw.current_location_id AND pp.ecological_role='CARNIVORE' " +
            "                AND pp.population_count > 0 AND wildlife_abroad(pp.species_key) AND pp.behavior_state IN ('HUNTING','PACK_HUNT','ALERT','AGGRESSIVE')) " +
            // nothing standing that would keep them off
            // A WALL KEEPS A WOLF OFF WHAT IS BEHIND IT (#37/V450). This asked only whether something stood
            // on the ground, so a herd turned out to grass was as safe as one shut in the byre — the pen
            // protected animals that were not in it. An animal at pasture takes its chances; that is the
            // other half of the bargain the keeper makes when they turn it out to feed.
            "  AND (wb.at_pasture_since IS NOT NULL OR NOT EXISTS (SELECT 1 FROM construction_project cp JOIN world_object pw ON pw.id=cp.object_id " +
            "                  WHERE pw.current_location_id = cw.current_location_id AND cp.state='COMPLETED' " +
            // A THING COMING APART DOES NOT KEEP A WOLF OUT (#108). This asked only that the barrier still
            // stood at all, so a pen rotted to one percent gave the herd TOTAL immunity from a night raid —
            // the same as a new one — while the camp stocktake called it "coming apart" to the player's face.
            // #108 asks that escape risk and predation read the ACTUAL structure condition, and this is the
            // sharpest place it did not. The threshold is the one the game already speaks with, shared from
            // ConstructionService rather than written here a second time.
            "                    AND cp.integrity_percent >= " + com.devosphere.draugr.construction.ConstructionService.COMING_APART_BELOW +
            "                    AND pw.lifecycle_state='ACTIVE' " +
            // Something a wolf must get past: a fence, a wall, a gate, the pen itself — or a roofed shelter, since
            // an animal indoors is out of reach too. This asked for is_shelter, which is neither question (V281):
            // every ordinary fence a keeper builds is is_shelter=false and so protected nothing, while a bark door
            // lying on open ground is is_shelter=true and did.
            "                    AND EXISTS(SELECT 1 FROM construction_kind ck WHERE ck.project_kind=cp.project_kind AND (ck.is_barrier OR ck.encloses)))) " +
            "ORDER BY wb.last_raid_at NULLS FIRST LIMIT 1 FOR UPDATE OF wb",
            rs -> rs.next() ? java.util.Map.of("bond", rs.getObject(1, UUID.class), "pop", rs.getObject(2, UUID.class),
                    "species", rs.getString(3)) : null,
            chronicle, Timestamp.from(at.minus(java.time.Duration.ofHours(RAID_REST_HOURS))));
        if (herd == null) return null;

        jdbc.update("UPDATE wildlife_population SET population_count = GREATEST(0, population_count - 1) WHERE id=?", herd.get("pop"));
        jdbc.update("UPDATE wildlife_bond SET last_raid_at=? WHERE id=?", Timestamp.from(at), herd.get("bond"));
        return (String) herd.get("species");
    }

    /** A herd that has lost one to wandering is not scattered further for a while — loose stock drift, they do not vanish. */
    private static final int STRAY_REST_HOURS = 72;

    /**
     * Stock stray from ground that does not hold them (#108, V433). "Escape through a broken gate" had no mechanic:
     * a tamed herd stayed put forever whatever stood around it, so a pen kept stock in exactly as well as no pen,
     * and a pen rotted to nothing as well as a new one.
     *
     * <p>A night unwatched, with no barrier or enclosure on the keeper's ground that is sounder than <i>coming
     * apart</i> — the same line the night raid and the stocktake use — and one animal wanders off. Fowl are left
     * out: they go back to their roost at dusk. The last of a herd stays, since a lone tame beast follows its keeper.
     * At most once per herd in {@link #STRAY_REST_HOURS}.
     *
     * @return the species that lost an animal, or null if nothing strayed
     */
    @Transactional
    public String strayFromUnheldGround(UUID chronicle, Instant at, boolean dark) {
        if (!dark) return null;
        java.util.Map<String,Object> herd = jdbc.query(
            "SELECT wb.id, wp.id AS pop, wp.species_key FROM wildlife_bond wb " +
            "JOIN wildlife_population wp ON wp.id = wb.population_id " +
            "JOIN wildlife_species ws ON ws.species_key = wp.species_key " +
            "JOIN world_object cw ON cw.id = wb.chronicle_id " +
            "WHERE wb.chronicle_id=? AND wb.bond_stage='TAMED' AND wp.population_count > 1 " +
            "  AND ws.kingdom_class <> 'AVES' " +
            "  AND (wb.last_strayed_at IS NULL OR wb.last_strayed_at <= ?) " +
            "  AND NOT EXISTS (SELECT 1 FROM construction_project cp JOIN world_object pw ON pw.id=cp.object_id " +
            "                  WHERE pw.current_location_id = cw.current_location_id AND cp.state='COMPLETED' " +
            "                    AND cp.integrity_percent >= " + com.devosphere.draugr.construction.ConstructionService.COMING_APART_BELOW +
            "                    AND pw.lifecycle_state='ACTIVE' " +
            "                    AND EXISTS(SELECT 1 FROM construction_kind ck WHERE ck.project_kind=cp.project_kind AND (ck.is_barrier OR ck.encloses))) " +
            "ORDER BY wb.last_strayed_at NULLS FIRST LIMIT 1 FOR UPDATE OF wb",
            rs -> rs.next() ? java.util.Map.of("bond", rs.getObject(1, UUID.class), "pop", rs.getObject(2, UUID.class),
                    "species", rs.getString(3)) : null,
            chronicle, Timestamp.from(at.minus(java.time.Duration.ofHours(STRAY_REST_HOURS))));
        if (herd == null) return null;

        jdbc.update("UPDATE wildlife_population SET population_count = population_count - 1 WHERE id=? AND population_count > 1", herd.get("pop"));
        jdbc.update("UPDATE wildlife_bond SET last_strayed_at=? WHERE id=?", Timestamp.from(at), herd.get("bond"));
        // AND THE TRACKS LEAD SOMEWHERE. The narration says "only tracks going out across the ground", and a
        // decrement alone would make that a promise with nothing at the end of it — the animal would simply
        // cease to exist. This project's standing defect is a declared capability nothing delivers, and prose
        // that describes a trackable thing is exactly that in a new place.
        //
        // So the beast is put on neighbouring ground as a population of its own kind: it joins one of its
        // species if there is one next door, and otherwise becomes one. That is the same "acting features
        // materialise" rule the hunt and the taming already follow, and it means the existing TRACK can follow
        // the tracks and a keeper can go and get their goat back.
        strayOntoNeighbouringGround(chronicle, (String) herd.get("species"), at);
        return (String) herd.get("species");
    }

    /**
     * Put a strayed beast on the ground next door (#108).
     *
     * <p>It joins a population of its own species on an adjoining chunk if one is there, and otherwise one is
     * made for it with a single animal in it. Either way the animal still exists somewhere a keeper can track
     * it to, which is what the morning's prose about tracks going out promises.
     *
     * <p>No biome gate. A domestic beast that wandered off in the night went where it went; whether that ground
     * suits it in the long run is the ecology's own business, and the simulation already settles populations
     * against their capacity.
     */
    private void strayOntoNeighbouringGround(UUID chronicle, String species, Instant at) {
        UUID next = jdbc.query(
            "SELECT n.id FROM world_chunk n JOIN world_object cw ON cw.id=? " +
            "JOIN world_chunk here ON here.id = cw.current_location_id " +
            "WHERE n.world_id = here.world_id AND n.id <> here.id " +
            "  AND abs(n.grid_x - here.grid_x) <= 1 AND abs(n.grid_y - here.grid_y) <= 1 " +
            // Ground that already holds its own kind first, so a strayed goat joins the goats rather than
            // starting a second herd beside them.
            "ORDER BY EXISTS(SELECT 1 FROM ecology_site es JOIN wildlife_population wp ON wp.site_id=es.id " +
            "                WHERE es.chunk_id=n.id AND wp.species_key=?) DESC, n.grid_y, n.grid_x LIMIT 1",
            rs -> rs.next() ? rs.getObject(1, UUID.class) : null, chronicle, species);
        if (next == null) return;

        UUID joined = jdbc.query(
            "SELECT wp.id FROM wildlife_population wp JOIN ecology_site es ON es.id = wp.site_id " +
            "WHERE es.chunk_id=? AND wp.species_key=? LIMIT 1",
            rs -> rs.next() ? rs.getObject(1, UUID.class) : null, next, species);
        if (joined != null) {
            jdbc.update("UPDATE wildlife_population SET population_count = population_count + 1 WHERE id=?", joined);
            return;
        }

        UUID world = jdbc.queryForObject("SELECT world_id FROM world_chunk WHERE id=?", UUID.class, next);
        UUID siteId = UUID.randomUUID();
        java.util.Map<String,Object> kind = jdbc.query(
            "SELECT ecological_role, activity_cycle FROM wildlife_species WHERE species_key=? LIMIT 1",
            rs -> rs.next() ? java.util.Map.of("role", rs.getString(1), "cycle", rs.getString(2)) : null, species);
        if (kind == null) return;
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'ECOLOGY_SITE',?,?)",
            siteId, display(species) + " ground", next);
        jdbc.update("INSERT INTO ecology_site (id,world_id,chunk_id,site_category,site_kind,baseline_abundance) VALUES (?,?,?,'WILDLIFE',?,?)",
            siteId, world, next, display(species) + " ground", 400);
        jdbc.update("INSERT INTO wildlife_population (id,site_id,species_key,ecological_role,activity_cycle,population_count,carrying_capacity,behavior_state,last_simulated_at) " +
            "VALUES (?,?,?,?,?,1,6,'FORAGING',?)",
            UUID.randomUUID(), siteId, species, kind.get("role"), kind.get("cycle"), Timestamp.from(at));
    }

    /**
     * What a bad-tempered beast does to a keeper who works on it with nothing holding it still.
     *
     * <p>Public because {@code animal_restraint.eases_handling_by} is bounded against it — no carried restraint
     * may be as good as a milking stanchion, or the stanchion is a building nobody would raise — and a bound in
     * data against a constant in code is worth nothing unless something compares the two. That comparison is in
     * RestraintForADangerousBeastIntegrationTest, which needs to read this.
     */
    public static final int HANDLING_INJURY = 12;

    /**
     * Wear one restraint a step for having taken a struggling animal's weight: SOUND to WORN to BROKEN.
     *
     * <p>Takes the most worn sound one first, so a keeper carrying two hobbles finishes the first before
     * starting on the second rather than ruining both at once. A BROKEN restraint is left alone — it has already
     * stopped easing anything, which the lookup above enforces by ignoring it.
     */
    private void strainRestraint(UUID chronicle, String itemKey, Instant at) {
        UUID worn = jdbc.query(
            "SELECT w.id FROM world_object w JOIN item_instance i ON i.object_id = w.id " +
            "WHERE w.current_owner_id = ? AND w.lifecycle_state = 'ACTIVE' AND i.item_key = ? " +
            "  AND i.condition_state IN ('SOUND','WORN') " +
            "ORDER BY CASE i.condition_state WHEN 'WORN' THEN 0 ELSE 1 END LIMIT 1",
            rs -> rs.next() ? rs.getObject(1, UUID.class) : null, chronicle, itemKey);
        if (worn == null) return;
        String next = "WORN".equals(jdbc.queryForObject(
            "SELECT condition_state FROM item_instance WHERE object_id = ?", String.class, worn)) ? "BROKEN" : "WORN";
        jdbc.update("UPDATE item_instance SET condition_state = ? WHERE object_id = ?", next, worn);
        jdbc.update("INSERT INTO object_transition (object_id, occurred_at, transition_type, payload) " +
                    "VALUES (?, ?, 'STRAINED', jsonb_build_object('to', ?))", worn, Timestamp.from(at), next);
    }

    /** How many animals one person gets through in a single taking, however large the herd. */
    private static final int MOST_A_PERSON_CAN_WORK_THROUGH = 6;

    /**
     * Take the produce a tamed animal gives (#52/#79/#106). fowl_egg, goat_milk and wool_tuft each declared an
     * item_source of TAMED_YIELD, but nothing in the codebase produced them and TAMED_YIELD was handled nowhere — so
     * keeping animals yielded nothing renewable, and taming a goat or a flock of fowl was worth strictly less than
     * hunting them. This is what husbandry is for.
     *
     * <p><b>What gives what, and how often, is the catalogue's to say (V294).</b> This used to decide all three of
     * those things here — the item, the species list, and the interval — while {@code tamed_yield} sat holding
     * exactly that, consulted once at the moment of taming and never again. The consequences were nobody's
     * decision: a reindeer could not be milked though the catalogue had said since V45 that it gives milk; every
     * tamed bird laid eating-eggs daily because the clause was {@code kingdom_class = 'AVES'}, so a peregrine
     * falcon and a vulture were poultry; and two constants stood in for the whole interval column.
     *
     * <p>Each product now keeps <b>its own clock</b> in {@code tamed_production}, the table that was written at
     * taming time and then read by nothing. One {@code last_yield_at} on the bond meant milking a goat made it
     * unshearable and shearing it made it unmilkable — the same animal, one timer, two entirely different jobs.
     *
     * <p>The animal must be genuinely TAMED and of a species the catalogue says gives what is being asked for, and
     * that product must have rested since it was last taken. Milk and eggs are perishable and are registered as
     * such, so a full pail is not a permanent larder.
     */
    @Transactional
    public EncounterResult takeTamedYield(UUID chronicle, Instant at, String actionText) {
        String v = actionText == null ? "" : actionText.toLowerCase(java.util.Locale.ROOT);
        // The phrase maps to a KIND. Which species answer that kind, as what, and how often, is data.
        final String wanted =
            v.contains("milk") ? "MILK"
          : (v.contains("shear") || v.contains("fleece") || v.contains("wool")) ? "WOOL"
          : "EGG";

        // Milk has to go into something (#52 milking_pail). Eggs travel in cupped hands and a fleece under the arm,
        // but milk drawn with nothing to catch it is milk on the ground.
        if ("MILK".equals(wanted) && !items.hasWaterVessel(chronicle))
            return new EncounterResult("FAILED", "You have nothing to milk into, and what you draw would go straight onto the ground.");

        // The best animal to go to is the one whose product has rested longest — never taken at all, first of all.
        // The clock is per product, so this joins tamed_production on the bond AND the item.
        java.util.Map<String,Object> ready = jdbc.query(
            "SELECT wb.id, wp.species_key, ty.item_key, ty.interval_hours, tp.last_yielded_at, d.display_name, " +
            "       wp.population_count, in_season(ty.available_months), wb.coat_condition, " +
            "       wb.draft_hunger, wb.draft_thirst, ws.needs_open_water " +
            "FROM wildlife_bond wb " +
            "JOIN wildlife_population wp ON wp.id = wb.population_id " +
            "JOIN wildlife_species ws ON ws.species_key = wp.species_key " +
            "JOIN tamed_yield ty ON ty.species_key = wp.species_key AND ty.yield_kind = ? " +
            "JOIN item_definition d ON d.item_key = ty.item_key " +
            "LEFT JOIN tamed_production tp ON tp.bond_id = wb.id AND tp.item_key = ty.item_key " +
            // A sick animal gives nothing (V299) — no milk, no eggs, no fleece. The herd stops paying until it is
            // looked after, which is what makes mucking out a decision rather than housekeeping.
            "WHERE wb.chronicle_id = ? AND wb.bond_stage = 'TAMED' AND wp.population_count > 0 " +
            "  AND wb.sickness < " + com.devosphere.draugr.item.PhysicalItemService.TOO_SICK_TO_GIVE + " " +
            // An animal in season is gone to before one out of it (#161, V323) — a buffalo in milk before a goat dry.
            "ORDER BY in_season(ty.available_months) DESC, tp.last_yielded_at NULLS FIRST LIMIT 1 FOR UPDATE OF wb",
            // ofEntries rather than of: Map.of tops out at ten pairs, and the animal's condition is the eleventh.
            rs -> rs.next() ? java.util.Map.<String, Object>ofEntries(
                    java.util.Map.entry("id", rs.getObject(1, UUID.class)),
                    java.util.Map.entry("species", rs.getString(2)),
                    java.util.Map.entry("item", rs.getString(3)),
                    java.util.Map.entry("interval", rs.getInt(4)),
                    java.util.Map.entry("last", rs.getTimestamp(5) == null ? "" : rs.getTimestamp(5).toInstant().toString()),
                    java.util.Map.entry("display", rs.getString(6)),
                    java.util.Map.entry("herd", rs.getInt(7)),
                    java.util.Map.entry("inSeason", rs.getBoolean(8)),
                    java.util.Map.entry("coat", rs.getInt(9)),
                    java.util.Map.entry("hunger", rs.getInt(10)),
                    java.util.Map.entry("thirst", rs.getInt(11)),
                    java.util.Map.entry("needsWater", rs.getBoolean(12))) : null, wanted, chronicle);

        if (ready == null) {
            // A SICK FLOCK IS NOT AN ABSENT ONE (#37/#99). Every other reason a yield can fail has a message of
            // its own below — out of season, a matted coat, a dam off her feed, too soon since the last taking —
            // and sickness alone had none, because it is a condition in the WHERE clause above rather than a
            // field read afterwards. So the row simply vanished and the keeper was told they owned nothing:
            //
            //   collect the eggs from the geese  ->  "You have no tamed fowl here to gather eggs from."
            //   shear the goats                  ->  "There is no tamed fleece-bearer here to shear."
            //
            // with a tamed goose and a tamed goat standing there, merely ill. Measured by raising sickness on a
            // kept flock and then healing it: the same two sentences answered "They are off the lay" and "You
            // work the fleece off 4 of them in turn". The catalogue and the act were right the whole time and
            // only the prose was wrong — and wrong in the way that matters, because V299's own note says the
            // point of a sick animal giving nothing is that "the herd stops paying until it is looked after".
            // A keeper told they have no fowl has no reason to go and look after the fowl.
            boolean yoursButAiling = Boolean.TRUE.equals(jdbc.query(
                "SELECT EXISTS(SELECT 1 FROM wildlife_bond wb " +
                "JOIN wildlife_population wp ON wp.id = wb.population_id " +
                "JOIN tamed_yield ty ON ty.species_key = wp.species_key AND ty.yield_kind = ? " +
                "WHERE wb.chronicle_id = ? AND wb.bond_stage = 'TAMED' AND wp.population_count > 0 " +
                "  AND wb.sickness >= " + com.devosphere.draugr.item.PhysicalItemService.TOO_SICK_TO_GIVE + ")",
                rs -> rs.next() ? rs.getBoolean(1) : Boolean.FALSE, wanted, chronicle));
            if (yoursButAiling) return new EncounterResult("FAILED", switch (wanted) {
                case "MILK" -> "She is ailing, and what little she has is not fit to take. A sick dam gives nothing worth the pail "
                    + "until she has been tended.";
                case "WOOL" -> "The fleece is on a sick animal. Taking it now strips the one coat keeping the warmth in, and what came "
                    + "off would be worth little. Tend it first.";
                default     -> "The nests are empty because the birds are ailing, not because anyone took from them. They will come back "
                    + "to lay once they have been looked after.";
            });
            return new EncounterResult("FAILED", switch (wanted) {
                case "MILK" -> "You have nothing tamed here that gives milk — a goat or a cow must be won over first, and won over properly.";
                case "WOOL" -> "There is no tamed fleece-bearer here to shear.";
                default     -> "You have no tamed fowl here to gather eggs from.";
            });
        }

        // The animal is there and well, and it is simply not the time of year (#161, V323). Said as that, not as an
        // empty nest or a milked-out dam, which would tell the keeper to wait a day for something a season away.
        if (!Boolean.TRUE.equals(ready.get("inSeason"))) return new EncounterResult("FAILED", switch (wanted) {
            case "MILK" -> "She has no milk to give. A dam comes into milk when she has young, and that is not this time of year.";
            case "WOOL" -> "The fleece is holding fast. It loosens when the animal moults in late spring, and there is nothing to pluck before then.";
            default     -> "The nests are bare, and not because anyone took from them. The birds have stopped laying for the season.";
        });

        // A fleece off a matted, verminous animal is not a fleece (#106): it comes away in filthy clumps, and
        // what a keeper wants is the comb, not the shears.
        if ("WOOL".equals(wanted) && (Integer) ready.get("coat") < com.devosphere.draugr.item.PhysicalItemService.COAT_IS_MATTED)
            return new EncounterResult("FAILED", "The fleece is matted into the dirt and crawling with vermin. What came away in your hand is not wool, "
                + "and nothing worth keeping will come off this animal until the coat has been combed out.");

        // A dam off her feed gives nothing (#122). draft_hunger and draft_thirst already decided whether a beast
        // was in condition to CONCEIVE, and were read nowhere when it came to what she gives: a starving, parched
        // cow filled the pail exactly as well as a fed one, and a hen kept from water went on laying. Sickness was
        // the only thing that ever stopped a yield.
        //
        // Milk and eggs, and deliberately not wool: a fleece is eight months of growth, and what it is worth is
        // decided by the coat it grew in rather than by whether the animal was watered this morning.
        int hunger = (Integer) ready.get("hunger"), thirst = (Integer) ready.get("thirst");
        if (!"WOOL".equals(wanted) && (hunger >= com.devosphere.draugr.item.PhysicalItemService.NOT_IN_CONDITION
                                    || thirst >= com.devosphere.draugr.item.PhysicalItemService.NOT_IN_CONDITION)) {
            boolean dry = thirst >= hunger;
            return new EncounterResult("FAILED", "MILK".equals(wanted)
                ? (dry ? "She has gone dry. An animal kept from water stops giving long before she stops standing, and the pail comes up with almost nothing in it."
                       : "She has gone dry. There is nothing in her to turn into milk — what she has she is keeping, and she is thin enough that you can see why.")
                : (dry ? "The birds are off their water and off their lay. Nothing has been dropped in the nests for a while."
                       : "The birds are off their feed and off their lay. They are picking at the ground and the nests are empty."));
        }

        // A duck kept from water does not lay (#108). Waterfowl need OPEN water — to feed, to preen, to keep
        // the plumage that keeps them alive — and a trough is not that. The thirst tick counts a watering
        // station because a bird drinks from one; this deliberately does not, because what a mallard is missing
        // on dry grassland is not a drink. A hen on the same ground is unaffected, which is what makes this a
        // rule about ducks rather than a rule against poultry.
        if (Boolean.TRUE.equals(ready.get("needsWater")) && !openWaterUnderTheKeeper(chronicle))
            return new EncounterResult("FAILED", "They are off the lay, and it is not the season or the feed. "
                + "There is no open water here for them — nowhere to get in, nowhere to feed properly, nowhere to "
                + "put their feathers right — and birds kept like this stop laying before they stop living.");

        String last = (String) ready.get("last");
        if (!last.isEmpty()) {
            long hours = java.time.Duration.between(Instant.parse(last), at).toHours();
            if (hours < (Integer) ready.get("interval")) return new EncounterResult("FAILED", "MILK".equals(wanted)
                ? "The animal has been milked out already and has given what it has; it will come back to the pail in its own time."
                : "WOOL".equals(wanted)
                ? "The fleece is short yet — there is nothing worth taking off it until it has grown back."
                : "The nests are empty. What was laid has been gathered already, and there will be no more until they have had time.");
        }

        // An animal that will hurt you (#106/V302). Every tamed animal used to behave identically — a milk goat
        // and a full-grown ox were the same creature to handle. A DANGEROUS beast is not, and getting in close to
        // milk or shear one is exactly when that matters. A milking stanchion holds it still and the work is
        // safe; without one the keeper is taking a chance with something that weighs six times what they do.
        String handled = (String) ready.get("species");
        boolean dangerous = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM wildlife_species WHERE species_key=? AND temperament='DANGEROUS')",
            Boolean.class, handled));
        boolean restrained = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "JOIN world_object keeper ON keeper.id=? " +
            "JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "WHERE ck.holds_an_animal_still AND " + stillSound("cp") + " " +
            "  AND w.lifecycle_state='ACTIVE' AND w.current_location_id=keeper.current_location_id)",
            Boolean.class, chronicle));
        // Something to hold it with (#106/V308). A stanchion above makes the work safe; carried gear only makes
        // it possible. The best single restraint applies and they do not stack — enough rope would otherwise be
        // as good as a building, and nobody would raise the building. Broken gear holds nothing.
        java.util.Map<String,Object> restraint = jdbc.query(
            "SELECT r.item_key, r.eases_handling_by, r.strains FROM animal_restraint r " +
            "WHERE EXISTS (SELECT 1 FROM world_object w JOIN item_instance i ON i.object_id = w.id " +
            "               WHERE w.current_owner_id = ? AND w.lifecycle_state = 'ACTIVE' " +
            "                 AND i.item_key = r.item_key AND i.condition_state <> 'BROKEN') " +
            "ORDER BY r.eases_handling_by DESC LIMIT 1",
            rs -> rs.next() ? java.util.Map.of("key", rs.getString(1), "eases", rs.getInt(2), "strains", rs.getBoolean(3)) : null,
            chronicle);

        String hurt = "";
        if (dangerous && !restrained) {
            int eased = restraint == null ? 0 : (Integer) restraint.get("eases");
            // THE HAND, whatever the beast's size, because that is where your hands were. The prose this method
            // writes says so itself: "you come away with something wrenched".
            physiology.applyInjury(chronicle, Math.max(1, HANDLING_INJURY - eased), null, at, "handling a " + display(handled),
                ChroniclePhysiologyService.whereAnAnimalReaches(null, true));
            if (restraint == null) {
                hurt = " It shifts its weight against you without warning, and you come away with something wrenched.";
            } else {
                String gear = ((String) restraint.get("key")).replace('_', ' ');
                hurt = " It throws its weight against the " + gear + " and some of that still comes back through you — but nothing like what it would have been with nothing on it at all.";
                // The animal's strength has to go somewhere. What the gear absorbs is what the keeper does not,
                // so gear built to absorb it wears out doing so.
                if (Boolean.TRUE.equals(restraint.get("strains"))) strainRestraint(chronicle, (String) restraint.get("key"), at);
            }
        }

        String itemKey = (String) ready.get("item");
        // The taking comes from the HERD, not from one animal (#52/#79). `wildlife_population.population_count`
        // has always been in the schema and nothing about husbandry read it beyond `> 0`, so a keeper with twenty
        // goats got exactly what a keeper with one got — which is the reason breeding stock could never be worth
        // the fodder. A herd is the whole point of keeping animals.
        //
        // Capped, because this is one person's morning and not an abstraction: past a handful the milk in the
        // pail is souring before the last animal is done, and the day is gone. The cap is what a person can work
        // through, not what the herd holds.
        int herd = Math.max(1, (Integer) ready.get("herd"));
        int taken = Math.min(herd, MOST_A_PERSON_CAN_WORK_THROUGH);
        for (int i = 0; i < taken; i++) {
            UUID id = items.createCarriedItem(chronicle, itemKey, (String) ready.get("display"), at, "TAKEN_FROM_TAMED_ANIMAL");
            // Milk and eggs are perishable from the moment they are taken. A fleece is not food and is untracked.
            if (!"WOOL".equals(wanted)) food.registerFresh(id, at);
        }
        // Salt (#108, V330). Grazing stock cannot get enough of it from grass, and a dam short of salt gives less
        // milk. A salt lick where the herd is worked fills the pail further — half again, and at least one more —
        // from the same animals. Not a gate: stock without salt still milk, as they always have. Milk only.
        int salted = 0;
        if ("MILK".equals(wanted) && Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
                "JOIN world_object keeper ON keeper.id=? " +
                "JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
                "WHERE ck.gives_salt AND " + stillSound("cp") + " " +
                "  AND w.lifecycle_state='ACTIVE' AND w.current_location_id=keeper.current_location_id)",
                Boolean.class, chronicle))) {
            salted = Math.max(1, taken / 2);
            for (int i = 0; i < salted; i++) {
                UUID id = items.createCarriedItem(chronicle, itemKey, (String) ready.get("display"), at, "TAKEN_FROM_TAMED_ANIMAL");
                food.registerFresh(id, at);
            }
        }
        if (salted > 0) hurt = " They have had salt to lick and are in good milk, and there is more in the pail for it." + hurt;
        // This product's own clock. Upserted rather than assumed present: the catalogue may have gained a row
        // since this animal was tamed, and a beast that was tamed before it gave milk still gives milk.
        jdbc.update(
            "INSERT INTO tamed_production (bond_id, item_key, interval_hours, last_yielded_at) VALUES (?,?,?,?) " +
            "ON CONFLICT (bond_id, item_key) DO UPDATE SET last_yielded_at = EXCLUDED.last_yielded_at, " +
            "  interval_hours = EXCLUDED.interval_hours",
            ready.get("id"), itemKey, ready.get("interval"), Timestamp.from(at));
        // Kept in step for the bond-level record of when this animal last gave anything at all.
        jdbc.update("UPDATE wildlife_bond SET last_yield_at=? WHERE id=?", Timestamp.from(at), ready.get("id"));

        String beast = display((String) ready.get("species"));
        if (taken == 1) return new EncounterResult("SUCCEEDED", (switch (wanted) {
            case "MILK" -> "You settle beside the " + beast + ", work it patiently, and carry away what it gives.";
            case "WOOL" -> "You work the fleece off the " + beast + " in careful handfuls, leaving the animal lighter and unhurt.";
            default     -> "You go through the nests and gather what the fowl have laid, still warm.";
        }) + hurt);
        return new EncounterResult("SUCCEEDED", (switch (wanted) {
            case "MILK" -> "You work down the line of them, one after another, and carry away what " + taken + " have given.";
            case "WOOL" -> "You work the fleece off " + taken + " of them in turn, and the pile of it grows beside you.";
            default     -> "You go through the nests one by one and come away with what " + taken + " of them have laid.";
        }) + hurt);
    }

    /**
     * The creature a Chronicle is actually approaching when nothing is seeded here, made real.
     *
     * <p>Prefers one the action names — "sit with the hare" should be the hare — and otherwise takes the most
     * willing animal this biome carries, deterministically per chunk so a place keeps the same creature to come
     * back to. Monsters and fish are not approached this way. Seeded as a small, real population on its own site,
     * so everything downstream — the bond, husbandry, yields, predation — works on it exactly as on any other.
     */
    /**
     * The creature actually on this ground to close with, made real (#37/#74).
     *
     * <p>Prefers game — the larger herbivores and omnivores a Chronicle would hunt — over whatever else the biome
     * carries, and takes the most substantial of the handful this particular ground holds, so a place keeps its own
     * quarry rather than every wood offering the same animal. Monsters are not conjured this way: a monster belongs
     * to its lair, which the world places deliberately, and one should never appear merely because someone swung at
     * the air. Fish are not confronted on land.
     */
    private Encounter quarryOnThisGround(UUID chunk, Instant at) {
        String biome = jdbc.query("SELECT biome FROM world_chunk WHERE id=?", rs -> rs.next() ? rs.getString(1) : null, chunk);
        if (biome == null) return null;
        java.util.List<java.util.Map<String,Object>> here = jdbc.queryForList(
            "SELECT species_key, ecological_role, activity_cycle, movement_class, base_resistance, ambush_hunter, size_tier " +
            "FROM wildlife_species WHERE kingdom_class <> 'MONSTRUM' AND movement_class <> 'AQUATIC' " +
            "  AND biome_affinity ILIKE ? AND wildlife_abroad(species_key) " +
            "ORDER BY md5(species_key || ?::text) LIMIT 6", "%" + biome + "%", chunk.toString());
        if (here.isEmpty()) return null;

        // Worth closing with: the bigger the animal, the more it is worth and the more it can do about it.
        java.util.Map<String,Object> pick = here.stream()
            .max(java.util.Comparator.comparingInt(s -> switch (String.valueOf(s.get("size_tier"))) {
                case "HUGE" -> 5; case "LARGE" -> 4; case "MEDIUM" -> 3; case "SMALL" -> 2; default -> 1; }))
            .orElse(here.get(0));

        String species = (String) pick.get("species_key");
        UUID siteId = UUID.randomUUID(), populationId = UUID.randomUUID();
        UUID world = jdbc.queryForObject("SELECT world_id FROM world_chunk WHERE id=?", UUID.class, chunk);
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'ECOLOGY_SITE',?,?)",
            siteId, display(species) + " ground", chunk);
        jdbc.update("INSERT INTO ecology_site (id,world_id,chunk_id,site_category,site_kind,baseline_abundance) VALUES (?,?,?,'WILDLIFE',?,?)",
            siteId, world, chunk, display(species) + " ground", 400);
        jdbc.update("INSERT INTO wildlife_population (id,site_id,species_key,ecological_role,activity_cycle,population_count,carrying_capacity,behavior_state,last_simulated_at) " +
            "VALUES (?,?,?,?,?,?,?,'FORAGING',?)",
            populationId, siteId, species, pick.get("ecological_role"), pick.get("activity_cycle"), 3, 6, Timestamp.from(at));
        return new Encounter(populationId, species, (String) pick.get("ecological_role"), "FORAGING", 3,
            (String) pick.get("movement_class"), (Integer) pick.get("base_resistance"),
            Boolean.TRUE.equals(pick.get("ambush_hunter")));
    }

    /**
     * The NAMED species as a herd on this ground, if the registry says it belongs here (#37).
     *
     * <p>The same materialising {@link #quarryOnThisGround} does, and for the same reason: you cannot fight an
     * abstraction, so the animal closed with is a real population on its own ground and the kill takes it from a
     * real herd. The difference is only which species — the one the hunter said, rather than the biggest thing
     * about.
     *
     * <p>Returns null when the species does not belong to this ground or is not abroad at this hour, which is the
     * honest refusal: there is no deer here to be hunted, and the caller says so by name instead of handing over
     * a boar.
     */
    private Encounter materialiseNamedQuarry(UUID chunk, String species, Instant at) {
        String biome = jdbc.query("SELECT biome FROM world_chunk WHERE id=?", rs -> rs.next() ? rs.getString(1) : null, chunk);
        if (biome == null) return null;
        java.util.Map<String,Object> kind = jdbc.query(
            "SELECT species_key, ecological_role, activity_cycle, movement_class, base_resistance, ambush_hunter " +
            "FROM wildlife_species WHERE species_key=? AND kingdom_class <> 'MONSTRUM' AND movement_class <> 'AQUATIC' " +
            "  AND biome_affinity ILIKE ? AND wildlife_abroad(species_key) LIMIT 1",
            rs -> {
                if (!rs.next()) return null;
                java.util.Map<String,Object> m = new java.util.HashMap<>();
                m.put("ecological_role", rs.getString("ecological_role"));
                m.put("activity_cycle", rs.getString("activity_cycle"));
                m.put("movement_class", rs.getString("movement_class"));
                m.put("base_resistance", rs.getObject("base_resistance"));
                m.put("ambush_hunter", rs.getBoolean("ambush_hunter"));
                return m;
            }, species, "%" + biome + "%");
        if (kind == null) return null;

        UUID siteId = UUID.randomUUID(), populationId = UUID.randomUUID();
        UUID world = jdbc.queryForObject("SELECT world_id FROM world_chunk WHERE id=?", UUID.class, chunk);
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'ECOLOGY_SITE',?,?)",
            siteId, display(species) + " ground", chunk);
        jdbc.update("INSERT INTO ecology_site (id,world_id,chunk_id,site_category,site_kind,baseline_abundance) VALUES (?,?,?,'WILDLIFE',?,?)",
            siteId, world, chunk, display(species) + " ground", 400);
        jdbc.update("INSERT INTO wildlife_population (id,site_id,species_key,ecological_role,activity_cycle,population_count,carrying_capacity,behavior_state,last_simulated_at) " +
            "VALUES (?,?,?,?,?,?,?,'FORAGING',?)",
            populationId, siteId, species, kind.get("ecological_role"), kind.get("activity_cycle"), 3, 6, Timestamp.from(at));
        return new Encounter(populationId, species, (String) kind.get("ecological_role"), "FORAGING", 3,
            (String) kind.get("movement_class"), (Integer) kind.get("base_resistance"),
            Boolean.TRUE.equals(kind.get("ambush_hunter")));
    }

    /**
     * Every creature this particular ground would let a person near, in this ground's own order (#37).
     *
     * <p>Pulled out of {@link #approachAmbient} so that the animal a Chronicle <i>names</i> can be looked for in
     * exactly the same cast the unnamed approach draws from. One list, two readers: a named animal that is not in
     * it is refused by name, and that cannot drift out of step with what the unnamed approach would have offered.
     */
    private java.util.List<java.util.Map<String,Object>> ambientTamableHere(UUID chunk) {
        String biome = jdbc.query("SELECT biome FROM world_chunk WHERE id=?", rs -> rs.next() ? rs.getString(1) : null, chunk);
        if (biome == null) return java.util.List.of();
        return jdbc.queryForList(
            "SELECT species_key, tamability, activity_cycle, ecological_role FROM wildlife_species " +
            "WHERE tamability > 0 AND kingdom_class <> 'MONSTRUM' AND movement_class <> 'AQUATIC' " +
            "  AND NOT EXISTS (SELECT 1 FROM cognition_profile cp WHERE cp.species_key=wildlife_species.species_key AND cp.domestication_prohibited) " +
            "  AND biome_affinity ILIKE ? AND wildlife_abroad(species_key) ORDER BY md5(species_key || ?::text)",
            "%" + biome + "%", chunk.toString());
    }

    /** The creature, made real on this ground, so that returning to it day after day means something. */
    private Tamable materialiseTamable(UUID chunk, java.util.Map<String,Object> pick, Instant at) {
        String species = (String) pick.get("species_key");
        UUID siteId = UUID.randomUUID(), populationId = UUID.randomUUID();
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'ECOLOGY_SITE',?,?)",
            siteId, display(species) + " ground", chunk);
        UUID world = jdbc.queryForObject("SELECT world_id FROM world_chunk WHERE id=?", UUID.class, chunk);
        jdbc.update("INSERT INTO ecology_site (id,world_id,chunk_id,site_category,site_kind,baseline_abundance) VALUES (?,?,?,'WILDLIFE',?,?)",
            siteId, world, chunk, display(species) + " ground", 400);
        jdbc.update("INSERT INTO wildlife_population (id,site_id,species_key,ecological_role,activity_cycle,population_count,carrying_capacity,behavior_state,last_simulated_at) " +
            "VALUES (?,?,?,?,?,?,?,'FORAGING',?)",
            populationId, siteId, species, pick.get("ecological_role"), pick.get("activity_cycle"), 2, 4, Timestamp.from(at));
        return new Tamable(populationId, species, ((Number) pick.get("tamability")).intValue(), "FORAGING");
    }

    private Tamable approachAmbient(UUID chunk, String actionText, Instant at) {
        java.util.List<java.util.Map<String,Object>> here = ambientTamableHere(chunk);
        if (here.isEmpty()) return null;

        // Failing a name, take the most willing of the handful this particular ground carries — not the most
        // willing in the whole biome, or every stretch of forest would offer the same animal.
        java.util.List<java.util.Map<String,Object>> nearby = here.subList(0, Math.min(5, here.size()));
        java.util.Map<String,Object> pick = here.stream()
            .filter(s -> com.devosphere.draugr.narration.Words.names(actionText, (String) s.get("species_key")))
            .findFirst()
            .orElseGet(() -> nearby.stream().max(java.util.Comparator.comparingInt(s -> ((Number) s.get("tamability")).intValue())).orElse(here.get(0)));
        return materialiseTamable(chunk, pick, at);
    }

    /**
     * The animal this sentence named, standing here or materialised here — or null, and only null (#37).
     *
     * <p>The counterpart of {@link #namedQuarryHere} for the gentler act. It will not substitute: that is the
     * whole point of it.
     */
    private Tamable namedTamableHere(UUID chunk, String species, Instant at) {
        Tamable standing = jdbc.query(
            "SELECT wp.id,wp.species_key,ws.tamability,wp.behavior_state FROM wildlife_population wp " +
            "JOIN ecology_site es ON es.id=wp.site_id JOIN wildlife_species ws ON ws.species_key=wp.species_key " +
            "WHERE es.chunk_id=? AND wp.species_key=? AND wp.population_count>0 AND ws.tamability>0 " +
            "  AND wildlife_abroad(wp.species_key) " +
            "  AND NOT EXISTS (SELECT 1 FROM cognition_profile cp WHERE cp.species_key=wp.species_key AND cp.domestication_prohibited) " +
            "LIMIT 1 FOR UPDATE OF wp",
            rs -> rs.next() ? new Tamable(rs.getObject(1,UUID.class), rs.getString(2), rs.getInt(3), rs.getString(4)) : null,
            chunk, species);
        if (standing != null) return standing;
        return ambientTamableHere(chunk).stream()
            .filter(s -> species.equals(s.get("species_key"))).findFirst()
            .map(pick -> materialiseTamable(chunk, pick, at)).orElse(null);
    }

    /**
     * Why the animal they named will not be approached, in the plainest true reason there is (#37).
     *
     * <p>The permanent facts first — what the creature is, and whether this ground carries it at all — then the
     * one that will have changed by spring. A season said where the ground is the real answer is noise.
     */
    private String whyNotApproachable(String species, UUID chunk) {
        java.util.Map<String,Object> r = jdbc.queryForMap(
            "SELECT ws.tamability, " +
            "       EXISTS(SELECT 1 FROM cognition_profile cp WHERE cp.species_key=ws.species_key AND cp.domestication_prohibited) AS forbidden, " +
            "       (ws.movement_class = 'AQUATIC') AS aquatic, ws.kingdom_class, " +
            "       (ws.biome_affinity ILIKE '%' || (SELECT biome FROM world_chunk WHERE id=?) || '%') AS belongs " +
            "FROM wildlife_species ws WHERE ws.species_key=?", chunk, species);
        String name = display(species);
        if (Boolean.TRUE.equals(r.get("forbidden")))
            return "The " + name + " are not animals to be approached and kept. Whatever they are to you, they "
                 + "are not that, and nothing you do patiently enough will make them it.";
        Integer tamability = r.get("tamability") == null ? 0 : ((Number) r.get("tamability")).intValue();
        if (tamability <= 0 || "MONSTRUM".equals(r.get("kingdom_class")))
            return "Nothing you do will bring a " + name + " to your hand. You can hunt one or keep well away "
                 + "from it; there is no third thing to be had with it.";
        if (Boolean.TRUE.equals(r.get("aquatic")))
            return "A " + name + " lives in the water. There is no standing still on a bank that will make one "
                 + "come to you.";
        if (!Boolean.TRUE.equals(r.get("belongs")))
            return "This ground carries no " + name + ". Whatever else is about, that is not, and standing still "
                 + "here will not change it.";
        String asleep = winteringOutOfSight(species);
        if (asleep != null) return asleep;
        return "You look a long while for a " + name + " and find none of it here.";
    }

    /**
     * Approach an animal calmly and try to build trust. Trust is earned across many
     * returns, not won in one: each calm approach moves it a little, food moves it
     * more, and approaching with a weapon in hand moves it back. Species tamability
     * (V41) sets the ceiling — a turtle yields readily, a lynx almost never.
     *
     * <p>The bond belongs to this chronicle. It is not inherited: when they die the
     * animal is wild again to whoever finds it next.
     */
    @Transactional
    public EncounterResult tame(UUID chronicle, UUID chunk, UUID action, Instant at, String actionText) {
        String v = actionText.toLowerCase(java.util.Locale.ROOT);

        // THE ANIMAL NAMED IS THE ANIMAL APPROACHED, AND ONE THAT CANNOT BE IS REFUSED BY NAME (#37).
        //
        // The ambient cast is filtered by what this ground carries, what the creature is, and — since V312 —
        // whether it is abroad this month. A name that matched nothing in that list simply fell through to
        // `orElseGet`, which handed back THE MOST WILLING ANIMAL ON THE GROUND. So in November, when every
        // snake, frog, lizard, turtle, bear, bat and dormouse in the catalogue is wintering, "approach the
        // adder slowly" answered SUCCEEDED and bonded the Chronicle to an ox — in the same even voice, with no
        // hint that anything had been substituted. It is the worse half of the right-work-wrong-subject defect:
        // not a refusal to improve on, but a confident wrong answer, and the player has no way to notice.
        //
        // Confronting has read the name since V408 and refuses by name when it cannot find it. This is the same
        // rule for the gentler act, through the same matcher, and the refusal says WHICH kind of no it is.
        String named = speciesNamedIn(actionText, chunk);
        Tamable t = named == null ? null : namedTamableHere(chunk, named, at);
        if (named != null && t == null) return new EncounterResult("FAILED", whyNotApproachable(named, chunk));

        if (t == null) t = jdbc.query(
            "SELECT wp.id,wp.species_key,ws.tamability,wp.behavior_state FROM wildlife_population wp " +
            "JOIN ecology_site es ON es.id=wp.site_id JOIN wildlife_species ws ON ws.species_key=wp.species_key " +
            "WHERE es.chunk_id=? AND wp.population_count>0 AND ws.tamability>0 AND wildlife_abroad(wp.species_key) " +
            "AND NOT EXISTS (SELECT 1 FROM cognition_profile cp WHERE cp.species_key=wp.species_key AND cp.domestication_prohibited) " +
            "ORDER BY ws.tamability DESC LIMIT 1 FOR UPDATE OF wp",
            rs -> rs.next() ? new Tamable(rs.getObject(1,UUID.class), rs.getString(2), rs.getInt(3), rs.getString(4)) : null, chunk);
        // Nothing seeded here to approach — which, before this, was almost the whole map. Taming read only the
        // dozen or so populations placed at wildlife markers, so of the 140 species that declare a tamability
        // above zero, a Chronicle could only ever befriend the handful that a marker happened to put nearby. The
        // rest were a number in a column. This is the third face of the same gap: perception and tracking both
        // had to be given the ambient cast, and so does this.
        //
        // An animal cannot be befriended in the abstract, though, so unlike looking or reading the ground this
        // has to leave something behind: the creature approached is materialised here as a real population, the
        // same lazy pattern fish stock, mineral seams and worked colonies already use. It stays on this ground
        // afterwards, which is what makes returning to it day after day mean anything.
        if (t == null) t = approachAmbient(chunk, v, at);
        if (t == null) return new EncounterResult("FAILED","You stand still a long while, but there is nothing here that would let you near it.");

        // What the animal sees in your hands, read from weapon_profile rather than from a list written when the
        // catalogue held six weapons (#93). It now holds 36, and 33 of them were invisible here: a Chronicle could
        // walk up to a wild animal holding a bronze spear, a hunting bow, a war club or a poisoned spear and be
        // read as empty-handed, while a stone hammer frightened it. The registry is what the catalogue keeps
        // current; the list was a snapshot of it that stopped being true.
        //
        // Ammunition is deliberately excluded by combat_role: a loose arrow or a sling stone in the hand is not a
        // weapon brandished, and an animal that bolted from a pebble would be the same error in the other
        // direction.
        boolean armed = Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM equipment_attachment e JOIN item_instance i ON i.object_id=e.item_id " +
            "JOIN weapon_profile w ON w.item_key=i.item_key " +
            "WHERE e.chronicle_id=? AND e.body_position IN ('HAND_LEFT','HAND_RIGHT') " +
            "AND w.combat_role IN ('HAND','BLUNT','JAVELIN','BOW','SLING'))",
            Boolean.class, chronicle));
        // Offering food is the strongest single thing a chronicle can do, and it costs
        // real food from their own stores.
        boolean offersFood = (v.contains("offer")||v.contains("feed")||v.contains("hold out")||v.contains("food")||v.contains("bait"))
            && (items.consumeOne(chronicle,"wild_berries",at) || items.consumeOne(chronicle,"blackberry",at) || items.consumeOne(chronicle,"raw_game_meat",at) || items.consumeOne(chronicle,"dandelion",at));

        java.util.Map<String,Object> existing = jdbc.query(
            "SELECT id,trust_level,interaction_count,bond_stage FROM wildlife_bond WHERE chronicle_id=? AND population_id=? FOR UPDATE",
            rs -> rs.next() ? java.util.Map.of("id",rs.getObject(1,UUID.class),"trust",rs.getInt(2),"count",rs.getInt(3),"stage",rs.getString(4)) : null,
            chronicle, t.populationId());
        int trust = existing == null ? 0 : (Integer) existing.get("trust");
        int count = existing == null ? 0 : (Integer) existing.get("count");

        // Trust moves by species willingness, tempered by how the chronicle carried
        // themselves. A weapon in hand reads as threat whatever the intent.
        int delta;
        String note;
        if (armed) { delta = -12; note = "It will not let you close with that in your hand. Whatever ground you had is gone."; }
        else {
            delta = Math.max(2, t.tamability() / 10) + (offersFood ? 8 : 0);
            if ("FLEEING".equals(t.behavior()) || "ALERT".equals(t.behavior())) delta = Math.max(1, delta / 2);
            note = offersFood ? "It takes what you offer, and does not move away afterwards."
                 : "It lets you come nearer than last time, and holds there, watching.";
        }
        int newTrust = Math.max(0, Math.min(100, trust + delta));
        String stage = newTrust >= 95 ? "TAMED" : newTrust >= 75 ? "BONDED" : newTrust >= 50 ? "TOLERANT" : newTrust >= 25 ? "CAUTIOUS" : newTrust > 0 ? "WARY" : "WILD";

        UUID bondId;
        if (existing == null) {
            bondId = UUID.randomUUID();
            jdbc.update("INSERT INTO wildlife_bond (id,chronicle_id,population_id,bond_stage,trust_level,interaction_count,last_interaction_at) VALUES (?,?,?,?,?,?,?)",
                bondId, chronicle, t.populationId(), stage, newTrust, 1, Timestamp.from(at));
        } else {
            bondId = (UUID) existing.get("id");
            jdbc.update("UPDATE wildlife_bond SET bond_stage=?,trust_level=?,interaction_count=?,last_interaction_at=? WHERE id=?",
                stage, newTrust, count + 1, Timestamp.from(at), bondId);
        }
        record(chronicle, t.populationId(), chunk, "APPROACHED", at, action);

        // Reaching TAMED makes the animal a physical thing in the world, owned like
        // any other object, and starts whatever it produces on its clock.
        if ("TAMED".equals(stage) && (existing == null || !"TAMED".equals(existing.get("stage")))) {
            UUID beast = UUID.randomUUID();
            jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_owner_id) VALUES (?,'CREATURE',?,?)", beast, display(t.species()), chronicle);
            jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'TAMED',jsonb_build_object('species',?))", beast, Timestamp.from(at), t.species());
            jdbc.update("UPDATE wildlife_bond SET tamed_object_id=? WHERE id=?", beast, bondId);
            jdbc.update("UPDATE wildlife_population SET population_count=GREATEST(0,population_count-1) WHERE id=?", t.populationId());
            for (java.util.Map<String,Object> y : jdbc.queryForList("SELECT item_key,interval_hours FROM tamed_yield WHERE species_key=?", t.species()))
                // last_yielded_at stays NULL: the animal has not given yet, so the first taking waits on nothing.
                // Stamping it with the moment of taming would make a goat in milk unmilkable for its first day.
                jdbc.update("INSERT INTO tamed_production (bond_id,item_key,interval_hours,last_yielded_at) VALUES (?,?,?,NULL) " +
                            "ON CONFLICT (bond_id,item_key) DO NOTHING", bondId, y.get("item_key"), y.get("interval_hours"));
            return new EncounterResult("SUCCEEDED","It comes to you without being called, and stays when you turn away. Whatever it was before, it is yours now.");
        }
        return new EncounterResult(armed ? "PARTIAL" : "SUCCEEDED", note);
    }

    private record Tamable(UUID populationId, String species, int tamability, String behavior) { }

    /**
     * Leave bait on the ground to draw animals toward it. What comes depends on what
     * was left: meat brings predators and scavengers, fruit and greens bring browsers.
     * The bait is really consumed and the lure really expires, so this is a decision
     * with a cost rather than a free summons.
     */
    @Transactional
    public EncounterResult lure(UUID chronicle, UUID chunk, Instant at, String actionText) {
        String v = actionText.toLowerCase(java.util.Locale.ROOT);
        // Find a bait the chronicle actually carries; prefer one they named.
        java.util.List<java.util.Map<String,Object>> baits = jdbc.queryForList(
            "SELECT b.item_key,b.draws_role,b.potency,b.hours_active,d.display_name FROM bait_profile b " +
            "JOIN item_definition d ON d.item_key=b.item_key ORDER BY b.potency DESC");
        java.util.Map<String,Object> chosen = null;
        for (java.util.Map<String,Object> b : baits) {
            String key = (String) b.get("item_key");
            if (!items.hasAtLeast(chronicle, key, 1)) continue;
            if (com.devosphere.draugr.narration.Words.names(v, key)) { chosen = b; break; }
            if (chosen == null) chosen = b;
        }
        if (chosen == null) return new EncounterResult("FAILED","You look through what you carry for something worth leaving out, and find nothing that would draw anything in.");

        String itemKey = (String) chosen.get("item_key");
        items.consumeOne(chronicle, itemKey, at);
        int hours = ((Number) chosen.get("hours_active")).intValue();
        jdbc.update("INSERT INTO placed_lure (chunk_id,chronicle_id,bait_item_key,draws_role,placed_at,expires_at) VALUES (?,?,?,?,?,?)",
            chunk, chronicle, itemKey, chosen.get("draws_role"), Timestamp.from(at), Timestamp.from(at.plus(Duration.ofHours(hours))));
        // Bait shifts what the drawn class of animal is doing in this ground.
        jdbc.update("UPDATE wildlife_population wp SET behavior_state='FORAGING' FROM ecology_site es " +
            "WHERE es.id=wp.site_id AND es.chunk_id=? AND wp.ecological_role=? AND wp.behavior_state IN ('RESTING','SHELTERING')",
            chunk, chosen.get("draws_role"));
        return new EncounterResult("SUCCEEDED","You set the " + ((String)chosen.get("display_name")).toLowerCase() + " down in the open and withdraw from it. The ground smells of it now, and will for a while.");
    }

    /**
     * Build a trap and leave it standing. Unlike a snare worked by hand, a placed
     * trap is a physical object in the world that catches in its own time — the
     * chronicle sets it, goes away, and learns later what walked into it.
     */
    @Transactional
    /**
     * Which kind of trap a sentence names. EVERY MEDIUM, NOT TWO (#1026). A net was not a settable trap at all:
     * "net" matched nothing here, so `set the fishing net across the shallows` fell to the SNARE default and
     * tried to build a snare out of snare materials. And nothing could be set for birds on the wing, because no
     * kind existed for the air.
     *
     * <p>BIRD_NET is tested before NET, because "set a bird net" contains both words and the air is the more
     * specific claim. FISH_TRAP keeps its place above NET so a named fish trap is still a fish trap. One reader
     * since #1152, because asking what a trap takes must name the same kind that setting one would build.
     */
    static String trapKindIn(String v) {
        return v.contains("deadfall") || v.contains("falling") ? "DEADFALL"
             : v.contains("pit") ? "PIT"
             : v.contains("fish") || v.contains("weir") ? "FISH_TRAP"
             : v.contains("cage") || v.contains("box") ? "CAGE"
             : (v.contains("bird net") || v.contains("mist net") || v.contains("fowl net")
                || ((v.contains("net") || v.contains("line")) && (v.contains("bird") || v.contains("fowl")
                    || v.contains("flyway") || v.contains("overhead") || v.contains("in the air")))) ? "BIRD_NET"
             // Whole word: "net" sits inside NETTLE, and a Chronicle setting a snare with nettle cord
             // must not find they have staked a net out instead.
             : com.devosphere.draugr.narration.Words.names(v, "net") || v.contains(" nets") ? "NET" : "SNARE";
    }

    private static PhysicalItemService.Need one(String key) { return PhysicalItemService.Need.of(1, key); }
    private static PhysicalItemService.Need two(String key) { return PhysicalItemService.Need.of(2, key); }

    /**
     * WHAT EACH TRAP IS BUILT FROM (#93, #1026; one table since #1152). Each kind's ways, in the order they are
     * tried; the first whose every line is in reach is spent. This was a switch of hasAtLeast/spend pairs, and
     * a refusal that said only "you do not have what a trap of that kind needs", so a player who asked what a
     * snare takes could not be told. The setting and the telling read this one table.
     */
    static final java.util.Map<String, java.util.List<java.util.List<PhysicalItemService.Need>>> TRAP_BILLS = java.util.Map.of(
        // Raw stone + branch, OR a pre-made weight stone paired with a carved trigger (#93 deadfall components).
        "DEADFALL", java.util.List.of(
            java.util.List.of(one("field_stone"), one("dry_branch")),
            java.util.List.of(one("deadfall_weight_stone"), one("deadfall_trigger")),
            java.util.List.of(one("deadfall_weight_stone"), one("figure_four_trigger"))),
        // Two hazel rods woven on the spot, OR a pre-made cage frame carried in (#93 cage component).
        "FISH_TRAP", java.util.List.of(java.util.List.of(two("hazel_rod")), java.util.List.of(one("cage_trap_frame"))),
        "CAGE", java.util.List.of(java.util.List.of(two("hazel_rod")), java.util.List.of(one("cage_trap_frame"))),
        "PIT", java.util.List.of(java.util.List.of(two("dry_branch"))),
        // A NET SET AND LEFT (#1026): any of the three real nets, SPENT INTO the set, so lifting one gives it back.
        "NET", java.util.List.of(java.util.List.of(one("fishing_net")), java.util.List.of(one("landing_net")),
                                 java.util.List.of(one("weir_net_panel"))),
        "BIRD_NET", java.util.List.of(java.util.List.of(one("fishing_net")), java.util.List.of(one("landing_net")),
                                      java.util.List.of(one("weir_net_panel"))),
        // Two lengths of fibre, OR a pre-made running loop, OR a wire cord paired with a trigger (#93 snare components).
        "SNARE", java.util.List.of(
            java.util.List.of(two("plant_fiber")),
            java.util.List.of(one("snare_loop")),
            java.util.List.of(one("snare_wire_fibre"), one("snare_trigger_stick"))));

    static final java.util.Map<String, String> TRAP_NAMES = java.util.Map.of(
        "DEADFALL", "a deadfall", "FISH_TRAP", "a fish trap", "CAGE", "a cage trap", "PIT", "a pit trap",
        "NET", "a set net", "BIRD_NET", "a bird net", "SNARE", "a snare");

    /** Build a trap from the first of its ways whose every line is in reach. False, spending nothing, if none is. */
    private boolean buildFromTheBill(UUID chronicle, String kind, Instant at, java.util.List<String> spent) {
        for (java.util.List<PhysicalItemService.Need> way : TRAP_BILLS.get(kind)) {
            boolean all = true;
            for (PhysicalItemService.Need n : way) if (!items.hasAtLeast(chronicle, n.anyOf().get(0), n.count())) { all = false; break; }
            if (!all) continue;
            for (PhysicalItemService.Need n : way)
                for (int i = 0; i < n.count(); i++) if (!spend(chronicle, n.anyOf().get(0), at, spent)) return false;
            return true;
        }
        return false;
    }

    /** Whether a sentence names a trap at all: the words a question about one would use. */
    private static final java.util.regex.Pattern NAMES_A_TRAP =
        java.util.regex.Pattern.compile("\\b(?:traps?|snares?|deadfalls?|bird nets?|mist nets?|set nets?)\\b");

    /**
     * WHAT A TRAP TAKES, asked rather than attempted (#1152). Live: `What materials am I missing to set a
     * small-game snare?` set about building one, failed for want of fibre, charged thirty-five minutes and named
     * nothing missing. Null when the sentence names no trap, so the caller can ask the other bills.
     */
    @Transactional(readOnly = true)
    public String[] whatATrapTakes(UUID chronicle, UUID chunk, String text) {
        String v = text == null ? "" : text.toLowerCase(java.util.Locale.ROOT);
        if (!NAMES_A_TRAP.matcher(v).find()) return null;
        String kind = trapKindIn(v);
        String also = null;
        if (kind.equals("FISH_TRAP")) also = "A trap you have already made can be set as it is. It wants water that holds fish"
            + (aquaticSpeciesAt(chunk).isEmpty() ? ", and there is none here." : ", and there is some here.");
        return items.sayTheBill(chronicle, TRAP_NAMES.get(kind), TRAP_BILLS.get(kind), also);
    }

    public EncounterResult setTrap(UUID chronicle, UUID chunk, Instant at, String actionText) {
        return setTrap(chronicle, chunk, at, actionText, 1);
    }

    /**
     * SET AS MANY AS WERE ASKED FOR (#1166). Chronicle 60 said "set 3 small-game snares" with seven bundles of fibre
     * in hand -- enough for three -- and one snare was set, one bill spent, and the reply said nothing of the
     * other two. Each set is now built on its own, with every check a single set has (water for a fish trap, its
     * own bill, its own bait), one after another, stopping at the first that cannot be built; the reply says how
     * many stand, and when it is fewer than asked, why. Nothing is set that was not paid for.
     */
    public EncounterResult setTrap(UUID chronicle, UUID chunk, Instant at, String actionText, int asked) {
        return setTrap(chronicle, chunk, at, actionText, asked, 0.0);
    }

    /**
     *  placement the trapper's HUNTING share of headroom (#1134, V538): the run read, the set sited across it
     *        and the trigger tuned. Kept on each set it builds and read when the set is checked, so it is the
     *        SETTER's hand that counts, fixed when the set went in, never re-read by whoever looks. 0 for a novice.
     */
    public EncounterResult setTrap(UUID chronicle, UUID chunk, Instant at, String actionText, int asked, double placement) {
        EncounterResult first = placeOne(chronicle, chunk, at, actionText, placement);
        if (asked <= 1 || !"SUCCEEDED".equals(first.outcome())) return first;
        int placed = 1;
        EncounterResult stopped = null;
        while (placed < asked) {
            EncounterResult next = placeOne(chronicle, chunk, at, actionText, placement);
            if (!"SUCCEEDED".equals(next.outcome())) { stopped = next; break; }
            placed++;
        }
        String kind = trapKindIn(actionText.toLowerCase(java.util.Locale.ROOT));
        String many = countWord(placed) + " " + TRAP_PLURALS.getOrDefault(kind, "traps");
        if (stopped == null)
            return new EncounterResult("SUCCEEDED", "You build them one after another and set them along the runs: "
                + many + ", as you meant. They stand there after you have gone. What comes to them is not yours to decide.");
        String why = items.sayTheBill(chronicle, TRAP_NAMES.get(kind), TRAP_BILLS.get(kind), null)[1];
        return new EncounterResult("PARTIAL", "You set " + many + " of the " + countWord(asked) + " you meant to, and then "
            + "there was nothing left to build another from. " + why);
    }

    /** A count as a person says it (#1166). */
    static String countWord(int n) {
        String[] w = {"no", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve"};
        return n >= 0 && n < w.length ? w[n] : String.valueOf(n);
    }

    static final java.util.Map<String, String> TRAP_PLURALS = java.util.Map.of(
        "SNARE", "snares", "DEADFALL", "deadfalls", "PIT", "covered pits", "FISH_TRAP", "fish traps",
        "CAGE", "cage traps", "NET", "nets", "BIRD_NET", "bird nets");

    /**
     * HOW MANY OF THE SETS ASKED FOR CAN BE BUILT FROM WHAT IS IN REACH (#1166), without building any. Read ahead of
     * the clock so the act takes as many sets' time as it will actually make. The same bills, in the same order of
     * preference, that building spends; a made water trap carried counts as one set each.
     */
    @Transactional(readOnly = true)
    public int setsThatCanBeBuilt(UUID chronicle, String actionText, int asked) {
        String kind = trapKindIn(actionText.toLowerCase(java.util.Locale.ROOT));
        java.util.Map<String, Integer> have = new java.util.HashMap<>();
        for (java.util.List<PhysicalItemService.Need> way : TRAP_BILLS.get(kind))
            for (PhysicalItemService.Need n : way) have.computeIfAbsent(n.anyOf().get(0), k -> items.howManyInReach(chronicle, k));
        int made = 0;
        if (kind.equals("FISH_TRAP")) for (String key : WHOLE_WATER_TRAPS) made += items.howManyInReach(chronicle, key);
        while (made < asked) {
            boolean built = false;
            for (java.util.List<PhysicalItemService.Need> way : TRAP_BILLS.get(kind)) {
                boolean all = true;
                for (PhysicalItemService.Need n : way) if (have.get(n.anyOf().get(0)) < n.count()) { all = false; break; }
                if (!all) continue;
                for (PhysicalItemService.Need n : way) have.merge(n.anyOf().get(0), -n.count(), Integer::sum);
                built = true;
                break;
            }
            if (!built) break;
            made++;
        }
        return Math.min(made, asked);
    }

    private EncounterResult placeOne(UUID chronicle, UUID chunk, Instant at, String actionText, double placement) {
        String v = actionText.toLowerCase(java.util.Locale.ROOT);
        String kind = trapKindIn(v);
        // What this set actually cost, recorded so the lift can return it (#37, V418). Filled by `spend`,
        // which consumes and remembers in one step — the branches below short-circuit, so whichever recipe
        // succeeds is the only one that writes here.
        java.util.List<String> spent = new java.util.ArrayList<>();
        // A WATER TRAP WANTS WATER (#923). A fish trap set on dry ground was accepted and then sat there forever,
        // because the check reads the aquatic species of this ground and found none. Say so now, before anything
        // is spent — the same list the check will read, so the two can never disagree.
        if (kind.equals("FISH_TRAP") && aquaticSpeciesAt(chunk).isEmpty())
            return new EncounterResult("FAILED", "There is no water here that holds anything a trap could take. A fish trap wants a stream, a pool or a shore.");
        // A TRAP ALREADY MADE IS SET, NOT REBUILT (#923). `set a crayfish trap` with a crafted Crayfish trap in the
        // pack answered "you do not have what a trap of that kind needs", because setting only knew how to build
        // a trap on the spot from rods. A made trap is the whole reason to make one: it is lowered in as it is.
        String whole = null;
        if (kind.equals("FISH_TRAP")) {
            String named = null;
            for (String key : WHOLE_WATER_TRAPS)
                if (com.devosphere.draugr.narration.Words.names(v, key)) { named = key; break; }
            // "fish trap" is also the family word a trap is BUILT under (`build a fish trap` weaves one from rods
            // on the spot), so only a distinctly named made trap is refused for want of carrying one.
            boolean building = v.matches(".*\\b(build|weave|make)\\b.*");
            if (named != null && items.hasAtLeast(chronicle, named, 1) && !(building && named.equals("fish_trap"))) whole = named;
            else if (named != null && !named.equals("fish_trap"))
                return new EncounterResult("FAILED", "You carry no " + key2name(named).toLowerCase(java.util.Locale.ROOT)
                    + " to set. Make one first, or set one you have.");
            else if (!building) for (String key : WHOLE_WATER_TRAPS) if (items.hasAtLeast(chronicle, key, 1)) { whole = key; break; }
        }
        // Every trap costs real material to build.
        boolean built = whole != null ? spend(chronicle, whole, at, spent) : buildFromTheBill(chronicle, kind, at, spent);
        if (!built) return new EncounterResult("FAILED", "You work at it for a while, but you do not have what "
            + TRAP_NAMES.get(kind) + " needs. " + items.sayTheBill(chronicle, TRAP_NAMES.get(kind), TRAP_BILLS.get(kind), null)[1]);

        // Bait it too, if the chronicle carries something and says so.
        String bait = null;
        if (v.contains("bait") || v.contains("bait it") || v.contains("with meat") || v.contains("with berries")) {
            for (java.util.Map<String,Object> b : jdbc.queryForList("SELECT item_key FROM bait_profile ORDER BY potency DESC")) {
                String key = (String) b.get("item_key");
                if (items.hasAtLeast(chronicle,key,1) && items.consumeOne(chronicle,key,at)) { bait = key; break; }
            }
        }
        UUID trap = UUID.randomUUID();
        String label = whole != null ? key2name(whole)
            : switch (kind) { case "DEADFALL" -> "Deadfall trap"; case "PIT" -> "Covered pit"; case "FISH_TRAP" -> "Woven fish trap"; case "CAGE" -> "Woven cage trap"; default -> "Set snare"; };
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'TRAP',?,?)", trap, label, chunk);
        // WRITE DOWN WHAT IT WAS BUILT FROM (#37, V418), so lifting it can give those back and nothing else.
        // A SNARE can be built three ways — two plant fibre, one pre-made loop, or wire and a trigger — so a
        // lift that guessed "plant fibre" would quietly TRANSFORM one catalogue item into another. That is
        // matter from nothing wearing a different hat.
        jdbc.update("INSERT INTO placed_trap (object_id,chunk_id,trap_kind,set_by,set_at,baited_with,built_from,placement_share) VALUES (?,?,?,?,?,?,?,?)",
            trap, chunk, kind, chronicle, Timestamp.from(at), bait,
            spent.isEmpty() ? null : spent.toArray(new String[0]), Math.max(0.0, Math.min(0.40, placement)));
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'TRAP_SET',jsonb_build_object('kind',?))", trap, Timestamp.from(at), kind);
        if (whole != null)
            return new EncounterResult("SUCCEEDED","You lower the " + label.toLowerCase() + " into the water" + (bait != null ? ", baited," : "")
                + " and weight it where the bottom is still. It is out of your pack and in the water now, and will fish while you are gone.");
        return new EncounterResult("SUCCEEDED","You build the " + label.toLowerCase() + " and set it across the run" + (bait != null ? ", baited" : "") + ". It stands there after you have gone. What comes to it is not yours to decide.");
    }

    /**
     * Water traps that are made whole elsewhere and carried to the water (#923), most specific first so a named
     * one is found before the family word. Set as they are, emptied when checked, and lifted out whole — a woven
     * funnel is not cut out of the run like a snare.
     */
    static final java.util.List<String> WHOLE_WATER_TRAPS = java.util.List.of("crayfish_trap", "basket_fish_trap", "fish_trap");

    /** wildlife_species.size_tier, smallest first. An unknown tier ranks above all of them — nothing admits it. */
    private static final java.util.List<String> SIZE_TIERS = java.util.List.of("TINY", "SMALL", "MEDIUM", "LARGE", "HUGE");

    static int sizeRank(String tier) {
        int i = tier == null ? -1 : SIZE_TIERS.indexOf(tier);
        return i < 0 ? SIZE_TIERS.size() : i;
    }

    /**
     * Whether a funnel trap cut for a quarry of {@code quarryTier} lets in an animal of {@code tier} (#908): its
     * own size and one above, never more. A crayfish (TINY) trap takes minnows, dace and perch; not a carp.
     */
    static boolean throatAdmits(String quarryTier, String tier) {
        int q = sizeRank(quarryTier), t = sizeRank(tier);
        return q < SIZE_TIERS.size() && t <= q + 1;
    }

    private String key2name(String key) {
        String name = jdbc.query("SELECT display_name FROM item_definition WHERE item_key=?", rs -> rs.next() ? rs.getString(1) : null, key);
        return name != null ? name : key.replace('_', ' ');
    }

    /** The water life this ground holds — the one list fishing, setting a water trap and checking one all read. */
    private java.util.List<String> aquaticSpeciesAt(UUID chunk) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, chunk);
        return jdbc.queryForList("SELECT species_key FROM wildlife_species WHERE movement_class='AQUATIC' AND biome_affinity ILIKE ? ORDER BY species_key", String.class, "%"+biome+"%");
    }

    /**
     * The water species the words name (#908), read through the one species-name reader so plurals and the last
     * word of a two-word key ("trout" for river_trout) are heard. "fish" itself names no species, so `fish for
     * crayfish` names crayfish and only crayfish. Empty when nothing is named — fish for whatever is there.
     */
    private java.util.List<String> namedAquaticSpecies(String v) {
        java.util.List<String> named = new java.util.ArrayList<>();
        for (String key : jdbc.queryForList("SELECT species_key FROM wildlife_species WHERE movement_class='AQUATIC' ORDER BY species_key", String.class))
            if (PhysicalItemService.saidAsASpeciesName(v, key)) named.add(key);
        return named;
    }

    /** A whole made trap the set was built from, if it was one (#923) — it comes back whole, not frayed. */
    private static String wholeTrapIn(String[] built) {
        if (built == null || built.length != 1) return null;
        return WHOLE_WATER_TRAPS.contains(built[0]) ? built[0] : null;
    }

    /** Consume one of an item AND remember that it went into the set, so the lift can give it back (#37, V418). */
    private boolean spend(UUID chronicle, String itemKey, Instant at, java.util.List<String> spent) {
        if (!items.consumeOne(chronicle, itemKey, at)) return false;
        spent.add(itemKey);
        return true;
    }

    /**
     * The trap line, as a line (#37).
     *
     * <p><b>The line had no existence as a line.</b> Every question about it was answered about something else,
     * and two of them were answered by ACTING:
     *
     * <pre>
     *   how many traps have I set    -&gt; SET_TRAP — it tried to BUILD ANOTHER ONE
     *   did anything come to my snare -&gt; SNARE   — it tried to BUILD ANOTHER ONE
     *   how many traps do I have     -&gt; "nothing by that name is here to count"  (the PACK)
     *   what did I catch             -&gt; the generic miss
     *   what is in my traps          -&gt; the generic miss
     *   how is the trap line         -&gt; the generic miss
     *   check my traps               -&gt; "There is nothing of yours standing here to check."
     * </pre>
     *
     * <p>The first two are the hardest form of this project's asking-is-not-doing family, because they do not
     * merely answer wrongly — they would CHANGE THE WORLD in reply to a question. They failed only for want of
     * cordage; with fibre in hand, asking how many traps you had set would have set another one.
     *
     * <p>And the last is true only of HERE. {@code checkTrap} is scoped to one chunk, while a trap line is by
     * definition spread over ground — so a trapper with six sets across the valley was told there was nothing.
     * This reads the whole line: what stands, where it stands relative to where you are, how long it has been
     * out, and what the line has taken. Strictly read-only; it is an answer, not an act.
     */
    @Transactional(readOnly = true)
    public EncounterResult trapLineStocktake(UUID chronicle, UUID chunk, Instant at) {
        return trapLineStocktake(chronicle, chunk, at, false);
    }

    /**
     * @param tallyFirst when the question was what the line has TAKEN rather than what stands, the take leads.
     *     "what did I catch" was answered with three sentences about where the sets are and the word "nothing"
     *     at the end — true, and not what was asked. Echo the player's question, not the fuller record.
     */
    @Transactional(readOnly = true)
    public EncounterResult trapLineStocktake(UUID chronicle, UUID chunk, Instant at, boolean tallyFirst) {
        // The age is measured against the SIMULATION clock, not the wall clock. set_at is written from simulated
        // time, so `now()` here would have reported a trap set this morning as months old — or unset.
        java.util.List<String> standing = jdbc.query(
            "SELECT pt.trap_kind, c.grid_x - here.grid_x AS dx, c.grid_y - here.grid_y AS dy, "
            + "       EXTRACT(EPOCH FROM (?::timestamptz - pt.set_at))/3600 AS hours "
            + "FROM placed_trap pt JOIN world_chunk c ON c.id=pt.chunk_id "
            + "CROSS JOIN (SELECT grid_x, grid_y FROM world_chunk WHERE id=?) here "
            + "WHERE pt.set_by=? AND NOT pt.sprung ORDER BY pt.set_at",
            (rs, i) -> {
                String kind = rs.getString(1).toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
                int dx = rs.getInt(2), dy = rs.getInt(3);
                String where = com.devosphere.draugr.world.Compass.of(dx, dy);
                int steps = Math.max(Math.abs(dx), Math.abs(dy));
                long hours = (long) rs.getDouble(4);
                // How long it has stood is the thing that decides whether it is worth walking to, so it belongs
                // in the answer. Said in the coarse words a person uses, not in a figure.
                String age = hours >= 48 ? ", out " + (hours / 24) + " days"
                           : hours >= 24 ? ", out since yesterday"
                           : hours >= 2 ? ", out " + hours + " hours"
                           : ", just set";
                return kind + (where == null ? " on this ground"
                     : " " + steps + (steps == 1 ? " chunk " : " chunks ") + where + " of here") + age;
            }, Timestamp.from(at), chunk, chronicle);

        // What the line has TAKEN. A sprung trap's row survives its object, so the catch is still on record —
        // which is the whole of what "what did I catch" is asking.
        java.util.List<String> taken = jdbc.queryForList(
            "SELECT caught_species FROM placed_trap WHERE set_by=? AND sprung AND caught_species IS NOT NULL "
            + "ORDER BY checked_at DESC NULLS LAST LIMIT 5", String.class, chronicle);

        String sets = standing.isEmpty()
            ? "You have nothing set. No trap of yours stands anywhere."
            : (standing.size() == 1 ? "One set of yours stands: " : standing.size() + " sets of yours stand: ")
              + String.join(", ", standing) + ".";

        String tally;
        if (taken.isEmpty()) tally = standing.isEmpty()
            ? "Nothing has ever come to anything of yours."
            : "Nothing has come to any of them yet.";
        else {
            java.util.List<String> named = new java.util.ArrayList<>();
            for (String t : taken) named.add(display(t));
            tally = (named.size() == 1 ? "Your line has taken one animal so far: " : "Your line has taken: ")
                  + String.join(", ", named) + ".";
        }

        String said = tallyFirst ? tally + " " + sets : sets + " " + tally;
        return new EncounterResult(standing.isEmpty() && taken.isEmpty() ? "PARTIAL" : "SUCCEEDED", said);
    }

    /** How many sets of this Chronicle's stand anywhere in the world — for an honest empty answer here. */
    @Transactional(readOnly = true)
    public int setsStandingElsewhere(UUID chronicle, UUID chunk) {
        Integer n = jdbc.queryForObject(
            "SELECT count(*) FROM placed_trap WHERE set_by=? AND NOT sprung AND chunk_id<>?", Integer.class, chronicle, chunk);
        return n == null ? 0 : n;
    }

    /**
     * Lift a trap you set, and recover what it was made of (#37, V418).
     *
     * <p>Measured before this existed: {@code take up the snare} answered <em>"The trap stands as you left
     * it."</em> The player asked to REMOVE it and was told it was still standing. That is a recorded member of
     * this project's asking-is-not-doing family — it was once worse, WORKING the snare when the player asked to
     * remove it, and the fix made it report instead of act. Reporting is better than the wrong act and is still
     * not the act: a trapper lifts a set to move the line, and there was no way to do it at all.
     *
     * <p><b>Recovery is always a net loss, by construction.</b> It returns the components {@code built_from}
     * recorded at set time, minus one for the wear of cutting the set out — so it can give back only what was
     * actually spent, and never all of it. That is honest about frayed cordage and incapable of adding matter,
     * which this project's conservation rule forbids: a better process means better RECOVERY, never more matter.
     *
     * <p>A trap set before V418 has no record of its components. That is read as nothing recoverable and said
     * plainly, rather than guessed — a SNARE can be built from fibre, a pre-made loop, or wire and a trigger,
     * and handing back the wrong one would transform one catalogue item into another.
     */
    @Transactional
    public EncounterResult liftTrap(UUID chronicle, UUID chunk, Instant at) {
        java.util.Map<String,Object> trap = jdbc.query(
            "SELECT object_id, trap_kind, built_from, holding_species FROM placed_trap WHERE chunk_id=? AND set_by=? AND NOT sprung "
            + "ORDER BY set_at LIMIT 1 FOR UPDATE",
            rs -> {
                if (!rs.next()) return null;
                java.sql.Array a = rs.getArray(3);
                java.util.Map<String,Object> m = new java.util.HashMap<>();
                m.put("id", rs.getObject(1, UUID.class));
                m.put("kind", rs.getString(2));
                m.put("built", a == null ? null : (String[]) a.getArray());
                m.put("held", rs.getString(4));
                return m;
            }, chunk, chronicle);
        if (trap == null)
            return new EncounterResult("FAILED", "You have nothing of your own standing here to take up.");

        // A SET THAT IS HOLDING SOMETHING IS LIFTED WITH ITS CATCH (#1026). Since V493 a trap can hold a catch
        // it has not yet given up, and lifting one used to spring it with the hold still written down — which
        // a_sprung_trap_holds_nothing rightly refuses. Nobody takes up a snare and leaves the hare in the run:
        // the catch comes out first, exactly as emptying would give it, and then the set comes up.
        String held = (String) trap.get("held");
        String dressed = held == null ? null : takeTheCatch(chronicle, chunk, (String) trap.get("kind"), held, at);
        EncounterResult lifted = liftTheSet(chronicle, at, trap);
        return held == null ? lifted
            : new EncounterResult(lifted.outcome(), "You take the " + display(held) + " out of it first." + dressed + " " + lifted.narration());
    }

    private EncounterResult liftTheSet(UUID chronicle, Instant at, java.util.Map<String,Object> trap) {
        UUID trapId = (UUID) trap.get("id");
        String kind = String.valueOf(trap.get("kind")).toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        String[] built = (String[]) trap.get("built");

        // Take the set out of the world first, so the act is done whether or not anything comes back with it.
        // The hold is cleared in the same write (and recorded as what it caught), so the set is never sprung
        // and holding at once.
        jdbc.update("UPDATE placed_trap SET sprung=true, checked_at=?, caught_species=COALESCE(holding_species, caught_species), "
            + "holding_species=NULL, held_since=NULL WHERE object_id=?", Timestamp.from(at), trapId);
        jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED', destroyed_at=?, "
            + "destroyed_location_id=current_location_id, destroyed_cause='TRAP_LIFTED', current_location_id=NULL "
            + "WHERE id=?", Timestamp.from(at), trapId);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) "
            + "VALUES (?,?,'TRAP_LIFTED',jsonb_build_object('kind',?))", trapId, Timestamp.from(at), kind);

        // A made water trap is lifted out whole (#923): there is no cordage to cut, so nothing is worn away by it.
        String wholeTrap = wholeTrapIn(built);
        if (wholeTrap != null) {
            String name = key2name(wholeTrap);
            items.createCarriedItem(chronicle, wholeTrap, name, at, "RECOVERED_FROM_TRAP");
            return new EncounterResult("SUCCEEDED", "You haul the " + name.toLowerCase(java.util.Locale.ROOT)
                + " up out of the water, streaming, and take it back into your pack whole.");
        }
        if (built == null || built.length == 0)
            return new EncounterResult("SUCCEEDED", "You cut the " + kind + " out of the run and coil what is "
                + "left of it. Nothing of it is worth carrying — you set this one before you were keeping count "
                + "of what went into it.");

        // All but one: the last is the wear of cutting it out. A single-component set gives nothing back, which
        // is the honest answer for a trap that was one piece of cordage.
        java.util.List<String> recovered = new java.util.ArrayList<>();
        for (int i = 0; i < built.length - 1; i++) {
            String key = built[i];
            String name = jdbc.query("SELECT display_name FROM item_definition WHERE item_key=?",
                rs -> rs.next() ? rs.getString(1) : null, key);
            if (name == null) continue;
            items.createCarriedItem(chronicle, key, name, at, "RECOVERED_FROM_TRAP");
            recovered.add(name.toLowerCase(java.util.Locale.ROOT));
        }
        if (recovered.isEmpty())
            return new EncounterResult("SUCCEEDED", "You cut the " + kind + " out of the run. What held it is "
                + "frayed through and worth nothing now — a set this light does not come back twice.");
        return new EncounterResult("SUCCEEDED", "You cut the " + kind + " out of the run and work "
            + String.join(" and ", recovered) + " free of it. The rest is frayed past use and stays where it "
            + "fell. The run is open again, and your line can go somewhere better.");
    }

    /**
     * Check a trap the chronicle has left standing. A trap that has been out long
     * enough, in ground where something suitable moves, may have caught.
     */
    @Transactional
    public EncounterResult checkTrap(UUID chronicle, UUID chunk, UUID action, Instant at) {
        return checkTrap(chronicle, chunk, action, at, null);
    }

    /**
     * CHECK WHAT WAS ASKED, NOT THE OLDEST SET (#1161). Chronicle 60 had three snares standing at its camp and said
     * "Check all the snares." This selected {@code ORDER BY set_at LIMIT 1} and never read the sentence, so the
     * oldest set was looked at, said "Nothing has come to it yet", and the two newer sets, four hours out, were
     * never settled at all — and every check after that found the same old set first.
     *
     * <p>The sentence now chooses, through {@link #whichSets}: the whole line here for "all", "every", "each" or a
     * plural; a set of the KIND named; the newest, the oldest, or the other one; and otherwise one set — a catch
     * nobody has seen yet before anything else, then the one looked at least lately, so no old empty
     * set can stand in front of the others for good. Each set is settled exactly as one always was
     * ({@link #lookAtOneSet}), keyed on the trap and the hour, so looking along the line twice rolls nothing twice.
     */
    @Transactional
    public EncounterResult checkTrap(UUID chronicle, UUID chunk, UUID action, Instant at, String text) {
        java.util.List<java.util.Map<String,Object>> standing = jdbc.query(
            // POTENCY IS A NUMBER AND IT WAS ONLY EVER AN ORDER BY (#1026). bait_profile prices every bait it
            // lists — game meat 25, fish 20, fowl 18, berries 15 — and the only thing any code did with that
            // column was sort by it to pick the strongest. What a bait is WORTH is now what it is worth.
            "SELECT object_id,trap_kind,set_at,baited_with,built_from,holding_species, " +
            " (SELECT bp.potency FROM bait_profile bp WHERE bp.item_key=placed_trap.baited_with) AS bait_potency " +
            " , checked_at, held_since, placement_share " +
            "FROM placed_trap WHERE chunk_id=? AND NOT sprung ORDER BY set_at, object_id FOR UPDATE",
            (rs, row) -> {
                java.util.Map<String,Object> m = new java.util.HashMap<>();
                m.put("id", rs.getObject(1, UUID.class)); m.put("kind", rs.getString(2)); m.put("set_at", rs.getTimestamp(3).toInstant());
                // COLUMN FOUR, WHICH NOTHING READ (#1026). baited_with was selected here and stepped over —
                // the mapper took 1, 2, 3, 5 and 6 — so setTrap consumed a real worm out of the pack, wrote
                // it down, told the player the set was "baited", and the bait improved nothing whatever.
                m.put("bait", rs.getString(4));
                java.sql.Array a = rs.getArray(5);
                m.put("whole", a == null ? null : wholeTrapIn((String[]) a.getArray()));
                m.put("held", rs.getString(6));
                int potency = rs.getInt(7);
                m.put("potency", rs.wasNull() ? 0 : potency);
                Timestamp checked = rs.getTimestamp(8);
                m.put("checked_at", checked == null ? null : checked.toInstant());
                Timestamp heldSince = rs.getTimestamp(9);
                m.put("held_since", heldSince == null ? null : heldSince.toInstant());
                m.put("placement", rs.getDouble(10));
                return m;
            }, chunk);
        if (standing.isEmpty()) {
            // "Nothing standing here" is TRUE OF HERE and was being offered as the whole answer, to a trapper
            // whose line might be spread over half a valley. If anything of theirs stands anywhere else, say so
            // — walking to the wrong chunk and being told you have no traps is the kind of answer that makes a
            // player believe the game lost them.
            int elsewhere = setsStandingElsewhere(chronicle, chunk);
            return new EncounterResult("FAILED", elsewhere == 0
                ? "There is nothing of yours standing here to check, and nothing of yours standing anywhere else either."
                : "There is nothing of yours standing here to check — but " + (elsewhere == 1 ? "one set of yours stands" : elsewhere + " sets of yours stand")
                  + " on other ground. Ask after your trap line to be told where.");
        }
        String v = text == null ? "" : text.toLowerCase(java.util.Locale.ROOT);
        String kindAsked = kindNamedIn(v);
        java.util.List<java.util.Map<String,Object>> ofThatKind = kindAsked == null ? standing
            : standing.stream().filter(t -> kindAsked.equals(t.get("kind"))).toList();
        if (ofThatKind.isEmpty())
            return new EncounterResult("FAILED", "You have no " + kindName(kindAsked) + " standing here. What stands here of yours is "
                + inAList(standing.stream().map(t -> "a " + kindName((String) t.get("kind"))).distinct().toList()) + ".");
        java.util.List<java.util.Map<String,Object>> chosen = whichSets(v, ofThatKind);
        if (chosen.size() == 1) return lookAtOneSet(chosen.get(0), chunk, at);
        StringBuilder said = new StringBuilder("You go along all " + chosen.size() + " of your sets here, oldest first.");
        for (int i = 0; i < chosen.size(); i++) {
            java.util.Map<String,Object> t = chosen.get(i);
            said.append(i == 0 ? " First, the " : i == chosen.size() - 1 ? " Last, the " : " Then the ")
                .append(kindName((String) t.get("kind"))).append(" set ").append(howLongAgo((Instant) t.get("set_at"), at)).append(". ")
                .append(lookAtOneSet(t, chunk, at).narration());
        }
        return new EncounterResult("PARTIAL", said.toString());
    }

    private static final java.util.regex.Pattern THE_WHOLE_LINE = java.util.regex.Pattern.compile(
        "\\b(?:all|every|each|both)\\b|\\b(?:snares|traps|sets|deadfalls|pits|nets|cages)\\b");
    private static final java.util.regex.Pattern THE_NEWEST = java.util.regex.Pattern.compile("\\b(?:newest|latest|newer|most recent|last one|one i (?:just )?set last)\\b");
    private static final java.util.regex.Pattern THE_OLDEST = java.util.regex.Pattern.compile("\\b(?:oldest|older|first one|earliest)\\b");
    private static final java.util.regex.Pattern THE_OTHER = java.util.regex.Pattern.compile("\\b(?:other|another|next)\\b");

    /**
     * Which of the sets standing here a sentence means (#1161). Pure over the sentence and the rows, which arrive
     * oldest first: the whole line, the newest, the oldest, the other one, or by default one set — a catch not
     * yet seen before anything else, then the one looked at least lately, then the oldest.
     */
    static java.util.List<java.util.Map<String,Object>> whichSets(String v, java.util.List<java.util.Map<String,Object>> sets) {
        if (sets.size() <= 1) return sets;
        if (THE_WHOLE_LINE.matcher(v).find()) return sets;
        if (THE_NEWEST.matcher(v).find()) return java.util.List.of(sets.get(sets.size() - 1));
        if (THE_OLDEST.matcher(v).find()) return java.util.List.of(sets.get(0));
        java.util.Comparator<java.util.Map<String,Object>> lookedAtLeastLately = java.util.Comparator.comparing(
            (java.util.Map<String,Object> t) -> (Instant) t.get("checked_at"), java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder()));
        java.util.List<java.util.Map<String,Object>> pool = sets;
        if (THE_OTHER.matcher(v).find()) {
            // "the other one" is any but the one last looked at, which is what the speaker has just seen.
            java.util.Map<String,Object> lastSeen = sets.stream().filter(t -> t.get("checked_at") != null)
                .max(java.util.Comparator.comparing(t -> (Instant) t.get("checked_at"))).orElse(null);
            if (lastSeen != null) pool = sets.stream().filter(t -> t != lastSeen).toList();
        }
        return java.util.List.of(pool.stream().sorted(java.util.Comparator
            .comparing((java.util.Map<String,Object> t) -> !aCatchNotYetSeen(t))
            .thenComparing(lookedAtLeastLately)).findFirst().orElse(sets.get(0)));
    }

    /** A set holding something nobody has looked at since it was caught: that is news, and comes first (#1161). */
    private static boolean aCatchNotYetSeen(java.util.Map<String,Object> t) {
        Instant held = (Instant) t.get("held_since"), seen = (Instant) t.get("checked_at");
        return t.get("held") != null && (seen == null || held == null || seen.isBefore(held));
    }

    /** The trap_kind a sentence names, or null (#1161). The longer names are asked first: a bird net is a net. */
    static String kindNamedIn(String v) {
        if (v == null) return null;
        if (v.contains("bird net")) return "BIRD_NET";
        if (v.matches("(?s).*\\b(?:fish|crayfish|eel|funnel|basket) traps?\\b.*")) return "FISH_TRAP";
        if (v.matches("(?s).*\\bcage(?: traps?)?s?\\b.*")) return "CAGE";
        if (v.matches("(?s).*\\bdeadfalls?\\b.*")) return "DEADFALL";
        if (v.matches("(?s).*\\bpits?(?: traps?)?\\b.*")) return "PIT";
        if (v.matches("(?s).*\\bsnares?\\b.*")) return "SNARE";
        if (v.matches("(?s).*\\bnets?\\b.*")) return "NET";
        return null;
    }

    static String inAList(java.util.List<String> names) {
        if (names.size() <= 1) return names.isEmpty() ? "" : names.get(0);
        return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1);
    }

    static String kindName(String kind) {
        return kind == null ? "trap" : switch (kind) {
            case "DEADFALL" -> "deadfall"; case "PIT" -> "pit trap"; case "FISH_TRAP" -> "fish trap";
            case "CAGE" -> "cage trap"; case "NET" -> "net"; case "BIRD_NET" -> "bird net"; default -> "snare";
        };
    }

    static String howLongAgo(Instant setAt, Instant at) {
        long h = Duration.between(setAt, at).toHours();
        if (h < 1) return "within the hour";
        if (h == 1) return "an hour ago";
        if (h < 48) return h + " hours ago";
        return (h / 24) + " days ago";
    }

    /** One set, looked at and settled as a set always was (#1026); the choosing is {@link #checkTrap}'s (#1161). */
    private EncounterResult lookAtOneSet(java.util.Map<String,Object> trap, UUID chunk, Instant at) {
        // A SET ALREADY HOLDING SOMETHING IS LOOKED AT, NOT RE-ROLLED (#1026). The catch is written down, so a
        // second look sees the same animal the first did. Re-drawing here would narrate a different species (or
        // an empty trap) while the record still held the first one — the look and the world disagreeing.
        if (trap != null && trap.get("held") != null) {
            jdbc.update("UPDATE placed_trap SET checked_at=? WHERE object_id=?", Timestamp.from(at), trap.get("id"));
            return new EncounterResult("PARTIAL", theTrapIsHolding((String) trap.get("kind"), (String) trap.get("held"), (String) trap.get("whole")));
        }
        Instant setAt = (Instant) trap.get("set_at");
        UUID trapId = (UUID) trap.get("id");
        long hoursOut = Duration.between(setAt, at).toHours();
        if (hoursOut < 2) {
            // Looked at, so marked as looked at (#1161): the default choice goes to the set seen least lately.
            jdbc.update("UPDATE placed_trap SET checked_at=? WHERE object_id=?", Timestamp.from(at), trapId);
            return new EncounterResult("PARTIAL","The trap stands as you left it. Not enough time has passed for anything to have found it.");
        }

        String kind = (String) trap.get("kind");
        // THE MEDIUM THE SET WORKS IN (#1026). A staked NET takes from the water where there is water to
        // stake it in and from the ground where there is not, which is what a net actually does — the same
        // mesh across a shallows or across a run. BIRD_NET is always the air.
        boolean aerial = "BIRD_NET".equals(kind);
        boolean aquatic = "FISH_TRAP".equals(kind)
            || ("NET".equals(kind) && !aquaticSpeciesAt(chunk).isEmpty());
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, chunk);
        java.util.List<String> prey = jdbc.queryForList(
            // WHAT A TRAP CAN CATCH IS WHAT MOVES THROUGH ITS MEDIUM (#1026). This asked two questions —
            // water or not-water — so every land set drew from TERRESTRIAL and AERIAL together. That is fair
            // for a snare or a pit, which a low bird can walk into, but it meant a net rigged overhead had no
            // way to be a bird net: it would have taken jerboas out of the air.
            //
            // Three media now. A BIRD_NET draws only from what flies; a fish trap or staked water net only
            // from what swims; the ground sets keep the mixed draw they had, which is the honest one for them.
            aquatic ? "SELECT species_key FROM wildlife_species WHERE movement_class='AQUATIC' AND biome_affinity ILIKE ? ORDER BY species_key"
                    : aerial ? "SELECT species_key FROM wildlife_species WHERE size_tier IN ('TINY','SMALL','MEDIUM') AND movement_class='AERIAL' AND biome_affinity ILIKE ? AND wildlife_abroad(species_key) ORDER BY species_key"
                    : "SELECT species_key FROM wildlife_species WHERE size_tier IN ('TINY','SMALL','MEDIUM') AND movement_class IN ('TERRESTRIAL','AERIAL') AND biome_affinity ILIKE ? AND wildlife_abroad(species_key) ORDER BY species_key",
            String.class, "%"+biome+"%");
        // A MADE TRAP FISHES FOR WHAT IT WAS MADE FOR (#908). A crayfish trap — "a small funnel trap for crayfish
        // and small fish" (V218) — drew from every water species of the biome, so at a wetland it came up with a
        // carp, a pike or a sturgeon as often as a crayfish. Two things a funnel trap really does: its throat is
        // cut for its quarry, so nothing much bigger than that can get in; and what it is baited and shaped for
        // is what mostly walks into it. Both read from the catalogue — the quarry is whatever species the trap's
        // own name names, the throat is that species' size tier and one above it — so a trap named for no species
        // (fish trap, basket fish trap, a funnel woven on the spot) fishes the whole water exactly as before.
        String wholeTrap = (String) trap.get("whole");
        java.util.List<String> quarry = java.util.List.of();
        if (aquatic && wholeTrap != null && !prey.isEmpty()) {
            String trapName = key2name(wholeTrap);
            java.util.Map<String,String> tierOf = new java.util.HashMap<>();
            jdbc.query("SELECT species_key, size_tier FROM wildlife_species WHERE movement_class='AQUATIC'",
                rs -> { tierOf.put(rs.getString(1), rs.getString(2)); });
            java.util.List<String> named = new java.util.ArrayList<>();
            for (String key : tierOf.keySet()) if (PhysicalItemService.saidAsASpeciesName(trapName, key)) named.add(key);
            if (!named.isEmpty()) {
                String widest = named.stream().map(tierOf::get).max(java.util.Comparator.comparingInt(WildlifeEncounterService::sizeRank)).orElse(null);
                java.util.List<String> admitted = new java.util.ArrayList<>();
                for (String p : prey) if (throatAdmits(widest, tierOf.get(p))) admitted.add(p);
                prey = admitted;
                quarry = named.stream().filter(prey::contains).sorted().toList();
                if (prey.isEmpty()) return new EncounterResult("PARTIAL", "The " + trapName.toLowerCase(java.util.Locale.ROOT)
                    + " is untouched. Nothing in this water is small enough to go into it.");
            }
        }
        boolean baited = trap.get("bait") != null;
        int chance = placedWell(chanceOfACatch(hoursOut, baited ? ((Number) trap.getOrDefault("potency", 0)).intValue() : 0),
            trap.get("placement") == null ? 0.0 : ((Number) trap.get("placement")).doubleValue(), baited);
        // WHETHER IT HAS CAUGHT IS A FACT ABOUT THE TRAP, NOT ABOUT LOOKING AT IT (#1026).
        //
        // This drew on action.hashCode(), and every check is a NEW action — so each look was an independent
        // roll at a chance that climbs to 70%. A Chronicle standing over an aged snare could check it ten
        // times and have ten chances at it. The trap was not catching; the checking was.
        //
        // Keyed on the trap and the hour instead. Two looks in the same hour see the same trap in the same
        // state, because that is what looking twice at a thing does; an hour later the draw is new and the
        // chance is higher, because the trap has stood an hour longer. #1026 allows exactly this — "lazy
        // resolution on access is acceptable if equivalent to elapsed-time simulation and cannot be exploited
        // by repeatedly checking" — and the old key failed the second half of that sentence.
        if (!TrapDraw.hasCaught(trapId.toString(), hoursOut, chance)) {
            jdbc.update("UPDATE placed_trap SET checked_at=? WHERE object_id=?", Timestamp.from(at), trapId);
            return new EncounterResult("PARTIAL","The trap is exactly as you set it. Nothing has come to it yet.");
        }
        // Half of what a made trap takes is its quarry, when its quarry lives here; the rest is whatever else the
        // throat lets in — a crayfish trap does take the odd minnow or dace, and that is honest bycatch.
        // Keyed on the trap and the hour for the same reason as the chance above (#1026): WHAT walked into a
        // trap is a fact about the trap, and must not be redrawn by the act of looking at it.
        // EXTRACTED TO TrapDraw FOR #1051. The arithmetic is unchanged -- same seed, same bit slices, same
        // answers -- but it was only reachable by setting a trap, advancing a clock and reading a row back,
        // so the only way to hold its PROPORTIONS to account was a sixty-round loop through the database
        // asserting a share. That test failed 2.08% of CI runs by construction. TrapDraw.quarryShare is the
        // closed form instead, and TrapDrawTest sweeps four hundred thousand draws with no database at all.
        String caught = TrapDraw.caught(quarry, prey, trapId.toString(), hoursOut);
        // LOOKING IS NOT TAKING (#1026). This harvested on sight: it created the carried yield, marked the
        // trap sprung and destroyed its object, all inside the act of CHECKING. So there was no such thing as
        // a trap holding something — you could not look without taking, and you could not take without the
        // looking having conjured it.
        //
        // The catch is WRITTEN DOWN instead. V493 gave placed_trap holding_species and held_since, so the
        // thing in the trap now exists in the world whether or not anyone is standing over it, and the
        // harvest below is a separate act against recorded state rather than a fresh roll.
        // AND THE BAIT GOES WITH IT (#1026). Whatever walked in ate it or carried it off, so the set is
        // unbaited from this moment — which is what gives rebaiting something to do and makes the reset act
        // more than a cost card. Cleared in the same statement that records the catch.
        jdbc.update("UPDATE placed_trap SET checked_at=?, holding_species=?, held_since=COALESCE(held_since,?), " +
                    " baited_with=NULL WHERE object_id=? AND holding_species IS NULL",
            Timestamp.from(at), caught, Timestamp.from(at), trapId);
        return new EncounterResult("PARTIAL", theTrapIsHolding(kind, caught, wholeTrap));
    }

    /**
     * The catch, out of the set and into the pack — the one place a held catch becomes carried goods, for emptying
     * and for lifting alike. Returns the sentence that SAYS so, leading space included (#1155).
     *
     * <p>A catch is DRESSED AT THE SET, and the narration has to say it. Chronicle 60 emptied a snare holding a
     * wolverine and was told only "You take the wolverine out of the set", while its meat and pelt went silently
     * into the pack. So it went looking for the animal to butcher, twice, and lost twenty minutes being told it had
     * searched the ground. The other honest answer, handing back a whole carcass to butcher, is not open here: a
     * wildlife_carcass needs the population it came from (V23, NOT NULL) and a trap's catch is drawn from the
     * catalogue, not a herd, so it would mean inventing a herd for every snare. Dressing a small catch where it
     * lies is also what a trapper does.
     *
     * <p>And a toxic catch is not food (#V173), as harvesting a carcass already knew: the trap path handed over
     * raw meat from a newt the carcass path would have refused. A body protected by its cognition profile (#110)
     * is not taken apart at all.
     */
    private String takeTheCatch(UUID chronicle, UUID chunk, String kind, String caught, Instant at) {
        if (Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM cognition_profile WHERE species_key=? AND remains_protected)", Boolean.class, caught)))
            return " Your hands stop over it. This was someone, and nothing of it is yours to take; you leave the body by the set.";
        boolean water = "FISH_TRAP".equals(kind) || "NET".equals(kind) && !aquaticSpeciesAt(chunk).isEmpty();
        boolean toxic = isToxicSpecies(caught);
        java.util.LinkedHashMap<String,Integer> took = new java.util.LinkedHashMap<>();
        String portion = toxic ? null : portionFromATrap(caught, water);
        if (portion != null) {
            String name = key2name(portion);
            UUID meat = items.createCarriedItem(chronicle, portion, name, at, "TAKEN_FROM_TRAP"); food.registerRaw(meat, at);
            took.merge(name.toLowerCase(java.util.Locale.ROOT), 1, Integer::sum);
        }
        takeSpeciesDrops(chronicle, caught, at, null, took);
        if (took.isEmpty() && !toxic) return tooLittleToDress(caught);
        return whatTheCatchGave(water, toxic, took);
    }

    /**
     * WHAT FLESH A TRAPPED CATCH GIVES, BY WHAT IT IS (#1168). Every catch that was not a fish became one portion of
     * raw game meat -- 650 g, the meal a hare gives -- so a cricket in a pit and an orb weaver in a snare each fed a
     * Chronicle like a rabbit. And a wood pigeon gave raw game meat AND, through its own drops, raw fowl: two meals
     * from one bird. Read from the species instead:
     * <ul>
     *   <li>a species whose own drops already include a food is fed by those, and no portion is added on top;</li>
     *   <li>an invertebrate is no portion of meat at all, and neither is anything TINY: a vole or a minnow has a
     *       mouthful on it, not a 650 g portion, and the catalogue holds nothing smaller to give honestly;</li>
     *   <li>a bird gives fowl, a fish gives fish, and anything else of a size to dress gives game meat.</li>
     * </ul>
     * Null when the catch is no portion. Larger catches still give one portion each, as before.
     */
    private String portionFromATrap(String caught, boolean water) {
        java.util.Map<String,Object> s = jdbc.query(
            "SELECT kingdom_class, size_tier, EXISTS(SELECT 1 FROM wildlife_drop d JOIN item_definition i ON i.item_key=d.item_key " +
            "        WHERE d.species_key=ws.species_key AND i.category='FOOD') FROM wildlife_species ws WHERE species_key=?",
            rs -> rs.next() ? java.util.Map.of("k", String.valueOf(rs.getString(1)), "s", String.valueOf(rs.getString(2)), "f", rs.getBoolean(3)) : null,
            caught);
        if (s == null) return water ? "raw_fish" : "raw_game_meat";
        return portionFor((String) s.get("k"), (String) s.get("s"), (Boolean) s.get("f"), water);
    }

    static final java.util.Set<String> INVERTEBRATES = java.util.Set.of("INSECTA", "ARACHNIDA", "ANNELIDA", "GASTROPODA", "BIVALVIA");

    /** The portion a trapped catch of this kind and size gives, or null for none (#1168). Pure. */
    static String portionFor(String kingdom, String size, boolean itsDropsFeed, boolean water) {
        if (itsDropsFeed || INVERTEBRATES.contains(kingdom) || "TINY".equals(size)) return null;
        if ("AVES".equals(kingdom)) return "raw_fowl_meat";
        if ("PISCES".equals(kingdom) || water) return "raw_fish";
        return "raw_game_meat";
    }

    /** Said of a catch with nothing on it to dress (#1168). */
    private String tooLittleToDress(String caught) {
        String kingdom = jdbc.query("SELECT kingdom_class FROM wildlife_species WHERE species_key=?", rs -> rs.next() ? rs.getString(1) : null, caught);
        return INVERTEBRATES.contains(kingdom)
            ? " It is a " + display(caught) + ", small enough to close a hand on: there is nothing on it to dress, and no meal "
              + "in it worth the carrying. You tip it out and let it go."
            : " There is too little on a " + display(caught) + " to dress for the pot: a mouthful, not a meal. You leave it.";
    }

    /** The dressing of a catch, said with what actually went into the pack (#1155). Pure. */
    static String whatTheCatchGave(boolean water, boolean toxic, java.util.Map<String,Integer> took) {
        java.util.List<String> said = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String,Integer> e : took.entrySet())
            said.add(e.getValue() == 1 ? e.getKey() : e.getValue() + " " + PhysicalItemService.pluralOf(e.getKey()));
        String list = said.isEmpty() ? null : said.size() == 1 ? said.get(0)
            : String.join(", ", said.subList(0, said.size() - 1)) + " and " + said.get(said.size() - 1);
        if (toxic)
            return list == null
                ? " You know its flesh for toxic and leave it with the rest of it. Nothing of this one is food, or worth carrying."
                : " You know its flesh for toxic and leave it, and keep only what is not flesh: " + list + ". Nothing of this one is food.";
        if (water)
            return " You kill it and stow it: " + list + " goes into your pack. It wants cleaning and cooking before it is a meal.";
        return " You dress it out where it lies, so what goes into your pack is what it gave: " + list
            + ". There is no carcass left to butcher; the meat wants cooking.";
    }

    /**
     * Why there is nothing to butcher, rather than a search of the ground (#1155). The usual reason a Chronicle
     * reaches for a carcass that is not there is that its own trap's catch was dressed when it was taken out, so
     * that is said by name when it is so.
     */
    private String nothingToButcherHere(UUID chronicle, UUID chunk, Instant at) {
        java.util.Map<String,Object> last = jdbc.query(
            "SELECT caught_species, trap_kind FROM placed_trap WHERE chunk_id=? AND set_by=? AND sprung " +
            "  AND caught_species IS NOT NULL AND checked_at <= ?::timestamptz AND checked_at > ?::timestamptz - INTERVAL '1 day' " +
            "ORDER BY checked_at DESC LIMIT 1",
            rs -> {
                if (!rs.next()) return null;
                java.util.Map<String,Object> m = new java.util.HashMap<>();
                m.put("species", rs.getString(1)); m.put("kind", rs.getString(2));
                return m;
            }, chunk, chronicle, Timestamp.from(at), Timestamp.from(at));
        if (last == null) return "There is no carcass here to butcher.";
        String set = String.valueOf(last.get("kind")).toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        return "There is no carcass here to butcher. The " + display((String) last.get("species")) + " you took from your "
            + set + " was dressed as you took it out, and what it gave is already in your pack.";
    }

    /** What a Chronicle sees when they come up on a trap that has caught something and not yet emptied it. */
    private String theTrapIsHolding(String kind, String caught, String wholeTrap) {
        String what = display(caught);
        return switch (kind) {
            case "FISH_TRAP" -> "The " + (wholeTrap != null ? key2name(wholeTrap).toLowerCase(java.util.Locale.ROOT) : "trap")
                + " is down and holding. A " + what + " is in it, turning against the withies. It will keep until you lift it.";
            case "BIRD_NET" -> "The net hangs where you set it, and a " + what + " is caught in the mesh, still now. "
                + "It will not come out on its own.";
            case "NET" -> "The net is holding. A " + what + " is tangled in it and has stopped fighting.";
            case "PIT" -> "The covering is broken in. A " + what + " is down in the pit and cannot get out of it.";
            case "DEADFALL" -> "The deadfall has fallen. A " + what + " lies under the weight of it.";
            case "CAGE" -> "The cage door is down and a " + what + " is shut inside, pressing at the bars.";
            default -> "The snare has drawn tight on a " + what + ", and it is still.";
        };
    }

    /**
     * LET A CATCH GO (#1163). Chronicle 60 said "Release the harpy from the snare without harming it" and was
     * answered by SNARE, which set a snare and charged twenty-five minutes, and the harpy stayed in the trap.
     *
     * <p><b>Whether it CAN be let go is the set's, and the game has already said so.</b> Its own narration for a held
     * catch is the truth to honour: a snare "has drawn tight on a harpy, and it is still", a deadfall "lies under
     * the weight of it" — those hold their catch dead, and a request to free it is answered by saying so, with
     * nothing changed and the catch left where it is to be taken out or left. A cage, a pit, a fish trap and a net
     * hold theirs alive ("pressing at the bars", "cannot get out", "turning against the withies", "stopped
     * fighting"), and those can be opened: the catch goes, and is not created anywhere or taken into the pack.
     *
     * <p>The set is left as an emptied one is left — sprung, standing, wanting resetting — so the reset act re-arms
     * it and nothing is built twice. Which set, when more than one holds something: the one holding the creature
     * named, else the kind of set named, else the one that has held its catch longest. Trap catches are drawn from
     * what moves through the ground and take nothing from a counted population, so letting one go gives nothing
     * back to one either.
     */
    @Transactional
    public EncounterResult releaseTheCatch(UUID chronicle, UUID chunk, Instant at, String text) {
        String v = text == null ? "" : text.toLowerCase(java.util.Locale.ROOT);
        java.util.List<java.util.Map<String,Object>> holding = jdbc.query(
            "SELECT object_id, trap_kind, holding_species, built_from FROM placed_trap " +
            " WHERE chunk_id=? AND holding_species IS NOT NULL AND NOT sprung ORDER BY held_since, object_id FOR UPDATE",
            (rs, row) -> {
                java.util.Map<String,Object> m = new java.util.HashMap<>();
                m.put("id", rs.getObject(1, UUID.class)); m.put("kind", rs.getString(2)); m.put("held", rs.getString(3));
                java.sql.Array a = rs.getArray(4);
                m.put("whole", a == null ? null : wholeTrapIn((String[]) a.getArray()));
                return m;
            }, chunk);
        if (holding.isEmpty()) {
            boolean standing = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM placed_trap WHERE chunk_id=? AND NOT sprung)", Boolean.class, chunk));
            return new EncounterResult("FAILED", standing
                ? "Nothing is held in your sets here, so there is nothing to let go."
                : "There is nothing of yours standing here, and nothing held in anything to let go.");
        }
        java.util.Map<String,Object> set = holding.stream()
            .filter(t -> PhysicalItemService.saidAsASpeciesName(v, (String) t.get("held"))).findFirst()
            .orElseGet(() -> {
                String kind = kindNamedIn(v);
                return holding.stream().filter(t -> kind != null && kind.equals(t.get("kind"))).findFirst().orElse(holding.get(0));
            });
        String kind = (String) set.get("kind"), what = display((String) set.get("held"));
        if ("SNARE".equals(kind) || "DEADFALL".equals(kind))
            return new EncounterResult("FAILED", ("SNARE".equals(kind)
                ? "The snare drew tight on the " + what + " and held it until it was still. It is dead, and there is nothing "
                : "The deadfall came down on the " + what + " with all its weight. It is dead, and there is nothing ")
                + "left in it to let go. You can take it out of the " + kindName(kind) + ", or leave it where it lies.");
        int freed = jdbc.update("UPDATE placed_trap SET sprung=true, holding_species=NULL, held_since=NULL, checked_at=? " +
            "WHERE object_id=? AND holding_species IS NOT NULL", Timestamp.from(at), set.get("id"));
        if (freed == 0) return new EncounterResult("FAILED", "You reach for it and there is nothing there — the set is already empty.");
        String gone = switch (kind) {
            case "CAGE" -> "You lift the cage door and stand well back. The " + what + " goes out low and fast and is gone. "
                + "The cage stands open and empty.";
            case "PIT" -> "You lay a long branch down into the pit and step away from the edge. In time the " + what
                + " finds the slope of it, scrambles up and is gone. The cover is spoiled; the digging stands.";
            case "FISH_TRAP" -> "You lift the " + (set.get("whole") != null ? key2name((String) set.get("whole")).toLowerCase(java.util.Locale.ROOT) : "trap")
                + " to the shallows and tip it. The " + what + " slides out into the water and is gone.";
            default -> "You work the " + what + " free of the mesh, slowly, careful of it, and open your hands. It is gone "
                + "almost before you have let go.";
        };
        return new EncounterResult("SUCCEEDED", gone + " The set wants resetting before it will take anything again.");
    }

    /**
     * EMPTY A TRAP THAT IS HOLDING SOMETHING (#1026) — the act that was folded into checking.
     *
     * <p>Against RECORDED STATE and never a fresh roll: the hold is cleared in the same statement that reads
     * it, so the same catch cannot be collected twice however often the request is retried. That is the
     * ticket's idempotency requirement enforced by the write rather than by remembering to check.
     *
     * <p>A made trap comes back whole to be set again; one woven on the spot is spent. Either way the trap is
     * done holding, which is what {@code a_sprung_trap_holds_nothing} guarantees can never be half-true.
     */
    @Transactional
    public EncounterResult emptyTrap(UUID chronicle, UUID chunk, Instant at) {
        java.util.Map<String,Object> held = jdbc.query(
            "SELECT object_id, trap_kind, holding_species, held_since, built_from FROM placed_trap " +
            " WHERE chunk_id=? AND holding_species IS NOT NULL AND NOT sprung ORDER BY held_since LIMIT 1 FOR UPDATE",
            rs -> {
                if (!rs.next()) return null;
                java.util.Map<String,Object> m = new java.util.HashMap<>();
                m.put("id", rs.getObject(1, UUID.class)); m.put("kind", rs.getString(2));
                m.put("species", rs.getString(3)); m.put("since", rs.getTimestamp(4).toInstant());
                java.sql.Array a = rs.getArray(5);
                m.put("whole", a == null ? null : wholeTrapIn((String[]) a.getArray()));
                return m;
            }, chunk);
        if (held == null) {
            boolean standing = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM placed_trap WHERE chunk_id=? AND NOT sprung)", Boolean.class, chunk));
            return new EncounterResult("FAILED", standing
                ? "Your set stands as you left it with nothing in it, so there is nothing to take out of it yet."
                : "There is nothing of yours standing here to empty.");
        }
        UUID trapId = (UUID) held.get("id");
        String kind = (String) held.get("kind"), caught = (String) held.get("species");
        String wholeTrap = (String) held.get("whole");

        // CLEARED IN THE SAME STATEMENT THAT READS IT. If this matched nothing, another act took the catch
        // between the select and here, and nothing is created — a retry collects no second animal.
        int taken = jdbc.update("UPDATE placed_trap SET sprung=true, holding_species=NULL, held_since=NULL, " +
            "caught_species=?, checked_at=? WHERE object_id=? AND holding_species IS NOT NULL",
            caught, Timestamp.from(at), trapId);
        if (taken == 0) return new EncounterResult("FAILED",
            "You reach for it and there is nothing there — the set is already empty.");

        String dressed = takeTheCatch(chronicle, chunk, kind, caught, at);
        // A PIT IS DUG GROUND, NOT SPENT MATERIALS (#1026). Every set was destroyed on being emptied, which
        // is right for a snare — its cord is used up and its sapling sprung — and wrong for a hole. You climb
        // down, lift the animal out, and the hole is still a hole. #1026 asks for reusable sets to be
        // preserved and for construction not to be charged twice; a pit is the clearest case of both, and it
        // is what gives the reset act something that is already sited and built to re-arm.
        boolean theGroundKeepsIt = "PIT".equals(kind);
        if (!theGroundKeepsIt)
            jdbc.update("UPDATE world_object SET lifecycle_state='DESTROYED',destroyed_at=?,destroyed_location_id=current_location_id,destroyed_cause='TRAP_SPRUNG',current_location_id=NULL WHERE id=?", Timestamp.from(at), trapId);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) VALUES (?,?,'TRAP_SPRUNG',jsonb_build_object('species',?))", trapId, Timestamp.from(at), caught);

        long hours = Duration.between((Instant) held.get("since"), at).toHours();
        String lain = hours >= 2 ? " It has lain there " + hours + " hours." : "";
        if (theGroundKeepsIt)
            return new EncounterResult("SUCCEEDED","You get down into the pit, lift the " + display(caught)
                + " out and climb back up with it." + lain + dressed + " The hole is still a hole: the cover is spoiled "
                + "and whatever bait was in it is gone, but the digging stands, and it will take another once "
                + "it is set over again.");
        if (wholeTrap != null) {
            String name = key2name(wholeTrap);
            items.createCarriedItem(chronicle, wholeTrap, name, at, "RECOVERED_FROM_TRAP");
            return new EncounterResult("SUCCEEDED","You haul the " + name.toLowerCase(java.util.Locale.ROOT)
                + " up and shake the " + display(caught) + " out of it, and take the trap back whole to set again." + lain + dressed);
        }
        return new EncounterResult("SUCCEEDED","You take the " + display(caught) + " out of the set." + lain + dressed
            + " What you built it from is spent, and the ground is bare again.");
    }

    /** The ceiling on an unbaited set: standing longer helps, up to a point, and that point is here. */
    static final int UNBAITED_CEILING = 70;
    /** And on a baited one, which is genuinely surer however long either has stood. */
    static final int BAITED_CEILING = 85;

    /**
     * WHAT A SET LEFT STANDING IS LIKELY TO HAVE TAKEN (#1026).
     *
     * <p>Pure, so the arithmetic can be held to account without a world: the live path is a hash against this
     * number, which makes the number itself the only part worth asserting.
     *
     * <p><b>Bait tells, and by what the catalogue says it is worth.</b> {@code bait_profile} prices every bait
     * it lists — game meat 25, fish 20, fowl 18, berries 15 — and before #1026 the only thing any code did
     * with that column was sort by it to choose the strongest. Worse, the set's bait was not read at all:
     * {@code setTrap} consumed a real item, wrote {@code baited_with}, told the player the set was "baited",
     * and {@code checkTrap} selected that column and stepped over it. So a trapper paid an item for a word in
     * a sentence. The potency is the magnitude now, and it lifts the ceiling as well as the number.
     *
     * @param hoursOut    how long the set has stood since it was set or last reset
     * @param baitPotency the catalogued potency of what is in it, or 0 for a bare set
     */
    /**
     * A WELL-PLACED SET (#1134, V538): the setter's share of the headroom left above the standing chance, kept
     * under the ceiling the set already has (bare or baited), so skill never makes a set certain and never lifts
     * a bare set past what bait would. Pure, like {@link #chanceOfACatch}.
     */
    public static int placedWell(int chance, double placement, boolean baited) {
        if (placement <= 0) return chance;
        int ceiling = baited ? BAITED_CEILING : UNBAITED_CEILING;
        return Math.max(chance, Math.min(ceiling, chance + (int) Math.round(placement * (100 - chance))));
    }

    public static int chanceOfACatch(long hoursOut, int baitPotency) {
        int standing = (int) Math.min(UNBAITED_CEILING, 15 + Math.max(0, hoursOut) * 6);
        if (baitPotency <= 0) return standing;
        return Math.min(BAITED_CEILING, standing + baitPotency);
    }

    /**
     * RESETTING AND REBAITING A SET THAT IS ALREADY THERE (#1026 item 5, V502).
     *
     * <p>The last act on the ticket: "apply modest, separate costs when actually resetting or rebaiting.
     * Preserve reusable traps and fixed weirs. Do not charge full construction again to reuse an existing
     * trap." Nothing here spends material, digs, or chooses a site — all of that is already done and paid
     * for — so this is the cheap end of the trap line and V502 prices it there.
     *
     * <p>Two things it does, and a set can want either or both: <b>re-arming</b> a set that has been sprung
     * and emptied but is still standing (a pit, which since #1026 the ground keeps), and <b>rebaiting</b> one
     * whose bait went off with the last thing that came to it. Bait now genuinely tells on what a set takes,
     * which it did not before — {@code baited_with} was written by the setting and read by nothing.
     *
     * <p>Refuses plainly when there is nothing to reset, and distinguishes the three reasons: no set here at
     * all, a set that is already armed and baited and wants nothing, and a set standing armed but bare with
     * no bait in the pack to give it.
     */
    public EncounterResult resetTrap(UUID chronicle, UUID chunk, Instant at) {
        java.util.Map<String,Object> set = jdbc.query(
            "SELECT object_id, trap_kind, sprung, baited_with, holding_species FROM placed_trap pt " +
            " JOIN world_object w ON w.id=pt.object_id " +
            " WHERE pt.chunk_id=? AND w.lifecycle_state='ACTIVE' " +
            // A sprung set wants re-arming before an armed one wants bait, and a set holding something wants
            // emptying before either — ordered so the answer addresses the set in the most need.
            " ORDER BY pt.sprung DESC, (pt.baited_with IS NULL) DESC, pt.set_at LIMIT 1 FOR UPDATE",
            rs -> {
                if (!rs.next()) return null;
                java.util.Map<String,Object> m = new java.util.HashMap<>();
                m.put("id", rs.getObject(1, UUID.class)); m.put("kind", rs.getString(2));
                m.put("sprung", rs.getBoolean(3)); m.put("bait", rs.getString(4));
                m.put("held", rs.getString(5));
                return m;
            }, chunk);
        // NOTHING STANDING HERE IS NOT THIS ACT'S QUESTION TO ANSWER (#1026). Null rather than a refusal, so
        // the caller can fall back — `bait the trap` on ground with no trap on it is a request to put bait
        // out, which is what #37 decided it meant when there was no such thing as rebaiting a set. That
        // decision was right for the world it was made in and stays right for the case it was made about.
        if (set == null) return null;

        UUID id = (UUID) set.get("id");
        String kind = (String) set.get("kind");
        boolean sprung = Boolean.TRUE.equals(set.get("sprung"));
        boolean bare = set.get("bait") == null;

        // A set with something in it is emptied, not reset: re-arming it would throw the catch away.
        if (set.get("held") != null) return new EncounterResult("FAILED",
            "There is " + display((String) set.get("held")) + " in it. Take that out before you set it again.");

        // The strongest bait on them, chosen through the same reader the setting uses so the two cannot come
        // to different answers about what a Chronicle has to put in a trap.
        String bait = null;
        if (bare) for (java.util.Map<String,Object> b : jdbc.queryForList(
                "SELECT item_key FROM bait_profile ORDER BY potency DESC")) {
            String key = (String) b.get("item_key");
            if (items.hasAtLeast(chronicle, key, 1) && items.consumeOne(chronicle, key, at)) { bait = key; break; }
        }

        if (!sprung && bait == null) return new EncounterResult("FAILED", bare
            ? "The set stands armed as you left it. It wants nothing but bait, and you have none on you to put in it."
            : "The set stands armed and baited as you left it. There is nothing to do to it but wait.");

        jdbc.update("UPDATE placed_trap SET sprung=false, set_at=?, checked_at=NULL, caught_species=NULL, " +
            " baited_with=COALESCE(?, baited_with) WHERE object_id=?", Timestamp.from(at), bait, id);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) " +
            "VALUES (?,?,'TRAP_RESET',jsonb_build_object('kind',?,'baited',?))",
            id, Timestamp.from(at), kind, bait != null);

        String theSet = "PIT".equals(kind) ? "pit" : "DEADFALL".equals(kind) ? "deadfall"
                      : "NET".equals(kind) || "BIRD_NET".equals(kind) ? "net" : "set";
        String laid = bait == null ? "" : " You lay fresh " + key2name(bait).toLowerCase(java.util.Locale.ROOT)
                      + " in it, where the last of it went off with whatever came.";
        return new EncounterResult("SUCCEEDED", sprung
            ? "You set the " + theSet + " over again — the siting is chosen, the work is already in the ground, "
              + "and it wants only arming." + laid + " It stands ready behind you."
            : "You go over the " + theSet + " and leave it as it should be." + laid);
    }

    // =================================================================================================
    // THE WEIR'S OWN LIFECYCLE (#1026, V501).
    //
    // The last functional item on the ticket, and the one the playthrough actually complained about: a
    // Chronicle who had BUILT a fishing weir still had to perform an ordinary active FISH action to get
    // anything out of it — 45 minutes and six energy paid to a fence that is supposed to do the catching
    // while they sleep. The narration described infrastructure working unattended; the mechanics had a
    // fishing rod with better odds.
    //
    // A weir is a construction_project rather than a placed_trap, so it could not share V493's retained
    // catch. It has its own now, and the three acts are the same three: the weir catches on its own, a
    // look reports what is in it and changes nothing, and emptying takes what was recorded.
    // =================================================================================================

    /**
     * How many fish the throat of a weir will hold before the rest find the gap and go through (#1026).
     *
     * <p>Public because the capacity is the thing being asserted: a test that writes 4 of its own is testing
     * its own arithmetic, and would go on passing if this number changed underneath it.
     */
    public static final int WEIR_HOLDS = 4;

    /** One standing interval of a weir: roughly how long a fence across a channel takes to gather a fish. */
    private static final int HOURS_PER_WEIR_FISH = 6;

    /**
     * The completed, intact weir on this ground, or null.
     *
     * <p>The ONE reader of that question. {@link #fish} asked it inline and this asks it for the look and
     * the harvest; three spellings of "is there a weir here" is exactly how a structure comes to be a weir
     * to one act and nothing to another.
     */
    public UUID weirHere(UUID chunk) {
        return jdbc.query(
            "SELECT w.id FROM construction_project cp JOIN world_object w ON w.id=cp.object_id " +
            "WHERE w.current_location_id=? AND cp.project_kind='FISHING_WEIR' AND cp.state='COMPLETED' " +
            "AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE' LIMIT 1",
            rs -> rs.next() ? rs.getObject(1, UUID.class) : null, chunk);
    }

    /**
     * WHAT THE WEIR TOOK WHILE NOBODY WAS WATCHING (#1026).
     *
     * <p>Resolved lazily, which the ticket permits by name — "lazy resolution on access is acceptable if
     * equivalent to elapsed-time simulation and cannot be exploited by repeatedly checking". The second
     * half of that sentence is the hard half, and it is what {@code last_resolved_at} is for.
     *
     * <p><b>The mark advances by the time it SPENDS, not to the moment of looking.</b> A weir that has
     * stood thirteen hours has two fish in it and an hour's credit left standing; looking at it ten times
     * in that hour adds nothing, because each look consumes the same whole intervals and leaves the same
     * remainder. Advancing the mark to "now" instead would have made frequent checking PREVENT catching,
     * which is the same exploit wearing the other face.
     *
     * <p>A full weir is the one case where time is genuinely lost: the mark goes to the present, because
     * fish that arrive at a throat already blocked find the gap and go through. That is the capacity
     * #1026 asks to be accounted for, and it is the honest reason a weir wants emptying.
     */
    private void resolveWeir(UUID weirId, UUID chunk, Instant at) {
        Instant since = jdbc.query("SELECT last_resolved_at FROM weir_state WHERE construction_id=?",
            rs -> rs.next() ? rs.getTimestamp(1).toInstant() : null, weirId);
        if (since == null) {
            // A weir finished before this table existed starts its reckoning at its own completion, so one
            // that has stood a week is not treated as though it were built this morning.
            since = jdbc.query("SELECT completed_at FROM construction_project WHERE object_id=?",
                rs -> rs.next() && rs.getTimestamp(1) != null ? rs.getTimestamp(1).toInstant() : at, weirId);
            jdbc.update("INSERT INTO weir_state (construction_id,last_resolved_at) VALUES (?,?) " +
                "ON CONFLICT (construction_id) DO NOTHING", weirId, Timestamp.from(since));
        }
        int held = heldInWeir(weirId);
        if (held >= WEIR_HOLDS) {
            jdbc.update("UPDATE weir_state SET last_resolved_at=? WHERE construction_id=?", Timestamp.from(at), weirId);
            return;
        }
        long hours = Duration.between(since, at).toHours();
        if (hours < HOURS_PER_WEIR_FISH) return;

        java.util.List<String> swimming = aquaticSpeciesAt(chunk);
        // No fish in this water is no catch, and the mark still moves: an empty reach does not bank a debt
        // that a stocked one would later pay out.
        if (swimming.isEmpty()) {
            jdbc.update("UPDATE weir_state SET last_resolved_at=? WHERE construction_id=?", Timestamp.from(at), weirId);
            return;
        }
        int room = WEIR_HOLDS - held;
        int gathered = (int) Math.min(room, hours / HOURS_PER_WEIR_FISH);
        for (int i = 0; i < gathered; i++) {
            Instant came = since.plus(Duration.ofHours((long) HOURS_PER_WEIR_FISH * (i + 1)));
            // WHAT swam in is a fact about the weir and the interval, never about the act of looking: two
            // looks at one weir see the same fish, for the same reason as the traps above.
            int seed = (weirId + ":" + came.getEpochSecond()).hashCode();
            jdbc.update("INSERT INTO weir_catch (construction_id,species_key,held_since) VALUES (?,?,?)",
                weirId, swimming.get(Math.floorMod(seed, swimming.size())), Timestamp.from(came));
        }
        jdbc.update("UPDATE weir_state SET last_resolved_at=? WHERE construction_id=?",
            Timestamp.from(since.plus(Duration.ofHours((long) HOURS_PER_WEIR_FISH * gathered))), weirId);
    }

    private int heldInWeir(UUID weirId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM weir_catch WHERE construction_id=?", Integer.class, weirId);
        return n == null ? 0 : n;
    }

    /** What the weir is holding, oldest first, as species keys. */
    private java.util.List<String> weirHolds(UUID weirId) {
        return jdbc.queryForList("SELECT species_key FROM weir_catch WHERE construction_id=? ORDER BY held_since, id",
            String.class, weirId);
    }

    /**
     * LOOKING INTO THE WEIR, WHICH IS NOT FISHING IT (#1026).
     *
     * <p>Reports the weir's actual state and changes nothing about it. The passive resolution runs first,
     * because what the weir has caught is true before anybody arrives — the look is what makes it KNOWN,
     * not what makes it so.
     */
    public EncounterResult lookIntoTheWeir(UUID chunk, Instant at) {
        UUID weirId = weirHere(chunk);
        if (weirId == null) return null;
        resolveWeir(weirId, chunk, at);
        java.util.List<String> holds = weirHolds(weirId);
        if (holds.isEmpty())
            return new EncounterResult("PARTIAL", "The weir stands sound across the shallows with the water "
                + "running through it, and nothing in the throat of it yet.");
        boolean full = holds.size() >= WEIR_HOLDS;
        return new EncounterResult("PARTIAL", "The weir is holding " + theCatchInWords(holds) + " against the "
            + "throat of it, alive and crowding"
            + (full ? ". It will take no more until it is emptied — whatever comes now goes through." : "."));
    }

    /**
     * TAKING WHAT THE WEIR HAS HELD (#1026).
     *
     * <p>Against recorded state, never a fresh roll: the fish were caught before this act began. Each is a
     * row, so the DELETE that takes them is what makes the harvest idempotent — a retry collects nothing a
     * second time — and a load that will not carry them all leaves the rest in the weir and says so.
     */
    public EncounterResult emptyTheWeir(UUID chronicle, UUID chunk, Instant at) {
        UUID weirId = weirHere(chunk);
        if (weirId == null) return null;
        resolveWeir(weirId, chunk, at);
        java.util.List<java.util.Map<String,Object>> held = jdbc.queryForList(
            "SELECT id, species_key FROM weir_catch WHERE construction_id=? ORDER BY held_since, id FOR UPDATE", weirId);
        if (held.isEmpty())
            return new EncounterResult("FAILED", "The weir stands as you built it with nothing in the throat of "
                + "it, so there is nothing to take out of it yet.");

        java.util.List<String> taken = new java.util.ArrayList<>();
        int left = 0;
        for (java.util.Map<String,Object> fish : held) {
            // Room for it, asked the way every other carried thing asks (#989): a weir full of fish and a
            // pack with no room in it is a real situation, and the ticket asks for it to be said.
            if (items.packIsFullOf(chronicle, "raw_fish")) { left++; continue; }
            // CLEARED IN THE SAME STATEMENT THAT READS IT, as the traps are: if this deletes nothing another
            // act took that fish between the select and here, and nothing is created for it.
            if (jdbc.update("DELETE FROM weir_catch WHERE id=?", fish.get("id")) == 0) continue;
            String species = (String) fish.get("species_key");
            // THE CATALOGUE'S YIELD IS THE FISH. A catfish's drops already say "raw_fish, one or two", so
            // adding one more on top counted every fish twice; active fishing takes the drops and nothing
            // else. A fish only gets the plain raw_fish here when its own drops gave none at all.
            if (takeSpeciesDrops(chronicle, species, at, "raw_fish") == 0) {
                UUID raw = items.createCarriedItem(chronicle, "raw_fish", "Raw fish", at, "TAKEN_FROM_WEIR");
                food.registerRaw(raw, at);
            }
            taken.add(species);
        }
        if (taken.isEmpty())
            return new EncounterResult("FAILED", "There are fish against the throat of the weir and no room on "
                + "you for any of them. They stay where they are until you have hands or room for them.");

        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) " +
            "VALUES (?,?,'WEIR_EMPTIED',jsonb_build_object('taken',?))", weirId, Timestamp.from(at), taken.size());
        return new EncounterResult("SUCCEEDED", "You wade out to the throat of the weir and lift "
            + theCatchInWords(taken) + " out of it. The fence stands as it was, and begins filling again behind you."
            + (left > 0 ? " " + (left == 1 ? "One more is still in there" : left + " more are still in there")
                        + ", with no room on you to carry it." : ""));
    }

    /** The catch said as a person would say it: "two grayling and a pike", never a list of keys. */
    private String theCatchInWords(java.util.List<String> species) {
        java.util.LinkedHashMap<String,Integer> byKind = new java.util.LinkedHashMap<>();
        for (String s : species) byKind.merge(s, 1, Integer::sum);
        java.util.List<String> said = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String,Integer> e : byKind.entrySet())
            said.add(e.getValue() == 1 ? "a " + display(e.getKey())
                                       : e.getValue() + " " + PhysicalItemService.pluralOf(display(e.getKey())));
        if (said.size() == 1) return said.get(0);
        return String.join(", ", said.subList(0, said.size() - 1)) + " and " + said.get(said.size() - 1);
    }

    /** Append a contact to the immutable wildlife-event ledger. */
    private void record(UUID chronicle, UUID population, UUID chunk, String kind, Instant at, UUID action) {
        jdbc.update("INSERT INTO chronicle_wildlife_event (chronicle_id,population_id,chunk_id,event_kind,occurred_at,source_action_id) VALUES (?,?,?,?,?,?)",
            chronicle, population, chunk, kind, Timestamp.from(at), action);
    }

    private record Threat(UUID populationId, String species, String behavior, Integer baseResistance, boolean ambushHunter, String sizeTier) { }

    /** Take a species' catalogued yields from a carcass. Returns how many items came away. */
    private int takeSpeciesDrops(UUID chronicle, String species, Instant at) {
        return takeSpeciesDrops(chronicle, species, at, null);
    }

    /** As above, but counts only the items of {@code countingKey} that came away (every item when null). */
    private int takeSpeciesDrops(UUID chronicle, String species, Instant at, String countingKey) {
        return takeSpeciesDrops(chronicle, species, at, countingKey, null);
    }

    /** As above, and tallies what came away by its spoken name into {@code took}, when given (#1155). */
    private int takeSpeciesDrops(UUID chronicle, String species, Instant at, String countingKey, java.util.Map<String,Integer> took) {
        java.util.List<java.util.Map<String,Object>> drops = jdbc.queryForList("SELECT item_key,yield_min,yield_max,rarity FROM wildlife_drop WHERE species_key=? AND in_season(available_months) ORDER BY rarity DESC", species); // an egg only in the nesting season (#161, V323)
        int taken = 0;
        for (java.util.Map<String,Object> d : drops) {
            if (Math.random() > ((Number)d.get("rarity")).doubleValue()) continue;
            String itemKey = (String) d.get("item_key");
            int lo = ((Number)d.get("yield_min")).intValue(), hi = ((Number)d.get("yield_max")).intValue();
            int want = lo + (hi > lo ? (int)(Math.random()*(hi-lo+1)) : 0);
            String name = jdbc.queryForObject("SELECT display_name FROM item_definition WHERE item_key=?", String.class, itemKey);
            if (took != null && want > 0) took.merge(name.toLowerCase(java.util.Locale.ROOT), want, Integer::sum);
            for (int i = 0; i < want; i++) { UUID got = items.createCarriedItem(chronicle, itemKey, name, at, "HARVESTED_FROM_CARCASS"); food.registerTaking(got, itemKey, at); if (countingKey == null || countingKey.equals(itemKey)) taken++; }
        }
        return taken;
    }

    /**
     * How the water here runs (#156): {@code "FAST"} at a fast stream, {@code "SLOW"} at a slow river reach, and
     * null where the world has said nothing about it — which is most water, and which goes on behaving exactly as
     * it did before.
     *
     * <p>Read from the site rather than the biome, because both stand on RIVER_BANK. A distinction carried by the
     * biome could not tell one stretch of river from the next, and the ticket's requirement is precisely that
     * these are connected physical topology and not interchangeable labels.
     */
    /** Water a beaver has dammed (#156) — standing, deep, and richer than the run it drowned. */
    private boolean beaverPoolAt(UUID chunk) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM ecology_site WHERE chunk_id=? AND site_kind ILIKE '%beaver pool%')",
            Boolean.class, chunk));
    }

    private String waterCharacterAt(UUID chunk) {
        return jdbc.query(
            "SELECT CASE WHEN site_kind ILIKE '%fast stream%' THEN 'FAST' ELSE 'SLOW' END FROM ecology_site " +
            "WHERE chunk_id=? AND (site_kind ILIKE '%fast stream%' OR site_kind ILIKE '%slow river%' " +
            "                      OR site_kind ILIKE '%beaver pool%') LIMIT 1",
            rs -> rs.next() ? rs.getString(1) : null, chunk);
    }

    /**
     * WHETHER THIS WATER IS WORTH A TRAP (#1160), read and not fished. Chronicle 60, choosing a site at a spring
     * outflow before spending any materials, was told it had no trap here to check; worded without the trap, the
     * same look would have FISHED. This answers the question that was asked, from the readers fishing itself uses,
     * so the reading and the act cannot disagree:
     *
     * <ul>
     *   <li>what the water holds is {@link #aquaticSpeciesAt}, the draw a line or a trap would be made from;</li>
     *   <li>how it runs is {@link #waterCharacterAt} (and a beaver pool, {@link #beaverPoolAt}), the same reading
     *       that shifts fishing's odds: current carries fish INTO a fixed trap and sweeps a line off its hold;</li>
     *   <li>whether it is fished out is {@link #fishRemaining};</li>
     *   <li>and what already stands in it is a weir ({@link #weirHere}) or a fish trap of the CHRONICLE'S OWN in
     *       {@code placed_trap}: nothing is assumed to be theirs that the world does not record as theirs.</li>
     * </ul>
     *
     * <p>It reports and does not advise, takes nothing and sets nothing; a fishable channel is never invented because
     * the player names one. Where the water holds no fish, it says so.
     */
    public String[] judgeFishingWater(UUID chronicle, UUID chunk, Instant at, String waterName) {
        java.util.List<String> species = aquaticSpeciesAt(chunk);
        String yours = placedFishTrapsOf(chronicle, chunk) > 0 ? " You have a fish trap set in it already." : "";
        if (species.isEmpty())
            return new String[]{"SUCCEEDED", "You look over the ground for water worth setting a fish trap in. There is "
                + "none here that holds fish: nothing a trap could be set in, and nothing for it to take if it were." + yours};
        StringBuilder s = new StringBuilder("You study ")
            .append(waterName == null || waterName.isBlank() ? "the water here" : "the " + waterName).append(" a while. ");
        String current = beaverPoolAt(chunk) ? "POOL" : waterCharacterAt(chunk);
        s.append(current == null ? "Nothing in how it moves sets it apart from any other water in this country. "
            : switch (current) {
                case "FAST" -> "It runs fast and shallow, pushing hard over the stones. ";
                case "POOL" -> "It stands dammed and still behind a beaver's work, deep and slow. ";
                default -> "It runs slow, with deep, quiet water where a fish can lie. ";
            });
        s.append("This water holds ").append(listed(species.stream().map(this::display).toList())).append(". ");
        if (fishRemaining(chunk, at) <= 0)
            s.append("It has been fished hard lately and will give up little until it has rested. ");
        s.append(current == null ? "How it runs favours neither a trap nor a line."
            : "FAST".equals(current) ? "Fast water suits a trap: the current carries fish into anything set across it, "
                + "where a baited line would be swept off its hold."
            : "Slow water favours a line, which lies where the fish lie; a trap set here waits for fish to find it "
                + "rather than having them carried in.");
        if (weirHere(chunk) != null) s.append(" A weir already stands across it.");
        s.append(yours.isEmpty() ? " You have nothing set in it." : yours);
        return new String[]{"SUCCEEDED", s.toString()};
    }

    /** The Chronicle's own fish traps standing set on this chunk (#1160): theirs by record, not by assumption. */
    private int placedFishTrapsOf(UUID chronicle, UUID chunk) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM placed_trap p JOIN world_object w ON w.id=p.object_id " +
            "WHERE p.chunk_id=? AND p.set_by=? AND p.trap_kind='FISH_TRAP' AND w.lifecycle_state='ACTIVE'", Integer.class, chunk, chronicle);
        return n == null ? 0 : n;
    }

    private static String listed(java.util.List<String> names) {
        if (names.size() <= 1) return names.isEmpty() ? "" : names.get(0);
        return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1);
    }

    /**
     * Take a fish from the water. Method decides the odds: bare hands rarely work,
     * a spear is a real tool for it, a woven trap works patiently and well. The
     * fish species present are those the registry places in this biome, and how
     * the water runs decides which methods suit it ({@link #waterCharacterAt}).
     */
    @Transactional
    public EncounterResult fish(UUID chronicle, UUID chunk, UUID action, Instant at, String actionText) {
        return fish(chronicle, chunk, action, at, actionText, chance -> chance);
    }

    /**
     *  practised what the angler's own FISHING makes of the chance the water, the method, the gear, the bait
     *        and the current have already set (#1134, V537): better placement and presentation of the same gear.
     *        Applied last, just before the roll, so the attempt log records the chance actually fished at. It is
     *        given the method's own number and never makes a take certain (no more than 90 in a hundred).
     */
    public EncounterResult fish(UUID chronicle, UUID chunk, UUID action, Instant at, String actionText,
                                java.util.function.IntUnaryOperator practised) {
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, chunk);
        String v = actionText.toLowerCase(java.util.Locale.ROOT);
        // THE FISH YOU NAMED IS THE FISH YOU FISH FOR (#908). `fish for crayfish with my crayfish trap` landed a
        // carp: the catch was drawn from everything this water holds, and the words were read only for the gear.
        // A named quarry narrows the draw to itself; a named quarry this water does not hold is refused by name
        // here, before any bait is spent on it, rather than answered with something else.
        java.util.List<String> species = aquaticSpeciesAt(chunk);
        java.util.List<String> named = namedAquaticSpecies(v);
        if (!named.isEmpty() && !species.isEmpty()) {
            java.util.List<String> here = new java.util.ArrayList<>(named);
            here.retainAll(species);
            if (here.isEmpty()) {
                // Refused before the gear is even read, so there is no resolved method to record — see V489's
                // only_an_absent_target_has_no_method. Naming one here would be inventing it.
                recordAttempt(chronicle, chunk, action, at, requestedMethodIn(v), null, null, false, 0,
                    "TARGET_ABSENT", named.get(0), null, 0);
                return new EncounterResult("FAILED", "You watch the water a while for " + display(named.get(0))
                    + ", but this water holds none to take.");
            }
            species = here;
        }
        String requested = requestedMethodIn(v);
        String targeted = named.isEmpty() ? null : named.get(0);
        String method; int chance;
        // Explicit trap/spear/line intent is honoured first; otherwise the Chronicle reaches for the best
        // fishing gear it carries, most effective first. A woven fish trap or cast/gill net (#36/#43) is a real
        // tool — the whole reason to make one — and a bone hook turns bare grabbing into angling. Each of these
        // was craftable but read by nothing, so it caught no better than empty hands until now.
        if (v.contains("trap") || v.contains("basket") || v.contains("weir")) { method="TRAP"; chance=75; }
        else if (v.contains("spear") && (items.hasAtLeast(chronicle,"primitive_spear",1) || items.hasAtLeast(chronicle,"fish_spear",1) || items.hasAtLeast(chronicle,"eel_spear",1))) { method="SPEAR"; chance=55; }
        else if (v.contains("line") || v.contains("hook")) { method="LINE"; chance=45; }
        else if (items.hasAtLeast(chronicle,"fish_trap",1) || items.hasAtLeast(chronicle,"basket_fish_trap",1) || items.hasAtLeast(chronicle,"crayfish_trap",1)) { method="TRAP"; chance=75; }
        else if (items.hasAtLeast(chronicle,"fishing_net",1) || items.hasAtLeast(chronicle,"weir_net_panel",1)) { method="NET"; chance=72; }
        else if (items.hasAtLeast(chronicle,"landing_net",1)) { method="NET"; chance=50; }
        else if (items.hasAtLeast(chronicle,"bone_fish_hook",1) || items.hasAtLeast(chronicle,"bronze_fish_hook",1) || items.hasAtLeast(chronicle,"iron_fish_hook",1) || items.hasAtLeast(chronicle,"thorn_fish_hook",1)
                 || items.hasAtLeast(chronicle,"fishing_line_sinew",1) || items.hasAtLeast(chronicle,"fishing_line_bast",1)) { method="LINE"; chance=45; }
        else { method="BARE_HAND"; chance=20; }
        // A forged metal fish hook holds a fish that a soft bone hook would straighten and lose, so a line fishes
        // better with one (#184) — it stacks with a lead sinker (a hook that catches, a weight that carries it deep).
        if (method.equals("LINE") && (items.hasAtLeast(chronicle,"bronze_fish_hook",1) || items.hasAtLeast(chronicle,"iron_fish_hook",1))) chance = Math.min(90, chance + 10);
        // A lead sinker weights a hand-line so the baited hook carries down to the deeper fish and holds against
        // the current, where a bare line only drifts on the top — a real lift to angling that the soft, dense
        // smelted metal is uniquely good for (#188). Line methods only; a trap or net is not weighted this way.
        if (method.equals("LINE") && (items.hasAtLeast(chronicle,"lead_sinker",1) || items.hasAtLeast(chronicle,"stone_fishing_weight",1))) chance = Math.min(90, chance + 15);
        // A float holds the bait off the bottom at a set depth and shows the take, which is the other half of the
        // rig the sinker is the first half of — shot below, float above, and the classic hand-line between them.
        // The catalogue calls the float_bobber "a light float bound for a fishing line" and nothing read it, so a
        // Chronicle could bind one to their line and fish exactly as they had before (#75).
        if (method.equals("LINE") && items.hasAtLeast(chronicle,"float_bobber",1)) chance = Math.min(90, chance + 10);
        // Bait (#75): a worm on the hook, in the trap, or in the hand draws fish that clear water would not —
        // it is spent whether or not the fish takes. Bare hands and a sweeping net are the methods a worm does
        // not help — one grabs, the other encircles.
        boolean baited = !method.equals("BARE_HAND") && !method.equals("NET") && items.hasAtLeast(chronicle,"earthworm",1) && items.consumeOne(chronicle,"earthworm",at);
        if (baited) chance = Math.min(90, chance + 20);
        // A completed fishing weir (#77) does the work: a fixed fence set across the shallows funnels and holds the
        // run of fish, so the water fishes well even bare-handed. It raises the chance to a high floor — never lowers
        // it, so better gear or bait still counts — and marks the method as the weir's own.
        // BY ID, not merely whether one stands here (#1014). Whether the weir was recognised at all was the
        // question the records could not answer, and an id answers it beyond doubt.
        // Asked through the one reader (#1026, V501), which the weir's own look and harvest ask too. This was
        // spelled out here and would have been spelled out twice more; a structure that is a weir to fishing
        // and not to emptying is precisely the drift that costs this codebase its afternoons.
        UUID weirId = weirHere(chunk);
        boolean weir = weirId != null;
        if (weir) { chance = Math.max(chance, 85); method = "TRAP"; } // a weir is a fixed trap (aquatic_catch method set)
        // The water's own character (#156). A fast stream and a slow river are the two named sites the ticket asks
        // for, and it asks for them as connected topology rather than interchangeable labels — so what must differ
        // is not their names but what works in them.
        //
        // Current is the difference, and it cuts opposite ways for the two families of method. A fixed trap or a
        // net standing in fast water does not have to find the fish: the current delivers them into it, which is
        // the whole principle a weir is built on. A hand-line is the reverse — in a fast stream the bait is swept
        // off the hold before anything takes it, and the float rides away downstream — while in a slow reach it
        // sits where the fish are lying. Bare hands want slack water for the same reason they want no current to
        // fight.
        //
        // So gear that is wrong for the water still catches, and gear that is right for it is not made certain:
        // this shifts the odds, it does not decide them, and it is applied after gear and bait so those still tell.
        String current = waterCharacterAt(chunk);
        if (current != null) {
            int shift = switch (method) {
                case "TRAP", "NET" -> current.equals("FAST") ? 12 : -8;
                case "LINE" -> current.equals("FAST") ? -14 : 12;
                default -> current.equals("FAST") ? -10 : 8; // bare hands
            };
            chance = Math.max(5, Math.min(90, chance + shift));
        }
        if (species.isEmpty()) {
            recordAttempt(chronicle, chunk, action, at, requested, method, weirId, baited, chance,
                "NO_WATER", targeted, null, 0);
            return new EncounterResult("FAILED","You watch the ground a while. There is no water here that holds anything worth taking.");
        }
        // #181/#36 finite water: a stretch fished relentlessly thins until it is fished out here, and needs rest to
        // come back. A stretch not yet worked is lazily full, so ordinary angling never meets the ceiling.
        if (fishRemaining(chunk, at) <= 0) {
            recordAttempt(chronicle, chunk, action, at, requested, method, weirId, baited, chance,
                "DEPLETED", targeted, null, 0);
            return new EncounterResult("FAILED","The water here is fished out — it needs time to come back before it will give up anything more. Try fresh water.");
        }
        // A PRACTISED ANGLER (#1134, V537): placement and presentation of the gear already chosen. Never below the
        // gear's own odds, never to certainty.
        chance = Math.max(chance, Math.min(Math.max(chance, 90), practised.applyAsInt(chance)));
        if (Math.floorMod(action.hashCode(),100) >= chance) {
            // SAY WHAT WAS WORKED (#1014). This gave one sentence to a trap, a net, a line and a weir alike —
            // "You work the water patiently, and it gives up nothing this time" — which is the narration from
            // the report, written beside a completed weir the resolver HAD applied. A player cannot tell a
            // quiet hour from unrecognised gear if the prose never names what was used.
            recordAttempt(chronicle, chunk, action, at, requested, method, weirId, baited, chance,
                "NO_TAKE", targeted, null, 0);
            return new EncounterResult("FAILED", nothingTookIt(method, weir) + askedForSomethingElse(requested, method));
        }
        String caught = species.get(Math.floorMod(action.hashCode(), species.size()));
        int got = 0;
        for (java.util.Map<String,Object> d : jdbc.queryForList("SELECT item_key,yield_min,yield_max,rarity FROM wildlife_drop WHERE species_key=? AND in_season(available_months)", caught)) { // seasonal yields keep their season (#161, V323)
            if (Math.random() > ((Number)d.get("rarity")).doubleValue()) continue;
            String itemKey=(String)d.get("item_key");
            int lo=((Number)d.get("yield_min")).intValue(), hi=((Number)d.get("yield_max")).intValue();
            int want = lo + (hi>lo ? (int)(Math.random()*(hi-lo+1)) : 0);
            String name = jdbc.queryForObject("SELECT display_name FROM item_definition WHERE item_key=?", String.class, itemKey);
            for (int i=0;i<want;i++) { UUID id=items.createCarriedItem(chronicle,itemKey,name,at,"CAUGHT_FROM_WATER"); food.registerTaking(id, itemKey, at); if("raw_fish".equals(itemKey)){ jdbc.update("INSERT INTO aquatic_catch (object_id,species_key,method_used,caught_at,action_id) VALUES (?,?,?,?,?)",id,caught,method,Timestamp.from(at),action); } got++; }
        }
        if (got==0) {
            // Something DID take — the roll succeeded — and the drop gave nothing, which is the one case where
            // "slips free" is a fair reading rather than an invented escape. Recorded as its own stage so it is
            // never confused with nothing having come at all.
            recordAttempt(chronicle, chunk, action, at, requested, method, weirId, baited, chance,
                "NO_YIELD", targeted, null, 0);
            return new EncounterResult("FAILED","Something takes and slips free again, and the water closes over it.");
        }
        drawFishStock(chunk, got, at); // the catch draws the stretch down (#181/#36)
        recordAttempt(chronicle, chunk, action, at, requested, method, weirId, baited, chance,
            "LANDED", targeted, caught, got);
        return new EncounterResult("SUCCEEDED","The "+display(caught)+" comes up out of the water, cold and heavy and still fighting.");
    }

    private static final int FISH_REGEN_HOURS = 2;
    /** How many fish a stretch of water holds when full (#181/#36) — not a flat figure but a stretch with its own
     *  richness: a broad, slow reach teems where a thin one holds little. Deterministic per ground, so the same water
     *  always reads the same but neighbouring water differs. Generous overall, so only sustained over-fishing exhausts
     *  one; a floor keeps even a poor stretch worth working. */
    public static int fishStockSeedFor(UUID chunk) {
        int h = Math.floorMod((chunk.toString() + ":fish").hashCode(), 100); // 0..99, fixed for this water
        double richness = 0.6 + (h / 100.0) * 0.8;                            // 0.6 (thin) .. ~1.4 (teeming)
        return Math.max(180, (int) Math.round(350 * richness));               // ~210 .. 490
    }
    /** Current fish remaining at a chunk, after natural restocking since it was last fished; a stretch never worked
     *  is lazily full (not yet recorded). Public so a survey can read how well-stocked the water is (#181/#36). */
    public int fishRemaining(UUID chunk, Instant at) {
        int full = fishStockSeedFor(chunk);
        // A beaver pool holds more than the stream it drowned (#156). The dam turns a thin run into standing water
        // with depth, cover and dead timber in it, and that water carries far more fish than the reach did — the
        // reason a beaver pond is worth walking to and the reason people fished them.
        //
        // Applied here rather than in fishStockSeedFor because that is static and knows only the chunk id, which
        // is exactly the shape the stone outcrop was in before #538: a site the world placed that changed nothing,
        // because the richness it was supposed to affect was computed without ever looking at sites.
        if (beaverPoolAt(chunk)) full = full * 16 / 10;
        java.util.Map<String,Object> row = jdbc.query(
            "SELECT remaining_units, last_fished_at FROM fish_stock WHERE chunk_id=?",
            rs -> rs.next() ? java.util.Map.of("r", rs.getInt(1), "t", rs.getTimestamp(2).toInstant()) : null, chunk);
        if (row == null) return full;
        int remaining = (int) row.get("r");
        long hours = java.time.Duration.between((Instant) row.get("t"), at).toHours();
        int regen = hours > 0 ? (int) (hours / FISH_REGEN_HOURS) : 0;
        return Math.min(full, remaining + regen);
    }
    /** Draw a stretch down by the catch, restocking first, and reset its clock so recovery accrues from now. */
    private void drawFishStock(UUID chunk, int got, Instant at) {
        int now = Math.max(0, fishRemaining(chunk, at) - got);
        Timestamp ts = Timestamp.from(at);
        jdbc.update("INSERT INTO fish_stock (chunk_id, remaining_units, last_fished_at) VALUES (?,?,?) " +
            "ON CONFLICT (chunk_id) DO UPDATE SET remaining_units=?, last_fished_at=?", chunk, now, ts, now, ts);
    }

    /**
     * Set a snare for small ground game and low-flying birds. The catch is not
     * immediate — the snare is placed, and what walks into it does so in its own
     * time. Requires cordage to build.
     */
    @Transactional
    public EncounterResult snare(UUID chronicle, UUID chunk, UUID action, Instant at) {
        return snare(chronicle, chunk, action, at, chance -> chance);
    }

    /**  practised what the snarer's HUNTING makes of the 45 in a hundred a snare across a run takes (#1134, V538). */
    public EncounterResult snare(UUID chronicle, UUID chunk, UUID action, Instant at, java.util.function.IntUnaryOperator practised) {
        if (!items.hasAtLeast(chronicle,"plant_fiber",2) && !items.hasAtLeast(chronicle,"hazel_rod",1))
            return new EncounterResult("FAILED","You crouch over the run and find you have nothing to build a snare from.");
        String biome = jdbc.queryForObject("SELECT biome FROM world_chunk WHERE id=?", String.class, chunk);
        java.util.List<String> prey = jdbc.queryForList("SELECT species_key FROM wildlife_species WHERE size_tier IN ('TINY','SMALL') AND movement_class IN ('TERRESTRIAL','AERIAL') AND biome_affinity ILIKE ? AND wildlife_abroad(species_key) ORDER BY species_key", String.class, "%"+biome+"%");
        if (prey.isEmpty()) return new EncounterResult("FAILED","You set a snare across the run, but nothing here uses this ground.");
        if (items.hasAtLeast(chronicle,"plant_fiber",2)) { items.consumeOne(chronicle,"plant_fiber",at); items.consumeOne(chronicle,"plant_fiber",at); }
        else items.consumeOne(chronicle,"hazel_rod",at);
        int snareChance = Math.max(45, Math.min(BAITED_CEILING, practised.applyAsInt(45)));
        if (Math.floorMod(action.hashCode(),100) >= snareChance)
            return new EncounterResult("PARTIAL","You set the snare across a run and leave it standing. Whether anything comes to it is not yours to decide.");
        String caught = prey.get(Math.floorMod(action.hashCode(), prey.size()));
        int got = takeSpeciesDrops(chronicle, caught, at);
        // A toxic catch (#V173) is left in the cord — its flesh is poison, not food.
        if (isToxicSpecies(caught))
            return new EncounterResult("SUCCEEDED","The snare has held — a "+display(caught)+" hangs in the cord, but you know it for toxic and leave the flesh where it is. No food from this one.");
        // WHAT IT GIVES IS WHAT IT IS (#1168): the same reader the set traps use, so a spider in this snare is no
        // portion of game meat either, and a bird is fowl rather than game meat on top of its own drops.
        String portion = portionFromATrap(caught, false);
        if (portion == null)
            return new EncounterResult("SUCCEEDED","The snare has held. A "+display(caught)+" is caught in the cord."+tooLittleToDress(caught));
        UUID meat = items.createCarriedItem(chronicle,portion,key2name(portion),at,"TAKEN_FROM_SNARE"); food.registerRaw(meat,at);
        return new EncounterResult("SUCCEEDED","The snare has held. A "+display(caught)+" hangs in the cord, long still by the time you reach it."+(got>0?"":""));
    }

    /**
     * How much meat a carcass gives — read from the animal's actual size (#54).
     *
     * <p>This was a substring list: anything whose KEY contained "bear" or "elk" gave 4, "deer" or "boar" gave 3,
     * and <b>everything else in the world gave 1</b>. So an aurochs, a cave bear, a moose-sized mud tortoise and
     * a crocodilian each yielded a single piece of meat — the same as a bank vole — while a red deer yielded
     * three because of the letters in its name. {@code wildlife_species.size_tier} has been accurate for all 204
     * species the whole time and nothing read it.
     *
     * <p>Calibrated so the old values are roughly preserved where they were sensible: a LARGE animal (bear, elk,
     * red deer, reindeer, crocodilian) still gives 4, a MEDIUM one (boar) 3. The change is at the ends — the
     * HUGE animals now give what an animal that size gives, and a vole is no longer worth as much as a moose.
     */
    /**
     * Kill a beast you have kept (#37/#99) - the one thing a keeper of this world could never do.
     *
     * <p>Measured live before this existed, on a keeper standing beside three oxen of their own: {@code kill
     * the ox}, {@code slaughter the ox}, {@code cull the herd}, {@code kill one of my oxen}, {@code take the ox
     * for meat} and {@code butcher the ox} all reached NOTHING, and {@code put the ox down} was read as putting
     * an object on the ground. On the goats it was worse than nothing: {@code kill the goat} was read as a HUNT
     * and answered <i>"the animal breaks away through the cover"</i> - the keeper's own tamed goat fleeing from
     * them across their own pen.
     *
     * <p>Ten husbandry passes run over a kept animal every tick. It can be fed, watered, groomed, tended,
     * treated, worked, bred, turned out to grass and shut in again. What a keeper could not do was take the one
     * product husbandry exists for. Everything {@code tamed_yield} holds is MILK, an EGG or WOOL - taken off a
     * living animal, with the animal left standing. No row gives meat, hide, bone, sinew or fat, because those
     * come only from a death, and nothing in this world killed a kept beast. So every tamable species in the
     * registry was a dead end for the thing most of them are kept for.
     *
     * <p>What it leaves is exactly what a kill leaves, through {@link #aCarcassOnTheGround}, so every word a
     * player already knows for the next step works on it unchanged. The butchering verbs are deliberately NOT
     * claimed by this act: {@code kill the ox} leaves a carcass and {@code butcher it} works it, which is the
     * real order of the work and keeps HARVEST_CARCASS exactly as it was.
     *
     * <p>IT REPORTS THE COST AND DOES NOT ARGUE. A keeper who kills their only milking animal is told that the
     * milk stops, and a keeper who kills a trained draft beast is told the training is gone - and then it is
     * done, because whether it was worth it is theirs to judge and not this engine's.
     */
    @Transactional
    public EncounterResult slaughterStock(UUID chronicle, UUID chunk, String actionText, UUID action, Instant at) {
        java.util.List<java.util.Map<String,Object>> kept = jdbc.queryForList(
            "SELECT wb.id AS bond_id, wb.population_id, wp.species_key, wp.population_count, " +
            "       wb.draft_conditioning " +
            "FROM wildlife_bond wb JOIN wildlife_population wp ON wp.id = wb.population_id " +
            "WHERE wb.chronicle_id = ? AND wb.bond_stage = 'TAMED' AND wb.released_at IS NULL " +
            "  AND wp.population_count > 0 " +
            "ORDER BY wp.population_count DESC", chronicle);
        if (kept.isEmpty())
            return new EncounterResult("FAILED",
                "You keep no stock. There is nothing on this ground that is yours to kill.");

        // WHICH ONE. The keeper's own flock is the authority on what they can have meant, which is a short list
        // and the same question keepsSuchABeast asks on the classifier's side. Whole words with the plural, so
        // a name cannot be found inside another word. Unnamed, it comes off the largest group, which is what a
        // keeper culling to a number would do.
        java.util.Map<String,Object> beast = null;
        for (java.util.Map<String,Object> candidate : kept)
            if (PhysicalItemService.saidAsASpeciesName(actionText, (String) candidate.get("species_key"))) {
                beast = candidate; break;
            }
        if (beast == null) beast = kept.get(0);

        String species = (String) beast.get("species_key");
        UUID population = (UUID) beast.get("population_id");
        UUID bond = (UUID) beast.get("bond_id");
        int head = ((Number) beast.get("population_count")).intValue();
        int trained = beast.get("draft_conditioning") == null ? 0
            : ((Number) beast.get("draft_conditioning")).intValue();

        // YOU CANNOT BLEED AN OX WITH YOUR HANDS. The hunt has a contest and a weapon behind it; a slaughter has
        // neither, and what it needs instead is an edge. hasCuttingTool is the same reader the butchering and
        // the garment work already use, so the one knife a Chronicle owns answers for all three.
        if (!items.hasCuttingTool(chronicle))
            return new EncounterResult("FAILED",
                "You have nothing on you that will cut. A beast this size is not killed with bare hands, and "
              + "trying would be a long cruelty with no meat at the end of it. Find an edge first.");

        jdbc.update("UPDATE wildlife_population SET population_count = population_count - 1 WHERE id = ?", population);
        aCarcassOnTheGround(chunk, population, species, action, at, "STOCK_SLAUGHTERED");

        int left = head - 1;
        // THE KEEPING ENDS WITH THE LAST ONE, and it ends the way V439 established: released_at records when,
        // and the stage is left alone, because they WERE tamed and that happened. Every other reader of
        // wildlife_bond filters released_at IS NULL, so this one statement stops all of them at once rather
        // than leaving a keeper feeding, watering and breeding an animal they have eaten.
        if (left == 0) jdbc.update("UPDATE wildlife_bond SET released_at = ? WHERE id = ?", Timestamp.from(at), bond);

        // NAMED WITHOUT AN ARTICLE AND WITHOUT A PLURAL, deliberately. "one of your ox" is what the obvious
        // phrasing produced, and "an ox"/"a goat" needs to know which article a species name takes. Leading
        // with "The <name>" is correct English for every one of the 215 keys in the registry.
        StringBuilder b = new StringBuilder();
        b.append(left == 0 ? "The last " + display(species) + " you kept goes down quickly"
                           : "You cut one out of the rest. The " + display(species) + " goes down quickly");
        b.append(", which is the whole of the kindness available. ");
        b.append(left == 0 ? "That was the last one."
               : left == 1 ? "One is left."
               : left + " are left.");
        if (left == 0) {
            String yields = jdbc.query(
                "SELECT string_agg(DISTINCT lower(yield_kind), ' and ') FROM tamed_yield WHERE species_key = ?",
                rs -> rs.next() ? rs.getString(1) : null, species);
            if (yields != null) b.append(" No more ").append(yields).append(" comes off it now.");
            if (trained > 0) b.append(" What you had worked into it is gone with it; the next one begins from nothing.");
        }
        b.append(" The carcass is on the ground where it happened, and it is meat from this moment on: "
               + "nothing about it keeps itself.");
        return new EncounterResult("SUCCEEDED", b.toString());
    }

    /**
     * Lay a carcass on this ground (#37/#99). One place makes every carcass there is.
     *
     * <p>Pulled out of the hunt's kill so that a SLAUGHTER leaves exactly what a kill leaves, down to the
     * object type and the transition. Everything downstream is already built and already reached from
     * somewhere else — {@code HARVEST_CARCASS} butchers it, V343 gives it sinew, bone and fat as well as meat,
     * {@code carcass_scent} decides what the blood draws, and the preservation tiers decide how long the meat
     * keeps. A second copy of these three writes would be a second answer that drifts; this is the same
     * arrangement {@code registryNamesIn} and {@code namesAKeptAnimal} already use, and for the same reason.
     *
     * <p>{@code how} is the only thing the two acts differ by, and it is the record of WHY the animal died:
     * a kill is WILDLIFE_KILLED, a slaughter is STOCK_SLAUGHTERED. Nothing reads them apart yet; the honest
     * record is there for whatever does.
     */
    private UUID aCarcassOnTheGround(UUID chunk, UUID population, String species, UUID action, Instant at, String how) {
        UUID carcass = UUID.randomUUID();
        Timestamp ts = Timestamp.from(at);
        jdbc.update("INSERT INTO world_object (id,object_type,display_name,current_location_id) VALUES (?,'CARCASS',?,?)",
            carcass, display(species) + " carcass", chunk);
        jdbc.update("INSERT INTO wildlife_carcass (object_id,source_population_id,species_key,remaining_meat_units," +
            "hide_available,killed_by_action_id,died_at) VALUES (?,?,?,?,true,?,?)",
            carcass, population, species, meatFor(species), action, ts);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) " +
            "VALUES (?,?,?,jsonb_build_object('species',?,'sourcePopulationId',?::text))",
            carcass, ts, how, species, population.toString());
        return carcass;
    }

    private int meatFor(String species) {
        String tier = jdbc.query("SELECT size_tier FROM wildlife_species WHERE species_key=?",
            rs -> rs.next() ? rs.getString(1) : null, species);
        return switch (tier == null ? "" : tier) {
            case "HUGE" -> 8;
            case "LARGE" -> 4;
            case "MEDIUM" -> 3;
            case "SMALL" -> 2;
            case "TINY" -> 1;
            // Uncatalogued species keep the old reading, so nothing regresses for anything not in the registry.
            default -> species.contains("bear") || species.contains("elk") ? 4
                     : species.contains("deer") || species.contains("boar") ? 3 : 1;
        };
    }
    /**
     * Open water on the ground the keeper is standing on (#108) — water a bird can get into, not water it can
     * drink from.
     *
     * <p>Deliberately NOT the thirst tick's predicate, which also counts a watering station and a rainwater
     * catchment. A trough waters a duck and it does not make the ground a place a duck can be kept: what is
     * missing on dry grassland is somewhere to swim, feed and preen. Keeping the two different is the reason
     * this is written out rather than reusing the nearest thing to hand.
     *
     * <p>Three ways the ground answers, and the third is the keeper's own doing (#108, V374): the wet biomes,
     * a freshwater site, or a <b>waterfowl pool</b> they dug and puddled tight. Without that third the rule had
     * exactly one answer — move — and "go somewhere else" is a poor mechanic to be the whole of a rule. A pool
     * wears like anything built, so it stays a thing a keeper looks after rather than a thing they placed once.
     */
    private boolean openWaterUnderTheKeeper(UUID chronicle) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM world_object cw JOIN world_chunk ch ON ch.id=cw.current_location_id " +
            "  WHERE cw.id=? AND (ch.biome IN ('WETLAND','RIVER_BANK','COAST') " +
            "    OR EXISTS(SELECT 1 FROM ecology_site es WHERE es.chunk_id=ch.id AND " +
                 com.devosphere.draugr.ecology.FreshWater.sites("es") + ") " +
            "    OR EXISTS(SELECT 1 FROM construction_project cp JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
            "              JOIN world_object pw ON pw.id=cp.object_id " +
            "              WHERE ck.holds_open_water AND " + stillSound("cp") + " " +
            "                AND pw.lifecycle_state='ACTIVE' AND pw.current_location_id=ch.id)))",
            Boolean.class, chronicle));
    }

    /**
     * The catalogue's size tier for a species, so where a wound landed is READ rather than guessed (#37).
     *
     * <p>Null for an uncatalogued species, and a null site records no part at all — the world saying it does
     * not know where, instead of choosing a limb to be definite about.
     */
    private String sizeTierOf(String speciesKey) {
        if (speciesKey == null) return null;
        return jdbc.query("SELECT size_tier FROM wildlife_species WHERE species_key=?",
            rs -> rs.next() ? rs.getString(1) : null, speciesKey);
    }

    private String display(String species) { return species.replace('_',' '); }
    private record Encounter(UUID populationId,String species,String role,String behavior,int population,String movementClass,Integer baseResistance,boolean ambushHunter){}
    /**
     * @param parry how well the weapon in hand turns a blow, 0..10 from weapon_profile (#968). A sword guards,
     *              a knife barely does, a bow not at all.
     * @param reach the weapon's length in centimetres, which decides whether you strike before it closes.
     */
    private record Combatant(int energy,int injury,int pain,int handWeapon,int stones,int poison,int blunt,int sling,int javelin,int bow,int arrows,int hardened,int bronze,int iron,int steel,int protection,int atlatl,int parry,int reach){}
    private record Carcass(UUID id,String species,int meat,boolean hide){}
    public record EncounterResult(String outcome,String narration){}

    /**
     * WHAT THE ATTEMPT ACTUALLY WAS (#1014), written down whether or not a fish came up.
     *
     * <p>{@code aquatic_catch} records only a fish that was LANDED, so a failed attempt left no evidence of
     * which method resolved or whether an installed weir was recognised — and an honest empty-handed hour
     * could not be told from an equipment-recognition bug. Which is precisely the question #1012 had to be
     * answered by reading source rather than records.
     *
     * <p>The stage is one the simulation already distinguishes at its own six exits, never a cause inferred
     * after the fact. {@code action_id} is UNIQUE, so a replayed request cannot write a second row — the
     * ticket's idempotency requirement enforced by the schema rather than by remembering to check.
     *
     * <p>A record is evidence, not an outcome: it must never be the reason an attempt fails. If the insert
     * cannot be made the attempt still stands, and the swallow is deliberate and narrow.
     */
    private void recordAttempt(UUID chronicle, UUID chunk, UUID action, Instant at, String requested,
                               String resolved, UUID weirId, boolean baited, int chance, String stage,
                               String targeted, String caught, int count) {
        try {
            jdbc.update(
                "INSERT INTO fishing_attempt (action_id, chronicle_id, chunk_id, attempted_at, requested_method, " +
                "  resolved_method, weir_object_id, baited, resolved_chance, outcome_stage, species_targeted, " +
                "  species_caught, catch_count) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT (action_id) DO NOTHING",
                action, chronicle, chunk, Timestamp.from(at), requested, resolved, weirId, baited,
                Math.max(0, Math.min(100, chance)), stage, targeted, caught, count);
        } catch (RuntimeException keepFishing) {
            // Evidence that cannot be written is a lost diagnosis, not a lost fish.
        }
    }

    /**
     * What the sentence asked to fish WITH, or null when it named no method (#1014).
     *
     * <p>Read from the same words the resolver reads, and kept apart from what resolved, because the gap
     * between the two is the diagnosis: "fish with the spear" while carrying no spear resolves to BARE_HAND,
     * and until now nothing recorded or said so.
     */
    private static String requestedMethodIn(String v) {
        if (v.contains("trap") || v.contains("basket") || v.contains("weir")) return "TRAP";
        if (v.contains("spear")) return "SPEAR";
        if (v.contains("line") || v.contains("hook")) return "LINE";
        if (v.contains("net")) return "NET";
        if (v.contains("bare hand") || v.contains("by hand") || v.contains("with my hands")) return "BARE_HAND";
        return null;
    }

    /**
     * HOW AN EMPTY-HANDED ATTEMPT READS, by the method that was actually worked (#1014).
     *
     * <p>This said "You work the water patiently, and it gives up nothing this time" for a trap, a net, a
     * line and a weir alike — the sentence from the report, written beside a completed weir the resolver had
     * in fact applied. A player cannot tell a quiet hour from unrecognised gear if the prose never says what
     * was used.
     *
     * <p>Each line is held to what the simulation establishes. A weir is CHECKED, so nothing remains caught
     * in it; a line is FISHED, so the bait stays untouched. No hook slips where no line was used, and no fish
     * escapes where the only fact is that nothing was obtained.
     */
    /**
     * WHEN THE PLAYER ASKED FOR ONE METHOD AND ANOTHER WAS USED (#1014).
     *
     * <p>The gap between requested and resolved is the diagnosis the ticket wants recorded — and a player is
     * owed it in words, not only in a table. "fish with the spear" while carrying no spear falls through the
     * spear branch (which requires one) and resolves to BARE_HAND, and the Chronicle was told only that the
     * water gave nothing. Being quietly downgraded to your hands and then told you caught nothing is how a
     * missing tool reads exactly like bad luck.
     *
     * <p>Silent when the two agree, and silent when the player named nothing — reaching for the best gear to
     * hand is the ordinary case and needs no remark.
     */
    private static String askedForSomethingElse(String requested, String resolved) {
        if (requested == null || requested.equals(resolved)) return "";
        String asked = switch (requested) {
            case "SPEAR" -> "a spear"; case "TRAP" -> "a trap"; case "LINE" -> "a line";
            case "NET" -> "a net"; default -> "your hands";
        };
        String used = switch (resolved) {
            case "SPEAR" -> "the spear"; case "TRAP" -> "the trap"; case "LINE" -> "the line";
            case "NET" -> "the net"; default -> "your bare hands";
        };
        return " You meant to fish with " + asked + ", and worked with " + used + " instead — that is what you "
             + "had to hand.";
    }

    private static String nothingTookIt(String method, boolean weir) {
        if (weir) return "You work along the fishing weir and lift what it has held, and this time nothing "
                       + "remains caught in it.";
        return switch (method) {
            case "BARE_HAND" -> "You stand in the cold water with your hands open, and whatever moves past is "
                              + "gone before you close them.";
            case "SPEAR" -> "You hold the spear above the water and wait, and nothing comes within a cast of it.";
            case "TRAP" -> "You lift the trap and look it over, and there is nothing in it this time.";
            case "LINE" -> "You work the line patiently and the bait sits untouched, and nothing comes to it.";
            case "NET" -> "You work the net through the water and draw it in empty.";
            default -> "You work the water patiently, and it gives up nothing this time.";
        };
    }
    public record HarvestResult(String outcome,String narration){}
    /**
     * How much of the Chronicle's own gear keeps them unseen, as the one number three things read (#37/#93).
     *
     * <p>A camouflage cloak or a set hide screen breaks the outline; a scent-mask bundle hides the smell a
     * nose-led animal follows. Both were read here, in the ambush odds, and <b>nowhere else</b> — so the
     * catalogue's own "stalking screen" did nothing whatever for a stalk, and the cloak a Chronicle had spent a
     * hide and an evening on helped only when something was hunting THEM.
     *
     * <p>Now the hunt's tactic reads it too, and so does the reading that answers "am I hidden", which is what
     * makes the three agree: one number, named here, with the catalogue keys in one place.
     */
    public int unseenBonus(UUID chronicle) {
        int unseen = 0;
        if (items.hasAtLeast(chronicle, "camouflage_cloak", 1) || items.hasAtLeast(chronicle, "hide_screen", 1)) unseen += 12;
        if (items.hasAtLeast(chronicle, "scent_mask_bundle", 1)) unseen += 8;
        return unseen;
    }


    /**
     * WEAR THE WEAPON THAT WAS USED, a step at a time: SOUND to WORN to BROKEN (#968).
     *
     * <p>How many fights a weapon takes before it steps down is {@code weapon_profile.fights_per_wear_step},
     * which is the material's own story: obsidian is the keenest edge in the catalogue and the most brittle
     * (2), bone and flake chip (2-3), bronze holds (9), iron longer (14), steel longest (22), and a club has
     * nothing on it to blunt at all (18-25). So the extraction chain pays twice — a steel sword both bites
     * deeper and survives eleven times as many fights as a flake knife.
     *
     * <p>It counts in {@code use_count} and steps the condition only when the count is reached, which is the
     * same mechanism tools already use; and the existing repair and honing paths already reset both, so a
     * worn sword can be put right without anything new. A BROKEN weapon is left alone — it has stopped being
     * a weapon, which the combat query's own joins already reflect.
     *
     * <p>Only HAND and BLUNT weapons wear this way. A loosed arrow is consumed rather than blunted, which is
     * the right model for ammunition and is why V480 leaves the ranged roles NULL.
     */
    private void bluntTheWeapon(UUID chronicle, Instant at) {
        java.util.Map<String, Object> used = jdbc.query(
            "SELECT w.id AS id, i.use_count AS uses, i.condition_state AS cond, wp.fights_per_wear_step AS span " +
            "  FROM equipment_attachment e " +
            "  JOIN world_object w ON w.id = e.item_id " +
            "  JOIN item_instance i ON i.object_id = w.id " +
            "  JOIN weapon_profile wp ON wp.item_key = i.item_key " +
            " WHERE e.chronicle_id = ? AND e.body_position IN ('HAND_LEFT','HAND_RIGHT') " +
            "   AND w.lifecycle_state = 'ACTIVE' AND wp.combat_role IN ('HAND','BLUNT') " +
            "   AND i.condition_state IN ('SOUND','WORN') " +
            // The one they actually fought with: the best guard, then the longest reach.
            " ORDER BY wp.parry DESC, wp.reach_cm DESC LIMIT 1",
            rs -> rs.next() ? java.util.Map.of("id", rs.getObject("id"), "uses", rs.getInt("uses"),
                                               "cond", rs.getString("cond"), "span", rs.getInt("span"))
                            : null, chronicle);
        if (used == null) return;                       // bare hands, or nothing left worth wearing

        int uses = ((Number) used.get("uses")).intValue() + 1;
        int span = ((Number) used.get("span")).intValue();
        if (uses < span) {
            jdbc.update("UPDATE item_instance SET use_count = ? WHERE object_id = ?", uses, used.get("id"));
            return;
        }
        String next = "WORN".equals(used.get("cond")) ? "BROKEN" : "WORN";
        jdbc.update("UPDATE item_instance SET condition_state = ?, use_count = 0 WHERE object_id = ?",
            next, used.get("id"));
        jdbc.update("INSERT INTO object_transition (object_id, occurred_at, transition_type, payload) " +
                    "VALUES (?, ?, 'BLUNTED', jsonb_build_object('to', ?))",
            used.get("id"), Timestamp.from(at), next);
    }
}
