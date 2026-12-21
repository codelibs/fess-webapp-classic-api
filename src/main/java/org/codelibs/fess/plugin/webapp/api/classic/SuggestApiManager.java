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

import static org.codelibs.core.stream.StreamUtil.stream;

import java.io.IOException;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.text.StringEscapeUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.codelibs.core.lang.StringUtil;
import org.codelibs.fess.api.v2.handlers.InvalidRequestParameterException;
import org.codelibs.fess.api.v2.handlers.V2ParamValidator;
import org.codelibs.fess.entity.FacetInfo;
import org.codelibs.fess.entity.GeoInfo;
import org.codelibs.fess.entity.HighlightInfo;
import org.codelibs.fess.entity.SearchRequestParams;
import org.codelibs.fess.entity.SearchRequestParams.SearchRequestType;
import org.codelibs.fess.exception.InvalidAccessTokenException;
import org.codelibs.fess.helper.RoleQueryHelper;
import org.codelibs.fess.helper.SearchHelper;
import org.codelibs.fess.helper.SuggestHelper;
import org.codelibs.fess.mylasta.direction.FessConfig;
import org.codelibs.fess.suggest.entity.SuggestItem;
import org.codelibs.fess.suggest.request.suggest.SuggestRequestBuilder;
import org.codelibs.fess.suggest.request.suggest.SuggestResponse;
import org.codelibs.fess.util.ComponentUtil;

import jakarta.annotation.PostConstruct;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Suggest API manager that handles search suggestions at the /suggest path prefix.
 * Uses Fess suggest functionality to provide search term suggestions based on user input.
 * Extends ClassicJsonApiManager to provide JSON-formatted suggestion responses.
 */
public class SuggestApiManager extends ClassicJsonApiManager {
    private static final Logger logger = LogManager.getLogger(SuggestApiManager.class);

    /**
     * Constructs a SuggestApiManager with "/suggest" path prefix.
     */
    public SuggestApiManager() {
        setPathPrefix("/suggest");
    }

    /**
     * Registers this API manager with the WebApiManagerFactory.
     * Called after construction to make this manager available for request processing.
     */
    @PostConstruct
    public void register() {
        if (logger.isInfoEnabled()) {
            logger.info("Load {}", this.getClass().getSimpleName());
        }
        ComponentUtil.getWebApiManagerFactory().add(this);
    }

    @Override
    public boolean matches(final HttpServletRequest request) {
        return isUnderPathPrefix(request.getServletPath());
    }

    @Override
    public void process(final HttpServletRequest request, final HttpServletResponse response, final FilterChain chain)
            throws IOException, ServletException {
        if (refuseAnonymous(request, response, true)) {
            return;
        }
        final FessConfig fessConfig = ComponentUtil.getFessConfig();
        if (!fessConfig.isAcceptedSearchReferer(request.getHeader("referer"))) {
            writeJsonResponse(99, StringUtil.EMPTY, "Referer is invalid.");
            return;
        }

        try {
            checkLimits(request);
        } catch (final InvalidRequestParameterException e) {
            writeJsonResponse(1, null, e.getMessage());
            return;
        }

        int status = 0;
        String errMsg = StringUtil.EMPTY;
        final StringBuilder buf = new StringBuilder(255); // TODO replace response stream
        final RoleQueryHelper roleQueryHelper = ComponentUtil.getRoleQueryHelper();
        final SearchHelper searchHelper = ComponentUtil.getSearchHelper();

        try {
            final RequestParameter parameter = RequestParameter.parse(request);
            final String[] langs = searchHelper.getLanguages(request, parameter);

            final SuggestHelper suggestHelper = ComponentUtil.getSuggestHelper();
            final SuggestRequestBuilder builder = suggestHelper.suggester().suggest();
            builder.setQuery(parameter.getQuery());
            stream(parameter.getSuggestFields()).of(stream -> stream.forEach(builder::addField));
            roleQueryHelper.build(SearchRequestType.SUGGEST).stream().forEach(builder::addRole);
            builder.setSize(parameter.getNum());
            // the suggester analyzes every term in every language
            stream(langs).of(
                    stream -> stream.limit(ComponentUtil.getFessConfig().getApiSuggestMaxLanguagesOrDefault()).forEach(builder::addLang));

            addTagFilters(builder, parameter.getTags(), ComponentUtil.getVirtualHostHelper().getVirtualHostKey());

            builder.addKind(SuggestItem.Kind.USER.toString());
            if (ComponentUtil.getFessConfig().isSuggestSearchLog()) {
                builder.addKind(SuggestItem.Kind.QUERY.toString());
            }
            if (ComponentUtil.getFessConfig().isSuggestDocuments()) {
                builder.addKind(SuggestItem.Kind.DOCUMENT.toString());
            }

            final SuggestResponse suggestResponse = builder.execute().getResponse();

            buf.append("\"result\":{");
            buf.append("\"took\":\"").append(suggestResponse.getTookMs()).append('\"');

            buf.append(",\"total\":\"").append(suggestResponse.getTotal()).append('\"');

            buf.append(",\"num\":\"").append(suggestResponse.getNum()).append('\"');

            if (!suggestResponse.getItems().isEmpty()) {
                buf.append(",\"hits\":[");

                boolean first = true;
                for (final SuggestItem item : suggestResponse.getItems()) {
                    if (!first) {
                        buf.append(',');
                    }
                    first = false;

                    buf.append("{\"text\":\"").append(StringEscapeUtils.escapeJson(item.getText())).append('\"');
                    buf.append(",\"tags\":[");
                    for (int i = 0; i < item.getTags().length; i++) {
                        if (i > 0) {
                            buf.append(',');
                        }
                        buf.append('\"').append(StringEscapeUtils.escapeJson(item.getTags()[i])).append('\"');
                    }
                    buf.append(']');
                    buf.append('}');
                }
                buf.append(']');
            }

            buf.append('}');
        } catch (final Exception e) {
            status = 1;
            errMsg = e.getMessage();
            if (errMsg == null) {
                errMsg = e.getClass().getName();
            }
            if (logger.isDebugEnabled()) {
                logger.debug("Failed to process a suggest request.", e);
            }
            if (e instanceof final InvalidAccessTokenException iate) {
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.setHeader("WWW-Authenticate", "Bearer error=\"" + iate.getType() + "\"");
            }
        }

        writeJsonResponse(status, buf.toString(), errMsg);
    }

    /**
     * Bounds the input of a request as the v2 API does.
     *
     * @param request the incoming request
     * @throws InvalidRequestParameterException if a parameter is over its limit
     */
    protected void checkLimits(final HttpServletRequest request) {
        final FessConfig fessConfig = ComponentUtil.getFessConfig();
        final int maxLength = fessConfig.getApiParamMaxLengthOrDefault();
        final int maxArraySize = fessConfig.getApiParamMaxArraySizeOrDefault();
        final String query = V2ParamValidator.checkMaxLength(request.getParameter("query"), maxLength, "query");
        final int maxTerms = fessConfig.getApiSuggestMaxTermsOrDefault();
        if (query != null && StringUtils.split(query, " \u3000").length > maxTerms) {
            throw new InvalidRequestParameterException("query exceeds the maximum number of values: " + maxTerms);
        }
        // fields and tags are comma separated lists
        for (final String name : new String[] { "fields", "tags" }) {
            final String value = request.getParameter(name);
            if (value != null) {
                V2ParamValidator.checkArray(value.split(","), maxArraySize, maxLength, name);
            }
        }
        V2ParamValidator.checkArray(request.getParameterValues("lang"), maxArraySize, maxLength, "lang");
    }

    /**
     * Restricts the suggest words to the requested labels and to the virtual host of the request.
     * A word needs any one of the labels. The virtual host narrows that further: given as one more label, a request
     * for a label would be offered the words of every host that has it.
     *
     * @param builder the request being built
     * @param labels the requested labels
     * @param virtualHostKey the key of the virtual host, or blank for none
     */
    protected void addTagFilters(final SuggestRequestBuilder builder, final String[] labels, final String virtualHostKey) {
        stream(labels).of(stream -> stream.forEach(builder::addTag));
        // a blank value is ignored
        builder.addRequiredTag(virtualHostKey);
    }

    /**
     * Request parameter wrapper for suggest API requests.
     * Extracts and validates parameters from HTTP requests for suggestion operations.
     */
    protected static class RequestParameter extends SearchRequestParams {
        private final String query;

        private final String[] fields;

        private final int num;

        private final HttpServletRequest request;

        private final String[] tags;

        /**
         * Constructs RequestParameter from HTTP request parameters.
         *
         * @param request the HTTP servlet request
         * @param query the search query for suggestions
         * @param tags the tags to filter suggestions
         * @param fields the fields to search for suggestions
         * @param num the maximum number of suggestions to return
         */
        protected RequestParameter(final HttpServletRequest request, final String query, final String[] tags, final String[] fields,
                final int num) {
            this.query = query;
            this.tags = tags;
            this.fields = fields;
            this.num = num;
            this.request = request;
        }

        /**
         * Parses HTTP request parameters into a RequestParameter object.
         *
         * @param request the HTTP servlet request
         * @return the parsed RequestParameter
         */
        protected static RequestParameter parse(final HttpServletRequest request) {
            final String query = request.getParameter("query");
            final String fieldsStr = request.getParameter("fields");
            final String[] fields;
            if (StringUtil.isNotBlank(fieldsStr)) {
                fields = fieldsStr.split(",");
            } else {
                fields = new String[0];
            }

            final String numStr = request.getParameter("num");
            final int num;
            if (StringUtil.isNotBlank(numStr) && StringUtils.isNumeric(numStr)) {
                num = Integer.parseInt(numStr);
            } else {
                num = 10;
            }

            final String tagsStr = request.getParameter("tags");
            final String[] tags;
            if (StringUtil.isNotBlank(tagsStr)) {
                tags = tagsStr.split(",");
            } else {
                tags = new String[0];
            }

            return new RequestParameter(request, query, tags, fields, num);
        }

        @Override
        public String getQuery() {
            return query;
        }

        /**
         * Gets the fields to search for suggestions.
         *
         * @return the suggest fields array
         */
        protected String[] getSuggestFields() {
            return fields;
        }

        /**
         * Gets the maximum number of suggestions to return.
         *
         * @return the maximum number of suggestions
         */
        protected int getNum() {
            return num;
        }

        @Override
        public Map<String, String[]> getFields() {
            return Collections.emptyMap();
        }

        @Override
        public Map<String, String[]> getConditions() {
            return Collections.emptyMap();
        }

        /**
         * Gets the tags used to filter suggestions.
         *
         * @return the tags array
         */
        public String[] getTags() {
            return tags;
        }

        @Override
        public String[] getLanguages() {
            return getParamValueArray(request, "lang");
        }

        @Override
        public GeoInfo getGeoInfo() {
            throw new UnsupportedOperationException();
        }

        @Override
        public FacetInfo getFacetInfo() {
            throw new UnsupportedOperationException();
        }

        @Override
        public String getSort() {
            throw new UnsupportedOperationException();
        }

        @Override
        public int getStartPosition() {
            throw new UnsupportedOperationException();
        }

        @Override
        public int getOffset() {
            throw new UnsupportedOperationException();
        }

        @Override
        public int getPageSize() {
            throw new UnsupportedOperationException();
        }

        @Override
        public String[] getExtraQueries() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Object getAttribute(final String name) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Locale getLocale() {
            throw new UnsupportedOperationException();
        }

        @Override
        public SearchRequestType getType() {
            return SearchRequestType.SUGGEST;
        }

        @Override
        public String getCollapseGroup() {
            throw new UnsupportedOperationException();
        }

        @Override
        public HighlightInfo getHighlightInfo() {
            return new HighlightInfo();
        }
    }

    @Override
    protected void writeHeaders(final HttpServletResponse response) {
        ComponentUtil.getFessConfig().getApiJsonResponseHeaderList().forEach(e -> response.setHeader(e.getFirst(), e.getSecond()));
    }
}
