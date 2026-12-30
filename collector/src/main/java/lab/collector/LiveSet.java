package lab.collector;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.lang.management.ManagementFactory;

/** 전체 GC 직후의 힙 사용량(회수되지 않고 남은 객체의 크기)을 기록한다. 켜지 않으면 아무 일도 하지 않는다. */
@Component
public class LiveSet {

    private static final Logger log = LoggerFactory.getLogger(LiveSet.class);

    private final boolean enabled;

    public LiveSet(LabProperties props) {
        this.enabled = props.measureLiveSet();
    }

    public void record(String point) {
        if (!enabled) return;
        System.gc();
        log.info("LIVE_SET point={} bytes={}", point,
                ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
    }
}
