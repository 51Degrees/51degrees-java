/* *********************************************************************
 * This Original Work is copyright of 51 Degrees Mobile Experts Limited.
 * Copyright 2026 51 Degrees Mobile Experts Limited, Davidson House,
 * Forbury Square, Reading, Berkshire, United Kingdom RG1 3EU.
 *
 * This Original Work is licensed under the European Union Public Licence
 * (EUPL) v.1.2 and is subject to its terms as set out below.
 *
 * If a copy of the EUPL was not distributed with this file, You can obtain
 * one at https://opensource.org/licenses/EUPL-1.2.
 *
 * The 'Compatible Licences' set out in the Appendix to the EUPL (as may be
 * amended by the European Commission) shall be deemed incompatible for
 * the purposes of the Work and the provisions of the compatibility
 * clause in Article 5 of the EUPL shall not apply.
 *
 * If using the Work as, or as part of, a network application, by
 * including the attribution notice(s) required under Article 5 of the EUPL
 * in the end user terms of the application under an appropriate heading,
 * such notice(s) shall fulfill the requirements of that article.
 * ********************************************************************* */

package fiftyone.pipeline.core.data;

import fiftyone.pipeline.core.Constants;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The rules that the Flow Elements which pass Evidence on share, being the
 * Cloud Request Engine, the Usage Sharing Element, and the JavaScript Builder
 * Element. A Flow Element that accepts one of the keys for its own use still
 * gets it. Keys are compared without regard to case.
 * @see <a href="https://github.com/51Degrees/specifications/blob/4f84037bbbeaa2253681e3f3c0b913b42c244755/pipeline-specification/features/advertize-accepted-evidence.md#passing-evidence-on">Specification</a>
 */
public final class PassedOnEvidence {

    /**
     * The eight query keys that none of the three passes on, whichever Flow
     * Element accepts them, in lower case.
     */
    public static final Set<String> NEVER_PASSED_ON =
        Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "query.signature",
            "query.signature-input",
            "query.signature-agent",
            "query.host",
            "query.protocol",
            "query.request-method",
            "query.request-path",
            "query.request-query")));

    private static final String[] CREDENTIALS = {
        "header.authorization",
        "header.proxy-authorization"
    };

    private static final String REFERER = "header.referer";

    private PassedOnEvidence() {
    }

    /**
     * Whether the key is one of {@link #NEVER_PASSED_ON}. The whole key is
     * compared, so header.host is not one of them.
     * @param key the Evidence key
     * @return true if the key is one of the eight
     */
    public static boolean isNeverPassedOn(String key) {
        return NEVER_PASSED_ON.contains(key.toLowerCase(Locale.ROOT));
    }

    /**
     * Whether the key is the Authorization or the Proxy-Authorization header,
     * as the whole key or after a '.'. The Cloud Request Engine and the Usage
     * Sharing Element leave both out.
     * @param key the Evidence key
     * @return true if the key is one of the two
     */
    public static boolean isCredentials(String key) {
        for (String header : CREDENTIALS) {
            if (isKeyOrEndsWith(key, header)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The value that the Cloud Request Engine and the Usage Sharing Element
     * pass on for a key. The Referer header is passed on up to its first '?',
     * because the rest is the query string of another page. Any other value is
     * given back as it is.
     * @param key the Evidence key
     * @param value the value, or null
     * @return the value to pass on
     */
    public static Object valueOf(String key, Object value) {
        if (value == null || isKeyOrEndsWith(key, REFERER) == false) {
            return value;
        }
        String address = value.toString();
        int query = address.indexOf('?');
        return query < 0 ? value : address.substring(0, query);
    }

    private static boolean isKeyOrEndsWith(String key, String name) {
        int start = key.length() - name.length();
        return start >= 0 &&
            key.regionMatches(true, start, name, 0, name.length()) &&
            (start == 0 || key.startsWith(
                Constants.EVIDENCE_SEPERATOR,
                start - Constants.EVIDENCE_SEPERATOR.length()));
    }
}
