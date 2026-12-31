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

package fiftyone.pipeline.agentsignature.flowelements;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Works out the site a host belongs to, which the places for fetches and held
 * key directories are shared out by.
 * <p>
 * The site is the end of the host name that one owner usually registers,
 * found from the shape of the name and not from a list of public suffixes.
 * Where that is wrong, sites that share an ending share their places too.
 * Every host written as an IP address is of one site.
 */
final class Site {

    /** The site of every host that is written as an IP address. */
    static final String ADDRESS = "address";

    /** What comes before a country's ending where names are registered. */
    private static final Set<String> SECOND = new HashSet<>(Arrays.asList(
        "ac", "co", "com", "edu", "go", "gob", "gouv", "gov", "ltd", "me",
        "mil", "ne", "net", "nom", "or", "org", "plc", "sch"));

    private Site() {
    }

    /**
     * @param host the host of a URL, or null
     * @return the site, being the last two labels of the name, or the last
     * three where it ends as 'co.uk' does
     */
    static String of(String host) {
        if (host == null || host.isEmpty()) {
            return "";
        }
        String name = host.toLowerCase(Locale.ROOT);
        if (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1);
        }
        int last = name.lastIndexOf('.');
        // A top level domain has no digit first, so this is an address.
        if (name.indexOf(':') >= 0 || (last + 1 < name.length() &&
            Character.isDigit(name.charAt(last + 1)))) {
            return ADDRESS;
        }
        int second = name.lastIndexOf('.', last - 1);
        if (last < 0 || second < 0) {
            return name;
        }
        if (name.length() - last - 1 == 2 &&
            SECOND.contains(name.substring(second + 1, last))) {
            second = name.lastIndexOf('.', second - 1);
        }
        return name.substring(second + 1);
    }
}
