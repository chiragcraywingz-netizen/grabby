# Grabby

**See it. *Grab it.***

An Android app that saves videos, photos and audio from a link. Share a post to Grabby and it goes straight to your gallery.

## Install

1. Download the APK from the [latest release](../../releases/latest). Most phones need the `arm64-v8a` file; older 32-bit phones need `armeabi-v7a`.
2. Open it and allow the install when Android asks.

Needs Android 10 or later. Grabby looks for new versions by itself and tells you when it has updated. On Android 10 and 11 you confirm each update with a tap.

## Use

- **From another app:** Share, then More or Share to…, then Grabby.
- **From a link:** paste it in Grabby and tap Get it to choose the quality.

Works with Instagram, YouTube, X, Facebook, Reddit, Pinterest and other sites. Some posts need you to sign in on the site's own page. Your sign-in stays on your phone. Copy-protected videos can't be saved.

Save only what is yours or what you have permission to keep, and follow the rules of the site it comes from.

## Build

You need JDK 21, the Android SDK (platform 37.1) and Gradle 9.9.

- Set the tool folders in `env.sh`.
- Set the path to your signing key file in `app/build.gradle.kts`.
- Run `bash release.sh`. The APKs land in `release/`. `publish.sh` builds and publishes a new version.

`pack_engines.py` packs the yt-dlp and gallery-dl versions installed on your computer into the app.

## Built with

[yt-dlp](https://github.com/yt-dlp/yt-dlp), [gallery-dl](https://github.com/mikf/gallery-dl), [youtubedl-android](https://github.com/yausername/youtubedl-android) and FFmpeg. Fonts: Geist and Playfair Display, under the SIL Open Font License (see `licenses/`).

Grabby is not connected with any of the sites it works with.

## License

[GPL-3.0](LICENSE)
