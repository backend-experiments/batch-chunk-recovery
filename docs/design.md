# 실험 구성 설계

이 문서는 실험이 어떤 구성 요소로 이루어지고, 세 방식이 어디에서 갈라지며, 강제 종료가 어느 순간에 일어나는지 답합니다. 비교 조건과 판정 기준은 [method.md](method.md), 결과는 [results.md](results.md) 에 있습니다.

## 시스템 컨텍스트 다이어그램

수집기가 누구와 무엇을 주고받는지 보입니다.

```mermaid
flowchart LR
  U(["실험 실행자"])
  S["수집기<br/>리소스 사용량 표본을<br/>읽어 저장"]
  A["표본 API<br/>시각 범위의 표본을<br/>JSON 배열로 응답"]
  U -->|"회차 실행 · 강제 종료"| S
  S -->|"소요 시간 · 라이브 셋 · 저장된 표본"| U
  S -->|"범위 조회 (HTTP)"| A
```

## 컨테이너 다이어그램

따로 실행되는 단위와 그 사이 통신을 보입니다. 측정 스크립트는 회차마다 DB 를 비우고 수집기를 새로 만듭니다.

```mermaid
flowchart LR
  M["측정 스크립트<br/>Python"]
  subgraph LAB["Docker Compose"]
    direction LR
    C["수집기<br/>Spring Boot<br/>JobRunr · Spring Batch"]
    A["표본 API<br/>JDK HTTP 서버"]
    D[("PostgreSQL<br/>표본 · 진행 위치 · 잡 상태")]
  end
  M -->|"1. 잡 등록 (HTTP)"| C
  C -->|"2. 범위 조회 (HTTP)"| A
  C -->|"3. 청크 커밋 (JDBC)"| D
  M -->|"4. SIGKILL · 재기동 (docker)"| C
  M -->|"5. 표본 대조 (psql)"| D
```

## 컴포넌트 다이어그램: 수집기

세 방식이 공유하는 부분과 갈라지는 부분을 보입니다. 조회와 INSERT 는 같은 코드이고, 반복과 진행 위치 저장만 다릅니다.

```mermaid
flowchart LR
  J["CollectJob<br/>JobRunr 가 실행 · 재시도"]
  K["CheckpointCollector<br/>전체 조회 · 시간 윈도우"]
  B["SpringBatchCollector<br/>청크 스텝"]
  R["WindowedSampleReader<br/>ItemReader"]
  F["SampleApiClient<br/>조회"]
  W["SampleWriter<br/>INSERT"]
  P[("진행 위치 테이블")]
  X[("Spring Batch<br/>메타데이터 테이블")]
  J --> K
  J --> B
  K --> F
  K --> W
  K -->|"청크마다"| P
  B --> R
  R --> F
  B --> W
  B -->|"청크마다"| X
```

## 동적 다이어그램: 강제 종료와 재시작

시간 윈도우 방식에서 청크를 쓰는 중에 종료된 뒤 이어지는 순서입니다. 표본과 진행 위치가 한 트랜잭션이라, 되돌려진 청크부터 다시 읽습니다.

```mermaid
sequenceDiagram
  autonumber
  participant J as JobRunr
  participant C as 수집기
  participant D as PostgreSQL
  J->>C: 잡 실행
  C->>D: 청크 139 커밋 (표본 + 진행 위치)
  C->>D: 청크 140 INSERT
  Note over C: 커밋 전에 SIGKILL
  Note over D: 청크 140 롤백
  Note over J,C: 재기동
  Note over J: 갱신이 끊긴 잡을<br/>실패로 바꾸고 재시도 예약
  J->>C: 같은 인자로 재실행
  C->>D: 진행 위치 조회
  C->>D: 청크 140 부터 커밋
```

Spring Batch 는 진행 위치가 메타데이터 테이블에 있고, 재실행하기 전에 `STARTED` 로 남은 실행을 `recover` 로 정리해야 합니다.

## 결정과 근거

| 결정 | 막는 문제 | 대안 | 택하지 않은 이유 |
|---|---|---|---|
| 세 방식을 모두 JobRunr 잡으로 실행합니다. | 실행 도구까지 다르면, 재시작 결과의 차이가 처리 프레임워크 때문인지 알 수 없습니다. | Spring Batch 만 Spring 스케줄러로 실행합니다. | 재시도 조건이 함께 바뀝니다. |
| 진행 위치를 표본과 같은 트랜잭션에 저장합니다. | 둘 중 하나만 커밋되면 재시작 때 누락이나 중복이 생깁니다. | 마지막에 저장된 표본 시각을 조회해 진행 위치로 씁니다. | 한 시각의 표본이 일부만 저장된 경우를 구분하지 못합니다. |
| 표본 값을 리소스 번호와 시각으로 계산합니다. | 저장된 값이 맞는지 확인할 정답이 필요합니다. | 무작위 값을 만들고 정답을 따로 저장합니다. | 정답 데이터를 보관하고 옮기는 절차가 더 필요합니다. |
| 세 방식을 한 애플리케이션에 둡니다. | 라이브러리 구성이 다르면 고정 크기가 달라져 메모리를 비교할 수 없습니다. | 방식마다 애플리케이션을 나눕니다. | 메모리 차이가 라이브러리에서 온 것인지 구분해야 합니다. |
