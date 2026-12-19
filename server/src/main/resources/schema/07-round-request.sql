-- 다시 뽑기 때 사용자가 적은 요청(계약 2.4). 없으면 NULL.
ALTER TABLE rounds ADD COLUMN IF NOT EXISTS request_text VARCHAR(300);
