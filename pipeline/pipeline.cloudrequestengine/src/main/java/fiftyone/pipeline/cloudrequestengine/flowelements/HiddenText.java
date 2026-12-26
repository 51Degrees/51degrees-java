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

package fiftyone.pipeline.cloudrequestengine.flowelements;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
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

    /** A run of the characters no JSON serializer escapes. */
    private static final Pattern PLAIN_RUN = Pattern.compile("[A-Za-z0-9]+");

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

    /** The longest plain run of each value, or null as above. */
    private volatile List<Sought> plainRuns;

    /**
     * @param licenseKey the License Key setting, or null
     */
    HiddenText(String licenseKey) {
        if (licenseKey != null) {
            add(licenseKey);
            for (String key : KEY_SEPARATOR.split(licenseKey)) {
                add(key);
            }
        }
    }

    /**
     * What hides these values and the ones given.
     * @param others the other values. Null and blank ones are skipped
     * @return this where there is no other value to hide
     */
    HiddenText and(Collection<String> others) {
        HiddenText both = new HiddenText(null);
        both.values.addAll(values);
        for (String other : others) {
            both.add(other);
        }
        return both.values.size() == values.size() ? this : both;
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

    /**
     * The JSON with each value replaced in every string in it, member names
     * included, so it is still JSON. Everything else, such as a number, is
     * kept as it was written, and JSON that holds no value is returned as it
     * came.
     * @param json the JSON, or null
     * @return the JSON without the values
     */
    String hideInJson(String json) {
        // Serializers escape symbols and not letters or digits, so a value
        // is first looked for by its longest run of those.
        if (json == null || values.isEmpty() ||
            mayHoldValue(json) == false) {
            return json;
        }
        StringBuilder result = new StringBuilder(json.length());
        Set<String> names = new HashSet<String>();
        int copied = 0;
        int start = json.indexOf('"');
        while (start >= 0) {
            int end = closingQuote(json, start);
            if (end < 0) {
                break;
            }
            String text = unescaped(json.substring(start + 1, end));
            String shown = hide(text);
            if (shown.equals(text) == false) {
                if (isName(json, end)) {
                    // One object must not hold the same name twice.
                    String name = shown;
                    for (int i = 2; names.add(shown) == false; i++) {
                        shown = name + i;
                    }
                }
                result.append(json, copied, start)
                    .append(JSONObject.quote(shown));
                copied = end + 1;
            }
            start = json.indexOf('"', end + 1);
        }
        return copied == 0 ?
            json :
            result.append(json, copied, json.length()).toString();
    }

    /** Whether the JSON holds the longest plain run of any value. */
    private boolean mayHoldValue(String json) {
        List<Sought> found = plainRuns;
        if (found == null) {
            Set<String> runs = new LinkedHashSet<String>();
            for (String value : values) {
                String longest = "";
                Matcher run = PLAIN_RUN.matcher(value);
                while (run.find()) {
                    if (run.group().length() > longest.length()) {
                        longest = run.group();
                    }
                }
                runs.add(longest);
            }
            found = soughtFor(runs);
            plainRuns = found;
        }
        String lower = lowerCase(json);
        for (Sought run : found) {
            // A value with no such run is looked for in every string.
            if (run.length() == 0 || run.endIn(lower, 0) >= 0) {
                return true;
            }
        }
        return false;
    }

    /** The end of the string that starts at a quote, or -1 for none. */
    private static int closingQuote(String json, int start) {
        for (int i = start + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '"') {
                return i;
            }
            if (c == '\\') {
                i++;
            }
        }
        return -1;
    }

    /** Whether the string that ends at the quote given is a member name. */
    private static boolean isName(String json, int end) {
        int next = end + 1;
        while (next < json.length() &&
            Character.isWhitespace(json.charAt(next))) {
            next++;
        }
        return next < json.length() && json.charAt(next) == ':';
    }

    /** The value of a JSON string, given what is between its quotes. */
    private static String unescaped(String text) {
        if (text.indexOf('\\') < 0) {
            return text;
        }
        try {
            return new JSONTokener(text + '"').nextString('"');
        } catch (JSONException e) {
            // Not JSON, so it is looked through as it is written.
            return text;
        }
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

        int length() {
            return text.length();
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

        /** Where the first match from the position given ends, or -1. */
        int endIn(String searched, int from) {
            int matched = 0;
            for (int i = from; i < searched.length(); i++) {
                matched = next(matched, searched.charAt(i));
                if (matched == text.length()) {
                    return i + 1;
                }
            }
            return -1;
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
