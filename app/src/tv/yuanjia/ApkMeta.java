package tv.yuanjia;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** Package and version read from an APK manifest in this process. */
final class ApkMeta {
    final String packageName;
    final String versionName;
    final long versionCode;

    private ApkMeta(String packageName, String versionName, long versionCode) {
        this.packageName = packageName;
        this.versionName = versionName;
        this.versionCode = versionCode;
    }

    static ApkMeta read(File apk) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(apk, "r");
            return parse(manifest(raf));
        } catch (Exception error) {
            return empty();
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static ApkMeta empty() {
        return new ApkMeta("", "", 0);
    }

    /** Reads AndroidManifest.xml without ZipFile. Android's ZipFile rejects some signed APKs. */
    private static byte[] manifest(RandomAccessFile raf) throws IOException, DataFormatException {
        long len = raf.length();
        int scan = (int) Math.min(len, 65557);
        byte[] tail = new byte[scan];
        raf.seek(len - scan);
        raf.readFully(tail);
        int eocd = -1;
        for (int i = tail.length - 22; i >= 0; i--) {
            if (u32(tail, i) == 0x06054b50 && i + 22 + u16(tail, i + 20) == tail.length) {
                eocd = i;
                break;
            }
        }
        if (eocd < 0) {
            throw new IOException("eocd");
        }
        long cdSize = u32(tail, eocd + 12) & 0xFFFFFFFFL;
        long cdOff = u32(tail, eocd + 16) & 0xFFFFFFFFL;
        if (cdSize <= 0 || cdSize > Integer.MAX_VALUE || cdOff < 0 || cdOff >= len) {
            throw new IOException("cd");
        }
        byte[] cd = new byte[(int) cdSize];
        raf.seek(cdOff);
        raf.readFully(cd);
        int p = 0;
        while (p + 46 <= cd.length && u32(cd, p) == 0x02014b50) {
            int method = u16(cd, p + 10);
            long compSize = u32(cd, p + 20) & 0xFFFFFFFFL;
            long rawSize = u32(cd, p + 24) & 0xFFFFFFFFL;
            int nameLen = u16(cd, p + 28);
            int extraLen = u16(cd, p + 30);
            int commentLen = u16(cd, p + 32);
            long localOff = u32(cd, p + 42) & 0xFFFFFFFFL;
            if (p + 46 + nameLen > cd.length) {
                break;
            }
            String name = new String(cd, p + 46, nameLen, StandardCharsets.UTF_8);
            if ("AndroidManifest.xml".equals(name)) {
                return inflate(raf, localOff, method, compSize, rawSize);
            }
            p += 46 + nameLen + extraLen + commentLen;
        }
        throw new IOException("manifest");
    }

    private static byte[] inflate(RandomAccessFile raf, long offset, int method, long compSize, long rawSize)
            throws IOException, DataFormatException {
        if (compSize <= 0 || compSize > Integer.MAX_VALUE || rawSize <= 0 || rawSize > Integer.MAX_VALUE) {
            throw new IOException("size");
        }
        raf.seek(offset);
        byte[] header = new byte[30];
        raf.readFully(header);
        if (u32(header, 0) != 0x04034b50) {
            throw new IOException("local");
        }
        int nameLen = u16(header, 26);
        int extraLen = u16(header, 28);
        raf.seek(offset + 30L + nameLen + extraLen);
        byte[] packed = new byte[(int) compSize];
        raf.readFully(packed);
        if (method == 0) {
            return packed;
        }
        if (method != 8) {
            throw new IOException("method " + method);
        }
        byte[] out = new byte[(int) rawSize];
        Inflater inflater = new Inflater(true);
        try {
            inflater.setInput(packed);
            int n = inflater.inflate(out);
            if (n != out.length) {
                throw new IOException("inflate");
            }
        } finally {
            inflater.end();
        }
        return out;
    }

    private static ApkMeta parse(byte[] xml) {
        if (xml.length < 8 || u16(xml, 0) != 0x0003) {
            return empty();
        }
        String[] strings = null;
        String pkg = "";
        String versionName = "";
        long versionCode = 0;
        long versionMajor = 0;
        int p = u16(xml, 2);
        if (p < 8) {
            p = 8;
        }
        while (p + 8 <= xml.length) {
            int type = u16(xml, p);
            int size = u32(xml, p + 4);
            if (size < 8 || p + size > xml.length) {
                break;
            }
            if (type == 0x0001 && strings == null) {
                strings = readStrings(xml, p, size);
            } else if (type == 0x0102 && strings != null && "manifest".equals(elementName(xml, p, strings))) {
                pkg = attrString(xml, p, strings, "package");
                versionName = attrString(xml, p, strings, "versionName");
                versionCode = attrLong(xml, p, strings, "versionCode");
                versionMajor = attrLong(xml, p, strings, "versionCodeMajor");
                break;
            }
            p += size;
        }
        if (versionMajor > 0) {
            versionCode = (versionMajor << 32) | (versionCode & 0xFFFFFFFFL);
        }
        return new ApkMeta(pkg, versionName, versionCode);
    }

    private static String[] readStrings(byte[] xml, int p, int chunkSize) {
        if (p + 28 > xml.length) {
            return new String[0];
        }
        int headerSize = u16(xml, p + 2);
        int stringCount = u32(xml, p + 8);
        int flags = u32(xml, p + 16);
        int stringsStart = u32(xml, p + 20);
        if (stringCount <= 0 || stringCount > 100000 || headerSize < 28 || p + headerSize > xml.length) {
            return new String[0];
        }
        int data = p + stringsStart;
        if (stringsStart < headerSize || data > p + chunkSize) {
            return new String[0];
        }
        boolean utf8 = (flags & 0x100) != 0;
        int offsets = p + headerSize;
        String[] out = new String[stringCount];
        for (int i = 0; i < stringCount; i++) {
            int pos = offsets + i * 4;
            if (pos + 4 > xml.length) {
                break;
            }
            int off = data + u32(xml, pos);
            out[i] = off < data || off >= xml.length ? "" : (utf8 ? utf8(xml, off) : utf16(xml, off));
        }
        return out;
    }

    private static String elementName(byte[] xml, int p, String[] strings) {
        int ext = extension(xml, p);
        if (ext < 0 || ext + 8 > xml.length) {
            return "";
        }
        return at(strings, u32(xml, ext + 4));
    }

    private static String attrString(byte[] xml, int p, String[] strings, String want) {
        int[] found = findAttr(xml, p, strings, want);
        if (found == null) {
            return "";
        }
        if (found[0] >= 0) {
            return at(strings, found[0]);
        }
        if (found[1] == 0x03) {
            return at(strings, found[2]);
        }
        return "";
    }

    private static long attrLong(byte[] xml, int p, String[] strings, String want) {
        int[] found = findAttr(xml, p, strings, want);
        if (found == null) {
            return 0;
        }
        int type = found[1];
        if (type == 0x10 || type == 0x11) {
            return found[2] & 0xFFFFFFFFL;
        }
        String text = found[0] >= 0 ? at(strings, found[0]) : (type == 0x03 ? at(strings, found[2]) : "");
        if (text.length() == 0) {
            return 0;
        }
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException error) {
            return 0;
        }
    }

    /** Returns raw string index, value type, and typed data. Raw index is -1 when absent. */
    private static int[] findAttr(byte[] xml, int p, String[] strings, String want) {
        int ext = extension(xml, p);
        if (ext < 0 || ext + 20 > xml.length) {
            return null;
        }
        // attributeStart is a byte offset from the attribute extension, not the chunk.
        int attrStart = u16(xml, ext + 8);
        int attrSize = u16(xml, ext + 10);
        int attrCount = u16(xml, ext + 12);
        if (attrSize < 20 || attrCount <= 0 || attrCount > 128) {
            return null;
        }
        for (int i = 0; i < attrCount; i++) {
            int at = ext + attrStart + i * attrSize;
            if (at + 20 > xml.length) {
                return null;
            }
            if (!want.equals(at(strings, u32(xml, at + 4)))) {
                continue;
            }
            return new int[]{u32(xml, at + 8), xml[at + 15] & 0xFF, u32(xml, at + 16)};
        }
        return null;
    }

    private static int extension(byte[] xml, int p) {
        if (p + 4 > xml.length) {
            return -1;
        }
        int nodeHeader = u16(xml, p + 2);
        if (nodeHeader < 16 || p + nodeHeader > xml.length) {
            return -1;
        }
        return p + nodeHeader;
    }

    private static String at(String[] strings, int index) {
        if (index < 0 || index >= strings.length || strings[index] == null) {
            return "";
        }
        return strings[index];
    }

    private static String utf16(byte[] xml, int off) {
        if (off + 2 > xml.length) {
            return "";
        }
        int len = u16(xml, off);
        int start = off + 2;
        if ((len & 0x8000) != 0) {
            if (off + 4 > xml.length) {
                return "";
            }
            len = ((len & 0x7FFF) << 16) | u16(xml, off + 2);
            start = off + 4;
        }
        int bytes = len * 2;
        if (len < 0 || start < 0 || start + bytes > xml.length) {
            return "";
        }
        return new String(xml, start, bytes, StandardCharsets.UTF_16LE);
    }

    private static String utf8(byte[] xml, int off) {
        int[] chars = utf8Len(xml, off);
        if (chars == null) {
            return "";
        }
        int[] bytes = utf8Len(xml, chars[1]);
        if (bytes == null || bytes[1] + bytes[0] > xml.length) {
            return "";
        }
        return new String(xml, bytes[1], bytes[0], StandardCharsets.UTF_8);
    }

    private static int[] utf8Len(byte[] xml, int off) {
        if (off >= xml.length) {
            return null;
        }
        int first = xml[off] & 0xFF;
        if ((first & 0x80) != 0) {
            if (off + 1 >= xml.length) {
                return null;
            }
            return new int[]{((first & 0x7F) << 8) | (xml[off + 1] & 0xFF), off + 2};
        }
        return new int[]{first, off + 1};
    }

    private static int u16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    private static int u32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }
}
