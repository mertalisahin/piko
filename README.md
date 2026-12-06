# mertalisahin's piko extras

Custom Instagram patches for [Morphe](https://github.com/MorpheApp), meant to be added in Morphe Manager
**next to** the official [piko](https://github.com/crimera/piko) bundle. Only the patches below are in this bundle.

| Patch | App | Description |
|---|---|---|
| Private account indicator | Instagram 456.0.0.53.78 | Lock next to the username of private accounts in followers and following lists |
| Following list tools | Instagram 456.0.0.53.78 | A **Filter** button (all, private, public, verified) on every followers and following list, and a **Check blocks** button on your own Following list. The block check also runs on its own at most every 6 hours, comparing the list with the last check and listing accounts that vanished and can no longer be found: they blocked you, or deactivated their account |

## Build

Needs a GitHub token with `read:packages` (Morphe's Gradle plugin is on GitHub Packages) and JDK 17–21.

```powershell
$env:GITHUB_ACTOR = "mertalisahin"; $env:GITHUB_TOKEN = (gh auth token)
.\gradlew.bat buildAndroid
```

The bundle is `patches/build/libs/patches-<version>.mpp`. Use `buildAndroid`, not `build`: only it adds the `classes.dex` Morphe Manager needs on Android.

## Test against a real APK

```powershell
$env:INSTAGRAM_APKM = "C:\path\to\instagram.apkm"; .\gradlew.bat :patches:test
```

Without `INSTAGRAM_APKM` the test is skipped.
