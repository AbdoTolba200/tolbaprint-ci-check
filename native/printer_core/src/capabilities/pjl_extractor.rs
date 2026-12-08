//! # PJL (Printer Job Language) Capability Extractor
//!
//! This module extracts printer capabilities using PJL commands.
//! PJL is commonly used by HP and compatible printers.

use crate::capabilities::models::*;
use std::collections::HashMap;
use std::io::{Read, Write};
use std::net::TcpStream;
use std::time::Duration;

/// PJL-specific capability extraction result
#[derive(Debug, Clone)]
pub struct PjlCapabilityResult {
    pub capabilities: PrinterCapabilities,
    pub confidence: f32,
    pub raw_responses: HashMap<String, String>,
    /// Firmware version only when the printer stated one in `@PJL INFO CONFIG`
    /// (`FWVER=` / `VERSION=`). `None` means the device did not say, never a guess.
    pub firmware_version: Option<String>,
}

/// PJL capability extractor
pub struct PjlCapabilityExtractor {
    timeout_ms: u64,
}

impl PjlCapabilityExtractor {
    /// Create a new PJL capability extractor
    pub fn new() -> Self {
        Self { timeout_ms: 5000 }
    }

    /// Create with custom timeout
    pub fn with_timeout(timeout_ms: u64) -> Self {
        Self { timeout_ms }
    }

    /// Extract capabilities from a printer using PJL
    pub fn extract_capabilities(&self, printer: &PrinterDevice) -> Option<PjlCapabilityResult> {
        // Try common PJL ports
        let ports = [9100, 515, 631];

        for port in &ports {
            if let Some(result) = self.try_extract_from_port(printer, *port) {
                return Some(result);
            }
        }

        None
    }

    fn try_extract_from_port(
        &self,
        printer: &PrinterDevice,
        port: u16,
    ) -> Option<PjlCapabilityResult> {
        let address = format!("{}:{}", printer.ip, port);

        // Connect to printer
        let mut stream = TcpStream::connect_timeout(
            &address.parse().ok()?,
            Duration::from_millis(self.timeout_ms),
        )
        .ok()?;

        // Set read timeout
        stream
            .set_read_timeout(Some(Duration::from_millis(self.timeout_ms)))
            .ok()?;

        let mut capabilities = PrinterCapabilities::new();
        let mut raw_responses = HashMap::new();
        let mut confidence = 0.0;
        let mut firmware_version: Option<String> = None;

        // Query printer info
        if let Some(info) = self.query_pjl_info(&mut stream, "@PJL INFO STATUS") {
            raw_responses.insert("INFO STATUS".to_string(), info);
            confidence += 0.2;
        }

        // Query configuration
        if let Some(config) = self.query_pjl_info(&mut stream, "@PJL INFO CONFIG") {
            raw_responses.insert("INFO CONFIG".to_string(), config.clone());

            // Parse configuration for capabilities
            // Only a value the printer states counts. The word alone asserts nothing, and a
            // printer that says OFF or NOT INSTALLED adds nothing to the lists.
            let features = parse_config_features(&config);
            firmware_version = parse_config_firmware(&config);
            if features.color == Some(true) {
                capabilities.color_modes.push(ColorMode::Color);
            }

            if features.duplex == Some(true) {
                capabilities.duplex_modes.push(DuplexMode::Auto);
            }

            confidence += 0.3;
        }

        // Query memory
        if let Some(memory) = self.query_pjl_info(&mut stream, "@PJL INFO MEMORY") {
            raw_responses.insert("INFO MEMORY".to_string(), memory);
            confidence += 0.1;
        }

        // Query variables
        if let Some(vars) = self.query_pjl_info(&mut stream, "@PJL INFO VARIABLES") {
            raw_responses.insert("INFO VARIABLES".to_string(), vars);
            confidence += 0.1;
        }

        if confidence > 0.0 {
            capabilities.supported_protocols.push(Protocol::PJL);
            capabilities.source_protocols.push("PJL".to_string());

            Some(PjlCapabilityResult {
                capabilities,
                confidence,
                raw_responses,
                firmware_version,
            })
        } else {
            None
        }
    }

    fn query_pjl_info(&self, stream: &mut TcpStream, command: &str) -> Option<String> {
        // Send PJL command
        let full_command = format!("{}\r\n", command);
        stream.write_all(full_command.as_bytes()).ok()?;
        stream.flush().ok()?;

        // Read response
        let mut buffer = [0; 4096];
        let mut response = String::new();

        // Read until the device has finished answering.
        //
        // The end of a PJL answer is the form feed and the UEL (Universal Exit Language) sequence,
        // and it arrives in more than one shape: "\r\n" + UEL after a formatted answer, "\x0C" +
        // UEL after a status block, and on some agents the UEL alone with nothing in front of it.
        // The old check accepted only the CRLF form, so the other two were read until the socket
        // timed out and then dropped by the Err arm - a printer that answered in full reported
        // nothing, which looks exactly like a silent device and is much harder to see.
        loop {
            match stream.read(&mut buffer) {
                Ok(0) => break, // Connection closed
                Ok(n) => {
                    let chunk = String::from_utf8_lossy(&buffer[..n]);
                    response.push_str(&chunk);

                    let uel = "\u{1b}%-12345X";
                    let ends_with_uel = response.trim_end().ends_with(uel);
                    let said_something = response
                        .trim_end()
                        .strip_suffix(uel)
                        .map(|before| !before.trim().is_empty())
                        .unwrap_or(false);
                    if response.contains('\u{c}') || (ends_with_uel && said_something) {
                        break;
                    }
                }
                // A timeout is not an empty answer: whatever arrived before it is the answer, and
                // returning None here threw away a complete reply whenever the terminator was a
                // shape this loop did not recognise.
                Err(_) => break,
            }
        }

        if response.is_empty() {
            None
        } else {
            Some(response)
        }
    }
}

/// What `@PJL INFO CONFIG` stated about colour and duplex. `None` means nothing parsable was stated.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
struct PjlConfigFeatures {
    color: Option<bool>,
    duplex: Option<bool>,
}

/// Reads `KEY=VALUE` lines. The key must be exactly COLOR or CMYK (colour) or DUPLEX. Value ON,
/// INSTALLED or a non-zero integer is supported; OFF, NOT INSTALLED or 0 is not supported. Any
/// other value, or a line with no `=`, asserts nothing. If a key repeats with conflicting values
/// the first parsable one is kept.
fn parse_config_features(config: &str) -> PjlConfigFeatures {
    let mut out = PjlConfigFeatures::default();
    for line in config.lines() {
        let Some((key, value)) = line.split_once('=') else {
            continue;
        };
        let value = value.trim().to_ascii_uppercase();
        let parsed = match value.as_str() {
            "ON" | "INSTALLED" => Some(true),
            "OFF" | "NOT INSTALLED" => Some(false),
            other => other.parse::<u64>().ok().map(|n| n != 0),
        };
        let Some(parsed) = parsed else { continue };
        match key.trim().to_ascii_uppercase().as_str() {
            "COLOR" | "CMYK" => {
                if out.color.is_none() {
                    out.color = Some(parsed);
                }
            }
            "DUPLEX" => {
                if out.duplex.is_none() {
                    out.duplex = Some(parsed);
                }
            }
            _ => {}
        }
    }
    out
}

/// The firmware version a printer states in `@PJL INFO CONFIG`, if it states one.
/// Reads `FWVER=` or `VERSION=` with a non-empty value; the first such line wins.
/// Nothing is inferred: a device that does not print one leaves this `None`, and the
/// identity layer then reports firmware as unknown rather than inventing a number.
pub fn parse_config_firmware(config: &str) -> Option<String> {
    for line in config.lines() {
        let Some((key, value)) = line.split_once('=') else {
            continue;
        };
        let key = key.trim().to_ascii_uppercase();
        if key != "FWVER" && key != "VERSION" {
            continue;
        }
        let value = value.trim();
        if !value.is_empty() {
            return Some(value.to_string());
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Catches: a complete PJL answer being thrown away because its terminator was not the one shape
    /// the reader knew. This device answers with "<FF><UEL>" and no CRLF in front of it, and holds
    /// the connection open past the read timeout - so a reader that waits for "\r\n" + UEL is caught
    /// waiting and then loses the answer, which is how a printer that answered everything came back
    /// as a device that said nothing.
    #[test]
    fn pjl_capability_extraction_keeps_a_complete_answer() {
        use std::net::TcpListener;
        use std::thread;

        let listener = TcpListener::bind(("127.0.0.1", 0)).expect("a free port");
        let port = listener.local_addr().expect("a bound address").port();
        let handle = thread::spawn(move || {
            if let Ok((mut device, _)) = listener.accept() {
                let mut buf = [0u8; 256];
                let _ = device.read(&mut buf);
                let _ = device.write_all(b"@PJL INFO STATUS\r\nCODE=10001\x0C\x1b%-12345X");
                let _ = device.flush();
                // Still open, still silent: the reader has to stop on the terminator, not on the close.
                thread::sleep(Duration::from_millis(700));
            }
        });
        let mut stream = TcpStream::connect(("127.0.0.1", port)).expect("connect");
        stream
            .set_read_timeout(Some(Duration::from_millis(500)))
            .expect("read timeout");
        let extractor = PjlCapabilityExtractor::with_timeout(500);
        let answer = extractor.query_pjl_info(&mut stream, "@PJL INFO STATUS");
        drop(handle);
        let answer = answer.expect("a complete answer must not be dropped when the terminator is <FF><UEL>");
        assert!(answer.contains("CODE=10001"), "the device's answer was lost: {answer:?}");
        assert!(
            answer.contains("@PJL INFO STATUS"),
            "the echoed query stays part of the answer: {answer:?}"
        );
    }

    #[test]
    fn test_pjl_extractor_creation() {
        let extractor = PjlCapabilityExtractor::new();
        assert_eq!(extractor.timeout_ms, 5000);
    }

    #[test]
    fn test_custom_timeout() {
        let extractor = PjlCapabilityExtractor::with_timeout(10000);
        assert_eq!(extractor.timeout_ms, 10000);
    }
    #[test]
    fn config_value_on_or_installed_means_supported() {
        let f = parse_config_features("COLOR=ON\r\nDUPLEX=INSTALLED\r\n");
        assert_eq!(f.color, Some(true));
        assert_eq!(f.duplex, Some(true));
    }

    #[test]
    fn config_value_off_or_not_installed_or_zero_means_not_supported() {
        let f = parse_config_features("COLOR=OFF\r\nDUPLEX=NOT INSTALLED\r\n");
        assert_eq!(f.color, Some(false));
        assert_eq!(f.duplex, Some(false));
        let z = parse_config_features("DUPLEX=0\r\n");
        assert_eq!(z.duplex, Some(false));
    }

    #[test]
    fn config_nonzero_count_means_supported() {
        let f = parse_config_features("DUPLEX=2\r\n");
        assert_eq!(f.duplex, Some(true));
    }

    #[test]
    fn config_word_without_a_parsable_value_asserts_nothing() {
        // The word alone, an unknown value, and the word inside another key or value are not reports.
        let f = parse_config_features("COLOR\r\nDUPLEX=MAYBE\r\nNOTE=NO COLOR DUPLEX HERE\r\nCMYK_LEVEL=high\r\n");
        assert_eq!(f.color, None);
        assert_eq!(f.duplex, None);
    }

    #[test]
    fn config_cmyk_key_is_read_like_color() {
        assert_eq!(parse_config_features("CMYK=ON").color, Some(true));
        assert_eq!(parse_config_features("CMYK=OFF").color, Some(false));
    }

    /// Spec 4.2 firmware: only a version the printer prints counts.
    #[test]
    fn row_4_2_firmware_is_read_from_what_the_printer_states() {
        assert_eq!(
            parse_config_firmware("@PJL INFO CONFIG\r\nFWVER=20240115\r\n").as_deref(),
            Some("20240115")
        );
        assert_eq!(
            parse_config_firmware("VERSION=4.12.3\r\nCOLOR=ON\r\n").as_deref(),
            Some("4.12.3")
        );
        // Case-insensitive key, trimmed value.
        assert_eq!(
            parse_config_firmware("fwver =  1.0a ").as_deref(),
            Some("1.0a")
        );
        // First stated version wins when the printer prints two.
        assert_eq!(
            parse_config_firmware("FWVER=1.0\r\nVERSION=2.0\r\n").as_deref(),
            Some("1.0")
        );
    }

    /// Silence, an empty value, and the word inside another key are not a version.
    #[test]
    fn row_4_2_firmware_is_unknown_when_the_printer_does_not_state_it() {
        assert_eq!(parse_config_firmware(""), None);
        assert_eq!(parse_config_firmware("COLOR=ON\r\nDUPLEX=INSTALLED\r\n"), None);
        assert_eq!(parse_config_firmware("FWVER=\r\n"), None);
        assert_eq!(parse_config_firmware("FWVER=   \r\n"), None);
        assert_eq!(parse_config_firmware("NOTES=FWVER=9.9\r\n"), None);
        assert_eq!(parse_config_firmware("FWVER\r\n"), None);
    }
}
