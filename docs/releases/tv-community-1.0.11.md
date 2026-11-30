# Revera TV Community 1.0.11

An independently signed, GPL-3.0 community TV edition of Revera, derived from Myspoti / Orpheon. This is not an official Revera release and is not affiliated with or signed by its original author.

## Download and install

Download **`Revera-TV-Community-1.0.11.apk`**. This one APK supports both 32-bit and 64-bit ARM Android TVs running Android 10 or later.

It appears as **Revera TV Community**, with a distinct green TV icon/banner. It installs alongside the original Revera; you do not need to uninstall the original. Sign in and set up extensions in the new app: private settings and downloads are not copied from the original installation.

## TV fixes

- Permission details scroll with the remote. Consent and Install/Cancel remain on screen, and permission consent is still required.
- Search opens without forcing the TV keyboard. Provider errors show a retry screen instead of escaping the search task, and the same query can be retried.
- The BitChord-derived lyric interface follows the playback clock directly. Seeks jump to the correct verse; expensive per-line blur, glow and trailing transforms are removed on TV.
- Lyrics can be enlarged to 125%, 150%, 175% or 200%. Use the size button next to Lyrics in the player, or **Settings → Lyrics text size**. The choice is saved.

Automated tests cover the remote permission dialog, search errors and cancellation, lyric-clock seeks/buffering, and text-size cycling. Actual device playback and subjective lyric timing still need verification on your TV.

## Independent app identity

- Package: `app.revera.community.tv`
- Version: `1.0.11` (code `100011`)
- New community release key; not compatible with the original `app.revera.dev` signature.
- Original Revera automatic updates are disabled in this edition, to prevent an incompatible update prompt.
- `SHA256SUMS.txt` and `signature-report.txt` document the APK checksum and signing certificate.

**Only the `.apk` file is for installation.** `community-signing-backup.cms` is an encrypted maintainer recovery backup, not an Android application. No unencrypted private signing key is published. The recovery key is kept privately outside Git.

## Credits and source

This is a derivative of [Revera](https://github.com/caruno-git/Revera) and [Myspoti / Orpheon](https://github.com/kota-zo/Orpheon), with the existing [BitChord](https://github.com/kushagrasinghx/BitChord) lyric-interface attribution retained. Existing license and copyright notices remain unchanged. Distributed under **GPL-3.0**, with complete source available in this release's source archive and [the repository](https://github.com/anpark101/Revera).

Build with `-PcommunityTv` and an independently supplied release keystore. The original Revera build mode still requires its original package identity and signing lineage.
