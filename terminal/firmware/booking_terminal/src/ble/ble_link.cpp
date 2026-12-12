// ble_link.cpp
//
// Implementation of the BLE link with NimBLE-Arduino (see ble_link.h).

#include "ble_link.h"

#include <Arduino.h>
#include <NimBLEDevice.h>
#include <freertos/queue.h>
#include <freertos/stream_buffer.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>

#include <atomic>
#include <vector>

#include "../config/ble_config.h"
#include "../setup/provisioning_bundle.h"
#include "ble_uuid.h"

#if !CONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM
#error "Build with -DCONFIG_BT_NIMBLE_L2CAP_COC_MAX_NUM=1 for C and C++ (see README.md)."
#endif

namespace ble_link {
namespace {

// AD types and flag values from the Bluetooth Core Specification Supplement.
constexpr uint8_t kAdTypeFlags = 0x01;
constexpr uint8_t kAdTypeComplete128BitServiceUuids = 0x07;
constexpr uint8_t kAdTypeCompleteLocalName = 0x09;
constexpr uint8_t kFlagsGeneralDiscoverableLeOnly = 0x06;

static_assert(provisioning::kMaxLabelLength == ble_config::kLocalNameMaxLength,
              "The provisioned label must fit the Local Name");

constexpr size_t kEventQueueLength = 8;
constexpr size_t kDiagnosticQueueLength = 32;
// Received channel bytes waiting for the loop. A TLS record of this protocol is at most
// about 2.1 KB; the phone sends one message and then waits for the answer.
constexpr size_t kReceiveBufferSize = 4096;

QueueHandle_t events = nullptr;
StreamBufferHandle_t received = nullptr;
std::atomic<bool> receiveOverflow{false};
std::atomic<uint16_t> connectionHandle{BLE_HS_CONN_HANDLE_NONE};
NimBLEServer* server = nullptr;
NimBLEL2CAPChannel* channel = nullptr;
bool ready = false;

// Link diagnostics (ble_config::kLinkDiagnostics): the NimBLE task queues what happened with
// its time; printDiagnostics() prints it from the loop. Only phases, sizes and codes: no
// addresses, keys or payloads.
enum class Diag : uint8_t {
  kConnect, kRefusedSecond, kDisconnect, kMtu, kParams, kAuth, kPasskey, kPsmRead,
  kCocRequest, kCocOpened, kCocClosed, kCocFirstData, kWrite,
};
struct DiagEntry {
  uint32_t ms;
  Diag kind;
  int32_t a;
  int32_t b;
};
QueueHandle_t diagnostics = nullptr;
std::atomic<bool> firstData{false};

void diag(Diag kind, int32_t a = 0, int32_t b = 0) {
  if (!ble_config::kLinkDiagnostics || diagnostics == nullptr) return;
  const DiagEntry entry = {millis(), kind, a, b};
  xQueueSend(diagnostics, &entry, 0);
}

void logLine(const char* format, ...) {
  char line[160];
  va_list args;
  va_start(args, format);
  vsnprintf(line, sizeof(line), format, args);
  va_end(args);
  Serial.print("[ble-link] ");
  Serial.println(line);
}

void push(Event event) {
  if (xQueueSend(events, &event, 0) != pdTRUE) {
    // Cannot happen with one connection; if it does, the loop must not miss the end.
    receiveOverflow.store(true);
  }
}

// GAP connection events.
class ServerCallbacks : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer* s, NimBLEConnInfo& info) override {
    // One connection at a time (section 7.1). NimBLE clears its advertising flag before this
    // callback, so the loop may have started advertising again in between: stop it here, and
    // end any second connection that got in through that gap.
    NimBLEDevice::getAdvertising()->stop();
    uint16_t none = BLE_HS_CONN_HANDLE_NONE;
    if (!connectionHandle.compare_exchange_strong(none, info.getConnHandle())) {
      diag(Diag::kRefusedSecond, info.getConnHandle());
      s->disconnect(info.getConnHandle());
      return;
    }
    firstData.store(false);
    diag(Diag::kConnect, info.getConnHandle(), info.getConnInterval());
    // Faster link settings, as before (see ble_config.h); the phone decides.
    s->updateConnParams(info.getConnHandle(), ble_config::kConnIntervalMin,
                        ble_config::kConnIntervalMax, ble_config::kConnLatency,
                        ble_config::kConnSupervisionTimeout);
    s->setDataLen(info.getConnHandle(), ble_config::kLinkDataLength);
    push(Event::kConnected);
  }

  void onDisconnect(NimBLEServer*, NimBLEConnInfo& info, int reason) override {
    diag(Diag::kDisconnect, info.getConnHandle(), reason);
    uint16_t current = info.getConnHandle();
    // Only the end of the accepted connection counts, not of a refused second one.
    if (connectionHandle.compare_exchange_strong(current, BLE_HS_CONN_HANDLE_NONE)) {
      push(Event::kDisconnected);
    }
  }

  void onMTUChange(uint16_t mtu, NimBLEConnInfo&) override { diag(Diag::kMtu, mtu); }
  void onConnParamsUpdate(NimBLEConnInfo& info) override {
    diag(Diag::kParams, info.getConnInterval(), info.getConnTimeout());
  }
  // The terminal asks for no security; these show whether the phone tries to pair.
  void onAuthenticationComplete(NimBLEConnInfo& info) override {
    diag(Diag::kAuth, info.isEncrypted() ? 1 : 0, info.isBonded() ? 1 : 0);
  }
  uint32_t onPassKeyDisplay() override {
    diag(Diag::kPasskey, 1);
    return 0;
  }
  void onConfirmPassKey(NimBLEConnInfo& info, uint32_t) override {
    diag(Diag::kPasskey, 2);
    NimBLEDevice::injectConfirmPasskey(info, false);
  }
};

class PsmCallbacks : public NimBLECharacteristicCallbacks {
  void onRead(NimBLECharacteristic*, NimBLEConnInfo& info) override {
    diag(Diag::kPsmRead, info.getConnHandle(), info.getMTU());
  }
};

// L2CAP channel events (NimBLE task).
class ChannelCallbacks : public NimBLEL2CAPChannelCallbacks {
  bool shouldAcceptConnection(NimBLEL2CAPChannel*) override {
    // One channel per connection; NimBLE is built for one channel in total.
    const bool accept = connectionHandle.load() != BLE_HS_CONN_HANDLE_NONE;
    diag(Diag::kCocRequest, accept ? 1 : 0);
    return accept;
  }

  void onConnect(NimBLEL2CAPChannel*, uint16_t mtu) override {
    diag(Diag::kCocOpened, mtu);
    push(Event::kChannelOpened);
  }

  void onRead(NimBLEL2CAPChannel*, std::vector<uint8_t>& data) override {
    if (data.empty()) return;
    // Only the size and the first byte (0x16 = TLS handshake record), never the content.
    if (!firstData.exchange(true)) diag(Diag::kCocFirstData, data.size(), data[0]);
    const size_t sent = xStreamBufferSend(received, data.data(), data.size(), 0);
    if (sent != data.size()) receiveOverflow.store(true);
  }

  void onDisconnect(NimBLEL2CAPChannel*) override {
    diag(Diag::kCocClosed);
    push(Event::kChannelClosed);
  }
};

ServerCallbacks serverCallbacks;
ChannelCallbacks channelCallbacks;
PsmCallbacks psmCallbacks;

// -24 dBm for advertising and connections (discovery contract section 6).
bool setPower() {
  return NimBLEDevice::setPowerLevel(ble_config::kTxPowerLevel, ESP_BLE_PWR_TYPE_DEFAULT) &&
         NimBLEDevice::setPowerLevel(ble_config::kTxPowerLevel, ESP_BLE_PWR_TYPE_ADV);
}

}  // namespace

bool beginRadio(const char* label) {
  const bool valid = provisioning::isValidLabel(label);
  if (!NimBLEDevice::init(valid ? label : ble_config::kDefaultLocalName)) {
    logLine("ERROR: NimBLE could not be started.");
    return false;
  }
  return true;
}

bool begin(const char* label) {
  if (!provisioning::isValidLabel(label)) {
    logLine("ERROR: The label must be plain printable ASCII with 1 to %u characters.",
            static_cast<unsigned>(ble_config::kLocalNameMaxLength));
    return false;
  }
  events = xQueueCreate(kEventQueueLength, sizeof(Event));
  if (ble_config::kLinkDiagnostics) {
    diagnostics = xQueueCreate(kDiagnosticQueueLength, sizeof(DiagEntry));
  }
  received = xStreamBufferCreate(kReceiveBufferSize, 1);
  if (events == nullptr || received == nullptr || !beginRadio(label)) {
    logLine("ERROR: link could not be created.");
    return false;
  }
  // The terminal is never visible at a higher power than decided.
  if (!setPower()) {
    logLine("ERROR: TX power could not be set to %d dBm. No advertising. Reset the terminal.",
            ble_config::kTxPowerDbm);
    return false;
  }

  // The L2CAP server first: the PSM is published only once the listener is ready (7.1).
  channel = NimBLEDevice::createL2CAPServer()->createService(ble_config::kPsm, ble_config::kCocMtu,
                                                             &channelCallbacks);
  if (channel == nullptr) {
    logLine("ERROR: L2CAP server on PSM 0x%04x could not be created.", ble_config::kPsm);
    return false;
  }

  server = NimBLEDevice::createServer();
  server->setCallbacks(&serverCallbacks, false);
  server->advertiseOnDisconnect(false);  // The loop restarts advertising (start()).
  NimBLEService* service = server->createService(ble_config::kServiceUuid);
  NimBLECharacteristic* psm =
      service->createCharacteristic(ble_config::kPsmUuid, NIMBLE_PROPERTY::READ);
  const uint8_t psmValue[2] = {static_cast<uint8_t>(ble_config::kPsm & 0xFF),
                               static_cast<uint8_t>(ble_config::kPsm >> 8)};
  psm->setValue(psmValue, sizeof(psmValue));
  psm->setCallbacks(&psmCallbacks);
  // NimBLE 2.x starts the services together with the server.
  if (!server->start()) {
    logLine("ERROR: GATT service could not be started.");
    return false;
  }

  // Advertising packet (discovery contract 5.1): flags, complete list of 128-bit UUIDs.
  uint8_t advertising[3 + 2 + ble_uuid::kLength] = {2, kAdTypeFlags,
                                                     kFlagsGeneralDiscoverableLeOnly,
                                                     1 + ble_uuid::kLength,
                                                     kAdTypeComplete128BitServiceUuids};
  if (!ble_uuid::toLittleEndian(ble_config::kServiceUuid, &advertising[5])) {
    logLine("ERROR: ble_config::kServiceUuid is not a valid UUID string.");
    return false;
  }
  // Scan response (5.2): complete local name.
  const size_t nameLength = strlen(label);
  uint8_t scanResponse[2 + ble_config::kLocalNameMaxLength];
  scanResponse[0] = static_cast<uint8_t>(1 + nameLength);
  scanResponse[1] = kAdTypeCompleteLocalName;
  memcpy(&scanResponse[2], label, nameLength);

  NimBLEAdvertisementData advertisingData;
  NimBLEAdvertisementData scanData;
  advertisingData.addData(advertising, sizeof(advertising));
  scanData.addData(scanResponse, 2 + nameLength);
  NimBLEAdvertising* advertiser = NimBLEDevice::getAdvertising();
  advertiser->enableScanResponse(true);
  advertiser->setMinInterval(ble_config::kAdvertisingIntervalUnits);
  advertiser->setMaxInterval(ble_config::kAdvertisingIntervalUnits);
  if (!advertiser->setAdvertisementData(advertisingData) ||
      !advertiser->setScanResponseData(scanData)) {
    logLine("ERROR: advertising data could not be set.");
    return false;
  }
  logLine("Ready: service %s, LE_PSM 0x%04x (characteristic %s), CoC MTU %u, label \"%s\".",
          ble_config::kServiceUuid, ble_config::kPsm, ble_config::kPsmUuid,
          static_cast<unsigned>(ble_config::kCocMtu), label);
  ready = true;
  return true;
}

void start() {
  if (!ready || connectionHandle.load() != BLE_HS_CONN_HANDLE_NONE ||
      server->getConnectedCount() > 0) {
    return;
  }
  NimBLEAdvertising* advertiser = NimBLEDevice::getAdvertising();
  if (advertiser->isAdvertising()) return;
  static uint32_t lastAttemptMs = 0;
  static bool attempted = false;
  if (attempted && millis() - lastAttemptMs < ble_config::kAdvertisingRetryDelayMs) return;
  attempted = true;
  lastAttemptMs = millis();
  if (advertiser->start()) {
    // A phone may have connected while start() ran: then it must not stay visible.
    if (connectionHandle.load() != BLE_HS_CONN_HANDLE_NONE) {
      advertiser->stop();
      return;
    }
    logLine("Advertising.");
  } else {
    logLine("ERROR: advertising could not be started. Retrying in %lu ms.",
            static_cast<unsigned long>(ble_config::kAdvertisingRetryDelayMs));
  }
}

bool poll(Event* event) {
  if (events == nullptr || xQueueReceive(events, event, 0) != pdTRUE) return false;
  if (*event == Event::kConnected) {
    // Bytes of an earlier connection are of no use any more.
    xStreamBufferReset(received);
    receiveOverflow.store(false);
  }
  return true;
}

size_t read(uint8_t* out, size_t capacity) {
  if (received == nullptr) return 0;
  return xStreamBufferReceive(received, out, capacity, 0);
}

bool overflowed() { return receiveOverflow.load(); }

bool write(const uint8_t* data, size_t length) {
  if (channel == nullptr || !channel->isConnected()) {
    diag(Diag::kWrite, static_cast<int32_t>(length), -1);
    return false;
  }
  const uint32_t start = millis();
  const bool ok = channel->write(std::vector<uint8_t>(data, data + length));
  const int32_t durationMs = static_cast<int32_t>(millis() - start);
  diag(Diag::kWrite, static_cast<int32_t>(length), ok ? durationMs : -2);
  return ok;
}

void printDiagnostics() {
  DiagEntry e;
  while (diagnostics != nullptr && xQueueReceive(diagnostics, &e, 0) == pdTRUE) {
    const long a = static_cast<long>(e.a);
    const long b = static_cast<long>(e.b);
    char line[120];
    switch (e.kind) {
      case Diag::kConnect:
        snprintf(line, sizeof(line), "GAP connected, handle %ld, interval %ld x 1.25 ms", a, b);
        break;
      case Diag::kRefusedSecond:
        snprintf(line, sizeof(line), "second connection (handle %ld) refused", a);
        break;
      case Diag::kDisconnect:
        snprintf(line, sizeof(line), "GAP disconnected, handle %ld, reason 0x%03lx", a, b);
        break;
      case Diag::kMtu:
        snprintf(line, sizeof(line), "ATT MTU %ld", a);
        break;
      case Diag::kParams:
        snprintf(line, sizeof(line), "conn params: interval %ld x 1.25 ms, timeout %ld x 10 ms",
                 a, b);
        break;
      case Diag::kAuth:
        snprintf(line, sizeof(line), "phone started security: encrypted %ld, bonded %ld", a, b);
        break;
      case Diag::kPasskey:
        snprintf(line, sizeof(line), "phone asked for pairing (%s), refused",
                 a == 1 ? "passkey" : "numeric comparison");
        break;
      case Diag::kPsmRead:
        snprintf(line, sizeof(line), "LE_PSM characteristic read (handle %ld, ATT MTU %ld)", a,
                 b);
        break;
      case Diag::kCocRequest:
        snprintf(line, sizeof(line), "L2CAP CoC request on PSM 0x%04x: %s", ble_config::kPsm,
                 a ? "accepted" : "refused");
        break;
      case Diag::kCocOpened:
        snprintf(line, sizeof(line), "L2CAP CoC connected, negotiated SDU MTU %ld", a);
        break;
      case Diag::kCocClosed:
        snprintf(line, sizeof(line), "L2CAP CoC disconnected");
        break;
      case Diag::kCocFirstData:
        snprintf(line, sizeof(line), "first CoC data: %ld bytes, first byte 0x%02lx", a, b);
        break;
      case Diag::kWrite:
        if (b >= 0) {
          snprintf(line, sizeof(line), "CoC write %ld bytes done in %ld ms", a, b);
        } else {
          snprintf(line, sizeof(line), "CoC write %ld bytes FAILED (%s)", a,
                   b == -1 ? "no channel" : "send error");
        }
        break;
    }
    Serial.printf("[ble-diag] t=%lu ms %s\n", static_cast<unsigned long>(e.ms), line);
  }
}

void disconnect() {
  const uint16_t handle = connectionHandle.load();
  if (server != nullptr && handle != BLE_HS_CONN_HANDLE_NONE) server->disconnect(handle);
}

}  // namespace ble_link
