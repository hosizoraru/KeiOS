package com.gupdate.app;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reads {@code package} out of an APK's binary AndroidManifest without pulling in aapt.
 *
 * <p>Why: a release asset is named after the project (EdgeX-16-2.6.0.apk) while the installed app
 * shows a different label, and the exported package name is frequently stale. Only the manifest
 * inside the APK tells the truth about which package that build installs as.
 */
final class PkgProbe {

    private static final int RES_XML = 0x0003;
    private static final int RES_STRING_POOL = 0x0001;
    private static final int RES_XML_START_ELEMENT = 0x0102;
    private static final int TYPE_STRING = 0x03;
    private static final int NO_ENTRY = -1;

    private PkgProbe() {
    }

    /** Streams the APK, stops at the manifest, returns the package name (or throws). */
    static String packageOfApk(InputStream apk) throws IOException {
        byte[] manifest = readManifest(apk);
        if (manifest == null) throw new IOException("安装包里没有 AndroidManifest.xml");
        String pkg = parsePackage(manifest);
        if (pkg == null || pkg.isEmpty()) throw new IOException("没能从安装包读出包名");
        return pkg;
    }

    private static byte[] readManifest(InputStream input) throws IOException {
        ZipInputStream zip = new ZipInputStream(input);
        try {
            ZipEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                if (!"AndroidManifest.xml".equals(entry.getName())) continue;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                int read;
                long total = 0;
                while ((read = zip.read(buffer)) > 0) {
                    total += read;
                    if (total > 8L * 1024 * 1024) throw new IOException("AndroidManifest 过大");
                    out.write(buffer, 0, read);
                }
                return out.toByteArray();
            }
        } finally {
            zip.close();
        }
        return null;
    }

    // ---------------------------------------------------------------- binary XML

    private static String parsePackage(byte[] data) throws IOException {
        if (data.length < 8) throw new IOException("AndroidManifest 太短");
        int type = u16(data, 0);
        if (type != RES_XML) throw new IOException("不是二进制 XML");
        int headerSize = u16(data, 2);
        int fileSize = Math.min(data.length, s32(data, 4));

        String[] strings = new String[0];
        int offset = headerSize;
        while (offset + 8 <= fileSize) {
            int chunkType = u16(data, offset);
            int chunkHeader = u16(data, offset + 2);
            int chunkSize = s32(data, offset + 4);
            if (chunkSize <= 0 || offset + chunkSize > fileSize) break;

            if (chunkType == RES_STRING_POOL) {
                strings = readStringPool(data, offset, chunkHeader);
            } else if (chunkType == RES_XML_START_ELEMENT) {
                String result = readStartElement(data, offset, chunkHeader, strings);
                if (result != null) return result;
            }
            offset += chunkSize;
        }
        return null;
    }

    private static String readStartElement(byte[] data, int chunkStart, int chunkHeader,
                                           String[] strings) {
        int body = chunkStart + chunkHeader;
        if (body + 20 > data.length) return null;
        int nameIndex = s32(data, body + 4);
        int attributeStart = u16(data, body + 8);
        int attributeSize = u16(data, body + 10);
        int attributeCount = u16(data, body + 12);
        String element = str(strings, nameIndex);
        if (!"manifest".equals(element)) return null;

        int attributes = body + attributeStart;
        for (int i = 0; i < attributeCount; i++) {
            int entry = attributes + i * attributeSize;
            if (entry + 20 > data.length) break;
            String attributeName = str(strings, s32(data, entry + 4));
            if (!"package".equals(attributeName)) continue;
            int rawValue = s32(data, entry + 8);
            if (rawValue != NO_ENTRY) return str(strings, rawValue);
            int dataType = data[entry + 15] & 0xFF;
            int value = s32(data, entry + 16);
            if (dataType == TYPE_STRING) return str(strings, value);
        }
        return null;
    }

    private static String[] readStringPool(byte[] data, int start, int headerSize) {
        int stringCount = s32(data, start + 8);
        int flags = s32(data, start + 16);
        int stringsStart = s32(data, start + 20);
        boolean utf8 = (flags & (1 << 8)) != 0;
        if (stringCount <= 0 || stringCount > 200000) return new String[0];

        String[] out = new String[stringCount];
        int offsetsBase = start + headerSize;
        int dataBase = start + stringsStart;
        for (int i = 0; i < stringCount; i++) {
            int index = s32(data, offsetsBase + i * 4);
            if (index < 0) continue;
            out[i] = utf8 ? readUtf8(data, dataBase + index) : readUtf16(data, dataBase + index);
        }
        return out;
    }

    private static String readUtf8(byte[] data, int position) {
        if (position < 0 || position >= data.length) return null;
        int[] cursor = {position};
        readLength8(data, cursor);        // UTF-16 length, unused
        int byteLength = readLength8(data, cursor);
        int start = cursor[0];
        int end = Math.min(data.length, start + byteLength);
        return new String(data, start, Math.max(0, end - start), StandardCharsets.UTF_8);
    }

    private static String readUtf16(byte[] data, int position) {
        if (position < 0 || position >= data.length) return null;
        int cursor = position;
        int length = u16(data, cursor);
        cursor += 2;
        if ((length & 0x8000) != 0) {
            length = ((length & 0x7FFF) << 16) | u16(data, cursor);
            cursor += 2;
        }
        int end = Math.min(data.length, cursor + length * 2);
        return new String(data, cursor, Math.max(0, end - cursor), StandardCharsets.UTF_16LE);
    }

    private static int readLength8(byte[] data, int[] cursor) {
        int value = data[cursor[0]++] & 0xFF;
        if ((value & 0x80) != 0) {
            value = ((value & 0x7F) << 8) | (data[cursor[0]++] & 0xFF);
        }
        return value;
    }

    private static String str(String[] pool, int index) {
        if (index < 0 || index >= pool.length) return null;
        return pool[index];
    }

    private static int u16(byte[] data, int offset) {
        if (offset + 2 > data.length) return 0;
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8);
    }

    private static int s32(byte[] data, int offset) {
        if (offset + 4 > data.length) return 0;
        return (data[offset] & 0xFF)
                | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16)
                | ((data[offset + 3] & 0xFF) << 24);
    }

    /** Convenience for tests: parse a byte array holding just the manifest chunk. */
    static String packageOfManifestBytes(byte[] manifest) throws IOException {
        String pkg = parsePackage(manifest);
        if (pkg == null) throw new IOException("没能从 AndroidManifest 读出包名");
        return pkg;
    }

    static byte[] manifestFromApk(InputStream apk) throws IOException {
        byte[] bytes = readManifest(apk);
        if (bytes == null) throw new IOException("安装包里没有 AndroidManifest.xml");
        return bytes;
    }

    static ByteArrayInputStream stream(byte[] bytes) {
        return new ByteArrayInputStream(bytes);
    }
}