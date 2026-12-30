package lab.collector;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

/**
 * 전체 조회와 시간 윈도우. 청크마다 표본과 진행 위치를 한 트랜잭션으로 커밋한다.
 * 둘은 한 번에 조회하는 길이만 다르다. 전체 조회는 남은 범위 전부가 윈도우 하나다.
 */
@Component
public class CheckpointCollector {

    private final SampleSource source;
    private final SampleWriter writer;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final LabProperties props;

    public CheckpointCollector(SampleSource source, SampleWriter writer, JdbcTemplate jdbc,
                               PlatformTransactionManager tm, LabProperties props) {
        this.source = source;
        this.writer = writer;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(tm);
        this.props = props;
    }

    /** 커밋된 진행 위치. 없으면 범위의 시작 */
    public long position(long from, long to) {
        return jdbc.query("SELECT next_from FROM collect_checkpoint WHERE run_key = ?",
                (rs, n) -> rs.getTimestamp(1).toInstant().getEpochSecond(), key(from, to))
                .stream().findFirst().orElse(from);
    }

    public void collect(long from, long to) {
        long position = position(from, to);
        while (position < to) {
            TimeWindow w = props.method().equals("full")
                    ? new TimeWindow(position, to) : TimeWindow.next(position, to, props.windowMinutes());
            collectWindow(key(from, to), w);
            position = w.to();
        }
    }

    // 메서드를 나눠, 다음 윈도우를 조회할 때 앞 윈도우의 목록을 참조하지 않게 한다
    private void collectWindow(String key, TimeWindow w) {
        List<Sample> rows = source.fetch(w.from(), w.to());
        for (int i = 0; i < rows.size(); i += props.chunkRows()) {
            int end = Math.min(i + props.chunkRows(), rows.size());
            List<Sample> chunk = rows.subList(i, end);
            Instant nextFrom = end < rows.size() ? rows.get(end).sampledAt() : Instant.ofEpochSecond(w.to());
            tx.executeWithoutResult(status -> {
                writer.insert(chunk);
                jdbc.update("INSERT INTO collect_checkpoint (run_key, next_from) VALUES (?, ?) "
                        + "ON CONFLICT (run_key) DO UPDATE SET next_from = excluded.next_from", key, Timestamp.from(nextFrom));
            });
        }
    }

    private static String key(long from, long to) {
        return from + "-" + to;
    }
}
