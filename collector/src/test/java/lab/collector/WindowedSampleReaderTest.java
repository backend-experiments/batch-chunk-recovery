package lab.collector;

import org.junit.jupiter.api.Test;
import org.springframework.batch.infrastructure.item.ExecutionContext;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WindowedSampleReaderTest {

    static final long FROM = 1_767_225_600L;
    static final long TO = FROM + 3 * 3600;

    private final List<TimeWindow> fetched = new ArrayList<>();

    private final SampleSource source = (from, to) -> {
        fetched.add(new TimeWindow(from, to));
        List<Sample> rows = new ArrayList<>();
        for (long t = from; t < to; t += 15) {
            rows.add(new Sample("resource-001", Instant.ofEpochSecond(t), 1, 1));
            rows.add(new Sample("resource-002", Instant.ofEpochSecond(t), 1, 1));
        }
        return rows;
    };

    @Test
    void 윈도우_경계의_표본을_한_번만_내보낸다() {
        List<Sample> read = readAll(new ExecutionContext());
        assertThat(read).doesNotHaveDuplicates().hasSize(2 * 3 * 240);
        assertThat(fetched).hasSize(3);
    }

    @Test
    void 재시작하면_저장된_위치부터_내보낸다() {
        WindowedSampleReader first = new WindowedSampleReader(source, 60, 15, FROM, TO);
        ExecutionContext context = new ExecutionContext();
        first.open(context);
        for (int i = 0; i < 2 * 250; i++) first.read();
        first.update(context);

        List<Sample> rest = readAll(context);
        assertThat(rest.getFirst().sampledAt()).isEqualTo(Instant.ofEpochSecond(FROM + 250 * 15));
        assertThat(rest).hasSize(2 * (3 * 240 - 250));
    }

    private List<Sample> readAll(ExecutionContext context) {
        WindowedSampleReader reader = new WindowedSampleReader(source, 60, 15, FROM, TO);
        reader.open(context);
        List<Sample> out = new ArrayList<>();
        for (Sample s = reader.read(); s != null; s = reader.read()) out.add(s);
        return out;
    }
}
