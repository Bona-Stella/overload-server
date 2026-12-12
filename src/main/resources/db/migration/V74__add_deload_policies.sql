CREATE TABLE deload_policies (
    user_id UUID NOT NULL,
    data_generation BIGINT NOT NULL,
    version BIGINT NOT NULL CHECK (version > 0),
    target_weeks INTEGER NOT NULL CHECK (target_weeks BETWEEN 4 AND 12),
    weight_percent INTEGER NOT NULL CHECK (weight_percent BETWEEN 50 AND 95 AND weight_percent % 5 = 0),
    cardio_time_percent INTEGER NOT NULL CHECK (cardio_time_percent BETWEEN 25 AND 75 AND cardio_time_percent % 5 = 0),
    cardio_speed_percent INTEGER NOT NULL CHECK (cardio_speed_percent BETWEEN 50 AND 95 AND cardio_speed_percent % 5 = 0),
    PRIMARY KEY (user_id, data_generation),
    FOREIGN KEY (user_id, data_generation) REFERENCES users(id, data_generation) ON DELETE CASCADE
);
