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

use serde::{Deserialize, Serialize};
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

/// What the certificate read established, one case per thing that happened, in the same shape and
/// with the same literals as the PJL identity read (`pjl::PjlModelRead`). Two spellings of one
/// distinction is how a stored code starts meaning two things, so this is the same JSON:
/// `{"state":"read","commonName":"...","organization":"..."}`, `{"state":"namedNothing"}`,
/// `{"state":"notRead","kind":"...","reason":"..."}`.
///
/// A closed 443 is the normal state of most hosts on a /24 and occurs once per host per sweep, so an
/// error per host is a failure line the user cannot act on: none of this is ever shown to the user.
/// That is the screen's rule, not the record's. The record says which of the two happened, because
/// "the device answered and named nothing" and "nothing was there to ask" are different facts about
/// the network, and 51.40 was about exactly that.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "state", rename_all = "camelCase")]
pub enum TlsIdentityRead {
    /// The device answered and presented a subject that names something.
    Read {
        #[serde(rename = "commonName")]
        common_name: String,
        #[serde(rename = "organization")]
        organization: String,
    },
    /// The device answered and presented no usable subject. The device answering is not a failure,
    /// so this sits beside `Read` and not among the not-read kinds.
    NamedNothing,
    /// No identity was read. `kind` is the machine-readable answer to "why" and is what a caller
    /// switches on; `reason` is prose and must never be the thing a caller matches.
    NotRead { kind: TlsNotReadKind, reason: String },
}

/// Why no identity was read. The PJL read's four kinds, for the reason it has four: a name that did
/// not resolve, a refused connection, a device that answered nothing, and bytes this reader could not
/// process are four different situations and a person acts differently on each.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum TlsNotReadKind {
    /// The port answered and the handshake produced no certificate.
    NoAnswer,
    /// The handshake bytes could not be processed. This is our limit, not the device's failure.
    Undecodable,
    /// The connection was refused, or it closed before a certificate arrived.
    Unreachable,
    /// There was no host to ask, or the name did not resolve.
    NoHost,
}

impl TlsIdentityRead {
    /// The identity, or an empty one when nothing was read. Never a partial name.
    pub fn identity(&self) -> TlsIdentity {
        match self {
            TlsIdentityRead::Read { common_name, organization } => TlsIdentity {
                common_name: common_name.clone(),
                organization: organization.clone(),
            },
            TlsIdentityRead::NamedNothing | TlsIdentityRead::NotRead { .. } => TlsIdentity::default(),
        }
    }

    /// The machine-readable reason, for a caller that must not match on prose.
    pub fn not_read_kind(&self) -> Option<TlsNotReadKind> {
        match self {
            TlsIdentityRead::NotRead { kind, .. } => Some(*kind),
            TlsIdentityRead::Read { .. } | TlsIdentityRead::NamedNothing => None,
        }
    }
}

/// A certificate becomes a state here, once, so "answered and named nothing" cannot be written down
/// as "nothing was there". This is the one decision the record depends on.
fn classified(identity: TlsIdentity) -> TlsIdentityRead {
    if identity.is_usable() {
        TlsIdentityRead::Read {
            common_name: identity.common_name,
            organization: identity.organization,
        }
    } else {
        TlsIdentityRead::NamedNothing
    }
}

/// The certificate [host]:[port] presents, as what the read established: an identity, a device that
/// answered and named nothing, or the reason nothing was read. The caller shows nothing for the last
/// two; only the probe record keeps which one it was.
pub fn read_tls_identity(host: &str, port: u16, timeout: Duration) -> TlsIdentityRead {
    let host = host.trim();
    if host.is_empty() {
        return TlsIdentityRead::NotRead {
            kind: TlsNotReadKind::NoHost,
            reason: "no host".to_string(),
        };
    }
    let address = match (host, port).to_socket_addrs() {
        Ok(mut addresses) => match addresses.next() {
            Some(address) => address,
            None => {
                return TlsIdentityRead::NotRead {
                    kind: TlsNotReadKind::NoHost,
                    reason: "host did not resolve".to_string(),
                }
            }
        },
        Err(error) => {
            return TlsIdentityRead::NotRead {
                kind: TlsNotReadKind::NoHost,
                reason: format!("host did not resolve ({error})"),
            }
        }
    };
    let mut stream = match TcpStream::connect_timeout(&address, timeout) {
        Ok(stream) => stream,
        Err(error) => {
            return TlsIdentityRead::NotRead {
                kind: TlsNotReadKind::Unreachable,
                reason: format!("connect failed ({error})"),
            }
        }
    };
    let _ = stream.set_read_timeout(Some(timeout));
    let _ = stream.set_write_timeout(Some(timeout));

    let certificate = Arc::new(Mutex::new(None));
    let verifier = CaptureCertificate { certificate: Arc::clone(&certificate) };
    let config = match rustls::ClientConfig::builder_with_provider(Arc::new(
        rustls::crypto::ring::default_provider(),
    ))
    .with_safe_default_protocol_versions()
    {
        Ok(config) => config,
        Err(error) => {
            return TlsIdentityRead::NotRead {
                kind: TlsNotReadKind::Undecodable,
                reason: format!("client config unavailable ({error})"),
            }
        }
    };
    let config = config
        .dangerous()
        .with_custom_certificate_verifier(Arc::new(verifier))
        .with_no_client_auth();
    let server_name = match rustls::pki_types::ServerName::try_from(host.to_string()) {
        Ok(server_name) => server_name,
        Err(error) => {
            return TlsIdentityRead::NotRead {
                kind: TlsNotReadKind::NoHost,
                reason: format!("invalid server name ({error})"),
            }
        }
    };
    let mut connection = match rustls::ClientConnection::new(Arc::new(config), server_name) {
        Ok(connection) => connection,
        Err(error) => {
            return TlsIdentityRead::NotRead {
                kind: TlsNotReadKind::Undecodable,
                reason: format!("tls setup failed ({error})"),
            }
        }
    };

    // Drive the handshake until the server's certificate arrives. The certificate is captured during
    // verification, before anything else in the handshake is used. A loop that ends on a broken
    // connection must say so: "the device closed on us" is not "the device answered nothing", and the
    // record is the only place that distinction survives.
    let mut failure: Option<(TlsNotReadKind, String)> = None;
    let mut rounds = 0;
    while certificate.lock().map(|slot| slot.is_none()).unwrap_or(false) && rounds < 8 {
        rounds += 1;
        if connection.wants_write() {
            if let Err(error) = connection.write_tls(&mut stream) {
                failure = Some((
                    TlsNotReadKind::Unreachable,
                    format!("the connection dropped during the handshake ({error})"),
                ));
                break;
            }
        }
        if !connection.wants_read() {
            break;
        }
        match connection.read_tls(&mut stream) {
            Ok(0) => {
                failure = Some((
                    TlsNotReadKind::Unreachable,
                    "the device closed the connection before presenting a certificate".to_string(),
                ));
                break;
            }
            Ok(_) => {
                if let Err(error) = connection.process_new_packets() {
                    failure = Some((
                        TlsNotReadKind::Undecodable,
                        format!("the handshake bytes could not be processed ({error})"),
                    ));
                    break;
                }
            }
            Err(error) => {
                failure = Some((
                    TlsNotReadKind::Unreachable,
                    format!("the connection dropped during the handshake ({error})"),
                ));
                break;
            }
        }
    }
    let captured = certificate.lock().ok().and_then(|slot| slot.clone());
    match captured {
        Some(der) => classified(identity_from_certificate_der(&der)),
        None => match failure {
            Some((kind, reason)) => TlsIdentityRead::NotRead { kind, reason },
            None => TlsIdentityRead::NotRead {
                kind: TlsNotReadKind::NoAnswer,
                reason: "no certificate presented".to_string(),
            },
        },
    }
}

#[cfg(test)]
mod tests {
    use super::{
        classified, identity_from_certificate_der, read_tls_identity, TlsIdentity,
        TlsIdentityRead, TlsNotReadKind,
    };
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

    /// 51.40 for the certificate read: a refused port is recorded as unreachable, not as a device that
    /// answered and named nothing. This is the mapping the old test stepped over - it asserted
    /// `is_err()` on the inner function and nothing asserted what the caller then wrote down, which is
    /// how a refused port came to be stored as NO_IDENTITY.
    #[test]
    fn a_closed_port_is_unreachable_and_says_why() {
        // Port 1 on loopback: nothing listens, so the connect is refused.
        let read = read_tls_identity("127.0.0.1", 1, Duration::from_millis(200));
        assert_eq!(
            read.not_read_kind(),
            Some(TlsNotReadKind::Unreachable),
            "a closed port is not a device that named nothing: {read:?}"
        );
        match &read {
            TlsIdentityRead::NotRead { reason, .. } => {
                assert!(reason.contains("connect failed"), "the reason says why: {reason}")
            }
            other => panic!("a closed port is a not-read: {other:?}"),
        }
        assert_eq!(read.identity(), TlsIdentity::default());
    }

    /// The other half of the same distinction: a certificate that walks cleanly and names nothing is
    /// `NamedNothing`, never `NotRead`. If both tests passed for one state, the record would be saying
    /// one thing for two different events again.
    #[test]
    fn an_identity_that_names_nothing_is_named_nothing_not_a_failure() {
        assert_eq!(classified(TlsIdentity::default()), TlsIdentityRead::NamedNothing);
        assert_eq!(
            classified(TlsIdentity {
                common_name: "  ".to_string(),
                organization: " ".to_string(),
            }),
            TlsIdentityRead::NamedNothing,
            "whitespace is not a name"
        );
        assert_eq!(
            classified(TlsIdentity {
                common_name: "HP LaserJet M404dn".to_string(),
                organization: String::new(),
            }),
            TlsIdentityRead::Read {
                common_name: "HP LaserJet M404dn".to_string(),
                organization: String::new(),
            }
        );
        assert_eq!(TlsIdentityRead::NamedNothing.not_read_kind(), None);
    }

    /// A host that is not there is its own kind: a wrong address is not a refused connection, and the
    /// person reading the record does something different about each.
    #[test]
    fn a_host_that_is_not_there_is_no_host() {
        let read = read_tls_identity("   ", 443, Duration::from_millis(200));
        assert_eq!(read.not_read_kind(), Some(TlsNotReadKind::NoHost), "{read:?}");
        assert_eq!(
            read_tls_identity("no-such-host.invalid", 443, Duration::from_millis(200)).not_read_kind(),
            Some(TlsNotReadKind::NoHost)
        );
    }

    /// §51.40 wire contract, the TLS half: the boundary lane parses these literals, so a rename has to
    /// fail here first. Same three states and same four kinds as the PJL identity read.
    #[test]
    fn the_identity_read_states_serialize_to_the_literals_the_app_parses() {
        let read = TlsIdentityRead::Read {
            common_name: "EPSON ET-2750 Series".to_string(),
            organization: "Seiko Epson".to_string(),
        };
        assert_eq!(
            serde_json::to_value(&read).expect("serialize"),
            serde_json::json!({
                "state": "read",
                "commonName": "EPSON ET-2750 Series",
                "organization": "Seiko Epson"
            })
        );
        assert_eq!(
            serde_json::to_value(TlsIdentityRead::NamedNothing).expect("serialize"),
            serde_json::json!({"state": "namedNothing"})
        );
        for (kind, literal) in [
            (TlsNotReadKind::NoAnswer, "noAnswer"),
            (TlsNotReadKind::Undecodable, "undecodable"),
            (TlsNotReadKind::Unreachable, "unreachable"),
            (TlsNotReadKind::NoHost, "noHost"),
        ] {
            let value = serde_json::to_value(TlsIdentityRead::NotRead {
                kind,
                reason: "prose".to_string(),
            })
            .expect("serialize");
            assert_eq!(value["state"], serde_json::json!("notRead"));
            assert_eq!(value["kind"], serde_json::json!(literal));
            assert_eq!(value["reason"], serde_json::json!("prose"));
        }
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

        let read = read_tls_identity("127.0.0.1", port, Duration::from_secs(3));
        let _ = server.join();
        assert_eq!(read.not_read_kind(), None, "a real handshake is not a not-read: {read:?}");
        let identity = read.identity();
        assert_eq!(identity.common_name, "EPSON ET-2750 Series");
        assert_eq!(identity.organization, "Seiko Epson");
        assert!(identity.is_usable());
        let _ = std::fs::remove_dir_all(&dir);
    }
}
