-- 하루(Asia/Seoul) 이미지 공급자 호출 수. 재시작해도 유지된다.
CREATE TABLE IF NOT EXISTS daily_usage (
    usage_date DATE PRIMARY KEY,
    image_calls INT NOT NULL
);
