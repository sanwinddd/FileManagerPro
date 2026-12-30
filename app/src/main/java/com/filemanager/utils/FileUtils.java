package com.filemanager.utils;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.webkit.MimeTypeMap;

import androidx.core.content.FileProvider;

import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.zip.*;

public class FileUtils {

    public static String formatDate(long millis) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
               .format(new Date(millis));
    }

    public static List<File> listFiles(String path, boolean showHidden) {
        File dir = new File(path);
        File[] arr = dir.listFiles();
        if (arr == null) return Collections.emptyList();
        List<File> list = new ArrayList<>();
        for (File f : arr) {
            if (!showHidden && f.getName().startsWith(".")) continue;
            list.add(f);
        }
        return list;
    }

    public static boolean copyFile(File src, File dst) {
        try {
            if (src.isDirectory()) {
                if (!dst.exists()) dst.mkdirs();
                for (File child : Objects.requireNonNull(src.listFiles())) {
                    copyFile(child, new File(dst, child.getName()));
                }
            } else {
                dst.getParentFile().mkdirs();
                try (InputStream in = new FileInputStream(src);
                     OutputStream out = new FileOutputStream(dst)) {
                    byte[] buf = new byte[65536];
                    int len;
                    while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
                }
            }
            return true;
        } catch (IOException e) { return false; }
    }

    public static boolean moveFile(File src, File dst) {
        return src.renameTo(dst) || (copyFile(src, dst) && deleteRecursive(src));
    }

    public static boolean deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteRecursive(c);
        }
        return f.delete();
    }

    public static String readText(File f) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
        }
        return sb.toString();
    }

    public static void writeText(File f, String text) throws IOException {
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(f), "UTF-8")) {
            w.write(text);
        }
    }

    public static byte[] readBytes(File f, int maxBytes) throws IOException {
        int len = (int) Math.min(f.length(), maxBytes);
        byte[] buf = new byte[len];
        try (FileInputStream fis = new FileInputStream(f)) {
            fis.read(buf, 0, len);
        }
        return buf;
    }

    public static void createZip(List<File> files, File dest, String basePath) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(dest))) {
            for (File f : files) addToZip(f, basePath, zos);
        }
    }

    private static void addToZip(File f, String base, ZipOutputStream zos) throws IOException {
        String entryName = f.getAbsolutePath().substring(base.length() + 1);
        if (f.isDirectory()) {
            zos.putNextEntry(new ZipEntry(entryName + "/"));
            zos.closeEntry();
            File[] children = f.listFiles();
            if (children != null) for (File c : children) addToZip(c, base, zos);
        } else {
            zos.putNextEntry(new ZipEntry(entryName));
            try (FileInputStream fis = new FileInputStream(f)) {
                byte[] buf = new byte[65536];
                int len;
                while ((len = fis.read(buf)) > 0) zos.write(buf, 0, len);
            }
            zos.closeEntry();
        }
    }

    public static List<ZipEntry> listZip(File zipFile) throws IOException {
        List<ZipEntry> entries = new ArrayList<>();
        try (ZipFile zf = new ZipFile(zipFile)) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) entries.add(en.nextElement());
        }
        return entries;
    }

    public static void extractZip(File zipFile, File destDir) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                File out = new File(destDir, entry.getName());
                if (entry.isDirectory()) { out.mkdirs(); continue; }
                out.getParentFile().mkdirs();
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    byte[] buf = new byte[65536];
                    int len;
                    while ((len = zis.read(buf)) > 0) fos.write(buf, 0, len);
                }
            }
        }
    }

    public static long dirSize(File dir) {
        long total = 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        for (File f : files) {
            if (f.isDirectory()) total += dirSize(f);
            else total += f.length();
        }
        return total;
    }

    public static List<File> findTop10Largest(File root) {
        List<File> all = new ArrayList<>();
        collectFiles(root, all);
        all.sort((a, b) -> Long.compare(b.length(), a.length()));
        return all.subList(0, Math.min(10, all.size()));
    }

    private static void collectFiles(File dir, List<File> result) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) collectFiles(f, result);
            else result.add(f);
        }
    }

    public static List<File> searchFiles(File dir, String query, boolean recursive) {
        List<File> results = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files == null) return results;
        for (File f : files) {
            if (f.getName().toLowerCase().contains(query.toLowerCase())) results.add(f);
            if (recursive && f.isDirectory()) results.addAll(searchFiles(f, query, true));
        }
        return results;
    }

    public static String getMimeType(File f) {
        String ext = MimeTypeMap.getFileExtensionFromUrl(f.getName());
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return mime != null ? mime : "application/octet-stream";
    }

    public static Intent openFileIntent(Context ctx, File f) {
        Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".provider", f);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, getMimeType(f));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return intent;
    }

    public static String getStorageRoot() {
        return Environment.getExternalStorageDirectory().getAbsolutePath();
    }

    public static boolean isTextFile(File f) {
        String ext = f.getName().toLowerCase();
        String[] text = {"txt","md","log","json","xml","html","htm","css","js","ts","java",
                         "kt","py","cpp","c","h","rs","go","sh","lua","gd","cfg","ini","conf",
                         "yaml","yml","toml","gradle","pro","rb","php","cs","swift"};
        for (String t : text) if (ext.endsWith("." + t)) return true;
        return false;
    }
}
