import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, readdir, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { aggiornaPersone, leggiPersona, leggiPersone } from './persone.mjs';
import { scegliTrailer, leggiTmdb, citazionePresente, verifica, componi, daRifare } from './schede.mjs';
import { ancoraDiIeri, completaDaUci, leggiMymovies, acquistiAndromeda, acquistiTroisi, costruisciFeed, leggiSchedaBarberini, unisciEdizioni } from './feeds.mjs';

test('trailer: lingua originale, non finale, mai doppiato', () => {
  const v = (key, name, lingua, type = 'Trailer') => ({ key, name, iso_639_1: lingua, type, site: 'YouTube', official: true });
  const inglese = [v('finale1', 'Final Trailer', 'en'), v('italiano', 'Trailer Ufficiale', 'it'), v('giusto1', 'Official Trailer', 'en')];
  assert.match(scegliTrailer(inglese, 'en'), /giusto1$/);
  assert.match(scegliTrailer(inglese, 'it'), /italiano$/);
  assert.match(scegliTrailer([...inglese, v('coreano', 'Trailer', 'ko')], 'ko'), /coreano$/);
  assert.equal(scegliTrailer([v('italiano', 'Trailer', 'it')], 'en'), null);
  assert.equal(scegliTrailer([], 'en'), null);
  const d = { original_language: 'en', original_title: 'Dune: Part Three', release_date: '2026-12-16', videos: { results: [v('italiano', 'Trailer', 'it')] } };
  assert.equal(leggiTmdb(d).trailer, 'https://www.youtube.com/results?search_query=Dune%3A%20Part%20Three%202026%20trailer%20original');
});

test('citazioni: solo quelle presenti nella pagina', async () => {
  assert.ok(citazionePresente('Una chiusura dignitosa, è bella', 'x una CHIUSURA dignitosa: e bella! y'));
  assert.ok(!citazionePresente('Un capolavoro assoluto del cinema', 'altro testo'));
  const r = await verifica(
    { trama: 'T.', critica: null, pubblico: 'P.', recensioni: [
      { testata: 'A', citazione: '«Un film davvero molto bello»', url: 'https://a.it/1' },
      { testata: 'B', citazione: 'Frase inventata di sana pianta', url: 'https://a.it/1' },
      { testata: 'C', citazione: 'Un film davvero molto bello', url: 'javascript:alert(1)' }] },
    { leggiTesto: async () => 'Un film davvero molto bello.', pulisci: (x) => x });
  assert.deepEqual(r.reviews, [{ source: 'A', quote: 'Un film davvero molto bello', url: 'https://a.it/1' }]);
  assert.equal(componi({ ia: r }).ai, true);
  assert.equal(componi({ tmdb: { plot: 'x' } }).ai, false);
});

test('IA: una volta per film, seconda volta solo con poche recensioni', () => {
  const vecchio = '2020-01-01T00:00:00Z';
  assert.ok(daRifare(undefined));
  assert.ok(daRifare({ il: vecchio, reviews: [] }));
  assert.ok(!daRifare({ il: vecchio, reviews: [], tentativi: 2 }));
  assert.ok(!daRifare({ il: vecchio, reviews: [1, 2] }));
  assert.ok(!daRifare({ il: new Date().toISOString(), reviews: [] }));
});

test('link di acquisto per singolo spettacolo', () => {
  const a = acquistiAndromeda("<a class='film-projection' data-date-extended='Martedì 29/12/2026 ore 18:20' data-film='f' data-id='abc-1'>", 'https://x/film/7');
  assert.equal(a.get('2026-12-29|18:20'), 'https://x/film/7/abc-1');
  const t = acquistiTroisi('<td><a href="http://www.liveticket.it/evento.aspx?Id=724742&CallingPageUrl=z"><span>13.30</span></a></td>');
  assert.equal(t.get('13:30'), 'https://www.liveticket.it/evento.aspx?Id=724742&InstantBuy=1');
  const [f] = costruisciFeed([{ titolo: 'Prova', proiezioni: [{ data: '2026-12-29', ora: '18:20', tags: [], link: 'https://b' }] }], { oggi: '2026-12-29' });
  assert.deepEqual(f.shows['2026-12-29'], [{ time: '18:20', tags: [], url: 'https://b' }]);
  assert.equal(f.id, 'prova');
});

test('persone: attori, troupe e filmografia', () => {
  const p = (id, job, name = `P${id}`) => ({ id, job, name });
  const f = leggiPersone({
    cast: [{ id: 2, name: 'B', character: 'Volpe (voice)', order: 1 }, { id: 1, name: 'A', character: '', order: 0, profile_path: '/a.jpg' }, { id: 2, name: 'B', order: 5 }],
    crew: [p(9, 'Editor'), p(3, 'Director'), p(3, 'Writer'), p(4, 'Screenplay'), p(5, 'Gaffer')],
  });
  assert.deepEqual(f.cast.map((c) => [c.id, c.role]), [[1, null], [2, 'Volpe (voce)']]);
  assert.deepEqual(f.crew.map((r) => [r.job, r.people.map((x) => x.id)]), [['Regia', [3]], ['Sceneggiatura', [4, 3]], ['Montaggio', [9]]]);
  const o = (id, extra) => ({ id, title: `F${id}`, media_type: 'movie', vote_count: id, release_date: '2020-01-01', ...extra });
  const g = leggiPersona({
    id: 3, name: 'C', combined_credits: {
      cast: [o(1, { character: 'Tizio' }), o(5, { character: 'Self', genre_ids: [10767] }), o(6, { character: 'Self - Host', media_type: 'tv', title: undefined, name: 'S', release_date: undefined, first_air_date: '2019-01-01' })],
      crew: [o(1, { job: 'Director' }), o(1, { job: 'Co-Director' }), o(2, { job: 'Thanks' }), o(3, { job: 'Gaffer', department: 'Lighting' })],
    },
  });
  assert.deepEqual(g.works.map((w) => [w.id, w.roles, w.character]), [['tv-6', ['Nel ruolo di sé'], null], ['tmdb-3', ['Luci'], null], ['tmdb-1', ['Recitazione', 'Regia'], 'Tizio']]);
});

test('persone: scarica le nuove, tiene le fresche, toglie le altre', async () => {
  const cartella = await mkdtemp(join(tmpdir(), 'persone-'));
  await writeFile(join(cartella, '1.json'), JSON.stringify({ updatedAt: new Date().toISOString() }));
  await writeFile(join(cartella, '7.json'), '{}');
  const chieste = [];
  const r = await aggiornaPersone([1, 2, 2, 8], { cartella, tmdbKey: 'k', leggiJson: async (u) => {
    chieste.push(/person\/(\d+)/.exec(u)[1]);
    if (u.includes('/8?')) throw new Error('HTTP 404');
    return { id: 2, name: 'B' };
  } });
  assert.deepEqual(chieste.sort(), ['2', '8']);
  assert.deepEqual((await readdir(cartella)).sort(), ['1.json', '2.json']);
  assert.equal(r.avvisi.length, 1);
});

test('Barberini: edizioni unite, con etichette e acquisto', () => {
  const scheda = (n, titolo, lingua, regia, spettacoli) => leggiSchedaBarberini(`<meta content='${titolo}' property='og:title'>
    <p><strong> Lingua: </strong> ${lingua} </p><p><strong> Regia: </strong> ${regia} </p>
    ${spettacoli.map(([quando, id]) => `<a class='film-projection' data-date-extended='Sabato ${quando}' data-film='f' data-id='${id}' data-theater-name='Sala 3'>`).join('')}`, { titolo: '', url: `https://b/film/${n}` });
  const vo = 'Lingua originale con sott. in italiano';
  const feed = costruisciFeed(unisciEdizioni([
    scheda(1, 'THE DEBUT - V. O.', vo, 'Jesse Eisenberg', [['02/01/2027 ore 13:30', 'a']]),
    scheda(2, 'THE DEBUT - LA GRANDE OCCASIONE', 'Italiano', 'J. EISENBERG', [['02/01/2027 ore 13:30', 'b']]),
    scheda(3, 'THE DEBUT - V. O. - FILM + CENA', vo, 'Jesse Eisenberg', [['03/01/2027 ore 21:15', 'c']]),
    scheda(4, 'THE', 'Italiano', 'Altro', [['20/01/2027 ore 21:15', 'd']]),
    scheda(5, 'BIANCO - FILM+CENA', 'Italiano', '', []),
  ]), { oggi: '2027-01-02' });
  assert.equal(feed.length, 1);
  assert.match(feed[0].title, /^the debut - la grande occasione$/i);
  assert.deepEqual(feed[0].shows['2027-01-02'], [{ time: '13:30', tags: [], url: 'https://b/film/2/b' }, { time: '13:30', tags: ['VO'], url: 'https://b/film/1/a' }]);
  assert.deepEqual(feed[0].shows['2027-01-03'], [{ time: '21:15', tags: ['CENA', 'VO'], url: 'https://b/film/3/c' }]);
});

test('Porta: orari di oggi da MYmovies quando UCI non risponde', () => {
  const ora = (o) => `<div class="mm-btn"><span class="mm-medium mm-weight-700">${o}</span><br /></div>`;
  const blocco = (titolo, corpo) => `<div class="mm-padding-8 orari-dettaglio" style="x">${corpo}</div><a href="https://f/" title="Recensione del film ${titolo}">Recensione</a>`;
  const film = leggiMymovies(blocco('Dune - Parte tre', `${ora('10:00')}${ora('13:20')}<div>Versione originale con sottotitoli:</div>${ora('12:00')}`) + blocco('L&#39;altro', ora('19:30')), '2027-01-02');
  assert.deepEqual(film.map((f) => [f.titolo, f.proiezioni.map((p) => p.ora + p.tags.join())]), [['Dune - Parte tre', ['10:00', '13:20', '12:00VO']], ["L'altro", ['19:30']]]);

  const ultima = [{ titolo: 'DUNE - PARTE TRE', proiezioni: [
    { data: '2027-01-02', ora: '10:00', sala: 'Sala 1', tags: ['IMAX'], link: 'https://u/1' },
    { data: '2027-01-02', ora: '12:00', sala: null, tags: [], link: 'https://u/2' },
    { data: '2027-01-03', ora: '13:20', sala: null, tags: ['IMAX'], link: 'https://u/3' },
  ] }];
  const dune = completaDaUci(film, ultima)[0].proiezioni;
  assert.deepEqual(dune.map((p) => [p.ora, p.tags.join(), p.link]), [['10:00', 'IMAX', 'https://u/1'], ['13:20', '', null], ['12:00', 'VO', null]]);

  const ieri = [{ title: 'Dune - Parte tre', shows: { '2027-01-01': [{ time: '10:00' }, { time: '12:00' }, { time: '13:20' }] } }, { title: "L'altro", shows: { '2027-01-01': [{ time: '19:30' }] } }];
  assert.equal(ancoraDiIeri(film, ieri, '2027-01-01', 1), true);
  assert.equal(ancoraDiIeri(film, ieri, '2027-01-01', 12), false);
  assert.equal(ancoraDiIeri(film.slice(1), ieri, '2027-01-01', 1), false);
});
