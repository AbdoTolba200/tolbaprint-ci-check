# The three layers, and the one door between them

The owner's rule, 13:07 on 9 Dec 2026: each language does one job, the separation is real, and it is
checked rather than described. Read this once; `tools/check-layers.py` enforces it on every push.

## Rust — `native/printer_core`

**Owns** every network, protocol and discovery decision: sockets, discovery (SSDP, mDNS planning,
subnet and port choice), every printer protocol (IPP/IPPS, RAW, LPD, SNMP v1/v2c/v3, PJL, eSCL,
ZPL/EPL/ESC-POS), identity, and every print decision — whether to print, over which protocol, with
which settings, and the bytes that carry those settings.

**May not** touch Android: no JNI types beyond the exported entry points, no `android.*`, no
`PrintService`, no storage. The engine answers values; it does not know what a screen is.

## Kotlin — `app/src/main`

**Owns** the bridge and Android-only concerns: the JNI declarations, USB and Bluetooth hardware
access, `PrintService`, permissions, Room and file storage, and the local web service that serves
the phone's console to the LAN.

**May not** open a socket, make an HTTP request, drive `NsdManager`, or build protocol bytes. A
Kotlin file that needs a network answer asks the engine.

**The one door**: `nativecore/RustNetBridge.kt`. Every engine call goes through it, one wrapper per
exported function, and nothing else in Kotlin declares a `native` method. `RustNetBridge.kt` is also
the only file allowed to name a `native*` entry point.

## Dart/Flutter — `flutter_ui/lib`

**Owns** presentation: it reads state from the bridge, renders it, and issues commands.

**May not** carry protocol vocabulary as bytes, decide a protocol or a port, or decide whether or how
to print. A protocol name may be shown because the engine reported it; it may not be computed here.

**The one door**: `FlutterUiBridgeContract.kt` method names over the method channel
(`bridge/tolba_bridge.dart`). Dart sends an argument map and reads an answer map; it does not reach
the engine directly.

## How it is enforced

`tools/check-layers.py` scans the production sources of both layers and refuses:

| rule | what it catches |
| --- | --- |
| `kotlin-socket` | a Kotlin socket, `InetAddress`, or a socket address of its own |
| `kotlin-http` | `HttpURLConnection`, `openConnection(`, `OkHttpClient`, `HttpClient(` |
| `kotlin-nsd` | `NsdManager` |
| `kotlin-protocol-bytes` | `@PJL`, `ESC&l`, `\u001B&l`, `^XA`, `^PQ`, `<scan:ScanSettings`, `ScanJobs`, `application/ipp`, `M-SEARCH`, `ssdp:discover` |
| `dart-protocol-bytes` | the same byte vocabulary in Dart |
| `dart-port-decision` | a port number used as code, which is a protocol decision |

Comments are not code: a token quoted in a comment does not trip the check, and the bridge's own doc
comments name them. A port number inside a user-facing sentence ("e.g. 631, 9100 or 515") is
presentation; the same number in a `when (port)` is a decision.

**The allowlist** (`tools/layer-allow.txt`) is debt, not a loophole. One file per line, the rules it
is allowed to break, and one line of reason. A `debt` line names the item that deletes it; an
`exception` line says why the split itself allows it. An entry that matches nothing fails the check,
so the list shrinks by itself. It must never grow silently: a new line is a decision a reviewer sees
in a diff.

## Adding work

1. Decide which layer owns it by the three sections above. Network, protocol or print decision →
   engine. Android-only → Kotlin bridge. Screen → Dart.
2. Write it there, with its tests in that layer. Byte-exact fixtures belong beside the bytes.
3. Run `python3 tools/check-layers.py`. A failure is not an allowlist entry unless the work has not
   moved yet, and then the entry names the item that moves it.
