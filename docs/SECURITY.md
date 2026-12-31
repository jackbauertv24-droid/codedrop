# Security

## Where secrets are

| Secret | Where it is | Never in |
|---|---|---|
| Bark device key and encryption key | The app's private storage on each phone | This repository, the log, status messages, backups |
| SMS, senders, codes | The app's private database, until 30 days after delivery | The log, status messages, backups |
| Signing key | GitHub's encrypted secrets, and the owner's own copy | This repository, the build job |

## How the repository stays clean

- Every push is scanned for secrets, including the history, before anything is built. Key and app files are refused.
- GitHub's own push protection refuses recognisable keys before they become public.
- Tests use invented data only.
- The signing key is visible to one job only, which runs no code of the project or its libraries.
- The actions used are pinned to exact commits, and every library and tool Gradle downloads must match the checksum in
  `gradle/verification-metadata.xml`.

## On the phone

- Every message is encrypted with AES-256 before it leaves the phone; without a valid key nothing is sent. Only https is used.
  Bark's server and Apple see when a message arrives and how long it is, not what it says.
- Bark's encryption does not detect changes: someone who controlled the server could damage a message or repeat an old one, but not read it.
- The app accepts no connections. No network is trusted more than another, the home network included.
- There is no permission to send SMS, so Android would refuse any attempt.
- Android installs an update only if it is signed with the same key as the installed app.
- Someone who holds the unlocked phone can read the settings. If a phone is lost, change the encryption key in the Bark app and on the other phones.

## Checking a release

Each release carries a certificate of which commit it was built from: `gh attestation verify codedrop.apk --repo jackbauertv24-droid/codedrop`
