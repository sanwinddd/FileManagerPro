package com.filemanager.utils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class AndroidResDecoder {
    private static final int RES_STRING_POOL_TYPE = 0x0001;
    private static final int RES_TABLE_TYPE = 0x0002;
    private static final int RES_XML_TYPE = 0x0003;
    private static final int RES_XML_START_NAMESPACE_TYPE = 0x0100;
    private static final int RES_XML_END_NAMESPACE_TYPE = 0x0101;
    private static final int RES_XML_START_ELEMENT_TYPE = 0x0102;
    private static final int RES_XML_END_ELEMENT_TYPE = 0x0103;
    private static final int RES_XML_CDATA_TYPE = 0x0104;
    private static final int RES_XML_RESOURCE_MAP_TYPE = 0x0180;

    private AndroidResDecoder() {
    }

    public static boolean isBinaryXml(byte[] data) {
        return data != null && data.length >= 8 && readU16(data, 0) == RES_XML_TYPE;
    }

    public static String decodeBinaryXml(byte[] data) throws IOException {
        if (!isBinaryXml(data)) {
            return new String(data, StandardCharsets.UTF_8);
        }
        StringPool pool = null;
        int[] resourceMap = null;
        List<NamespaceFrame> namespaces = new ArrayList<>();
        StringBuilder out = new StringBuilder();
        out.append("<!-- Decompiled from Android binary XML -->\n");
        int offset = readU16(data, 2);
        int depth = 0;
        while (offset + 8 <= data.length) {
            int type = readU16(data, offset);
            int headerSize = readU16(data, offset + 2);
            int chunkSize = readU32(data, offset + 4);
            if (headerSize < 8 || chunkSize < headerSize || offset + chunkSize > data.length) {
                throw new IOException("Invalid XML chunk at 0x" + Integer.toHexString(offset));
            }
            if (type == RES_STRING_POOL_TYPE) {
                pool = parseStringPool(data, offset);
            } else if (type == RES_XML_RESOURCE_MAP_TYPE) {
                int count = (chunkSize - headerSize) / 4;
                resourceMap = new int[count];
                for (int i = 0; i < count; i++) {
                    resourceMap[i] = readU32(data, offset + headerSize + (i * 4));
                }
            } else if (type == RES_XML_START_NAMESPACE_TYPE) {
                int prefix = readU32(data, offset + 16);
                int uri = readU32(data, offset + 20);
                namespaces.add(new NamespaceFrame(prefix, uri));
            } else if (type == RES_XML_END_NAMESPACE_TYPE) {
                if (!namespaces.isEmpty()) {
                    namespaces.remove(namespaces.size() - 1);
                }
            } else if (type == RES_XML_START_ELEMENT_TYPE) {
                if (pool == null) {
                    throw new IOException("Missing XML string pool");
                }
                int ns = readU32(data, offset + 16);
                int name = readU32(data, offset + 20);
                int attributeStart = readU16(data, offset + 24);
                int attributeSize = readU16(data, offset + 26);
                int attributeCount = readU16(data, offset + 28);
                indent(out, depth);
                String tagName = qualifyName(pool, ns, name);
                out.append('<').append(tagName);
                if (depth == 0) {
                    for (NamespaceFrame frame : namespaces) {
                        String prefixName = safeString(pool, frame.prefixIndex);
                        String uriName = safeString(pool, frame.uriIndex);
                        if (!uriName.isEmpty()) {
                            out.append(' ')
                                    .append(prefixName.isEmpty() ? "xmlns" : "xmlns:" + prefixName)
                                    .append("=\"")
                                    .append(escapeXml(uriName))
                                    .append('"');
                        }
                    }
                }
                int attrOffset = offset + attributeStart;
                for (int i = 0; i < attributeCount; i++) {
                    int base = attrOffset + (i * attributeSize);
                    if (base + 20 > offset + chunkSize) break;
                    int attrNs = readU32(data, base);
                    int attrName = readU32(data, base + 4);
                    int rawValue = readU32(data, base + 8);
                    int valueType = data[base + 15] & 0xFF;
                    int valueData = readU32(data, base + 16);
                    String attrLabel = qualifyName(pool, attrNs, attrName);
                    if (attrLabel.startsWith("@res/") && resourceMap != null && attrName >= 0 && attrName < resourceMap.length) {
                        attrLabel = "@0x" + Integer.toHexString(resourceMap[attrName]);
                    }
                    String value = rawValue >= 0 ? safeString(pool, rawValue) : formatTypedValue(pool, valueType, valueData);
                    out.append(' ')
                            .append(attrLabel)
                            .append("=\"")
                            .append(escapeXml(value))
                            .append('"');
                }
                out.append(">\n");
                depth++;
            } else if (type == RES_XML_END_ELEMENT_TYPE) {
                if (pool == null) {
                    throw new IOException("Missing XML string pool");
                }
                depth = Math.max(0, depth - 1);
                int ns = readU32(data, offset + 16);
                int name = readU32(data, offset + 20);
                indent(out, depth);
                out.append("</").append(qualifyName(pool, ns, name)).append(">\n");
            } else if (type == RES_XML_CDATA_TYPE) {
                if (pool == null) {
                    throw new IOException("Missing XML string pool");
                }
                int dataIndex = readU32(data, offset + 16);
                indent(out, depth);
                out.append(escapeXml(safeString(pool, dataIndex))).append('\n');
            }
            offset += chunkSize;
        }
        return out.toString().trim();
    }

    /** Parse with default limit of 400 strings per pool. */
    public static ArscTable parseArsc(byte[] data) throws IOException {
        return parseArsc(data, 400);
    }

    /**
     * Parse resources.arsc.
     * @param limit Max editable strings per pool. 0 or negative = no cap.
     */
    public static ArscTable parseArsc(byte[] data, int limit) throws IOException {
        if (data == null || data.length < 12 || readU16(data, 0) != RES_TABLE_TYPE) {
            throw new IOException("Not a valid resources.arsc file");
        }
        ArscTable table = new ArscTable();
        table.packageCount = readU32(data, 8);
        int offset = readU16(data, 2);
        while (offset + 8 <= data.length) {
            int type = readU16(data, offset);
            int headerSize = readU16(data, offset + 2);
            int chunkSize = readU32(data, offset + 4);
            if (headerSize < 8 || chunkSize < headerSize || offset + chunkSize > data.length) {
                break;
            }
            table.chunkCount++;
            if (type == RES_STRING_POOL_TYPE) {
                table.pools.add(parseStringPool(data, offset));
            }
            offset += chunkSize;
        }
        for (int poolIndex = 0; poolIndex < table.pools.size(); poolIndex++) {
            StringPool pool = table.pools.get(poolIndex);
            int cap = (limit <= 0) ? pool.strings.size() : Math.min(pool.strings.size(), limit);
            for (int i = 0; i < cap; i++) {
                StringPoolEntry entry = pool.entries.get(i);
                String value = pool.strings.get(i);
                if (value == null || value.trim().isEmpty()) continue;
                table.strings.add(new ArscStringEntry(poolIndex, i, value, entry));
            }
        }
        return table;
    }

    public static void replaceArscString(byte[] data, ArscStringEntry entry, String newValue) throws IOException {
        if (entry == null || entry.meta == null) {
            throw new IOException("Invalid ARSC string entry");
        }
        byte[] encoded = entry.meta.utf8
                ? newValue.getBytes(StandardCharsets.UTF_8)
                : newValue.getBytes(StandardCharsets.UTF_16LE);
        byte[] charLenBytes = entry.meta.utf8
                ? encodeUtf8Length(newValue.length())
                : encodeUtf16Length(newValue.length());
        byte[] byteLenBytes = entry.meta.utf8
                ? encodeUtf8Length(encoded.length)
                : new byte[0];
        int terminator = entry.meta.utf8 ? 1 : 2;
        int newSpan = charLenBytes.length + byteLenBytes.length + encoded.length + terminator;
        if (charLenBytes.length != entry.meta.charLenFieldSize) {
            throw new IOException("新字符串长度编码超出当前条目可容纳范围");
        }
        if (byteLenBytes.length != entry.meta.byteLenFieldSize) {
            throw new IOException("新字符串字节长度编码超出当前条目可容纳范围");
        }
        if (newSpan > entry.meta.totalSpan) {
            throw new IOException("新字符串过长，当前实现仅支持不扩容覆盖");
        }
        int cursor = entry.meta.absoluteOffset;
        writeBytes(data, cursor, charLenBytes);
        cursor += charLenBytes.length;
        if (entry.meta.utf8) {
            writeBytes(data, cursor, byteLenBytes);
            cursor += byteLenBytes.length;
        }
        writeBytes(data, cursor, encoded);
        cursor += encoded.length;
        for (int i = 0; i < terminator; i++) {
            data[cursor++] = 0;
        }
        while (cursor < entry.meta.absoluteOffset + entry.meta.totalSpan) {
            data[cursor++] = 0;
        }
    }

    private static String formatTypedValue(StringPool pool, int type, int data) {
        switch (type) {
            case 0x03:
                return safeString(pool, data);
            case 0x01:
                return "@" + formatResId(data);
            case 0x02:
                return "?" + formatResId(data);
            case 0x10:
                return Integer.toString(data);
            case 0x11:
                return "0x" + Integer.toHexString(data);
            case 0x12:
                return data != 0 ? "true" : "false";
            case 0x1c:
            case 0x1d:
            case 0x1e:
            case 0x1f:
                return String.format(Locale.US, "#%08X", data);
            default:
                return "{" + typeName(type) + ":" + formatResId(data) + "}";
        }
    }

    private static String formatResId(int value) {
        return String.format(Locale.US, "0x%08X", value);
    }

    private static String typeName(int type) {
        switch (type) {
            case 0x03: return "string";
            case 0x01: return "ref";
            case 0x02: return "attr";
            case 0x10: return "int";
            case 0x11: return "hex";
            case 0x12: return "bool";
            case 0x1c:
            case 0x1d:
            case 0x1e:
            case 0x1f:
                return "color";
            default:
                return "type_" + Integer.toHexString(type);
        }
    }

    private static String qualifyName(StringPool pool, int nsIndex, int nameIndex) {
        String name = safeString(pool, nameIndex);
        if (name.isEmpty()) return "@res/" + nameIndex;
        String ns = safeString(pool, nsIndex);
        if ("http://schemas.android.com/apk/res/android".equals(ns)) {
            return "android:" + name;
        }
        return name;
    }

    private static void indent(StringBuilder out, int depth) {
        for (int i = 0; i < depth; i++) out.append("    ");
    }

    private static String escapeXml(String text) {
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static StringPool parseStringPool(byte[] data, int offset) throws IOException {
        int type = readU16(data, offset);
        int headerSize = readU16(data, offset + 2);
        int chunkSize = readU32(data, offset + 4);
        if (type != RES_STRING_POOL_TYPE || headerSize < 28 || offset + chunkSize > data.length) {
            throw new IOException("Invalid string pool at 0x" + Integer.toHexString(offset));
        }
        int stringCount = readU32(data, offset + 8);
        int styleCount = readU32(data, offset + 12);
        int flags = readU32(data, offset + 16);
        int stringsStart = readU32(data, offset + 20);
        int stylesStart = readU32(data, offset + 24);
        boolean utf8 = (flags & 0x100) != 0;

        StringPool pool = new StringPool();
        pool.offset = offset;
        pool.chunkSize = chunkSize;
        pool.stringCount = stringCount;
        pool.styleCount = styleCount;
        pool.utf8 = utf8;
        int offsetsBase = offset + headerSize;
        int stringsBase = offset + stringsStart;
        int stringsEnd = stylesStart != 0 ? offset + stylesStart : offset + chunkSize;
        for (int i = 0; i < stringCount; i++) {
            int stringOffset = readU32(data, offsetsBase + (i * 4));
            int absolute = stringsBase + stringOffset;
            ParseStringResult parsed = utf8
                    ? decodeUtf8String(data, absolute, stringsEnd)
                    : decodeUtf16String(data, absolute, stringsEnd);
            pool.strings.add(parsed.value);
            pool.entries.add(new StringPoolEntry(absolute, parsed.totalSpan, parsed.charLenFieldSize, parsed.byteLenFieldSize, utf8));
        }
        return pool;
    }

    private static ParseStringResult decodeUtf8String(byte[] data, int absolute, int stringsEnd) throws IOException {
        IntRef cursor = new IntRef(absolute);
        LengthInfo charLen = decodeUtf8Length(data, cursor);
        LengthInfo byteLen = decodeUtf8Length(data, cursor);
        if (cursor.value + byteLen.value > stringsEnd) {
            throw new IOException("Corrupt UTF-8 string pool");
        }
        String value = new String(data, cursor.value, byteLen.value, StandardCharsets.UTF_8);
        int end = cursor.value + byteLen.value + 1;
        return new ParseStringResult(value, end - absolute, charLen.encodedSize, byteLen.encodedSize);
    }

    private static ParseStringResult decodeUtf16String(byte[] data, int absolute, int stringsEnd) throws IOException {
        IntRef cursor = new IntRef(absolute);
        LengthInfo charLen = decodeUtf16Length(data, cursor);
        int byteLen = charLen.value * 2;
        if (cursor.value + byteLen > stringsEnd) {
            throw new IOException("Corrupt UTF-16 string pool");
        }
        String value = new String(data, cursor.value, byteLen, StandardCharsets.UTF_16LE);
        int end = cursor.value + byteLen + 2;
        return new ParseStringResult(value, end - absolute, charLen.encodedSize, 0);
    }

    private static LengthInfo decodeUtf8Length(byte[] data, IntRef cursor) throws IOException {
        if (cursor.value >= data.length) throw new IOException("Unexpected EOF");
        int first = data[cursor.value++] & 0xFF;
        if ((first & 0x80) == 0) {
            return new LengthInfo(first, 1);
        }
        if (cursor.value >= data.length) throw new IOException("Unexpected EOF");
        int second = data[cursor.value++] & 0xFF;
        return new LengthInfo(((first & 0x7F) << 8) | second, 2);
    }

    private static LengthInfo decodeUtf16Length(byte[] data, IntRef cursor) throws IOException {
        if (cursor.value + 1 >= data.length) throw new IOException("Unexpected EOF");
        int first = readU16(data, cursor.value);
        cursor.value += 2;
        if ((first & 0x8000) == 0) {
            return new LengthInfo(first, 2);
        }
        if (cursor.value + 1 >= data.length) throw new IOException("Unexpected EOF");
        int second = readU16(data, cursor.value);
        cursor.value += 2;
        return new LengthInfo(((first & 0x7FFF) << 16) | second, 4);
    }

    private static byte[] encodeUtf8Length(int value) {
        if (value < 0x80) return new byte[]{(byte) value};
        return new byte[]{(byte) (((value >> 8) & 0x7F) | 0x80), (byte) (value & 0xFF)};
    }

    private static byte[] encodeUtf16Length(int value) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (value < 0x8000) {
            out.write(value & 0xFF);
            out.write((value >> 8) & 0xFF);
        } else {
            int high = ((value >> 16) & 0x7FFF) | 0x8000;
            int low = value & 0xFFFF;
            out.write(high & 0xFF);
            out.write((high >> 8) & 0xFF);
            out.write(low & 0xFF);
            out.write((low >> 8) & 0xFF);
        }
        return out.toByteArray();
    }

    private static void writeBytes(byte[] data, int offset, byte[] value) {
        System.arraycopy(value, 0, data, offset, value.length);
    }

    private static String safeString(StringPool pool, int index) {
        if (pool == null || index < 0 || index >= pool.strings.size()) return "";
        String value = pool.strings.get(index);
        return value == null ? "" : value;
    }

    private static int readU16(byte[] data, int offset) {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8);
    }

    private static int readU32(byte[] data, int offset) {
        return (data[offset] & 0xFF)
                | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16)
                | ((data[offset + 3] & 0xFF) << 24);
    }

    public static final class ArscTable {
        public int packageCount;
        public int chunkCount;
        public final List<StringPool> pools = new ArrayList<>();
        public final List<ArscStringEntry> strings = new ArrayList<>();
    }

    public static final class ArscStringEntry {
        public final int poolIndex;
        public final int stringIndex;
        public final String value;
        private final StringPoolEntry meta;

        private ArscStringEntry(int poolIndex, int stringIndex, String value, StringPoolEntry meta) {
            this.poolIndex = poolIndex;
            this.stringIndex = stringIndex;
            this.value = value;
            this.meta = meta;
        }
    }

    public static final class StringPool {
        public int offset;
        public int chunkSize;
        public int stringCount;
        public int styleCount;
        public boolean utf8;
        public final List<String> strings = new ArrayList<>();
        public final List<StringPoolEntry> entries = new ArrayList<>();
    }

    private static final class StringPoolEntry {
        final int absoluteOffset;
        final int totalSpan;
        final int charLenFieldSize;
        final int byteLenFieldSize;
        final boolean utf8;

        StringPoolEntry(int absoluteOffset, int totalSpan, int charLenFieldSize, int byteLenFieldSize, boolean utf8) {
            this.absoluteOffset = absoluteOffset;
            this.totalSpan = totalSpan;
            this.charLenFieldSize = charLenFieldSize;
            this.byteLenFieldSize = byteLenFieldSize;
            this.utf8 = utf8;
        }
    }

    private static final class ParseStringResult {
        final String value;
        final int totalSpan;
        final int charLenFieldSize;
        final int byteLenFieldSize;

        ParseStringResult(String value, int totalSpan, int charLenFieldSize, int byteLenFieldSize) {
            this.value = value;
            this.totalSpan = totalSpan;
            this.charLenFieldSize = charLenFieldSize;
            this.byteLenFieldSize = byteLenFieldSize;
        }
    }

    private static final class IntRef {
        int value;

        IntRef(int value) {
            this.value = value;
        }
    }

    private static final class LengthInfo {
        final int value;
        final int encodedSize;

        LengthInfo(int value, int encodedSize) {
            this.value = value;
            this.encodedSize = encodedSize;
        }
    }

    private static final class NamespaceFrame {
        final int prefixIndex;
        final int uriIndex;

        NamespaceFrame(int prefixIndex, int uriIndex) {
            this.prefixIndex = prefixIndex;
            this.uriIndex = uriIndex;
        }
    }
}
