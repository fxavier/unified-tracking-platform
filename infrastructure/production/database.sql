-- Run once on a new PostgreSQL 18 server, as its administrator, connected to the database "postgres":
--   psql "$ADMIN_URL" -v owner_password=... -v app_password=... -v keycloak_password=... -v traccar_password=... -f database.sql
\set ON_ERROR_STOP on
CREATE ROLE utp_owner LOGIN PASSWORD :'owner_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
CREATE ROLE utp_app LOGIN PASSWORD :'app_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
CREATE ROLE keycloak LOGIN PASSWORD :'keycloak_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
CREATE ROLE traccar LOGIN PASSWORD :'traccar_password' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
-- RDS requires the administrator to be a member of a role before giving it a database.
GRANT utp_owner, keycloak, traccar TO CURRENT_USER;
CREATE DATABASE utp OWNER utp_owner;
CREATE DATABASE keycloak OWNER keycloak;
CREATE DATABASE traccar OWNER traccar;
REVOKE CONNECT ON DATABASE utp, keycloak, traccar FROM PUBLIC;
GRANT CONNECT ON DATABASE utp TO utp_app;
\connect utp
-- Only an administrator may install these. The first migration finds them and goes on.
CREATE EXTENSION postgis;
CREATE EXTENSION btree_gist;
