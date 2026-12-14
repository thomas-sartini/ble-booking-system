// usb_setup.h
//
// Setup mode and the USB provisioning commands (docs/specs/ble/protocol.md, sections 10.9
// and 15.1).
//
// A jumper from D4 to GND during boot selects setup mode. In setup mode the LED is steady
// blue, the terminal does not advertise and accepts all commands. In normal mode only
// {"cmd":"status"} is answered. Commands and answers are one JSON object per line at
// 115200 baud:
//
//   {"cmd":"status"}                        always
//   {"cmd":"keygen"}                        setup mode, not provisioned
//   {"cmd":"provision","bundle":{...},"label":"Box 01"}
//                                           setup mode; again only for the same terminalId
//   {"cmd":"factoryReset","confirm":"ERASE"}
//                                           setup mode
//
// Failed commands answer {"ok":false,"error":"<CODE>"}. No answer contains a private key.

#pragma once

namespace usb_setup {

// Reads the setup input. Call once at boot.
bool readSetupInput();

// Loads the configuration and sets the LED. Needs terminal_store and terminal_clock.
void begin(bool setupMode);

// Reads and answers commands. Call from loop().
void update();

// True once the terminal holds a valid configuration from provisioning.
bool provisioned();

// Local Name for the Scan Response: the provisioned label or the factory default.
const char* label();

}  // namespace usb_setup
