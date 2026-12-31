package com.phlox.simpleserver.ddns;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The API of Cloudflare as far as it is used, after its documentation and what it answers to bad tokens. */
public final class FakeCloudflare {
    public static final String API = "https://api.cloudflare.com/client/v4";
    public static final String TOKEN = "cf-t0ken-s3cret";

    /** Domains by their ids. */
    public final Map<String, JSONObject> zones = new HashMap<>();
    /** Records by their ids, with the id of their domain as "zone". */
    public final Map<String, JSONObject> records = new HashMap<>();
    public final List<String> log = new ArrayList<>();
    public boolean mayRead = true;
    public boolean mayEdit = true;
    /** Instead of an answer. */
    public int status = 200;
    private int counter = 0;

    public String addZone(String name, String status) {
        String id = "zone" + ++counter;
        zones.put(id, new JSONObject().put("id", id).put("name", name).put("status", status));
        return id;
    }

    public JSONObject addRecord(String zone, String type, String name, String content) {
        String id = "record" + ++counter;
        JSONObject record = new JSONObject().put("id", id).put("zone", zone).put("type", type).put("name", name)
                .put("content", content).put("ttl", 1).put("proxied", false).put("comment", JSONObject.NULL);
        records.put(id, record);
        return record;
    }

    public List<String> contents(String type, String name) {
        List<String> result = new ArrayList<>();
        for (JSONObject record : records.values()) {
            if (record.getString("type").equals(type) && record.getString("name").equals(name)) {
                result.add(record.getString("content"));
            }
        }
        result.sort(null);
        return result;
    }

    public long writes() {
        return log.stream().filter(line -> !line.startsWith("GET ")).count();
    }

    /** @return the answer; its status is {@link #lastStatus()} */
    public String answer(String method, String url, String authorization, String body) throws Exception {
        log.add(method + " " + url.substring(API.length()));
        if (status != 200) return refuse(status, 0);
        if (authorization == null || !authorization.matches("Bearer \\S{10,}")) return refuse(400, 6003);
        if (!authorization.equals("Bearer " + TOKEN)) return refuse(403, 9109);
        URI uri = new URI(url.substring(API.length()));
        Map<String, String> query = new HashMap<>();
        if (uri.getRawQuery() != null) {
            for (String pair : uri.getRawQuery().split("&")) {
                String[] parts = pair.split("=", 2);
                query.put(parts[0], URLDecoder.decode(parts[1], "UTF-8"));
            }
        }
        String[] path = uri.getPath().substring(1).split("/");
        if (method.equals("GET") && path.length == 1 && path[0].equals("zones")) {
            if (!mayRead) return refuse(403, 9109);
            JSONArray found = new JSONArray();
            for (JSONObject zone : zones.values()) {
                if (zone.getString("name").equals(query.get("name"))) found.put(zone);
            }
            return accept(found);
        }
        if (!path[0].equals("zones") || !zones.containsKey(path[1]) || !path[2].equals("dns_records")) {
            throw new AssertionError(method + " " + url);
        }
        if (!mayEdit) return refuse(403, 10000);
        if (method.equals("GET") && path.length == 3) {
            JSONArray found = new JSONArray();
            for (JSONObject record : records.values()) {
                if (record.getString("zone").equals(path[1]) && record.getString("type").equals(query.get("type")) &&
                        record.getString("name").equals(query.get("name"))) found.put(record);
            }
            return accept(found);
        }
        if (!method.equals("POST") || path.length != 4 || !path[3].equals("batch")) {
            throw new AssertionError(method + " " + url);
        }
        return change(path[1], new JSONObject(body));
    }

    private int lastStatus;

    public int lastStatus() {
        return lastStatus;
    }

    /** Everything or nothing, and in this order. */
    private String change(String zone, JSONObject changes) {
        Set<String> kinds = new HashSet<>(changes.keySet());
        kinds.removeAll(List.of("deletes", "patches", "posts"));
        if (!kinds.isEmpty() || changes.isEmpty()) throw new AssertionError(changes.toString());
        Map<String, JSONObject> before = new HashMap<>();
        records.forEach((id, record) -> before.put(id, new JSONObject(record.toString())));
        for (Object item : changes.optJSONArray("deletes", new JSONArray())) {
            if (records.remove(((JSONObject) item).getString("id")) == null) return undo(before, 81044);
        }
        for (Object item : changes.optJSONArray("patches", new JSONArray())) {
            JSONObject patch = (JSONObject) item;
            JSONObject record = records.get(patch.getString("id"));
            if (record == null) return undo(before, 81044);
            for (String key : patch.keySet()) record.put(key, patch.get(key));
        }
        for (Object item : changes.optJSONArray("posts", new JSONArray())) {
            JSONObject post = (JSONObject) item;
            String type = post.getString("type"), name = post.getString("name"), content = post.getString("content");
            String domain = zones.get(zone).getString("name");
            int ttl = post.getInt("ttl");
            if (!name.equals(domain) && !name.endsWith("." + domain) || ttl != 1 && ttl < 60) return undo(before, 1004);
            if (type.equals("TXT") && !content.matches("\".*\"")) return undo(before, 1004);
            if (!contents("CNAME", name).isEmpty()) return undo(before, 81053);
            if (contents(type, name).contains(content)) return undo(before, 81058);
            JSONObject record = addRecord(zone, type, name, content);
            for (String key : post.keySet()) record.put(key, post.get(key));
        }
        return accept(new JSONObject());
    }

    private String undo(Map<String, JSONObject> before, int error) {
        records.clear();
        records.putAll(before);
        return refuse(400, error);
    }

    private String accept(Object result) {
        lastStatus = 200;
        return new JSONObject().put("success", true).put("errors", new JSONArray()).put("result", result).toString();
    }

    private String refuse(int status, int error) {
        lastStatus = status;
        if (status >= 500) return "<html>";
        return new JSONObject().put("success", false).put("result", JSONObject.NULL)
                .put("errors", new JSONArray().put(new JSONObject().put("code", error).put("message", "no"))).toString();
    }
}
