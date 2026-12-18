package com.ajayrajesh.musify.audio.stream;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/**
 * Streaming RFC 9639 FLAC encoder (independent channels, VERBATIM / CONSTANT / FIXED order 0-4
 * subframes with Rice-coded residuals). Every frame is self-contained, so the output file is a
 * valid, decodable FLAC prefix at every flush point. That is what allows a player to start
 * reading it while it is still being written. {@link #finish()} patches STREAMINFO with the
 * total sample count, min/max frame size and the MD5 of the unencoded PCM.
 *
 * Input samples are signed integers right-aligned in an int (24-bit => range -8388608..8388607).
 * Not thread-safe: call from one producer thread; readers may read the file concurrently and
 * should use {@link #committedBytes()} as the safe read limit.
 */
public final class ProgressiveFlacEncoder implements Closeable {
    public static final int BLOCK_SIZE = 4096;
    private static final int MAX_PARTITION_ORDER = 8;
    private static final int MAX_FIXED_ORDER = 4;

    private final RandomAccessFile file;
    private final int sampleRate;
    private final int channels;
    private final int bps;
    private final MessageDigest md5;
    private final int[][] pending;      // [channel][BLOCK_SIZE]
    private int pendingFrames = 0;
    private long totalFrames = 0;
    private long frameNumber = 0;
    private int minFrameBytes = Integer.MAX_VALUE;
    private int maxFrameBytes = 0;
    private volatile long committed = 0;
    private volatile boolean finished = false;
    private boolean closed = false;
    private final BitWriter bw = new BitWriter(1 << 16);

    public ProgressiveFlacEncoder(File out, int sampleRate, int channels, int bitsPerSample) throws IOException {
        if (channels < 1 || channels > 8) throw new IllegalArgumentException("channels 1..8");
        if (bitsPerSample < 4 || bitsPerSample > 24) throw new IllegalArgumentException("bps 4..24");
        if (sampleRate < 1 || sampleRate > 655350) throw new IllegalArgumentException("sample rate");
        this.sampleRate = sampleRate;
        this.channels = channels;
        this.bps = bitsPerSample;
        try {
            this.md5 = MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        this.pending = new int[channels][BLOCK_SIZE];
        this.file = new RandomAccessFile(out, "rw");
        this.file.setLength(0);
        writeHeader();
    }

    /** Safe read limit for a concurrent reader: only complete frames are below this offset. */
    public long committedBytes() { return committed; }

    public boolean isFinished() { return finished; }

    public long totalFrames() { return totalFrames; }

    /** @param interleaved frames*channels samples; @param frames number of sample frames */
    public void writePcm(int[] interleaved, int frames) throws IOException {
        if (finished || closed) throw new IllegalStateException("encoder finished");
        if (frames < 0 || (long) frames * channels > interleaved.length) throw new IllegalArgumentException("frames");
        final int lo = -(1 << (bps - 1));
        final int hi = (1 << (bps - 1)) - 1;
        int pos = 0;
        for (int f = 0; f < frames; f++) {
            for (int c = 0; c < channels; c++) {
                int v = interleaved[pos++];
                if (v < lo) v = lo; else if (v > hi) v = hi;
                pending[c][pendingFrames] = v;
            }
            pendingFrames++;
            if (pendingFrames == BLOCK_SIZE) flushBlock();
        }
    }

    public void finish() throws IOException {
        if (finished) return;
        if (pendingFrames > 0) flushBlock();
        // Patch STREAMINFO (offset 8 = after "fLaC" + 4-byte metadata block header).
        byte[] md5Bytes = md5.digest();
        file.seek(8);
        file.write(streamInfo(md5Bytes));
        file.getFD().sync();
        finished = true;
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        file.close();
    }

    // ---------------------------------------------------------------- internals

    private void writeHeader() throws IOException {
        byte[] h = new byte[8 + 34];
        h[0] = 'f'; h[1] = 'L'; h[2] = 'a'; h[3] = 'C';
        h[4] = (byte) 0x80;            // last-metadata-block flag + type 0 (STREAMINFO)
        h[5] = 0; h[6] = 0; h[7] = 34; // length
        byte[] si = streamInfo(new byte[16]);
        System.arraycopy(si, 0, h, 8, 34);
        file.write(h);
        committed = h.length;
    }

    private byte[] streamInfo(byte[] md5Bytes) {
        BitWriter b = new BitWriter(64);
        // Single short block: min == max == that block's size. Otherwise max is BLOCK_SIZE and the
        // final (shorter) block is excluded from the minimum, as the format defines it.
        final boolean singleShort = totalFrames > 0 && totalFrames < BLOCK_SIZE;
        final int minBlock = singleShort ? (int) Math.max(16, totalFrames) : BLOCK_SIZE;
        final int maxBlock = singleShort ? minBlock : BLOCK_SIZE;
        b.write(minBlock, 16);
        b.write(maxBlock, 16);
        b.write(minFrameBytes == Integer.MAX_VALUE ? 0 : minFrameBytes, 24);
        b.write(maxFrameBytes, 24);
        b.write(sampleRate, 20);
        b.write(channels - 1, 3);
        b.write(bps - 1, 5);
        b.writeLong(totalFrames, 36);
        for (byte x : md5Bytes) b.write(x & 0xFF, 8);
        return b.toByteArray();
    }

    private void flushBlock() throws IOException {
        final int n = pendingFrames;
        // MD5 over unencoded PCM, little-endian, ceil(bps/8) bytes per sample, interleaved.
        final int bytesPer = (bps + 7) / 8;
        byte[] raw = new byte[n * channels * bytesPer];
        int rp = 0;
        for (int i = 0; i < n; i++) {
            for (int c = 0; c < channels; c++) {
                int v = pending[c][i];
                for (int k = 0; k < bytesPer; k++) raw[rp++] = (byte) (v >> (8 * k));
            }
        }
        md5.update(raw);

        bw.reset();
        writeFrameHeader(n);
        for (int c = 0; c < channels; c++) writeSubframe(pending[c], n);
        bw.alignToByte();
        int crc16 = crc16(bw.buf, bw.byteLength());
        bw.write(crc16, 16);

        int len = bw.byteLength();
        file.seek(file.length());
        file.write(bw.buf, 0, len);
        committed = file.length();
        if (len < minFrameBytes) minFrameBytes = len;
        if (len > maxFrameBytes) maxFrameBytes = len;
        totalFrames += n;
        frameNumber++;
        pendingFrames = 0;
    }

    private void writeFrameHeader(int blockSize) {
        int start = bw.byteLength();
        bw.write(0xFFF8, 16); // sync (14 bits) + reserved 0 + fixed-blocksize strategy 0
        int bsCode;
        if (blockSize == 4096) bsCode = 12;
        else if (blockSize <= 256) bsCode = 6;
        else bsCode = 7;
        int srCode = sampleRateCode(sampleRate);
        bw.write(bsCode, 4);
        bw.write(srCode, 4);
        bw.write(channels - 1, 4);   // independent channels
        bw.write(bpsCode(bps), 3);
        bw.write(0, 1);
        writeUtf8Number(frameNumber);
        if (bsCode == 6) bw.write(blockSize - 1, 8);
        else if (bsCode == 7) bw.write(blockSize - 1, 16);
        if (srCode == 12) bw.write(sampleRate / 1000, 8);
        else if (srCode == 13) bw.write(sampleRate, 16);
        else if (srCode == 14) bw.write(sampleRate / 10, 16);
        int crc8 = crc8(bw.buf, start, bw.byteLength() - start);
        bw.write(crc8, 8);
    }

    private static int sampleRateCode(int sr) {
        switch (sr) {
            case 88200: return 1;
            case 176400: return 2;
            case 192000: return 3;
            case 8000: return 4;
            case 16000: return 5;
            case 22050: return 6;
            case 24000: return 7;
            case 32000: return 8;
            case 44100: return 9;
            case 48000: return 10;
            case 96000: return 11;
            default: return 0; // from STREAMINFO
        }
    }

    private static int bpsCode(int bps) {
        switch (bps) {
            case 8: return 1;
            case 12: return 2;
            case 16: return 4;
            case 20: return 5;
            case 24: return 6;
            default: return 0; // from STREAMINFO
        }
    }

    private void writeUtf8Number(long v) {
        if (v < 0x80) { bw.write((int) v, 8); return; }
        int extra = v < 0x800 ? 1 : v < 0x10000 ? 2 : v < 0x200000 ? 3 : v < 0x4000000 ? 4 : v < 0x80000000L ? 5 : 6;
        int lead = (0xFF00 >> (extra + 1)) & 0xFF;
        bw.write(lead | (int) (v >> (6 * extra)), 8);
        for (int i = extra - 1; i >= 0; i--) bw.write(0x80 | (int) ((v >> (6 * i)) & 0x3F), 8);
    }

    private void writeSubframe(int[] s, int n) {
        // CONSTANT?
        boolean constant = true;
        for (int i = 1; i < n; i++) if (s[i] != s[0]) { constant = false; break; }
        if (constant) {
            bw.write(0, 1);
            bw.write(0, 6);
            bw.write(0, 1);
            bw.writeSigned(s[0], bps);
            return;
        }
        long bestBits = 1 + 6 + 1 + (long) n * bps; // VERBATIM
        int bestOrder = -1;
        Residual bestRes = null;
        for (int order = 0; order <= MAX_FIXED_ORDER && order < n; order++) {
            Residual r = encodeResidual(s, n, order);
            long bits = 1 + 6 + 1 + (long) order * bps + r.bits;
            if (bits < bestBits) { bestBits = bits; bestOrder = order; bestRes = r; }
        }
        if (bestOrder < 0) {
            bw.write(0, 1);
            bw.write(1, 6);
            bw.write(0, 1);
            for (int i = 0; i < n; i++) bw.writeSigned(s[i], bps);
            return;
        }
        bw.write(0, 1);
        bw.write(8 | bestOrder, 6); // 001xxx
        bw.write(0, 1);
        for (int i = 0; i < bestOrder; i++) bw.writeSigned(s[i], bps);
        writeRice(bestRes, bestOrder, n);
    }

    private static final class Residual {
        long[] res; int partOrder; int[] params; long bits;
    }

    private Residual encodeResidual(int[] s, int n, int order) {
        long[] r = new long[n - order];
        for (int i = order; i < n; i++) {
            long p;
            switch (order) {
                case 0: p = 0; break;
                case 1: p = s[i - 1]; break;
                case 2: p = 2L * s[i - 1] - s[i - 2]; break;
                case 3: p = 3L * s[i - 1] - 3L * s[i - 2] + s[i - 3]; break;
                default: p = 4L * s[i - 1] - 6L * s[i - 2] + 4L * s[i - 3] - s[i - 4]; break;
            }
            r[i - order] = s[i] - p;
        }
        Residual best = null;
        for (int po = 0; po <= MAX_PARTITION_ORDER; po++) {
            int parts = 1 << po;
            if (n % parts != 0) break;
            int partSize = n >> po;
            if (partSize <= order) break;
            int[] params = new int[parts];
            long total = 2 + 4; // coding method + partition order
            int idx = 0;
            for (int p = 0; p < parts; p++) {
                int cnt = p == 0 ? partSize - order : partSize;
                long bestPartBits = Long.MAX_VALUE; int bestK = 0;
                long sumU = 0;
                long[] u = new long[cnt];
                for (int i = 0; i < cnt; i++) {
                    long v = r[idx + i];
                    u[i] = (v << 1) ^ (v >> 63);
                }
                for (int k = 0; k <= 30; k++) {
                    long bits = 5 + (long) cnt * (k + 1);
                    for (int i = 0; i < cnt; i++) bits += (u[i] >>> k);
                    if (bits < bestPartBits) { bestPartBits = bits; bestK = k; }
                    if (bits > bestPartBits * 4 && k > 8) break;
                }
                params[p] = bestK;
                total += bestPartBits;
                idx += cnt;
            }
            if (best == null || total < best.bits) {
                best = new Residual();
                best.res = r; best.partOrder = po; best.params = params; best.bits = total;
            }
        }
        return best;
    }

    private void writeRice(Residual r, int order, int n) {
        bw.write(1, 2);              // RICE2 (5-bit parameters)
        bw.write(r.partOrder, 4);
        int parts = 1 << r.partOrder;
        int partSize = n >> r.partOrder;
        int idx = 0;
        for (int p = 0; p < parts; p++) {
            int cnt = p == 0 ? partSize - order : partSize;
            int k = r.params[p];
            bw.write(k, 5);
            for (int i = 0; i < cnt; i++) {
                long v = r.res[idx + i];
                long u = (v << 1) ^ (v >> 63);
                bw.writeUnary(u >>> k);
                if (k > 0) bw.writeLong(u & ((1L << k) - 1), k);
            }
            idx += cnt;
        }
    }

    // ---------------------------------------------------------------- CRCs

    private static final int[] CRC8 = new int[256];
    private static final int[] CRC16 = new int[256];
    static {
        for (int i = 0; i < 256; i++) {
            int c = i;
            for (int k = 0; k < 8; k++) c = (c & 0x80) != 0 ? ((c << 1) ^ 0x07) & 0xFF : (c << 1) & 0xFF;
            CRC8[i] = c;
            int d = i << 8;
            for (int k = 0; k < 8; k++) d = (d & 0x8000) != 0 ? ((d << 1) ^ 0x8005) & 0xFFFF : (d << 1) & 0xFFFF;
            CRC16[i] = d;
        }
    }

    private static int crc8(byte[] b, int off, int len) {
        int c = 0;
        for (int i = off; i < off + len; i++) c = CRC8[(c ^ (b[i] & 0xFF)) & 0xFF];
        return c;
    }

    private static int crc16(byte[] b, int len) {
        int c = 0;
        for (int i = 0; i < len; i++) c = ((c << 8) & 0xFFFF) ^ CRC16[((c >> 8) ^ (b[i] & 0xFF)) & 0xFF];
        return c;
    }

    // ---------------------------------------------------------------- bit writer

    private static final class BitWriter {
        byte[] buf;
        int bitPos = 0;

        BitWriter(int cap) { buf = new byte[cap]; }

        void reset() { bitPos = 0; Arrays.fill(buf, 0, Math.min(buf.length, 16), (byte) 0); }

        int byteLength() { return (bitPos + 7) >> 3; }

        private void ensure(long extraBits) {
            long need = ((long) bitPos + extraBits + 7) >> 3;
            if (need > buf.length) {
                int cap = buf.length;
                while (cap < need) cap <<= 1;
                buf = Arrays.copyOf(buf, cap);
            }
        }

        void write(int value, int bits) { writeLong(value & 0xFFFFFFFFL, bits); }

        void writeSigned(int value, int bits) { writeLong(((long) value) & ((1L << bits) - 1), bits); }

        void writeLong(long value, int bits) {
            if (bits == 0) return;
            ensure(bits);
            for (int i = bits - 1; i >= 0; i--) {
                int bit = (int) ((value >>> i) & 1L);
                int byteIdx = bitPos >> 3;
                int shift = 7 - (bitPos & 7);
                if (shift == 7) buf[byteIdx] = 0;
                if (bit != 0) buf[byteIdx] |= (byte) (1 << shift);
                bitPos++;
            }
        }

        void writeUnary(long q) {
            ensure(q + 1);
            for (long i = 0; i < q; i++) writeLong(0, 1);
            writeLong(1, 1);
        }

        void alignToByte() {
            while ((bitPos & 7) != 0) writeLong(0, 1);
        }

        byte[] toByteArray() {
            return Arrays.copyOf(buf, byteLength());
        }
    }
}
