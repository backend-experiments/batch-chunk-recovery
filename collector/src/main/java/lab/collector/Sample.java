package lab.collector;

import java.time.Instant;

public record Sample(String resourceId, Instant sampledAt, double cpuUsage, double memoryUsage) {
}
