# State of Research and Practice

This chapter looks at how equipment is lent today, how smartphones are used as keys, what is known about the security of Bluetooth Low Energy (BLE) locks, and which standards and practices the project builds on. The last section shows what the project takes from them. Chapter 3 explains the decisions in detail.

## Equipment Lending in Practice

Many universities manage their equipment with web-based booking systems. One example is leihs, an open-source system developed at the Zurich University of the Arts and used by several Swiss universities [@leihs]. Users reserve equipment online, but the handover and the return still take place at a counter with staff.

Self-service lockers remove the counter. At the University of Warwick, for example, students open a laptop locker with their university card [@warwickLockers]. Such lockers automate the handover, but they depend on the campus card system and on one locker vendor, and they record a loan rather than the actual time of use.

Existing solutions therefore either link the booking to a handover by staff, or automate the handover without a link to the booking and the billing. This is the gap that the research question in Chapter 1 addresses.

## The Smartphone as a Key

Smartphones already replace access cards in two ways. Over NFC, phones can carry a student ID: Apple Wallet has supported contactless student ID cards since 2018, and they also open doors on campus [@appleStudentId]. This requires NFC readers and a credential vendor that works with the platform provider.

Over BLE, commercial access control systems issue digital keys to phones. In Salto KS, for example, a lock that loses its connection to the cloud decides with data stored on the lock itself [@saltoOffline]. Both Android, from API level 29, and iOS, from version 11, let apps open L2CAP connection-oriented channels to a BLE device. These channels carry a data stream, which makes standard protocols such as TLS possible over BLE [@androidL2cap; @appleL2cap].

## Security of BLE Locks

Ho et al. analysed five commercial smart locks [@ho2016smartlocks]. Most of them have no Internet connection and rely on the phone to relay messages from the server. A user whose access was revoked can therefore keep the phone offline and keep opening the lock, without leaving a trace in the log. The authors recommend eventual consistency: every honest phone that connects brings the latest state to the lock. They also show that automatic unlocking measures whether a phone is near, not whether the user wants to open the door, so doors open by accident or through a relay.

Practical tests confirm this. At DEF CON 24, Rose and Ramsey opened 12 of 16 BLE locks over the air, partly because they sent passwords in plain text or used predictable nonces [@rose2016picking]. In 2022, NCC Group relayed BLE traffic to unlock cars and smart locks from outside the radio range; link-layer encryption did not prevent this [@nccgroup2022relay]. The security built into BLE is limited as well: both the key negotiation and secure pairing can be downgraded by an attacker [@antonioli2020knob; @zhang2020breaking].

Four lessons follow: secure the connection above the BLE link, use fresh challenges instead of reusable secrets, require an explicit action of the user, and let the lock keep its own record of what happened.

## Standards and Practices

- **Signed tokens:** JSON Web Signature and JSON Web Token define compact, signed messages; ES256 signs them with elliptic curves [@rfc7515; @rfc7519; @rfc7518].
- **Encrypted connections:** TLS 1.3 is the current version of TLS [@rfc8446]; TLS 1.2 is still widely supported [@rfc5246].
- **Keys bound to a device:** the Android Keystore keeps key material out of the app process and inside secure hardware; devices from Android 9 can use a separate security chip called StrongBox [@androidKeystore].
- **Password storage:** OWASP recommends Argon2id for storing passwords [@owaspPasswordStorage]; the algorithm is standardised in RFC 9106 [@rfc9106].
- **Offline operation:** local-first software keeps working without a network and synchronises later [@kleppmann2019localfirst]. If messages may arrive more than once, they must be processed idempotently, so that a repeated message has no further effect [@kleppmann2017ddia].
- **Shared mobile code:** Kotlin Multiplatform shares code between Android and iOS and has been stable since November 2023 [@jetbrainsKmpStable].

## Relevance to the Project

The following table shows what the project takes from the work above.

| Finding | Application in the project |
|:--|:--|
| The security of the BLE link is not sufficient | TLS over a BLE L2CAP channel, plus a signed challenge |
| Reusable secrets can be copied or replayed | Short-lived tickets signed with ES256, and a fresh challenge per connection |
| Keys must not leave the phone | Device key in the Android Keystore, in StrongBox where available |
| Locks without their own log lose events | The terminal stores every check-in and check-out as a signed receipt |
| Revocation must not depend on a phone that stays offline | Check-in tickets are valid for at most 30 minutes, so a blocked device cannot start new loans for long |
| Eventual consistency between lock and server | Every phone that connects carries signed updates from the backend to the terminal and pending receipts back to the backend |
| Messages may arrive more than once | The backend applies each receipt only once |
| Proximity alone is no proof of intent | Check-in and check-out only start with a tap in the app |
| Passwords must be stored securely | Argon2 in the backend |
| Booking, handover and billing are separate today | One system links booking, use and invoice |

<!-- TODO: Ask Thomas before the submission whether the iOS app has a device key by then. If yes, add the iOS keychain / Secure Enclave to the row "Keys must not leave the phone". -->
