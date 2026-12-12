# Dictate Bubble

Dictate Bubble puts a mic button over any Android keyboard. Tap to record, then tap again to transcribe and insert the text. Touch and hold while recording to cancel. You can copy or retry past recordings in the app.

Derived from [Dictate Keyboard](https://github.com/DevEmperor/DictateKeyboard) by DevEmperor (Apache-2.0). This project is not affiliated with or endorsed by its author.

## Setup on HyperOS or MIUI

Autostart and the **No restrictions** battery mode are the main fix for the bubble disappearing.

1. Open Dictate Bubble and enable its accessibility service.
2. Grant microphone and notification permissions.
3. Set the battery mode to **No restrictions** and turn on Autostart.
4. Optional: Let the watchdog restart the service if the system stops it. Run this command once from a computer with ADB:

   ```sh
   adb shell pm grant io.github.jamir_boop.dictatebubble android.permission.WRITE_SECURE_SETTINGS
   ```

   After the service connects once, the watchdog tries to restore it if it is off. The watchdog does not help after a force stop. The app stays stopped until you open it again.

## Providers

Enter an OpenAI-compatible base URL, model and API key, then save. The default transcription provider is Groq. Leave the language blank for automatic detection. Optional cleanup sends the transcript to a separate chat endpoint. If cleanup fails, the app uses the original transcript.

In **Base URLs (tried in order)**, separate addresses with spaces, commas, or new lines. For example, to try home Wi-Fi before ZeroTier, enter:

```text
http://192.168.18.4:8330/v1 http://192.168.196.148:8330/v1
```

All primary addresses use the same model and key. The app tries the next address only after a network failure. An HTTP error stops the search.

To enable **Fallback**, enter its API key. If no primary address answers, the app sends audio directly to the fallback provider (Groq by default, with `whisper-large-v3-turbo`). Leave the fallback key blank to keep this off.

At startup and when a network or VPN becomes available, the app retries network failures from the last 24 hours, up to three times per recording. It copies recovered text to the clipboard and shows a notification. It does not insert this text into the active field.

Recordings and history stay on the device except for data sent to the providers you select. Use HTTPS unless you trust the network and the server.

## Build

With Android SDK 36 installed, run `./gradlew :app:assembleRelease`. For a signed build, put the signing properties (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) in `~/.config/dictate-build/keystore.properties`.
