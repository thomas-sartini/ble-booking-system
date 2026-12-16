# State of Research and Practice

This chapter describes how equipment is lent today, which wireless technologies identify people at a door, and how smartphones are used as keys. It then looks at the security problems of wireless access control and at the standards, practices and alternatives in this field, and states what the findings mean for the project. The decisions of the project are explained in Chapter 3.

## Equipment Lending in Practice

Many universities manage their equipment with web-based booking systems. One example is leihs, an open-source system developed at the Zurich University of the Arts and used by several Swiss universities [@leihs]. Users reserve equipment online, but the handover and the return still take place at a counter with staff.

Self-service lockers remove the counter. At the University of Warwick, for example, students open a laptop locker with their university card [@warwickLockers]. The locker automates the handover, but it depends on the campus card system and records a loan rather than the actual time of use.

In these two examples, the booking is either linked to a handover by staff, or the handover is automated without a link to the booking and the billing. This is the gap that the research question in Chapter 1 addresses.

## Wireless Identification

### Near Field Communication

Near Field Communication (NFC) works over a distance of a few centimetres. Contactless cards for payment, public transport and building access are based on the standard ISO/IEC 14443. A smartphone can act as such a card: Android has supported card emulation by an app since version 4.4 [@androidHce], and iOS offers it for cards in Apple Wallet. NFC needs no pairing, and because the user has to hold the phone to the reader, the short range also shows that the user wants to open the door.

### Bluetooth Low Energy

Bluetooth Low Energy (BLE) is the energy-saving part of the Bluetooth standard and is built into almost every smartphone. It reaches several metres. A phone that connects to a BLE device exchanges data through attributes (GATT). Since Android 10 and iOS 11, apps can also open L2CAP channels, which carry a continuous data stream like a network connection [@androidL2cap; @appleL2cap]. Unlike NFC, BLE usually needs an app, and the longer range alone does not show that the user wants to open a door.

### The Smartphone as a Key

Both technologies are used today to turn a smartphone into a key:

- **Campus cards over NFC.** Since 2018, Apple Wallet can hold contactless student ID cards that also open doors on campus [@appleStudentId]. Clemson University was one of the first to use them with its existing card readers [@hidSeosWallet].
- **Hotel keys over BLE.** Hotel chains such as Hilton send a digital room key to the guest's app. The guest opens the app and holds the phone near the lock [@hiltonDigitalKey].
- **Offline locks in buildings.** Systems such as Salto KS send keys to phones over the cloud. A lock that loses its connection decides with data stored on the lock itself [@saltoOffline].
- **Cars.** The Digital Key 3.0 specification of the Car Connectivity Consortium uses BLE to authenticate the phone and Ultra-Wideband (UWB) to measure its distance to the car, with NFC as a fallback [@cccDigitalKey3].
- **One standard for doors.** In February 2026, the Connectivity Standards Alliance released Aliro 1.0, a vendor-independent standard for opening doors with a phone over NFC, BLE or BLE with UWB. Apple, Google and Samsung plan to support it in their wallets [@aliro2026].

In these examples, the phone takes the place of a card or a key, and with Digital Key and Aliro, shared standards now exist next to the proprietary systems.

## Security of Wireless Access Control

### General Challenges

Wireless identification has some typical weaknesses, independent of the technology:

- **Cloned credentials.** If a credential uses weak cryptography, it can be copied. The widely used MIFARE Classic cards were broken in 2008 [@garcia2008mifare]. In 2024, researchers still forged keys for about three million hotel locks that use these cards [@unsaflok2024].
- **Replay.** A recorded message can be sent again later, unless it contains something fresh, such as a random challenge, or is valid only once.
- **Relay.** An attacker forwards the radio signal between a distant key and the lock. This works even with strong encryption, because the messages are not changed. Relay attacks opened and started cars with keyless entry [@francillon2011relay] and allowed payments from a locked iPhone [@radu2022emv]. Only a secure distance measurement prevents them. This is why the newer standards add UWB, and why Bluetooth 6.0 added Channel Sounding in 2024 [@bluetoothCore6].
- **Revocation without a network.** A lock without its own network connection learns about a revoked key only through a phone. If the revoked user keeps the phone offline, the lock keeps opening [@ho2016smartlocks].

### BLE Locks

Several studies looked at BLE smart locks in particular. Ho et al. analysed five commercial locks [@ho2016smartlocks]. Besides the revocation problem above, they found that automatic unlocking measures whether a phone is near, not whether the user wants to open the door. At DEF CON 24, Rose and Ramsey opened 12 of 16 BLE locks over the air, partly because the locks sent passwords in plain text or used predictable values [@rose2016picking]. An analysis of more than 18,900 Android apps found that over 45 % of them did not protect their BLE data at the application layer [@sivakumaran2019ble].

The security of the BLE link itself is also limited: both the key negotiation and secure pairing can be downgraded by an attacker [@antonioli2020knob; @zhang2020breaking]. Newer work shows that relay attacks also work against BLE. In 2022, NCC Group relayed BLE traffic to unlock cars and smart locks from far outside the radio range [@nccgroup2022relay]. In the same year, Staat et al. opened a car and a smart lock by relaying the analogue radio signal, and manipulated a Bluetooth distance measurement while relaying over 90 m [@staat2022relay].

In the examples shown, the locks were attacked where they relied on the BLE link alone, on reusable secrets, or on the presence of a phone as a sign of intent.

## Standards, Practices and Alternatives

For each part of such a system, there are established standards and alternatives:

- **Credentials.** Cards follow ISO/IEC 14443; for phones, there are Digital Key for cars and Aliro for doors [@cccDigitalKey3; @aliro2026]. A related standard is ISO/IEC 18013-5 for the mobile driving licence: the phone presents data signed by the issuer, and the reader checks it without a network. The connection starts with NFC or a QR code, and the data can be transferred over BLE [@iso18013-5].
- **Secure connection.** A connection can be protected by BLE pairing, by own encryption at the application layer, or by a standard protocol such as TLS. TLS 1.3 is the current version [@rfc8446]; TLS 1.2 is still widely supported [@rfc5246].
- **Signed permissions.** A permission signed by a trusted issuer can be checked without a network. Common formats are JSON Web Signature and JSON Web Token [@rfc7515; @rfc7519; @rfc7518].
- **Keys in the phone.** Phones keep private keys in secure hardware, so that an app can use a key but not read it: the Android Keystore, on some devices with a separate security chip (StrongBox) [@androidKeystore], and the Secure Enclave on Apple devices [@appleSecureEnclave].
- **Proximity.** A user action, such as a tap in the app or holding the phone to a reader, shows intent. A secure distance measurement with UWB or Channel Sounding also prevents relay attacks, but needs newer hardware on both sides.
- **Alternatives to wireless.** A PIN or a QR code needs only simple hardware, but can be shared or copied. A counter with staff needs no technology at the door, but limits the opening hours.
- **Offline operation.** Local-first software keeps working without a network and synchronises later [@kleppmann2019localfirst]. If messages may arrive more than once, they must be processed idempotently, so that a repeated message has no further effect [@kleppmann2017ddia].
- **Passwords.** OWASP recommends Argon2id for storing passwords [@owaspPasswordStorage], standardised in RFC 9106 [@rfc9106].

## Relevance to the Project

The following table shows what the findings mean for the project.

| Finding | Implication for the project |
|:--|:--|
| Booking, handover and billing are separate in the examples shown | The system has to link all three, without staff at the handover |
| In the examples shown, the phone takes the place of the card, over NFC and BLE | Using the phone as a key follows current practice; the choice of technology needs a reason (Chapter 3) |
| The security of the BLE link can be downgraded | Security must not depend on BLE pairing alone |
| Reusable secrets can be copied or replayed | Every access must be proved with something fresh and bound to one booking |
| Keys can be kept in secure hardware | The key of a user should not leave the phone |
| Only a secure distance measurement stops relay attacks | Without such hardware, a remaining risk must be accepted and limited |
| Offline locks learn about revocations late and can lose events | The lock needs its own record, and permissions must expire on their own |
| Proximity alone is no proof of intent | Opening must require an explicit action of the user |
| Messages may arrive more than once | Repeated messages must have no further effect |
