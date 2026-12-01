//! Spec 44: label (ZPL) and receipt (ESC/POS) byte builders.
//!
//! Pure functions that return the exact bytes to send over the existing RAW (port 9100)
//! path. Nothing here opens a socket. Honest limits: ESC/POS text is ASCII only
//! (anything else becomes '?'; Arabic needs raster output, not done here), and none of
//! this has been run on a real Zebra or receipt printer.
#![allow(dead_code)]

#[derive(Debug, Clone, PartialEq)]
pub enum ZplElement {
    Text { x: u32, y: u32, height: u32, text: String },
    Code128 { x: u32, y: u32, height: u32, data: String },
    Qr { x: u32, y: u32, magnification: u8, data: String },
}

#[derive(Debug, Clone, PartialEq)]
pub struct ZplLabel {
    pub width_dots: u32,
    pub height_dots: u32,
    pub copies: u32,
    pub elements: Vec<ZplElement>,
}

const ZPL_MAX_DOTS: u32 = 20_000;
const ZPL_MAX_COPIES: u32 = 999;

/// Escapes field data for use after `^FH_`: every byte outside printable ASCII, and the
/// ZPL control characters `^ ~ _`, becomes `_XX` (hex of the UTF-8 byte). Keeps user
/// text from injecting commands.
pub fn zpl_escape(text: &str) -> String {
    let mut out = String::new();
    for b in text.replace(['\r', '\n'], " ").bytes() {
        if (0x20..=0x7E).contains(&b) && !matches!(b, b'^' | b'~' | b'_') {
            out.push(b as char);
        } else {
            out.push_str(&format!("_{:02X}", b));
        }
    }
    out
}

pub fn build_zpl(label: &ZplLabel) -> Result<String, String> {
    if label.width_dots == 0 || label.height_dots == 0 || label.width_dots > ZPL_MAX_DOTS || label.height_dots > ZPL_MAX_DOTS {
        return Err("label size out of range".to_string());
    }
    if label.copies == 0 || label.copies > ZPL_MAX_COPIES {
        return Err("copies must be 1..=999".to_string());
    }
    let mut z = String::from("^XA\n^CI28\n");
    z.push_str(&format!("^PW{}\n^LL{}\n", label.width_dots, label.height_dots));
    for e in &label.elements {
        match e {
            ZplElement::Text { x, y, height, text } => {
                if *height == 0 || *height > 2000 {
                    return Err("text height out of range".to_string());
                }
                z.push_str(&format!("^FO{},{}^A0N,{},{}^FH_^FD{}^FS\n", x, y, height, height, zpl_escape(text)));
            }
            ZplElement::Code128 { x, y, height, data } => {
                if data.is_empty() || !data.is_ascii() {
                    return Err("code128 data must be non-empty ASCII".to_string());
                }
                if *height == 0 || *height > 2000 {
                    return Err("barcode height out of range".to_string());
                }
                z.push_str(&format!("^FO{},{}^BCN,{},Y,N,N^FH_^FD{}^FS\n", x, y, height, zpl_escape(data)));
            }
            ZplElement::Qr { x, y, magnification, data } => {
                if data.is_empty() || !(1..=10).contains(magnification) {
                    return Err("qr needs data and magnification 1..=10".to_string());
                }
                // ^FDQA, = error correction Q, automatic mask.
                z.push_str(&format!("^FO{},{}^BQN,2,{}^FH_^FDQA,{}^FS\n", x, y, magnification, zpl_escape(data)));
            }
        }
    }
    z.push_str(&format!("^PQ{}\n^XZ\n", label.copies));
    Ok(z)
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Align {
    Left,
    Center,
    Right,
}

/// ESC/POS receipt builder. Methods append bytes; `finish` returns them.
#[derive(Debug, Clone, Default)]
pub struct EscPosBuilder {
    buf: Vec<u8>,
}

impl EscPosBuilder {
    pub fn new() -> Self {
        let mut b = EscPosBuilder { buf: Vec::new() };
        b.buf.extend_from_slice(&[0x1B, 0x40]); // ESC @ initialize
        b
    }

    pub fn align(&mut self, a: Align) -> &mut Self {
        let n = match a {
            Align::Left => 0,
            Align::Center => 1,
            Align::Right => 2,
        };
        self.buf.extend_from_slice(&[0x1B, 0x61, n]);
        self
    }

    pub fn bold(&mut self, on: bool) -> &mut Self {
        self.buf.extend_from_slice(&[0x1B, 0x45, on as u8]);
        self
    }

    /// ASCII text. Non-ASCII characters are replaced by '?', control characters dropped
    /// (a stray ESC in user text must not become a printer command). `\n` is kept.
    pub fn text(&mut self, s: &str) -> &mut Self {
        for c in s.chars() {
            if c == '\n' {
                self.buf.push(0x0A);
            } else if c.is_ascii() && !c.is_control() {
                self.buf.push(c as u8);
            } else if !c.is_ascii() {
                self.buf.push(b'?');
            }
        }
        self
    }

    pub fn line(&mut self, s: &str) -> &mut Self {
        self.text(s);
        self.buf.push(0x0A);
        self
    }

    pub fn feed(&mut self, lines: u8) -> &mut Self {
        self.buf.extend_from_slice(&[0x1B, 0x64, lines]);
        self
    }

    /// GS V B 0: feed to cut position and partial cut.
    pub fn cut(&mut self) -> &mut Self {
        self.buf.extend_from_slice(&[0x1D, 0x56, 0x42, 0x00]);
        self
    }

    /// QR code (GS ( k function 165-181). Size 1..=16 dots/module. Data up to 7089 bytes.
    pub fn qr(&mut self, data: &str, module_size: u8) -> Result<&mut Self, String> {
        let bytes = data.as_bytes();
        if bytes.is_empty() || bytes.len() > 7089 {
            return Err("qr data must be 1..=7089 bytes".to_string());
        }
        if !(1..=16).contains(&module_size) {
            return Err("qr module size must be 1..=16".to_string());
        }
        self.buf.extend_from_slice(&[0x1D, 0x28, 0x6B, 0x04, 0x00, 0x31, 0x41, 0x32, 0x00]); // model 2
        self.buf.extend_from_slice(&[0x1D, 0x28, 0x6B, 0x03, 0x00, 0x31, 0x43, module_size]);
        self.buf.extend_from_slice(&[0x1D, 0x28, 0x6B, 0x03, 0x00, 0x31, 0x45, 0x31]); // EC level M
        let len = bytes.len() + 3;
        self.buf.extend_from_slice(&[0x1D, 0x28, 0x6B, (len & 0xFF) as u8, (len >> 8) as u8, 0x31, 0x50, 0x30]);
        self.buf.extend_from_slice(bytes);
        self.buf.extend_from_slice(&[0x1D, 0x28, 0x6B, 0x03, 0x00, 0x31, 0x51, 0x30]); // print
        Ok(self)
    }

    pub fn finish(&self) -> Vec<u8> {
        self.buf.clone()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn label(elements: Vec<ZplElement>) -> ZplLabel {
        ZplLabel { width_dots: 812, height_dots: 406, copies: 2, elements }
    }

    #[test]
    fn zpl_basic_text_label_exact() {
        let z = build_zpl(&label(vec![ZplElement::Text { x: 10, y: 20, height: 30, text: "Hello".into() }])).unwrap();
        assert_eq!(z, "^XA\n^CI28\n^PW812\n^LL406\n^FO10,20^A0N,30,30^FH_^FDHello^FS\n^PQ2\n^XZ\n");
    }

    #[test]
    fn zpl_escapes_control_characters_so_text_cannot_inject_commands() {
        assert_eq!(zpl_escape("a^XZ~b_c"), "a_5EXZ_7Eb_5Fc");
        assert!(!zpl_escape("x^FS").contains('^'));
        assert_eq!(zpl_escape("l1\nl2"), "l1 l2");
    }

    #[test]
    fn zpl_non_ascii_becomes_utf8_hex_bytes() {
        assert_eq!(zpl_escape("é"), "_C3_A9");
        assert_eq!(zpl_escape("م"), "_D9_85");
    }

    #[test]
    fn zpl_barcode_and_qr() {
        let z = build_zpl(&label(vec![
            ZplElement::Code128 { x: 0, y: 0, height: 80, data: "ABC123".into() },
            ZplElement::Qr { x: 5, y: 100, magnification: 6, data: "https://x.test".into() },
        ])).unwrap();
        assert!(z.contains("^FO0,0^BCN,80,Y,N,N^FH_^FDABC123^FS"));
        assert!(z.contains("^FO5,100^BQN,2,6^FH_^FDQA,https://x.test^FS"));
    }

    #[test]
    fn zpl_rejects_bad_input() {
        let mut l = label(vec![]);
        l.copies = 0;
        assert!(build_zpl(&l).is_err());
        l.copies = 1000;
        assert!(build_zpl(&l).is_err());
        l.copies = 1;
        l.width_dots = 0;
        assert!(build_zpl(&l).is_err());
        let bad_qr = label(vec![ZplElement::Qr { x: 0, y: 0, magnification: 11, data: "x".into() }]);
        assert!(build_zpl(&bad_qr).is_err());
        let bad_bc = label(vec![ZplElement::Code128 { x: 0, y: 0, height: 10, data: "é".into() }]);
        assert!(build_zpl(&bad_bc).is_err());
    }

    #[test]
    fn escpos_init_align_bold_feed_cut_exact_bytes() {
        let mut b = EscPosBuilder::new();
        b.align(Align::Center).bold(true).line("TOTAL").bold(false).feed(3).cut();
        assert_eq!(
            b.finish(),
            vec![0x1B, 0x40, 0x1B, 0x61, 1, 0x1B, 0x45, 1, b'T', b'O', b'T', b'A', b'L', 0x0A, 0x1B, 0x45, 0, 0x1B, 0x64, 3, 0x1D, 0x56, 0x42, 0x00]
        );
    }

    #[test]
    fn escpos_text_cannot_inject_commands_or_fake_unicode() {
        let mut b = EscPosBuilder::new();
        b.text("a\u{1B}@b\u{1D}Vc é\nz");
        let out = b.finish();
        assert_eq!(&out[2..], b"a@bVc ?\nz");
        assert!(!out[2..].contains(&0x1B) && !out[2..].contains(&0x1D));
    }

    #[test]
    fn escpos_qr_exact_framing_and_length_bytes() {
        let mut b = EscPosBuilder::new();
        b.qr("AB", 4).unwrap();
        let out = b.finish();
        let store = [0x1D, 0x28, 0x6B, 5, 0, 0x31, 0x50, 0x30, b'A', b'B'];
        assert!(out.windows(store.len()).any(|w| w == store));
        assert!(out.ends_with(&[0x1D, 0x28, 0x6B, 0x03, 0x00, 0x31, 0x51, 0x30]));
        assert!(out.windows(8).any(|w| w == [0x1D, 0x28, 0x6B, 0x03, 0x00, 0x31, 0x43, 4]));
    }

    #[test]
    fn escpos_qr_limits() {
        let mut b = EscPosBuilder::new();
        assert!(b.qr("", 4).is_err());
        assert!(b.qr("x", 0).is_err());
        assert!(b.qr("x", 17).is_err());
        assert!(b.qr(&"x".repeat(7090), 4).is_err());
        assert!(b.qr(&"x".repeat(300), 4).is_ok());
        let out = b.finish();
        // 303 = 0x012F -> pL=0x2F pH=0x01
        assert!(out.windows(8).any(|w| w == [0x1D, 0x28, 0x6B, 0x2F, 0x01, 0x31, 0x50, 0x30]));
    }
}
