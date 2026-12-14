// T1 - RGB LED of the Nano ESP32
//
// Board: "Arduino Nano ESP32". Set the Serial Monitor to 115200 baud.
// The RGB LED is active LOW: LOW = on, HIGH = off.
// Expected: through the light guide in the front panel the LED shows red, green, blue and
// orange, one after the other.

void setLed(bool red, bool green, bool blue) {
  digitalWrite(LED_RED, red ? LOW : HIGH);
  digitalWrite(LED_GREEN, green ? LOW : HIGH);
  digitalWrite(LED_BLUE, blue ? LOW : HIGH);
}

void setup() {
  Serial.begin(115200);
  pinMode(LED_RED, OUTPUT);
  pinMode(LED_GREEN, OUTPUT);
  pinMode(LED_BLUE, OUTPUT);
  setLed(false, false, false);
  delay(1500);
  Serial.println("T1 LED test: red, green, blue, orange");
}

void loop() {
  Serial.println("red");
  setLed(true, false, false);
  delay(1000);
  Serial.println("green");
  setLed(false, true, false);
  delay(1000);
  Serial.println("blue");
  setLed(false, false, true);
  delay(1000);
  Serial.println("orange");
  setLed(true, true, false);
  delay(1000);
  setLed(false, false, false);
  delay(600);
}
