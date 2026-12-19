-- 하루(Asia/Seoul) Claude 호출 수(재시도·실패 포함). 재시작해도 유지된다.
CREATE TABLE IF NOT EXISTS daily_llm_usage (
    usage_date DATE PRIMARY KEY,
    calls INT NOT NULL
);
