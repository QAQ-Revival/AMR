//! UnityFS stores incompressible blocks verbatim. Keep the same greedy
//! matches, skip distances and final literals as the portable Kotlin writer.
use jni_sys::{jbyteArray, jint, jobject, JNIEnv};
use std::ptr::null_mut;
use std::sync::Mutex;

const MAX_BLOCK: usize = 128 * 1024;

// Keep a single workspace between calls, not one per thread of the IO pool.
// A concurrent writer gets its own temporary buffers. Never hold a lock over JNI.
static SPARE: Mutex<Option<Encoder>> = Mutex::new(None);

struct Encoder {
    source: Vec<u8>,
    table: Vec<u32>,
    output: Vec<u8>,
}

impl Encoder {
    fn new() -> Self {
        Self {
            source: vec![0; MAX_BLOCK],
            table: vec![0; 1 << 16],
            output: Vec::with_capacity(MAX_BLOCK + MAX_BLOCK / 255 + 16),
        }
    }
}

fn word(bytes: &[u8], at: usize) -> u32 {
    u32::from_le_bytes(bytes[at..at + 4].try_into().unwrap())
}

fn hash(value: u32) -> usize {
    (value.wrapping_mul(0x9e37_79b1) >> 16) as usize
}

fn extra(out: &mut Vec<u8>, size: usize) {
    if size >= 15 {
        let rest = size - 15;
        out.resize(out.len() + rest / 255, 255);
        out.push((rest % 255) as u8);
    }
}

fn literals(out: &mut Vec<u8>, bytes: &[u8], match_code: usize) {
    out.push(((bytes.len().min(15) << 4) | match_code.min(15)) as u8);
    extra(out, bytes.len());
    out.extend_from_slice(bytes);
}

fn encode(src: &[u8], table: &mut [u32], out: &mut Vec<u8>) {
    out.clear();
    table.fill(u32::MAX);
    let limit = src.len().saturating_sub(12);
    let (mut ip, mut anchor, mut misses) = (0, 0, 0);
    while ip < limit {
        let key = word(src, ip);
        let prev = std::mem::replace(&mut table[hash(key)], ip as u32) as usize;
        if prev >= ip || ip - prev > 65535 || word(src, prev) != key {
            ip += 1 + (misses >> 6);
            misses += 1;
            continue;
        }
        misses = 0;
        let distance = ip - prev;
        let mut start = ip;
        while start > anchor && start > distance && src[start - 1] == src[start - distance - 1] {
            start -= 1;
        }
        ip += 4;
        while ip + 8 <= src.len() - 5 && src[ip..ip + 8] == src[ip - distance..ip - distance + 8] {
            ip += 8;
        }
        while ip < src.len() - 5 && src[ip] == src[ip - distance] {
            ip += 1;
        }
        let code = ip - start - 4;
        literals(out, &src[anchor..start], code);
        out.extend_from_slice(&(distance as u16).to_le_bytes());
        extra(out, code);
        anchor = ip;
        if ip - 2 < limit {
            table[hash(word(src, ip - 2))] = (ip - 2) as u32;
        }
    }
    literals(out, &src[anchor..], 0);
}

/// # Safety
/// The caller supplies a Java byte array and a live JNI environment. Copy
/// only one block from a potentially very large node and return only the
/// compressed bytes. No heap pinning or full-node array conversions.
#[no_mangle]
pub unsafe extern "system" fn Java_org_qaqrevival_amr_unity_NativeKernels_compressBlock(
    env: *mut JNIEnv,
    _: jobject,
    src: jbyteArray,
    offset: jint,
    length: jint,
) -> jbyteArray {
    let j = &**env;
    if src.is_null()
        || offset < 0
        || !(65536..=MAX_BLOCK as jint).contains(&length)
        || offset > j.GetArrayLength.unwrap()(env, src) - length
    {
        return null_mut();
    }
    let mut work = SPARE.lock().unwrap().take().unwrap_or_else(Encoder::new);
    let n = length as usize;
    j.GetByteArrayRegion.unwrap()(env, src, offset, length, work.source.as_mut_ptr().cast());
    if j.ExceptionCheck.unwrap()(env) != 0 {
        return null_mut();
    }
    encode(&work.source[..n], &mut work.table, &mut work.output);
    let mut result = null_mut();
    if work.output.len() < n {
        let size = work.output.len() as jint;
        result = j.NewByteArray.unwrap()(env, size);
        if !result.is_null() {
            j.SetByteArrayRegion.unwrap()(env, result, 0, size, work.output.as_ptr().cast());
        }
    }
    *SPARE.lock().unwrap() = Some(work);
    result
}
