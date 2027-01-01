/* *********************************************************************
 * This Original Work is copyright of 51 Degrees Mobile Experts Limited.
 * Copyright 2027 51 Degrees Mobile Experts Limited, Davidson House,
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

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class PassedOnEvidenceTests {

    private static final String PAGE = "https://example.com/a";

    /**
     * The eight query keys are matched whole and in any letter case, and the
     * same names under another prefix are not matched.
     */
    @Test
    public void eightQueryKeysAreNeverPassedOn() {
        for (String name : new String[] {
            "signature", "signature-input", "signature-agent", "host",
            "protocol", "request-method", "request-path", "request-query" }) {
            assertTrue(name, PassedOnEvidence.isNeverPassedOn("query." + name));
            assertFalse(
                name, PassedOnEvidence.isNeverPassedOn("header." + name));
            assertFalse(
                name, PassedOnEvidence.isNeverPassedOn("server." + name));
            assertFalse(name, PassedOnEvidence.isNeverPassedOn(name));
            assertFalse(
                name, PassedOnEvidence.isNeverPassedOn("query.x." + name));
            assertFalse(
                name, PassedOnEvidence.isNeverPassedOn("x.query." + name));
        }
        assertTrue(PassedOnEvidence.isNeverPassedOn("QUERY.Signature-INPUT"));
    }

    @Test
    public void credentialsAreTheTwoHeaders() {
        for (String key : new String[] {
            "header.authorization", "Header.AUTHORIZATION",
            "header.proxy-authorization", "server.header.authorization" }) {
            assertTrue(key, PassedOnEvidence.isCredentials(key));
        }
        for (String key : new String[] {
            "authorization", "header.x-authorization",
            "header.authorization-x", "myheader.authorization",
            "query.authorization", "" }) {
            assertFalse(key, PassedOnEvidence.isCredentials(key));
        }
    }

    @Test
    public void refererIsPassedOnUpToItsFirstQuestionMark() {
        for (String[] test : new String[][] {
            { "header.referer", PAGE + "?q=1", PAGE },
            { "HEADER.Referer", PAGE + "?q=1?r=2", PAGE },
            { "server.header.referer", PAGE + "?", PAGE },
            { "header.referer", PAGE, PAGE },
            { "header.referer", "?q=1", "" },
            { "header.referer", "", "" },
            { "header.x-referer", PAGE + "?q=1", PAGE + "?q=1" },
            { "myheader.referer", PAGE + "?q=1", PAGE + "?q=1" },
            { "query.referer", PAGE + "?q=1", PAGE + "?q=1" },
            { "header.user-agent", "a?b", "a?b" } }) {
            assertEquals(
                test[0] + " " + test[1],
                test[2],
                PassedOnEvidence.valueOf(test[0], test[1]));
        }
        assertNull(PassedOnEvidence.valueOf("header.referer", null));
        Object other = new Object();
        assertSame(other, PassedOnEvidence.valueOf("header.other", other));
    }
}
