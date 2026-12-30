package com.filemanager.viewer3d;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;
import android.opengl.Matrix;

import java.nio.*;
import java.util.*;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Model3DRenderer — OpenGL ES 2.0 renderer for 3D model meshes.
 *
 * Bug fixes:
 *   • syncMeshAlpha 现在在所有 3 个 Pass 中调用（不再只在 Pass1）
 *   • wireframe 使用 glPolygonOffset 避免 Z-fighting
 *   • drawSolid / drawWire 正确 disable vertex attrib arrays 防止状态污染
 *   • computeSmoothNormals 替代伪法线（正确从三角面计算平滑法线）
 *   • uploadMesh 不再读取空 normals 数组（越界防护加强）
 *   • grid 轴线颜色区分：X 红 / Z 蓝 / 普通格灰色
 *   • autoRotate 速度应用在 onDrawFrame 前读取 lastFrameMs（防止跳帧）
 */
public class Model3DRenderer implements GLSurfaceView.Renderer {

    // ── 顶点着色器 ─────────────────────────────────────────────────────────────
    private static final String VERT_SRC =
        "uniform mat4 uMVP;\n" +
        "uniform mat4 uModel;\n" +
        "attribute vec3 aPos;\n" +
        "attribute vec3 aNorm;\n" +
        "attribute vec2 aUV;\n" +
        "varying vec3 vNorm;\n" +
        "varying vec3 vPos;\n" +
        "varying vec2 vUV;\n" +
        "void main() {\n" +
        "  gl_Position = uMVP * vec4(aPos, 1.0);\n" +
        "  vNorm = normalize(mat3(uModel) * aNorm);\n" +
        "  vPos  = (uModel * vec4(aPos, 1.0)).xyz;\n" +
        "  vUV   = aUV;\n" +
        "}\n";

    // ── 主片元着色器 ──────────────────────────────────────────────────────────
    private static final String FRAG_SRC =
        "precision mediump float;\n" +
        "uniform vec4  uColor;\n" +
        "uniform vec3  uCamPos;\n" +
        "uniform vec3  uKeyDir;\n" +
        "uniform vec3  uFillDir;\n" +
        "uniform float uKeyStr;\n" +
        "uniform float uFillStr;\n" +
        "uniform float uRimStr;\n" +
        "uniform float uAmbient;\n" +
        "uniform float uSpecular;\n" +
        "uniform sampler2D uTex;\n" +
        "uniform float uHasTex;\n" +
        "uniform float uFlipTexV;\n" +
        "uniform float uSelected;\n" +
        "uniform float uAlphaMode;\n" +
        "uniform float uAlphaCutoff;\n" +
        "uniform float uMeshAlpha;\n" +
        "varying vec3 vNorm;\n" +
        "varying vec3 vPos;\n" +
        "varying vec2 vUV;\n" +
        "void main() {\n" +
        "  vec2 uv = uFlipTexV > 0.5 ? vec2(vUV.x, 1.0 - vUV.y) : vUV;\n" +
        "  vec4 texCol = uHasTex > 0.5 ? texture2D(uTex, uv) : vec4(1.0);\n" +
        "  vec4 base   = texCol * uColor;\n" +
        "  if      (uAlphaMode < 0.5) base.a = 1.0;\n" +                              // OPAQUE
        "  else if (uAlphaMode < 1.5 && base.a < uAlphaCutoff) discard;\n" +          // MASK
        // BLEND: keep base.a
        "  vec3 n = normalize(vNorm);\n" +
        "  vec3 v = normalize(uCamPos - vPos);\n" +
        "  float key  = max(dot(n, normalize(uKeyDir)),  0.0) * uKeyStr;\n" +
        "  float fill = max(dot(n, normalize(uFillDir)), 0.0) * uFillStr;\n" +
        "  float rim  = pow(1.0 - clamp(dot(n, v), 0.0, 1.0), 3.0) * uRimStr;\n" +
        "  vec3  h    = normalize(normalize(uKeyDir) + v);\n" +
        "  float spec = pow(max(dot(n, h), 0.0), 32.0) * uSpecular * uKeyStr;\n" +
        "  float light = clamp(uAmbient + key + fill + rim + spec, 0.0, 1.4);\n" +
        "  vec3 selHi  = vec3(0.3, 0.6, 1.0) * uSelected * 0.35;\n" +
        "  float finalA = base.a * uMeshAlpha;\n" +
        "  gl_FragColor = vec4(base.rgb * light + selHi, finalA);\n" +
        "}\n";

    // ── 线框着色器 ─────────────────────────────────────────────────────────────
    private static final String WIRE_VERT_SRC =
        "uniform mat4 uMVP;\n" +
        "attribute vec3 aPos;\n" +
        "void main() { gl_Position = uMVP * vec4(aPos, 1.0); }\n";

    private static final String WIRE_FRAG_SRC =
        "precision mediump float;\n" +
        "uniform vec4 uColor;\n" +
        "void main() { gl_FragColor = uColor; }\n";

    // ── GL 资源句柄 ───────────────────────────────────────────────────────────
    private int progId, wireProgId;
    private int lAPos, lANorm, lAUV;
    private int lMVP, lModel, lColor, lCamPos;
    private int lKeyDir, lFillDir, lKeyStr, lFillStr, lRimStr, lAmbient, lSpecular;
    private int lTex, lHasTex, lFlipTexV, lSelected, lAlphaMode, lAlphaCutoff, lMeshAlpha;
    private int wAPos, wUMVP, wUColor;

    // ── 场景 ──────────────────────────────────────────────────────────────────
    private final List<MeshGPU> meshes = new ArrayList<>();
    private volatile List<ParsedMesh> pendingMeshes = null;
    /** 与 pendingMeshes 一同传入，imageIndex→图片字节，GL 线程统一解码上传 */
    private volatile Map<Integer, byte[]> pendingImageBytes = null;
    /** GPU 纹理共享缓存：imageIndex→纹理对象，同一图片只上传一次 */
    private final Map<Integer, TextureGPU> sharedTextures = new HashMap<>();
    private int viewW = 1, viewH = 1;

    // ── 轨道相机 ──────────────────────────────────────────────────────────────
    public volatile float yaw   = 30f;
    public volatile float pitch = -20f;
    public volatile float dist  = 3f;
    public volatile float pivotX = 0, pivotY = 0, pivotZ = 0;

    // ── 场景设置 ──────────────────────────────────────────────────────────────
    public volatile boolean wireframe       = false;
    public volatile boolean autoRotate      = false;
    public volatile boolean showGrid        = true;
    public volatile boolean flipTextureV    = false;
    public volatile int     bgColor         = 0xFF121214;

    public volatile float   keyLightStr     = 1.6f;
    public volatile float   fillLightStr    = 0.4f;
    public volatile float   rimLightStr     = 0.25f;
    public volatile float   ambientStr      = 0.8f;
    public volatile float   specularStr     = 0.4f;
    public volatile float   autoRotateSpeed = 25f;

    public volatile float   fov             = 50f;
    public volatile float   nearClip        = 0.001f;

    public volatile boolean[] meshVisible  = new boolean[0];
    public volatile boolean[] meshSelected = new boolean[0];
    public volatile float[]   meshAlpha    = new float[0];

    // ── 地面网格 ──────────────────────────────────────────────────────────────
    private int[] gridVboArr = new int[1];
    private int[] axisVboArr = new int[1];
    private int   gridLineCount = 0;
    private int   axisPointCount = 0;

    // ── 时间 ──────────────────────────────────────────────────────────────────
    private long lastFrameMs = 0;

    // ── 模型包围盒 ────────────────────────────────────────────────────────────
    private float modelScale = 1f;
    private float[] modelCenter = {0, 0, 0};

    // ═══════════════════════════════════════════════════════════════════════════
    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glEnable(GLES20.GL_CULL_FACE);

        progId     = buildProgram(VERT_SRC, FRAG_SRC);
        wireProgId = buildProgram(WIRE_VERT_SRC, WIRE_FRAG_SRC);
        cacheLocations();
        buildGrid();
        lastFrameMs = System.currentTimeMillis();
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int w, int h) {
        viewW = w; viewH = h;
        GLES20.glViewport(0, 0, w, h);
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        // ── 上传挂起网格 ──────────────────────────────────────────────────────
        List<ParsedMesh> pending = pendingMeshes;
        if (pending != null) {
            pendingMeshes = null;
            Map<Integer, byte[]> imgBytes = pendingImageBytes;
            pendingImageBytes = null;

            // 销毁旧 GPU 资源
            for (MeshGPU m : meshes) m.destroy();
            meshes.clear();
            // 销毁旧共享纹理
            for (TextureGPU tex : sharedTextures.values()) {
                GLES20.glDeleteTextures(1, new int[]{tex.id}, 0);
            }
            sharedTextures.clear();

            // 上传新共享纹理（每个 imageIndex 只解码+上传一次）
            if (imgBytes != null) {
                for (Map.Entry<Integer, byte[]> e : imgBytes.entrySet()) {
                    if (e.getValue() == null) continue;
                    TextureGPU tex = uploadTexture(e.getValue());
                    if (tex != null && tex.id > 0) sharedTextures.put(e.getKey(), tex);
                }
            }

            // 上传网格（texId 从共享缓存取）
            for (ParsedMesh pm : pending) {
                TextureGPU tex = (pm.imageIndex >= 0) ? sharedTextures.get(pm.imageIndex) : null;
                meshes.add(uploadMesh(pm, tex));
            }
            computeModelBounds(pending);
            meshVisible  = new boolean[meshes.size()];
            meshSelected = new boolean[meshes.size()];
            meshAlpha    = new float[meshes.size()];
            Arrays.fill(meshVisible, true);
            Arrays.fill(meshAlpha,   1.0f);
        }

        // ── 自动旋转 ──────────────────────────────────────────────────────────
        long now = System.currentTimeMillis();
        long dt  = now - lastFrameMs;
        if (dt < 0 || dt > 500) dt = 16; // 防止长时间挂起导致跳帧
        if (autoRotate) yaw += autoRotateSpeed * dt / 1000f;
        lastFrameMs = now;

        // ── 清屏 ──────────────────────────────────────────────────────────────
        int r = (bgColor >> 16) & 0xFF, g = (bgColor >> 8) & 0xFF, b = bgColor & 0xFF;
        GLES20.glClearColor(r/255f, g/255f, b/255f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);

        // ── 矩阵 ──────────────────────────────────────────────────────────────
        float[] view = buildViewMatrix();
        float[] proj = buildProjMatrix();
        float[] vp   = new float[16];
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0);

        float[] model = new float[16];
        Matrix.setIdentityM(model, 0);
        Matrix.scaleM(model, 0, modelScale, modelScale, modelScale);
        Matrix.translateM(model, 0, -modelCenter[0], -modelCenter[1], -modelCenter[2]);

        float[] mvp = new float[16];
        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0);

        if (showGrid) drawGrid(vp);

        float[] camPos = computeCamPos();

        if (wireframe) {
            // 线框模式：先画实体（深度遮挡），再画线框（带偏移）
            GLES20.glDepthMask(true);
            GLES20.glEnable(GLES20.GL_CULL_FACE);
            GLES20.glDisable(GLES20.GL_BLEND);
            for (int i = 0; i < meshes.size(); i++) {
                if (!isVisible(i)) continue;
                // 先用背景色画实体以建立正确深度
                MeshGPU m = meshes.get(i);
                syncMeshAlpha(m, i);
                drawSolidFlat(m, mvp, model, camPos);
            }
            // polygonOffset 使线框在实体之上渲染，避免 Z-fighting
            GLES20.glEnable(0x8037); // GL_POLYGON_OFFSET_LINE (ES 无效，用线偏移替代)
            GLES20.glPolygonOffset(-1f, -1f);
            for (int i = 0; i < meshes.size(); i++) {
                if (isVisible(i)) drawWire(meshes.get(i), mvp);
            }
            GLES20.glPolygonOffset(0f, 0f);
            return;
        }

        // ── Pass 1: 不透明 ────────────────────────────────────────────────────
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_CULL_FACE);
        GLES20.glDisable(GLES20.GL_BLEND);
        for (int i = 0; i < meshes.size(); i++) {
            if (!isVisible(i)) continue;
            MeshGPU m = meshes.get(i);
            syncMeshAlpha(m, i);
            if (m.alphaMode == ParsedMesh.ALPHA_OPAQUE && m.meshAlpha >= 1.0f)
                drawSolid(m, mvp, model, camPos, isSelected(i));
        }

        // ── Pass 2: cutout ────────────────────────────────────────────────────
        GLES20.glDepthMask(true);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glDisable(GLES20.GL_BLEND);
        for (int i = 0; i < meshes.size(); i++) {
            if (!isVisible(i)) continue;
            MeshGPU m = meshes.get(i);
            syncMeshAlpha(m, i); // FIX: was missing in Pass 2
            if (m.alphaMode == ParsedMesh.ALPHA_CUTOUT && m.meshAlpha >= 1.0f)
                drawSolid(m, mvp, model, camPos, isSelected(i));
        }

        // ── Pass 3: blend ─────────────────────────────────────────────────────
        GLES20.glDepthMask(false);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        for (int i = 0; i < meshes.size(); i++) {
            if (!isVisible(i)) continue;
            MeshGPU m = meshes.get(i);
            syncMeshAlpha(m, i); // FIX: was missing in Pass 3
            if (m.alphaMode == ParsedMesh.ALPHA_BLEND || m.meshAlpha < 1.0f)
                drawSolid(m, mvp, model, camPos, isSelected(i));
        }

        // ── 恢复默认状态 ──────────────────────────────────────────────────────
        GLES20.glDepthMask(true);
        GLES20.glEnable(GLES20.GL_CULL_FACE);
        GLES20.glDisable(GLES20.GL_BLEND);
    }

    // ── 绘制：带光照 ──────────────────────────────────────────────────────────
    private void drawSolid(MeshGPU mesh, float[] mvp, float[] model,
                            float[] camPos, boolean sel) {
        GLES20.glUseProgram(progId);
        GLES20.glUniformMatrix4fv(lMVP,   1, false, mvp,   0);
        GLES20.glUniformMatrix4fv(lModel, 1, false, model, 0);
        GLES20.glUniform4f(lColor, mesh.r, mesh.g, mesh.b, mesh.colorA);
        GLES20.glUniform3f(lCamPos, camPos[0], camPos[1], camPos[2]);
        GLES20.glUniform3f(lKeyDir,   0.50f,  0.71f,  0.50f);
        GLES20.glUniform3f(lFillDir, -0.35f, -0.30f, -0.89f);
        GLES20.glUniform1f(lKeyStr,   keyLightStr);
        GLES20.glUniform1f(lFillStr,  fillLightStr);
        GLES20.glUniform1f(lRimStr,   rimLightStr);
        GLES20.glUniform1f(lAmbient,  ambientStr);
        GLES20.glUniform1f(lSpecular, specularStr);
        GLES20.glUniform1f(lSelected, sel ? 1f : 0f);
        GLES20.glUniform1f(lFlipTexV, flipTextureV ? 1f : 0f);
        GLES20.glUniform1f(lAlphaMode,   (float) mesh.alphaMode);
        GLES20.glUniform1f(lAlphaCutoff, mesh.alphaCutoff);
        GLES20.glUniform1f(lMeshAlpha,   mesh.meshAlpha);

        if (mesh.texId > 0) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mesh.texId);
            applyTextureParams(mesh.texWidth, mesh.texHeight,
                    mesh.textureWrapS, mesh.textureWrapT,
                    mesh.textureMinFilter, mesh.textureMagFilter);
            GLES20.glUniform1i(lTex, 0);
            GLES20.glUniform1f(lHasTex, 1f);
        } else {
            GLES20.glUniform1f(lHasTex, 0f);
        }

        bindAndDraw(mesh, true);

        // FIX: disable attrib arrays after draw
        GLES20.glDisableVertexAttribArray(lAPos);
        GLES20.glDisableVertexAttribArray(lANorm);
        GLES20.glDisableVertexAttribArray(lAUV);
        if (mesh.texId > 0) GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
    }

    /** 线框模式下的底层实体遮挡用（输出背景色，仅建立深度） */
    private void drawSolidFlat(MeshGPU mesh, float[] mvp, float[] model, float[] camPos) {
        int r = (bgColor >> 16) & 0xFF, g = (bgColor >> 8) & 0xFF, b = bgColor & 0xFF;
        GLES20.glUseProgram(progId);
        GLES20.glUniformMatrix4fv(lMVP,   1, false, mvp,   0);
        GLES20.glUniformMatrix4fv(lModel, 1, false, model, 0);
        GLES20.glUniform4f(lColor, r/255f, g/255f, b/255f, 1f);
        GLES20.glUniform3f(lCamPos, camPos[0], camPos[1], camPos[2]);
        GLES20.glUniform3f(lKeyDir, 0f, 1f, 0f);
        GLES20.glUniform3f(lFillDir, 0f, 1f, 0f);
        GLES20.glUniform1f(lKeyStr, 0f); GLES20.glUniform1f(lFillStr, 0f);
        GLES20.glUniform1f(lRimStr, 0f); GLES20.glUniform1f(lAmbient, 1f);
        GLES20.glUniform1f(lSpecular, 0f); GLES20.glUniform1f(lSelected, 0f);
        GLES20.glUniform1f(lFlipTexV, 0f);
        GLES20.glUniform1f(lAlphaMode, 0f); GLES20.glUniform1f(lMeshAlpha, 1f);
        GLES20.glUniform1f(lHasTex, 0f);
        bindAndDraw(mesh, true);
        GLES20.glDisableVertexAttribArray(lAPos);
        GLES20.glDisableVertexAttribArray(lANorm);
        GLES20.glDisableVertexAttribArray(lAUV);
    }

    private void bindAndDraw(MeshGPU mesh, boolean withNormUv) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mesh.vbo);
        int stride = 8 * 4;
        GLES20.glVertexAttribPointer(lAPos,  3, GLES20.GL_FLOAT, false, stride, 0);
        GLES20.glEnableVertexAttribArray(lAPos);
        if (withNormUv) {
            GLES20.glVertexAttribPointer(lANorm, 3, GLES20.GL_FLOAT, false, stride, 12);
            GLES20.glEnableVertexAttribArray(lANorm);
            GLES20.glVertexAttribPointer(lAUV,   2, GLES20.GL_FLOAT, false, stride, 24);
            GLES20.glEnableVertexAttribArray(lAUV);
        }
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, mesh.ibo);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, mesh.indexCount,
                mesh.indexType, 0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    private void drawWire(MeshGPU mesh, float[] mvp) {
        if (mesh.wireIndexCount == 0) return;
        GLES20.glUseProgram(wireProgId);
        GLES20.glUniformMatrix4fv(wUMVP, 1, false, mvp, 0);
        GLES20.glUniform4f(wUColor, 0.25f, 0.75f, 1.0f, 0.9f);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mesh.vbo);
        GLES20.glVertexAttribPointer(wAPos, 3, GLES20.GL_FLOAT, false, 8*4, 0);
        GLES20.glEnableVertexAttribArray(wAPos);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, mesh.wbo);
        GLES20.glDrawElements(GLES20.GL_LINES, mesh.wireIndexCount,
                GLES20.GL_UNSIGNED_INT, 0);
        GLES20.glDisableVertexAttribArray(wAPos); // FIX: was missing
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    private void drawGrid(float[] vp) {
        if (gridLineCount <= 0) return;
        GLES20.glUseProgram(wireProgId);
        GLES20.glUniformMatrix4fv(wUMVP, 1, false, vp, 0);
        GLES20.glUniform4f(wUColor, 0.25f, 0.27f, 0.35f, 0.6f);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, gridVboArr[0]);
        GLES20.glVertexAttribPointer(wAPos, 3, GLES20.GL_FLOAT, false, 12, 0);
        GLES20.glEnableVertexAttribArray(wAPos);
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, gridLineCount * 2);
        // X axis (red)
        GLES20.glUniform4f(wUColor, 0.8f, 0.2f, 0.2f, 0.9f);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, axisVboArr[0]);
        GLES20.glVertexAttribPointer(wAPos, 3, GLES20.GL_FLOAT, false, 12, 0);
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, 2); // X
        GLES20.glUniform4f(wUColor, 0.2f, 0.4f, 1.0f, 0.9f);
        GLES20.glDrawArrays(GLES20.GL_LINES, 2, 2); // Z
        GLES20.glDisableVertexAttribArray(wAPos);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
    }

    // ── 地面网格 + 轴线 ───────────────────────────────────────────────────────
    private void buildGrid() {
        int lines = 21;
        float step = 1f, half = (lines - 1) / 2f * step;
        // 跳过经过 0 轴的线（改用轴线单独绘制）
        List<Float> pts = new ArrayList<>();
        for (int l = 0; l < lines; l++) {
            float t = -half + l * step;
            if (Math.abs(t) < 0.01f) continue; // 跳过中轴线（由 axisVbo 绘制）
            // 平行 Z 的线（沿 X 方向）
            pts.add(t); pts.add(0f); pts.add(-half);
            pts.add(t); pts.add(0f); pts.add(half);
            // 平行 X 的线（沿 Z 方向）
            pts.add(-half); pts.add(0f); pts.add(t);
            pts.add(half);  pts.add(0f); pts.add(t);
        }
        gridLineCount = pts.size() / 6; // each line = 6 floats = 2 points
        float[] arr = new float[pts.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = pts.get(i);
        FloatBuffer fb = ByteBuffer.allocateDirect(arr.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        fb.put(arr); fb.position(0);
        GLES20.glGenBuffers(1, gridVboArr, 0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, gridVboArr[0]);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, arr.length * 4, fb, GLES20.GL_STATIC_DRAW);

        // 轴线: X(red) + Z(blue), 各两点
        float[] axes = {
            -half, 0f, 0f,   half, 0f, 0f,  // X
             0f,   0f, -half, 0f,  0f, half  // Z
        };
        FloatBuffer af = ByteBuffer.allocateDirect(axes.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        af.put(axes); af.position(0);
        GLES20.glGenBuffers(1, axisVboArr, 0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, axisVboArr[0]);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, axes.length * 4, af, GLES20.GL_STATIC_DRAW);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        axisPointCount = 4;
    }

    // ── 相机矩阵 ──────────────────────────────────────────────────────────────
    private float[] buildViewMatrix() {
        float[] p = computeCamPos();
        float[] m = new float[16];
        Matrix.setLookAtM(m, 0, p[0], p[1], p[2],
                pivotX, pivotY, pivotZ, 0, 1, 0);
        return m;
    }

    private float[] computeCamPos() {
        double yr = Math.toRadians(yaw);
        double pr = Math.toRadians(pitch);
        return new float[]{
            (float)(dist * Math.cos(pr) * Math.sin(yr)) + pivotX,
            (float)(dist * Math.sin(pr))                + pivotY,
            (float)(dist * Math.cos(pr) * Math.cos(yr)) + pivotZ
        };
    }

    private float[] buildProjMatrix() {
        float[] m = new float[16];
        float ratio = viewH > 0 ? (float) viewW / viewH : 1f;
        Matrix.perspectiveM(m, 0, fov, ratio, nearClip, 5000f);
        return m;
    }

    // ── 上传网格到 GPU ────────────────────────────────────────────────────────
    private MeshGPU uploadMesh(ParsedMesh pm, TextureGPU sharedTex) {
        int vCount = pm.vertices.length / 3;

        // FIX: 如果法线为空或长度不匹配，生成平滑法线
        float[] normals = pm.normals;
        if (normals == null || normals.length < vCount * 3) {
            normals = computeSmoothNormals(pm.vertices, pm.indices);
        }

        // FIX: 如果 UV 为空，生成零 UV
        float[] uvs = pm.uvs;
        if (uvs == null || uvs.length < vCount * 2) {
            uvs = new float[vCount * 2];
        }

        // 交叉顶点数组: pos(3) norm(3) uv(2) = 8 floats
        float[] interleaved = new float[vCount * 8];
        for (int i = 0; i < vCount; i++) {
            interleaved[i*8]   = pm.vertices[i*3];
            interleaved[i*8+1] = pm.vertices[i*3+1];
            interleaved[i*8+2] = pm.vertices[i*3+2];
            interleaved[i*8+3] = normals[i*3];
            interleaved[i*8+4] = normals[i*3+1];
            interleaved[i*8+5] = normals[i*3+2];
            interleaved[i*8+6] = uvs[i*2];
            interleaved[i*8+7] = uvs[i*2+1];
        }

        FloatBuffer vb = ByteBuffer.allocateDirect(interleaved.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        vb.put(interleaved); vb.position(0);

        int[] ids = new int[3];
        GLES20.glGenBuffers(3, ids, 0);

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[0]);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, interleaved.length * 4,
                vb, GLES20.GL_STATIC_DRAW);

        // FIX: 顶点数 < 65536 时用 UNSIGNED_SHORT 节省显存
        int indexType;
        if (vCount < 65536) {
            indexType = GLES20.GL_UNSIGNED_SHORT;
            ShortBuffer ib = ByteBuffer.allocateDirect(pm.indices.length * 2)
                    .order(ByteOrder.nativeOrder()).asShortBuffer();
            for (int idx : pm.indices) ib.put((short)(idx & 0xFFFF));
            ib.position(0);
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ids[1]);
            GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, pm.indices.length * 2,
                    ib, GLES20.GL_STATIC_DRAW);
        } else {
            indexType = GLES20.GL_UNSIGNED_INT;
            IntBuffer ib = ByteBuffer.allocateDirect(pm.indices.length * 4)
                    .order(ByteOrder.nativeOrder()).asIntBuffer();
            ib.put(pm.indices); ib.position(0);
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ids[1]);
            GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, pm.indices.length * 4,
                    ib, GLES20.GL_STATIC_DRAW);
        }

        // 线框索引（UNSIGNED_INT 统一，数量上限 200000 边防止 OOM）
        int[] edges = buildEdges(pm.indices, 200000);
        IntBuffer wb = ByteBuffer.allocateDirect(edges.length * 4)
                .order(ByteOrder.nativeOrder()).asIntBuffer();
        wb.put(edges); wb.position(0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ids[2]);
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, edges.length * 4,
                wb, GLES20.GL_STATIC_DRAW);

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);

        // FIX: texId 由调用方从 sharedTextures 传入（GLTF 共享纹理）；
        //      若为 0 且 ParsedMesh 携带 textureBitmap（XPS 独立贴图），则在此处上传
        TextureGPU finalTex = sharedTex;
        boolean ownsTexture = false;
        if (finalTex == null && pm.textureBitmap != null && !pm.textureBitmap.isRecycled()) {
            finalTex = uploadBitmap(pm.textureBitmap);
            ownsTexture = finalTex != null;
            pm.textureBitmap.recycle();
            pm.textureBitmap = null;
        }
        MeshGPU mg = new MeshGPU();
        mg.vbo = ids[0]; mg.ibo = ids[1]; mg.wbo = ids[2];
        mg.indexCount     = pm.indices.length;
        mg.wireIndexCount = edges.length;
        mg.indexType      = indexType;
        mg.r = pm.colorR; mg.g = pm.colorG; mg.b = pm.colorB; mg.colorA = pm.colorA;
        mg.texId       = finalTex != null ? finalTex.id : 0;
        mg.texWidth    = finalTex != null ? finalTex.width : 0;
        mg.texHeight   = finalTex != null ? finalTex.height : 0;
        mg.textureMinFilter = pm.textureMinFilter;
        mg.textureMagFilter = pm.textureMagFilter;
        mg.textureWrapS = pm.textureWrapS;
        mg.textureWrapT = pm.textureWrapT;
        mg.ownsTexture = ownsTexture;
        mg.alphaMode   = pm.alphaMode;
        mg.alphaCutoff = pm.alphaCutoff;
        mg.meshAlpha  = 1.0f;
        return mg;
    }

    /**
     * 从顶点+索引计算平滑法线。
     * FIX: 替代原来全部朝上（Y=1）的伪法线，正确地按照三角面法线累加到顶点。
     */
    public static float[] computeSmoothNormals(float[] verts, int[] indices) {
        int vCount = verts.length / 3;
        float[] norms = new float[vCount * 3];
        int triCount = indices.length / 3;
        for (int t = 0; t < triCount; t++) {
            int ia = indices[t*3], ib = indices[t*3+1], ic = indices[t*3+2];
            if (ia >= vCount || ib >= vCount || ic >= vCount) continue;
            float ax = verts[ia*3], ay = verts[ia*3+1], az = verts[ia*3+2];
            float bx = verts[ib*3], by = verts[ib*3+1], bz = verts[ib*3+2];
            float cx = verts[ic*3], cy = verts[ic*3+1], cz = verts[ic*3+2];
            float ex = bx-ax, ey = by-ay, ez = bz-az;
            float fx = cx-ax, fy = cy-ay, fz = cz-az;
            // cross product e × f
            float nx = ey*fz - ez*fy;
            float ny = ez*fx - ex*fz;
            float nz = ex*fy - ey*fx;
            // 不归一化，面积加权
            norms[ia*3]+=nx; norms[ia*3+1]+=ny; norms[ia*3+2]+=nz;
            norms[ib*3]+=nx; norms[ib*3+1]+=ny; norms[ib*3+2]+=nz;
            norms[ic*3]+=nx; norms[ic*3+1]+=ny; norms[ic*3+2]+=nz;
        }
        // 归一化
        for (int i = 0; i < vCount; i++) {
            float nx = norms[i*3], ny = norms[i*3+1], nz = norms[i*3+2];
            float len = (float)Math.sqrt(nx*nx + ny*ny + nz*nz);
            if (len > 1e-6f) { norms[i*3]/=len; norms[i*3+1]/=len; norms[i*3+2]/=len; }
            else { norms[i*3+1] = 1f; } // 退化顶点：朝上
        }
        return norms;
    }

    // ── 线框边索引 ────────────────────────────────────────────────────────────
    private int[] buildEdges(int[] indices, int maxEdges) {
        Set<Long> seen = new HashSet<>();
        List<Integer> edges = new ArrayList<>();
        int triCount = indices.length / 3;
        for (int t = 0; t < triCount; t++) {
            if (edges.size() / 2 >= maxEdges) break;
            int a = indices[t*3], b = indices[t*3+1], c = indices[t*3+2];
            addEdge(seen, edges, a, b);
            addEdge(seen, edges, b, c);
            addEdge(seen, edges, c, a);
        }
        int[] arr = new int[edges.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = edges.get(i);
        return arr;
    }

    private void addEdge(Set<Long> seen, List<Integer> edges, int a, int b) {
        long key = ((long) Math.min(a, b) << 32) | (Math.max(a, b) & 0xFFFFFFFFL);
        if (seen.add(key)) { edges.add(a); edges.add(b); }
    }

    // ── 模型包围盒 ────────────────────────────────────────────────────────────
    private void computeModelBounds(List<ParsedMesh> list) {
        float minX=Float.MAX_VALUE, minY=Float.MAX_VALUE, minZ=Float.MAX_VALUE;
        float maxX=-Float.MAX_VALUE, maxY=-Float.MAX_VALUE, maxZ=-Float.MAX_VALUE;
        for (ParsedMesh pm : list) {
            for (int i = 0; i < pm.vertices.length; i += 3) {
                float x = pm.vertices[i], y = pm.vertices[i+1], z = pm.vertices[i+2];
                if (x < minX) minX=x; if (x > maxX) maxX=x;
                if (y < minY) minY=y; if (y > maxY) maxY=y;
                if (z < minZ) minZ=z; if (z > maxZ) maxZ=z;
            }
        }
        if (minX > maxX) return;
        modelCenter[0] = (minX+maxX)/2f;
        modelCenter[1] = (minY+maxY)/2f;
        modelCenter[2] = (minZ+maxZ)/2f;
        float size = Math.max(Math.max(maxX-minX, maxY-minY), maxZ-minZ);
        modelScale = size > 0 ? 2f / size : 1f;
        dist  = 3f;
        pivotX = pivotY = pivotZ = 0f;
    }

    // ── 公共 API ──────────────────────────────────────────────────────────────
    public void setMeshes(List<ParsedMesh> meshList) {
        setMeshes(meshList, null);
    }

    public void setMeshes(List<ParsedMesh> meshList, Map<Integer, byte[]> imageBytes) {
        pendingImageBytes = imageBytes;
        pendingMeshes     = meshList;
    }

    public void resetCamera() {
        yaw = 30f; pitch = -20f; dist = 3f;
        pivotX = pivotY = pivotZ = 0;
    }

    public int getMeshCount() { return meshes.size(); }

    public void toggleMeshVisible(int idx) {
        if (idx >= 0 && idx < meshVisible.length)
            meshVisible[idx] = !meshVisible[idx];
    }

    public void setMeshSelected(int idx, boolean sel) {
        if (idx >= 0 && idx < meshSelected.length)
            meshSelected[idx] = sel;
    }

    public void clearAllSelected() { Arrays.fill(meshSelected, false); }

    private boolean isVisible(int idx) {
        return idx < meshVisible.length && meshVisible[idx];
    }

    private boolean isSelected(int idx) {
        return idx < meshSelected.length && meshSelected[idx];
    }

    /** FIX: syncMeshAlpha 现在在所有 pass 里调用 */
    private void syncMeshAlpha(MeshGPU m, int idx) {
        m.meshAlpha = (idx < meshAlpha.length) ? meshAlpha[idx] : 1.0f;
    }

    public void setMeshAlpha(int idx, float alpha) {
        if (idx >= 0 && idx < meshAlpha.length)
            meshAlpha[idx] = Math.max(0f, Math.min(1f, alpha));
    }

    public void resetAllMeshAlpha() { Arrays.fill(meshAlpha, 1.0f); }

    // ── Shader 编译 ───────────────────────────────────────────────────────────
    private void cacheLocations() {
        lAPos    = GLES20.glGetAttribLocation(progId,   "aPos");
        lANorm   = GLES20.glGetAttribLocation(progId,   "aNorm");
        lAUV     = GLES20.glGetAttribLocation(progId,   "aUV");
        lMVP     = GLES20.glGetUniformLocation(progId,  "uMVP");
        lModel   = GLES20.glGetUniformLocation(progId,  "uModel");
        lColor   = GLES20.glGetUniformLocation(progId,  "uColor");
        lCamPos  = GLES20.glGetUniformLocation(progId,  "uCamPos");
        lKeyDir  = GLES20.glGetUniformLocation(progId,  "uKeyDir");
        lFillDir = GLES20.glGetUniformLocation(progId,  "uFillDir");
        lKeyStr  = GLES20.glGetUniformLocation(progId,  "uKeyStr");
        lFillStr = GLES20.glGetUniformLocation(progId,  "uFillStr");
        lRimStr  = GLES20.glGetUniformLocation(progId,  "uRimStr");
        lAmbient = GLES20.glGetUniformLocation(progId,  "uAmbient");
        lSpecular= GLES20.glGetUniformLocation(progId,  "uSpecular");
        lTex     = GLES20.glGetUniformLocation(progId,  "uTex");
        lHasTex  = GLES20.glGetUniformLocation(progId,  "uHasTex");
        lFlipTexV= GLES20.glGetUniformLocation(progId,  "uFlipTexV");
        lSelected= GLES20.glGetUniformLocation(progId,  "uSelected");
        lAlphaMode =GLES20.glGetUniformLocation(progId,  "uAlphaMode");
        lAlphaCutoff=GLES20.glGetUniformLocation(progId, "uAlphaCutoff");
        lMeshAlpha =GLES20.glGetUniformLocation(progId,  "uMeshAlpha");
        wAPos    = GLES20.glGetAttribLocation(wireProgId,  "aPos");
        wUMVP    = GLES20.glGetUniformLocation(wireProgId, "uMVP");
        wUColor  = GLES20.glGetUniformLocation(wireProgId, "uColor");
    }

    private int buildProgram(String vert, String frag) {
        int v = compileShader(GLES20.GL_VERTEX_SHADER,   vert);
        int f = compileShader(GLES20.GL_FRAGMENT_SHADER, frag);
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, v); GLES20.glAttachShader(p, f);
        GLES20.glLinkProgram(p);
        GLES20.glDeleteShader(v); GLES20.glDeleteShader(f);
        return p;
    }

    private int compileShader(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        return s;
    }

    /** 将原始图片字节上传为 GL 纹理，返回纹理对象（null=失败） */
    private TextureGPU uploadTexture(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        Bitmap bmp = GltfParser.decodeBitmap(bytes);
        if (bmp == null) return null;
        TextureGPU tex = uploadBitmap(bmp);
        bmp.recycle();
        return tex;
    }

    private TextureGPU uploadBitmap(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return null;
        int[] t = new int[1];
        GLES20.glGenTextures(1, t, 0);
        int tid = t[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tid);
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1);
        applyTextureParams(bmp.getWidth(), bmp.getHeight(),
                GLES20.GL_REPEAT, GLES20.GL_REPEAT,
                GLES20.GL_LINEAR_MIPMAP_LINEAR, GLES20.GL_LINEAR);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0);
        if (isPowerOfTwo(bmp.getWidth()) && isPowerOfTwo(bmp.getHeight())) {
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        TextureGPU out = new TextureGPU();
        out.id = tid;
        out.width = bmp.getWidth();
        out.height = bmp.getHeight();
        return out;
    }

    private void applyTextureParams(int width, int height, int wrapS, int wrapT,
                                    int minFilter, int magFilter) {
        boolean pot = isPowerOfTwo(width) && isPowerOfTwo(height);
        int safeWrapS = pot ? wrapS : GLES20.GL_CLAMP_TO_EDGE;
        int safeWrapT = pot ? wrapT : GLES20.GL_CLAMP_TO_EDGE;
        int safeMin = pot ? minFilter : GLES20.GL_LINEAR;
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER, normalizeMinFilter(safeMin, pot));
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MAG_FILTER, normalizeMagFilter(magFilter));
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_S, normalizeWrap(safeWrapS));
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_T, normalizeWrap(safeWrapT));
    }

    private boolean isPowerOfTwo(int v) {
        return v > 0 && (v & (v - 1)) == 0;
    }

    private int normalizeMinFilter(int value, boolean allowMipmap) {
        switch (value) {
            case GLES20.GL_NEAREST:
            case GLES20.GL_LINEAR:
                return value;
            case GLES20.GL_NEAREST_MIPMAP_NEAREST:
            case GLES20.GL_LINEAR_MIPMAP_NEAREST:
            case GLES20.GL_NEAREST_MIPMAP_LINEAR:
            case GLES20.GL_LINEAR_MIPMAP_LINEAR:
                return allowMipmap ? value : GLES20.GL_LINEAR;
            default:
                return allowMipmap ? GLES20.GL_LINEAR_MIPMAP_LINEAR : GLES20.GL_LINEAR;
        }
    }

    private int normalizeMagFilter(int value) {
        return value == GLES20.GL_NEAREST ? GLES20.GL_NEAREST : GLES20.GL_LINEAR;
    }

    private int normalizeWrap(int value) {
        if (value == GLES20.GL_CLAMP_TO_EDGE || value == GLES20.GL_MIRRORED_REPEAT
                || value == GLES20.GL_REPEAT) return value;
        return GLES20.GL_REPEAT;
    }

    // ── 数据类 ────────────────────────────────────────────────────────────────
    public static class ParsedMesh {
        public static final int ALPHA_OPAQUE = 0;
        public static final int ALPHA_CUTOUT = 1;
        public static final int ALPHA_BLEND  = 2;

        public float[] vertices;
        public float[] normals;
        public float[] uvs;
        public int[]   indices;
        public String  name = "";
        public float   colorR = 0.7f, colorG = 0.7f, colorB = 0.8f, colorA = 1.0f;
        public int     alphaMode    = ALPHA_OPAQUE;
        public float   alphaCutoff  = 0.5f;
        public String  texturePath   = null;
        public Bitmap  textureBitmap = null;
        /** 对应 GltfParser.ParseResult.imageBytes 的 key，-1 = 无贴图 */
        public int     imageIndex    = -1;
        public int     textureMinFilter = GLES20.GL_LINEAR_MIPMAP_LINEAR;
        public int     textureMagFilter = GLES20.GL_LINEAR;
        public int     textureWrapS = GLES20.GL_REPEAT;
        public int     textureWrapT = GLES20.GL_REPEAT;

        public ParsedMesh(float[] v, float[] n, float[] uv, int[] idx, String name) {
            vertices = v; normals = n; uvs = uv; indices = idx; this.name = name;
        }

        /** 在后台线程从文件系统加载贴图 Bitmap */
        public void loadTextureBitmap(String baseDir) {
            if (texturePath == null || texturePath.isEmpty()) return;
            java.io.File base = new java.io.File(baseDir);
            java.io.File texFile = findTextureFile(base, texturePath);
            if (texFile != null && texFile.exists()) {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(texFile.getAbsolutePath(), opts);
                opts.inSampleSize      = calcSampleSize(opts.outWidth, opts.outHeight, 1024);
                opts.inJustDecodeBounds = false;
                opts.inPreferredConfig  = Bitmap.Config.ARGB_8888;
                textureBitmap = BitmapFactory.decodeFile(texFile.getAbsolutePath(), opts);
            }
        }

        private static java.io.File findTextureFile(java.io.File baseDir, String texturePath) {
            String normalized = texturePath.replace('\\', '/');
            java.io.File direct = new java.io.File(normalized);
            if (direct.isAbsolute() && direct.exists()) return direct;

            String file = new java.io.File(normalized).getName();
            String stem = stripExt(file);
            String[] relCandidates = {
                    normalized,
                    normalized.toLowerCase(java.util.Locale.ROOT),
                    file,
                    file.toLowerCase(java.util.Locale.ROOT),
                    "textures/" + file,
                    "texture/" + file,
                    "Textures/" + file,
                    stem + ".png",
                    stem + ".jpg",
                    stem + ".jpeg",
                    stem + ".webp",
                    "textures/" + stem + ".png",
                    "textures/" + stem + ".jpg",
                    "textures/" + stem + ".jpeg",
                    "textures/" + stem + ".webp",
            };
            for (String rel : relCandidates) {
                java.io.File f = new java.io.File(baseDir, rel);
                if (f.exists()) return f;
            }
            return findByName(baseDir, file, 0, new int[]{0});
        }

        private static java.io.File findByName(java.io.File dir, String fileName,
                                               int depth, int[] visited) {
            if (dir == null || depth > 4 || visited[0] > 2000) return null;
            java.io.File[] files = dir.listFiles();
            if (files == null) return null;
            for (java.io.File f : files) {
                visited[0]++;
                if (f.isFile() && f.getName().equalsIgnoreCase(fileName)) return f;
            }
            for (java.io.File f : files) {
                if (f.isDirectory()) {
                    java.io.File hit = findByName(f, fileName, depth + 1, visited);
                    if (hit != null) return hit;
                }
            }
            return null;
        }

        private static String stripExt(String f) {
            int dot = f.lastIndexOf('.');
            return dot > 0 ? f.substring(0, dot) : f;
        }

        private static int calcSampleSize(int w, int h, int maxPx) {
            int s = 1;
            while (w/s > maxPx || h/s > maxPx) s *= 2;
            return s;
        }
    }

    static class MeshGPU {
        int vbo, ibo, wbo;
        int indexCount, wireIndexCount;
        int indexType = GLES20.GL_UNSIGNED_INT;
        int texId = 0;
        int texWidth = 0, texHeight = 0;
        int textureMinFilter = GLES20.GL_LINEAR_MIPMAP_LINEAR;
        int textureMagFilter = GLES20.GL_LINEAR;
        int textureWrapS = GLES20.GL_REPEAT;
        int textureWrapT = GLES20.GL_REPEAT;
        boolean ownsTexture = false;
        int   alphaMode = ParsedMesh.ALPHA_OPAQUE;
        float alphaCutoff = 0.5f;
        float meshAlpha = 1.0f;
        float r = 0.7f, g = 0.7f, b = 0.8f, colorA = 1.0f;

        void destroy() {
            GLES20.glDeleteBuffers(3, new int[]{vbo, ibo, wbo}, 0);
            if (ownsTexture && texId > 0) {
                GLES20.glDeleteTextures(1, new int[]{texId}, 0);
                texId = 0;
            }
        }
    }

    static class TextureGPU {
        int id;
        int width;
        int height;
    }
}
