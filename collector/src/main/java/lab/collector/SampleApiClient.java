package lab.collector;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.RestClient;

import java.util.List;

@Component
public class SampleApiClient implements SampleSource {

    private static final Logger log = LoggerFactory.getLogger(SampleApiClient.class);

    private final RestClient client;
    private final LiveSet liveSet;

    public SampleApiClient(RestClient.Builder builder, LabProperties props, LiveSet liveSet) {
        this.client = builder.baseUrl(props.sampleApiUrl()).build();
        this.liveSet = liveSet;
    }

    @Override
    public List<Sample> fetch(long from, long to) {
        liveSet.record("before_fetch");
        long t = System.nanoTime();
        List<Sample> samples = client.get()
                .uri("/samples?from={from}&to={to}", from, to)
                .retrieve()
                .body(new ParameterizedTypeReference<List<Sample>>() { });
        log.info("FETCH from={} to={} rows={} in_transaction={} ms={}", from, to, samples.size(),
                TransactionSynchronizationManager.isActualTransactionActive(), (System.nanoTime() - t) / 1_000_000);
        liveSet.record("after_fetch");
        return samples;
    }
}
