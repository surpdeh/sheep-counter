# Release the app

GitHub Actions builds, signs and publishes a release when you push a version tag.

## Create the signing key, once

Android accepts an upgrade only when it is signed with the same key as the installed app. If you lose the key, every phone
has to remove the app, and its saved tallies and recordings go with it.

1. On your own computer, make the key. `keytool` comes with any JDK. Choose a strong password when it asks.

   ```
   keytool -genkeypair -keystore sheep-counter-release.p12 -storetype PKCS12 \
       -alias sheep-counter -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Sheep counter"
   ```

2. Store `sheep-counter-release.p12` and its password in your password manager, and keep a second copy somewhere else.
3. Print the file as text.

   ```
   base64 -w0 sheep-counter-release.p12
   ```

   On a Mac, use `base64 -i sheep-counter-release.p12`.

4. Add two [repository secrets](https://github.com/surpdeh/sheep-counter/settings/secrets/actions):
   - `RELEASE_KEYSTORE_BASE64` holds the text from step 3.
   - `RELEASE_KEYSTORE_PASSWORD` holds the password.

Never put the key or its password in the repository, an issue or a chat. Anyone who can push a workflow to this repository
can use the secrets.

## Publish a version

1. In a pull request, set `appVersion` in `gradle.properties`. Each version must be higher than the last one.
2. Merge it.
3. Tag that commit on `main`.

   ```
   git fetch origin main
   git tag v0.1.0 origin/main
   git push origin v0.1.0
   ```

The [release workflow](https://github.com/surpdeh/sheep-counter/actions/workflows/release.yml) stops when the tag and
`appVersion` differ, when the commit is not on `main`, or when a secret is missing. The APK is then on the
[Releases page](https://github.com/surpdeh/sheep-counter/releases).

The notes of each release show the SHA-256 of its signing certificate. It must be the same in every release.

## Before you give the app to someone else

The AGPL gives everyone who gets the app a right to its source. **Source code** in the app opens the tag on GitHub, which
only you can see while the repository is private. Make the repository public first, or send the source with the app.
