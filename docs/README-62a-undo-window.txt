Phase 62a: undo window (hold before dispatch)

NOT BUILT AND NOT RUN. Written without compiling or testing; CI is the compile check.
Commands: cargo test (native/printer_core), flutter test (flutter_ui), ./gradlew testDebugUnitTest, ./gradlew assembleDebug.
NEEDS A DEVICE and a real printer to verify timing and the cancel boundary. This is NOT done until it has been run against a real printer.

Behaviour
- submitPrintPlan(holdSeconds = 1..30) holds the job in the app, sends NOTHING, and returns held=true + holdId. holdSeconds = 0 (default) is the old immediate path, unchanged.
- POINT OF NO RETURN: the single compare-and-set HELD -> DISPATCHING in UndoHoldRegistry. Whoever wins it decides.
  * Undo wins: nothing is ever sent (CANCELLED).
  * Timer wins: the job is dispatched; a later or simultaneous undo gets ALREADY_DISPATCHED. The UI must then say it was sent to the printer, not pretend to cancel.
- After dispatch, only cancelJob can stop it, and only if the protocol supports it (existing behaviour).
- App killed or phone rebooted while HELD: the job is DROPPED, never sent later. On next start takeDroppedUndoHolds() returns the record once; the UI must say "NOT printed".
- Dispatch failure inside the window is state FAILED (failureCode DISPATCH_FAILED); the UI must show it.

Known limits
- Hold is in memory in a registry owned by the process, not the Activity, so rotation does not drop it. The foreground service is not used: if Android kills the process the job is dropped (by design).
- Filtered-PDF temp files are deleted on cancel/dispatch; after a process kill they remain in cache until cache cleanup.
- Jobs from the system print service and quick print do not use the hold.
- Countdown uses elapsed realtime (not wall clock) so clock changes cannot extend or shorten it.
