// flash_store.cpp
//
// Implementation of the ledger store on LittleFS (see flash_store.h). The files are used
// through the POSIX functions of the ESP-IDF VFS, because the Arduino File class has no
// fsync and no rename that replaces a file.

#include "flash_store.h"

#include <LittleFS.h>
#include <dirent.h>
#include <stdio.h>
#include <sys/stat.h>
#include <unistd.h>

namespace {

constexpr char kBasePath[] = "/lfs";
constexpr char kFolder[] = "/lfs/ledger";
constexpr char kPartitionLabel[] = "ffat";
constexpr uint8_t kMaxOpenFiles = 4;
// Larger than the biggest state file (200 operations, 64+ ticket IDs: about 20 KB).
constexpr long kMaxFileSize = 64 * 1024;

std::string pathOf(const char* name) { return std::string(kFolder) + "/" + name; }

}  // namespace

bool FlashStore::begin() {
  if (!mounted_) {
    // Formats only a partition that holds no file system yet (first start).
    mounted_ = LittleFS.begin(true, kBasePath, kMaxOpenFiles, kPartitionLabel);
    if (!mounted_) return false;
  }
  struct stat info;
  if (stat(kFolder, &info) == 0) return S_ISDIR(info.st_mode);
  return mkdir(kFolder, 0775) == 0;
}

bool FlashStore::read(const char* name, std::string* data) {
  if (!mounted_) return false;
  FILE* file = fopen(pathOf(name).c_str(), "rb");
  if (file == nullptr) return false;
  bool ok = fseek(file, 0, SEEK_END) == 0;
  const long size = ok ? ftell(file) : -1;
  ok = ok && size >= 0 && size <= kMaxFileSize && fseek(file, 0, SEEK_SET) == 0;
  if (ok) {
    data->assign(static_cast<size_t>(size), '\0');
    const size_t length = static_cast<size_t>(size);
    ok = length == 0 || fread(&(*data)[0], 1, length, file) == length;
  }
  fclose(file);
  return ok;
}

bool FlashStore::writeAtomic(const char* name, const std::string& data) {
  if (!mounted_) return false;
  const std::string path = pathOf(name);
  const std::string temp = path + ".tmp";
  FILE* file = fopen(temp.c_str(), "wb");
  if (file == nullptr) return false;
  bool ok = fwrite(data.data(), 1, data.size(), file) == data.size();
  ok = fflush(file) == 0 && ok;
  ok = fsync(fileno(file)) == 0 && ok;
  ok = fclose(file) == 0 && ok;
  // LittleFS replaces an existing file in one step.
  if (!ok || rename(temp.c_str(), path.c_str()) != 0) {
    unlink(temp.c_str());
    return false;
  }
  return true;
}

bool FlashStore::remove(const char* name) {
  if (!mounted_) return false;
  return unlink(pathOf(name).c_str()) == 0;
}

bool FlashStore::list(std::vector<std::string>* names) {
  names->clear();
  if (!mounted_) return false;
  DIR* dir = opendir(kFolder);
  if (dir == nullptr) return false;
  while (struct dirent* entry = readdir(dir)) {
    if (entry->d_type == DT_REG) names->push_back(entry->d_name);
  }
  closedir(dir);
  return true;
}
