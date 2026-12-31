package com.phlox.simpleserver.ddns;

import org.jetbrains.annotations.Nullable;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.IDN;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/**
 * Changes DNS records of a domain managed by Cloudflare: the address of a name for DDNS, and the
 * TXT record a certificate takes. Cloudflare has no protocol for updates, only its API
 * (https://developers.cloudflare.com/api/), so a name takes some requests: which domain of the
 * account it belongs to, which record that is, and the change.
 * <p>
 * The token needs the permissions "Zone Read" and "DNS Edit" for the domain.
 */
public final class CloudflareDns {
    /** Sends the requests. DDNS and certificates have clients of their own for this. */
    public interface Transport {
        Answer send(String method, String url, String authorization, @Nullable String json) throws IOException;
    }

    public static final class Answer {
        final int code;
        final String body;
        final @Nullable String retryAfter;

        public Answer(int code, String body, @Nullable String retryAfter) {
            this.code = code;
            this.body = body;
            this.retryAfter = retryAfter;
        }
    }

    public static final class Failure extends Exception {
        public enum Reason {
            /** The token is wrong, or may not even look for the domain. */
            BAD_TOKEN,
            /** The token can see the domain but not change its records. */
            FORBIDDEN,
            /** No domain the token can see contains the name. */
            UNKNOWN_NAME,
            /** The name has several addresses, and nothing says which one is this server's. */
            SEVERAL_ADDRESSES,
            REJECTED,
            RATE_LIMITED,
            /** Trouble on their side. */
            UNAVAILABLE,
            UNEXPECTED_ANSWER
        }

        public final Reason reason;
        /** The header of that name, if there was one. */
        public final @Nullable String retryAfter;

        private Failure(Reason reason, String message, @Nullable String retryAfter) {
            super(message);
            this.reason = reason;
            this.retryAfter = retryAfter;
        }

        private Failure(Reason reason) {
            this(reason, reason.toString(), null);
        }
    }

    private static final String API = "https://api.cloudflare.com/client/v4/zones";
    /** By which TXT records left behind by an earlier run are recognized as ours. */
    private static final String COMMENT = "SHTTPS";
    /** "Automatic", five minutes. */
    private static final int AUTOMATIC_TTL = 1;
    /** The shortest one that is allowed in every plan. */
    private static final int SHORT_TTL = 60;
    /** "Invalid request headers": how a token is refused that does not even look like one. */
    private static final int ERROR_BAD_HEADERS = 6003;

    private final Transport transport;
    private final String authorization;
    private final String host;
    private @Nullable String zoneId;

    public CloudflareDns(Transport transport, String token, String host) {
        this.transport = transport;
        this.authorization = "Bearer " + token;
        this.host = host;
    }

    /**
     * Points the name to an IPv4 address, and creates the record if there is none. Nothing else
     * about an existing one changes, such as whether it leads through the proxy of Cloudflare.
     */
    public void setAddress(String address) throws IOException, Failure {
        try {
            List<JSONObject> records = findRecords("A", host);
            if (records.size() > 1) throw new Failure(Failure.Reason.SEVERAL_ADDRESSES);
            if (records.isEmpty()) {
                change(new JSONObject().put("posts", new JSONArray().put(new JSONObject()
                        .put("type", "A")
                        .put("name", host)
                        .put("content", address)
                        .put("ttl", AUTOMATIC_TTL)
                        .put("proxied", false))));
            } else if (!address.equals(records.get(0).getString("content"))) {
                change(new JSONObject().put("patches", new JSONArray().put(new JSONObject()
                        .put("id", records.get(0).getString("id"))
                        .put("content", address))));
            }
        } catch (JSONException e) {
            throw new Failure(Failure.Reason.UNEXPECTED_ANSWER);
        }
    }

    /**
     * Creates a TXT record next to those of others, in place of one of ours.
     *
     * @param label what is put in front of the name
     */
    public void setText(String label, String text) throws IOException, Failure {
        replaceText(label, text, true);
    }

    /** Removes what {@link #setText} has created. */
    public void removeText(String label, String text) throws IOException, Failure {
        replaceText(label, text, false);
    }

    private void replaceText(String label, String text, boolean create) throws IOException, Failure {
        String name = label + "." + host;
        String content = "\"" + text + "\"";
        try {
            JSONArray deletes = new JSONArray();
            for (JSONObject record : findRecords("TXT", name)) {
                String existing = record.getString("content");
                if (COMMENT.equals(record.optString("comment")) || existing.equals(content) || existing.equals(text)) {
                    deletes.put(new JSONObject().put("id", record.getString("id")));
                }
            }
            JSONObject changes = new JSONObject();
            if (deletes.length() > 0) changes.put("deletes", deletes);
            if (create) {
                changes.put("posts", new JSONArray().put(new JSONObject()
                        .put("type", "TXT")
                        .put("name", name)
                        .put("content", content)
                        .put("ttl", SHORT_TTL)
                        .put("comment", COMMENT)));
            }
            if (changes.length() > 0) change(changes);
        } catch (JSONException e) {
            throw new Failure(Failure.Reason.UNEXPECTED_ANSWER);
        }
    }

    private List<JSONObject> findRecords(String type, String name) throws IOException, Failure, JSONException {
        JSONArray found = send("GET", API + "/" + findZone() + "/dns_records?type=" + type + "&name=" + encode(name),
                null).getJSONArray("result");
        List<JSONObject> result = new ArrayList<>();
        for (int i = 0; i < found.length(); i++) {
            JSONObject record = found.getJSONObject(i);
            //what is changed next must not depend on the filter alone
            if (type.equals(record.getString("type")) && isSame(name, record.getString("name"))) result.add(record);
        }
        return result;
    }

    /** All in one go, and not with PATCH, which HttpURLConnection does not know. */
    private void change(JSONObject changes) throws IOException, Failure {
        send("POST", API + "/" + findZone() + "/dns_records/batch", changes.toString());
    }

    /** The domain in the account the name belongs to: the name itself or, usually, one above it. */
    private String findZone() throws IOException, Failure {
        if (zoneId != null) return zoneId;
        try {
            for (String name = host; name.indexOf('.') > 0; name = name.substring(name.indexOf('.') + 1)) {
                JSONArray found = send("GET", API + "?name=" + encode(name), null).getJSONArray("result");
                String id = null;
                for (int i = 0; i < found.length(); i++) {
                    JSONObject zone = found.getJSONObject(i);
                    if (!isSame(name, zone.getString("name"))) continue;
                    //the same domain may also be in another account that has lost it or never had it
                    boolean active = "active".equals(zone.optString("status"));
                    if (id == null || active) id = zone.getString("id");
                    if (active) break;
                }
                if (id != null) return zoneId = id;
            }
        } catch (JSONException e) {
            throw new Failure(Failure.Reason.UNEXPECTED_ANSWER);
        }
        throw new Failure(Failure.Reason.UNKNOWN_NAME);
    }

    private JSONObject send(String method, String url, @Nullable String json) throws IOException, Failure {
        Answer answer = transport.send(method, url, authorization, json);
        JSONObject body = null;
        int error = 0;
        try {
            body = new JSONObject(answer.body);
            JSONArray errors = body.optJSONArray("errors");
            if (errors != null && errors.length() > 0) error = errors.getJSONObject(0).optInt("code");
        } catch (JSONException ignored) {
            //the status code says enough, or this is not Cloudflare
        }
        Failure.Reason reason;
        if (answer.code == 429) reason = Failure.Reason.RATE_LIMITED;
        else if (answer.code >= 500) reason = Failure.Reason.UNAVAILABLE;
        else if (answer.code == 401 || answer.code == 403 || error == ERROR_BAD_HEADERS) {
            reason = zoneId == null ? Failure.Reason.BAD_TOKEN : Failure.Reason.FORBIDDEN;
        } else if (answer.code >= 400) reason = Failure.Reason.REJECTED;
        else if (answer.code < 200 || answer.code >= 300 || body == null || !body.optBoolean("success")) {
            reason = Failure.Reason.UNEXPECTED_ANSWER;
        } else return body;
        //their message is not in here, it could quote anything
        throw new Failure(reason, "HTTP " + answer.code + (error != 0 ? ", error " + error : ""), answer.retryAfter);
    }

    private static boolean isSame(String name, String other) {
        if (name.equalsIgnoreCase(other)) return true;
        try {
            return name.equalsIgnoreCase(IDN.toASCII(other));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String encode(String value) throws IOException {
        return URLEncoder.encode(value, "UTF-8");
    }
}
