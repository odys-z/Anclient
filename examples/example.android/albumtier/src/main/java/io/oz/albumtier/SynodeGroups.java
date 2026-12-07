package io.oz.albumtier;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Synodes known by the client, sectioned by org, then grouped by domain, for the synode
 * selecting dialog (startup, the welcome FAB, and handling shares).
 *
 * <p>The client's synode list only has synode ids and jservs. The org and domain of a synode are
 * learned from its login reply (DocProfile.orgId, domain), so a synode never logged in has
 * neither, and is put into the last section, {@link #unknownOrg}, with domain {@link #unknownDomain}.</p>
 *
 * <p>Orgs, domains and synodes keep the order they first appear in the list,
 * i.e. the most recently added synodes first.</p>
 *
 * @since 0.7.6
 */
public class SynodeGroups {
    /** Org (and domain) id of synodes not logged in yet. */
    public static final String unknownOrg = "";
    public static final String unknownDomain = "";

    /** A domain's synodes. */
    public static class Domain {
        public final String domain;
        /** Indices into the client's synode list. */
        public final List<Integer> synodes = new ArrayList<>();
        Domain(String domain) { this.domain = domain; }
    }

    /** An org's section. */
    public static class Org {
        public final String org;
        public final List<Domain> domains = new ArrayList<>();
        Org(String org) { this.org = org; }
    }

    public final List<Org> orgs;

    /**
     * @param synodes synode ids, e.g. AnPrefEntries.entries
     * @param orgOf org id of a synode, null if unknown
     * @param domainOf domain of a synode, null if unknown
     */
    public SynodeGroups(String[] synodes, Function<String, String> orgOf, Function<String, String> domainOf) {
        Map<String, Org> orgx = new LinkedHashMap<>();
        Map<String, Map<String, Domain>> domx = new LinkedHashMap<>();

        for (int i = 0; synodes != null && i < synodes.length; i++) {
            String org = orgOf.apply(synodes[i]);
            String dom = domainOf.apply(synodes[i]);
            // a synode without its org known is not logged in yet, whatever the domain says
            if (org == null || org.isEmpty() || dom == null || dom.isEmpty()) {
                org = unknownOrg;
                dom = unknownDomain;
            }

            Org o = orgx.get(org);
            if (o == null) {
                o = new Org(org);
                orgx.put(org, o);
                domx.put(org, new LinkedHashMap<>());
            }
            Domain d = domx.get(org).get(dom);
            if (d == null) {
                d = new Domain(dom);
                domx.get(org).put(dom, d);
                o.domains.add(d);
            }
            d.synodes.add(i);
        }

        // never-logged-in synodes last
        orgs = new ArrayList<>(orgx.values());
        Org unknown = orgx.get(unknownOrg);
        if (unknown != null) {
            orgs.remove(unknown);
            orgs.add(unknown);
        }
    }

    /** Count of distinct domains, ignoring {@link #unknownDomain}. */
    public int domainCount() {
        int c = 0;
        for (Org o : orgs)
            for (Domain d : o.domains)
                if (!unknownDomain.equals(d.domain)) c++;
        return c;
    }
}
