ALTER TABLE manufacturer ADD COLUMN origin_region text
    CHECK (origin_region IN ('DOMESTIC', 'FOREIGN'));

CREATE TABLE user_manufacturer_preferences (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    use_all boolean NOT NULL,
    version bigint NOT NULL CHECK (version > 0)
);

CREATE TABLE user_selected_manufacturers (
    user_id uuid NOT NULL REFERENCES user_manufacturer_preferences(user_id) ON DELETE CASCADE,
    manufacturer_id uuid NOT NULL REFERENCES manufacturer(id),
    PRIMARY KEY (user_id, manufacturer_id)
);
