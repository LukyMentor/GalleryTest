# Gallery M

A private, offline photo and video gallery for Android, built with Jetpack Compose.

[![Latest build](https://img.shields.io/github/v/release/LukyMentor/GalleryTest?label=latest)](https://github.com/LukyMentor/GalleryTest/releases/latest)
[![Downloads of this app](https://img.shields.io/github/downloads/LukyMentor/GalleryTest/total?label=downloads)](https://github.com/LukyMentor/GalleryTest/releases)
[![License](https://img.shields.io/badge/license-Apache%202.0-6667AB)](LICENSE)

Gallery M is a personal project, a modified version of the open-source
[Gallery](https://github.com/googol-apps/Gallery) by Zakir Sheikh. It is not the original app and is
not on Google Play or any other store.

Everything stays on the phone. The app has no internet permission, no ads, no analytics and no
purchases.

## Download

Get the APK from the [latest release](https://github.com/LukyMentor/GalleryTest/releases/latest).

- Needs Android 10 or newer and a 64-bit ARM phone.
- The download is about 50 MB, because the map and the face recognition models are part of the app.
- New builds install over the old one and keep your data. The app also installs next to the original
  Gallery.

## Features

**Photos**

- Timeline by date taken, with a month slider
- Filters for photos, videos and screenshots
- Sorting by newest, oldest, largest or name
- Hold and drag to select, then favourite, share, move, copy, rename or delete

**Viewer**

- Sharp zoom, and a video player
- Swipe up for the date, people, location, folder and size
- Reads QR codes, Data Matrix and barcodes in photos

**Editor**

- Crop, rotate, arrow, pen, highlighter and text
- Save as a copy or replace the original
- Opens from the Edit button in other apps

**Folders**

- Pin folders to the top, hide them from Photos, or create new ones
- Move and copy large batches in the background
- Favourites and a Recycle Bin

**People**

- Finds and groups faces on the phone, in photos and optionally in videos up to 5 minutes long
- Name, merge or hide people, and correct wrong matches by hand

**Map**

- Offline world map of your photos, with the nearest place names
- View one folder as a trip, with a day slider and a line between places

**Whole app**

- Fingerprint lock
- Light and dark mode
- English and Czech
- Works as a photo picker for other apps

## Building

Every push to `master` builds a signed APK on GitHub Actions and publishes it as a release. To build
it yourself, use Java 17 and the Android SDK:

```
./gradlew :app:assembleCommunityRelease
```

## Credits

- [Gallery](https://github.com/googol-apps/Gallery) by Zakir Sheikh, the app this one is based on,
  and its translators
- [InsightFace](https://github.com/deepinsight/insightface) for the face models, which are licensed
  for non-commercial use only
- [Natural Earth](https://www.naturalearthdata.com/) for the map data
- [ZXing](https://github.com/zxing/zxing) for reading codes

## License

The code is under the [Apache License 2.0](LICENSE).

Original work: Copyright 2024 Zakir Sheikh.
