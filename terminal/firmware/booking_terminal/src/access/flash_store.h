// flash_store.h
//
// The ledger's files on LittleFS (docs/specs/ble/protocol.md, section 10.5). LittleFS uses the
// data partition "ffat" of the default partition scheme (9.4 MB). The upload over DFU writes
// only the app, never the partition table, so the firmware must fit the table that is on the
// board. If the partition is missing, begin() fails and the terminal refuses every check-in.

#pragma once

#include "ledger.h"

class FlashStore : public ledger::Store {
 public:
  // Mounts LittleFS (formats it if it has never been used) and creates the folder.
  bool begin();

  bool read(const char* name, std::string* data) override;
  // Temp file, fflush, fsync, rename over the old file.
  bool writeAtomic(const char* name, const std::string& data) override;
  bool remove(const char* name) override;
  bool list(std::vector<std::string>* names) override;

 private:
  bool mounted_ = false;
};
