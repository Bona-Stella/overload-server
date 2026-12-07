ALTER TABLE manufacturer ADD COLUMN english_name text
    CHECK (english_name <> '' AND english_name = btrim(english_name));
