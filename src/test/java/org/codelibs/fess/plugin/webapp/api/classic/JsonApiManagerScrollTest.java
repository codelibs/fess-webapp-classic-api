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

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.codelibs.fess.api.WebApiManagerFactory;
import org.codelibs.fess.entity.SearchRequestParams;
import org.codelibs.fess.helper.SearchHelper;
import org.codelibs.fess.mylasta.action.FessUserBean;
import org.codelibs.fess.mylasta.direction.FessConfig;
import org.codelibs.fess.util.BooleanFunction;
import org.codelibs.fess.util.ComponentUtil;
import org.codelibs.fess.webapp.classic_api.UnitWebappTestCase;
import org.dbflute.optional.OptionalThing;
import org.dbflute.utflute.mocklet.MockletHttpServletRequestImpl;
import org.dbflute.utflute.mocklet.MockletHttpServletResponseImpl;
import org.dbflute.utflute.mocklet.MockletServletContextImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

/**
 * Tests the keyword limit of the classic scroll search, against a search helper that records the call.
 */
public class JsonApiManagerScrollTest extends UnitWebappTestCase {

    private static final int MAX_LENGTH = 10;

    private static final int MAX_ARRAY_SIZE = 2;

    @Override
    protected boolean isSuppressTestCaseTransaction() {
        return true;
    }

    @Override
    protected void setUp(final TestInfo testInfo) throws Exception {
        ComponentUtil.setFessConfig(new FessConfig.SimpleImpl() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isAcceptedSearchReferer(final String referer) {
                return true;
            }

            @Override
            public boolean isApiSearchScroll() {
                return true;
            }

            @Override
            public int getApiParamMaxLengthOrDefault() {
                return MAX_LENGTH;
            }

            @Override
            public int getApiParamMaxArraySizeOrDefault() {
                return MAX_ARRAY_SIZE;
            }

            @Override
            public String getIndexFieldTag() {
                return "tag";
            }
        });
        ComponentUtil.register(new WebApiManagerFactory(), "webApiManagerFactory");
        super.setUp(testInfo);
    }

    @Test
    public void test_processScrollSearchRequest_refusesAKeywordOverTheLimit() {
        final CapturingJsonApiManager manager = scroll("a".repeat(MAX_LENGTH + 1));
        assertEquals("status", 1, manager.status);
        assertEquals("q exceeds the maximum length of " + MAX_LENGTH, manager.message);
        assertFalse("the search must not run", manager.scrolled);
    }

    @Test
    public void test_processScrollSearchRequest_scrollsAKeywordAtTheLimit() {
        final CapturingJsonApiManager manager = scroll("a".repeat(MAX_LENGTH));
        assertTrue(manager.scrolled);
        assertEquals("status", -1, manager.status);
    }

    @Test
    public void test_processScrollSearchRequest_refusesAnExtraQueryOverTheLimit() {
        final CapturingJsonApiManager manager =
                scroll(request -> request.setParameter("ex_q", new String[] { "a", "b".repeat(MAX_LENGTH + 1) }));
        assertEquals("status", 1, manager.status);
        assertEquals("ex_q exceeds the maximum length of " + MAX_LENGTH, manager.message);
        assertFalse("the search must not run", manager.scrolled);
    }

    @Test
    public void test_processScrollSearchRequest_refusesMoreExtraQueriesThanTheLimit() {
        final CapturingJsonApiManager manager = scroll(request -> request.setParameter("ex_q", new String[] { "a", "b", "c" }));
        assertEquals("status", 1, manager.status);
        assertEquals("ex_q exceeds the maximum number of values: " + MAX_ARRAY_SIZE, manager.message);
        assertFalse("the search must not run", manager.scrolled);
    }

    @Test
    public void test_processScrollSearchRequest_scrollsExtraQueriesAtBothLimits() {
        final CapturingJsonApiManager manager =
                scroll(request -> request.setParameter("ex_q", new String[] { "a".repeat(MAX_LENGTH), "b".repeat(MAX_LENGTH) }));
        assertTrue(manager.scrolled);
        assertEquals("status", -1, manager.status);
    }

    @Test
    public void test_processScrollSearchRequest_refusesAConditionOverTheLimit() {
        final CapturingJsonApiManager manager = scroll(request -> request.setParameter("as.q", "a".repeat(MAX_LENGTH + 1)));
        assertEquals("status", 1, manager.status);
        assertEquals("as.q exceeds the maximum length of " + MAX_LENGTH, manager.message);
        assertFalse("the search must not run", manager.scrolled);
    }

    @Test
    public void test_processScrollSearchRequest_scrollsAConditionAtTheLimit() {
        final CapturingJsonApiManager manager = scroll(request -> request.setParameter("as.q", "a".repeat(MAX_LENGTH)));
        assertTrue(manager.scrolled);
        assertEquals("status", -1, manager.status);
    }

    @Test
    public void test_processScrollSearchRequest_omitsTheRawTagField() {
        final CapturingJsonApiManager manager = scroll("fess", Map.of("title", "a", "tag", List.of("dGFnMQ:b3duZXI")));
        assertEquals("{\"title\":\"a\"}\n", manager.output);
    }

    private CapturingJsonApiManager scroll(final String q) {
        return scroll(q, null);
    }

    private CapturingJsonApiManager scroll(final Consumer<MockletHttpServletRequestImpl> parameters) {
        return scroll(request -> {
            request.setParameter("q", "fess");
            parameters.accept(request);
        }, null);
    }

    private CapturingJsonApiManager scroll(final String q, final Map<String, Object> doc) {
        return scroll(request -> request.setParameter("q", q), doc);
    }

    private CapturingJsonApiManager scroll(final Consumer<MockletHttpServletRequestImpl> parameters, final Map<String, Object> doc) {
        final CapturingJsonApiManager manager = new CapturingJsonApiManager();
        ComponentUtil.register(new SearchHelper() {
            @Override
            public long scrollSearch(final SearchRequestParams params, final BooleanFunction<Map<String, Object>> cursor,
                    final OptionalThing<FessUserBean> userBean) {
                manager.scrolled = true;
                if (doc != null) {
                    cursor.apply(doc);
                }
                return 0;
            }
        }, "searchHelper");
        final MockletServletContextImpl servletContext = new MockletServletContextImpl("/fess");
        final MockletHttpServletRequestImpl request = new MockletHttpServletRequestImpl(servletContext, "/json/documents/all");
        parameters.accept(request);
        final MockletHttpServletResponseImpl response = new MockletHttpServletResponseImpl(request);
        manager.processScrollSearchRequest(request, response, null);
        manager.output = response.getResponseString();
        return manager;
    }

    /**
     * Intercepts the seam every response in this path funnels through.
     */
    private static class CapturingJsonApiManager extends JsonApiManager {
        private int status = -1;

        private String message;

        private boolean scrolled;

        private String output;

        @Override
        protected void writeJsonResponse(final int status, final String body, final String errMsg) {
            this.status = status;
            message = errMsg;
        }
    }
}
