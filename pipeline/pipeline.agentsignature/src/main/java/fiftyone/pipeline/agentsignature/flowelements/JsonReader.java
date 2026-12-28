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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads a key directory or an agent card into plain maps and lists.
 * <p>
 * The reader is strict, as the JSON readers of the other 51Degrees
 * implementations of this element are: it accepts only what RFC 8259
 * allows, with no comments, no trailing commas, no single quotes and no
 * unquoted names, and it refuses a document nested more than 64 deep. A
 * name given twice in one object takes the last value. org.json, which the
 * Pipeline already carries, is not used here because it accepts text that
 * is not JSON and refuses a name given twice, so the same directory would
 * read differently here than in the other languages.
 * <p>
 * Objects are read as {@link Map} instances and arrays as {@link List}
 * instances, holding {@link String}, {@link Long} for a whole number with
 * no fraction or exponent that fits in a long, {@link Double} for any other
 * number, {@link Boolean} and null.
 */
final class JsonReader {

    /**
     * The deepest nesting of objects and arrays read, after which the
     * document is refused. The documents read are small, and their content
     * is chosen by whoever sent the request, so the depth is bounded.
     */
    static final int MAXIMUM_DEPTH = 64;

    private JsonReader() {
    }

    /**
     * Thrown inside the reader when the text is not JSON. It never leaves
     * this class.
     */
    private static final class NotJson extends Exception {
        private static final long serialVersionUID = 1L;

        NotJson() {
            super(null, null, false, false);
        }
    }

    /**
     * Read a JSON document.
     * @param json the document text
     * @param value a one element array that receives the document read
     * @return true if the document could be read
     */
    static boolean tryParse(String json, Object[] value) {
        value[0] = null;
        if (json == null || json.isEmpty()) {
            return false;
        }
        try {
            Parser parser = new Parser(json);
            parser.skipWhitespace();
            Object result = parser.readValue(0);
            parser.skipWhitespace();
            if (parser.position != json.length()) {
                return false;
            }
            value[0] = result;
            return true;
        } catch (NotJson e) {
            return false;
        }
    }

    /**
     * Read a JSON document that is expected to be an object.
     * @param json the document text
     * @return the object, or null when the document could not be read or is
     * not an object
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> tryParseObject(String json) {
        Object[] value = new Object[1];
        if (tryParse(json, value) && value[0] instanceof Map) {
            return (Map<String, Object>) value[0];
        }
        return null;
    }

    /**
     * Read a text field.
     * @param source the object to read from
     * @param name the field name
     * @return the text, or null when the field is absent or is not text
     */
    static String getString(Map<String, Object> source, String name) {
        if (source != null) {
            Object value = source.get(name);
            if (value instanceof String) {
                return (String) value;
            }
        }
        return null;
    }

    /**
     * Read a whole number field. A fractional number is cut to its whole
     * part, and text holding a whole number in decimal digits, with an
     * optional sign and surrounding white space, is read as that number.
     * @param source the object to read from
     * @param name the field name
     * @return the number, or null when the field is absent or is not a
     * number
     */
    static Long getLong(Map<String, Object> source, String name) {
        if (source == null) {
            return null;
        }
        Object value = source.get(name);
        if (value instanceof Long) {
            return (Long) value;
        }
        if (value instanceof Double) {
            return (long) ((Double) value).doubleValue();
        }
        if (value instanceof String) {
            return parseLong((String) value);
        }
        return null;
    }

    /**
     * Read an object field.
     * @param source the object to read from
     * @param name the field name
     * @return the object, or null when the field is absent or is not an
     * object
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> getObject(
        Map<String, Object> source,
        String name) {
        if (source != null) {
            Object value = source.get(name);
            if (value instanceof Map) {
                return (Map<String, Object>) value;
            }
        }
        return null;
    }

    /**
     * Read an array field.
     * @param source the object to read from
     * @param name the field name
     * @return the array, or null when the field is absent or is not an
     * array
     */
    @SuppressWarnings("unchecked")
    static List<Object> getArray(Map<String, Object> source, String name) {
        if (source != null) {
            Object value = source.get(name);
            if (value instanceof List) {
                return (List<Object>) value;
            }
        }
        return null;
    }

    /**
     * Read a whole number written as text. Only the ASCII digits are read,
     * with an optional leading sign and white space either side, so that a
     * digit from another script is not read as a number.
     */
    private static Long parseLong(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && isNumberSpace(text.charAt(start))) {
            start++;
        }
        while (end > start && isNumberSpace(text.charAt(end - 1))) {
            end--;
        }
        if (start == end) {
            return null;
        }
        int digits = start;
        char first = text.charAt(start);
        if (first == '+' || first == '-') {
            digits++;
        }
        if (digits == end) {
            return null;
        }
        for (int i = digits; i < end; i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return null;
            }
        }
        String number = first == '+'
            ? text.substring(start + 1, end)
            : text.substring(start, end);
        try {
            return Long.parseLong(number);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isNumberSpace(char c) {
        return c == ' ' || (c >= '\t' && c <= '\r');
    }

    /**
     * A single pass over the text, following the grammar of RFC 8259.
     */
    private static final class Parser {

        private final String text;
        private int position = 0;

        Parser(String text) {
            this.text = text;
        }

        void skipWhitespace() {
            while (position < text.length()) {
                char c = text.charAt(position);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    position++;
                } else {
                    break;
                }
            }
        }

        Object readValue(int depth) throws NotJson {
            if (position >= text.length()) {
                throw new NotJson();
            }
            char c = text.charAt(position);
            switch (c) {
                case '{':
                    return readObject(depth + 1);
                case '[':
                    return readArray(depth + 1);
                case '"':
                    return readString();
                case 't':
                    readLiteral("true");
                    return Boolean.TRUE;
                case 'f':
                    readLiteral("false");
                    return Boolean.FALSE;
                case 'n':
                    readLiteral("null");
                    return null;
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        return readNumber();
                    }
                    throw new NotJson();
            }
        }

        private Map<String, Object> readObject(int depth) throws NotJson {
            if (depth > MAXIMUM_DEPTH) {
                throw new NotJson();
            }
            position++;
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (peek() == '}') {
                position++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (peek() != '"') {
                    throw new NotJson();
                }
                String name = readString();
                skipWhitespace();
                if (peek() != ':') {
                    throw new NotJson();
                }
                position++;
                skipWhitespace();
                Object value = readValue(depth);
                // A name given twice takes the last value.
                map.put(name, value);
                skipWhitespace();
                char c = peek();
                if (c == ',') {
                    position++;
                } else if (c == '}') {
                    position++;
                    return map;
                } else {
                    throw new NotJson();
                }
            }
        }

        private List<Object> readArray(int depth) throws NotJson {
            if (depth > MAXIMUM_DEPTH) {
                throw new NotJson();
            }
            position++;
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek() == ']') {
                position++;
                return list;
            }
            while (true) {
                skipWhitespace();
                list.add(readValue(depth));
                skipWhitespace();
                char c = peek();
                if (c == ',') {
                    position++;
                } else if (c == ']') {
                    position++;
                    return list;
                } else {
                    throw new NotJson();
                }
            }
        }

        private String readString() throws NotJson {
            position++;
            StringBuilder builder = new StringBuilder();
            while (true) {
                if (position >= text.length()) {
                    throw new NotJson();
                }
                char c = text.charAt(position++);
                if (c == '"') {
                    break;
                }
                if (c < 0x20) {
                    throw new NotJson();
                }
                if (c != '\\') {
                    builder.append(c);
                    continue;
                }
                if (position >= text.length()) {
                    throw new NotJson();
                }
                char escape = text.charAt(position++);
                switch (escape) {
                    case '"':
                        builder.append('"');
                        break;
                    case '\\':
                        builder.append('\\');
                        break;
                    case '/':
                        builder.append('/');
                        break;
                    case 'b':
                        builder.append('\b');
                        break;
                    case 'f':
                        builder.append('\f');
                        break;
                    case 'n':
                        builder.append('\n');
                        break;
                    case 'r':
                        builder.append('\r');
                        break;
                    case 't':
                        builder.append('\t');
                        break;
                    case 'u':
                        builder.append(readHex());
                        break;
                    default:
                        throw new NotJson();
                }
            }
            String value = builder.toString();
            // A string whose escapes leave half of a surrogate pair on its
            // own is not text, so the document is refused.
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (Character.isHighSurrogate(c)) {
                    if (i + 1 >= value.length() ||
                        Character.isLowSurrogate(value.charAt(i + 1)) ==
                            false) {
                        throw new NotJson();
                    }
                    i++;
                } else if (Character.isLowSurrogate(c)) {
                    throw new NotJson();
                }
            }
            return value;
        }

        private char readHex() throws NotJson {
            if (position + 4 > text.length()) {
                throw new NotJson();
            }
            int value = 0;
            for (int i = 0; i < 4; i++) {
                int digit = Character.digit(text.charAt(position + i), 16);
                char c = text.charAt(position + i);
                boolean ascii = (c >= '0' && c <= '9') ||
                    (c >= 'a' && c <= 'f') ||
                    (c >= 'A' && c <= 'F');
                if (digit < 0 || ascii == false) {
                    throw new NotJson();
                }
                value = (value << 4) | digit;
            }
            position += 4;
            return (char) value;
        }

        private Object readNumber() throws NotJson {
            int start = position;
            boolean whole = true;
            if (peek() == '-') {
                position++;
            }
            char c = peek();
            if (c == '0') {
                position++;
            } else if (c >= '1' && c <= '9') {
                readDigits();
            } else {
                throw new NotJson();
            }
            if (peek() == '.') {
                whole = false;
                position++;
                if (readDigits() == 0) {
                    throw new NotJson();
                }
            }
            c = peek();
            if (c == 'e' || c == 'E') {
                whole = false;
                position++;
                c = peek();
                if (c == '+' || c == '-') {
                    position++;
                }
                if (readDigits() == 0) {
                    throw new NotJson();
                }
            }
            String number = text.substring(start, position);
            if (whole) {
                try {
                    return Long.parseLong(number);
                } catch (NumberFormatException e) {
                    // Too large for a long, so read as a fractional number.
                }
            }
            double fraction = Double.parseDouble(number);
            if (Double.isInfinite(fraction)) {
                // A number too large for a double cannot be read.
                throw new NotJson();
            }
            return fraction;
        }

        private int readDigits() {
            int count = 0;
            while (position < text.length()) {
                char c = text.charAt(position);
                if (c < '0' || c > '9') {
                    break;
                }
                position++;
                count++;
            }
            return count;
        }

        private void readLiteral(String literal) throws NotJson {
            if (text.startsWith(literal, position) == false) {
                throw new NotJson();
            }
            position += literal.length();
        }

        private char peek() {
            return position < text.length() ? text.charAt(position) : '\0';
        }
    }
}
