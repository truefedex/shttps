package com.phlox.server.utils.docfile;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Abstraction over a raw {@link File}, a {android.provider.DocumentsProvider} or
 * other file or document systems.
 */
public abstract class DocumentFile {
    static final String TAG = "DocumentFile";

    
    private final DocumentFile mParent;

    public DocumentFile(DocumentFile parent) {
        mParent = parent;
    }
    
    public static DocumentFile fromFile(File file) {
        return new RawDocumentFile(null, file);
    }

    /**
     * Whether {@code name} can name a direct child of a directory. Names reach this from
     * requests (file lists, rename targets, upload names), so anything that would resolve
     * somewhere other than a child of the directory is refused: empty, "." and "..", names with
     * a path separator, and on Windows also names with a ':' (drive letters, alternate data
     * streams) or a trailing dot or space - Windows strips those, so ".. " or "..." would
     * resolve to the directory itself rather than to a child of it.
     */
    public static boolean isValidChildName(String name) {
        if (name == null || name.isEmpty() || ".".equals(name) || "..".equals(name)) {
            return false;
        }
        if (name.indexOf('/') >= 0 || name.indexOf('\0') >= 0) {
            return false;
        }
        if (File.separatorChar == '\\') {
            char last = name.charAt(name.length() - 1);
            return name.indexOf('\\') < 0 && name.indexOf(':') < 0 && last != '.' && last != ' ';
        }
        return true;
    }

    public abstract DocumentFile createFile(String mimeType, String displayName);
    
    public abstract DocumentFile createDirectory(String displayName);
    
    public abstract String getUri();
    
    public abstract String getName();
    
    public abstract String getType();
    
    public DocumentFile getParentFile() {
        return mParent;
    }

    public abstract boolean isDirectory();

    public abstract boolean isFile();

    public abstract boolean isVirtual();

    public abstract long lastModified();
    public abstract long created();

    public abstract long length();

    public abstract boolean canRead();

    public abstract boolean canWrite();

    public abstract boolean delete();

    public abstract boolean exists();
    
    public abstract DocumentFile[] listFiles();
    
    public DocumentFile findFile(String displayName) {
        for (DocumentFile doc : listFiles()) {
            if (displayName.equals(doc.getName())) {
                return doc;
            }
        }
        return null;
    }

    /**
     * Whether {@link #renameTo} can work for the files of this directory at all. Where it cannot,
     * nothing may be written under a temporary name first.
     */
    public boolean canRenameChildren() {
        return true;
    }

    public abstract boolean renameTo(String displayName);

    public abstract boolean copyTo(DocumentFile destDir);
    public abstract boolean copyTo(DocumentFile destDir, String destName);

    public abstract boolean moveTo(DocumentFile destDir);
    public abstract boolean moveTo(DocumentFile destDir, String destName);

    public abstract long getStorageSize();
    public abstract long getStorageFreeSpace();
    public long calculateDirectorySize() {
        long totalSize = 0;
        for (DocumentFile doc : listFiles()) {
            if (doc.isFile()) {
                totalSize += doc.length();
            } else {
                totalSize += doc.calculateDirectorySize();
            }
        }
        return totalSize;
    }

    public abstract InputStream openInputStream() throws IOException;

    public InputStream openInputStream(long start) throws IOException {
        InputStream is = openInputStream();
        if (is == null) {
            return null;
        }
        try {
            if (start > 0) {
                if (is.skip(start) != start) {
                    is.close();
                    throw new IOException("Couldn't seek to " + start);
                }
            }
        } catch (IOException e) {
            is.close();
            throw e;
        }
        return is;
    }

    public abstract OutputStream openOutputStream() throws FileNotFoundException;

    public abstract String getRelativePath(DocumentFile directOrIndirectChild);

    @Override
    public boolean equals(Object o) {
        return (o instanceof DocumentFile &&
                getUri().equals(((DocumentFile) o).getUri()) &&
                isDirectory() == ((DocumentFile) o).isDirectory());
    }
}
