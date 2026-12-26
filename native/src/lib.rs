//! Bounded Unity LZ4 block coding and LZ4AK decoding. The Java side owns the
//! arrays. No thread state, files or Android service handles cross JNI.
use jni_sys::{jboolean, jbyteArray, jint, jintArray, jobject, JNIEnv, JNI_ABORT};
use std::ptr::null_mut;
use std::slice;

mod encode;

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
    // File readers reuse a block-sized input buffer. For these small blocks
    // borrow both arrays only for the allocation-free decode. Never pin a
    // whole bundle or hold up the collector during a large-block decode.
    const BLOCK: usize = 256 * 1024;
    if target <= BLOCK && n as usize <= BLOCK && j.IsSameObject.unwrap()(env, src, dest) == 0 {
        let get = j.GetPrimitiveArrayCritical.unwrap();
        let release = j.ReleasePrimitiveArrayCritical.unwrap();
        let input = get(env, src, null_mut());
        if input.is_null() {
            return 0;
        }
        let output = get(env, dest, null_mut());
        if output.is_null() {
            release(env, src, input, JNI_ABORT);
            return 0;
        }
        let ok = decode(
            slice::from_raw_parts(input.cast::<u8>().add(offset as usize), size as usize),
            slice::from_raw_parts_mut(output.cast(), target),
            ak != 0,
        )
        .is_some();
        release(env, dest, output, if ok { 0 } else { JNI_ABORT });
        release(env, src, input, JNI_ABORT);
        return ok as jboolean;
    }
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

// Unity stores mip 0 bottom up, in complete 4x4 blocks even at odd dimensions.
fn decode_bc(data: &[u8], out: &mut [i32], width: usize, height: usize, format: i32) -> bool {
    let channels = match format {
        25 => 4,
        26 => 1,
        27 => 2,
        _ => return false,
    };
    let stride = if channels == 1 { 8 } else { 16 };
    let columns = width.div_ceil(4);
    if data.len() < columns * height.div_ceil(4) * stride || out.len() != width * height {
        return false;
    }
    let mut block = [0u8; 64];
    for by in 0..height.div_ceil(4) {
        for bx in 0..columns {
            let at = (by * columns + bx) * stride;
            let src = &data[at..at + stride];
            match format {
                25 => bcdec_rs::bc7(src, &mut block, 16),
                26 => bcdec_rs::bc4(src, &mut block, 4, false),
                _ => bcdec_rs::bc5(src, &mut block, 8, false),
            }
            for iy in 0..4.min(height - by * 4) {
                for ix in 0..4.min(width - bx * 4) {
                    let i = (iy * 4 + ix) * channels;
                    let rgba = match channels {
                        4 => [block[i + 2], block[i + 1], block[i], block[i + 3]],
                        2 => [0, block[i + 1], block[i], 255],
                        _ => [0, 0, block[i], 255],
                    };
                    out[(height - 1 - by * 4 - iy) * width + bx * 4 + ix] =
                        i32::from_le_bytes(rgba);
                }
            }
        }
    }
    true
}

/// # Safety
/// Called with a compressed byte array and a distinct JVM-owned ARGB array.
#[no_mangle]
pub unsafe extern "system" fn Java_org_qaqrevival_amr_unity_NativeKernels_decodeBc(
    env: *mut JNIEnv,
    _: jobject,
    src: jbyteArray,
    dest: jintArray,
    width: jint,
    height: jint,
    format: jint,
) -> jboolean {
    let j = &**env;
    if src.is_null()
        || dest.is_null()
        || !(1..=8192).contains(&width)
        || !(1..=8192).contains(&height)
        || j.GetArrayLength.unwrap()(env, dest) != width * height
    {
        return 0;
    }
    let n = j.GetArrayLength.unwrap()(env, src) as usize;
    let input = j.GetByteArrayElements.unwrap()(env, src, null_mut());
    if input.is_null() {
        return 0;
    }
    let output = j.GetIntArrayElements.unwrap()(env, dest, null_mut());
    let ok = !output.is_null()
        && decode_bc(
            slice::from_raw_parts(input.cast(), n),
            slice::from_raw_parts_mut(output, (width * height) as usize),
            width as usize,
            height as usize,
            format,
        );
    if !output.is_null() {
        j.ReleaseIntArrayElements.unwrap()(env, dest, output, if ok { 0 } else { JNI_ABORT });
    }
    j.ReleaseByteArrayElements.unwrap()(env, src, input, JNI_ABORT);
    ok as jboolean
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bc_clips_partial_blocks_and_flips_rows() {
        let mut data = [0u8; 16];
        data[0] = 20;
        data[8] = 90;
        let mut out = [0i32; 5];
        assert!(decode_bc(&data, &mut out, 1, 5, 26));
        assert_eq!(out.map(|p| (p >> 16) & 255), [90, 20, 20, 20, 20]);
        assert!(!decode_bc(&data, &mut out, 1, 5, 25));
        assert!(decode_bc(&[0; 16], &mut [0; 16], 4, 4, 25));
    }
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
