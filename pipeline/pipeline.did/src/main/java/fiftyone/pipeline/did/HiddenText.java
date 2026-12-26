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

package fiftyone.pipeline.did;

import org.json.JSONObject;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Leaves the License Key, and any other value the request sent that no
 * message may hold, out of text. Each value is replaced whole by
 * {@link #HIDDEN}, in any letter case. Where the License Key setting holds
 * several keys, joined with ',' or '|', the whole setting and each key in it
 * are values. See the Human Confidence specification, "What a package never
 * exposes".
 * <p>
 * What is searched for is worked out once, the first time it is needed. A
 * value can come from the browser and be of any length, so the search takes
 * time in proportion to the text, whatever the value.
 */
final class HiddenText {

    /** What replaces a value. */
    static final String HIDDEN = "[hidden]";

    /** What joins several keys in one License Key setting. */
    private static final Pattern KEY_SEPARATOR = Pattern.compile("[,|]");

    /** The characters System.Text.Json writes as they are by default. */
    private static final String JSON_PLAIN =
        " !#$%()*,-./:;=?@[]^_{|}~";

    /** The values to hide, none of them blank. */
    private final Set<String> values = new LinkedHashSet<String>();

    /**
     * Every form of every value, or null until they are
     * needed.
     */
    private volatile List<Sought> forms;

    /**
     * @param licenseKey the License Key setting, or null
     * @param others     the other values, such as a sealed result and its
     *                   transaction. Null and blank ones are skipped
     */
    HiddenText(String licenseKey, String... others) {
        if (licenseKey != null) {
            add(licenseKey);
            for (String key : KEY_SEPARATOR.split(licenseKey)) {
                add(key);
            }
        }
        for (String other : others) {
            add(other);
        }
    }

    private void add(String value) {
        if (value != null && value.trim().isEmpty() == false) {
            values.add(value.trim());
        }
    }

    /**
     * The text with each value replaced, as written, URL encoded as a form
     * encodes it, percent encoded with a space as {@code %20}, and JSON
     * escaped as org.json, Newtonsoft and System.Text.Json write it. Each
     * is looked for in the text as it came, and matches that overlap or
     * touch are replaced as one, so hiding one value can't leave part of
     * another.
     * @param text the text, or null
     * @return the text without the values
     */
    String hide(String text) {
        if (text == null || values.isEmpty()) {
            return text;
        }
        List<Sought> found = forms;
        if (found == null) {
            Set<String> all = new LinkedHashSet<String>();
            for (String value : values) {
                all.addAll(formsOf(value));
            }
            found = soughtFor(all);
            forms = found;
        }
        String lower = lowerCase(text);
        List<int[]> matches = new ArrayList<int[]>();
        for (Sought form : found) {
            form.addMatches(lower, matches);
        }
        if (matches.isEmpty()) {
            return text;
        }
        matches.sort((a, b) -> Integer.compare(a[0], b[0]));
        StringBuilder shown = new StringBuilder(text.length());
        int copied = -1;
        for (int[] match : matches) {
            if (match[0] > copied) {
                shown.append(text, Math.max(copied, 0), match[0])
                    .append(HIDDEN);
            }
            copied = Math.max(copied, match[1]);
        }
        return shown.append(text, copied, text.length()).toString();
    }

    private static List<Sought> soughtFor(Set<String> texts) {
        Set<String> lower = new LinkedHashSet<String>();
        for (String text : texts) {
            lower.add(lowerCase(text));
        }
        List<Sought> result = new ArrayList<Sought>();
        for (String text : lower) {
            result.add(new Sought(text));
        }
        return result;
    }

    /**
     * The text with A to Z alone in lower case, so each character keeps its
     * position.
     */
    private static String lowerCase(String text) {
        char[] result = text.toCharArray();
        for (int i = 0; i < result.length; i++) {
            if (result[i] >= 'A' && result[i] <= 'Z') {
                result[i] += 'a' - 'A';
            }
        }
        return new String(result);
    }

    /**
     * Text to look for. String.indexOf goes back over the text after a part
     * match, so a long value of one repeated letter would hold it up. This
     * never goes back, being the Knuth-Morris-Pratt search.
     */
    private static final class Sought {

        private final String text;

        /**
         * For each length of part match, less one, the length of the longest
         * shorter part match that ends at the same place.
         */
        private final int[] shorter;

        Sought(String text) {
            this.text = text;
            this.shorter = new int[text.length()];
            int matched = 0;
            for (int i = 1; i < text.length(); i++) {
                matched = next(matched, text.charAt(i));
                shorter[i] = matched;
            }
        }

        /**
         * Adds where each match starts and ends, the ones that overlap
         * included.
         */
        void addMatches(String searched, List<int[]> matches) {
            if (text.length() > searched.length()) {
                return;
            }
            int matched = 0;
            for (int i = 0; i < searched.length(); i++) {
                matched = next(matched, searched.charAt(i));
                if (matched == text.length()) {
                    matches.add(new int[] { i + 1 - matched, i + 1 });
                    matched = shorter[matched - 1];
                }
            }
        }

        /** The length matched once the next character is read. */
        private int next(int matched, char c) {
            int length = matched;
            while (length > 0 && text.charAt(length) != c) {
                length = shorter[length - 1];
            }
            return text.charAt(length) == c ? length + 1 : length;
        }
    }

    /**
     * The forms of one value that {@link #hide} replaces. Hexadecimal digits
     * are found in either case, as letters are.
     */
    private static List<String> formsOf(String value) {
        List<String> forms = new ArrayList<String>();
        forms.add(value);
        String encoded = urlEncoded(value);
        forms.add(encoded);
        forms.add(encoded.replace("+", "%20"));
        String quoted = JSONObject.quote(value);
        String json = quoted.substring(1, quoted.length() - 1);
        forms.add(json);
        forms.add(json.replace("/", "\\/"));
        forms.add(jsonEscaped(value));
        return forms;
    }

    private static String urlEncoded(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            // Every Java platform supports UTF-8.
            throw new IllegalStateException(e);
        }
    }

    /**
     * The text as System.Text.Json writes it by default. Each character
     * other than an ASCII letter, a digit or one of {@link #JSON_PLAIN} is
     * written as a backslash, the letter u and four hexadecimal digits.
     */
    private static String jsonEscaped(String value) {
        StringBuilder result = new StringBuilder(value.length() * 6);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean plain = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9')
                || JSON_PLAIN.indexOf(c) >= 0;
            if (plain) {
                result.append(c);
            } else {
                result.append("\\u").append(
                    Integer.toHexString(0x10000 | c).substring(1));
            }
        }
        return result.toString();
    }
}
