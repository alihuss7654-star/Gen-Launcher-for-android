# GenLauncher Mod Downloader (Android, unofficial)

A standalone Android application for browsing the public Command & Conquer: Generals and Zero Hour mod catalog used by GenLauncher, and downloading selected mod files into a folder chosen by the user.

This project is an unofficial community utility and is not affiliated with the GenLauncher project.

## Scope

- Reads the public Generals and Zero Hour catalog indexes and their mod manifests.
- Shows mods, versions, patches, and add-ons.
- Downloads direct-link and S3/MinIO-hosted content.
- Supports resumable HTTP downloads and validates `Content-Range` before appending.
- Saves through Android's Storage Access Framework into a folder selected by the user.
- Does not install mods into a game, modify a game directory, extract archives, or launch a game.

## Build requirements

- Android Studio (Koala or newer recommended)
- JDK 17
- Android SDK Platform 34 and Android Build Tools installed

Open the `GenLauncherModDL` directory in Android Studio and allow Gradle sync to complete. To build a debug APK from a machine with the Android SDK and network access:

```bash
./gradlew assembleDebug
```

The expected output is:

```text
app/build/outputs/apk/debug/app-debug.apk
```

The project has been reviewed and patched in source, but this environment could not complete a Gradle build because it could not reach `services.gradle.org` to download the Gradle 8.7 distribution. A successful build and real-device download tests are therefore still required.

## Reliability changes in this revision

### Catalog and UI

- Explicit dependencies are declared for Activity KTX, ViewModel KTX, and Material icons used by the source.
- Starting a new catalog request cancels the previous request, preventing an older response from overwriting the newly selected game edition.
- A malformed or unavailable individual mod manifest no longer causes the entire catalog to fail; coroutine cancellation is still propagated normally.

### OneDrive and Dropbox links

- Already-canonical OneDrive `/download` links are preserved, including `cid`, `resid`, and `authkey`.
- Legacy OneDrive `id=` links are converted to the canonical `resid=` parameter.
- Incomplete or unrecognized OneDrive links are left unchanged rather than rebuilt with missing query values.
- Dropbox `dl=0` is changed to `dl=1`.
- RFC 5987 filename decoding preserves literal plus signs.

### S3 / MinIO

- The S3 listing endpoint preserves a configured non-default port, and the SigV4 `Host` header includes that port when required.
- Query parameters use RFC 3986 percent-encoding and are sorted for SigV4 canonicalization.
- `ListObjectsV2` pagination is followed using `NextContinuationToken`; repeated or missing continuation tokens are reported as errors.
- XML external-entity processing is disabled where supported by the platform parser.
- S3 object download URLs encode path segments so characters such as spaces, `#`, and `?` do not alter the URL structure. The original client's host-only HTTPS download behavior is retained.

### Download integrity and storage

- A `206 Partial Content` response is appended to a partial file only when `Content-Range` starts at the exact requested offset.
- If a server returns a mismatched or missing `Content-Range` on a `206`, that response is discarded and a fresh request without `Range` is made. This avoids writing a partial body at byte zero.
- A `200 OK` response to a ranged request is treated as a complete file and overwrites the partial file.
- S3 downloads verify the final byte count against the object size.
- Existing same-size S3 files are checked against a comparable plain MD5 ETag when the file extension is one of the upstream checksum types; mismatches are removed and downloaded again.
- Multipart ETags are not incorrectly treated as whole-file MD5 hashes.
- Destination paths reject traversal components and sanitize untrusted names before creating files or directories.

## Project structure

```text
app/src/main/java/com/genlauncher/moddl/
  data/model/      Catalog and manifest models
  data/yaml/       YAML parsing
  data/remote/     Catalog fetching and S3/MinIO ListObjectsV2
  data/download/   Link parsing, filename safety, checksums, download manager
  ui/              Compose screens and ViewModel
```

## Tests and remaining verification

A small unit-test suite covers the OneDrive and Dropbox URL transformations. The following still need to be verified on a real Android build/device:

1. Run `./gradlew test` and `./gradlew assembleDebug`.
2. Open the app and load both catalog editions.
3. Test an already-canonical OneDrive download URL and a legacy `id=` share URL.
4. Test S3 listing against a host that requires a non-default port and a bucket with more than 1,000 objects.
5. Interrupt and resume a large download, then compare the downloaded file size and checksum with the source.
6. Test downloads into at least one local folder and one removable/SAF-backed location.

Downloads currently run in the app's ViewModel coroutine scope. A production-ready background downloader should use a foreground service or an equivalent persistent-work mechanism if downloads must continue after the app is closed.
