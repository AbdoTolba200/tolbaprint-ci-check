//! The certificate a device presents on its HTTPS port: read over a real handshake, parsed in the
//! engine.
//!
//! A printer's certificate is almost always self-signed and carries the vendor and the model in its
//! subject, which makes it an identity signal on a device where nothing else answers. That does not
//! make it trusted: the certificate is accepted without validation on purpose, read, and the
//! connection closed. Nothing is sent after the handshake.
//!
//! The subject parse is a bounded walk, not an X.509 parser: one nesting path (Certificate ->
//! TBSCertificate -> subject), two attribute OIDs (CN 2.5.4.3, O 2.5.4.10). An attribute the walk
//! does not know is skipped, so a certificate carrying an extra RDN still answers its CN. A
//! certificate that does not walk cleanly answers no identity at all - a half-read DN would be
//! believed, and a name assembled from a misread structure is worse than an empty answer.

use std::io::{Read, Write};
use std::net::{TcpStream, ToSocketAddrs};
use std::sync::{Arc, Mutex};
use std::time::Duration;

/// CN (2.5.4.3) and O (2.5.4.10), as DER OID value bytes.
const OID_COMMON_NAME: &[u8] = &[0x55, 0x04, 0x03];
const OID_ORGANIZATION: &[u8] = &[0x55, 0x04, 0x0a];
/// A subject value longer than this is truncated: the longest real model name is far shorter, and a
/// name that is not bounded would end up on the card.
const MAX_VALUE_CHARS: usize = 120;

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct TlsIdentity {
    pub common_name: String,
    pub organization: String,
}

impl TlsIdentity {
    /// Usable means there is something to show. Two blank fields are the honest answer for a
    /// certificate whose subject names neither.
    pub fn is_usable(&self) -> bool {
        !self.common_name.trim().is_empty() || !self.organization.trim().is_empty()
    }
}

/// Reads the subject of a DER certificate. Returns an empty identity when the walk does not complete.
pub fn identity_from_certificate_der(der: &[u8]) -> TlsIdentity {
    let subject = match certificate_subject(der) {
        Some(subject) => subject,
        None => return TlsIdentity::default(),
    };
    let attributes = match subject_attributes(subject) {
        Some(attributes) => attributes,
        None => return TlsIdentity::default(),
    };
    let mut identity = TlsIdentity::default();
    for (oid, text) in attributes {
        let value: String = text.trim().chars().take(MAX_VALUE_CHARS).collect();
        if value.is_empty() {
            continue;
        }
        if oid == OID_COMMON_NAME && identity.common_name.is_empty() {
            identity.common_name = value;
        } else if oid == OID_ORGANIZATION && identity.organization.is_empty() {
            identity.organization = value;
        }
    }
    identity
}

/// One TLV: (tag, value start, value end), offsets relative to `input`.
fn read_tlv(input: &[u8], at: usize) -> Option<(u8, usize, usize)> {
    if at + 2 > input.len() {
        return None;
    }
    let tag = input[at];
    let first = input[at + 1] as usize;
    if first & 0x80 == 0 {
        let end = at + 2 + first;
        return if end > input.len() { None } else { Some((tag, at + 2, end)) };
    }
    let count = first & 0x7f;
    // Indefinite length (0x80) and lengths wider than 4 bytes are not produced by any certificate
    // this walk should accept.
    if count == 0 || count > 4 || at + 2 + count > input.len() {
        return None;
    }
    let mut length = 0usize;
    for index in 0..count {
        length = (length << 8) | input[at + 2 + index] as usize;
    }
    let start = at + 2 + count;
    let end = start + length;
    if end > input.len() {
        return None;
    }
    Some((tag, start, end))
}

/// Certificate ::= SEQUENCE { tbsCertificate, signatureAlgorithm, signatureValue }
/// TBSCertificate ::= SEQUENCE { [0] version?, serialNumber, signature, issuer, validity, subject, ... }
fn certificate_subject(der: &[u8]) -> Option<&[u8]> {
    let (tag, start, end) = read_tlv(der, 0)?;
    if tag != 0x30 || end != der.len() {
        return None;
    }
    let (tbs_tag, mut at, _) = read_tlv(der, start)?;
    if tbs_tag != 0x30 {
        return None;
    }
    // The optional version field is the only element before the serial number.
    let (first_tag, _, first_end) = read_tlv(der, at)?;
    if first_tag == 0xA0 {
        at = first_end;
    }
    // serialNumber INTEGER, signature SEQ, issuer SEQ, validity SEQ, then subject SEQ.
    for expected in [0x02u8, 0x30, 0x30, 0x30] {
        let (tag, _, next) = read_tlv(der, at)?;
        if tag != expected {
            return None;
        }
        at = next;
    }
    let (tag, subject_start, subject_end) = read_tlv(der, at)?;
    if tag != 0x30 {
        return None;
    }
    Some(&der[subject_start..subject_end])
}

/// Name ::= SEQUENCE OF SET OF SEQUENCE { OID, value }
fn subject_attributes(subject: &[u8]) -> Option<Vec<(Vec<u8>, String)>> {
    let mut attributes = Vec::new();
    let mut at = 0;
    while at < subject.len() {
        let (tag, set_start, set_end) = read_tlv(subject, at)?;
        if tag != 0x31 {
            return None;
        }
        let mut inner = set_start;
        while inner < set_end {
            let (sequence_tag, sequence_start, sequence_end) = read_tlv(subject, inner)?;
            if sequence_tag != 0x30 {
                return None;
            }
            let (oid_tag, oid_start, oid_end) = read_tlv(subject, sequence_start)?;
            if oid_tag != 0x06 {
                return None;
            }
            let oid = subject[oid_start..oid_end].to_vec();
            let (value_tag, value_start, value_end) = read_tlv(subject, oid_end)?;
            if let Some(text) = decode_string(value_tag, &subject[value_start..value_end]) {
                attributes.push((oid, text));
            }
            inner = sequence_end;
        }
        at = set_end;
    }
    Some(attributes)
}

/// The string types a subject attribute is written in. An unknown type is skipped rather than
/// guessed at: a value decoded by the wrong rule is a different name.
fn decode_string(tag: u8, value: &[u8]) -> Option<String> {
    match tag {
        // UTF8String, PrintableString, IA5String, T61String
        0x0c | 0x13 | 0x16 | 0x14 => String::from_utf8(value.to_vec()).ok(),
        // BMPString: UTF-16 big endian, two bytes per character.
        0x1e => {
            if value.len() % 2 != 0 {
                return None;
            }
            let units: Vec<u16> = value
                .chunks_exact(2)
                .map(|pair| u16::from_be_bytes([pair[0], pair[1]]))
                .collect();
            String::from_utf16(&units).ok()
        }
        _ => None,
    }
}

/// Captures the server certificate during the handshake and then accepts it. Trust is not what this
/// read establishes; the certificate is evidence of what the device says it is, nothing more.
#[derive(Debug)]
struct CaptureCertificate {
    certificate: Arc<Mutex<Option<Vec<u8>>>>,
}

impl rustls::client::danger::ServerCertVerifier for CaptureCertificate {
    fn verify_server_cert(
        &self,
        end_entity: &rustls::pki_types::CertificateDer<'_>,
        _intermediates: &[rustls::pki_types::CertificateDer<'_>],
        _server_name: &rustls::pki_types::ServerName<'_>,
        _ocsp_response: &[u8],
        _now: rustls::pki_types::UnixTime,
    ) -> Result<rustls::client::danger::ServerCertVerified, rustls::Error> {
        if let Ok(mut slot) = self.certificate.lock() {
            *slot = Some(end_entity.as_ref().to_vec());
        }
        Ok(rustls::client::danger::ServerCertVerified::assertion())
    }

    fn verify_tls12_signature(
        &self,
        _message: &[u8],
        _cert: &rustls::pki_types::CertificateDer<'_>,
        _dss: &rustls::DigitallySignedStruct,
    ) -> Result<rustls::client::danger::HandshakeSignatureValid, rustls::Error> {
        Ok(rustls::client::danger::HandshakeSignatureValid::assertion())
    }

    fn verify_tls13_signature(
        &self,
        _message: &[u8],
        _cert: &rustls::pki_types::CertificateDer<'_>,
        _dss: &rustls::DigitallySignedStruct,
    ) -> Result<rustls::client::danger::HandshakeSignatureValid, rustls::Error> {
        Ok(rustls::client::danger::HandshakeSignatureValid::assertion())
    }

    fn supported_verify_schemes(&self) -> Vec<rustls::SignatureScheme> {
        rustls::crypto::ring::default_provider()
            .signature_verification_algorithms
            .supported_schemes()
    }
}

/// The subject of the certificate [host]:[port] presents, read over a real TLS handshake.
///
/// `Err` carries the reason the read did not happen (no connection, no handshake, no certificate);
/// `Ok(TlsIdentity::default())` is a certificate that presented no usable subject. The caller shows
/// nothing for either, but only one of them means the device answered.
pub fn read_tls_identity(host: &str, port: u16, timeout: Duration) -> Result<TlsIdentity, String> {
    let host = host.trim();
    if host.is_empty() {
        return Err("no host".to_string());
    }
    let address = match (host, port).to_socket_addrs() {
        Ok(mut addresses) => match addresses.next() {
            Some(address) => address,
            None => return Err("host did not resolve".to_string()),
        },
        Err(error) => return Err(format!("host did not resolve ({error})")),
    };
    let mut stream = TcpStream::connect_timeout(&address, timeout)
        .map_err(|error| format!("connect failed ({error})"))?;
    let _ = stream.set_read_timeout(Some(timeout));
    let _ = stream.set_write_timeout(Some(timeout));

    let certificate = Arc::new(Mutex::new(None));
    let verifier = CaptureCertificate { certificate: Arc::clone(&certificate) };
    let config = rustls::ClientConfig::builder_with_provider(Arc::new(
        rustls::crypto::ring::default_provider(),
    ))
    .with_safe_default_protocol_versions()
    .map_err(|error| format!("client config unavailable ({error})"))?
    .dangerous()
    .with_custom_certificate_verifier(Arc::new(verifier))
    .with_no_client_auth();
    let server_name = rustls::pki_types::ServerName::try_from(host.to_string())
        .map_err(|error| format!("invalid server name ({error})"))?;
    let mut connection = rustls::ClientConnection::new(Arc::new(config), server_name)
        .map_err(|error| format!("tls setup failed ({error})"))?;

    // Drive the handshake until the server's certificate arrives. The certificate is captured during
    // verification, before anything else in the handshake is used.
    let mut rounds = 0;
    while certificate.lock().map(|slot| slot.is_none()).unwrap_or(false) && rounds < 8 {
        rounds += 1;
        if connection.wants_write() && connection.write_tls(&mut stream).is_err() {
            break;
        }
        if !connection.wants_read() {
            break;
        }
        match connection.read_tls(&mut stream) {
            Ok(0) => break,
            Ok(_) => {
                if connection.process_new_packets().is_err() {
                    break;
                }
            }
            Err(_) => break,
        }
    }
    let captured = certificate.lock().ok().and_then(|slot| slot.clone());
    match captured {
        Some(der) => Ok(identity_from_certificate_der(&der)),
        None => Err("no certificate presented".to_string()),
    }
}

#[cfg(test)]
mod tests {
    use super::{identity_from_certificate_der, read_tls_identity, TlsIdentity};
    use std::io::{Read, Write};
    use std::net::TcpListener;
    use std::sync::Arc;
    use std::time::Duration;

    /// Minimal DER writer, so the walk is tested against bytes this file builds rather than against a
    /// fixture nobody can inspect.
    fn tlv(tag: u8, body: Vec<u8>) -> Vec<u8> {
        let mut out = vec![tag];
        let length = body.len();
        if length < 0x80 {
            out.push(length as u8);
        } else {
            out.push(0x81);
            out.push(length as u8);
        }
        out.extend(body);
        out
    }

    fn attribute(oid: &[u8], value: &[u8]) -> Vec<u8> {
        let mut inner = tlv(0x06, oid.to_vec());
        inner.extend(tlv(0x0c, value.to_vec()));
        tlv(0x31, tlv(0x30, inner))
    }

    fn certificate_with_subject(subject_rdns: Vec<u8>) -> Vec<u8> {
        let mut tbs = tlv(0xa0, tlv(0x02, vec![0x02]));
        tbs.extend(tlv(0x02, vec![0x01]));
        tbs.extend(tlv(0x30, vec![0x05, 0x00]));
        tbs.extend(tlv(0x30, vec![]));
        tbs.extend(tlv(0x30, vec![]));
        tbs.extend(tlv(0x30, subject_rdns));
        tbs.extend(tlv(0x30, vec![]));
        let mut certificate = tlv(0x30, tbs);
        certificate.extend(tlv(0x30, vec![0x05, 0x00]));
        certificate.extend(tlv(0x03, vec![0x00, 0x01, 0x00]));
        tlv(0x30, certificate)
    }

    #[test]
    fn a_certificate_naming_a_common_name_and_an_organization_answers_both() {
        let subject = [
            attribute(&[0x55, 0x04, 0x03], b"EPSON ET-2750 Series"),
            attribute(&[0x55, 0x04, 0x0a], b"Seiko Epson"),
        ]
        .concat();
        let identity = identity_from_certificate_der(&certificate_with_subject(subject));
        assert_eq!(identity.common_name, "EPSON ET-2750 Series");
        assert_eq!(identity.organization, "Seiko Epson");
        assert!(identity.is_usable());
    }

    #[test]
    fn a_certificate_naming_neither_answers_nothing_rather_than_falling_back() {
        // A real certificate always carries a country at least. Nothing here may become a name.
        let subject = attribute(&[0x55, 0x04, 0x06], b"JP");
        let identity = identity_from_certificate_der(&certificate_with_subject(subject));
        assert_eq!(identity, TlsIdentity::default());
        assert!(!identity.is_usable());
    }

    #[test]
    fn an_attribute_the_walk_does_not_know_does_not_cost_the_common_name() {
        // An extra RDN (1.2.3.4) and a country between them: a walk that refused anything unfamiliar
        // would answer nothing here, and the CN is the one field worth having.
        let subject = [
            attribute(&[0x2a, 0x03, 0x04], b"ignored"),
            attribute(&[0x55, 0x04, 0x06], b"JP"),
            attribute(&[0x55, 0x04, 0x03], b"Brother HL-L2350DW"),
        ]
        .concat();
        let identity = identity_from_certificate_der(&certificate_with_subject(subject));
        assert_eq!(identity.common_name, "Brother HL-L2350DW");
        assert_eq!(identity.organization, "");
    }

    #[test]
    fn a_certificate_that_does_not_walk_cleanly_answers_no_identity() {
        let subject = attribute(&[0x55, 0x04, 0x03], b"HP LaserJet M404dn");
        let certificate = certificate_with_subject(subject);
        // Every truncation of the certificate must answer nothing: a partial walk must not report the
        // CN it happened to reach, because that is the shape of a misread structure.
        for length in 0..certificate.len() {
            let identity = identity_from_certificate_der(&certificate[..length]);
            assert_eq!(
                identity,
                TlsIdentity::default(),
                "a {length}-byte prefix answered an identity"
            );
        }
        assert_eq!(
            identity_from_certificate_der(&certificate).common_name,
            "HP LaserJet M404dn"
        );
    }

    #[test]
    fn a_closed_port_answers_no_identity_and_says_why() {
        // Port 1 on loopback: nothing listens. The read must return an error rather than an empty
        // identity that reads like a certificate with no subject.
        let result = read_tls_identity("127.0.0.1", 1, Duration::from_millis(200));
        assert!(result.is_err(), "a closed port answered {result:?}");
    }

    /// A real handshake against a real server with a real certificate, generated by openssl. This is
    /// the case that proves the socket path: the walk tests above only prove the parser.
    #[test]
    fn a_real_handshake_reads_the_subject_of_a_self_signed_certificate() {
        let dir = std::env::temp_dir().join(format!("tls-identity-{}", std::process::id()));
        let _ = std::fs::create_dir_all(&dir);
        let cert_pem = dir.join("cert.pem");
        let key_pem = dir.join("key.pem");
        let cert_der = dir.join("cert.der");
        let key_der = dir.join("key.der");
        let generated = std::process::Command::new("openssl")
            .args([
                "req", "-x509", "-newkey", "rsa:2048", "-nodes",
                "-keyout", key_pem.to_str().unwrap(),
                "-out", cert_pem.to_str().unwrap(),
                "-days", "1",
                "-subj", "/CN=EPSON ET-2750 Series/O=Seiko Epson/C=JP",
            ])
            .output();
        let generated = match generated {
            Ok(output) if output.status.success() => output,
            other => panic!("openssl could not generate the test certificate: {other:?}"),
        };
        let _ = generated;
        let cert_to_der = std::process::Command::new("openssl")
            .args(["x509", "-in", cert_pem.to_str().unwrap(), "-outform", "DER", "-out", cert_der.to_str().unwrap()])
            .output()
            .expect("openssl x509 runs");
        assert!(cert_to_der.status.success(), "openssl x509 failed: {cert_to_der:?}");
        let key_to_der = std::process::Command::new("openssl")
            .args(["pkcs8", "-topk8", "-nocrypt", "-in", key_pem.to_str().unwrap(), "-outform", "DER", "-out", key_der.to_str().unwrap()])
            .output()
            .expect("openssl pkcs8 runs");
        assert!(key_to_der.status.success(), "openssl pkcs8 failed: {key_to_der:?}");

        let chain = std::fs::read(&cert_der).expect("certificate DER");
        let key_bytes = std::fs::read(&key_der).expect("key DER");
        let key = rustls::pki_types::PrivateKeyDer::Pkcs8(
            rustls::pki_types::PrivatePkcs8KeyDer::from(key_bytes),
        );
        let config = rustls::ServerConfig::builder_with_provider(Arc::new(
            rustls::crypto::ring::default_provider(),
        ))
        .with_safe_default_protocol_versions()
        .expect("server versions")
        .with_no_client_auth()
        .with_single_cert(
            vec![rustls::pki_types::CertificateDer::from(chain.clone())],
            key,
        )
        .expect("server config");

        let listener = TcpListener::bind("127.0.0.1:0").expect("listener");
        let port = listener.local_addr().expect("local address").port();
        let server = std::thread::spawn(move || {
            if let Ok((mut stream, _)) = listener.accept() {
                let mut connection = rustls::ServerConnection::new(Arc::new(config)).expect("server connection");
                for _ in 0..8 {
                    if connection.wants_write() && connection.write_tls(&mut stream).is_err() {
                        break;
                    }
                    if !connection.wants_read() {
                        break;
                    }
                    match connection.read_tls(&mut stream) {
                        Ok(0) => break,
                        Ok(_) => {
                            if connection.process_new_packets().is_err() {
                                break;
                            }
                        }
                        Err(_) => break,
                    }
                }
                let _ = stream.flush();
            }
        });

        let identity = read_tls_identity("127.0.0.1", port, Duration::from_secs(3));
        let _ = server.join();
        let identity = identity.expect("a certificate over a real handshake");
        assert_eq!(identity.common_name, "EPSON ET-2750 Series");
        assert_eq!(identity.organization, "Seiko Epson");
        assert!(identity.is_usable());
        let _ = std::fs::remove_dir_all(&dir);
    }
}
