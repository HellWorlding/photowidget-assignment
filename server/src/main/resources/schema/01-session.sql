CREATE TABLE IF NOT EXISTS sessions (
    id VARCHAR(64) PRIMARY KEY,
    created_at VARCHAR(32) NOT NULL
);
CREATE TABLE IF NOT EXISTS photos (
    id VARCHAR(64) PRIMARY KEY,
    session_id VARCHAR(64) NOT NULL REFERENCES sessions(id),
    created_at VARCHAR(32) NOT NULL
);
CREATE TABLE IF NOT EXISTS surveys (
    session_id VARCHAR(64) PRIMARY KEY REFERENCES sessions(id),
    widgets VARCHAR(64) NOT NULL,
    style VARCHAR(32) NOT NULL,
    mood VARCHAR(40) NOT NULL,
    comment VARCHAR(300) NOT NULL
);
