// ble_advertising.ino
//
// Terminal firmware for the Arduino Nano ESP32: BLE advertising only.
//
// The terminal advertises the BLE Booking Service UUID so that the mobile app
// can find it as a candidate (docs/ble-advertising-and-discovery.md). There is
// no GATT service, access control, door control or backend communication yet.
//
// This file only wires the modules together. The BLE logic is in
// ble_advertising.cpp, all discovery constants are in ble_config.h.
// Build, flash and test steps: README.md in this folder.

#include "ble_advertising.h"

namespace {

constexpr unsigned long kSerialBaudRate = 115200;

// The Nano ESP32 prints over its native USB port. Waiting briefly after reset
// lets an opened Serial Monitor receive the first log lines. Without a computer
// connected, the terminal continues after this timeout.
constexpr uint32_t kSerialWaitMs = 2000;

}  // namespace

void setup() {
  Serial.begin(kSerialBaudRate);
  const uint32_t waitStart = millis();
  while (!Serial && millis() - waitStart < kSerialWaitMs) {
    delay(10);
  }

  ble_advertising::begin();
}

void loop() {
  ble_advertising::update();
  // Short pause so that the loop does not run at full speed; it never blocks longer.
  delay(10);
}
