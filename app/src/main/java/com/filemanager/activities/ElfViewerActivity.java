package com.filemanager.activities;
import com.filemanager.utils.FileUtils;

import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.utils.*;
import com.filemanager.models.FileItem;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class ElfViewerActivity extends AppCompatActivity {

    private String filePath;
    private File file;
    private byte[] raw;
    private boolean is64, isLE;
    private Map<String, Object> elfHeader = new LinkedHashMap<>();
    private List<Map<String, String>> sections = new ArrayList<>();
    private List<Map<String, String>> phdrs    = new ArrayList<>();
    private List<Map<String, String>> symbols  = new ArrayList<>();
    private List<Map<String, String>> dynamics = new ArrayList<>();
    private boolean elfValid = false;

    private LinearLayout tabBar;
    private FrameLayout content;
    private int currentTab = 0;
    private ExecutorService executor = Executors.newSingleThreadExecutor();

    private static final String[] TAB_NAMES = {"📋 ELF头", "📂 节区", "📄 程序头", "🔤 符号表", "🔗 动态", "🔬 Hex"};

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        filePath = getIntent().getStringExtra("path");
        if (filePath == null) { finish(); return; }
        file = new File(filePath);
        buildUI();
        loadFile();
    }

    private void buildUI() {
        Context c = this;
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeManager.colorSurface(c));
        setContentView(root);

        root.addView(buildToolbar());

        // Tab bar (horizontal scroll)
        HorizontalScrollView hsv = new HorizontalScrollView(c);
        hsv.setHorizontalScrollBarEnabled(false);
        tabBar = new LinearLayout(c);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int idx = i;
            Button b = new Button(c);
            b.setText(TAB_NAMES[i]);
            b.setTextSize(12);
            b.setBackgroundColor(i==0? ThemeManager.colorPrimaryContainer(c): Color.TRANSPARENT);
            b.setTextColor(i==0? ThemeManager.colorPrimary(c): ThemeManager.colorOnSurface(c));
            b.setTag("tab_"+i);
            b.setOnClickListener(v -> switchTab(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
            lp.setMargins(0,0,0,0);
            tabBar.addView(b, lp);
        }
        hsv.addView(tabBar);
        root.addView(hsv);

        content = new FrameLayout(c);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private View buildToolbar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorTopBar(this));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0,0,dp(4),0);
        bar.setMinimumHeight(dp(56));

        Button back = iconBtn("←");
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(52),dp(52)));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("⚙️ " + file.getName());
        title.setTextSize(16); title.setTextColor(ThemeManager.colorOnSurface(this));
        title.setSingleLine(true); title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        col.addView(title);
        TextView sub = new TextView(this);
        sub.setText("ELF 分析器  |  " + FileUtils.formatDate(file.lastModified()));
        sub.setTextSize(11); sub.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        col.addView(sub);
        bar.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        return bar;
    }

    // ── Loading ────────────────────────────────────────────────────────────────
    private void loadFile() {
        showLoading("正在读取 " + file.getName() + " ...");
        executor.execute(() -> {
            try {
                raw = FileUtils.readBytes(file, (int)Math.min(file.length(), 4*1024*1024));
                parseElf();
                runOnUiThread(() -> switchTab(0));
            } catch (Exception e) {
                runOnUiThread(() -> showError("读取失败: " + e.getMessage()));
            }
        });
    }

    private void showLoading(String msg) {
        content.removeAllViews();
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setGravity(Gravity.CENTER);
        ProgressBar pb = new ProgressBar(this);
        ll.addView(pb);
        TextView tv = new TextView(this);
        tv.setText(msg);
        tv.setTextColor(ThemeManager.colorOnSurface(this));
        tv.setGravity(Gravity.CENTER);
        ll.addView(tv);
        content.addView(ll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void showError(String msg) {
        content.removeAllViews();
        TextView tv = new TextView(this);
        tv.setText("❌ " + msg);
        tv.setTextColor(ThemeManager.colorOnSurface(this));
        tv.setPadding(dp(16),dp(16),dp(16),dp(16));
        content.addView(tv);
    }

    // ══════════════════════════════════════════════════════════════════════════
    // ELF PARSER
    // ══════════════════════════════════════════════════════════════════════════
    private void parseElf() {
        if (raw == null || raw.length < 64) return;
        // Magic check
        if (raw[0]!=0x7F || raw[1]!='E' || raw[2]!='L' || raw[3]!='F') return;
        elfValid = true;

        int ei_class = raw[4] & 0xFF;
        is64 = (ei_class == 2);
        int ei_data  = raw[5] & 0xFF;
        isLE = (ei_data == 1);

        elfHeader.put("Magic",        "7F 45 4C 46 (ELF)");
        elfHeader.put("Class",        is64? "ELF64":"ELF32");
        elfHeader.put("Endianness",   isLE? "Little-endian":"Big-endian");
        elfHeader.put("Version",      String.valueOf(raw[6]&0xFF));
        elfHeader.put("OS/ABI",       abiName(raw[7]&0xFF));
        int e_type = readU16(4);
        elfHeader.put("Type",         typeName(e_type));
        int e_machine = readU16(18);
        elfHeader.put("Machine",      machineName(e_machine));
        elfHeader.put("Entry Point",  String.format("0x%X", is64? readU64(24): readU32(24)));
        elfHeader.put("文件大小",       FileItem.formatSizeStatic(file.length()));

        if (is64) {
            long ph_off = readU64(32); int ph_num = readU16(56); int ph_sz = readU16(54);
            long sh_off = readU64(40); int sh_num = readU16(60); int sh_sz = readU16(58);
            int sh_strndx = readU16(62);
            elfHeader.put("PHdr 偏移",  String.format("0x%X (%d 个)", ph_off, ph_num));
            elfHeader.put("SHdr 偏移",  String.format("0x%X (%d 个)", sh_off, sh_num));
            parseSections64((int)sh_off, sh_num, sh_sz, sh_strndx);
            parsePhdrs64((int)ph_off, ph_num, ph_sz);
        } else {
            int ph_off = readU32(28); int ph_num = readU16(44); int ph_sz = readU16(42);
            int sh_off = readU32(32); int sh_num = readU16(48); int sh_sz = readU16(46);
            int sh_strndx = readU16(50);
            elfHeader.put("PHdr 偏移",  String.format("0x%X (%d 个)", ph_off, ph_num));
            elfHeader.put("SHdr 偏移",  String.format("0x%X (%d 个)", sh_off, sh_num));
            parseSections32(sh_off, sh_num, sh_sz, sh_strndx);
            parsePhdrs32(ph_off, ph_num, ph_sz);
        }
    }

    // ── Sections (32-bit) ──────────────────────────────────────────────────────
    private void parseSections32(int off, int num, int sz, int strndx) {
        sections.clear();
        if (off <= 0 || num <= 0 || off + num*sz > raw.length) return;
        // String table
        String[] names = sectionNames32(off, num, sz, strndx);
        for (int i = 0; i < num; i++) {
            int base = off + i*sz;
            if (base + 40 > raw.length) break;
            Map<String, String> sec = new LinkedHashMap<>();
            sec.put("名称",   names != null && i < names.length ? names[i] : "["+i+"]");
            sec.put("类型",   sectionType(readU32(base+4)));
            sec.put("标志",   sectionFlags32(readU32(base+8)));
            sec.put("地址",   String.format("0x%08X", readU32(base+12)));
            sec.put("偏移",   String.format("0x%08X", readU32(base+16)));
            sec.put("大小",   FileItem.formatSizeStatic(readU32(base+20)));
            sections.add(sec);
        }
        parseSymbols32(off, num, sz, names);
        parseDynamic32(off, num, sz, names);
    }

    private String[] sectionNames32(int off, int num, int sz, int strndx) {
        if (strndx <= 0 || strndx >= num) return null;
        int sbase = off + strndx*sz;
        if (sbase + 40 > raw.length) return null;
        int strtab_off = readU32(sbase+16);
        int strtab_sz  = readU32(sbase+20);
        String[] names = new String[num];
        for (int i = 0; i < num; i++) {
            int base = off + i*sz;
            if (base+4 > raw.length) break;
            int nameOff = readU32(base);
            names[i] = readStr(strtab_off + nameOff);
        }
        return names;
    }

    private void parseSymbols32(int sh_off, int sh_num, int sh_sz, String[] names) {
        symbols.clear();
        for (int i = 0; i < sh_num; i++) {
            int base = sh_off + i*sh_sz;
            if (base + 40 > raw.length) break;
            int type = readU32(base+4);
            if (type != 2 && type != 11) continue; // SHT_SYMTAB=2, SHT_DYNSYM=11
            int sym_off = readU32(base+16);
            int sym_sz  = readU32(base+20);
            int link    = readU32(base+24); // associated strtab section
            int strtab_off = 0;
            if (link > 0 && link < sh_num) {
                int lb = sh_off + link*sh_sz;
                strtab_off = readU32(lb+16);
            }
            int nSyms = sym_sz / 16;
            for (int s = 0; s < nSyms && s < 500; s++) {
                int sb = sym_off + s*16;
                if (sb + 16 > raw.length) break;
                Map<String, String> sym = new LinkedHashMap<>();
                sym.put("名称",  readStr(strtab_off + readU32(sb)));
                sym.put("值",    String.format("0x%08X", readU32(sb+4)));
                sym.put("大小",  String.valueOf(readU32(sb+8)));
                sym.put("类型",  symType(raw[sb+12] & 0xF));
                sym.put("绑定",  symBind((raw[sb+12]>>4) & 0xF));
                symbols.add(sym);
            }
            if (!symbols.isEmpty()) break;
        }
    }

    private void parseDynamic32(int sh_off, int sh_num, int sh_sz, String[] names) {
        dynamics.clear();
        for (int i = 0; i < sh_num; i++) {
            int base = sh_off + i*sh_sz;
            if (base + 40 > raw.length) break;
            if (readU32(base+4) != 6) continue; // SHT_DYNAMIC
            int dyn_off = readU32(base+16);
            int dyn_sz  = readU32(base+20);
            int link    = readU32(base+24);
            int strtab_off = 0;
            if (link > 0 && link < sh_num) {
                int lb = sh_off + link*sh_sz;
                strtab_off = readU32(lb+16);
            }
            int n = dyn_sz / 8;
            for (int d = 0; d < n; d++) {
                int db = dyn_off + d*8;
                if (db + 8 > raw.length) break;
                int tag = readU32(db);
                if (tag == 0) break;
                int val = readU32(db+4);
                Map<String, String> entry = new LinkedHashMap<>();
                entry.put("标签",  dynTag(tag));
                entry.put("值",    tag==1? readStr(strtab_off+val) : String.format("0x%X", val));
                dynamics.add(entry);
            }
            break;
        }
    }

    // ── Sections (64-bit) ──────────────────────────────────────────────────────
    private void parseSections64(int off, int num, int sz, int strndx) {
        sections.clear();
        if (off <= 0 || num <= 0 || off + num*sz > raw.length) return;
        String[] names = sectionNames64(off, num, sz, strndx);
        for (int i = 0; i < num; i++) {
            int base = off + i*sz;
            if (base + 64 > raw.length) break;
            Map<String, String> sec = new LinkedHashMap<>();
            sec.put("名称",  names != null && i < names.length ? names[i] : "["+i+"]");
            sec.put("类型",  sectionType(readU32(base+4)));
            sec.put("标志",  String.format("0x%X", readU64(base+8)));
            sec.put("地址",  String.format("0x%016X", readU64(base+16)));
            sec.put("偏移",  String.format("0x%016X", readU64(base+24)));
            sec.put("大小",  FileItem.formatSizeStatic(readU64(base+32)));
            sections.add(sec);
        }
    }

    private String[] sectionNames64(int off, int num, int sz, int strndx) {
        if (strndx <= 0 || strndx >= num) return null;
        int sbase = off + strndx*sz;
        if (sbase + 64 > raw.length) return null;
        int strtab_off = (int) readU64(sbase+24);
        String[] names = new String[num];
        for (int i = 0; i < num; i++) {
            int base = off + i*sz;
            if (base+4 > raw.length) break;
            int nameOff = readU32(base);
            names[i] = readStr(strtab_off + nameOff);
        }
        return names;
    }

    // ── Program headers ────────────────────────────────────────────────────────
    private void parsePhdrs32(int off, int num, int sz) {
        phdrs.clear();
        for (int i = 0; i < num; i++) {
            int base = off + i*sz;
            if (base + 32 > raw.length) break;
            Map<String, String> ph = new LinkedHashMap<>();
            ph.put("类型",   phType(readU32(base)));
            ph.put("偏移",   String.format("0x%08X", readU32(base+4)));
            ph.put("虚拟地址", String.format("0x%08X", readU32(base+8)));
            ph.put("物理地址", String.format("0x%08X", readU32(base+12)));
            ph.put("文件大小", FileItem.formatSizeStatic(readU32(base+16)));
            ph.put("内存大小", FileItem.formatSizeStatic(readU32(base+20)));
            ph.put("标志",   phFlags(readU32(base+24)));
            phdrs.add(ph);
        }
    }

    private void parsePhdrs64(int off, int num, int sz) {
        phdrs.clear();
        for (int i = 0; i < num; i++) {
            int base = off + i*sz;
            if (base + 56 > raw.length) break;
            Map<String, String> ph = new LinkedHashMap<>();
            ph.put("类型",   phType(readU32(base)));
            ph.put("标志",   phFlags(readU32(base+4)));
            ph.put("偏移",   String.format("0x%016X", readU64(base+8)));
            ph.put("虚拟地址", String.format("0x%016X", readU64(base+16)));
            ph.put("文件大小", FileItem.formatSizeStatic(readU64(base+32)));
            ph.put("内存大小", FileItem.formatSizeStatic(readU64(base+40)));
            phdrs.add(ph);
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // TAB RENDERING
    // ══════════════════════════════════════════════════════════════════════════
    private void switchTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < tabBar.getChildCount(); i++) {
            View v = tabBar.getChildAt(i);
            if (v instanceof Button) {
                v.setBackgroundColor(i==idx? ThemeManager.colorPrimaryContainer(this): Color.TRANSPARENT);
                ((Button)v).setTextColor(i==idx? ThemeManager.colorPrimary(this): ThemeManager.colorOnSurface(this));
            }
        }
        content.removeAllViews();
        if (!elfValid && idx > 0) { showError("无效的 ELF 文件，无法解析。"); return; }
        switch (idx) {
            case 0: content.addView(buildKVPage(elfHeader, elfValid? "✅ 有效 ELF":"⚠️ 无效/非ELF")); break;
            case 1: content.addView(buildTablePage(sections, new String[]{"名称","类型","标志","地址","偏移","大小"}, "共 "+sections.size()+" 个节区")); break;
            case 2: content.addView(buildTablePage(phdrs, new String[]{"类型","偏移","虚拟地址","文件大小","内存大小","标志"}, "共 "+phdrs.size()+" 个程序头")); break;
            case 3: content.addView(buildTablePage(symbols, new String[]{"名称","值","大小","类型","绑定"}, "共 "+symbols.size()+" 个符号 (最多 500)")); break;
            case 4: content.addView(buildTablePage(dynamics, new String[]{"标签","值"}, "共 "+dynamics.size()+" 个动态条目")); break;
            case 5: content.addView(buildHexPage()); break;
        }
    }

    private View buildKVPage(Map<String, Object> kv, String header) {
        ScrollView sv = new ScrollView(this);
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(12), dp(12), dp(12), dp(12));

        TextView hdr = new TextView(this);
        hdr.setText(header);
        hdr.setTextSize(14);
        hdr.setTextColor(ThemeManager.colorPrimary(this));
        hdr.setTypeface(null, Typeface.BOLD);
        hdr.setPadding(0, 0, 0, dp(8));
        ll.addView(hdr);

        int row = 0;
        for (Map.Entry<String, Object> e : kv.entrySet()) {
            LinearLayout rowV = new LinearLayout(this);
            rowV.setOrientation(LinearLayout.HORIZONTAL);
            rowV.setGravity(Gravity.CENTER_VERTICAL);
            rowV.setPadding(dp(8), dp(6), dp(8), dp(6));
            rowV.setBackgroundColor(row++%2==0? ThemeManager.colorSurface(this): ThemeManager.colorSurfaceVariant(this));

            TextView key = new TextView(this);
            key.setText(e.getKey());
            key.setTextSize(13);
            key.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            rowV.addView(key, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView val = new TextView(this);
            val.setText(String.valueOf(e.getValue()));
            val.setTextSize(13);
            val.setTextColor(ThemeManager.colorOnSurface(this));
            val.setTypeface(Typeface.MONOSPACE);
            val.setTextIsSelectable(true);
            rowV.addView(val, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f));
            ll.addView(rowV);
        }
        sv.addView(ll);
        return sv;
    }

    private View buildTablePage(List<Map<String, String>> data, String[] cols, String header) {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);

        TextView hdr = new TextView(this);
        hdr.setText(header);
        hdr.setTextSize(13);
        hdr.setTextColor(ThemeManager.colorPrimary(this));
        hdr.setPadding(dp(12), dp(8), dp(12), dp(4));
        outer.addView(hdr);

        if (data.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("(无数据)");
            empty.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            empty.setPadding(dp(16),dp(16),dp(16),dp(16));
            outer.addView(empty);
            return outer;
        }

        ScrollView sv = new ScrollView(this);
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        LinearLayout table = new LinearLayout(this);
        table.setOrientation(LinearLayout.VERTICAL);

        // Header row
        LinearLayout colHdr = new LinearLayout(this);
        colHdr.setOrientation(LinearLayout.HORIZONTAL);
        colHdr.setBackgroundColor(ThemeManager.colorPrimaryContainer(this));
        for (String col : cols) {
            TextView tv = new TextView(this);
            tv.setText(col);
            tv.setTextSize(11);
            tv.setTextColor(ThemeManager.colorPrimary(this));
            tv.setTypeface(null, Typeface.BOLD);
            tv.setPadding(dp(8), dp(6), dp(8), dp(6));
            tv.setMinWidth(dp(80));
            colHdr.addView(tv);
        }
        table.addView(colHdr);

        for (int r = 0; r < data.size(); r++) {
            Map<String, String> row = data.get(r);
            LinearLayout rowV = new LinearLayout(this);
            rowV.setOrientation(LinearLayout.HORIZONTAL);
            rowV.setGravity(Gravity.CENTER_VERTICAL);
            rowV.setBackgroundColor(r%2==0? ThemeManager.colorSurface(this): ThemeManager.colorSurfaceVariant(this));
            for (String col : cols) {
                String val = row.getOrDefault(col, "");
                TextView tv = new TextView(this);
                tv.setText(val);
                tv.setTextSize(11);
                tv.setTextColor(ThemeManager.colorOnSurface(this));
                tv.setTypeface(Typeface.MONOSPACE);
                tv.setPadding(dp(8), dp(5), dp(8), dp(5));
                tv.setMinWidth(dp(80));
                tv.setSingleLine(true);
                tv.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                rowV.addView(tv);
            }
            table.addView(rowV);
        }
        hsv.addView(table);
        sv.addView(hsv);
        outer.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        outer.setLayoutParams(svLp);
        return outer;
    }

    private View buildHexPage() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);

        TextView info = new TextView(this);
        info.setText(String.format("文件大小: %s  |  已读取: %s",
            FileItem.formatSizeStatic(file.length()),
            FileItem.formatSizeStatic(raw.length)));
        info.setTextSize(12);
        info.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
        info.setPadding(dp(12), dp(8), dp(12), dp(4));
        info.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        outer.addView(info);

        ScrollView sv = new ScrollView(this);
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        LinearLayout hexLayout = new LinearLayout(this);
        hexLayout.setOrientation(LinearLayout.VERTICAL);
        hexLayout.setPadding(dp(8), dp(4), dp(8), dp(8));

        int displayBytes = Math.min(raw.length, 4096);
        for (int row = 0; row * 16 < displayBytes; row++) {
            LinearLayout rowV = new LinearLayout(this);
            rowV.setOrientation(LinearLayout.HORIZONTAL);
            rowV.setGravity(Gravity.CENTER_VERTICAL);

            TextView offset = new TextView(this);
            offset.setText(String.format("%08X  ", row*16));
            offset.setTextSize(11); offset.setTypeface(Typeface.MONOSPACE);
            offset.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            rowV.addView(offset);

            StringBuilder ascii = new StringBuilder();
            for (int col = 0; col < 16; col++) {
                int i = row*16+col;
                if (i >= displayBytes) { TextView sp=new TextView(this);sp.setText("   ");sp.setTextSize(11);sp.setTypeface(Typeface.MONOSPACE);rowV.addView(sp); continue; }
                byte b = raw[i];
                TextView bv = new TextView(this);
                bv.setText(String.format("%02X ", b & 0xFF));
                bv.setTextSize(11);
                bv.setTypeface(Typeface.MONOSPACE);
                bv.setTextColor(b==0? ThemeManager.colorOnSurfaceVariant(this):
                        (b<0x20||b>0x7E)? Color.parseColor("#F0A000"): ThemeManager.colorOnSurface(this));
                rowV.addView(bv);
                ascii.append((b >= 0x20 && b <= 0x7E) ? (char)b : '.');
                if (col == 7) { TextView sp=new TextView(this);sp.setText(" ");sp.setTextSize(11);sp.setTypeface(Typeface.MONOSPACE);rowV.addView(sp); }
            }
            TextView asciiV = new TextView(this);
            asciiV.setText("  |" + ascii + "|");
            asciiV.setTextSize(11); asciiV.setTypeface(Typeface.MONOSPACE);
            asciiV.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            rowV.addView(asciiV);
            hexLayout.addView(rowV);
        }
        if (raw.length > 4096) {
            TextView more = new TextView(this);
            more.setText("\n... (仅显示前 4KB，完整编辑请使用 Hex 编辑器)");
            more.setTextColor(ThemeManager.colorOnSurfaceVariant(this));
            more.setTextSize(12);
            hexLayout.addView(more);
        }
        hsv.addView(hexLayout);
        sv.addView(hsv);
        outer.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return outer;
    }

    // ══════════════════════════════════════════════════════════════════════════
    // BINARY READING HELPERS
    // ══════════════════════════════════════════════════════════════════════════
    private int readU16(int off) {
        if (off+2 > raw.length) return 0;
        return isLE
            ? ((raw[off]&0xFF) | ((raw[off+1]&0xFF)<<8))
            : (((raw[off]&0xFF)<<8) | (raw[off+1]&0xFF));
    }
    private int readU32(int off) {
        if (off+4 > raw.length) return 0;
        return isLE
            ? ((raw[off]&0xFF)|((raw[off+1]&0xFF)<<8)|((raw[off+2]&0xFF)<<16)|((raw[off+3]&0xFF)<<24))
            : (((raw[off]&0xFF)<<24)|((raw[off+1]&0xFF)<<16)|((raw[off+2]&0xFF)<<8)|(raw[off+3]&0xFF));
    }
    private long readU64(int off) {
        if (off+8 > raw.length) return 0;
        long lo = readU32(off) & 0xFFFFFFFFL;
        long hi = readU32(off+4) & 0xFFFFFFFFL;
        return isLE ? (lo | (hi<<32)) : ((lo<<32) | hi);
    }
    private String readStr(int off) {
        if (off < 0 || off >= raw.length) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = off; i < raw.length && raw[i] != 0; i++) sb.append((char)(raw[i]&0xFF));
        return sb.toString();
    }

    // ── Name mappings ──────────────────────────────────────────────────────────
    private String abiName(int v) {
        switch(v){case 0:return "System V";case 3:return "Linux";case 9:return "FreeBSD";default:return "0x"+Integer.toHexString(v);}
    }
    private String typeName(int v) {
        switch(v){case 0:return "ET_NONE";case 1:return "ET_REL (可重定位)";case 2:return "ET_EXEC (可执行)";case 3:return "ET_DYN (共享库)";case 4:return "ET_CORE";default:return "0x"+Integer.toHexString(v);}
    }
    private String machineName(int v) {
        switch(v){case 3:return "x86";case 40:return "ARM";case 62:return "x86-64";case 183:return "AArch64 (ARM64)";default:return "0x"+Integer.toHexString(v);}
    }
    private String sectionType(int v) {
        switch(v){case 0:return "NULL";case 1:return "PROGBITS";case 2:return "SYMTAB";case 3:return "STRTAB";case 4:return "RELA";case 6:return "DYNAMIC";case 8:return "NOBITS";case 9:return "REL";case 11:return "DYNSYM";default:return "0x"+Integer.toHexString(v);}
    }
    private String sectionFlags32(int v) {
        StringBuilder sb=new StringBuilder();
        if((v&1)!=0) sb.append("W");if((v&2)!=0) sb.append("A");if((v&4)!=0) sb.append("X");
        return sb.length()>0?sb.toString():"---";
    }
    private String phType(int v) {
        switch(v){case 0:return "NULL";case 1:return "LOAD";case 2:return "DYNAMIC";case 3:return "INTERP";case 4:return "NOTE";case 6:return "PHDR";case 7:return "TLS";default:return "0x"+Integer.toHexString(v);}
    }
    private String phFlags(int v) {
        String f="";
        if((v&4)!=0) f+="R";if((v&2)!=0) f+="W";if((v&1)!=0) f+="X";
        return f.isEmpty()?"---":f;
    }
    private String symType(int v) {
        switch(v){case 0:return "NOTYPE";case 1:return "OBJECT";case 2:return "FUNC";case 3:return "SECTION";case 4:return "FILE";default:return String.valueOf(v);}
    }
    private String symBind(int v) {
        switch(v){case 0:return "LOCAL";case 1:return "GLOBAL";case 2:return "WEAK";default:return String.valueOf(v);}
    }
    private String dynTag(int v) {
        switch(v){case 1:return "NEEDED";case 5:return "STRTAB";case 6:return "SYMTAB";case 10:return "STRSZ";case 12:return "INIT";case 13:return "FINI";case 14:return "SONAME";case 15:return "RPATH";case 23:return "JMPREL";case 25:return "INIT_ARRAY";case 26:return "FINI_ARRAY";default:return "0x"+Integer.toHexString(v);}
    }

    private Button iconBtn(String t) { Button b=new Button(this);b.setText(t);b.setTextSize(18);b.setBackgroundColor(Color.TRANSPARENT);b.setTextColor(ThemeManager.colorOnSurface(this));b.setPadding(0,0,0,0);b.setMinWidth(0);b.setMinimumWidth(0);return b; }
    private int dp(int v) { return Math.round(v*getResources().getDisplayMetrics().density); }

    @Override protected void onDestroy() { super.onDestroy(); executor.shutdownNow(); }
}
