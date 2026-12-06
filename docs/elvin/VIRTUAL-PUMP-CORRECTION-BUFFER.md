# Elvin correction buffer — Virtual Pump implementation

## Scope
This implementation adds a pump-independent policy (`ElvinCorrectionBufferPolicy`) and wires it
only into `VirtualPumpPlugin`. It is intended for non-delivering simulation before any consideration
of integration with physical pump drivers.

The original APS algorithm and `LoopPlugin` are unchanged. The shared `CommandQueueImplementation`
is unchanged. No physical pump driver is modified.

## Settings
- Elvin master enable must be ON.
- `VirtualCorrectionBufferEnabled` must be ON.
- Lower and upper boundaries are stored in 0.1 mmol/L units (defaults 4.0 and 4.5 mmol/L).
- Correction percentage is 0–100 (default 0%).

## Virtual Pump simulation behaviour
- SMB bolus (`BS.Type.SMB`): requested amount is multiplied by the configured percentage while glucose is inside the configured range.
- Normal meal/manual bolus: unchanged.
- Temporary basal increase: only the increment above the baseline is multiplied by the configured percentage.
- Temporary basal reduction: unchanged.
- For percentage temp basals, 100% is the baseline.
- For absolute temp basals, the Virtual Pump's current base basal is the baseline.
- Missing/invalid glucose or invalid settings: requested virtual action is preserved.
- The policy does not change APS calculations, scheduled basal profile, IOB calculations or hypoglycaemia protection.

## Important limitation
The action policy is pump-independent, but this implementation is wired only to Virtual Pump.
It is not connected to physical pump drivers or the shared command queue. This allows non-delivering
simulation and unit/integration testing first. Any physical-pump integration would require a separate
review and test programme; it is not part of this patch.

## Tests added
- Policy tests: range gating, SMB attenuation, basal-increase attenuation, preservation of basal
  reductions, zero-percent behaviour, disabled and missing-glucose behaviour.
- Virtual Pump tests: SMB attenuation in range and normal bolus preservation.
- Gradle tests could not be executed in this environment because the wrapper cannot resolve
  `services.gradle.org` to download Gradle 9.8.2. Source-level checks passed, but Kotlin compilation
  is not verified.


## Single-installation release model
Virtual Pump testing is part of the same AndroidAPS application and Elvin Settings configuration.
There is no second APK or second installation. Physical pump activation is not exposed as an enabled
toggle in this build: Virtual Pump results alone are not sufficient validation for modifying live
insulin commands across different pump drivers.
