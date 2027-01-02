# cinema-widget

Programmazione di quattro sale di Roma, per l'app Android "Cinema" (cartella `android/`) e per il vecchio widget di Nothing OS (Essential Apps).

| Sala | Fonte |
| --- | --- |
| UCI Cinemas Porta di Roma | API JSON del sito UCI; se non risponde, gli orari di oggi da MYmovies |
| Cinema Troisi | pagina settimanale Liveticket |
| Multisala Andromeda | schede film 18tickets |
| Cinema Barberini | schede film 18tickets |

Quattro volte al giorno (06, 12, 18, 24 ora italiana) il workflow `Aggiorna feed cinema` esegue `feeds.mjs` e pubblica su GitHub Pages:

- **`cinema.json`** — le quattro sale insieme: è il file che legge il widget
- **`schede.json`** — trama, trailer, critica, pubblico e recensioni dei film: lo legge l'app
- `porta.json`, `troisi.json`, `andromeda.json`, `barberini.json` — le singole sale
- `index.html` — pagina di controllo: quanti film per sala e gli eventuali avvisi

Se una sala non risponde, resta pubblicato il suo ultimo feed buono e l'HTML ricevuto finisce in `debug/`.

Il secret `TMDB_API_KEY` (chiave gratuita di themoviedb.org) serve a riconoscere i film: date di uscita italiane, locandine migliori e i collegamenti per trovare i voti sugli altri siti.

## App Android

`android/` contiene l'app in Kotlin e Compose con il suo widget. Legge `cinema.json` e `schede.json` da GitHub Pages e ne tiene una copia per l'uso senza rete. Il widget si ridisegna ogni mezz'ora e riscarica i dati al massimo ogni ora.

Il carattere dei titoli è NType 82 di Nothing: è proprietario, quindi l'app lo legge dal telefono e non lo contiene. Se non lo trova usa `cinema_serif.ttf`, una versione ristretta di Besley (licenza SIL Open Font License 1.1). Il resto è in Geist (stessa licenza).

Per compilare servono JDK 17 e l'SDK Android 36:

```
cd android
./gradlew testDebugUnitTest assembleRelease
```

La firma si configura in `android/keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`), escluso dal repository insieme alla chiave. Senza quel file l'APK esce non firmato.

## Schede dei film

`schede.mjs` prende da TMDB trama ufficiale, trailer in lingua originale, regista, durata e immagine. Con il secret facoltativo `ANTHROPIC_API_KEY` chiede a Claude, una volta per film, una trama breve, la sintesi di critica e pubblico e fino a tre recensioni, tutto senza spoiler. Ogni citazione viene cercata nella pagina originale: se non c'è, si scarta. I risultati restano in `cache/schede.json`; si riprova una sola volta, dopo una settimana, se le recensioni erano meno di due. Si preparano al massimo 8 schede per giro (`MAX_SCHEDE_IA`). Senza chiave l'app mostra la trama ufficiale e i singoli voti.

Ogni film ha un `id` che collega `cinema.json` a `schede.json`.

## Voti

`rating` è la media dei voti disponibili, in decimi, di quattro fonti: Metacritic (critica), Letterboxd (cinefili), IMDb (grande pubblico) e MUBI (cinefili, forte sul cinema europeo e asiatico anche di nicchia). TMDB serve solo a riconoscere i film (locandine, date, collegamenti agli altri siti): il suo voto non entra nella media. IMDb arriva dal dataset ufficiale `title.ratings.tsv.gz` (le pagine del sito bloccano i server di GitHub); Letterboxd e Metacritic dalle loro schede, MUBI dalla sua ricerca, sempre con controllo dell'anno per non confondere gli omonimi. Una fonte senza voto o con 0 non entra nella media; se non ce n'è nessuna `rating` è `null` e il widget scrive "n.a.". I singoli voti sono in `ratings`; il riepilogo per fonte è in `status.json` (`ratingSources`).

## Orari

`shows` ha, per ogni giorno, tutti gli spettacoli in ordine di orario: `{ "time": "18:00", "tags": ["IMAX"], "url": "https://…" }`. `url` apre la pagina d'acquisto di quello spettacolo, o è `null` se il sito non la espone. Le etichette possibili sono `IMAX`, `4DX`, `SCREENX`, `XL`, `3D` (sala o formato speciale), `CENA` (biglietto con la cena compresa, al Barberini) e `VO` (lingua originale con sottotitoli). La versione originale non è più una scheda separata: è un'etichetta sugli orari dello stesso film. `days` resta la lista semplice degli orari.

## Ordinamenti

Ogni film porta `rankVoto`, `rankUscita` e `smart`, un punteggio 0–100 per ogni giorno di programmazione. SMART combina voto (peso 1,5), novità (dimezza ogni 21 giorni dall'uscita) e spettacoli del giorno rispetto al film più programmato in quella sala. Il widget raggruppa i film per giorno e dentro ogni giorno ordina con uno dei tre.
