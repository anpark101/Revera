# Community TV signing recovery

`community-backup-public.pem` is a **public encryption certificate**, not an APK signing key. Its private recovery key is kept in the ignored `.signing/community-backup-private.pem` in the owner's Arena workspace. Never commit or publicly share that private file.

The community workflow generates a new RSA-4096 release key on the runner, signs the independent `app.revera.community.tv` package, and encrypts a backup of the keystore and random password using CMS AuthEnvelopedData / AES-256-GCM to this public certificate. Only the encrypted backup is published. Plaintext material is removed from the runner at the end of the job. The workflow refuses to replace an existing `tv-community-1.0.11` release, so a retry cannot silently replace an installed app's signing identity.

Keep a private copy of the recovery key and the release's encrypted `community-signing-backup.cms` for future updates. They are not needed to install the app. If the workspace is ever discarded, save the private recovery file first; the encrypted backup alone cannot restore the signing key.

To restore in a private directory (maintainer task, not a phone installation step):

```sh
umask 077
mkdir recovered
openssl cms -decrypt -binary -inform DER \
  -in community-signing-backup.cms \
  -recip tools/signing/community-backup-public.pem \
  -inkey /private/path/community-backup-private.pem \
  -out recovered/signing.tar
tar -xf recovered/signing.tar -C recovered
```

The archive contains `community.p12` and `password.txt`. The key alias is `community-tv`. Supply them through the existing `MYSPOTI_KEYSTORE`, `MYSPOTI_KEYSTORE_PASSWORD`, `MYSPOTI_KEY_ALIAS`, and `MYSPOTI_KEY_PASSWORD` environment variables when building with `-PcommunityTv`. Do not echo passwords or place them on command lines or in Git. Future updates must reuse this recovered key, never generate a replacement for the same application ID.

The original `app.revera.dev` signing material is unrelated and must not be replaced by this community key.
