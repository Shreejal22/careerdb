-- Google sign-in: accounts may have no password, and are linked by Google's stable subject id
ALTER TABLE app_user ALTER COLUMN password_hash DROP NOT NULL;
ALTER TABLE app_user ADD COLUMN google_sub VARCHAR(255) UNIQUE;
