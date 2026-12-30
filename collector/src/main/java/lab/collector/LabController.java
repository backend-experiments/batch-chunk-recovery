package lab.collector;

import org.jobrunr.scheduling.JobScheduler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 측정 스크립트가 부르는 자리 */
@RestController
public class LabController {

    private final JobScheduler scheduler;
    private final SpringBatchCollector springBatch;

    public LabController(JobScheduler scheduler, SpringBatchCollector springBatch) {
        this.scheduler = scheduler;
        this.springBatch = springBatch;
    }

    @GetMapping("/ready")
    public String ready() { return "ok"; }

    @PostMapping("/runs")
    public String run(@RequestParam long from, @RequestParam long to) {
        return scheduler.<CollectJob>enqueue(job -> job.run(from, to)).toString();
    }

    @PostMapping("/recover")
    public int recover() { return springBatch.recover(); }
}
