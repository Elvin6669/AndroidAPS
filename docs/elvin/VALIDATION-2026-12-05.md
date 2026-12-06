# EI.2 follow-up validation — 5 December 2026 (continued)

## Source and comparison
- Working source: uploaded `AndroidAPS-custom-aaps-validation.zip`, containing the custom EI.2 branch export.
- Comparison baseline: uploaded `AndroidAPS-master.zip`.
- ZIP exports do not include Git metadata; the exact branch commit cannot be established from these files.
- Direct path/content comparison: 26 custom-only files and 22 changed upstream files. The earlier report's count of 25 custom-only files was incorrect and is corrected here.
- None of the 22 modified upstream paths is a Local Profile/NS Profile implementation file. The reported Local Profile menu/configuration issue is therefore not directly explained by an Elvin-specific change to profile-plugin source. Config Builder selection and active profile source still need device-side diagnosis.

## Tests rerun in this continuation
- Environment: Node.js v22.16.0, OpenJDK 21.0.12.1.
- `node --test tools/elvin-research/*.test.mjs`: 6 passed, 0 failed, 0 skipped.
- `./gradlew -p tools/elvin-policy-tests test --no-daemon`: could not complete. The wrapper attempted to download Gradle 9.8.2 and failed with `UnknownHostException: services.gradle.org`.
- Full Android module compilation, instrumentation tests and APK assembly: not performed.

## Static review observations
- Alarm diagnostics check Android alarm and notification stream volume and warn that non-zero stream levels do not guarantee audibility.
- The warning is read-only; it does not modify Android stream volume.
- The current custom Nightscout health policy uses V3 queue/response telemetry. The audit identifies legacy Nightscout client monitoring as unsupported.
- Custom checks reuse AAPS background scheduling; this is best-effort scheduling, not a guaranteed real-time 10-minute alarm.
- The Android implementation reports that force-stop requires reopening AAPS. An independent process-death watchdog is not included.
- The Local Profile/NS Profile issue needs phone-side inspection: verify Config Builder's selected profile plugin and current active profile before changing anything. Do not alter basal, ISF, carb ratio, target or active profile values during diagnosis.

## Safety and release status
- No source changes were made during this continuation; this was a source comparison and validation rerun.
- No APK was assembled, signed, published or installed.
- No live insulin dosing algorithm, target hard-limit, concentration wrapper or hypoglycaemia-protection source file is among the 22 modified upstream paths.
- Physical tests remain required for screen-off/Doze, DND, silent mode, muted streams, audio routing, alarm priority, reboot and force-stop behaviour.
- Google Drive APK delivery still requires OAuth reauthorisation (`invalid_grant`) according to the source audit. GitHub artifacts are configured as an alternative.
- Signing certificate compatibility with the APK installed on the phone remains unverified.

## Next release gates
1. Run policy Gradle tests and changed-module Android tests in GitHub Actions or a network-enabled Android build environment.
2. Review failures rather than treating skipped jobs as passes.
3. Perform physical phone tests in a non-delivering test setup.
4. Diagnose Local Profile/NS Profile selection from the phone's Config Builder and profile screen.
5. Verify signing certificate continuity before any in-place update.
6. Only then consider APK assembly; do not install until test and signing checks pass.
