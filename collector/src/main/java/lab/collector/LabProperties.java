package lab.collector;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param method           full(전체 조회) | window(시간 윈도우) | spring-batch(Spring Batch)
 * @param windowMinutes    윈도우 하나의 길이. full 에서는 쓰지 않는다
 * @param chunkRows        한 트랜잭션에 쓰는 행 수
 * @param measureLiveSet   측정 지점마다 전체 GC 를 실행하고 남은 힙을 기록한다
 * @param pauseAtChunk     이 번호의 청크를 쓴 뒤 커밋 전에 한 번 멈춘다. 0 이면 멈추지 않는다
 * @param recoverOnStartup 기동할 때 실행 중으로 남은 Spring Batch 실행을 recover 로 정리한다
 */
@ConfigurationProperties("lab")
public record LabProperties(String method, int windowMinutes, int chunkRows, String sampleApiUrl,
                            boolean measureLiveSet, int pauseAtChunk, boolean recoverOnStartup) {
}
