# EI.2 implementation status — 5 December 2026

## Implemented in this working source
- Local Elvin setting `DisableRemoteUpdateEnforcement` defaults OFF. When ON, the version checker does not apply the remote version-expiration max-IOB=0 restriction and remote expiration warnings are suppressed. When OFF, the original expiration restriction is restored.
- Local Elvin setting `MuteUpdateNotifications` independently suppresses routine update-available and expiration notices.
- Elvin Settings exposes both settings.
- Research-only correction range and 0–100% scenario controls are exposed. They are explicitly not connected to live SMB, basal delivery, scheduled basal, pump commands or APS calculations.
- Existing offline research tests: 8/8 pass.

## Not completed
- Live correction attenuation for SMB and algorithm-generated basal increases is not implemented. The controls remain research metadata only.
- No complete algorithm replay or independent safety validation has been performed. A live insulin-dose attenuation patch is not included in this archive.
- Legacy Nightscout monitoring, independent force-stop/crash watchdog, physical DASH alarm tests, complete profile comparison, signing-certificate verification and APK build remain outstanding.
- No Git push or APK installation was performed.

## Build attempt
- Environment: OpenJDK 21.0.12.1.
- Attempted `bash ./gradlew :plugins:constraints:testFullDebugUnitTest --no-daemon`.
- Build could not start because Gradle 9.8.2 could not be downloaded: `UnknownHostException: services.gradle.org`.
- Therefore Kotlin compilation, Android unit tests, instrumentation tests and APK assembly are unverified.

## Safety boundary
The remote expiration override is narrowly scoped to the VersionCheckerPlugin's software-version expiration constraint. It does not modify glucose-derived constraints elsewhere in AAPS. The correction percentage feature is not wired to live delivery. Do not treat this archive as a validated installation build.


## Additional test coverage in this implementation pass
- Added Android host tests for both branches of `DisableRemoteUpdateEnforcement`: ON preserves the pre-existing max-IOB constraint value when only remote expiration is expired; OFF retains the original zero-max-IOB expiration behaviour.
- This verifies the version-checker plugin's isolated branch only. It does not prove every possible upstream constraint interaction; the full constraints module suite must run.

## Explicitly not implemented as live functionality
- The correction range/percentage controls are offline research parameters only. No live SMB, temporary basal, basal profile or pump command path is changed.
- This is intentional until a clinically governed protocol and full AAPS algorithm replay test suite are available. A percentage applied indiscriminately to insulin output can affect both hyperglycaemia correction and protection against lows.
- A same-process watchdog cannot reliably restart/monitor an Android app after Android force-stop. An external companion process/device or server-side monitor would be needed; no such companion is included.
- Nightscout monitor currently reads AAPS V3 upload queue/telemetry. It does not implement an independent legacy Nightscout uploader/client monitor.


## Virtual Pump correction buffer implementation pass
- Added a reusable pump-independent `ElvinCorrectionBufferPolicy`.
- Wired policy into VirtualPumpPlugin only: SMB bolus and NORMAL temporary basal increases are attenuated inside the configured glucose range.
- Normal/meal boluses, basal reductions, and actions outside the range are preserved.
- Added a Virtual Pump enable switch, independent lower/upper range and 0–100% attenuation setting.
- Added pure policy tests and Virtual Pump tests.
- `LoopPlugin` and shared `CommandQueueImplementation` are byte-for-byte unchanged from the input archive. No physical pump driver was modified.
- This is usable for Virtual Pump simulation only; it is not yet connected to physical pumps.
- Targeted Gradle tests were attempted and blocked before compilation because Gradle 9.8.2 could not be downloaded (`UnknownHostException: services.gradle.org`).


## Consolidation pass — profile history comparison
- Profile history now links requested profile-switch records to effective profile-switch records using `EPS.originalPsId`.
- It reports linked/unlinked counts, requested/effective profile names, percentages, validity differences, and effective records without a linked request.
- Read-only only; no profile activation, editing, or insulin calculation is performed.

## Confirmed platform limitations / scope
- This source tree contains the NSClient V3 uploader implementation (`plugins/sync/.../nsclientV3`) and an NSClient BG source plugin, but no legacy NSClient uploader implementation. Elvin upload monitoring therefore remains V3 uploader telemetry; it must not be described as legacy uploader support.
- An Android app cannot reliably run its own watchdog after the OS force-stops the package. A truly independent watchdog must live outside this app (for example, a separate always-on server/companion service). No external service is provisioned by this source archive.
- No live-pump correction-buffer setting or physical-pump interception has been enabled. The correction policy remains connected only to Virtual Pump. A universal physical-pump interception would change insulin commands and requires a separate clinical/device validation process; it is not safe to expose a working live toggle based only on Virtual Pump tests.
- The app remains a single installation. Virtual Pump test mode and all Elvin configuration live in the same source/application; no second app is required.
