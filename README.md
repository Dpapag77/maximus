# Maximus

**Say a wake word, and your phone answers. No hands.**

Maximus is an Android app that listens for a wake word (like "Hey Claude", or one you pick) and then either:

- starts a **Claude voice chat** in the Claude app, or
- does a **phone command** for you: text someone, call someone, play music, get directions, find where you parked, or get help in an emergency.

It was built for driving, so you never have to reach for your phone.

> Maximus is an independent project. It is not made by, affiliated with, or endorsed by Anthropic. "Claude" is a trademark of Anthropic. Maximus just opens the official Claude app that you already have installed.

---

## What it can do

After the wake word you'll hear a beep. Then say:

| Say | What happens |
|---|---|
| *(nothing, or a question)* | Opens Claude and starts a voice chat |
| "Text Mom I'm on my way" | Reads it back to you and only sends it if you say "yes" |
| "Call Mom" | Calls them |
| "Open YouTube Music" / "Play Purple Rain" / "Play Prince on Spotify" | Opens or plays music |
| "Pause" / "Play" / "Skip" / "Go back" / "Turn it up" / "Turn it down" | Controls whatever is playing |
| "Take me home" / "Navigate to Costco" | Starts Google Maps directions |
| "Where did I park?" | Shows where your car was when your phone disconnected from it |
| "Emergency" / "Help me" | Gives you 3 seconds to say "cancel", texts your emergency contacts your location, then asks if you want to call 911 |

Also:

- **Car mode**: starts listening when your car's Bluetooth connects, stops when it disconnects.
- **Reads texts out loud** while it's listening, and lets you reply by voice.
- **Your own wake word**: "Hey Jarvis", "Okay Buddy", whatever you like.
- **Teach my voice**: say the wake word 5 times and read 3 short sentences, and Maximus only wakes up for you, not passengers, the radio or the TV. It saves a short list of numbers describing your voice, never recordings, and it stays on your phone.
- **Goodbye chime** when a Claude voice chat ends, so you know it's listening again.

## Is it safe? What do the permissions do?

Maximus asks for a lot of permissions, so here is exactly what each one is for. Every feature can be switched off, and you only need to grant the permissions for the features you use.

**There is no internet permission.** Maximus itself cannot send anything anywhere. Android shows this on the install screen. The wake word is heard by a speech model that runs entirely on your phone.

| Permission | Why |
|---|---|
| Microphone | To hear the wake word. Listening happens on the phone; no audio is saved or sent. |
| Accessibility ("voice starter") | To press the voice mode button inside the Claude app for you. It is limited to the Claude app in its settings, and only acts right after the wake word. |
| Notifications | To show the "listening" notification Android requires. |
| Notification access (optional) | To read new texts out loud. Only messaging notifications are read, and nothing is stored. |
| Contacts (optional) | To find the person you ask to text or call. |
| Send texts / Make calls (optional) | For "Text Mom…" and "Call Mom". Texts are always read back to you first. |
| Location (optional) | For emergency texts and "Where did I park?". Only used at those moments. |
| Bluetooth (optional) | For car mode, to know when your car connects. |
| Display over other apps (optional) | A backup way to open Claude if the voice starter is off. |

One honest note: for commands after the beep, Maximus uses Android's built-in speech recognizer (on most phones that's Google's), which may use the internet through Google's own app. If that isn't available, it falls back to the offline model. The wake word itself is always offline.

The code is all here, so anyone can check it.

## Install

1. Download the latest `.apk` from [Releases](../../releases).
2. Open it on your phone and allow installing from that source.
3. Open Maximus and follow the setup steps on the screen.
4. If Android says the voice starter is a **restricted setting**: open App info, tap the ⋮ menu at the top right, tap **Allow restricted settings**, then try again. Android does this for apps that aren't from the Play Store.

Tip: to use it with your phone locked, make your car a trusted device (on a Pixel: Settings → Security & privacy → More security & privacy → Extend Unlock → Trusted devices). Android doesn't let any app open past the lock screen.

## Build it yourself

Needs JDK 17 and the Android SDK (platform 35).

```bash
./scripts/get-model.sh          # downloads the offline speech and speaker models (~55 MB)
gradle assembleDebug            # APK ends up in app/build/outputs/apk/debug/
```

To sign with your own key, create `keystore.properties` in the project root (it's git-ignored):

```
storeFile=maximus.jks
storePassword=...
keyAlias=...
keyPassword=...
```

## Credits

- Offline speech recognition and speaker model: [Vosk](https://alphacephei.com/vosk/) (Apache 2.0).

## License

MIT. See [LICENSE](LICENSE).
