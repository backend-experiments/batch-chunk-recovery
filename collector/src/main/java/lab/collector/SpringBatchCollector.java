package lab.collector;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

/** Spring Batch 청크 스텝. 조회 길이 · 청크 행 수 · INSERT 문은 시간 윈도우와 같다. */
@Component
public class SpringBatchCollector {

    static final String JOB = "collectJob";
    private static final Logger log = LoggerFactory.getLogger(SpringBatchCollector.class);

    private final JobOperator operator;
    private final JobRepository repository;
    private final Job job;

    public SpringBatchCollector(JobOperator operator, JobRepository repository, Job job) {
        this.operator = operator;
        this.repository = repository;
        this.job = job;
    }

    /** 파라미터가 같으면 같은 JobInstance 다. 실패한 실행이 있으면 이어서 재시작한다. */
    public void collect(long from, long to) throws Exception {
        JobExecution e = operator.start(job, new JobParametersBuilder()
                .addLong("from", from).addLong("to", to).toJobParameters());
        if (e.getStatus() != BatchStatus.COMPLETED) {
            throw new IllegalStateException("Spring Batch 실행이 완료되지 않았습니다: " + e.getStatus());
        }
    }

    /** 실행 중(STARTED)으로 남은 실행을 FAILED 로 바꿔 재시작할 수 있게 한다. 그 실행이 정말 멈췄는지는 확인하지 않는다. */
    public int recover() {
        int n = 0;
        for (JobExecution e : repository.findRunningJobExecutions(JOB)) {
            operator.recover(e);
            log.info("RECOVERED execution_id={}", e.getId());
            n++;
        }
        return n;
    }

    @Configuration
    static class JobConfig {

        @Bean
        @StepScope
        WindowedSampleReader reader(SampleSource source, LabProperties props,
                                    @Value("#{jobParameters['from']}") long from,
                                    @Value("#{jobParameters['to']}") long to) {
            return new WindowedSampleReader(source, props.windowMinutes(), 15, from, to);
        }

        @Bean
        Step collectStep(JobRepository repository, PlatformTransactionManager tm, WindowedSampleReader reader,
                         SampleWriter writer, LabProperties props) {
            return new StepBuilder("collectStep", repository)
                    .<Sample, Sample>chunk(props.chunkRows())
                    .transactionManager(tm)
                    .reader(reader)
                    .writer(chunk -> writer.insert(chunk.getItems()))
                    .build();
        }

        @Bean
        Job usageBatchJob(JobRepository repository, Step collectStep) {
            return new JobBuilder(JOB, repository).start(collectStep).build();
        }

        @Bean
        ApplicationRunner recoverOnStartup(SpringBatchCollector collector, LabProperties props) {
            return args -> {
                if (props.recoverOnStartup()) collector.recover();
            };
        }
    }
}
