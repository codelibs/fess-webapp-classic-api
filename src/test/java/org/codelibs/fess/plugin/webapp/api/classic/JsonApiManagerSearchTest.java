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
import java.util.Set;
import java.util.function.Consumer;

import org.codelibs.fess.api.WebApiManagerFactory;
import org.codelibs.fess.entity.SearchRenderData;
import org.codelibs.fess.entity.SearchRequestParams;
import org.codelibs.fess.helper.RelatedContentHelper;
import org.codelibs.fess.helper.RelatedQueryHelper;
import org.codelibs.fess.helper.SearchHelper;
import org.codelibs.fess.mylasta.action.FessUserBean;
import org.codelibs.fess.mylasta.direction.FessConfig;
import org.codelibs.fess.query.QueryFieldConfig;
import org.codelibs.fess.util.ComponentUtil;
import org.codelibs.fess.webapp.classic_api.UnitWebappTestCase;
import org.dbflute.optional.OptionalThing;
import org.dbflute.utflute.mocklet.MockletHttpServletRequestImpl;
import org.dbflute.utflute.mocklet.MockletServletContextImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

/**
 * Tests what the classic JSON search response reports about a result that is not complete,
 * against a search helper that fills the render data directly.
 */
public class JsonApiManagerSearchTest extends UnitWebappTestCase {

    private static final int MAX_LENGTH = 10;

    private static final int MAX_ARRAY_SIZE = 2;

    @Override
    protected boolean isSuppressTestCaseTransaction() {
        return true;
    }

    @Override
    protected void setUp(final TestInfo testInfo) throws Exception {
        // Registered before super.setUp: the container's own jsonApiManager resolves
        // webApiManagerFactory in its @PostConstruct. The shared tearDown clears these.
        ComponentUtil.setFessConfig(new StubFessConfig());
        ComponentUtil.register(new WebApiManagerFactory(), "webApiManagerFactory");
        ComponentUtil.register(new RelatedQueryHelper() {
            @Override
            public String[] getRelatedQueries(final String query) {
                return new String[0];
            }
        }, "relatedQueryHelper");
        ComponentUtil.register(new RelatedContentHelper() {
            @Override
            public String[] getRelatedContents(final String query) {
                return new String[0];
            }
        }, "relatedContentHelper");
        super.setUp(testInfo);
    }

    @Test
    public void test_processSearchRequest_reportsAShardFailure() {
        final CapturingJsonApiManager manager = search(data -> {
            data.setPartialResults(true);
            data.setShardFailed(true);
        });
        assertEquals("status", 0, manager.status);
        assertTrue("a failed shard must not be reported as a timeout: " + manager.body,
                manager.body.contains("\"partial\":true,\"timed_out\":false,\"shard_failed\":true"));
    }

    @Test
    public void test_processSearchRequest_reportsATimeout() {
        final CapturingJsonApiManager manager = search(data -> {
            data.setPartialResults(true);
            data.setTimedOut(true);
        });
        assertEquals("status", 0, manager.status);
        assertTrue("a timeout must be reported as a timeout: " + manager.body,
                manager.body.contains("\"partial\":true,\"timed_out\":true,\"shard_failed\":false"));
    }

    @Test
    public void test_processSearchRequest_reportsNeitherCauseForACompleteResult() {
        final CapturingJsonApiManager manager = search(data -> {});
        assertEquals("status", 0, manager.status);
        assertTrue("a complete result names no cause: " + manager.body,
                manager.body.contains("\"partial\":false,\"timed_out\":false,\"shard_failed\":false"));
    }

    @Test
    public void test_processSearchRequest_refusesAKeywordOverTheLimit() {
        final CapturingJsonApiManager manager = search("a".repeat(MAX_LENGTH + 1), data -> {});
        assertEquals("status", 1, manager.status);
        assertEquals("q exceeds the maximum length of " + MAX_LENGTH, manager.body);
        assertFalse("the search must not run", manager.searched);
    }

    @Test
    public void test_processSearchRequest_servesAKeywordAtTheLimit() {
        final CapturingJsonApiManager manager = search("a".repeat(MAX_LENGTH), data -> {});
        assertEquals("status", 0, manager.status);
        assertTrue(manager.searched);
    }

    @Test
    public void test_processSearchRequest_refusesAnExtraQueryOverTheLimit() {
        // the query builder drops an ex_q over query.max.length, which would widen the result
        for (final String[] values : List.of(new String[] { "a".repeat(MAX_LENGTH + 1) },
                new String[] { "a", "b".repeat(MAX_LENGTH + 1) })) {
            final CapturingJsonApiManager manager = searchWith(request -> request.setParameter("ex_q", values));
            assertEquals("status", 1, manager.status);
            assertEquals("ex_q exceeds the maximum length of " + MAX_LENGTH, manager.body);
            assertFalse("the search must not run", manager.searched);
        }
    }

    @Test
    public void test_processSearchRequest_servesAnExtraQueryAtTheLimit() {
        final String filter = "a".repeat(MAX_LENGTH);
        final CapturingJsonApiManager manager = searchWith(request -> request.setParameter("ex_q", new String[] { filter }));
        assertEquals("status", 0, manager.status);
        assertTrue(manager.searched);
        assertEquals(List.of(filter), List.of(manager.params.getExtraQueries()));
    }

    @Test
    public void test_processSearchRequest_refusesMoreExtraQueriesThanTheLimit() {
        final CapturingJsonApiManager manager = searchWith(request -> request.setParameter("ex_q", values(MAX_ARRAY_SIZE + 1)));
        assertEquals("status", 1, manager.status);
        assertEquals("ex_q exceeds the maximum number of values: " + MAX_ARRAY_SIZE, manager.body);
        assertFalse("the search must not run", manager.searched);
    }

    @Test
    public void test_processSearchRequest_servesAsManyExtraQueriesAsTheLimit() {
        final CapturingJsonApiManager manager = searchWith(request -> request.setParameter("ex_q", values(MAX_ARRAY_SIZE)));
        assertEquals("status", 0, manager.status);
        assertTrue(manager.searched);
        assertEquals(MAX_ARRAY_SIZE, manager.params.getExtraQueries().length);
    }

    @Test
    public void test_processSearchRequest_refusesAConditionOverTheLimit() {
        // the query builder drops each of these, not shortens it, when it is over query.max.length; any other as.* is bounded too
        for (final String name : List.of("as.q", "as.epq", "as.oq", "as.nq", "as.filetype", "as.sitesearch", "as.timestamp", "as.other")) {
            final CapturingJsonApiManager manager = searchWith(request -> request.setParameter(name, "a".repeat(MAX_LENGTH + 1)));
            assertEquals(name, 1, manager.status);
            assertEquals(name + " exceeds the maximum length of " + MAX_LENGTH, manager.body);
            assertFalse("the search must not run: " + name, manager.searched);
        }
    }

    @Test
    public void test_processSearchRequest_refusesAConditionValueOverTheLimit_amongSeveral() {
        final CapturingJsonApiManager manager =
                searchWith(request -> request.setParameter("as.q", new String[] { "a", "b".repeat(MAX_LENGTH + 1) }));
        assertEquals("status", 1, manager.status);
        assertEquals("as.q exceeds the maximum length of " + MAX_LENGTH, manager.body);
        assertFalse("the search must not run", manager.searched);
    }

    @Test
    public void test_processSearchRequest_servesAConditionAtTheLimit() {
        final String condition = "a".repeat(MAX_LENGTH);
        final CapturingJsonApiManager manager = searchWith(request -> request.setParameter("as.q", condition));
        assertEquals("status", 0, manager.status);
        assertTrue(manager.searched);
        assertEquals(List.of(condition), List.of(manager.params.getConditions().get("q")));
    }

    @Test
    public void test_processSearchRequest_leavesAnOrdinaryRequestUntouched() {
        final CapturingJsonApiManager manager = searchWith(request -> {
            request.setParameter("ex_q", new String[] { "ext:pdf", "label:a" });
            request.setParameter("as.q", "word");
            request.setParameter("as.filetype", "pdf");
        });
        assertEquals("status", 0, manager.status);
        assertTrue(manager.searched);
        assertEquals(List.of("ext:pdf", "label:a"), List.of(manager.params.getExtraQueries()));
        assertEquals(List.of("word"), List.of(manager.params.getConditions().get("q")));
        assertEquals(List.of("pdf"), List.of(manager.params.getConditions().get("filetype")));
    }

    @Test
    public void test_processSearchRequest_omitsTheRawTagField_evenWhenItIsAnApiResponseField() {
        ComponentUtil.register(new QueryFieldConfig() {
            @Override
            public boolean isApiResponseField(final String field) {
                return Set.of("title", "tag").contains(field);
            }
        }, "queryFieldConfig");
        final CapturingJsonApiManager manager =
                search(data -> data.setDocumentItems(List.of(Map.of("title", "a", "tag", List.of("dGFnMQ:b3duZXI")))));
        assertEquals("status", 0, manager.status);
        assertTrue("an ordinary field is returned: " + manager.body, manager.body.contains("\"result\":[{\"title\":\"a\"}]"));
        assertFalse("the tag field decodes to a tag name and owner: " + manager.body, manager.body.contains("dGFnMQ"));
    }

    private CapturingJsonApiManager search(final Consumer<SearchRenderData> result) {
        return search("fess", result);
    }

    private CapturingJsonApiManager search(final String q, final Consumer<SearchRenderData> result) {
        return search(request -> request.setParameter("q", q), result);
    }

    private CapturingJsonApiManager searchWith(final Consumer<MockletHttpServletRequestImpl> parameters) {
        return search(request -> {
            request.setParameter("q", "fess");
            parameters.accept(request);
        }, data -> {});
    }

    private static String[] values(final int count) {
        return java.util.stream.IntStream.range(0, count).mapToObj(i -> "v" + i).toArray(String[]::new);
    }

    private CapturingJsonApiManager search(final Consumer<MockletHttpServletRequestImpl> parameters,
            final Consumer<SearchRenderData> result) {
        final CapturingJsonApiManager manager = new CapturingJsonApiManager();
        ComponentUtil.register(new SearchHelper() {
            @Override
            public void search(final SearchRequestParams params, final SearchRenderData data, final OptionalThing<FessUserBean> userBean) {
                manager.searched = true;
                manager.params = params;
                data.setDocumentItems(List.of());
                result.accept(data);
            }
        }, "searchHelper");
        final MockletHttpServletRequestImpl request = new MockletHttpServletRequestImpl(new MockletServletContextImpl("/fess"), "/json");
        parameters.accept(request);
        manager.processSearchRequest(request, null, null);
        return manager;
    }

    /**
     * Intercepts the seam every response in this path funnels through.
     */
    private static class CapturingJsonApiManager extends JsonApiManager {
        private int status = -1;

        private String body;

        private boolean searched;

        private SearchRequestParams params;

        @Override
        protected void writeJsonResponse(final int status, final String body, final String errMsg) {
            this.status = status;
            this.body = body != null ? body : errMsg;
        }
    }

    /**
     * Only the keys this path reads; {@code FessConfig.SimpleImpl} throws from any other getter
     * without a loaded property object.
     */
    private static class StubFessConfig extends FessConfig.SimpleImpl {
        private static final long serialVersionUID = 1L;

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

        @Override
        public Integer getPagingSearchPageStartAsInteger() {
            return 0;
        }

        @Override
        public Integer getPagingSearchPageSizeAsInteger() {
            return 20;
        }

        @Override
        public Integer getPagingSearchPageMaxSizeAsInteger() {
            return 100;
        }
    }
}
