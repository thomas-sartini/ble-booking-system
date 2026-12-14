// booking_terminal.ino
//
// Firmware of the BLE Booking terminal: an Arduino Nano ESP32 that guards one lending box
// (docs/specs/ble/protocol.md, BLE protocol v4).
//
// What the terminal does:
//   1. It advertises the BLE Booking Service so that the mobile app can find it
//      (docs/specs/ble/advertising-and-discovery.md).
//   2. The app reads the LE_PSM characteristic, opens an L2CAP channel and runs TLS 1.2
//      against the terminal's certificate (section 8). Inside TLS both sides exchange JSON
//      messages (section 7.3) within the time limits of section 10.1.
//   3. After HELLO the phone checks in with a backend-signed ticket and a proof of its device
//      key, checks out with the device key of the active loan, or asks for the result of an
//      earlier operation (QUERY). UPDATE and SYNC move receipts to the backend.
//   4. The box keeps its records (loan, signed receipts) on flash and moves the latch
//      according to them (sections 10.3 to 10.7).
//   5. In setup mode (jumper D4 to GND at boot) the terminal creates its identity key and its
//      certificate and is provisioned over USB (section 10.9). It does not advertise then.
//
// This file only wires the modules together; each of them is described in its header and in
// terminal/CODE-DOCUMENTATION.md. Build, flash and test steps: README.md in this folder.
//
//   src/config/     constants (BLE in ble_config.h, the rest in terminal_config.h)
//   src/ble/        advertising, GATT and the L2CAP channel (ble_link.h)
//   src/session/    TLS, message framing, session state machine (ble_session.h)
//   src/protocol/   message order, ticket/challenge/proof, signed updates
//   src/access/     the records on flash and the latch rules (access_control.h)
//   src/crypto/     P-256, SHA-256, base64url, hardware RNG
//   src/device/     latch, door, LED/buzzer, DS3231 clock, NVS storage
//   src/setup/      setup mode and the USB provisioning commands

#include <esp_system.h>

#include "src/access/access_control.h"
#include "src/ble/ble_link.h"
#include "src/config/ble_config.h"
#include "src/crypto/hardware_random.h"
#include "src/crypto/p256.h"
#include "src/device/terminal_clock.h"
#include "src/device/terminal_store.h"
#include "src/protocol/authorization.h"
#include "src/protocol/request_handler.h"
#include "src/protocol/terminal_update.h"
#include "src/session/ble_session.h"
#include "src/session/tls_certificate.h"
#include "src/session/tls_server.h"
#include "src/setup/usb_setup.h"

namespace {

constexpr unsigned long kSerialBaudRate = 115200;

// The Nano ESP32 prints over its native USB port. Waiting briefly after reset lets an opened
// Serial Monitor receive the first log lines. Without a computer connected, the terminal
// continues after this timeout.
constexpr uint32_t kSerialWaitMs = 2000;

// True when phones may connect: in normal mode and only after provisioning.
bool bleAccess = false;

// The provisioned configuration. The authorization reads the backend keys from it, so it
// lives as long as the firmware runs.
provisioning::TerminalConfig terminalConfig = {};

tls_server::Server tlsServer;
ble_session::Session session;
authorization::Authorization accessAuthorization;
request_handler::Handler requestHandler;

// ---------------------------------------------------------------------------
// Hooks of the session (ble_session.h)
// ---------------------------------------------------------------------------

bool sendCiphertext(const uint8_t* data, size_t length) { return ble_link::write(data, length); }

void disconnectPhone() { ble_link::disconnect(); }

void logSession(const char* line) {
  if (ble_config::kLinkDiagnostics) {
    Serial.printf("[ble-session] t=%lu ms ", static_cast<unsigned long>(millis()));
  } else {
    Serial.print("[ble-session] ");
  }
  Serial.println(line);
}

// Messages after HELLO_ACK go to the request handler.
void onRequest(ble_session::Session& current, JsonObjectConst request, uint32_t nowMs) {
  requestHandler.onRequest(current, request, nowMs);
}

// ---------------------------------------------------------------------------
// Hooks of the authorization (authorization.h) and the request handler (request_handler.h)
// ---------------------------------------------------------------------------

// A clock that cannot be read counts as UNTRUSTED.
bool readClock(int64_t* now, bool* trusted) {
  const bool readable = terminal_clock::now(now);
  *trusted = readable && terminal_clock::trusted();
  return readable;
}

// Verifies a backend-signed UPDATE and applies it; false means IGNORED.
bool applySignedUpdate(const char* token) {
  terminal_update::Update update = {};
  const terminal_update::Result result = terminal_update::verifyAndParseSignedUpdate(
      token, terminalConfig.terminalId, access_control::lastAcceptedUpdateIat(),
      terminalConfig.backendKeys, terminalConfig.backendKeyCount, &update);
  return result == terminal_update::Result::kOk && access_control::applyVerifiedUpdate(update);
}

// ---------------------------------------------------------------------------
// Start
// ---------------------------------------------------------------------------

// Loads the configuration, the identity key and the TLS certificate. Returns false if any of
// them is missing or unusable; the terminal then runs without BLE access.
bool loadIdentity(bool provisioned, ledger::Identity* identity) {
  uint8_t publicKey[p256::kPublicKeyLength];
  uint8_t certificate[tls_certificate::kMaxDerLength];
  size_t certificateLength = 0;
  if (!provisioned) return false;
  if (!terminal_store::loadConfig(&terminalConfig) ||
      !terminal_store::loadIdentity(identity->privateKey, publicKey)) {
    Serial.println("[setup] ERROR: identity key or configuration could not be loaded.");
    return false;
  }
  if (!terminal_store::loadCertificate(certificate, sizeof(certificate), &certificateLength)) {
    Serial.println("[setup] ERROR: no TLS certificate. Provision the terminal again.");
    return false;
  }
  if (!tlsServer.begin(certificate, certificateLength, identity->privateKey, publicKey,
                       hardware_random::fill)) {
    Serial.println("[setup] ERROR: TLS certificate does not match the identity key.");
    return false;
  }
  identity->terminalId = terminalConfig.terminalId;
  identity->resourceId = terminalConfig.resourceId;
  identity->random = hardware_random::fill;
  return true;
}

// Connects the session, the authorization, the request handler and the access module.
// Returns false if the terminal cannot run sessions; access then runs without records.
bool beginTerminal(bool provisioned) {
  ledger::Identity identity = {};
  bool ok = loadIdentity(provisioned, &identity);

  ble_session::Hooks sessionHooks = {};
  sessionHooks.send = sendCiphertext;
  sessionHooks.disconnect = disconnectPhone;
  sessionHooks.log = logSession;
  ok = ok && session.begin(terminalConfig.terminalId, terminalConfig.resourceId, &tlsServer,
                           sessionHooks, onRequest);

  authorization::Terminal terminal = {};
  terminal.terminalId = terminalConfig.terminalId;
  terminal.resourceId = terminalConfig.resourceId;
  terminal.backendKeys = terminalConfig.backendKeys;
  terminal.backendKeyCount = terminalConfig.backendKeyCount;
  authorization::Hooks authorizationHooks = {};
  authorizationHooks.clock = readClock;
  authorizationHooks.random = hardware_random::fill;
  authorizationHooks.knownOperation = access_control::knownOperation;
  authorizationHooks.preflightCheckIn = access_control::preflightCheckIn;
  authorizationHooks.preflightCheckOut = access_control::preflightCheckOut;
  authorizationHooks.preflightQuery = access_control::preflightQuery;
  accessAuthorization.begin(terminal, authorizationHooks);

  request_handler::Hooks requestHooks = {};
  requestHooks.checkIn = access_control::checkIn;
  requestHooks.checkOut = access_control::checkOut;
  requestHooks.query = access_control::query;
  requestHooks.rejected = access_control::signalRejection;
  requestHooks.applyUpdate = applySignedUpdate;
  requestHooks.sync = access_control::sync;
  requestHandler.begin(&accessAuthorization, requestHooks);

  // The access module keeps its own copy of the identity; this one is wiped right away.
  access_control::begin(ok ? &identity : nullptr);
  p256::wipe(identity.privateKey, sizeof(identity.privateKey));
  return ok;
}

// ---------------------------------------------------------------------------
// Loop
// ---------------------------------------------------------------------------

// Hands the link events and the received bytes to the session. Events first: the bytes of a
// channel always follow its kChannelOpened.
void serviceLink() {
  const uint32_t nowMs = millis();
  ble_link::Event event;
  while (ble_link::poll(&event)) {
    switch (event) {
      case ble_link::Event::kConnected:
        Serial.println("[ble-link] Phone connected. Advertising stopped.");
        if (ble_config::kLinkDiagnostics) {
          // A small uptime after the USB port was lost means the box has restarted.
          Serial.printf("[ble-diag] uptime %lu s, last reset reason %d, free heap %u\n",
                        static_cast<unsigned long>(millis() / 1000),
                        static_cast<int>(esp_reset_reason()),
                        static_cast<unsigned>(ESP.getFreeHeap()));
        }
        session.onConnected(nowMs);
        break;
      case ble_link::Event::kChannelOpened:
        Serial.println("[ble-link] L2CAP channel opened.");
        session.onChannelOpened(nowMs);
        break;
      case ble_link::Event::kChannelClosed:
        Serial.println("[ble-link] L2CAP channel closed.");
        session.onChannelClosed();
        break;
      case ble_link::Event::kDisconnected:
        Serial.println("[ble-link] Phone disconnected.");
        session.onDisconnected();
        break;
    }
  }
  if (ble_link::overflowed() && session.state() != ble_session::State::kIdle) {
    logSession("Received bytes were dropped: disconnecting.");
    session.onChannelClosed();
  }
  uint8_t buffer[256];
  size_t count;
  while ((count = ble_link::read(buffer, sizeof(buffer))) > 0) {
    session.onChannelData(buffer, count, millis());
  }
}

}  // namespace

void setup() {
#ifdef SETUP_MODE_DEV
  // Development build only: setup mode without the jumper, for tests on a terminal whose box
  // cannot be opened. Anyone with a USB cable could then reprovision or erase it.
  const bool setupMode = true;
#else
  // The setup input is read first, before anything else could use the pin.
  const bool setupMode = usb_setup::readSetupInput();
#endif

  Serial.begin(kSerialBaudRate);
  const uint32_t waitStart = millis();
  while (!Serial && millis() - waitStart < kSerialWaitMs) {
    delay(10);
  }

#ifdef SETUP_MODE_DEV
  Serial.println("DEVELOPMENT BUILD: setup mode without the jumper.");
#endif
#ifdef CHECKIN_FIXTURE_DEV
  Serial.println("DEVELOPMENT BUILD: USB test commands run check-ins with a test device key.");
#endif
  if (!terminal_store::begin()) Serial.println("[setup] ERROR: NVS could not be opened.");
  if (!terminal_clock::begin()) Serial.println("[setup] ERROR: DS3231 clock not found.");
  usb_setup::begin(setupMode);

  if (setupMode) {
    // The radio runs so that the hardware RNG delivers true random numbers for the identity
    // key (section 4). Nothing is advertised.
    ble_link::beginRadio(usb_setup::label());
    return;
  }
  bleAccess = beginTerminal(usb_setup::provisioned()) && ble_link::begin(usb_setup::label());
}

void loop() {
  usb_setup::update();
  terminal_clock::update();
  access_control::update(millis());
  if (bleAccess) {
    ble_link::printDiagnostics();
    serviceLink();
    session.update(millis());
    requestHandler.update(session, millis());
    // Advertise again only after the session has handled the end of the last connection.
    if (session.state() == ble_session::State::kIdle) ble_link::start();
  }
  delay(1);
}
