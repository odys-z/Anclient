package io.oz.albumtier;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Shows how the synode dialog's sections are built: org sections, domain groups,
 * and the synodes not logged in yet last.
 */
class SynodeGroupsTest {

    @Test
    void testGroups() {
        // synode ids, as the client's list (most recent first)
        String[] synodes = {"X-1", "Y-1", "new", "X-2", "Z-1"};

        // learned from login replies, synode: {org, domain}
        Map<String, String[]> homes = new HashMap<>();
        homes.put("X-1", new String[] {"family", "zsu"});
        homes.put("X-2", new String[] {"family", "zsu"});
        homes.put("Y-1", new String[] {"school", "class-1"});
        homes.put("Z-1", new String[] {"family", "trip"});

        SynodeGroups g = new SynodeGroups(synodes,
                s -> homes.containsKey(s) ? homes.get(s)[0] : null,
                s -> homes.containsKey(s) ? homes.get(s)[1] : null);

        assertEquals(3, g.orgs.size());
        assertEquals(3, g.domainCount());

        SynodeGroups.Org family = g.orgs.get(0);
        assertEquals("family", family.org);
        assertEquals("zsu", family.domains.get(0).domain);
        assertEquals(List.of(0, 3), family.domains.get(0).synodes);
        assertEquals("trip", family.domains.get(1).domain);
        assertEquals(List.of(4), family.domains.get(1).synodes);

        assertEquals("school", g.orgs.get(1).org);
        assertEquals(List.of(1), g.orgs.get(1).domains.get(0).synodes);

        // never logged in, last
        SynodeGroups.Org unknown = g.orgs.get(2);
        assertEquals(SynodeGroups.unknownOrg, unknown.org);
        assertEquals(List.of(2), unknown.domains.get(0).synodes);
    }

    @Test
    void testEmpty() {
        assertEquals(0, new SynodeGroups(null, s -> null, s -> null).orgs.size());
        assertEquals(0, new SynodeGroups(new String[0], s -> null, s -> null).domainCount());
    }
}
