# How it works

SMS is something this project puts up with, not something it builds on: it only receives SMS, because others insist on
sending codes that way, and everything after that goes over the internet, encrypted.

## The way of an SMS

1. Android hands the SMS to CodeDrop, because it is the default SMS app (`SmsReceiver`).
2. It is saved in the app's private database (`Store`).
3. It is encrypted and sent to Bark at once (`Sender`, `Bark`).
4. If that fails, Android starts the app again as soon as there is a connection (`SendJob`). The pauses grow from
   10 seconds to an hour, and it never gives up. All waiting SMS share one pause, and a new SMS brings it back to 10 seconds.
5. 30 days after delivery it is deleted.

If the app is stopped between Bark accepting a message and noting so, the message arrives twice. The other way round, it could be lost.

## Decisions

| Decision | Reason |
|---|---|
| Default SMS app | Android delays some login codes by three hours for all other apps |
| No permanently running service | Android starts the default SMS app for every SMS anyway; less to break, no permanent notification |
| Messages only in the app's own database, not in Android's shared one | Other apps with SMS permission cannot read them. After changing to another SMS app, that app does not show them |
| A code is shown only if the text speaks of one | Otherwise amounts and dates would be taken for codes |
| No libraries in the app | Less to trust and to update |
| Android 8 to 11 do not update by themselves | They always ask for a tap |
| Every successful change is published to all phones | No waiting for approvals. Android does not go back to an older version, so a bad one is repaired by a newer one |

## The files

| File | Task |
|---|---|
| `Receivers.kt` | Everything Android calls: SMS, restart, and the empty parts a default SMS app must have |
| `Store.kt` | Messages and the waiting line |
| `Sender.kt` | Empties the waiting line |
| `Note.kt`, `Codes.kt` | What the notification says; finding the code; encryption |
| `Bark.kt` | The connection to Bark |
| `Jobs.kt` | Later attempts and the hourly round |
| `Updater.kt` | Updates |
| `Reports.kt` | Log and status messages |
| `Phone.kt` | SIMs, connection, battery |
| `Config.kt` | Settings |
| `MainActivity.kt` | The screen |

Another way of delivery would be a second class next to `Bark`, and a note per message of who has received it.
