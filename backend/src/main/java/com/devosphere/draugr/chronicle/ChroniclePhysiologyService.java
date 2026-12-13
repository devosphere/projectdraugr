package com.devosphere.draugr.chronicle;

import com.devosphere.draugr.item.PhysicalItemService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** Authoritative physiology runtime. The HUD receives only qualitative states. */
@Service
public class ChroniclePhysiologyService {
    // STARVATION_DEATH_HOURS is gone with it (#960): death follows starvation_severity now, and nothing
    // else asked the clock. A constant no one reads is a claim about the world that the world has stopped
    // making.
    private static final double DEHYDRATION_DEATH_HOURS = 73.0;
    private final JdbcTemplate jdbc;
    /** #953's causal ledger, so the tick can account for what it does to the body and not only leave it. */
    private final com.devosphere.draugr.capability.CausalMetricService metrics;
    public ChroniclePhysiologyService(JdbcTemplate jdbc,
                                     com.devosphere.draugr.capability.CausalMetricService metrics) {
        this.jdbc = jdbc;
        this.metrics = metrics;
    }

    @Transactional(readOnly = true)
    public BodyHudSnapshot activeBody() {
        return jdbc.query("SELECT b.condition_summary, p.hours_without_food, p.hours_without_water, p.energy_level, p.core_temperature_c, p.wetness_level, p.bladder_level, p.bowel_level, p.hygiene_level, p.sleep_debt_hours, p.pain_level, p.stress_level, p.injury_severity, p.illness_severity, p.blood_loss_ml, p.stomach_fullness_ml, p.energy_reserves, p.nutrition, p.starvation_severity FROM chronicle c JOIN chronicle_body b ON b.chronicle_id = c.id JOIN chronicle_physiology p ON p.chronicle_id = c.id WHERE c.life_state = 'LIVING'", rs -> { if (!rs.next()) return null; return snapshot(vitalsOf(rs)); });
    }

    @Transactional
    public void advanceTo(Instant now) {
        jdbc.query("SELECT c.id, p.last_metabolic_update, p.hours_without_food, p.hours_without_water, p.energy_level, p.core_temperature_c, p.wetness_level, p.bladder_level, p.bowel_level, p.hygiene_level, b.health, b.condition_summary, p.sleep_debt_hours, p.pain_level, p.stress_level, p.injury_severity, p.illness_severity, p.blood_loss_ml, p.stomach_fullness_ml, p.energy_reserves, p.nutrition, p.starvation_severity, p.stomach_kcal, p.stomach_digest_ml_per_hour, p.starvation_carry, p.reserves_carry, p.nutrition_carry, p.asleep_from, p.asleep_until, p.uncovered_deficit_points, p.illness_carry FROM chronicle c JOIN chronicle_physiology p ON p.chronicle_id = c.id JOIN chronicle_body b ON b.chronicle_id = c.id WHERE c.life_state = 'LIVING' FOR UPDATE", rs -> {
            if (!rs.next()) return null;
            UUID id = rs.getObject(1, UUID.class);
            Timestamp ts = Timestamp.from(now);
            Instant last = rs.getTimestamp(2).toInstant();
            double hours = Math.max(0, Duration.between(last, now).toSeconds() / 3600.0);
            double food = rs.getBigDecimal(3).doubleValue() + hours;
            double water = rs.getBigDecimal(4).doubleValue() + hours;
            int energy = clamp((int) Math.round(rs.getInt(5) - hours * 0.5));
            // The nutrition four, read here with the rest of the raw state (#959/#960). Thermoregulation
            // below asks what there is to burn, so it needs them as they stand at the START of the tick --
            // the same footing as food, water and energy.
            int fullness   = rs.getInt(19);
            int reserves   = rs.getInt(20);
            int nutrition  = rs.getInt(21);
            int starvation = rs.getInt(22);
            // WHAT THE BULK IS MADE OF (#962). Before this, digestion could only see millilitres, so a
            // stomachful of watercress fed a body as well as a stomachful of pemmican.
            int stomachKcal = rs.getInt(23);
            int digestRate  = Math.max(20, rs.getInt(24));
            // The fractions these three had earned and could not keep (#997/#998).
            double starvationCarry = rs.getDouble(25), reservesCarry = rs.getDouble(26), nutritionCarry = rs.getDouble(27);
            // The shortfall this body has run up and not yet made good (#1049). See DEFICIT_GRACE_POINTS.
            double uncoveredDeficit = rs.getDouble(30);
            // And the fourth fraction (#1060): illness is a rate per hour like the three above, and it was
            // the last one being rounded up to a whole point on every tick.
            double illnessCarry = rs.getDouble(31);
            // Kept so the tick can account for what it changed, rather than only leaving the result (#960).
            final int reservesAtStart = reserves, starvationAtStart = starvation;

            // Passive baselines only. Actions, food, water, weather, illness, and sanitation
            // will apply additional physiological consequences through the simulation agent.
            int wetness = clamp((int) Math.round(rs.getInt(7) - hours * 4));
            int bladder = clamp((int) Math.round(rs.getInt(8) + hours * 8));
            int bowel = clamp((int) Math.round(rs.getInt(9) + hours * 1.5));
            // A camp latrine and refuse pit (#127/#218) keep filth away from where a Chronicle lives, so
            // grubbiness gathers more slowly — the passive hygiene loss is halved while one stands at the site.
            // This feeds the existing low-hygiene illness pressure below, so a clean camp is a healthier one.
            boolean latrine = Boolean.TRUE.equals(jdbc.queryForObject(
                // Asked of the data (#77, V388), not of the string 'LATRINE' that three readers each held their
                // own copy of — the drift shelters_stock had before V293.
                "SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object lt ON lt.id=cp.object_id " +
                "JOIN construction_kind ck ON ck.project_kind=cp.project_kind " +
                "JOIN world_object body ON body.current_location_id=lt.current_location_id " +
                "WHERE body.id=? AND ck.takes_relief AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND lt.lifecycle_state='ACTIVE')",
                Boolean.class, id));
            int hygiene = clamp((int) Math.round(rs.getInt(10) - hours * (latrine ? .125 : .25)));
            // ============ WHICH OF THESE HOURS WERE SLEPT (#1050) ============
            //
            // This read `oldSleepDebt + hours` for every span, slept hours included, because it had no way to
            // know. The clock is advanced by a sleep's own duration BEFORE the SLEEP branch runs, so an
            // eight-hour night accrued eight hours of fresh wakefulness and the sleep then paid its recovery
            // against that — half of every night's rest spent undoing a charge for being awake during it.
            // Chronicle 57 slept three full nights under cover on a comfort-3 platform and stayed Sleep
            // deprived at 50.52 hours.
            //
            // The fact comes from the SLEEP action, which declares the window before it advances the clock.
            // Compensating here or in `sleep` instead — a fatter coefficient, or handing the hours straight
            // back — would leave the awake/asleep accounting exactly as wrong and only hide it, which #1050
            // rules out in as many words.
            //
            // RESTING IS AWAKE. `rest` recovers energy and pain and is not sleep; a Chronicle sitting out a
            // rainstorm is accruing wakefulness, and should be.
            Timestamp asleepFromTs = rs.getTimestamp(28), asleepUntilTs = rs.getTimestamp(29);
            double sleptHours = 0;
            if (asleepFromTs != null && asleepUntilTs != null) {
                Instant from = asleepFromTs.toInstant(), until = asleepUntilTs.toInstant();
                Instant overlapFrom = from.isAfter(last) ? from : last;
                Instant overlapTo   = until.isBefore(now) ? until : now;
                if (overlapTo.isAfter(overlapFrom)) {
                    sleptHours = Duration.between(overlapFrom, overlapTo).toSeconds() / 3600.0;
                }
            }
            // A window the span has run past is spent, and is wiped here rather than in `sleep` — so an
            // interrupted sleep, or one the Chronicle never woke from, cannot leave a stale window
            // suppressing a later day's wakefulness. This is also what makes the accounting idempotent: a
            // second tick over the same ground finds no window and charges the hours in full.
            boolean windowSpent = asleepUntilTs != null && !now.isBefore(asleepUntilTs.toInstant());
            double awakeHours = Math.max(0, hours - sleptHours);
            double sleepDebt = Math.min(72, rs.getBigDecimal(13).doubleValue() + awakeHours);
            int pain = rs.getInt(14); int stress = rs.getInt(15); int injury = rs.getInt(16); int illness = rs.getInt(17); int bloodLoss = rs.getInt(18);
            Environment environment = jdbc.query("SELECT ww.weather_kind,ww.intensity,ww.ambient_temperature_c,ww.wind_speed_kph,COALESCE((SELECT fs.fuel_minutes FROM construction_project cp JOIN fire_state fs ON fs.construction_id=cp.object_id JOIN world_object pit ON pit.id=cp.object_id JOIN world_object body ON body.current_location_id=pit.current_location_id WHERE body.id=c.id AND fs.active=true ORDER BY fs.fuel_minutes DESC LIMIT 1),0),EXISTS(SELECT 1 FROM construction_project cp JOIN world_object shelter ON shelter.id=cp.object_id JOIN world_object body ON body.current_location_id=shelter.current_location_id WHERE body.id=c.id AND cp.project_kind='LEAN_TO' AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND shelter.lifecycle_state='ACTIVE')" +
                ",EXISTS(SELECT 1 FROM construction_project cp JOIN world_object wb ON wb.id=cp.object_id JOIN world_object body ON body.current_location_id=wb.current_location_id WHERE body.id=c.id AND cp.project_kind='WINDBREAK' AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND wb.lifecycle_state='ACTIVE')" +
                ",EXISTS(SELECT 1 FROM construction_project cp JOIN world_object rc ON rc.id=cp.object_id JOIN world_object body ON body.current_location_id=rc.current_location_id WHERE body.id=c.id AND cp.project_kind='RAIN_COVER' AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND rc.lifecycle_state='ACTIVE')" +
                ",EXISTS(SELECT 1 FROM construction_project cp JOIN world_object ss ON ss.id=cp.object_id JOIN world_object body ON body.current_location_id=ss.current_location_id WHERE body.id=c.id AND cp.project_kind='SUNSHADE' AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND ss.lifecycle_state='ACTIVE')" +
                ",(EXISTS(SELECT 1 FROM construction_project cp JOIN world_object en ON en.id=cp.object_id JOIN world_object body ON body.current_location_id=en.current_location_id WHERE body.id=c.id AND " + com.devosphere.draugr.construction.Shelters.ENCLOSING + " AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND en.lifecycle_state='ACTIVE') OR " + com.devosphere.draugr.construction.Shelters.lentByAPeople("c.id") + ")" +
                ",(EXISTS(SELECT 1 FROM item_instance ii JOIN world_object hw ON hw.id=ii.object_id JOIN world_object body ON body.current_location_id=hw.current_location_id WHERE body.id=c.id AND ii.item_key='smoke_hood' AND hw.lifecycle_state='ACTIVE')" +
                " OR EXISTS(SELECT 1 FROM construction_project cp JOIN world_object sv ON sv.id=cp.object_id JOIN world_object body ON body.current_location_id=sv.current_location_id WHERE body.id=c.id AND cp.project_kind='SMOKE_VENT' AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND sv.lifecycle_state='ACTIVE'))" +
                ",EXISTS(SELECT 1 FROM equipment_attachment e JOIN item_instance ii ON ii.object_id=e.item_id WHERE e.chronicle_id=c.id AND ii.item_key='smoke_face_wrap')" +
                // 13: the ground the body is actually standing on, so the weather it endures can be the
                // weather that falls THERE rather than the world's single sky. See the note on the extractor.
                ",wc.id" +
                " FROM chronicle c JOIN world_object standing ON standing.id=c.id" +
                " LEFT JOIN world_chunk wc ON wc.id=standing.current_location_id" +
                // THE SKY WHERE THE BODY STANDS, not the world's only front (#912). A body three chunks
                // outside the storm is not being rained on, and this is the query that decides whether it is.
                " CROSS JOIN LATERAL local_sky(wc.id) ww WHERE c.id=?", result -> {
                    if (!result.next()) return new Environment("CLEAR",0,18,0,0,false,false,false,false,false,false,false);
                    // The body endures the weather where it STANDS (#37). Everything else in the simulation had
                    // already learned this: the Body HUD, the prose, the backdrops and the senses all run the
                    // world's single sky through BiomeClimate first, so a peak is colder and windier than the
                    // valley under one front. The physiology read went straight to world_weather and never
                    // touched world_chunk — so a Chronicle on a mountain was chilled as though they were in the
                    // lowlands, and a Chronicle sheltering inside a cave took the open mountain's wind.
                    //
                    // The gap is not small. Across this world the lapse-plus-latitude term alone runs to -15.6C
                    // on mountain ground and averages -9.9C there; CAVE_INTERIOR carries a wind offset of -200,
                    // which is the entire reason anything dens in one. Altitude was decoration: climbing cost
                    // the body nothing, and a cave sheltered it from nothing.
                    //
                    // The reading is LocalWeatherService's, the one the HUD, the prose and the build gates use, so
                    // the body cannot be chilled by a different sky from the one it is told about. Only a body
                    // standing nowhere falls back to the front unmodulated.
                    UUID ground = result.getObject(13, UUID.class);
                    com.devosphere.draugr.simulation.BiomeClimate.Local here = ground != null
                        ? com.devosphere.draugr.simulation.LocalWeatherService.at(jdbc, ground)
                        : com.devosphere.draugr.simulation.BiomeClimate.at(null, 0, 500, 0, 1,
                            result.getString(1), result.getBigDecimal(3).doubleValue(), result.getInt(4));
                    // Phase comes from the local reading too: snow does not soak a body the way rain does, and a
                    // cold storm is a blizzard. Intensity stays global — that is the front's own strength.
                    return new Environment(here.kind(), result.getInt(2), here.temperatureC(), here.windKph(),
                        result.getInt(5), result.getBoolean(6), result.getBoolean(7), result.getBoolean(8),
                        result.getBoolean(9), result.getBoolean(10), result.getBoolean(11), result.getBoolean(12));
                }, id);
            double core = rs.getBigDecimal(6).doubleValue();
            // Full shelter cuts the wind most; a bare-hand windbreak (#195) cuts it partly, but it is not shelter.
            double effectiveWind = environment.shelter() ? environment.wind() * .25 : (environment.windbreak() ? environment.wind() * .5 : environment.wind());
            // What the chronicle is wearing finally counts. Summed insulation across worn
            // garments is capped at 80%, so no stack of rags makes a body invulnerable —
            // clothing buys time against the cold, it does not repeal it.
            Integer worn = jdbc.queryForObject(
                // Plus whatever THIS garment has been stuffed or lined with (#37, V391). A property of the
                // object, not of its kind: these boots are packed with dry grass and those ones are not.
                "SELECT COALESCE(SUM(d.insulation_value + COALESCE(i.lining_bonus,0)),0) FROM equipment_attachment e " +
                "JOIN item_instance i ON i.object_id=e.item_id " +
                "JOIN item_definition d ON d.item_key=i.item_key " +
                "JOIN world_object w ON w.id=e.item_id AND w.lifecycle_state='ACTIVE' " +
                "WHERE e.chronicle_id=?", Integer.class, id);
            double retained = 1.0 - Math.min(0.80, (worn == null ? 0 : worn) / 100.0);
            // Worn garments that SHED rain — hide, fur, leather, bark, a reed hat — keep the body far drier in the
            // wet than woven cloth, which soaks (#177 waterproofing). Summed water resistance across what is worn,
            // capped, so no outfit stays bone-dry in a storm — it slows the soaking, it does not repeal the rain.
            // Closes the water_resistance dead-read: garments could be waterproofed/oiled/hardened, but nothing read
            // it, so a waxed hide cloak soaked as fast as bare skin.
            Integer shed = jdbc.queryForObject(
                "SELECT COALESCE(SUM(d.water_resistance),0) FROM equipment_attachment e " +
                "JOIN item_instance i ON i.object_id=e.item_id " +
                "JOIN item_definition d ON d.item_key=i.item_key " +
                "JOIN world_object w ON w.id=e.item_id AND w.lifecycle_state='ACTIVE' " +
                "WHERE e.chronicle_id=?", Integer.class, id);
            double rainShed = 1.0 - Math.min(0.60, (shed == null ? 0 : shed) / 40.0);
            // Wet clothing insulates far worse than dry — the classic way people die of
            // cold in weather that is not, in itself, lethal.
            if (wetness >= 60) retained = Math.min(1.0, retained * 1.6);
            // A leaf sunshade (#195) cuts the radiant heat load when the air is hotter than the body — partial
            // relief from a hot day, not a cool room. It does nothing in the cold (the air is then a drain).
            double shadeFactor = environment.sunShade() && environment.ambient() > core ? 0.6 : 1.0;
            // A living body makes its own heat, and that is what actually holds core
            // temperature at 37C in air far colder than 37C. Without this term the model
            // had nothing opposing environmental drain, so core decayed toward ambient
            // and any ambient below 28C was eventually fatal regardless of preparation.
            // Fuel matters: a starving or exhausted body thermoregulates poorly, which
            // is why cold takes the hungry first — and why food, fire, and clothing all
            // have to fail together before a chronicle freezes.
            // WHAT THERE IS TO BURN, not how long since a meal (#960). This asked the clock -- a Chronicle
            // who had eaten an hour ago had full metabolic vigour however empty their reserves were, and one
            // who had eaten nothing for three weeks but had just had a berry was treated the same. It is the
            // store and the damage that decide whether a body can keep itself warm.
            double metabolicVigour = (reserves <= 2 || starvation >= 55 || energy < 15) ? .35 : 1.0;
            // Fire warming scales with fuel level: dying embers (1-30 min) = low, steady (31-90) = moderate,
            // well-fed (91+) = good. How fast it warms is the whole of what a fire's quality means now: the
            // old per-tick ceiling on how much of the gap one tick could close was the thing that made a
            // span's LENGTH decide the answer, and it is gone (#1067). A better fire warms you sooner, not
            // to a different temperature.
            double fireRate = environment.fuelMinutes() <= 0 ? 0
                            : environment.fuelMinutes() <= 30 ? 0.6 : environment.fuelMinutes() <= 90 ? 1.4 : 2.0;
            // WHAT THIS BODY IS USED TO (#951). A Chronicle who has wintered defends their set point in air
            // that would have taken ground off them on their first morning. Read as it stands at the start of
            // the span, with the rest of the raw state, so the weather acts on the body that met it.
            //
            // AND HOW WELL IT RESISTS A SICKNESS (#950), read in the same breath for the same reason: the
            // span acts on the body that met it. Defaulted to the ordinary 0.5 and not to 0, matching the
            // column — a body with no row is an ordinary body, never an undefended one.
            double[] used = jdbc.query(
                "SELECT cold_acclimation, heat_acclimation, immune_health FROM chronicle_capability_adaptation WHERE chronicle_id=?",
                r -> r.next() ? new double[]{r.getDouble(1), r.getDouble(2), r.getDouble(3)}
                              : new double[]{0, 0, ORDINARY_DEFENCE}, id);
            double defended = used[2];
            // HOW BROAD THE DIET HAS BEEN, counted from the families eaten inside the window and nothing
            // else. One row per family per Chronicle (V507), so this is a count over at most twenty-three
            // rows and the tenth helping of one root is worth exactly what the first was.
            double variedFare = howVariedTheFare(jdbc.queryForObject(
                "SELECT count(*) FROM chronicle_recent_fare WHERE chronicle_id=? AND last_eaten_at >= ?",
                Integer.class, id, Timestamp.from(now.minus(FARE_WINDOW))));
            // AND THE WHOLE SPAN AT ONCE, in closed form, because the air, the body and the fire are all
            // pulling at one temperature and were being applied as three independent fractions of it (#1067).
            Thermal warmth = thermoregulate(core, hours, environment.ambient(), effectiveWind,
                                            retained, shadeFactor, metabolicVigour, fireRate,
                                            used[0], used[1]);
            core = warmth.core();
            // A body cannot be chilled below the air around it. Wind and wet carry heat
            // away faster, but they cannot take a body past equilibrium with its
            // surroundings — without this floor the uncapped wind term drove core
            // temperature below ambient without limit, and every chronicle froze to
            // death on a mild day. Cold air still kills; a 20C day no longer does.
            if (environment.fuelMinutes() == 0 && environment.ambient() < 37.0)
                core = Math.max(Math.min(environment.ambient(), 36.6), core);
            core = Math.max(20, Math.min(45, core));
            // Rain wets the body less under a roof; a leant rain cover (#195) sheds some of it, but far less than
            // true shelter — it has no walls and turns only the worst of a shower.
            if ("RAIN".equals(environment.kind()) || "STORM".equals(environment.kind())) wetness = clamp((int)Math.round(wetness + hours * (environment.intensity() / (environment.shelter() ? 28.0 : (environment.rainCover() ? 15.0 : 7.0))) * rainShed));
            if (environment.fuelMinutes() > 0) wetness = clamp((int)Math.round(wetness - hours * 14));
            // Woodsmoke in an enclosed shelter with an unvented fire fouls the air (#198): a small, non-lethal
            // pressure toward illness. A smoke hood at the hearth vents it away entirely; a worn smoke face wrap
            // only cuts what is breathed, so it eases but does not end the exposure — the real fix is the vent.
            //
            // AND ONLY FOR A BODY THAT IS UNDER THE ROOF (#1172). This asked whether a hut and a burning fire shared the
            // tile, and nothing about where the Chronicle was: Chronicle 60 rested "outdoors beside the fire for 1 hour
            // in the fresh air", was charged the hut's smoke for the hour, and since any illness pressure stops mending
            // altogether, a warm, clean, fed rest left the fever climbing. Each act now says whether its span was spent
            // under the roof (ChronicleActionService.underTheRoof), and the smoke is breathed only there. The open-air
            // plume of a fire beside you is not modelled, and is not charged as if it were the hut's.
            Boolean underRoof = jdbc.queryForObject("SELECT under_roof FROM chronicle_physiology WHERE chronicle_id=?", Boolean.class, id);
            boolean smoke = environment.enclosed() && environment.fuelMinutes() > 0 && !environment.vented()
                && !Boolean.FALSE.equals(underRoof);
            // WHAT WAS BREATHED, written by the one code that decides it, for the narration to report (#1172). A span
            // with no time in it measured nothing and keeps the last real reading.
            if (hours > 0) jdbc.update("UPDATE chronicle_physiology SET breathed_smoke=? WHERE chronicle_id=?", smoke, id);
            double smokePressure = smoke ? hours * (environment.smokeWrap() ? .15 : .4) : 0;
            // A camp choked with refuse (#218) breeds disease: filth left to pile up where a Chronicle lives is a
            // non-lethal pressure toward illness, like a foul body or a smoky shelter. A built latrine/refuse pit
            // keeps the ground clean (it disposes of refuse in the world tick), so this only bites a neglected camp.
            // Zero when the ground is clean or has no refuse row at all.
            int refuse = jdbc.queryForObject(
                "SELECT COALESCE((SELECT cr.refuse_level FROM chunk_refuse cr JOIN world_object body ON body.current_location_id=cr.chunk_id WHERE body.id=?),0)",
                Integer.class, id);
            double refusePressure = refuse >= 60 ? hours * .5 : 0;
            // ============ AND IT IS CHARGED BY THE HOUR, NOT BY THE ACTION (#1060) ============
            // Every one of these pressures was rounded UP to a whole point per tick, and every resolved
            // action ticks the body. So a Chronicle living in a smoky, unvented hut with no water to wash
            // in paid one whole point for the filth and one for the smoke on EVERY act, however short: ten
            // five-minute jobs in an hour cost twenty points where the same hour in one piece cost one.
            // Chronicle 58 was dead of Systemic Illness in a day and seventeen minutes, and the thing
            // killing it was being asked questions.
            //
            // These are rates per hour and they are kept as rates now. The sum goes through integrate()
            // below with a carry, which is how starvation, reserves and nutrition have always done it —
            // illness was the last counter still rounding, and the only one that kills at a hundred.
            double rawIllnessPressure = (hygiene <= 10 ? hours * .4 : 0) + (wetness >= 70 && core < 36.0 ? hours * .6 : 0)
                                   + (injury >= 60 ? hours * .15 : 0) + smokePressure + refusePressure;
            // AND WHAT THE BODY HAS BUILT UP AGAINST ALL OF IT (#950). A Chronicle who has been kept warm,
            // dry, clean, fed on a varied diet and rested for weeks is harder to make ill than one who has
            // not — which was true of nothing until now, because howWellKept() reads only this instant.
            // Eased by at most 40%: the filthy camp still gets you, it just takes longer.
            double illnessPressure = pressureAgainstDefence(rawIllnessPressure, defended);
            // AND THE BODY MENDS (#909). Illness only ever rose. Every source of it above is answerable —
            // wash, get dry, get warm, vent the hearth, dig a latrine, dress the wound that is feeding it —
            // and answering every one of them left the Chronicle exactly as sick as before, with illness
            // above 80 meaning Critical and 100 meaning death. A Chronicle who had put right everything the
            // simulation held against them still had nowhere to go but down. That is not a survival game;
            // it is a countdown with chores.
            //
            // Mending only when NOTHING is still driving it — a body does not fight off a sickness while
            // sitting soaked in a smoke-filled hut — and then at a rate set by how well it is being kept.
            // Warm, dry, clean, fed and watered, rested: three of those to mend at all, and all five to mend
            // at the speed the worst single pressure above would have raised it. Deliberately slow. Getting
            // out of this is days of looking after yourself, which is the point.
            int keptHowWell = howWellKept(core, wetness, hygiene, reserves, nutrition, starvation, water, sleepDebt);
            // And thrown off FASTER by a body that has built something up (#950), by up to half again. The
            // other half of the same idea as the pressure above: #909 decided what good care is worth per
            // hour, and #950 decides what a history of it is worth on top.
            double mending = illnessPressure > 0 || illness <= 0 ? 0
                        : mendingWithDefence(illnessMended(hours, keptHowWell), defended);
            // WHICH WAY IT IS GOING, written down by the one piece of code that knows (#909). The reading
            // repeats this rather than working it out a second time against a partial view of the world.
            //
            // A DIRECTION, SO IT IS A RATE (#1060). Only the sign of this is ever read. Taken as the raw
            // amount for the span it would say "holding where it is" for every span shorter than two and a
            // half hours now that the amounts are fractional, which is the same defect in the report that
            // the carry just took out of the number. Per hour, and never rounded to nothing while something
            // is still moving: a body being made sicker is told so after five minutes as after five hours.
            double trendPerHour = hours > 0 ? (illnessPressure - mending) / hours : 0;
            int illnessTrend = trendPerHour > 0 ? Math.max(1, (int) Math.round(trendPerHour))
                             : trendPerHour < 0 ? Math.min(-1, (int) Math.round(trendPerHour)) : 0;
            // A tick in which no time passed measured nothing, so it must not overwrite what the last real one
            // measured. Every resolved action ticks the body to the world clock first — including `check
            // myself`, the act that READS this — and a zero-hour tick computes zero pressure and zero mending,
            // so it reported a sickness being fed by filth as "holding where it is" (CI, #909). The update
            // below keeps the stored trend unless hours > 0.
            Carried sickness = integrate(illness, illnessCarry, illnessPressure - mending, 0, 100);
            illness = sickness.value(); illnessCarry = sickness.carry();
            // ============ WHAT A BODY ACTUALLY DOES WITH FOOD (#959) ============
            // Four things, because there are four things, and one counter was doing all of them. A stomach
            // empties into a store; the store is spent by living; when the store is gone the body begins
            // taking itself apart, and that damage is not undone by the next mouthful.
            // DIGESTION: the stomach empties at a steady rate, and what leaves it becomes reserve. A full
            // stomach (1200 ml) takes about thirteen hours to clear, which is why a meal carries you
            // through a night and not through a week.
            // AT THE RATE OF WHAT IS IN THERE (#962). The flat 90 ml/h treated a skin of water and a
            // slab of pemmican as the same job of work. digest_ml_per_hour is the bulk-weighted mean of
            // the foods actually swallowed, so water is gone in minutes and fat sits for half a day.
            int digested = (int) Math.min(fullness, Math.round(hours * digestRate));
            // AND THE NOURISHMENT LEAVES IN STEP WITH THE BULK IT CAME IN WITH. Pro rata rather than
            // per-item, because a stomach is a mixture and tracking every mouthful in it would be a
            // second account of the same thing -- the exact mistake #959 took apart.
            int kcalReleased = fullness > 0 ? (int) Math.round(stomachKcal * (digested / (double) fullness)) : 0;
            fullness -= digested;
            stomachKcal = fullness == 0 ? 0 : Math.max(0, stomachKcal - kcalReleased);
            // Nutrition decides how much good the food does: a poorly nourished gut takes up less of what
            // passes through it. Bounded well away from zero so a poorly fed body still gets something
            // from what it eats -- it has to, or it could never climb out.
            double worth = assimilationWorth(nutrition);
            // KCAL_PER_RESERVE_POINT is the whole bridge between the catalogue's real numbers and the
            // body's store. See its javadoc for why 110 leaves the staple diet worth what it was.
            double gained = kcalReleased / (double) KCAL_PER_RESERVE_POINT * worth;

            // EXPENDITURE: basal cost, plus the cold, plus being ill. Work is charged separately by the act
            // that did it, as it always has been.
            double basal = hours * BASAL_POINTS_PER_HOUR;
            // THE COLD OVER THE WHOLE SPAN, not the cold the body ENDED in (#1049).
            //
            // This priced every hour of the interval at the core temperature thermoregulation had just left
            // the body at, which is the coldest it got. Over a long span that is wildly too much: measured on
            // a bare-skinned body at 18 °C, twelve one-hour spans charged 10.3 reserve points of cold and one
            // twelve-hour span charged 19.2 for the identical food, time and weather — a ten-point difference
            // in the balance that depended on nothing but how finely the player sliced their play. #1049 asks
            // for exactly this: "equivalent food/time/exposure divided into short versus long actions gives
            // comparable aggregate results", and "account for fire/temperature trajectories during long
            // intervals rather than relying only on endpoint conditions where this affects the result".
            //
            // #1049 used the mean of where the body started and where it finished — the trapezoid rule,
            // exact for a straight line — and said a proper integral would cost a query per step. THAT TURNED
            // OUT TO BE WRONG, and #1067 is where it was paid for, TWICE.
            //
            // First because the trajectory is an exponential approach and it is CONVEX, so the trapezoid sits
            // above the true mean and further above it the longer the span. And then because the price itself
            // has a CEILING on it — min(1.6, ...) — and a ceiling evaluated at the span's mean temperature is
            // not the integral of a ceilinged rate: min is concave, so the one sits above the other by an
            // amount that depends on how the span was cut. Twelve hours of one weather came to 18.79 reserve
            // points in one piece and 20.00 in twelve, which is what kept
            // theSameFoodAndTimeInShortOrLongSpansAgree from being able to assert the store at all.
            //
            // So the cold is summed ALONG the curve now rather than guessed from its average, in fixed
            // five-minute steps that any slicing of the same elapsed time visits identically. It costs
            // arithmetic over a closed form, not a query. See chillAlong.
            double chill = warmth.chillPoints();
            double fever = hours * feverPointsPerHour(illness);
            double spent = basal + chill + fever;

            // ONE AUTHORITATIVE BALANCE, FRACTION INCLUDED (#1049).
            //
            // This read `reserves + gained - spent` and left reservesCarry out of it — then, forty lines down,
            // added the OLD carry back on to whatever store survived. So a fraction of a reserve point was
            // real energy the body owned and could never spend, and the deficit test could not see it:
            //
            //   reserves 0, carry 0.8, gained 0.1, spent 0.2
            //     true balance   0 + 0.8 + 0.1 - 0.2 = 0.7, nothing uncovered
            //     what it did    0 + 0.1 - 0.2 = -0.1 -> STARVATION DAMAGE, store clamped to 0,
            //                    and the 0.8 kept, unspent, for next time
            //
            // That is #997's carry doing harm: I made the fraction PERSIST and did not make it COUNT. A body
            // at 98/100 starvation with 0.81 of a point in hand was being told it had nothing, taking tissue
            // damage for a tenth of a point it was holding all along, and doing it again every interval.
            //
            // The balance is one continuous number now. Everything the body has and everything it burns goes
            // in before the question is asked, and only genuinely uncovered expenditure is deprivation.
            double store = reserves + reservesCarry + gained - spent;
            // ============ A SHORTFALL IS NOT YET AN INJURY (#1049) ============
            //
            // This damaged tissue the instant expenditure went uncovered, and starvation damage does not come
            // back off by itself. So one interval where digestion had not quite kept up with upkeep was
            // recorded as a wound — and #1049 requires "an explicit configurable accumulated
            // uncovered-deficit/grace measure", so that "normal between-meal/overnight periods with adequate
            // stores must be tolerated" and "a brief digestion shortfall must not immediately count as
            // starvation tissue damage", while sustained inadequate intake still does harm and still kills.
            //
            // uncovered_deficit_points is that measure. Uncovered expenditure accumulates into it; hours whose
            // upkeep the body DID cover pay it back down. Only the portion past DEFICIT_GRACE_POINTS — about
            // eight hours of basal upkeep, one empty night — becomes tissue damage, and it is charged at
            // exactly the rate it was charged at before, so deprivation past the grace progresses on the
            // schedule it always did.
            if (store < 0) {
                double uncovered = -store;
                // What is left of the grace, and therefore how much of this interval's shortfall is forgiven.
                // The ceiling below bounds the number that is STORED and must never bound the harm: capping
                // first and taking the difference meant a body already at the ceiling stopped being hurt by
                // further deprivation, and a Chronicle at 99 of 100 with nothing to eat lived through a tick
                // that should have killed it.
                double graceLeft = Math.max(0, DEFICIT_GRACE_POINTS - uncoveredDeficit);
                double damaging = Math.max(0, uncovered - graceLeft);
                uncoveredDeficit = Math.min(DEFICIT_CEILING_POINTS, uncoveredDeficit + uncovered);
                if (damaging > 0) {
                    Carried worse = integrate(starvation, starvationCarry, Math.min(damaging, hours * 0.9) * 0.5, 0, 100);
                    starvation = worse.value(); starvationCarry = worse.carry();
                }
                store = 0;
            } else {
                // AND BEING FED MAKES THE SHORTFALL GOOD AGAIN. An hour whose upkeep is covered repays an
                // hour's worth of what was missed, so the grace is a window the body can earn back rather
                // than a one-off allowance it spends once and never has again.
                uncoveredDeficit = Math.max(0, uncoveredDeficit - hours * BASAL_POINTS_PER_HOUR);
                // AND A BODY BETWEEN MEALS IS STILL A FED BODY (#1049). The gate was `digested > 0`, so
                // mending stopped the moment the stomach ran dry — which is every night, and every gap
                // between meals. A Chronicle eating substantial cooked meals and sleeping under cover could
                // only mend during the hours it happened to be digesting, and the deficit above was free to
                // undo that progress in all the hours it was not. Fifty-three starvation increases against
                // one decrease, measured.
                //
                // What adequacy actually looks like is A STORE THE BODY IS NOT RUNNING DOWN: either food is
                // coming in now, or there is a real reserve behind it. STORE_THAT_IS_NOT_HAND_TO_MOUTH is
                // what separates that from a nibbled snack — a body kept at a fraction of a point by
                // repeated scraps has `digested > 0` and no store, and does not mend.
                if (store > 0 && (digested > 0 || store >= STORE_THAT_IS_NOT_HAND_TO_MOUTH) && starvation > 0) {
                    // AND IT MENDS, slowly, only while genuinely fed, and SLOWER THE DEEPER IT IS (#960:
                    // "Severe deprivation should take longer to recover from than a short deficit"). A body
                    // that has spent weeks taking itself apart has to put itself back together, and the
                    // putting back is not the same work as the taking apart.
                    //
                    // Hydration and rest have to be there too, which is #960's "consistent nutrition,
                    // hydration, rest and reduced exertion gradually reverse starvation damage" -- a body
                    // mending on no water and no sleep is not mending.
                    double depth = 1.0 - Math.min(0.75, starvation / 140.0);
                    double kept = (water < 18 ? 1.0 : 0.45) * (sleepDebt < 20 ? 1.0 : 0.6);
                    double mend = hours * 0.11 * depth * kept;
                    Carried better = integrate(starvation, starvationCarry, -Math.min(mend, 4), 0, 100);
                    starvation = better.value(); starvationCarry = better.carry();
                }
            }
            // The store still carries its fraction — a five-minute act costs 0.07 of a point, and rounding
            // that away made a body's upkeep depend on how finely the player sliced their play — but the
            // carry is NOT added again here (#1049). It is already inside `store`: this only splits the one
            // balance back into a whole part and a remainder. Passing the old carry in a second time was the
            // other half of the double-count that let a fraction be kept and never spent.
            Carried kept2 = integrate(0, 0, Math.min(100, store), 0, 100);
            reserves = kept2.value(); reservesCarry = kept2.carry();

            // NUTRITION follows what has actually been going in, over weeks rather than hours. Fed, it
            // climbs; unfed, it slips; and it moves slowly enough that a single good meal does not make a
            // well-nourished body of a starved one.
            // AND IT FOLLOWS WHAT THE FOOD ACTUALLY WAS (#962). `digested > 0` was true of a stomach
            // full of leaves, so a body could live on watercress and grow better nourished every day.
            // Energy density is the whole difference: about 1.4 kcal/ml for a mixed diet, 0.1 for greens.
            double density = digested > 0 ? kcalReleased / (double) digested : 0;
            // AND FOR THE PART OF THE SPAN IT WAS ACTUALLY DIGESTING THROUGH (#1049). This asked only
            // whether anything had digested, so one long span counted its whole length as fed if a single
            // millilitre moved: twelve hours with a stomach that emptied after ten drifted +1.08 as one
            // span and +0.79 as twelve hourly ones — the same food over the same time worth different
            // nourishment depending on how finely the player sliced their play, which is what the ticket's
            // "equivalent food/time divided into short versus long actions" criterion is about.
            //
            // The digesting fraction is what the stomach could supply against what the span could take, so
            // the fed rate applies to the hours food was moving and the unfed rate to the hours it was not.
            // Exact: the hourly run and the single span now agree to four decimals.
            double digestingFraction = hours > 0 && digestRate > 0
                ? Math.min(1.0, digested / (hours * (double) digestRate)) : 0;
            double fedRate = density >= 0.80 ? 0.09 : density >= 0.35 ? 0.02 : -0.03;
            double dietDrift = hours * (fedRate * digestingFraction - 0.055 * (1 - digestingFraction));
            if (reserves == 0) dietDrift -= hours * 0.05;
            Carried fed = integrate(nutrition, nutritionCarry, dietDrift, 0, 100);
            nutrition = fed.value(); nutritionCarry = fed.carry();

            // AND ENERGY CANNOT EXCEED WHAT THERE IS TO SPEND (#960: starvation "must influence Health,
            // Energy, Condition..."). Energy is what a body can do right now and reserves are what it has to
            // do it with, so a Chronicle with an empty store cannot be Rested however long they have lain
            // down -- they can be less exhausted, and that is all. The floor of 20 is deliberate: a starving
            // body can still get up, which is why starvation takes weeks to kill rather than hours.
            // AND THE ACCOUNT OF IT (#960: "Record why starvation worsens or improves"). The cause is named
            // from what actually drove the deficit, which the tick is the only thing that knows: a fever
            // burning the store, the cold burning it, or simply nothing going in. It goes to #953's ledger,
            // so a Chronicle's starvation can be reconstructed afterwards rather than merely observed.
            if (starvation != starvationAtStart) {
                String why = fever > chill && fever > 0 ? "ILLNESS"
                           : chill > 0 ? "EXPOSURE"
                           : "NOURISHMENT";
                metrics.recordApplied(id, "STARVATION_SEVERITY", starvationAtStart, starvation,
                    starvation > starvationAtStart ? why : "NOURISHMENT", null,
                    starvation > starvationAtStart
                        ? (fever > chill && fever > 0 ? "a sickness burning through the store"
                           : chill > 0 ? "the cold burning through the store" : "nothing going in")
                        : "being fed, watered and rested",
                    (int) Math.max(1, Math.round(hours * 60)), now);
            }
            if (reserves != reservesAtStart)
                metrics.recordApplied(id, "ENERGY_RESERVES", reservesAtStart, reserves,
                    reserves > reservesAtStart ? "NOURISHMENT" : "EXPOSURE", null,
                    reserves > reservesAtStart ? "food digesting" : "the cost of being alive",
                    (int) Math.max(1, Math.round(hours * 60)), now);

            // AND WHAT THE SPAN TAUGHT THE BODY (#951). Judged on the core the span actually ended at, the
            // weather it ended in, and whether this body had anything spare to adapt WITH -- a Chronicle
            // starving in the cold is not hardening to it, they are wearing down. Through move(), so each
            // change lands on #953's ledger with its cause, its exposure and the recovery it happened under,
            // and so the player hears about it through whatIsFelt when it is far enough to feel.
            double ableToAdapt = howWellPlacedToAdapt(energy, reserves, starvation, illness, sleepDebt);
            Hardening taught = whatTheSpanTaught(environment.ambient(), core, hours, used[0], used[1], ableToAdapt);
            if (!taught.nothing()) {
                int exposed = (int) Math.max(1, Math.round(hours * 60));
                boolean hurtByIt = core < COLD_INJURY_BELOW_C || core > HEAT_INJURY_ABOVE_C;
                String lost = hurtByIt ? "INJURY" : whatHeldTheBodyBack(reserves, starvation, illness);
                String why = hurtByIt ? "the weather doing damage rather than teaching"
                           : "ILLNESS".equals(lost) ? "too sick to hold what the weather had taught"
                           : "NOURISHMENT".equals(lost) ? "nothing spare to hold what the weather had taught"
                           : "too spent to hold what the weather had taught";
                if (taught.cold() != 0)
                    metrics.move(id, "COLD_ACCLIMATION", taught.cold(),
                        taught.cold() > 0 ? "EXPOSURE" : lost, null,
                        taught.cold() > 0 ? "cold endured and come through" : why, exposed, ableToAdapt, now);
                if (taught.heat() != 0)
                    metrics.move(id, "HEAT_ACCLIMATION", taught.heat(),
                        taught.heat() > 0 ? "EXPOSURE" : lost, null,
                        taught.heat() > 0 ? "heat endured and come through" : why, exposed, ableToAdapt, now);
            }

            // AND WHAT THE SPAN DID TO ITS DEFENCE AGAINST SICKNESS (#950). Judged on the span that has just
            // happened: how well the body was kept through it, how broad the diet behind it has been, whether
            // a sickness was being carried or thrown off, and whether anything was straining it. Through
            // move() like the two above, so each change lands on #953's ledger with its cause and the state
            // it happened under, and so a meaningful shift is FELT rather than merely stored.
            //
            // There is deliberately no per-meal term anywhere: the ticket requires that repeated consumption
            // in a short period must not erase a severe illness, and the way that is guaranteed is that food
            // reaches this number only through sustained nutrition and distinct families -- both of which a
            // tenth helping in one hour moves by nothing at all.
            double defenceMoved = whatCareDidForDefence(hours, keptHowWell, variedFare, illness,
                                                        illnessTrend < 0, stress, sleepDebt, defended);
            if (defenceMoved != 0) {
                boolean built = defenceMoved > 0;
                boolean cameThrough = illnessTrend < 0 && illness >= ILLNESS_WORTH_SURVIVING;
                metrics.move(id, "IMMUNE_HEALTH", defenceMoved,
                    built ? (cameThrough ? "RECOVERY" : "NOURISHMENT")
                          : whatCostTheDefence(illness, keptHowWell,
                                               isFedEnoughToMend(reserves, nutrition, starvation)),
                    null,
                    built ? (cameThrough ? "a sickness fought off and come through"
                                         : "being properly kept, on food with some breadth to it")
                          : illness > 0 ? "the cost of carrying a sickness"
                          : keptHowWell <= KEPT_SO_BADLY_IT_COSTS ? "cold, filth, hunger and no rest"
                          : "a body run past what it had to give",
                    (int) Math.max(1, Math.round(hours * 60)), variedFare, now);
            }

            int energyCeiling = 20 + (int) Math.round(reserves * 0.8);
            if (energy > energyCeiling) energy = energyCeiling;
            // Deep starvation takes the ceiling down further: a body this far gone has nothing to give.
            if (starvation >= 60) energy = Math.min(energy, 35);
            // Every physiological death vector terminates here. Trauma (injury_severity
            // at its ceiling) is the path a grievous mauling or an accumulation of
            // untreated wounds takes: without it, a chronicle savaged to the limit
            // would live on indefinitely, since a single wound rarely bleeds past the
            // exsanguination threshold on its own.
            // STARVATION KILLS, NOT THE CLOCK (#960). The old rule was "721 hours since eating", which meant
            // a Chronicle who had eaten well every other day for a month died on the same schedule as one who
            // had eaten nothing, because the counter was reset by a mouthful and the threshold never asked
            // what the mouthful had done. starvation_severity is the damage itself, so death now follows the
            // damage. The elapsed-hours clause is GONE from this condition, which is what #960 asks for:
            // "Replace the fixed elapsed-food death rule with the implemented starvation model."
            if (starvation >= 100 || water > DEHYDRATION_DEATH_HOURS || bloodLoss > 3500 || injury >= 100 || illness >= 100 || core < 28.0 || core > 42.0) {
                String cause = water > DEHYDRATION_DEATH_HOURS ? "Critical Dehydration" : starvation >= 100 ? "Critical Starvation" : bloodLoss > 3500 ? "Critical Blood Loss" : injury >= 100 ? "Fatal Trauma" : core < 28.0 ? "Severe Hypothermia" : core > 42.0 ? "Severe Hyperthermia" : "Systemic Illness";
                // The body as it was at the moment it stopped, recorded whole (#957): the snapshot used to
                // label a Chronicle who died of cold with a health read from injury and illness alone.
                Vitals dying = new Vitals(injury, illness, bloodLoss, core, food, water, energy, sleepDebt, wetness, hygiene, bladder, bowel, pain, stress, fullness, reserves, nutrition, starvation);
                // AND THE BODY THEY ARE REMEMBERED BY IS THE BODY THEY HAD (#984). This wrote the death
                // snapshot's Hunger from the CLOCK while the living HUD had been reading it from the stomach
                // since #959, and the two do not even share a vocabulary: a remembered body could never read
                // "Full", "Peckish" or "Empty", and could still read "Starving" -- the label #959 retired,
                // because what going without actually does is starvation_severity, and that reports through
                // Condition and Health. Since #962 made the clock history rather than a debt, ONE BILBERRY
                // resets it, so a Chronicle who nibbled a berry and was then killed by a bear was recorded
                // as "Satisfied" with four millilitres in them. `dying` is built on the line above and has
                // held the stomach all along.
                UUID deathLocation = jdbc.query("SELECT current_location_id FROM world_object WHERE id=?", result -> result.next() ? result.getObject(1, UUID.class) : null, id);
                relocatePossessions(id, deathLocation, now);
                releaseTheirStock(id, ts);
                jdbc.update("INSERT INTO chronicle_death_snapshot (chronicle_id,died_at,death_location_id,cause,body_snapshot) VALUES (?,?,?,?,jsonb_build_object('health',?,'condition',?,'hunger',?,'thirst',?,'energy',?,'temperature',?,'wetness',?,'bladder',?,'bowel',?,'hygiene',?))",id,ts,deathLocation,cause,health(dying),conditionSummary(dying),hunger(dying.fullnessMl()),thirst(water),energy(energy),temperature(core),wetness(wetness),bladder(bladder),bowel(bowel),hygiene(hygiene));
                jdbc.update("UPDATE chronicle SET life_state = 'DEAD', died_at = ?, death_cause = ? WHERE id = ?", ts, cause, id);
                jdbc.update("UPDATE chronicle_body SET health = 'Dying', condition_summary = ? WHERE chronicle_id = ?", cause, id);
                jdbc.update("INSERT INTO chronicle_event (chronicle_id, occurred_at, event_type, payload) VALUES (?, ?, 'CHRONICLE_DIED', jsonb_build_object('cause', ?))", id, ts, cause);
                jdbc.update("INSERT INTO world_event (occurred_at, event_type, aggregate_id, payload) VALUES (?, 'CHRONICLE_DIED', ?, jsonb_build_object('cause', ?))", ts, id, cause);
            } else {
                jdbc.update("UPDATE chronicle_physiology SET last_metabolic_update = ?, hours_without_food = ?, hours_without_water = ?, energy_level = ?, core_temperature_c=?, wetness_level = ?, bladder_level = ?, bowel_level = ?, hygiene_level = ?, sleep_debt_hours=?, pain_level=?, stress_level=?, injury_severity=?, illness_severity=?, blood_loss_ml=?, illness_trend=CASE WHEN ? THEN ? ELSE illness_trend END, stomach_fullness_ml=?, stomach_kcal=?, energy_reserves=?, nutrition=?, starvation_severity=?, starvation_carry=?, reserves_carry=?, nutrition_carry=?, illness_carry=?, uncovered_deficit_points=?, asleep_from=CASE WHEN ? THEN NULL ELSE asleep_from END, asleep_until=CASE WHEN ? THEN NULL ELSE asleep_until END WHERE chronicle_id = ?", ts, BigDecimal.valueOf(food), BigDecimal.valueOf(water), energy, BigDecimal.valueOf(core), wetness, bladder, bowel, hygiene, BigDecimal.valueOf(sleepDebt), pain, stress, injury, illness, bloodLoss, hours > 0, illnessTrend, fullness, stomachKcal, reserves, nutrition, starvation, starvationCarry, reservesCarry, nutritionCarry, illnessCarry, uncoveredDeficit, windowSpent, windowSpent, id);
                // ONE BODY, ONE READING (#957). These locals are the body as this tick leaves it, so the label and the
                // death check above are now looking at the same fourteen numbers rather than three and seven.
                Vitals ticked = new Vitals(injury, illness, bloodLoss, core, food, water, energy, sleepDebt, wetness, hygiene, bladder, bowel, pain, stress, fullness, reserves, nutrition, starvation);
                BodyHudSnapshot body = snapshot(ticked);
                jdbc.update("UPDATE chronicle_body SET hunger = ?, thirst = ?, energy = ?, temperature = ?, wetness = ?, bladder = ?, bowel = ?, hygiene = ? WHERE chronicle_id = ?", body.hunger(), body.thirst(), body.energy(), body.temperature(), body.wetness(), body.bladder(), body.bowel(), body.hygiene(), id);
            }
            return null;
        });
    }

    @Transactional
    public void applyRelief(UUID chronicleId, boolean bowel) {
        String column = bowel ? "bowel_level" : "bladder_level";
        jdbc.update("UPDATE chronicle_physiology SET " + column + " = 0 WHERE chronicle_id = ?", chronicleId);
        jdbc.update("UPDATE chronicle_body SET " + (bowel ? "bowel" : "bladder") + " = 'Empty' WHERE chronicle_id = ?", chronicleId);
    }

    /**
     * The physiological cost of a personal physical act — moderate exertion with
     * no nourishment. Energy falls, the body burns through food and water faster,
     * hygiene degrades, the bladder fills. The tick makes no exception for why the
     * body is spent: repeated without eating, drinking, or resting, this depletes
     * toward exhaustion and dehydration like any other drain. The world applies
     * physics, not judgment. See DR-0019.
     */
    @Transactional
    public void applyPersonalActExertion(UUID chronicleId) {
        jdbc.update("UPDATE chronicle_physiology SET energy_level=GREATEST(0,energy_level-15), hours_without_food=hours_without_food+2, hours_without_water=hours_without_water+2, hygiene_level=GREATEST(0,hygiene_level-12), bladder_level=LEAST(100,bladder_level+5) WHERE chronicle_id=?", chronicleId);
        refreshBody(chronicleId);
    }
    /** A trivial exertion — venting frustration at scenery costs a little energy and nothing else. */
    @Transactional
    public void applyMinorExertion(UUID chronicleId, int energyCost) {
        jdbc.update("UPDATE chronicle_physiology SET energy_level=GREATEST(0,energy_level-?) WHERE chronicle_id=?", Math.max(0, energyCost), chronicleId);
        refreshBody(chronicleId);
    }

    /**
     * The physical cost of doing work, on top of the passive metabolic tick — hard labour tires and
     * dirties the body, so felling a tree or hauling stone is not free the way standing still is
     * (GitHub #27). Energy and hygiene fall by the intensity of the act; the survival loop then has to
     * answer for it with food, rest, and washing. No effect when both costs are zero.
     */
    @Transactional
    public void applyLabor(UUID chronicleId, PhysicalItemService items, int energyCost, int hygieneCost) {
        applyLabor(chronicleId, items, (double) energyCost, hygieneCost, energyCost >= 12);
    }

    /**
     * WHAT THE WORK COST, AT ITS OWN RATE AND WITHOUT ROUNDING IT AWAY (#987).
     *
     * <p>{@code energyCost} arrives as a FRACTION, because {@link Exertion} charges a tier's hourly rate for
     * the job's duration and a sedentary ten-minute job is a third of a point. Rounded per action that is
     * zero, so a hundred small jobs would cost a body nothing. {@code labour_carry} keeps the remainder, the
     * fifth carry on this table and the same {@link #integrate} the other four use.
     *
     * <p>{@code heavyWork} is passed rather than inferred from the cost. It used to be {@code energyCost >= 12},
     * which worked only because the flat per-action charge happened to equal the tier; under a rate an hour of
     * felling costs twelve and twenty minutes of it costs four, and inferring from the number would have
     * quietly switched off #217's sweat and thirst for every heavy job shorter than an hour.
     */
    @Transactional
    public void applyLabor(UUID chronicleId, PhysicalItemService items, double energyCost, int hygieneCost,
                           boolean heavyWork) {
        if (energyCost <= 0 && hygieneCost <= 0) return;
        // #77 — the load on your back. Until now the pack was free: a Chronicle hauled ninety kilos of stone across
        // a mountainside and tired exactly as much as one walking empty-handed, because nothing between the carry
        // limit and the body ever asked what was being carried. The limit refused an impossible load and permitted
        // everything under it at no cost, which is the one thing carrying is not.
        //
        // Work under a load costs up to twice the energy, in proportion to how near the body is to what it can
        // shoulder. Measured against the capacity the world actually grants — so conditioning, a carry pole, a yoke
        // or a pack frame all lighten the work they were made to lighten, and a TAMED beast dragging a travois
        // lightens it most of all, because the capacity it adds is capacity the body is not bearing. The beast
        // carries the load, so the body does not pay for it: that falls out of this rather than being written.
        double laden = loadFraction(items, chronicleId);
        energyCost = energyCost * (1 + laden);
        // AND THE AIR IT IS DONE IN (#951 asks for exertion as well as temperature). Splitting wood at 40 C in
        // the sun cost exactly what splitting it at 15 C cost; it costs more now. The sky is read where the
        // body STANDS, through local_sky, because that is the one weather reader (#912) -- and the Chronicle's
        // own hardening takes some of the extra off, which is the clearest thing acclimatisation buys.
        //
        // The reading is LocalWeatherService's, the SAME one the physiology tick, the HUD and the prose use.
        // Not local_sky's own column: that is the front, and the lapse rate and latitude that make a mountain
        // colder than the valley under it are applied on top. Asking the cheaper question here would have made
        // work on a peak cost what work in the lowlands costs while the body freezing on it knew better.
        Object[] here = jdbc.query(
            "SELECT standing.current_location_id, COALESCE(a.cold_acclimation,0), COALESCE(a.heat_acclimation,0) " +
            " FROM world_object standing LEFT JOIN chronicle_capability_adaptation a ON a.chronicle_id=standing.id " +
            " WHERE standing.id=?",
            r -> r.next() && r.getObject(1) != null
                ? new Object[]{r.getObject(1, UUID.class), r.getDouble(2), r.getDouble(3)} : null, chronicleId);
        if (here != null)
            energyCost *= weatherTaxOnWork(
                com.devosphere.draugr.simulation.LocalWeatherService.at(jdbc, (UUID) here[0]).temperatureC(),
                (Double) here[1], (Double) here[2]);
        // #217 — heavy exertion taxes the body beyond the energy it spends. Hard work (the Labor(12,·) heavy tier;
        // a failed half-effort passes a smaller cost and does neither) sweats the body — it leaves it damp, and that
        // damp then chills through the SAME wetness→cold→illness path as rain does unless dried at a fire or shelter
        // — and it dries the body from within, so a labouring Chronicle thirsts sooner than a resting one and must
        // drink more to keep up. New exposure/hydration vectors: the passive metabolism only ever dampened the body
        // from rain and only ever thirsted it with the passage of time, never from the labour itself.
        int sweat = heavyWork ? 3 : 0;
        double exertionThirst = heavyWork ? 0.5 : 0.0;
        // AND THE REMAINDER IS KEPT (#987). Read, integrated and written back, so a third of a point owed by
        // a ten-minute job is owed rather than rounded away — the same integrate() the other four carries use.
        Object[] held = jdbc.query(
            "SELECT energy_level, labour_carry, energy_reserves, labour_reserve_carry" +
            "  FROM chronicle_physiology WHERE chronicle_id=? FOR UPDATE",
            r -> r.next() ? new Object[]{r.getInt(1), r.getDouble(2), r.getInt(3), r.getDouble(4)} : null,
            chronicleId);
        int energyNow = held == null ? 0 : (Integer) held[0];
        double carried = held == null ? 0 : (Double) held[1];
        Carried spent = integrate(energyNow, carried, -Math.max(0, energyCost), 0, 100);
        // AND WHAT THE WORK COST TO EAT (#1042 requirement 5). Four lines above, heavy work sweats the body
        // and thirsts it; it did not make it one calorie hungrier. energy_reserves, stomach_kcal and
        // hours_without_food were drawn down by basal upkeep, the cold and illness alone — by being ALIVE,
        // never by what the body did — so a sixteen-hour day of hauling stone cost precisely the food that
        // sixteen hours by the fire cost: 0.65 points an hour, 10.4 points, 1,144 kcal. One question, two
        // readers, and they disagreed inside a single method.
        //
        // Charged from the energy figure this method has ALREADY finished computing, so the tier, the
        // duration, the load on the back (the (1 + laden) above) and the heat of the air are every one of
        // them in it without being read a second time. A second reading of any of them would be a second
        // model of the same question, which is the defect, not the fix. Exertion.reservePointsFor owns the
        // rate and derives it: a working day costs about what a day of being alive costs.
        //
        // Its own carry, not reserves_carry: that one belongs to the metabolic sweep, runs on a different
        // schedule, and two writers sharing one remainder would each silently lose the other's fraction.
        int reservesNow = held == null ? 0 : (Integer) held[2];
        double reserveCarried = held == null ? 0 : (Double) held[3];
        Carried eaten = integrate(reservesNow, reserveCarried,
            -Exertion.reservePointsFor(Math.max(0, energyCost)), 0, 100);
        jdbc.update("UPDATE chronicle_physiology SET energy_level=?, labour_carry=?, energy_reserves=?, labour_reserve_carry=?, hygiene_level=GREATEST(0,hygiene_level-?), wetness_level=LEAST(100,wetness_level+?), hours_without_water=hours_without_water+? WHERE chronicle_id=?",
            spent.value(), spent.carry(), eaten.value(), eaten.carry(),
            Math.max(0, hygieneCost), sweat, exertionThirst, chronicleId);
        refreshBody(chronicleId);
    }
    /**
     * How near this body is to what it can shoulder, 0 to 1 (#77) -- {@link com.devosphere.draugr.world.TravelPace#ladenness}.
     *
     * <p>Read from the same {@code currentLoad} the carry limit itself is judged by, rather than a second sum of
     * masses here — one definition of "laden", so the number that refuses a load and the number that costs a body
     * to carry one can never disagree. A body with no capacity recorded is treated as unladen rather than as
     * infinitely burdened, because a missing row must not silently double every cost in the game.
     */
    private double loadFraction(PhysicalItemService items, UUID chronicleId) {
        if (items == null) return 0;
        var load = items.currentLoad(chronicleId);
        int capacity = load.sustainedMassCapacityGrams();
        // AND THE CLOCK ASKS THE SAME QUESTION NOW (#1042). TravelPace slows a journey by how laden the
        // body is, so this division had to stop being written twice -- the figure that costs a body to
        // carry a load and the figure that slows its walk under one are the same figure.
        return com.devosphere.draugr.world.TravelPace.ladenness(load.massGrams(), capacity);
    }
    @Transactional
    public void eat(UUID chronicleId) { eat(chronicleId, com.devosphere.draugr.quality.QualityGrade.SOUND); }
    /** A food's workmanship grade scales how much it nourishes — bounded, so even a poor meal still staves off
     *  hunger and a fine one is only modestly better (#271); grade is a benefit, never a gate. */
    @Transactional
    public void eat(UUID chronicleId, com.devosphere.draugr.quality.QualityGrade grade) {
        eatPortion(chronicleId, ORDINARY_PORTION_ML, grade, 0);
    }

    /** An unremarkable helping: what "eat" means when nothing says how much. #962 gives foods their own. */
    static final int ORDINARY_PORTION_ML = 320;
    /** A prepared meal is a bigger thing than a handful of something. */
    static final int COOKED_MEAL_ML = 700;

    /**
     * EATING FILLS A STOMACH (#959).
     *
     * <p>It used to subtract eight from the hours-since-eating counter, which is why clearing "Starving"
     * took forty-two helpings and why a blackberry relieved exactly as much as a roast fish: the counter
     * knew nothing about portions and the Hunger label was read from the same counter a meal reduced.
     *
     * <p>A portion goes in, bounded by {@link #STOMACH_CAPACITY_ML}. What will not fit does not go in, so
     * eating again immediately achieves nothing -- which is #960's "prevent instant recovery through
     * repeated eating commands", enforced by the stomach rather than by a rule about commands. Digestion
     * turns what is in there into reserves over hours.
     *
     * <p>The hours counter is still written, because it is still true that they have just eaten. It is
     * history now rather than a debt, which is exactly what #959 asks for.
     *
     * <p>AND A MEAL DOES NOT TOUCH {@code starvation_severity}. That is the damage going without has done,
     * and it mends through sustained feeding (#960), not through a mouthful. A Chronicle can finish a large
     * meal, read Hunger "Full", and still be Critical with starvation -- which is #956's own example of the
     * thing the old model could not express.
     */
    @Transactional
    public void eatPortion(UUID chronicleId, int portionMl, com.devosphere.draugr.quality.QualityGrade grade, int stressRelief) {
        // A PORTION WITH NOTHING SAID ABOUT WHAT IT WAS is an ordinary one, at the density the flat model
        // implied (#962): 1.58 kcal/ml is what made a 1200 ml stomachful worth 15.6 reserve points. So every
        // caller that has not yet named its food behaves exactly as it did before.
        swallow(chronicleId, portionMl, (int) Math.round(Math.max(0, portionMl) * 1.58), 0, 90, grade, stressRelief);
    }

    /**
     * EAT ONE UNIT OF A NAMED FOOD (#962).
     *
     * <p>This is the method the game should be calling, and the reason the ticket exists. Everything before
     * it put a flat 320 ml of nothing-in-particular into the stomach, so one bilberry (3 g) filled a quarter
     * of a body and fed it as well as a roast haunch, and a skin of boiled water -- which is category FOOD,
     * and which a bare {@code eat} would happily take -- nourished as much as the haunch.
     *
     * <p>THREE THINGS COME OUT OF THE CATALOGUE, and none of them is invented here:
     * <ul>
     *   <li>bulk: {@code item_definition.unit_volume_ml}, the same number the carry weight reads;</li>
     *   <li>nourishment: {@code kcal_per_100g} over the unit's own mass;</li>
     *   <li>water, emptying rate and comfort: the food's own, from {@code food_nourishment} (V482).</li>
     * </ul>
     *
     * <p>A food with no row is treated as a middling one rather than as poison or as a feast. The migration
     * refuses to apply if a catalogued food lacks a row, and a test holds the same line, so the fallback is
     * for an item invented at runtime -- not a quiet guess standing in for data nobody wrote.
     */
    @Transactional
    public void eatOneOf(UUID chronicleId, String itemKey, com.devosphere.draugr.quality.QualityGrade grade) {
        // WHICH FAMILY OF FOOD THIS WAS, written down (#950). food_family has been catalogued for every food
        // since V482 and read by nothing; a diet of one root and a diet of six kinds of food were the same
        // diet to this simulation. One row per family per Chronicle, so eating the same thing again moves a
        // timestamp and adds nothing -- which is precisely what stops repeated eating from being a cure.
        String family = jdbc.query("SELECT food_family FROM food_nourishment WHERE item_key=?",
            rs -> rs.next() ? rs.getString(1) : null, itemKey);
        if (nourishingFamily(family)) {
            // Timed by the WORLD clock, taken in the statement itself rather than passed in. eatOneOf has no
            // Instant, and giving it one would mean changing every caller in ChronicleActionService; the
            // simulated time is a fact the database already holds, and reading it here keeps a meal's date in
            // step with the span that will count it — a wall-clock `now()` would not be.
            jdbc.update("INSERT INTO chronicle_recent_fare (chronicle_id, food_family, last_eaten_at) "
                      + "VALUES (?, ?, (SELECT simulated_at FROM simulation_clock WHERE id = 1)) "
                      + "ON CONFLICT (chronicle_id, food_family) "
                      + "DO UPDATE SET last_eaten_at = EXCLUDED.last_eaten_at",
                chronicleId, family.trim().toUpperCase(java.util.Locale.ROOT));
        }
        var worth = jdbc.query(
            "SELECT d.unit_volume_ml, d.unit_mass_grams, f.kcal_per_100g, f.water_percent, " +
            "       f.digestion_ml_per_hour, f.settles_the_nerves " +
            "  FROM item_definition d LEFT JOIN food_nourishment f ON f.item_key = d.item_key " +
            " WHERE d.item_key = ?", rs -> {
                if (!rs.next()) return null;
                int bulk = rs.getInt(1), mass = rs.getInt(2);
                int kcalPer100 = rs.getInt(3);
                if (rs.getObject(3) == null) return new int[]{ bulk > 0 ? bulk : ORDINARY_PORTION_ML,
                    (int) Math.round((bulk > 0 ? bulk : ORDINARY_PORTION_ML) * 1.58), 0, 90, 0 };
                return new int[]{ Math.max(1, bulk), (int) Math.round(mass * kcalPer100 / 100.0),
                    (int) Math.round(mass * rs.getInt(4) / 100.0), Math.max(20, rs.getInt(5)), rs.getInt(6) };
            }, itemKey);
        if (worth == null) { eatPortion(chronicleId, ORDINARY_PORTION_ML, grade, 0); return; }
        swallow(chronicleId, worth[0], worth[1], worth[2], worth[3], grade, worth[4]);
    }

    /** How many real kilocalories one point of {@code energy_reserves} stands for. See V482's header: a
     *  point cost 0.85/hour to live when V482 was written (0.65 since #1049 recalibrated basal — see
     *  BASAL_POINTS_PER_HOUR), and at 110 kcal to the point a stomachful of
     *  cooked game meat is worth 16.0 points where the old flat model gave a stomachful 15.6. The staple diet
     *  is worth what it was worth; it is the berry, the leaf and the water that change. */
    static final int KCAL_PER_RESERVE_POINT = 110;

    /**
     * THE STORE THAT MEANS A BODY IS NOT LIVING HAND TO MOUTH (#1049).
     *
     * <p>Starvation mends while food is digesting OR while this much store stands behind the body, which is
     * what lets an adequately fed Chronicle go on mending through the night and the gaps between meals — the
     * thing the old {@code digested > 0} gate forbade.
     *
     * <p>Five points is about eight hours of basal upkeep at BASAL_POINTS_PER_HOUR: enough to call a body
     * provisioned rather than scraping, and far more than repeated scraps can hold. A snack gives
     * {@code digested > 0} for an hour and leaves no store, so nibbling buys an hour of mending and not a day
     * of it — which is #1049's "eating a tiny snack repeatedly must not grant unlimited protection".
     */
    static final double STORE_THAT_IS_NOT_HAND_TO_MOUTH = 5.0;

    /**
     * BASAL UPKEEP, IN RESERVE POINTS AN HOUR — what a body spends simply being alive, before the cold,
     * before illness, and before any work, all of which are charged separately.
     *
     * <p><b>Recalibrated from 0.85 by #1049,</b> which asks for digestion, assimilation, upkeep, cold and
     * recovery to be calibrated together and sets the test: "a feasible early-game schedule of substantial
     * cooked meals, safe water, shelter, heat and rest must rebuild reserves, arrest damage and eventually
     * reverse it." At 0.85 it could not. The ticket does that arithmetic itself: a fish-dominated stomach at
     * nutrition 68 releases about 102 absorbed kcal an hour against 93.5 of basal expenditure, "little
     * reserve-rebuilding margin even while full; cold easily reverses the balance." Measured here from
     * severity 98: a warm, twice-fed body gained 0.8 of a point per twelve hours, so rebuilding a 40-point
     * store took twenty-five days and any cold at all reversed it.
     *
     * <p>0.85 points an hour is 93.5 kcal an hour at {@link #KCAL_PER_RESERVE_POINT}, or <b>2244 kcal a
     * day</b> — which is a day's total energy expenditure for an active adult, not a basal rate. A 70 kg
     * adult's basal metabolic rate is nearer 1700 kcal a day. Since this term is explicitly the cost of
     * doing nothing, and work, cold and fever are each charged on top of it, the number it should have is
     * the basal one: <b>0.65 points an hour = 71.5 kcal/hour = 1716 kcal a day</b>.
     *
     * <p>What that buys, with the same food and the same absorption: a surplus of about 3.2 points per
     * twelve-hour span on two substantial cooked meals, so a depleted store rebuilds in some six days rather
     * than twenty-five, and a day's cold or a day's hard work no longer erases a week of eating. Sustained
     * inadequate intake is untouched — nothing coming in still spends 7.8 points a span and still kills.
     */
    static final double BASAL_POINTS_PER_HOUR = 0.65;

    /** Below this an illness is not yet a fever the body pays for. Unchanged from the line the old step stood on. */
    static final int FEVER_THRESHOLD = 35;

    /**
     * WHAT A FEVER COSTS AT ITS WORST, in reserve points an hour on top of basal (#1162): <b>0.30 = 33 kcal/hour,
     * +46% on the 71.5 of basal</b>.
     *
     * <p>It was a flat 0.45 (49.5 kcal/hour, +69%) the instant illness passed 35, and Chronicle 60 measured what
     * that does. Sheltered, by a banked fire, asleep five hours on a full stomach of cooked meat at nutrition 66:
     * 606 kcal left the stomach, 0.847 of it was taken up, about 99 kcal/hour, against 71.5 basal plus 49.5 of
     * fever, 121 kcal/hour before any cold. The ordinary food of the early game could not cover a fever at rest,
     * so the store stayed at nothing; and because a body mends only with something in store
     * ({@link #isFedEnoughToMend}), the sickness that caused the deficit could not heal either. Illness went from
     * 68 to 69 in the most careful recovery the game allows. That is a trap, not a cost.
     *
     * <p><b>Graded, not stepped.</b> A fever raises resting expenditure by roughly ten to thirteen per cent for each
     * degree of temperature, and severe systemic illness by around twenty to fifty per cent. So the cost now rises
     * with the illness from nothing at {@link #FEVER_THRESHOLD} to this at 100, rather than jumping to its full
     * size at 36. At the live 68 it is 0.15 points (16.8 kcal/hour, +23%); the same full stomach then covers it with
     * about 11 kcal/hour to spare, and the body can rebuild slowly. A grave fever, around 90 and up, still outruns
     * that diet; it needs richer food, or the illness brought down first. Fullness is still not reserve: what is
     * spent is unchanged except for the fever, and the stomach releases food no faster than it did.
     */
    static final double FEVER_POINTS_PER_HOUR_AT_WORST = 0.30;

    /** A fever's hourly cost in reserve points at this illness (#1162). Pure. */
    static double feverPointsPerHour(int illness) {
        if (illness <= FEVER_THRESHOLD) return 0;
        return FEVER_POINTS_PER_HOUR_AT_WORST * Math.min(1.0, (illness - FEVER_THRESHOLD) / (double) (100 - FEVER_THRESHOLD));
    }

    /**
     * HOW MUCH OF A DAY AT REST THIS MANY KILOCALORIES KEEP THIS BODY (#1164). Pure, and built only from the tick's
     * own figures -- what the gut takes up at this nutrition, basal upkeep, and the fever's cost at this illness --
     * so a look at food can never again say a day costs something the body does not spend. Cold and work are not
     * in it: they are spent on top, and the look-over says "at rest".
     */
    public static double daysOfLivingIn(double kcal, int nutrition, int illness) {
        double takenUp = kcal * assimilationWorth(nutrition) / KCAL_PER_RESERVE_POINT;
        return takenUp / (24.0 * (BASAL_POINTS_PER_HOUR + feverPointsPerHour(illness)));
    }

    /**
     * How much of what the stomach releases the body takes up, at this nutrition: a poorly nourished gut takes up
     * less of what passes through it. Bounded well away from zero so a poorly fed body still gets something from
     * what it eats. Pure; lifted out of the tick unchanged so the calibration can be asserted (#1162).
     */
    static double assimilationWorth(int nutrition) {
        return 0.55 + 0.45 * (nutrition / 100.0);
    }

    /**
     * THE GRACE BEFORE A SHORTFALL BECOMES AN INJURY, in reserve points (#1049).
     *
     * <p>The ticket requires "an explicit configurable accumulated uncovered-deficit/grace measure or
     * equivalent continuous model": ordinary meal gaps and a night's sleep with adequate stores must be
     * tolerated, "a brief digestion shortfall must not immediately count as starvation tissue damage", and
     * sustained inadequate intake must still cause damage and death.
     *
     * <p>{@code uncovered_deficit_points} accumulates expenditure the body had nothing to cover, and is paid
     * back down while upkeep IS covered. Tissue damage accrues only for the part of it past this threshold.
     * Five points is about eight hours of basal upkeep — one night with an empty store and nothing coming
     * in, forgiven; a second one, not. The damage past the grace is charged at exactly the rate it was
     * before, so sustained deprivation progresses and kills on the same schedule it always did.
     */
    public static final double DEFICIT_GRACE_POINTS = 5.0;

    /** A bound on the accumulated shortfall, so a long-dead-anyway body cannot run the number away. */
    static final double DEFICIT_CEILING_POINTS = 100.0;

    /**
     * WHAT AN HOUR OF IDEAL SLEEP REPAYS, in debt-hours (#1050).
     *
     * <p><b>The units, stated outright, because the ticket asks for them.</b> {@code sleep_debt_hours} is
     * hours of wakefulness owed: it accrues one hour per hour AWAKE — resting counts as awake, because
     * resting is not sleeping — and is bounded at 72. Sleep repays it at this rate per hour slept, scaled by
     * the quality of the sleep: {@code recovery / }{@link #BEST_SLEEP_RECOVERY}, so an hour under cover on a
     * comfort-3 platform repays the full amount and an hour on bare open ground repays 38% of it.
     *
     * <p><b>Why 2.75 and not the 1.1 this shipped with.</b> #1050 says explicitly not to assume the existing
     * multipliers stay balanced once the duplicate awake charge is removed, and they do not. At 1.1 an ideal
     * eight-hour night repaid 16.28 against the sixteen hours of a normal waking day: exact break-even, so a
     * body that had fallen behind could never climb out — which is the ticket's own failing case, Chronicle
     * 57 at 50.52 hours of debt after three full sheltered nights. The acceptance criterion is that
     * consecutive nights "converge to a reasonable rested state under adequate recovery conditions, instead
     * of accumulating unpayable debt", and break-even is not convergence.
     *
     * <p>2.75 makes an ideal eight-hour night worth 22 debt-hours against a sixteen-hour day's 16, so a
     * rested body stays rested and a tired one pays down about six hours a day: Chronicle 57's 50 hours
     * clears in some eight days of good nights. Recovery sleep being worth more per hour than ordinary sleep
     * is also the real thing — sleep after deprivation is deeper and pays back faster.
     *
     * <p>The gradient this leaves is a design statement, and a deliberate one. Under cover on a good bed
     * (1.85) a night repays 22 and the body gains; under cover on the floor (1.50) it repays 17.8 and still
     * gains; on a bed in the open (1.05) it repays 12.5 and falls behind; on bare open ground (0.70) it
     * repays 8.3 against a 16-hour day and never catches up. <b>Sleeping rough does not keep up with being
     * awake</b> — a roof and something to lie on are how a Chronicle becomes rested, which is what #919 built
     * the bedding grades for.
     */
    static final double DEBT_REPAID_PER_HOUR_OF_IDEAL_SLEEP = 2.75;

    /** The best sleep this world affords: sheltered, on a comfort-3 platform. See {@code sleep}. */
    static final double BEST_SLEEP_RECOVERY = 1.85;


    /**
     * THE ONE PLACE FOOD GOES IN.
     *
     * <p>Bulk is capped by the stomach, and {@code kcal} is admitted in the SAME PROPORTION as the bulk that
     * fitted -- so half a meal is half the nourishment, and a body that forces down a second helping on a
     * full stomach gains nothing from it. Getting this wrong in either direction is #962's "no nourishment
     * duplication", and doing it in one place is why it can only be got wrong once.
     *
     * <p>The emptying rate becomes the bulk-weighted mean of what the stomach now holds, which is the only
     * honest answer for a mixture and needs no record of the individual mouthfuls.
     *
     * <p>Thirst goes at 50 ml to the hour -- the rate {@code drink()}'s long-standing ten hours for a 500 ml
     * skin already implied, read out of it rather than chosen again here.
     */
    private void swallow(UUID chronicleId, int bulkMl, int kcal, int waterMl, int rate,
                         com.devosphere.draugr.quality.QualityGrade grade, int stressRelief) {
        double m = nourishmentFactor(grade);
        int bulk = Math.max(0, bulkMl);
        int offeredKcal = (int) Math.round(Math.max(0, kcal) * m);
        jdbc.update(
            // `got` is how much of the portion the stomach had room for. Everything else is in step with it.
            "WITH room AS (SELECT LEAST(?, GREATEST(0, ? - stomach_fullness_ml)) AS got, " +
            "                     stomach_fullness_ml AS was, stomach_digest_ml_per_hour AS at_rate " +
            "                FROM chronicle_physiology WHERE chronicle_id = ?) " +
            "UPDATE chronicle_physiology SET " +
            // Nourishment in the SAME PROPORTION as the bulk that fitted: half a meal is half the good.
            "  stomach_kcal = stomach_kcal + CASE WHEN ? > 0 THEN ROUND(? * room.got / ?::numeric) ELSE 0 END, " +
            // The stomach's emptying rate is the bulk-weighted mean of what is now in it.
            "  stomach_digest_ml_per_hour = CASE WHEN room.was + room.got > 0 " +
            "      THEN GREATEST(20, ROUND((room.was * room.at_rate + room.got * ?) / (room.was + room.got)::numeric)) " +
            "      ELSE stomach_digest_ml_per_hour END, " +
            "  stomach_fullness_ml = stomach_fullness_ml + room.got, " +
            "  hours_without_food = 0, " +
            // Thirst too, for the water the food carried -- and only for the part that went down.
            "  hours_without_water = GREATEST(0, hours_without_water - CASE WHEN ? > 0 " +
            "      THEN (? * room.got / ?::numeric) / 50 ELSE 0 END), " +
            "  energy_level = LEAST(100, energy_level + ?), " +
            "  stress_level = GREATEST(0, stress_level - ?) " +
            " FROM room WHERE chronicle_id = ?",
            bulk, STOMACH_CAPACITY_ML, chronicleId,
            bulk, offeredKcal, bulk,
            Math.max(20, rate),
            bulk, Math.max(0, waterMl), bulk,
            Math.min(8, offeredKcal / 140), stressRelief, chronicleId);
        refreshBody(chronicleId);
    }
    public void eatCookedMeal(UUID chronicleId) { eatCookedMeal(chronicleId, com.devosphere.draugr.quality.QualityGrade.SOUND); }
    @Transactional
    /** A prepared meal: a bigger portion, and it settles the nerves as it always did (#959). */
    public void eatCookedMeal(UUID chronicleId, com.devosphere.draugr.quality.QualityGrade grade) {
        eatPortion(chronicleId, COOKED_MEAL_ML, grade, 2);
    }
    /** SOUND is the baseline (×1.0); a defective meal nourishes a little less, a fine one a little more. */
    private static double nourishmentFactor(com.devosphere.draugr.quality.QualityGrade grade) {
        return switch (grade == null ? com.devosphere.draugr.quality.QualityGrade.SOUND : grade) {
            case DEFECTIVE -> 0.75; case POOR -> 0.90; case SOUND -> 1.00; case FINE -> 1.20; };
    }
    @Transactional
    public void drink(UUID chronicleId) { drink(chronicleId, null); }
    /**
     * Drink. Ten hours of thirst eased is what this has always been worth, and at 50 ml to the hour that
     * is a 500 ml draught -- which is exactly what every water item in the catalogue holds. So when the
     * drink is a NAMED thing the amount comes off its own water content (#962) and the flat ten hours is
     * kept only for drinking straight from a stream, where there is no vessel to ask.
     */
    @Transactional
    public void drink(UUID chronicleId, String itemKey) {
        Double ml = itemKey == null ? null : jdbc.query(
            "SELECT d.unit_mass_grams * f.water_percent / 100.0 FROM item_definition d " +
            "  JOIN food_nourishment f ON f.item_key = d.item_key WHERE d.item_key = ?",
            rs -> rs.next() ? rs.getDouble(1) : null, itemKey);
        double hours = ml == null ? 10 : ml / 50.0;
        jdbc.update("UPDATE chronicle_physiology SET hours_without_water=GREATEST(0,hours_without_water-?) WHERE chronicle_id=?",
            java.math.BigDecimal.valueOf(hours).setScale(2, java.math.RoundingMode.HALF_UP), chronicleId);
        refreshBody(chronicleId);
    }
    /** Gut-illness load from drinking untreated water (#71/#59): a small rise in illness that accumulates —
     *  drinking raw or from a standing source repeatedly is how a Chronicle sickens. Boiled water carries none. */
    @Transactional
    public void applyWaterborneRisk(UUID chronicleId, int severity) {
        jdbc.update("UPDATE chronicle_physiology SET illness_severity=LEAST(100,illness_severity+?) WHERE chronicle_id=?", Math.max(0, severity), chronicleId);
        refreshBody(chronicleId);
    }
    @Transactional
    public void wash(UUID chronicleId) { wash(chronicleId, false); }
    /** Wash in reachable water (#66). Soap (V89) lifts far more dirt than water alone and settles the mind more. */
    @Transactional
    public void wash(UUID chronicleId, boolean withSoap) {
        int hygiene = withSoap ? 45 : 28, stress = withSoap ? 6 : 4;
        jdbc.update("UPDATE chronicle_physiology SET hygiene_level=LEAST(100,hygiene_level+?),wetness_level=LEAST(100,wetness_level+18),stress_level=GREATEST(0,stress_level-?) WHERE chronicle_id=?", hygiene, stress, chronicleId);
        refreshBody(chronicleId);
    }
    /** A hand-and-face wash from ONE carried measure of water (#1205): it lifts less than a wash in a stream, wets
     *  far less, and soap still does the most of it. */
    @Transactional
    public void washHands(UUID chronicleId, boolean withSoap) {
        int hygiene = withSoap ? 20 : 12;
        jdbc.update("UPDATE chronicle_physiology SET hygiene_level=LEAST(100,hygiene_level+?),wetness_level=LEAST(100,wetness_level+4),stress_level=GREATEST(0,stress_level-2) WHERE chronicle_id=?", hygiene, chronicleId);
        refreshBody(chronicleId);
    }
    /** A bare-hand cover placed here (#195): a windbreak or brush screen keeps the wind off, so a fire warms
     *  better and rest out of the wind eases the body more. Not shelter — it turns no rain and has no roof. */
    private boolean windbreakAt(UUID chronicleId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object w ON w.id=cp.object_id JOIN world_object body ON body.current_location_id=w.current_location_id WHERE body.id=? AND cp.project_kind='WINDBREAK' AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND w.lifecycle_state='ACTIVE')", Boolean.class, chronicleId));
    }
    /** Warm by a fire in reach (#66): core temperature climbs toward normal, and a little wet steams off. A
     *  windbreak (#195) keeps the wind from stealing the heat, so more of it reaches the body. */
    /** A ring of stones set round the fire (#195): it holds the embers and throws their heat back, so a little
     *  more of the fire's warmth reaches the body. Not a hearth — just gathered cobbles, but they help. */
    private boolean stoneRingAt(UUID chronicleId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object r ON r.id=cp.object_id JOIN world_object body ON body.current_location_id=r.current_location_id WHERE body.id=? AND cp.project_kind='STONE_RING' AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND r.lifecycle_state='ACTIVE')", Boolean.class, chronicleId));
    }
    @Transactional
    public void warmByFire(UUID chronicleId) {
        boolean wind = windbreakAt(chronicleId);
        boolean ring = stoneRingAt(chronicleId);
        double tempGain = (wind ? 1.0 : 0.7) + (ring ? 0.2 : 0.0); int wetLoss = wind ? 16 : 12;
        jdbc.update("UPDATE chronicle_physiology SET core_temperature_c=LEAST(37.5, core_temperature_c+?), wetness_level=GREATEST(0,wetness_level-?), stress_level=GREATEST(0,stress_level-3) WHERE chronicle_id=?", tempGain, wetLoss, chronicleId);
        refreshBody(chronicleId);
    }
    /** Drink a hot herbal infusion (#54 cooking): the warmth spreads from within, the steeped herb (chamomile,
     *  mint, elder) settles the mind, and the cupful quenches a little. A small warming, calming, and partial
     *  hydration that eating it as plain food never gave — milder than a fire, for a cup is not a hearth. */
    @Transactional
    /**
     * ONLY THE WARMTH NOW (#962). A hot infusion carried three effects, and two of them -- the water in it
     * and the calm the steeped herb brings -- are properties of the drink, so they are declared on it in
     * {@code food_nourishment} (300 ml of water, and the strongest comfort of any food in the catalogue)
     * and applied by {@link #eatOneOf}. Leaving them here as well would pay for the same cup twice, which
     * is the nourishment duplication #962 asks to be verified against. What is left is what is genuinely
     * about the HEAT rather than the liquid: a cup of something hot warms a cold body.
     */
    public void drinkWarmInfusion(UUID chronicleId) {
        jdbc.update("UPDATE chronicle_physiology SET core_temperature_c=LEAST(37.3, core_temperature_c+0.4) " +
                " WHERE chronicle_id=?", chronicleId);
        refreshBody(chronicleId);
    }
    /** Dry off by a fire or under cover (#66): wetness falls markedly. */
    @Transactional
    public void dryOff(UUID chronicleId) {
        jdbc.update("UPDATE chronicle_physiology SET wetness_level=GREATEST(0,wetness_level-30), stress_level=GREATEST(0,stress_level-2) WHERE chronicle_id=?", chronicleId);
        refreshBody(chronicleId);
    }
    /** Cool off in shade or water (#66): core temperature eases down toward normal when overheated. */
    @Transactional
    public void coolOff(UUID chronicleId) {
        jdbc.update("UPDATE chronicle_physiology SET core_temperature_c=GREATEST(36.5, core_temperature_c-0.7), stress_level=GREATEST(0,stress_level-2) WHERE chronicle_id=?", chronicleId);
        refreshBody(chronicleId);
    }
    /** Get under cover out of the weather (#66): a little drying and an easing of stress. */
    @Transactional
    public void shelterFromWeather(UUID chronicleId) {
        jdbc.update("UPDATE chronicle_physiology SET wetness_level=GREATEST(0,wetness_level-15), stress_level=GREATEST(0,stress_level-4) WHERE chronicle_id=?", chronicleId);
        refreshBody(chronicleId);
    }
    /** Stretch and loosen the limbs (#66): a small easing of stiffness and stress. */
    @Transactional
    public void stretch(UUID chronicleId) {
        jdbc.update("UPDATE chronicle_physiology SET stress_level=GREATEST(0,stress_level-5), pain_level=GREATEST(0,pain_level-2) WHERE chronicle_id=?", chronicleId);
        refreshBody(chronicleId);
    }
    /** The small easing of mind that comes of setting a camp in order (#71 maintain_camp). */
    @Transactional
    public void settleCamp(UUID chronicleId) {
        jdbc.update("UPDATE chronicle_physiology SET stress_level=GREATEST(0,stress_level-6) WHERE chronicle_id=?", chronicleId);
        refreshBody(chronicleId);
    }
    /**
     * A bed the chronicle can lie on here (#71): a laid pallet or a raised platform, off the cold, wet ground.
     * Not shelter — it turns no weather — but it makes rest and even exposed sleep markedly less broken.
     */
    /**
     * Is there somewhere to sleep on this ground that is not the ground (#919)?
     *
     * <p>A bark/grass groundsheet (#195) is the humblest of these — it turns no weather, but like any bed it
     * gets the sleeper off the cold, wet earth, so it counts here for rest and drying.
     *
     * <p><b>THE CATALOGUE SAYS WHICH, NOT A LIST IN THIS FILE.</b> This named three project kinds, and the
     * world had grown two more it never learned: a Chronicle who built a RAISED_BED_PLATFORM or a
     * SLEEPING_BENCH — both catalogued, both buildable — lay down on it and was warmed by nothing, because
     * the literals could not grow when the catalogue did. V470 puts the answer in {@code is_bedding} and this
     * asks for it, so the next bed anyone adds works the day it is catalogued.
     */
    private boolean beddedAt(UUID chronicleId) { return comfortOfTheBedAt(chronicleId) > 0; }

    /**
     * How good a night the best bedding on this ground makes, or 0 for the bare earth (#919).
     *
     * <p>V470 made every catalogued bedding count and left them all worth the same, so a Chronicle who
     * raised a platform slept no better than one who threw down a bark sheet. The grade is the catalogue's
     * ({@code bedding_comfort}: 1 barely off the wet ground, 2 a thick dry pallet, 3 up off the ground
     * altogether) and the BEST one on the ground is the one you lie on — nobody sleeps on the worse of two
     * beds they own.
     *
     * <p>Unfinished, ruined and destroyed bedding answers 0 by the same conditions that have always applied:
     * the project must be COMPLETED, its integrity above nothing, and the thing itself still standing.
     */
    private int comfortOfTheBedAt(UUID chronicleId) {
        Integer best = jdbc.queryForObject(
            "SELECT COALESCE(MAX(ck.bedding_comfort), 0) FROM construction_project cp " +
            "JOIN construction_kind ck ON ck.project_kind = cp.project_kind " +
            "JOIN world_object bed ON bed.id = cp.object_id " +
            "JOIN world_object body ON body.current_location_id = bed.current_location_id " +
            "WHERE body.id = ? AND ck.is_bedding AND cp.state = 'COMPLETED' " +
            "  AND cp.integrity_percent > 0 AND bed.lifecycle_state = 'ACTIVE'", Integer.class, chronicleId);
        return best == null ? 0 : best;
    }
    /**
     * Whether a built seat — the wooden chair a Chronicle can craft (CRAFT_CHAIR) — stands on this ground. A seat
     * eases a sit-down rest more than the bare earth does, the humblest of camp comforts; it gives the built chair
     * something to do, where it read against nothing before. Sited at a location like other furniture, reachable
     * there.
     */
    private boolean seatedAt(UUID chronicleId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM world_object chair JOIN item_instance i ON i.object_id=chair.id JOIN world_object body ON body.current_location_id=chair.current_location_id WHERE body.id=? AND i.item_key='wooden_chair' AND chair.lifecycle_state='ACTIVE')", Boolean.class, chronicleId));
    }
    @Transactional
    public void rest(UUID chronicleId, int minutes) {
        double hours = minutes / 60.0;
        Boolean sheltered = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object shelter ON shelter.id=cp.object_id JOIN world_object body ON body.current_location_id=shelter.current_location_id WHERE body.id=? AND " + com.devosphere.draugr.construction.Shelters.ENCLOSING + " AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND shelter.lifecycle_state='ACTIVE') OR " + com.devosphere.draugr.construction.Shelters.lentByAPeople("?"), Boolean.class, chronicleId, chronicleId);
        boolean bed = beddedAt(chronicleId);
        // A rest recovers best under a shelter, next in a bed off the cold ground, next on a proper seat, and least
        // on the bare earth. A chair is a modest comfort — better than the ground, less than lying down — and only
        // matters when nothing better is to hand (you would not sit up in a chair when a bed or shelter is there).
        double recovery = Boolean.TRUE.equals(sheltered) ? 1.25 : (bed ? 1.12 : (seatedAt(chronicleId) ? 1.06 : 1.0));
        int drying = Boolean.TRUE.equals(sheltered) ? Math.max(1, (int)Math.round(hours * 8)) : (bed ? Math.max(1, (int)Math.round(hours * 3)) : 0);
        jdbc.update("UPDATE chronicle_physiology SET sleep_debt_hours=GREATEST(0,sleep_debt_hours-?),energy_level=LEAST(100,energy_level+?),pain_level=GREATEST(0,pain_level-?),stress_level=GREATEST(0,stress_level-?),wetness_level=GREATEST(0,wetness_level-?) WHERE chronicle_id=?", hours * .85 * recovery, Math.max(1, (int)Math.round(hours * 9 * recovery)), Math.max(0, (int)Math.round(hours * recovery)), Math.max(0, (int)Math.round(hours * 2 * recovery)), drying, chronicleId);
        refreshBody(chronicleId);
    }
    /** Deep sleep — a fuller recovery than a brief rest. Shelter makes it restful; sleeping exposed is possible but shallow. Returns whether the chronicle was sheltered. */
    @Transactional
    /**
     * What a sleep was slept on and under (#893) — so the sentence that reports it can say.
     *
     * <p>{@code sleep} returned a bare "was it sheltered", and the narration had nothing else to go on: a
     * Chronicle who had gathered reeds, laid a pallet and lain down on it at an open camp was told they
     * settled onto the bare ground. The bed was in the recovery arithmetic the whole time and in none of
     * the words.
     */
    /**
     * @param heldBackByHunger the store, not the night, is what limited the rest (#999). A body with nothing
     *        left to burn cannot wake rested however good the bed was, and the words must not say otherwise.
     */
    /**
     * @param coreTemperatureC what the body is at ON WAKING (#1019) — the number the Body HUD bands into
     *        "Hypothermic" / "Cold" / "Comfortable". The prose must agree with the HUD, so it reads the same
     *        value through the same {@link #temperature(double)} it does.
     */
    /**
     * WHY A NIGHT GAVE LESS THAN IT ASKED FOR (#1126).
     *
     * <p>The sleep arithmetic holds the gain under three separate ceilings -- what the body's stores can
     * support, what starvation allows, and a hundred -- and {@code heldBackByHunger} was the single boolean
     * "the gain fell short of what was asked". Three causes wearing one answer, and the narration then said
     * the same absolute sentence for all of them: "there is nothing in the body to mend with: sleep cannot
     * stand in for a meal". A Chronicle who had eaten two cooked meals, whose hunger read Full, with 751
     * kcal still in the stomach, was told to go and eat.
     *
     * <p>So the cap that actually bound is named here, where the numbers are, rather than guessed at by the
     * prose.
     */
    public enum RestUnspent {
        /** The night paid in full. */
        NOTHING_HELD_IT_BACK,
        /** The body was at or near a hundred already: there was nothing left to give it. */
        ALREADY_RESTED,
        /** The stores are low, but there is food in the stomach on its way to becoming stores. */
        STILL_DIGESTING,
        /** The stores are low and nothing is coming: this is the one the old sentence was written for. */
        STORES_EMPTY,
        /** Starvation has its own, lower ceiling, and it is the one biting. */
        STARVING
    }

    public record Slept(boolean sheltered, boolean bedded, double coreTemperatureC,
                        RestUnspent whyShort, int energyGained) {
        /** Older callers that only ever asked about the night itself. */
        public Slept(boolean sheltered, boolean bedded) {
            this(sheltered, bedded, 37.0, RestUnspent.NOTHING_HELD_IT_BACK, 0);
        }
        /** The question #999 asked, still answerable: was it the body and not the night that limited this? */
        public boolean heldBackByHunger() {
            return whyShort == RestUnspent.STORES_EMPTY || whyShort == RestUnspent.STILL_DIGESTING
                || whyShort == RestUnspent.STARVING;
        }
        /** Whether the night gave anything at all, which is a different question from whether it gave enough. */
        public boolean someRestTook() { return energyGained > 0; }
        /** The HUD's own word for the temperature this body woke at. */
        public String warmth() { return temperature(coreTemperatureC); }
    }

    /**
     * WHICH CEILING BOUND, from the three the sleep update applies. Pure and static, so every branch can be
     * driven in the no-database lane -- including the well-fed 99-to-100 sleep, which is a real case the old
     * boolean reported as hunger.
     *
     * @param gained     what the energy level actually rose by
     * @param asked      what the night would have given if nothing held it
     * @param reserves   energy_reserves AFTER the sleep: the store the ceiling 20 + reserves*0.8 is read from
     * @param starvation starvation_severity, whose own ceiling of 35 bites past 60
     * @param stomachKcal what is still in the stomach, undigested -- food that is coming but has not arrived
     */
    public static RestUnspent whatTheNightCouldNotGive(int gained, int asked, double reserves, int starvation,
                                                       double stomachKcal) {
        if (gained >= asked) return RestUnspent.NOTHING_HELD_IT_BACK;
        int fromStores     = 20 + (int) Math.round(reserves * 0.8);
        int fromStarvation = starvation >= 60 ? 35 : 100;
        // The plain hundred bound it: the body was already as rested as a body gets. Nothing to do with food.
        if (fromStores >= 100 && fromStarvation >= 100) return RestUnspent.ALREADY_RESTED;
        if (fromStarvation < fromStores) return RestUnspent.STARVING;
        // The stores bound it. Whether that is a body with nothing coming or a body mid-meal is the whole of
        // the difference between "go and eat" and "wait": one of them is advice the player can act on.
        return stomachKcal > 0 ? RestUnspent.STILL_DIGESTING : RestUnspent.STORES_EMPTY;
    }

    /**
     * THE SLEEP DECLARES ITSELF BEFORE THE CLOCK RUNS (#1050).
     *
     * <p>{@code advanceTo} adds the elapsed span to {@code sleep_debt_hours} and has no way to know any of it
     * was slept — and the SLEEP action advances the clock by the night's whole duration before its own branch
     * runs, so the night was charged as wakefulness and the sleep then paid its recovery against that. The
     * fix #1050 asks for is that "the time integration distinguish awake, resting and sleeping spans", not a
     * compensating multiplier, so the action says what it is about to do and the tick accrues only the awake
     * part of the span.
     *
     * <p>Called immediately before {@code ticks.advanceBy}, beside the hearth reading that is captured there
     * for the same reason (#1020). The window is cleared by the tick once it has passed {@code until}, so an
     * interrupted sleep, or one the Chronicle never woke from, leaves nothing behind.
     *
     * @param from  the simulated instant the body lies down — the clock as it stands BEFORE the span runs
     */
    /** Where the coming span is spent (#1172): under the shelter's roof, or out in the open. Set before the clock runs. */
    public void spendingTheSpan(UUID chronicleId, boolean underRoof) {
        jdbc.update("UPDATE chronicle_physiology SET under_roof=? WHERE chronicle_id=?", underRoof, chronicleId);
    }

    /** Whether the last span with time in it was spent breathing a shelter's unvented smoke (#1172), as the tick found. */
    public boolean breathedSmoke(UUID chronicleId) {
        return Boolean.TRUE.equals(jdbc.query("SELECT breathed_smoke FROM chronicle_physiology WHERE chronicle_id=?",
            rs -> rs.next() ? rs.getBoolean(1) : null, chronicleId));
    }

    public void sleepingThrough(UUID chronicleId, Instant from, int minutes) {
        jdbc.update("UPDATE chronicle_physiology SET asleep_from=?, asleep_until=? WHERE chronicle_id=?",
            Timestamp.from(from), Timestamp.from(from.plusSeconds(Math.max(0L, minutes) * 60L)), chronicleId);
    }

    public Slept sleep(UUID chronicleId, int minutes) {
        double hours = minutes / 60.0;
        Boolean sheltered = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM construction_project cp JOIN world_object shelter ON shelter.id=cp.object_id JOIN world_object body ON body.current_location_id=shelter.current_location_id WHERE body.id=? AND " + com.devosphere.draugr.construction.Shelters.ENCLOSING + " AND cp.state='COMPLETED' AND cp.integrity_percent>0 AND shelter.lifecycle_state='ACTIVE') OR " + com.devosphere.draugr.construction.Shelters.lentByAPeople("?"), Boolean.class, chronicleId, chronicleId);
        boolean safe = Boolean.TRUE.equals(sheltered);
        int comfort = comfortOfTheBedAt(chronicleId);
        boolean bed = comfort > 0;
        // Sheltered sleep is deep and restorative; a bed off the cold, wet ground makes exposed sleep far
        // less broken than lying on bare earth, though it turns no weather.
        //
        // THE TWO ARE SEPARATE GOODS AND USED TO BE ONE CHOICE (#919). This read
        // `safe ? 1.5 : (bed ? 1.0 : 0.7)`, so the moment a roof was overhead the bed beneath counted for
        // nothing: a raised bed inside a debris hut rested a body exactly as well as its bare floor did,
        // and nothing a player built to sleep on could show itself. A roof turns the weather and a bed
        // keeps the ground's cold out of you — neither does the other's work.
        //
        // The three combinations that existed before keep the numbers they had, so nothing a player has
        // already felt changes; only the fourth — a bed UNDER cover, which was unreachable — is new.
        // ONE BED IS BETTER THAN ANOTHER (#919). A groundsheet is barely off the mud and a built platform is
        // off the ground altogether, and until V471 both bought exactly the same night. The middle grade
        // keeps the 0.3 it shipped with, so nothing a player has already slept on changes.
        double recovery = 0.7 + (safe ? 0.8 : 0) + (bed ? 0.2 + 0.05 * comfort : 0);
        int drying = (safe ? Math.max(1, (int) Math.round(hours * 9)) : 0)
                   + (bed ? Math.max(1, (int) Math.round(hours * (safe ? 3 : 4))) : 0);
        // THE COLD COMES UP OUT OF THE GROUND, and a bed is what closes that path (#919). The metabolic tick
        // models the air, the wind and what is worn; the ground it has never modelled at all, so a raised bed
        // inside a hut kept a body no warmer than the hut's bare floor. This is the one place a bed is
        // unambiguously IN USE — a body asleep on it for the whole span — so the term lives here rather than
        // in the tick, where a bed at camp would be insulating a Chronicle who is out chopping wood.
        //
        // It only ever warms toward 37 and never past it: a body already warm gains nothing, and a cold one
        // climbs out faster on a better bed. Bounded at two thirds of a degree a night, because a bed is a
        // bed and not a fire.
        double groundWarmth = Math.min(0.66, hours * 0.02 * comfort);
        // SLEEP CANNOT GRANT WHAT THE TICK WILL TAKE BACK (#999). advanceTo holds energy to
        // `20 + reserves * 0.8` (and to 35 once starvation passes 60), and this went straight to
        // LEAST(100, ...) without it — so four hours on a good bed with an empty store added 89 energy and
        // the very next update clamped it to 20. The player was told the deep tiredness had gone out of
        // their limbs and then watched it come back for no reason they could see.
        //
        // The same ceiling is applied here, so what sleep gives is what the body keeps. It is a CEILING on
        // the gain and never a cut: a body already above it is left where it is, because taking energy away
        // is the tick's business and not the bed's.
        int before = jdbc.queryForObject(
            "SELECT energy_level FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, chronicleId);
        // WHAT THE NIGHT REPAYS (#1050).
        //
        // The tick no longer charges slept hours as wakefulness — the SLEEP action declares the window it is
        // about to sleep through before the clock advances, and `advanceTo` accrues debt for the awake part
        // of its span only. So this is the whole of the night's accounting, applied once to the span actually
        // slept, and nothing here is undoing a charge that should not have been made.
        //
        // The rate is DEBT_REPAID_PER_HOUR_OF_IDEAL_SLEEP scaled by the quality of the sleep, and the ticket
        // asks for that recalibration explicitly: at the 1.1 this shipped with, an ideal eight-hour night
        // repaid 16.28 debt-hours against the sixteen a normal waking day accrues — exact break-even, so a
        // body that had fallen behind could never climb out. See the constant for the units, the numbers at
        // each grade of shelter and bedding, and why sleeping rough deliberately does not keep up.
        double repaid = hours * DEBT_REPAID_PER_HOUR_OF_IDEAL_SLEEP * (recovery / BEST_SLEEP_RECOVERY);
        jdbc.update("UPDATE chronicle_physiology SET sleep_debt_hours=GREATEST(0,sleep_debt_hours-?)," +
                    " energy_level=GREATEST(energy_level, LEAST(energy_level+?, LEAST(100," +
                    "     20 + ROUND(energy_reserves*0.8)," +
                    "     CASE WHEN starvation_severity >= 60 THEN 35 ELSE 100 END)))," +
                    " pain_level=GREATEST(0,pain_level-?),stress_level=GREATEST(0,stress_level-?)," +
                    " wetness_level=GREATEST(0,wetness_level-?)," +
                    " core_temperature_c=LEAST(37.0,core_temperature_c+?) WHERE chronicle_id=?",
            repaid, Math.max(1, (int)Math.round(hours * 12 * recovery)),
            Math.max(0, (int)Math.round(hours * 1.5 * recovery)), Math.max(0, (int)Math.round(hours * 3 * recovery)),
            drying, java.math.BigDecimal.valueOf(groundWarmth), chronicleId);
        int after = jdbc.queryForObject(
            "SELECT energy_level FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, chronicleId);
        // WHICH of the three ceilings held the gain down, read from the body as it is now. The numbers are
        // here; the prose should not have to infer them from a boolean.
        int asked = Math.max(1, (int) Math.round(hours * 12 * recovery));
        RestUnspent whyShort = jdbc.queryForObject(
            "SELECT energy_reserves, starvation_severity, stomach_kcal FROM chronicle_physiology WHERE chronicle_id=?",
            (rs, row) -> whatTheNightCouldNotGive(after - before, asked,
                                                  rs.getDouble(1), rs.getInt(2), rs.getDouble(3)),
            chronicleId);
        refreshBody(chronicleId);
        // WHAT THE BODY IS ACTUALLY AT, read AFTER the sleep has resolved (#1019). The narration had only the
        // shelter and bedding flags, so a roof overhead bought the words "warm through" whatever the body's
        // temperature had done — and twice told a Chronicle it woke warm while the HUD beside it read
        // Hypothermic. A roof is a cause of warmth, not a measurement of it.
        double core = jdbc.queryForObject(
            "SELECT core_temperature_c FROM chronicle_physiology WHERE chronicle_id=?", Double.class, chronicleId);
        return new Slept(safe, bed, core, whyShort, after - before);
    }
    /**
     * WHERE AN INJURY LANDED (#37). The ticket's complaint was that "how is my leg" and "how are my feet"
     * reached nothing, and the diagnosis was that nothing in this world recorded where a wound was: injury
     * severity, pain and blood loss are single scalars over the whole body.
     *
     * <p><b>No new table and no new healing model.</b> Every injury already writes an immutable
     * {@code chronicle_condition_event} carrying its severity, its time and a {@code source} in a jsonb
     * payload — the history was already there and simply did not say where. So the part goes in that payload,
     * and the SCALARS stay the one authority on whether the body is hurt and how much. A per-limb severity
     * would have been a second truth about the same wound, and this project has paid for those.
     *
     * <p>The parts are the words a person uses about their own body. Left and right are deliberately absent:
     * nothing in the simulation distinguishes a Chronicle's sides, and a payload that said LEFT_LEG would be
     * claiming knowledge the world does not have.
     */
    public static final java.util.Set<String> BODY_PARTS = java.util.Set.of(
        "HEAD", "FACE", "SHOULDER", "ARM", "HAND", "TORSO", "BACK", "HIP", "LEG", "KNEE", "FOOT", "ANKLE");

    /**
     * Which part an animal's attack reaches, read from the CATALOGUE's own size tier rather than invented.
     *
     * <p>This is the same move {@code base_resistance} made for how badly a wound hurts: the answer was already
     * in the species row. A thing that lives at ankle height strikes the ankle; a thing that meets you at the
     * waist takes the arm you put up; a thing that stands taller than you reaches your chest. A beast you had
     * your hands on takes the hand, whatever its size, because that is where your hands were.
     *
     * <p>Deterministic on purpose. A random site would make the same bite land somewhere different each run,
     * which is untestable and tells the player nothing they can reason about.
     */
    public static String whereAnAnimalReaches(String sizeTier, boolean hadHandsOnIt) {
        if (hadHandsOnIt) return "HAND";
        if (sizeTier == null) return null;
        return switch (sizeTier.toUpperCase(java.util.Locale.ROOT)) {
            case "TINY", "SMALL" -> "ANKLE";
            case "MEDIUM" -> "ARM";
            case "LARGE", "HUGE" -> "TORSO";
            default -> null;
        };
    }

    @Transactional
    public void applyInjury(UUID chronicleId, int severity, UUID actionId, Instant occurredAt, String source) {
        applyInjury(chronicleId, severity, actionId, occurredAt, source, null);
    }

    /**
     * As above, recording WHERE it landed.
     *
     * <p>A null part records none rather than inventing one. An injury whose site the world genuinely does not
     * know — and there are such — leaves the body hurt without a place, and the reading says exactly that
     * instead of guessing a limb.
     */
    @Transactional
    public void applyInjury(UUID chronicleId, int severity, UUID actionId, Instant occurredAt, String source, String bodyPart) {
        int bounded=clamp(severity);
        String part = bodyPart == null ? null : bodyPart.toUpperCase(java.util.Locale.ROOT);
        if (part != null && !BODY_PARTS.contains(part)) part = null;
        jdbc.update("UPDATE chronicle_physiology SET injury_severity=LEAST(100,injury_severity+?),pain_level=LEAST(100,pain_level+?),stress_level=LEAST(100,stress_level+?),blood_loss_ml=LEAST(7000,blood_loss_ml+?) WHERE chronicle_id=?",bounded,Math.max(1,bounded/2),Math.max(1,bounded/3),bounded*8,chronicleId);
        jdbc.update("INSERT INTO chronicle_condition_event (chronicle_id,occurred_at,condition_kind,severity,source_action_id,payload) VALUES (?,?,?,?,?,jsonb_build_object('source',?::text,'part',?::text))",chronicleId,Timestamp.from(occurredAt),"INJURY",bounded,actionId,source,part);
        refreshBody(chronicleId);
    }

    /**
     * Where this body is hurt, worst first — the reading behind "how is my leg" and "where am I hurt" (#37).
     *
     * <p>Gated on the body still CARRYING an injury, because the events are permanent history and a cut that
     * healed a month ago is not an answer to "how is my leg". While {@code injury_severity} is above zero the
     * recent sites are what it is made of; once it is zero the body is whole and says so, however much history
     * it has. That is why there is no per-part healing: the scalar already knows.
     */
    /**
     * Whether this body is carrying an injury at all — asked of the SCALAR, which is the authority (#37).
     *
     * <p>The reading that needs this first asked the Body HUD's {@code health} label instead, and that label is
     * DERIVED: it is refreshed from the scalars and can be a step behind them. One authority for one fact, or
     * the two drift and the prose confidently says a body is whole while its injury severity says otherwise.
     */
    /**
     * What is actually wrong with this body, as numbers (#886, #914, #921).
     *
     * <p>The Body HUD's one-word {@code health} is DERIVED from these three, and every reader that asked the
     * label instead of the scalars inherited whatever the label could not say. That is this project's
     * recurring defect, and it produced the plainest contradiction a player has reported: "am I sick?"
     * answering with an unclosed hurt, and "bandage my wound" answering, correctly, that nothing was open.
     *
     * @param injury    tissue damage, 0-100 — a cut, a bite, or an accumulation of strains
     * @param illness   sickness, 0-100 — above 80 is Critical and 100 is Systemic Illness
     * @param bloodLoss millilitres lost and not yet made up
     * @param illnessTrend what the last tick did to the illness: positive is worsening, negative is mending,
     *                     zero is holding. Written by {@link #advanceTo}, because that is the only code that
     *                     sees the whole of what drives it — the filth, the wet and the cold, the wound that
     *                     will not close, the unvented hearth, the refuse at the camp.
     */
    public record Ailments(int injury, int illness, int bloodLoss, int illnessTrend) { }

    @Transactional(readOnly = true)
    public Ailments ailments(UUID chronicleId) {
        Ailments none = new Ailments(0, 0, 0, 0);
        if (chronicleId == null) return none;
        Ailments read = jdbc.query(
            "SELECT injury_severity, illness_severity, blood_loss_ml, illness_trend FROM chronicle_physiology WHERE chronicle_id=?",
            rs -> rs.next() ? new Ailments(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)) : null, chronicleId);
        return read == null ? none : read;
    }

    @Transactional(readOnly = true)
    public boolean carriesAnInjury(UUID chronicleId) {
        Integer severity = jdbc.queryForObject(
            "SELECT injury_severity FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, chronicleId);
        return severity != null && severity > 0;
    }

    @Transactional(readOnly = true)
    public java.util.List<java.util.Map<String, Object>> whereItHurts(UUID chronicleId, Instant now) {
        Integer carried = jdbc.queryForObject(
            "SELECT injury_severity FROM chronicle_physiology WHERE chronicle_id=?", Integer.class, chronicleId);
        if (carried == null || carried <= 0) return java.util.List.of();
        return jdbc.queryForList(
            "SELECT payload->>'part' AS part, severity, occurred_at, payload->>'source' AS source "
            + "  FROM chronicle_condition_event "
            + " WHERE chronicle_id=? AND condition_kind='INJURY' AND payload->>'part' IS NOT NULL "
            + "   AND occurred_at > ?::timestamptz - interval '30 days' "
            + " ORDER BY severity DESC, occurred_at DESC LIMIT 6", chronicleId, Timestamp.from(now));
    }
    /**
     * A strain of overexertion (#217) — a pulled muscle, a wrenched back from driving the body past what it had
     * left. It hurts (pain is the main signal) and leaves a minor tissue injury that eases with rest and care, but
     * unlike a cut or a bite it does not bleed: no blood loss. A real recovery need, kept in history like any
     * condition, so there is no silent fatigue reset.
     */
    @Transactional
    public void applyStrain(UUID chronicleId, int severity, UUID actionId, Instant occurredAt) {
        int bounded = clamp(severity);
        jdbc.update("UPDATE chronicle_physiology SET injury_severity=LEAST(100,injury_severity+?),pain_level=LEAST(100,pain_level+?),stress_level=LEAST(100,stress_level+?) WHERE chronicle_id=?", Math.max(1, bounded / 2), bounded, Math.max(1, bounded / 3), chronicleId);
        jdbc.update("INSERT INTO chronicle_condition_event (chronicle_id,occurred_at,condition_kind,severity,source_action_id,payload) VALUES (?,?,?,?,?,jsonb_build_object('source','overexertion'))", chronicleId, Timestamp.from(occurredAt), "STRAIN", bounded, actionId);
        refreshBody(chronicleId);
    }
    @Transactional
    public void applyFoodborneIllness(UUID chronicleId, UUID actionId, Instant occurredAt) {
        jdbc.update("UPDATE chronicle_physiology SET illness_severity=LEAST(100,illness_severity+12),stress_level=LEAST(100,stress_level+5) WHERE chronicle_id=?",chronicleId);
        jdbc.update("INSERT INTO chronicle_condition_event (chronicle_id,occurred_at,condition_kind,severity,source_action_id,payload) VALUES (?,?,?,?,?,jsonb_build_object('source','spoiled_food'))",chronicleId,Timestamp.from(occurredAt),"FOODBORNE_ILLNESS",12,actionId);
        refreshBody(chronicleId);
    }
    /** A general illness from any cause — venom, tainted water, a poisonous plant. Raises illness_severity and a little stress. */
    @Transactional
    public void applyIllness(UUID chronicleId, int severity, UUID actionId, Instant occurredAt, String source) {
        int bounded = clamp(severity);
        jdbc.update("UPDATE chronicle_physiology SET illness_severity=LEAST(100,illness_severity+?),stress_level=LEAST(100,stress_level+?) WHERE chronicle_id=?", bounded, Math.max(1, bounded / 3), chronicleId);
        jdbc.update("INSERT INTO chronicle_condition_event (chronicle_id,occurred_at,condition_kind,severity,source_action_id,payload) VALUES (?,?,?,?,?,jsonb_build_object('source',?))", chronicleId, Timestamp.from(occurredAt), "ILLNESS", bounded, actionId, source);
        refreshBody(chronicleId);
    }
    /** Whether anything on this body is open or bleeding — so a refusal can say WHICH thing is missing (#37). */
    @Transactional(readOnly = true)
    public boolean hasOpenWound(UUID chronicleId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM chronicle_physiology WHERE chronicle_id=? AND (injury_severity>0 OR blood_loss_ml>0))",
            Boolean.class, chronicleId));
    }

    @Transactional
    public boolean bindWound(UUID chronicleId, PhysicalItemService items, UUID actionId, Instant occurredAt) {
        Integer wounded = jdbc.queryForObject("SELECT COUNT(*) FROM chronicle_physiology WHERE chronicle_id=? AND (injury_severity>0 OR blood_loss_ml>0)", Integer.class, chronicleId);
        if (wounded == null || wounded == 0) return false;
        // First aid grades by what the Chronicle can bring to bear (#125 Recovery). The binding: a medicinal
        // poultice (V87) staunches best; a clean rolled bandage (V119) next; a raw fibre binding last — at least
        // one is required. A bark splint and an arm sling (V119) are optional additions, each with its own effect:
        // a splint immobilises a break (the biggest cut to injury), a sling rests the limb (pain, and above all
        // stress). Poultice and bandage may both be applied — medicine dressed with a clean binding.
        boolean poultice = items.consumeOne(chronicleId, "herbal_poultice", occurredAt);
        boolean bandage  = items.consumeOne(chronicleId, "fibre_bandage_roll", occurredAt);
        boolean fibre    = (!poultice && !bandage) && items.consumeOne(chronicleId, "plant_fiber", occurredAt);
        if (!poultice && !bandage && !fibre) return false;
        boolean splint = items.consumeOne(chronicleId, "bark_splint_set", occurredAt);
        boolean sling  = items.consumeOne(chronicleId, "cordage_arm_sling", occurredAt);
        int blood  = (poultice ? 300 : 0) + (bandage ? 220 : 0) + (fibre ? 180 : 0);
        int pain   = (poultice ? 9 : 0) + (bandage ? 6 : 0) + (fibre ? 5 : 0) + (splint ? 7 : 0) + (sling ? 4 : 0);
        int injury = (poultice ? 4 : 0) + (bandage ? 2 : 0) + (splint ? 6 : 0) + (sling ? 1 : 0);
        int stress = 3 + (sling ? 3 : 0);
        jdbc.update("UPDATE chronicle_physiology SET blood_loss_ml=GREATEST(0,blood_loss_ml-?),pain_level=GREATEST(0,pain_level-?),stress_level=GREATEST(0,stress_level-?),injury_severity=GREATEST(0,injury_severity-?) WHERE chronicle_id=?", blood, pain, stress, injury, chronicleId);
        String method = (poultice ? "herbal_poultice" : bandage ? "fibre_bandage" : "plant_fiber_binding") + (splint ? "+splint" : "") + (sling ? "+sling" : "");
        jdbc.update("INSERT INTO chronicle_condition_event (chronicle_id,occurred_at,condition_kind,severity,source_action_id,payload) VALUES (?,?,?,?,?,jsonb_build_object('method',?))", chronicleId, Timestamp.from(occurredAt), "WOUND_BOUND", 1, actionId, method);
        refreshBody(chronicleId);
        return true;
    }
    public void refreshBody(UUID chronicleId) {
        jdbc.query("SELECT b.condition_summary,p.hours_without_food,p.hours_without_water,p.energy_level,p.core_temperature_c,p.wetness_level,p.bladder_level,p.bowel_level,p.hygiene_level,p.sleep_debt_hours,p.pain_level,p.stress_level,p.injury_severity,p.illness_severity,p.blood_loss_ml,p.stomach_fullness_ml,p.energy_reserves,p.nutrition,p.starvation_severity FROM chronicle_body b JOIN chronicle_physiology p ON p.chronicle_id=b.chronicle_id WHERE b.chronicle_id=?",rs->{if(rs.next()){Vitals v=vitalsOf(rs);String health=health(v);String condition=conditionSummary(v);
            // THE STORED ROW READS THE STOMACH TOO (#957/#959). Built from the ten-argument form it took its
            // Hunger from the CLOCK, so a Chronicle whose stomach was full read "Full" on screen and
            // "Satisfied" after a reload -- the two accounts of one body that #957 exists to stop.
            BodyHudSnapshot body=snapshot(v);jdbc.update("UPDATE chronicle_body SET health=?,condition_summary=?,hunger=?,thirst=?,energy=?,temperature=?,wetness=?,bladder=?,bowel=?,hygiene=? WHERE chronicle_id=?",health,condition,body.hunger(),body.thirst(),body.energy(),body.temperature(),body.wetness(),body.bladder(),body.bowel(),body.hygiene(),chronicleId);}return null;},chronicleId);
    }
    /**
     * A keeper's death ends the keeping, and the animals go on living (#108).
     *
     * <p>The death path has always been careful about THINGS — the possessions are set down on the ground where
     * the Chronicle fell, with their identity and history — and said nothing whatever about ANIMALS. Measured on
     * a booted world, killing a keeper of one tamed ox through this very path:
     *
     * <pre>
     *   before death          thirst 4,  hunger 3
     *   three turns later     thirst 16, hunger 12,  bond_stage still TAMED
     * </pre>
     *
     * <p>The ox went on getting thirstier and hungrier for ever, tamed to a corpse, and would have gone on
     * breeding, fouling the ground and wanting a byre nobody owned.
     *
     * <p>Eight of the ten husbandry passes filter on {@code bond_stage='TAMED'}, so ENDING THE KEEPING stops
     * all of them at once — which is why this is one statement rather than a filter added in eight places.
     * {@code keepsSuchABeast} already asked whether the keeper was LIVING, so the world's own convention was
     * there to follow.
     *
     * <p>The bond is NOT deleted. The animals were tamed, and that happened: the stage goes back to WILD (a
     * value the CHECK has always allowed) and {@code released_at} records when the keeping ended, so a later
     * cycle can tell a herd that was never tamed from one whose keeper died. {@code trust_level} is left where
     * it was, which is the honest basis for the next Chronicle taming the same animals: they knew a person
     * once. The POPULATION is untouched — the animals remain in the world, findable and tameable by whoever
     * comes after.
     */
    private void releaseTheirStock(UUID chronicle, Timestamp at) {
        jdbc.update("UPDATE wildlife_bond SET bond_stage='WILD', released_at=? " +
                    "WHERE chronicle_id=? AND released_at IS NULL", at, chronicle);
    }

    private void relocatePossessions(UUID chronicleId, UUID locationId, Instant occurredAt) {
        if (locationId == null) return;
        Timestamp occurred = Timestamp.from(occurredAt);
        jdbc.update("INSERT INTO object_transition (object_id,occurred_at,transition_type,payload) SELECT id,?,'CHRONICLE_DIED_DROPPED',jsonb_build_object('locationId',?::text) FROM world_object WHERE current_owner_id=? AND lifecycle_state='ACTIVE'", occurred, locationId.toString(), chronicleId);
        jdbc.update("DELETE FROM equipment_attachment WHERE chronicle_id=?", chronicleId);
        jdbc.update("UPDATE world_object SET current_owner_id=NULL,current_location_id=?,updated_at=? WHERE current_owner_id=? AND lifecycle_state='ACTIVE'", locationId, occurred, chronicleId);
    }

    /** The HUD from a body already read. Prefer {@link #snapshot(Vitals)}, which carries the real list. */
    public static BodyHudSnapshot snapshot(String health, String condition, double foodHours, double waterHours, int energy, double temperature, int wetness, int bladder, int bowel, int hygiene) {
        return new BodyHudSnapshot(health, condition, hungerFromHours(foodHours), thirst(waterHours), energy(energy), temperature(temperature), wetness(wetness), bladder(bladder), bowel(bowel), hygiene(hygiene));
    }
    /**
     * How well this body is being kept, 0-5 (#909).
     *
     * <p>The five things a person can actually DO about a sickness, and every one of them is already
     * simulated: get warm, get dry, get clean, eat and drink, sleep. Counted rather than weighted, because
     * the point is breadth — a Chronicle who has put right four of the five is looking after themselves and
     * a Chronicle who has put right one is not.
     */
    static int howWellKept(double core, int wetness, int hygiene, int reserves, int nutrition, int starvation,
                           double water, double sleepDebt) {
        return (core >= 36.0 ? 1 : 0) + (wetness < 40 ? 1 : 0) + (hygiene > 25 ? 1 : 0)
             + (isFedEnoughToMend(reserves, nutrition, starvation) && water < 24 ? 1 : 0) + (sleepDebt < 24 ? 1 : 0);
    }

    /**
     * FED, AS A BODY FIGHTING A SICKNESS MEANS IT (#962). This asked {@code hours_without_food < 168} -- had
     * anything been eaten this week -- so a body living on watercress mended exactly as well as one living on
     * meat, and a mouthful of leaves after six days of nothing counted the same as a week of proper meals.
     *
     * <p>Three things the tick already keeps, each the reason the clock was the wrong question:
     * <ul>
     *   <li>{@code reserves > 0} -- there is something to burn now. An empty store is a body spending itself,
     *       with nothing to spare for a fever.</li>
     *   <li>{@code nutrition >= 40} -- it has been SUSTAINED. Nutrition follows the energy density of what has
     *       gone in over weeks, so a diet of greens walks it down and one good meal does not walk it back.</li>
     *   <li>{@code starvation < 55} -- not still taking itself apart. 55 is the same line thermoregulation draws
     *       for a body too damaged to keep itself warm.</li>
     * </ul>
     */
    static boolean isFedEnoughToMend(int reserves, int nutrition, int starvation) {
        return reserves > 0 && nutrition >= 40 && starvation < 55;
    }

    /**
     * How much illness a well-kept body throws off in this many hours (#909).
     *
     * <p>Nothing below three, because a body half looked-after holds its ground and no more. At five it mends
     * at .6 an hour, which is the rate the worst single pressure above RAISES it — so a Chronicle doing
     * everything right exactly outruns the sickest camp they could have been living in. Deliberately slow:
     * climbing out of illness 99 takes about a day and a half of being properly kept, which is the point.
     *
     * <p><b>A rate, returned as one (#1060).</b> This rounded UP to a whole point per call, and every
     * resolved action calls it, so a well-kept body mended a point per act rather than per hour: twelve
     * five-minute jobs threw off twelve points where the hour in one piece threw off one. That was the
     * mirror image of the pressures it is weighed against, and it flattered the body exactly as much as
     * the pressures punished it. The carry on {@code illness_severity} is what accrues it now.
     *
     * <p>Pure and static so the rate is written once and can be read without a database or a world.
     */
    static double illnessMended(double hours, int howWellKept) {
        return howWellKept < 3 ? 0 : hours * .2 * (howWellKept - 2);
    }

    // =================================================================================================
    // WHAT KEEPS A BODY FROM FALLING ILL (#950)
    //
    // #909 made a well-kept body mend, and howWellKept() reads the body AS IT IS THIS INSTANT. So three
    // months of being warm, dry, clean, fed and rested bought exactly what ten minutes of it bought:
    // nothing that outlasted the hour. Everything below is the part that lasts.
    //
    // Pure and static, every one of them, so the rates can be read and held to account without a
    // database or a world -- the same reason illnessMended() above is.
    // =================================================================================================

    /** The body a Chronicle arrives with: ordinarily well, not undefended. Matches V507's column default. */
    public static final double ORDINARY_DEFENCE = 0.5;

    /** How far back a diet is counted. A week: long enough that one day of variety is not a varied diet. */
    static final java.time.Duration FARE_WINDOW = java.time.Duration.ofDays(7);

    /** Distinct nourishing families in {@link #FARE_WINDOW} that count as a fully varied diet. */
    static final int FAMILIES_THAT_MAKE_A_VARIED_DIET = 6;

    /** Per hour of being properly kept, before diminishing returns. A fortnight of good care at best. */
    static final double DEFENCE_GAINED_PER_HOUR = 0.0016;

    /** Per hour of prolonged neglect. Faster than it is built, as health always is. */
    static final double DEFENCE_LOST_PER_HOUR = 0.0022;

    /** Per hour of carrying a sickness, at its full severity: fighting one spends what resists the next. */
    static final double DEFENCE_SPENT_FIGHTING_PER_HOUR = 0.0012;

    /** Per hour of actually mending from a real sickness. What a body comes through, it comes through. */
    static final double DEFENCE_EARNED_RECOVERING_PER_HOUR = 0.0009;

    /** An illness worth having survived. Below this, recovering teaches the body nothing it did not know. */
    static final int ILLNESS_WORTH_SURVIVING = 25;

    /** howWellKept at or above which care is building something. Four of the five, not merely most. */
    static final int KEPT_WELL_ENOUGH_TO_BUILD = 4;

    /** howWellKept at or below which neglect is taking something. */
    static final int KEPT_SO_BADLY_IT_COSTS = 2;

    /** How much of the pressure toward illness a perfect defence eases. NOT 1.0, and never will be. */
    static final double DEFENCE_EASES_PRESSURE_BY = 0.40;

    /** How much faster a perfect defence throws a sickness off. A quickening, not a cure. */
    static final double DEFENCE_SPEEDS_MENDING_BY = 0.50;

    /**
     * WHICH FOOD FAMILIES COUNT TOWARD A VARIED DIET, and the three that deliberately do not.
     *
     * <p>{@code food_family} is catalogued for every food (V482) and was read by nothing at all, so this is
     * the first code to have an opinion about it. Twenty of the twenty-three families are food a person
     * lives on and count. Three do not, and each for its own reason rather than by taste:
     *
     * <ul>
     *   <li>{@code WATER} — hydration, which {@link #howWellKept} already counts separately. Counting it
     *       here would pay a Chronicle twice for drinking and let water alone widen a diet of one root.</li>
     *   <li>{@code BAIT} — not food for people. It is catalogued in {@code food_nourishment} because a
     *       bait pouch has mass and bulk, not because anybody should be living on it.</li>
     *   <li>{@code FLOUR} — an ingredient. The bread it becomes is BREAD and counts; counting the flour as
     *       well would make one grain into two kinds of eating.</li>
     * </ul>
     *
     * <p>Held as an explicit exclusion rather than an inclusion list on purpose: a family added to the
     * catalogue later counts by default, so a new kind of food broadens a diet without anybody having to
     * remember this method exists. A test holds the live catalogue to this, so a new family that genuinely
     * should NOT count cannot slip in unexamined either.
     */
    public static final java.util.Set<String> FAMILIES_THAT_ARE_NOT_A_MEAL =
        java.util.Set.of("WATER", "BAIT", "FLOUR");

    /** Whether eating this family broadens a diet. */
    public static boolean nourishingFamily(String foodFamily) {
        return foodFamily != null && !foodFamily.isBlank()
            && !FAMILIES_THAT_ARE_NOT_A_MEAL.contains(foodFamily.trim().toUpperCase(java.util.Locale.ROOT));
    }

    /**
     * HOW BROAD A DIET IS, 0..1, from the number of distinct nourishing families eaten in the window.
     *
     * <p>Six families is a varied diet and more than six is not better than varied — the ceiling is there
     * because the thing being measured is breadth, and a body eating roots, fish, greens, nuts, eggs and
     * berries is nourished whether or not it also had shellfish. Linear up to that, so the second family
     * matters as much as the sixth: going from one food to two is the real change.
     */
    static double howVariedTheFare(int familiesInTheWindow) {
        return Math.max(0, Math.min(1, familiesInTheWindow / (double) FAMILIES_THAT_MAKE_A_VARIED_DIET));
    }

    /**
     * WHAT THE SPAN DID TO THIS BODY'S DEFENCE AGAINST SICKNESS, as a signed change.
     *
     * <p>Four forces, and they are summed rather than ranked because a body can be doing two of them at
     * once — mending from a fever in a warm dry camp is gaining on three counts and losing on one:
     *
     * <ol>
     *   <li><b>CARE BUILDS IT.</b> Four of {@link #howWellKept}'s five, a diet with some breadth to it, and
     *       nothing straining the body. Scaled by how good the care actually is, so five-of-five with a
     *       varied diet builds at the full rate and four-of-five on one food builds slowly.</li>
     *   <li><b>NEGLECT TAKES IT.</b> Two or fewer of the five. Faster than care builds it.</li>
     *   <li><b>A SICKNESS SPENDS IT</b> while it lasts, in proportion to how bad it is. This is why a
     *       second illness on the heels of a first lands on a body less able to answer it.</li>
     *   <li><b>AND COMING THROUGH ONE EARNS IT BACK</b> — but only while actually mending, and only from an
     *       illness bad enough to have been a real fight. A sniffle teaches nothing.</li>
     * </ol>
     *
     * <p>Gains carry {@code (1 - held)} and losses carry {@code held}, so both ends are hard to reach and
     * neither is reachable at all: a body cannot be made immune, and a living body is never defenceless.
     *
     * @param mending  whether illness is actually going DOWN this span — the trend, not the hope
     */
    static double whatCareDidForDefence(double hours, int howWellKept, double variedFare, int illness,
                                        boolean mending, int stress, double sleepDebt, double held) {
        if (hours <= 0) return 0;
        double gain = 0, loss = 0;

        boolean strained = stress >= 70 || sleepDebt >= 36;
        if (howWellKept >= KEPT_WELL_ENOUGH_TO_BUILD && !strained) {
            // How good the care is, not merely that it passes: the fifth point of howWellKept and the
            // breadth of the diet each carry half of it.
            double quality = 0.5 * (howWellKept - KEPT_WELL_ENOUGH_TO_BUILD + 1) / 2.0 + 0.5 * variedFare;
            gain += hours * DEFENCE_GAINED_PER_HOUR * Math.max(0, Math.min(1, quality));
        }
        if (howWellKept <= KEPT_SO_BADLY_IT_COSTS) loss += hours * DEFENCE_LOST_PER_HOUR;
        if (strained && howWellKept < KEPT_WELL_ENOUGH_TO_BUILD) loss += hours * DEFENCE_LOST_PER_HOUR * 0.5;
        if (illness > 0) loss += hours * DEFENCE_SPENT_FIGHTING_PER_HOUR * (illness / 100.0);
        if (mending && illness >= ILLNESS_WORTH_SURVIVING) gain += hours * DEFENCE_EARNED_RECOVERING_PER_HOUR;

        double room = Math.max(0, Math.min(1, held));
        return gain * (1 - room) - loss * room;
    }

    /**
     * THE PRESSURE TOWARD ILLNESS, EASED BY WHAT THE BODY HAS BUILT.
     *
     * <p>Bounded at {@link #DEFENCE_EASES_PRESSURE_BY}, which is 0.40 and not 1.0. A filthy camp in the wet
     * still makes a Chronicle ill however well they have been kept beforehand; it takes longer about it.
     * This is the clause of the ticket that says the effects are bounded, and it is enforced by arithmetic
     * that cannot reach zero rather than by a rule somebody has to remember.
     */
    static double pressureAgainstDefence(double pressure, double defended) {
        return pressure * (1 - DEFENCE_EASES_PRESSURE_BY * Math.max(0, Math.min(1, defended)));
    }

    /** And the other side: a built-up body throws a sickness off faster. Up to half again, never more. */
    static double mendingWithDefence(double mending, double defended) {
        return mending * (1 + DEFENCE_SPEEDS_MENDING_BY * Math.max(0, Math.min(1, defended)));
    }

    /**
     * WHY A DEFENCE FELL, named from V474's allowed causes.
     *
     * <p>The same shape as {@link #whatHeldTheBodyBack}: the ledger's vocabulary is a closed CHECK
     * constraint, so the reason has to be chosen from it rather than invented, and the binding one is
     * whichever is actually worst. ILLNESS when a sickness is doing it, NOURISHMENT when the body has
     * nothing to build with, EXPOSURE for the cold, the wet and the filth that {@code howWellKept} counts.
     */
    static String whatCostTheDefence(int illness, int howWellKept, boolean fedEnough) {
        if (illness >= ILLNESS_WORTH_SURVIVING) return "ILLNESS";
        if (!fedEnough) return "NOURISHMENT";
        if (howWellKept <= KEPT_SO_BADLY_IT_COSTS) return "EXPOSURE";
        return "NEGLECT";
    }


    /**
     * The body, read out of the fifteen-column row both the HUD query and the stored-body refresh select
     * (#957). Written once because two readers of one body is how {@code health} came to see three numbers
     * while the death check saw seven.
     */
    private static Vitals vitalsOf(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Vitals(rs.getInt(13), rs.getInt(14), rs.getInt(15), rs.getBigDecimal(5).doubleValue(),
            rs.getBigDecimal(2).doubleValue(), rs.getBigDecimal(3).doubleValue(), rs.getInt(4),
            rs.getBigDecimal(10).doubleValue(), rs.getInt(6), rs.getInt(9), rs.getInt(7), rs.getInt(8),
            rs.getInt(11), rs.getInt(12),
            // columns 16-19 (#959): the stomach, the store, the diet and the damage.
            rs.getInt(16), rs.getInt(17), rs.getInt(18), rs.getInt(19));
    }
    /**
     * The hunger label for a caller that holds only the old clock, and nothing better to say.
     *
     * <p>Kept because {@code snapshot(...)}'s ten-argument form is called from the tests, which pass a number
     * of hours and no stomach. The REAL path is {@link #snapshot(Vitals)}, which has the stomach and
     * overrides this with it.
     *
     * <p>⚠ IT HAS ITS OWN VOCABULARY, and that is the whole reason #984 was a defect rather than a rounding
     * difference: this says Satisfied / Hungry / Very Hungry / Starving / Critical Starvation, while
     * {@link #hunger(int)} says Full / Satisfied / Peckish / Hungry / Empty. Anything that reaches a player
     * must come from {@code hunger(int)}; there is no live caller of this one left.
     */
    private static String hungerFromHours(double hours) {
        return hours >= 720 ? "Critical Starvation" : hours >= 336 ? "Starving"
             : hours >= 168 ? "Very Hungry" : hours >= 72 ? "Hungry" : "Satisfied";
    }

    /**
     * HUNGER IS WHAT IS IN THE STOMACH (#959), which is what the word means and what a meal relieves.
     *
     * <p>It used to be the clock: 336 hours since eating read "Starving" however much had been eaten since,
     * because the counter a meal reduced by eight was the same counter the label was read from. So forty-two
     * berries read Satisfied and a whole roast fish after a fortnight read Starving. What going without has
     * actually DONE to a body is starvation_severity now, and it reports through Condition and Health --
     * where a Chronicle can be Critical with a full stomach, which is #956's own example.
     */
    private static String hunger(int fullnessMl) {
        return fullnessMl >= 900 ? "Full"
             : fullnessMl >= 500 ? "Satisfied"
             : fullnessMl >= 220 ? "Peckish"
             : fullnessMl >=  60 ? "Hungry"
             : "Empty";
    }
    private static String thirst(double hours) { return hours >= 72 ? "Critical Dehydration" : hours >= 48 ? "Dehydrated" : hours >= 24 ? "Thirsty" : "Hydrated"; }
    private static String energy(int value) { return value >= 90 ? "Energetic" : value >= 70 ? "Rested" : value >= 50 ? "Tired" : value >= 30 ? "Fatigued" : value >= 10 ? "Exhausted" : "Collapsing"; }
    /** The Body HUD's word for a core temperature — and the one the sleep narration reads too (#1019). */
    static String temperature(double value) { return value < 35 ? "Hypothermic" : value < 36.5 ? "Cold" : value <= 37.5 ? "Comfortable" : value <= 38.5 ? "Warm" : value <= 40 ? "Hot" : "Hyperthermic"; }
    private static String wetness(int value) { return value >= 75 ? "Soaked" : value >= 50 ? "Wet" : value >= 20 ? "Damp" : "Dry"; }
    private static String bladder(int value) { return value >= 90 ? "Critical" : value >= 70 ? "Urgent" : value >= 45 ? "Need to Urinate" : value <= 5 ? "Empty" : "Comfortable"; }
    private static String bowel(int value) { return value >= 90 ? "Critical" : value >= 70 ? "Urgent" : value >= 45 ? "Need Relief" : value <= 5 ? "Empty" : "Normal"; }
    private static String hygiene(int value) { return value >= 80 ? "Clean" : value >= 55 ? "Normal" : value >= 30 ? "Dirty" : value >= 10 ? "Filthy" : "Hazardous"; }
    /**
     * A VALUE THAT MOVES IN FRACTIONS, INTEGRATED WITHOUT LOSING THEM (#997/#998).
     *
     * <p>starvation, reserves and nutrition are integers that drift by hundredths of a point an hour, and
     * the tick used to {@code Math.round} each of them at the end of every update with nothing carrying the
     * remainder. That made the arithmetic depend on how the player cut their play into actions: four
     * four-hour updates mended nothing where one sixteen-hour update mended two points, because each
     * 0.39 was thrown away as it was earned.
     *
     * <p>So the whole part goes in the column and the fraction goes in the carry, and the next update picks
     * it up. {@code floor} rather than {@code round}, because a carry is by definition what is left BELOW
     * the whole number — rounding up would hand the body a fraction it had not earned and then take it
     * away again on the next pass.
     *
     * <p>At a bound the carry is dropped: a body pinned at nought starvation is not quietly accruing
     * credit toward minus one, and one pinned at a hundred is not accruing toward a hundred and one.
     */
    record Carried(int value, double carry) { }

    /**
     * WHAT THE BODY'S TEMPERATURE DOES OVER A SPAN, INTEGRATED RATHER THAN CAPPED (#1067).
     *
     * <p>Thermoregulation used to apply each of its three pulls as an independent fraction of the gap,
     * saturating in the LENGTH of the span:
     *
     * <pre>
     *   envExposure = (ambient - core) * Math.min(.22, hours * .04) - wind * hours * .004
     *   exposure   += (37 - core) * Math.min(.40, hours * .07) * metabolicVigour
     *   exposure   += (37 - core) * Math.min(0.5, hours * fireRate)
     * </pre>
     *
     * <p>Those caps are reached at under six hours, at under six hours, and within half an hour of a
     * well-fed fire. So one long span applied a cap once where a sequence of short spans applied a fraction
     * of it repeatedly, and the two were different numbers <b>by construction</b> — not approximations of
     * one another. Twelve hours of an 18°C wind cost a bare body 10.3 reserve points in twelve one-hour
     * spans and 19.2 in one twelve-hour span. How warm a Chronicle stayed depended on how finely the player
     * had sliced their play.
     *
     * <p>Summing independent fractions of one gap had a second fault in it: the fractions can add past 1.
     * In warm air, where the environment is not a drain to offset them, a cold body beside a good fire was
     * carried PAST 37°C — given a fever by the very terms meant to bring it back to 37.
     *
     * <p><b>They are one thing, so they are solved as one thing.</b> All three pulls are rates toward a
     * temperature, which makes this a first-order approach to a weighted equilibrium:
     *
     * <pre>
     *   dcore/dt = kEnv*(ambient - core) + kBody*(37 - core) + kFire*(37 - core) - windDrain
     *            = k * (equilibrium - core)
     * </pre>
     *
     * <p>and that integrates in closed form. The result <b>composes exactly</b> — {@code exp(-k*h1) *
     * exp(-k*h2) == exp(-k*(h1+h2))} — so any slicing of the same elapsed time under the same sky gives the
     * same temperature, which is what #1067 asks for. It cannot overshoot, because the body only ever moves
     * a fraction of the way toward the equilibrium and never past it. And for a short span it reduces to
     * the old arithmetic exactly: the derivative at {@code hours = 0} is term for term the sum above, so a
     * five-minute act comes out where it always did. What changes is only the long spans, where the caps
     * were the thing answering instead of the weather.
     *
     * <p>Pure and static: the environment is read once per tick and everything after it is arithmetic, so
     * this can be held to account with no database and no world. See
     * {@code TheColdDoesNotCareHowYouSliceItTest}.
     *
     * @param retained   what the clothing does NOT keep in, 0..1 — scales the air and the wind together
     * @param shadeFactor 0.6 under a sunshade in air hotter than the body, 1.0 otherwise
     * @param fireRate   the fire's warming rate per hour, or 0 with nothing burning
     */
    static double coreAfter(double core, double hours, double ambient, double windKph,
                            double retained, double shadeFactor, double metabolicVigour, double fireRate) {
        return thermoregulate(core, hours, ambient, windKph, retained, shadeFactor, metabolicVigour, fireRate).core();
    }

    /** The per-hour ceiling on what the cold can cost a body, and the temperature it starts biting at. */
    static final double CHILL_CEILING_PER_HOUR = 1.6;
    static final double CHILL_BEGINS_BELOW_C = 36.5;
    static final double CHILL_PER_DEGREE = 0.35;

    /**
     * Where the span left the body, what its temperature averaged while it was being lived, and what the
     * cold cost it.
     *
     * @param core        the temperature at the end of the span
     * @param meanCore    the time-weighted mean temperature across it
     * @param chillPoints the reserve points the cold took over the span, integrated along the trajectory
     */
    record Thermal(double core, double meanCore, double chillPoints) { }

    /**
     * Both answers from one piece of algebra, because they are one question (see {@link #coreAfter}).
     *
     * <p><b>Why the mean is wanted and why the trapezoid would not do.</b> #1049 found the cold being
     * charged at the temperature the span ENDED on, which over a long span is the coldest the body got, and
     * priced it at the mean of the two endpoints instead — the trapezoid rule, exact for a straight line.
     * The trajectory is not a straight line: it is an exponential approach, and it is convex, so the
     * trapezoid sits above the true mean and sits further above it the longer the span. That residue was the
     * last span-dependent thing in the balance, worth 1.2 reserve points over twelve hours after the pulls
     * themselves were integrated.
     *
     * <p>The true time-average has a closed form, so there is nothing to approximate and nothing to
     * sub-step. The code comment this replaced said a proper integral would cost a query per step; it costs
     * one {@code exp} and a division.
     *
     * <pre>
     *   mean = eq + (core0 - eq) * (1 - exp(-k*h)) / (k*h)
     * </pre>
     *
     * <p>which is additive over subintervals, so the cold now costs what it costs however the hour arrives.
     */
    /**
     * THE MOST HEAT A BODY CAN MAKE, in degrees of core per hour against the drain (#1081).
     *
     * <p>The one new constant, and it sets how harsh the world is. Chosen so a fed, rested body with nothing
     * on holds its set point down to about 17 C of still air, which is where an unclothed person actually
     * begins to lose ground: {@code maxHeat = kEnv * 20 = .04 * 20 = 0.8}. Everything the design already has
     * — clothing, fire, shelter, wind, wet, metabolic vigour — then decides WHETHER the body holds 37 rather
     * than nudging a weighted average, which is the whole of #1081.
     */
    static final double MAX_HEAT_C_PER_HOUR = 0.8;

    /**
     * And the most it can shed, by sweating (#1081).
     *
     * <p>Not symmetry for its own sake. The old term pulled toward 37 from BOTH directions, so it stood in
     * for sweating as well as for shivering, and bounding production without bounding loss would have changed
     * how dangerous heat is — in the lenient direction, which is worse than leaving it alone. So this is
     * CALIBRATED AGAINST THE OLD MODEL rather than chosen: the old resting equilibrium in 45 C air was
     * {@code (.04*45 + .07*37)/.11 = 39.9}, and {@code ambient - maxCool/kEnv = 45 - 0.2/.04 = 40} reproduces
     * it. A hot day costs what it always cost.
     *
     * <p>What does change, and should, is the middle: the old term put a body above 37 for ANY air warmer
     * than 37, where a hydrated person in dry 40 C air holds their core by sweating and really does. Above
     * about 42 C the body is overwhelmed and climbs, which is where heatstroke belongs.
     */
    static final double MAX_COOL_C_PER_HOUR = 0.2;

    /**
     * How much more heat a fully cold-hardened body can make, and how much further an acclimatised one can
     * sweat (#951). A third again, which is meaningful and is not immunity: fully hardened and naked, a
     * body holds its set point down to about 10 C instead of 17 C, and 0 C still kills it.
     */
    static final double ACCLIMATION_LIFTS_BY = 0.35;

    /** Unacclimatised, which is how every body starts and how every pure test of the model asks. */
    static Thermal thermoregulate(double core, double hours, double ambient, double windKph,
                                  double retained, double shadeFactor, double metabolicVigour, double fireRate) {
        return thermoregulate(core, hours, ambient, windKph, retained, shadeFactor, metabolicVigour, fireRate, 0, 0);
    }

    static Thermal thermoregulate(double core, double hours, double ambient, double windKph,
                                  double retained, double shadeFactor, double metabolicVigour, double fireRate,
                                  double coldHardened, double heatHardened) {
        if (hours <= 0) return new Thermal(core, core, 0);
        double kEnv  = .04 * retained * shadeFactor;
        double kFire = Math.max(0, fireRate);
        double windDrain = windKph * .004 * retained * shadeFactor;
        // A body with nothing in it cannot make heat, and cannot sweat much either — and a body that has
        // wintered makes more of it than one that has not (#951). Bounded by construction: the lift is a
        // fraction of a ceiling that is itself a ceiling, so no amount of hardening buys immunity.
        double maxHeat = MAX_HEAT_C_PER_HOUR * metabolicVigour
                       * (1 + ACCLIMATION_LIFTS_BY * Math.max(0, Math.min(1, coldHardened)));
        double maxCool = MAX_COOL_C_PER_HOUR * metabolicVigour
                       * (1 + ACCLIMATION_LIFTS_BY * Math.max(0, Math.min(1, heatHardened)));

        final double k = kEnv + kFire;
        // NOTHING CONNECTS THE BODY TO ANYTHING: no air exchange and no fire, so only the wind's absolute
        // drain is left against whatever the body makes, and both are constant in the span. A straight line.
        if (k <= 0) {
            final double slope = (core < 37.0 ? maxHeat : -maxCool) - windDrain;
            final double from = core;
            Trajectory line = h -> from + slope * h;
            double end = from + slope * hours;
            // The set point is a set point in this direction too: making heat never carries a body past it.
            if (from <= 37.0 && end > 37.0) { end = 37.0; line = h -> Math.min(37.0, from + slope * h); }
            if (from >= 37.0 && end < 37.0) { end = 37.0; line = h -> Math.max(37.0, from + slope * h); }
            return new Thermal(end, meanAlong(hours, line), chillAlong(core, hours, line));
        }

        // WHERE THE BODY ENDS UP WHEN IT IS MAKING ALL IT CAN, and where it ends up shedding all it can.
        // Solved from dcore/dt = 0:  kEnv*(core - ambient) + windDrain - kFire*(37 - core) = +-regulation.
        final double holdingOut = (maxHeat - windDrain + kEnv * ambient + 37.0 * kFire) / k;
        final double sweating   = (-maxCool - windDrain + kEnv * ambient + 37.0 * kFire) / k;

        // Below the set point the body makes heat and is capped at 37; above it, it sheds and is floored
        // there. So the 37 C clamp IS the defence, and the exponential is what happens when the clamp is
        // not reached — which is exactly the shape #1067 requires, a first-order approach that composes
        // under any slicing of the span.
        // WHICH WAY THE BODY IS ALREADY LOSING, not which side of 37 it sits on. Asking `core <= 37` put a
        // body at exactly 37 — which is where every rested Chronicle starts — on the heat-making branch and
        // clamped it at 37, so it could not overheat in ANY air however hot. Fifty degrees read as 37.00.
        // The drain at the present temperature settles it, and 37 is then only the tie-break.
        final double netLoss = kEnv * (core - ambient) + windDrain - kFire * (37.0 - core);
        final boolean warming = core < 37.0 || netLoss > 0;
        final double target = warming ? holdingOut : sweating;
        final double gap = core - target;
        final Trajectory curve = h -> {
            double at = target + gap * Math.exp(-k * h);
            return warming ? Math.min(37.0, at) : Math.max(37.0, at);
        };
        return new Thermal(curve.at(hours), meanAlong(hours, curve), chillAlong(core, hours, curve));
    }

    // =================================================================================================
    // WHAT THE BODY GETS USED TO (#951)
    //
    // Temperature answered to weather, clothing, shelter, fire, food and energy, and never to TIME: a
    // Chronicle who had lived out three months of frost felt the cold exactly as they had on their first
    // morning. These are the two things nothing else could know -- what counts as exposure worth adapting
    // to, and what the adaptation then does. Everything else #951 asks for (hidden from the HUD, narrated
    // when it is felt, slipping when neglected, accounted for on the causal ledger) is already the
    // behaviour of a metric_subject row, and V505 writes two.
    // =================================================================================================

    /** The most a full day in the band can add, before recovery and before diminishing returns. */
    static final double HARDENS_PER_HOUR = 0.004;

    /** And what a body in no state to adapt loses instead, per hour. */
    static final double WANES_PER_HOUR = 0.0015;

    /** Below this, a body is enduring rather than adapting, and loses ground. */
    static final double TOO_SPENT_TO_ADAPT = 0.25;

    /** Colder than this and the body must actively defend its set point. */
    static final double COLD_ENOUGH_TO_TEACH_C = 10.0;

    /** Hotter than this and it must actively shed. */
    static final double HOT_ENOUGH_TO_TEACH_C = 28.0;

    /** How far off the set point counts as genuine strain rather than noise. */
    static final double STRAIN_WORTH_HAVING_C = 0.2;

    /** Hypothermia. Being broken by the cold is harm, not practice. */
    static final double COLD_INJURY_BELOW_C = 35.0;

    /** And heat injury. */
    static final double HEAT_INJURY_ABOVE_C = 39.0;

    /** What a span of weather did to what the body is used to. */
    record Hardening(double cold, double heat) {
        boolean nothing() { return cold == 0 && heat == 0; }
    }

    /**
     * HOW WELL PLACED THIS BODY IS TO ADAPT AT ALL, 0 to 1 (#951 asks for exposure AND RECOVERY).
     *
     * <p>The WEAKEST LINK, not an average, because that is how a body actually works: one that is fed and
     * rested but feverish is not adapting to anything, and letting the good figures carry the bad one would
     * say it was. Adaptation is something a body does with spare capacity, and this is the spare capacity.
     */
    static double howWellPlacedToAdapt(int energy, int reserves, double starvation, int illness, double sleepDebtHours) {
        double fed     = Math.min(1, Math.max(0, reserves) / 50.0);
        double unspent = Math.min(1, Math.max(0, energy) / 40.0);
        double rested  = 1 - Math.min(1, Math.max(0, sleepDebtHours) / 48.0);
        double sound   = 1 - Math.min(1, Math.max(0, illness) / 60.0);
        double whole   = 1 - Math.min(1, Math.max(0, starvation) / 40.0);
        return Math.max(0, Math.min(Math.min(fed, unspent), Math.min(rested, Math.min(sound, whole))));
    }

    /**
     * WHICH SHORTAGE IS THE ONE STOPPING THIS BODY ADAPTING, named with V474's own vocabulary (#951).
     *
     * <p>The ledger's whole point is that a change can be accounted for afterwards, and "it lost ground" is
     * not an account of anything. {@link #howWellPlacedToAdapt} is a weakest link, so there is always
     * exactly one answer to give, and this gives it. No new cause words: V474 wrote its CHECK with #951 in
     * mind, and the shortages this reports are the ones it already names.
     */
    static String whatHeldTheBodyBack(int reserves, double starvation, int illness) {
        double fed   = Math.min(1, Math.max(0, reserves) / 50.0);
        double sound = 1 - Math.min(1, Math.max(0, illness) / 60.0);
        double whole = 1 - Math.min(1, Math.max(0, starvation) / 40.0);
        if (sound < 1 && sound <= fed && sound <= whole) return "ILLNESS";
        // Starving and unfed are the same shortage told two ways, and NOURISHMENT is what V474 calls it.
        if (Math.min(fed, whole) < 1) return "NOURISHMENT";
        // Nothing wrong with the body's supply: it is simply worn out by what it has been through.
        return "EXPOSURE";
    }

    /**
     * WHAT A SPAN OF WEATHER TAUGHT THE BODY, as a change to each hardening (#951).
     *
     * <p>THE BAND IS THE WHOLE DESIGN. A body hardens to cold by BEING COLD AND COMING THROUGH IT: the air
     * has to be cold enough that the body must defend itself, the core has to have actually given ground,
     * and the body has to be in a state to recover from having given it. Three consequences follow, and all
     * three are wanted:
     *
     * <ul>
     *   <li>A Chronicle who sits out the winter in good furs beside a good fire learns nothing from it.
     *       Clothing and fire PROTECT a body instead of hardening it, which is a real trade and the player
     *       can feel both sides of it.</li>
     *   <li>Freezing teaches nothing. Past {@link #COLD_INJURY_BELOW_C} the cold is doing damage, and damage
     *       sets the hardening BACK rather than building it -- so the way to winter well is not to nearly
     *       die of it repeatedly.</li>
     *   <li>Starving in the cold erodes what the body had. Exposure without recovery is attrition.</li>
     * </ul>
     *
     * <p>DIMINISHING RETURNS BY CONSTRUCTION: the gain is scaled by how far short of fully hardened the body
     * is, so it approaches 1 and never arrives. That, plus a bounded lift in {@link #thermoregulate}, is two
     * independent reasons no amount of wintering grants immunity to hypothermia.
     *
     * @param coreAtEnd where the span left the core -- the strain the body actually took, not the forecast
     */
    static Hardening whatTheSpanTaught(double ambient, double coreAtEnd, double hours,
                                       double coldHeld, double heatHeld, double recovery) {
        if (hours <= 0) return new Hardening(0, 0);
        double cold = Math.max(0, Math.min(1, coldHeld));
        double heat = Math.max(0, Math.min(1, heatHeld));
        double able = Math.max(0, Math.min(1, recovery));

        // Being injured by it is not practice at it, and it costs what it would otherwise have built.
        if (coreAtEnd < COLD_INJURY_BELOW_C) return new Hardening(-WANES_PER_HOUR * hours * cold, 0);
        if (coreAtEnd > HEAT_INJURY_ABOVE_C) return new Hardening(0, -WANES_PER_HOUR * hours * heat);

        boolean inTheCold = ambient < COLD_ENOUGH_TO_TEACH_C && coreAtEnd <= 37.0 - STRAIN_WORTH_HAVING_C;
        boolean inTheHeat = ambient > HOT_ENOUGH_TO_TEACH_C && coreAtEnd >= 37.0 + STRAIN_WORTH_HAVING_C;

        // A body with nothing spare is wearing down, whatever the weather is doing to it.
        if (able < TOO_SPENT_TO_ADAPT) {
            double spent = WANES_PER_HOUR * hours * (1 - able / TOO_SPENT_TO_ADAPT);
            return new Hardening(-spent * cold, -spent * heat);
        }
        return new Hardening(inTheCold ? HARDENS_PER_HOUR * hours * able * (1 - cold) : 0,
                             inTheHeat ? HARDENS_PER_HOUR * hours * able * (1 - heat) : 0);
    }

    /** How much of the work's cost the weather adds when a body is wholly unused to it. */
    static final double WEATHER_TAXES_WORK_BY = 0.30;

    /** And how much of that tax being used to it takes off. Never all of it. */
    static final double HARDENING_EASES_THE_TAX_BY = 0.60;

    /**
     * WORK COSTS MORE IN WEATHER THE BODY IS NOT USED TO (#951 asks for exertion, not only temperature).
     *
     * <p>Labour cost nothing extra for the air it was done in: splitting wood at 40 C in the sun cost exactly
     * what splitting it at 15 C cost. It costs more now, in both directions and by how far past comfortable
     * the air is -- and a body that has got used to that air pays less of the extra, which is the clearest
     * thing acclimatisation actually buys a person.
     *
     * <p>Eased, never waived. Fully hardened still pays {@code 1 - 0.6} of the tax, so a heat-hardened
     * Chronicle working through the hottest hour of the day is still spending more than one in the shade.
     */
    static int workInTheWeather(int energyCost, double ambient, double coldHardened, double heatHardened) {
        if (energyCost <= 0) return energyCost;
        return (int) Math.round(energyCost * weatherTaxOnWork(ambient, coldHardened, heatHardened));
    }

    /**
     * THE WEATHER'S MULTIPLIER ON A PIECE OF WORK, on its own.
     *
     * <p>Pulled out of {@link #workInTheWeather} so the fractional labour charge (#987) and the integer one
     * can share ONE definition of what the air costs. The alternative was rounding the cost up to a whole
     * point before the weather could be applied, which would have thrown away the very fraction V509's
     * carry exists to keep — and two definitions of a weather tax is how they start disagreeing.
     *
     * @return 1.0 in weather that asks nothing extra, more when it does
     */
    static double weatherTaxOnWork(double ambient, double coldHardened, double heatHardened) {
        double tax = 0, eased = 0;
        if (ambient >= HOT_ENOUGH_TO_TEACH_C) {
            tax = Math.min(1.0, (ambient - HOT_ENOUGH_TO_TEACH_C) / 14.0);
            eased = Math.max(0, Math.min(1, heatHardened));
        } else if (ambient <= 0) {
            tax = Math.min(1.0, -ambient / 20.0);
            eased = Math.max(0, Math.min(1, coldHardened));
        }
        if (tax <= 0) return 1.0;
        return 1 + tax * WEATHER_TAXES_WORK_BY * (1 - HARDENING_EASES_THE_TAX_BY * eased);
    }

    /**
     * The time-weighted mean of a trajectory, by the same stepping the cold's price uses (#1081).
     *
     * <p>Numeric rather than closed form, because the trajectory is no longer a bare exponential: it is an
     * exponential clamped at the set point, and the mean of that is piecewise. One integrator over one
     * trajectory beats two closed forms that can disagree — which is the defect this file is named for.
     */
    private static double meanAlong(double hours, Trajectory trajectory) {
        if (hours <= 0) return trajectory.at(0);
        final double fiveMinutes = 1.0 / 12.0;
        double step = Math.max(fiveMinutes, hours / 2000.0);
        double sum = 0;
        for (double t = 0; t < hours - 1e-12; t += step) {
            double dt = Math.min(step, hours - t);
            sum += dt * trajectory.at(t + dt / 2.0);
        }
        return sum / hours;
    }

    /** The temperature a body is at, this many hours into a span. */
    private interface Trajectory { double at(double hours); }

    /**
     * WHAT THE COLD COSTS OVER THE SPAN, INTEGRATED ALONG THE TRAJECTORY (#1067).
     *
     * <p>The price has a ceiling on it:
     *
     * <pre>
     *   chill = hours * Math.min(1.6, (36.5 - coreThroughTheSpan) * 0.35)
     * </pre>
     *
     * <p>and that was the FOURTH saturating cap in this method, hiding behind the three in
     * {@link #thermoregulate}. Those three were about the body's temperature and are now integrated in
     * closed form; this one is about its price, and a ceiling evaluated at the span's MEAN temperature is
     * not the integral of a ceilinged rate. {@code min} is concave, so by Jensen the one sits above the
     * other, and by exactly how much depends on how the span was cut. It bites below
     * {@code 36.5 - 1.6/0.35 = 31.93°C}: a body that cold in one twelve-hour span was charged the ceiling
     * for all twelve hours, where the same twelve hours in pieces paid the true rate for the early ones and
     * the ceiling only for the late. Twelve hours of one weather came to 18.79 reserve points in one piece
     * and 20.00 in twelve.
     *
     * <p><b>So it is summed along the curve instead of guessed from its average.</b> Fixed five-minute
     * steps, evaluated at the midpoint of each, which makes the sum identical for any slicing of the same
     * elapsed time: twelve one-hour spans visit the same 144 step-midpoints of the same trajectory as one
     * twelve-hour span, because each one-hour span starts from exactly the temperature the analytic curve
     * says it should. No database, no query — the trajectory is a closed form and this is arithmetic over
     * it, which is what the comment claiming "a query per step" got wrong.
     */
    private static double chillAlong(double core, double hours, Trajectory trajectory) {
        final double fiveMinutes = 1.0 / 12.0;
        // A body that has not been ticked for months would otherwise run to tens of thousands of steps. The
        // cap costs resolution only on spans no play produces, and never on one a player could submit.
        double step = Math.max(fiveMinutes, hours / 2000.0);
        double chill = 0;
        for (double t = 0; t < hours - 1e-12; t += step) {
            double dt = Math.min(step, hours - t);
            double at = trajectory.at(t + dt / 2.0);
            if (at < CHILL_BEGINS_BELOW_C)
                chill += dt * Math.min(CHILL_CEILING_PER_HOUR, (CHILL_BEGINS_BELOW_C - at) * CHILL_PER_DEGREE);
        }
        return chill;
    }

    /** The four decimal places every carry column keeps (NUMERIC(6,4)). */
    private static final double CARRY_SCALE = 10_000.0;

    /**
     * Splits a running balance into a whole part and a carry.
     *
     * <p><b>Rounded to the column's own scale first.</b> Every carry is stored as NUMERIC(6,4) under a
     * {@code CHECK (carry >= 0 AND carry < 1)}. A balance of 15.999999999999993 (floating-point residue of a
     * whole 16) split as 15 and a carry of 0.99999…, which the column rounded to 1.0000 and the check then
     * refused, failing the whole tick (CampRefuseSanitation, on #1077). Snapping to the four places the column
     * keeps makes the split here the split that is stored, so a carry can never round up into a whole point.
     */
    static Carried integrate(int value, double carry, double delta, int floor, int ceiling) {
        double exact = Math.round((value + carry + delta) * CARRY_SCALE) / CARRY_SCALE;
        if (exact <= floor)   return new Carried(floor, 0);
        if (exact >= ceiling) return new Carried(ceiling, 0);
        int whole = (int) Math.floor(exact);
        return new Carried(whole, exact - whole);
    }

    private static int clamp(int value) { return Math.max(0, Math.min(100, value)); }
    /**
     * The one-word state of the body (#913).
     *
     * <p><b>A sickness is not a wound.</b> This returned "Injured" for either, so Chronicle 41 — illness 64,
     * injury 0, no blood lost — was labelled Injured, and every reader that trusted the label went on to
     * describe an open hurt to someone who had none. The player asked "am I sick?" and was told there was a
     * hurt in them that had not closed; they then asked to bandage it and were told nothing was open.
     *
     * <p>Four states now, because that is how many there are. "Ailing" is the honest word for both at once.
     */
    /**
     * EVERYTHING THE BODY'S STATE IS READ FROM (#957).
     *
     * <p>{@code health} saw three numbers — injury, illness, blood loss — while the death check twenty lines
     * away saw temperature, food and water as well. So a Chronicle at 29 °C core, four degrees from dying of
     * cold, read "Healthy", and every reader that trusted the label passed it on. One record now, so the
     * label and the death threshold cannot see different bodies.
     */
    public record Vitals(int injury, int illness, int bloodLoss, double core, double hoursWithoutFood,
                         double hoursWithoutWater, int energy, double sleepDebt, int wetness, int hygiene,
                         int bladder, int bowel, int pain, int stress,
                         int fullnessMl, int reserves, int nutrition, int starvation) {
        /**
         * The shape this record had before #959, kept so every existing caller and test still reads. A body
         * described without the nutrition four is described as an ordinarily fed one, which is what those
         * callers were implicitly asserting when there was nothing else to say.
         */
        public Vitals(int injury, int illness, int bloodLoss, double core, double hoursWithoutFood,
                      double hoursWithoutWater, int energy, double sleepDebt, int wetness, int hygiene,
                      int bladder, int bowel, int pain, int stress) {
            this(injury, illness, bloodLoss, core, hoursWithoutFood, hoursWithoutWater, energy, sleepDebt,
                 wetness, hygiene, bladder, bowel, pain, stress, FED_STOMACH, 70, 70, 0);
        }
    }

    /** A stomach holds about this much; a big meal fills it and anything more will not go in (#959). */
    public static final int STOMACH_CAPACITY_ML = 1200;
    /** What "an ordinary unremarkable amount in the stomach" means, for the compatibility constructor. */
    private static final int FED_STOMACH = 600;

    /**
     * How hard one system is pressing on this body, 0..100, where 100 is the threshold that kills, and the
     * severity from which it is worth NAMING.
     *
     * <p>Those are two different bars, and conflating them made the body contradict itself: the self-check
     * says "you are losing blood, and it is still coming" from 400 ml, while 900 ml is only a severity of
     * twenty — so the prose reported a wound the Condition list stayed silent about. A bleed is a FACT at a
     * low bar and a DANGER at a high one. #957 asks for consistency across the HUD and the self-assessment,
     * and this is where the two were disagreeing.
     */
    record Strain(int severity, String condition, int sayFrom) { }

    /** Below this a system is a deviation rather than a complaint, and goes unmentioned. */
    private static final int WORTH_SAYING = 25;
    /**
     * The medical complaints — a wound, a bleed, a sickness — are named as soon as they are real, because
     * the self-check already speaks of them at that point and the two must not disagree.
     */
    private static final int WORTH_SAYING_MEDICAL = 10;
    /**
     * The most a system that CANNOT kill may contribute. Exhaustion, filth, a full bladder and distress are
     * real and are felt, and none of them is a medical crisis — #957: "A minor deviation need not imply
     * medical crisis." Capping them below the Critical band is how that is guaranteed rather than hoped.
     */
    private static final int NOT_LETHAL = 55;

    private static int band(double value, double harmless, double fatal) {
        if (fatal == harmless) return 0;
        return (int) Math.max(0, Math.min(100, Math.round((value - harmless) / (fatal - harmless) * 100)));
    }

    private static String worst(int severity, String grave, String bad, String slight) {
        return severity >= 70 ? grave : severity >= 40 ? bad : slight;
    }

    /**
     * WHAT IS PRESSING ON THIS BODY, worst first (#957, #958).
     *
     * <p>Each system is measured against the threshold that actually kills, taken from the same constants
     * the death check uses: 73 hours without water, 721 without food, 3.5 litres of blood, 100 injury,
     * 28 °C and 42 °C core. A system at its threshold reads 100, so Health cannot say "Healthy" about a body
     * that is about to die of one thing while the rest of it is fine.
     */
    static java.util.List<Strain> strains(Vitals v) {
        java.util.List<Strain> all = new java.util.ArrayList<>();
        // The lethal systems, each able to reach 100 on its own.
        add(all, band(v.hoursWithoutWater(), 12, DEHYDRATION_DEATH_HOURS), "Dangerously dehydrated", "Dehydrated", "Thirsty");
        // THE HOURS-BASED STARVATION STRAIN IS GONE (#960). I wrote it in #957 because the clock was all
        // there was, and it carries the very defect #959 fixed: a Chronicle three hundred hours since their
        // last meal but with a full stomach and reserves read "Underfed" off the clock. starvation_severity
        // is the fact now, and it has its own strain a few lines down. One question, one answer.
        // STARVATION IS A LETHAL SYSTEM OF ITS OWN (#959/#960). It used to be read off the clock -- a
        // Chronicle was "Starving" at 336 hours whatever they had eaten since -- and it is its own measured
        // damage now, so a body can be Critical from it while the stomach is not empty.
        // Measured from nothing, not from a threshold: starvation_severity IS the distance travelled
        // toward death by it, so 40 of 100 is a body half way there and must not read as "going short".
        add(all, band(v.starvation(), 0, 100), "Starving", "Badly underfed", "Going short");
        // AND MALNOURISHMENT, WHICH DOES NOT KILL AND IS NOT NOTHING. #958's own example asks for
        // "Malnourished" beside a Hunger of Full, and it could not be given then because nothing modelled
        // it; nutrition does now, so the condition is derived rather than invented. Capped below Critical
        // because a poor diet makes you ill and weak over months, it does not kill you this afternoon --
        // starvation above is the thing that does.
        add(all, Math.min(NOT_LETHAL, band(100 - v.nutrition(), 45, 100)), "Severely malnourished", "Malnourished", "Poorly fed");
        // Spent reserves are felt as weakness long before starvation begins.
        add(all, Math.min(NOT_LETHAL, band(100 - v.reserves(), 70, 100)), "Running on nothing", "Weak with hunger", "Flagging");
        // The three the self-check speaks of, named from the moment they are real.
        medical(all, band(v.bloodLoss(), 250, 3500), "Bleeding badly", "Bleeding", "Grazed and bleeding");
        medical(all, band(v.injury(), 8, 100), "Badly injured", "Injured", "Hurt");
        medical(all, band(v.illness(), 8, 100), "Gravely sick", "Sick", "Unwell");
        add(all, band(v.core(), 36.5, 28.0), "Hypothermic", "Chilled through", "Cold");
        add(all, band(v.core(), 37.5, 42.0), "Dangerously overheated", "Overheating", "Too warm");
        // And the ones that are felt but do not kill, held below Critical by construction.
        add(all, Math.min(NOT_LETHAL, band(100 - v.energy(), 50, 100)), "Collapsing from exhaustion", "Exhausted", "Worn down");
        add(all, Math.min(NOT_LETHAL, band(v.sleepDebt(), 24, 72)), "Sleepless", "Sleep deprived", "Short of sleep");
        add(all, Math.min(NOT_LETHAL, band(v.pain(), 40, 100)), "In great pain", "In pain", "Aching");
        add(all, Math.min(NOT_LETHAL, band(v.stress(), 50, 100)), "Distraught", "Distressed", "Unsettled");
        add(all, Math.min(NOT_LETHAL, band(v.wetness(), 40, 100)), "Soaked through", "Soaked", "Damp and cooling");
        add(all, Math.min(NOT_LETHAL, band(100 - v.hygiene(), 60, 100)), "Filthy and at risk of infection", "Filthy", "Dirty");
        add(all, Math.min(NOT_LETHAL, band(Math.max(v.bladder(), v.bowel()), 70, 100)), "In urgent need of relief", "Needing relief", "Uncomfortable");
        all.sort((a, b) -> Integer.compare(b.severity(), a.severity()));
        return java.util.List.copyOf(all);
    }

    private static void add(java.util.List<Strain> all, int severity, String grave, String bad, String slight) {
        if (severity > 0) all.add(new Strain(severity, worst(severity, grave, bad, slight), WORTH_SAYING));
    }

    private static void medical(java.util.List<Strain> all, int severity, String grave, String bad, String slight) {
        if (severity > 0) all.add(new Strain(severity, worst(severity, grave, bad, slight), WORTH_SAYING_MEDICAL));
    }

    /**
     * THE AGGREGATE STATE OF THE BODY (#957).
     *
     * <p>The WORST system decides it, never an average: #957 asks that "a life-threatening system makes
     * overall Health Critical even if other systems are normal" and that an average must not conceal a
     * lethal condition. An average is exactly what would conceal it — one system at 95 and nine at 0
     * averages to a comfortable 9.5.
     *
     * <p>The words no longer name an ailment. "Injured" and "Sick" were doing two jobs — saying how bad the
     * body was AND what was wrong with it — and could only ever report one complaint. What is wrong is now
     * {@link #conditions}, which can report all of them; this says only how bad it is.
     */
    static String health(Vitals v) {
        int severity = strains(v).stream().mapToInt(Strain::severity).max().orElse(0);
        return severity >= 80 ? "Critical"
             : severity >= 60 ? "Failing"
             : severity >= 40 ? "Ailing"
             : severity >= 20 ? "Weakened"
             : "Healthy";
    }

    /**
     * EVERY COMPLAINT THIS BODY HAS, the most urgent first (#958).
     *
     * <p>Condition was one string whose precedence suppressed everything behind it: a Chronicle who was
     * injured, bleeding and sick was told one of those three and left to guess at the rest. Clearing one
     * complaint now leaves the others standing, because each is derived from its own system rather than
     * from a chain of if-returns.
     *
     * <p>Systems below {@link #WORTH_SAYING} are left out. A body is never perfectly comfortable and a list
     * that says so every tick is a list nobody reads.
     */
    static java.util.List<String> conditions(Vitals v) {
        return strains(v).stream().filter(s -> s.severity() >= s.sayFrom()).map(Strain::condition)
            .distinct().toList();
    }

    /** The complaints as one line, for the single-string field the HUD and the death snapshot already hold. */
    static String conditionSummary(Vitals v) {
        java.util.List<String> said = conditions(v);
        if (said.isEmpty()) return "Comfortable";
        // The stored line is chronicle_body.condition_summary, VARCHAR(100) since V4, and a body with
        // enough wrong with it at once says more than that: the latrine journey overflowed it and the
        // whole act failed on a DataIntegrityViolation. The LIST is never cut -- the HUD reads
        // conditions(v) whole. Only this one-line summary keeps the entries that fit, in the order
        // strains() ranks them, so the lethal ones lead and a complaint is dropped whole, never mid-word.
        StringBuilder line = new StringBuilder();
        for (String c : said) {
            int need = (line.length() == 0 ? 0 : 2) + c.length();
            if (line.length() + need > CONDITION_SUMMARY_WIDTH) break;
            if (line.length() > 0) line.append(", ");
            line.append(c);
        }
        if (line.length() == 0) return said.get(0).substring(0, Math.min(said.get(0).length(), CONDITION_SUMMARY_WIDTH));
        return line.toString();
    }
    /** chronicle_body.condition_summary is VARCHAR(100) (V4). */
    static final int CONDITION_SUMMARY_WIDTH = 100;
    private record Environment(String kind,int intensity,double ambient,int wind,int fuelMinutes,boolean shelter,boolean windbreak,boolean rainCover,boolean sunShade,boolean enclosed,boolean vented,boolean smokeWrap) { }
    /**
     * What the player is shown of their own body.
     *
     * <p>{@code conditions} is the list #958 asks for: Condition was one string whose precedence suppressed
     * everything behind it, so a Chronicle who was injured, bleeding and sick was told one of the three.
     * {@code condition} remains as those entries joined, because the stored body, the death snapshot and
     * twenty call sites all hold a single string, and a player reading one line should see the same
     * complaints as a player reading the list.
     *
     * <p>Nothing hidden appears here — no severity number, no conditioning, no proficiency. The entries are
     * words for what is wrong, which is what a person knows about their own body.
     */
    public record BodyHudSnapshot(String health, String condition, java.util.List<String> conditions,
                                  String hunger, String thirst, String energy, String temperature,
                                  String wetness, String bladder, String bowel, String hygiene) {
        /**
         * The shape this record had before #958, kept so every existing caller and test still reads. The
         * entries are recovered from the joined line, which is all such a caller has.
         */
        public BodyHudSnapshot(String health, String condition, String hunger, String thirst, String energy,
                              String temperature, String wetness, String bladder, String bowel, String hygiene) {
            this(health, condition, splitConditions(condition), hunger, thirst, energy, temperature, wetness,
                 bladder, bowel, hygiene);
        }

        private static java.util.List<String> splitConditions(String joined) {
            if (joined == null || joined.isBlank() || "Comfortable".equals(joined)) return java.util.List.of();
            return java.util.Arrays.stream(joined.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        }
    }

    /**
     * The HUD for a body, with its complaints as the list they are (#958) rather than a line to be split
     * apart again later.
     */
    public static BodyHudSnapshot snapshot(Vitals v) {
        BodyHudSnapshot plain = snapshot(health(v), conditionSummary(v), v.hoursWithoutFood(),
            v.hoursWithoutWater(), v.energy(), v.core(), v.wetness(), v.bladder(), v.bowel(), v.hygiene());
        // Hunger is overridden with the stomach (#959). The ten-argument form above only had the clock, and
        // the clock is history now rather than the thing a meal has to erase.
        return new BodyHudSnapshot(plain.health(), plain.condition(), conditions(v), hunger(v.fullnessMl()),
            plain.thirst(), plain.energy(), plain.temperature(), plain.wetness(), plain.bladder(),
            plain.bowel(), plain.hygiene());
    }
}
