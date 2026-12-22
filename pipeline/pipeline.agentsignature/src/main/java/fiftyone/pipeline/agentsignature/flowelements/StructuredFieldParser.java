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

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A parser for the part of RFC 8941, Structured Field Values for HTTP, that
 * the three Web Bot Auth headers use. That is a dictionary whose members are
 * either a single item or an inner list of items, with parameters on both.
 * <p>
 * The parser never throws for any input. A field it cannot read makes the
 * parse method return null, which the element reports as the Invalid status
 * with the Malformed reason.
 */
final class StructuredFieldParser {

    private final String input;

    private int position;

    private StructuredFieldParser(String input) {
        this.input = input;
        this.position = 0;
    }

    /**
     * Parse a field value as an RFC 8941 dictionary.
     * @param input the field value
     * @return the dictionary, or null when the whole field value could not
     * be read
     */
    static SfDictionary tryParseDictionary(String input) {
        if (input == null) {
            return null;
        }
        return new StructuredFieldParser(input).parseDictionary();
    }

    /**
     * Parse a field value as a single RFC 8941 item. The bare quoted string
     * form of the 'Signature-Agent' header needs this.
     * @param input the field value
     * @return the item, or null when the whole field value could not be
     * read
     */
    static SfItem tryParseItem(String input) {
        if (input == null) {
            return null;
        }
        StructuredFieldParser parser = new StructuredFieldParser(input);
        parser.skipSpaces();
        SfItem item = parser.parseItem();
        if (item == null) {
            return null;
        }
        parser.skipSpaces();
        if (parser.position != input.length()) {
            return null;
        }
        return item;
    }

    /**
     * Find a parameter by name in a list of parameters. A parameter value
     * is never null, so null means the parameter was absent.
     * @param parameters the parameters to search
     * @param name the parameter name
     * @return the value, or null when the parameter was absent
     */
    static Object tryGetParameter(List<SfParameter> parameters, String name) {
        if (parameters != null) {
            for (SfParameter parameter : parameters) {
                if (parameter.getName().equals(name)) {
                    return parameter.getValue();
                }
            }
        }
        return null;
    }

    /**
     * Find a parameter by name and read it as text, whether it was written
     * as a quoted string or as a token.
     * @param parameters the parameters to search
     * @param name the parameter name
     * @return the parameter value, or null when the parameter was absent or
     * held a value that is neither a string nor a token
     */
    static String getStringParameter(
        List<SfParameter> parameters,
        String name) {
        Object value = tryGetParameter(parameters, name);
        if (value instanceof String) {
            return (String) value;
        }
        if (value instanceof SfToken) {
            return ((SfToken) value).getValue();
        }
        return null;
    }

    private SfDictionary parseDictionary() {
        SfDictionary dictionary = new SfDictionary();
        skipSpaces();
        if (position >= input.length()) {
            // An empty field value is an empty dictionary.
            return dictionary;
        }

        while (position < input.length()) {
            String key = parseKey();
            if (key == null) {
                return null;
            }

            SfMember member;
            if (position < input.length() && input.charAt(position) == '=') {
                position++;
                member = parseMemberValue();
                if (member == null) {
                    return null;
                }
            } else {
                // A member written without a value is the boolean true with
                // whatever parameters follow it.
                int start = position;
                List<SfParameter> parameters = parseParameters();
                if (parameters == null) {
                    return null;
                }
                String raw = input.substring(start, position);
                member = new SfMember(
                    new SfItem(Boolean.TRUE, parameters, raw), raw);
            }

            dictionary.add(key, member);

            skipOptionalWhitespace();
            if (position >= input.length()) {
                break;
            }
            if (input.charAt(position) != ',') {
                return null;
            }
            position++;
            skipOptionalWhitespace();
            // RFC 8941 forbids a trailing comma.
            if (position >= input.length()) {
                return null;
            }
        }
        return dictionary;
    }

    private SfMember parseMemberValue() {
        int start = position;
        if (position < input.length() && input.charAt(position) == '(') {
            List<SfItem> items = parseInnerList();
            if (items == null) {
                return null;
            }
            List<SfParameter> parameters = parseParameters();
            if (parameters == null) {
                return null;
            }
            return new SfMember(
                items,
                parameters,
                input.substring(start, position));
        }

        SfItem item = parseItem();
        if (item == null) {
            return null;
        }
        return new SfMember(item, input.substring(start, position));
    }

    private List<SfItem> parseInnerList() {
        if (position >= input.length() || input.charAt(position) != '(') {
            return null;
        }
        position++;
        List<SfItem> list = new ArrayList<>();
        while (true) {
            skipSpaces();
            if (position >= input.length()) {
                // The closing bracket is missing.
                return null;
            }
            if (input.charAt(position) == ')') {
                position++;
                return list;
            }
            SfItem item = parseItem();
            if (item == null) {
                return null;
            }
            list.add(item);
            if (position < input.length() &&
                input.charAt(position) != ' ' &&
                input.charAt(position) != ')') {
                return null;
            }
        }
    }

    private SfItem parseItem() {
        int start = position;
        Object value = parseBareItem();
        if (value == null) {
            return null;
        }
        List<SfParameter> parameters = parseParameters();
        if (parameters == null) {
            return null;
        }
        return new SfItem(value, parameters, input.substring(start, position));
    }

    private List<SfParameter> parseParameters() {
        List<SfParameter> list = new ArrayList<>();
        // Where each name is in the list, so a repeated name is found in
        // the same time however many parameters there are.
        Map<String, Integer> positions = new HashMap<>();
        while (position < input.length() && input.charAt(position) == ';') {
            position++;
            skipSpaces();
            String name = parseKey();
            if (name == null) {
                return null;
            }
            Object value = Boolean.TRUE;
            if (position < input.length() && input.charAt(position) == '=') {
                position++;
                value = parseBareItem();
                if (value == null) {
                    return null;
                }
            }
            // RFC 8941 section 4.2.3.2 step 7 says a repeated parameter key
            // overwrites the value already read and keeps its original
            // position, so the last one written wins. Adding both would
            // leave this element reading a different tag, expiry or agent
            // from every other verifier, because callers take the first
            // match.
            Integer existing = positions.get(name);
            if (existing != null) {
                list.set(existing, new SfParameter(name, value));
            } else {
                positions.put(name, list.size());
                list.add(new SfParameter(name, value));
            }
        }
        return list;
    }

    private String parseKey() {
        if (position >= input.length()) {
            return null;
        }
        char first = input.charAt(position);
        if (isLowerAlpha(first) == false && first != '*') {
            return null;
        }
        int start = position;
        position++;
        while (position < input.length()) {
            char current = input.charAt(position);
            if (isLowerAlpha(current) ||
                isDigit(current) ||
                current == '_' ||
                current == '-' ||
                current == '.' ||
                current == '*') {
                position++;
            } else {
                break;
            }
        }
        return input.substring(start, position);
    }

    private Object parseBareItem() {
        if (position >= input.length()) {
            return null;
        }
        char current = input.charAt(position);
        if (current == '"') {
            return parseString();
        }
        if (current == ':') {
            return parseByteSequence();
        }
        if (current == '?') {
            return parseBoolean();
        }
        if (current == '-' || isDigit(current)) {
            return parseNumber();
        }
        if (isAlpha(current) || current == '*') {
            return parseToken();
        }
        return null;
    }

    private String parseString() {
        // Skip the opening quote.
        position++;
        StringBuilder builder = new StringBuilder();
        while (position < input.length()) {
            char current = input.charAt(position);
            position++;
            if (current == '\\') {
                if (position >= input.length()) {
                    return null;
                }
                char escaped = input.charAt(position);
                position++;
                if (escaped != '"' && escaped != '\\') {
                    return null;
                }
                builder.append(escaped);
            } else if (current == '"') {
                return builder.toString();
            } else if (current < ' ' || current >= (char) 0x7f) {
                return null;
            } else {
                builder.append(current);
            }
        }
        // The closing quote is missing.
        return null;
    }

    private byte[] parseByteSequence() {
        // Skip the opening colon.
        position++;
        int start = position;
        while (position < input.length() && input.charAt(position) != ':') {
            // RFC 8941 section 4.2.7 allows only the base64 alphabet between
            // the two colons, so a byte sequence written with a space or any
            // other character inside it is unreadable.
            if (isBase64Character(input.charAt(position)) == false) {
                return null;
            }
            position++;
        }
        if (position >= input.length()) {
            // The closing colon is missing.
            return null;
        }
        String encoded = input.substring(start, position);
        // Skip the closing colon.
        position++;
        // RFC 8941 section 4.2.7 step 7 says to add the padding back if it
        // is needed, and the note says a parser should not fail when the '='
        // padding is absent. The padding is put back here so the decode is
        // always of whole groups. A length that leaves one character over
        // cannot be base64 at all, so that is still refused.
        switch (encoded.length() % 4) {
            case 1:
                return null;
            case 2:
                encoded += "==";
                break;
            case 3:
                encoded += "=";
                break;
            default:
                break;
        }
        try {
            return Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private Boolean parseBoolean() {
        // Skip the question mark.
        position++;
        if (position >= input.length()) {
            return null;
        }
        char current = input.charAt(position);
        Boolean value;
        if (current == '0') {
            value = Boolean.FALSE;
        } else if (current == '1') {
            value = Boolean.TRUE;
        } else {
            return null;
        }
        position++;
        return value;
    }

    private Object parseNumber() {
        int start = position;
        if (input.charAt(position) == '-') {
            position++;
        }
        if (position >= input.length() ||
            isDigit(input.charAt(position)) == false) {
            // A number needs at least one digit, so a lone minus sign is not
            // a number.
            return null;
        }
        // RFC 8941 section 4.2.4 puts limits on how long a number may be,
        // and a number over the limit is not a number that has been
        // rounded, it is a field that cannot be read. Without these checks a
        // value too large for the standard would be accepted and reported
        // as though the agent had sent something valid.
        int integerDigits = 0;
        int fractionDigits = 0;
        boolean isDecimal = false;
        int length = 0;
        while (position < input.length()) {
            char current = input.charAt(position);
            if (isDigit(current)) {
                if (isDecimal) {
                    fractionDigits++;
                } else {
                    integerDigits++;
                }
                length++;
                position++;
            } else if (current == '.' && isDecimal == false) {
                // The part before the decimal point holds at most twelve
                // digits.
                if (integerDigits > 12) {
                    return null;
                }
                isDecimal = true;
                length++;
                position++;
            } else {
                break;
            }
            // A whole number holds at most fifteen digits, and a fractional
            // number at most sixteen characters counting the decimal point
            // itself.
            if (length > (isDecimal ? 16 : 15)) {
                return null;
            }
        }
        if (isDecimal && (fractionDigits < 1 || fractionDigits > 3)) {
            // A fractional number has between one and three digits after the
            // decimal point.
            return null;
        }
        String text = input.substring(start, position);
        try {
            if (isDecimal) {
                return new BigDecimal(text);
            }
            return Long.valueOf(Long.parseLong(text));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private SfToken parseToken() {
        int start = position;
        position++;
        while (position < input.length() &&
            isTokenCharacter(input.charAt(position))) {
            position++;
        }
        return new SfToken(input.substring(start, position));
    }

    private static boolean isTokenCharacter(char value) {
        if (isAlpha(value) || isDigit(value)) {
            return true;
        }
        switch (value) {
            case '!':
            case '#':
            case '$':
            case '%':
            case '&':
            case '\'':
            case '*':
            case '+':
            case '-':
            case '.':
            case '^':
            case '_':
            case '`':
            case '|':
            case '~':
            case ':':
            case '/':
                return true;
            default:
                return false;
        }
    }

    private void skipSpaces() {
        while (position < input.length() && input.charAt(position) == ' ') {
            position++;
        }
    }

    private void skipOptionalWhitespace() {
        while (position < input.length() &&
            (input.charAt(position) == ' ' || input.charAt(position) == '\t')) {
            position++;
        }
    }

    private static boolean isBase64Character(char value) {
        return isAlpha(value) ||
            isDigit(value) ||
            value == '+' ||
            value == '/' ||
            value == '=';
    }

    private static boolean isLowerAlpha(char value) {
        return value >= 'a' && value <= 'z';
    }

    private static boolean isAlpha(char value) {
        return (value >= 'a' && value <= 'z') ||
            (value >= 'A' && value <= 'Z');
    }

    private static boolean isDigit(char value) {
        return value >= '0' && value <= '9';
    }
}
