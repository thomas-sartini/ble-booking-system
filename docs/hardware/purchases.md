# Hardware Purchases

This document lists everything we bought for the "Lending Station 01" prototype, by supplier. The budget for the hardware was CHF 200. All prices are in CHF and include Swiss VAT. They come from the order confirmations and receipts, or from the shop offers we ordered from in October and November 2026.

The 3D printer and the filament were available privately and are not included. Tools and sandpaper that we bought for the build are listed at the end and are not counted in the hardware budget. Why we chose these parts is explained in [selection.md](selection.md), where they go in [assembly.md](assembly.md).

## Budget

| Supplier | What | CHF |
|---|---|---:|
| Bastelgarage | Electronics and wiring | 86.55 |
| Galaxus | Arduino Nano ESP32 | 19.50 |
| HORNBACH Luzern | Plywood panels, wood glue, hinges | 19.00 |
| JUMBO Villmergen | Magnetic catches | 6.75 |
| Conrad | Screws, nuts and washers | 27.60 |
| HORNBACH Affoltern am Albis | Handle, knob, feet, wedges, M4 screws | 13.40 |
| Wiesershop | Acrylic rod for the light pipe | 8.90 |
| **Total** | | **181.70** |
| **Remaining from CHF 200** | | **18.30** |

The first four orders were planned together with the hardware selection and cost CHF 131.80. The Conrad order and the later parts became necessary during the build.

## Bastelgarage

Ordered online; delivery is free from CHF 80.

| Qty | Part and article number | Unit | Total | Purpose |
|---:|---|---:|---:|---|
| 1 | [MG90S servo with metal gears, 420309](https://www.bastelgarage.ch/towerpro-micro-servo-mg90s-mit-metallgetriebe) | 7.90 | 7.90 | Moves the latch; horn and screws included |
| 1 | [DS3231 clock module with AT24C32 EEPROM, 420105](https://www.bastelgarage.ch/rtc-ds3231-zeitmodul-mit-at24c32-eeprom-speicher-32k) | 8.90 | 8.90 | Time without power and network |
| 1 | [LIR2032 rechargeable cell, 3.6 V / 40 mAh, 420113](https://www.bastelgarage.ch/knopfzellen-akku-batterie-lir2032-lithium-3-6v) | 4.50 | 4.50 | Backup cell of the clock |
| 1 | [LIR2032 USB-C charger, 423446](https://www.bastelgarage.ch/lir2032-usb-c-ladegerat-fur-knopfzellen) | 7.90 | 7.90 | Charges the backup cell |
| 1 | [Door contact with magnet, 420310](https://www.bastelgarage.ch/magnetischer-tur-fenster-kontakt) | 4.90 | 4.90 | Detects whether the door is closed |
| 1 | [Waveshare 5 V / 4 A plug-in adapter, 423817](https://www.bastelgarage.ch/bauteile/netzteile-strom/stecknetzteil/5v-dc-4000ma-stecknetzteil-5-5mm-2-1mm-stecker) | 15.90 | 15.90 | Power for the whole box |
| 1 | [DC jack 5.5 / 2.1 mm with screw terminals, 420128](https://www.bastelgarage.ch/dc-buchse-female-barrel-jack-5-5mm-2-1mm-mit-schraubklemmen) | 1.90 | 1.90 | Power inlet in the back panel |
| 1 | [DFRobot USB-C cable with screw terminals (FIT0993), 424303](https://www.bastelgarage.ch/5-pin-typ-c-stecker-auf-schraubklemme-30cm-5v-2a) | 9.90 | 9.90 | 5 V for the Nano |
| 1 | [Electrolytic capacitor 1000 µF / 25 V, 420416](https://www.bastelgarage.ch/elektrolyt-kondensator-1000-f-25-v) | 0.95 | 0.95 | Buffers the servo current |
| 1 | [SYB-170 mini breadboard, 420365](https://www.bastelgarage.ch/syb-170-mini-breadboard-170-pins-weiss) | 2.90 | 2.90 | Holds the Nano |
| 1 | [20 jumper wires male–male, 20 cm, 420619](https://www.bastelgarage.ch/dupont-kabel-m-m-20cm-20-stuck) | 2.90 | 2.90 | Signal wires |
| 1 | [20 jumper wires female–male, 20 cm, 420620](https://www.bastelgarage.ch/zubehor/dupont-kabel-m-f-20cm-20-stuck) | 2.90 | 2.90 | Clock and buzzer |
| 6 | [PCT-213 three-way lever connector, 420797](https://www.bastelgarage.ch/pct-213-3pin-federklemme-betatigungshebel) | 0.90 | 5.40 | Power distribution and door contact |
| 1 | [Active buzzer, 420248](https://www.bastelgarage.ch/piezo-buzzer-summer-aktiv) | 1.50 | 1.50 | Sound signals |
| 1 | [Stranded wire 5 × 0.75 mm², 1 m, 425234](https://www.bastelgarage.ch/litze-5-x-0-75mm-18awg-weiss-blau-rot-grun-schwarz) | 3.50 | 3.50 | Power wiring and bridges |
| 1 | [100 cable ties 3 × 100 mm, 420646](https://www.bastelgarage.ch/mechanische-bauteile/kabelbinder/schwarze-3x100mm-nylon-kabelbinder-100-stuck) | 3.90 | 3.90 | Wiring, capacitor, USB-C terminal |
| 4 | [Self-adhesive cable-tie mounts 20 × 20 mm, 421476](https://www.bastelgarage.ch/mechanische-bauteile/kabelbinder/20x20mm-kabelbindersockel-weiss-selbstklebend) | 0.20 | 0.80 | Wiring behind the mounting plate |
| | **Total** | | **86.55** | |

## Galaxus

Picked up in Wohlen.

| Qty | Part | Unit | Total | Purpose |
|---:|---|---:|---:|---|
| 1 | [Arduino Nano ESP32 with headers, ABX00083](https://www.galaxus.ch/de/s1/product/arduino-nano-esp32-with-headers-entwicklungsboard-kit-37112615) | 19.50 | 19.50 | Controller |
| | **Total** | | **19.50** | |

## HORNBACH Luzern

Plywood reserved online and cut to the finished sizes in the store, without a separate cutting charge. The second door panel is a spare.

| Qty | Part and article number | Unit | Total | Purpose |
|---:|---|---:|---:|---|
| 1 | [Poplar plywood 8 mm, 5814807](https://www.hornbach.ch/de/conf/sperrholzplatte-pappel-a-b-2520x1850x8-mm/5814807/), 300 × 250 mm | 1.90 | 1.90 | Back |
| 2 | Same, 166 × 230 mm | 0.95 | 1.90 | Door and spare panel |
| 1 | Same, 102 × 230 mm | 0.60 | 0.60 | Electronics cover |
| 2 | Same, 142 × 250 mm | 0.90 | 1.80 | Sides |
| 2 | Same, 284 × 142 mm | 1.00 | 2.00 | Top and bottom |
| 1 | Same, 142 × 234 mm | 0.85 | 0.85 | Divider |
| 1 | [Ponal Classic wood glue, 120 g, 2540321](https://www.hornbach.ch/de/p/ponal-classic-holzleim-weissleim-120-g/2540321/) | 3.95 | 3.95 | Gluing the body |
| 4 | [ALBERTS steel hinge 31.5 × 25 mm, 8062997](https://www.hornbach.ch/de/p/alberts-scharnier-schmal-mit-vernietetem-messingstift-31-5-x-25-mm-sendzimirverzinkt/8062997/) | 1.50 | 6.00 | Door and cover |
| | **Total** | | **19.00** | |

## JUMBO Villmergen

| Qty | Part and article number | Unit | Total | Purpose |
|---:|---|---:|---:|---|
| 1 | [Hettich slide-on magnetic catches, 2 cm, pack of two, 6936427](https://www.jumbo.ch/de/maschinen-werkstatt/beschlaege-zubehoer/beschlaege/scharniere-schnaepper/hettich-aufschieb-magnetschnaepper--2-cm/p/6936427) | 6.75 | 6.75 | Hold the door and the cover closed |
| | **Total** | | **6.75** | |

## Conrad

Ordered online on 25 October 2026. HORNBACH and JUMBO had no 2.9 × 6.5 mm countersunk tapping screws, and Bastelgarage sells no tapping screws or loose M3 nuts, so we ordered all screws from Conrad. The smallest pack is 100 pieces. Prices are from the order confirmation, delivery was free.

| Qty | Part and article number | Unit | Total | Used for |
|---:|---|---:|---:|---|
| 1 | TOOLCRAFT countersunk screws M3 × 16, hex socket, DIN 7991, stainless, 100 pcs, 401632 | 4.00 | 4.00 | Rails, mounting plate |
| 1 | TOOLCRAFT countersunk screws M3 × 20, hex socket, DIN 7991, stainless, 100 pcs, 401634 | 5.00 | 5.00 | Servo holder |
| 1 | TOOLCRAFT hex nuts M3, DIN 934, 100 pcs, 815624 | 1.30 | 1.30 | Nuts in the printed parts |
| 1 | TOOLCRAFT washers 3.2 × 7 mm, DIN 125, 100 pcs, 814628 | 1.48 | 1.48 | Servo holder, front panel, name plate |
| 1 | TOOLCRAFT countersunk tapping screws 2.9 × 6.5, DIN 7982, 100 pcs, 521913 | 2.34 | 2.34 | Hinges, catches, DC holder, top rail |
| 1 | LIKO pan-head tapping screws 2.9 × 9.5, DIN 7981, stainless, 100 pcs, 839539 | 3.70 | 3.70 | Front panel, name plate |
| 1 | TOOLCRAFT pan-head tapping screws 2.2 × 6.5, DIN 7981, 100 pcs, 827354 | 1.53 | 1.53 | Clock, servo horn on the latch |
| 1 | SWG wire nails 1.2 × 20 mm, 500 g, 1205222 | 8.25 | 8.25 | Reserve, not part of the build plan |
| | **Total** | | **27.60** | |

## HORNBACH Affoltern am Albis

Reserved online on 16 November 2026 and picked up in the store. During the build some printed parts were replaced by bought parts ([assembly.md](assembly.md#changes-from-the-original-design)). Prices are from the order confirmation and the receipt.

| Qty | Part and article number | Unit | Total | Purpose |
|---:|---|---:|---:|---|
| 1 | [D-shaped handle, metal, matt black, 64 mm hole spacing, 12469395](https://www.hornbach.ch/de/p/moebelgriff-d-buegelgriff-metall-schwarz-matt-72-x-8-x-35-mm-lochabstand-64-mm/12469395/) | 2.20 | 2.20 | Door handle |
| 1 | [Furniture knob, matt black, Ø 23 × 22 mm, 12307436](https://www.hornbach.ch/de/p/moebelknopf-schwarz-matt-o-23-x-22-mm/12307436/) | 3.70 | 3.70 | Knob of the cover |
| 2 | [Tarrox self-adhesive bumpers Ø 20 × 6 mm, pack of 3, 10565336](https://www.hornbach.ch/de/p/anschlagpuffer-tarrox-selbstklebend-transparent-o-20-x-6mm-3-stueck/10565336/) | 1.70 | 3.40 | Four feet |
| 1 | [Set of 24 wedges, 1 to 6 mm, 3291972](https://www.hornbach.ch/de/p/unterlegkeile-24-tlg-in-1-2-3-4-5-6-mm-je-4-stueck-farblich-assortiert/3291972/) | 2.95 | 2.95 | 2 mm gap while hanging the door and the cover |
| 6 | Pan-head screws M4, loose, three lengths, 2 of each | 0.14 to 0.20 | 1.10 | Handle, closing hook and knob |
| | Washers M4, loose, sold by weight | | 0.05 | Handle, closing hook and knob |
| | **Total** | | **13.40** | |

## Wiesershop

| Qty | Part and article number | Unit | Total | Purpose |
|---:|---|---:|---:|---|
| 1 | [Clear acrylic rod Ø 5 mm × 1 m, 31.15005.1](https://shop.wiesermodell.ch/pi/Architektur-Modellbau/Kunststoff-Profile/Rundstaebe2/acrylglas-rundstab-5-mm-x-1-m.html) | 8.90 | 8.90 | Light pipe, a piece of 26 mm |
| | **Total** | | **8.90** | |

## Tools and consumables

Bought with the HORNBACH order of 16 November 2026 for the build. They are not counted in the hardware budget.

| Qty | Item and article number | Total |
|---:|---|---:|
| 1 | [Pattfield wood drill bit set Ø 3–10 mm, 8 pieces, 12200164](https://www.hornbach.ch/de/p/holzbohrer-set-pattfield-o-3-10-mm-mit-rundschaft-8-tlg/12200164/) | 6.90 |
| 1 | [Alpen wood drill bit Ø 12 mm, 4049443](https://www.hornbach.ch/de/p/alpen-holzbohrer-o-12-mm/4049443/) | 4.65 |
| 1 | [Pattfield HSS drill bit set Ø 1–10 mm, 19 pieces, 12200181](https://www.hornbach.ch/de/p/hss-metallbohrer-set-pattfield-o-1-10-mm-mit-rundschaft-19-tlg/12200181/) | 18.50 |
| 1 | [Wolfcraft countersink Ø 12 mm, 5115655](https://www.hornbach.ch/de/p/wolfcraft-senker-o-12-mm-6-kt/5115655/) | 6.90 |
| 1 | [RAUTNER sandpaper 115 × 280 mm, grit 60 to 240, 10 sheets, 10501475](https://www.hornbach.ch/de/p/rautner-schleifpapier-alox-plus-fuer-handschleifer-schwingschleifer-115-x-280-mm-k-60-80-120-180-240-ungelocht-10-stueck/10501475/) | 7.95 |
| 1 | [Cork sanding block 120 × 40 × 60 mm, 3885471](https://www.hornbach.ch/de/p/kork-schleifklotz-120x40x60-mm/3885471/) | 3.45 |
| | **Total** | **48.35** |
