package bio.cosy.featurecloud.orchestration.execution.k8s;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * The IPv4 space minus a set of excluded ranges, as positive CIDR blocks.
 *
 * <p>A run with internet access gets these blocks as its egress targets
 * instead of {@code 0.0.0.0/0} with {@code except}. The EKS VPC CNI turns an
 * {@code except} into deny entries that override the run's other allow
 * rules: with the cluster's internal ranges in {@code except}, an
 * internet-enabled run could no longer reach local-learning-api, although a
 * separate rule allowed it (tested 2026-12-15). Positive blocks hold no deny
 * entries, so every CNI evaluates them the same way.
 */
final class PublicCidrs {

    private static final long IPV4_SIZE = 1L << 32;

    private PublicCidrs() {
    }

    /** IPv4 CIDR blocks covering everything outside {@code excluded}, in address order. */
    static List<String> excluding(Collection<String> excluded) {
        List<long[]> ranges = excluded.stream()
                .map(PublicCidrs::parse)
                .sorted(Comparator.comparingLong(range -> range[0]))
                .toList();

        List<String> blocks = new ArrayList<>();
        long next = 0;
        for (long[] range : ranges) {
            if (range[0] > next) {
                addBlocks(blocks, next, range[0]);
            }
            next = Math.max(next, range[1]);
        }
        if (next < IPV4_SIZE) {
            addBlocks(blocks, next, IPV4_SIZE);
        }
        return blocks;
    }

    /** [start, end) of an IPv4 CIDR such as 10.0.0.0/8. */
    static long[] parse(String cidr) {
        String[] parts = cidr.trim().split("/");
        if (parts.length != 2) {
            throw new IllegalArgumentException("Not an IPv4 CIDR: " + cidr);
        }
        String[] octets = parts[0].split("\\.");
        if (octets.length != 4) {
            throw new IllegalArgumentException("Not an IPv4 CIDR: " + cidr);
        }
        long address = 0;
        for (String octet : octets) {
            int value = Integer.parseInt(octet);
            if (value < 0 || value > 255) {
                throw new IllegalArgumentException("Not an IPv4 CIDR: " + cidr);
            }
            address = (address << 8) | value;
        }
        int prefix = Integer.parseInt(parts[1]);
        if (prefix < 0 || prefix > 32) {
            throw new IllegalArgumentException("Not an IPv4 CIDR: " + cidr);
        }
        long size = 1L << (32 - prefix);
        long start = address & ~(size - 1) & (IPV4_SIZE - 1);
        return new long[]{start, start + size};
    }

    // The largest aligned blocks that exactly cover [start, end).
    private static void addBlocks(List<String> blocks, long start, long end) {
        while (start < end) {
            long size = start == 0 ? IPV4_SIZE : Long.lowestOneBit(start);
            while (start + size > end) {
                size >>= 1;
            }
            blocks.add(format(start) + "/" + (32 - Long.numberOfTrailingZeros(size)));
            start += size;
        }
    }

    private static String format(long address) {
        return ((address >> 24) & 255) + "." + ((address >> 16) & 255) + "." + ((address >> 8) & 255) + "." + (address & 255);
    }
}
