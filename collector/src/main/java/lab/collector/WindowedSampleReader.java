package lab.collector;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.infrastructure.item.ExecutionContext;
import org.springframework.batch.infrastructure.item.ItemStreamReader;

import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * 시간 윈도우와 같은 길이로 조회하고 표본을 하나씩 내보낸다.
 * 진행 위치는 ExecutionContext 에 두고, 프레임워크가 청크와 같은 트랜잭션에 저장한다.
 */
public class WindowedSampleReader implements ItemStreamReader<Sample> {

    static final String NEXT_FROM = "nextFrom";
    private static final Logger log = LoggerFactory.getLogger(WindowedSampleReader.class);

    private final SampleSource source;
    private final int windowMinutes;
    private final int intervalSeconds;
    private final long from;
    private final long to;

    private long nextWindow;
    private long nextFrom;
    private Iterator<Sample> buffer = Collections.emptyIterator();

    public WindowedSampleReader(SampleSource source, int windowMinutes, int intervalSeconds, long from, long to) {
        this.source = source;
        this.windowMinutes = windowMinutes;
        this.intervalSeconds = intervalSeconds;
        this.from = from;
        this.to = to;
    }

    @Override
    public void open(ExecutionContext context) {
        nextFrom = context.getLong(NEXT_FROM, from);
        nextWindow = nextFrom;
        log.info("READER_OPEN next_from={}", nextFrom);
    }

    @Override
    public Sample read() {
        while (!buffer.hasNext()) {
            if (nextWindow >= to) return null;
            buffer = Collections.emptyIterator();   // 다음 윈도우를 조회하기 전에 앞 윈도우의 목록을 놓는다
            TimeWindow w = TimeWindow.next(nextWindow, to, windowMinutes);
            List<Sample> rows = source.fetch(w.from(), w.to());
            buffer = rows.iterator();
            nextWindow = w.to();
        }
        Sample s = buffer.next();
        nextFrom = s.sampledAt().getEpochSecond() + intervalSeconds;
        return s;
    }

    /** 청크 행 수는 한 시각의 행 수(리소스 수)의 배수라, 청크 끝은 항상 한 시각의 끝이다. */
    @Override
    public void update(ExecutionContext context) {
        context.putLong(NEXT_FROM, nextFrom);
    }
}
