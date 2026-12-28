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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Leaves the License Key, and the other values given, out of text. Each value
 * is replaced whole by {@link #HIDDEN}, in any letter case. Where the License
 * Key setting holds several keys, joined with ',' or '|', the whole setting
 * and each key in it are values. See the Human Confidence specification.
 * <p>
 * The License Key's places are found first, and a match of another value that
 * overlaps one is left out. The matches left are replaced on their own.
 * <p>
 * What is searched for is worked out once, the first time it is needed.
 */
final class HiddenText {

    /** What replaces a value. */
    static final String HIDDEN = "[hidden]";

    /** How the member ends that gives the reason a Property has no value. */
    private static final String REASON = "nullreason";

    /** What joins several keys in one License Key setting. */
    private static final Pattern KEY_SEPARATOR = Pattern.compile("[,|]");

    /** A number as JSON writes it, with any zeros before it. */
    private static final Pattern JSON_NUMBER = Pattern.compile(
        "-?+[0-9]++(\\.[0-9]++)?+([eE][+-]?+[0-9]++)?+");

    /** A number that is the same text once parsed. */
    private static final Pattern PLAIN_NUMBER =
        Pattern.compile("0|-?+[1-9][0-9]{0,17}+");

    /** What else JSON has outside its strings. */
    private static final List<String> JSON_WORDS =
        Arrays.asList("true", "false", "null");

    /** The License Keys, none of them blank. */
    private final Set<String> keys = new LinkedHashSet<String>();

    /** The other values to hide, none of them blank. */
    private final Set<String> others = new LinkedHashSet<String>();

    /** What to look for of each, or null until it is needed. */
    private volatile List<Sought> soughtKeys;
    private volatile List<Sought> soughtOthers;

    /**
     * @param licenseKey the License Key setting, or null
     */
    HiddenText(String licenseKey) {
        if (licenseKey != null) {
            add(licenseKey, keys);
            for (String key : KEY_SEPARATOR.split(licenseKey)) {
                add(key, keys);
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
        both.keys.addAll(keys);
        both.others.addAll(this.others);
        for (String other : others) {
            add(other, both.others);
        }
        return both.others.size() == this.others.size() ? this : both;
    }

    /**
     * What hides these values and the License Keys the other one hides.
     * @param other what hides the other License Keys
     * @return this where the other has no License Key of its own
     */
    HiddenText withKeysOf(HiddenText other) {
        if (keys.containsAll(other.keys)) {
            return this;
        }
        HiddenText both = new HiddenText(null);
        both.keys.addAll(keys);
        both.keys.addAll(other.keys);
        both.others.addAll(others);
        return both;
    }

    /**
     * What hides these values and, as values that aren't the License Key, all
     * that the other one hides.
     * @param other what hides the other values
     * @return this where the other has no value of its own
     */
    HiddenText withValuesOf(HiddenText other) {
        List<String> values = new ArrayList<String>(other.others);
        for (String key : other.keys) {
            if (keys.contains(key) == false) {
                values.add(key);
            }
        }
        return and(values);
    }

    /** Whether there is any value to hide that isn't a License Key. */
    boolean hidesOtherValues() {
        return others.isEmpty() == false;
    }

    private static void add(String value, Set<String> values) {
        if (value != null && value.trim().isEmpty() == false) {
            values.add(value.trim());
        }
    }

    /**
     * The text with each value replaced, however the text writes it. It is
     * searched as written, with its JSON escapes decoded and with those
     * left after that decoded, and each of these with its percent encoding
     * decoded once and twice too, with a plus sign read as a space where a
     * value has one. Each value is looked for in the text as it came, and
     * not in a {@link #HIDDEN} that is in it already. Matches of the License
     * Key that overlap or touch are replaced as one, and so are those of the
     * other values, but never one of each.
     * @param text the text, or null
     * @return the text without the values
     */
    String hide(String text) {
        return hide(text, true);
    }

    /** The text without the License Key, and the other values if asked. */
    private String hide(String text, boolean withOthers) {
        Found found = find(text, withOthers);
        if (found == null) {
            return text;
        }
        StringBuilder shown = new StringBuilder(text.length());
        int copied = 0;
        int key = found.keys.nextSetBit(0);
        int other = found.others.nextSetBit(0);
        while (key >= 0 || other >= 0) {
            boolean isKey = other < 0 || (key >= 0 && key < other);
            shown.append(text, copied, isKey ? key : other).append(HIDDEN);
            if (isKey) {
                copied = found.keys.nextClearBit(key);
                key = found.keys.nextSetBit(copied);
            } else {
                copied = found.others.nextClearBit(other);
                other = found.others.nextSetBit(copied);
            }
        }
        return shown.append(text, copied, text.length()).toString();
    }

    /**
     * The JSON with each value replaced in every string in it, member names
     * included, and a number that is a License Key written as a string, so it
     * is still JSON. A value that isn't a License Key is replaced only in the
     * reason a Property has no value, which is a string whose member's name
     * ends with 'nullreason'. Everything else is kept as it was written, and
     * JSON that holds no value is returned as it came. Text that isn't JSON
     * has the License Key replaced.
     * @param json the JSON, or null
     * @return the JSON without the values
     */
    String hideInJson(String json) {
        if (find(json, true) == null) {
            return json;
        }
        String shown = rewritten(json, this);
        return shown == null ? hide(json, false) : shown;
    }

    /**
     * The JSON with each number that a parser may round or write another way
     * as a string of the same characters, so that a message shows the number
     * as it was sent and a value in it is found.
     * @param json the JSON
     * @return the JSON, or the text as it came where it isn't JSON
     */
    static String withNumbersAsText(String json) {
        String shown = rewritten(json, null);
        return shown == null ? json : shown;
    }

    /**
     * The JSON written again, with the values hidden, or with the numbers as
     * text where there is nothing to hide with.
     * @return the JSON, or null for text that isn't JSON
     */
    private static String rewritten(String json, HiddenText hidden) {
        StringBuilder result = new StringBuilder(json.length());
        Set<String> names = new HashSet<String>();
        Map<String, Integer> numbers = new HashMap<String, Integer>();
        int copied = 0;
        int next = 0;
        // Whether what comes next is the value of a reason.
        boolean isReason = false;
        while (next < json.length()) {
            int start = next;
            char c = json.charAt(start);
            String shown = null;
            if (c == '"') {
                int end = closingQuote(json, start);
                if (end < 0) {
                    return null;
                }
                next = end + 1;
                if (hidden != null) {
                    String text = unescaped(json.substring(start + 1, end));
                    if (text == null) {
                        return null;
                    }
                    boolean isName = isName(json, end);
                    shown = hidden.hide(text, isReason && isName == false);
                    isReason = isName && lowerCase(text).endsWith(REASON);
                    if (shown.equals(text)) {
                        shown = null;
                    } else if (isName) {
                        // One object must not hold the same name twice.
                        String name = shown;
                        Integer last = numbers.get(name);
                        int number = last == null ? 1 : last;
                        while (names.add(shown) == false) {
                            shown = name + ++number;
                        }
                        numbers.put(name, number);
                    }
                }
            } else if (isBetweenValues(c)) {
                isReason &= c <= ' ' || c == ':';
                next++;
            } else {
                isReason = false;
                while (next < json.length() && json.charAt(next) != '"' &&
                    isBetweenValues(json.charAt(next)) == false) {
                    next++;
                }
                String word = json.substring(start, next);
                if (JSON_NUMBER.matcher(word).matches()) {
                    if (hidden == null) {
                        shown = PLAIN_NUMBER.matcher(word).matches() ?
                            null :
                            word;
                    } else if (hidden.isKey(word)) {
                        shown = HIDDEN;
                    }
                } else if (JSON_WORDS.contains(word) == false) {
                    return null;
                }
            }
            if (shown != null) {
                result.append(json, copied, start)
                    .append(JSONObject.quote(shown));
                copied = next;
            }
        }
        return copied == 0 ?
            json :
            result.append(json, copied, json.length()).toString();
    }

    /** Whether JSON has the character between its strings and numbers. */
    private static boolean isBetweenValues(char c) {
        return c <= ' ' || "{}[]:,".indexOf(c) >= 0;
    }

    /** Whether the text is a License Key and nothing more. */
    private boolean isKey(String text) {
        String lower = lowerCase(text);
        for (Sought key : soughtKeys()) {
            if (key.text.equals(lower)) {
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

    /**
     * The value of a JSON string, given what is between its quotes, or null
     * where that isn't JSON.
     */
    private static String unescaped(String text) {
        if (text.indexOf('\\') < 0) {
            return text;
        }
        try {
            return new JSONTokener(text + '"').nextString('"');
        } catch (JSONException e) {
            return null;
        }
    }

    /**
     * The headers of an answer with the License Key replaced in their names
     * and values, or the headers as they came where nothing is replaced.
     * @param headers the headers, or null. The status line has no name
     * @return the headers without the License Key
     */
    Map<String, List<String>> hide(Map<String, List<String>> headers) {
        if (headers == null) {
            return null;
        }
        boolean changed = false;
        Map<String, List<String>> result =
            new LinkedHashMap<String, List<String>>();
        for (Map.Entry<String, List<String>> header : headers.entrySet()) {
            String name = hide(header.getKey(), false);
            changed |= Objects.equals(name, header.getKey()) == false;
            List<String> shown = result.get(name);
            if (shown == null) {
                shown = new ArrayList<String>();
                result.put(name, shown);
            }
            if (header.getValue() != null) {
                for (String value : header.getValue()) {
                    shown.add(hide(value, false));
                }
                changed |= shown.equals(header.getValue()) == false;
            }
        }
        return changed ? result : headers;
    }

    private List<Sought> soughtKeys() {
        List<Sought> found = soughtKeys;
        if (found == null) {
            found = soughtFor(keys);
            soughtKeys = found;
        }
        return found;
    }

    private List<Sought> soughtOthers() {
        List<Sought> found = soughtOthers;
        if (found == null) {
            found = soughtFor(others);
            soughtOthers = found;
        }
        return found;
    }

    private static List<Sought> soughtFor(Set<String> values) {
        Set<String> lower = new LinkedHashSet<String>();
        for (String value : values) {
            lower.add(lowerCase(value));
        }
        List<Sought> result = new ArrayList<Sought>();
        for (String value : lower) {
            result.add(new Sought(value));
        }
        return result;
    }

    /** Which characters of a text to hide, the key's first. */
    private static final class Found {
        final BitSet keys = new BitSet();
        final BitSet others = new BitSet();
    }

    /**
     * Which characters of the text are part of a value, or null where none
     * is. No character is part of both the key and another value.
     * @param withOthers whether to look for the other values too
     */
    private Found find(String text, boolean withOthers) {
        if (text == null || (keys.isEmpty() && others.isEmpty())) {
            return null;
        }
        Found found = new Found();
        Reading written = new Reading(lowerCase(text));
        // The whole key is found, in every reading, before any other value.
        findIn(written, soughtKeys(), found.keys, null);
        // What replaced a value before is not searched again.
        BitSet apart = new BitSet();
        for (int start = text.indexOf(HIDDEN); start >= 0;
            start = text.indexOf(HIDDEN, start + HIDDEN.length())) {
            int end = start + HIDDEN.length();
            apart.set(start, end);
            if ((start == 0 || found.keys.get(start - 1) == false) &&
                found.keys.get(end) == false) {
                found.keys.clear(start, end);
            }
        }
        if (withOthers) {
            apart.or(found.keys);
            findIn(written, soughtOthers(), found.others, apart);
        }
        return found.keys.isEmpty() && found.others.isEmpty() ? null : found;
    }

    /**
     * Looks for the values in each reading of a text.
     * @param held  takes the characters that are part of a value
     * @param apart the characters no match may include, or null
     */
    private static void findIn(
        Reading written, List<Sought> values, BitSet held, BitSet apart) {
        if (values.isEmpty()) {
            return;
        }
        boolean spaced = false;
        for (Sought value : values) {
            spaced |= value.text.indexOf(' ') >= 0;
        }
        Reading reading = written;
        // JSON can be quoted in a JSON string, so escapes left by the first
        // decoding are decoded too.
        for (int decoded = 0; reading != null; decoded++) {
            addMatches(reading, values, held, apart);
            addPercentDecoded(reading, false, values, held, apart);
            // A form writes a space as a plus sign.
            if (spaced && reading.text.indexOf('+') >= 0) {
                addPercentDecoded(reading, true, values, held, apart);
            }
            Reading next = decoded < 2 ? reading.jsonDecoded() : reading;
            reading = next == reading ? null : next;
        }
    }

    /** Looks in a reading percent decoded once, and then twice. */
    private static void addPercentDecoded(
        Reading reading,
        boolean plusIsSpace,
        List<Sought> values,
        BitSet held,
        BitSet apart) {
        Reading decoded = reading;
        for (int i = 0; i < 2; i++) {
            Reading next = decoded.percentDecoded(plusIsSpace && i == 0);
            if (next == decoded) {
                // It has been searched already.
                return;
            }
            decoded = next;
            addMatches(decoded, values, held, apart);
        }
    }

    private static void addMatches(
        Reading reading, List<Sought> values, BitSet held, BitSet apart) {
        for (Sought value : values) {
            value.addMatches(reading, held, apart);
        }
    }

    /**
     * The text with A to Z alone in lower case, so each character keeps its
     * position.
     */
    private static String lowerCase(String text) {
        char[] result = text.toCharArray();
        for (int i = 0; i < result.length; i++) {
            result[i] = lowerCase(result[i]);
        }
        return new String(result);
    }

    private static char lowerCase(char c) {
        return c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c;
    }

    /**
     * Where the characters of a text with its escapes decoded are in the text
     * as written. It has an entry only where a character isn't in the place
     * after that of the one before.
     */
    private static final class Places {

        static final Places AS_WRITTEN = new Places();

        /** The first index each entry is for, and how far on the place is. */
        private int[] from = new int[0];
        private int[] moved = new int[0];
        private int count;

        /** Gives the place of an index, which is after the last one given. */
        void add(int index, int place) {
            int move = place - index;
            if (move != movedBefore(count)) {
                if (count == from.length) {
                    int length = Math.max(16, count * 2);
                    from = Arrays.copyOf(from, length);
                    moved = Arrays.copyOf(moved, length);
                }
                from[count] = index;
                moved[count++] = move;
            }
        }

        /** How far on the places are before the entry given. */
        private int movedBefore(int entry) {
            return entry == 0 ? 0 : moved[entry - 1];
        }
    }

    /** Reads places for indexes that never go back. */
    private static final class PlaceReader {

        private final Places places;
        private int next;

        PlaceReader(Places places) {
            this.places = places;
        }

        int place(int index) {
            while (next < places.count && places.from[next] <= index) {
                next++;
            }
            return index + places.movedBefore(next);
        }

        /**
         * Whether the index last read is between the two halves of a
         * character that one escape writes, which both have the place of that
         * escape.
         */
        boolean isInsideCharacter(int index) {
            return next > 0 && places.from[next - 1] == index &&
                places.moved[next - 1] == places.movedBefore(next - 1) - 1;
        }
    }

    /** A text in lower case, as written or with its escapes decoded. */
    private static final class Reading {

        private final String text;

        /** Where each character, and the end, is in the text as written. */
        private final Places places;

        Reading(String text) {
            this(text, Places.AS_WRITTEN);
        }

        private Reading(String text, Places places) {
            this.text = text;
            this.places = places;
        }

        /**
         * This reading with its JSON escapes decoded, or this one where it
         * has none.
         */
        Reading jsonDecoded() {
            if (text.indexOf('\\') < 0) {
                return this;
            }
            StringBuilder decoded = new StringBuilder(text.length());
            PlaceReader written = new PlaceReader(places);
            Places from = new Places();
            int next = 0;
            while (next < text.length()) {
                from.add(decoded.length(), written.place(next));
                char c = text.charAt(next++);
                if (c == '\\' && next < text.length()) {
                    int escaped = "\"\\/bfnrt".indexOf(text.charAt(next));
                    int unit = text.charAt(next) == 'u' ?
                        hexadecimal(next + 1, 4) :
                        -1;
                    if (escaped >= 0) {
                        c = "\"\\/\b\f\n\r\t".charAt(escaped);
                        next++;
                    } else if (unit >= 0) {
                        // Each half of a pair has an escape of its own.
                        c = lowerCase((char) unit);
                        next += 5;
                    }
                }
                decoded.append(c);
            }
            if (decoded.length() == text.length()) {
                return this;
            }
            from.add(decoded.length(), written.place(next));
            return new Reading(decoded.toString(), from);
        }

        /**
         * This reading with its percent encoded UTF-8 decoded, or this one
         * where there is nothing to decode.
         * @param plusIsSpace whether a plus sign stands for a space
         */
        Reading percentDecoded(boolean plusIsSpace) {
            boolean spaced = plusIsSpace && text.indexOf('+') >= 0;
            if (spaced == false && text.indexOf('%') < 0) {
                return this;
            }
            StringBuilder decoded = new StringBuilder(text.length());
            PlaceReader written = new PlaceReader(places);
            Places from = new Places();
            int next = 0;
            while (next < text.length()) {
                int place = written.place(next);
                from.add(decoded.length(), place);
                char c = text.charAt(next);
                int first = c == '%' ? hexadecimal(next + 1, 2) : -1;
                int length = first < 0 ? 0 : first < 0x80 ? 1 :
                    first < 0xC2 || first > 0xF4 ? 0 :
                    first < 0xE0 ? 2 : first < 0xF0 ? 3 : 4;
                int character = length < 2 ? first : first & 0x7F >> length;
                for (int i = 1; i < length; i++) {
                    int more = next + 3 * i < text.length() &&
                        text.charAt(next + 3 * i) == '%' ?
                        hexadecimal(next + 3 * i + 1, 2) :
                        -1;
                    if (more >> 6 != 2) {
                        length = 0;
                    }
                    character = character << 6 | more & 0x3F;
                }
                if (length == 0 || character > Character.MAX_CODE_POINT) {
                    decoded.append(plusIsSpace && c == '+' ? ' ' : c);
                    next++;
                } else {
                    if (character < 0x80) {
                        decoded.append(lowerCase((char) character));
                    } else {
                        decoded.appendCodePoint(character);
                        // The second half of a pair is at the same place.
                        from.add(decoded.length() - 1, place);
                    }
                    next += 3 * length;
                }
            }
            if (spaced == false && decoded.length() == text.length()) {
                return this;
            }
            from.add(decoded.length(), written.place(next));
            return new Reading(decoded.toString(), from);
        }

        /** The number that the digits given write, or -1 for none. */
        private int hexadecimal(int start, int digits) {
            if (start + digits > text.length()) {
                return -1;
            }
            int number = 0;
            for (int i = start; i < start + digits; i++) {
                char c = text.charAt(i);
                int digit = c < 0x80 ? Character.digit(c, 16) : -1;
                if (digit < 0) {
                    return -1;
                }
                number = number << 4 | digit;
            }
            return number;
        }
    }

    /** Text to look for, and the search for it. */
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
         * Marks the characters of each match, the ones that overlap each
         * other included. Where there are characters to stay apart from, a
         * match that has one of them is left out, and so is one that starts
         * or ends inside a character.
         */
        void addMatches(Reading reading, BitSet held, BitSet apart) {
            String searched = reading.text;
            if (text.length() > searched.length()) {
                return;
            }
            int matched = 0;
            int marked = 0;
            int nextApart = apart == null ? -1 : apart.nextSetBit(0);
            PlaceReader starts = new PlaceReader(reading.places);
            PlaceReader ends = new PlaceReader(reading.places);
            for (int i = 0; i < searched.length(); i++) {
                matched = next(matched, searched.charAt(i));
                if (matched == text.length()) {
                    int start = starts.place(i + 1 - matched);
                    int end = ends.place(i + 1);
                    // The first one at the start of the match or after it.
                    if (nextApart >= 0 && nextApart < start) {
                        nextApart = apart.nextSetBit(start);
                    }
                    if (apart == null ||
                        ((nextApart < 0 || nextApart >= end) &&
                            starts.isInsideCharacter(i + 1 - matched) ==
                                false &&
                            ends.isInsideCharacter(i + 1) == false)) {
                        held.set(Math.max(marked, start), end);
                        marked = end;
                    }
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
}
