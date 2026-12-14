// T4 - DS3231 clock (I2C: SDA = A4, SCL = A5, VCC = 3V3, GND)
//
// Library: "RTClib" by Adafruit (Library Manager).
//
// 1. Scans all I2C devices. Expected: 0x68 (DS3231) and usually 0x57 (EEPROM on the module).
// 2. Prints the time every second.
// Commands in the Serial Monitor (115200 baud, line ending "New Line"):
//   s  -> set the clock to the compile time (enter it right after the upload)
//   t  -> show the temperature of the DS3231

#include <RTClib.h>
#include <Wire.h>

RTC_DS3231 rtc;
bool rtcOk = false;

void scanI2C() {
  Serial.println("I2C scan ...");
  int found = 0;
  for (uint8_t address = 1; address < 127; address++) {
    Wire.beginTransmission(address);
    if (Wire.endTransmission() == 0) {
      Serial.print("  device at 0x");
      if (address < 16) Serial.print("0");
      Serial.println(address, HEX);
      found++;
    }
  }
  if (found == 0) Serial.println("  nothing found -> check the SDA/SCL/VCC/GND wires");
}

void setup() {
  Serial.begin(115200);
  delay(1500);
  Wire.begin();  // Nano ESP32: A4 = SDA, A5 = SCL
  scanI2C();
  rtcOk = rtc.begin();
  if (!rtcOk) {
    Serial.println("DS3231 not found!");
    return;
  }
  if (rtc.lostPower()) {
    Serial.println("The clock had no power (coin cell empty or missing) -> set to compile time");
    rtc.adjust(DateTime(F(__DATE__), F(__TIME__)));
  }
  Serial.println("Commands: s = set the time, t = temperature");
}

void loop() {
  if (Serial.available()) {
    const char c = Serial.read();
    if (c == 's' && rtcOk) {
      rtc.adjust(DateTime(F(__DATE__), F(__TIME__)));
      Serial.println("Time set.");
    }
    if (c == 't' && rtcOk) {
      Serial.print("Temperature: ");
      Serial.print(rtc.getTemperature());
      Serial.println(" C");
    }
  }
  static unsigned long last = 0;
  if (rtcOk && millis() - last >= 1000) {
    last = millis();
    Serial.println(rtc.now().timestamp(DateTime::TIMESTAMP_FULL));
  }
}
