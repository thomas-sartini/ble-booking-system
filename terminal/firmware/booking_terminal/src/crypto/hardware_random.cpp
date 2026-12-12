// hardware_random.cpp
//
// Implementation of the hardware random number source (see hardware_random.h).

#include "hardware_random.h"

#include <esp_bt.h>
#include <esp_random.h>

namespace hardware_random {

bool ready() { return esp_bt_controller_get_status() == ESP_BT_CONTROLLER_STATUS_ENABLED; }

void fill(uint8_t* output, size_t length) { esp_fill_random(output, length); }

}  // namespace hardware_random
