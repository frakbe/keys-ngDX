# Keys NG DX 0.3.1

Lettore Android nativo in Kotlin (Jetpack Compose, Material 3) per vault Keys NG. Mostra fino a tre vault aperti di recente, apre la directory scelta, decifra catalogo e cartelle con PGPony, presenta l'alberatura (sempre compressa all'apertura) e permette di consultare e copiare i campi delle voci. Le password partono oscurate; i TOTP sono calcolati e aggiornati automaticamente. Sono inclusi ricerca delle voci e apertura degli URL web nel browser. L'app non modifica i file, non usa la rete e non esegue azioni remote.

Come Keys NG desktop, l'app applica la policy del vault: accetta solo file cifrati, verifica le firme rispetto a `trusted_signers` quando `require_signature` è attivo e registra la policy alla prima apertura, segnalando ogni indebolimento non autenticato. Si blocca dopo 5 minuti in background. La versione 0.3.1 legge lo schema 1 di Keys NG 0.3.1 e conserva la revisione verificata più alta della policy. Prima di usarla con dati critici leggi [la guida Android](docs/it/ANDROID_PROTOTYPE.md), inclusi limiti e procedura per generare l'APK.

Per preparare una release firmata, creare e custodire il keystore Linux e configurare i segreti GitHub Actions, segui la [guida alle release Android](docs/it/ANDROID_RELEASE.md).

## Struttura

- `app/src/main/java/it/keysng/dx/crypto`: adapter Kotlin dell'API OpenPGP Android (decifratura, stato firma, lettura chiavi pubbliche).
- `app/src/main/java/it/keysng/dx/security`: parser di `vault.json`, pin della policy e `vault.json.sig`, verifica dei firmatari, analisi delle chiavi pubbliche (Bouncy Castle).
- `app/src/main/java/it/keysng/dx/storage`: accesso in sola lettura al vault tramite Storage Access Framework e vault recenti.
- `app/src/main/java/it/keysng/dx/model`: modelli e parser di catalogo, cartelle e record Keys NG schema 1; TOTP RFC 6238.
- `app/src/main/java/it/keysng/dx/VaultViewModel.kt`: stato dell'app, flusso di apertura e blocco della sessione.
- `app/src/main/java/it/keysng/dx/ui`: interfaccia Jetpack Compose (Material 3, tema chiaro/scuro e colori dinamici).
- `app/src/test`: test unitari JVM (`./gradlew :app:testDebugUnitTest`).

## Licenza

Il progetto è rilasciato sotto GPL-3.0-or-later. Le dipendenze mantengono le rispettive licenze; vedi `THIRD_PARTY_NOTICES.md`.
