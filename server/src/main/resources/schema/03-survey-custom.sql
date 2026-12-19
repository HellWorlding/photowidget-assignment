-- 길이 검사는 앱 코드가 코드 포인트 30개로 한다. 이모지처럼 두 단위를 쓰는 글자를 위해 칸은 넉넉히 둔다.
ALTER TABLE surveys ADD COLUMN IF NOT EXISTS style_text VARCHAR(120);
ALTER TABLE surveys ADD COLUMN IF NOT EXISTS mood_text VARCHAR(120);
ALTER TABLE surveys ALTER COLUMN style_text SET DATA TYPE VARCHAR(120);
ALTER TABLE surveys ALTER COLUMN mood_text SET DATA TYPE VARCHAR(120);
