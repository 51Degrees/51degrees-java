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
package fiftyone.pipeline.core.exceptions;

import fiftyone.pipeline.exceptions.AggregateException;
import org.junit.Test;

import java.util.Collection;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

/**
 * Code written for earlier versions may extend AggregateException, so the
 * class is not final.
 */
public class AggregateExceptionSubclassTests {

    /** An application's own exception, carrying its own text. */
    static class ApplicationException extends AggregateException {
        private static final long serialVersionUID = 1L;

        ApplicationException(Collection<Throwable> causes) {
            super("Application failure", causes);
        }
    }

    @Test
    public void subclass_KeepsMessageAndCauses() {
        Throwable cause = new IllegalStateException("cause");
        ApplicationException e = new ApplicationException(
            Collections.singletonList(cause));
        assertEquals("Application failure", e.getMessage());
        assertEquals(1, e.getSuppressed().length);
        assertSame(cause, e.getSuppressed()[0]);
    }
}
