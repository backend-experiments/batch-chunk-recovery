package lab.collector;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.util.List;

/** 청크 하나를 INSERT 한다. 트랜잭션은 부르는 쪽이 연다. 세 방식이 같은 구현을 쓴다. */
@Component
public class SampleWriter {

    private static final Logger log = LoggerFactory.getLogger(SampleWriter.class);
    private static final int LIVE_SET_EVERY = 12;
    private static final Path PAUSED = Path.of("/tmp/paused");

    private final JdbcTemplate jdbc;
    private final LiveSet liveSet;
    private final int pauseAtChunk;
    private int chunkNo;

    public SampleWriter(JdbcTemplate jdbc, LiveSet liveSet, LabProperties props) {
        this.jdbc = jdbc;
        this.liveSet = liveSet;
        this.pauseAtChunk = props.pauseAtChunk();
    }

    public void insert(List<? extends Sample> rows) {
        chunkNo++;
        jdbc.batchUpdate("INSERT INTO usage_sample (resource_id, sampled_at, cpu_usage, memory_usage) VALUES (?, ?, ?, ?)",
                rows, rows.size(), (ps, s) -> {
                    ps.setString(1, s.resourceId());
                    ps.setTimestamp(2, Timestamp.from(s.sampledAt()));
                    ps.setDouble(3, s.cpuUsage());
                    ps.setDouble(4, s.memoryUsage());
                });
        if (chunkNo % LIVE_SET_EVERY == 0) liveSet.record("in_chunk");
        if (chunkNo == pauseAtChunk) pauseOnce();
    }

    /** INSERT 뒤 커밋 전에 멈춰, 열린 트랜잭션이 있는 순간에 SIGKILL 을 받게 한다. 재기동한 뒤에는 멈추지 않는다. */
    private void pauseOnce() {
        try {
            if (Files.exists(PAUSED)) return;
            Files.createFile(PAUSED);
            log.info("PAUSED_BEFORE_COMMIT chunk={}", chunkNo);
            Thread.sleep(120_000);
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
