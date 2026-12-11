#!/usr/bin/env node
// Validation-gate tests (story #223 / task #231): prove the committed manifest is valid AND that
// the validator rejects every drift class it must catch. Node built-ins only.
//
//   node scripts/backdrops/test-validation.mjs
//
// Exits 0 with "ALL PASS" when the real manifest validates clean and every negative fixture is
// rejected by exactly the expected error; non-zero on the first failure.

import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import { validateManifest, loadLegacyKeys, mergeRecord, REVIEW_CHECKLIST } from './build-manifest.mjs';

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO = join(HERE, '..', '..');
const manifest = JSON.parse(readFileSync(join(REPO, 'frontend', 'src', 'backdrops', 'backdrop-manifest.json'), 'utf8'));
const DISK = manifest.backdrops.map(b => b.filename); // the real, in-sync file set

const LEGACY = loadLegacyKeys();
const clone = () => JSON.parse(JSON.stringify(manifest));
let failed = 0;
let classes = 0;
function expect(name, mutate, needle) {
  classes++;
  const m = clone();
  const handed = mutate(m);
  // A mutator may hand back a replacement disk set, or { disk, legacy } when the rule under test is about
  // the frozen legacy list itself. That list has been empty since 2026-12-11, when the owner accepted the
  // last 132 records on trust, so a guard about it has to supply the condition it is about -- otherwise the
  // rule would quietly stop being tested the moment the list drained, which is exactly when it still needs
  // testing in case anybody refills it.
  const disk = Array.isArray(handed) ? handed : (handed && handed.disk) || DISK;
  const legacy = (handed && handed.legacy) || LEGACY;
  const errors = validateManifest(m, disk, legacy);
  const hit = errors.some(e => e.includes(needle));
  if (!hit) {
    failed++;
    console.error(`✗ ${name}: expected an error containing "${needle}" but got:\n    ${errors.join('\n    ') || '(none)'}`);
  } else {
    console.log(`✓ ${name}`);
  }
}

// 1. the real manifest is valid
{
  const errors = validateManifest(clone(), DISK, LEGACY);
  if (errors.length) { failed++; console.error(`✗ real manifest should be valid, got:\n    ${errors.join('\n    ')}`); }
  else console.log('✓ real manifest validates clean');
}

// 2. negative fixtures — each isolates one drift class
expect('unknown fallback key', m => { m.backdrops[0].fallbackKey = 'no-such-key'; }, 'points nowhere');
expect('self fallback', m => { m.backdrops[5].fallbackKey = m.backdrops[5].backdropKey; }, 'is its own fallback');
expect('circular fallback', m => {
  // point two records at each other
  const a = m.backdrops[10], b = m.backdrops[11];
  a.fallbackKey = b.backdropKey; b.fallbackKey = a.backdropKey;
}, 'circular fallback');
expect('invalid lifecycle', m => { m.backdrops[3].lifecycle = 'RETIRED'; }, 'invalid lifecycle');
expect('unknown biome', m => { m.backdrops[4].biomes = ['JUNGLE']; }, 'unknown biome');
expect('duplicate key', m => { m.backdrops[2].backdropKey = m.backdrops[1].backdropKey; }, 'duplicate backdropKey');
expect('duplicate hash', m => { m.backdrops[2].contentHash = m.backdrops[1].contentHash; }, 'duplicate content hash');
expect('missing file (manifest has extra)', m => { m.backdrops[0].filename = 'playthrough-ghost-v1.png'; return DISK; }, 'has no file');
expect('unregistered asset on disk', m => { return [...DISK, 'playthrough-orphan-v9.png']; }, 'not registered');
expect('ecotone with one biome', m => {
  const e = m.backdrops.find(b => b.siteFamily === 'ECOTONE'); e.biomes = [e.biomes[0]];
}, 'ECOTONE must list exactly two');
expect('precedence not tracking proximity', m => { m.backdrops[0].precedenceWeight = 999; }, 'precedenceWeight');
expect('ACTIVE not creature-free', m => { m.backdrops[0].creatureFree = false; }, 'not creatureFree');
expect('encodes encounter presence', m => { m.backdrops[0].creature = 'wolf'; }, 'encodes encounter presence');
expect('bad content hash format', m => { m.backdrops[0].contentHash = 'xyz'; }, 'bad contentHash');
expect('schema version mismatch', m => { m.schemaVersion = 99; }, 'schemaVersion');

// 3. the #241 review and provenance contract — each isolates one way an image could go live unreviewed
const approve = b => {
  b.review = { state: 'APPROVED', findings: [], checklist: Object.fromEntries(REVIEW_CHECKLIST.map(k => [k, true])),
    reviewedBy: 'reviewer', reviewedAt: '2026-09-14' };
  if (b.lifecycle === 'QUARANTINED') b.lifecycle = 'ACTIVE';
  b.creatureFree = true;
  return b;
};
expect('no review at all', m => { delete m.backdrops[0].review; }, 'has no review');
expect('invalid review state', m => { m.backdrops[0].review.state = 'LOOKED_AT_IT'; }, 'invalid review state');
expect('checklist item missing', m => { delete m.backdrops[0].review.checklist.uiSafeComposition; }, 'missing review checklist item: uiSafeComposition');
expect('ACTIVE while still pending', m => {
  const b = m.backdrops[1]; b.review.state = 'PENDING';
}, 'ACTIVE without a completed review');
expect('APPROVED with an item left unchecked', m => {
  const b = approve(m.backdrops[2]); b.review.checklist.noLivingCreatures = false;
}, 'APPROVED with an unchecked item: noLivingCreatures');
expect('APPROVED with nobody named', m => { approve(m.backdrops[3]).review.reviewedBy = ''; }, 'APPROVED without a reviewer');
expect('APPROVED with no date', m => { approve(m.backdrops[4]).review.reviewedAt = null; }, 'APPROVED without a review date');
expect('a new image claiming LEGACY', m => {
  // Rename a record out of the frozen list: exactly what a new asset slipping in as LEGACY would look like. Anything
  // falling back to it follows the rename, so the only thing wrong with the manifest is the claim itself.
  // The claim is now MADE rather than found: the frozen list was drained on 2026-12-11 when the owner
  // accepted the last 132, so no record is LEGACY any more and there is none to borrow.
  const b = m.backdrops[7], oldKey = b.backdropKey;
  b.backdropKey = 'brand-new-unreviewed-image';
  b.review.state = 'LEGACY';
  for (const o of m.backdrops) if (o.fallbackKey === oldKey) o.fallbackKey = b.backdropKey;
}, 'not in the frozen legacy list');
expect('a replaced image staying LEGACY', m => {
  // Also made, not found, and for the same reason. A new version of an image is a new picture, so its
  // review has to be redone whatever the old one said -- the rule outlives the drained list.
  const b = m.backdrops[9]; b.review.state = 'LEGACY'; b.version = 2;
  b.provenance.supersedes = [{ version: 1, contentHash: 'a'.repeat(64), retiredAt: '2026-09-14' }];
}, 'cannot stay LEGACY');
expect('creature-free claimed without the reviewer saying so', m => {
  const b = approve(m.backdrops[8]); b.review.state = 'PENDING'; b.lifecycle = 'PENDING_REVIEW'; b.review.checklist.noLivingCreatures = false;
}, 'claims creatureFree');
expect('ACTIVE but not widescreen', m => { const b = m.backdrops[9]; b.width = 1024; b.height = 1024; b.aspectRatio = 1; }, 'not widescreen');
expect('replacement that kept no history', m => {
  const b = approve(m.backdrops[12]); b.version = 2; b.provenance.supersedes = [];
}, 'keeps no record of version 1');
expect('supersedes entry that is the current image', m => {
  const b = approve(m.backdrops[13]); b.version = 2;
  b.provenance.supersedes = [{ version: 1, contentHash: b.contentHash, retiredAt: '2026-09-14' }];
}, 'is the current image');
expect('supersedes that is not a list', m => { m.backdrops[14].provenance.supersedes = null; }, 'must be a list');
expect('legacy list naming a deleted backdrop', m => {
  const gone = m.backdrops.findIndex(b => b.fallbackKey !== null && !m.backdrops.some(o => o.fallbackKey === b.backdropKey));
  const key = m.backdrops[gone].backdropKey;
  m.backdrops.splice(gone, 1);
  // The list is empty now, so this hands over one naming the record it just deleted.
  return { disk: DISK.filter(f => m.backdrops.some(b => b.filename === f)), legacy: new Set([key]) };
}, 'no longer exists');

// THE LIMITS OF THE RENDERING EXCUSE (#228, 2026-12-11). The owner accepted the standing catalogue with its
// texture artefacts recorded and replacement left as future work, so smoothModernRendering and
// noGridTilingOrPixelation may be false on an APPROVED record — but only where a PERSON signed for it, and
// only for those two items. Without these two guards the generalised exception would be a way to approve
// anything by attaching a rendering finding to it.
const aSignedRenderingFinding = m => {
  const b = m.backdrops.find(x => (x.review.findings || []).some(f => f.issue === 'RENDERING'));
  if (!b) throw new Error('fixture needs a record carrying a RENDERING finding');
  return b;
};
expect('vision excusing its own rendering artefact', m => {
  const b = aSignedRenderingFinding(m);
  for (const f of b.review.findings) if (f.issue === 'RENDERING') f.source = 'AUTOMATED_VISION';
}, 'APPROVED with an unchecked item: smoothModernRendering');
expect('an unsigned rendering finding excusing nothing', m => {
  const b = aSignedRenderingFinding(m);
  for (const f of b.review.findings) if (f.issue === 'RENDERING') f.disposition = 'REPLACE';
}, 'APPROVED with an unchecked item: noGridTilingOrPixelation');
expect('a signed rendering finding does not excuse an unrelated item', m => {
  // The map is the whole of it: a rendering acceptance says nothing about composition.
  aSignedRenderingFinding(m).review.checklist.uiSafeComposition = false;
}, 'APPROVED with an unchecked item: uiSafeComposition');

// 3b. the #240 audit — a creature on screen, an audit that approves itself, and a quarantine a fallback walks around
const creature = { issue: 'CREATURE', notes: 'a wolf in the clearing', disposition: 'QUARANTINE', source: 'AUTOMATED_VISION', recordedAt: '2026-09-15' };
// Any image the world can actually put on screen. It no longer asks for LEGACY: that state has had no
// records since the list was drained, and a guard about what is SHOWN should not care how its review was
// recorded.
const firstShown = m => m.backdrops.find(b => b.lifecycle === 'ACTIVE');
// MADE, NOT FOUND (#240, 2026-12-10). This used to reach for the first QUARANTINED record in the real
// manifest. The owner accepted all nineteen, so there is no longer one to find -- and the helper returned
// undefined and took the whole file down with a TypeError. A guard that depends on a real record happening
// to be in a particular state is a guard that disappears the day somebody fixes that record, so the
// quarantine fixture is BUILT here and the mechanism stays tested whether or not anything is quarantined.
const aQuarantinedRecord = m => {
  const b = firstShown(m);
  b.lifecycle = 'QUARANTINED';
  b.creatureFree = false;
  b.review = { state: 'FLAGGED', findings: [{ ...creature }],
    checklist: Object.fromEntries(REVIEW_CHECKLIST.map(k => [k, false])), reviewedBy: null, reviewedAt: null };
  return b;
};
expect('every audited creature is actually quarantined', m => {
  const b = aQuarantinedRecord(m); b.lifecycle = 'ACTIVE';
}, 'must be QUARANTINED');
expect('a creature finding on a shown image', m => {
  const b = firstShown(m); b.review.findings.push({ ...creature });
}, 'unresolved CREATURE finding');
expect('an ambiguous finding on a shown image', m => {
  const b = firstShown(m); b.review.findings.push({ ...creature, issue: 'AMBIGUOUS', disposition: 'CREATOR_REVIEW' });
}, 'unresolved AMBIGUOUS finding');
expect('automated vision approving', m => {
  const b = approve(firstShown(m)); b.review.reviewedBy = 'AUTOMATED_VISION';
}, 'only a person approves');
expect('approved over an unresolved creature', m => {
  const b = approve(firstShown(m)); b.review.findings = [{ ...creature }]; b.lifecycle = 'QUARANTINED';
}, 'APPROVED over an unresolved CREATURE');
expect('flagged with no reason', m => { const b = aQuarantinedRecord(m); b.review.findings = []; }, 'FLAGGED with no finding');
// 3c. #240 (2026-12-10) -- the owner's acceptance is an exception that costs a SIGNATURE, and these are the
// three ways it could have become a way round the rule instead. Each is the new escape hatch, used wrongly.
const ownerAccepted = { ...creature, disposition: 'OWNER_ACCEPTED', source: 'HUMAN' };
expect('vision accepting its own creature finding', m => {
  const b = firstShown(m);
  b.creatureFree = false;
  b.review = { state: 'APPROVED', findings: [{ ...ownerAccepted, source: 'AUTOMATED_VISION' }],
    checklist: { ...Object.fromEntries(REVIEW_CHECKLIST.map(k => [k, true])), noLivingCreatures: false },
    reviewedBy: 'reviewer', reviewedAt: '2026-12-10' };
}, 'ACTIVE entry is not creatureFree');
expect('a creature waved through with no finding at all', m => {
  const b = firstShown(m);
  b.creatureFree = false;
  b.review = { state: 'APPROVED', findings: [],
    checklist: { ...Object.fromEntries(REVIEW_CHECKLIST.map(k => [k, true])), noLivingCreatures: false },
    reviewedBy: 'reviewer', reviewedAt: '2026-12-10' };
}, 'ACTIVE entry is not creatureFree');
expect('an unchecked creature box on an image nobody accepted a creature on', m => {
  const b = approve(firstShown(m));
  b.review.checklist.noLivingCreatures = false;   // creatureFree stays true: no acceptance anywhere
}, 'APPROVED with an unchecked item: noLivingCreatures');
expect('an owner-accepted image that still claims creature-free', m => {
  const b = firstShown(m);
  b.creatureFree = true;
  b.review = { state: 'APPROVED', findings: [{ ...ownerAccepted }],
    checklist: { ...Object.fromEntries(REVIEW_CHECKLIST.map(k => [k, true])), noLivingCreatures: false },
    reviewedBy: 'reviewer', reviewedAt: '2026-12-10' };
}, 'APPROVED with an unchecked item: noLivingCreatures');
// 3c. THE SIX NAMED VIOLATIONS (#228). The story asks for "regression fixtures for known violations: raven
// range, mesopredator territory, arctic fox den, owl woodland, fish riverbank, and earthworm soil". Each is a
// real key in the manifest, and each stands for a different way the canonical visual rule has been broken:
// a bird plainly in frame, a distant shape read as an animal, the occupant of a den that would be permitted
// empty, eyes in the dark, a fish (the rule names fish), and an invertebrate (the rule names insects).
//
// The rule was AMENDED on 2026-12-10: the owner may accept a glimpsed creature per image. These guards hold
// the amendment to its shape -- an acceptance is a PERSON's, recorded on the record. Each fixture gives the
// named image its violation with no human signature anywhere and proves the gate still refuses it, so the
// exception cannot widen into "creatures are fine now" one image at a time.
const named = (m, key) => {
  const b = m.backdrops.find(x => x.backdropKey === key);
  if (!b) throw new Error(`fixture needs the real record '${key}' and the manifest no longer has it`);
  return b;
};
const visibleCreatureOn = (m, key, what) => {
  const b = named(m, key);
  b.creatureFree = false;
  b.lifecycle = 'ACTIVE';
  b.review = { state: 'APPROVED',
    findings: [{ ...creature, notes: what, disposition: 'QUARANTINE', source: 'AUTOMATED_VISION' }],
    checklist: { ...Object.fromEntries(REVIEW_CHECKLIST.map(k => [k, true])), noLivingCreatures: false },
    reviewedBy: 'reviewer', reviewedAt: '2026-12-10' };
  return b;
};
// expect() takes a truthy mutator return as a REPLACEMENT DISK SET, so a mutator that hands back the record
// it changed gets it read as a list of filenames. Each guard below therefore discards the record.
expect('raven range: a bird in frame, nobody signed for it',
  m => { visibleCreatureOn(m, 'raven-scavenging-range', 'ravens on the wing over the carcass'); },
  'ACTIVE entry is not creatureFree');
expect('mesopredator territory: a distant shape read as an animal',
  m => { const b = visibleCreatureOn(m, 'woodland-mesopredator-territory', 'a shape in the treeline');
         b.review.findings[0].issue = 'AMBIGUOUS'; b.review.findings[0].disposition = 'HUMAN_APPROVAL'; },
  'ACTIVE entry is not creatureFree');
expect('arctic fox den: the den is permitted, its occupant is not',
  m => { visibleCreatureOn(m, 'arctic-fox-snowfield-den', 'the fox itself at the mouth of the den'); },
  'ACTIVE entry is not creatureFree');
expect('owl woodland: eyes in the dark, approved with the box unticked',
  m => { const b = named(m, 'nocturnal-owl-woodland');
         b.review = { state: 'APPROVED', findings: [],
           checklist: { ...Object.fromEntries(REVIEW_CHECKLIST.map(k => [k, true])), noLivingCreatures: false },
           reviewedBy: 'reviewer', reviewedAt: '2026-12-10' }; },
  'APPROVED with an unchecked item: noLivingCreatures');
expect('fish riverbank: a fish is wildlife, and the rule says so',
  m => { visibleCreatureOn(m, 'undercut-riverbank-catfish-eel', 'a catfish holding under the cut bank'); },
  'ACTIVE entry is not creatureFree');
expect('earthworm soil: an invertebrate is wildlife too',
  m => { visibleCreatureOn(m, 'earthworm-rich-forest-soil', 'worms worked up out of the leaf litter'); },
  'ACTIVE entry is not creatureFree');
// And the amendment's own limit, on one of the six: vision cannot sign for a person.
expect('arctic fox den: vision cannot sign the owner exception itself',
  m => { const b = visibleCreatureOn(m, 'arctic-fox-snowfield-den', 'the fox at the den mouth');
         b.review.findings[0] = { ...ownerAccepted, source: 'AUTOMATED_VISION' }; },
  'ACTIVE entry is not creatureFree');

expect('findings that are not a list', m => { firstShown(m).review.findings = null; }, 'review.findings must be a list');
expect('a finding with no notes', m => { firstShown(m).review.findings[0].notes = ''; }, 'finding has no notes');
expect('a finding with an invented issue', m => { firstShown(m).review.findings[0].issue = 'LOOKS_OFF'; }, 'invalid issue');
expect('a quarantined image kept in the legacy list', m => {
  const b = aQuarantinedRecord(m); LEGACY.add(b.backdropKey);
}, 'still in the legacy list');
LEGACY.clear(); for (const k of loadLegacyKeys()) LEGACY.add(k);
expect('a quarantined image claiming creature-free', m => { aQuarantinedRecord(m).creatureFree = true; }, 'yet claims creatureFree');
expect('resolution falling back onto a quarantined image', m => {
  const q = aQuarantinedRecord(m), b = firstShown(m); b.fallbackKey = q.backdropKey;
}, 'falls back to a QUARANTINED backdrop');

// 3c. the #235 context policy — an image nobody can explain, and two images claiming one place
const firstReachable = m => m.backdrops.find(b => b.contexts.length);
expect('an image reachable by nothing, explaining nothing', m => {
  const b = firstReachable(m); b.contexts = []; b.gate = null;
}, 'reachable by no context and says nothing about why');
expect('a gate with no reason', m => {
  const b = firstReachable(m); b.contexts = []; b.gate = { reason: '', activatedBy: '#155' };
}, 'gate gives no reason');
expect('a gate naming no issue', m => {
  const b = firstReachable(m); b.contexts = []; b.gate = { reason: 'nothing reaches it', activatedBy: 'one day' };
}, 'names no issue that would activate it');
expect('reachable and gated at once', m => {
  firstReachable(m).gate = { reason: 'nothing reaches it', activatedBy: '#155' };
}, 'both reachable and gated');
expect('a context the world never sends', m => {
  firstReachable(m).contexts = [{ candidate: 'whenever it feels right' }];
}, 'names something the world never sends');
expect('a context that is neither candidate nor setting', m => {
  firstReachable(m).contexts = [{ mood: 'bleak' }];
}, 'neither a candidate nor a setting');
expect('a setting that does not name two biomes', m => {
  firstReachable(m).contexts = [{ setting: 'edge-or-beside', biomes: ['WETLAND'] }];
}, 'must name exactly two base biomes');
expect('whenBiome that is not a biome', m => {
  firstReachable(m).contexts = [{ candidate: 'site.lake-margin', whenBiome: 'SOMEWHERE_NICE' }];
}, 'whenBiome is not a base biome');
expect('two images claiming the same place', m => {
  const [a, b] = m.backdrops.filter(x => x.contexts.some(c => c.candidate));
  b.contexts = [{ ...a.contexts.find(c => c.candidate) }];
}, 'answers to the same context as');

// A properly reviewed replacement is accepted: the contract admits good work, it does not only refuse.
{
  classes++;
  const m = clone();
  const b = approve(m.backdrops[15]); b.version = 2;
  b.provenance.supersedes = [{ version: 1, contentHash: 'b'.repeat(64), retiredAt: '2026-09-14' }];
  const mine = validateManifest(m, DISK, LEGACY).filter(e => e.includes(`[${b.backdropKey}]`));
  if (mine.length) { failed++; console.error(`✗ an approved, recorded replacement must pass, got:\n    ${mine.join('\n    ')}`); }
  else console.log('✓ approved replacement with history is accepted');
}

// 4. regenerating merges over history — it never overwrites a review or loses what an image replaced
{
  classes++;
  const prior = approve(clone().backdrops[20]);
  const same = { ...prior, review: undefined, lifecycle: 'PENDING_REVIEW', creatureFree: false,
    provenance: { ...prior.provenance, supersedes: [] } };
  const kept = mergeRecord(prior, same, '2026-09-14');
  const changed = mergeRecord(prior, { ...same, contentHash: 'c'.repeat(64), version: 2 }, '2026-09-14');
  const problems = [];
  if (kept.review.state !== 'APPROVED' || kept.lifecycle !== prior.lifecycle || kept.creatureFree !== true) problems.push('an unchanged image lost its review');
  if (changed.lifecycle !== 'PENDING_REVIEW' || changed.review.state !== 'PENDING' || changed.creatureFree !== false) problems.push('a replaced image kept the old review');
  if (!changed.provenance.supersedes.some(h => h.version === prior.version && h.contentHash === prior.contentHash)) problems.push('a replaced image forgot what it replaced');
  if (mergeRecord(undefined, same) !== same) problems.push('a brand-new image was not left pending');
  if (problems.length) { failed++; console.error(`✗ regeneration merge:\n    ${problems.join('\n    ')}`); }
  else console.log('✓ regeneration keeps reviews for unchanged images and records replacements');
}

// 3d. NOTHING IS ACTIVE ON TRUST ANY MORE (#228, 2026-12-11).
//
// The frozen legacy list was the one door into ACTIVE without a person signing: 132 images went through it
// before the #241 review contract existed. The owner reviewed and accepted them on 2026-12-11, so the list
// drained to empty and LEGACY became unreachable. That is worth asserting rather than assuming, because an
// empty list is exactly as easy to refill as it was to drain, and nothing else would notice.
{
  classes++;
  const problems = [];
  if (LEGACY.size !== 0) problems.push(`the frozen legacy list has ${LEGACY.size} key(s) again; nothing may be ACTIVE on trust`);
  const onTrust = manifest.backdrops.filter(b => b.review.state === 'LEGACY');
  if (onTrust.length) problems.push(`${onTrust.length} record(s) are LEGACY again, starting with ${onTrust[0].backdropKey}`);
  const unsigned = manifest.backdrops.filter(b => b.lifecycle === 'ACTIVE'
    && !(Array.isArray(b.review.findings) && b.review.findings.some(f => f.source === 'HUMAN')));
  if (unsigned.length) problems.push(`${unsigned.length} ACTIVE record(s) carry no finding a person signed, starting with ${unsigned[0].backdropKey}`);
  if (problems.length) { failed++; console.error(`\u2717 nothing may be ACTIVE on trust:\n    ${problems.join('\n    ')}`); }
  else console.log('\u2713 nothing is ACTIVE on trust: the legacy door is drained and shut');
}

if (failed) { console.error(`\n${failed} validation test(s) FAILED`); process.exit(1); }
console.log(`\nALL PASS — real manifest valid, ${classes} classes checked.`);
