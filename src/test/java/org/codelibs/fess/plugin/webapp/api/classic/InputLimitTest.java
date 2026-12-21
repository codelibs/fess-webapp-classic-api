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

import org.codelibs.fess.api.v2.handlers.InvalidRequestParameterException;
import org.codelibs.fess.mylasta.direction.FessConfig;
import org.codelibs.fess.util.ComponentUtil;
import org.codelibs.fess.webapp.classic_api.UnitWebappTestCase;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Tests for the input limits of the suggest and popular word requests.
 */
public class InputLimitTest extends UnitWebappTestCase {

    @Override
    protected boolean isSuppressTestCaseTransaction() {
        return true;
    }

    @Override
    protected void setUp(final TestInfo testInfo) throws Exception {
        ComponentUtil.setFessConfig(new FessConfig.SimpleImpl() {
            private static final long serialVersionUID = 1L;

            @Override
            public int getApiParamMaxLengthOrDefault() {
                return 10;
            }

            @Override
            public int getApiParamMaxArraySizeOrDefault() {
                return 2;
            }

            @Override
            public int getApiSuggestMaxTermsOrDefault() {
                return 3;
            }
        });
        ComponentUtil.register(new org.codelibs.fess.api.WebApiManagerFactory(), "webApiManagerFactory");
        super.setUp(testInfo);
    }

    private static HttpServletRequest request(final Map<String, String[]> params) {
        return (HttpServletRequest) java.lang.reflect.Proxy.newProxyInstance(InputLimitTest.class.getClassLoader(),
                new Class<?>[] { HttpServletRequest.class }, (proxy, method, args) -> {
                    final String[] values = args == null ? null : params.get(args[0]);
                    if ("getParameterValues".equals(method.getName())) {
                        return values;
                    }
                    return "getParameter".equals(method.getName()) && values != null ? values[0] : null;
                });
    }

    private static HttpServletRequest request(final String name, final String... values) {
        return request(Map.of(name, values));
    }

    @Test
    public void test_suggestLimits() {
        final SuggestApiManager manager = new SuggestApiManager();
        manager.checkLimits(request("query", "a b c"));
        // a leading space does not count as a term
        manager.checkLimits(request("query", " a b c"));
        for (final HttpServletRequest r : List.of(request("query", "a b c d"), request("query", "abcdefghijk"),
                request("lang", "en", "ja", "fr"), request("fields", "a,b,c"), request("tags", "abcdefghijk"))) {
            Assertions.assertThrows(InvalidRequestParameterException.class, () -> manager.checkLimits(r));
        }
    }

    @Test
    public void test_popularWordLimits() {
        final JsonApiManager manager = new JsonApiManager();
        manager.checkPopularWordLimits(request("seed", "abc"));
        for (final HttpServletRequest r : List.of(request("seed", "abcdefghijk"), request("labels", "a", "b", "c"),
                request("fields", "abcdefghijk"))) {
            Assertions.assertThrows(InvalidRequestParameterException.class, () -> manager.checkPopularWordLimits(r));
        }
    }
}
