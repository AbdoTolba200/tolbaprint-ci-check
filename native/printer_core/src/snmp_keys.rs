//! SNMP v3 key derivation and message authentication, RFC 3414 A.2 and 7.3.
//!
//! This is the dependency patch's whole job: prove that md-5, sha1 and hmac from RustCrypto compile
//! and link in this crate and produce the RFC's own known-answer vectors. Nothing calls these yet;
//! the Kotlin still derives keys through JCE, and the SNMP port is the patch that switches over.
//!
//! The three primitives are RustCrypto only - no OpenSSL bindings, no C - so the Android cross-build
//! sees nothing it cannot compile.

use hmac::{Hmac, Mac};
use md5::{Digest, Md5};
use sha1::Sha1;

/// The auth protocols the app supports. authPriv (DES/AES) is not implemented and is not here.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AuthProtocol {
    None,
    Md5,
    Sha1,
}

/// RFC 3414 A.2: the passphrase is hashed as a 1 MB stream of itself repeated.
pub fn password_key(passphrase: &str, auth: AuthProtocol) -> Vec<u8> {
    let bytes = passphrase.as_bytes();
    if bytes.is_empty() {
        return Vec::new();
    }
    let stream = repeated_stream(bytes, 1_048_576);
    match auth {
        AuthProtocol::None => Vec::new(),
        AuthProtocol::Md5 => Md5::digest(&stream).to_vec(),
        AuthProtocol::Sha1 => Sha1::digest(&stream).to_vec(),
    }
}

/// RFC 3414 A.2: Kul = H(Ku || engineID || Ku).
pub fn localized_key(passphrase: &str, engine_id: &[u8], auth: AuthProtocol) -> Vec<u8> {
    let ku = password_key(passphrase, auth);
    if ku.is_empty() {
        return Vec::new();
    }
    let mut joined = Vec::with_capacity(ku.len() * 2 + engine_id.len());
    joined.extend_from_slice(&ku);
    joined.extend_from_slice(engine_id);
    joined.extend_from_slice(&ku);
    match auth {
        AuthProtocol::None => Vec::new(),
        AuthProtocol::Md5 => Md5::digest(&joined).to_vec(),
        AuthProtocol::Sha1 => Sha1::digest(&joined).to_vec(),
    }
}

/// RFC 3414 7.3: HMAC over the message, truncated to 12 bytes.
pub fn auth_parameter(auth: AuthProtocol, localized_key: &[u8], message: &[u8]) -> Vec<u8> {
    let mut truncated = match auth {
        AuthProtocol::None => return Vec::new(),
        AuthProtocol::Md5 => {
            let mut mac = Hmac::<Md5>::new_from_slice(localized_key).expect("HMAC takes any key length");
            mac.update(message);
            mac.finalize().into_bytes().to_vec()
        }
        AuthProtocol::Sha1 => {
            let mut mac = Hmac::<Sha1>::new_from_slice(localized_key).expect("HMAC takes any key length");
            mac.update(message);
            mac.finalize().into_bytes().to_vec()
        }
    };
    truncated.truncate(12);
    truncated
}

fn repeated_stream(bytes: &[u8], length: usize) -> Vec<u8> {
    let mut out = Vec::with_capacity(length);
    while out.len() < length {
        let take = (length - out.len()).min(bytes.len());
        out.extend_from_slice(&bytes[..take]);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::{auth_parameter, localized_key, password_key, AuthProtocol};

    fn hex(bytes: &[u8]) -> String {
        bytes.iter().map(|byte| format!("{byte:02x}")).collect()
    }

    /// The engine id RFC 3414 A.3.1 uses: eleven zero bytes and 0x02.
    fn rfc_engine_id() -> Vec<u8> {
        vec![0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2]
    }

    /// RFC 3414 A.3.1/A.3.2, the document's own values. Catches a wrong hash, a wrong stream length
    /// or a key-localisation order that is not Ku || engineID || Ku.
    #[test]
    fn the_rfc_3414_known_answer_vectors_match() {
        assert_eq!(
            hex(&password_key("maplesyrup", AuthProtocol::Md5)),
            "9faf3283884e92834ebc9847d8edd963"
        );
        assert_eq!(
            hex(&localized_key("maplesyrup", &rfc_engine_id(), AuthProtocol::Md5)),
            "526f5eed9fcce26f8964c2930787d82b"
        );
        assert_eq!(
            hex(&localized_key("maplesyrup", &rfc_engine_id(), AuthProtocol::Sha1)),
            "6695febc9288e36282235fc7151f128497b38f3f"
        );
    }

    /// A passphrase whose UTF-8 encoding is longer than one byte per character, and one shorter than
    /// the 8-character bar. Expected values come from an independent implementation (Python
    /// hashlib), not from this code, so they catch a byte-level mistake the RFC vectors would miss -
    /// a repeated stream that counts characters instead of bytes, for instance.
    #[test]
    fn a_non_ascii_and_a_short_passphrase_derive_the_same_keys_any_other_implementation_would() {
        let arabic = "\u{643}\u{644}\u{645}\u{629}\u{633}\u{631}12345678";
        assert_eq!(
            hex(&password_key(arabic, AuthProtocol::Md5)),
            "a5d041d26e8f81df53ea35c3d4348eda"
        );
        assert_eq!(
            hex(&localized_key(arabic, &rfc_engine_id(), AuthProtocol::Sha1)),
            "fbe8b1444579491498f15d600cd8af889728c1e0"
        );
        assert_eq!(
            hex(&password_key("short", AuthProtocol::Md5)),
            "6b1a3c6f0f175cd1c9795ad0682f28e9"
        );
        assert_eq!(
            hex(&localized_key("short", &rfc_engine_id(), AuthProtocol::Sha1)),
            "5a7779c45fbe4f7ead52a1c2cbed365b96bd2a10"
        );
    }

    /// RFC 3414 7.3: HMAC over the message, cut to twelve bytes. Catches a wrong digest, a wrong key
    /// and a truncation that is not twelve bytes - the last of which is silent on a printer.
    #[test]
    fn the_auth_parameter_is_the_hmac_cut_to_twelve_bytes() {
        let message: Vec<u8> = (0..20).collect();
        let md5_key = localized_key("maplesyrup", &rfc_engine_id(), AuthProtocol::Md5);
        let sha1_key = localized_key("maplesyrup", &rfc_engine_id(), AuthProtocol::Sha1);
        let md5_parameter = auth_parameter(AuthProtocol::Md5, &md5_key, &message);
        let sha1_parameter = auth_parameter(AuthProtocol::Sha1, &sha1_key, &message);
        assert_eq!(hex(&md5_parameter), "6fbbb20ab42b7a9d28c19eec");
        assert_eq!(hex(&sha1_parameter), "e914ab23086bd123b6c5d4dd");
        assert_eq!(md5_parameter.len(), 12);
        assert_eq!(sha1_parameter.len(), 12);
    }

    /// No auth means no key and no parameter, never a zeroed digest that a device would reject.
    #[test]
    fn no_auth_produces_no_key_and_no_parameter() {
        assert!(password_key("maplesyrup", AuthProtocol::None).is_empty());
        assert!(localized_key("maplesyrup", &rfc_engine_id(), AuthProtocol::None).is_empty());
        assert!(auth_parameter(AuthProtocol::None, &[1, 2, 3], &[4, 5, 6]).is_empty());
        assert!(password_key("", AuthProtocol::Md5).is_empty());
    }
}
