// ble_link.h
//
// The BLE side of the terminal with NimBLE-Arduino (docs/specs/ble/advertising-and-discovery.md and
// docs/specs/ble/protocol.md, section 7.1):
//
//   advertising   ADV_IND with flags and the Booking Service UUID, the label in the scan
//                 response, 152.5 ms, -24 dBm; stopped while a phone is connected
//   GATT          primary service fd698d10-... with one read-only characteristic, LE_PSM
//                 3f596a06-..., value = the PSM as 2 bytes little endian
//   L2CAP CoC     a credit-based channel server on that PSM, one channel at a time, no
//                 pairing; application data runs only over this channel (TLS, ble_session.h)
//
// The NimBLE callbacks run in the NimBLE task. They only queue events and received bytes;
// the Arduino loop takes them with poll() and read() (section 10.1: "All BLE callbacks only
// enqueue events"). write() and disconnect() are called from the loop.
//
// Build: NimBLE-Arduino 2.x needs L2CAP CoC switched on with
//   -DCONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM=1
// for the C and the C++ compiler (see README.md).

#pragma once

#include <stddef.h>
#include <stdint.h>

namespace ble_link {

enum class Event : uint8_t {
  kConnected,      // A phone has connected (advertising has stopped).
  kChannelOpened,  // The phone has opened the L2CAP channel.
  kChannelClosed,  // The L2CAP channel has closed.
  kDisconnected,   // The BLE connection has ended.
};

// Starts NimBLE only, without GATT, L2CAP or advertising: in setup mode the radio must run so
// that the hardware RNG delivers true random numbers (section 4).
bool beginRadio(const char* label);

// Starts NimBLE with the L2CAP server, the GATT service and the advertising data. Does not
// advertise yet; call start(). Returns false if a step fails or the label is invalid.
bool begin(const char* label);

// Starts advertising if no phone is connected. Safe to call on every loop.
void start();

// The next link event, in order. Returns false if there is none.
bool poll(Event* event);

// Bytes received on the L2CAP channel, in order: copies up to `capacity` bytes.
size_t read(uint8_t* out, size_t capacity);
// True once received bytes had to be dropped because the loop did not keep up; the session
// must then end the connection. Cleared by poll() on kConnected.
bool overflowed();

// Sends bytes on the L2CAP channel. Blocks until NimBLE has taken them. Returns false if no
// channel is open or the send fails.
bool write(const uint8_t* data, size_t length);

// Ends the BLE connection, if there is one.
void disconnect();

// Prints the queued diagnostic lines ("[ble-diag]", see ble_config::kLinkDiagnostics).
// Call on every loop(); does nothing when the diagnostics are off.
void printDiagnostics();

}  // namespace ble_link
