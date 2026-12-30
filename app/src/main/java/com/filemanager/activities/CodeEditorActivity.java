package com.filemanager.activities;
import com.filemanager.utils.FileUtils;
import com.filemanager.utils.SmaliToJavaConverter;

import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.text.*;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.filemanager.utils.*;

import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

public class CodeEditorActivity extends AppCompatActivity
{

    private String filePath;
    private File file;
    private EditText editor;
    private TextView lineNumbers;
    private TextView statusBar;          // line:col + encoding
    private boolean isDirty = false;
    private String originalContent = "";
    private LinearLayout findBar;
    private EditText findField, replaceField;
    private TextView findCountLabel;
    private int findPos = 0;
    private String lang = "txt";
    private ExecutorService executor = Executors.newSingleThreadExecutor();
    private TextView dirtyDot;
    private boolean wordWrap = false;
    private int fontSize = 14;
    private HorizontalScrollView editorHScroll;

    // ── Undo / Redo ──────────────────────────────────────────────────────────
    private static final int UNDO_STACK_MAX = 200;
    private final Deque<UndoState> undoStack = new ArrayDeque<>();
    private final Deque<UndoState> redoStack = new ArrayDeque<>();
    private boolean applyingUndo = false;

    private static class UndoState {
        final String text;
        final int sel;
        UndoState(String t, int s) { text = t; sel = s; }
    }

    private void pushUndo(String text, int sel) {
        if (applyingUndo) return;
        if (!undoStack.isEmpty() && undoStack.peek().text.equals(text)) return;
        undoStack.push(new UndoState(text, sel));
        if (undoStack.size() > UNDO_STACK_MAX) {
            // remove last (oldest)
            Iterator<UndoState> it = undoStack.descendingIterator();
            UndoState last = null;
            while (it.hasNext()) last = it.next();
            if (last != null) undoStack.remove(last);
        }
        redoStack.clear();
    }

    private void undo() {
        if (undoStack.isEmpty()) return;
        UndoState cur = new UndoState(editor.getText().toString(), editor.getSelectionStart());
        redoStack.push(cur);
        UndoState prev = undoStack.pop();
        applyingUndo = true;
        editor.setText(prev.text);
        editor.setSelection(Math.min(prev.sel, prev.text.length()));
        applyingUndo = false;
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        UndoState cur = new UndoState(editor.getText().toString(), editor.getSelectionStart());
        undoStack.push(cur);
        UndoState next = redoStack.pop();
        applyingUndo = true;
        editor.setText(next.text);
        editor.setSelection(Math.min(next.sel, next.text.length()));
        applyingUndo = false;
    }

    // ── Syntax color schemes ──────────────────────────────────────────────────
    private static final Map<String, String[]> LANG_KEYWORDS = new HashMap<>();

    static {
        LANG_KEYWORDS.put("java",   new String[]{"public","private","protected","class","interface","extends","implements",
                "static","final","void","int","long","String","boolean","float","double","return","new","this","super",
                "if","else","for","while","switch","case","break","continue","try","catch","finally","throw","throws",
                "import","package","instanceof","abstract","native","synchronized","transient","volatile","enum"});
        LANG_KEYWORDS.put("kt",     new String[]{"fun","val","var","class","object","interface","override","when","is","in",
                "null","true","false","return","if","else","for","while","import","package","data","companion","by",
                "lateinit","suspend","coroutine","inline","reified","sealed","abstract","open","internal","private",
                "protected","public","init","constructor","get","set","lazy","it","as","to","let","run","also","apply"});
        LANG_KEYWORDS.put("py",     new String[]{"def","class","import","from","as","return","if","elif","else","for",
                "while","try","except","finally","with","lambda","None","True","False","pass","break","continue","raise",
                "yield","in","not","and","or","is","del","global","nonlocal","assert","async","await","property"});
        LANG_KEYWORDS.put("js",     new String[]{"function","const","let","var","class","extends","return","if","else",
                "for","while","switch","case","break","continue","try","catch","finally","new","this","null","undefined",
                "true","false","import","export","async","await","of","in","instanceof","typeof","delete","void","yield",
                "static","get","set","from","default","throw","super"});
        LANG_KEYWORDS.put("ts",     new String[]{"function","const","let","var","class","extends","return","if","else",
                "for","while","switch","case","break","continue","try","catch","finally","new","this","null","undefined",
                "true","false","import","export","async","await","of","in","instanceof","typeof","delete","void","yield",
                "static","get","set","from","default","throw","super","interface","type","enum","namespace","abstract",
                "readonly","private","protected","public","implements","declare","module","any","string","number","boolean"});
        LANG_KEYWORDS.put("gd",     new String[]{"func","var","const","class","extends","return","if","elif","else","for",
                "while","match","when","break","continue","pass","null","true","false","signal","enum","onready","export",
                "tool","yield","await","super","self","static","is","in","not","and","or","as","preload","load"});
        LANG_KEYWORDS.put("cpp",    new String[]{"class","struct","public","private","protected","virtual","override",
                "static","const","int","long","short","char","void","bool","float","double","unsigned","signed",
                "return","new","delete","this","if","else","for","while","do","switch","case","break","continue",
                "namespace","include","define","typedef","template","typename","auto","nullptr","true","false",
                "try","catch","throw","explicit","inline","mutable","operator","friend","using","enum"});
        LANG_KEYWORDS.put("c",      new String[]{"struct","typedef","static","const","int","long","short","char","void",
                "float","double","unsigned","signed","return","if","else","for","while","do","switch","case","break",
                "continue","include","define","enum","union","sizeof","extern","register","volatile","auto","goto"});
        LANG_KEYWORDS.put("sh",     new String[]{"if","then","else","elif","fi","for","while","do","done","case","esac",
                "function","return","echo","export","local","source","read","shift","set","unset","exit","trap",
                "break","continue","declare","readonly","printf","test","true","false","select","until"});
        LANG_KEYWORDS.put("rs",     new String[]{"fn","let","mut","const","pub","use","mod","impl","struct","enum",
                "trait","match","if","else","for","while","loop","return","self","Self","true","false","Some","None",
                "Ok","Err","where","type","crate","super","move","ref","as","in","dyn","async","await","box","unsafe"});
        LANG_KEYWORDS.put("cs",     new String[]{"public","private","protected","internal","class","interface","struct",
                "enum","namespace","using","return","void","int","long","string","bool","float","double","char","byte",
                "static","readonly","const","if","else","for","foreach","while","switch","case","break","continue",
                "try","catch","finally","throw","new","this","base","null","true","false","abstract","virtual",
                "override","sealed","async","await","var","dynamic","object","delegate","event","partial","params"});
        LANG_KEYWORDS.put("go",     new String[]{"func","var","const","type","struct","interface","package","import",
                "return","if","else","for","range","switch","case","break","continue","go","chan","select","defer",
                "map","nil","true","false","make","new","len","cap","append","copy","delete","close","panic","recover"});
        LANG_KEYWORDS.put("lua",    new String[]{"function","local","return","if","then","elseif","else","end","for",
                "while","do","repeat","until","break","in","nil","true","false","and","or","not","self"});
        LANG_KEYWORDS.put("php",    new String[]{"function","class","interface","extends","implements","public","private",
                "protected","static","final","abstract","return","if","elseif","else","for","foreach","while","do",
                "switch","case","break","continue","try","catch","finally","throw","new","echo","print","var",
                "null","true","false","array","list","isset","empty","unset","use","namespace","require","include"});
        LANG_KEYWORDS.put("rb",     new String[]{"def","class","module","include","extend","return","if","elsif","else",
                "unless","while","until","for","do","end","begin","rescue","ensure","raise","yield","self","super",
                "nil","true","false","and","or","not","in","then","when","case","attr_accessor","attr_reader",
                "attr_writer","initialize","require","puts","print","p"});
        LANG_KEYWORDS.put("smali",  new String[]{".class",".super",".implements",".source",".field",".method",
                ".end","method","constructor","invoke-virtual","invoke-direct","invoke-static","invoke-interface",
                "invoke-super","return-void","return","move-result","move-result-object","new-instance",
                "const-string","const/4","iget","iput","sget","sput","if-eqz","if-nez","if-eq","if-ne",
                "goto","throw","monitor-enter","monitor-exit","check-cast","instance-of",
                "public","private","protected","static","final","abstract","synthetic","bridge"});
        LANG_KEYWORDS.put("swift", new String[]{"override","static","final","public","private","internal","return","if","else","guard","for","while",
                "switch","case","break","continue","do","try","catch","throw","throws","import","init","deinit",
                "self","super","nil","true","false","in","as","is","where","defer","typealias","associatedtype",
                "weak","unowned","lazy","mutating","nonmutating","subscript","willSet","didSet","get","set"});
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        filePath = getIntent().getStringExtra("path");
        if (filePath == null) { finish(); return; }
        file = new File(filePath);
        lang = getExtension(file.getName());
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
        root.addView(buildFindBar());
        root.addView(buildSymbolBar());

        // Editor area
        editorHScroll = new HorizontalScrollView(c);
        editorHScroll.setFillViewport(true);
        LinearLayout editorRow = new LinearLayout(c);
        editorRow.setOrientation(LinearLayout.HORIZONTAL);
        editorHScroll.addView(editorRow);

        // Line numbers
        lineNumbers = new TextView(c);
        lineNumbers.setTextSize(fontSize);
        lineNumbers.setTypeface(Typeface.MONOSPACE);
        lineNumbers.setTextColor(Color.parseColor("#888888"));
        lineNumbers.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        lineNumbers.setPadding(dp(6), dp(8), dp(6), dp(8));
        lineNumbers.setGravity(Gravity.TOP | Gravity.END);
        editorRow.addView(lineNumbers, new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.MATCH_PARENT));

        // Editor
        editor = new EditText(c);
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setTextSize(fontSize);
        editor.setTextColor(ThemeManager.colorOnSurface(c));
        editor.setBackgroundColor(Color.TRANSPARENT);
        editor.setPadding(dp(8), dp(8), dp(8), dp(80));
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        editor.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);

        editor.addTextChangedListener(new EditorTextWatcher());

        editorRow.addView(editor, new LinearLayout.LayoutParams(
                wordWrap ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView sv = new ScrollView(c);
        sv.addView(editorHScroll, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(buildStatusBar());
    }

    // Custom EditText to expose onSelectionChanged
    // Since we can't subclass inline easily, we use a workaround via addTextChangedListener + cursor watch
    // Actually EditText doesn't have setOnSelectionChangedListener — we'll poll on text change
    // Patch: override editor after buildUI using a simple anonymous class

    private View buildToolbar() {
        Context c = this;
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorTopBar(c));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, dp(4), 0);
        bar.setMinimumHeight(dp(52));

        Button back = iconBtn("←");
        back.setOnClickListener(v -> confirmClose());
        bar.addView(back, lp(dp(48), dp(48)));

        TextView title = new TextView(c);
        title.setText(file.getName());
        title.setTextSize(15);
        title.setTextColor(ThemeManager.colorOnSurface(c));
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        title.setPadding(dp(4), 0, 0, 0);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        dirtyDot = new TextView(c);
        dirtyDot.setText(" ●");
        dirtyDot.setTextSize(14);
        dirtyDot.setTextColor(ThemeManager.colorPrimary(c));
        dirtyDot.setVisibility(View.GONE);
        bar.addView(dirtyDot);

        // Font size
        Button fontMinus = iconBtn("A-");
        fontMinus.setTextSize(13);
        fontMinus.setOnClickListener(v -> changeFontSize(-1));
        bar.addView(fontMinus, lp(dp(44), dp(48)));

        Button fontPlus = iconBtn("A+");
        fontPlus.setTextSize(13);
        fontPlus.setOnClickListener(v -> changeFontSize(1));
        bar.addView(fontPlus, lp(dp(44), dp(48)));

        Button save = iconBtn("💾");
        save.setOnClickListener(v -> saveFile());
        bar.addView(save, lp(dp(46), dp(48)));

        Button find = iconBtn("🔍");
        find.setOnClickListener(v -> toggleFindBar());
        bar.addView(find, lp(dp(46), dp(48)));

        Button more = iconBtn("⋮");
        more.setOnClickListener(v -> showMoreMenu(more));
        bar.addView(more, lp(dp(44), dp(48)));

        // Smali → Java button (only shown for .smali files)
        if (lang.equals("smali")) {
            Button smaliBtn = new Button(this);
            smaliBtn.setText("→ Java");
            smaliBtn.setTextSize(12);
            smaliBtn.setTextColor(ThemeManager.colorPrimary(this));
            smaliBtn.setBackgroundColor(Color.TRANSPARENT);
            smaliBtn.setPadding(dp(4), 0, dp(8), 0);
            smaliBtn.setOnClickListener(v -> showSmaliConvertDialog());
            bar.addView(smaliBtn);
        }

        return bar;
    }

    private View buildFindBar() {
        Context c = this;
        findBar = new LinearLayout(c);
        findBar.setOrientation(LinearLayout.VERTICAL);
        findBar.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        findBar.setVisibility(View.GONE);
        findBar.setPadding(dp(8), dp(4), dp(8), dp(4));

        // Row 1: find field + navigation
        LinearLayout row1 = new LinearLayout(c);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);

        findField = new EditText(c);
        findField.setHint("查找…");
        findField.setTextSize(13);
        findField.setTextColor(ThemeManager.colorOnSurface(c));
        findField.setSingleLine(true);
        findField.addTextChangedListener(new SimpleTextWatcher() {
            @Override public void onTextChanged(CharSequence s, int st, int b, int cnt) {
                updateFindCount(s.toString());
            }
        });
        row1.addView(findField, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        findCountLabel = new TextView(c);
        findCountLabel.setTextSize(12);
        findCountLabel.setTextColor(Color.parseColor("#888888"));
        findCountLabel.setPadding(dp(4), 0, dp(4), 0);
        row1.addView(findCountLabel);

        Button prevBtn = iconBtn("▲");
        prevBtn.setTextSize(14);
        prevBtn.setOnClickListener(v -> findPrev(findField.getText().toString()));
        row1.addView(prevBtn, lp(dp(36), dp(36)));

        Button nextBtn = iconBtn("▼");
        nextBtn.setTextSize(14);
        nextBtn.setOnClickListener(v -> findNext(findField.getText().toString(), false));
        row1.addView(nextBtn, lp(dp(36), dp(36)));

        findBar.addView(row1);

        // Row 2: replace field + buttons
        LinearLayout row2 = new LinearLayout(c);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER_VERTICAL);

        replaceField = new EditText(c);
        replaceField.setHint("替换为…");
        replaceField.setTextSize(13);
        replaceField.setTextColor(ThemeManager.colorOnSurface(c));
        replaceField.setSingleLine(true);
        row2.addView(replaceField, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button replaceOne = new Button(c);
        replaceOne.setText("替换");
        replaceOne.setTextSize(12);
        replaceOne.setTextColor(ThemeManager.colorPrimary(c));
        replaceOne.setBackgroundColor(Color.TRANSPARENT);
        replaceOne.setOnClickListener(v -> replaceNext(findField.getText().toString(), replaceField.getText().toString()));
        row2.addView(replaceOne);

        Button replaceAll = new Button(c);
        replaceAll.setText("全部");
        replaceAll.setTextSize(12);
        replaceAll.setTextColor(ThemeManager.colorPrimary(c));
        replaceAll.setBackgroundColor(Color.TRANSPARENT);
        replaceAll.setOnClickListener(v -> replaceAll(findField.getText().toString(), replaceField.getText().toString()));
        row2.addView(replaceAll);

        findBar.addView(row2);
        return findBar;
    }

    private View buildSymbolBar() {
        Context c = this;
        HorizontalScrollView scroll = new HorizontalScrollView(c);
        scroll.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        scroll.setHorizontalScrollBarEnabled(false);

        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), dp(2), dp(4), dp(2));

        String[] symbols = {"Tab","↵","{","}","(",")",";","\"","'","[","]","<",">","=","+","-","*","/",
                "\\","!","&","|","^","~","@","#","$","%","?",":",".",","};

        for (String sym : symbols) {
            Button btn = new Button(c);
            btn.setText(sym);
            btn.setTextSize(sym.length() > 2 ? 11 : 14);
            btn.setTypeface(Typeface.MONOSPACE);
            btn.setTextColor(ThemeManager.colorOnSurface(c));
            btn.setBackgroundColor(Color.TRANSPARENT);
            btn.setPadding(dp(sym.length() > 2 ? 10 : 6), dp(2), dp(sym.length() > 2 ? 10 : 6), dp(2));
            btn.setMinWidth(0);
            btn.setMinimumWidth(0);
            btn.setMinHeight(0);
            btn.setMinimumHeight(0);
            btn.setOnClickListener(v -> insertSymbol(sym));
            bar.addView(btn);

            // Divider after Tab and ↵
            if (sym.equals("↵") || sym.equals("}") || sym.equals(")") || sym.equals("]")) {
                View div = new View(c);
                div.setBackgroundColor(Color.parseColor("#33888888"));
                bar.addView(div, new LinearLayout.LayoutParams(dp(1), dp(24)));
            }
        }

        scroll.addView(bar);
        return scroll;
    }

    private void insertSymbol(String sym) {
        int start = Math.max(editor.getSelectionStart(), 0);
        int end   = Math.max(editor.getSelectionEnd(), 0);
        if (start > end) { int t = start; start = end; end = t; }

        switch (sym) {
            case "Tab":
                editor.getText().replace(start, end, "    ");
                break;
            case "↵":
                // Smart newline: copy leading whitespace of current line
                String text = editor.getText().toString();
                int lineStart = text.lastIndexOf('\n', start - 1) + 1;
                StringBuilder indent = new StringBuilder("\n");
                for (int i = lineStart; i < text.length() && (text.charAt(i) == ' ' || text.charAt(i) == '\t'); i++)
                    indent.append(text.charAt(i));
                editor.getText().replace(start, end, indent.toString());
                break;
            default:
                // Auto-pair brackets/quotes
                String paired = getPair(sym);
                if (paired != null && start == end) {
                    editor.getText().replace(start, end, sym + paired);
                    editor.setSelection(start + 1);
                } else {
                    editor.getText().replace(start, end, sym);
                }
        }
    }

    private String getPair(String s) {
        switch (s) {
            case "(": return ")";
            case "{": return "}";
            case "[": return "]";
            case "\"": return "\"";
            case "'": return "'";
            case "<": return ">";
            default: return null;
        }
    }

    private View buildStatusBar() {
        Context c = this;
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ThemeManager.colorSurfaceVariant(c));
        bar.setPadding(dp(10), dp(3), dp(10), dp(3));
        bar.setGravity(Gravity.CENTER_VERTICAL);

        statusBar = new TextView(c);
        statusBar.setTextSize(11);
        statusBar.setTextColor(Color.parseColor("#888888"));
        statusBar.setTypeface(Typeface.MONOSPACE);
        bar.addView(statusBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView langLabel = new TextView(c);
        langLabel.setText(lang.toUpperCase());
        langLabel.setTextSize(11);
        langLabel.setTextColor(Color.parseColor("#888888"));
        bar.addView(langLabel);

        return bar;
    }

    private void updateStatusBar() {
        if (statusBar == null || editor == null) return;
        String text = editor.getText().toString();
        int cursor = Math.max(editor.getSelectionStart(), 0);
        int line = 1, col = 1;
        for (int i = 0; i < cursor && i < text.length(); i++) {
            if (text.charAt(i) == '\n') { line++; col = 1; } else { col++; }
        }
        int total = 1;
        for (char ch : text.toCharArray()) if (ch == '\n') total++;
        statusBar.setText(String.format("第 %d 行  第 %d 列  共 %d 行  %d 字符", line, col, total, text.length()));
    }

    // ── File I/O ──────────────────────────────────────────────────────────────
    private void loadFile() {
        executor.execute(() -> {
            try {
                String content = FileUtils.readText(file);
                runOnUiThread(() -> {
                    applyingUndo = true;
                    editor.setText(content);
                    applyingUndo = false;
                    originalContent = content;
                    isDirty = false;
                    dirtyDot.setVisibility(View.GONE);
                    updateLineNumbers();
                    updateStatusBar();
                    highlightSyntax();
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "打开失败: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void saveFile() {
        executor.execute(() -> {
            try {
                FileUtils.writeText(file, editor.getText().toString());
                runOnUiThread(() -> {
                    isDirty = false;
                    originalContent = editor.getText().toString();
                    dirtyDot.setVisibility(View.GONE);
                    Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "保存失败: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void confirmClose() {
        if (!isDirty) { finish(); return; }
        new AlertDialog.Builder(this)
            .setTitle("未保存的更改")
            .setMessage("文件已修改，是否保存？")
            .setPositiveButton("保存并退出", (d, w) -> { saveFile(); finish(); })
            .setNegativeButton("放弃更改", (d, w) -> finish())
            .setNeutralButton("取消", null).show();
    }

    // ── Text watcher ─────────────────────────────────────────────────────────
    private class EditorTextWatcher implements TextWatcher {
        private String beforeText;
        private int beforeSel;

        @Override
        public void beforeTextChanged(CharSequence s, int st, int c, int a) {
            if (!applyingUndo) {
                beforeText = s.toString();
                beforeSel  = editor.getSelectionStart();
            }
        }

        @Override
        public void onTextChanged(CharSequence s, int st, int b, int c) {
            if (!applyingUndo && beforeText != null) {
                pushUndo(beforeText, beforeSel);
            }
        }

        @Override
        public void afterTextChanged(Editable s) {
            if (!applyingUndo) {
                isDirty = true;
                dirtyDot.setVisibility(View.VISIBLE);
                updateLineNumbers();
                updateStatusBar();
                scheduleSyntaxHighlight();
                handleAutoIndent(s);
            }
        }
    }

    private boolean pendingAutoIndent = false;

    private void handleAutoIndent(Editable s) {
        if (pendingAutoIndent) return;
        String text = s.toString();
        int cursor = editor.getSelectionStart();
        if (cursor < 1 || cursor > text.length()) return;
        if (text.charAt(cursor - 1) != '\n') return;

        // Find indentation of previous line
        int prevLineStart = text.lastIndexOf('\n', cursor - 2) + 1;
        StringBuilder indent = new StringBuilder();
        for (int i = prevLineStart; i < cursor - 1 && i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == ' ' || ch == '\t') indent.append(ch);
            else break;
        }
        // Extra indent if previous line ends with { : (
        String prevLine = text.substring(prevLineStart, cursor - 1).trim();
        if (prevLine.endsWith("{") || prevLine.endsWith(":") || prevLine.endsWith("(")) {
            indent.append("    ");
        }
        if (indent.length() == 0) return;

        final String indentStr = indent.toString();
        final int insertAt = cursor;
        pendingAutoIndent = true;
        new Handler(Looper.getMainLooper()).post(() -> {
            applyingUndo = true;
            editor.getText().insert(insertAt, indentStr);
            applyingUndo = false;
            pendingAutoIndent = false;
        });
    }

    // ── Line numbers ──────────────────────────────────────────────────────────
    private void updateLineNumbers() {
        String text = editor.getText().toString();
        int lines = 1;
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) == '\n') lines++;
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= lines; i++) sb.append(i).append('\n');
        lineNumbers.setText(sb.toString());
        // Adjust width based on digit count
        int digits = String.valueOf(lines).length();
        int w = dp(16 + digits * 9);
        ViewGroup.LayoutParams lp2 = lineNumbers.getLayoutParams();
        lp2.width = w;
        lineNumbers.setLayoutParams(lp2);
    }

    // ── Syntax highlight ──────────────────────────────────────────────────────
    private Runnable highlightRunnable;
    private Handler highlightHandler = new Handler(Looper.getMainLooper());
    private static final int HIGHLIGHT_MAX_LEN = 50000; // skip for very large files

    private void scheduleSyntaxHighlight() {
        if (highlightRunnable != null) highlightHandler.removeCallbacks(highlightRunnable);
        highlightRunnable = this::highlightSyntax;
        highlightHandler.postDelayed(highlightRunnable, 500);
    }

    private void highlightSyntax() {
        if (!isSupportedLang()) return;
        Editable text = editor.getText();
        if (text.length() > HIGHLIGHT_MAX_LEN) return; // skip large files
        int sel = editor.getSelectionStart();

        // Clear existing spans
        ForegroundColorSpan[] spans = text.getSpans(0, text.length(), ForegroundColorSpan.class);
        for (ForegroundColorSpan s : spans) text.removeSpan(s);

        String str = text.toString();

        // Order matters: comments and strings first so keywords inside them aren't colored
        if (lang.equals("xml") || lang.equals("html")) {
            highlightXml(text, str);
        } else if (lang.equals("json")) {
            highlightJson(text, str);
        } else if (lang.equals("smali")) {
            highlightSmali(text, str);
        } else {
            // Block comments
            applyPattern(text, str, Pattern.compile("/\\*[\\s\\S]*?\\*/"),
                    Color.parseColor("#6A9955"));
            // Line comments (// and #)
            applyPattern(text, str, Pattern.compile("(//[^\n]*|#[^\n]*)"),
                    Color.parseColor("#6A9955"));
            // String literals (double + single, avoid crossing lines)
            applyPattern(text, str, Pattern.compile("\"(\\\\.|[^\"\n])*\"|'(\\\\.|[^'\n])*'"),
                    Color.parseColor("#CE9178"));
            // Numbers
            applyPattern(text, str, Pattern.compile("\\b(0x[0-9a-fA-F]+|\\d+\\.?\\d*([eE][+-]?\\d+)?[fFdDlL]?)\\b"),
                    Color.parseColor("#B5CEA8"));
            // Keywords
            String[] kws = LANG_KEYWORDS.getOrDefault(lang, new String[0]);
            if (kws.length > 0) {
                String pattern = "\\b(" + String.join("|", kws) + ")\\b";
                applyPattern(text, str, Pattern.compile(pattern), Color.parseColor("#569CD6"));
            }
            // Types/classes (PascalCase)
            applyPattern(text, str, Pattern.compile("\\b[A-Z][a-zA-Z0-9_]*\\b"),
                    Color.parseColor("#4EC9B0"));
            // Function calls
            applyPattern(text, str, Pattern.compile("\\b([a-zA-Z_][a-zA-Z0-9_]*)(?=\\s*\\()"),
                    Color.parseColor("#DCDCAA"));
        }

        try { editor.setSelection(Math.min(sel, text.length())); } catch (Exception ignored) {}
    }

    private void highlightXml(Editable text, String str) {
        // Tags
        applyPattern(text, str, Pattern.compile("</?[a-zA-Z][a-zA-Z0-9_.:]*"),
                Color.parseColor("#569CD6"));
        // Attribute names
        applyPattern(text, str, Pattern.compile("\\b[a-zA-Z_:][a-zA-Z0-9_:.]*(?=\\s*=)"),
                Color.parseColor("#9CDCFE"));
        // Attribute values
        applyPattern(text, str, Pattern.compile("\"[^\"]*\"|'[^']*'"),
                Color.parseColor("#CE9178"));
        // Comments
        applyPattern(text, str, Pattern.compile("<!--[\\s\\S]*?-->"),
                Color.parseColor("#6A9955"));
        // Closing >
        applyPattern(text, str, Pattern.compile("[<>/]"), Color.parseColor("#808080"));
    }

    private void highlightJson(Editable text, String str) {
        // String keys
        applyPattern(text, str, Pattern.compile("\"(\\\\.|[^\"\n])*\"\\s*:"),
                Color.parseColor("#9CDCFE"));
        // String values
        applyPattern(text, str, Pattern.compile(":\\s*\"(\\\\.|[^\"\n])*\""),
                Color.parseColor("#CE9178"));
        // Numbers
        applyPattern(text, str, Pattern.compile(":\\s*-?\\d+\\.?\\d*([eE][+-]?\\d+)?"),
                Color.parseColor("#B5CEA8"));
        // null/true/false
        applyPattern(text, str, Pattern.compile("\\b(null|true|false)\\b"),
                Color.parseColor("#569CD6"));
    }

    private void highlightSmali(Editable text, String str) {
        // Comments
        applyPattern(text, str, Pattern.compile("#[^\n]*"), Color.parseColor("#6A9955"));
        // Directives (.class .method etc.)
        applyPattern(text, str, Pattern.compile("^\\.\\w+", Pattern.MULTILINE), Color.parseColor("#C586C0"));
        // Labels (:cond_0 etc.)
        applyPattern(text, str, Pattern.compile("^\\s*:[a-zA-Z_][a-zA-Z0-9_]*", Pattern.MULTILINE), Color.parseColor("#DCDCAA"));
        // Type descriptors Ljava/... ;
        applyPattern(text, str, Pattern.compile("L[a-zA-Z][a-zA-Z0-9/_$]*;"), Color.parseColor("#4EC9B0"));
        // Registers v0-v15, p0-p9
        applyPattern(text, str, Pattern.compile("\\b[vp]\\d{1,2}\\b"), Color.parseColor("#9CDCFE"));
        // Opcodes (first word on instruction lines — not directives)
        applyPattern(text, str, Pattern.compile("^\\s+(invoke-\\S+|move\\S*|const\\S*|iget\\S*|iput\\S*|sget\\S*|sput\\S*|if-\\S+|goto\\S*|return\\S*|new-\\S+|check-cast|instance-of|array-\\S+|aget\\S*|aput\\S*|add-\\S+|sub-\\S+|mul-\\S+|div-\\S+|rem-\\S+|and-\\S+|or-\\S+|xor-\\S+|shl-\\S+|shr-\\S+|neg-\\S+|not-\\S+|throw|nop|monitor-\\S+|fill\\S+|int-to-\\S+|long-to-\\S+|float-to-\\S+|double-to-\\S+)", Pattern.MULTILINE),
                Color.parseColor("#569CD6"));
        // Strings
        applyPattern(text, str, Pattern.compile("\"(\\\\.|[^\"\n])*\""), Color.parseColor("#CE9178"));
        // Numbers / hex constants
        applyPattern(text, str, Pattern.compile("\\b(0x[0-9a-fA-F]+|-?\\d+\\.?\\d*)\\b"), Color.parseColor("#B5CEA8"));
        // access modifiers
        applyPattern(text, str, Pattern.compile("\\b(public|private|protected|static|final|abstract|synthetic|bridge|constructor|interface|enum|annotation|volatile|transient|varargs|native)\\b"),
                Color.parseColor("#569CD6"));
    }

    // ── Smali → Java conversion ────────────────────────────────────────────────
    private void showSmaliConvertDialog() {
        android.app.ProgressDialog prog = new android.app.ProgressDialog(this);
        prog.setMessage("正在转换 Smali → Java…");
        prog.setCancelable(false);
        prog.show();

        executor.execute(() -> {
            String smali = editor.getText().toString();
            // Try Termux/jadx first, fall back to built-in converter
            tryJadxConvert(smali, (javaCode, source) -> {
                prog.dismiss();
                showConvertResult(javaCode, source);
            });
        });
    }

    private interface ConvertCallback {
        void onResult(String javaCode, String source);
    }

    private void tryJadxConvert(String smali, ConvertCallback cb) {
        // Check if Termux + jadx is available
        boolean termuxAvailable = isPackageInstalled("com.termux");
        if (!termuxAvailable) {
            String result = SmaliToJavaConverter.convert(smali);
            runOnUiThread(() -> cb.onResult(result, "内置转换器"));
            return;
        }

        try {
            // Write smali to a temp file and invoke jadx via Termux
            File tmpDir  = new File(getCacheDir(), "smali_convert");
            tmpDir.mkdirs();
            File smaliDir = new File(tmpDir, "smali");
            smaliDir.mkdirs();
            File smaliFile = new File(smaliDir, file.getName());
            FileUtils.writeText(smaliFile, smali);

            File outDir = new File(tmpDir, "out");
            outDir.mkdirs();

            int execId = com.filemanager.utils.TermuxCommandBridge.nextExecutionId();
            android.app.PendingIntent pi = com.filemanager.utils.TermuxCommandBridge.register(
                    this, execId, result -> {
                        String stdout = result.getString(com.filemanager.utils.TermuxCommandBridge.EXTRA_STDOUT, "");
                        String stderr = result.getString(com.filemanager.utils.TermuxCommandBridge.EXTRA_STDERR, "");
                        int code = result.getInt(com.filemanager.utils.TermuxCommandBridge.EXTRA_EXIT_CODE, -1);
                        if (code == 0 && !stdout.isEmpty()) {
                            runOnUiThread(() -> cb.onResult(stdout, "jadx"));
                        } else {
                            // Fallback to built-in
                            String res = SmaliToJavaConverter.convert(smali);
                            runOnUiThread(() -> cb.onResult(res, "内置转换器 (jadx失败: " + stderr.trim() + ")"));
                        }
                    });

            android.content.Intent intent = new android.content.Intent();
            intent.setClassName("com.termux", "com.termux.app.RunCommandService");
            intent.setAction("com.termux.RUN_COMMAND");
            intent.putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/jadx");
            intent.putExtra("com.termux.RUN_COMMAND_ARGUMENTS",
                    new String[]{"--show-bad-code", "-d", outDir.getAbsolutePath(), smaliFile.getAbsolutePath()});
            intent.putExtra("com.termux.RUN_COMMAND_WORKDIR", tmpDir.getAbsolutePath());
            intent.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
            intent.putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pi);
            startService(intent);

            // Timeout fallback after 10s
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                String res = SmaliToJavaConverter.convert(smali);
                runOnUiThread(() -> cb.onResult(res, "内置转换器 (jadx超时)"));
            }, 10000);

        } catch (Exception e) {
            String res = SmaliToJavaConverter.convert(smali);
            runOnUiThread(() -> cb.onResult(res, "内置转换器 (异常: " + e.getMessage() + ")"));
        }
    }

    private void showConvertResult(String javaCode, String source) {
        android.view.LayoutInflater inf = android.view.LayoutInflater.from(this);
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(4), dp(4), dp(4), dp(4));

        // Source label
        TextView label = new TextView(this);
        label.setText("转换来源: " + source);
        label.setTextSize(11);
        label.setTextColor(Color.parseColor("#888888"));
        label.setPadding(dp(8), dp(4), dp(8), dp(4));
        container.addView(label);

        // Preview (read-only editor)
        EditText preview = new EditText(this);
        preview.setTypeface(Typeface.MONOSPACE);
        preview.setTextSize(12);
        preview.setTextColor(ThemeManager.colorOnSurface(this));
        preview.setBackgroundColor(ThemeManager.colorSurfaceVariant(this));
        preview.setPadding(dp(8), dp(8), dp(8), dp(8));
        preview.setText(javaCode);
        preview.setFocusable(true);
        preview.setMaxLines(20);
        ScrollView sv = new ScrollView(this);
        sv.addView(preview);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(300)));
        container.addView(sv);

        new AlertDialog.Builder(this)
            .setTitle("Smali → Java 转换结果")
            .setView(container)
            .setPositiveButton("在新标签打开", (d, w) -> openAsNewFile(javaCode))
            .setNeutralButton("替换当前内容", (d, w) -> {
                editor.setText(javaCode);
                lang = "java";
                highlightSyntax();
                Toast.makeText(this, "已替换为 Java 代码", Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton("关闭", null)
            .show();
    }

    private void openAsNewFile(String javaCode) {
        try {
            String javaName = file.getName().replace(".smali", ".java");
            File javaFile = new File(file.getParent(), javaName);
            FileUtils.writeText(javaFile, javaCode);
            android.content.Intent intent = new android.content.Intent(this, CodeEditorActivity.class);
            intent.putExtra("path", javaFile.getAbsolutePath());
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "无法创建文件: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private boolean isPackageInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void applyPattern(Editable text, String str, Pattern p, int color) {
        Matcher m = p.matcher(str);
        while (m.find()) {
            text.setSpan(new ForegroundColorSpan(color), m.start(), m.end(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private boolean isSupportedLang() {
        return LANG_KEYWORDS.containsKey(lang) || lang.equals("json")
                || lang.equals("xml") || lang.equals("html") || lang.equals("smali");
    }

    // ── Find / Replace ────────────────────────────────────────────────────────
    private void toggleFindBar() {
        if (findBar.getVisibility() == View.VISIBLE) {
            findBar.setVisibility(View.GONE);
            clearFindHighlights();
        } else {
            findBar.setVisibility(View.VISIBLE);
            findField.requestFocus();
        }
    }

    private void updateFindCount(String query) {
        if (query.isEmpty()) {
            findCountLabel.setText("");
            clearFindHighlights();
            return;
        }
        String text = editor.getText().toString();
        int count = 0, idx = 0;
        while ((idx = text.indexOf(query, idx)) >= 0) { count++; idx += query.length(); }
        findCountLabel.setText(count > 0 ? count + " 处" : "无结果");
        highlightAllMatches(query);
    }

    private void highlightAllMatches(String query) {
        Editable text = editor.getText();
        BackgroundColorSpan[] spans = text.getSpans(0, text.length(), BackgroundColorSpan.class);
        for (BackgroundColorSpan s : spans) text.removeSpan(s);
        if (query.isEmpty()) return;
        String str = text.toString();
        int idx = 0;
        while ((idx = str.indexOf(query, idx)) >= 0) {
            text.setSpan(new BackgroundColorSpan(Color.parseColor("#3D569CD6")),
                    idx, idx + query.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            idx += query.length();
        }
    }

    private void clearFindHighlights() {
        Editable text = editor.getText();
        BackgroundColorSpan[] spans = text.getSpans(0, text.length(), BackgroundColorSpan.class);
        for (BackgroundColorSpan s : spans) text.removeSpan(s);
        findCountLabel.setText("");
    }

    private void findNext(String query, boolean fromStart) {
        if (query.isEmpty()) return;
        String text = editor.getText().toString();
        if (fromStart) findPos = 0;
        int idx = text.indexOf(query, findPos);
        if (idx < 0) idx = text.indexOf(query); // wrap
        if (idx >= 0) {
            editor.setSelection(idx, idx + query.length());
            findPos = idx + query.length();
        } else {
            Toast.makeText(this, "未找到", Toast.LENGTH_SHORT).show();
        }
    }

    private void findPrev(String query) {
        if (query.isEmpty()) return;
        String text = editor.getText().toString();
        int start = Math.max(editor.getSelectionStart() - 1, 0);
        int idx = text.lastIndexOf(query, start - query.length());
        if (idx < 0) idx = text.lastIndexOf(query); // wrap
        if (idx >= 0) {
            editor.setSelection(idx, idx + query.length());
            findPos = idx + query.length();
        } else {
            Toast.makeText(this, "未找到", Toast.LENGTH_SHORT).show();
        }
    }

    private void replaceNext(String find, String replace) {
        if (find.isEmpty()) return;
        String text = editor.getText().toString();
        int start = editor.getSelectionStart(), end = editor.getSelectionEnd();
        if (start < end && text.substring(start, end).equals(find)) {
            editor.getText().replace(start, end, replace);
            findNext(find, false);
        } else {
            findNext(find, false);
        }
    }

    private void replaceAll(String find, String replace) {
        if (find.isEmpty()) return;
        String old = editor.getText().toString();
        String newer = old.replace(find, replace);
        int count = (old.length() - newer.length()) / (find.length() - replace.length() == 0 ? 1 : Math.abs(find.length() - replace.length()));
        // simpler count:
        int cnt = 0;
        int idx = 0;
        while ((idx = old.indexOf(find, idx)) >= 0) { cnt++; idx += find.length(); }
        editor.setText(newer);
        Toast.makeText(this, "已替换 " + cnt + " 处", Toast.LENGTH_SHORT).show();
    }

    // ── More menu ─────────────────────────────────────────────────────────────
    private void showMoreMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 0, 0, "↩ 撤销");
        menu.getMenu().add(0, 1, 0, "↻ 重做");
        menu.getMenu().add(0, 2, 0, "⌨️ 跳转到行");
        menu.getMenu().add(0, 3, 0, "☑️ 全选");
        menu.getMenu().add(0, 4, 0, wordWrap ? "📐 关闭自动换行" : "📐 开启自动换行");
        menu.getMenu().add(0, 5, 0, "📋 复制全部");
        menu.getMenu().add(0, 6, 0, "🔠 大写选中");
        menu.getMenu().add(0, 7, 0, "🔡 小写选中");
        menu.getMenu().add(0, 8, 0, "📊 文件统计");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 0: undo(); break;
                case 1: redo(); break;
                case 2: showGoToLine(); break;
                case 3: editor.selectAll(); break;
                case 4: toggleWordWrap(); break;
                case 5: copyAllToClipboard(); break;
                case 6: transformSelection(true); break;
                case 7: transformSelection(false); break;
                case 8: showFileStats(); break;
            }
            return true;
        });
        menu.show();
    }

    private void showGoToLine() {
        EditText et = new EditText(this);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setHint("行号");
        new AlertDialog.Builder(this)
            .setTitle("跳转到行")
            .setView(et)
            .setPositiveButton("跳转", (d, w) -> {
                try {
                    int line = Integer.parseInt(et.getText().toString()) - 1;
                    String text = editor.getText().toString();
                    String[] lines2 = text.split("\n", -1);
                    if (line < 0 || line >= lines2.length) {
                        Toast.makeText(this, "行号超出范围", Toast.LENGTH_SHORT).show(); return;
                    }
                    int pos = 0;
                    for (int i = 0; i < line; i++) pos += lines2[i].length() + 1;
                    editor.setSelection(pos);
                    editor.requestFocus();
                } catch (NumberFormatException ignored) {}
            })
            .setNegativeButton("取消", null).show();
    }

    private void toggleWordWrap() {
        wordWrap = !wordWrap;
        // Rebuild editor area layout params
        View editorView = editor;
        ViewGroup.LayoutParams lp2 = editorView.getLayoutParams();
        lp2.width = wordWrap ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT;
        editorView.setLayoutParams(lp2);
        Toast.makeText(this, wordWrap ? "已开启自动换行" : "已关闭自动换行", Toast.LENGTH_SHORT).show();
    }

    private void copyAllToClipboard() {
        android.content.ClipboardManager clipboard = (android.content.ClipboardManager)
                getSystemService(Context.CLIPBOARD_SERVICE);
        android.content.ClipData clip = android.content.ClipData.newPlainText("code",
                editor.getText().toString());
        clipboard.setPrimaryClip(clip);
        Toast.makeText(this, "已复制全部内容", Toast.LENGTH_SHORT).show();
    }

    private void transformSelection(boolean toUpper) {
        int start = editor.getSelectionStart(), end = editor.getSelectionEnd();
        if (start >= end) { Toast.makeText(this, "请先选中文字", Toast.LENGTH_SHORT).show(); return; }
        String sel = editor.getText().toString().substring(start, end);
        String result = toUpper ? sel.toUpperCase() : sel.toLowerCase();
        editor.getText().replace(start, end, result);
    }

    private void showFileStats() {
        String text = editor.getText().toString();
        int lines = 1, words = 0, chars = text.length();
        boolean inWord = false;
        for (char ch : text.toCharArray()) {
            if (ch == '\n') lines++;
            if (Character.isWhitespace(ch)) { inWord = false; }
            else if (!inWord) { inWord = true; words++; }
        }
        new AlertDialog.Builder(this)
            .setTitle("文件统计")
            .setMessage(String.format("文件名：%s\n行数：%d\n单词数：%d\n字符数：%d\n文件大小：%s",
                    file.getName(), lines, words, chars, formatSize(file.length())))
            .setPositiveButton("确定", null).show();
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / 1024.0 / 1024.0);
    }

    private void changeFontSize(int delta) {
        fontSize = Math.max(8, Math.min(32, fontSize + delta));
        editor.setTextSize(fontSize);
        lineNumbers.setTextSize(fontSize);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────
    private String getExtension(String name) {
        int dot = name.lastIndexOf('.');
        return (dot >= 0) ? name.substring(dot + 1).toLowerCase() : "txt";
    }

    private Button iconBtn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(18);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setTextColor(ThemeManager.colorOnSurface(this));
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    private int dp(int val) { return Math.round(val * getResources().getDisplayMetrics().density); }
    private LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }

    // Simple TextWatcher base
    private static abstract class SimpleTextWatcher implements TextWatcher {
        @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
        @Override public void afterTextChanged(Editable s) {}
    }

    @Override
    public void onBackPressed() {
        super.onBackPressed();
        if (findBar.getVisibility() == View.VISIBLE) {
            findBar.setVisibility(View.GONE);
            clearFindHighlights();
            return;
        }
        confirmClose();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }
}
