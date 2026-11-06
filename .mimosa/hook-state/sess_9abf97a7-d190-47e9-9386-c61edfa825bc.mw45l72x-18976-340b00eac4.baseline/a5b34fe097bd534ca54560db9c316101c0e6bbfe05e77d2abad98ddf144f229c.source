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

        // Query printer info
        if let Some(info) = self.query_pjl_info(&mut stream, "@PJL INFO STATUS") {
            raw_responses.insert("INFO STATUS".to_string(), info);
            confidence += 0.2;
        }

        // Query configuration
        if let Some(config) = self.query_pjl_info(&mut stream, "@PJL INFO CONFIG") {
            raw_responses.insert("INFO CONFIG".to_string(), config.clone());

            // Parse configuration for capabilities
            if config.contains("COLOR") || config.contains("CMYK") {
                capabilities.color_modes.push(ColorMode::Color);
            }

            if config.contains("DUPLEX") {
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

        // Read until we get a complete response or timeout
        loop {
            match stream.read(&mut buffer) {
                Ok(0) => break, // Connection closed
                Ok(n) => {
                    let chunk = String::from_utf8_lossy(&buffer[..n]);
                    response.push_str(&chunk);

                    // Check for PJL response terminator
                    if response.contains("\r\n\x1b%-12345X") {
                        break;
                    }
                }
                Err(_) => return None,
            }
        }

        if response.is_empty() {
            None
        } else {
            Some(response)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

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
}
