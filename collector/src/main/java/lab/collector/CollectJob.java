package lab.collector;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** JobRunr 가 실행하는 잡. 세 방식 모두 여기서 시작하므로 재시도 조건이 같다. */
@Component
public class CollectJob {

    private static final Logger log = LoggerFactory.getLogger(CollectJob.class);

    private final LabProperties props;
    private final CheckpointCollector checkpoint;
    private final SpringBatchCollector springBatch;

    public CollectJob(LabProperties props, CheckpointCollector checkpoint, SpringBatchCollector springBatch) {
        this.props = props;
        this.checkpoint = checkpoint;
        this.springBatch = springBatch;
    }

    public void run(long from, long to) throws Exception {
        long t = System.nanoTime();
        log.info("RUN_START method={} window_minutes={} from={} to={}", props.method(), props.windowMinutes(), from, to);
        try {
            if (props.method().equals("spring-batch")) springBatch.collect(from, to);
            else checkpoint.collect(from, to);
        } catch (Exception e) {
            log.info("RUN_FAILED error={}", e.toString());
            throw e;
        }
        log.info("RUN_END ms={}", (System.nanoTime() - t) / 1_000_000);
    }
}
