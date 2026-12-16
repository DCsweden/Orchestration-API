package bio.cosy.featurecloud.orchestration.execution.k8s;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PublicCidrsTest {

    @Test
    void nothingExcludedIsTheWholeSpace() {
        assertEquals(List.of("0.0.0.0/0"), PublicCidrs.excluding(List.of()));
    }

    @Test
    void excludingTheLowerHalfLeavesTheUpperHalf() {
        assertEquals(List.of("128.0.0.0/1"), PublicCidrs.excluding(List.of("0.0.0.0/1")));
    }

    @Test
    void excludingTheMetadataRangeSplitsAroundIt() {
        List<String> blocks = PublicCidrs.excluding(List.of("169.254.0.0/16"));
        assertCoversExactly(blocks, List.of("169.254.0.0/16"));
        assertTrue(blocks.contains("0.0.0.0/1"));
        assertTrue(blocks.contains("169.255.0.0/16"));
    }

    @Test
    void theEksClinicRangesAreExcludedAndEverythingElseKept() {
        List<String> excluded = List.of("169.254.0.0/16", "10.50.0.0/16", "172.20.0.0/16");
        assertCoversExactly(PublicCidrs.excluding(excluded), excluded);
    }

    @Test
    void overlappingAndUnalignedInputIsHandled() {
        // 10.1.2.3/8 is the same network as 10.0.0.0/8; 10.0.0.0/16 lies inside it
        List<String> excluded = List.of("10.1.2.3/8", "10.0.0.0/16", "192.168.1.0/24");
        assertCoversExactly(PublicCidrs.excluding(excluded), List.of("10.0.0.0/8", "192.168.1.0/24"));
    }

    @Test
    void excludingEverythingLeavesNothing() {
        assertTrue(PublicCidrs.excluding(List.of("0.0.0.0/0")).isEmpty());
    }

    @Test
    void notAnIpv4CidrIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> PublicCidrs.excluding(List.of("10.0.0.0")));
        assertThrows(IllegalArgumentException.class, () -> PublicCidrs.excluding(List.of("fd00::/8")));
        assertThrows(IllegalArgumentException.class, () -> PublicCidrs.excluding(List.of("10.0.0.256/8")));
        assertThrows(IllegalArgumentException.class, () -> PublicCidrs.excluding(List.of("10.0.0.0/33")));
    }

    // The blocks are disjoint, contain no address of the excluded ranges, and
    // together with them cover all 2^32 addresses.
    private static void assertCoversExactly(List<String> blocks, List<String> excluded) {
        long[][] ranges = blocks.stream().map(PublicCidrs::parse).toArray(long[][]::new);
        long total = 0;
        for (int i = 0; i < ranges.length; i++) {
            total += ranges[i][1] - ranges[i][0];
            if (i > 0) {
                assertTrue(ranges[i - 1][1] <= ranges[i][0], "blocks overlap or are out of order: " + blocks);
            }
            for (String cidr : excluded) {
                long[] ex = PublicCidrs.parse(cidr);
                assertFalse(ranges[i][0] < ex[1] && ex[0] < ranges[i][1], blocks.get(i) + " overlaps " + cidr);
            }
        }
        long excludedSize = excluded.stream().map(PublicCidrs::parse).mapToLong(r -> r[1] - r[0]).sum();
        assertEquals(1L << 32, total + excludedSize);
    }
}
