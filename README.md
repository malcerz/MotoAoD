# MotoAoD 0.1.1 — experimental test

Motorola Edge 50 Ultra / Android 17. No root. Does not replace or bypass Keyguard, read biometric data, or implement hardware DOZE. It is an AccessibilityService overlay over the native lock screen. Internet access only for GitHub updates; no collection of accessibility window content, no boot autostart.

## Installation and test
1. Download MotoAoD-0.1.0-test.apk from Releases (or the Actions artifact).
2. If Android blocks Accessibility, open app info, menu, Allow restricted settings. Enable MotoAoD in Accessibility.
3. Select A, calibrate the hole (initial coordinates are an estimate), enable experimental wake and keep options. Tap **Uzbrój jeden test** and press Power within 30 seconds.
4. Try the fingerprint once. Note any flash, native icon, unlock delay, or black screen. Second Power cancels when the overlay is active. The overlay also times out automatically (120 s default). If necessary wait for timeout, then unlock normally and disable the accessibility service.
5. Copy diagnostics from the main screen. Repeat for B (four separate windows) and C (no cutout).

Wake disabled: press Power to lock, then again to wake within 10 seconds. Wake enabled: a deprecated public wake lock is attempted; OEM restrictions may prevent it. The optional keep lock and brightness are requests, not guarantees. Never use as a daily driver until tested. No automatic re-wake loop: each arm is consumed after one screen-off event.

Battery values are raw whole-device signed microamps (negative normally means discharge), voltage mV, percentage. Current may be unsupported (Integer.MIN_VALUE). Compare identical conditions with stock lock screen; do not treat samples as isolated AoD power.

No Shizuku, notifications, proximity sensor, auto-update or hardware refresh-rate control in 0.1.0. Debug signed APK: test only; future CI keys may differ and require uninstall.

## Updates
On launch (optional) or by manual button, check public GitHub Releases. Download only after confirmation, verify the manifest SHA-256, package, increasing versionCode and identical signing certificate, then open the Android system installer. First installation from MotoAoD may require Allow installation from this source. After granting permission, use the install-pending button. A new release requires a versionCode and versionName bump. CI refuses publication without all four signing secrets. Signed debug APK is available in Actions artifacts only.
