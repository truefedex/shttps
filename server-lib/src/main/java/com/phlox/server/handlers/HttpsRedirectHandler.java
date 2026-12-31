package com.phlox.server.handlers;

import com.phlox.server.SimpleHttpServer;
import com.phlox.server.request.Request;
import com.phlox.server.request.RequestContext;
import com.phlox.server.responses.Response;
import com.phlox.server.responses.StandardResponses;

import java.util.List;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sends clients that speak plain HTTP on the port of a TLS server to the same address with https,
 * see {@link SimpleHttpServer#plainHttpHandler}.
 * <p>
 * The redirect is temporary and not to be stored: a browser that remembers it could not open the
 * server any more once TLS is off. Only GET and HEAD are redirected. A script that has the wrong
 * URL would otherwise go on sending its files and passwords in clear text without anybody noticing.
 */
public final class HttpsRedirectHandler implements RequestHandler {
    private static final int HTTP_TEMPORARY_REDIRECT = 307;
    private static final int HTTP_PORT = 80;
    private static final int HTTPS_PORT = 443;
    private static final Pattern HOST =
            Pattern.compile("(\\[[0-9A-Fa-f:.]+]|[A-Za-z0-9._~-]+)(?::([0-9]{0,5}))?");

    private final ToIntFunction<String> httpsPorts;

    /**
     * @param httpsPorts the port for https of a host that was asked for without a port. Such clients
     *                   came through port 80, which something in between leads to this server, so 80
     *                   does for https as well where no better one is known
     */
    public HttpsRedirectHandler(ToIntFunction<String> httpsPorts) {
        this.httpsPorts = httpsPorts;
    }

    @Override
    public Response handleRequest(RequestContext context, Request request) {
        Response response = createResponse(request);
        response.headers.put(Response.HEADER_CACHE_CONTROL, "no-store");
        response.headers.put(Response.HEADER_CONNECTION, Request.CONNECTION_CLOSE);
        return response;
    }

    private Response createResponse(Request request) {
        if (!Request.METHOD_GET.equals(request.method) && !Request.METHOD_HEAD.equals(request.method)) {
            return StandardResponses.FORBIDDEN("This server requires HTTPS. Use https:// instead of http://");
        }
        List<String> hosts = request.headers.getAll(Request.HEADER_HOST);
        Matcher matcher = HOST.matcher(hosts.size() == 1 ? hosts.get(0) : "");
        //the target may also be a whole URL, but only proxies are sent those
        if (!matcher.matches() || !request.rawPathAndQuery.startsWith("/")) {
            return StandardResponses.BAD_REQUEST("This server requires HTTPS");
        }
        String host = matcher.group(1);
        String portText = matcher.group(2);
        int port = portText == null || portText.isEmpty() ? HTTP_PORT : Integer.parseInt(portText);
        if (port == HTTP_PORT) port = httpsPorts.applyAsInt(host);
        if (port < 1 || port > 65535) return StandardResponses.BAD_REQUEST("This server requires HTTPS");
        return StandardResponses.REDIRECT("https://" + host + (port == HTTPS_PORT ? "" : ":" + port) +
                request.rawPathAndQuery, "Temporary Redirect", HTTP_TEMPORARY_REDIRECT);
    }
}
