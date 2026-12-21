/*
 * Copyright 2012-2025 CodeLibs Project and the Others.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
 * either express or implied. See the License for the specific language
 * governing permissions and limitations under the License.
 */
package org.codelibs.fess.plugin.webapp.api.classic;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.apache.commons.text.StringEscapeUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.codelibs.core.CoreLibConstants;
import org.codelibs.core.lang.StringUtil;
import org.codelibs.fess.Constants;
import org.codelibs.fess.api.BaseApiManager;
import org.codelibs.fess.app.service.AccessTokenService;
import org.codelibs.fess.exception.InvalidAccessTokenException;
import org.codelibs.fess.util.ComponentUtil;
import org.codelibs.fess.util.LogUtil;
import org.lastaflute.web.util.LaRequestUtil;
import org.lastaflute.web.util.LaResponseUtil;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Abstract base class for JSON API managers in the classic search API plugin.
 * Provides JSON response formatting, JSONP support, error handling, and JSON escaping utilities.
 * Extends BaseApiManager to handle JSON-formatted web API requests.
 */
public abstract class ClassicJsonApiManager extends BaseApiManager {

    /**
     * Default constructor for ClassicJsonApiManager.
     */
    public ClassicJsonApiManager() {
        super();
    }

    private static final Logger logger = LogManager.getLogger(ClassicJsonApiManager.class);

    /**
     * The MIME type for JSON responses.
     */
    protected String mimeType = "application/json";

    /**
     * Tells whether a path is the path prefix of this manager or below it. A bare prefix comparison would also take
     * "/jsonx", which the path-based filters of Fess, such as the bot challenge, do not treat as this API.
     *
     * @param path the servlet path of the request
     * @return true if the path belongs to this manager
     */
    protected boolean isUnderPathPrefix(final String path) {
        return path.equals(pathPrefix) || path.startsWith(pathPrefix + "/");
    }

    /**
     * Refuses an anonymous caller while {@code login.required} is on, as the v1 and v2 APIs do.
     *
     * <p>A registered, unexpired access token stands in for the login on the endpoints where the token
     * decides what the caller sees: search, scroll, suggest, labels and popular words. The favorites
     * act for a signed-in user.</p>
     *
     * @param request the incoming request
     * @param response the response to refuse the request with
     * @param acceptsToken true if an access token may stand in for the login
     * @return true if the request was refused and the response has been written
     */
    protected boolean refuseAnonymous(final HttpServletRequest request, final HttpServletResponse response, final boolean acceptsToken) {
        if (!isLoginRequired() || isLoggedIn() || acceptsToken && hasValidAccessToken(request)) {
            return false;
        }
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        writeJsonResponse(1, null, "Login required.");
        return true;
    }

    /**
     * Returns whether {@code login.required} is on.
     *
     * @return true if it is
     */
    protected boolean isLoginRequired() {
        return ComponentUtil.getFessConfig().isLoginRequired();
    }

    /**
     * Returns whether a user is logged in to the current session.
     *
     * @return true if one is
     */
    protected boolean isLoggedIn() {
        return ComponentUtil.getFessLoginAssist().getSavedUserBean().isPresent();
    }

    /**
     * Returns whether the request carries a registered, unexpired access token.
     *
     * @param request the incoming request
     * @return true if it does
     */
    protected boolean hasValidAccessToken(final HttpServletRequest request) {
        if (StringUtil.isBlank(ComponentUtil.getAccessTokenHelper().getAccessTokenFromRequest(request))) {
            return false;
        }
        try {
            return ComponentUtil.getComponent(AccessTokenService.class).getTokenPermissions(request).isPresent();
        } catch (final InvalidAccessTokenException e) {
            if (logger.isDebugEnabled()) {
                logger.debug("The access token was refused.", e);
            }
            return false;
        }
    }

    /**
     * Writes a JSON response with the specified status, body, and exception.
     * Handles error formatting and authentication exceptions appropriately.
     *
     * @param status the HTTP status code
     * @param body the response body content
     * @param t the exception that occurred, or null if no exception
     */
    protected void writeJsonResponse(final int status, final String body, final Throwable t) {
        if (t == null) {
            writeJsonResponse(status, body, (String) null);
            return;
        }

        if (t instanceof final InvalidAccessTokenException e) {
            final HttpServletResponse response = LaResponseUtil.getResponse();
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setHeader("WWW-Authenticate", "Bearer error=\"" + e.getType() + "\"");
        }

        final Supplier<String> stacktraceString = () -> {
            final StringBuilder sb = new StringBuilder();
            if (StringUtil.isBlank(t.getMessage())) {
                sb.append(t.getClass().getName());
            } else {
                sb.append(t.getMessage());
            }
            try (final StringWriter sw = new StringWriter(); final PrintWriter pw = new PrintWriter(sw)) {
                t.printStackTrace(pw);
                pw.flush();
                sb.append(" [ ").append(sw.toString()).append(" ]");
            } catch (final IOException ignore) {}
            return sb.toString();
        };
        final String message;
        if (Constants.TRUE.equalsIgnoreCase(ComponentUtil.getFessConfig().getApiJsonResponseExceptionIncluded())) {
            message = stacktraceString.get();
        } else {
            final String errorCode = UUID.randomUUID().toString();
            message = "error_code:" + errorCode;
            if (logger.isDebugEnabled()) {
                logger.debug("[{}] {}", errorCode, stacktraceString.get().replace("\n", "\\n"));
            } else {
                // the message can quote a request value
                logger.warn("[{}] {}", errorCode, LogUtil.sanitize(t.getMessage()));
            }
        }
        writeJsonResponse(status, body, message);
    }

    /**
     * Writes a JSON response with the specified status, body, and error message.
     *
     * @param status the HTTP status code
     * @param body the response body content
     * @param errMsg the error message to include in the response
     */
    protected void writeJsonResponse(final int status, final String body, final String errMsg) {
        String content = null;
        if (status == 0) {
            if (StringUtil.isNotBlank(body)) {
                content = body;
            }
        } else {
            content = "\"message\":" + escapeJson(errMsg);
        }
        writeJsonResponse(status, content);
    }

    /**
     * Writes a JSON response with the specified status and body.
     * Handles JSONP callback wrapping if enabled and callback parameter is provided.
     *
     * @param status the HTTP status code
     * @param body the response body content
     */
    protected void writeJsonResponse(final int status, final String body) {
        final String callback = LaRequestUtil.getOptionalRequest().map(req -> req.getParameter("callback")).orElse(null);
        final boolean isJsonp = ComponentUtil.getFessConfig().isApiJsonpEnabled() && StringUtil.isNotBlank(callback);

        final StringBuilder buf = new StringBuilder(1000);
        if (isJsonp) {
            buf.append(escapeCallbackName(callback));
            buf.append('(');
        }
        buf.append("{\"response\":");
        buf.append("{\"version\":\"");
        buf.append(ComponentUtil.getSystemHelper().getProductVersion());
        buf.append("\",");
        buf.append("\"status\":");
        buf.append(status);
        if (StringUtil.isNotBlank(body)) {
            buf.append(',');
            buf.append(body);
        }
        buf.append('}');
        buf.append('}');
        if (isJsonp) {
            buf.append(')');
        }
        write(buf.toString(), mimeType, Constants.UTF_8);

    }

    /**
     * Escapes a JSONP callback name by removing potentially dangerous characters.
     * Only allows alphanumeric characters, underscore, dollar sign, and dot.
     *
     * @param callbackName the callback name to escape
     * @return the escaped callback name prefixed with /**\/
     */
    protected String escapeCallbackName(final String callbackName) {
        return "/**/" + callbackName.replaceAll("[^0-9a-zA-Z_\\$\\.]", StringUtil.EMPTY);
    }

    /**
     * Escapes an object for safe inclusion in JSON output.
     * Handles various data types including strings, arrays, lists, maps, numbers, booleans, and dates.
     *
     * @param obj the object to escape
     * @return the JSON-escaped string representation of the object
     */
    protected String escapeJson(final Object obj) {
        if (obj == null) {
            return "null";
        }

        final StringBuilder buf = new StringBuilder(255);
        if (obj instanceof String[]) {
            buf.append('[');
            boolean first = true;
            for (final Object child : (String[]) obj) {
                if (first) {
                    first = false;
                } else {
                    buf.append(',');
                }
                buf.append(escapeJson(child));
            }
            buf.append(']');
        } else if (obj instanceof List<?>) {
            buf.append('[');
            boolean first = true;
            for (final Object child : (List<?>) obj) {
                if (first) {
                    first = false;
                } else {
                    buf.append(',');
                }
                buf.append(escapeJson(child));
            }
            buf.append(']');
        } else if (obj instanceof Map<?, ?>) {
            buf.append('{');
            boolean first = true;
            for (final Map.Entry<?, ?> entry : ((Map<?, ?>) obj).entrySet()) {
                if (first) {
                    first = false;
                } else {
                    buf.append(',');
                }
                buf.append(escapeJson(entry.getKey())).append(':').append(escapeJson(entry.getValue()));
            }
            buf.append('}');
        } else if ((obj instanceof Integer) || (obj instanceof Long) || (obj instanceof Float) || (obj instanceof Double)) {
            buf.append((obj));
        } else if (obj instanceof Boolean) {
            buf.append(obj.toString());
        } else if (obj instanceof Date) {
            final SimpleDateFormat sdf = new SimpleDateFormat(CoreLibConstants.DATE_FORMAT_ISO_8601_EXTEND, Locale.ROOT);
            buf.append('\"').append(StringEscapeUtils.escapeJson(sdf.format(obj))).append('\"');
        } else {
            buf.append('\"').append(StringEscapeUtils.escapeJson(obj.toString())).append('\"');
        }
        return buf.toString();
    }

    /**
     * Sets the MIME type for responses.
     *
     * @param mimeType the MIME type to set
     */
    public void setMimeType(final String mimeType) {
        this.mimeType = mimeType;
    }

}
