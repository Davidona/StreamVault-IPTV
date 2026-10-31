# Google Play release preparation

The first release has no update-check page, manual update button, or Play Store
link. The installed version appears in Settings > About > App information.
Once the app is distributed through Google Play, Play can manage updates
according to the user's settings.

## Removed installation paths

- GitHub release polling, APK downloads, and self-installation.
- Background GitHub update-check scheduling. A compatibility worker finishes
  old jobs without fetching anything, and startup cancels their unique work.
- APK plugin installation from files and URLs, including the picker and dialogs.
- `REQUEST_INSTALL_PACKAGES` and the unknown-source installation prompt.
- Cached GitHub update notices on the dashboard.

Discovery, configuration, and activation of already installed compatible plugin
applications remain available. This uses IPC to a separate installed app; the
host no longer downloads or installs plugin APKs.

## Update integration seam

The existing Settings update port remains as a compatibility seam for saved
preferences and a possible future Play In-App Updates adapter. Its current
implementation never reports a remote update or downloads/installs a package.
Google Play manages automatic updates according to the user's settings.

Play In-App Updates is not implemented by this change. It can later provide
availability checks and flexible update prompts on supported phones/tablets.
An Android TV listing link can be added once the listing is available; the
In-App Updates library does not support that form factor. Do not use GitHub releases to infer Play
availability: review, tracks, and staged rollouts can differ by account/device.

## Release work still required

- The paid Play listing uses `com.streamvaultiptv.app`; release artifacts must
  use this exact application ID. The Kotlin namespace remains `com.streamvault.app`.
- Configure Play App Signing and protect the upload key. Plan signing
  compatibility with existing direct APK installations before selecting a key.
- Before production, configure official-build verification with the Play app
  signing certificate rather than assuming the upload certificate is the
  installed signing certificate. Register the new package and Play app signing
  SHA-1 with the Android OAuth client used for Google Drive sign-in.
- Build signed AABs, fail CI when signing credentials are missing, and allocate
  an increasing version code for every upload.
- Native compatibility inspection found that the ARM64 `libtorrent4j.so` from
  `libtorrent4j` 2.0.6-26 has ELF load-segment alignment below 16 KiB. Resolve
  this dependency's 16 KiB compatibility and validate on a 16 KiB device before
  claiming support. An internal-test upload is not production readiness.
- Configure a minimally privileged publishing identity and protected CI secrets.
  Upload to internal/closed testing first; require approval for production.
- Complete the privacy policy, Data safety, app-access instructions, content
  rating, target audience, support contact, and applicable permission declarations.
- Review rights for demo streams, logos, screenshots, recordings, add-ons, and
  other third-party content. Review commercial terms of external services.
- Complete account verification and any applicable closed-testing requirements.

The existing GitHub release workflow still publishes APKs to GitHub. This branch
does not configure or submit a Google Play release.

References: [Google Play device and network abuse policy](https://support.google.com/googleplay/android-developer/answer/18265346?hl=en),
[Play In-App Updates](https://developer.android.com/guide/playcore/in-app-updates),
[app signing](https://developer.android.com/studio/publish/app-signing),
[bundle upload API](https://developers.google.com/android-publisher/api-ref/rest/v3/edits.bundles/upload).
