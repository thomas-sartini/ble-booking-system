# Prototype Assembly

"Lending Station 01" is a box of 8 mm poplar plywood, 300 × 250 × 150 mm. A divider splits it into two compartments: the device sits on the left behind a door, the electronics on the right behind a hinged cover. All electronics are mounted on one printed mounting plate, which is wired at the table and slid into the box at the end. Nothing is soldered; every wire is plugged in or clamped.

![The electronics compartment of the finished prototype](assets/prototype-electronics.jpg)

*The electronics compartment of the finished prototype: Nano and clock at the top, buzzer and USB-C terminal in the middle, the lever connectors at the bottom. The latch reaches through the divider on the left.*

The [interactive 3D model](https://thomas-sartini.github.io/ble-booking-system/) shows every part and all 38 build steps as an animation. It is the file `index.html` on the branch [`gh-pages`](https://github.com/thomas-sartini/ble-booking-system/tree/gh-pages) and also opens offline in a browser. The pictures of the box on this page are taken from this model. A build handbook in German with 1:1 drilling templates and the print files exists outside the repository.

The parts and their prices are listed in [purchases.md](purchases.md), the tests of the assembled box in [bring-up-tests.md](bring-up-tests.md).

## Enclosure

![The closed box from the front and from the rear](assets/box-closed.png)

*The closed box: the door of the equipment compartment on the left, the cover of the electronics compartment on the right. The DC jack is the only opening in the back panel.*

The body is glued with wood glue. The divider is not glued: it is held by two printed rails at the bottom and at the top and can be taken out for maintenance. The equipment compartment is 170 mm wide, the electronics compartment 106 mm.

The door (166 × 230 mm) hangs on the left, the cover (102 × 230 mm) on the right, each on two steel hinges, with a gap of about 2 mm all around. A magnetic catch at the bottom holds each of them closed, so the door also stays shut while the latch is released. The handle of the door and the knob of the cover are bought parts, fixed with M4 screws from behind. The two handle screws also hold the printed closing hook on the back of the door. Four self-adhesive rubber bumpers serve as feet.

The cover carries a printed front panel with a Bluetooth symbol, the sound openings for the buzzer and the front end of the light pipe. A printed name plate is screwed to the door.

![The open box with both compartments](assets/box-open.png)

*Both compartments open. The device in the picture is a stand-in with the size of the lent device.*

Hinges, catches, the DC holder and the top rail are fixed with short 2.9 × 6.5 mm tapping screws. Longer screws would come out on the other side of the 8 mm panels. The rails, the servo holder and the mounting plate are held with M3 screws and nuts through the divider and the bottom.

| Qty | Panel | Size (mm) |
|---:|---|---|
| 1 | Back | 300 × 250 |
| 2 | Side | 142 × 250 |
| 2 | Top and bottom | 284 × 142 |
| 1 | Divider | 142 × 234 |
| 1 | Door | 166 × 230 |
| 1 | Electronics cover | 102 × 230 |
| 1 | Spare door panel | 166 × 230 |

![The eight plywood panels of the box, pulled apart](assets/plywood-panels.png)

*The eight panels of the box, pulled apart. Sizes in mm, all panels are 8 mm thick. The spare door panel is not shown.*

The panels were cut to these finished sizes at the store. The holes, the latch slot in the divider and the opening for the DC jack were drilled before gluing, with printed 1:1 drilling templates. Only the hinge holes in the door and the cover were marked and drilled when hanging them.

## Latch and servo

![The latch in the locked and in the released position](assets/latch-states.png)

*The latch (orange) in both positions, seen from the electronics side (top) and from the equipment side (bottom). In the bottom row the door is drawn transparent, so the closing hook on its back is visible.*

An MG90S servo sits in a printed holder on the electronics side of the divider. A printed latch on its horn reaches through a 12 × 48 mm slot in the divider. In the locked position (servo at 100°) the latch lies horizontally in the closing hook of the door. To release the door, the servo turns the latch upright (10°). The holder is fixed with two M3 bolts through slotted holes, so the latch can be centred in the slot.

The firmware switches the servo signal off after each movement, so the servo does not hum or press against an end position. The servo has no position feedback: the box cannot tell whether the latch really sits in the hook.

## Door contact

![Door-contact sensor and magnet](assets/door-contact.png)

*The door contact seen from the front and from below, with the door drawn transparent.*

The reed sensor of the door contact sticks under the top panel, next to the divider, and the magnet at the top of the back of the door. Both are held by their own adhesive tape. When the door is closed they face each other at about 5 mm. The front of the sensor sits 32.6 mm behind the front edge of the top panel. At first it was further forward and reported "closed" too early; at this position it reports "closed" from a gap of about 2 mm at the handle edge, and the magnetic catch pulls the door shut over the last 2 mm. Nothing is drilled or screwed for the door contact.

The sensor is a plain switch: it connects D2 to GND when the door is closed. The firmware accepts "closed" only after the contact has been closed for half a second without interruption.

## Power supply and clock

![The path of the supply voltage](assets/power-supply.png)

*The path of the supply voltage from the adapter to the parts.*

A 5 V / 4 A plug-in adapter feeds the box through a DC jack (5.5 / 2.1 mm) at the bottom of the back panel. The jack sits in a printed holder; a cable tie in front of its terminal takes up the force when the plug is pushed in. From the jack, two 0.75 mm² wires go to the lever connectors K1 (+5 V) and K3 (GND), which are bridged to K2 and K4. From there, the power splits into two branches with a common ground:

- The servo takes its current directly from K1 and K3. A pin of the Nano could not supply it.
- The Nano gets its 5 V through its USB-C socket, with a USB-C cable that has screw terminals (DFRobot FIT0993) connected to K2 and K4.

A 1000 µF electrolytic capacitor sits across K2 and K4. It supplies the short current peak when the servo starts, so the voltage does not drop and the Nano does not restart. It is polarised: the leg at the stripe is minus and belongs in K4.

The DS3231 clock is screwed to three posts of the mounting plate. It is supplied from the 3V3 pin of the Nano, so its I²C signals stay at 3.3 V. A rechargeable LIR2032 cell keeps it running without power. The module cannot fully charge the cell at 3.3 V, so it is charged with an external USB-C charger.

For programming and tests, the Nano is connected to the laptop instead of the USB-C cable of the box. The Nano must never get power from both at the same time: the cable of the box stays unplugged, and a jumper from K4 to a GND pin of the Nano provides the common ground.

## LED and buzzer

The built-in RGB LED of the Nano (active LOW) shines through a clear acrylic rod of 5 mm diameter in the front panel. The rod is 26 mm long; its rear end is ground flat on one side, so it does not press on the reset button of the Nano. A printed light pipe was tried first, but it did not work.

The active buzzer sits in a printed cup behind the sound openings and is switched by D3. It has one fixed tone, so the signals can only differ in their rhythm. Which colour and which rhythm stand for which result is defined in the terminal firmware.

## Wiring

![The electronics compartment in the 3D model](assets/electronics-compartment.png)

*The electronics compartment in the 3D model, with the cover hidden.*

![Wiring diagram of the prototype](assets/wiring.png)

*All connections of the prototype. The parts are placed roughly as they sit in the box.*

Pin names are the labels printed on the Nano.

| Part | Connection |
|---|---|
| 5 V / 4 A adapter | DC jack: + to K1, − to K3. K1 and K2 are bridged (+5 V), K3 and K4 as well (GND). |
| Nano ESP32 | USB-C cable with screw terminals: + to K2, − to K4 |
| 1000 µF capacitor | + to K2, − (stripe) to K4 |
| MG90S servo | + (red) to K1, − (brown) to K3, signal (orange) to D9 |
| Door contact | One wire to K5, the other to K6. Jumpers from K5 to GND and from K6 to D2, which uses the internal pull-up. Door closed = LOW. |
| Active buzzer | + (long leg) to D3, − to GND |
| DS3231 clock | VCC to 3V3, GND to GND, SDA to A4, SCL to A5. I²C addresses 0x68 (clock) and 0x57 (EEPROM). |
| Setup jumper | D4 to GND, only to start the terminal firmware in setup mode. Without it the firmware starts normally. |

The six three-way lever connectors sit on the mounting plate: K1, K2, K4 and K3 in this order at the bottom, so that the capacitor fits directly over K2 and K4, and K5 and K6 at the top left. Every terminal takes one wire.

| Connector | Terminal 1 | Terminal 2 | Terminal 3 |
|---|---|---|---|
| K1 (+5 V) | DC jack + | Servo + | Bridge to K2 |
| K2 (+5 V) | Bridge from K1 | USB-C cable + | Capacitor + |
| K4 (GND) | Capacitor − | USB-C cable − | Bridge from K3 |
| K3 (GND) | Bridge to K4 | Servo − | DC jack − |
| K5 (door contact) | Door-contact wire | – | Jumper to Nano GND |
| K6 (door contact) | Door-contact wire | – | Jumper to D2 |

The power wiring uses 0.75 mm² stranded wire, stripped by 11 mm and twisted, not tinned: tinned ends loosen in spring terminals over time. The thin jumper wires carry only signals. Wires that are too long hang as loops behind the mounting plate, and cable ties keep them away from the latch.

## Printed parts

| Part | Material | Purpose |
|---|---|---|
| Mounting plate | PETG | Carries all electronics, with compartments for the lever connectors and windows for the cables |
| Servo holder | PETG | Holds the servo on the divider |
| Latch | PETG | Turns into the closing hook |
| Closing hook | PETG | On the back of the door, held by the handle screws |
| DC holder | PETG | Holds the DC jack at the back panel |
| Bottom and top rail | PETG | Hold the divider |
| Front panel with Bluetooth symbol | PLA | Front of the cover, with sound openings and the light pipe |
| Name plate | PLA | Door |

The parts were printed with a 0.4 mm nozzle and 0.2 mm layers (0.15 mm for the two PLA plates), without supports.

## Changes from the original design

| Area | Planned | Built | Reason |
|---|---|---|---|
| Handle and knob | Printed | Bought, fixed with M4 screws | Better quality, and metal threads do not break if someone knocks against them. |
| Feet | Printed from flexible filament | Self-adhesive rubber bumpers | Printed flexible filament can become brittle, and rubber keeps the box from sliding. |
| Light pipe | Printed from transparent filament | Clear acrylic rod, 5 mm | The printed light pipe did not work. |
| Latch guide | A printed guide supports the latch | Removed | It touched the closing hook, because the door gaps are not exactly as planned. The latch holds the door well enough without it. |
| Mounting | Separate printed holders | One printed mounting plate | Simpler cable management and mounting, and the plate can be reused. |
| Divider | Glued like the body | Held by the rails, removable | Easier maintenance. |
| Closing hook | Thin printed hook | Thicker walls without sharp inner corners, flat seats for the washers | Thin walls and sharp inner corners break in printed plastic. |
| Door contact | At the top of the divider | Under the top panel, 32.6 mm behind the front edge | At the planned place it reported "closed" too early. |
| Build aids | Printed glue angles, gauge and spacers | Bought 2 mm wedges for the door gap | The box was assembled in a different order, so the printed aids were not needed. |
