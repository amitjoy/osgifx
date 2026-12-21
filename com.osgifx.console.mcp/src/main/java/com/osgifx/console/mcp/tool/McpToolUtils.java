/*******************************************************************************
 * Copyright 2021-2026 Amit Kumar Mondal
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.  You may obtain a copy
 * of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.  See the
 * License for the specific language governing permissions and limitations under
 * the License.
 ******************************************************************************/
package com.osgifx.console.mcp.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.osgifx.console.agent.Agent;
import com.osgifx.console.supervisor.Supervisor;
import com.osgifx.console.util.filter.FilterParser;
import com.osgifx.console.util.filter.FilterParser.And;
import com.osgifx.console.util.filter.FilterParser.Expression;
import com.osgifx.console.util.filter.FilterParser.SimpleExpression;

final class McpToolUtils {

    private static final String CONDITION_ID_PROP = "osgi.condition.id";

    private McpToolUtils() {
        throw new IllegalAccessError("Cannot be instantiated");
    }

    static Agent resolveAgent(final Supervisor supervisor) {
        return supervisor == null ? null : supervisor.getAgent();
    }

    /**
     * Normalizes values deserialized by Gson (where JSON numbers arrive as {@link Double})
     * so OSGi ConfigAdmin and service property dictionaries receive integer/long types
     * when numbers have no fractional component.
     */
    static Object normalizeJsonValue(final Object value) {
        if (value instanceof Double d) {
            if (!d.isNaN() && !d.isInfinite() && d == Math.rint(d)) {
                final long asLong = d.longValue();
                if (asLong >= Integer.MIN_VALUE && asLong <= Integer.MAX_VALUE) {
                    return Integer.valueOf((int) asLong);
                }
                return Long.valueOf(asLong);
            }
            return d;
        }
        if (value instanceof List<?> list) {
            final List<Object> normalized = new ArrayList<>(list.size());
            for (final Object item : list) {
                normalized.add(normalizeJsonValue(item));
            }
            return normalized;
        }
        return value;
    }

    static String normalizeConditionIdentifier(final String rawIdentifier) {
        if (rawIdentifier == null) {
            return null;
        }
        final String trimmed = rawIdentifier.strip();
        if (trimmed.isEmpty()) {
            return trimmed;
        }
        if (trimmed.startsWith("(")) {
            return trimmed;
        }
        return "(" + CONDITION_ID_PROP + "=" + trimmed + ")";
    }

    static Map<String, Object> buildMockConditionProperties(final String rawIdentifier,
                                                            final Map<String, Object> explicitProps) {
        final Map<String, Object> result  = new LinkedHashMap<>();
        final String              trimmed = rawIdentifier == null ? "" : rawIdentifier.strip();

        if (!trimmed.isEmpty()) {
            if (trimmed.startsWith("(")) {
                try {
                    final var expr = new FilterParser().parse(trimmed);
                    extractFilterEqualities(expr, result);
                } catch (final Exception _) {
                    // ignore non-standard filter syntax; explicitProps can still supply attributes
                }
            } else {
                result.put(CONDITION_ID_PROP, trimmed);
            }
        }

        if (explicitProps != null) {
            explicitProps.forEach((k, v) -> {
                if (k != null && !k.isBlank() && v != null) {
                    result.put(k.strip(), normalizeJsonValue(v));
                }
            });
        }
        return result;
    }

    private static void extractFilterEqualities(final Expression expr, final Map<String, Object> target) {
        if (expr instanceof SimpleExpression se) {
            if (se.getOp() == FilterParser.Op.EQUAL && se.getKey() != null && se.getValue() != null) {
                target.put(se.getKey(), se.getValue());
            }
        } else if (expr instanceof And andExpr) {
            for (final Expression child : andExpr.getExpressions()) {
                extractFilterEqualities(child, target);
            }
        }
    }
}
