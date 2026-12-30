<p align="center">
  <img src="docs/banner.svg" alt="Musigram" width="100%">
</p>

<p align="center">
  <b>Русский</b> · <a href="README.en.md">English</a>
</p>

<p align="center">
  <b>Плеер для Android с музыкой из твоего Telegram:</b><br>
  каналы, плейлисты, профиль и файлы на телефоне в одном месте.
</p>

<p align="center">
  <a href="https://github.com/Faygooich/Telegram-Music/releases"><img alt="Скачивания" src="https://img.shields.io/github/downloads/Faygooich/Telegram-Music/total?style=for-the-badge&labelColor=17212B&color=FF4A33&label=%D1%81%D0%BA%D0%B0%D1%87%D0%B8%D0%B2%D0%B0%D0%BD%D0%B8%D1%8F"></a>
  <a href="https://github.com/Faygooich/Telegram-Music/stargazers"><img alt="Звёзды" src="https://img.shields.io/github/stars/Faygooich/Telegram-Music?style=for-the-badge&labelColor=17212B&color=FF4A33&label=%D0%B7%D0%B2%D1%91%D0%B7%D0%B4%D1%8B"></a>
  <a href="https://github.com/Faygooich/Telegram-Music/releases"><img alt="Версия" src="https://img.shields.io/github/v/release/Faygooich/Telegram-Music?include_prereleases&style=for-the-badge&labelColor=17212B&color=FF4A33&label=%D0%B2%D0%B5%D1%80%D1%81%D0%B8%D1%8F"></a>
  <a href="LICENSE"><img alt="Лицензия GPL v2" src="https://img.shields.io/badge/%D0%BB%D0%B8%D1%86%D0%B5%D0%BD%D0%B7%D0%B8%D1%8F-GPL%20v2-FF4A33?style=for-the-badge&labelColor=17212B"></a>
  <img alt="Android 6.0+" src="https://img.shields.io/badge/Android-6.0%2B-FF4A33?style=for-the-badge&labelColor=17212B&logo=android&logoColor=white">
</p>

<p align="center">
  <a href="https://github.com/Faygooich/Telegram-Music/releases"><b>⬇ Скачать APK</b></a>
</p>

> [!NOTE]
> Musigram неофициальное приложение. Оно использует Telegram API и входит в экосистему Telegram, но не связано с командой Telegram.

<p align="center">
  <img src="docs/demo.gif" alt="Главный экран, плеер и настройки звука Musigram" width="100%">
</p>

## Что умеет

**Слушать**
- 🎧 Вся музыка в одном списке: каналы, друзья, свои плейлисты и файлы на телефоне. Тап по обложке сразу включает музыку.
- 🔀 «Вперемешку» по всей папке. Копии одной песни из разных каналов считаются одной.
- 🌊 Кроссфейд от 1 до 12 секунд.
- 🎚 Эквалайзер на 8 полос с пресетами и ровная громкость для всех треков.
- 🎤 Текст песни в плеере: построчно с LRCLIB или из тегов файла.
- 👆 Свайпы по плееру переключают треки, а если зажать «дальше» или «назад», музыка ускорится или замедлится.
- 🌙 Таймер сна и очередь.

**Собирать**
- ❤️ «Мне нравится» это музыка твоего профиля: лайки видны в любом Telegram.
- 📚 Плейлисты, исполнители и альбомы со своими обложками. Они лежат в твоих каналах и группах Telegram, поэтому не пропадут вместе с телефоном.
- ⬇️ Плейлист, альбом или исполнитель скачивается целиком и играет без сети.
- 🗂 Свои разделы на главной: собери в них любые каналы, плейлисты и друзей.
- 📌 Закрепляй важное, лишнее прячь в скрытые плейлисты.
- 🔎 Поиск по своей музыке и по всему Telegram.

**Настраивать**
- 🎨 Темы и акценты Telegram, свои темы из файлов `.attheme`, форма обложек, плеер в цвет обложки.
- 📔 Дневник: что и сколько ты слушал. Хранится только на телефоне.
- 💾 Понятный экран памяти: видно, сколько занимают плейлисты, музыка и обложки.

## Установка

1. Скачай `Musigram-*.apk` со страницы [релизов](https://github.com/Faygooich/Telegram-Music/releases). Нужен телефон с arm64 и Android 6.0 или новее.
2. Открой файл и разреши установку из этого источника.
3. Войди по номеру телефона, как в обычном Telegram.

Когда выйдет новая версия, на вкладке «Настройки» появится значок, а внутри ссылка на скачивание. Чтобы обновления ставились удобнее, добавь `https://github.com/Faygooich/Telegram-Music` в [Obtainium](https://github.com/ImranR98/Obtainium) и включи там предварительные релизы (Include prereleases).

Это бета: если что-то сломалось, напиши в [Issues](https://github.com/Faygooich/Telegram-Music/issues).

### Проверка файла

Все релизы подписаны одним ключом. Отпечаток SHA-256 его сертификата:

```
FD:A8:64:19:EE:2F:24:FA:6D:24:E3:85:0C:EA:4A:E7:6C:06:F2:D5:F1:9A:28:A4:42:89:02:29:61:FC:76:06
```

```bash
apksigner verify --print-certs Musigram-*.apk
```

## Безопасность и приватность

- Своего сервера у Musigram нет: вход и музыка идут напрямую через Telegram.
- Данные для входа в аккаунт остаются на телефоне и не попадают в облачную резервную копию.
- Поиск «Во всём Telegram» отправляет запрос ещё и музыкальным ботам, например [@vkmusic_bot](https://t.me/vkmusic_bot): они видят текст запроса и, как любой инлайн-бот, твой профиль.
- Дневник прослушиваний никуда не отправляется.
- Когда открываешь текст песни, исполнитель и название уходят на [lrclib.net](https://lrclib.net). Больше ничего туда не передаётся.
- Раз в несколько часов приложение спрашивает у GitHub список релизов, чтобы сказать о новой версии. Данные аккаунта туда не уходят.
- Нет доступа к контактам, камере, микрофону и геолокации.
- В каналах показываются официальные рекламные сообщения Telegram: этого требуют [правила Telegram API](https://core.telegram.org/api/terms). Musigram на них не зарабатывает.

## Сборка

Нужны JDK 21, Android SDK 36 и NDK 27.2.12479018.

```bash
git clone --recursive https://github.com/Faygooich/Telegram-Music.git
```

```bash
./gradlew :TMessagesProj_App:assembleAfatDebug
```

APK появится в `TMessagesProj_App/build/outputs/apk/afat/debug/`.

<details>
<summary><b>Свои ключи и подпись релиза</b></summary>

<br>

Всё это пишется в `local.properties`, который не попадает в репозиторий:

```properties
# свои ключи с my.telegram.org; сборка без них спросит ключи при первом входе
MUSIGRAM_API_ID=...
MUSIGRAM_API_HASH=...

# подпись релиза; без неё релизный APK остаётся неподписанным
MUSIGRAM_KEYSTORE=/путь/к/ключу.p12
MUSIGRAM_KEYSTORE_PASSWORD=...
MUSIGRAM_KEY_ALIAS=...
```

```bash
./gradlew :TMessagesProj_App:assembleAfatRelease
```

`TMessagesProj/config/release.keystore` это общедоступный ключ из исходников Telegram, им подписываются только отладочные сборки.

</details>

<details>
<summary><b>Где что лежит</b></summary>

<br>

- `TMessagesProj/src/main/java/org/telegram/ui/Music`: экраны Musigram. Какие экраны вообще могут открыться, решает `MusicGate`.
- `TMessagesProj/src/main/java/org/telegram/messenger/Music*.java`: источники, лайки, плейлисты, база треков, дневник, звук.
- `TMessagesProj/src/main/res/*/musigram*`: строки и иконки.
- Остальное это код Telegram. Всё, что в нём выключено, отмечено флагом `BuildVars.MUSIC_ONLY`.

</details>

## ❤️ Поддержать

Если с Musigram слушать музыку стало приятнее, поставь репозиторию звезду ⭐: так его правда проще найти другим. А ещё можно [поддержать автора на Boosty](https://boosty.to/fagooich).

## Лицензия

[GPL v2](LICENSE). Приложение сделано на основе [Telegram для Android](https://github.com/DrKLO/Telegram). Telegram это товарный знак его владельцев.
