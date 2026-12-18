# Keys NG DX per Android

Lettore Android nativo in Kotlin (Jetpack Compose, Material 3). L'app apre una directory scelta tramite il selettore documenti Android, decifra `catalog.gpg` e `folders.gpg` tramite PGPony e mostra l'alberatura del vault. Le singole voci si aprono in sola lettura; i campi possono essere copiati e gli URL web (`http`/`https`) possono essere aperti nel browser.

## Funzioni incluse

- Accesso in sola lettura alla directory del vault tramite Storage Access Framework; all'avvio viene mostrata una lista degli ultimi tre vault aperti. La scelta viene ricordata sul dispositivo e non apre automaticamente l'ultimo vault.
- Nome del vault selezionato visibile sia nell'alberatura sia nella schermata dei dettagli della voce.
- Caricamento di `vault.json`, `vault.json.sig` (se presente), `catalog.gpg`, `folders.gpg` (se presente) e dei file `records/<uuid>.gpg`.
- Alberatura di cartelle annidate, voci senza cartella e ordinamento alfabetico.
- Decifratura OpenPGP delegata a PGPony. Keys NG DX non importa né conserva chiavi private o passphrase.
- **Solo file cifrati**: un file OpenPGP non cifrato (solo firmato o letterale) al posto di catalogo, cartelle o record viene rifiutato.
- **Policy di firma del vault**, con le stesse regole di Keys NG desktop: se `require_signature` è vero, catalogo, cartelle e ogni voce devono avere una firma valida di una chiave la cui impronta primaria è in `trusted_signers`; altrimenti l'oggetto non viene mostrato. Vedi [Verifica delle firme](#verifica-delle-firme).
- **Pin locale della policy** (fiducia al primo utilizzo) e verifica di `vault.json.sig`: un indebolimento della policy richiede una dichiarazione firmata più recente da una chiave già attendibile o la conferma esplicita dell'utente. Vedi [Policy del vault](#policy-del-vault).
- Verifica dell'hash SHA-256 obbligatorio del record cifrato indicato nel catalogo e confronto di UUID, titolo, revisione e cartella del record con il catalogo. A PGPony vengono passati esattamente i byte verificati.
- Visualizzazione e copia di titolo, username, password, TOTP, URL, host, note, tag e campi personalizzati.
- Password oscurata all'apertura, con controlli separati per mostrarla e copiarla.
- Calcolo locale TOTP per SHA-1, SHA-256 e SHA-512, conto alla rovescia, ricalcolo manuale e copia del codice numerico.
- Ricerca delle voci tramite titolo, tipo, UUID, percorso cartella e metadati presenti nel catalogo (username, tag, host URL e capability).
- L'albero delle cartelle parte sempre compresso; si possono espandere o comprimere le singole cartelle o tutte insieme dal menu. La scelta vale per la sessione corrente. Non è configurabile e `vault.json` non viene esteso: il formato resta quello definito da Keys NG.
- Blocco automatico: dopo 5 minuti in background l'app scarica dalla memoria catalogo, cartelle e voci e torna alla schermata iniziale. Per riaprire il vault serve una nuova decifratura con PGPony. Il pulsante con il lucchetto chiude subito il vault.
- Gli URL `http` e `https` sono cliccabili e si aprono con il browser installato.
- L'app non modifica il vault e non esegue azioni SSH, RDP o comandi.

## Verifica delle firme

L'API OpenPGP del provider comunica solo l'identificativo a 64 bit della chiave che ha firmato, mentre Keys NG autorizza i firmatari per impronta completa della chiave primaria. Per ogni firmatario Keys NG DX chiede a PGPony la chiave pubblica che contiene quell'identificativo (`ACTION_GET_KEY`), ne calcola in locale le impronte con Bouncy Castle e confronta l'impronta primaria con `trusted_signers`. Le sottochiavi di firma sono quindi accettate come sul desktop.

Conseguenze pratiche:

- le **chiavi pubbliche dei firmatari** del vault devono essere presenti in PGPony; se mancano, l'oggetto viene rifiutato con un messaggio che lo spiega (l'app non avvia ricerche sui key server);
- se un identificativo corrisponde a più chiavi presenti in PGPony, l'oggetto viene rifiutato;
- con `require_signature = false` l'app accetta oggetti cifrati non firmati e mostra un avviso permanente nella schermata del vault e in ogni voce.

## Policy del vault

`vault.json` viene letto con le regole del desktop: insieme di chiavi congelato (chiavi sconosciute rifiutate), tipi controllati, `signer` e `trusted_signers` obbligatori quando `require_signature` è vero.

Alla prima apertura di un vault su un dispositivo, la policy (destinatari, firmatario, firmatari attendibili, obbligo di firma, revisione e hash di `vault.json`) viene registrata nella memoria privata dell'app, esclusa dai backup. Alle aperture successive:

- l'app controlla anche le nuove firme sugli stessi byte e le restrizioni. Mantiene sempre la revisione verificata più alta, anche se il dispositivo ha saltato aggiornamenti intermedi. Se la policy locale è illeggibile o il salvataggio fallisce, interrompe l'apertura.
- un indebolimento (firme disattivate, firmatario attendibile aggiunto, destinatario aggiunto, firmatario sostituito da una chiave non attendibile) è accettato automaticamente solo se `vault.json.sig` è una dichiarazione firmata, non cifrata, da una chiave già autorizzata, relativa ai byte attuali di `vault.json` e con revisione più alta di quella registrata;
- altrimenti l'app mostra le differenze e chiede conferma esplicita. Annullando, il vault non viene aperto.

Come sul desktop, la fiducia al primo utilizzo e il ripristino coordinato dell'intero vault a uno stato precedente restano rischi residui.

## Limiti

Nei vault con firma obbligatoria, **Risolvi riferimento** segue i riferimenti UUID `{REF:U@I:…}` e `{REF:P@I:…}` che occupano un intero username o una password. Ogni voce viene verificata prima dell'uso. Il risultato è sempre oscurato. Il limite è di 32 passaggi e i cicli vengono rifiutati. Nei vault senza obbligo di firma i riferimenti restano letterali.

Prima del collegamento e dell'avvio di PGPony, Keys NG DX verifica il certificato APK pubblicato dal [progetto PGPony](https://github.com/norsehorse-dev/PGPonyAndroid) per GitHub e F-Droid oppure Google Play. Una versione rifirmata o una nuova chiave richiede un aggiornamento dell'elenco dei certificati attendibili.

Il JSON decifrato non viene scritto su disco e i segreti non vengono scritti nei log. I messaggi d'errore non riportano mai il contenuto decifrato. L'app usa `FLAG_SECURE` per impedire screenshot e anteprime nello switcher, nasconde la voce aperta e i messaggi quando passa in background e si blocca dopo 5 minuti. I dati restano in memoria mentre il vault è aperto: Kotlin/JVM non permette di cancellare in modo garantito le stringhe.

Gli APK di debug prodotti dalla CI sono *debuggable*: chi ha accesso ADB al telefono può ispezionarne la memoria. Per vault reali usa una build release firmata.

## Requisiti

- Android 8.0 (API 26) o successivo.
- PGPony installato e inizializzato; il package provider predefinito è `com.pgpony.android`.
- Una chiave già disponibile in PGPony, autorizzata a decifrare catalogo, cartelle e record.
- Un vault Keys NG di prova accessibile dal selettore Android.

Keys NG DX prova a collegarsi al servizio OpenPGP di PGPony all'avvio; Android può avviare il servizio in background quando l'app vi si collega. Se la connessione fallisce, usa **Riprova** oppure **Apri PGPony** nella schermata iniziale. Alla prima richiesta PGPony mostra una schermata di consenso per collegare Keys NG DX. Conferma con **Allow**; dopo l'approvazione l'app compare in **Settings → Keys & Servers → Connected apps**. L'elenco mostra solo le app autorizzate. PGPony può inoltre richiedere lo sblocco della chiave.

## Uso

1. Installa la build APK.
2. Avvia Keys NG DX e scegli uno degli ultimi tre vault mostrati oppure tocca **Apri vault** per selezionarne uno nuovo.
3. Nel selettore Android scegli la directory principale del vault (quella che contiene `vault.json`, `catalog.gpg` e `records/`).
4. Completa in PGPony il consenso iniziale e gli eventuali passaggi di sblocco. Alla prima apertura la policy del vault viene registrata sul dispositivo.
5. La barra sotto la ricerca indica se le firme sono verificate (toccala per i dettagli). Espandi le cartelle e seleziona una voce; PGPony può richiedere di nuovo lo sblocco.
6. Tocca l'icona di copia accanto al campo desiderato. L'app segnala il valore come sensibile e dopo 30 secondi tenta di eliminarlo solo se riconosce ancora la propria copia. Se Android impedisce il controllo in background, riprova al ritorno in primo piano. Se il processo termina, la cancellazione non è garantita.
7. Tocca l'URL o l'icona di apertura per aprire un indirizzo web nel browser. Solo schemi `http` e `https` vengono aperti.
8. Usa **Aggiorna** per rileggere i file e il lucchetto per chiudere il vault. Se Android revoca l'accesso alla directory, selezionala nuovamente.

## Generare l'APK

### Android Studio

1. Installa Android Studio stabile, Android SDK Platform 35, Build Tools 35 e JDK 17.
2. Clona il repository e aprilo in Android Studio:

   ```bash
   git clone https://github.com/frakbe/keys-ngDX.git
   cd keys-ngDX
   ```

3. Attendi il completamento di **Gradle Sync** e installa gli SDK richiesti se Android Studio li propone.
4. Seleziona **Build → Build Bundle(s) / APK(s) → Build APK(s)**, quindi **Locate** nella notifica.

L'APK di debug si trova in `app/build/outputs/apk/debug/app-debug.apk`.

### Terminale

Con JDK 17 e Android SDK configurati:

```bash
./gradlew :app:assembleDebug
```

Su Windows:

```bat
gradlew.bat :app:assembleDebug
```

Il wrapper scarica Gradle 8.11.1 al primo avvio; serve una connessione internet. Per installare con ADB:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Le build CI sono firmate con una chiave debug temporanea. Per installare una build CI sopra una build precedente potrebbe essere necessario disinstallare prima Keys NG DX. Una distribuzione stabile richiede un APK firmato con un keystore release conservato fuori dal repository.

Il workflow GitHub Actions **Android app** compila l'APK a ogni aggiornamento del branch e pubblica l'artifact `keys-ngdx-android-debug-apk` per 14 giorni. L'artifact è una build di prova, non una release firmata per la distribuzione.

## Diagnostica

- **Provider OpenPGP non disponibile**: verifica che PGPony sia installato e poi riapri Keys NG DX.
- **PGPony non mostra il consenso**: alla prima apertura dovrebbe comparire il dialogo di autorizzazione. Dopo aver consentito, controlla **Settings → Keys & Servers → Connected apps**.
- **Catalogo o cartelle non decifrati**: verifica che la chiave in PGPony possa leggere entrambi i file, oltre ai record.
- **File record mancante**: assicurati che `records/` si trovi direttamente nella directory scelta e contenga `<uuid>.gpg`.
- **Hash o metadati non corrispondenti**: aggiorna il vault e riprova; il record cifrato deve corrispondere alla voce del catalogo.
- **URL non si apre**: sono ammessi solo indirizzi web completi con schema `http` o `https` e host valido.

## Struttura del codice

- `crypto/OpenPgpProviderClient.kt`: adapter Kotlin dell'API OpenPGP del provider (chiamate sincrone su thread di I/O, interazioni restituite come `PendingIntent`).
- `security/VaultConfig.kt`, `security/VaultPolicy.kt`, `security/PolicyPinStore.kt`: `vault.json`, pin locale della policy e `vault.json.sig`, porting di `storage/config.py` e `storage/policy.py` del desktop.
- `security/SignatureVerifier.kt` e `security/PublicKeyInspector.kt`: regole di accettazione delle firme e calcolo delle impronte.
- `storage/VaultDocumentTree.kt` e `storage/RecentVaults.kt`: accesso SAF in sola lettura (file oltre 32 MiB rifiutati) e vault recenti.
- `model/EntryJsonParser.kt` e `model/VaultIndexParser.kt`: parser indipendenti dalla UI; le eccezioni sono convertite in messaggi che non contengono dati decifrati.
- `model/TotpGenerator.kt`: generatore RFC 6238 che supporta Base32 e SHA-1/SHA-256/SHA-512.
- `util/SecureClipboard.kt`: copia con flag di contenuto sensibile e pulizia dopo 30 secondi.
- `VaultViewModel.kt` e `ui/`: stato, flusso di apertura, blocco della sessione e interfaccia Compose.

## Test

`./gradlew :app:testDebugUnitTest` esegue i test JVM: vettori RFC 6238, parser (inclusa l'assenza di dati decifrati nei messaggi d'errore), regole di `vault.json`, pin della policy e dichiarazione firmata, regole sulle firme e analisi di una chiave GnuPG reale. La CI li esegue prima di compilare l'APK.

Per provare l'app su un dispositivo con vault costruiti apposta per essere rifiutati, usa `tools/make-test-vaults.sh` (vedi l'intestazione dello script).
