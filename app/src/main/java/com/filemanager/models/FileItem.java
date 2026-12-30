package com.filemanager.models;

import java.io.File;

public class FileItem {
    public enum FileType {
        FOLDER, TEXT, IMAGE, VIDEO, AUDIO, ARCHIVE, APK, CODE, PDF, BINARY, MODEL3D, UNKNOWN
    }

    private final File file;
    private final String name;
    private final boolean isDirectory;
    private final long size;
    private final long lastModified;
    private final FileType type;
    private boolean selected;

    public FileItem(File file) {
        this.file = file;
        this.name = file.getName();
        this.isDirectory = file.isDirectory();
        this.size = isDirectory ? 0 : file.length();
        this.lastModified = file.lastModified();
        this.type = detectType();
        this.selected = false;
    }

    private FileType detectType() {
        if (isDirectory) return FileType.FOLDER;
        String ext = getExtension().toLowerCase();
        switch (ext) {
            case "txt": case "md": case "log": case "cfg": case "ini": case "conf":
                return FileType.TEXT;
            case "jpg": case "jpeg": case "png": case "gif": case "bmp": case "webp":
                return FileType.IMAGE;
            case "mp4": case "mkv": case "avi": case "mov": case "webm": case "3gp":
                return FileType.VIDEO;
            case "mp3": case "aac": case "flac": case "ogg": case "wav": case "m4a":
                return FileType.AUDIO;
            case "zip": case "tar": case "gz": case "bz2": case "rar": case "7z": case "xz":
                return FileType.ARCHIVE;
            case "apk":
                return FileType.APK;
            case "java": case "kt": case "py": case "js": case "ts": case "html": case "css":
            case "cpp": case "c": case "h": case "gd": case "rs": case "go": case "lua":
            case "sh": case "xml": case "json": case "gradle": case "php": case "rb":
                return FileType.CODE;
            case "pdf":
                return FileType.PDF;
            case "so": case "elf": case "bin": case "dex": case "o":
                return FileType.BINARY;
            case "glb": case "gltf": case "xps": case "mesh": case "ascii": case "fbx": case "obj": case "dae":
                return FileType.MODEL3D;
            default:
                return FileType.UNKNOWN;
        }
    }

    public String getExtension() {
        int dot = name.lastIndexOf('.');
        return (dot >= 0 && dot < name.length() - 1) ? name.substring(dot + 1) : "";
    }

    public String getFormattedSize() {
        if (isDirectory) return "--";
        if (size < 1024) return size + " B";
        if (size < 1024 * 1024) return String.format("%.1f KB", size / 1024.0);
        if (size < 1024 * 1024 * 1024) return String.format("%.1f MB", size / (1024.0 * 1024));
        return String.format("%.2f GB", size / (1024.0 * 1024 * 1024));
    }

    public String getEmoji() {
        switch (type) {
            case FOLDER: return "📁";
            case TEXT:   return "📄";
            case IMAGE:  return "🖼️";
            case VIDEO:  return "🎬";
            case AUDIO:  return "🎵";
            case ARCHIVE:return "🗜️";
            case APK:    return "📦";
            case CODE:   return "💻";
            case PDF:    return "📕";
            case MODEL3D: return "🗿";
            case BINARY: return "⚙️";
            default:     return "📃";
        }
    }

    public static String formatSizeStatic(long size) {
        if (size < 1024) return size + " B";
        if (size < 1024 * 1024) return String.format("%.1f KB", size / 1024.0);
        if (size < 1024L * 1024 * 1024) return String.format("%.1f MB", size / (1024.0 * 1024));
        return String.format("%.2f GB", size / (1024.0 * 1024 * 1024));
    }

    public File getFile()          { return file; }
    public String getName()        { return name; }
    public boolean isDirectory()   { return isDirectory; }
    public long getSize()          { return size; }
    public long getLastModified()  { return lastModified; }
    public FileType getType()      { return type; }
    public boolean isSelected()    { return selected; }
    public void setSelected(boolean s) { this.selected = s; }
    public String getPath()        { return file.getAbsolutePath(); }
}
