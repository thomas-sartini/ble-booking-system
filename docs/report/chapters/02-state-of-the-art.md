# State of Research and Practice

This chapter describes how equipment is lent today, how wireless technologies and smartphones are used at doors, which security problems they have, and what this means for the project. The decisions of the project are explained in Chapter 3.

## Equipment Lending in Practice

Many universities manage their equipment with web-based booking systems such as leihs, an open-source system used by several Swiss universities [@leihs]. Users reserve online, but handover and return still take place at a staffed counter.

Self-service lockers remove the counter: at the University of Warwick, students open a laptop locker with their university card [@warwickLockers]. The locker depends on the campus card system and records a loan rather than the actual time of use.

In both examples, either the handover needs staff, or it is automated without a link to booking and billing. This is the gap that the research question in Chapter 1 addresses.

## Wireless Identification

### Near Field Communication

Near Field Communication (NFC) works over a few centimetres. Contactless cards for payment, transport and building access follow ISO/IEC 14443, and a smartphone can act as such a card: Android has supported card emulation by an app since version 4.4 [@androidHce], iOS offers it for cards in Apple Wallet. NFC needs no pairing (the one-time exchange of keys with which Bluetooth devices learn to trust each other), and the short range shows that the user wants to open the door.

### Bluetooth Low Energy

Bluetooth Low Energy (BLE) is the energy-saving part of the Bluetooth standard, built into almost every smartphone and used, for example, in beacons and smart locks. It reaches several metres. A device sends short advertising packets, so that a phone finds it without a connection. After connecting, data is usually exchanged through the Generic Attribute Profile (GATT) as small values, called characteristics [@bluetoothLePrimer]. Since Android 10 and iOS 11, apps can also open a channel of the Logical Link Control and Adaptation Protocol (L2CAP), which carries a continuous data stream [@androidL2cap; @appleL2cap]. Unlike NFC, BLE usually needs an app, and its range alone does not show that the user wants to open a door.

### The Smartphone as a Key

Both technologies are used today to turn a smartphone into a key:

- **Campus cards over NFC.** Since 2018, Apple Wallet can hold contactless student ID cards that also open doors on campus [@appleStudentId]. Clemson University was one of the first to use them with its existing card readers [@hidSeosWallet].
- **Hotel keys over BLE.** Hotel chains such as Hilton send a digital room key to the guest's app. The guest opens the app and holds the phone near the lock [@hiltonDigitalKey].
- **Offline locks in buildings.** Systems such as Salto KS send keys to phones over the cloud. A lock that loses its connection decides with data stored on the lock itself [@saltoOffline].
- **Cars.** The Digital Key 3.0 specification of the Car Connectivity Consortium uses BLE to authenticate the phone and Ultra-Wideband (UWB) to measure its distance to the car, with NFC as a fallback [@cccDigitalKey3].
- **One standard for doors.** In February 2026, the Connectivity Standards Alliance released Aliro 1.0, a vendor-independent standard for opening doors with a phone over NFC, BLE or BLE with UWB. Apple, Google and Samsung plan to support it in their wallets [@aliro2026].

In these examples, the phone takes the place of a card or a key, and with Digital Key and Aliro, shared standards now exist next to proprietary systems.

## Security of Wireless Access Control

### General Challenges

Wireless identification has some typical weaknesses, independent of the technology:

- **Cloned credentials.** Weak cryptography allows copies. The widely used MIFARE Classic cards were broken in 2008 [@garcia2008mifare], and in 2024 researchers still forged keys for about three million hotel locks that use them [@unsaflok2024].
- **Replay.** A recorded message can be sent again later, unless it contains something fresh, such as a random challenge, or is valid only once.
- **Relay.** An attacker forwards the radio signal between a distant key and the lock. Strong encryption does not help, because the messages are not changed. Relay attacks opened and started cars [@francillon2011relay] and allowed payments from a locked iPhone [@radu2022emv]. Only a secure distance measurement prevents them, which is why newer standards add UWB and Bluetooth 6.0 added Channel Sounding [@bluetoothCore6].
- **Revocation without a network.** A lock without its own network connection learns about a revoked key only through a phone. If the revoked user keeps the phone offline, the lock keeps opening [@ho2016smartlocks].

### BLE Locks

Several studies looked at BLE smart locks. Ho et al. analysed five commercial locks and found, besides the revocation problem, that automatic unlocking measures whether a phone is near, not whether the user wants to open the door [@ho2016smartlocks]. Rose and Ramsey opened 12 of 16 BLE locks over the air, partly because of passwords in plain text or predictable values [@rose2016picking]. Over 45 % of more than 18,900 analysed Android apps did not protect their BLE data themselves [@sivakumaran2019ble].

The BLE link itself can be weakened: downgrade attacks force a short key or a weaker pairing method [@antonioli2020knob; @zhang2020breaking]. Relay attacks also work against BLE: NCC Group unlocked cars and smart locks from far outside the radio range [@nccgroup2022relay], and Staat et al. even manipulated a Bluetooth distance measurement while relaying over 90 m [@staat2022relay].

In these examples, locks failed where they relied on the BLE link alone, on reusable secrets, or on the presence of a phone as a sign of intent.

## Standards, Practices and Alternatives

For each part of such a system, there are established standards and alternatives:

- **Credentials.** Cards follow ISO/IEC 14443; for phones, there are Digital Key for cars and Aliro for doors [@cccDigitalKey3; @aliro2026]. A related standard is ISO/IEC 18013-5 for the mobile driving licence: the phone presents data signed by the issuer, and the reader checks it without a network. The connection starts with NFC or a Quick Response (QR) code, and the data can be transferred over BLE [@iso18013-5].
- **Secure connection.** A connection can be protected by BLE pairing, by encryption in the app itself, or by a standard protocol such as Transport Layer Security (TLS). TLS 1.3 is the current version [@rfc8446]; TLS 1.2 is still widely supported [@rfc5246].
- **Signed permissions.** A permission signed by a trusted issuer can be checked without a network. Common formats are JSON Web Signature and JSON Web Token, which carry the data as JavaScript Object Notation (JSON) [@rfc7515; @rfc7519; @rfc7518].
- **Keys in the phone.** Phones keep private keys in secure hardware, so that an app can use a key but not read it: the Android Keystore, on some devices with a separate security chip (StrongBox) [@androidKeystore], and the Secure Enclave on Apple devices [@appleSecureEnclave].
- **Proximity.** A user action, such as a tap in the app or holding the phone to a reader, shows intent. A secure distance measurement with UWB or Channel Sounding also prevents relay attacks, but needs newer hardware on both sides.
- **Alternatives to wireless.** A personal identification number (PIN) or a QR code needs only simple hardware, but can be shared or copied. A counter with staff needs no technology at the door, but limits the opening hours.
- **Offline operation.** Local-first software keeps the data on the device first, so it keeps working without a network and synchronises later [@kleppmann2019localfirst]. If messages may arrive more than once, they must be processed idempotently: processing the same message twice has the same effect as processing it once [@kleppmann2017ddia].
- **Passwords.** The Open Worldwide Application Security Project (OWASP) recommends the password hashing function Argon2id for storing passwords [@owaspPasswordStorage]. It is standardised in Request for Comments (RFC) 9106 [@rfc9106].

## Relevance to the Project

The following table lists the main findings and the questions they raise for the design. Chapter 3 explains how the project answers them.

| Finding | Question for the design |
|:--|:--|
| Booking, handover and billing are separate in the examples shown | How can booking, handover and billing be linked without staff at the handover? |
| In the examples shown, the phone takes the place of the card, over NFC and BLE | Which wireless technology suits a phone as the key to a lending box? |
| The security of the BLE link can be downgraded | How is the connection protected if BLE pairing is not enough? |
| Reusable secrets can be copied or replayed | How can an access be proved so that a copied or recorded message cannot be used again? |
| Keys can be kept in secure hardware | How is the key of a user protected on the phone? |
| Only a secure distance measurement stops relay attacks | How is the risk of relay attacks handled without such hardware? |
| Offline locks learn about revocations late and can lose events | How does an offline lock learn about revocations, and how are its events kept until they reach the backend? |
| Proximity alone is no proof of intent | How does the user show that the door should open? |
| Messages may arrive more than once | How is a repeated message handled? |

: Findings and questions for the design
