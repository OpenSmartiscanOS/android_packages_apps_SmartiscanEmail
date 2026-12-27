use super::MAX_MESSAGE;
const MAX_PARTS: usize = 100;
const MAX_BODY: usize = 2 << 20;
const MAX_FILE: usize = 12 << 20;
const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
fn b64(input: &[u8]) -> Option<Vec<u8>> {
    let mut out = Vec::with_capacity(input.len() / 4 * 3);
    let (mut bits, mut value, mut pad) = (0, 0u32, 0);
    for &b in input {
        if b.is_ascii_whitespace() {
            continue;
        }
        if b == b'=' {
            pad += 1;
            if pad > 2 {
                return None;
            }
            continue;
        }
        if pad > 0 {
            return None;
        }
        let n = match b {
            b'A'..=b'Z' => b - b'A',
            b'a'..=b'z' => b - b'a' + 26,
            b'0'..=b'9' => b - b'0' + 52,
            b'+' => 62,
            b'/' => 63,
            _ => return None,
        };
        value = (value << 6) | u32::from(n);
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push((value >> bits) as u8);
        }
    }
    (bits != 6 && (pad == 0 || bits == pad * 2)).then_some(out)
}
pub fn encode(input: &[u8]) -> Vec<u8> {
    let mut out = Vec::new();
    for chunk in input.chunks(3) {
        let v = u32::from_be_bytes([
            0,
            chunk[0],
            *chunk.get(1).unwrap_or(&0),
            *chunk.get(2).unwrap_or(&0),
        ]);
        for i in 0..4 {
            out.push(if i > chunk.len() {
                b'='
            } else {
                TABLE[((v >> (18 - 6 * i)) & 63) as usize]
            });
        }
    }
    out
}
fn quoted(input: &[u8], word: bool) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    let mut iter = input.iter().copied();
    while let Some(b) = iter.next() {
        match b {
            b'=' => {
                let a = iter.next()?;
                if a == 10 {
                    continue;
                }
                let c = iter.next()?;
                if (a, c) == (13, 10) {
                    continue;
                }
                out.push(((a as char).to_digit(16)? * 16 + (c as char).to_digit(16)?) as u8);
            }
            b'_' if word => out.push(32),
            _ => out.push(b),
        }
    }
    Some(out)
}
fn words(mut s: &str) -> String {
    let mut out = String::new();
    let mut prev = false;
    while let Some(n) = s.find("=?") {
        let before = &s[..n];
        s = &s[n + 2..];
        let decoded = (|| {
            let (cs, rest) = s.split_once('?')?;
            let (encoding, body) = rest.split_once('?')?;
            let (raw, tail) = body.split_once("?=")?;
            let data = match encoding.to_ascii_lowercase().as_str() {
                "b" => b64(raw.as_bytes())?,
                "q" => quoted(raw.as_bytes(), true)?,
                _ => return None,
            };
            let t = if cs.eq_ignore_ascii_case("iso-8859-1") {
                data.into_iter().map(char::from).collect()
            } else {
                String::from_utf8(data).ok()?
            };
            Some((t, tail))
        })();
        if let Some((t, tail)) = decoded {
            if !prev || !before.trim().is_empty() {
                out.push_str(before);
            }
            out.push_str(&t);
            s = tail;
            prev = true;
        } else {
            out.push_str(before);
            out.push_str("=?");
            prev = false;
        }
    }
    out.push_str(s);
    out.replace(['\r', '\n', '\0'], " ")
}
fn param<'a>(s: &'a str, key: &str) -> Option<&'a str> {
    s.split(';').skip(1).find_map(|p| {
        let (k, v) = p.split_once('=')?;
        k.trim()
            .eq_ignore_ascii_case(key)
            .then(|| v.trim().trim_matches('"'))
    })
}
fn field(out: &mut Vec<u8>, b: &[u8]) {
    out.extend_from_slice(&(b.len() as u32).to_be_bytes());
    out.extend_from_slice(b);
}
#[derive(Default)]
struct State {
    out: Vec<u8>,
    parts: usize,
    body: usize,
}
impl State {
    fn parse(&mut self, bytes: &[u8], depth: usize) -> Option<()> {
        self.parts += 1;
        if depth > 10 || self.parts > MAX_PARTS {
            return None;
        }
        let mut headers: Vec<(String, String)> = Vec::new();
        let mut offset = 0;
        for line in bytes.split_inclusive(|&b| b == 10) {
            offset += line.len();
            if offset > 65536 || headers.len() > 512 {
                return None;
            }
            let text = String::from_utf8_lossy(line);
            let text = text.trim_end_matches(['\r', '\n']);
            if text.is_empty() {
                break;
            }
            if text.starts_with([' ', '\t']) {
                let last = &mut headers.last_mut()?.1;
                last.push(' ');
                last.push_str(text.trim());
            } else {
                let (k, v) = text.split_once(':')?;
                headers.push((k.to_ascii_lowercase(), v.trim().to_owned()));
            }
        }
        let get = |key: &str| {
            headers
                .iter()
                .find(|(k, _)| k == key)
                .map(|(_, v)| v.as_str())
                .unwrap_or("")
        };
        if depth == 0 {
            if headers.is_empty() {
                return None;
            }
            for name in [
                "from",
                "to",
                "cc",
                "subject",
                "date",
                "message-id",
                "reply-to",
                "in-reply-to",
            ] {
                field(&mut self.out, words(get(name)).as_bytes());
            }
        }
        let ct = get("content-type");
        let disp = get("content-disposition");
        let raw = &bytes[offset..];
        let kind = if ct.is_empty() {
            "text/plain".to_string()
        } else {
            ct.split(';').next()?.trim().to_ascii_lowercase()
        };
        if kind.starts_with("multipart/") {
            let tag = param(ct, "boundary")?;
            if tag.is_empty() || tag.len() > 200 {
                return None;
            }
            let marker = format!("--{}", tag);
            let mut start = None;
            let mut pos = 0;
            for line in raw.split_inclusive(|&b| b == 10) {
                if let Some(tail) = line.strip_prefix(marker.as_bytes()) {
                    let end = tail.starts_with(b"--");
                    let tail = if end { &tail[2..] } else { tail };
                    if tail.iter().all(u8::is_ascii_whitespace) {
                        if let Some(i) = start {
                            let part = &raw[i..pos];
                            let part = part
                                .strip_suffix(b"\r\n")
                                .or_else(|| part.strip_suffix(b"\n"))
                                .unwrap_or(part);
                            self.parse(part, depth + 1)?;
                        }
                        if end {
                            return start.map(|_| ());
                        }
                        start = Some(pos + line.len());
                    }
                }
                pos += line.len();
            }
            return None;
        }
        let data = match get("content-transfer-encoding")
            .to_ascii_lowercase()
            .as_str()
        {
            "base64" => b64(raw)?,
            "quoted-printable" => quoted(raw, false)?,
            "" | "7bit" | "8bit" | "binary" => raw.to_vec(),
            _ => return None,
        };
        let name = param(disp, "filename").or_else(|| param(ct, "name"));
        let is_body = matches!(kind.as_str(), "text/plain" | "text/html")
            && name.is_none()
            && !disp.to_ascii_lowercase().starts_with("attachment");
        if is_body {
            self.body += data.len();
            if self.body > MAX_BODY {
                return None;
            }
        } else if data.len() > MAX_FILE {
            return None;
        }
        let label = if is_body {
            String::new()
        } else {
            words(name.filter(|s| !s.is_empty()).unwrap_or("attachment"))
        };
        for value in [
            kind.as_bytes(),
            label.as_bytes(),
            param(ct, "charset").unwrap_or("UTF-8").as_bytes(),
            &data,
        ] {
            field(&mut self.out, value);
        }
        Some(())
    }
}
pub fn decode(data: &[u8]) -> Option<Vec<u8>> {
    if data.len() > MAX_MESSAGE {
        return None;
    }
    let mut state = State::default();
    state.parse(data, 0)?;
    Some(state.out)
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn encodings() {
        for n in 0..=255 {
            let bytes = (0..n).collect::<Vec<u8>>();
            assert_eq!(b64(&encode(&bytes)), Some(bytes));
        }
        assert!(b64(b"Z=A=").is_none());
        assert_eq!(words("=?UTF-8?B?5Lit?= =?UTF-8?Q?=E6=96=87?="), "中文");
        assert_eq!(quoted(b"a=3D=\r\nb", false).unwrap(), b"a=b");
    }
    #[test]
    fn nested() {
        let b=decode(b"Subject: a\r\n b\r\nContent-Type: multipart/mixed; boundary=abc\r\n\r\n--abc\r\nContent-Type: text/html\r\n\r\nhello\r\n--abc\r\nContent-Disposition: attachment; filename=x\r\nContent-Transfer-Encoding: BASE64\r\n\r\nAQID\r\n--abc--\r\n").unwrap();
        assert!(b.ends_with(&[1, 2, 3]));
        assert!(b.windows(3).any(|s| s == b"a b"));
    }
    #[test]
    fn limits() {
        assert!(decode(b"bad").is_none());
        assert!(decode(b"Content-Type: multipart/mixed; boundary=x\n\n--x\n").is_none());
        assert!(decode(&[b'X'; 65537]).is_none());
        assert!(State::default().parse(b"", 11).is_none());
        assert!(decode(format!("From: a\n\n{}", "x".repeat(MAX_BODY + 1)).as_bytes()).is_none());
    }
}
