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

import java.util.ArrayList;
import java.util.List;

import org.codelibs.fess.api.WebApiManagerFactory;
import org.codelibs.fess.entity.SearchRequestParams.SearchRequestType;
import org.codelibs.fess.helper.PopularWordHelper;
import org.codelibs.fess.helper.VirtualHostHelper;
import org.codelibs.fess.mylasta.direction.FessConfig;
import org.codelibs.fess.suggest.request.suggest.SuggestRequestBuilder;
import org.codelibs.fess.util.ComponentUtil;
import org.codelibs.fess.webapp.classic_api.UnitWebappTestCase;
import org.dbflute.utflute.mocklet.MockletHttpServletRequestImpl;
import org.dbflute.utflute.mocklet.MockletServletContextImpl;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

public class VirtualHostTagTest extends UnitWebappTestCase {

    private final List<Object[]> popularWordCalls = new ArrayList<>();

    @Override
    protected boolean isSuppressTestCaseTransaction() {
        return true;
    }

    @Override
    protected void setUp(final TestInfo testInfo) throws Exception {
        ComponentUtil.setFessConfig(new FessConfig.SimpleImpl() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isWebApiPopularWord() {
                return true;
            }

            @Override
            public int getApiParamMaxLengthOrDefault() {
                return 1000;
            }

            @Override
            public int getApiParamMaxArraySizeOrDefault() {
                return 100;
            }
        });
        ComponentUtil.register(new WebApiManagerFactory(), "webApiManagerFactory");
        ComponentUtil.register(new VirtualHostHelper() {
            @Override
            public String getVirtualHostKey() {
                return "vhost1";
            }
        }, "virtualHostHelper");
        ComponentUtil.register(new PopularWordHelper() {
            @Override
            public List<String> getWordList(final SearchRequestType searchRequestType, final String seed, final String[] tags,
                    final String[] roles, final String[] fields, final String[] excludes, final String requiredTag) {
                popularWordCalls.add(new Object[] { tags, requiredTag });
                return List.of();
            }
        }, "popularWordHelper");
        super.setUp(testInfo);
    }

    @Test
    public void test_popularWords_virtualHostIsRequiredBesideTheLabels() {
        final MockletHttpServletRequestImpl request = new MockletHttpServletRequestImpl(new MockletServletContextImpl("/fess"), "/json");
        request.addParameter("labels", "label1");
        final JsonApiManager manager = new JsonApiManager() {
            @Override
            protected void writeJsonResponse(final int status, final String body, final Throwable t) {
                // nothing is written
            }
        };

        manager.processPopularWordRequest(request, null, null);

        assertEquals(1, popularWordCalls.size());
        Assertions.assertArrayEquals(new String[] { "label1" }, (String[]) popularWordCalls.get(0)[0]);
        assertEquals("vhost1", popularWordCalls.get(0)[1]);
    }

    @Test
    public void test_suggest_virtualHostIsRequiredBesideTheLabels() {
        final List<String> filters = new ArrayList<>();
        final SuggestRequestBuilder builder = new SuggestRequestBuilder(null, null, null) {
            @Override
            public SuggestRequestBuilder addTag(final String tag) {
                filters.add("any:" + tag);
                return this;
            }

            @Override
            public SuggestRequestBuilder addRequiredTag(final String tag) {
                filters.add("required:" + tag);
                return this;
            }
        };

        new SuggestApiManager().addTagFilters(builder, new String[] { "label1" }, "vhost1");

        assertEquals(List.of("any:label1", "required:vhost1"), filters);
    }
}
