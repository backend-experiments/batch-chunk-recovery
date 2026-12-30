package lab.collector;

/** [from, to). 시각은 epoch 초. */
public record TimeWindow(long from, long to) {

    /** from 에서 시작해 길이가 minutes 이하이고 end 를 넘지 않는 윈도우 */
    static TimeWindow next(long from, long end, int minutes) {
        return new TimeWindow(from, Math.min(from + minutes * 60L, end));
    }
}
