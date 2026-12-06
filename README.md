# mertalisahin's piko extras

Custom Instagram patches for [Morphe](https://github.com/MorpheApp), meant to be added in Morphe Manager
**next to** the official [piko](https://github.com/crimera/piko) bundle. Only the patches below are in this bundle.

| Patch | App | Description |
|---|---|---|
| Private account indicator | Instagram 456.0.0.53.78 | Lock next to the username of private accounts in followers and following lists |
| Block check | Instagram 456.0.0.53.78 | When you open your own Following list (at most every 6 hours, or any time with its floating **Check blocks** button), compares it with the last check and lists accounts that vanished and can no longer be found: they blocked you, or deactivated their account |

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
