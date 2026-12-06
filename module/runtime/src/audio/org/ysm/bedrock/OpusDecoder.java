package org.ysm.bedrock;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.SystemClock;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** 用 Android 解码器把 Ogg Opus 转为游戏可读的 16 位交错 PCM。输出长度以 Ogg 的有效帧数为准。 */
final class OpusDecoder {
    static final int maxBytes = 32 * 1024 * 1024;

    static void writeWave(File source, File output) throws IOException {
        MediaExtractor input = new MediaExtractor();
        MediaCodec codec = null;
        try (RandomAccessFile wav = new RandomAccessFile(output, "rw")) {
            input.setDataSource(source.getAbsolutePath());
            int track = 0;
            while (track < input.getTrackCount()
                    && !"audio/opus"
                            .equals(input.getTrackFormat(track).getString(MediaFormat.KEY_MIME)))
                track++;
            if (track == input.getTrackCount()) throw new IOException("文件没有 Opus 音轨");
            input.selectTrack(track);
            MediaFormat format = input.getTrackFormat(track);
            format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
            codec = MediaCodec.createDecoderByType("audio/opus");
            codec.configure(format, null, null, 0);
            codec.start();
            int rate = 0, channels = 0, total = 0;
            wav.setLength(0);
            wav.seek(44);
            byte[] block = new byte[16384];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean eof = false, finished = false;
            long lastProgress = SystemClock.elapsedRealtime();
            while (!finished) {
                boolean advanced = false;
                if (!eof) {
                    int index = codec.dequeueInputBuffer(1000);
                    if (index >= 0) {
                        ByteBuffer buffer = codec.getInputBuffer(index);
                        if (buffer == null) throw new IOException("无法读取解码器缓冲区");
                        buffer.clear();
                        int bytes = input.readSampleData(buffer, 0);
                        eof = bytes < 0;
                        codec.queueInputBuffer(
                                index,
                                0,
                                Math.max(0, bytes),
                                eof ? 0 : input.getSampleTime(),
                                eof ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                        if (!eof) input.advance();
                        advanced = true;
                    }
                }
                int index = codec.dequeueOutputBuffer(info, 1000);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat actual = codec.getOutputFormat();
                    if (actual.containsKey(MediaFormat.KEY_PCM_ENCODING)
                            && actual.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                    != AudioFormat.ENCODING_PCM_16BIT)
                        throw new IOException("解码器未返回 16 位 PCM");
                    int newRate = actual.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    int newChannels = actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (newRate < 8000
                            || newRate > 192000
                            || newChannels < 1
                            || newChannels > 8
                            || (total != 0 && (newRate != rate || newChannels != channels)))
                        throw new IOException("Opus 音频格式不受支持");
                    rate = newRate;
                    channels = newChannels;
                    advanced = true;
                } else if (index >= 0) {
                    try {
                        if (info.size > 0
                                && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            if (rate == 0 || info.size > maxBytes - 44 - total)
                                throw new IOException("Opus 解码超出模型音轨限制");
                            ByteBuffer pcm = codec.getOutputBuffer(index);
                            if (pcm == null) throw new IOException("无法取得 PCM 样本");
                            pcm.position(info.offset);
                            pcm.limit(info.offset + info.size);
                            while (pcm.hasRemaining()) {
                                int n = Math.min(block.length, pcm.remaining());
                                pcm.get(block, 0, n);
                                wav.write(block, 0, n);
                            }
                            total += info.size;
                        }
                        finished = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    } finally {
                        codec.releaseOutputBuffer(index, false);
                    }
                    advanced = true;
                }
                if (advanced) lastProgress = SystemClock.elapsedRealtime();
                else if (SystemClock.elapsedRealtime() - lastProgress > 10000)
                    throw new IOException("Opus 解码超时");
            }
            if (total == 0 || total % (channels * 2) != 0) throw new IOException("Opus 解码没有产生完整音频");
            // MediaCodec 可能输出包含尾部填充的整帧。按 Ogg 标注的 48 kHz 有效采样数裁剪后写入。
            long valid = validFrames(source);
            if (valid >= 0 && valid <= (long) maxBytes * 48000 / rate) {
                long trimmed = valid * rate / 48000 * channels * 2;
                if (trimmed > 0 && trimmed < total) {
                    total = (int) trimmed;
                    wav.setLength(44L + total);
                }
            }
            ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            header.put("RIFF".getBytes(StandardCharsets.US_ASCII))
                    .putInt(36 + total)
                    .put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII))
                    .putInt(16)
                    .putShort((short) 1)
                    .putShort((short) channels)
                    .putInt(rate)
                    .putInt(rate * channels * 2)
                    .putShort((short) (channels * 2))
                    .putShort((short) 16)
                    .put("data".getBytes(StandardCharsets.US_ASCII))
                    .putInt(total);
            wav.seek(0);
            wav.write(header.array());
        } finally {
            try {
                if (codec != null) codec.release();
            } finally {
                input.release();
            }
        }
    }

    private static long validFrames(File source) throws IOException {
        try (RandomAccessFile input = new RandomAccessFile(source, "r")) {
            byte[] header = new byte[27], sizes = new byte[255], identification = new byte[19];
            int serial = 0, preSkip = 0;
            boolean first = true;
            while (input.length() - input.getFilePointer() >= header.length) {
                input.readFully(header);
                if (header[0] != 'O'
                        || header[1] != 'g'
                        || header[2] != 'g'
                        || header[3] != 'S'
                        || header[4] != 0) return -1;
                ByteBuffer page = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
                int segments = header[26] & 255;
                input.readFully(sizes, 0, segments);
                int bytes = 0;
                for (int i = 0; i < segments; i++) bytes += sizes[i] & 255;
                long end = input.getFilePointer() + bytes;
                if (end > input.length()) return -1;
                if (first) {
                    if (bytes < identification.length) return -1;
                    input.readFully(identification);
                    if (!new String(identification, 0, 8, StandardCharsets.US_ASCII)
                            .equals("OpusHead")) return -1;
                    preSkip = (identification[10] & 255) | ((identification[11] & 255) << 8);
                    serial = page.getInt(14);
                    first = false;
                }
                if (page.getInt(14) != serial) return -1;
                if ((header[5] & 4) != 0 && end == input.length()) return page.getLong(6) - preSkip;
                input.seek(end);
            }
            return -1;
        }
    }
}
