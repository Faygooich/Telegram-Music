<p align="center">
  <img src="docs/banner.svg" alt="Musigram" width="100%">
</p>

<p align="center">
  <a href="README.md">Русский</a> · <b>English</b>
</p>

<p align="center">
  <b>An Android player for the music in your Telegram:</b><br>
  channels, playlists, your profile and the files on your phone in one place.
</p>

<p align="center">
  <a href="https://github.com/Faygooich/Telegram-Music/releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/Faygooich/Telegram-Music/total?style=for-the-badge&labelColor=17212B&color=FF4A33&label=downloads"></a>
  <a href="https://github.com/Faygooich/Telegram-Music/stargazers"><img alt="Stars" src="https://img.shields.io/github/stars/Faygooich/Telegram-Music?style=for-the-badge&labelColor=17212B&color=FF4A33&label=stars"></a>
  <a href="https://github.com/Faygooich/Telegram-Music/releases"><img alt="Version" src="https://img.shields.io/github/v/release/Faygooich/Telegram-Music?include_prereleases&style=for-the-badge&labelColor=17212B&color=FF4A33&label=version"></a>
  <a href="LICENSE"><img alt="GPL v2 license" src="https://img.shields.io/badge/license-GPL%20v2-FF4A33?style=for-the-badge&labelColor=17212B"></a>
  <img alt="Android 6.0+" src="https://img.shields.io/badge/Android-6.0%2B-FF4A33?style=for-the-badge&labelColor=17212B&logo=android&logoColor=white">
</p>

<p align="center">
  <a href="https://github.com/Faygooich/Telegram-Music/releases"><b>⬇ Download the APK</b></a>
</p>

> [!NOTE]
> Musigram is an unofficial app. It uses the Telegram API and is part of the Telegram ecosystem, but is not affiliated with the Telegram team.

<p align="center">
  <img src="docs/demo.gif" alt="Home screen, player and settings of Musigram" width="100%">
</p>

The app speaks English and Russian; the screenshots show the Russian version.

## Features

**Listen**
- 🎧 All your music in one list: channels, friends, your own playlists and files on the phone. Tap a cover to start playing.
- 🔀 Shuffle a whole folder. Copies of a song from different channels count as one.
- 🌊 Crossfade from 1 to 12 seconds.
- 🎚 8-band equalizer with presets, and even loudness across tracks.
- 🎤 Lyrics in the player: line by line from LRCLIB, or from the tags of the file.
- 👆 Swipe the player to switch tracks; hold next or previous to speed the music up or slow it down.
- 🌙 Sleep timer and queue.

**Collect**
- ❤️ Liked tracks are the music of your profile, so they show up in any Telegram app.
- 📚 Playlists, artists and albums with their own covers. They live in your Telegram channels and groups, so losing the phone doesn't lose them.
- ⬇️ Download a whole playlist, album or artist and play it offline.
- 🗂 Your own sections on the home screen, made of any channels, playlists and friends.
- 📌 Pin what matters, hide the rest.
- 🔎 Search your own music and all of Telegram.

**Customize**
- 🎨 Telegram themes and accents, your own `.attheme` files, cover shapes, a player tinted by the cover.
- 📔 A listening diary, stored only on the phone.
- 💾 A clear storage screen: how much playlists, music and covers take up.

## Install

1. Download `Musigram-*.apk` from [Releases](https://github.com/Faygooich/Telegram-Music/releases). You need an arm64 phone with Android 6.0 or newer.
2. Open the file and allow installing from this source.
3. Log in with your phone number, as in the regular Telegram.

When a new version is out, the Settings tab gets a badge, with a download link inside. For easier updates, add `https://github.com/Faygooich/Telegram-Music` to [Obtainium](https://github.com/ImranR98/Obtainium) and turn on "Include prereleases".

This is a beta: if something breaks, open an [issue](https://github.com/Faygooich/Telegram-Music/issues).

### Verify the file

All releases are signed with the same key. SHA-256 fingerprint of its certificate:

```
FD:A8:64:19:EE:2F:24:FA:6D:24:E3:85:0C:EA:4A:E7:6C:06:F2:D5:F1:9A:28:A4:42:89:02:29:61:FC:76:06
```

```bash
apksigner verify --print-certs Musigram-*.apk
```

## Security and privacy

- Musigram has no server of its own: login and music go directly through Telegram.
- Your login data stays on the phone and is kept out of cloud backups.
- Searching all of Telegram also sends the query to music bots such as [@vkmusic_bot](https://t.me/vkmusic_bot): they see the text of the query and, like any inline bot, your profile.
- The listening diary is never sent anywhere.
- When you open lyrics, the artist and title are sent to [lrclib.net](https://lrclib.net), and nothing else.
- Every few hours the app asks GitHub for the list of releases, to tell you about a new version. No account data is sent.
- No access to contacts, camera, microphone or location.
- Channels show official Telegram sponsored messages, as the [Telegram API terms](https://core.telegram.org/api/terms) require. Musigram earns nothing from them.

## Build

You need JDK 21, Android SDK 36 and NDK 27.2.12479018.

```bash
git clone --recursive https://github.com/Faygooich/Telegram-Music.git
```

```bash
./gradlew :TMessagesProj_App:assembleAfatDebug
```

The APK appears in `TMessagesProj_App/build/outputs/apk/afat/debug/`. A build without your own API keys from [my.telegram.org](https://my.telegram.org) asks for them at the first login. Keys and release signing are configured in `local.properties`:

```properties
MUSIGRAM_API_ID=...
MUSIGRAM_API_HASH=...

MUSIGRAM_KEYSTORE=/path/to/key.p12
MUSIGRAM_KEYSTORE_PASSWORD=...
MUSIGRAM_KEY_ALIAS=...
```

## ❤️ Support

If you enjoy Musigram, give the repository a star ⭐: it really helps others find it. You can also [support the author on Boosty](https://boosty.to/fagooich).

## License

[GPL v2](LICENSE). Based on [Telegram for Android](https://github.com/DrKLO/Telegram). Telegram is a trademark of its owners.
