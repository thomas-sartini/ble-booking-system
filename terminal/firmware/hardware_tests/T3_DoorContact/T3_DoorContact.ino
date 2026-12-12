// T3 - Door contact on D2 (via K6) and GND (via K5)
//
// Logic: the contact is normally open (NO): it closes when the magnet is near.
//        D2 uses the internal pull-up resistor, so D2 reads HIGH without a connection.
//   Door closed  -> magnet near -> contact closed -> D2 connected to GND -> LOW
//   Door open    -> contact open -> the pull-up pulls D2 up              -> HIGH
//   Cable off    -> same as open -> HIGH (safe: the box never takes the door for closed)
//
// Debouncing: a new state counts only after it has been stable for 300 ms.
// Expected: door closed = green LED and "CLOSED (D2 = LOW)", door open = red LED and
// "OPEN (D2 = HIGH)".
// Test: open the door slowly and measure the gap at which the state changes to OPEN.

const int PIN_DOOR = D2;
const unsigned long STABLE_MS = 300;

int stableState = -1;  // -1 = not known yet
int lastRead = HIGH;
unsigned long lastChange = 0;

void setLed(bool red, bool green) {
  digitalWrite(LED_RED, red ? LOW : HIGH);
  digitalWrite(LED_GREEN, green ? LOW : HIGH);
  digitalWrite(LED_BLUE, HIGH);
}

void setup() {
  Serial.begin(115200);
  pinMode(PIN_DOOR, INPUT_PULLUP);
  pinMode(LED_RED, OUTPUT);
  pinMode(LED_GREEN, OUTPUT);
  pinMode(LED_BLUE, OUTPUT);
  setLed(false, false);
  delay(1500);
  Serial.println("T3 door contact test (D2, INPUT_PULLUP)");
}

void loop() {
  const int reading = digitalRead(PIN_DOOR);
  if (reading != lastRead) {
    lastRead = reading;
    lastChange = millis();
  }
  if (millis() - lastChange >= STABLE_MS && reading != stableState) {
    stableState = reading;
    if (stableState == LOW) {
      Serial.println("Door CLOSED (D2 = LOW)");
      setLed(false, true);
    } else {
      Serial.println("Door OPEN   (D2 = HIGH)");
      setLed(true, false);
    }
  }
  delay(5);
}
