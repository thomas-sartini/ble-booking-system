# So funktioniert die Sicherheit beim Locker – einfach erklärt

Dieses Dokument erklärt, wie App, Terminal und Backend einander vertrauen, welche Keys es gibt und warum ein Angreifer scheitert. Es verwendet die gleichen Begriffe wie der technische Vertrag `ble-protocol.md`, in dem alle verbindlichen Details stehen.

**Projektumfang (Version 0.5):** Das Smartphone muss für Check-in, Check-out und Synchronisation online sein. Nur das Terminal arbeitet ohne eigene Internetverbindung. Die App speichert keine Tickets im Voraus und verwendet keine persistente Offline-Receipt-Outbox. Sie behält lediglich Gerätemetadaten und die für BLE-Fehlerwiederherstellung notwendige Operation ID geschützt.

**Ablauf auf einen Blick**

![BLE-Sicherheit auf einen Blick](assets/ble-security-overview.png)

**Lena und Max in 6 Szenen**

![Lena leiht den Game Boy aus und Max versucht zu betrügen](assets/ble-story.png)

Der vollständige Ablauf mit allen 34 Schritten: [assets/ble-security-flow.png](assets/ble-security-flow.png)

---

## 1. Die Ausgangslage

Lena hat den Game Boy für Mittwoch 14:00–16:00 gebucht (Booking 1234). Er liegt in **Locker 7**, also bei **Terminal 7** im Untergeschoss. Das **Terminal hat keine Internetverbindung**: Es kann das Backend nicht fragen, ob Lena wirklich gebucht hat. **Lenas Smartphone benötigt dagegen Internet** für Check-in, Check-out und die Synchronisation. Das Terminal entscheidet selbstständig anhand der signierten Berechtigung.

Max ist ein anderer Student. Er hat einen BLE-Sniffer (ca. CHF 30), seine eigene App und viel Zeit. Er will den Game Boy gratis oder auf Lenas Kosten.

---

## 2. Die drei Key Pairs

Jedes Key Pair besteht aus zwei Teilen:

- **Private Key:** Nur der Besitzer hat ihn. Damit erstellt er **Signaturen**. Vergleich: ein persönlicher Stempel.
- **Public Key:** Den darf jeder haben. Damit **verifiziert** man, ob eine Signatur echt ist. Erstellen kann man damit keine. Vergleich: ein Musterabdruck des Stempels.

| Key Pair | Wer hat den Private Key? | Wo liegt er? | Was wird damit signiert? |
|---|---|---|---|
| **Backend Ticket Key** (blau) | nur das Backend | Railway Secret | Tickets und Terminal Updates |
| **Terminal Key** (orange) | nur Terminal 7 | verschlüsselter Speicher (NVS) des ESP32, vom Terminal selbst erzeugt | Handshake und Receipts |
| **Device Key** (grün) | nur Lenas Handy | Android Keystore / iOS Secure Enclave, kann das Gerät **nie verlassen** | Proof (Antwort auf die Challenge) |

So sind die Public Keys verteilt:
- Das **Terminal** kennt den Public Key des **Backends**. Es bekommt ihn beim Provisioning.
- Das **Backend** kennt die Public Keys **aller Terminals** und **aller Devices**.
- Die **App** bekommt den Public Key von **Terminal 7** zusammen mit dem Ticket.

Kein Private Key verlässt je sein Gerät. Ausgetauscht werden nur Public Keys.

Alle Keys verwenden die Kurve **P-256**, also ECDSA mit SHA-256 für Signaturen.

---

## 3. Signieren ist nicht Verschlüsseln

| | Signatur | Verschlüsselung |
|---|---|---|
| Vergleich | Postkarte mit Unterschrift | Brief im undurchsichtigen Umschlag |
| Schützt vor **Ändern** | ja (Integrität und Absender) | ja (AES-GCM prüft auch Integrität) |
| Schützt vor **Mitlesen** | **nein** | ja (Vertraulichkeit) |

Praktisch: Ein nur signiertes Ticket (JWS) sieht in der Luft so aus:
```
eyJiaWQiOjEyMzQsInJlc291cmNlIjoiR2FtZSBCb3kiLCJ0aWQiOjcs...
```
Das ist keine Verschlüsselung, sondern nur Base64url. Max dekodiert es in einer Zeile:
```json
{"bid":1234,"resource":"Game Boy","tid":7,"act":"CHECK_IN","dpk":"BHx9q2..."}
```
Darum machen wir **beides**: Alles Wichtige ist signiert, und die ganze BLE-Verbindung ist zusätzlich verschlüsselt.

---

## 4. Einmalige Einrichtung

1. **Provisioning des Terminals:**
   - Terminal 7 erzeugt im Setup-Modus sein Terminal Key Pair und gibt den **Public Key** über USB aus.
   - Der Admin registriert das Terminal im Web.
   - Das Terminal bekommt das **Provisioning Bundle**: Terminal ID (7), Resource ID, aktuelle Zeit und den **Public Key des Backends**.
2. **Device-Registrierung:** Lenas App erzeugt beim ersten Login im Keystore das Device Key Pair und schickt den **Public Key** ans Backend (`POST /devices`).

---

## 5. Der Check-in Schritt für Schritt

### Schritt 1 – Ticket holen (13:58, am Locker, Smartphone online)

Um 13:50 öffnet das Check-in-Fenster.

Die App ruft `POST /bookings/1234/tickets` auf. Das Backend prüft:
- Ist es ihr Booking?
- Ist ihr Device registriert und nicht gesperrt?
- Ist es im Check-in-Fenster?

Dann **signiert** es mit dem Backend Ticket Key ein **Ticket**: *«Booking 1234, Terminal 7, CHECK_IN, nur für den Device Public Key `dpk`, gültig bis zum Ende des Check-in-Fensters (höchstens 30 Minuten), Ticket-ID `jti`.»*

Lena tippt am Locker auf «Check-in». Ihr **Smartphone muss dabei online sein** und fordert erst jetzt ein frisches Ticket an. Die App hält das Ticket nur für diesen Vorgang im Arbeitsspeicher und bekommt dazu den **Public Key von Terminal 7**. Es gibt keinen Ticket-Prefetch und keine Offline-Ticket-Datenbank in der App.

### Schritt 2 – Handshake: «Bist du wirklich Terminal 7?» (13:59, Terminal offline)

Die App verbindet sich per BLE. Bevor sie irgendetwas verrät, muss sich das Terminal ausweisen:
- **HELLO:** Die App schickt einen **Ephemeral Public Key** und eine **Nonce** (Zufallszahl).
- **HELLO_ACK:** Das Terminal antwortet mit seinem eigenen Ephemeral Public Key und seiner Nonce und **signiert alles** mit dem **Terminal Key**.
- Die App **verifiziert** die Signatur mit dem Public Key von Terminal 7 aus Schritt 1.

Ein gefälschtes Terminal hat den Private Key nicht, also bricht die App ab und schickt nichts.

### Schritt 3 – Key Exchange: der Session Key (ECDH)

Jetzt brauchen App und Terminal einen gemeinsamen geheimen Schlüssel, ohne ihn je durch die Luft zu schicken. Dafür gibt es den **Diffie-Hellman Key Exchange** (bei uns **ECDH**). Erklärt mit Farben:

1. Es gibt eine **öffentliche Grundfarbe**, die alle kennen, auch Max. *(Technisch: die Kurve P-256.)*
2. App und Terminal denken sich je eine **geheime Farbe** aus. *(Technisch: der Ephemeral Private Key, pro Verbindung neu.)*
3. Jeder mischt seine geheime Farbe mit der Grundfarbe und schickt das Gemisch dem anderen. *(Technisch: der Ephemeral Public Key im HELLO und HELLO_ACK.)*
4. Jeder mischt das erhaltene Gemisch mit seiner eigenen geheimen Farbe, und **beide erhalten dieselbe Endfarbe**. *(Technisch: das Shared Secret aus ECDH.)*
5. Max hat nur die Grundfarbe und die beiden Gemische gesehen. «Entmischen» kann er sie nicht.

Aus dem Shared Secret leiten beide mit **HKDF** zwei **Session Keys** ab, je einen pro Richtung. Ab jetzt wird jede Nachricht mit **AES-128-GCM** verschlüsselt. Jede Nachricht hat einen **Counter** (0, 1, 2 …). Eine doppelte, vertauschte oder veränderte Nachricht fällt sofort auf, und die Verbindung bricht ab.

Bei jeder Verbindung entstehen **neue Ephemeral Keys** und damit neue Session Keys. Eine aufgenommene alte Verbindung passt nie zu einer neuen.

### Schritt 4 – Ticket und Challenge-Response: «Beweis, dass es dein Handy ist»

1. **AUTH_REQ:** Die App schickt das **Ticket** und eine **Operation ID** (`op`). Das Terminal verifiziert mit dem Public Key des Backends:
   - Signatur echt?
   - Ticket für Terminal 7?
   - noch gültig?
   - `jti` noch nie benutzt?
2. **CHALLENGE:** Das Terminal schickt 32 zufällige Bytes. Sie sind 10 Sekunden gültig und nur einmal verwendbar.
3. **PROOF:** Lenas Handy **signiert** die Challenge zusammen mit dem Session Hash, der Operation ID und dem Ticket mit seinem **Device Key**.
4. Das Terminal **verifiziert** den Proof mit dem Device Public Key, der **im Ticket** steht (`dpk`).

Max könnte das Ticket kopieren. Ohne Lenas Device Private Key kann er aber keinen gültigen Proof erstellen. Das Ticket allein ist darum wertlos.

### Schritt 5 – Erst speichern, dann öffnen

Das Terminal speichert *«Event #42: Booking 1234, CHECK_IN, 13:59»* atomar in seinem Speicher. **Erst danach** öffnet es den Riegel.

Es erstellt einen **Receipt** und **signiert** ihn mit dem **Terminal Key**. Die App verifiziert die Signatur und zeigt «Eingecheckt».

Speichern vor dem Öffnen heisst: Selbst bei einem Stromausfall in genau diesem Moment gibt es nie einen offenen Riegel ohne gespeichertes Event.

### Schritt 6 – Receipt sofort hochladen (14:00, Smartphone online)

Die App übermittelt den Receipt **sofort über die bestehende Internetverbindung** (`POST /terminal-receipts`). Das Backend verifiziert die Signatur mit dem Public Key von Terminal 7, speichert Event #42 **genau einmal** und setzt das Booking auf `CHECKED_IN`. Wenn Internet nach der Türöffnung ausfällt, bleibt der Receipt sicher auf dem Terminal gespeichert; ein späteres online verbundenes Smartphone kann ihn übertragen. Das physische Check-in ist nicht mit dem Backend-Sync-Status zu verwechseln.

Zurück kommt ein vom Backend signiertes **Terminal Update**: *«Ack bis #42, aktuelle Zeit.»* Die App kann dieses Update in einer **neuen verschlüsselten BLE-Verbindung** mit `SYNC` zum Terminal bringen (pro BLE-Verbindung ist nur ein `SYNC` erlaubt). Das Terminal markiert die bestätigten Events als synchronisiert und kontrolliert seine Uhr.

---

## 6. Der Check-out

Lena bringt den Game Boy um 15:47 zurück, schliesst die Türe und tippt «Check out».

- **Kein Ticket nötig:** Das Terminal hat beim Check-in den Device Public Key gespeichert.
- Der Ablauf ist sonst gleich: Handshake, ECDH, Challenge, Proof mit dem **gleichen Device Key**.
- Das Terminal prüft: Ist die Türe zu? Gehört der Proof zum Device Key des Check-ins?
- Dann speichert es Event #43, verriegelt und gibt einen signierten Receipt #43.
- Online setzt das Backend das Booking auf `COMPLETED`, danach kann die Rechnung erstellt werden.

Das **Terminal** kann den Check-out ohne eigene Internetverbindung prüfen. **Lenas Smartphone muss zum Start des Check-outs online sein.** Ein neues Check-out-Ticket wird trotzdem nicht benötigt. Der Receipt wird sofort online hochgeladen; bei einer nachträglichen Unterbrechung bleibt das Event auf dem Terminal erhalten.

---

## 7. Was genau ausgetauscht wird

| # | Von → An | Nachricht | Inhalt | Geschützt durch |
|---|---|---|---|---|
| 1 | App → Backend | `POST /bookings/1234/tickets` | Device ID | HTTPS + JWT |
| 2 | Backend → App | Antwort | Ticket, Terminal Public Key, Terminal Update | **Signatur Backend Key** + HTTPS |
| 3 | App → Terminal | `HELLO` | Ephemeral Public Key, Nonce | – (nichts Geheimes) |
| 4 | Terminal → App | `HELLO_ACK` | Ephemeral Public Key, Nonce, Terminal ID | **Signatur Terminal Key** |
| – | ab hier | | alles verschlüsselt mit Counter | **AES-GCM Session Keys** |
| 5 | App → Terminal | `SYNC` | Terminal Update | Signatur Backend Key |
| 6 | Terminal → App | `SYNC_RESULT` | Uhrstatus, bis zu 3 offene Receipts | Signatur Terminal Key (Receipts) |
| 7 | App → Terminal | `AUTH_REQ` | Operation ID, CHECK_IN, Ticket | Signatur Backend Key (Ticket) |
| 8 | Terminal → App | `CHALLENGE` | 32 Zufalls-Bytes | – |
| 9 | App → Terminal | `PROOF` | Signatur über Challenge + Session | **Signatur Device Key** |
| 10 | Terminal → App | `RESULT` | Receipt #42 | **Signatur Terminal Key** |
| 11 | App → Backend | `POST /terminal-receipts` | Receipt #42 | Signatur Terminal Key + HTTPS |
| 12 | Backend → App | Antwort | Terminal Update: Ack #42, Zeit | Signatur Backend Key + HTTPS |

---

## 8. Warum Max scheitert

| Max versucht … | Warum es nicht klappt | Schutz |
|---|---|---|
| mitzulesen | Nach dem Handshake ist alles verschlüsselt. | AES-GCM |
| ein falsches Terminal 7 aufzustellen | Er kann den Handshake nicht mit dem Terminal Key signieren. | Signatur im `HELLO_ACK` |
| Lenas Ticket zu kopieren | Er hat Lenas Device Private Key nicht. | Challenge-Response |
| ein eigenes Ticket für Lenas Booking zu holen | Das Backend gibt Tickets nur dem Owner des Bookings. | Backend-Prüfung |
| ein Ticket selbst zu erstellen | Er hat den Backend Private Key nicht. | Signatur Backend Key |
| eine aufgenommene Verbindung erneut abzuspielen | Neue Ephemeral Keys, neue Challenge, die `jti` ist schon benutzt. | Replay-Schutz |
| eine Nachricht unterwegs zu verändern | Der AES-GCM-Tag stimmt nicht mehr. | Integrität |
| die Zeit im Receipt zu ändern (billiger) | Die Signatur des Terminal Keys stimmt nicht mehr. | Signatur Terminal Key |
| mit seinem Handy für Lena auszuchecken | Es ist nicht der Device Key vom Check-in. | gespeicherter Device Public Key |
| die Uhr-Batterie zu entfernen, damit ein altes Ticket wieder gilt | Das Terminal erkennt den Rücksprung (`lastSeenTime`) und nimmt keine Check-ins an, bis ein signiertes Terminal Update kommt. | Rollback Guard |

---

## 9. Wenn etwas schiefgeht

- **Die Verbindung bricht genau beim Öffnen ab.** Die App weiss nicht, ob das Event gespeichert wurde. Sie schickt beim nächsten Verbinden ein `QUERY` mit **derselben Operation ID**. Das Terminal gibt den gespeicherten Receipt nochmals heraus oder antwortet `NOT_FOUND`, also «nichts passiert». Ein doppelter Check-in ist so ausgeschlossen.
- **Lenas Handy geht kaputt oder verliert Internet nach dem Check-in.** Das Terminal behält jeden Receipt, bis ein signiertes Ack vom Backend kommt. Ein anderes **online verbundenes** Handy kann die offenen Receipts aus `SYNC_RESULT` sofort hochladen. Die App benötigt dazu keine eigene persistente Receipt-Datenbank.
- **Lena vergisst den Check-out.** 15 Minuten nach Booking-Ende gilt der Loan als überfällig. Bei der nächsten gültigen Check-in mit geschlossener Türe erstellt das Terminal ein `AUTO_END`-Event für Lena und meldet den Fall dem Admin.
- **Lenas Handy wird gestohlen.** Sie sperrt das Device im Web. Danach bekommt es keine neuen Tickets. Ein bereits ausgestelltes Ticket bleibt bis zu seinem Ablauf höchstens 30 Minuten gültig. Das Terminal kann einen laufenden Loan weiterhin mit dem ursprünglich registrierten Device Key auschecken; die App benötigt dafür dennoch Internet zum Start.

---

## 10. Was wir bewusst nicht verhindern

**Relay-Angriff:** Max und ein Komplize leiten die BLE-Signale live weiter, zum Beispiel von Lenas Handy in der Bibliothek zum Terminal im Keller. Max muss dafür nichts lesen oder ändern, nur weiterreichen. Das verhindert auch Verschlüsselung nicht. 2022 wurde damit sogar der Tesla Model 3 geöffnet, obwohl seine Verbindung verschlüsselt war. Für unser Projekt liegt das ausserhalb des Umfangs. Wir dokumentieren es als bekannte Grenze.

**Vergleich mit echten Produkten:**

| Produkt | Verfahren | Ergebnis |
|---|---|---|
| Nuki Smart Lock | Key Exchange (Curve25519) + verschlüsselte Nachrichten | gleiches Muster wie bei uns |
| Tesla Phone Key | ECDH + 128-Bit Session Key + Counter + Challenge | fast identisch mit unserem Ablauf |
| Tapplock (2018) | Key aus der öffentlichen MAC-Adresse abgeleitet, immer gleiche Daten | in unter 2 Sekunden geöffnet |
| DEF CON 2016, 16 Schlösser | teils Passwort im Klartext | 12 von 16 geknackt |

---

## 11. Begriffe

| Begriff | Bedeutung |
|---|---|
| Private Key | geheimer Teil eines Key Pairs, erstellt Signaturen, verlässt nie das Gerät |
| Public Key | öffentlicher Teil, verifiziert Signaturen und darf verteilt werden |
| Signatur | beweist, wer eine Nachricht erstellt hat und dass sie unverändert ist |
| Verschlüsselung (AES-GCM) | macht Nachrichten für Dritte unlesbar und erkennt Veränderungen |
| ECDH | Key Exchange: zwei Seiten berechnen ein gemeinsames Geheimnis, ohne es zu senden |
| Ephemeral Key | Key Pair, das nur für eine Verbindung existiert |
| HKDF | leitet aus dem Shared Secret die Session Keys ab |
| Session Key | Schlüssel für die Verschlüsselung einer einzigen Verbindung |
| Nonce | Zufallszahl, die nur einmal verwendet wird |
| Counter | fortlaufende Nummer pro Nachricht, gegen Replay und Vertauschen |
| Ticket (JWS) | vom Backend signierte Erlaubnis, höchstens 30 Minuten gültig, an einen Device Key gebunden |
| `jti` | eindeutige Ticket-ID, wird vom Terminal nur einmal akzeptiert |
| Challenge / Proof | Zufallsfrage des Terminals / signierte Antwort mit dem Device Key |
| Receipt | vom Terminal signierter Beleg über ein Event (CHECK_IN, CHECK_OUT, AUTO_END) |
| Event Number (`en`) | fortlaufende Nummer jedes Events pro Terminal |
| Operation ID (`op`) | Nummer einer Aktion, damit eine Wiederholung nie doppelt zählt |
| Terminal Update | vom Backend signiert: Ack der Receipts + aktuelle Zeit |
| Provisioning | einmalige Einrichtung des Terminals mit IDs und Backend Public Key |
| Relay | live Weiterleiten von Funksignalen über eine Distanz |
