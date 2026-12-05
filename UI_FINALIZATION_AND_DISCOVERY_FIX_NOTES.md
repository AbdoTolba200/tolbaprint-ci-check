TolbaPrint finalization pass

What was done:
- Added safer discovery flow with runtime permission gating before scan.
- Hardened Android discovery channels so Wi-Fi Direct / Bluetooth / NFC / USB discovery do not crash the app when permissions or device support are missing.
- Expanded mDNS discovery to include IPPS and universal IPP service types for virtual printers and modern mobile print services.
- Added Android splash theme plus animated launch overlay with logo/background.
- Added animated app background and refreshed key screens with hero sections.
- Refined bottom navigation icons and overall polish for a more product-ready feel.

Likely crash root cause fixed:
- Wi-Fi Direct / nearby device permission path could throw on newer Android versions during discovery.
- Discovery is now permission-aware and exception-safe.
