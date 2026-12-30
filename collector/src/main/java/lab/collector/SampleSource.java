package lab.collector;

import java.util.List;

/** [from, to) 의 표본을 시각, 리소스 순서로 돌려준다. 세 방식이 같은 구현을 쓴다. */
public interface SampleSource {
    List<Sample> fetch(long from, long to);
}
