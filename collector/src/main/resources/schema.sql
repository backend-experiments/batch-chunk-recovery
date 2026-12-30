-- 고유 제약을 두지 않는다. 같은 표본을 두 번 쓰면 제약 오류가 아니라 중복 행으로 남아 셀 수 있다.
CREATE TABLE IF NOT EXISTS usage_sample (
  resource_id  text             NOT NULL,
  sampled_at   timestamptz      NOT NULL,
  cpu_usage    double precision NOT NULL,
  memory_usage double precision NOT NULL
);

-- 다음에 읽을 시각. 표본과 같은 트랜잭션에서 갱신한다.
CREATE TABLE IF NOT EXISTS collect_checkpoint (
  run_key   text        PRIMARY KEY,
  next_from timestamptz NOT NULL
);
