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
import java.util.ArrayList;
import java.util.List;

import org.codelibs.fess.api.WebApiManagerFactory;
import org.codelibs.fess.util.ComponentUtil;
import org.codelibs.fess.webapp.classic_api.UnitWebappTestCase;
import org.dbflute.utflute.mocklet.MockletHttpServletRequestImpl;
import org.dbflute.utflute.mocklet.MockletHttpServletResponseImpl;
import org.dbflute.utflute.mocklet.MockletServletContextImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests which classic API requests are refused while {@code login.required} is on.
 */
public class ClassicApiLoginGateTest extends UnitWebappTestCase {

    private static final String[] TOKEN_TYPES = { "search", "label", "popularword", "scroll" };

    private static final String[] USER_TYPES = { "favorite", "favorites" };

    private boolean loginRequired;

    private boolean loggedIn;

    private boolean validToken;

    private final List<String> served = new ArrayList<>();

    private final List<String> messages = new ArrayList<>();

    @Override
    protected boolean isSuppressTestCaseTransaction() {
        return true;
    }

    @Override
    protected void setUp(final TestInfo testInfo) throws Exception {
        // Registered before super.setUp: the container's own API managers resolve
        // webApiManagerFactory in their @PostConstruct. The shared tearDown clears this.
        ComponentUtil.register(new WebApiManagerFactory(), "webApiManagerFactory");
        super.setUp(testInfo);
        loginRequired = true;
        loggedIn = false;
        validToken = false;
        served.clear();
        messages.clear();
    }

    @Test
    public void test_anonymousIsRefusedWhileLoginIsRequired() throws Exception {
        for (final String type : TOKEN_TYPES) {
            assertRefused(type);
        }
        for (final String type : USER_TYPES) {
            assertRefused(type);
        }
    }

    @Test
    public void test_anAccessTokenStandsInForTheLoginWhereItDecidesTheResult() throws Exception {
        validToken = true;
        for (final String type : TOKEN_TYPES) {
            assertServed(type);
        }
        for (final String type : USER_TYPES) {
            assertRefused(type);
        }
    }

    @Test
    public void test_aLoggedInUserIsServed() throws Exception {
        loggedIn = true;
        for (final String type : TOKEN_TYPES) {
            assertServed(type);
        }
        for (final String type : USER_TYPES) {
            assertServed(type);
        }
    }

    @Test
    public void test_anonymousIsServedWhileLoginIsNotRequired() throws Exception {
        loginRequired = false;
        for (final String type : TOKEN_TYPES) {
            assertServed(type);
        }
        for (final String type : USER_TYPES) {
            assertServed(type);
        }
    }

    @Test
    public void test_thePingIsServedAnonymously() throws Exception {
        assertServed("ping");
    }

    @Test
    public void test_suggestIsRefusedToAnonymous() throws Exception {
        final MockletHttpServletResponseImpl response = response("/suggest");
        createSuggestManager().process(request("/suggest"), response, null);
        assertEquals("status", HttpServletResponse.SC_UNAUTHORIZED, response.getStatus());
        assertEquals("messages", List.of("Login required."), messages);
    }

    private void assertRefused(final String type) throws IOException, ServletException {
        served.clear();
        messages.clear();
        final MockletHttpServletResponseImpl response = response("/json");
        createJsonManager().process(request("/json", type), response, null);
        assertEquals(type + " status", HttpServletResponse.SC_UNAUTHORIZED, response.getStatus());
        assertEquals(type + " messages", List.of("Login required."), messages);
        assertEquals(type + " served", List.of(), served);
    }

    private void assertServed(final String type) throws IOException, ServletException {
        served.clear();
        messages.clear();
        final MockletHttpServletResponseImpl response = response("/json");
        createJsonManager().process(request("/json", type), response, null);
        assertEquals(type + " served", List.of(type), served);
        assertEquals(type + " messages", List.of(), messages);
    }

    private MockletHttpServletRequestImpl request(final String path) {
        return new MockletHttpServletRequestImpl(new MockletServletContextImpl("/fess"), path);
    }

    private MockletHttpServletRequestImpl request(final String path, final String type) {
        final MockletHttpServletRequestImpl request = request(path);
        request.setParameter("type", type);
        return request;
    }

    private MockletHttpServletResponseImpl response(final String path) {
        return new MockletHttpServletResponseImpl(request(path));
    }

    private JsonApiManager createJsonManager() {
        return new JsonApiManager() {
            @Override
            protected boolean isLoginRequired() {
                return loginRequired;
            }

            @Override
            protected boolean isLoggedIn() {
                return loggedIn;
            }

            @Override
            protected boolean hasValidAccessToken(final HttpServletRequest request) {
                return validToken;
            }

            @Override
            protected void writeJsonResponse(final int status, final String body, final String errMsg) {
                messages.add(errMsg);
            }

            @Override
            protected void processSearchRequest(final HttpServletRequest request, final HttpServletResponse response,
                    final FilterChain chain) {
                served.add("search");
            }

            @Override
            protected void processLabelRequest(final HttpServletRequest request, final HttpServletResponse response,
                    final FilterChain chain) {
                served.add("label");
            }

            @Override
            protected void processPopularWordRequest(final HttpServletRequest request, final HttpServletResponse response,
                    final FilterChain chain) {
                served.add("popularword");
            }

            @Override
            protected void processScrollSearchRequest(final HttpServletRequest request, final HttpServletResponse response,
                    final FilterChain chain) {
                served.add("scroll");
            }

            @Override
            protected void processFavoriteRequest(final HttpServletRequest request, final HttpServletResponse response,
                    final FilterChain chain) {
                served.add("favorite");
            }

            @Override
            protected void processFavoritesRequest(final HttpServletRequest request, final HttpServletResponse response,
                    final FilterChain chain) {
                served.add("favorites");
            }

            @Override
            protected void processPingRequest(final HttpServletRequest request, final HttpServletResponse response,
                    final FilterChain chain) {
                served.add("ping");
            }
        };
    }

    private SuggestApiManager createSuggestManager() {
        return new SuggestApiManager() {
            @Override
            protected boolean isLoginRequired() {
                return loginRequired;
            }

            @Override
            protected boolean isLoggedIn() {
                return loggedIn;
            }

            @Override
            protected boolean hasValidAccessToken(final HttpServletRequest request) {
                return validToken;
            }

            @Override
            protected void writeJsonResponse(final int status, final String body, final String errMsg) {
                messages.add(errMsg);
            }
        };
    }
}
