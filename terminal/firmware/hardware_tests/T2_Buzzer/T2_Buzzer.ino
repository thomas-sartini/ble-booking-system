// T2 - Active buzzer on D3 (plus to D3, minus to GND)
//
// An active buzzer sounds by itself as soon as D3 is HIGH; no tone() is needed.
// The signals are the ones of T6 (timing modelled on contactless card terminals):
// Expected: 1 beep of 0.5 s, 2 short beeps, 3 short beeps. One round takes about 6.5 s.

const int PIN_BUZZER = D3;

void beep(int ms) {
  digitalWrite(PIN_BUZZER, HIGH);
  delay(ms);
  digitalWrite(PIN_BUZZER, LOW);
}

void setup() {
  Serial.begin(115200);
  pinMode(PIN_BUZZER, OUTPUT);
  digitalWrite(PIN_BUZZER, LOW);
  delay(1500);
  Serial.println("T2 buzzer test");
}

void loop() {
  Serial.println("OK: 1 beep of 0.5 s");
  beep(500);
  delay(1200);

  Serial.println("Rejected: 2 short beeps");
  beep(200);
  delay(200);
  beep(200);
  delay(1200);

  Serial.println("Error: 3 short beeps");
  beep(200);
  delay(200);
  beep(200);
  delay(200);
  beep(200);
  delay(2000);
}
