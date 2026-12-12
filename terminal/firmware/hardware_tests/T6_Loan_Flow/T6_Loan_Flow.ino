// T6 - Complete loan flow of the lending box "Lending Station 01" (version V16)
// The app (BLE) is replaced here by commands typed in the Serial Monitor.
// Set the Serial Monitor to 115200 baud and line ending "Newline". Every command is a whole line.
// A line that contains anything other than printable ASCII (e.g. NUL, tab, escape, umlaut) is dropped as a whole:
//   a = borrow (CHECK_IN)      r = return (CHECK_OUT)      s = status      h = help
//   v = verbose on/off: also reports servo, light and buzzer (lines with "[v]"); off after every start
// Service commands (only in the matching storage state):
//   INIT EMPTY       only in "NOT INITIALIZED": creates the state "no loan"
//   MIGRATE CONFIRM  only in "LEGACY STATE FOUND": takes over the displayed state from V9/V10
//   TEST ERROR       only in "OK": simulates a storage error so that the error case can be tested. RAM only,
//                    nothing is stored. A restart (unplug and replug USB) clears it.
//                    For the USB test only: the Bluetooth firmware must not let the app send this.
// Libraries: ESP32Servo, RTClib (Adafruit). nvs.h is part of the ESP32 board package.
//
// History:
//   V13: added command v (verbose messages).
//   V14: locking aborts on the first HIGH sample, the latch moves back to released. The [v] servo message comes
//        after the move.
//   V15: added service command TEST ERROR (not listed by the help command h).
//   V16: translated to English. The return command is now r (was z) and TEST FEHLER is now TEST ERROR.
//        Flow, pins and storage (namespace "ausleihbox", keys "loan_v11" and "loan") are unchanged, so a box
//        that ran V11 to V15 keeps its state.
//
// Rules:
//  * CHECK_IN: store first (with commit and read-back), then release the latch. Green + 1 beep (0.5 s).
//  * The latch stays released during the loan. Closing the door alone does NOT lock.
//  * CHECK_OUT: only with an active loan AND a closed door. Then store (with read-back) and lock.
//    The latch locks only if D2 is LOW right before the servo command and at every sample until the end of the
//    move. The first HIGH sample aborts: the servo moves straight back to released, red + 2 beeps, "no loan"
//    stays stored, and the box locks automatically once the door has been closed for 500 ms (then green + beep).
//    The same applies to every automatic lock.
//  * Restart: loan stored -> latch released. No loan -> lock once the door is steadily closed.
//  * Storage: only a valid value that was read (0xA5 or 0x5A) enables operation. Every open, read, type, value,
//    write, commit or read-back error blocks all actions and all latch moves (orange + 3 short beeps).
//    A read error never triggers a write. The NVS partition is never erased automatically.
//  * Door contact: read about every 5 ms in the main loop and about every 2 ms while beeping and while the latch
//    moves. A HIGH sample counts as "open" at once. "Closed" needs every sample of at least the last 500 ms to be
//    LOW. Pulses shorter than the gap between two samples are not reliably caught. Every USB print can widen that
//    gap, so nothing is printed between the last read of D2 and the lock command, nor during that move.
//    "Door OPEN" is reported there only once the servo has already been told to move back to released.
//  * The automatic lock after a start is decided from the current state (servicePendingLock), not from the moment
//    the door closes. Reading the contact (updateDoor, doorSample) never moves the latch. Only the latch move
//    itself (moveLatch) sends the servo back to released when it reads HIGH while locking.
//
// Tools -> Pin Numbering: "By GPIO number (legacy)" (otherwise compiling stops with an error message).
//
// Enter LOCK_ANGLE and RELEASE_ANGLE from T5!

#include <ESP32Servo.h>
#include <Wire.h>
#include <RTClib.h>
#include <nvs.h>

// On the ESP32-S3, ESP32Servo drives the servo through the MCPWM unit and passes the pin number on unchanged.
// That is why Tools -> Pin Numbering must be "By GPIO number (legacy)" (then D9 = GPIO18).
#if defined(BOARD_HAS_PIN_REMAP) && !defined(BOARD_USES_HW_GPIO_NUMBERS)
#error "Select Tools -> Pin Numbering -> 'By GPIO number (legacy)': otherwise ESP32Servo drives the wrong pin"
#endif

const int PIN_DOOR = D2;
const int PIN_BUZZER = D3;
const int PIN_SERVO = D9;

int LOCK_ANGLE = 100;    // <- value from T5 ("LOCKED")
int RELEASE_ANGLE = 10;  // <- value from T5 ("RELEASED")

const unsigned long DOOR_STABLE_MS = 500;   // D2 must stay LOW this long before the door counts as closed
const unsigned long MOVE_MS = 600;          // time for the quarter turn

// ---------------------------------------------------------------- Storage: keys and values
// The names are German on purpose: they are the ones earlier versions stored, so they must not change.
const char *NVS_NS = "ausleihbox";
const char *KEY_NEW = "loan_v11";           // since V11: only 0xA5 or 0x5A
const char *KEY_OLD = "loan";               // V9 (0/1) and V10 (0x5A/0xA5): only read, never changed
const uint8_t LOAN_YES = 0xA5, LOAN_NO = 0x5A;

enum StoreState : uint8_t {
  ST_OK,             // valid state read, or written and read back
  ST_UNINIT,         // both keys verifiably missing -> INIT EMPTY
  ST_LEGACY,         // only the old key, with a valid value -> MIGRATE CONFIRM
  ST_ERR_OPEN,       // storage could not be opened
  ST_ERR_READ,       // read error (error code in the status)
  ST_ERR_TYPE,       // new key has a type other than u8
  ST_ERR_VALUE,      // new key: the byte is neither 0xA5 nor 0x5A
  ST_ERR_OLD_TYPE,   // old key has a type other than u8
  ST_ERR_OLD_VALUE,  // old key: the byte is none of 0, 1, 0x5A, 0xA5
  ST_ERR_WRITE,      // nvs_set_u8 failed
  ST_ERR_COMMIT,     // nvs_commit failed
  ST_ERR_VERIFY,     // read-back failed or read a different value
  ST_ERR_TEST        // only with TEST ERROR: simulated error, RAM only, a restart clears it
};
// Result of a read. Declared before the first function because the Arduino IDE inserts its prototypes there.
enum ReadResult : uint8_t { RD_OK, RD_NOT_FOUND, RD_WRONG_TYPE, RD_ERROR };

const char *storeStateName(StoreState s) {
  switch (s) {
    case ST_OK: return "OK";
    case ST_UNINIT: return "NOT INITIALIZED (command: INIT EMPTY)";
    case ST_LEGACY: return "LEGACY STATE FOUND (command: MIGRATE CONFIRM)";
    case ST_ERR_OPEN: return "ERROR: storage cannot be opened";
    case ST_ERR_READ: return "ERROR: read error";
    case ST_ERR_TYPE: return "ERROR: loan_v11 has the wrong type";
    case ST_ERR_VALUE: return "ERROR: loan_v11 has an invalid value";
    case ST_ERR_OLD_TYPE: return "ERROR: old key loan has the wrong type";
    case ST_ERR_OLD_VALUE: return "ERROR: old key loan has an invalid value";
    case ST_ERR_WRITE: return "ERROR: write failed";
    case ST_ERR_COMMIT: return "ERROR: commit failed";
    case ST_ERR_VERIFY: return "ERROR: read-back failed or wrong value";
    case ST_ERR_TEST: return "ERROR: test (RAM only, a restart clears it)";
  }
  return "?";
}

Servo servo;
RTC_DS3231 rtc;
bool rtcOk = false;

StoreState storeState = ST_ERR_READ;   // blocked until the first successful read
esp_err_t storeErr = ESP_OK;           // last NVS error code
int storeRaw = -1;                     // last byte read (-1 = none)
bool legacyLoan = false;               // detected legacy state (valid only with ST_LEGACY)

bool loan = false;                     // stored state: is a loan active?
int latchPos = -1;                     // -1 unknown, 0 released, 1 locked
bool latchBusy = false;                // is a latch move running?
bool pendingLock = false;              // lock once the door is steadily closed (only without a loan)
bool confirmOnLock = false;            // after an unfinished return: green + beep when it locks
int doorStable = HIGH;                 // debounced state: LOW = closed, HIGH = open
bool doorLowValid = false;             // is a LOW phase running?
unsigned long doorLowSince = 0;        // start of the current LOW phase
bool ledTimed = false;
unsigned long ledOffAt = 0;
bool verbose = false;                  // command v: also report servo, light and buzzer; off after every start

// ---------------------------------------------------------------- Forward declarations
void updateDoor();
void doorSample(int r);
void servicePendingLock();
void printStoreState();
void startOperation();
bool detail();

// ---------------------------------------------------------------- Output
void led(char c) {          // 'r' red, 'g' green, 'o' orange, 'b' blue, 'x' off (the LED is active LOW)
  bool r = (c == 'r' || c == 'o'), g = (c == 'g' || c == 'o'), b = (c == 'b');
  digitalWrite(LED_RED, r ? LOW : HIGH);
  digitalWrite(LED_GREEN, g ? LOW : HIGH);
  digitalWrite(LED_BLUE, b ? LOW : HIGH);
}
// Waits and keeps reading the door contact meanwhile. Never moves the latch.
void wait(unsigned long ms) { unsigned long t0 = millis(); while (millis() - t0 < ms) { updateDoor(); delay(2); } }
void beep(int ms) { digitalWrite(PIN_BUZZER, HIGH); wait(ms); digitalWrite(PIN_BUZZER, LOW); }
// 'k' accepted, 'n' rejected, 'e' storage/technical error, 'u' clock missing (the flow runs anyway)
// Rhythm modelled on contactless card terminals (EMV): accepted 1 tone of 0.5 s, rejected 2 tones of 0.2 s with a
// 0.2 s pause, technical error 3 tones of 0.2 s (the active buzzer has a fixed pitch, so only the rhythm differs).
void feedback(char kind) {
  if (detail()) Serial.println(kind == 'k' ? "Light green, buzzer D3: 1 x 500 ms"
                             : kind == 'n' ? "Light red, buzzer D3: 2 x 200 ms with 200 ms pause"
                             : kind == 'u' ? "Light blue (clock missing), no tone"
                             : "Light orange, buzzer D3: 3 x 200 ms with 200 ms pause");
  if (kind == 'k')      { led('g'); beep(500); }
  else if (kind == 'n') { led('r'); beep(200); wait(200); beep(200); }
  else if (kind == 'u') { led('b'); }
  else                  { led('o'); beep(200); wait(200); beep(200); wait(200); beep(200); }
  ledTimed = true; ledOffAt = millis() + 2500;
}
String stamp() { return rtcOk ? rtc.now().timestamp(DateTime::TIMESTAMP_FULL) : String("--:--:--"); }
void logEvent(const char *e) { Serial.print(stamp()); Serial.print("  "); Serial.println(e); }
// Extra message, only with command v: timestamp as in logEvent(), then "[v] "; the caller prints the text after it.
bool detail() { if (!verbose) return false; Serial.print(stamp()); Serial.print("  [v] "); return true; }

// ---------------------------------------------------------------- Storage: read

// A typed read that did not find the key as u8: does it show another type (-> wrong type), a real error,
// or "not there either"?
ReadResult classifyProbe(esp_err_t e, esp_err_t &err) {
  if (e == ESP_OK || e == ESP_ERR_NVS_TYPE_MISMATCH) return RD_WRONG_TYPE;
  if (e != ESP_ERR_NVS_NOT_FOUND) { err = e; return RD_ERROR; }
  return RD_NOT_FOUND;
}

// Reads one byte and tells apart: read / verifiably missing / other type / read error.
ReadResult readU8(nvs_handle_t h, const char *key, uint8_t &out, esp_err_t &err) {
  err = nvs_get_u8(h, key, &out);
  if (err == ESP_OK) return RD_OK;
  if (err == ESP_ERR_NVS_TYPE_MISMATCH) return RD_WRONG_TYPE;
  if (err != ESP_ERR_NVS_NOT_FOUND) return RD_ERROR;
  // esp-idf looks up key AND type: check whether the key exists with another type
  int8_t i8; uint16_t u16; int16_t i16; uint32_t u32; int32_t i32; uint64_t u64; int64_t i64; size_t len = 0;
  ReadResult r;
  if ((r = classifyProbe(nvs_get_i8(h, key, &i8), err)) != RD_NOT_FOUND) return r;
  if ((r = classifyProbe(nvs_get_u16(h, key, &u16), err)) != RD_NOT_FOUND) return r;
  if ((r = classifyProbe(nvs_get_i16(h, key, &i16), err)) != RD_NOT_FOUND) return r;
  if ((r = classifyProbe(nvs_get_u32(h, key, &u32), err)) != RD_NOT_FOUND) return r;
  if ((r = classifyProbe(nvs_get_i32(h, key, &i32), err)) != RD_NOT_FOUND) return r;
  if ((r = classifyProbe(nvs_get_u64(h, key, &u64), err)) != RD_NOT_FOUND) return r;
  if ((r = classifyProbe(nvs_get_i64(h, key, &i64), err)) != RD_NOT_FOUND) return r;
  if ((r = classifyProbe(nvs_get_str(h, key, NULL, &len), err)) != RD_NOT_FOUND) return r;
  if ((r = classifyProbe(nvs_get_blob(h, key, NULL, &len), err)) != RD_NOT_FOUND) return r;
  err = ESP_ERR_NVS_NOT_FOUND;
  return RD_NOT_FOUND;
}

void setStore(StoreState s, esp_err_t e) { storeState = s; storeErr = e; }

// Reads the state from storage and never writes. The result is in storeState (and loan or legacyLoan).
void loadState() {
  nvs_handle_t h;
  esp_err_t e = nvs_open(NVS_NS, NVS_READONLY, &h);
  if (e == ESP_ERR_NVS_NOT_FOUND) { storeRaw = -1; setStore(ST_UNINIT, e); return; }   // namespace never created
  if (e != ESP_OK) { setStore(ST_ERR_OPEN, e); return; }
  uint8_t v = 0; esp_err_t re = ESP_OK;
  ReadResult r = readU8(h, KEY_NEW, v, re);
  if (r == RD_OK) {
    storeRaw = v;
    if (v == LOAN_YES || v == LOAN_NO) { loan = (v == LOAN_YES); setStore(ST_OK, ESP_OK); }
    else setStore(ST_ERR_VALUE, ESP_OK);
  } else if (r == RD_WRONG_TYPE) setStore(ST_ERR_TYPE, re);
  else if (r == RD_ERROR) setStore(ST_ERR_READ, re);
  else {
    // new key verifiably missing: only now look at the old key
    r = readU8(h, KEY_OLD, v, re);
    if (r == RD_OK) {
      storeRaw = v;
      if (v == 0 || v == LOAN_NO)       { legacyLoan = false; setStore(ST_LEGACY, ESP_OK); }
      else if (v == 1 || v == LOAN_YES) { legacyLoan = true;  setStore(ST_LEGACY, ESP_OK); }
      else setStore(ST_ERR_OLD_VALUE, ESP_OK);
    } else if (r == RD_WRONG_TYPE) setStore(ST_ERR_OLD_TYPE, re);
    else if (r == RD_ERROR) setStore(ST_ERR_READ, re);
    else { storeRaw = -1; setStore(ST_UNINIT, ESP_ERR_NVS_NOT_FOUND); }
  }
  nvs_close(h);
}

// ---------------------------------------------------------------- Storage: write with commit and read-back
bool writeVerified(const char *key, uint8_t value) {
  nvs_handle_t h;
  esp_err_t e = nvs_open(NVS_NS, NVS_READWRITE, &h);
  if (e != ESP_OK) { setStore(ST_ERR_OPEN, e); return false; }
  e = nvs_set_u8(h, key, value);
  if (e != ESP_OK) { nvs_close(h); setStore(ST_ERR_WRITE, e); return false; }
  e = nvs_commit(h);
  nvs_close(h);
  if (e != ESP_OK) { setStore(ST_ERR_COMMIT, e); return false; }
  e = nvs_open(NVS_NS, NVS_READONLY, &h);          // read back with a new, read-only handle
  if (e != ESP_OK) { setStore(ST_ERR_VERIFY, e); return false; }
  uint8_t back = 0;
  e = nvs_get_u8(h, key, &back);
  nvs_close(h);
  if (e != ESP_OK) { setStore(ST_ERR_VERIFY, e); return false; }
  if (back != value) { storeRaw = back; setStore(ST_ERR_VERIFY, ESP_OK); return false; }
  storeRaw = back;
  return true;
}

bool storeReady() { return storeState == ST_OK; }

// Stores the loan state. The RAM state changes only after a successful read-back.
bool saveLoan(bool v) {
  if (!storeReady()) return false;
  if (!writeVerified(KEY_NEW, v ? LOAN_YES : LOAN_NO)) {
    logEvent("ERROR: state not stored safely -> actions blocked");
    return false;
  }
  loan = v;
  return true;
}

// ---------------------------------------------------------------- Latch
// Moves the latch to the requested position and waits MOVE_MS. The door contact is read about every 2 ms meanwhile.
// While locking, the first HIGH sample aborts: the servo gets RELEASE_ANGLE at once (before the "Door OPEN"
// message), then the way back is awaited. The last sample is taken at the end of the move.
// The [v] message comes only afterwards, so that no print delays the sampling during the move.
// true = position as requested; false = not moved (blocked) or locking aborted, latch released.
// The real latch position is not measured.
bool moveLatch(bool lock) {
  if (latchBusy || !storeReady()) return false;   // never nested, never without a valid storage state
  latchBusy = true;
  int angle = lock ? LOCK_ANGLE : RELEASE_ANGLE;
  bool aborted = false;
  servo.attach(PIN_SERVO, 500, 2400);
  servo.write(angle);
  unsigned long t0 = millis(), dt = 0;
  do {
    delay(2);
    dt = millis() - t0;
    int r = digitalRead(PIN_DOOR);
    if (lock && r == HIGH) { servo.write(RELEASE_ANGLE); aborted = true; }   // straight back to released
    doorSample(r);                                 // report only afterwards ("Door OPEN")
  } while (!aborted && dt < MOVE_MS);
  if (aborted) wait(MOVE_MS);                      // await the way back, keep reading the door contact
  servo.detach();             // no PWM signal afterwards: no constant pushing, no humming. The servo stays on 5 V.
  latchPos = (lock && !aborted) ? 1 : 0;
  latchBusy = false;
  if (detail()) {
    if (aborted) Serial.printf("Servo D9 -> %d degrees (lock), aborted after %lu ms -> %d degrees (release), %lu ms, then signal off\n",
                               LOCK_ANGLE, dt, RELEASE_ANGLE, MOVE_MS);
    else Serial.printf("Servo D9 -> %d degrees (%s), %lu ms, then signal off\n", angle, lock ? "lock" : "release", MOVE_MS);
  }
  return !aborted;
}

// ---------------------------------------------------------------- Door contact
// Reads the contact once and updates the debounced state. Never moves the latch.
void updateDoor() { doorSample(digitalRead(PIN_DOOR)); }

// Updates the debounced state with a sample r of D2 that was already read. Never moves the latch.
void doorSample(int r) {
  unsigned long now = millis();
  if (r == HIGH) {                               // open: counts at once
    doorLowValid = false;
    if (doorStable != HIGH) { doorStable = HIGH; logEvent("Door OPEN (D2 = HIGH)"); }
  } else {                                       // LOW: must be measured for 500 ms without a break
    if (!doorLowValid) { doorLowValid = true; doorLowSince = now; }
    if (doorStable != LOW && now - doorLowSince >= DOOR_STABLE_MS) {
      doorStable = LOW;
      logEvent("Door CLOSED (D2 LOW for 500 ms)");
    }
  }
}

bool doorClosedNow() { return digitalRead(PIN_DOOR) == LOW && doorStable == LOW; }

// Locks only if the door is steadily closed and D2 stays LOW at every sample until the end of the latch move.
// D2 is read one last time right before the servo command, with no print in between. If an open door is read
// during the move, the latch moves straight back to released (otherwise it would block the hook with the door
// open). A new attempt follows only once the door has been closed for 500 ms again (servicePendingLock).
// true = locked, the door was closed at every sample. The real latch position is not measured.
bool lockIfStillClosed() {
  if (latchBusy || !storeReady()) return false;
  int r = digitalRead(PIN_DOOR);                 // last sample before the servo command
  doorSample(r);                                 // HIGH also restarts the 500 ms debounce
  if (r != LOW || doorStable != LOW) return false;
  if (moveLatch(true)) return true;
  logEvent("Door opened while locking -> latch released again");
  return false;
}

// Decides from the current state whether to lock now (not from an edge event).
// pendingLock stays set until the box has really locked with the door closed.
void servicePendingLock() {
  if (!pendingLock || !storeReady() || loan || latchBusy) return;
  updateDoor();
  if (!doorClosedNow()) return;
  logEvent("No loan, door steadily closed -> locking");
  if (!lockIfStillClosed()) return;              // door opened: try again once it is steadily closed
  pendingLock = false;
  logEvent("Latch locked");
  if (confirmOnLock) { confirmOnLock = false; logEvent("Return completed"); feedback('k'); }
}

// ---------------------------------------------------------------- Start of operation (after restart, INIT EMPTY or MIGRATE CONFIRM)
void startOperation() {
  pendingLock = !loan;                           // need to lock, from the stored state
  if (loan) {
    moveLatch(false);
    logEvent("Loan active -> latch released");
    return;
  }
  wait(DOOR_STABLE_MS + 10);                     // watch the door
  if (doorClosedNow()) { servicePendingLock(); return; }
  moveLatch(false);                              // door open: release so that it can be closed
  logEvent("No loan, door open -> locks once it has been closed for 500 ms");
  servicePendingLock();                          // in case the door is already steadily closed after the move
}

// ---------------------------------------------------------------- Actions
void checkIn() {
  if (!storeReady()) { logEvent("Storage not ready -> blocked"); printStoreState(); feedback('e'); return; }
  if (loan)          { logEvent("CHECK_IN rejected: the device is already on loan"); feedback('n'); return; }
  if (!saveLoan(true)) { printStoreState(); feedback('e'); return; }   // store and read back first ...
  logEvent("CHECK_IN stored and read back");
  pendingLock = false; confirmOnLock = false;
  moveLatch(false);                                                    // ... then release
  logEvent("Latch released - the door can be opened");
  feedback('k');
}

void checkOut() {
  if (!storeReady())    { logEvent("Storage not ready -> blocked"); printStoreState(); feedback('e'); return; }
  if (!loan)            { logEvent("CHECK_OUT rejected: no active loan"); feedback('n'); return; }
  updateDoor();
  if (!doorClosedNow()) { logEvent("CHECK_OUT rejected: the door is not (steadily) closed"); feedback('n'); return; }
  if (!saveLoan(false)) { printStoreState(); feedback('e'); return; }
  logEvent("CHECK_OUT stored and read back");
  pendingLock = true;                            // "no loan" from now on: lock once the door is steadily closed
  if (lockIfStillClosed()) {                     // door checked again after storing and after the move
    pendingLock = false;
    logEvent("Latch locked - return completed");
    feedback('k');
    return;
  }
  confirmOnLock = true;
  logEvent("Return stored, but door open -> NOT locked. Close the door: locks once it has been closed for 500 ms");
  feedback('n');
}

void initEmpty() {
  if (storeState != ST_UNINIT) { logEvent("INIT EMPTY not possible: only in state NOT INITIALIZED"); feedback('n'); return; }
  loadState();                                   // read again right before: both keys must be missing
  if (storeState != ST_UNINIT) { logEvent("INIT EMPTY aborted: the storage state has changed"); printStoreState(); feedback('e'); return; }
  if (!writeVerified(KEY_NEW, LOAN_NO)) { logEvent("INIT EMPTY failed -> blocked"); printStoreState(); feedback('e'); return; }
  loan = false; setStore(ST_OK, ESP_OK);
  logEvent("First start-up: state 'no loan' created and read back");
  feedback('k');
  startOperation();
}

void migrateConfirm() {
  if (storeState != ST_LEGACY) { logEvent("MIGRATE CONFIRM not possible: only in state LEGACY STATE FOUND"); feedback('n'); return; }
  bool want = legacyLoan; int raw = storeRaw;
  loadState();                                   // read again: the legacy state must be unchanged
  if (storeState != ST_LEGACY || legacyLoan != want || storeRaw != raw) {
    logEvent("MIGRATE CONFIRM aborted: the storage state has changed"); printStoreState(); feedback('e'); return;
  }
  if (!writeVerified(KEY_NEW, want ? LOAN_YES : LOAN_NO)) { logEvent("MIGRATE CONFIRM failed -> blocked"); printStoreState(); feedback('e'); return; }
  loan = want; setStore(ST_OK, ESP_OK);          // the old key stays unchanged
  logEvent(want ? "Legacy state taken over: loan active" : "Legacy state taken over: no loan");
  feedback('k');
  startOperation();
}

// Service command TEST ERROR: afterwards the box behaves as with a real storage error. a and r are rejected
// (orange + 3 beeps) and no latch moves, not even the automatic lock. Only storeState in RAM changes, nothing is
// ever written. The only way back is a restart: then T6 reads the state as always.
void testError() {
  if (storeState != ST_OK || latchBusy) { logEvent("TEST ERROR not possible: only in state OK"); feedback('n'); return; }
  setStore(ST_ERR_TEST, ESP_OK);
  logEvent("TEST ERROR: error case simulated, nothing stored. To clear: restart (unplug and replug USB)");
  printStoreState();
  feedback('e');
}

void printStoreState() {
  Serial.print("Storage:   "); Serial.println(storeStateName(storeState));
  if (storeErr != ESP_OK) Serial.printf("           error code 0x%X (%s)\n", (unsigned)storeErr, esp_err_to_name(storeErr));
  if (storeRaw >= 0) Serial.printf("           byte read 0x%02X\n", (unsigned)storeRaw);
  if (storeState == ST_LEGACY)
    Serial.printf("           legacy state (key loan): %s -> to take it over send exactly 'MIGRATE CONFIRM'\n",
                  legacyLoan ? "LOAN ACTIVE" : "NO LOAN");
  if (storeState == ST_UNINIT)
    Serial.println("           No stored state. Only for a new device: send exactly 'INIT EMPTY'");
}

void status() {
  Serial.println("----- Status -----");
  if (storeReady()) { Serial.print("Loan:      "); Serial.println(loan ? "active" : "none"); }
  else Serial.println("Loan:      unknown (storage not ready)");
  Serial.print("Latch:     "); Serial.println(latchPos == 1 ? "locked" : (latchPos == 0 ? "released" : "unknown (not moved since start)"));
  Serial.print("Door:      "); Serial.println(doorClosedNow() ? "closed (D2 LOW for 500 ms)" : "open or not yet steadily closed");
  Serial.print("Lock once closed: "); Serial.println(pendingLock ? "yes" : "no");
  Serial.print("Clock:     "); Serial.println(rtcOk ? stamp() : String("not found"));
  Serial.print("Verbose:   "); Serial.println(verbose ? "on" : "off");
  printStoreState();
}

void help() {
  Serial.println("Commands (one whole line each): a = borrow, r = return, s = status, v = verbose on/off, h = help");
  Serial.println("Service: INIT EMPTY (only NOT INITIALIZED), MIGRATE CONFIRM (only LEGACY STATE FOUND)");
}

// ---------------------------------------------------------------- Serial commands, line by line
char lineBuf[24];
uint8_t lineLen = 0;
bool lineOverflow = false;
bool lineInvalid = false;              // the line contains a forbidden character -> drop the whole line

void handleCommand(char *cmd) {
  while (*cmd == ' ') cmd++;                                   // ignore leading and trailing spaces
  int n = strlen(cmd); while (n > 0 && cmd[n - 1] == ' ') cmd[--n] = 0;
  if (n == 0) return;
  if (!strcmp(cmd, "a")) checkIn();
  else if (!strcmp(cmd, "r")) checkOut();
  else if (!strcmp(cmd, "s")) status();
  else if (!strcmp(cmd, "h") || !strcmp(cmd, "?")) help();
  else if (!strcmp(cmd, "v")) {
    verbose = !verbose;
    logEvent(verbose ? "Verbose on: servo, light and buzzer are reported (v = off)" : "Verbose off (v = on)");
  }
  else if (!strcmp(cmd, "INIT EMPTY")) initEmpty();
  else if (!strcmp(cmd, "MIGRATE CONFIRM")) migrateConfirm();
  else if (!strcmp(cmd, "TEST ERROR")) testError();            // not in the help, see the header (V15)
  else { Serial.print("Unknown command (nothing done): "); Serial.println(cmd); }
}

void serviceSerial() {
  while (Serial.available() > 0) {
    int c = Serial.read();
    if (c < 0) break;
    if (c == '\r' || c == '\n') {
      if (lineOverflow) logEvent("Input too long -> dropped");
      else if (lineInvalid) logEvent("Input with a forbidden character -> whole line dropped");
      else if (lineLen > 0) { lineBuf[lineLen] = 0; handleCommand(lineBuf); }
      lineLen = 0; lineOverflow = false; lineInvalid = false;
    } else if (c < 0x20 || c > 0x7E) lineInvalid = true;   // printable ASCII only; a NUL would cut the line short
    else if (lineLen < sizeof(lineBuf) - 1) lineBuf[lineLen++] = (char)c;
    else lineOverflow = true;
  }
}

// ---------------------------------------------------------------- Start
void setup() {
  Serial.begin(115200);
  pinMode(PIN_DOOR, INPUT_PULLUP);
  pinMode(PIN_BUZZER, OUTPUT); digitalWrite(PIN_BUZZER, LOW);
  pinMode(LED_RED, OUTPUT); pinMode(LED_GREEN, OUTPUT); pinMode(LED_BLUE, OUTPUT);
  led('x');
  ESP32PWM::allocateTimer(0);
  servo.setPeriodHertz(50);
  delay(1500);
  Serial.println("T6 lending box - loan flow (V16)");

  Wire.begin();
  rtcOk = rtc.begin();
  if (!rtcOk) { Serial.println("DS3231 clock not found (only the timestamps are missing, the flow runs)"); feedback('u'); }

  loadState();                                   // read only
  printStoreState();
  if (storeReady()) startOperation();
  else { Serial.println("No actions and no latch moves until the storage state is resolved."); feedback('e'); }
  help();
}

void loop() {
  updateDoor();
  serviceSerial();
  servicePendingLock();
  if (ledTimed && (long)(millis() - ledOffAt) >= 0) { led('x'); ledTimed = false; if (detail()) Serial.println("Light off"); }
  delay(5);
}
