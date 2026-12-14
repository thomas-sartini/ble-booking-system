// T5 - MG90S servo on D9: set the centre and find the end positions of the latch
//
// Library: "ESP32Servo" by Kevin Harrington (Library Manager).
// The servo gets 5 V directly from K1/K3 (not from the Nano). On the bench at the laptop the
// common ground comes through the jumper K4 -> Nano GND.
//
// STEP A (latch NOT mounted yet): upload the sketch. The servo moves to 90 degrees.
//         Now fit the horn with the latch so that the latch points horizontally to the LEFT.
// STEP B (latch mounted, door closed): find the end positions with these keys:
//   +  / -   : 1 degree forward / back         ]  / [  : 10 degrees forward / back
//   l        : remember the current position as LOCKED (latch horizontal, free in the hook)
//   r        : remember the current position as RELEASED (latch pointing straight up,
//              completely inside the electronics compartment)
//   L / R    : move to the remembered position   m : centre (90)   ? : help
// Rule: in neither end position may the latch touch anything (the servo would hum).
// Enter the two numbers in T6 as LOCK_ANGLE and RELEASE_ANGLE.
//
// Tools -> Pin Numbering must be "By GPIO number (legacy)" (see the check below); otherwise
// the build stops with a message.

#include <ESP32Servo.h>

// On the ESP32-S3, ESP32Servo drives the servo with the MCPWM unit and passes the pin number on
// without converting it. Therefore Tools -> Pin Numbering must be "By GPIO number (legacy)"
// (then D9 = GPIO18).
#if defined(BOARD_HAS_PIN_REMAP) && !defined(BOARD_USES_HW_GPIO_NUMBERS)
#error "Select Tools -> Pin Numbering -> 'By GPIO number (legacy)': otherwise ESP32Servo drives the wrong pin"
#endif

const int PIN_SERVO = D9;
Servo servo;
int angle = 90;
int lockAngle = -1;
int releaseAngle = -1;

void moveTo(int target) {
  angle = constrain(target, 0, 180);
  servo.write(angle);
  Serial.print("Angle = ");
  Serial.println(angle);
}

void help() {
  Serial.println("+/- 1 degree, ]/[ 10 degrees, l = remember LOCKED, r = remember RELEASED, "
                 "L/R move there, m = 90");
}

void setup() {
  Serial.begin(115200);
  delay(1500);
  ESP32PWM::allocateTimer(0);
  servo.setPeriodHertz(50);
  servo.attach(PIN_SERVO, 500, 2400);  // MG90S: about 0.5 to 2.4 ms
  moveTo(90);
  Serial.println("T5 servo: at 90 degrees (centre).");
  help();
}

void loop() {
  if (!Serial.available()) return;
  const char c = Serial.read();
  switch (c) {
    case '+': moveTo(angle + 1); break;
    case '-': moveTo(angle - 1); break;
    case ']': moveTo(angle + 10); break;
    case '[': moveTo(angle - 10); break;
    case 'm': moveTo(90); break;
    case 'l':
      lockAngle = angle;
      Serial.print("LOCKED = ");
      Serial.println(lockAngle);
      break;
    case 'r':
      releaseAngle = angle;
      Serial.print("RELEASED = ");
      Serial.println(releaseAngle);
      break;
    case 'L': if (lockAngle >= 0) moveTo(lockAngle); break;
    case 'R': if (releaseAngle >= 0) moveTo(releaseAngle); break;
    case '?': help(); break;
    default: break;
  }
  if (lockAngle >= 0 && releaseAngle >= 0 && (c == 'l' || c == 'r')) {
    Serial.print("-> Enter in T6: LOCK_ANGLE = ");
    Serial.print(lockAngle);
    Serial.print(";  RELEASE_ANGLE = ");
    Serial.println(releaseAngle);
  }
}
