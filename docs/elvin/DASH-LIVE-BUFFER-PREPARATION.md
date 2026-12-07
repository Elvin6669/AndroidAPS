# Omnipod DASH live correction-buffer preparation

Status: preparation and diagnostics only; no physical insulin-delivery integration exists.

## Implemented

- Persistent `LivePumpCorrectionBufferRequested` preference, default OFF.
- DASH driver identity and explicit unsupported capability declaration.
- Readiness classifier for not requested, wrong driver, unsupported driver, and not implemented.
- Read-only capability diagnostics and tests for readiness classification.
- Virtual Pump correction simulation remains independent.

## Deliberately absent

- No interception, modification, cancellation, replacement, or re-ordering of DASH insulin commands.
- No change to SMB, basal, IOB, APS calculations, pump synchronisation, or delivery acknowledgements.
- No automatic activation. Turning the preparation preference ON records intent only and reports BLOCKED.
- No claim that Virtual Pump testing validates physical-pump behaviour.

Any future clinical delivery integration would require a separately reviewed, device-specific safety case and validation programme. This preparation layer must not be interpreted as a live feature.