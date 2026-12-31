# CodeDrop

Turns a spare Android phone into a drop-off point for SMS. Every SMS that arrives on any SIM in the phone is sent,
encrypted, to your iPhone through [Bark](https://github.com/Finb/Bark), so login codes for your other SIMs reach you
wherever you are. Put the phone on a charger and forget about it.

- Android 8 to 17, one SIM or two. Several phones work side by side, each on its own.
- Receives only. It has no permission to send SMS.
- Keeps messages while offline and sends them later.
- Starts by itself after a restart, and updates itself on Android 12 and later.
- Tells you, silently, when it restarted, updated or has a problem.

## Setting up a phone

1. In the phone's browser, download `codedrop.apk` from the [latest release](https://github.com/jackbauertv24-droid/codedrop/releases/latest) and open it.
2. Open CodeDrop and work through the steps it shows at the top.
3. Enter a phone name, your Bark device key and the 32-character encryption key. In the Bark app, set
   **Push Encryption** to AES256, CBC, pkcs7, with the same key.
4. Press **Save and send a test**.
5. Switch off the SIM PIN and the screen lock, so that the phone can recover from a power cut on its own.

Leave it somewhere open and cool: an old phone charging in a closed drawer can overheat.

## Status codes

Status messages arrive in Bark without sound, in the group *CodeDrop status*, titled like `Home 1 · E31 · v12`:
phone, code, app version. The same problem is reported at most once a day.

| Code | Meaning |
|---|---|
| OK | The phone restarted or the app was updated |
| E11 | CodeDrop is no longer the default SMS app, so nothing can arrive |
| E21 | Bark could not be reached for 10 minutes or more (sent afterwards) |
| E22 | Bark refuses a message |
| E31 | The update check failed |
| E32 | An update could not be downloaded, or the file was damaged |
| E33 | Android refused an update |
| E34 | An update needs a tap on the phone |
| E41 | The SIM is gone or not ready |
| E42 | An SMS could not be saved on the phone (it was sent directly) |
| E43 | A picture message arrived; these are not supported |
| E51 | The app crashed; the message names the file and line |
| E52 | An unexpected error; the message names the file and line |

## The project

Everything is tested, built, signed and published by [GitHub Actions](.github/workflows/build.yml); no other computer is involved.
See [how it works](docs/DESIGN.md) and [how secrets are kept out](docs/SECURITY.md).
