package com.filemanager.viewer3d;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * XpsParser — XPS / XNALara binary & ASCII mesh parser.
 *
 * Bug fixes (this version, cross-referenced with XpsLoader.gd / XpsViewer.gd):
 *   • CRITICAL tangent skip: was pos+=8 (2 floats), must be pos+=16 (4 floats)
 *     XpsLoader.gd: _f32();_f32();_f32();_f32() after each UV pair
 *   • fis.read(raw) replaced with DataInputStream.readFully() – large files
 *   • Texture filename: keep safe relative paths, fallback to basename only for absolute paths
 *   • Render group 14 moved to ALPHA_BLEND (matches ALPHA_GROUPS in XpsViewer.gd)
 *   • ASCII parser: bone section always read (no fragile regex guard)
 *
 * Coordinate system: XPS left-hand Y-up → OpenGL right-hand Y-up: z = -z
 * Face winding reversed: [a,b,c] → [a,c,b]
 */
public class XpsParser {

    private static final int XPS_MAGIC = 323232;

    // ── Parse result ──────────────────────────────────────────────────────────
    public static class ParseResult {
        public List<Model3DRenderer.ParsedMesh> meshes     = new ArrayList<>();
        public List<String>   meshNames    = new ArrayList<>();
        public List<String[]> meshTextures = new ArrayList<>();
        public List<BoneInfo> bones        = new ArrayList<>();
        public String error = null;
        public String info  = "";
        public int totalVerts = 0, totalTris = 0;
    }

    public static class BoneInfo {
        public int id, parentId;
        public String name;
        public float x, y, z;
        BoneInfo(int id, int pid, String n, float x, float y, float z) {
            this.id=id; this.parentId=pid; this.name=n; this.x=x; this.y=y; this.z=z;
        }
    }

    // ── Internal binary reader ────────────────────────────────────────────────
    private byte[] raw;
    private int    pos;

    // ═══════════════════════════════════════════════════════════════════════════
    // PUBLIC ENTRY POINT
    // ═══════════════════════════════════════════════════════════════════════════
    public ParseResult parse(File file) {
        ParseResult result = new ParseResult();
        try {
            String nameLower = file.getName().toLowerCase(Locale.ROOT);
            if (nameLower.endsWith(".ascii") || nameLower.endsWith(".mesh.ascii"))
                return parseAscii(file);

            // FIX: use readFully to guarantee complete file read
            raw = new byte[(int) file.length()];
            try (DataInputStream dis = new DataInputStream(new FileInputStream(file))) {
                dis.readFully(raw);
            }
            pos = 0;

            int mayMagic = (raw.length >= 4) ? readU32() : 0;
            pos = 0;
            return parseBin(mayMagic == XPS_MAGIC, result);
        } catch (Exception e) {
            result.error = "解析失败: " + e.getMessage();
        }
        return result;
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // BINARY PARSER
    // ═══════════════════════════════════════════════════════════════════════════
    private ParseResult parseBin(boolean hasHeader, ParseResult result) throws Exception {
        boolean hasTan = true;   // old format: tangent data interleaved with UV
        boolean hasVw  = false;  // variable bone-weight count (v >= 3.0)

        if (hasHeader) {
            int magic = readU32();
            if (magic != XPS_MAGIC) { result.error = "无效的 XPS magic"; return result; }
            int vMaj = readU16(), vMin = readU16();
            bstr();                 // xna_aral string (ignored)
            int sLen = readU32();   // settings block length in 4-byte words
            bstr(); bstr(); bstr(); // machineName, userName, filesString (ignored)
            skipWords(sLen);        // skip entire settings block
            hasTan = (vMin <= 12 && vMaj <= 2);
            hasVw  = (vMaj >= 3);
        }
        // else: .mesh headerless → hasTan=true, hasVw=false

        // Bones
        int boneCount = readU32();
        for (int bi = 0; bi < boneCount; bi++) {
            String boneName = bstr();
            int parentId    = readS16();
            float bx = readF32(), by = readF32(), bz = readF32();
            result.bones.add(new BoneInfo(bi, parentId, boneName, bx, by, -bz));
        }

        float[][] colorPalette = {
            {0.80f,0.78f,0.88f},{0.88f,0.75f,0.75f},{0.75f,0.88f,0.75f},
            {0.88f,0.88f,0.75f},{0.75f,0.88f,0.88f},{0.88f,0.75f,0.88f},
        };

        int meshCount = readU32();
        for (int mi = 0; mi < meshCount; mi++) {
            String meshName = bstr();
            int uvCount     = readU32();
            int texCount    = readU32();

            // FIX: preserve safe relative texture paths; strip only absolute paths
            String[] texFiles = new String[texCount];
            for (int ti = 0; ti < texCount; ti++) {
                texFiles[ti] = textureRef(bstr());
                readU32(); // uv_layer (ignored)
            }

            int vCount = readU32();
            float[] positions = new float[vCount * 3];
            float[] normals   = new float[vCount * 3];
            float[] uvs       = new float[vCount * 2];

            for (int vi = 0; vi < vCount; vi++) {
                // Position (flip Z: XPS left-hand → OpenGL right-hand)
                positions[vi*3  ] = readF32();
                positions[vi*3+1] = readF32();
                positions[vi*3+2] = -readF32();
                // Normal (flip Z)
                normals[vi*3  ] = readF32();
                normals[vi*3+1] = readF32();
                normals[vi*3+2] = -readF32();
                // RGBA vertex color (skip all 4 bytes)
                pos += 4;
                // UV layers
                for (int ui = 0; ui < uvCount; ui++) {
                    float u = readF32(), v = readF32();
                    if (ui == 0) { uvs[vi*2] = u; uvs[vi*2+1] = v; }
                    // FIX: tangent = 4 floats = 16 bytes (was incorrectly 8 bytes / 2 floats)
                    if (hasTan) pos += 16;
                }
                // Bone weights
                if (boneCount > 0) {
                    if (hasVw) {
                        int wc = readS16();
                        pos += wc * 2; // bone indices (s16 each)
                        pos += wc * 4; // bone weights (f32 each)
                    } else {
                        pos += 4 * 2 + 4 * 4; // 4×s16 indices + 4×f32 weights
                    }
                }
            }

            int faceCount = readU32();
            int[] indices  = new int[faceCount * 3];
            for (int fi = 0; fi < faceCount; fi++) {
                int a = readU32(), b = readU32(), c = readU32();
                // Flip winding: [a,b,c] → [a,c,b] (XPS left-hand → OpenGL right-hand)
                indices[fi*3  ] = a;
                indices[fi*3+1] = c;
                indices[fi*3+2] = b;
            }

            Model3DRenderer.ParsedMesh pm = new Model3DRenderer.ParsedMesh(
                    positions, normals, uvs, indices, meshName);
            float[] col = colorPalette[mi % colorPalette.length];
            pm.colorR = col[0]; pm.colorG = col[1]; pm.colorB = col[2];
            pm.alphaMode = xpsAlphaMode(meshName);
            result.meshes.add(pm);
            result.meshNames.add(meshName);
            result.meshTextures.add(texFiles);
            result.totalVerts += vCount;
            result.totalTris  += faceCount;
        }

        result.info = String.format("网格: %d  顶点: %d  三角面: %d  骨骼: %d",
                result.meshes.size(), result.totalVerts, result.totalTris, result.bones.size());
        return result;
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // ASCII PARSER
    // ═══════════════════════════════════════════════════════════════════════════
    private ParseResult parseAscii(File file) throws Exception {
        ParseResult result = new ParseResult();
        List<String> lines = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), "ISO-8859-1"))) {
            String line;
            while ((line = br.readLine()) != null) {
                // Strip inline comments, skip blank lines
                int ci = line.indexOf('#');
                if (ci >= 0) line = line.substring(0, ci);
                line = line.trim();
                if (!line.isEmpty()) lines.add(line);
            }
        }
        int idx = 0;

        // Bone count (always present, even if 0)
        int boneCount = 0;
        if (idx < lines.size()) {
            try { boneCount = Integer.parseInt(lines.get(idx).trim()); idx++; }
            catch (NumberFormatException ignored) {}
        }
        for (int bi = 0; bi < boneCount && idx + 2 < lines.size(); bi++) {
            String boneName = lines.get(idx++);
            int parentId    = parseInt(lines.get(idx++));
            String[] ps     = lines.get(idx++).split("\\s+");
            float bx = ps.length>0?parseFloat(ps[0]):0;
            float by = ps.length>1?parseFloat(ps[1]):0;
            float bz = ps.length>2?-parseFloat(ps[2]):0;
            result.bones.add(new BoneInfo(bi, parentId, boneName, bx, by, bz));
        }

        if (idx >= lines.size()) { result.error = "文件为空"; return result; }
        int meshCount = parseInt(lines.get(idx++));

        float[][] colorPalette = {
            {0.80f,0.78f,0.88f},{0.88f,0.75f,0.75f},{0.75f,0.88f,0.75f},
            {0.88f,0.88f,0.75f},{0.75f,0.88f,0.88f},{0.88f,0.75f,0.88f},
        };

        for (int mi = 0; mi < meshCount && idx < lines.size(); mi++) {
            String meshName = lines.get(idx++);
            int uvCount = parseInt(lines.get(idx++));
            int texCount = parseInt(lines.get(idx++));

            // FIX: preserve safe relative texture paths; strip only absolute paths
            String[] texFiles = new String[texCount];
            for (int ti = 0; ti < texCount; ti++) {
                texFiles[ti] = textureRef(lines.get(idx++));
                idx++; // uv_layer
            }

            int vCount = parseInt(lines.get(idx++));
            float[] positions = new float[vCount * 3];
            float[] normals   = new float[vCount * 3];
            float[] uvs       = new float[vCount * 2];

            for (int vi = 0; vi < vCount && idx < lines.size(); vi++) {
                // Position
                String[] ps = lines.get(idx++).split("\\s+");
                positions[vi*3  ] = ps.length>0?parseFloat(ps[0]):0;
                positions[vi*3+1] = ps.length>1?parseFloat(ps[1]):0;
                positions[vi*3+2] = ps.length>2?-parseFloat(ps[2]):0;
                // Normal
                String[] ns = lines.get(idx++).split("\\s+");
                normals[vi*3  ] = ns.length>0?parseFloat(ns[0]):0;
                normals[vi*3+1] = ns.length>1?parseFloat(ns[1]):0;
                normals[vi*3+2] = ns.length>2?-parseFloat(ns[2]):0;
                // Vertex color (skip)
                idx++;
                // UV layers
                for (int ui = 0; ui < uvCount; ui++) {
                    String[] uv = lines.get(idx++).split("\\s+");
                    if (ui == 0) {
                        uvs[vi*2  ] = uv.length>0?parseFloat(uv[0]):0;
                        uvs[vi*2+1] = uv.length>1?parseFloat(uv[1]):0;
                    }
                }
                // Bone data (always 2 lines: indices + weights)
                if (boneCount > 0) { idx++; idx++; }
            }

            int faceCount = parseInt(lines.get(idx++));
            int[] indices  = new int[faceCount * 3];
            for (int fi = 0; fi < faceCount && idx < lines.size(); fi++) {
                String[] fs = lines.get(idx++).split("\\s+");
                int a = fs.length>0?parseInt(fs[0]):0;
                int b = fs.length>1?parseInt(fs[1]):0;
                int c = fs.length>2?parseInt(fs[2]):0;
                indices[fi*3  ] = a;
                indices[fi*3+1] = c; // swap b↔c → right-hand winding
                indices[fi*3+2] = b;
            }

            Model3DRenderer.ParsedMesh pm = new Model3DRenderer.ParsedMesh(
                    positions, normals, uvs, indices, meshName);
            float[] col = colorPalette[mi % colorPalette.length];
            pm.colorR = col[0]; pm.colorG = col[1]; pm.colorB = col[2];
            pm.alphaMode = xpsAlphaMode(meshName);
            result.meshes.add(pm);
            result.meshNames.add(meshName);
            result.meshTextures.add(texFiles);
            result.totalVerts += vCount;
            result.totalTris  += faceCount;
        }

        result.info = String.format("网格: %d  顶点: %d  三角面: %d  骨骼: %d",
                result.meshes.size(), result.totalVerts, result.totalTris, result.bones.size());
        return result;
    }

    // ── XPS Alpha mode (cross-ref: XpsViewer.gd ALPHA_GROUPS) ────────────────
    // XpsViewer.gd ALPHA_GROUPS = [6,7,8,14,18,19,22,24,25,26,27,28,29,30,37,38,39,40]
    // All ALPHA_GROUPS members use TRANSPARENCY_ALPHA (blend) in the GDScript.
    // Group 14 (hair/eyelashes) is included → BLEND (matches GDScript behaviour).
    private static final Set<Integer> ALPHA_BLEND_GROUPS =
        new HashSet<>(Arrays.asList(6,7,8,14,18,19,22,24,25,26,27,28,29,30,37,38,39,40));

    private static int xpsAlphaMode(String meshName) {
        // XPS mesh names: "RenderGroup_N_name" or "N name" (number at start)
        java.util.regex.Matcher m =
            java.util.regex.Pattern.compile("(?:^|[_ ])(\\d+)").matcher(meshName);
        while (m.find()) {
            try {
                int g = Integer.parseInt(m.group(1));
                if (ALPHA_BLEND_GROUPS.contains(g))
                    return Model3DRenderer.ParsedMesh.ALPHA_BLEND;
            } catch (NumberFormatException ignored) {}
        }
        // Keyword fallback
        String l = meshName.toLowerCase(Locale.ROOT);
        if (l.contains("alpha") || l.contains("transparent") || l.contains("transp"))
            return Model3DRenderer.ParsedMesh.ALPHA_BLEND;
        return Model3DRenderer.ParsedMesh.ALPHA_OPAQUE;
    }

    // ── Helpers ───────────────────────────────────────────────────────────────
    private static String textureRef(String path) {
        if (path == null || path.isEmpty()) return path;
        String p = path.trim().replace('\\', '/');
        if (p.matches("^[A-Za-z]:/.*") || p.startsWith("/")) {
            int slash = p.lastIndexOf('/');
            return slash >= 0 ? p.substring(slash + 1) : p;
        }
        while (p.startsWith("../")) p = p.substring(3);
        while (p.startsWith("./")) p = p.substring(2);
        return p;
    }

    private static int   parseInt(String s)   { try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 0; } }
    private static float parseFloat(String s) { try { return Float.parseFloat(s.trim()); } catch (Exception e) { return 0f; } }

    // ── Binary read helpers ───────────────────────────────────────────────────
    private int readU8()  { return (pos < raw.length) ? raw[pos++] & 0xFF : 0; }
    private int readU16() {
        if (pos+2 > raw.length) return 0;
        int v = (raw[pos]&0xFF)|((raw[pos+1]&0xFF)<<8); pos+=2; return v;
    }
    private int readS16() { int v = readU16(); return (v < 32768) ? v : v - 65536; }
    private int readU32() {
        if (pos+4 > raw.length) return 0;
        int v=(raw[pos]&0xFF)|((raw[pos+1]&0xFF)<<8)|((raw[pos+2]&0xFF)<<16)|((raw[pos+3]&0xFF)<<24);
        pos+=4; return v;
    }
    private float readF32() { return Float.intBitsToFloat(readU32()); }
    private void  skipWords(int n) { pos += n * 4; }

    /**
     * XPS variable-length string.
     * GDScript: l1=_u8(); l2=_u8() if l1>=128 else 0; n=(l1%128)+l2*128
     */
    private String bstr() {
        int l1 = readU8();
        int l2 = (l1 >= 128) ? readU8() : 0;
        int len = (l1 % 128) + l2 * 128;
        if (len <= 0) return "";
        if (pos + len > raw.length) len = raw.length - pos;
        byte[] buf = new byte[len];
        System.arraycopy(raw, pos, buf, 0, len);
        pos += len;
        try { return new String(buf, "ISO-8859-1"); }
        catch (Exception e) { return new String(buf); }
    }
}
