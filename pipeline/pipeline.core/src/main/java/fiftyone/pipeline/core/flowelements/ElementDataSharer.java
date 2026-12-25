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

package fiftyone.pipeline.core.flowelements;

import java.util.List;

/**
 * Implemented by a {@link FlowElement} that writes into the Element Data of
 * other Flow Elements, such as an element that sets a Property in Device
 * Detection's results. A Pipeline refuses to build where an engine with a
 * results cache provides the Element Data under one of these keys, because
 * a cached instance is given to more than one request.
 * @see <a href="https://github.com/51Degrees/specifications/blob/7597e33/pipeline-specification/features/caching.md?plain=1#L132-L146">Caching</a>
 * @see <a href="https://github.com/51Degrees/specifications/blob/b44a483/pipeline-specification/features/thread-safety.md?plain=1#L143-L173">Thread safety</a>
 */
public interface ElementDataSharer {

    /**
     * The keys of the Element Data of other Flow Elements that this Flow
     * Element writes into, such as "device". They are read when the
     * Pipeline is built, and again each time an engine with a results cache
     * processes, so a change is seen.
     * @return the keys, never null
     */
    List<String> getSharedElementDataKeys();
}
