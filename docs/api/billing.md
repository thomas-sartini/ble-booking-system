# Abrechnung (D-S10, FR-06.01–06.05)

Eine Buchung im Endstatus COMPLETED oder NO_SHOW erzeugt höchstens eine Rechnung; `booking_id` ist eindeutig und ein zweites Event wird ignoriert. CANCELLED-Buchungen werden nicht berechnet. Die Rechnungsnummer lautet `RE-<Jahr>-<6-stellige Sequenz>`, der Status beginnt als DUE und die Rechnung ist 30 Tage nach Erstellung fällig.

Rechnungsdatum, Fälligkeit und Jahr der Rechnungsnummer werden nach `Europe/Zurich` bestimmt. Ergibt die Abrechnung CHF 0.00, wird keine QR-Rechnung erstellt (QR-Bills benötigen mindestens CHF 0.01). Stattdessen wird `INVOICE_SKIPPED` mit `bookingId` und Grund `zero amount` auditiert; das BookingFinished-Event wird erfolgreich abgeschlossen.

NO_SHOW kostet 50 % des bei Buchung fixierten Preises. CHECK_OUT/AUTO_END berechnen die tatsächliche Nutzung von `actualStart` bis `min(actualEnd, gebuchtes Ende)` und runden angefangene 15 Minuten auf. Liegt `actualEnd` mehr als fünf Minuten nach dem gebuchten Ende, wird zusätzlich die Zeit ab dem gebuchten Ende mit Faktor 1.5 abgerechnet; angefangene Viertelstunden zählen vollständig. MISSING_CHECKOUT kostet den fixierten Buchungspreis plus CHF 50.00. Der Endbetrag wird auf CHF 0.05 mit HALF_UP gerundet.

Der Stundenpreis wird ausschließlich aus `lockedPrice` und der gebuchten Dauer abgeleitet, nie aus dem aktuellen Ressourcenpreis. Rechenparameter, Zeiten, Regelversion und Positionen samt Beträgen werden als JSON mit der Rechnung gespeichert. Beispiel bei einem gebuchten Preis von CHF 60 für eine Stunde: 6 Minuten Nutzung ergeben CHF 15.00; NO_SHOW bei CHF 100 ergibt CHF 50.00; MISSING_CHECKOUT bei CHF 100 ergibt CHF 150.00. Eine Überzeit von 6 Minuten nach dem gebuchten Ende wird als 15 Minuten zu 1.5 (CHF 22.50 bei CHF 60/Stunde) abgerechnet.

Das A4-PDF wird einmalig erzeugt und als BYTEA in der Datenbank gespeichert. Unten auf der Seite steht der Swiss QR-Bill-Zahlteil mit strukturierter Gläubigeradresse (Typ S, IG 2.3), normaler IBAN und SCOR-Referenz aus der Rechnungsnummer. Die Schuldneradresse bleibt leer. Gläubigerdaten stammen aus `APP_INVOICE_CREDITOR_NAME`, `_STREET`, `_HOUSE_NO`, `_POSTAL_CODE`, `_TOWN`, `_COUNTRY` und `_IBAN`; lokale Defaults sind BLE Booking System (Prototyp) und `CH93 0076 2011 6238 5295 7`.

Statuswechsel werden mit Zeitpunkt und Admin-ID gespeichert und als `INVOICE_STATUS_CHANGED` auditiert. Rechnungserstellung wird als `INVOICE_CREATED` auditiert. Bei Erstellung und Statuswechsel geht über den MailService asynchron nach dem Commit eine Mail mit Link auf `APP_WEB_BASE_URL/invoices` raus.

## Endpunkte

- `GET /invoices`: eigene Rechnungen, neueste zuerst.
- `GET /invoices/{id}`: eigene Rechnung (Admin darf alle lesen).
- `GET /invoices/{id}/pdf`: PDF (fremde Rechnungen liefern 404).
- `GET /admin/invoices?status=…&userId=…&page=…&size=…`: gefilterte, paginierte Übersicht (Admin).
- `PATCH /admin/invoices/{id}` mit `{ "status": "PAID" }`: Status setzen (Admin).

Die Rechnungsantworten enthalten `finalPrice` sowie `positions[].amount` und `positions[].rate` als Strings mit zwei
Dezimalstellen. Positionen haben die Felder `kind`, `label`, `quantityMinutes`, `rate` und `amount`. Die Antwort
enthält außerdem `resourceName`, `bookedStart`, `bookedEnd`, `actualStart`, `actualEnd` und `endReason`; die
Admin-Übersicht ergänzt `userName` und `userEmail`. Die Rechenparameter bleiben intern in `calculation_json` und
werden nicht als undurchsichtiger JSON-String über die Rechnungs-API ausgeliefert.

Status: `DUE`, `PENDING`, `PAID`. Statusänderungen werden samt Zeitpunkt und Akteur auditiert.
