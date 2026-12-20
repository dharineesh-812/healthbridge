CREATE TABLE identity_rate_limits (
    key_hash CHAR(64) NOT NULL,
    window_start BIGINT NOT NULL,
    request_count INT NOT NULL,
    PRIMARY KEY (key_hash, window_start),
    INDEX identity_rate_limits_expiry (window_start)
);
