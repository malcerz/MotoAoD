# MotoAoD 0.2.1 — Shizuku / test
Experimental Motorola Edge 50 Ultra Android 17, no root, no AccessibilityService. Original 0.1.1 remains in git history. No changes to lock-screen authentication, Play Protect or untrusted-touch protections.

## Test 1: native AoD
Start Shizuku in ADB mode and authorize MotoAoD. Connect, read diagnostics, then explicitly enable the experiment: saves original doze_enabled and doze_always_on and sets both to 1. Lock phone and observe. Restore original values using the button after testing. OEM may ignore settings, so true DOZE is not guaranteed. If the device reboots or service dies, reconnect and restore. Do not uninstall before restoring. Shizuku is only used for these fixed operations; no arbitrary shell command input.

## Test 2: normal app overlay
Grant display-over-apps and notifications in Android settings. Select mode B (four separate windows), calibrate, arm and press Power; if wake disabled, manually wake within 10 seconds. A and C use one translucent window. All windows respect system obscuring-opacity threshold and use non-touchable flags. OEM may hide ordinary overlays behind secure keyguard. A real transparent cutout is not a trusted window. No system protections are disabled. Timeout, second Power, unlock or notification Stop ends the test. No always-on loop.
Copy diagnostics from both tests. Do not assume actual display DOZE or single-touch unlock until observed.

## Updates
On launch or manually, checks signed GitHub releases. User confirms download and installation. SHA-256, package, increasing version code and installed signer are verified. Play Protect remains enabled. If installation is blocked, report the exact error; do not bypass protections.
CI signs Release and Debug with the developer key and verifies signatures. Release and update.json in Releases; Debug in Actions artifacts. Both use the same application ID.

## Test 3: Activity
Restore previous native AoD settings first. Launch Test Activity from the app. Press Power, then manually wake with Power within 10 seconds. Observe the actual clock and whether the native fingerprint reader is available. Tap the clock to exit, or press Power again. Two-minute test, no background launch, no dismissal of Keyguard, no screen wake loop. This is not hardware DOZE. Expanded Shizuku diagnostics are read-only; resource lookup failures are expected on some ROMs. Use delayed diagnostics with the screen locked, then copy the result after unlocking.
