package com.phlox.simpleserver.utils.docfile;

import android.annotation.SuppressLint;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.mtp.MtpConstants;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;

import com.phlox.server.utils.docfile.DocumentFile;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class MediaStoreFileCollectionFile extends DocumentFile {
    public static final String MEDIASTORE_FILES_DUMMY_URI = "mediastore://";
    //MediaStore has rows for folders as well; FileColumns.FORMAT is hidden, though it can be queried
    private static final String COLUMN_FORMAT = "format";
    private static final int FORMAT_DIRECTORY = MtpConstants.FORMAT_ASSOCIATION;
    private final Context context;
    private final Uri uri;
    private String name;
    private String type;
    private long length;
    private long lastModified;
    private long created;
    //of a directory its own path as directoryPath() makes it, of a file that of its folder
    private final String relativePath;

    //temporary virtual directories for file upload
    //key is relative path, value is list of subdirectories
    private static final Map<String, List<String>> temporaryVirtualDirectories = new HashMap<>();

    public static MediaStoreFileCollectionFile getMediaStoreRoot(Context context) {
        return new MediaStoreFileCollectionFile(context, null, Uri.parse("mediastore://"), "MediaStore", "/");
    }

    /**
     * Constructor for directory
     */
    public MediaStoreFileCollectionFile(Context context, DocumentFile parent, Uri uri, String name, String relativePath) {
        super(parent);
        this.context = context;
        this.uri = uri;
        this.name = name;
        this.relativePath = directoryPath(relativePath);
    }

    /** @return the path as MediaStore writes it, like {@code Documents/sub/}; "/" for the root */
    public static String directoryPath(String path) {
        StringBuilder result = new StringBuilder();
        if (path != null) {
            for (String part : path.split("/")) {
                if (!part.isEmpty()) result.append(part).append('/');
            }
        }
        return result.length() == 0 ? "/" : result.toString();
    }

    /**
     * @param directory as {@link #directoryPath} makes it
     * @param path      RELATIVE_PATH of a file anywhere in the collection
     * @return name of the folder directly in {@code directory} that the file is in, or null if
     * the file is in {@code directory} itself or somewhere else
     */
    public static String subdirectoryOnPath(String directory, String path) {
        if (path == null) return null;
        String base = "/".equals(directory) ? "" : directory;
        String full = directoryPath(path);
        if ("/".equals(full) || full.length() <= base.length()
                || !full.regionMatches(true, 0, base, 0, base.length())) return null;
        return full.substring(base.length(), full.indexOf('/', base.length()));
    }

    /** What the paths of the children start with. */
    private String childPrefix() {
        return isRoot() ? "" : relativePath;
    }

    /**
     * Constructor for file
     */
    public MediaStoreFileCollectionFile(Context context, DocumentFile parent, Uri uri, String name, String type, long length, long lastModified, long created, String relativePath) {
        super(parent);
        this.context = context;
        this.uri = uri;
        this.name = name;
        this.type = type;
        this.length = length;
        this.lastModified = lastModified;
        this.created = created;
        this.relativePath = relativePath;
    }

    @Override
    public DocumentFile createFile(String mimeType, String displayName) {
        if (isDirectory()) {
            if (relativePath == null || relativePath.isEmpty() || relativePath.equals("/")) {
                //can not create file in root
                return null;
            }

            ContentValues values = new ContentValues();
            values.put(MediaStore.Files.FileColumns.DISPLAY_NAME, displayName);
            values.put(MediaStore.Files.FileColumns.MIME_TYPE, mimeType);
            values.put(MediaStore.Files.FileColumns.RELATIVE_PATH, relativePath);
            //values.put(MediaStore.Files.FileColumns.IS_PENDING, 1);
            @SuppressLint("InlinedApi")
            Uri collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL);
            
            ContentResolver contentResolver = context.getContentResolver();
            Uri newUri = contentResolver.insert(collection, values);
            if (newUri != null) {
                try (Cursor cursor = contentResolver.query(
                        newUri,
                        new String[] {
                                MediaStore.Files.FileColumns._ID,
                                MediaStore.Files.FileColumns.DISPLAY_NAME,
                                MediaStore.Files.FileColumns.MIME_TYPE,
                                MediaStore.Files.FileColumns.SIZE,
                                MediaStore.Files.FileColumns.DATE_MODIFIED,
                                MediaStore.Files.FileColumns.DATE_ADDED,
                                MediaStore.Files.FileColumns.RELATIVE_PATH
                        },
                        null,
                        null,
                        null
                )) {
                    if (cursor != null && cursor.moveToFirst()) {
                        String name = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME));
                        String type = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE));
                        long length = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE));
                        long lastModified = mediaStoreEpochSecondsToMillis(
                                cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)));
                        long created = mediaStoreEpochSecondsToMillis(
                                cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)));
                        String path = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.RELATIVE_PATH));
                        return new MediaStoreFileCollectionFile(context, this, newUri, name, type, length, lastModified, created, path);
                    }
                }
            }
        }
        return null;
    }

    @Override
    public DocumentFile createDirectory(String displayName) {
        if (isDirectory()) {
            if (relativePath == null || relativePath.isEmpty() || relativePath.equals("/")) {
                //can not create directory in root
                return null;
            }

            //we only able to create directories in Download and Documents directories (or their subdirectories)
            if (!relativePath.startsWith("Download/") && !relativePath.startsWith("Documents/")) {
                return null;
            }

            synchronized (temporaryVirtualDirectories) {
                if (temporaryVirtualDirectories.containsKey(relativePath)) {
                    List<String> subdirs = temporaryVirtualDirectories.get(relativePath);
                    assert subdirs != null;
                    if (subdirs.contains(displayName)) {
                        return null;
                    }
                    subdirs.add(displayName);
                } else {
                    List<String> subdirs = new ArrayList<>();
                    subdirs.add(displayName);
                    temporaryVirtualDirectories.put(relativePath, subdirs);
                }
            }
            return new MediaStoreFileCollectionFile(context, this, Uri.withAppendedPath(uri, displayName), displayName, relativePath + displayName);
        }
        return null;
    }

    @Override
    public String getUri() {
        return uri.toString();
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public String getType() {
        if (!isDirectory()) {
            return type;
        }
        return "inode/directory";
    }

    @Override
    public boolean isDirectory() {
        return Objects.equals(uri.getScheme(), "mediastore");
    }

    public boolean isRoot() {
        return relativePath == null || relativePath.isEmpty() || relativePath.equals("/");
    }

    @Override
    public boolean isFile() {
        return !isDirectory();
    }

    @Override
    public boolean isVirtual() {
        return false;
    }

    @Override
    public long lastModified() {
        if (isDirectory()) {
            return 0;
        }
        return lastModified;
    }

    @Override
    public long created() {
        if (isDirectory()) {
            return 0;
        }
        return created;
    }

    @Override
    public long length() {
        if (isDirectory()) {
            return 0;
        }
        return length;
    }

    @Override
    public boolean canRead() {
        return !isDirectory();
    }

    @Override
    public boolean canWrite() {
        return !isDirectory();
    }

    @Override
    public boolean delete() {
        if (isDirectory()) {
            ContentResolver contentResolver = context.getContentResolver();
            String[] filesProjection = new String[]{
                    MediaStore.Files.FileColumns._ID,
                    MediaStore.Files.FileColumns.RELATIVE_PATH,
                    MediaStore.Files.FileColumns.DISPLAY_NAME,
                    COLUMN_FORMAT
            };
            int lastSlashIndex = relativePath.lastIndexOf('/', relativePath.length() - 2);
            String parentPath = lastSlashIndex != -1 ? relativePath.substring(0, lastSlashIndex + 1) : "/";
            //what is inside, and the row of the folder itself
            String selection = MediaStore.Files.FileColumns.RELATIVE_PATH + " LIKE ? OR (" +
                    MediaStore.Files.FileColumns.RELATIVE_PATH + " = ? AND " +
                    MediaStore.Files.FileColumns.DISPLAY_NAME + " = ?)";
            String[] selectionArgs = new String[]{relativePath + "%", parentPath, name};
            //the deepest folders first, as only an empty one can be deleted
            String sortOrder = "length(" + MediaStore.Files.FileColumns.RELATIVE_PATH + ") DESC";
            ArrayList<Uri> uris = new ArrayList<>();
            ArrayList<Uri> folderUris = new ArrayList<>();
            try (Cursor cursor = contentResolver.query(
                    MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                    filesProjection,
                    selection,
                    selectionArgs,
                    sortOrder
            )) {
                if (cursor != null) {
                    while (cursor.moveToNext()) {
                        boolean folder = cursor.getInt(cursor.getColumnIndexOrThrow(COLUMN_FORMAT)) == FORMAT_DIRECTORY;
                        //to LIKE an underscore in the name of this folder is any character
                        String path = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.RELATIVE_PATH));
                        if (folder) path += cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)) + "/";
                        if (path == null || !path.regionMatches(true, 0, relativePath, 0, relativePath.length())) continue;
                        long id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID));
                        Uri fileUri = Uri.withAppendedPath(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), Long.toString(id));
                        (folder ? folderUris : uris).add(fileUri);
                    }
                }
            }
            for (Uri fileUri : uris) {
                contentResolver.delete(fileUri, null, null);
            }
            for (Uri folderUri : folderUris) {
                try {
                    contentResolver.delete(folderUri, null, null);
                } catch (RuntimeException e) {
                    //the system may keep an empty folder this application did not make
                    e.printStackTrace();
                }
            }
            //also delete temporary virtual directory
            if (lastSlashIndex != -1) {
                synchronized (temporaryVirtualDirectories) {
                    temporaryVirtualDirectories.keySet().removeIf(path -> path.startsWith(relativePath));
                    if (temporaryVirtualDirectories.containsKey(parentPath)) {
                        List<String> subdirs = temporaryVirtualDirectories.get(parentPath);
                        assert subdirs != null;
                        subdirs.remove(name);
                        if (subdirs.isEmpty()) {
                            temporaryVirtualDirectories.remove(parentPath);
                        }
                    }
                }
            }
            return true;
        } else {
            return context.getContentResolver().delete(uri, null, null) > 0;
        }
    }

    @Override
    public boolean exists() {
        if (isDirectory()) {
            return true;
        }
        ContentResolver contentResolver = context.getContentResolver();
        try (Cursor cursor = contentResolver.query(
                uri,
                new String[] { MediaStore.Files.FileColumns._ID },
                null,
                null,
                null
        )) {
            return cursor != null && cursor.getCount() > 0;
        }
    }

    @Override
    public DocumentFile[] listFiles() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            throw new UnsupportedOperationException();
        }
        if (isDirectory()) {
            ArrayList<DocumentFile> files = new ArrayList<>();

            Uri collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL);
            ContentResolver contentResolver = context.getContentResolver();

            //first load directories
            String[] dirsProjection = new String[]{
                    MediaStore.Files.FileColumns.RELATIVE_PATH
            };

            Bundle queryArgs = new Bundle();
            if (!isRoot()) {
                //limit to subdirectories
                queryArgs.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, MediaStore.Files.FileColumns.RELATIVE_PATH + " LIKE ?");
                queryArgs.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, new String[]{relativePath + "%"});
            }
            queryArgs.putStringArray(ContentResolver.QUERY_ARG_GROUP_COLUMNS, new String[]{MediaStore.Files.FileColumns.RELATIVE_PATH});
            queryArgs.putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, new String[]{MediaStore.Files.FileColumns.RELATIVE_PATH});

            ArrayList<String> subdirs = new ArrayList<>();
            try (Cursor cursor = contentResolver.query(
                    collection,
                    dirsProjection,
                    queryArgs,
                    null
            )) {
                if (cursor != null) {
                    int relativePathColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.RELATIVE_PATH);
                    while (cursor.moveToNext()) {
                        String subdir = subdirectoryOnPath(relativePath, cursor.getString(relativePathColumn));
                        if (subdir != null && !subdirs.contains(subdir)) {
                            subdirs.add(subdir);
                            files.add(new MediaStoreFileCollectionFile(context, this, Uri.withAppendedPath(uri, subdir), subdir, childPrefix() + subdir));
                        }
                    }
                }
            }
            //also check is this is root directory and if Download or Documents are not available in subdirs list - add them
            if (isRoot()) {
                if (!subdirs.contains("Download")) {
                    files.add(new MediaStoreFileCollectionFile(context, this, Uri.withAppendedPath(uri, "Download"), "Download", "Download"));
                }
                if (!subdirs.contains("Documents")) {
                    files.add(new MediaStoreFileCollectionFile(context, this, Uri.withAppendedPath(uri, "Documents"), "Documents", "Documents"));
                }
            }
            //also if temporary virtual directories are not available in subdirs list - add them
            synchronized (temporaryVirtualDirectories) {
                if (temporaryVirtualDirectories.containsKey(relativePath)) {
                    for (String subdir : Objects.requireNonNull(temporaryVirtualDirectories.get(relativePath))) {
                        if (!subdirs.contains(subdir)) {
                            files.add(new MediaStoreFileCollectionFile(context, this, Uri.withAppendedPath(uri, subdir), subdir, childPrefix() + subdir));
                        }
                    }
                }
            }

            //now load files

            String[] filesProjection = new String[]{
                    MediaStore.Files.FileColumns._ID,
                    MediaStore.Files.FileColumns.DISPLAY_NAME,
                    MediaStore.Files.FileColumns.MIME_TYPE,
                    MediaStore.Files.FileColumns.SIZE,
                    MediaStore.Files.FileColumns.DATE_MODIFIED,
                    MediaStore.Files.FileColumns.DATE_ADDED,
                    MediaStore.Files.FileColumns.RELATIVE_PATH,
                    COLUMN_FORMAT
            };

            String sortOrder = MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC";
            String selection = MediaStore.Files.FileColumns.RELATIVE_PATH + " = ?";
            String[] selectionArgs = new String[]{relativePath};

            try (Cursor cursor = contentResolver.query(
                    collection,
                    filesProjection,
                    selection,
                    selectionArgs,
                    sortOrder
            )) {
                if (cursor != null) {
                    int idColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID);
                    int nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME);
                    int typeColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE);
                    int lengthColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE);
                    int lastModifiedColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED);
                    int createdColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED);
                    int relativePathColumn = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.RELATIVE_PATH);
                    int formatColumn = cursor.getColumnIndexOrThrow(COLUMN_FORMAT);
                    while (cursor.moveToNext()) {
                        String name = cursor.getString(nameColumn);
                        if (cursor.getInt(formatColumn) == FORMAT_DIRECTORY) {
                            //without files in it, a folder was not among the paths above
                            if (name != null && !subdirs.contains(name)) {
                                subdirs.add(name);
                                files.add(new MediaStoreFileCollectionFile(context, this, Uri.withAppendedPath(this.uri, name), name, childPrefix() + name));
                            }
                            continue;
                        }
                        long id = cursor.getLong(idColumn);
                        Uri uri = Uri.withAppendedPath(collection, Long.toString(id));
                        String type = cursor.getString(typeColumn);
                        long length = cursor.getLong(lengthColumn);
                        long lastModified = mediaStoreEpochSecondsToMillis(cursor.getLong(lastModifiedColumn));
                        long created = mediaStoreEpochSecondsToMillis(cursor.getLong(createdColumn));
                        String relativePath = cursor.getString(relativePathColumn);
                        files.add(new MediaStoreFileCollectionFile(context, this, uri, name, type, length, lastModified, created, relativePath));
                    }
                }
            }
            return files.toArray(new DocumentFile[0]);
        }
        return null;
    }

    /**
     * Android 10 throws at every rename through the Files collection ("Movement ... not allowed"),
     * and deleting a document through it leaves the file on the disk, so a copy is no way out.
     */
    @Override
    public boolean canRenameChildren() {
        return Build.VERSION.SDK_INT > Build.VERSION_CODES.Q;
    }

    @Override
    public boolean renameTo(String displayName) {
        if (isDirectory()) {
            return false;
        }

        ContentResolver contentResolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Files.FileColumns.DISPLAY_NAME, displayName);
        return contentResolver.update(uri, values, null, null) > 0;
    }

    @Override
    public boolean copyTo(DocumentFile destDir) {
        return copyTo(destDir, name);
    }

    @Override
    public boolean moveTo(DocumentFile destDir) {
        return moveTo(destDir, name);
    }

    @Override
    public boolean copyTo(DocumentFile destDir, String destName) {
        if (isDirectory()) {
            return false;
        }

        ContentResolver contentResolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Files.FileColumns.DISPLAY_NAME, destName);
        values.put(MediaStore.Files.FileColumns.MIME_TYPE, type);
        values.put(MediaStore.Files.FileColumns.RELATIVE_PATH, ((MediaStoreFileCollectionFile) destDir).getRelativePath());
        Uri collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL);

        Uri newUri = contentResolver.insert(collection, values);
        if (newUri != null) {
            try (InputStream is = contentResolver.openInputStream(uri);
                 OutputStream os = contentResolver.openOutputStream(newUri)) {
                if (is != null && os != null) {
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    while ((bytesRead = is.read(buffer)) != -1) {
                        os.write(buffer, 0, bytesRead);
                    }
                    return true;
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        return false;
    }

    @Override
    public boolean moveTo(DocumentFile destDir, String destName) {
        if (isDirectory()) {
            return false;
        }

        ContentResolver contentResolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Files.FileColumns.RELATIVE_PATH, ((MediaStoreFileCollectionFile) destDir).getRelativePath());
        values.put(MediaStore.Files.FileColumns.DISPLAY_NAME, destName);
        return contentResolver.update(uri, values, null, null) > 0;
    }

    @Override
    public InputStream openInputStream() throws IOException {
        if (isDirectory()) {
            throw new IOException();
        }
        return context.getContentResolver().openInputStream(uri);
    }

    @Override
    public OutputStream openOutputStream() throws FileNotFoundException {
        if (isDirectory()) {
            throw new FileNotFoundException();
        }
        return context.getContentResolver().openOutputStream(uri);
    }

    @Override
    public String getRelativePath(DocumentFile directOrIndirectChild) {
        if (!isDirectory() || !(directOrIndirectChild instanceof MediaStoreFileCollectionFile)) {
            return null;
        }
        MediaStoreFileCollectionFile child = (MediaStoreFileCollectionFile) directOrIndirectChild;
        String basePath = childPrefix();
        String childPath = child.childPrefix();
        if (!child.isDirectory()) childPath += child.name;
        return childPath.startsWith(basePath) ? childPath.substring(basePath.length()) : null;
    }

    public String getRelativePath() {
        return relativePath;
    }

    @Override
    public long getStorageSize() {
        return Long.MAX_VALUE;
    }

    @Override
    public long getStorageFreeSpace() {
        return Long.MAX_VALUE;
    }

    /**
     * MediaStore {@code DATE_MODIFIED} / {@code DATE_ADDED} are seconds since the epoch;
     * {@link DocumentFile} timestamps are milliseconds.
     */
    private static long mediaStoreEpochSecondsToMillis(long epochSeconds) {
        return epochSeconds * 1000L;
    }
}
