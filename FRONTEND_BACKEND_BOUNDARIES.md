# TolbaPrint – Frontend / Backend Boundaries

## Official stack boundaries

### Rust
- Discovery core
- Protocol probing (IPP / RAW / LPD / SNMP / PJL)
- Identity / capability normalization
- Real printing transports and low-level logic
- Performance-critical monitoring and classification logic

### Kotlin (Android system layer)
- Android lifecycle
- Services / foreground services / notifications
- Android PrintService integration
- Sharing / intents / files / permissions
- Device and OS integration
- Bridge to Rust and bridge to Flutter

### Flutter (frontend)
- Primary app UI
- Same responsive UI for mobile and web
- Navigation and adaptive layout
- Presentation of live printer state and live job state
- Simple / advanced view modes

### Python
- AI and background analytical services
- Auxiliary web/service logic where appropriate

### Java
- Limited compatibility/helper roles where already present or needed

## Product rule
No fake state is shown as confirmed.
Every important UI fact should be marked as:
- confirmed
- likely
- inferred
- unavailable
