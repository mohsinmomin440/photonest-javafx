package com.photonest.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.photonest.core.CancelToken;
import com.photonest.core.PhotonestException;
import com.photonest.core.PixelImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PsdReaderTest {

    @TempDir
    Path tempDir;

    @Test
    void readsRawAndPackBits8BitRgbPsdAndRejectsUnsupportedDepth() throws IOException {
        Path rawPsd = tempDir.resolve("sample-raw.psd");
        writeMinimalPsd(rawPsd, 2, 2, 3, 8, 3, 0, new byte[] {
            (byte) 0xAA, 0x11, 0x22, 0x33, // R
            (byte) 0xBB, 0x44, 0x55, 0x66, // G
            (byte) 0xCC, 0x77, (byte) 0x88, (byte) 0x99 // B
        });

        PixelImage img = ImageReader.read(rawPsd, CancelToken.none());
        assertEquals(2, img.width());
        assertEquals(2, img.height());
        assertEquals(0xFFAABBCC, img.data()[0]);
        assertEquals(0xFF114477, img.data()[1]);
        assertEquals(0xFF225588, img.data()[2]);
        assertEquals(0xFF336699, img.data()[3]);

        // PackBits RLE (compression = 1)
        Path rlePsd = tempDir.resolve("sample-rle.psd");
        // Each 2-pixel row encoded as literal run header (1 = 2 bytes) + 2 bytes
        byte[] rlePayload = new byte[] {
            0, 4, 0, 4, 0, 4, 0, 4, 0, 4, 0, 4, // 6 scanline byte counts (4 each? header=1 + 2 bytes = 3!)
        };
        // Build properly with 3 bytes per scanline
        ByteArrayOutputStream rleBody = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(rleBody);
        for (int i = 0; i < 6; i++) {
            dos.writeShort(3);
        }
        byte[][] rows = {
            {(byte) 0xAA, 0x11}, {0x22, 0x33},
            {(byte) 0xBB, 0x44}, {0x55, 0x66},
            {(byte) 0xCC, 0x77}, {(byte) 0x88, (byte) 0x99}
        };
        for (byte[] row : rows) {
            dos.writeByte(1); // 2 literal bytes
            dos.write(row);
        }
        dos.flush();
        writeMinimalPsd(rlePsd, 2, 2, 3, 8, 3, 1, rleBody.toByteArray());
        PixelImage rleImg = ImageReader.read(rlePsd, CancelToken.none());
        assertEquals(0xFFAABBCC, rleImg.data()[0]);
        assertEquals(0xFF336699, rleImg.data()[3]);

        // Unsupported 16-bit depth rejected
        Path badDepth = tempDir.resolve("bad-depth.psd");
        writeMinimalPsd(badDepth, 2, 2, 3, 16, 3, 0, new byte[24]);
        assertThrows(PhotonestException.class, () -> ImageReader.read(badDepth, CancelToken.none()));
    }

    private static void writeMinimalPsd(
            Path path, int w, int h, int channels, int depth, int colorMode, int compression, byte[] data)
            throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(baos);
        out.writeInt(0x38425053); // 8BPS
        out.writeShort(1); // version
        out.write(new byte[6]); // reserved
        out.writeShort(channels);
        out.writeInt(h);
        out.writeInt(w);
        out.writeShort(depth);
        out.writeShort(colorMode);
        out.writeInt(0); // color mode data len
        out.writeInt(0); // image resources len
        out.writeInt(0); // layer/mask len
        out.writeShort(compression);
        out.write(data);
        out.flush();
        Files.write(path, baos.toByteArray());
    }
}
