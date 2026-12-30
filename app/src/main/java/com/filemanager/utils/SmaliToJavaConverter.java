package com.filemanager.utils;

import java.util.*;
import java.util.regex.*;

/**
 * Pure-Java Smali → Java decompiler.
 * Handles the vast majority of real-world Smali patterns produced by
 * dx/d8/R8 without any native libraries or network access.
 */
public class SmaliToJavaConverter {

    // ─────────────────────────────────────────────────────────────────────────
    // Public entry point
    // ─────────────────────────────────────────────────────────────────────────
    public static String convert(String smali) {
        try {
            SmaliClass sc = parse(smali.replace("\r\n", "\n").replace("\r", "\n"));
            return emit(sc);
        } catch (Exception e) {
            return "/* 转换错误: " + e.getMessage() + " */\n" + fallbackComment(smali);
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Data model
    // ─────────────────────────────────────────────────────────────────────────
    private static class SmaliClass {
        String access = "";
        String name = "";           // short name
        String packageName = "";
        String superClass = "";
        List<String> interfaces = new ArrayList<>();
        String sourceFile = "";
        List<SmaliField> fields = new ArrayList<>();
        List<SmaliMethod> methods = new ArrayList<>();
        List<String> annotations = new ArrayList<>();
    }

    private static class SmaliField {
        String access = "";
        String name = "";
        String type = "";
        String value = null;        // optional initial value
    }

    private static class SmaliMethod {
        String access = "";
        String name = "";
        List<String> paramTypes = new ArrayList<>();
        String returnType = "";
        int registers = 0;
        int locals = 0;
        List<String> lines = new ArrayList<>(); // raw smali instruction lines
        List<SmaliAnnotation> annotations = new ArrayList<>();
    }

    private static class SmaliAnnotation {
        String type = "";
        List<String> elements = new ArrayList<>();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Parser
    // ─────────────────────────────────────────────────────────────────────────
    private static SmaliClass parse(String src) {
        SmaliClass sc = new SmaliClass();
        String[] lines = src.split("\n");
        int i = 0;
        SmaliMethod currentMethod = null;
        boolean inAnnotationClass = false;
        int annotationDepth = 0;

        while (i < lines.length) {
            String raw = lines[i];
            String line = raw.trim();
            i++;

            if (line.isEmpty() || line.startsWith("#")) continue;

            if (line.startsWith(".class ")) {
                parseClassHeader(line, sc);
            } else if (line.startsWith(".super ")) {
                sc.superClass = javaType(line.substring(7).trim());
            } else if (line.startsWith(".implements ")) {
                sc.interfaces.add(javaType(line.substring(12).trim()));
            } else if (line.startsWith(".source ")) {
                sc.sourceFile = line.substring(8).trim().replace("\"", "");
            } else if (line.startsWith(".field ")) {
                sc.fields.add(parseField(line));
            } else if (line.startsWith(".method ")) {
                currentMethod = parseMethodHeader(line);
            } else if (line.equals(".end method")) {
                if (currentMethod != null) {
                    sc.methods.add(currentMethod);
                    currentMethod = null;
                }
            } else if (line.startsWith(".annotation ") && currentMethod == null) {
                // class-level annotation — collect until .end annotation
                StringBuilder ann = new StringBuilder(line).append("\n");
                while (i < lines.length) {
                    String al = lines[i++].trim();
                    ann.append(al).append("\n");
                    if (al.equals(".end annotation")) break;
                }
                sc.annotations.add(ann.toString());
            } else if (currentMethod != null) {
                currentMethod.lines.add(raw); // keep indentation
            }
        }
        return sc;
    }

    private static void parseClassHeader(String line, SmaliClass sc) {
        // .class public abstract Lcom/example/pkg/MyClass;
        String[] parts = line.split("\\s+");
        StringBuilder access = new StringBuilder();
        String descriptor = "";
        for (int k = 1; k < parts.length; k++) {
            String p = parts[k];
            if (p.startsWith("L") && p.endsWith(";")) {
                descriptor = p;
            } else {
                if (!p.equals("class")) access.append(p).append(" ");
            }
        }
        sc.access = access.toString().trim();
        if (!descriptor.isEmpty()) {
            String inner = descriptor.substring(1, descriptor.length() - 1);
            int slash = inner.lastIndexOf('/');
            if (slash >= 0) {
                sc.packageName = inner.substring(0, slash).replace('/', '.');
                sc.name = inner.substring(slash + 1).replace('$', '.');
            } else {
                sc.name = inner;
            }
        }
    }

    private static SmaliField parseField(String line) {
        SmaliField f = new SmaliField();
        // .field private static final TAG:Ljava/lang/String; = "MyClass"
        String rest = line.substring(7).trim();
        // split off = value
        int eq = rest.lastIndexOf('=');
        if (eq >= 0) {
            f.value = rest.substring(eq + 1).trim();
            rest = rest.substring(0, eq).trim();
        }
        int colon = rest.lastIndexOf(':');
        if (colon >= 0) {
            f.type = javaType(rest.substring(colon + 1).trim());
            String nameAndAccess = rest.substring(0, colon).trim();
            int lastSpace = nameAndAccess.lastIndexOf(' ');
            if (lastSpace >= 0) {
                f.access = nameAndAccess.substring(0, lastSpace).trim();
                f.name = nameAndAccess.substring(lastSpace + 1).trim();
            } else {
                f.name = nameAndAccess;
            }
        }
        return f;
    }

    private static SmaliMethod parseMethodHeader(String line) {
        SmaliMethod m = new SmaliMethod();
        // .method public constructor <init>(Ljava/lang/String;I)V
        String rest = line.substring(8).trim();
        int parenOpen = rest.indexOf('(');
        if (parenOpen < 0) { m.name = rest; return m; }

        String accessAndName = rest.substring(0, parenOpen);
        int lastSpace = accessAndName.lastIndexOf(' ');
        if (lastSpace >= 0) {
            m.access = accessAndName.substring(0, lastSpace).trim();
            m.name   = accessAndName.substring(lastSpace + 1).trim();
        } else {
            m.name = accessAndName;
        }

        int parenClose = rest.lastIndexOf(')');
        if (parenClose < 0) return m;
        String paramStr = rest.substring(parenOpen + 1, parenClose);
        m.returnType = javaType(rest.substring(parenClose + 1).trim());
        m.paramTypes = parseParamTypes(paramStr);
        return m;
    }

    /** Parse Smali parameter descriptor string into list of Java types */
    private static List<String> parseParamTypes(String desc) {
        List<String> result = new ArrayList<>();
        int i = 0;
        while (i < desc.length()) {
            char c = desc.charAt(i);
            if (c == '[') {
                // array — find the base type
                int start = i;
                while (i < desc.length() && desc.charAt(i) == '[') i++;
                if (i < desc.length() && desc.charAt(i) == 'L') {
                    int semi = desc.indexOf(';', i);
                    result.add(javaType(desc.substring(start, semi + 1)));
                    i = semi + 1;
                } else {
                    result.add(javaType(desc.substring(start, i + 1)));
                    i++;
                }
            } else if (c == 'L') {
                int semi = desc.indexOf(';', i);
                if (semi < 0) break;
                result.add(javaType(desc.substring(i, semi + 1)));
                i = semi + 1;
            } else {
                result.add(javaType(String.valueOf(c)));
                i++;
            }
        }
        return result;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Type descriptor → Java type
    // ─────────────────────────────────────────────────────────────────────────
    private static String javaType(String desc) {
        if (desc == null || desc.isEmpty()) return "void";
        desc = desc.trim();
        // Primitive
        switch (desc) {
            case "V": return "void";
            case "Z": return "boolean";
            case "B": return "byte";
            case "S": return "short";
            case "I": return "int";
            case "J": return "long";
            case "F": return "float";
            case "D": return "double";
            case "C": return "char";
        }
        // Array
        if (desc.startsWith("[")) {
            return javaType(desc.substring(1)) + "[]";
        }
        // Object
        if (desc.startsWith("L") && desc.endsWith(";")) {
            String inner = desc.substring(1, desc.length() - 1);
            // Use simple name for well-known classes, full for others
            String full = inner.replace('/', '.').replace('$', '.');
            int dot = full.lastIndexOf('.');
            String simple = (dot >= 0) ? full.substring(dot + 1) : full;
            // Use simple name for java.lang.*
            if (full.startsWith("java.lang.")) return simple;
            return full;
        }
        return desc;
    }

    private static String shortType(String javaType) {
        int dot = javaType.lastIndexOf('.');
        return (dot >= 0) ? javaType.substring(dot + 1) : javaType;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Code emitter
    // ─────────────────────────────────────────────────────────────────────────
    private static String emit(SmaliClass sc) {
        StringBuilder sb = new StringBuilder();

        // Auto-generated warning
        sb.append("// ═══════════════════════════════════════════════════════════════\n");
        sb.append("// 由 FileManagerPro Smali→Java 转换器自动生成\n");
        sb.append("// 此输出为近似还原，可能需要人工修复\n");
        if (!sc.sourceFile.isEmpty()) sb.append("// 原始源文件: ").append(sc.sourceFile).append("\n");
        sb.append("// ═══════════════════════════════════════════════════════════════\n\n");

        // Package
        if (!sc.packageName.isEmpty()) {
            sb.append("package ").append(sc.packageName).append(";\n\n");
        }

        // Imports (best-effort: collect object types used)
        emitImports(sc, sb);

        // Class-level annotations
        for (String ann : sc.annotations) {
            sb.append(convertAnnotation(ann)).append("\n");
        }

        // Class declaration
        sb.append(sc.access.replace("final ", "").replace("abstract ", ""));
        if (sc.access.contains("abstract")) sb.append("abstract ");
        if (sc.access.contains("final") && !sc.access.contains("interface")) sb.append("final ");
        if (sc.access.contains("interface")) sb.append("interface ");
        else if (sc.access.contains("enum")) sb.append("enum ");
        else sb.append("class ");
        sb.append(sc.name);
        if (!sc.superClass.isEmpty() && !sc.superClass.equals("Object")) {
            sb.append(" extends ").append(sc.superClass);
        }
        if (!sc.interfaces.isEmpty()) {
            sb.append(" implements ").append(String.join(", ", sc.interfaces));
        }
        sb.append(" {\n\n");

        // Fields
        for (SmaliField f : sc.fields) {
            sb.append("    ").append(f.access.isEmpty() ? "" : f.access + " ");
            sb.append(f.type).append(" ").append(f.name);
            if (f.value != null) sb.append(" = ").append(f.value);
            sb.append(";\n");
        }
        if (!sc.fields.isEmpty()) sb.append("\n");

        // Methods
        for (SmaliMethod m : sc.methods) {
            emitMethod(sc, m, sb);
            sb.append("\n");
        }

        sb.append("}\n");
        return sb.toString();
    }

    private static void emitImports(SmaliClass sc, StringBuilder sb) {
        Set<String> imports = new LinkedHashSet<>();
        // Collect from fields
        for (SmaliField f : sc.fields) collectImport(f.type, imports);
        for (SmaliMethod m : sc.methods) {
            collectImport(m.returnType, imports);
            for (String p : m.paramTypes) collectImport(p, imports);
        }
        // Remove self package and java.lang
        imports.removeIf(i -> i.startsWith("java.lang.") || i.startsWith(sc.packageName + "."));
        for (String imp : imports) {
            sb.append("import ").append(imp).append(";\n");
        }
        if (!imports.isEmpty()) sb.append("\n");
    }

    private static void collectImport(String type, Set<String> imports) {
        if (type == null || type.isEmpty()) return;
        String base = type.replace("[]", "");
        if (base.contains(".") && !base.startsWith("java.lang.")) {
            imports.add(base);
        }
    }

    private static void emitMethod(SmaliClass sc, SmaliMethod m, StringBuilder sb) {
        // Annotations
        for (SmaliAnnotation ann : m.annotations) {
            sb.append("    @").append(shortType(ann.type)).append("\n");
        }

        // Signature
        sb.append("    ");
        if (!m.access.isEmpty()) sb.append(m.access).append(" ");

        boolean isCtor = m.name.equals("<init>") || m.name.equals("<clinit>");
        if (isCtor) {
            if (m.name.equals("<clinit>")) {
                sb.append("static");
            } else {
                sb.append(sc.name);
            }
        } else {
            sb.append(m.returnType).append(" ").append(m.name);
        }

        if (!m.name.equals("<clinit>")) {
            sb.append("(");
            // Generate parameter names p0..pN (skip 'this' for non-static)
            boolean isStatic2 = m.access.contains("static");
            int offset = isCtor || !isStatic2 ? 0 : 0;
            for (int j = 0; j < m.paramTypes.size(); j++) {
                if (j > 0) sb.append(", ");
                sb.append(m.paramTypes.get(j)).append(" p").append(j);
            }
            sb.append(")");
        }

        sb.append(" {\n");

        // Body
        MethodContext ctx = new MethodContext(m, sc);
        List<String> bodyLines = convertMethodBody(ctx);
        for (String bl : bodyLines) {
            sb.append("        ").append(bl).append("\n");
        }

        sb.append("    }\n");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Method body converter
    // ─────────────────────────────────────────────────────────────────────────
    private static class MethodContext {
        final SmaliMethod method;
        final SmaliClass clazz;
        // register name → last known type
        final Map<String, String> regTypes = new HashMap<>();
        String lastInvokeClass = "";
        String lastInvokeMethod = "";
        String lastInvokeReturn = "";
        int indent = 0;

        MethodContext(SmaliMethod m, SmaliClass c) {
            method = m;
            clazz  = c;
            // Assign parameter registers
            boolean isStatic = m.access.contains("static");
            boolean isCtor = m.name.equals("<init>") || m.name.equals("<clinit>");
            int reg = m.registers - m.paramTypes.size() - (isStatic ? 0 : 1);
            if (!isStatic) {
                regTypes.put("p0", c.name);
                regTypes.put("v" + reg, c.name);
                reg++;
            }
            for (int j = 0; j < m.paramTypes.size(); j++, reg++) {
                String t = m.paramTypes.get(j);
                regTypes.put("p" + (isStatic ? j : j + 1), t);
                regTypes.put("v" + reg, t);
            }
        }

        String regName(String r) {
            // p0 = this (for non-static), p1.. = params
            boolean isStatic = method.access.contains("static");
            if (r.startsWith("p")) {
                int idx = Integer.parseInt(r.substring(1));
                if (!isStatic && idx == 0) return "this";
                int paramIdx = isStatic ? idx : idx - 1;
                if (paramIdx >= 0 && paramIdx < method.paramTypes.size())
                    return "p" + paramIdx;
            }
            return r;
        }
    }

    private static List<String> convertMethodBody(MethodContext ctx) {
        List<String> out = new ArrayList<>();
        // First pass: scan for .registers / .locals
        for (String raw : ctx.method.lines) {
            String line = raw.trim();
            if (line.startsWith(".registers ")) {
                try { ctx.method.registers = Integer.parseInt(line.substring(11).trim()); } catch (Exception ignored) {}
            } else if (line.startsWith(".locals ")) {
                try { ctx.method.locals = Integer.parseInt(line.substring(8).trim()); } catch (Exception ignored) {}
            }
        }

        // Declare local vars
        if (ctx.method.locals > 0) {
            out.add("// 局部寄存器: " + ctx.method.locals + " 个");
        }

        boolean inAnnotation = false;
        boolean inPackedSwitch = false;
        boolean inSparseSwitch = false;

        for (String raw : ctx.method.lines) {
            String line = raw.trim();
            if (line.isEmpty()) { out.add(""); continue; }

            // Skip directives that don't produce Java
            if (line.startsWith(".registers") || line.startsWith(".locals")
                    || line.startsWith(".prologue") || line.startsWith(".line")) {
                if (line.startsWith(".line ")) {
                    out.add("// line " + line.substring(6));
                }
                continue;
            }

            // Annotations in method
            if (line.startsWith(".annotation")) { inAnnotation = true; continue; }
            if (line.equals(".end annotation")) { inAnnotation = false; continue; }
            if (inAnnotation) continue;

            // Packed/sparse switch tables — skip
            if (line.startsWith(".packed-switch") || line.startsWith(".sparse-switch")) {
                inPackedSwitch = true; continue;
            }
            if (line.equals(".end packed-switch") || line.equals(".end sparse-switch")) {
                inPackedSwitch = false; continue;
            }
            if (inPackedSwitch) continue;

            // Try/catch markers
            if (line.startsWith(".catch") || line.startsWith(".catchall")) {
                String parsed = parseCatchDirective(line);
                out.add(parsed);
                continue;
            }

            // Labels
            if (line.startsWith(":")) {
                out.add(labelToJava(line) + ":");
                continue;
            }

            // Instruction
            String converted = convertInstruction(line, ctx);
            if (converted != null) out.add(converted);
        }
        return out;
    }

    private static String labelToJava(String label) {
        // :cond_0 → cond_0, :try_start_0 → try_start_0, etc.
        String name = label.substring(1).replace("-", "_");
        if (name.startsWith("try_start_")) {
            return "/* try { */  " + name;
        }
        if (name.startsWith("try_end_")) {
            return "/* } */  " + name;
        }
        return name;
    }

    private static String parseCatchDirective(String line) {
        // .catch Ljava/lang/Exception; {:try_start_0 .. :try_end_0} :catch_0
        // → } catch (Exception e) { /* catch_0 */
        Pattern p = Pattern.compile("\\.catch(?:all)? (?:(L[^;]+;) )?\\{:([^ ]+) \\.\\. :([^}]+)\\} :(.+)");
        Matcher m = p.matcher(line);
        if (m.find()) {
            String exType = m.group(1) != null ? javaType(m.group(1)) : "Throwable";
            String catchLabel = m.group(4).trim();
            return "/* } catch (" + exType + " e) { → " + catchLabel + " */";
        }
        return "/* " + line + " */";
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Instruction converter (the big switch)
    // ─────────────────────────────────────────────────────────────────────────
    private static String convertInstruction(String line, MethodContext ctx) {
        if (line.isEmpty()) return null;

        // Tokenize
        int space = line.indexOf(' ');
        String op = space >= 0 ? line.substring(0, space) : line;
        String args = space >= 0 ? line.substring(space + 1).trim() : "";

        switch (op) {
            // ── No-ops ─────────────────────────────────────────────────────
            case "nop": return null;
            case "return-void": return "return;";

            // ── Return ─────────────────────────────────────────────────────
            case "return":
            case "return-object":
            case "return-wide": {
                String r = ctx.regName(args.trim());
                return "return " + r + ";";
            }

            // ── Move ───────────────────────────────────────────────────────
            case "move":
            case "move/from16":
            case "move/16":
            case "move-wide":
            case "move-wide/from16":
            case "move-object":
            case "move-object/from16": {
                String[] p = splitArgs(args);
                if (p.length < 2) return "/* " + line + " */";
                String dst = ctx.regName(p[0]), src = ctx.regName(p[1]);
                return dst + " = " + src + ";";
            }
            case "move-result":
            case "move-result-wide":
            case "move-result-object": {
                String dst = ctx.regName(args.trim());
                if (!ctx.lastInvokeReturn.isEmpty()) {
                    String retType = ctx.lastInvokeReturn;
                    ctx.regTypes.put(args.trim(), retType);
                    return retType + " " + dst + " = _result;  // " + ctx.lastInvokeClass + "." + ctx.lastInvokeMethod;
                }
                return "/* move-result → */ " + dst + " = _result;";
            }
            case "move-exception": {
                String dst = ctx.regName(args.trim());
                return "Exception " + dst + " = _exception;";
            }

            // ── Const ──────────────────────────────────────────────────────
            case "const/4":
            case "const/16":
            case "const":
            case "const/high16": {
                String[] p = splitArgs(args);
                if (p.length < 2) return "/* " + line + " */";
                String dst = ctx.regName(p[0]);
                String val = parseConstVal(p[1]);
                ctx.regTypes.put(p[0], "int");
                return "int " + dst + " = " + val + ";";
            }
            case "const-wide/16":
            case "const-wide/32":
            case "const-wide":
            case "const-wide/high16": {
                String[] p = splitArgs(args);
                if (p.length < 2) return "/* " + line + " */";
                String dst = ctx.regName(p[0]);
                return "long " + dst + " = " + parseConstVal(p[1]) + "L;";
            }
            case "const-string":
            case "const-string/jumbo": {
                String[] p = splitArgs2(args); // dst, "string value"
                if (p.length < 2) return "/* " + line + " */";
                String dst = ctx.regName(p[0]);
                ctx.regTypes.put(p[0], "String");
                return "String " + dst + " = " + p[1] + ";";
            }
            case "const-class": {
                String[] p = splitArgs(args);
                if (p.length < 2) return "/* " + line + " */";
                String dst = ctx.regName(p[0]);
                String cls = javaType(p[1]);
                return "Class " + dst + " = " + cls + ".class;";
            }

            // ── Null ───────────────────────────────────────────────────────
            case "const/4_null":  // not real, but just in case
                return ctx.regName(args.trim()) + " = null;";

            // ── Instance checks ────────────────────────────────────────────
            case "check-cast": {
                String[] p = splitArgs(args);
                if (p.length < 2) return "/* " + line + " */";
                String dst = ctx.regName(p[0]);
                String type = javaType(p[1]);
                ctx.regTypes.put(p[0], type);
                return dst + " = (" + type + ") " + dst + ";";
            }
            case "instance-of": {
                String[] p = splitArgs(args);
                if (p.length < 3) return "/* " + line + " */";
                String dst = ctx.regName(p[0]);
                String src = ctx.regName(p[1]);
                String type = javaType(p[2]);
                ctx.regTypes.put(p[0], "boolean");
                return "boolean " + dst + " = (" + src + " instanceof " + type + ");";
            }

            // ── New ────────────────────────────────────────────────────────
            case "new-instance": {
                String[] p = splitArgs(args);
                if (p.length < 2) return "/* " + line + " */";
                String dst = ctx.regName(p[0]);
                String type = javaType(p[1]);
                ctx.regTypes.put(p[0], type);
                return type + " " + dst + " = new " + shortType(type) + "();  // <init> called next";
            }
            case "new-array": {
                String[] p = splitArgs(args);
                if (p.length < 3) return "/* " + line + " */";
                String dst = ctx.regName(p[0]);
                String size = ctx.regName(p[1]);
                String base = javaType(p[2]).replace("[]", "");
                String type = javaType(p[2]);
                ctx.regTypes.put(p[0], type);
                return type + " " + dst + " = new " + base + "[" + size + "];";
            }
            case "filled-new-array":
            case "filled-new-array/range": {
                // filled-new-array {v0, v1, v2}, [I
                int brace = args.indexOf('{');
                int brace2 = args.indexOf('}');
                String regs = (brace >= 0 && brace2 > brace)
                        ? args.substring(brace + 1, brace2).trim() : "";
                String typeDesc = args.substring(args.lastIndexOf('}') + 1).trim().replace(",", "").trim();
                String type = javaType(typeDesc);
                String base = type.replace("[]", "");
                String[] regArr = regs.isEmpty() ? new String[0] : regs.split(",");
                StringBuilder vals = new StringBuilder();
                for (int i = 0; i < regArr.length; i++) {
                    if (i > 0) vals.append(", ");
                    vals.append(ctx.regName(regArr[i].trim()));
                }
                return "_filled_array = new " + base + "[] {" + vals + "};";
            }
            case "fill-array-data": {
                String[] p = splitArgs(args);
                return "/* fill-array-data " + (p.length > 0 ? ctx.regName(p[0]) : "") + " */";
            }

            // ── Field access ───────────────────────────────────────────────
            case "iget":
            case "iget-wide":
            case "iget-object":
            case "iget-boolean":
            case "iget-byte":
            case "iget-char":
            case "iget-short": {
                // iget-object vDst, vObj, Lclass;->field:Ltype;
                String[] p = splitArgs(args);
                if (p.length < 3) return "/* " + line + " */";
                String dst = ctx.regName(p[0]);
                String obj = ctx.regName(p[1]);
                FieldRef fr = parseFieldRef(p[2]);
                String fieldType = fr.type;
                ctx.regTypes.put(p[0], fieldType);
                return fieldType + " " + dst + " = " + obj + "." + fr.name + ";";
            }
            case "iput":
            case "iput-wide":
            case "iput-object":
            case "iput-boolean":
            case "iput-byte":
            case "iput-char":
            case "iput-short": {
                String[] p = splitArgs(args);
                if (p.length < 3) return "/* " + line + " */";
                String src = ctx.regName(p[0]);
                String obj = ctx.regName(p[1]);
                FieldRef fr = parseFieldRef(p[2]);
                return obj + "." + fr.name + " = " + src + ";";
            }
            case "sget":
            case "sget-wide":
            case "sget-object":
            case "sget-boolean":
            case "sget-byte":
            case "sget-char":
            case "sget-short": {
                String[] p = splitArgs(args);
                if (p.length < 2) return "/* " + line + " */";
                String dst = ctx.regName(p[0]);
                FieldRef fr = parseFieldRef(p[1]);
                ctx.regTypes.put(p[0], fr.type);
                return fr.type + " " + dst + " = " + fr.owner + "." + fr.name + ";";
            }
            case "sput":
            case "sput-wide":
            case "sput-object":
            case "sput-boolean":
            case "sput-byte":
            case "sput-char":
            case "sput-short": {
                String[] p = splitArgs(args);
                if (p.length < 2) return "/* " + line + " */";
                String src = ctx.regName(p[0]);
                FieldRef fr = parseFieldRef(p[1]);
                return fr.owner + "." + fr.name + " = " + src + ";";
            }

            // ── Array access ───────────────────────────────────────────────
            case "aget":
            case "aget-wide":
            case "aget-object":
            case "aget-boolean":
            case "aget-byte":
            case "aget-char":
            case "aget-short": {
                String[] p = splitArgs(args);
                if (p.length < 3) return "/* " + line + " */";
                String dst = ctx.regName(p[0]);
                String arr = ctx.regName(p[1]);
                String idx = ctx.regName(p[2]);
                return "var " + dst + " = " + arr + "[" + idx + "];";
            }
            case "aput":
            case "aput-wide":
            case "aput-object":
            case "aput-boolean":
            case "aput-byte":
            case "aput-char":
            case "aput-short": {
                String[] p = splitArgs(args);
                if (p.length < 3) return "/* " + line + " */";
                String val = ctx.regName(p[0]);
                String arr = ctx.regName(p[1]);
                String idx = ctx.regName(p[2]);
                return arr + "[" + idx + "] = " + val + ";";
            }
            case "array-length": {
                String[] p = splitArgs(args);
                if (p.length < 2) return "/* " + line + " */";
                return "int " + ctx.regName(p[0]) + " = " + ctx.regName(p[1]) + ".length;";
            }

            // ── Invoke ─────────────────────────────────────────────────────
            case "invoke-virtual":
            case "invoke-super":
            case "invoke-direct":
            case "invoke-static":
            case "invoke-interface":
            case "invoke-virtual/range":
            case "invoke-super/range":
            case "invoke-direct/range":
            case "invoke-static/range":
            case "invoke-interface/range": {
                return convertInvoke(op, args, ctx);
            }

            // ── Arithmetic (2-addr and 3-addr) ─────────────────────────────
            case "add-int": case "add-int/2addr": case "add-long": case "add-float": case "add-double":
                return emitBinOp(op, args, ctx, "+");
            case "sub-int": case "sub-int/2addr": case "sub-long": case "sub-float": case "sub-double":
                return emitBinOp(op, args, ctx, "-");
            case "mul-int": case "mul-int/2addr": case "mul-long": case "mul-float": case "mul-double":
                return emitBinOp(op, args, ctx, "*");
            case "div-int": case "div-int/2addr": case "div-long": case "div-float": case "div-double":
                return emitBinOp(op, args, ctx, "/");
            case "rem-int": case "rem-int/2addr": case "rem-long": case "rem-float": case "rem-double":
                return emitBinOp(op, args, ctx, "%");
            case "and-int": case "and-int/2addr": case "and-long":
                return emitBinOp(op, args, ctx, "&");
            case "or-int": case "or-int/2addr": case "or-long":
                return emitBinOp(op, args, ctx, "|");
            case "xor-int": case "xor-int/2addr": case "xor-long":
                return emitBinOp(op, args, ctx, "^");
            case "shl-int": case "shl-int/2addr": case "shl-long":
                return emitBinOp(op, args, ctx, "<<");
            case "shr-int": case "shr-int/2addr": case "shr-long":
                return emitBinOp(op, args, ctx, ">>");
            case "ushr-int": case "ushr-int/2addr": case "ushr-long":
                return emitBinOp(op, args, ctx, ">>>");

            // lit8 / lit16 variants
            case "add-int/lit8": case "add-int/lit16": return emitLitOp(args, ctx, "+");
            case "sub-int/lit8": case "sub-int/lit16": return emitLitOp(args, ctx, "-");
            case "mul-int/lit8": case "mul-int/lit16": return emitLitOp(args, ctx, "*");
            case "div-int/lit8": case "div-int/lit16": return emitLitOp(args, ctx, "/");
            case "rem-int/lit8": case "rem-int/lit16": return emitLitOp(args, ctx, "%");
            case "and-int/lit8": case "and-int/lit16": return emitLitOp(args, ctx, "&");
            case "or-int/lit8":  case "or-int/lit16":  return emitLitOp(args, ctx, "|");
            case "xor-int/lit8": case "xor-int/lit16": return emitLitOp(args, ctx, "^");
            case "shl-int/lit8":                        return emitLitOp(args, ctx, "<<");
            case "shr-int/lit8":                        return emitLitOp(args, ctx, ">>");
            case "ushr-int/lit8":                       return emitLitOp(args, ctx, ">>>");

            // ── Unary ──────────────────────────────────────────────────────
            case "neg-int": case "neg-long": case "neg-float": case "neg-double": {
                String[] p = splitArgs(args);
                if (p.length < 2) return "/* " + line + " */";
                return "int " + ctx.regName(p[0]) + " = -" + ctx.regName(p[1]) + ";";
            }
            case "not-int": case "not-long": {
                String[] p = splitArgs(args);
                if (p.length < 2) return "/* " + line + " */";
                return "int " + ctx.regName(p[0]) + " = ~" + ctx.regName(p[1]) + ";";
            }

            // ── Type conversion ────────────────────────────────────────────
            case "int-to-long":   return emitCast(args, ctx, "long");
            case "int-to-float":  return emitCast(args, ctx, "float");
            case "int-to-double": return emitCast(args, ctx, "double");
            case "long-to-int":   return emitCast(args, ctx, "int");
            case "long-to-float": return emitCast(args, ctx, "float");
            case "long-to-double":return emitCast(args, ctx, "double");
            case "float-to-int":  return emitCast(args, ctx, "int");
            case "float-to-long": return emitCast(args, ctx, "long");
            case "double-to-int": return emitCast(args, ctx, "int");
            case "double-to-long":return emitCast(args, ctx, "long");
            case "int-to-byte":   return emitCast(args, ctx, "byte");
            case "int-to-char":   return emitCast(args, ctx, "char");
            case "int-to-short":  return emitCast(args, ctx, "short");

            // ── Comparison ─────────────────────────────────────────────────
            case "cmpl-float": case "cmpg-float":
            case "cmpl-double": case "cmpg-double":
            case "cmp-long": {
                String[] p = splitArgs(args);
                if (p.length < 3) return "/* " + line + " */";
                return "int " + ctx.regName(p[0]) + " = Float.compare(" + ctx.regName(p[1]) + ", " + ctx.regName(p[2]) + ");";
            }

            // ── Branches ───────────────────────────────────────────────────
            case "if-eq": return emitIf2(args, ctx, "==");
            case "if-ne": return emitIf2(args, ctx, "!=");
            case "if-lt": return emitIf2(args, ctx, "<");
            case "if-ge": return emitIf2(args, ctx, ">=");
            case "if-gt": return emitIf2(args, ctx, ">");
            case "if-le": return emitIf2(args, ctx, "<=");
            case "if-eqz": return emitIfZ(args, ctx, "== 0  /* null */");
            case "if-nez": return emitIfZ(args, ctx, "!= 0  /* != null */");
            case "if-ltz": return emitIfZ(args, ctx, "< 0");
            case "if-gez": return emitIfZ(args, ctx, ">= 0");
            case "if-gtz": return emitIfZ(args, ctx, "> 0");
            case "if-lez": return emitIfZ(args, ctx, "<= 0");

            case "goto":
            case "goto/16":
            case "goto/32": {
                String lbl = args.trim().startsWith(":") ? args.trim().substring(1) : args.trim();
                return "goto " + lbl + ";";
            }

            // ── Switch ─────────────────────────────────────────────────────
            case "packed-switch":
            case "sparse-switch": {
                String[] p = splitArgs(args);
                String reg = p.length > 0 ? ctx.regName(p[0]) : "v?";
                return "switch (" + reg + ") { /* see switch table */ }";
            }

            // ── Throw ──────────────────────────────────────────────────────
            case "throw": {
                return "throw " + ctx.regName(args.trim()) + ";";
            }

            // ── Monitor ────────────────────────────────────────────────────
            case "monitor-enter": return "synchronized (" + ctx.regName(args.trim()) + ") {";
            case "monitor-exit":  return "}  // end synchronized";

            // ── Unknown / pass-through ─────────────────────────────────────
            default:
                if (op.startsWith(".")) return "// " + line;
                return "/* " + line + " */";
        }
    }

    private static String convertInvoke(String op, String args, MethodContext ctx) {
        // invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;
        int brace  = args.indexOf('{');
        int brace2 = args.indexOf('}');
        String regsStr = (brace >= 0 && brace2 > brace)
                ? args.substring(brace + 1, brace2).trim() : "";
        String methodRef = args.substring(args.lastIndexOf('}') + 1).trim();
        if (methodRef.startsWith(",")) methodRef = methodRef.substring(1).trim();

        String[] regs = regsStr.isEmpty() ? new String[0] : regsStr.split(",");

        // Parse method ref:  Lowner;->name(params)returnType
        int arrowIdx = methodRef.indexOf("->");
        String ownerDesc = arrowIdx >= 0 ? methodRef.substring(0, arrowIdx) : "";
        String nameAndSig = arrowIdx >= 0 ? methodRef.substring(arrowIdx + 2) : methodRef;
        int parenOpen = nameAndSig.indexOf('(');
        int parenClose = nameAndSig.lastIndexOf(')');
        String methodName = parenOpen >= 0 ? nameAndSig.substring(0, parenOpen) : nameAndSig;
        String paramDesc  = (parenOpen >= 0 && parenClose > parenOpen)
                ? nameAndSig.substring(parenOpen + 1, parenClose) : "";
        String retDesc    = parenClose >= 0 ? nameAndSig.substring(parenClose + 1) : "V";
        String ownerType  = javaType(ownerDesc);
        String retType    = javaType(retDesc);

        // Build argument list
        List<String> paramTypes = parseParamTypes(paramDesc);
        boolean isStatic = op.contains("static");
        int firstArg = isStatic ? 0 : 1;
        StringBuilder argList = new StringBuilder();
        for (int i = firstArg; i < regs.length; i++) {
            if (i > firstArg) argList.append(", ");
            argList.append(ctx.regName(regs[i].trim()));
        }

        // Object for instance calls
        String obj = (!isStatic && regs.length > 0) ? ctx.regName(regs[0].trim()) : null;

        // Build call expression
        String callExpr;
        if (methodName.equals("<init>")) {
            // constructor call on an already new-instance'd register
            callExpr = (obj != null ? obj : "this") + " = new " + shortType(ownerType)
                    + "(" + argList + ");";
        } else if (op.contains("super")) {
            callExpr = "super." + methodName + "(" + argList + ");";
            if (!retType.equals("void")) {
                callExpr = "_result = " + callExpr;
            }
        } else if (isStatic) {
            String ownerSimple = shortType(ownerType);
            callExpr = (!retType.equals("void") ? "_result = " : "")
                    + ownerSimple + "." + methodName + "(" + argList + ");";
        } else {
            callExpr = (!retType.equals("void") ? "_result = " : "")
                    + (obj != null ? obj + "." : "") + methodName + "(" + argList + ");";
        }

        // Store for move-result
        ctx.lastInvokeClass  = shortType(ownerType);
        ctx.lastInvokeMethod = methodName;
        ctx.lastInvokeReturn = retType;

        // Annotate with full signature for clarity
        String comment = "// " + shortType(ownerType) + "." + methodName + "()";
        return callExpr + "  " + comment;
    }

    // ── Arithmetic helpers ────────────────────────────────────────────────────
    private static String emitBinOp(String op, String args, MethodContext ctx, String jOp) {
        String[] p = splitArgs(args);
        boolean is2addr = op.contains("/2addr");
        if (is2addr) {
            if (p.length < 2) return "/* " + op + " " + args + " */";
            String a = ctx.regName(p[0]), b = ctx.regName(p[1]);
            return a + " " + jOp + "= " + b + ";";
        } else {
            if (p.length < 3) return "/* " + op + " " + args + " */";
            String dst = ctx.regName(p[0]), a = ctx.regName(p[1]), b = ctx.regName(p[2]);
            return inferNumType(op) + " " + dst + " = " + a + " " + jOp + " " + b + ";";
        }
    }

    private static String emitLitOp(String args, MethodContext ctx, String jOp) {
        String[] p = splitArgs(args);
        if (p.length < 3) return "/* lit-op */";
        String dst = ctx.regName(p[0]), src = ctx.regName(p[1]);
        return "int " + dst + " = " + src + " " + jOp + " " + parseConstVal(p[2]) + ";";
    }

    private static String emitCast(String args, MethodContext ctx, String type) {
        String[] p = splitArgs(args);
        if (p.length < 2) return "/* cast */";
        String dst = ctx.regName(p[0]), src = ctx.regName(p[1]);
        ctx.regTypes.put(p[0], type);
        return type + " " + dst + " = (" + type + ") " + src + ";";
    }

    private static String emitIf2(String args, MethodContext ctx, String cmp) {
        // if-eq v0, v1, :label
        String[] p = splitArgs(args);
        if (p.length < 3) return "/* if */";
        String a = ctx.regName(p[0]), b = ctx.regName(p[1]);
        String lbl = p[2].startsWith(":") ? p[2].substring(1) : p[2];
        return "if (" + a + " " + cmp + " " + b + ") goto " + lbl + ";";
    }

    private static String emitIfZ(String args, MethodContext ctx, String cmpExpr) {
        // if-eqz v0, :label
        String[] p = splitArgs(args);
        if (p.length < 2) return "/* if-z */";
        String a = ctx.regName(p[0]);
        String lbl = p[1].startsWith(":") ? p[1].substring(1) : p[1];
        return "if (" + a + " " + cmpExpr + ") goto " + lbl + ";";
    }

    private static String inferNumType(String op) {
        if (op.contains("long"))   return "long";
        if (op.contains("float"))  return "float";
        if (op.contains("double")) return "double";
        return "int";
    }

    // ── Parsing helpers ───────────────────────────────────────────────────────
    private static String[] splitArgs(String args) {
        return Arrays.stream(args.split("[,\\s]+"))
                .map(String::trim).filter(s -> !s.isEmpty()).toArray(String[]::new);
    }

    /** Split for const-string: dst, "possibly, comma string" */
    private static String[] splitArgs2(String args) {
        int comma = args.indexOf(',');
        if (comma < 0) return new String[]{args.trim()};
        return new String[]{args.substring(0, comma).trim(), args.substring(comma + 1).trim()};
    }

    private static String parseConstVal(String v) {
        v = v.trim();
        try {
            if (v.startsWith("0x") || v.startsWith("-0x")) {
                long l = Long.decode(v);
                if (l >= -32768 && l <= 65535) return String.valueOf(l);
                return "0x" + Long.toHexString(l).toUpperCase();
            }
            return v;
        } catch (NumberFormatException e) {
            return v;
        }
    }

    private static class FieldRef {
        String owner = "", name = "", type = "";
    }

    private static FieldRef parseFieldRef(String ref) {
        FieldRef fr = new FieldRef();
        // Lowner;->field:Ltype;
        int arrow = ref.indexOf("->");
        if (arrow >= 0) {
            fr.owner = shortType(javaType(ref.substring(0, arrow)));
            String rest2 = ref.substring(arrow + 2);
            int colon = rest2.indexOf(':');
            if (colon >= 0) {
                fr.name = rest2.substring(0, colon);
                fr.type = javaType(rest2.substring(colon + 1));
            } else {
                fr.name = rest2;
            }
        }
        return fr;
    }

    private static String convertAnnotation(String raw) {
        // .annotation system Ldalvik/annotation/Throws;
        Matcher m = Pattern.compile("\\.annotation (?:system |build |runtime )?([^\\n]+)").matcher(raw);
        if (m.find()) return "@" + shortType(javaType(m.group(1).trim()));
        return "// " + raw.split("\n")[0];
    }

    private static String fallbackComment(String smali) {
        StringBuilder sb = new StringBuilder("/*\n");
        for (String line : smali.split("\n")) {
            sb.append(" * ").append(line).append("\n");
        }
        sb.append(" */\n");
        return sb.toString();
    }
}
