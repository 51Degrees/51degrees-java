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

import java.net.InetAddress;

/**
 * Decides whether the element may connect to an address when it fetches a
 * key directory, an agent card or a registry.
 * <p>
 * An address is allowed unless the IANA IPv4 and IPv6 Special-Purpose
 * Address Registries mark it as not globally reachable (RFC 6890 sections
 * 2.2.2 and 2.2.3, with globally reachable as RFC 8190 section 2.1 defines
 * it), or it is a multicast address (224.0.0.0/4, ff00::/8) or an IPv6
 * site-local one (fec0::/10, which RFC 3879 deprecates). The entry
 * with the longest prefix that holds the address decides, as both
 * registries' notes say a more specific entry does. An entry whose
 * Globally Reachable column is False, N/A or blank counts as not globally
 * reachable. An IPv6 address that carries an IPv4 address, being an
 * IPv4-mapped, IPv4-compatible, NAT64 (64:ff9b::/96, 64:ff9b:1::/48) or
 * 6to4 (2002::/16) address, must also pass for the IPv4 address it
 * carries.
 * @see <a href="https://github.com/51Degrees/specifications/blob/7597e33/pipeline-specification/pipeline-elements/agent-signature-element.md?plain=1#L625-L640">Fetching key directories</a>
 * @see <a href="https://www.iana.org/assignments/iana-ipv4-special-registry/">IPv4 Special-Purpose Address Registry</a>
 * @see <a href="https://www.iana.org/assignments/iana-ipv6-special-registry/">IPv6 Special-Purpose Address Registry</a>
 */
final class AddressRule {

    private AddressRule() {
    }

    /**
     * The IANA IPv4 Special-Purpose Address Registry, last updated
     * 2026-12-08, with the value of each entry's Globally Reachable column.
     * Read on 2026-12-23 from
     * https://www.iana.org/assignments/iana-ipv4-special-registry/iana-ipv4-special-registry-1.csv
     */
    private static final String[][] IPV4_REGISTRY = {
        {"0.0.0.0/8", "False"},
        {"0.0.0.0/32", "False"},
        {"10.0.0.0/8", "False"},
        {"100.64.0.0/10", "False"},
        {"127.0.0.0/8", "False"},
        {"169.254.0.0/16", "False"},
        {"172.16.0.0/12", "False"},
        {"192.0.0.0/24", "False"},
        {"192.0.0.0/29", "False"},
        {"192.0.0.8/32", "False"},
        {"192.0.0.9/32", "True"},
        {"192.0.0.10/32", "True"},
        {"192.0.0.170/32", "False"},
        {"192.0.0.171/32", "False"},
        {"192.0.2.0/24", "False"},
        {"192.31.196.0/24", "True"},
        {"192.52.193.0/24", "True"},
        {"192.88.99.0/24", ""},
        {"192.88.99.2/32", "False"},
        {"192.168.0.0/16", "False"},
        {"192.175.48.0/24", "True"},
        {"198.18.0.0/15", "False"},
        {"198.51.100.0/24", "False"},
        {"203.0.113.0/24", "False"},
        {"240.0.0.0/4", "False"},
        {"255.255.255.255/32", "False"},
    };

    /**
     * The IANA IPv6 Special-Purpose Address Registry, last updated
     * 2025-10-09, with the value of each entry's Globally Reachable column.
     * Read on 2026-12-23 from
     * https://www.iana.org/assignments/iana-ipv6-special-registry/iana-ipv6-special-registry-1.csv
     */
    private static final String[][] IPV6_REGISTRY = {
        {"::1/128", "False"},
        {"::/128", "False"},
        {"::ffff:0:0/96", "False"},
        {"64:ff9b::/96", "True"},
        {"64:ff9b:1::/48", "False"},
        {"100::/64", "False"},
        {"100:0:0:1::/64", "False"},
        {"2001::/23", "False"},
        {"2001::/32", "N/A"},
        {"2001:1::1/128", "True"},
        {"2001:1::2/128", "True"},
        {"2001:1::3/128", "True"},
        {"2001:2::/48", "False"},
        {"2001:3::/32", "True"},
        {"2001:4:112::/48", "True"},
        {"2001:10::/28", ""},
        {"2001:20::/28", "True"},
        {"2001:30::/28", "True"},
        {"2001:db8::/32", "False"},
        {"2002::/16", "N/A"},
        {"2620:4f:8000::/48", "True"},
        {"3fff::/20", "False"},
        {"5f00::/16", "False"},
        {"fc00::/7", "False"},
        {"fe80::/10", "False"},
    };

    /** The multicast ranges, which are never fetched from. */
    private static final String[] MULTICAST = {"224.0.0.0/4", "ff00::/8"};

    /**
     * The IPv6 site-local range, which RFC 3879 section 4 deprecates and
     * the registries do not list.
     */
    private static final String SITE_LOCAL = "fec0::/10";

    private static final Entry[] IPV4 = entries(IPV4_REGISTRY);
    private static final Entry[] IPV6 = entries(IPV6_REGISTRY);
    private static final Entry[] MULTICAST_ENTRIES = multicast();

    private static final Entry SITE_LOCAL_ENTRY = entry(SITE_LOCAL, false);
    private static final Entry MAPPED = entry("::ffff:0:0/96", false);
    private static final Entry COMPATIBLE = entry("::/96", false);
    private static final Entry NAT64 = entry("64:ff9b::/96", false);
    private static final Entry NAT64_LOCAL = entry("64:ff9b:1::/48", false);
    private static final Entry SIX_TO_FOUR = entry("2002::/16", false);

    /**
     * Whether the element may connect to the address.
     * @param address the address, written in a URI or found by a lookup
     * @return true when the address may be connected to
     */
    static boolean isAllowed(InetAddress address) {
        return address != null && isAllowed(address.getAddress());
    }

    private static boolean isAllowed(byte[] bytes) {
        for (Entry multicast : MULTICAST_ENTRIES) {
            if (multicast.holds(bytes)) {
                return false;
            }
        }
        if (SITE_LOCAL_ENTRY.holds(bytes) ||
            isGloballyReachable(bytes) == false) {
            return false;
        }
        byte[] carried = carriedIpv4(bytes);
        return carried == null || isAllowed(carried);
    }

    /**
     * Find the entry with the longest prefix that holds the address. An
     * address no entry holds is globally reachable.
     */
    private static boolean isGloballyReachable(byte[] bytes) {
        Entry[] table = bytes.length == 4 ? IPV4 : IPV6;
        Entry best = null;
        for (Entry entry : table) {
            if (entry.holds(bytes) &&
                (best == null || entry.bits > best.bits)) {
                best = entry;
            }
        }
        return best == null || best.reachable;
    }

    /**
     * The IPv4 address an IPv6 address carries, or null where it carries
     * none. RFC 6052 section 2.2 places the IPv4 address after a 96 bit
     * prefix in its last four bytes, and after a 48 bit prefix in bytes 6,
     * 7, 9 and 10, around the byte that is always zero. RFC 3056 section 2
     * places it in bytes 2 to 5 of a 6to4 address.
     */
    private static byte[] carriedIpv4(byte[] bytes) {
        if (bytes.length != 16) {
            return null;
        }
        if (MAPPED.holds(bytes) || COMPATIBLE.holds(bytes) ||
            NAT64.holds(bytes)) {
            return new byte[]{bytes[12], bytes[13], bytes[14], bytes[15]};
        }
        if (NAT64_LOCAL.holds(bytes)) {
            return new byte[]{bytes[6], bytes[7], bytes[9], bytes[10]};
        }
        if (SIX_TO_FOUR.holds(bytes)) {
            return new byte[]{bytes[2], bytes[3], bytes[4], bytes[5]};
        }
        return null;
    }

    /** One prefix, and whether the addresses in it are globally reachable. */
    private static final class Entry {
        private final byte[] prefix;
        private final int bits;
        private final boolean reachable;

        Entry(byte[] prefix, int bits, boolean reachable) {
            this.prefix = prefix;
            this.bits = bits;
            this.reachable = reachable;
        }

        boolean holds(byte[] address) {
            if (address.length != prefix.length) {
                return false;
            }
            int whole = bits / 8;
            for (int i = 0; i < whole; i++) {
                if (address[i] != prefix[i]) {
                    return false;
                }
            }
            int rest = bits % 8;
            if (rest == 0) {
                return true;
            }
            int mask = (0xFF << (8 - rest)) & 0xFF;
            return (address[whole] & mask) == (prefix[whole] & mask);
        }
    }

    private static Entry[] entries(String[][] registry) {
        Entry[] result = new Entry[registry.length];
        for (int i = 0; i < registry.length; i++) {
            result[i] = entry(registry[i][0], "True".equals(registry[i][1]));
        }
        return result;
    }

    private static Entry[] multicast() {
        Entry[] result = new Entry[MULTICAST.length];
        for (int i = 0; i < MULTICAST.length; i++) {
            result[i] = entry(MULTICAST[i], false);
        }
        return result;
    }

    private static Entry entry(String block, boolean reachable) {
        int slash = block.indexOf('/');
        String text = block.substring(0, slash);
        int bits = Integer.parseInt(block.substring(slash + 1));
        byte[] prefix = text.indexOf(':') >= 0 ?
            parseIpv6(text) : parseIpv4(text);
        return new Entry(prefix, bits, reachable);
    }

    private static byte[] parseIpv4(String text) {
        String[] parts = text.split("\\.");
        byte[] bytes = new byte[4];
        for (int i = 0; i < 4; i++) {
            bytes[i] = (byte) Integer.parseInt(parts[i]);
        }
        return bytes;
    }

    /**
     * Read the IPv6 prefixes written in the tables above. Java's own reader
     * gives an IPv4-mapped address back as an IPv4 address, so the tables
     * are read here.
     */
    private static byte[] parseIpv6(String text) {
        byte[] bytes = new byte[16];
        int gap = text.indexOf("::");
        String head = gap < 0 ? text : text.substring(0, gap);
        String tail = gap < 0 ? "" : text.substring(gap + 2);
        String[] front = head.isEmpty() ? new String[0] : head.split(":");
        String[] back = tail.isEmpty() ? new String[0] : tail.split(":");
        for (int i = 0; i < front.length; i++) {
            int group = Integer.parseInt(front[i], 16);
            bytes[2 * i] = (byte) (group >> 8);
            bytes[2 * i + 1] = (byte) group;
        }
        int start = 8 - back.length;
        for (int i = 0; i < back.length; i++) {
            int group = Integer.parseInt(back[i], 16);
            bytes[2 * (start + i)] = (byte) (group >> 8);
            bytes[2 * (start + i) + 1] = (byte) group;
        }
        return bytes;
    }
}
