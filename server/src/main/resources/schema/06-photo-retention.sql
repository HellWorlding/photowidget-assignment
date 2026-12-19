-- 업로드 원본 사진을 지운 시각(없으면 아직 있음). 행은 남긴다.
ALTER TABLE photos ADD COLUMN IF NOT EXISTS deleted_at VARCHAR(32);
