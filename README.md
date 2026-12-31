# Scan Center timing

This branch runs the V2-P1128 Android acceptance test in a disposable x86_64 KVM emulator. A fresh camera capture must be reviewed and confirmed for three copies. The local IPP receiver must accept exactly one matching PDF. The time from opening the camera to the in-app acceptance banner must be strictly below 30 seconds.

The workflow uses a temporary job recipient for the digest-pinned input. Only encrypted evidence is returned. Application files, Android instrumentation, screenshots and the receiver log stay private. No personal camera, real printer or live document is involved.

[Measured result and limitations](RESULT.md)
