CREATE SEQUENCE url_id_seq
        START WITH 1 INCREMENT BY 1;

CREATE TABLE urls (
    id BIGINT PRIMARY KEY DEFAULT nextval('url_id_seq'),
    short_code VARCHAR(10) NOT NULL,
    long_url VARCHAR(2048) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expired_at TIMESTAMPTZ,
    CONSTRAINT uk_urls_short_code UNIQUE (short_code)
);

CREATE UNIQUE INDEX uk_urls_active_long_url on urls(long_url)
     where expired_at IS NULL;