# V2-P1128 · Android simulator acceptance

**Passed in 6.288 seconds** on the [KVM run](https://github.com/AbdoTolba200/tolbaprint-ci-check/actions/runs/53019724488/job/164169654467) at `18ed64021b2acfea0ff690ea41bf8bb09d5e8550`. The threshold is strictly below 30 seconds. This is one successful measurement on a fresh Android 10 x86_64 emulator with an emulated rear camera.

| Elapsed from camera action | Verified event |
|---:|---|
| 3.323 s | Android camera permission granted, chart captured, page in editor |
| 4.844 s | One A4 page and three copies, rendered preview observed |
| 5.204 s | Final confirmation initiated after checking the receiver was still empty |
| 6.288 s | The app displayed acceptance. The independent receiver recorded one successful IPP Print-Job |

Android elapsed realtime includes the permission decision, camera, review, confirmation and the app acknowledgement. The timer starts at the camera action inside Scan Center. Boot, package installation and navigation to that action precede the timer. Android recorded 14.948 s for the complete instrumentation case. Earlier jobs stopped during runner setup before any camera test.

| ID | Result | Evidence | Scope |
|---|---|---|---|
| V2-P1128 | Pass | One nonblank PDF, identical at review and in the full IPP body, copies=3, successful-ok | Simulator acceptance, no measurement of physical printing |
| D-08 | Verified | KVM VM and two vCPU descriptors, matching installed APK hashes, UI events, private screenshots and network captures | Offline checks rejected the exact time boundary, clock rollback, repeated confirmation, absent KVM and a different document |

The capture ends at printer acceptance, with job state 3. The lab does not establish three physical impressions. A prior unaccelerated run remains a separate failed timing observation. No previously passed suites were scheduled here.

The branch uses a standalone workflow and an encrypted test kit. It contains no APK, decryption key or raw Android evidence. The SHA-256 of the encrypted Actions archive is `3575c54a541f42ce577fe0721787ab7199043186b4fa3108835f5b82ca9177b9`. A verified private copy was retained before retiring each temporary transport branch.

## Reproduction

Run the pinned workflow on a fresh KVM runner. Its entry point is `bash measure.sh`. The authorized sender verifies the job's repository, SHA, attempt and temporary public-key artifact digest, then encrypts the digest-pinned kit for that run. The job verifies the decrypted input before extraction. Only the pre-installation Wi-Fi readiness check changes for the hosted runner. Timing and application checks use the original signed packages. The owner validates the sealed result privately against its manifest. New attempts require fresh recipients and a fresh receiver. No rerun is pending.
