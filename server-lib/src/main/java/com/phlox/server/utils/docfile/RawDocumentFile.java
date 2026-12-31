package com.phlox.server.utils.docfile;

import com.phlox.server.platform.MimeTypeMap;
import com.phlox.server.utils.SHTTPSLoggerProxy;
import com.phlox.server.utils.Utils;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;

public class RawDocumentFile extends DocumentFile {
    private static final SHTTPSLoggerProxy.Logger logger = SHTTPSLoggerProxy.getLogger(RawDocumentFile.class);
    public static final String FILE_URI_PREFIX = "file:/";
    private File mFile;
    private FileAttributes mAttributes;

    /**
     * Metadata snapshot obtained with a single readAttributes() call and cached for the
     * lifetime of this instance (instances are short-lived, typically one request).
     * Mutating operations on this instance reset the cache, but external filesystem
     * changes made after the first metadata query are not observed - or, for an instance that
     * came from {@link #listFiles()}, changes made after the listing.
     */
    private static class FileAttributes {
        boolean exists;
        boolean directory;   // like File.isDirectory(): attribute of the symlink target
        boolean regularFile; // like File.isFile(): attribute of the symlink target
        boolean symbolicLink;
        long length;
        long lastModified;
        long created;

        void fill(BasicFileAttributes attrs) {
            exists = true;
            directory = attrs.isDirectory();
            regularFile = attrs.isRegularFile();
            length = attrs.size();
            lastModified = attrs.lastModifiedTime().toMillis();
            long birthTime = attrs.creationTime().toMillis();
            // Filesystems without birth time support report 0 here
            created = birthTime > 0 ? birthTime : lastModified;
        }
    }

    public static File getFile(DocumentFile document) {
        if (document instanceof RawDocumentFile) {
            return ((RawDocumentFile)document).getFile();
        }
        return null;
    }

    public RawDocumentFile(DocumentFile parent, File file) {
        super(parent);
        mFile = file;
    }

    private FileAttributes getAttributes() {
        FileAttributes attributes = mAttributes;
        if (attributes == null) {
            attributes = readAttributes(mFile);
            mAttributes = attributes;
        }
        return attributes;
    }

    private static FileAttributes readAttributes(File file) {
        final FileAttributes result = new FileAttributes();
        try {
            Path path = file.toPath();
            result.fill(Files.readAttributes(path, BasicFileAttributes.class));
            result.symbolicLink = Files.isSymbolicLink(path);
        } catch (IOException | RuntimeException e) {
            // Missing file or broken symlink: keep File-compatible defaults
            // (exists=false, length=0, lastModified=0)
        }
        return result;
    }

    /** Takes attributes somebody has already read; the entry must not be a symbolic link. */
    private void rememberAttributes(BasicFileAttributes attrs) {
        FileAttributes attributes = new FileAttributes();
        attributes.fill(attrs);
        mAttributes = attributes;
    }

    private void invalidateAttributes() {
        mAttributes = null;
    }

    @Override
    public DocumentFile createFile(String mimeType, String displayName) {
        if (!isValidChildName(displayName)) {
            return null;
        }
        final File target = new File(mFile, displayName);
        try {
            if (!target.createNewFile()) {
                throw new RuntimeException("Can not create file: " + displayName);
            }
            invalidateAttributes();
            return new RawDocumentFile(this, target);
        } catch (IOException e) {
            logger.e("Can not create file " + target, e);
            return null;
        }
    }

    @Override
    public DocumentFile createDirectory(String displayName) {
        if (!isValidChildName(displayName)) {
            return null;
        }
        final File target = new File(mFile, displayName);
        if (target.exists() && target.isDirectory()) {
            return null;
        }
        if (target.mkdirs()) {
            invalidateAttributes();
            return new RawDocumentFile(this, target);
        } else {
            return null;
        }
    }

    @Override
    public String getUri() {
        return mFile.toURI().toString();
    }

    @Override
    public String getName() {
        return mFile.getName();
    }

    @Override
    public String getType() {
        if (getAttributes().directory) {
            return null;
        } else {
            return getTypeForName(mFile.getName());
        }
    }

    @Override
    public boolean isDirectory() {
        final FileAttributes attributes = getAttributes();
        return attributes.directory && !attributes.symbolicLink;
    }

    @Override
    public boolean isFile() {
        return getAttributes().regularFile;
    }

    @Override
    public boolean isVirtual() {
        return false;
    }

    @Override
    public long lastModified() {
        return getAttributes().lastModified;
    }

    @Override
    public long created() {
        return getAttributes().created;
    }

    @Override
    public long length() {
        return getAttributes().length;
    }

    @Override
    public boolean canRead() {
        return mFile.canRead();
    }

    @Override
    public boolean canWrite() {
        return mFile.canWrite();
    }

    @Override
    public boolean delete() {
        deleteContents(mFile);
        boolean result = mFile.delete();
        invalidateAttributes();
        return result;
    }

    @Override
    public boolean exists() {
        return getAttributes().exists;
    }

    public interface ListFilesFallback {
        File[] onListFilesFailed(File dir);
    }
    public static ListFilesFallback listFilesFallback = null;

    @Override
    public DocumentFile[] listFiles() {
        final ArrayList<DocumentFile> results = new ArrayList<>();
        File[] files = mFile.listFiles();
        if (files == null) {
            if (listFilesFallback != null) {
                files = listFilesFallback.onListFilesFailed(mFile);
            } else {
                files = new File[0];
            }
        }
        for (File file : files) {
            //links, junctions and special files are not part of the share; see Utils.isLinkOrSpecial
            RawDocumentFile child = new RawDocumentFile(this, file);
            if (Utils.isLinkOrSpecial(file, child::rememberAttributes)) continue;
            results.add(child);
        }
        return results.toArray(new DocumentFile[0]);
    }

    @Override
    public boolean renameTo(String displayName) {
        if (!isValidChildName(displayName)) {
            return false;
        }
        final File target = new File(mFile.getParentFile(), displayName);
        if (mFile.renameTo(target)) {
            mFile = target;
            invalidateAttributes();
            return true;
        } else {
            return false;
        }
    }

    private static String getTypeForName(String name) {
        final int lastDot = name.lastIndexOf('.');
        if (lastDot >= 0) {
            final String extension = name.substring(lastDot + 1).toLowerCase();
            final String mime = MimeTypeMap.getInstance().getMimeTypeFromExtension(extension);
            if (mime != null) {
                return mime;
            }
        }

        return "application/octet-stream";
    }

    private static boolean deleteContents(File dir) {
        //a link is removed as the link: walking it would delete the target, which may sit
        //outside the directory that was asked to be removed
        if (Utils.isLinkOrSpecial(dir)) {
            return true;
        }
        File[] files = dir.listFiles();
        boolean success = true;
        if (files != null) {
            for (File file : files) {
                if (!Utils.isLinkOrSpecial(file) && file.isDirectory()) {
                    success &= deleteContents(file);
                }
                if (!file.delete()) {
                    success = false;
                }
            }
        }
        return success;
    }

    @Override
    public boolean copyTo(DocumentFile destDir) {
        return copyTo(destDir, mFile.getName());
    }

    @Override
    public boolean moveTo(DocumentFile destDir) {
        return moveTo(destDir, mFile.getName());
    }

    @Override
    public boolean copyTo(DocumentFile destDir, String destName) {
        if (!isValidChildName(destName)) {
            return false;
        }
        boolean result = Utils.copyFileOrDir(mFile, new File(((RawDocumentFile)destDir).mFile, destName));
        ((RawDocumentFile)destDir).invalidateAttributes();
        return result;
    }

    @Override
    public boolean moveTo(DocumentFile destDir, String destName) {
        if (!isValidChildName(destName)) {
            return false;
        }
        boolean result = Utils.moveFileOrDir(mFile, new File(((RawDocumentFile)destDir).mFile, destName));
        invalidateAttributes();
        ((RawDocumentFile)destDir).invalidateAttributes();
        return result;
    }

    @Override
    public DocumentFile findFile(String displayName) {
        //"" and "." name this directory itself - harmless, and callers that split a path on '/'
        //rely on it - anything else must be a plain child name, never ".." or "a/b"
        if (!displayName.isEmpty() && !".".equals(displayName) && !isValidChildName(displayName)) {
            return null;
        }
        File file = new File(mFile, displayName);
        //checked before exists(), which follows links: a dangling link must not look free either
        if (Utils.isLinkOrSpecial(file)) {
            throw new SecurityException("Invalid path");
        }
        if (file.exists()) {
            return new RawDocumentFile(this, file);
        }
        return null;
    }

    @Override
    public InputStream openInputStream() throws IOException {
        return new FileInputStream(mFile);
    }

    @Override
    public OutputStream openOutputStream() throws FileNotFoundException {
        invalidateAttributes();
        return new FileOutputStream(mFile);
    }

    public File getFile() {
        return mFile;
    }

    public static String fileUriToFilePath(String uriString) {
        try {
            URI uri = new java.net.URI(uriString);
            return new File(uri).getAbsolutePath();
        } catch (Exception e) {
            throw new RuntimeException("Invalid file uri: " + uriString, e);
        }
    }

    /**
     * Turns a {@code file:} URI or a filesystem path that may still contain
     * URL-encoded sequences (e.g. {@code Program%20Files} from {@code URL.getPath()})
     * into a decoded local path.
     */
    public static String toFilePath(String uriOrPath) {
        if (uriOrPath == null || uriOrPath.isEmpty()) {
            return uriOrPath;
        }
        if (uriOrPath.startsWith(FILE_URI_PREFIX)) {
            return fileUriToFilePath(uriOrPath);
        }
        if (uriOrPath.indexOf('%') < 0) {
            return uriOrPath;
        }
        String slashified = uriOrPath.replace('\\', '/');
        String uri = slashified.startsWith("/") ? "file:" + slashified : "file:/" + slashified;
        try {
            return fileUriToFilePath(uri);
        } catch (RuntimeException e) {
            return uriOrPath;
        }
    }

    @Override
    public String getRelativePath(DocumentFile directOrIndirectChild) {
        if (!isDirectory() || directOrIndirectChild == null) {
            return null;
        }
        String baseUri = getUri();
        String fileUri = directOrIndirectChild.getUri();
        if (fileUri.startsWith(baseUri)) {
            String rawRelativeUriPart = fileUri.substring(baseUri.length());
            try {
                return URLDecoder.decode(
                        rawRelativeUriPart.replace("+", "%2B"),// so that the '+' in the name doesn't become a space
                        "UTF-8");
            } catch (UnsupportedEncodingException e) {
                throw new RuntimeException(e);
            }
        }
        return null;
    }

    @Override
    public long getStorageSize() {
        return getFile().getTotalSpace();
    }

    @Override
    public long getStorageFreeSpace() {
        return getFile().getFreeSpace();
    }
}
