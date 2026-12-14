// terminal_store.h
//
// Persistent terminal data in NVS, namespace "terminal" (docs/specs/ble/protocol.md, section
// 10.5):
//
//   identity      the identity key pair (private and public key)
//   tlsCert       the TLS certificate of the identity key (DER)
//   config        the configuration from provisioning (IDs, backend keys, label)
//   lastSeen      the last seen time of the clock (rollback guard, section 10.6)
//   updateState   iat of the last accepted UPDATE and the acknowledged event number
//
// Every value is one NVS entry. NVS writes a single entry atomically, so a power loss leaves
// either the old or the new value, never a mix. Every save reads the value back and compares
// it. The ledger (loan, events, receipts) is not here but on LittleFS (flash_store.h). In the
// prototype NVS is not encrypted (section 10.8).

#pragma once

#include <stddef.h>
#include <stdint.h>

#include "../crypto/p256.h"
#include "../setup/provisioning_bundle.h"

namespace terminal_store {

// Opens the NVS namespace. Must be called before every other function.
bool begin();

bool hasIdentity();
// Reads the identity key and checks that the private and the public key belong together.
bool loadIdentity(uint8_t privateKey[p256::kPrivateKeyLength],
                  uint8_t publicKey[p256::kPublicKeyLength]);
// Writes the identity key and reads it back for comparison.
bool saveIdentity(const uint8_t privateKey[p256::kPrivateKeyLength],
                  const uint8_t publicKey[p256::kPublicKeyLength]);

// The TLS certificate (DER, see tls_certificate.h). loadCertificate() returns false if none
// is stored or it does not fit `capacity`.
bool saveCertificate(const uint8_t* der, size_t length);
bool loadCertificate(uint8_t* der, size_t capacity, size_t* length);

// True and filled if the terminal has been provisioned.
bool loadConfig(provisioning::TerminalConfig* config);
bool saveConfig(const provisioning::TerminalConfig& config);

// Clock rollback guard (section 10.6). Returns false if no time has been stored yet.
bool loadLastSeenTime(int64_t* time);
bool saveLastSeenTime(int64_t time);

// The iat of the last accepted UPDATE and the highest acknowledged event number, written
// together before the ledger prunes acknowledged events (section 10.5).
bool loadUpdateState(int64_t* iat, int64_t* ack);
bool saveUpdateState(int64_t iat, int64_t ack);

// Removes every entry of the namespace (factory reset).
bool erase();

}  // namespace terminal_store
