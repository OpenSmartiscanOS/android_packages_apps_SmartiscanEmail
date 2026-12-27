//! Bounded wire parser shared by the local EML viewer and mailbox sync.
mod mime;
const MAX_MESSAGE: usize = 24 << 20;
fn literal(line: &[u8]) -> Option<usize> {
    let end = line.strip_suffix(b"}")?;
    let n = end.iter().rposition(|&b| b == b'{')?;
    let digits = end.get(n + 1..)?;
    if digits.is_empty() || digits.len() > 9 || !digits.iter().all(u8::is_ascii_digit) {
        return None;
    }
    std::str::from_utf8(digits)
        .ok()?
        .parse()
        .ok()
        .filter(|n| *n <= MAX_MESSAGE)
}
#[cfg(target_os = "android")]
mod bridge {
    use jni::{
        objects::{JByteArray, JObject},
        JNIEnv,
    };
    #[no_mangle]
    pub extern "system" fn Java_org_smartiscan_email_Wire_literal(
        env: JNIEnv,
        _: JObject,
        data: JByteArray,
    ) -> i32 {
        env.convert_byte_array(&data)
            .ok()
            .and_then(|b| super::literal(&b))
            .map_or(-1, |n| n as i32)
    }
}
#[test]
fn sizes() {
    assert_eq!(literal(b"* 1 FETCH (BODY[] {31}"), Some(31));
    assert_eq!(literal(b"{9999999999}"), None);
    assert_eq!(literal(b"{-1}"), None);
}
#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_org_smartiscan_email_Wire_transform(
    env: jni::JNIEnv,
    _: jni::objects::JObject,
    b: jni::objects::JByteArray,
    encode: jni::sys::jboolean,
) -> jni::sys::jbyteArray {
    env.get_array_length(&b)
        .ok()
        .filter(|&len| len as usize <= MAX_MESSAGE)
        .and_then(|_| env.convert_byte_array(&b).ok())
        .and_then(|v| {
            if encode != 0 {
                Some(mime::encode(&v))
            } else {
                mime::decode(&v)
            }
        })
        .and_then(|v| env.byte_array_from_slice(&v).ok())
        .map_or(std::ptr::null_mut(), |a| a.into_raw())
}
