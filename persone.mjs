/**
 * Attori e troupe dei film in sala, con le altre opere di ognuno. Tutto da TMDB (serve TMDB_API_KEY).
 *
 * Nella scheda del film restano nomi e ruoli; la filmografia sta in docs/persone/<id>.json,
 * un file a persona, che l'app scarica solo quando si tocca il nome. Si rifà ogni 30 giorni.
 */

import { mkdir, readdir, readFile, rm, writeFile } from 'node:fs/promises';
import { join } from 'node:path';

const TMDB = 'https://api.themoviedb.org/3';
const FOTO = 'https://image.tmdb.org/t/p';
const GIORNI = 30;
const MAX_RINFRESCHI = 120; // le persone nuove si scaricano sempre, le vecchie un po' per giro
const MAX_ATTORI = 12;
const MAX_OPERE = 100;

const giorniDa = (iso) => (Date.now() - Date.parse(iso)) / 86400000;

/** I reparti mostrati nella scheda del film, in quest'ordine. */
const TROUPE = [
  ['Regia', ['Director']],
  ['Sceneggiatura', ['Screenplay', 'Writer', 'Co-Writer']],
  ['Soggetto', ['Story', 'Novel', 'Book', 'Characters', 'Comic Book', 'Graphic Novel', 'Theatre Play', 'Short Story', 'Original Story']],
  ['Fotografia', ['Director of Photography']],
  ['Musiche', ['Original Music Composer', 'Music']],
  ['Montaggio', ['Editor', 'Co-Editor']],
  ['Scenografia', ['Production Design']],
  ['Costumi', ['Costume Design', 'Costume Designer']],
  ['Effetti visivi', ['Visual Effects Supervisor']],
  ['Suono', ['Sound Designer', 'Supervising Sound Editor']],
  ['Produzione', ['Producer']],
];

/** Tutti gli altri mestieri che possono comparire in una filmografia. */
const MESTIERI = {
  ...Object.fromEntries(TROUPE.flatMap(([nome, lavori]) => lavori.map((l) => [l, nome]))),
  'Co-Director': 'Regia',
  'Executive Producer': 'Produzione esecutiva',
  'Co-Executive Producer': 'Produzione esecutiva',
  'Co-Producer': 'Coproduzione',
  'Associate Producer': 'Produzione associata',
  'Line Producer': 'Produzione',
  Creator: 'Ideazione',
  Teleplay: 'Sceneggiatura',
  Dialogue: 'Dialoghi',
  Adaptation: 'Adattamento',
  'Script Consultant': 'Consulenza alla sceneggiatura',
  'Script Supervisor': 'Segreteria di edizione',
  'First Assistant Director': 'Aiuto regia',
  'Second Assistant Director': 'Aiuto regia',
  'Assistant Director': 'Aiuto regia',
  'Second Unit Director': 'Regia della seconda unità',
  'Second Unit Director of Photography': 'Fotografia della seconda unità',
  'Additional Photography': 'Fotografia aggiuntiva',
  'Camera Operator': 'Operatore di ripresa',
  Cinematography: 'Fotografia',
  'Additional Music': 'Musiche aggiuntive',
  'Main Title Theme Composer': 'Tema musicale',
  Songs: 'Canzoni',
  Conductor: 'Direzione d’orchestra',
  Orchestrator: 'Orchestrazione',
  'Music Producer': 'Produzione musicale',
  'Music Supervisor': 'Supervisione musicale',
  'Additional Editing': 'Montaggio aggiuntivo',
  'Additional Editor': 'Montaggio aggiuntivo',
  'Assistant Editor': 'Assistente al montaggio',
  'Supervising Editor': 'Supervisione al montaggio',
  'Art Direction': 'Direzione artistica',
  'Supervising Art Director': 'Direzione artistica',
  'Assistant Art Director': 'Direzione artistica',
  'Set Decoration': 'Arredamento',
  'Visual Effects': 'Effetti visivi',
  'Visual Effects Producer': 'Effetti visivi',
  'Special Effects Supervisor': 'Effetti speciali',
  'Sound Editor': 'Montaggio del suono',
  'Sound Re-Recording Mixer': 'Missaggio del suono',
  'Makeup Artist': 'Trucco',
  Hairstylist: 'Acconciature',
  Stunts: 'Controfigura',
  'Stunt Coordinator': 'Coordinamento degli stunt',
  Choreographer: 'Coreografie',
  Casting: 'Casting',
  Animation: 'Animazione',
  'Storyboard Artist': 'Storyboard',
  Thanks: null,
  'Special Thanks': null,
  'In Memory Of': null,
};

const REPARTI = {
  Directing: 'Regia (reparto)',
  Writing: 'Scrittura',
  Production: 'Produzione',
  Camera: 'Fotografia (reparto)',
  Editing: 'Montaggio (reparto)',
  Sound: 'Suono',
  Art: 'Scenografia (reparto)',
  'Costume & Make-Up': 'Costumi e trucco',
  'Visual Effects': 'Effetti visivi',
  Lighting: 'Luci',
  Crew: 'Troupe',
};

const mestiere = (c) => (c.job in MESTIERI ? MESTIERI[c.job] : REPARTI[c.department] || null);

/** Il personaggio, senza le note inglesi di TMDB. */
const personaggio = (t) =>
  (t || '').replace(/\s*\((uncredited|archive footage|archive sound|credit only)\)/gi, '').replace(/\(voice\)/gi, '(voce)').replace(/\s+/g, ' ').trim() || null;
const seStesso = (t) => /\b(self|himself|herself|themselves)\b/i.test(t || '');

/** Attori e troupe per la scheda del film. */
export function leggiPersone(credits) {
  const cast = [];
  for (const p of [...(credits?.cast || [])].sort((a, b) => (a.order ?? 999) - (b.order ?? 999))) {
    if (cast.length === MAX_ATTORI) break;
    if (!p.id || !p.name || cast.some((c) => c.id === p.id)) continue;
    cast.push({ id: p.id, name: p.name, role: personaggio(p.character), photo: p.profile_path ? `${FOTO}/w185${p.profile_path}` : null });
  }
  const crew = TROUPE.map(([job, lavori]) => {
    const people = [];
    for (const lavoro of lavori)
      for (const p of credits?.crew || []) {
        if (p.job === lavoro && p.id && p.name && people.length < 4 && !people.some((x) => x.id === p.id)) people.push({ id: p.id, name: p.name, photo: p.profile_path ? `${FOTO}/w185${p.profile_path}` : null });
      }
    return { job, people };
  }).filter((r) => r.people.length);
  return { cast, crew };
}

/** La scheda di una persona: ogni opera una volta sola, con tutti i ruoli che ci ha avuto. */
export function leggiPersona(d) {
  const opere = new Map();
  const aggiungi = (c, ruolo) => {
    const titolo = (c.title || c.name || '').trim();
    // Ospitate, notiziari e reality non sono opere.
    if (!titolo || c.adult || (c.genre_ids || []).some((g) => [10763, 10764, 10767].includes(g))) return;
    const chiave = `${c.media_type === 'tv' ? 'tv' : 'tmdb'}-${c.id}`;
    if (!opere.has(chiave))
      opere.set(chiave, {
        id: chiave,
        title: titolo,
        date: c.release_date || c.first_air_date || null,
        tv: c.media_type === 'tv',
        poster: c.poster_path ? `${FOTO}/w185${c.poster_path}` : null,
        votes: c.vote_count || 0,
        roles: [],
        character: null,
      });
    const o = opere.get(chiave);
    if (ruolo.character && !o.character) o.character = ruolo.character;
    if (ruolo.job && !o.roles.includes(ruolo.job)) o.roles.push(ruolo.job);
  };
  for (const c of d.combined_credits?.cast || []) {
    if (seStesso(c.character)) aggiungi(c, { job: 'Nel ruolo di sé' });
    else aggiungi(c, { job: 'Recitazione', character: personaggio(c.character) });
  }
  for (const c of d.combined_credits?.crew || []) {
    const job = mestiere(c);
    if (job) aggiungi(c, { job });
  }
  const works = [...opere.values()].sort((a, b) => b.votes - a.votes).slice(0, MAX_OPERE);
  return {
    id: d.id,
    name: d.name,
    photo: d.profile_path ? `${FOTO}/h632${d.profile_path}` : null,
    born: d.birthday || null,
    died: d.deathday || null,
    place: d.place_of_birth?.trim() || null,
    works,
  };
}

/** Scarica le persone nuove, rinfresca le più vecchie e toglie quelle dei film non più in sala. */
export async function aggiornaPersone(ids, { cartella, tmdbKey, leggiJson }) {
  await mkdir(cartella, { recursive: true });
  const servono = new Set([...ids].map(String));
  const vecchie = [];
  const presenti = new Set();
  let tolte = 0;
  for (const nome of await readdir(cartella)) {
    const id = /^(\d+)\.json$/.exec(nome)?.[1];
    if (!id) continue;
    if (!servono.has(id)) {
      await rm(join(cartella, nome));
      tolte++;
      continue;
    }
    try {
      const { updatedAt } = JSON.parse(await readFile(join(cartella, nome), 'utf8'));
      presenti.add(id);
      if (!(giorniDa(updatedAt) < GIORNI)) vecchie.push([updatedAt || '', id]);
    } catch {
      /* file rovinato: si riscarica */
    }
  }
  const coda = [
    ...[...servono].filter((id) => !presenti.has(id)),
    ...vecchie.sort((a, b) => a[0].localeCompare(b[0])).slice(0, MAX_RINFRESCHI).map(([, id]) => id),
  ];
  const errori = [];
  let scaricate = 0;
  await Promise.all(
    Array.from({ length: 8 }, async () => {
      for (let id; (id = coda.shift()); ) {
        try {
          const d = await leggiJson(`${TMDB}/person/${id}?api_key=${tmdbKey}&language=it-IT&append_to_response=combined_credits`);
          await writeFile(join(cartella, `${id}.json`), `${JSON.stringify({ updatedAt: new Date().toISOString(), ...leggiPersona(d) })}\n`, 'utf8');
          scaricate++;
        } catch (err) {
          errori.push(`${id}: ${err.message}`);
        }
      }
    }),
  );
  return { persone: servono.size, scaricate, tolte, avvisi: errori.length ? [`Persone: ${errori.length} non scaricate (${errori[0]})`] : [] };
}
