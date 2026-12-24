-- Local development and tests only. Other environments create this role with a secret password.
CREATE ROLE utp_app LOGIN PASSWORD 'utp_app' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
