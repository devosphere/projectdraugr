import { Fragment, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { latestOnly, sceneToFadeFrom } from './backdrops/latestScene';
import { loadScene } from './backdrops/backdropLoader';
import { CENTRED_POSITION } from './backdrops/cropFraming';
import { playerWords, setAsideLine, setAsideSteps } from './playerWords';
import { howItIsCarried, torsoRows } from './equipment';

const previewBody = [
  ['Health', 'Healthy'], ['Condition', 'Unsteady'], ['Hunger', 'Satisfied'], ['Thirst', 'Hydrated'],
  ['Energy', 'Rested'], ['Temperature', 'Comfortable'], ['Wetness', 'Damp'], ['Bladder', 'Comfortable'], ['Bowel', 'Comfortable'], ['Hygiene', 'Normal'],
];

type BodySnapshot = { health: string; condition: string; conditions?: string[]; hunger: string; thirst: string; energy: string; temperature: string; wetness: string; bladder: string; bowel: string; hygiene: string };
type ActionResult = { actionId: string; intent: string; outcome: string; durationMinutes: number; resolvedAt: string; perception: string; body: BodySnapshot | null; died?: boolean };
type LocationSnapshot = { biome: string; presentationKey: string };
type BackdropSnapshot = { key: string; candidates: string[]; fingerprint: string | null; biome?: string | null };
type EnvironmentSnapshot = { simulatedAt: string; weatherKind: string; ambientTemperatureC: number | null; windSpeedKph: number | null };
type ItemState = { carried: { id: string; displayName: string; itemKey: string; containerId: string | null }[]; equipped: { id: string; displayName: string; bodyPosition: string; layer: string }[]; load: { massGrams: number; bulkMl: number; heaviestObjectGrams: number; sustainedMassCapacityGrams: number; directBulkCapacityMl: number; maximumSingleLiftGrams: number }; containers: { id: string; displayName: string; maxMassGrams: number; maxVolumeMl: number; usedMassGrams: number; usedVolumeMl: number }[] };
type Panel = 'none' | 'chronicle' | 'equipment' | 'load' | 'storage' | 'crafting' | 'construction' | 'knowledge' | 'map' | 'literature';
type ReaderDocument = 'field-journal' | 'folded-letter';
type LiteratureDoc = { id: string; kind: string; title: string; revisionId: string | null; revisionNumber: number };
type LiteratureRevision = { id: string; kind: string; title: string; revisionId: string; revisionNumber: number; content: string; createdAt: string };
// `action` is this entry's own step words, `submission` the whole sentence it was cut from (#892), and
// `submittedAt` is shared by every step of one multi-step submission — the only thing that marks six
// resolved steps as the one procedure they were (#873).
type NarrationEntry = { id: string; text: string; occurredAt?: string; action?: string; submittedAt?: string; submission?: string | null; stepsSetAside?: string[] | null; setAsideBecause?: string | null; takenUpLater?: boolean };
type NarrationPage = { entries: { id: string; occurredAt: string; narration: string; actionText?: string; submittedAt?: string; submissionText?: string | null; stepsSetAside?: string[] | null; setAsideBecause?: string | null; takenUpLater?: boolean }[]; hasMore: boolean };
type Discovery = { key: string; name: string; kind: string; note: string };
type DiscoveryContext = { discoveries: Discovery[]; constructions: { id: string; displayName: string; projectKind: string; state: string; progressPercent: number }[] };

const olderNarrationPages = [[
  { id: 'arrival-2', text: 'The familiar world recedes. Sound thins, distance loses meaning, and weakness moves through you before the rain-cold air of another place takes hold.' },
  { id: 'arrival-1', text: 'Pain loosens its grip. Beneath an unfamiliar sky, the forest remains where it was.' },
]];


function toBodyRows(snapshot: BodySnapshot | null) {
  if (!snapshot) return [] as string[][];
  // EVERY COMPLAINT, NOT THE FIRST ONE (#958). Condition was a single summary whose precedence suppressed
  // the rest, so a Chronicle who was injured, bleeding and sick was shown one of the three. The backend now
  // sends the list; older payloads carry only the joined line, and that still reads.
  const complaints = snapshot.conditions && snapshot.conditions.length
    ? snapshot.conditions.join(' · ')
    : snapshot.condition;
  return [['Health', snapshot.health], ['Condition', complaints], ['Hunger', snapshot.hunger], ['Thirst', snapshot.thirst], ['Energy', snapshot.energy], ['Temperature', snapshot.temperature], ['Wetness', snapshot.wetness], ['Bladder', snapshot.bladder], ['Bowel', snapshot.bowel], ['Hygiene', snapshot.hygiene]];
}

function seasonAt(instant: string) {
  const month = new Date(instant).getUTCMonth();
  if (month <= 1 || month === 11) return 'Winter';
  if (month <= 4) return 'Spring';
  if (month <= 7) return 'Summer';
  return 'Autumn';
}

function EquipmentHierarchy({ prototype, equipped }: { prototype: boolean; equipped?: ItemState['equipped'] }) {
  const torso = torsoRows(equipped);
  const attached = (position: string, fallback = 'Empty') => prototype ? fallback : equipped?.filter(item => item.bodyPosition === position).map(item => item.displayName).join(', ') || 'Empty';
  const group = (title: string, entries: [string, string][]) => <section className="equipment-group" key={title}><h3>{title}</h3>{entries.map(([slot,value]) => <div className="equipment-slot" key={slot}><span>{slot}</span><strong>{value}</strong></div>)}</section>;
  return <div className="equipment-hierarchy">{[
    group('Head', [['Upper head', attached('HEAD')], ['Mid head', 'Empty'], ['Lower head', attached('FACE')]]),
    group('Neck & Shoulders', [['Neck', attached('NECK')], ['Left shoulder', attached('SHOULDER_LEFT')], ['Right shoulder', attached('SHOULDER_RIGHT')]]),
    group('Upper Body', [['Inner layer', prototype ? 'Linen shirt' : torso.inner], ['Body layer', prototype ? 'Empty' : torso.body], ['Outer layer', prototype ? 'Empty' : torso.outer], ['Protective layer', prototype ? 'Empty' : torso.protective], ['Back equipment', prototype ? 'Woven basket' : attached('BACK')]]),
    group('Arms', [
      ['Left arm · protection', attached('ARM_LEFT')],
      ['Left elbow · protection', attached('ELBOW_LEFT')],
      ['Left forearm · protection', attached('FOREARM_LEFT')],
      ['Right arm · protection', attached('ARM_RIGHT')],
      ['Right elbow · protection', attached('ELBOW_RIGHT')],
      ['Right forearm · protection', attached('FOREARM_RIGHT')]
    ]),
    group('Hands', [['Left hand', attached('HAND_LEFT')], ['Right hand', attached('HAND_RIGHT')]]),
    group('Fingers', [['Left thumb', 'Empty'], ['Left index', 'Empty'], ['Left middle', 'Empty'], ['Left ring', 'Empty'], ['Left little', 'Empty'], ['Right thumb', 'Empty'], ['Right index', 'Empty'], ['Right middle', 'Empty'], ['Right ring', 'Empty'], ['Right little', 'Empty']]),
    group('Waist', [['Waist', prototype ? 'Fiber cord' : attached('WAIST')]]),
    group('Lower Body', [['Under layer', 'Empty'], ['Outer layer', 'Empty'], ['Protective layer', 'Empty']]),
    group('Legs & Knees', [
      ['Legs', attached('LEGS')],
      ['Left leg · protection', attached('LEG_LEFT')],
      ['Left thigh · protection', attached('THIGH_LEFT')],
      ['Left knee · protection', attached('KNEE_LEFT')],
      ['Left shin · protection', attached('LOWER_LEG_LEFT')],
      ['Right leg · protection', attached('LEG_RIGHT')],
      ['Right thigh · protection', attached('THIGH_RIGHT')],
      ['Right knee · protection', attached('KNEE_RIGHT')],
      ['Right shin · protection', attached('LOWER_LEG_RIGHT')]
    ]),
    group('Feet', [
      ['Left foot · inner layer', 'Empty'],
      ['Left foot · outer layer', prototype ? 'Bare foot' : attached('FOOT_LEFT')],
      ['Right foot · inner layer', 'Empty'],
      ['Right foot · outer layer', prototype ? 'Bare foot' : attached('FOOT_RIGHT')]
    ])
  ]}</div>;
}

export function PlaythroughScreen({ apiUrl, onReturnToMainMenu }: { apiUrl?: string; onReturnToMainMenu: () => void }) {
  const prototypeMode = !apiUrl;
  const [action, setAction] = useState('');
  const [body, setBody] = useState(previewBody);
  // THE OPENING LINE CLAIMS NOTHING IT CANNOT KNOW (#885). It used to promise rainwater on the leaves and a
  // narrow stream to the right — prototype prose, written before there was a world to ask. Chronicle 16 opened
  // on a Temperate Forest tile at night in SNOW at -3°C, with no water source on the ground: the terrain
  // survey named none, `judge the water here` confirmed none, and `which way to water` found none on any
  // adjacent tile either. The first sentence of a life was false in three ways at once.
  //
  // Sensory and unfalsifiable now. The ground, the hour and the sky are the header's to report, from
  // /api/visual-context and /api/chronicles/active/environment, and they are authoritative; this line is only
  // the moment of arriving. The first real action's narration comes from the simulation like every other.
  const [narrations, setNarrations] = useState<NarrationEntry[]>([{ id: 'arrival-3', text: 'Your lungs fill with air that is not the air you remember. The ground takes your weight, and holds. Whatever this place is, you have never stood in it before.' }]);
  const [olderNarrationPage, setOlderNarrationPage] = useState(0);
  const [hasOlderNarrations, setHasOlderNarrations] = useState(prototypeMode);
  const [loadingOlderNarrations, setLoadingOlderNarrations] = useState(false);
  const [resolving, setResolving] = useState(false);
  const [showOverlay, setShowOverlay] = useState(false);
  const overlayTimer = useRef<number | null>(null);
  const [actionError, setActionError] = useState<string | null>(null);
  // #238: the scene comes from the manifest, loaded lazily. Until the first one has decoded there is no art, and the
  // screen shows its own dark ground rather than a wrong picture.
  // `terrain` is the authoritative ground; `label` names the SCENE standing on it (#878). They are different
  // questions and were answered by one string: the scene's own label was shown as the heading, so an open
  // grassland tile was headed "Forest" while look-around said "open grass runs to every horizon". The opening
  // value claims no terrain at all rather than guessing one — "Uncharted forest" was a guess, and it was the
  // guess the player saw on grassland.
  // `named` is whether the scene's label is a PLACE (#932). The registry root is a stand-in image, so its
  // label — "Forest" — is not a locality and is not shown as one.
  const [location, setLocation] = useState<{ art: string | null; label: string; terrain: string | null; named: boolean; focus: string }>(
    { art: null, label: 'Uncharted ground', terrain: null, named: false, focus: CENTRED_POSITION });
  // #239: the scene a new one fades in over. The new art has already decoded before setLocation (#237), so the
  // fade never starts on a blank frame; the old scene stays as the ground underneath until it is fully covered.
  // Someone who has asked for reduced motion gets the change at once, with no fade at all.
  const [fadingFrom, setFadingFrom] = useState<string | null>(null);
  const shownArt = useRef(location.art);
  // AND WHERE THE OUTGOING SCENE WAS ANCHORED (#239). During a fade two different images are on screen at
  // once — the old one as the ground, the new one fading in above it — and they need not share an anchor.
  // Carrying only the outgoing URL would paint the old picture at the NEW one's focal point for the length
  // of the fade, which reads as the scene lurching just before it is replaced.
  const shownFocus = useRef(location.focus);
  const [fadingFromFocus, setFadingFromFocus] = useState(CENTRED_POSITION);
  useEffect(() => {
    if (shownArt.current === location.art) return;
    const reduced = typeof window !== 'undefined' && typeof window.matchMedia === 'function'
      && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    // Nothing to fade from before the first scene: it simply appears.
    setFadingFrom(sceneToFadeFrom(shownArt.current, location.art, reduced));
    setFadingFromFocus(shownFocus.current);
    shownArt.current = location.art;
    shownFocus.current = location.focus;
  }, [location.art]);
  const [environment, setEnvironment] = useState({ time: 'Early morning', weather: 'Light rain', season: 'Early spring' });
  const [panel, setPanel] = useState<Panel>('none');
  const [menuOpen, setMenuOpen] = useState(false);
  const [bodyOpen, setBodyOpen] = useState(false);
  const [mapOverlay, setMapOverlay] = useState(false);
  const [readerDocument, setReaderDocument] = useState<ReaderDocument | null>(null);
  const [documents, setDocuments] = useState<LiteratureDoc[]>([]);
  const [openDoc, setOpenDoc] = useState<LiteratureRevision | null>(null);
  const [items, setItems] = useState<ItemState | null>(null);
  const [discoveries, setDiscoveries] = useState<DiscoveryContext | null>(null);
  const [deathNarration, setDeathNarration] = useState<string | null>(null);
  const actionField = useRef<HTMLTextAreaElement>(null);
  const narrationTimeline = useRef<HTMLDivElement>(null);
  // When true, the timeline snaps to the newest line after its content changes.
  // Appending a resolved action sets it; loading older entries clears it so the
  // reader's scroll position is preserved instead of yanked to the bottom (#15).
  const pinToBottom = useRef(true);
  // #237: the location and environment are asked for again after every action, and replies can land out of order.
  // Each request takes a ticket and only the newest reply applies. Recreated on mount so StrictMode's rehearsal
  // unmount cannot retire the counters the real mount goes on to use.
  const locationTickets = useRef(latestOnly());
  const environmentTickets = useRef(latestOnly());
  useEffect(() => {
    const place = latestOnly(), weather = latestOnly();
    locationTickets.current = place; environmentTickets.current = weather;
    return () => { place.retire(); weather.retire(); };
  }, []);

  /**
   * #238: what the backend says this place is, as a degrading chain of candidates (#225/#236), and the first of them
   * the registry can actually show. The browser only reads what it was sent — it never works out a place for itself.
   * A backend without the backdrop endpoint still answers from the location's presentation key.
   */
  /** "TEMPERATE_FOREST" as a person reads it. The world's own word for the ground, never the picture's. */
  function groundNamed(biome: string | null | undefined): string | null {
    if (!biome) return null;
    return biome.toLowerCase().replace(/_/g, ' ').replace(/(^|\s)\w/g, letter => letter.toUpperCase());
  }

  async function candidatesHere(): Promise<{ candidates: string[]; terrain: string | null }> {
    if (!apiUrl) return { candidates: ['world.default'], terrain: null };
    try {
      const backdrop = await fetch(`${apiUrl}/api/visual-context/v1/backdrop`);
      if (backdrop.ok) {
        const snapshot = await backdrop.json() as BackdropSnapshot;
        if (snapshot?.candidates?.length)
          return { candidates: [...snapshot.candidates, 'world.default'], terrain: groundNamed(snapshot.biome) };
      }
    } catch { /* fall through to the location endpoint */ }
    const located = await fetch(`${apiUrl}/api/chronicles/active/location`);
    const snapshot = located.ok ? await located.json() as LocationSnapshot | null : null;
    return snapshot
      ? { candidates: [snapshot.presentationKey, snapshot.biome, 'world.default'], terrain: groundNamed(snapshot.biome) }
      : { candidates: ['world.default'], terrain: null };
  }

  function refreshLocation() {
    const tickets = locationTickets.current, ticket = tickets.next();
    candidatesHere().then(async ({ candidates, terrain }) => {
      if (!tickets.current(ticket)) return;
      // The last valid scene stays up until the new one has decoded; one that will not load is skipped for the next.
      const scene = await loadScene(candidates);
      if (!tickets.current(ticket)) return;
      // The GROUND is taken whether or not a scene could be shown. A backdrop that fails to load must never
      // leave the heading describing the last place the Chronicle stood — that is how "Forest" survived a walk
      // onto open grassland and back.
      if (scene) setLocation({ art: scene.art, label: scene.label, terrain, named: scene.namesTheGround,
                               focus: scene.focus });
      else setLocation(previous => ({ ...previous, terrain }));
    }).catch(() => undefined);
  }

  function refreshEnvironment() {
    if (!apiUrl) return;
    const tickets = environmentTickets.current, ticket = tickets.next();
    fetch(`${apiUrl}/api/chronicles/active/environment`).then(response => response.ok ? response.json() : null).then((snapshot: EnvironmentSnapshot | null) => {
      if (!snapshot || !tickets.current(ticket)) return;
      const hour = new Date(snapshot.simulatedAt).getUTCHours();
      setEnvironment({ time: hour < 6 ? 'Before dawn' : hour < 12 ? 'Morning' : hour < 18 ? 'Afternoon' : 'Night', weather: snapshot.weatherKind.toLowerCase().replace(/^./, letter => letter.toUpperCase()), season: `${seasonAt(snapshot.simulatedAt)} · ${Math.round(snapshot.ambientTemperatureC ?? 18)}°C · ${snapshot.windSpeedKph ?? 0} kph wind` });
    }).catch(() => undefined);
  }

  useEffect(() => {
    if (!apiUrl) return;
    fetch(`${apiUrl}/api/chronicles/active/body`).then(response => response.ok ? response.json() : null).then((snapshot: BodySnapshot | null) => {
      if (snapshot) setBody(toBodyRows(snapshot));
    }).catch(() => undefined);
  }, [apiUrl]);

  useEffect(() => { refreshEnvironment(); }, [apiUrl]);

  useEffect(() => {
    if (!apiUrl) return;
    fetch(`${apiUrl}/api/chronicles/active/discoveries`).then(response => response.ok ? response.json() : null).then((context: DiscoveryContext | null) => setDiscoveries(context)).catch(() => undefined);
  }, [apiUrl]);

  useEffect(() => {
    if (!apiUrl) return;
    fetch(`${apiUrl}/api/actions/history?limit=20`).then(response => response.ok ? response.json() : null).then((page: NarrationPage | null) => {
      if (!page) return;
      // A newly awakened Chronicle has no action history yet. Keep the
      // arrival perception visible instead of replacing it with an empty list.
      if (page.entries.length > 0) {
        setNarrations(page.entries.reverse().map(entry => ({ id: entry.id, occurredAt: entry.occurredAt, text: entry.narration, action: entry.actionText, submittedAt: entry.submittedAt, submission: entry.submissionText, stepsSetAside: entry.stepsSetAside, setAsideBecause: entry.setAsideBecause, takenUpLater: entry.takenUpLater })));
      }
      setHasOlderNarrations(page.hasMore);
    }).catch(() => undefined);
  }, [apiUrl]);

  useEffect(() => {
    if (!apiUrl) return;
    fetch(`${apiUrl}/api/items/state`).then(response => response.ok ? response.json() : null).then((snapshot: ItemState | null) => setItems(snapshot)).catch(() => setItems(null));
  }, [apiUrl]);

  useEffect(() => {
    if (!apiUrl) return;
    fetch(`${apiUrl}/api/literature`).then(response => response.ok ? response.json() : null).then((docs: LiteratureDoc[] | null) => setDocuments(docs ?? [])).catch(() => undefined);
  }, [apiUrl]);

  async function openDocument(id: string) {
    if (!apiUrl) return;
    try {
      const response = await fetch(`${apiUrl}/api/literature/${id}`);
      const revision = response.ok ? await response.json() as LiteratureRevision : null;
      if (revision) setOpenDoc(revision);
    } catch { /* a document briefly out of reach simply does not open */ }
  }

  useEffect(() => {
    const key = (event: KeyboardEvent) => { if (event.target instanceof HTMLTextAreaElement) return; const next: Record<string, Panel> = { c: 'chronicle', e: 'equipment', i: 'storage', k: 'knowledge', m: 'map' }; if (next[event.key.toLowerCase()]) setPanel(next[event.key.toLowerCase()]); };
    window.addEventListener('keydown', key); return () => window.removeEventListener('keydown', key);
  }, []);

  useEffect(() => { refreshLocation(); }, [apiUrl]);

  useEffect(() => {
    const field = actionField.current;
    if (!field) return;
    field.style.height = 'auto';
    field.style.height = `${Math.min(field.scrollHeight, 102)}px`;
  }, [action]);

  // Keep the newest narration line in view whenever the timeline grows from an
  // action (#15). Runs after layout so there is no visible jump, and defers to
  // loadOlderNarrations — which clears the flag and restores its own position —
  // when the growth came from prepending earlier moments.
  useLayoutEffect(() => {
    if (!pinToBottom.current) return;
    const timeline = narrationTimeline.current;
    if (timeline) timeline.scrollTop = timeline.scrollHeight;
  }, [narrations]);

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    const text = action.trim();
    if (!text || resolving) return;
    if (!apiUrl) { setActionError('The local simulation service is unavailable.'); return; }
    setResolving(true);
    // Proportional loading: raise the full overlay only if the action is actually slow — the AI
    // pipeline convening. Fast deterministic actions (the ~99% common case) resolve before this
    // fires, so the screen never flashes for ordinary play.
    if (overlayTimer.current) window.clearTimeout(overlayTimer.current);
    overlayTimer.current = window.setTimeout(() => setShowOverlay(true), 450);
    setActionError(null);
    // A per-submission key so a duplicated delivery of this exact request resolves
    // once on the backend rather than advancing the world twice.
    const idempotencyKey = crypto.randomUUID();
    try {
      const response = await fetch(`${apiUrl}/api/actions`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ text, idempotencyKey }) });
      const result = await response.json().catch(() => null) as ActionResult | { message?: string } | null;
      if (!response.ok || !result || !('perception' in result)) throw new Error(result && 'message' in result && result.message ? result.message : 'The simulation could not resolve that action.');
      pinToBottom.current = true;
      // The screen already knows what was typed — it typed it — so the command appears with its answer at
      // once, without waiting for the ledger to be read back.
      setNarrations(entries => [...entries, { id: result.actionId, occurredAt: result.resolvedAt, text: result.perception, action: text }]);
      if (result.body) setBody(toBodyRows(result.body));
      // The chronicle died this action: close the composer with a witnessed ending and
      // send the player back to the shore. Permanent death is the heart of the game.
      if (result.died) { setDeathNarration(result.perception); return; }
      refreshLocation();
      fetch(`${apiUrl}/api/chronicles/active/discoveries`).then(response => response.ok ? response.json() : null).then((context: DiscoveryContext | null) => setDiscoveries(context)).catch(() => undefined);
      fetch(`${apiUrl}/api/items/state`).then(response => response.ok ? response.json() : null).then((snapshot: ItemState | null) => setItems(snapshot)).catch(() => setItems(null));
      fetch(`${apiUrl}/api/literature`).then(response => response.ok ? response.json() : null).then((docs: LiteratureDoc[] | null) => setDocuments(docs ?? [])).catch(() => undefined);
      refreshEnvironment();
      setAction('');
    } catch (error) {
      setActionError(error instanceof Error ? error.message : 'The simulation could not resolve that action.');
    } finally {
      if (overlayTimer.current) { window.clearTimeout(overlayTimer.current); overlayTimer.current = null; }
      setShowOverlay(false);
      setResolving(false);
      // Focus after the field re-enables on the next frame — focusing a still-disabled
      // textarea silently fails and the cursor is lost (issue #6).
      requestAnimationFrame(() => actionField.current?.focus());
    }
  }

  async function loadOlderNarrations() {
    if (loadingOlderNarrations || !hasOlderNarrations) return;
    // Prepending earlier moments must not snap the view to the newest line (#15).
    pinToBottom.current = false;
    const timeline = narrationTimeline.current;
    const previousHeight = timeline?.scrollHeight ?? 0;
    if (prototypeMode) {
      if (olderNarrationPage >= olderNarrationPages.length) { setHasOlderNarrations(false); return; }
      setNarrations(entries => [...olderNarrationPages[olderNarrationPage], ...entries]);
      const next = olderNarrationPage + 1;
      setOlderNarrationPage(next);
      setHasOlderNarrations(next < olderNarrationPages.length);
      requestAnimationFrame(() => { if (timeline) timeline.scrollTop = timeline.scrollHeight - previousHeight; });
      return;
    }
    const oldest = narrations[0];
    if (!apiUrl || !oldest?.occurredAt) return;
    setLoadingOlderNarrations(true);
    try {
      const params = new URLSearchParams({ before: oldest.occurredAt, beforeId: oldest.id, limit: '20' });
      const response = await fetch(`${apiUrl}/api/actions/history?${params}`);
      const page = response.ok ? await response.json() as NarrationPage : null;
      if (!page) return;
      setNarrations(entries => [...page.entries.reverse().map(entry => ({ id: entry.id, occurredAt: entry.occurredAt, text: entry.narration, action: entry.actionText, submittedAt: entry.submittedAt, submission: entry.submissionText, stepsSetAside: entry.stepsSetAside, setAsideBecause: entry.setAsideBecause, takenUpLater: entry.takenUpLater })), ...entries]);
      setHasOlderNarrations(page.hasMore);
      requestAnimationFrame(() => { if (timeline) timeline.scrollTop = timeline.scrollHeight - previousHeight; });
    } finally { setLoadingOlderNarrations(false); }
  }

  function exportChronicle() {
    // No backend in prototype mode — flatten every page and fall back to the
    // browser's print-to-PDF over the print stylesheet.
    if (prototypeMode) {
      if (olderNarrationPage < olderNarrationPages.length) {
        setNarrations(entries => [...olderNarrationPages.slice(olderNarrationPage).flat(), ...entries]);
        setOlderNarrationPage(olderNarrationPages.length);
      }
      requestAnimationFrame(() => window.print());
      return;
    }
    // Real mode: the server renders the chronicle's ENTIRE narration to a PDF —
    // not just the pages currently held in memory — and streams it back.
    void downloadChroniclePdf(`${apiUrl}/api/chronicles/active/narration.pdf`, 'chronicle.pdf');
  }

  async function downloadChroniclePdf(url: string, filename: string) {
    try {
      const response = await fetch(url);
      if (!response.ok) throw new Error();
      const blob = await response.blob();
      const objectUrl = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = objectUrl;
      link.download = filename;
      document.body.appendChild(link);
      link.click();
      link.remove();
      setTimeout(() => URL.revokeObjectURL(objectUrl), 1000);
    } catch {
      setActionError('The chronicle could not be exported.');
    }
  }

  const menuItems = (prototypeMode ? [['chronicle','Chronicle'],['equipment','Equipment'],['load','Load'],['storage','Storage'],['crafting','Crafting'],['construction','Construction'],['knowledge','Knowledge'],['map','Chronicle Map'],['literature','Literature']] : [['chronicle','Chronicle'],['equipment','Equipment'],['load','Load'],...(items?.containers.length ? [['storage','Storage']] : []),...(discoveries?.discoveries.some(item => item.key === 'WOVEN_BASKET') ? [['crafting','Crafting']] : []),...(discoveries?.constructions.length ? [['construction','Construction']] : []),...(discoveries?.discoveries.length ? [['knowledge','Knowledge']] : [])]) as [Panel,string][];

  const groundArt = fadingFrom ?? location.art;
  // #239: each layer is anchored to ITS OWN image. While a fade runs the ground is the outgoing scene and
  // the layer above is the incoming one, so they take different focal points; once it ends they are the same.
  const groundFocus = fadingFrom ? fadingFromFocus : location.focus;
  return <main className="playthrough" style={groundArt ? { backgroundImage: `url(${groundArt})`, backgroundPosition: groundFocus } : undefined}>
    {fadingFrom && <div key={location.art} className="scene-fade" aria-hidden="true" style={{ backgroundImage: `url(${location.art})`, backgroundPosition: location.focus }} onAnimationEnd={() => setFadingFrom(null)} />}
    <div className="playthrough-vignette" />
    {/* #239: what a sighted player reads off the picture, said for a screen reader. Built only from the general
        place label, the time and the weather — never a site the Chronicle has not been told about. */}
    <p className="sr-only" aria-live="polite">{`Your surroundings: ${location.terrain ?? location.label}${location.named && location.terrain && location.label !== location.terrain ? `, ${location.label}` : ''}, ${environment.time.toLowerCase()}, ${environment.weather.toLowerCase()}.`}</p>
    {showOverlay && (
      <div className="resolving-overlay" role="status" aria-live="polite" aria-label="The world is resolving your action">
        <div className="resolving-hourglass" aria-hidden="true">⏳</div>
      </div>
    )}
    <header className="world-header">
      <div><p className="eyebrow">{location.terrain ?? location.label}</p><strong>{environment.time}</strong>
        {location.named && location.terrain && location.label && location.label !== location.terrain
          && <p className="locality">{location.label}</p>}</div>
      <div className="world-signs" aria-label="Environmental conditions"><span title="Daylight">{environment.time}</span><span title="Weather">{environment.weather}</span><span title="Environment">{environment.season}</span></div>
      <div className="header-controls"><button className="quiet-body" aria-label="Open body awareness" aria-expanded={bodyOpen} onClick={() => { setBodyOpen(!bodyOpen); setMenuOpen(false); setPanel('none'); }}>🧍</button><button className="quiet-menu" aria-label="Open menus" aria-expanded={menuOpen} onClick={() => { setMenuOpen(!menuOpen); setBodyOpen(false); setPanel('none'); }}>☰</button></div>
    </header>
    <aside className={`body-hud${bodyOpen ? ' is-open' : ''}`} aria-label="Body awareness">
      <p className="eyebrow">Body</p>
      {body.map(([label, value]) => <div key={label}><span>{label}</span><strong>{value}</strong></div>)}
    </aside>
    {menuOpen && <aside className="expanded-menu" aria-label="Chronicle menu">
      {panel === 'none' ? <nav>{menuItems.map(([id,label]) => <button key={id} onClick={() => setPanel(id)}>{label}</button>)}<button className="export-chronicle" onClick={exportChronicle}>Export Chronicle</button><button className="return-main" onClick={onReturnToMainMenu}>Return to Main Menu</button></nav> : <>
      <header><button aria-label="Back to menu" onClick={() => setPanel('none')}>←</button></header>
      <section className="menu-detail">
        {panel==='equipment' && <><h2>Equipment</h2><EquipmentHierarchy prototype={prototypeMode} equipped={items?.equipped} /></>}
        {panel==='load' && <><h2>Load</h2>{prototypeMode ? <><div className="record"><strong>Carried load</strong><span>6.3 kg / 25 kg sustained carry</span><span>4.8 L / 18 L direct bulk</span><span>Heaviest object · 1.2 kg / 40 kg lift</span></div><div className="record"><strong>Woven basket</strong><span>0.9 kg empty + 4.2 kg contents</span><span>Contains · plant fiber bundles, field stones</span></div></> : items?.load && <><div className="record"><strong>Carried load</strong><span>{(items.load.massGrams / 1000).toFixed(1)} kg / {(items.load.sustainedMassCapacityGrams / 1000).toFixed(1)} kg sustained carry</span><span>{(items.load.bulkMl / 1000).toFixed(1)} L / {(items.load.directBulkCapacityMl / 1000).toFixed(1)} L direct bulk</span><span>Heaviest object · {(items.load.heaviestObjectGrams / 1000).toFixed(1)} kg / {(items.load.maximumSingleLiftGrams / 1000).toFixed(1)} kg lift</span></div>{items.carried.map(item => <div className="record" key={item.id}><strong>{item.displayName}</strong><span>{howItIsCarried(item, items.equipped)}</span></div>)}</>}</>}
        {panel==='storage' && <><h2>Storage</h2>{prototypeMode ? <div className="record"><strong>Woven basket</strong><span>5.4 kg / 12 kg internal mass</span><span>4.2 L / 18 L internal volume</span><span>Contents · plant fiber bundles, field stones, clay lump</span></div> : items?.containers.map(container => <div className="record" key={container.id}><strong>{container.displayName}</strong><span>{(container.usedMassGrams / 1000).toFixed(1)} kg / {(container.maxMassGrams / 1000).toFixed(1)} kg internal mass</span><span>{(container.usedVolumeMl / 1000).toFixed(1)} L / {(container.maxVolumeMl / 1000).toFixed(1)} L internal volume</span></div>)}</>}
        {panel==='chronicle' && <><h2>Chronicle</h2><p>Arrival · first day</p><p>Current place · uncharted forest</p><p>Every life leaves a mark.</p></>}
        {panel==='crafting' && <><h2>Crafting</h2>{prototypeMode ? <><div className="record"><strong>Woven basket</strong><span>Known through practice</span><span>Current materials · plant fiber bundles</span></div><div className="record"><strong>Primitive fire</strong><span>Established method</span></div></> : discoveries?.discoveries.filter(item => item.key==='WOVEN_BASKET').map(item => <div className="record" key={item.key}><strong>{item.name}</strong><span>Known through practice</span></div>)}<p className="perception-note">Reference only. Declare all attempts in the Action Composer.</p></>}
        {panel==='construction' && <><h2>Construction</h2>{prototypeMode ? <div className="record"><strong>Stone fire pit</strong><span>Understood</span><span>Current ground · forest clearing</span></div> : discoveries?.constructions.map(project => <div className="record" key={project.id}><strong>{project.displayName}</strong><span>{project.state.toLowerCase()} · {project.progressPercent}% complete</span></div>)}<p className="perception-note">Reference only. Declare all attempts in the Action Composer.</p></>}
        {panel==='knowledge' && <><h2>Knowledge</h2>{prototypeMode ? <><div className="record"><strong>Plant fiber</strong><span>Workable material</span></div><div className="record"><strong>Fire tending</strong><span>Observed</span></div><div className="record"><strong>Forest water</strong><span>Unverified</span></div></> : discoveries?.discoveries.map(item => <div className="record" key={item.key}><strong>{item.name}</strong><span>{item.note}</span></div>)}</>}
        {panel==='map' && <><h2>Chronicle Map</h2>{prototypeMode ? <button className="map-list-entry" onClick={() => setMapOverlay(true)}>Hand-drawn forest sketch <span>carried in woven basket</span></button> : <>{documents.filter(doc => doc.kind === 'MAP').map(doc => <button className="map-list-entry" key={doc.id} onClick={() => openDocument(doc.id)}><strong>{doc.title}</strong><span>Revision {doc.revisionNumber}</span></button>)}{documents.filter(doc => doc.kind === 'MAP').length === 0 && <p className="perception-note">No maps are within reach.</p>}</>}<p className="perception-note">Only physical maps within reach are shown.</p></>}
        {panel==='literature' && <><h2>Literature</h2>{prototypeMode ? <><button className="map-list-entry" onClick={() => setReaderDocument('field-journal')}><strong>Weather-worn field journal</strong><span>Carried in woven basket · Revision 3</span></button><button className="map-list-entry" onClick={() => setReaderDocument('folded-letter')}><strong>Folded letter</strong><span>Carried in woven basket · Revision 1</span></button></> : <>{documents.filter(doc => doc.kind !== 'MAP').map(doc => <button className="map-list-entry" key={doc.id} onClick={() => openDocument(doc.id)}><strong>{doc.title}</strong><span>Revision {doc.revisionNumber}</span></button>)}{documents.filter(doc => doc.kind !== 'MAP').length === 0 && <p className="perception-note">No readable records are within reach.</p>}</>}<p className="perception-note">Only readable objects within reach are shown. Maps remain in Chronicle Map.</p></>}
      </section>
      </>}</aside>}
    {mapOverlay && <div className="map-overlay" role="dialog" aria-modal="true" aria-label="Hand-drawn forest sketch"><button aria-label="Close map" onClick={() => setMapOverlay(false)}>×</button><section><p className="eyebrow">Hand-drawn forest sketch</p><h2>Uncharted Forest</h2><div className="map-sketch"><span>Stream</span><span>Fallen cedar</span><span>Clay bank</span><i /></div><p>Weather-worn charcoal and bark marks. The far edges remain blank.</p></section></div>}
    {readerDocument && <div className="reader-overlay" role="dialog" aria-modal="true" aria-label="Read literature"><button aria-label="Close reader" onClick={() => setReaderDocument(null)}>×</button><article>{readerDocument === 'field-journal' ? <><p className="eyebrow">Weather-worn field journal</p><p className="reader-revision">Revision 3 · copied by hand</p><h2>Near the cedar</h2><div className="reader-page"><p>The stream turns shallow beside the fallen cedar. Clay clings beneath the roots after rain.</p><p>Something broad moved in the fern beds before dawn. It left the stems bent low, then the forest settled again.</p><p className="reader-mark">The next pages are blank.</p></div></> : <><p className="eyebrow">Folded letter</p><p className="reader-revision">Revision 1 · ink faded by damp</p><h2>Untitled</h2><div className="reader-page"><p>If this reaches you, keep it dry. The trail does not stay where it was drawn.</p><p className="reader-mark">No signature remains.</p></div></>}<p className="reader-note">Inspection only. Any writing, copying, or revision must be declared through the Action Composer.</p></article></div>}
    {openDoc && <div className="reader-overlay" role="dialog" aria-modal="true" aria-label={openDoc.kind === 'MAP' ? 'Read map' : 'Read record'}><button aria-label="Close" onClick={() => setOpenDoc(null)}>×</button><article><p className="eyebrow">{openDoc.kind === 'MAP' ? 'Hand-drawn map' : 'Written record'}</p><p className="reader-revision">Revision {openDoc.revisionNumber}</p><h2>{openDoc.title}</h2>{openDoc.kind === 'MAP' ? <pre className="doc-body">{openDoc.content}</pre> : <div className="reader-page reader-prose">{openDoc.content}</div>}<p className="reader-note">Inspection only. Any writing, copying, or revision must be declared through the Action Composer.</p></article></div>}
    <div className="playthrough-bottom">
      <section className="perception" aria-label="Narrative history">
        <p className="eyebrow">Awakening</p>
        <div className="narration-timeline" ref={narrationTimeline} onScroll={event => { if (event.currentTarget.scrollTop < 12) loadOlderNarrations(); }}>
          {hasOlderNarrations && <p className="narration-loading">{loadingOlderNarrations ? 'Earlier memories surface…' : 'Scroll upward for earlier moments.'}</p>}
          {narrations.map((entry, index) => {
            // A multi-step procedure resolves to several entries sharing one submission. The SENTENCE stands
            // at the head of the group and each step keeps its own line beneath it, because that is the order
            // the Chronicle did them in; the continuation steps say so in a word, so the player can see they
            // came from one piece of writing rather than four separate commands (#873, #892).
            const continues = Boolean(entry.submittedAt) && entry.submittedAt === narrations[index - 1]?.submittedAt;
            const said = playerWords(entry, continues);
            // AND THE STEPS THE CHRONICLE NEVER GOT TO (#873). Beneath the step the plan stopped on, so the
            // player can see that a six-step procedure did four — which, before this, nothing on screen said.
            const untriedHeading = setAsideLine(entry);
            const untried = setAsideSteps(entry);
            return (
              <Fragment key={entry.id}>
                {said && <p className={continues ? 'player-action continues' : 'player-action'}>{said}</p>}
                <p>{entry.text}</p>
                {untriedHeading && (
                  <div className="steps-untried">
                    <p className="steps-untried-why">{untriedHeading}</p>
                    <ul>{untried.map((step, s) => <li key={s}>{step}</li>)}</ul>
                  </div>
                )}
              </Fragment>
            );
          })}
        </div>
      </section>
      <form className="action-composer" onSubmit={submit}>
        <label htmlFor="action">What do you do?</label>
        <div><span aria-hidden="true">&gt;</span><textarea ref={actionField} id="action" value={action} maxLength={2500} rows={1} readOnly={resolving} onChange={event => setAction(event.target.value)} onKeyDown={event => { if (event.key === 'Enter' && !event.shiftKey) { event.preventDefault(); if (!resolving) event.currentTarget.form?.requestSubmit(); } }} placeholder="Describe an action..." autoComplete="off" /><button aria-label="Submit action" type="submit" disabled={resolving}>{resolving ? '⌛' : 'Submit'}</button></div>
        <p className="action-count">{action.length}/2500 · Shift + Enter for a new line</p>
        {actionError && <p className="action-error" role="status">{actionError}</p>}
      </form>
    </div>
    {deathNarration && <div className="death-backdrop" role="presentation">
      <section className="death-dialog" role="dialog" aria-modal="true" aria-label="The chronicle has died">
        <p className="dialog-kicker">The chronicle has died</p>
        <p className="death-copy">{deathNarration}</p>
        <p className="death-copy final">The world keeps their mark. Another soul may yet cross over.</p>
        <button className="dialog-close" onClick={() => { setDeathNarration(null); onReturnToMainMenu(); }}>OK</button>
      </section>
    </div>}
  </main>;
}
