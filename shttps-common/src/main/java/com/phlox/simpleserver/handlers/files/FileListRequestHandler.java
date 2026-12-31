package com.phlox.simpleserver.handlers.files;

import com.phlox.server.request.Request;
import com.phlox.server.request.RequestContext;
import com.phlox.server.responses.Response;
import com.phlox.server.responses.StandardResponses;
import com.phlox.server.responses.TextResponse;
import com.phlox.server.utils.docfile.DocumentFile;
import com.phlox.simpleserver.SHTTPSConfig;
import com.phlox.simpleserver.auth.AuthManager;
import com.phlox.simpleserver.auth.User;
import com.phlox.simpleserver.auth.UserRightsEvaluator;
import com.phlox.simpleserver.auth.UserStore;
import com.phlox.simpleserver.handlers.files.webdav.LockManager;
import com.phlox.simpleserver.utils.DocumentFileUtils;
import com.phlox.simpleserver.utils.Utils;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

public class FileListRequestHandler extends BaseFileRequestHandler {
    public static final String LIST_CONTENTS_OPERATION = "LIST_CONTENTS";

    public FileListRequestHandler(SHTTPSConfig config, AuthManager authManager, UserStore userStore, LockManager locks) {
        super(config, authManager, userStore, locks);
    }

    public static JSONArray prepareFileListJson(String path, String sort, String sortReversedParam,
                                                String searchPattern,
                                                User user, SHTTPSConfig config) throws JSONException {
        return prepareFileListJson(path, sort, sortReversedParam, searchPattern, user, config,
                Collections.emptyList());
    }

    /**
     * @param deniedDirs folders under {@code path} whose contents this user may not list (see
     *                   {@code UserRightsEvaluator.findDeniedDescendants}); a recursive search
     *                   leaves out everything inside them. The folders themselves stay visible, as
     *                   they are in their parent's listing
     */
    public static JSONArray prepareFileListJson(String path, String sort, String sortReversedParam,
                                                String searchPattern,
                                                User user, SHTTPSConfig config,
                                                List<String> deniedDirs) throws JSONException {
        if (sort == null) {
            sort = "default";
        }
        boolean sortReversed = "true".equals(sortReversedParam);
        final int sortMultiplier = sortReversed ? -1 : 1;
        DocumentFile root = config.getRootDir();
        final DocumentFile destFile = DocumentFileUtils.findChildByPath(root, path, user);
        if ((destFile == null) || !destFile.isDirectory()) return null;
        DocumentFile[] files;
        if (searchPattern != null && !searchPattern.isEmpty()) {
            ArrayList<DocumentFile> searchResults = DocumentFileUtils.searchRecursive(
                    destFile, searchPattern, 0);
            if (!deniedDirs.isEmpty()) {
                for (Iterator<DocumentFile> it = searchResults.iterator(); it.hasNext(); ) {
                    String relative = destFile.getRelativePath(it.next());
                    //a result whose place cannot be told is left out rather than shown
                    if (relative == null || isInsideAny(deniedDirs, Utils.joinPaths(path, relative))) {
                        it.remove();
                    }
                }
            }
            files = new DocumentFile[searchResults.size()];
            searchResults.toArray(files);
        } else {
            files = destFile.listFiles();
            if (files == null) {
                files = new DocumentFile[0];
            }
        }
        JSONArray json = new JSONArray();

        if (!"/".equals(path)) {
            JSONObject jsonFile = new JSONObject();
            jsonFile.put("name", "..");
            jsonFile.put("directory", true);
            jsonFile.put("length", 0);
            jsonFile.put("modified", destFile.lastModified());
            json.put(jsonFile);
        }

        ArrayList<DocumentFile> filtered = new ArrayList<>(files.length);
        for (DocumentFile f : files) {
            if (f.getName() != null) {
                filtered.add(f);
            }
        }
        files = new DocumentFile[filtered.size()];
        filtered.toArray(files);

        Comparator<DocumentFile> comparator;
        switch (sort) {
            case "gallery":
                //decided once per file: a comparator asks some twenty times per file in a folder of
                //thousands. Keyed by identity, as DocumentFile has an equals() but no hashCode()
                final Map<DocumentFile, Integer> ranks = new IdentityHashMap<>(files.length);
                for (DocumentFile f : files) {
                    ranks.put(f, galleryRank(f));
                }
                comparator = (f1, f2) -> {
                    int result = Boolean.compare(f2.isDirectory(), f1.isDirectory());
                    if (result != 0) {
                        return result;
                    }
                    result = Integer.compare(ranks.get(f1), ranks.get(f2)) * sortMultiplier;
                    if (result != 0) {
                        return result;
                    }
                    return f1.getName().compareToIgnoreCase(f2.getName()) * sortMultiplier;
                };
                break;

            case "modified":
                comparator = (f1, f2) -> {
                    int result = Boolean.compare(f2.isDirectory(), f1.isDirectory());
                    if (result != 0) {
                        return result;
                    }
                    result = Long.compare(f1.lastModified(), f2.lastModified()) * sortMultiplier;
                    if (result != 0) {
                        return result;
                    }
                    return f1.getName().compareToIgnoreCase(f2.getName()) * sortMultiplier;
                };
                break;

            case "size":
                comparator = (f1, f2) -> {
                    int result = Boolean.compare(f2.isDirectory(), f1.isDirectory());
                    if (result != 0) {
                        return result;
                    }
                    result = Long.compare(f1.length(), f2.length()) * sortMultiplier;
                    if (result != 0) {
                        return result;
                    }
                    return f1.getName().compareToIgnoreCase(f2.getName()) * sortMultiplier;
                };
                break;

            default:
                comparator = (f1, f2) -> {
                    int result = Boolean.compare(f2.isDirectory(), f1.isDirectory());
                    if (result != 0) {
                        return result;
                    }
                    return f1.getName().compareToIgnoreCase(f2.getName()) * sortMultiplier;
                };
                break;
        }
        Arrays.sort(files, comparator);

        for (DocumentFile file : files) {
            JSONObject jsonFile = new JSONObject();
            jsonFile.put("name", file.getName());
            jsonFile.put("directory", file.isDirectory());
            jsonFile.put("length", Utils.formatFileSize(file.length()));
            jsonFile.put("modified", file.lastModified());
            if (searchPattern != null && !searchPattern.isEmpty()) {
                jsonFile.put("relativePath", parentOf(destFile.getRelativePath(file)));
            }
            json.put(jsonFile);
        }
        return json;
    }

    /** The folder part with a slash at the end, or "" if there is none. A folder's path may end with a slash. */
    private static String parentOf(String relativePath) {
        if (relativePath == null) return "";
        int start = relativePath.startsWith("/") ? 1 : 0;
        int end = relativePath.length() - (relativePath.endsWith("/") ? 1 : 0);
        return end <= start ? "" : relativePath.substring(start, relativePath.lastIndexOf('/', end - 1) + 1);
    }

    /**
     * Images first, then videos, then everything else. Asks the file itself for its type rather
     * than {@code SHTTPSPlatformUtils.getMimeType(uri)}: a listing of a SAF or MediaStore folder
     * already carries the types, while resolving a content URI is an IPC call per file.
     */
    private static int galleryRank(DocumentFile file) {
        if (file.isDirectory()) return 0;
        String type = file.getType();
        if (type != null && type.startsWith("image/")) return 0;
        if (type != null && type.startsWith("video/")) return 1;
        return 2;
    }

    private static boolean isInsideAny(List<String> dirs, String path) {
        String normalized = UserRightsEvaluator.normalizeFsPath(path);
        for (String dir : dirs) {
            if (!dir.equalsIgnoreCase(normalized) && UserRightsEvaluator.fsSubjectCovers(dir, normalized)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Response handleRequest(RequestContext context, Request request) throws Exception {
        if (!request.method.equals(Request.METHOD_GET)) {
            return StandardResponses.METHOD_NOT_ALLOWED(new String[]{Request.METHOD_GET});
        }
        String path = request.queryParams.get("path");
        if (path == null) {
            path = "/";
        } else if (!path.startsWith("/")) {
            path = "/" + path;
        }
        String sort = request.queryParams.get("sort");
        String sortReversedParam = request.queryParams.get("sort-reversed");
        String searchPattern = request.queryParams.get("search");

        User user = checkUser(context);
        if (checkIsForbidden(user, path, LIST_CONTENTS_OPERATION, Map.of(
                "sort", sort != null ? sort : "default",
                "search", searchPattern != null ? searchPattern : "",
                "sort-reversed", sortReversedParam != null ? sortReversedParam : "false"
        ), User.FileSystemRights.LIST_CONTENTS))
            return StandardResponses.FORBIDDEN();

        //a recursive search reads folders below this one, and a rule may keep some of them closed
        List<String> deniedDirs = searchPattern != null && !searchPattern.isEmpty()
                ? deniedDescendants(user, path, LIST_CONTENTS_OPERATION, null)
                : Collections.emptyList();
        JSONArray json = prepareFileListJson(path, sort, sortReversedParam, searchPattern, user, config,
                deniedDirs);

        if (json == null) {
            return StandardResponses.NOT_FOUND();
        }

        return new TextResponse(json.toString(), "application/json; charset=utf-8");
    }
}
