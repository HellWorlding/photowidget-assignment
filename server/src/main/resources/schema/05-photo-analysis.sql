-- 업로드 때 사진 분석 결과(JSON). 분석을 못 했으면 NULL.
ALTER TABLE photos ADD COLUMN IF NOT EXISTS analysis_json CLOB;
