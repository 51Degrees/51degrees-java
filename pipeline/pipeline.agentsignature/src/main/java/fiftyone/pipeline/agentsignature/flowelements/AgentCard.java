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

package fiftyone.pipeline.agentsignature.flowelements;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * A Signature Agent Card, which section 3 of the registry draft defines.
 * The card is a JSON document in which an agent says who it is, what it is
 * for and where its keys are.
 */
final class AgentCard {

    private String clientId;
    private String clientName;
    private String clientUri;
    private List<String> contacts;
    private String jwksUri;
    private KeyDirectory jwks;
    private String productToken;
    private String purpose;
    private String trigger;
    private String expectedUserAgent;

    private AgentCard() {
    }

    /**
     * Read a card from its JSON and check it against the URL it came from.
     * @param json the card document
     * @param cardUrl the URL the card was fetched from, which the
     *                'client_id' field has to match
     * @return the card, or null when the document could not be read, when
     * 'client_id' does not match the URL, when the card carries both 'jwks'
     * and 'jwks_uri', which the registry draft forbids, or when its 'jwks'
     * holds no key
     */
    static AgentCard tryParse(String json, String cardUrl) {
        Map<String, Object> root = JsonReader.tryParseObject(json);
        if (root == null) {
            return null;
        }

        String clientId = JsonReader.getString(root, "client_id");
        if (clientId == null ||
            clientId.isEmpty() ||
            clientId.equals(cardUrl) == false) {
            return null;
        }

        String jwksUri = JsonReader.getString(root, "jwks_uri");
        Map<String, Object> jwksObject = JsonReader.getObject(root, "jwks");
        if (jwksUri != null && jwksUri.isEmpty() == false &&
            jwksObject != null) {
            return null;
        }

        KeyDirectory jwks = null;
        if (jwksObject != null) {
            jwks = KeyDirectory.tryParse(jwksObject);
            if (jwks == null) {
                return null;
            }
        }

        AgentCard result = new AgentCard();
        result.clientId = clientId;
        result.clientName = JsonReader.getString(root, "client_name");
        result.clientUri = JsonReader.getString(root, "client_uri");
        result.jwksUri = jwksUri;
        result.jwks = jwks;

        List<Object> contacts = JsonReader.getArray(root, "contacts");
        if (contacts != null) {
            ArrayList<String> list = new ArrayList<>(contacts.size());
            for (Object contact : contacts) {
                if (contact instanceof String) {
                    list.add((String) contact);
                }
            }
            // Items that are not text leave room that is not used.
            list.trimToSize();
            result.contacts = Collections.unmodifiableList(list);
        }

        Map<String, Object> webBotAuth =
            JsonReader.getObject(root, "web_bot_auth");
        if (webBotAuth != null) {
            result.productToken = JsonReader.getString(
                webBotAuth, "rfc9309-product-token");
            result.purpose = JsonReader.getString(webBotAuth, "purpose");
            result.trigger = JsonReader.getString(webBotAuth, "trigger");
            result.expectedUserAgent = JsonReader.getString(
                webBotAuth, "expected-user-agent");
        }
        return result;
    }

    /**
     * @return the identifier of the agent, which is the URL the card was
     * fetched from
     */
    String getClientId() {
        return clientId;
    }

    /**
     * @return the name the agent gives itself
     */
    String getClientName() {
        return clientName;
    }

    /**
     * @return a page describing the agent
     */
    String getClientUri() {
        return clientUri;
    }

    /**
     * @return ways of reaching whoever runs the agent, or null when the
     * card lists none
     */
    List<String> getContacts() {
        return contacts;
    }

    /**
     * @return the URL of the agent's keys, or null when the card carries
     * them inline
     */
    String getJwksUri() {
        return jwksUri;
    }

    /**
     * @return the keys carried inline, or null when the card names a URL
     */
    KeyDirectory getJwks() {
        return jwks;
    }

    /**
     * @return the robots.txt product token the agent answers to
     */
    String getProductToken() {
        return productToken;
    }

    /**
     * @return what the agent uses the pages it fetches for
     */
    String getPurpose() {
        return purpose;
    }

    /**
     * @return what causes the agent to make a request
     */
    String getTrigger() {
        return trigger;
    }

    /**
     * @return the User-Agent header the agent says it sends
     */
    String getExpectedUserAgent() {
        return expectedUserAgent;
    }
}
