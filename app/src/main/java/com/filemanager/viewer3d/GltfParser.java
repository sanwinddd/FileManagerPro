package com.filemanager.viewer3d;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.*;

import java.io.*;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * GltfParser — Binary GLB / JSON GLTF 解析器
 *
 * 修复（此版本）：
 *   • 纹理共享 Bug：多个 Mesh 共享同一图片时，使用 imageIndex + imageBytes 延迟解码，
 *     由 Model3DRenderer 统一管理 GPU texId，彻底避免 Bitmap 提前回收导致的错误纹理
 *   • KHR_texture_transform / texCoord 支持：修复贴图使用错误 UV 层、偏移或缩放
 *   • baseColorFactor 支持：无贴图时正确读取材质 RGBA 颜色
 *   • alphaMode 细化：alphaCutoff 支持；BLEND 材质仅在 baseColorFactor.a < 1 或有
 *     透明贴图时才升级为 BLEND，否则保持 OPAQUE，避免皮肤误判为透明
 *   • byteStride 正确处理
 *   • readFully 防大文件截断
 */
public class GltfParser {

    // ── GLB chunk magic ───────────────────────────────────────────────────────
    private static final int GLB_MAGIC  = 0x46546C67;
    private static final int CHUNK_JSON = 0x4E4F534A;
    private static final int CHUNK_BIN  = 0x004E4942;

    // ── Accessor component types ──────────────────────────────────────────────
    private static final int CT_FLOAT  = 5126;
    private static final int CT_UINT   = 5125;
    private static final int CT_USHORT = 5123;
    private static final int CT_SHORT  = 5122;
    private static final int CT_UBYTE  = 5121;
    private static final int CT_BYTE   = 5120;

    private static final Map<String, Integer> TYPE_COUNT = new HashMap<>();
    static {
        TYPE_COUNT.put("SCALAR", 1); TYPE_COUNT.put("VEC2", 2);
        TYPE_COUNT.put("VEC3",   3); TYPE_COUNT.put("VEC4", 4);
        TYPE_COUNT.put("MAT2",   4); TYPE_COUNT.put("MAT3", 9);
        TYPE_COUNT.put("MAT4",  16);
    }

    // ── State ─────────────────────────────────────────────────────────────────
    private byte[]     glbBin;
    private JSONObject root;
    private byte[]     rawFile;
    private String     baseDir;

    // ── 全局图片字节缓存（imgIdx → 原始图片字节），解码推迟到 GL 线程 ─────────
    // 改为 ParseResult 级别，由 Model3DRenderer 统一上传并缓存 GPU texId
    private Map<Integer, byte[]> imgBytesCache = new HashMap<>();

    // ── Public result ─────────────────────────────────────────────────────────
    public static class ParseResult {
        public List<Model3DRenderer.ParsedMesh> meshes = new ArrayList<>();
        /** 全局图片字节表，供 Model3DRenderer 去重上传 GPU 纹理 */
        public Map<Integer, byte[]> imageBytes = new HashMap<>();
        public String error = null;
        public int totalVertices  = 0;
        public int totalTriangles = 0;
    }

    // ═══════════════════════════════════════════════════════════════════════════
    public ParseResult parse(File file) {
        ParseResult result = new ParseResult();
        baseDir = file.getParent();
        try {
            rawFile = readBytes(file);
            boolean isGlb = (rawFile.length >= 4 && readLE32(rawFile, 0) == GLB_MAGIC);
            result = isGlb ? parseGlb() : parseGltfJson();
        } catch (Exception e) {
            result.error = "解析失败: " + e.getMessage();
        }
        return result;
    }

    // ═══════════════════════════════════════════════════════════════════════════
    private ParseResult parseGlb() throws Exception {
        if (rawFile.length < 12) throw new Exception("GLB 文件太小");
        int c0Len  = readLE32(rawFile, 12);
        int c0Type = readLE32(rawFile, 16);
        byte[] jsonBytes = new byte[c0Len];
        System.arraycopy(rawFile, 20, jsonBytes, 0, c0Len);
        root = new JSONObject(new String(jsonBytes, StandardCharsets.UTF_8).trim());

        int c1Start = 20 + c0Len;
        if (c1Start + 8 <= rawFile.length) {
            int c1Len  = readLE32(rawFile, c1Start);
            int c1Type = readLE32(rawFile, c1Start + 4);
            if (c1Type == CHUNK_BIN && c1Start + 8 + c1Len <= rawFile.length) {
                glbBin = new byte[c1Len];
                System.arraycopy(rawFile, c1Start + 8, glbBin, 0, c1Len);
            }
        }
        return extractMeshes();
    }

    private ParseResult parseGltfJson() throws Exception {
        root = new JSONObject(new String(rawFile, StandardCharsets.UTF_8));
        return extractMeshes();
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // 核心网格提取
    // ═══════════════════════════════════════════════════════════════════════════
    private ParseResult extractMeshes() throws Exception {
        ParseResult result = new ParseResult();
        imgBytesCache.clear();

        JSONArray meshArray = root.optJSONArray("meshes");
        if (meshArray == null || meshArray.length() == 0) {
            result.error = "未找到网格数据";
            return result;
        }

        float[][] fallbackColors = {
            {0.80f,0.75f,0.85f},{0.85f,0.75f,0.75f},{0.75f,0.85f,0.75f},
            {0.85f,0.85f,0.75f},{0.75f,0.85f,0.85f},{0.85f,0.75f,0.85f},
        };

        for (int mi = 0; mi < meshArray.length(); mi++) {
            JSONObject meshObj  = meshArray.getJSONObject(mi);
            String     meshName = meshObj.optString("name", "Mesh_" + mi);
            JSONArray  prims    = meshObj.optJSONArray("primitives");
            if (prims == null) continue;

            for (int pi = 0; pi < prims.length(); pi++) {
                JSONObject prim  = prims.getJSONObject(pi);
                JSONObject attrs = prim.optJSONObject("attributes");
                if (attrs == null) continue;
                if (!attrs.has("POSITION")) continue;

                // ── 几何数据 ─────────────────────────────────────────────────
                float[] positions = readFloatAccessor(attrs.getInt("POSITION"));
                if (positions == null || positions.length == 0) continue;

                float[] normals = null;
                if (attrs.has("NORMAL")) {
                    try { normals = readFloatAccessor(attrs.getInt("NORMAL")); }
                    catch (Exception ignored) {}
                }

                float[] uvs = null;

                // ── 索引 ─────────────────────────────────────────────────────
                int[] indices = null;
                if (prim.has("indices")) {
                    try { indices = readIndexAccessor(prim.getInt("indices")); }
                    catch (Exception ignored) {}
                }
                if (indices == null) {
                    int vc = positions.length / 3;
                    indices = new int[vc];
                    for (int i = 0; i < vc; i++) indices[i] = i;
                }

                // FIX: 法线在索引确定后计算
                if (normals == null || normals.length < (positions.length / 3) * 3)
                    normals = Model3DRenderer.computeSmoothNormals(positions, indices);

                // ── 材质解析 ─────────────────────────────────────────────────
                int    alphaMode   = Model3DRenderer.ParsedMesh.ALPHA_OPAQUE;
                float  alphaCutoff = 0.5f;
                int    imageIdx    = -1;
                float  cr = -1, cg = -1, cb = -1, ca = 1.0f;
                int    texCoordSet = 0;
                int    texMinFilter = 9987; // GL_LINEAR_MIPMAP_LINEAR
                int    texMagFilter = 9729; // GL_LINEAR
                int    texWrapS = 10497;    // GL_REPEAT
                int    texWrapT = 10497;    // GL_REPEAT
                boolean hasUvTransform = false;
                float uvOffsetX = 0f, uvOffsetY = 0f;
                float uvScaleX = 1f, uvScaleY = 1f;
                float uvRotation = 0f;

                if (prim.has("material")) {
                    JSONArray mats = root.optJSONArray("materials");
                    int matIdx     = prim.getInt("material");
                    if (mats != null && matIdx < mats.length()) {
                        JSONObject mat = mats.getJSONObject(matIdx);

                        // alphaMode + alphaCutoff
                        String am = mat.optString("alphaMode", "OPAQUE");
                        if      ("BLEND".equals(am)) alphaMode = Model3DRenderer.ParsedMesh.ALPHA_BLEND;
                        else if ("MASK" .equals(am)) alphaMode = Model3DRenderer.ParsedMesh.ALPHA_CUTOUT;
                        alphaCutoff = (float) mat.optDouble("alphaCutoff", 0.5);

                        JSONObject pbr = mat.optJSONObject("pbrMetallicRoughness");
                        if (pbr != null) {
                            // baseColorFactor: [R, G, B, A], defaults to [1,1,1,1]
                            JSONArray bcf = pbr.optJSONArray("baseColorFactor");
                            if (bcf != null && bcf.length() >= 3) {
                                cr = (float) bcf.getDouble(0);
                                cg = (float) bcf.getDouble(1);
                                cb = (float) bcf.getDouble(2);
                                ca = bcf.length() >= 4 ? (float) bcf.getDouble(3) : 1.0f;
                            }
                            // 如果 BLEND 但 baseColorFactor.a == 1 且无贴图透明通道
                            // → 降级为 OPAQUE，避免皮肤/布料被错误放入透明 pass
                            if (alphaMode == Model3DRenderer.ParsedMesh.ALPHA_BLEND && ca >= 0.999f) {
                                // 只在没有贴图或贴图无 alpha 时降级（保守判断：无贴图时一定降级）
                                JSONObject bct = pbr.optJSONObject("baseColorTexture");
                                if (bct == null) {
                                    alphaMode = Model3DRenderer.ParsedMesh.ALPHA_OPAQUE;
                                }
                                // 有贴图时保留 BLEND（贴图本身可能含 alpha，如头发）
                            }

                            // baseColorTexture
                            JSONObject bct = pbr.optJSONObject("baseColorTexture");
                            if (bct != null) {
                                int texIdx = bct.optInt("index", -1);
                                texCoordSet = bct.optInt("texCoord", texCoordSet);
                                int[] sampler = resolveSamplerParams(texIdx);
                                texMinFilter = sampler[0];
                                texMagFilter = sampler[1];
                                texWrapS = sampler[2];
                                texWrapT = sampler[3];

                                JSONObject ext = bct.optJSONObject("extensions");
                                JSONObject tr = ext != null
                                        ? ext.optJSONObject("KHR_texture_transform") : null;
                                if (tr != null) {
                                    texCoordSet = tr.optInt("texCoord", texCoordSet);
                                    JSONArray off = tr.optJSONArray("offset");
                                    if (off != null && off.length() >= 2) {
                                        uvOffsetX = (float) off.optDouble(0, 0.0);
                                        uvOffsetY = (float) off.optDouble(1, 0.0);
                                    }
                                    JSONArray scale = tr.optJSONArray("scale");
                                    if (scale != null && scale.length() >= 2) {
                                        uvScaleX = (float) scale.optDouble(0, 1.0);
                                        uvScaleY = (float) scale.optDouble(1, 1.0);
                                    }
                                    uvRotation = (float) tr.optDouble("rotation", 0.0);
                                    hasUvTransform = true;
                                }

                                imageIdx = resolveImageIndex(texIdx);
                                if (imageIdx >= 0 && !imgBytesCache.containsKey(imageIdx)) {
                                    byte[] bytes = loadImageBytes(imageIdx);
                                    imgBytesCache.put(imageIdx, bytes);
                                }
                            }
                        }
                    }
                }

                // ── 组装 ParsedMesh ──────────────────────────────────────────
                String name = meshName + (prims.length() > 1 ? "_" + pi : "");
                uvs = readTexCoordAccessor(attrs, texCoordSet);
                if (uvs == null && texCoordSet != 0) {
                    uvs = readTexCoordAccessor(attrs, 0);
                }
                if (uvs != null && hasUvTransform) {
                    applyTextureTransform(uvs, uvOffsetX, uvOffsetY,
                            uvScaleX, uvScaleY, uvRotation);
                }

                Model3DRenderer.ParsedMesh pm =
                        new Model3DRenderer.ParsedMesh(positions, normals, uvs, indices, name);

                if (cr >= 0) {
                    pm.colorR = cr; pm.colorG = cg; pm.colorB = cb; pm.colorA = ca;
                } else {
                    float[] col = fallbackColors[result.meshes.size() % fallbackColors.length];
                    pm.colorR = col[0]; pm.colorG = col[1]; pm.colorB = col[2]; pm.colorA = 1.0f;
                }
                pm.alphaMode   = alphaMode;
                pm.alphaCutoff = alphaCutoff;
                pm.imageIndex  = imageIdx;
                pm.textureMinFilter = texMinFilter;
                pm.textureMagFilter = texMagFilter;
                pm.textureWrapS = texWrapS;
                pm.textureWrapT = texWrapT;
                // textureBitmap 不在此处设置，由 Model3DRenderer 按 imageIndex 统一上传

                result.meshes.add(pm);
                result.totalVertices  += positions.length / 3;
                result.totalTriangles += indices.length / 3;
            }
        }

        // 将图片字节表传给 ParseResult
        result.imageBytes = new HashMap<>(imgBytesCache);
        return result;
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // 贴图
    // ═══════════════════════════════════════════════════════════════════════════

    private int resolveImageIndex(int texIdx) {
        if (texIdx < 0) return -1;
        JSONArray textures = root.optJSONArray("textures");
        if (textures == null || texIdx >= textures.length()) return -1;
        JSONObject tex = textures.optJSONObject(texIdx);
        if (tex == null) return -1;
        return tex.optInt("source", -1);
    }

    private int[] resolveSamplerParams(int texIdx) {
        int[] out = {9987, 9729, 10497, 10497};
        if (texIdx < 0) return out;
        JSONArray textures = root.optJSONArray("textures");
        if (textures == null || texIdx >= textures.length()) return out;
        JSONObject tex = textures.optJSONObject(texIdx);
        if (tex == null || !tex.has("sampler")) return out;
        JSONArray samplers = root.optJSONArray("samplers");
        int samplerIdx = tex.optInt("sampler", -1);
        if (samplers == null || samplerIdx < 0 || samplerIdx >= samplers.length()) return out;
        JSONObject sampler = samplers.optJSONObject(samplerIdx);
        if (sampler == null) return out;
        out[0] = sampler.optInt("minFilter", out[0]);
        out[1] = sampler.optInt("magFilter", out[1]);
        out[2] = sampler.optInt("wrapS", out[2]);
        out[3] = sampler.optInt("wrapT", out[3]);
        return out;
    }

    /** 加载 images[imgIdx] 的原始字节（不解码为 Bitmap，留给 GL 线程） */
    private byte[] loadImageBytes(int imgIdx) {
        try {
            JSONArray images = root.optJSONArray("images");
            if (images == null || imgIdx >= images.length()) return null;
            JSONObject img = images.optJSONObject(imgIdx);
            if (img == null) return null;

            // 路径 1: bufferView（GLB 内嵌，最常见）
            if (img.has("bufferView")) {
                JSONArray bvs = root.getJSONArray("bufferViews");
                JSONObject bv = bvs.getJSONObject(img.getInt("bufferView"));
                int bvOffset = bv.optInt("byteOffset", 0);
                int bvLen    = bv.getInt("byteLength");
                byte[] buf   = getBuffer(bv.getInt("buffer"));
                if (buf.length >= bvOffset + bvLen) {
                    byte[] out = new byte[bvLen];
                    System.arraycopy(buf, bvOffset, out, 0, bvLen);
                    return out;
                }
            }

            String uri = img.optString("uri", "");
            // 路径 2: Data URI
            if (uri.startsWith("data:")) {
                int comma = uri.indexOf(',');
                if (comma >= 0)
                    return android.util.Base64.decode(uri.substring(comma + 1),
                            android.util.Base64.DEFAULT);
            }
            // 路径 3: 外部文件
            if (!uri.isEmpty() && baseDir != null) {
                File f = resolveExternalFile(uri);
                if (f.exists()) return readBytes(f);
            }
        } catch (Exception ignored) {}
        return null;
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // Accessor 读取
    // ═══════════════════════════════════════════════════════════════════════════
    private float[] readFloatAccessor(int accIdx) throws Exception {
        JSONArray accessors = root.getJSONArray("accessors");
        JSONObject acc = accessors.getJSONObject(accIdx);
        int count        = acc.getInt("count");
        int numComp      = TYPE_COUNT.getOrDefault(acc.getString("type"), 1);
        int compType     = acc.getInt("componentType");
        int accByteOff   = acc.optInt("byteOffset", 0);
        int compSize     = componentSize(compType);

        int bvByteOff = 0, byteStride = 0;
        byte[] data;
        if (acc.has("bufferView")) {
            JSONArray bvs  = root.getJSONArray("bufferViews");
            JSONObject bv  = bvs.getJSONObject(acc.getInt("bufferView"));
            bvByteOff      = bv.optInt("byteOffset", 0);
            byteStride     = bv.optInt("byteStride", 0);
            int bvLen      = bv.getInt("byteLength");
            byte[] bufData = getBuffer(bv.getInt("buffer"));
            data = new byte[bvLen];
            System.arraycopy(bufData, bvByteOff, data, 0,
                    Math.min(bvLen, bufData.length - bvByteOff));
        } else {
            data = new byte[0];
        }

        int stride = (byteStride > 0) ? byteStride : (numComp * compSize);
        float[] result = new float[count * numComp];
        for (int i = 0; i < count; i++) {
            int base = accByteOff + i * stride;
            for (int c = 0; c < numComp; c++) {
                int off = base + c * compSize;
                result[i * numComp + c] = (off + compSize <= data.length)
                        ? readComponent(data, off, compType) : 0f;
            }
        }
        return result;
    }

    private float[] readTexCoordAccessor(JSONObject attrs, int texCoordSet) {
        String key = "TEXCOORD_" + Math.max(0, texCoordSet);
        if (!attrs.has(key)) return null;
        try {
            return readFloatAccessor(attrs.getInt(key));
        } catch (Exception ignored) {
            return null;
        }
    }

    private void applyTextureTransform(float[] uv, float offsetX, float offsetY,
                                       float scaleX, float scaleY, float rotation) {
        float cos = (float) Math.cos(rotation);
        float sin = (float) Math.sin(rotation);
        for (int i = 0; i + 1 < uv.length; i += 2) {
            float u = uv[i] * scaleX;
            float v = uv[i + 1] * scaleY;
            uv[i]     = cos * u - sin * v + offsetX;
            uv[i + 1] = sin * u + cos * v + offsetY;
        }
    }

    private int[] readIndexAccessor(int accIdx) throws Exception {
        JSONArray accessors = root.getJSONArray("accessors");
        JSONObject acc = accessors.getJSONObject(accIdx);
        int count      = acc.getInt("count");
        int compType   = acc.getInt("componentType");
        int accByteOff = acc.optInt("byteOffset", 0);
        int compSize   = componentSize(compType);

        int bvByteOff = 0, byteStride = 0;
        byte[] data;
        if (acc.has("bufferView")) {
            JSONArray bvs  = root.getJSONArray("bufferViews");
            JSONObject bv  = bvs.getJSONObject(acc.getInt("bufferView"));
            bvByteOff      = bv.optInt("byteOffset", 0);
            byteStride     = bv.optInt("byteStride", 0);
            int bvLen      = bv.getInt("byteLength");
            byte[] bufData = getBuffer(bv.getInt("buffer"));
            data = new byte[bvLen];
            System.arraycopy(bufData, bvByteOff, data, 0,
                    Math.min(bvLen, bufData.length - bvByteOff));
        } else {
            data = new byte[0];
        }

        int stride = (byteStride > 0) ? byteStride : compSize;
        int[] result = new int[count];
        for (int i = 0; i < count; i++) {
            int off = accByteOff + i * stride;
            result[i] = (int) readComponentUnsigned(data, off, compType);
        }
        return result;
    }

    // ── Buffer ────────────────────────────────────────────────────────────────
    private byte[] getBuffer(int bufIdx) throws Exception {
        if (bufIdx == 0 && glbBin != null) return glbBin;
        JSONArray buffers = root.getJSONArray("buffers");
        JSONObject buf    = buffers.getJSONObject(bufIdx);
        String uri        = buf.optString("uri", "");
        if (uri.startsWith("data:")) {
            int comma = uri.indexOf(',');
            if (comma >= 0) return android.util.Base64.decode(
                    uri.substring(comma + 1), android.util.Base64.DEFAULT);
        }
        if (!uri.isEmpty() && baseDir != null) {
            File f = resolveExternalFile(uri);
            if (f.exists()) return readBytes(f);
        }
        return new byte[0];
    }

    private File resolveExternalFile(String uri) {
        String path = uri;
        try {
            path = URLDecoder.decode(uri, "UTF-8");
        } catch (Exception ignored) {}
        path = path.replace('\\', File.separatorChar).replace('/', File.separatorChar);
        File f = new File(path);
        return f.isAbsolute() ? f : new File(baseDir, path);
    }

    // ── Component 读取 ────────────────────────────────────────────────────────
    private float readComponent(byte[] d, int off, int type) {
        if (off + componentSize(type) > d.length) return 0f;
        switch (type) {
            case CT_FLOAT:  return Float.intBitsToFloat(readLE32(d, off));
            case CT_SHORT:  return Math.max((short)(readLE16(d,off)&0xFFFF) / 32767f, -1f);
            case CT_USHORT: return (readLE16(d, off) & 0xFFFF) / 65535f;
            case CT_UBYTE:  return (d[off] & 0xFF) / 255f;
            case CT_BYTE:   return Math.max(d[off] / 127f, -1f);
            default:        return readLE32(d, off);
        }
    }

    private long readComponentUnsigned(byte[] d, int off, int type) {
        if (off + componentSize(type) > d.length) return 0;
        switch (type) {
            case CT_UINT:   return readLE32(d, off) & 0xFFFFFFFFL;
            case CT_USHORT: return readLE16(d, off) & 0xFFFF;
            case CT_UBYTE:  return d[off] & 0xFF;
            default:        return readLE32(d, off) & 0xFFFFFFFFL;
        }
    }

    private int componentSize(int type) {
        switch (type) {
            case CT_FLOAT: case CT_UINT:   return 4;
            case CT_SHORT: case CT_USHORT: return 2;
            case CT_BYTE:  case CT_UBYTE:  return 1;
            default: return 4;
        }
    }

    // ── 二进制工具 ────────────────────────────────────────────────────────────
    private int readLE32(byte[] b, int off) {
        return (b[off]&0xFF)|((b[off+1]&0xFF)<<8)
              |((b[off+2]&0xFF)<<16)|((b[off+3]&0xFF)<<24);
    }
    private int readLE16(byte[] b, int off) {
        return (b[off]&0xFF) | ((b[off+1]&0xFF)<<8);
    }

    private byte[] readBytes(File f) throws IOException {
        long len = f.length();
        if (len > 256L * 1024 * 1024)
            throw new IOException("文件过大: " + len + " bytes");
        byte[] buf = new byte[(int) len];
        try (java.io.DataInputStream dis =
                     new java.io.DataInputStream(new FileInputStream(f))) {
            dis.readFully(buf);
        }
        return buf;
    }

    private static int calcSampleSize(int w, int h, int maxPx) {
        int s = 1;
        while (w / s > maxPx || h / s > maxPx) s *= 2;
        return s;
    }

    /**
     * 将图片字节解码为 Bitmap（在 GL 线程调用）。
     * 限制最大 1024px 防 OOM。
     */
    public static Bitmap decodeBitmap(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            opts.inSampleSize      = calcSampleSize(opts.outWidth, opts.outHeight, 1024);
            opts.inJustDecodeBounds = false;
            opts.inPreferredConfig  = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        } catch (Exception e) { return null; }
    }
}
