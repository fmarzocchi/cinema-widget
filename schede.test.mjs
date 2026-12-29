import test from 'node:test';
import assert from 'node:assert/strict';
import { scegliTrailer, leggiTmdb, citazionePresente, verifica, componi, daRifare } from './schede.mjs';
import { acquistiAndromeda, acquistiTroisi, costruisciFeed } from './feeds.mjs';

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
