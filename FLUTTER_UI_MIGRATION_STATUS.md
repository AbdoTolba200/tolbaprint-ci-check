# TolbaPrint Flutter UI Migration – Current Status

## What is now implemented in source
- A broad responsive Flutter frontend skeleton matching the approved UI map.
- Shared mobile/web frontend from one Flutter codebase.
- Adaptive shell:
  - mobile: BottomNavigationBar + Drawer
  - large screens/web: NavigationRail
- Core screens scaffolded:
  - Splash
  - Onboarding
  - Dashboard
  - Discovery
  - Discovery Results
  - Printer Details
  - Print Source
  - Print Setup
  - Preview
  - Print Confirm
  - Live Job
  - Job History
  - Alerts
  - Diagnostics
  - Saved Printers
  - Manual Add Printer
  - Settings
  - Web Service
  - Help
  - About
- Frontend bridge abstraction with live/mock fallback.
- Local web backend updated so it can prefer serving a built Flutter web bundle when available.

## What is still not claimed as complete
- Android host integration through FlutterActivity / FlutterEngine is NOT fully wired in runtime yet.
- MethodChannel handler on Android host is NOT fully implemented end-to-end.
- Flutter module is NOT yet the only active runtime UI inside Android.
- Full live binding for every screen is NOT complete.

## Product rule preserved
- Rust remains the real core.
- Kotlin remains Android system integration.
- Flutter remains the frontend.
- Python/Java remain for their limited supporting roles.
