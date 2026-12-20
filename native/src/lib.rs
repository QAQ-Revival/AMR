//! Bounded Unity LZ4 and LZ4AK block decoding. The Java side owns the
//! arrays. No thread state, files or Android service handles cross JNI.
use jni_sys::{jboolean, jbyteArray, jint, jintArray, jobject, JNIEnv, JNI_ABORT};
use std::ptr::null_mut;
use std::slice;

fn length(input: &[u8], at: &mut usize, nibble: u8) -> Option<usize> {
    let mut size = nibble as usize;
    if nibble == 15 {
        loop {
            let more = *input.get(*at)?;
            *at += 1;
            size = size.checked_add(more.into())?;
            if more < 255 {
                break;
            }
        }
    }
    Some(size)
}

fn decode(input: &[u8], out: &mut [u8], ak: bool) -> Option<()> {
    let (mut ip, mut op) = (0usize, 0usize);
    while ip < input.len() {
        let token = if ak {
            input[ip].rotate_left(4)
        } else {
            input[ip]
        };
        ip += 1;
        let literal = length(input, &mut ip, token >> 4)?;
        out.get_mut(op..op + literal)?
            .copy_from_slice(input.get(ip..ip + literal)?);
        ip += literal;
        op += literal;
        if ip == input.len() {
            break;
        }
        let pair = input.get(ip..ip + 2)?.try_into().ok()?;
        ip += 2;
        let offset = if ak {
            u16::from_be_bytes(pair)
        } else {
            u16::from_le_bytes(pair)
        } as usize;
        let size = length(input, &mut ip, token & 15)? + 4;
        if offset == 0 || offset > op || size > out.len() - op {
            return None;
        }
        let start = op - offset;
        // Overlapping runs repeat the bytes just written. Double the
        // available prefix to avoid byte-at-a-time copies for long runs.
        let mut remaining = size;
        while remaining > 0 {
            let n = remaining.min(op - start);
            out.copy_within(start..start + n, op);
            op += n;
            remaining -= n;
        }
    }
    (op == out.len()).then_some(())
}

fn merge(pixels: &mut [i32], mask: &[i32], width: usize, mask_width: usize) {
    let height = pixels.len() / width;
    let mask_height = mask.len() / mask_width;
    let apply = |p: &mut i32, m: i32| *p = (*p & 0x00ff_ffff) | ((m & 0x00ff_0000) << 8);
    if width == mask_width && height == mask_height {
        for (pixel, &m) in pixels.iter_mut().zip(mask) {
            apply(pixel, m);
        }
    } else {
        let columns: Vec<_> = (0..width).map(|x| x * mask_width / width).collect();
        for (y, row) in pixels.chunks_exact_mut(width).enumerate() {
            let base = y * mask_height / height * mask_width;
            for (pixel, &x) in row.iter_mut().zip(&columns) {
                apply(pixel, mask[base + x]);
            }
        }
    }
}

/// # Safety
/// Called by NativeKernels with JVM-owned byte arrays and a fresh output.
#[no_mangle]
pub unsafe extern "system" fn Java_org_qaqrevival_amr_unity_NativeKernels_decodeBlock(
    env: *mut JNIEnv,
    _: jobject,
    src: jbyteArray,
    offset: jint,
    size: jint,
    dest: jbyteArray,
    ak: jboolean,
) -> jboolean {
    let j = &**env;
    if src.is_null() || dest.is_null() || offset < 0 || size <= 0 {
        return 0;
    }
    let n = j.GetArrayLength.unwrap()(env, src);
    if size > n || offset > n - size {
        return 0;
    }
    let target = j.GetArrayLength.unwrap()(env, dest) as usize;
    // A single block can sit inside a very large bundle. Copy just the block,
    // never request the entire input array from the VM.
    let mut input = vec![0u8; size as usize];
    j.GetByteArrayRegion.unwrap()(env, src, offset, size, input.as_mut_ptr().cast());
    if j.ExceptionCheck.unwrap()(env) != 0 {
        return 0;
    }
    let buf = j.GetByteArrayElements.unwrap()(env, dest, null_mut());
    if buf.is_null() {
        return 0;
    }
    let ok = decode(
        &input,
        slice::from_raw_parts_mut(buf.cast(), target),
        ak != 0,
    )
    .is_some();
    j.ReleaseByteArrayElements.unwrap()(env, dest, buf, if ok { 0 } else { JNI_ABORT });
    ok as jboolean
}

/// # Safety
/// Called with a private ARGB copy of the colour texture and a separate mask.
#[no_mangle]
pub unsafe extern "system" fn Java_org_qaqrevival_amr_unity_NativeKernels_applyMask(
    env: *mut JNIEnv,
    _: jobject,
    dest: jintArray,
    mask: jintArray,
    width: jint,
    mask_width: jint,
) -> jboolean {
    let j = &**env;
    if dest.is_null() || mask.is_null() || j.IsSameObject.unwrap()(env, dest, mask) != 0 {
        return 0;
    }
    let n = j.GetArrayLength.unwrap()(env, dest);
    let m = j.GetArrayLength.unwrap()(env, mask);
    if width <= 0 || mask_width <= 0 || n <= 0 || m <= 0 || n % width != 0 || m % mask_width != 0 {
        return 0;
    }
    let src = j.GetIntArrayElements.unwrap()(env, mask, null_mut());
    if src.is_null() {
        return 0;
    }
    let dst = j.GetIntArrayElements.unwrap()(env, dest, null_mut());
    if !dst.is_null() {
        merge(
            slice::from_raw_parts_mut(dst, n as usize),
            slice::from_raw_parts(src, m as usize),
            width as usize,
            mask_width as usize,
        );
        j.ReleaseIntArrayElements.unwrap()(env, dest, dst, 0);
    }
    j.ReleaseIntArrayElements.unwrap()(env, mask, src, JNI_ABORT);
    (!dst.is_null()) as jboolean
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn both_block_layouts_and_overlap() {
        for (bytes, ak) in [([0x24, 65, 66, 2, 0], false), ([0x42, 65, 66, 0, 2], true)] {
            let mut out = [0; 10];
            assert_eq!(decode(&bytes, &mut out, ak), Some(()));
            assert_eq!(&out, b"ABABABABAB");
            for n in 0..bytes.len() {
                assert_eq!(decode(&bytes[..n], &mut out, ak), None);
            }
        }
        assert!(decode(&[0, 0, 0], &mut [0; 4], false).is_none());
        assert!(decode(&[0x10, 1, 1, 0], &mut [0; 2], false).is_none());
    }
    #[test]
    fn preserves_colour_when_resampling_red_mask() {
        let mut p = [0x123456; 6];
        merge(&mut p, &[0, 0x550000, 0xaa0000], 3, 3);
        assert_eq!(&p[..3], &[0x123456, 0x55123456, 0xaa123456u32 as i32]);
        assert_eq!(&p[..3], &p[3..]);
    }
}
